package com.ncs.nextbus.feature.profile

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.DirectionsBus
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ncs.nextbus.R
import com.ncs.nextbus.core.data.auth.AuthRepository
import com.ncs.nextbus.core.data.datastore.UserPreferencesDataSource
import com.ncs.nextbus.core.data.ops.DriverRepository
import com.ncs.nextbus.core.data.repository.AppModeRepository
import com.ncs.nextbus.core.designsystem.theme.Spacing
import com.ncs.nextbus.core.model.AppMode
import com.ncs.nextbus.core.model.DataMode
import com.ncs.nextbus.core.model.OpResult
import com.ncs.nextbus.core.model.Principal
import com.ncs.nextbus.core.model.SimulationSpeed
import com.ncs.nextbus.core.model.UserRole
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class OperationsSettingsState(
    val appMode: AppMode = AppMode(),
    val alertNotifications: Boolean = true,
    val principal: Principal = Principal.Passenger,
)

@HiltViewModel
class OperationsSettingsViewModel @Inject constructor(
    private val appModeRepository: AppModeRepository,
    private val preferences: UserPreferencesDataSource,
    private val authRepository: AuthRepository,
    private val driverRepository: DriverRepository,
) : ViewModel() {
    private val messageChannel = Channel<Int>(Channel.BUFFERED)
    val messages: Flow<Int> = messageChannel.receiveAsFlow()

    val state: StateFlow<OperationsSettingsState> = combine(
        appModeRepository.appMode,
        preferences.alertNotificationsEnabled,
        authRepository.principal,
    ) { mode, notifications, principal -> OperationsSettingsState(mode, notifications, principal) }
        .catch { emit(OperationsSettingsState()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OperationsSettingsState())

    fun setDataMode(mode: DataMode) {
        viewModelScope.launch { appModeRepository.setDataMode(mode) }
    }

    fun setSpeed(speed: SimulationSpeed) {
        viewModelScope.launch { appModeRepository.setSimulationSpeed(speed) }
    }

    fun setAlertNotifications(enabled: Boolean) {
        viewModelScope.launch { preferences.setAlertNotificationsEnabled(enabled) }
    }

    fun signOut() {
        viewModelScope.launch {
            val dashboard = driverRepository.observeDashboard().first()
            if (dashboard is OpResult.Ok && dashboard.value.activeRun != null) {
                messageChannel.send(R.string.driver_end_run_first)
            } else {
                authRepository.signOut()
            }
        }
    }
}

/** Settings rows for data source, notifications and staff access, added to the profile list. */
@OptIn(ExperimentalMaterial3Api::class)
fun LazyListScope.operationsSettings(
    state: OperationsSettingsState,
    onDataMode: (DataMode) -> Unit,
    onSpeed: (SimulationSpeed) -> Unit,
    onAlertNotifications: (Boolean) -> Unit,
    onStaffSignIn: () -> Unit,
    onOpenConsole: (UserRole) -> Unit,
    onSignOut: () -> Unit,
) {
    item { SettingsHeader(stringResource(R.string.settings_data_source)) }
    item {
        SingleChoiceSegmentedButtonRow(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.screenHorizontal),
        ) {
            DataMode.entries.forEachIndexed { index, mode ->
                SegmentedButton(
                    selected = state.appMode.dataMode == mode,
                    onClick = { onDataMode(mode) },
                    shape = SegmentedButtonDefaults.itemShape(index, DataMode.entries.size),
                ) {
                    Text(stringResource(if (mode == DataMode.DEMO) R.string.settings_mode_demo else R.string.settings_mode_live))
                }
            }
        }
    }
    item {
        Text(
            stringResource(if (state.appMode.dataMode == DataMode.DEMO) R.string.settings_mode_demo_summary else R.string.settings_mode_live_summary),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Spacing.screenHorizontal, vertical = Spacing.xs),
        )
    }
    if (state.appMode.dataMode == DataMode.DEMO) {
        item {
            SingleChoiceSegmentedButtonRow(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.screenHorizontal),
            ) {
                SimulationSpeed.entries.forEachIndexed { index, speed ->
                    SegmentedButton(
                        selected = state.appMode.simulationSpeed == speed,
                        onClick = { onSpeed(speed) },
                        shape = SegmentedButtonDefaults.itemShape(index, SimulationSpeed.entries.size),
                    ) {
                        Text(stringResource(R.string.settings_speed, speed.factor))
                    }
                }
            }
        }
    }

    item { SettingsHeader(stringResource(R.string.settings_notifications)) }
    item { AlertNotificationsRow(state.alertNotifications, onAlertNotifications) }

    item { SettingsHeader(stringResource(R.string.settings_staff)) }
    when (val principal = state.principal) {
        Principal.Passenger -> item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.staff_sign_in_title)) },
                supportingContent = { Text(stringResource(R.string.settings_staff_summary)) },
                leadingContent = { Icon(Icons.Outlined.Badge, contentDescription = null) },
                modifier = Modifier.clickable(role = Role.Button, onClick = onStaffSignIn),
            )
        }
        is Principal.Staff -> {
            item {
                ListItem(
                    headlineContent = {
                        Text(stringResource(if (principal.role == UserRole.DRIVER) R.string.settings_open_driver else R.string.settings_open_control))
                    },
                    supportingContent = { Text(stringResource(R.string.settings_signed_in_as, principal.displayName, principal.accountId)) },
                    leadingContent = {
                        Icon(if (principal.role == UserRole.DRIVER) Icons.Outlined.DirectionsBus else Icons.Outlined.Dashboard, contentDescription = null)
                    },
                    modifier = Modifier.clickable(role = Role.Button) { onOpenConsole(principal.role) },
                )
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.staff_sign_out)) },
                    leadingContent = { Icon(Icons.AutoMirrored.Outlined.Logout, contentDescription = null) },
                    modifier = Modifier.clickable(role = Role.Button, onClick = onSignOut),
                )
            }
        }
    }
}

@Composable
private fun AlertNotificationsRow(enabled: Boolean, onChange: (Boolean) -> Unit) {
    val callback = rememberUpdatedState(onChange)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        callback.value(granted)
    }
    val toggle: (Boolean) -> Unit = { wanted ->
        if (wanted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            onChange(wanted)
        }
    }
    ListItem(
        headlineContent = { Text(stringResource(R.string.settings_alert_notifications)) },
        supportingContent = { Text(stringResource(R.string.settings_alert_notifications_summary)) },
        leadingContent = { Icon(Icons.Outlined.NotificationsActive, contentDescription = null) },
        trailingContent = { Switch(checked = enabled, onCheckedChange = toggle) },
    )
}
