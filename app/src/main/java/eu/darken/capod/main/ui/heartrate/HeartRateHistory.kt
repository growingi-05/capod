package eu.darken.capod.main.ui.heartrate

import java.time.Duration
import java.time.Instant

/** The readings of one visit to the screen. Not stored anywhere. */
data class HeartRateHistory(
    val recent: List<Point> = emptyList(),
    val count: Int = 0,
    val sum: Long = 0,
    val min: Int? = null,
    val max: Int? = null,
) {
    data class Point(val bpm: Int, val at: Instant)

    val average: Int? get() = if (count == 0) null else Math.round(sum.toDouble() / count).toInt()

    fun plus(point: Point): HeartRateHistory {
        if (recent.lastOrNull()?.at == point.at) return this
        return HeartRateHistory(
            recent = (recent + point).dropWhile { Duration.between(it.at, point.at) > WINDOW },
            count = count + 1,
            sum = sum + point.bpm,
            min = minOf(min ?: point.bpm, point.bpm),
            max = maxOf(max ?: point.bpm, point.bpm),
        )
    }

    companion object {
        val WINDOW: Duration = Duration.ofMinutes(2)
    }
}
