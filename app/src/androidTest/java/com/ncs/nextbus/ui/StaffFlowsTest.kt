package com.ncs.nextbus.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ncs.nextbus.core.data.ops.ActiveRunInfo
import com.ncs.nextbus.core.data.ops.DriverBus
import com.ncs.nextbus.core.data.ops.DriverDashboard
import com.ncs.nextbus.core.data.seed.SeedBuilder
import com.ncs.nextbus.core.designsystem.theme.NextBusTheme
import com.ncs.nextbus.core.domain.FleetAnalytics
import com.ncs.nextbus.core.model.AlertSeverity
import com.ncs.nextbus.core.model.AppMode
import com.ncs.nextbus.core.model.DataMode
import com.ncs.nextbus.core.model.DelayReason
import com.ncs.nextbus.core.model.Direction
import com.ncs.nextbus.core.model.Principal
import com.ncs.nextbus.core.model.ServiceRun
import com.ncs.nextbus.core.model.StaffAccount
import com.ncs.nextbus.core.model.SyncStatus
import com.ncs.nextbus.core.model.UserRole
import com.ncs.nextbus.feature.controlroom.ControlRoomContent
import com.ncs.nextbus.feature.controlroom.ControlRoomContentView
import com.ncs.nextbus.feature.controlroom.ControlRoomUiState
import com.ncs.nextbus.feature.controlroom.RouteRow
import com.ncs.nextbus.feature.driver.DelayForm
import com.ncs.nextbus.feature.driver.DriverConsoleContent
import com.ncs.nextbus.feature.driver.DriverUiState
import com.ncs.nextbus.feature.staff.SignInError
import com.ncs.nextbus.feature.staff.StaffSignInContent
import com.ncs.nextbus.feature.staff.StaffSignInUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Critical staff flows, rendered with the real composables and fake state. */
@RunWith(AndroidJUnit4::class)
class StaffFlowsTest {
    @get:Rule
    val compose = createComposeRule()

    private val network = SeedBuilder.build()
    private val route = network.routesById.getValue("st1")
    private val bus = network.buses.first { it.routeId == "st1" }
    private val driver = StaffAccount("D101", "Ramesh Yadav", UserRole.DRIVER, "+91 11 0000 1101", true, false)

    @Test
    fun signInFormSubmitsAndShowsErrors() {
        var submitted = 0
        compose.setContent {
            NextBusTheme {
                StaffSignInContent(
                    state = StaffSignInUiState(staffId = "D101", pin = "1", error = SignInError.Invalid(attemptsLeft = 2)),
                    onStaffIdChange = {},
                    onPinChange = {},
                    onSubmit = { submitted++ },
                )
            }
        }
        compose.onNodeWithText("Wrong staff ID or PIN. 2 attempts left.").assertExists()
        compose.onNodeWithTag("staff_sign_in").performClick()
        assertEquals(1, submitted)
    }

    @Test
    fun driverStartsARunOnAnAssignedBus() {
        var started: Pair<String, Direction>? = null
        val dashboard = DriverDashboard(driver, DataMode.DEMO, listOf(DriverBus(bus, route, routeSuspended = false)), null, SyncStatus())
        compose.setContent {
            NextBusTheme {
                DriverConsoleContent(
                    state = DriverUiState.Ready(dashboard, DelayForm(requestId = "r"), busy = false),
                    contentPadding = PaddingValues(),
                    onStartRun = { id, dir -> started = id to dir },
                    onEndRun = {}, onSelectMinutes = {}, onSelectReason = {}, onNoteChange = {}, onSubmitDelay = {}, onConsentChange = {},
                )
            }
        }
        compose.onNodeWithTag("start_${bus.id}").performClick()
        compose.onNodeWithTag("confirm_start").performClick()
        assertEquals(bus.id to Direction.OUTBOUND, started)
    }

