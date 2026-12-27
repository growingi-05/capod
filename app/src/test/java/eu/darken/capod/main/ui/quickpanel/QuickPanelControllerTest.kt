package eu.darken.capod.main.ui.quickpanel

import eu.darken.capod.common.MediaVolume
import eu.darken.capod.common.bluetooth.BluetoothManager2
import eu.darken.capod.common.bluetooth.NudgeAttemptResult
import eu.darken.capod.common.bluetooth.NudgeAvailability
import eu.darken.capod.common.bluetooth.NudgeCapabilityStore
import eu.darken.capod.common.upgrade.UpgradeRepo
import eu.darken.capod.main.ui.equalizer.EqPreset
import eu.darken.capod.main.ui.quickpanel.QuickControls.Control
import eu.darken.capod.main.ui.quickpanel.QuickPanelController.Event
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import testhelpers.BaseTest

class QuickPanelControllerTest : BaseTest() {

    private val address = "00:11:22:33:44:55"
    private val quickControls = mockk<QuickControls>(relaxed = true)
    private val bluetoothManager = mockk<BluetoothManager2>(relaxed = true)
    private val nudgeStore = mockk<NudgeCapabilityStore>(relaxed = true) {
        every { availability } returns MutableStateFlow(NudgeAvailability.AVAILABLE)
    }

    private fun controller(isPro: Boolean = true) = QuickPanelController(
        quickControls = quickControls,
        mediaVolume = mockk<MediaVolume>(relaxed = true),
        bluetoothManager = bluetoothManager,
        nudgeCapabilityStore = nudgeStore,
        upgradeRepo = mockk<UpgradeRepo> {
            every { upgradeInfo } returns flowOf(mockk { every { this@mockk.isPro } returns isPro })
        },
    )

    private fun deviceIsKnown() {
        every { quickControls.state } returns flowOf(
            mockk { every { device } returns mockk { every { address } returns this@QuickPanelControllerTest.address } },
        )
        every { bluetoothManager.bondedDevices() } returns flowOf(
            setOf(mockk { every { address } returns this@QuickPanelControllerTest.address }),
        )
    }

    @Test
    fun `turning the equalizer on needs pro, turning it off does not`() = runTest {
        val controller = controller(isPro = false)

        controller.setControl(Control.EQUALIZER, true) shouldBe Event.OpenUpgrade
        controller.setPreset(EqPreset.entries.first()) shouldBe Event.OpenUpgrade
        coVerify(exactly = 0) { quickControls.set(Control.EQUALIZER, true) }

        controller.setControl(Control.EQUALIZER, false) shouldBe null
        controller.setPreset(null) shouldBe null
        coVerify(exactly = 2) { quickControls.set(Control.EQUALIZER, false) }
    }

    @Test
    fun `other controls work without pro`() = runTest {
        controller(isPro = false).setControl(Control.CONVERSATION, true) shouldBe null
        coVerify { quickControls.set(Control.CONVERSATION, true) }
    }

    @Test
    fun `connecting stays in the panel if the system accepts it`() = runTest {
        deviceIsKnown()
        coEvery { bluetoothManager.nudgeConnection(any()) } returns NudgeAttemptResult.Accepted
        controller().connect() shouldBe null
    }

    @Test
    fun `connecting falls back to the bluetooth settings`() = runTest {
        deviceIsKnown()
        coEvery { bluetoothManager.nudgeConnection(any()) } throws SecurityException("no")
        controller().connect() shouldBe Event.OpenBluetoothSettings

        every { bluetoothManager.bondedDevices() } returns flowOf(emptySet())
        controller().connect() shouldBe Event.OpenBluetoothSettings
    }
}
