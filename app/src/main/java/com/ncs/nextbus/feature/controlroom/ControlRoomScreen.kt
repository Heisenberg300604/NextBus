package com.ncs.nextbus.feature.controlroom

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ncs.nextbus.R
import com.ncs.nextbus.core.designsystem.component.BusListItem
import com.ncs.nextbus.core.designsystem.component.DataModeBanner
import com.ncs.nextbus.core.designsystem.component.EmptyState
import com.ncs.nextbus.core.designsystem.component.ErrorState
import com.ncs.nextbus.core.designsystem.component.LabelChip
import com.ncs.nextbus.core.designsystem.component.LoadingState
import com.ncs.nextbus.core.designsystem.component.RouteBadge
import com.ncs.nextbus.core.designsystem.component.SectionHeader
import com.ncs.nextbus.core.designsystem.component.ServiceAlertCard
import com.ncs.nextbus.core.designsystem.component.delayReasonLabel
import com.ncs.nextbus.core.designsystem.component.severityLabel
import com.ncs.nextbus.core.designsystem.theme.NextBusTheme
import com.ncs.nextbus.core.designsystem.theme.Spacing
import com.ncs.nextbus.core.model.AlertSeverity
import com.ncs.nextbus.core.model.AuditAction
import com.ncs.nextbus.core.model.DelayReason
import com.ncs.nextbus.core.model.RouteStatus
import com.ncs.nextbus.core.model.ServiceAlert
import com.ncs.nextbus.core.ui.clockTime
import com.ncs.nextbus.core.ui.formatDate
import com.ncs.nextbus.core.ui.rememberNow
import java.util.Locale

enum class ControlTab(val label: Int) {
    FLEET(R.string.control_tab_fleet),
    ALERTS(R.string.control_tab_alerts),
    ROUTES(R.string.control_tab_routes),
    DELAYS(R.string.control_tab_delays),
    ANALYTICS(R.string.control_tab_analytics),
    AUDIT(R.string.control_tab_audit),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ControlRoomScreen(
    onSignIn: () -> Unit,
    onBusClick: (String) -> Unit,
    viewModel: ControlRoomViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { snackbar.showSnackbar(resources.getString(it.text)) }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.control_room_title)) },
                actions = {
                    if (state is ControlRoomUiState.Ready) {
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
            ControlRoomUiState.Loading -> LoadingState(Modifier.padding(padding))
            ControlRoomUiState.Error -> ErrorState(Modifier.padding(padding))
            is ControlRoomUiState.Denied -> EmptyState(
                icon = Icons.Outlined.Lock,
                title = stringResource(R.string.staff_required_title),
                message = stringResource(R.string.staff_required_control),
                actionLabel = stringResource(R.string.staff_sign_in_action),
                onAction = onSignIn,
                modifier = Modifier.padding(padding),
            )
            is ControlRoomUiState.Ready -> ControlRoomContentView(
                state = current,
                contentPadding = padding,
                onBusClick = onBusClick,
                onPublishAlert = viewModel::publishAlert,
                onRemoveAlert = viewModel::removeAlert,
                onSuspendRoute = viewModel::suspendRoute,
                onResumeRoute = viewModel::resumeRoute,
            )
        }
    }
}

