package com.ncs.nextbus

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.ncs.nextbus.core.notifications.ServiceAlertNotifier
import com.ncs.nextbus.feature.driver.DriverTrackingService
import com.ncs.nextbus.core.data.repository.StaffSeeder
import com.ncs.nextbus.core.data.repository.TransitRepository
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@HiltAndroidApp
class NextBusApplication : Application(), Configuration.Provider {
    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var alertNotifier: ServiceAlertNotifier

    @Inject
    lateinit var transitRepository: TransitRepository

    @Inject
    lateinit var staffSeeder: StaffSeeder

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) Timber.plant(Timber.DebugTree())
        DriverTrackingService.ensureChannels(this)
        alertNotifier.start()
        // Passenger data first; the (slow, hashed) staff roster afterwards, off the critical path.
        appScope.launch {
            runCatching {
                transitRepository.getNetwork()
                staffSeeder.ensureSeeded()
            }.onFailure { Timber.e(it, "Background seeding failed") }
        }
    }
}
