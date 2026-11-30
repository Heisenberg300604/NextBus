package com.ncs.nextbus.feature.controlroom

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ncs.nextbus.R
import com.ncs.nextbus.core.common.TimeSource
import com.ncs.nextbus.core.data.auth.AuthRepository
import com.ncs.nextbus.core.data.ops.ControlRoomRepository
import com.ncs.nextbus.core.data.ops.ServiceInfoRepository
import com.ncs.nextbus.core.data.repository.AppModeRepository
import com.ncs.nextbus.core.data.repository.LiveBusRepository
import com.ncs.nextbus.core.data.repository.TransitRepository
import com.ncs.nextbus.core.domain.FleetAnalytics
import com.ncs.nextbus.core.model.AlertSeverity
import com.ncs.nextbus.core.model.AppMode
import com.ncs.nextbus.core.model.AuditEntry
import com.ncs.nextbus.core.model.DelayReport
import com.ncs.nextbus.core.model.Freshness
import com.ncs.nextbus.core.model.LiveBus
import com.ncs.nextbus.core.model.OpError
import com.ncs.nextbus.core.model.OpResult
import com.ncs.nextbus.core.model.Principal
import com.ncs.nextbus.core.model.Route
import com.ncs.nextbus.core.model.RouteStatus
import com.ncs.nextbus.core.model.ServiceAlert
import com.ncs.nextbus.core.model.ServiceRun
import com.ncs.nextbus.feature.driver.DriverConsoleViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class RouteRow(val route: Route, val status: RouteStatus?) {
    val suspended: Boolean get() = status?.suspended == true
}

data class ControlRoomContent(
    val staff: Principal.Staff,
    val appMode: AppMode,
    /** Buses on the feed, most urgent first (offline, then most delayed). */
    val fleet: List<LiveBus>,
    /** Live runs that have not sent a GPS fix yet, so they are not on the feed. */
    val runsWaitingForGps: List<ServiceRun>,
    val delays: List<DelayReport>,
    val alerts: List<ServiceAlert>,
    val routes: List<RouteRow>,
    val audit: List<AuditEntry>,
    val analytics: FleetAnalytics,
    val routesById: Map<String, Route>,
    val busRegistrations: Map<String, String>,
)

sealed interface ControlRoomUiState {
    data object Loading : ControlRoomUiState
    data object Error : ControlRoomUiState
    data class Denied(val error: OpError) : ControlRoomUiState
    data class Ready(val content: ControlRoomContent, val busy: Boolean) : ControlRoomUiState
}

data class ControlRoomMessage(@param:StringRes val text: Int, val success: Boolean)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ControlRoomViewModel @Inject constructor(
    private val controlRoomRepository: ControlRoomRepository,
    private val authRepository: AuthRepository,
    transitRepository: TransitRepository,
    liveBusRepository: LiveBusRepository,
    serviceInfoRepository: ServiceInfoRepository,
    appModeRepository: AppModeRepository,
    private val timeSource: TimeSource,
) : ViewModel() {
    private val busy = MutableStateFlow(false)
    private val messageChannel = Channel<ControlRoomMessage>(Channel.BUFFERED)
    val messages: Flow<ControlRoomMessage> = messageChannel.receiveAsFlow()

    private val operational = combine(
        controlRoomRepository.observeDelayFeed(),
        controlRoomRepository.observeAudit(),
        controlRoomRepository.observeActiveRuns(),
    ) { delays, audit, runs -> Triple(delays, audit, runs) }

    private val network = combine(
        transitRepository.observeNetwork(),
        liveBusRepository.liveBuses,
        serviceInfoRepository.activeAlerts,
        serviceInfoRepository.routeStatuses,
        appModeRepository.appMode,
    ) { net, buses, alerts, statuses, mode -> NetworkSnapshot(net.routes, net.busesById.mapValues { it.value.registration }, buses, alerts, statuses, mode) }

    private data class NetworkSnapshot(
        val routes: List<Route>,
        val registrations: Map<String, String>,
        val buses: List<LiveBus>,
        val alerts: List<ServiceAlert>,
        val statuses: Map<String, RouteStatus>,
        val mode: AppMode,
    )

    val uiState: StateFlow<ControlRoomUiState> = controlRoomRepository.observeAccess()
        .flatMapLatest { access ->
            when (access) {
                is OpResult.Failed -> flowOf(ControlRoomUiState.Denied(access.error))
                is OpResult.Ok -> combine(network, operational, busy) { snapshot, (delays, audit, runs), isBusy ->
                    val delayList = (delays as? OpResult.Ok)?.value.orEmpty()
                    val auditList = (audit as? OpResult.Ok)?.value.orEmpty()
                    val runList = (runs as? OpResult.Ok)?.value.orEmpty()
                    val onFeed = snapshot.buses.map { it.bus.id }.toSet()
                    ControlRoomUiState.Ready(
                        ControlRoomContent(
                            staff = access.value,
                            appMode = snapshot.mode,
                            fleet = snapshot.buses.sortedWith(
                                compareByDescending<LiveBus> { it.freshness == Freshness.OFFLINE }
                                    .thenByDescending { it.delayMinutes }
                                    .thenBy { it.route.id },
                            ),
                            runsWaitingForGps = runList.filter { it.busId !in onFeed },
                            delays = delayList,
                            alerts = snapshot.alerts,
                            routes = snapshot.routes.map { RouteRow(it, snapshot.statuses[it.id]) },
                            audit = auditList,
                            analytics = FleetAnalytics.compute(snapshot.buses, delayList, snapshot.alerts, snapshot.statuses.values, timeSource.nowMillis()),
                            routesById = snapshot.routes.associateBy { it.id },
                            busRegistrations = snapshot.registrations,
                        ),
                        isBusy,
                    ) as ControlRoomUiState
                }
            }
        }
        .catch { error ->
            Timber.e(error, "Control room failed")
            emit(ControlRoomUiState.Error)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ControlRoomUiState.Loading)

    fun publishAlert(routeId: String?, title: String, message: String, severity: AlertSeverity) = action(R.string.control_alert_published) {
        controlRoomRepository.publishAlert(routeId, title, message, severity)
    }

    fun removeAlert(alertId: String) = action(R.string.control_alert_removed) { controlRoomRepository.removeAlert(alertId) }

    fun suspendRoute(routeId: String, reason: String) = action(R.string.control_route_suspended) {
        controlRoomRepository.suspendRoute(routeId, reason)
    }

    fun resumeRoute(routeId: String) = action(R.string.control_route_resumed) { controlRoomRepository.resumeRoute(routeId) }

    fun signOut() {
        viewModelScope.launch { authRepository.signOut() }
    }

    private fun action(@StringRes success: Int, block: suspend () -> OpResult<*>) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                when (val result = block()) {
                    is OpResult.Ok -> messageChannel.send(ControlRoomMessage(success, success = true))
                    is OpResult.Failed -> messageChannel.send(ControlRoomMessage(DriverConsoleViewModel.messageFor(result.error), success = false))
                }
            } catch (e: Exception) {
                Timber.e(e, "Control room action failed")
                messageChannel.send(ControlRoomMessage(R.string.error_generic, success = false))
            } finally {
                busy.value = false
            }
        }
    }
}
