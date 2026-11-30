package com.ncs.nextbus.core.data.repository

import com.ncs.nextbus.core.data.datastore.UserPreferencesDataSource
import com.ncs.nextbus.core.model.AppMode
import com.ncs.nextbus.core.model.DataMode
import com.ncs.nextbus.core.model.SimulationSpeed
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/** Demo vs Live data, and the demo simulation speed. */
interface AppModeRepository {
    val appMode: Flow<AppMode>
    suspend fun current(): AppMode = appMode.first()
    suspend fun setDataMode(mode: DataMode)
    suspend fun setSimulationSpeed(speed: SimulationSpeed)
}

@Singleton
class DataStoreAppModeRepository @Inject constructor(
    private val dataSource: UserPreferencesDataSource,
) : AppModeRepository {
    override val appMode: Flow<AppMode> = dataSource.appMode.distinctUntilChanged()

    override suspend fun setDataMode(mode: DataMode) {
        dataSource.setDataMode(mode)
    }

    override suspend fun setSimulationSpeed(speed: SimulationSpeed) {
        dataSource.setSimulationSpeed(speed)
    }
}
