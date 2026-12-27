package eu.darken.capod.casefinder.core

import eu.darken.capod.common.fromHex
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import testhelpers.BaseTest

class BroadcastCensusTest : BaseTest() {

    private val caseFrame = "07 11 06".fromHex() + ByteArray(16)

    @Test
    fun `frames are tallied by type and prefix, strongest first`() {
        val census = BroadcastCensus()

        census.record("10 02 0B 00".fromHex(), rssi = -70, isConnectable = false)
        census.record(caseFrame, rssi = -45, isConnectable = true)
        census.record(caseFrame, rssi = -40, isConnectable = false)

        census.summary() shouldBe listOf(
            "07/06 len=17: 2x, best -40 dBm, connectable",
            "10 len=2: 1x, best -70 dBm, not connectable",
        )
    }

    @Test
    fun `every frame of a broadcast is counted`() {
        val census = BroadcastCensus()

        census.record("10 02 0B 00".fromHex() + caseFrame, rssi = -50, isConnectable = false)

        census.summary().size shouldBe 2
    }

    @Test
    fun `the summary is capped and can be cleared`() {
        val census = BroadcastCensus()
        (1..20).forEach { type -> census.record(byteArrayOf(type.toByte(), 0x00), rssi = -type, isConnectable = false) }

        census.summary(limit = 3) shouldBe listOf(
            "01 len=0: 1x, best -1 dBm, not connectable",
            "02 len=0: 1x, best -2 dBm, not connectable",
            "03 len=0: 1x, best -3 dBm, not connectable",
        )

        census.clear()
        census.summary().shouldBeEmpty()
    }

    @Test
    fun `the latest distinct case broadcasts are kept as received`() {
        val census = BroadcastCensus()

        census.record("10 02 0B 00".fromHex(), rssi = -70, isConnectable = false)
        repeat(2) { census.record(caseFrame, rssi = -45, isConnectable = true) }
        (1..6).forEach { census.record(caseFrame + byteArrayOf(it.toByte(), 0x00), rssi = -45, isConnectable = true) }

        census.caseSamples().size shouldBe 5
        census.caseSamples().first() shouldBe "07 11 06 " + List(16) { "00" }.joinToString(" ") + " 02 00"

        census.clear()
        census.caseSamples().shouldBeEmpty()
    }
}
