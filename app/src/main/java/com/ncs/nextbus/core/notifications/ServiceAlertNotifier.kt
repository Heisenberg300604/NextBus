package com.ncs.nextbus.core.notifications

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.ncs.nextbus.MainActivity
import com.ncs.nextbus.R
import com.ncs.nextbus.core.data.auth.AuthRepository
import com.ncs.nextbus.core.data.datastore.UserPreferencesDataSource
import com.ncs.nextbus.core.data.ops.ServiceInfoRepository
import com.ncs.nextbus.core.data.repository.UserDataRepository
import com.ncs.nextbus.core.model.AlertSeverity
import com.ncs.nextbus.core.model.Principal
import com.ncs.nextbus.core.model.ServiceAlert
import com.ncs.nextbus.feature.driver.DriverTrackingService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/** Which alerts are worth interrupting a passenger for. Everything else stays in the app. */
object AlertRelevance {
    fun select(alerts: List<ServiceAlert>, favoriteRouteIds: Collection<String>): List<ServiceAlert> =
        alerts.filter { alert ->
            alert.isActive && when (val route = alert.routeId) {
                null -> alert.severity == AlertSeverity.SEVERE
                else -> route in favoriteRouteIds
            }
        }
}

/**
 * Posts a notification once per relevant alert: alerts on the passenger's favourite routes, and
 * network-wide severe alerts. Nothing is posted while a staff member is signed in (they publish or
 * see alerts in their console) or when the passenger turned alert notifications off.
 */
@Singleton
class ServiceAlertNotifier @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val serviceInfoRepository: ServiceInfoRepository,
    private val userDataRepository: UserDataRepository,
    private val preferences: UserPreferencesDataSource,
    private val authRepository: AuthRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun start() {
        scope.launch {
            combine(
                serviceInfoRepository.activeAlerts,
                userDataRepository.favoriteRouteIds,
                preferences.alertNotificationsEnabled,
                authRepository.principal,
            ) { alerts, favorites, enabled, principal ->
                if (!enabled || principal is Principal.Staff) emptyList() else AlertRelevance.select(alerts, favorites)
            }
                .catch { Timber.w(it, "Alert notifications stopped") }
                .collect { relevant -> notifyNew(relevant) }
        }
    }

    private suspend fun notifyNew(relevant: List<ServiceAlert>) {
        if (relevant.isEmpty()) return
        val alreadyNotified = preferences.notifiedAlertIds()
        val fresh = relevant.filter { it.id !in alreadyNotified }
        if (fresh.isEmpty()) return
        // Remember them even if posting isn't allowed right now, so they never arrive later as a burst.
        preferences.addNotifiedAlertIds(fresh.map { it.id })
        if (!canPost()) return
        DriverTrackingService.ensureChannels(context)
        fresh.take(MAX_PER_UPDATE).forEach(::post)
    }

    private fun canPost(): Boolean {
        val permitted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return permitted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    @SuppressLint("MissingPermission") // checked in canPost()
    private fun post(alert: ServiceAlert) {
        val open = PendingIntent.getActivity(
            context,
            alert.id.hashCode(),
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, DriverTrackingService.CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(alert.title)
            .setContentText(alert.message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(alert.message))
            .setAutoCancel(true)
            .setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .build()
        NotificationManagerCompat.from(context).notify(alert.id.hashCode(), notification)
    }

    private companion object {
        const val MAX_PER_UPDATE = 3
    }
}
