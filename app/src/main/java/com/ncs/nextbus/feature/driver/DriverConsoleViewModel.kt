package com.ncs.nextbus.feature.driver

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ncs.nextbus.R
import com.ncs.nextbus.core.data.auth.AuthRepository
import com.ncs.nextbus.core.data.ops.DriverDashboard
import com.ncs.nextbus.core.data.ops.DriverRepository
import com.ncs.nextbus.core.data.ops.IdGenerator
import com.ncs.nextbus.core.model.DataMode
import com.ncs.nextbus.core.model.DelayOptions
import com.ncs.nextbus.core.model.DelayReason
import com.ncs.nextbus.core.model.Direction
import com.ncs.nextbus.core.model.OpError
import com.ncs.nextbus.core.model.OpResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/** The delay report being composed. [requestId] stays the same across retries of one submission. */
data class DelayForm(
    val minutes: Int? = null,
    val reason: DelayReason? = null,
    val note: String = "",
    val requestId: String,
    val isSubmitting: Boolean = false,
) {
    val canSubmit: Boolean get() = minutes != null && reason != null && !isSubmitting
}

sealed interface DriverUiState {
    data object Loading : DriverUiState
    data class Denied(val error: OpError) : DriverUiState
    data object Error : DriverUiState
    data class Ready(val dashboard: DriverDashboard, val form: DelayForm, val busy: Boolean) : DriverUiState
}

sealed interface DriverEvent {
    data class Message(@param:StringRes val text: Int) : DriverEvent

    /** A Live run is active: make sure the GPS foreground service is running. */
    data object StartTracking : DriverEvent
    data object StopTracking : DriverEvent
}

@HiltViewModel
class DriverConsoleViewModel @Inject constructor(
    private val driverRepository: DriverRepository,
    private val authRepository: AuthRepository,
    private val ids: IdGenerator,
) : ViewModel() {
    private val form = MutableStateFlow(DelayForm(requestId = ids.newId()))
    private val busy = MutableStateFlow(false)
    private val eventChannel = Channel<DriverEvent>(Channel.BUFFERED)
    val events: Flow<DriverEvent> = eventChannel.receiveAsFlow()

    val uiState: StateFlow<DriverUiState> = combine(driverRepository.observeDashboard(), form, busy) { result, f, b ->
        when (result) {
            is OpResult.Failed -> DriverUiState.Denied(result.error)
            is OpResult.Ok -> DriverUiState.Ready(result.value, f, b)
        }
    }
        .catch { error ->
            Timber.e(error, "Driver console failed")
            emit(DriverUiState.Error)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DriverUiState.Loading)

    fun startRun(busId: String, direction: Direction) = action {
        when (val result = driverRepository.startRun(busId, direction)) {
            is OpResult.Ok -> {
                if (result.value.mode == DataMode.LIVE) eventChannel.send(DriverEvent.StartTracking)
                eventChannel.send(DriverEvent.Message(R.string.driver_run_started))
            }
            is OpResult.Failed -> eventChannel.send(DriverEvent.Message(messageFor(result.error)))
        }
    }

    fun endRun() = action {
        when (val result = driverRepository.endRun()) {
            is OpResult.Ok -> {
                eventChannel.send(DriverEvent.StopTracking)
                eventChannel.send(DriverEvent.Message(R.string.driver_run_ended))
                form.value = DelayForm(requestId = ids.newId())
            }
            is OpResult.Failed -> eventChannel.send(DriverEvent.Message(messageFor(result.error)))
        }
    }

    fun selectMinutes(minutes: Int) {
        if (minutes in DelayOptions.MINUTES) form.update { it.copy(minutes = minutes) }
    }

    fun selectReason(reason: DelayReason) = form.update { it.copy(reason = reason) }

    fun setNote(note: String) = form.update { it.copy(note = note.take(DelayOptions.MAX_NOTE_LENGTH)) }

    fun submitDelay() {
        val current = form.value
        val minutes = current.minutes ?: return
        val reason = current.reason ?: return
        if (current.isSubmitting) return
        form.update { it.copy(isSubmitting = true) }
        viewModelScope.launch {
            val result = runCatching { driverRepository.reportDelay(minutes, reason, current.note, current.requestId) }
                .getOrElse { OpResult.Failed(OpError.INVALID_INPUT) }
            when (result) {
                is OpResult.Ok -> {
                    // A fresh request id only after success, so a retry of a failed attempt can't double-report.
                    form.value = DelayForm(requestId = ids.newId())
                    eventChannel.send(DriverEvent.Message(R.string.driver_delay_sent))
                }
                is OpResult.Failed -> {
                    form.update { it.copy(isSubmitting = false) }
                    eventChannel.send(DriverEvent.Message(messageFor(result.error)))
                }
            }
        }
    }

    fun setConsent(consent: Boolean) = action {
        val result = driverRepository.setShareContactConsent(consent)
        if (result is OpResult.Failed) eventChannel.send(DriverEvent.Message(messageFor(result.error)))
    }

    fun signOut() = action {
        val dashboard = (uiState.value as? DriverUiState.Ready)?.dashboard
        if (dashboard?.activeRun != null) {
            eventChannel.send(DriverEvent.Message(R.string.driver_end_run_first))
        } else {
            authRepository.signOut()
        }
    }

    private fun action(block: suspend () -> Unit) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                block()
            } catch (e: Exception) {
                Timber.e(e, "Driver action failed")
                eventChannel.send(DriverEvent.Message(R.string.error_generic))
            } finally {
                busy.value = false
            }
        }
    }

    companion object {
        @StringRes
        fun messageFor(error: OpError): Int = when (error) {
            OpError.NOT_SIGNED_IN, OpError.SESSION_EXPIRED -> R.string.ops_error_signed_out
            OpError.FORBIDDEN, OpError.ACCOUNT_DISABLED -> R.string.ops_error_forbidden
            OpError.BUS_NOT_ASSIGNED -> R.string.ops_error_not_assigned
            OpError.BUS_ALREADY_IN_SERVICE -> R.string.ops_error_bus_in_service
            OpError.DRIVER_ALREADY_ON_RUN -> R.string.ops_error_already_on_run
            OpError.NO_ACTIVE_RUN -> R.string.ops_error_no_run
            OpError.ROUTE_SUSPENDED -> R.string.ops_error_route_suspended
            OpError.INVALID_DELAY, OpError.INVALID_INPUT -> R.string.ops_error_invalid
            OpError.NOT_FOUND -> R.string.ops_error_not_found
            OpError.ALREADY_DONE -> R.string.ops_error_already_done
            OpError.STALE_UPDATE -> R.string.ops_error_stale
            OpError.RUN_NOT_OWNED -> R.string.ops_error_forbidden
        }
    }
}
