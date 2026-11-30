package com.ncs.nextbus.core.model

enum class BusActivity {
    /** Waiting at a terminus before the next run. */
    LAYOVER,

    /** Stopped at an intermediate stop to board passengers. */
    AT_STOP,
    MOVING,
}

/** Predicted arrival of one bus at one stop, in one direction. */
data class StopPrediction(
    val stopId: String,
    val stopIndex: Int,
    val direction: Direction,
    val etaSeconds: Int,
)

/** A real-time snapshot of a bus: where it is now and when it will reach each stop. */
data class LiveBus(
    val bus: Bus,
    val route: Route,
    val position: GeoPoint,
    val bearingDegrees: Float,
    val speedKmh: Double,
    val direction: Direction,
    val activity: BusActivity,
    /** Distance from the route's first stop, measured along the route path. */
    val distanceAlongRouteMeters: Double,
    /** The stop the bus is at or heading to next. */
    val nextStopIndex: Int,
    val delayMinutes: Int,
    val lastUpdatedMillis: Long,
    val predictions: List<StopPrediction>,
    /**
     * True for buses produced by the on-device simulator (Demo mode). Simulated buses must never be
     * presented as live operational data.
     */
    val isSimulated: Boolean = true,
    /** The feed's clock when this snapshot was taken (accelerated in Demo mode at 30x). */
    val feedTimeMillis: Long = lastUpdatedMillis,
    /** The latest delay reported by this bus's driver for the current service run, if any. */
    val reportedDelay: ReportedDelay? = null,
    /** Present only when the driver of the current service run has consented to share it. */
    val driverContact: DriverContact? = null,
    /** False when the GPS fix carried no speed, so [speedKmh] is not a measurement. */
    val speedKnown: Boolean = true,
) {
    val nextStop: RouteStop get() = route.stops[nextStopIndex]

    /** How old the last position report was when this snapshot was taken. */
    val reportAgeMillis: Long get() = (feedTimeMillis - lastUpdatedMillis).coerceAtLeast(0)

    val freshness: Freshness get() = Freshness.of(lastUpdatedMillis, feedTimeMillis)
    val headsign: Stop get() = route.headsign(direction)
    val isDelayed: Boolean get() = delayMinutes >= DELAY_THRESHOLD_MINUTES

    fun etaSecondsTo(stopId: String, direction: Direction): Int? =
        predictions.firstOrNull { it.stopId == stopId && it.direction == direction }?.etaSeconds

    /** Predictions for the stops still ahead on the current run, in travel order. */
    fun upcomingStops(): List<StopPrediction> {
        val ahead = if (direction == Direction.OUTBOUND) {
            nextStopIndex..route.stops.lastIndex
        } else {
            nextStopIndex downTo 0
        }
        val byIndex = predictions.filter { it.direction == direction }.associateBy { it.stopIndex }
        return ahead.mapNotNull { byIndex[it] }
    }

    companion object {
        const val DELAY_THRESHOLD_MINUTES = 2
    }
}

/** How recent a bus's last position report is. */
enum class Freshness {
    LIVE,
    STALE,
    OFFLINE;

    companion object {
        const val LIVE_WINDOW_MILLIS = 45_000L
        const val OFFLINE_AFTER_MILLIS = 5 * 60_000L

        fun of(lastUpdatedMillis: Long, nowMillis: Long): Freshness {
            val age = nowMillis - lastUpdatedMillis
            return when {
                age < LIVE_WINDOW_MILLIS -> LIVE
                age < OFFLINE_AFTER_MILLIS -> STALE
                else -> OFFLINE
            }
        }
    }
}

/** A delay a driver reported for their current run. */
data class ReportedDelay(val minutes: Int, val reason: DelayReason, val reportedAtMillis: Long)

/** Driver contact details, only ever attached when the driver opted in to sharing them in SOS messages. */
data class DriverContact(val name: String, val phone: String)