/** Stateless control room content, also used by UI tests. */
@Composable
fun ControlRoomContentView(
    state: ControlRoomUiState.Ready,
    contentPadding: PaddingValues,
    onBusClick: (String) -> Unit,
    onPublishAlert: (String?, String, String, AlertSeverity) -> Unit,
    onRemoveAlert: (String) -> Unit,
    onSuspendRoute: (String, String) -> Unit,
    onResumeRoute: (String) -> Unit,
) {
    val content = state.content
    var tab by rememberSaveable { mutableStateOf(ControlTab.FLEET) }
    var showPublish by rememberSaveable { mutableStateOf(false) }
    var suspendRouteId by rememberSaveable { mutableStateOf<String?>(null) }

    Box(Modifier.fillMaxSize().padding(top = contentPadding.calculateTopPadding())) {
        Column(Modifier.fillMaxSize()) {
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth()) else Spacer(Modifier.height(4.dp))
            PrimaryScrollableTabRow(selectedTabIndex = tab.ordinal, edgePadding = Spacing.screenHorizontal) {
                ControlTab.entries.forEach { entry ->
                    Tab(
                        selected = tab == entry,
                        onClick = { tab = entry },
                        text = { Text(stringResource(entry.label)) },
                        modifier = Modifier.testTag("tab_${entry.name}"),
                    )
                }
            }
            LazyColumn(
                contentPadding = PaddingValues(top = Spacing.sm, bottom = contentPadding.calculateBottomPadding() + 88.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                modifier = Modifier.fillMaxSize(),
            ) {
                item {
                    Column(Modifier.padding(horizontal = Spacing.screenHorizontal)) {
                        Text(
                            stringResource(R.string.control_signed_in_as, content.staff.displayName, content.staff.accountId),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(Spacing.xs))
                        DataModeBanner(content.appMode)
                    }
                }
                when (tab) {
                    ControlTab.FLEET -> fleetTab(content, onBusClick)
                    ControlTab.ALERTS -> alertsTab(content, onRemoveAlert)
                    ControlTab.ROUTES -> routesTab(content, onSuspend = { suspendRouteId = it }, onResume = onResumeRoute)
                    ControlTab.DELAYS -> delaysTab(content)
                    ControlTab.ANALYTICS -> analyticsTab(content)
                    ControlTab.AUDIT -> auditTab(content)
                }
            }
        }
        if (tab == ControlTab.ALERTS) {
            ExtendedFloatingActionButton(
                onClick = { showPublish = true },
                icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.control_publish_alert)) },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = Spacing.lg, bottom = contentPadding.calculateBottomPadding() + Spacing.lg)
                    .testTag("publish_alert"),
            )
        }
    }

    if (showPublish) {
        PublishAlertDialog(
            routes = content.routes.map { it.route.id to it.route.number },
            onDismiss = { showPublish = false },
            onPublish = { routeId, title, message, severity ->
                showPublish = false
                onPublishAlert(routeId, title, message, severity)
            },
        )
    }
    suspendRouteId?.let { routeId ->
        SuspendRouteDialog(
            routeLabel = content.routesById[routeId]?.let { "${it.number} · ${it.name}" } ?: routeId,
            onDismiss = { suspendRouteId = null },
            onConfirm = { reason ->
                suspendRouteId = null
                onSuspendRoute(routeId, reason)
            },
        )
    }
}

private fun LazyListScope.fleetTab(content: ControlRoomContent, onBusClick: (String) -> Unit) {
    item {
        val a = content.analytics
        StatRow(
            listOf(
                stringResource(R.string.control_stat_on_feed) to a.busesOnFeed.toString(),
                stringResource(R.string.control_stat_reporting) to a.reporting.toString(),
                stringResource(R.string.control_stat_stale) to a.stale.toString(),
                stringResource(R.string.control_stat_offline) to a.offline.toString(),
            ),
        )
    }
    if (content.runsWaitingForGps.isNotEmpty()) {
        item { SectionHeader(stringResource(R.string.control_waiting_for_gps)) }
        items(content.runsWaitingForGps, key = { "wait-${it.id}" }) { run ->
            ListItem(
                headlineContent = { Text(content.busRegistrations[run.busId] ?: run.busId) },
                supportingContent = { Text(stringResource(R.string.control_run_by, run.driverId, clockTime(run.startedAtMillis))) },
                leadingContent = {
                    content.routesById[run.routeId]?.let { RouteBadge(it.number, it.colorArgb) }
                },
            )
        }
    }
    if (content.fleet.isEmpty()) {
        item { EmptyHint(stringResource(R.string.control_fleet_empty)) }
    }
    items(content.fleet, key = { "bus-${it.bus.id}" }) { bus ->
        BusListItem(
            liveBus = bus,
            nowMillis = bus.feedTimeMillis,
            trailingPrimary = if (bus.delayMinutes > 0) stringResource(R.string.control_late_minutes, bus.delayMinutes) else stringResource(R.string.status_on_time),
            trailingSecondary = bus.bus.registration,
            onClick = { onBusClick(bus.bus.id) },
        )
    }
}

private fun LazyListScope.alertsTab(content: ControlRoomContent, onRemove: (String) -> Unit) {
    if (content.alerts.isEmpty()) item { EmptyHint(stringResource(R.string.control_alerts_empty)) }
    items(content.alerts, key = { "alert-${it.id}" }) { alert ->
        ServiceAlertCard(
            alert = alert,
            routeLabel = alert.routeId?.let { content.routesById[it]?.number },
            onRemove = { onRemove(alert.id) },
            modifier = Modifier.padding(horizontal = Spacing.screenHorizontal),
        )
    }
}

