package eu.darken.capod.monitor.core.heartrate

import eu.darken.capod.monitor.core.DeviceMonitor
import eu.darken.capod.monitor.core.PodDevice
import eu.darken.capod.monitor.core.heartrate.HeartRateMonitor.State
import eu.darken.capod.pods.core.apple.PodModel
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import testhelpers.BaseTest

class HeartRateTrackerTest : BaseTest() {

    private val primary = MutableStateFlow<PodDevice?>(
        PodDevice(profileId = "profile", ble = null, aap = null, profileModel = PodModel.AIRPODS_PRO3)
    )
    private val deviceMonitor = mockk<DeviceMonitor> { every { primaryDeviceByTier } returns primary }
    private val heartRateMonitor = mockk<HeartRateMonitor> {
        every { measure("profile") } returns flowOf(State.Measuring)
    }

    @Test
    fun `measures only while turned on`() = runTest(UnconfinedTestDispatcher()) {
        val tracker = HeartRateTracker(backgroundScope, deviceMonitor, heartRateMonitor)
        tracker.state.value shouldBe null
        tracker.setEnabled(true)
        tracker.state.value shouldBe State.Measuring
        tracker.setEnabled(false)
        tracker.state.value shouldBe null
    }

    @Test
    fun `turns itself off when the earbuds stay away`() = runTest(UnconfinedTestDispatcher()) {
        val tracker = HeartRateTracker(backgroundScope, deviceMonitor, heartRateMonitor)
        tracker.setEnabled(true)
        primary.value = null
        tracker.state.value shouldBe State.NotConnected
        advanceTimeBy(HeartRateTracker.DISCONNECT_TIMEOUT_MS + 1)
        tracker.state.value shouldBe null
    }
}
