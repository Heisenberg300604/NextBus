package com.ncs.nextbus.feature.driver

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ncs.nextbus.R
import com.ncs.nextbus.core.data.ops.ActiveRunInfo
import com.ncs.nextbus.core.data.ops.DriverBus
import com.ncs.nextbus.core.designsystem.component.DataModeBanner
import com.ncs.nextbus.core.designsystem.component.EmptyState
import com.ncs.nextbus.core.designsystem.component.ErrorState
import com.ncs.nextbus.core.designsystem.component.LabelChip
import com.ncs.nextbus.core.designsystem.component.LoadingState
import com.ncs.nextbus.core.designsystem.component.RouteBadge
import com.ncs.nextbus.core.designsystem.component.SectionHeader
import com.ncs.nextbus.core.designsystem.component.delayReasonLabel
import com.ncs.nextbus.core.designsystem.theme.NextBusTheme
import com.ncs.nextbus.core.designsystem.theme.Spacing
import com.ncs.nextbus.core.model.AppMode
import com.ncs.nextbus.core.model.DataMode
import com.ncs.nextbus.core.model.DelayOptions
import com.ncs.nextbus.core.model.DelayReason
import com.ncs.nextbus.core.model.Direction
import com.ncs.nextbus.core.model.SyncStatus
import com.ncs.nextbus.core.ui.clockTime
import com.ncs.nextbus.core.ui.formatRelativeAge
import com.ncs.nextbus.core.ui.hasLocationPermission
import com.ncs.nextbus.core.ui.rememberNow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DriverConsoleScreen(
    onSignIn: () -> Unit,
    viewModel: DriverConsoleViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbar = remember { SnackbarHostState() }
    var pendingStart by remember { mutableStateOf<Pair<String, Direction>?>(null) }
    var permissionDenials by remember { mutableIntStateOf(0) }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val start = pendingStart
        pendingStart = null
        val locationGranted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (start != null && locationGranted) viewModel.startRun(start.first, start.second)
        if (start != null && !locationGranted) permissionDenials++
    }
    val permissionDeniedMessage = stringResource(R.string.driver_location_needed)
    val latestState by rememberUpdatedState(state)

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is DriverEvent.Message -> snackbar.showSnackbar(resources.getString(event.text))
                DriverEvent.StartTracking -> DriverTrackingService.start(context)
                DriverEvent.StopTracking -> DriverTrackingService.stop(context)
            }
        }
    }
    // Resume GPS sharing for an active Live run (e.g. after the app was closed), if still permitted.
    val activeLiveRunId = ((state as? DriverUiState.Ready)?.dashboard?.activeRun?.run)?.takeIf { it.mode == DataMode.LIVE }?.id
    LaunchedEffect(activeLiveRunId) {
        if (activeLiveRunId != null && context.hasLocationPermission()) DriverTrackingService.start(context)
    }

    val requestStart: (String, Direction) -> Unit = { busId, direction ->
        val mode = (latestState as? DriverUiState.Ready)?.dashboard?.mode
        if (mode == DataMode.LIVE && !context.hasLocationPermission()) {
            pendingStart = busId to direction
            val permissions = buildList {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
            }
            permissionLauncher.launch(permissions.toTypedArray())
        } else {
            viewModel.startRun(busId, direction)
        }
    }
    LaunchedEffect(permissionDenials) {
        // Live runs share GPS, so they can't start without location permission. Say why.
        if (permissionDenials > 0) snackbar.showSnackbar(permissionDeniedMessage)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.driver_console_title)) },
                actions = {
                    if (state is DriverUiState.Ready) {
                        IconButton(onClick = viewModel::signOut) {
                            Icon(Icons.AutoMirrored.Outlined.Logout, contentDescription = stringResource(R.string.staff_sign_out))
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        when (val current = state) {
            DriverUiState.Loading -> LoadingState(Modifier.padding(padding))
            DriverUiState.Error -> ErrorState(Modifier.padding(padding))
            is DriverUiState.Denied -> EmptyState(
                icon = Icons.Outlined.Lock,
                title = stringResource(R.string.staff_required_title),
                message = stringResource(R.string.staff_required_driver),
                actionLabel = stringResource(R.string.staff_sign_in_action),
                onAction = onSignIn,
                modifier = Modifier.padding(padding),
            )
            is DriverUiState.Ready -> DriverConsoleContent(
                state = current,
                contentPadding = padding,
                onStartRun = requestStart,
                onEndRun = viewModel::endRun,
                onSelectMinutes = viewModel::selectMinutes,
                onSelectReason = viewModel::selectReason,
                onNoteChange = viewModel::setNote,
                onSubmitDelay = viewModel::submitDelay,
                onConsentChange = viewModel::setConsent,
            )
        }
    }
}

/** Stateless driver console, also used by UI tests. */
@Composable
fun DriverConsoleContent(
    state: DriverUiState.Ready,
    contentPadding: PaddingValues,
    onStartRun: (String, Direction) -> Unit,
    onEndRun: () -> Unit,
    onSelectMinutes: (Int) -> Unit,
    onSelectReason: (DelayReason) -> Unit,
    onNoteChange: (String) -> Unit,
    onSubmitDelay: () -> Unit,
    onConsentChange: (Boolean) -> Unit,
) {
    val dashboard = state.dashboard
    var chooseDirectionFor by remember { mutableStateOf<DriverBus?>(null) }
    var confirmEnd by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding(),
            bottom = contentPadding.calculateBottomPadding() + Spacing.xl,
        ),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        item {
            Column(Modifier.padding(horizontal = Spacing.screenHorizontal)) {
                Text(dashboard.driver.displayName, style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(R.string.driver_staff_id, dashboard.driver.id),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item { DataModeBanner(AppMode(dataMode = dashboard.mode), Modifier.padding(horizontal = Spacing.screenHorizontal)) }
        item { SyncLine(dashboard.syncStatus, Modifier.padding(horizontal = Spacing.screenHorizontal)) }

        val run = dashboard.activeRun
        if (run != null) {
            item { ActiveRunCard(run, onEnd = { confirmEnd = true }) }
            item { SectionHeader(stringResource(R.string.driver_report_delay)) }
            item {
                DelayReportForm(
                    form = state.form,
                    onSelectMinutes = onSelectMinutes,
                    onSelectReason = onSelectReason,
                    onNoteChange = onNoteChange,
                    onSubmit = onSubmitDelay,
                )
            }
            if (run.delays.isNotEmpty()) {
                item { SectionHeader(stringResource(R.string.driver_reports_this_run)) }
                items(run.delays, key = { it.id }) { report ->
                    ListItem(
                        headlineContent = {
                            Text(stringResource(R.string.reported_delay_chip, report.minutes, delayReasonLabel(report.reason)))
                        },
                        supportingContent = if (report.note.isNotBlank()) {
                            { Text(report.note) }
                        } else {
                            null
                        },
                        trailingContent = { Text(clockTime(report.reportedAtMillis), style = MaterialTheme.typography.labelMedium) },
                    )
                }
            }
        } else {
            item { SectionHeader(stringResource(R.string.driver_your_buses)) }
            if (dashboard.assignedBuses.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.driver_no_buses),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = Spacing.screenHorizontal),
                    )
                }
            }
            items(dashboard.assignedBuses, key = { it.bus.id }) { driverBus ->
                ListItem(
                    headlineContent = { Text(driverBus.bus.registration) },
                    supportingContent = { Text(driverBus.route.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingContent = { RouteBadge(driverBus.route.number, driverBus.route.colorArgb) },
                    trailingContent = {
                        if (driverBus.routeSuspended) {
                            LabelChip(stringResource(R.string.route_suspended_short), MaterialTheme.colorScheme.error)
                        } else {
                            TextButton(onClick = { chooseDirectionFor = driverBus }, modifier = Modifier.testTag("start_${driverBus.bus.id}")) {
                                Text(stringResource(R.string.driver_start_run))
                            }
                        }
                    },
                )
            }
        }

        item { SectionHeader(stringResource(R.string.driver_privacy)) }
        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.driver_share_contact)) },
                supportingContent = { Text(stringResource(R.string.driver_share_contact_summary)) },
                trailingContent = {
                    Switch(checked = dashboard.driver.shareContactInSos, onCheckedChange = onConsentChange)
                },
            )
        }
    }

    chooseDirectionFor?.let { driverBus ->
        DirectionDialog(
            driverBus = driverBus,
            mode = dashboard.mode,
            onDismiss = { chooseDirectionFor = null },
            onConfirm = { direction ->
                chooseDirectionFor = null
                onStartRun(driverBus.bus.id, direction)
            },
        )
    }
    if (confirmEnd) {
        AlertDialog(
            onDismissRequest = { confirmEnd = false },
            title = { Text(stringResource(R.string.driver_end_run_title)) },
            text = { Text(stringResource(R.string.driver_end_run_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmEnd = false
                    onEndRun()
                }) { Text(stringResource(R.string.driver_end_run)) }
            },
            dismissButton = { TextButton(onClick = { confirmEnd = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun SyncLine(status: SyncStatus, modifier: Modifier = Modifier) {
    val text = when {
        status.pending == 0 && status.rejected == 0 -> stringResource(R.string.sync_nothing_pending)
        !status.backendConfigured -> pluralStringResource(R.plurals.sync_pending_no_server, status.pending, status.pending)
        else -> pluralStringResource(R.plurals.sync_pending, status.pending, status.pending)
    }
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}

@Composable
private fun ActiveRunCard(run: ActiveRunInfo, onEnd: () -> Unit) {
    val now by rememberNow()
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.screenHorizontal),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RouteBadge(run.route.number, run.route.colorArgb, large = true)
                Spacer(Modifier.width(Spacing.md))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.driver_on_run), style = MaterialTheme.typography.labelLarge)
                    Text(
                        stringResource(R.string.route_to_stop, run.route.headsign(run.run.direction).name),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }
            Text(stringResource(R.string.driver_run_bus, run.bus.registration, clockTime(run.run.startedAtMillis)), style = MaterialTheme.typography.bodyMedium)
            val gps = when {
                run.run.mode == DataMode.DEMO -> stringResource(R.string.driver_gps_demo)
                run.latestFix == null -> stringResource(R.string.driver_gps_waiting)
                else -> stringResource(R.string.driver_gps_updated, formatRelativeAge(now - run.latestFix.recordedAtMillis))
            }
            Text(gps, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(Spacing.sm))
            OutlinedButton(onClick = onEnd, modifier = Modifier.testTag("end_run")) {
                Text(stringResource(R.string.driver_end_run))
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun DelayReportForm(
    form: DelayForm,
    onSelectMinutes: (Int) -> Unit,
    onSelectReason: (DelayReason) -> Unit,
    onNoteChange: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    Column(Modifier.padding(horizontal = Spacing.screenHorizontal), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text(stringResource(R.string.driver_delay_how_long), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            DelayOptions.MINUTES.forEach { minutes ->
                FilterChip(
                    selected = form.minutes == minutes,
                    onClick = { onSelectMinutes(minutes) },
                    label = { Text(stringResource(R.string.delay_minutes_option, minutes)) },
                    modifier = Modifier.testTag("delay_$minutes"),
                )
            }
        }
        Text(stringResource(R.string.driver_delay_why), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            DelayReason.entries.forEach { reason ->
                FilterChip(
                    selected = form.reason == reason,
                    onClick = { onSelectReason(reason) },
                    label = { Text(delayReasonLabel(reason)) },
                    modifier = Modifier.testTag("reason_${reason.name}"),
                )
            }
        }
        OutlinedTextField(
            value = form.note,
            onValueChange = onNoteChange,
            label = { Text(stringResource(R.string.driver_delay_note)) },
            supportingText = { Text("${form.note.length}/${DelayOptions.MAX_NOTE_LENGTH}") },
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = onSubmit, enabled = form.canSubmit, modifier = Modifier.testTag("submit_delay")) {
            Text(stringResource(R.string.driver_delay_submit))
        }
    }
}

@Composable
private fun DirectionDialog(
    driverBus: DriverBus,
    mode: DataMode,
    onDismiss: () -> Unit,
    onConfirm: (Direction) -> Unit,
) {
    var selected by remember { mutableStateOf(Direction.OUTBOUND) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.driver_start_title, driverBus.route.number, driverBus.bus.registration)) },
        text = {
            Column(Modifier.selectableGroup()) {
                Direction.entries.forEach { direction ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected = selected == direction, onClick = { selected = direction }, role = Role.RadioButton)
                            .padding(vertical = Spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = selected == direction, onClick = null)
                        Spacer(Modifier.width(Spacing.sm))
                        Text(stringResource(R.string.route_to_stop, driverBus.route.headsign(direction).name))
                    }
                }
                Spacer(Modifier.height(Spacing.sm))
                Text(
                    stringResource(if (mode == DataMode.LIVE) R.string.driver_start_live_note else R.string.driver_start_demo_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = NextBusTheme.extendedColors.offline,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(selected) }, modifier = Modifier.testTag("confirm_start")) {
                Text(stringResource(R.string.driver_start_run))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