private fun LazyListScope.routesTab(content: ControlRoomContent, onSuspend: (String) -> Unit, onResume: (String) -> Unit) {
    items(content.routes, key = { "route-${it.route.id}" }) { row ->
        ListItem(
            headlineContent = { Text(row.route.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            supportingContent = {
                Text(
                    if (row.suspended) {
                        stringResource(R.string.control_route_suspended_reason, row.status?.reason.orEmpty())
                    } else {
                        stringResource(R.string.control_route_running)
                    },
                    color = if (row.suspended) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            leadingContent = { RouteBadge(row.route.number, row.route.colorArgb) },
            trailingContent = {
                if (row.suspended) {
                    TextButton(onClick = { onResume(row.route.id) }, modifier = Modifier.testTag("resume_${row.route.id}")) {
                        Text(stringResource(R.string.control_resume))
                    }
                } else {
                    TextButton(onClick = { onSuspend(row.route.id) }, modifier = Modifier.testTag("suspend_${row.route.id}")) {
                        Text(stringResource(R.string.control_suspend), color = MaterialTheme.colorScheme.error)
                    }
                }
            },
        )
    }
}

private fun LazyListScope.delaysTab(content: ControlRoomContent) {
    if (content.delays.isEmpty()) item { EmptyHint(stringResource(R.string.control_delays_empty)) }
    items(content.delays, key = { "delay-${it.id}" }) { report ->
        ListItem(
            headlineContent = { Text(stringResource(R.string.reported_delay_chip, report.minutes, delayReasonLabel(report.reason))) },
            supportingContent = {
                val route = content.routesById[report.routeId]?.number ?: report.routeId
                val bus = content.busRegistrations[report.busId] ?: report.busId
                Text(
                    listOf(stringResource(R.string.control_delay_meta, route, bus, report.driverId), report.note)
                        .filter(String::isNotBlank)
                        .joinToString("\n"),
                )
            },
            trailingContent = { Text(clockTime(report.reportedAtMillis), style = MaterialTheme.typography.labelMedium) },
        )
    }
}

private fun LazyListScope.analyticsTab(content: ControlRoomContent) {
    val a = content.analytics
    item {
        StatRow(
            listOf(
                stringResource(R.string.control_stat_on_time) to (a.onTimePercent?.let { "$it%" } ?: "–"),
                stringResource(R.string.control_stat_avg_delay) to (a.averageDelayMinutes?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "–"),
                stringResource(R.string.control_stat_alerts) to a.activeAlerts.toString(),
                stringResource(R.string.control_stat_suspended) to a.suspendedRoutes.toString(),
            ),
        )
    }
    item { SectionHeader(stringResource(R.string.control_reports_by_reason, a.delayReports24h)) }
    item { ReasonBars(a.reportsByReason) }
    a.mostDelayedRouteId?.let { routeId ->
        item {
            val route = content.routesById[routeId]
            ListItem(
                headlineContent = { Text(stringResource(R.string.control_most_delayed)) },
                supportingContent = { Text(route?.name ?: routeId) },
                leadingContent = { route?.let { RouteBadge(it.number, it.colorArgb) } },
            )
        }
    }
    item {
        Text(
            stringResource(R.string.control_analytics_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Spacing.screenHorizontal),
        )
    }
}

private fun LazyListScope.auditTab(content: ControlRoomContent) {
    if (content.audit.isEmpty()) item { EmptyHint(stringResource(R.string.control_audit_empty)) }
    items(content.audit, key = { "audit-${it.id}" }) { entry ->
        val context = LocalContext.current
        ListItem(
            headlineContent = { Text(auditActionLabel(entry.action)) },
            supportingContent = {
                Text(
                    listOf(
                        stringResource(R.string.control_audit_meta, entry.actorId, entry.targetType, entry.targetId.take(12)),
                        entry.details,
                    ).filter(String::isNotBlank).joinToString("\n"),
                )
            },
            trailingContent = {
                Column(horizontalAlignment = Alignment.End) {
                    Text(clockTime(entry.timestampMillis), style = MaterialTheme.typography.labelMedium)
                    Text(formatDate(context, entry.timestampMillis), style = MaterialTheme.typography.labelSmall)
                    LabelChip(entry.mode.name.lowercase(Locale.ROOT), MaterialTheme.colorScheme.tertiary)
                }
            },
        )
    }
}

@Composable
private fun EmptyHint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = Spacing.screenHorizontal, vertical = Spacing.lg),
    )
}

@Composable
private fun StatRow(stats: List<Pair<String, String>>) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.screenHorizontal),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        stats.forEach { (label, value) ->
            Card(
                modifier = Modifier.weight(1f),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(Modifier.padding(Spacing.md)) {
                    Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 2)
                }
            }
        }
    }
}

