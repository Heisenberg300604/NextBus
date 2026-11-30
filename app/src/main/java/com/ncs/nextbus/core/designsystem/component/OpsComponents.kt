package com.ncs.nextbus.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ncs.nextbus.R
import com.ncs.nextbus.core.designsystem.theme.NextBusTheme
import com.ncs.nextbus.core.designsystem.theme.Spacing
import com.ncs.nextbus.core.model.AlertSeverity
import com.ncs.nextbus.core.model.AppMode
import com.ncs.nextbus.core.model.DataMode
import com.ncs.nextbus.core.model.DelayReason
import com.ncs.nextbus.core.model.ReportedDelay
import com.ncs.nextbus.core.model.ServiceAlert
import com.ncs.nextbus.core.model.SimulationSpeed
import com.ncs.nextbus.core.ui.clockTime

/** Always-visible statement of where the data on screen comes from. */
@Composable
fun DataModeBanner(mode: AppMode, modifier: Modifier = Modifier) {
    val message = when {
        mode.dataMode == DataMode.LIVE -> stringResource(R.string.mode_banner_live)
        mode.simulationSpeed == SimulationSpeed.FAST -> stringResource(R.string.mode_banner_demo_fast)
        else -> stringResource(R.string.mode_banner_demo)
    }
    InlineBanner(
        icon = if (mode.dataMode == DataMode.LIVE) Icons.Outlined.Sensors else Icons.Outlined.Science,
        message = message,
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    )
}

@Composable
fun ServiceAlertCard(
    alert: ServiceAlert,
    routeLabel: String?,
    modifier: Modifier = Modifier,
    onRemove: (() -> Unit)? = null,
) {
    val colors = NextBusTheme.extendedColors
    val (container, content, icon) = when (alert.severity) {
        AlertSeverity.SEVERE -> Triple(MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer, Icons.Outlined.ErrorOutline)
        AlertSeverity.WARNING -> Triple(colors.warningContainer, colors.onWarningContainer, Icons.Outlined.WarningAmber)
        AlertSeverity.INFO -> Triple(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, Icons.Outlined.Info)
    }
    Surface(modifier = modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = container, contentColor = content) {
        Row(modifier = Modifier.padding(start = Spacing.lg, end = Spacing.xs, top = Spacing.md, bottom = Spacing.md)) {
            Icon(icon, contentDescription = severityLabel(alert.severity), modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(Spacing.md))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                Text(alert.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(alert.message, style = MaterialTheme.typography.bodySmall)
                Text(
                    text = stringResource(
                        R.string.alert_meta,
                        routeLabel ?: stringResource(R.string.alert_all_routes),
                        clockTime(alert.createdAtMillis),
                    ),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            if (onRemove != null) {
                IconButton(onClick = onRemove) {
                    Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.alert_remove, alert.title))
                }
            }
        }
    }
}

@Composable
fun RouteSuspendedBanner(reason: String, modifier: Modifier = Modifier) {
    InlineBanner(
        icon = Icons.Outlined.Block,
        message = stringResource(R.string.route_suspended_banner, reason),
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    )
}

@Composable
fun ReportedDelayChip(delay: ReportedDelay, modifier: Modifier = Modifier) {
    LabelChip(
        text = stringResource(R.string.reported_delay_chip, delay.minutes, delayReasonLabel(delay.reason)),
        color = NextBusTheme.extendedColors.warning,
        modifier = modifier,
        leading = { Icon(Icons.Outlined.Campaign, contentDescription = null, modifier = Modifier.size(14.dp)) },
    )
}

@Composable
fun delayReasonLabel(reason: DelayReason): String = stringResource(
    when (reason) {
        DelayReason.TRAFFIC -> R.string.delay_reason_traffic
        DelayReason.BREAKDOWN -> R.string.delay_reason_breakdown
        DelayReason.DIVERSION -> R.string.delay_reason_diversion
        DelayReason.OTHER -> R.string.delay_reason_other
    },
)

@Composable
fun severityLabel(severity: AlertSeverity): String = stringResource(
    when (severity) {
        AlertSeverity.INFO -> R.string.alert_severity_info
        AlertSeverity.WARNING -> R.string.alert_severity_warning
        AlertSeverity.SEVERE -> R.string.alert_severity_severe
    },
)

/** A small labelled status pill used across the staff consoles. */
@Composable
fun StatusPill(text: String, color: Color, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        LabelChip(text = text, color = color)
    }
}
