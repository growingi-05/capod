package eu.darken.capod.casefinder.core

import eu.darken.capod.common.fromHex
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import testhelpers.BaseTest

class SoundResponseTest : BaseTest() {

    @Test
    fun `a bare command response is read`() {
        val accepted = SoundResponse.parse("02 03 00 03 00 00".fromHex())
        accepted shouldBe SoundResponse.Parsed.CommandResponse(command = 0x0300, status = 0x0000)
        (accepted as SoundResponse.Parsed.CommandResponse).isSuccess shouldBe true

        val refused = SoundResponse.parse("02 03 00 03 01 00".fromHex())
        refused shouldBe SoundResponse.Parsed.CommandResponse(command = 0x0300, status = 0x0001)
        (refused as SoundResponse.Parsed.CommandResponse).isSuccess shouldBe false
        refused.statusLabel shouldBe "invalid state"
    }

    @Test
    fun `a command response behind a fragment header is read`() {
        val refused = SoundResponse.parse("01 02 03 00 03 FF FF".fromHex())

        refused shouldBe SoundResponse.Parsed.CommandResponse(command = 0x0300, status = 0xFFFF)
        (refused as SoundResponse.Parsed.CommandResponse).statusLabel shouldBe "invalid command"
    }

    @Test
    fun `the end of a sound is read with and without header`() {
        SoundResponse.parse("03 03".fromHex()) shouldBe SoundResponse.Parsed.SoundCompleted
        SoundResponse.parse("01 03 03".fromHex()) shouldBe SoundResponse.Parsed.SoundCompleted
    }

    @Test
    fun `anything else is not a response`() {
        SoundResponse.parse(ByteArray(0)).shouldBeNull()
        SoundResponse.parse("02".fromHex()).shouldBeNull()
        SoundResponse.parse("02 03 00".fromHex()).shouldBeNull()
        SoundResponse.parse("AA BB CC".fromHex()).shouldBeNull()
    }
}
