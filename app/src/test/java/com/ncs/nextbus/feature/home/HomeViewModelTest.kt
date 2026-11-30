package com.ncs.nextbus.feature.home

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import com.ncs.nextbus.core.domain.ObserveNearbyBusesUseCase
import com.ncs.nextbus.core.domain.ObserveReferenceLocationUseCase
import com.ncs.nextbus.core.model.DeviceLocation
import com.ncs.nextbus.core.model.GeoPoint
import com.ncs.nextbus.core.model.LocationSource
import com.ncs.nextbus.navigation.StopField
import com.ncs.nextbus.testing.FakeAppModeRepository
import com.ncs.nextbus.testing.FakeLiveBusRepository
import com.ncs.nextbus.testing.FakeServiceInfoRepository
import com.ncs.nextbus.testing.FakeLocationRepository
import com.ncs.nextbus.testing.FakePreferencesRepository
import com.ncs.nextbus.testing.FakeTransitRepository
import com.ncs.nextbus.testing.FakeUserDataRepository
import com.ncs.nextbus.testing.MainDispatcherRule
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HomeViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val location = FakeLocationRepository()
    private val serviceInfo = FakeServiceInfoRepository()
    private val viewModel by lazy {
        HomeViewModel(
            SavedStateHandle(),
            FakeTransitRepository(),
            ObserveNearbyBusesUseCase(FakeLiveBusRepository(), ObserveReferenceLocationUseCase(location)),
            FakeUserDataRepository(),
            FakePreferencesRepository(),
            serviceInfo,
            FakeAppModeRepository(),
        )
    }

    private suspend fun ReceiveTurbine<HomeUiState>.awaitContent(predicate: (HomeContent) -> Boolean = { true }): HomeContent {
        while (true) {
            val state = awaitItem()
            if (state is HomeUiState.Success && predicate(state.content)) return state.content
        }
    }

    @Test
    fun `without permission content is measured from the city centre`() = runTest {
        viewModel.uiState.test {
            val content = awaitContent()
            assertEquals(LocationSource.NO_PERMISSION, content.reference.source)
            assertEquals("cp", content.nearestStop?.stop?.id)
            assertTrue(content.nearbyBuses.size <= HomeViewModel.NEARBY_LIMIT)
            assertNull(content.activeTrip)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `device location near a stop makes it the nearest stop`() = runTest {
        location.location.value = DeviceLocation.Located(GeoPoint(28.5701, 77.3221))
        viewModel.uiState.test {
            val content = awaitContent { it.reference.isDevice }
            assertEquals("noida18", content.nearestStop?.stop?.id)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `active alerts are shown with their route number`() = runTest {
        serviceInfo.alerts.value = listOf(
            com.ncs.nextbus.core.model.ServiceAlert(
                "a1", com.ncs.nextbus.core.model.DataMode.DEMO, "st3", "Diversion", "ITO closed",
                com.ncs.nextbus.core.model.AlertSeverity.WARNING, "CR01", 0L, null,
            ),
        )
        viewModel.uiState.test {
            val content = awaitContent { it.alerts.isNotEmpty() }
            assertEquals("ST3", content.alerts.single().second)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `picking and swapping stops drives the planner`() = runTest {
        viewModel.uiState.test {
            awaitContent()
            viewModel.onStopPicked(StopField.FROM, "cp")
            viewModel.onStopPicked(StopField.TO, "janpath")
            var content = awaitContent { it.to != null }
            assertEquals("cp", content.from?.id)
            assertTrue(content.canSearch)

            viewModel.swapStops()
            content = awaitContent { it.from?.id == "janpath" }
            assertEquals("cp", content.to?.id)

            viewModel.onStopPicked(StopField.TO, "janpath")
            content = awaitContent { it.isSameStop }
            assertFalse(content.canSearch)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