    @Test
    fun driverReportsADelayWithTheAllowedChoices() {
        var minutes: Int? = null
        var reason: DelayReason? = null
        var submitted = false
        val run = ServiceRun("run-1", DataMode.DEMO, bus.id, route.id, Direction.OUTBOUND, "D101", 0, null)
        val dashboard = DriverDashboard(driver, DataMode.DEMO, emptyList(), ActiveRunInfo(run, bus, route, null, emptyList()), SyncStatus())

        compose.setContent {
            NextBusTheme {
                DriverConsoleContent(
                    state = DriverUiState.Ready(dashboard, DelayForm(minutes = 15, reason = DelayReason.BREAKDOWN, requestId = "r"), busy = false),
                    contentPadding = PaddingValues(),
                    onStartRun = { _, _ -> }, onEndRun = {},
                    onSelectMinutes = { minutes = it }, onSelectReason = { reason = it },
                    onNoteChange = {}, onSubmitDelay = { submitted = true }, onConsentChange = {},
                )
            }
        }
        listOf(5, 10, 15, 30).forEach { compose.onNodeWithTag("delay_$it").assertExists() }
        compose.onNodeWithTag("delay_30").performClick()
        compose.onNodeWithTag("reason_DIVERSION").performClick()
        compose.onNodeWithTag("submit_delay").assertIsEnabled().performClick()
        assertEquals(30, minutes)
        assertEquals(DelayReason.DIVERSION, reason)
        assertEquals(true, submitted)
    }

    @Test
    fun delaySubmitIsDisabledUntilMinutesAndReasonChosen() {
        val run = ServiceRun("run-1", DataMode.DEMO, bus.id, route.id, Direction.OUTBOUND, "D101", 0, null)
        val dashboard = DriverDashboard(driver, DataMode.DEMO, emptyList(), ActiveRunInfo(run, bus, route, null, emptyList()), SyncStatus())
        compose.setContent {
            NextBusTheme {
                DriverConsoleContent(
                    state = DriverUiState.Ready(dashboard, DelayForm(requestId = "r"), busy = false),
                    contentPadding = PaddingValues(),
                    onStartRun = { _, _ -> }, onEndRun = {}, onSelectMinutes = {}, onSelectReason = {},
                    onNoteChange = {}, onSubmitDelay = {}, onConsentChange = {},
                )
            }
        }
        compose.onNodeWithTag("submit_delay").assertIsNotEnabled()
    }

    private fun controlRoomState() = ControlRoomUiState.Ready(
        ControlRoomContent(
            staff = Principal.Staff("CR01", "Meera Iyer", UserRole.CONTROL_ROOM, Long.MAX_VALUE),
            appMode = AppMode(),
            fleet = emptyList(),
            runsWaitingForGps = emptyList(),
            delays = emptyList(),
            alerts = emptyList(),
            routes = network.routes.map { RouteRow(it, null) },
            audit = emptyList(),
            analytics = FleetAnalytics.compute(emptyList(), emptyList(), emptyList(), emptyList(), 0),
            routesById = network.routesById,
            busRegistrations = emptyMap(),
        ),
        busy = false,
    )

    @Test
    fun controlRoomSuspendsARouteWithAReason() {
        var suspended: Pair<String, String>? = null
        compose.setContent {
            NextBusTheme {
                ControlRoomContentView(
                    state = controlRoomState(),
                    contentPadding = PaddingValues(),
                    onBusClick = {}, onPublishAlert = { _, _, _, _ -> }, onRemoveAlert = {},
                    onSuspendRoute = { id, reason -> suspended = id to reason }, onResumeRoute = {},
                )
            }
        }
        compose.onNodeWithTag("tab_ROUTES").performClick()
        compose.onNodeWithTag("suspend_st1").performClick()
        compose.onNodeWithTag("confirm_suspend").assertIsNotEnabled()
        compose.onNodeWithTag("suspend_reason").performTextInput("Waterlogging")
        compose.onNodeWithTag("confirm_suspend").performClick()
        assertEquals("st1" to "Waterlogging", suspended)
    }

    @Test
    fun controlRoomPublishesANetworkAlert() {
        var published: List<Any?>? = null
        compose.setContent {
            NextBusTheme {
                ControlRoomContentView(
                    state = controlRoomState(),
                    contentPadding = PaddingValues(),
                    onBusClick = {},
                    onPublishAlert = { route, title, message, severity -> published = listOf(route, title, message, severity) },
                    onRemoveAlert = {}, onSuspendRoute = { _, _ -> }, onResumeRoute = {},
                )
            }
        }
        compose.onNodeWithTag("tab_ALERTS").performClick()
        compose.onNodeWithTag("publish_alert").performClick()
        compose.onNodeWithTag("alert_title").performTextInput("Heavy rain")
        compose.onNodeWithTag("alert_message").performTextInput("Expect delays on all routes")
        compose.onNodeWithTag("confirm_publish").performClick()
        assertEquals(listOf(null, "Heavy rain", "Expect delays on all routes", AlertSeverity.INFO), published)
    }
}
