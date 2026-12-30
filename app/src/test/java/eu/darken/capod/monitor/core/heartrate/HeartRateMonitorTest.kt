package eu.darken.capod.monitor.core.heartrate

import eu.darken.capod.monitor.core.DeviceMonitor
import eu.darken.capod.monitor.core.PodDevice
import eu.darken.capod.monitor.core.heartrate.HeartRateMonitor.State
import eu.darken.capod.pods.core.apple.aap.AapConnectionManager
import eu.darken.capod.pods.core.apple.aap.AapPodState
import eu.darken.capod.pods.core.apple.aap.protocol.AapCommand
import eu.darken.capod.pods.core.apple.aap.protocol.AapSetting
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import testhelpers.BaseTest
import testhelpers.TestTimeSource
import java.time.Duration

class HeartRateMonitorTest : BaseTest() {

    private val address = "AA:AA:AA:AA:AA:AA"
    private val timeSource = TestTimeSource()
    private val states = MutableStateFlow(mapOf(address to aapState()))
    private val sent = mutableListOf<Pair<AapCommand, Long?>>()

    private val aapManager = mockk<AapConnectionManager> {
        every { allStates } returns states
        coEvery { sendCommand(any(), any(), any()) } answers { sent += secondArg<AapCommand>() to thirdArg<Long?>() }
    }
    private val deviceMonitor = mockk<DeviceMonitor> {
        every { devices } returns states.map { all ->
            listOf(PodDevice(profileId = "profile", ble = null, aap = all[address], profileAddress = address))
        }
    }
    private val recorder = mockk<HealthConnectRecorder>(relaxed = true)

    private val monitor = HeartRateMonitor(deviceMonitor, aapManager, timeSource, recorder)

    private fun aapState(
        serviceId: Int? = 20,
        sessionId: Long = 1,
        worn: AapSetting.EarDetection.PodPlacement = AapSetting.EarDetection.PodPlacement.IN_EAR,
    ) = AapPodState(
        connectionState = AapPodState.ConnectionState.READY,
        sessionId = sessionId,
        heartRateServiceId = serviceId,
        settings = mapOf(AapSetting.EarDetection::class to AapSetting.EarDetection(worn, worn)),
    )

    private fun reading(bpm: Int, at: java.time.Instant = timeSource.now()) {
        states.value = states.value.mapValues { (_, state) ->
            state.copy(heartRate = AapPodState.HeartRateReading(bpm, at))
        }
    }

    private fun TestScope.settledReading(bpm: Int) = repeat(HeartRateSettling.AGREEING_READINGS) {
        timeSource.advanceBy(Duration.ofSeconds(1))
        reading(bpm)
        runCurrent()
    }

    private fun streamCommands() = sent.mapNotNull { (it.first as? AapCommand.HeartRateStream)?.start }

    private fun runMonitorTest(block: suspend TestScope.(MutableList<State>, () -> Unit) -> Unit) =
        runTest(UnconfinedTestDispatcher()) {
            val seen = mutableListOf<State>()
            val job = launch { monitor.measure("profile").collect { seen += it } }
            runCurrent()
            block(seen) { job.cancel() }
            job.cancel()
        }

    @Test
    fun `streams while collected and stops afterwards`() = runMonitorTest { seen, stop ->
        streamCommands() shouldContainExactly listOf(true)
        settledReading(72)
        seen.map { (it as? State.Reading)?.bpm } shouldContainExactly listOf(null, 72)

        stop()
        runCurrent()
        streamCommands() shouldContainExactly listOf(true, false)
        sent.all { it.second == 1L } shouldBe true
    }

    @Test
    fun `a value from an earlier measurement is not shown`() {
        reading(99, at = timeSource.now().minus(Duration.ofMinutes(1)))
        runMonitorTest { seen, _ -> seen shouldContainExactly listOf(State.Measuring) }
    }

    @Test
    fun `an old value is dropped and the stream is requested again`() = runMonitorTest { seen, _ ->
        settledReading(72)
        seen.last() shouldBe State.Reading(72, timeSource.now())
        advanceTimeBy(HeartRateMonitor.STALE_MS + 1)
        seen.last() shouldBe State.Measuring
        advanceTimeBy(HeartRateMonitor.RETRY_MS + 1)
        streamCommands() shouldContainExactly listOf(true, true)
    }

    @Test
    fun `explains why nothing can be measured`() = runMonitorTest { seen, _ ->
        states.value = mapOf(address to aapState(serviceId = null))
        runCurrent()
        seen.last() shouldBe State.NoSensor
        states.value = mapOf(address to aapState(worn = AapSetting.EarDetection.PodPlacement.IN_CASE))
        runCurrent()
        seen.last() shouldBe State.NotWorn
        states.value = emptyMap()
        runCurrent()
        seen.last() shouldBe State.NotConnected
        streamCommands() shouldContainExactly listOf(true, false)
    }

    @Test
    fun `a new session gets its own stream`() = runMonitorTest { _, _ ->
        states.value = mapOf(address to aapState(sessionId = 2, serviceId = 21))
        runCurrent()
        sent.filter { (it.first as AapCommand.HeartRateStream).start }.map { it.second } shouldContainExactly listOf(1L, 2L)
    }

    @Test
    fun `the sensor stops with the last of two measurements`() = runMonitorTest { _, stop ->
        val second = launch { monitor.measure("profile").collect { } }
        runCurrent()
        stop()
        runCurrent()
        streamCommands() shouldContainExactly listOf(true, true)
        second.cancel()
        runCurrent()
        streamCommands() shouldContainExactly listOf(true, true, false)
    }

    @Test
    fun `the high values at the start are not shown`() = runMonitorTest { seen, _ ->
        listOf(169, 149, 90, 85, 84, 85, 84).forEach {
            timeSource.advanceBy(Duration.ofSeconds(1))
            reading(it)
            runCurrent()
        }
        seen.map { (it as? State.Reading)?.bpm } shouldContainExactly listOf(null, 85, 84)
    }
}
