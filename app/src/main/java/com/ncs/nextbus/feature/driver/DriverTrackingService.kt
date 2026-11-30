package com.ncs.nextbus.feature.driver

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.Priority
import com.ncs.nextbus.MainActivity
import com.ncs.nextbus.R
import com.ncs.nextbus.core.data.ops.DriverRepository
import com.ncs.nextbus.core.model.GeoPoint
import com.ncs.nextbus.core.model.LocationFix
import com.ncs.nextbus.core.model.OpError
import com.ncs.nextbus.core.model.OpResult
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/**
 * Shares the bus position while — and only while — the signed-in driver has an active Live service run.
 * Runs as a foreground service with a persistent notification. Every fix goes through
 * [DriverRepository.recordFix], which re-checks the session, role and run ownership; the service stops
 * itself as soon as any of those fail or the run ends.
 */
@AndroidEntryPoint
class DriverTrackingService : Service() {
    @Inject lateinit var driverRepository: DriverRepository

    @Inject lateinit var fusedLocationClient: FusedLocationProviderClient

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var tracking = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopTracking()
            return START_NOT_STICKY
        }
        if (!hasLocationPermission()) {
            Timber.w("Location permission missing; not starting tracking")
            stopTracking()
            return START_NOT_STICKY
        }
        ensureChannels(this)
        val notification = buildNotification(getString(R.string.tracking_notification_starting))
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        } catch (e: RuntimeException) {
            // e.g. ForegroundServiceStartNotAllowedException when started from the background.
            Timber.w(e, "Could not enter the foreground")
            stopSelf()
            return START_NOT_STICKY
        }
        if (!tracking) {
            tracking = true
            scope.launch { track() }
        }
        return START_NOT_STICKY
    }

    private suspend fun track() {
        val run = driverRepository.activeLiveRun()
        if (run == null) {
            stopTracking()
            return
        }
        notify(getString(R.string.tracking_notification_active))
        locationUpdates()
            .takeWhile { fix ->
                when (val result = driverRepository.recordFix(run.id, fix)) {
                    is OpResult.Ok -> true
                    is OpResult.Failed -> {
                        Timber.i("Tracking stopped: %s", result.error)
                        result.error == OpError.INVALID_INPUT // skip an implausible fix, stop on anything else
                    }
                }
            }
            .collect()
        stopTracking()
    }

    @SuppressLint("MissingPermission") // checked in onStartCommand
    private fun locationUpdates() = callbackFlow {
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, INTERVAL_MILLIS)
            .setMinUpdateIntervalMillis(MIN_INTERVAL_MILLIS)
            .setMinUpdateDistanceMeters(MIN_DISTANCE_METERS)
            .build()
        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.locations.forEach { location ->
                    trySend(
                        LocationFix(
                            point = GeoPoint(location.latitude, location.longitude),
                            accuracyMeters = if (location.hasAccuracy()) location.accuracy else null,
                            speedMetersPerSecond = if (location.hasSpeed()) location.speed else null,
                            bearingDegrees = if (location.hasBearing()) location.bearing else null,
                            recordedAtMillis = location.time,
                        ),
                    )
                }
            }
        }
        fusedLocationClient.requestLocationUpdates(request, callback, Looper.getMainLooper())
            .addOnFailureListener { close(it) }
        awaitClose { fusedLocationClient.removeLocationUpdates(callback) }
    }

    private fun hasLocationPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_TRACKING)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.tracking_notification_title))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(open)
            .build()
    }

    private fun notify(text: String) {
        getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun stopTracking() {
        tracking = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_TRACKING = "driver_tracking"
        const val CHANNEL_ALERTS = "service_alerts"
        private const val NOTIFICATION_ID = 41
        private const val ACTION_STOP = "com.ncs.nextbus.action.STOP_TRACKING"
        private const val INTERVAL_MILLIS = 10_000L
        private const val MIN_INTERVAL_MILLIS = 5_000L
        private const val MIN_DISTANCE_METERS = 10f

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, DriverTrackingService::class.java))
        }

        fun stop(context: Context) {
            // A plain startService is enough to deliver the stop action to a running service.
            runCatching { context.startService(Intent(context, DriverTrackingService::class.java).setAction(ACTION_STOP)) }
        }

        fun ensureChannels(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_TRACKING, context.getString(R.string.channel_tracking), NotificationManager.IMPORTANCE_LOW),
            )
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ALERTS, context.getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
    }
}
