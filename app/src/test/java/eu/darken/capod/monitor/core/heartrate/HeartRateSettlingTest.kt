package eu.darken.capod.monitor.core.heartrate

import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test
import testhelpers.BaseTest
import java.time.Instant

class HeartRateSettlingTest : BaseTest() {

    private val settling = HeartRateSettling()

    /** One reading a second, returns those that are shown. */
    private fun shown(vararg bpm: Int, from: Long = 0) = bpm.filterIndexed { index, value ->
        settling.isSettled(value, Instant.ofEpochSecond(from + index))
    }

    @Test
    fun `the high start is held back`() {
        shown(169, 149, 90, 85, 84, 85, 84, 84) shouldContainExactly listOf(85, 84, 84)
    }

    @Test
    fun `a real high pulse is shown`() {
        shown(168, 169, 170, 169, 171) shouldContainExactly listOf(169, 171)
    }

    @Test
    fun `once settled, a rising pulse stays visible`() {
        shown(80, 80, 80, 80, 95, 120) shouldContainExactly listOf(80, 95, 120)
    }

    @Test
    fun `readings that never agree are shown after the wait`() {
        val restless = IntArray(17) { if (it % 2 == 0) 80 else 100 }
        shown(*restless) shouldContainExactly listOf(100, 80)
    }

    @Test
    fun `settles again after a gap`() {
        shown(80, 80, 80, 80)
        shown(169, 120, 82, 81, 81, 80, from = 60) shouldContainExactly listOf(80)
    }
}
