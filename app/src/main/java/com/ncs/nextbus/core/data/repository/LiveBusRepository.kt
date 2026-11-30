package com.ncs.nextbus.core.data.repository

import com.ncs.nextbus.core.common.DefaultDispatcher
import com.ncs.nextbus.core.common.GeoMath
import com.ncs.nextbus.core.common.PolylineMeasure
import com.ncs.nextbus.core.common.SimulationClock
import com.ncs.nextbus.core.common.TimeSource
import com.ncs.nextbus.core.data.ops.OperationsStore
import com.ncs.nextbus.core.data.simulator.BusSimulator
import com.ncs.nextbus.core.model.Bus
import com.ncs.nextbus.core.model.BusActivity
import com.ncs.nextbus.core.model.DataMode
import com.ncs.nextbus.core.model.DelayReport
import com.ncs.nextbus.core.model.Direction
import com.ncs.nextbus.core.model.DriverContact
import com.ncs.nextbus.core.model.LiveBus
import com.ncs.nextbus.core.model.LocationFix
import com.ncs.nextbus.core.model.ReportedDelay
import com.ncs.nextbus.core.model.Route
import com.ncs.nextbus.core.model.ServiceRun
import com.ncs.nextbus.core.model.StaffAccount
import com.ncs.nextbus.core.model.StopPrediction
import com.ncs.nextbus.core.model.TransitNetwork
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Real-time vehicle positions and stop predictions, shaped like a GTFS-realtime feed
 * (vehicle positions + trip updates). Swap the implementation to plug in a real backend.
 */
interface LiveBusRepository {
    /** Every bus currently on the feed, refreshed continuously while collected. */
    val liveBuses: Flow<List<LiveBus>>

    fun observeBus(busId: String): Flow<LiveBus?> =
        liveBuses.map { buses -> buses.firstOrNull { it.bus.id == busId } }.distinctUntilChanged()
}

/** Published timetable. */
interface ScheduleRepository {
    /** "Now" on the clock the timetable is shown against (accelerated in fast demo mode). */
    fun feedNowMillis(): Long

    suspend fun scheduledArrivals(
        routeId: String,
        stopIndex: Int,
        direction: Direction,
        fromMillis: Long,
        count: Int,
    ): List<Long>
}

/**
 * Chooses the feed by data mode:
 * - **Demo**: the on-device simulator, at 1x or 30x, every bus marked [LiveBus.isSimulated].
 *   Suspended routes are taken off the feed. Delays reported on demo service runs are added on top.
 * - **Live**: only buses with an active Live service run, positioned from the driver's GPS. Nothing
 *   simulated ever appears in this mode.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class ModeAwareLiveBusRepository @Inject constructor(
    private val transitRepository: TransitRepository,
    private val appModeRepository: AppModeRepository,
    private val store: OperationsStore,
    private val simulationClock: SimulationClock,
    private val timeSource: TimeSource,
    @param:DefaultDispatcher private val defaultDispatcher: CoroutineDispatcher,
) : LiveBusRepository, ScheduleRepository {

    private val ticker: Flow<Unit> = flow {
        while (true) {
            emit(Unit)
            delay(TICK_MILLIS)
        }
    }

    override val liveBuses: Flow<List<LiveBus>> =
        combine(transitRepository.observeNetwork(), appModeRepository.appMode) { network, mode -> network to mode }
            .flatMapLatest { (network, mode) ->
                when (mode.dataMode) {
                    DataMode.DEMO -> {
                        simulationClock.setFactor(mode.simulationSpeed.factor)
                        demoFeed(network)
                    }
                    DataMode.LIVE -> {
                        simulationClock.reset()
                        liveFeed(network)
                    }
                }
            }
            .flowOn(defaultDispatcher)

    private fun demoFeed(network: TransitNetwork): Flow<List<LiveBus>> {
        val simulator = BusSimulator(network)
        return combine(
            ticker,
            store.observeRouteStatuses(DataMode.DEMO),
            store.observeActiveRuns(DataMode.DEMO),
            store.observeDelaysOfActiveRuns(DataMode.DEMO),
            store.observeConsentingStaff(),
        ) { _, statuses, runs, delays, consenting ->
            val now = simulationClock.nowMillis()
            val suspended = statuses.filter { it.suspended }.map { it.routeId }.toSet()
            val runsByBus = runs.associateBy { it.busId }
            val latestDelay = latestDelayByRun(delays)
            val contacts = consenting.associateBy { it.id }
            simulator.snapshot(now)
                .filter { it.route.id !in suspended }
                .map { bus ->
                    val run = runsByBus[bus.bus.id]
                    LiveFeedRules.applyReportedDelay(bus.copy(feedTimeMillis = now), run?.let { latestDelay[it.id] })
                        .copy(driverContact = run?.let { contacts[it.driverId]?.toContact() })
                }
        }
    }

    private fun liveFeed(network: TransitNetwork): Flow<List<LiveBus>> = combine(
        ticker,
        store.observeActiveRuns(DataMode.LIVE),
        store.observeLatestFixes(DataMode.LIVE),
        store.observeDelaysOfActiveRuns(DataMode.LIVE),
        store.observeConsentingStaff(),
    ) { _, runs, fixes, delays, consenting ->
        val now = timeSource.nowMillis()
        val latestDelay = latestDelayByRun(delays)
        val contacts = consenting.associateBy { it.id }
        runs.mapNotNull { run ->
            val bus = network.busesById[run.busId] ?: return@mapNotNull null
            val route = network.routesById[run.routeId] ?: return@mapNotNull null
            val fix = fixes[run.id] ?: return@mapNotNull null
            LiveFeedRules.project(route, bus, run, fix, latestDelay[run.id], now)
                .copy(driverContact = contacts[run.driverId]?.toContact())
        }
    }

    private fun latestDelayByRun(delays: List<DelayReport>): Map<String, DelayReport> =
        delays.groupBy { it.runId }.mapValues { (_, list) -> list.maxBy { it.reportedAtMillis } }

    private fun StaffAccount.toContact() = DriverContact(displayName, phone)

    override fun feedNowMillis(): Long = simulationClock.nowMillis()

    override suspend fun scheduledArrivals(
        routeId: String,
        stopIndex: Int,
        direction: Direction,
        fromMillis: Long,
        count: Int,
    ): List<Long> = withContext(defaultDispatcher) {
        BusSimulator(transitRepository.getNetwork()).scheduledArrivals(routeId, stopIndex, direction, fromMillis, count)
    }

    companion object {
        const val TICK_MILLIS = 1_000L
    }
}

/** Pure rules for turning operational data into feed entries. */
object LiveFeedRules {
    /** A bus within this distance of a stop, and nearly stationary, counts as at the stop. */
    const val AT_STOP_METERS = 40.0
    const val STATIONARY_MPS = 1.0

