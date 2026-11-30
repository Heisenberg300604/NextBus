package com.ncs.nextbus.core.data.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.ncs.nextbus.core.common.DefaultDispatcher
import com.ncs.nextbus.core.common.IoDispatcher
import com.ncs.nextbus.core.common.SystemTimeSource
import com.ncs.nextbus.core.common.TimeSource
import com.ncs.nextbus.core.data.database.NextBusDatabase
import com.ncs.nextbus.core.data.database.UserDataDao
import com.ncs.nextbus.core.data.repository.AndroidConnectivityRepository
import com.ncs.nextbus.core.data.repository.ConnectivityRepository
import com.ncs.nextbus.core.data.repository.DataStorePreferencesRepository
import com.ncs.nextbus.core.data.repository.FusedLocationRepository
import com.ncs.nextbus.core.data.repository.LiveBusRepository
import com.ncs.nextbus.core.data.repository.LocationRepository
import com.ncs.nextbus.core.data.repository.OfflineTransitRepository
import com.ncs.nextbus.core.data.repository.PreferencesRepository
import com.ncs.nextbus.core.data.repository.RoomUserDataRepository
import com.ncs.nextbus.core.data.repository.ScheduleRepository
import com.ncs.nextbus.core.data.repository.ModeAwareLiveBusRepository
import com.ncs.nextbus.core.data.repository.AppModeRepository
import com.ncs.nextbus.core.data.repository.DataStoreAppModeRepository
import com.ncs.nextbus.core.data.auth.AuthRepository
import com.ncs.nextbus.core.data.auth.KeystoreSessionStore
import com.ncs.nextbus.core.data.auth.LocalAuthRepository
import com.ncs.nextbus.core.data.auth.SessionStore
import com.ncs.nextbus.core.data.ops.ControlRoomRepository
import com.ncs.nextbus.core.data.ops.DriverRepository
import com.ncs.nextbus.core.data.ops.IdGenerator
import com.ncs.nextbus.core.data.ops.LocalControlRoomRepository
import com.ncs.nextbus.core.data.ops.LocalDriverRepository
import com.ncs.nextbus.core.data.ops.LocalServiceInfoRepository
import com.ncs.nextbus.core.data.ops.OperationsStore
import com.ncs.nextbus.core.data.ops.RoomOperationsStore
import com.ncs.nextbus.core.data.ops.ServiceInfoRepository
import com.ncs.nextbus.core.data.ops.UuidGenerator
import com.ncs.nextbus.core.data.sync.OperationsRemote
import com.ncs.nextbus.core.data.sync.OutboxStore
import com.ncs.nextbus.core.data.sync.RoomOutboxStore
import com.ncs.nextbus.core.data.sync.SyncScheduler
import com.ncs.nextbus.core.data.sync.UnconfiguredOperationsRemote
import com.ncs.nextbus.core.data.sync.WorkManagerSyncScheduler
import com.ncs.nextbus.core.data.repository.TransitRepository
import com.ncs.nextbus.core.data.repository.UserDataRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DataModule {
    @Provides
    @IoDispatcher
    fun provideIoDispatcher(): CoroutineDispatcher = Dispatchers.IO

    @Provides
    @DefaultDispatcher
    fun provideDefaultDispatcher(): CoroutineDispatcher = Dispatchers.Default

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): NextBusDatabase =
        // No destructive fallback: schema changes ship as migrations (v1 to v2 is an auto-migration).
        Room.databaseBuilder(context, NextBusDatabase::class.java, NextBusDatabase.NAME).build()

    @Provides
    fun provideUserDataDao(database: NextBusDatabase): UserDataDao = database.userDataDao()

    @Provides
    @Singleton
    fun providePreferencesDataStore(@ApplicationContext context: Context): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(produceFile = { context.preferencesDataStoreFile("user_preferences") })

    @Provides
    @Singleton
    fun provideFusedLocationClient(@ApplicationContext context: Context): FusedLocationProviderClient =
        LocationServices.getFusedLocationProviderClient(context)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {
    @Binds
    abstract fun bindTimeSource(impl: SystemTimeSource): TimeSource

    @Binds
    abstract fun bindTransitRepository(impl: OfflineTransitRepository): TransitRepository

    @Binds
    abstract fun bindLiveBusRepository(impl: ModeAwareLiveBusRepository): LiveBusRepository

    @Binds
    abstract fun bindScheduleRepository(impl: ModeAwareLiveBusRepository): ScheduleRepository

    @Binds
    abstract fun bindAppModeRepository(impl: DataStoreAppModeRepository): AppModeRepository

    @Binds
    abstract fun bindOperationsStore(impl: RoomOperationsStore): OperationsStore

    @Binds
    abstract fun bindOutboxStore(impl: RoomOutboxStore): OutboxStore

    /** Replace with a real implementation to upload the outbox to a backend. */
    @Binds
    abstract fun bindOperationsRemote(impl: UnconfiguredOperationsRemote): OperationsRemote

    @Binds
    abstract fun bindSyncScheduler(impl: WorkManagerSyncScheduler): SyncScheduler

    @Binds
    abstract fun bindSessionStore(impl: KeystoreSessionStore): SessionStore

    @Binds
    abstract fun bindAuthRepository(impl: LocalAuthRepository): AuthRepository

    @Binds
    abstract fun bindDriverRepository(impl: LocalDriverRepository): DriverRepository

    @Binds
    abstract fun bindControlRoomRepository(impl: LocalControlRoomRepository): ControlRoomRepository

    @Binds
    abstract fun bindServiceInfoRepository(impl: LocalServiceInfoRepository): ServiceInfoRepository

    @Binds
    abstract fun bindIdGenerator(impl: UuidGenerator): IdGenerator

    @Binds
    abstract fun bindUserDataRepository(impl: RoomUserDataRepository): UserDataRepository

    @Binds
    abstract fun bindPreferencesRepository(impl: DataStorePreferencesRepository): PreferencesRepository

    @Binds
    abstract fun bindLocationRepository(impl: FusedLocationRepository): LocationRepository

    @Binds
    abstract fun bindConnectivityRepository(impl: AndroidConnectivityRepository): ConnectivityRepository
}
