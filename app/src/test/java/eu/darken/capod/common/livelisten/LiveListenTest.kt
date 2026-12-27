package eu.darken.capod.common.livelisten

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import testhelpers.BaseTest

class LiveListenTest : BaseTest() {

    @Test
    fun `amplifies up to the sample range and leaves the rest of the buffer alone`() {
        val samples = shortArrayOf(100, -100, 20_000, -20_000, 7)
        LiveListen.amplify(samples, count = 4, gain = 2f)
        samples.toList() shouldBe listOf<Short>(200, -200, Short.MAX_VALUE, Short.MIN_VALUE, 7)
    }
}