    /** Adds a driver-reported delay on top of whatever the bus was already predicted to do. */
    fun applyReportedDelay(bus: LiveBus, report: DelayReport?): LiveBus {
        if (report == null) return bus
        val extraSeconds = report.minutes * 60
        return bus.copy(
            delayMinutes = bus.delayMinutes + report.minutes,
            predictions = bus.predictions.map { it.copy(etaSeconds = it.etaSeconds + extraSeconds) },
            reportedDelay = ReportedDelay(report.minutes, report.reason, report.reportedAtMillis),
        )
    }

    /**
     * Places a GPS fix on the route and predicts the stops still ahead in the run's direction from the
     * timetable's segment times, plus any reported delay.
     */
    fun project(
        route: Route,
        bus: Bus,
        run: ServiceRun,
        fix: LocationFix,
        delay: DelayReport?,
        nowMillis: Long,
    ): LiveBus {
        val measure = PolylineMeasure(route.path)
        val along = measure.project(fix.point)
        val stops = route.stops
        val direction = run.direction

        val nextIndex = if (direction == Direction.OUTBOUND) {
            stops.indexOfFirst { it.distanceFromStartMeters >= along - AT_STOP_METERS }.takeIf { it >= 0 } ?: stops.lastIndex
        } else {
            stops.indexOfLast { it.distanceFromStartMeters <= along + AT_STOP_METERS }.takeIf { it >= 0 } ?: 0
        }
        val minutesHere = scheduledMinutesAt(route, along)
        val ahead = if (direction == Direction.OUTBOUND) nextIndex..stops.lastIndex else nextIndex downTo 0
        val agedSeconds = ((nowMillis - fix.recordedAtMillis) / 1000).toInt().coerceAtLeast(0)
        val predictions = ahead.map { index ->
            val stop = stops[index]
            val eta = (abs(stop.minutesFromStart - minutesHere) * 60).roundToInt() - agedSeconds
            StopPrediction(stop.stop.id, index, direction, max(0, eta))
        }

        val speed = fix.speedMetersPerSecond ?: 0f
        val nearStop = stops.any { GeoMath.distanceMeters(it.stop.location, fix.point) <= AT_STOP_METERS }
        val forwardBearing = measure.bearingAt(along)
        val bus0 = LiveBus(
            bus = bus,
            route = route,
            position = fix.point,
            bearingDegrees = fix.bearingDegrees
                ?: if (direction == Direction.OUTBOUND) forwardBearing else (forwardBearing + 180f) % 360f,
            speedKmh = speed * 3.6,
            direction = direction,
            activity = if (speed < STATIONARY_MPS && nearStop) BusActivity.AT_STOP else BusActivity.MOVING,
            distanceAlongRouteMeters = along,
            nextStopIndex = nextIndex,
            delayMinutes = 0,
            lastUpdatedMillis = fix.recordedAtMillis,
            predictions = predictions,
            isSimulated = false,
            feedTimeMillis = nowMillis,
            speedKnown = fix.speedMetersPerSecond != null,
        )
        return applyReportedDelay(bus0, delay)
    }

    /** Timetable minutes at a distance along the route, interpolated between stops. */
    fun scheduledMinutesAt(route: Route, distanceMeters: Double): Double {
        val stops = route.stops
        if (distanceMeters <= stops.first().distanceFromStartMeters) return stops.first().minutesFromStart
        for (i in 0 until stops.lastIndex) {
            val a = stops[i]
            val b = stops[i + 1]
            if (distanceMeters <= b.distanceFromStartMeters) {
                val span = b.distanceFromStartMeters - a.distanceFromStartMeters
                val f = if (span <= 0) 0.0 else (distanceMeters - a.distanceFromStartMeters) / span
                return a.minutesFromStart + (b.minutesFromStart - a.minutesFromStart) * f
            }
        }
        return stops.last().minutesFromStart
    }
}
