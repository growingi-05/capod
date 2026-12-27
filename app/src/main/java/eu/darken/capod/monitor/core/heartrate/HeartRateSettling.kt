package eu.darken.capod.monitor.core.heartrate

import java.time.Duration
import java.time.Instant

/**
 * The sensor starts with a guess far off the real value (169 for a pulse of 85) and needs a few readings, about one a
 * second, to find the pulse. Those are held back until consecutive readings agree with each other.
 */
internal class HeartRateSettling {

    private val window = ArrayDeque<Int>()
    private var startedAt: Instant? = null
    private var lastAt: Instant? = null
    private var settled = false

    fun isSettled(bpm: Int, at: Instant): Boolean {
        // After a gap the sensor has to find the pulse again.
        if (lastAt?.let { Duration.between(it, at) > MAX_GAP } == true) reset()
        lastAt = at
        if (settled) return true

        val start = startedAt ?: at.also { startedAt = it }
        window.addLast(bpm)
        if (window.size > AGREEING_READINGS) window.removeFirst()

        val agrees = window.size == AGREEING_READINGS && window.max() - window.min() <= MAX_SPREAD_BPM
        // A pulse that really changes this fast must not stay hidden.
        settled = agrees || Duration.between(start, at) >= MAX_WAIT
        return settled
    }

    private fun reset() {
        window.clear()
        startedAt = null
        settled = false
    }

    companion object {
        internal const val AGREEING_READINGS = 4
        internal const val MAX_SPREAD_BPM = 6
        internal val MAX_WAIT: Duration = Duration.ofSeconds(15)
        internal val MAX_GAP: Duration = Duration.ofMillis(HeartRateMonitor.STALE_MS)
    }
}
