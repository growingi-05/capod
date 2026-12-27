package eu.darken.capod.monitor.ui

import eu.darken.capod.monitor.core.PodDevice
import eu.darken.capod.monitor.ui.LiveMetric.Kind
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import testhelpers.BaseTest

class LiveMetricsTest : BaseTest() {

    private fun earbuds(left: Float?, right: Float?, case: Float? = 0.9f, leftCharging: Boolean = false) = mockk<PodDevice> {
        every { hasDualPods } returns true
        every { hasCase } returns true
        every { batteryLeft } returns (left ?: -1f)
        every { batteryRight } returns (right ?: -1f)
        every { batteryCase } returns (case ?: -1f)
        every { isLeftPodCharging } returns leftCharging
        every { isRightPodCharging } returns false
        every { isCaseCharging } returns false
    }

    @Test
    fun `the heart rate comes first and pushes out the case`() {
        val metrics = earbuds(0.8f, 0.7f).liveMetrics(bpm = 72)
        metrics.map { it.kind to it.value } shouldContainExactly listOf(
            Kind.HEART_RATE to 72, Kind.LEFT to 80, Kind.RIGHT to 70,
        )
        metrics.criticalMetric()?.kind shouldBe Kind.HEART_RATE
    }

    @Test
    fun `without heart rate the status bar shows the lower earbud, not the case`() {
        val metrics = earbuds(0.8f, 0.7f, case = 0.1f).liveMetrics(bpm = null)
        metrics.map { it.kind } shouldContainExactly listOf(Kind.LEFT, Kind.RIGHT, Kind.CASE)
        metrics.criticalMetric()?.kind shouldBe Kind.RIGHT
    }

    @Test
    fun `a charging earbud is not the critical one`() {
        earbuds(0.2f, 0.7f, leftCharging = true).liveMetrics(bpm = null).criticalMetric()?.kind shouldBe Kind.RIGHT
    }

    @Test
    fun `unknown levels are left out`() {
        earbuds(null, null, case = null).liveMetrics(bpm = null).shouldBeEmpty()
    }
}
