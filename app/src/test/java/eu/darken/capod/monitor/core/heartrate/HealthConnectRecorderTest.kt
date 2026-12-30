package eu.darken.capod.monitor.core.heartrate

import android.content.Context
import android.content.pm.PackageManager
import android.health.connect.HealthConnectManager
import android.health.connect.datatypes.HeartRateRecord
import android.health.connect.datatypes.Record
import eu.darken.capod.main.core.GeneralSettings
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import testhelpers.BaseTest
import testhelpers.TestApplication
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApplication::class)
class HealthConnectRecorderTest : BaseTest() {

    private val saved = mutableListOf<Record>()
    private val manager = mockk<HealthConnectManager> {
        every { insertRecords(any(), any(), any()) } answers { saved += firstArg<List<Record>>() }
    }
    private val context = mockk<Context> {
        every { getSystemService(HealthConnectManager::class.java) } returns manager
        every { checkSelfPermission(HealthConnectRecorder.PERMISSION) } returns PackageManager.PERMISSION_GRANTED
    }
    private val start = Instant.parse("2026-12-30T10:00:00Z")

    private fun settings(isOn: Boolean) = mockk<GeneralSettings> {
        every { isHealthConnectEnabled } returns mockk { every { flow } returns flowOf(isOn) }
    }

    @Test
    fun `a minute of readings is one record`() = runTest {
        val recorder = HealthConnectRecorder(context, backgroundScope, settings(true))
        // Twice, as from the screen and the tile
        repeat(2) { (0L until 30L).forEach { recorder.add(70 + it.toInt(), start.plusSeconds(it)) } }
        advanceTimeBy(HealthConnectRecorder.BATCH_MS + 1)
        val record = saved.single() as HeartRateRecord
        record.samples.map { it.beatsPerMinute } shouldBe (70L until 100L).toList()
        record.startTime shouldBe start

        recorder.add(80, start.plusSeconds(90))
        advanceTimeBy(HealthConnectRecorder.BATCH_MS + 1)
        saved.size shouldBe 2
    }

    @Test
    fun `nothing is saved unless the user wants it`() = runTest {
        val recorder = HealthConnectRecorder(context, backgroundScope, settings(false))
        recorder.add(70, start)
        advanceTimeBy(HealthConnectRecorder.BATCH_MS + 1)
        verify(exactly = 0) { manager.insertRecords(any(), any(), any()) }
    }
}
