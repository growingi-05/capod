package eu.darken.capod.casefinder.core

import eu.darken.capod.common.fromHex
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import testhelpers.BaseTest
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

class AppleBeaconParserTest : BaseTest() {

    private val key = "00 11 22 33 44 55 66 77 88 99 AA BB CC DD EE FF".fromHex()
    private val mine = CaseKey(profileId = "mine", label = "My AirPods", key = key)
    private val theirs = CaseKey(
        profileId = "theirs",
        label = "Other AirPods",
        key = "FF EE DD CC BB AA 99 88 77 66 55 44 33 22 11 00".fromHex(),
    )

    // Case 64% and charging, left pod unknown, right pod 100%.
    private val plaintext = "01 20 00 C0 FF 64 00 00 00 00 00 00 00 00 00 00".fromHex()

    private fun caseFrame(plain: ByteArray = plaintext, length: Int = 0x11): ByteArray {
        val block = Cipher.getInstance("AES/ECB/NoPadding")
            .apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }
            .doFinal(plain)
        return byteArrayOf(0x07, length.toByte(), 0x06) + block
    }

    @Test
    fun `a case broadcast is recognised by the profile key`() {
        val beacon = AppleBeaconParser.case(caseFrame(), listOf(theirs, mine))

        beacon shouldBe CaseBeacon(
            profileId = "mine",
            label = "My AirPods",
            case = BatteryReading(percent = 64, isCharging = true),
            left = null,
            right = BatteryReading(percent = 100, isCharging = false),
        )
    }

    @Test
    fun `somebody else's case is seen but not claimed`() {
        AppleBeaconParser.case(caseFrame(), listOf(theirs)).shouldBeNull()
        AppleBeaconParser.case(caseFrame(), emptyList()).shouldBeNull()
        AppleBeaconParser.hasCaseFrame(caseFrame()) shouldBe true
    }

    @Test
    fun `flags in the length byte don't break the framing`() {
        AppleBeaconParser.case(caseFrame(length = 0x51), listOf(mine))?.profileId shouldBe "mine"
    }

    @Test
    fun `a case frame is found behind another frame`() {
        val data = "10 02 0B 00".fromHex() + caseFrame()

        AppleBeaconParser.case(data, listOf(mine))?.profileId shouldBe "mine"
    }

    @Test
    fun `the pods' own status broadcast is not a case broadcast`() {
        val pods = "07 19 01 14 20 0B 77 8F 01 00 00".fromHex() + ByteArray(16)

        AppleBeaconParser.hasCaseFrame(pods) shouldBe false
        AppleBeaconParser.case(pods, listOf(mine)).shouldBeNull()
    }

    @Test
    fun `a block that decrypts to something else is rejected`() {
        val wrongMarker = "01 21 00 C0 FF 64 00 00 00 00 00 00 00 00 00 00".fromHex()
        val impossibleBattery = "01 20 00 C0 FF 65 00 00 00 00 00 00 00 00 00 00".fromHex()

        AppleBeaconParser.case(caseFrame(wrongMarker), listOf(mine)).shouldBeNull()
        AppleBeaconParser.case(caseFrame(impossibleBattery), listOf(mine)).shouldBeNull()
    }

    @Test
    fun `malformed input is ignored`() {
        AppleBeaconParser.frames(ByteArray(0)).shouldBeEmpty()
        AppleBeaconParser.hasCaseFrame("07 11 06 00 01".fromHex()) shouldBe false
        AppleBeaconParser.case(caseFrame(), listOf(CaseKey("short", "Short key", ByteArray(5)))).shouldBeNull()
    }

    @Test
    fun `the long find my broadcast means separated from the owner`() {
        val beacon = AppleBeaconParser.findMy("12 19 30".fromHex() + ByteArray(24))

        beacon shouldBe FindMyBeacon(status = 0x30, isSeparated = true)
        beacon?.deviceType shouldBe FindMyBeacon.DeviceType.AIRPODS
    }

    @Test
    fun `the short find my broadcast means the owner is near`() {
        val beacon = AppleBeaconParser.findMy("12 02 24 01".fromHex())

        beacon shouldBe FindMyBeacon(status = 0x24, isSeparated = false)
        beacon?.deviceType shouldBe FindMyBeacon.DeviceType.ACCESSORY
    }

    @Test
    fun `find my device types follow the status byte`() {
        AppleBeaconParser.findMy("12 02 10 01".fromHex())?.deviceType shouldBe FindMyBeacon.DeviceType.AIRTAG
        AppleBeaconParser.findMy("12 02 00 01".fromHex())?.deviceType shouldBe FindMyBeacon.DeviceType.APPLE_DEVICE
        AppleBeaconParser.findMy("12 00".fromHex()).shouldBeNull()
        AppleBeaconParser.findMy(caseFrame()).shouldBeNull()
    }
}
