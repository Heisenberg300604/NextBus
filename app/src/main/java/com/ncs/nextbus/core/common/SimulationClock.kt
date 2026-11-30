package com.ncs.nextbus.core.common

import javax.inject.Inject
import javax.inject.Singleton

/**
 * The clock the demo simulator runs on. At [factor] 1 it is wall-clock time; at 30 a simulated minute
 * passes every two real seconds. Changing the factor keeps simulated time continuous.
 */
@Singleton
class SimulationClock @Inject constructor(private val timeSource: TimeSource) : TimeSource {
    private var anchorReal = timeSource.nowMillis()
    private var anchorSimulated = anchorReal
    private var factor = 1

    @Synchronized
    override fun nowMillis(): Long = anchorSimulated + (timeSource.nowMillis() - anchorReal) * factor

    @Synchronized
    fun setFactor(newFactor: Int) {
        if (newFactor == factor) return
        val now = nowMillis()
        anchorReal = timeSource.nowMillis()
        anchorSimulated = now
        factor = newFactor.coerceAtLeast(1)
    }

    /** Returns to wall-clock time (used when leaving Demo mode). */
    @Synchronized
    fun reset() {
        anchorReal = timeSource.nowMillis()
        anchorSimulated = anchorReal
        factor = 1
    }
}
