package eu.darken.capod.main.ui.quickpanel

import eu.darken.capod.common.livelisten.LiveListen
import eu.darken.capod.main.ui.quickpanel.QuickControls.Control
import eu.darken.capod.monitor.core.PodDevice
import eu.darken.capod.monitor.core.heartrate.HeartRateMonitor
import eu.darken.capod.pods.core.apple.PodModel
import eu.darken.capod.pods.core.apple.aap.AapPodState
import eu.darken.capod.pods.core.apple.aap.protocol.AapSetting
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import testhelpers.BaseTest

class QuickControlsTest : BaseTest() {

    private fun device(
        model: PodModel = PodModel.AIRPODS_PRO3,
        connectionState: AapPodState.ConnectionState = AapPodState.ConnectionState.READY,
    ) = PodDevice(
        profileId = "p1",
        ble = null,
        aap = AapPodState(
            connectionState = connectionState,
            settings = mapOf(
                AapSetting.ConversationalAwareness::class to AapSetting.ConversationalAwareness(enabled = true),
                AapSetting.PersonalizedVolume::class to AapSetting.PersonalizedVolume(enabled = false),
            ),
        ),
        profileModel = model,
    )

    private fun toggles(
        device: PodDevice?,
        heartRate: HeartRateMonitor.State? = null,
        withLiveListen: Boolean = true,
    ) = QuickControls.togglesFor(device, heartRate, LiveListen.Status.OFF, withLiveListen)

    @Test
    fun `only what the earbuds report is offered`() {
        toggles(device()).map { it.control to it.isOn } shouldContainExactly listOf(
            Control.HEART_RATE to false,
            Control.CONVERSATION to true,
            Control.LIVE_LISTEN to false,
            Control.PERSONALIZED_VOLUME to false,
        )
    }

    @Test
    fun `no heart rate without the sensor, no live listen in the basic app`() {
        toggles(device(PodModel.AIRPODS_PRO2), withLiveListen = false).map { it.control } shouldContainExactly listOf(
            Control.CONVERSATION,
            Control.PERSONALIZED_VOLUME,
        )
    }

    @Test
    fun `the heart rate is on while it is still being measured`() {
        toggles(device(), heartRate = HeartRateMonitor.State.Measuring)
            .single { it.control == Control.HEART_RATE }.isOn shouldBe true
    }

    @Test
    fun `nothing to switch while disconnected`() {
        toggles(null).shouldBeEmpty()
        toggles(device(connectionState = AapPodState.ConnectionState.DISCONNECTED)).shouldBeEmpty()
    }
}
