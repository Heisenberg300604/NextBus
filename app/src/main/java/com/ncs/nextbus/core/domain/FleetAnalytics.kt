package com.ncs.nextbus.core.domain

import com.ncs.nextbus.core.model.DelayReason
import com.ncs.nextbus.core.model.DelayReport
import com.ncs.nextbus.core.model.Freshness
import com.ncs.nextbus.core.model.LiveBus
import com.ncs.nextbus.core.model.RouteStatus
import com.ncs.nextbus.core.model.ServiceAlert
import kotlin.math.roundToInt

/** Headline numbers for the control room, computed from what is on the feed right now. */
data class FleetAnalytics(
    val busesOnFeed: Int,
    val reporting: Int,
    val stale: Int,
    val offline: Int,
    /** Share of reporting buses running less than [LiveBus.DELAY_THRESHOLD_MINUTES] late; null with no buses. */
    val onTimePercent: Int?,
    val averageDelayMinutes: Double?,
    val delayReports24h: Int,
    val reportsByReason: Map<DelayReason, Int>,
    val mostDelayedRouteId: String?,
    val activeAlerts: Int,
    val suspendedRoutes: Int,
) {
    companion object {
        private const val DAY_MILLIS = 24 * 60 * 60_000L

        fun compute(
            buses: List<LiveBus>,
            delays: List<DelayReport>,
            alerts: List<ServiceAlert>,
            statuses: Collection<RouteStatus>,
            nowMillis: Long,
        ): FleetAnalytics {
            val byFreshness = buses.groupingBy { it.freshness }.eachCount()
            val reporting = buses.filter { it.freshness != Freshness.OFFLINE }
            val recent = delays.filter { nowMillis - it.reportedAtMillis in 0..DAY_MILLIS }
            return FleetAnalytics(
                busesOnFeed = buses.size,
                reporting = byFreshness[Freshness.LIVE] ?: 0,
                stale = byFreshness[Freshness.STALE] ?: 0,
                offline = byFreshness[Freshness.OFFLINE] ?: 0,
                onTimePercent = if (reporting.isEmpty()) null else (reporting.count { !it.isDelayed } * 100.0 / reporting.size).roundToInt(),
                averageDelayMinutes = reporting.takeIf { it.isNotEmpty() }?.map { it.delayMinutes }?.average(),
                delayReports24h = recent.size,
                reportsByReason = DelayReason.entries.associateWith { reason -> recent.count { it.reason == reason } },
                mostDelayedRouteId = reporting.filter { it.isDelayed }
                    .groupBy { it.route.id }
                    .maxByOrNull { (_, list) -> list.sumOf { it.delayMinutes } }
                    ?.key,
                activeAlerts = alerts.count { it.isActive },
                suspendedRoutes = statuses.count { it.suspended },
            )
        }
    }
}
