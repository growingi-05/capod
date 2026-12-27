package eu.darken.capod.main.ui.heartrate

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import testhelpers.BaseTest
import java.time.Instant

class HeartRateHistoryTest : BaseTest() {

    private fun point(bpm: Int, second: Long) = HeartRateHistory.Point(bpm, Instant.ofEpochSecond(second))

    @Test
    fun `statistics cover the whole visit while the chart keeps two minutes`() {
        val history = HeartRateHistory()
            .plus(point(60, 0))
            .plus(point(90, 100))
            .plus(point(81, 200))
        history.recent.map { it.bpm } shouldBe listOf(90, 81)
        history.min shouldBe 60
        history.max shouldBe 90
        history.average shouldBe 77
    }

    @Test
    fun `the same reading counts once`() {
        val history = HeartRateHistory().plus(point(60, 1)).plus(point(60, 1))
        history.count shouldBe 1
    }

    @Test
    fun `no readings, no statistics`() {
        HeartRateHistory().average shouldBe null
    }
}