@Composable
private fun ReasonBars(counts: Map<DelayReason, Int>) {
    val max = (counts.values.maxOrNull() ?: 0).coerceAtLeast(1)
    Column(Modifier.padding(horizontal = Spacing.screenHorizontal), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        DelayReason.entries.forEach { reason ->
            val count = counts[reason] ?: 0
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(delayReasonLabel(reason), style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(96.dp))
                LinearProgressIndicator(
                    progress = { count / max.toFloat() },
                    modifier = Modifier.weight(1f),
                    color = NextBusTheme.extendedColors.warning,
                )
                Spacer(Modifier.width(Spacing.sm))
                Text(count.toString(), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun auditActionLabel(action: AuditAction): String = stringResource(
    when (action) {
        AuditAction.SIGN_IN -> R.string.audit_sign_in
        AuditAction.SIGN_IN_FAILED -> R.string.audit_sign_in_failed
        AuditAction.SIGN_OUT -> R.string.audit_sign_out
        AuditAction.RUN_STARTED -> R.string.audit_run_started
        AuditAction.RUN_ENDED -> R.string.audit_run_ended
        AuditAction.DELAY_REPORTED -> R.string.audit_delay_reported
        AuditAction.CONSENT_CHANGED -> R.string.audit_consent_changed
        AuditAction.ALERT_PUBLISHED -> R.string.audit_alert_published
        AuditAction.ALERT_REMOVED -> R.string.audit_alert_removed
        AuditAction.ROUTE_SUSPENDED -> R.string.audit_route_suspended
        AuditAction.ROUTE_RESUMED -> R.string.audit_route_resumed
    },
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PublishAlertDialog(
    routes: List<Pair<String, String>>,
    onDismiss: () -> Unit,
    onPublish: (String?, String, String, AlertSeverity) -> Unit,
) {
    var routeId by rememberSaveable { mutableStateOf<String?>(null) }
    var severity by rememberSaveable { mutableStateOf(AlertSeverity.INFO) }
    var title by rememberSaveable { mutableStateOf("") }
    var message by rememberSaveable { mutableStateOf("") }
    val valid = title.trim().length in 3..ServiceAlert.MAX_TITLE_LENGTH && message.trim().length in 3..ServiceAlert.MAX_MESSAGE_LENGTH
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.control_publish_alert)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text(stringResource(R.string.control_alert_applies_to), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    FilterChip(selected = routeId == null, onClick = { routeId = null }, label = { Text(stringResource(R.string.alert_all_routes)) })
                    routes.forEach { (id, number) ->
                        FilterChip(selected = routeId == id, onClick = { routeId = id }, label = { Text(number) })
                    }
                }
                Text(stringResource(R.string.control_alert_severity), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    AlertSeverity.entries.forEach { option ->
                        FilterChip(selected = severity == option, onClick = { severity = option }, label = { Text(severityLabel(option)) })
                    }
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(ServiceAlert.MAX_TITLE_LENGTH) },
                    label = { Text(stringResource(R.string.control_alert_title)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("alert_title"),
                )
                OutlinedTextField(
                    value = message,
                    onValueChange = { message = it.take(ServiceAlert.MAX_MESSAGE_LENGTH) },
                    label = { Text(stringResource(R.string.control_alert_message)) },
                    supportingText = { Text("${message.length}/${ServiceAlert.MAX_MESSAGE_LENGTH}") },
                    minLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("alert_message"),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onPublish(routeId, title, message, severity) }, enabled = valid, modifier = Modifier.testTag("confirm_publish")) {
                Text(stringResource(R.string.control_publish))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun SuspendRouteDialog(routeLabel: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var reason by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.control_suspend_title, routeLabel)) },
        text = {
            OutlinedTextField(
                value = reason,
                onValueChange = { reason = it.take(RouteStatus.MAX_REASON_LENGTH) },
                label = { Text(stringResource(R.string.control_suspend_reason)) },
                supportingText = { Text(stringResource(R.string.control_suspend_note)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("suspend_reason"),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(reason) }, enabled = reason.trim().length >= 3, modifier = Modifier.testTag("confirm_suspend")) {
                Text(stringResource(R.string.control_suspend), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
