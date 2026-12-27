package eu.darken.capod.main.ui.quickpanel

import android.content.Context
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import eu.darken.capod.R
import eu.darken.capod.common.compose.preview.MockPodDataProvider
import eu.darken.capod.common.upgrade.UpgradeRepo
import eu.darken.capod.main.ui.MainActivity
import eu.darken.capod.main.ui.quickpanel.QuickControls.Control
import eu.darken.capod.monitor.core.PodDevice
import eu.darken.capod.pods.core.apple.aap.protocol.AapSetting
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import testhelpers.BaseTest
import testhelpers.TestApplication

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApplication::class)
class QuickPanelDetailTest : BaseTest() {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val detail by lazy {
        QuickPanelDetail(
            context = context,
            appScope = CoroutineScope(Dispatchers.Unconfined),
            controller = mockk<QuickPanelController> { every { state } returns emptyFlow() },
            upgradeRepo = mockk<UpgradeRepo> { every { upgradeInfo } returns emptyFlow() },
        )
    }

    private fun content(
        device: PodDevice? = MockPodDataProvider.dualPodFullyLoaded(),
        isEqOn: Boolean = true,
        isPro: Boolean = true,
        volume: Float = 0.6f,
    ): QuickPanelDetail.Content {
        val withEq = device?.aap?.let { aap ->
            val eq = AapSetting.CustomEq(enabled = isEqOn, low = 70, mid = 50, high = 50)
            device.copy(aap = aap.copy(settings = aap.settings + (AapSetting.CustomEq::class to eq)))
        } ?: device
        val toggles = if (withEq?.isAapReady == true) {
            listOf(QuickControls.Toggle(Control.EQUALIZER, isEqOn), QuickControls.Toggle(Control.LIVE_LISTEN, false))
        } else {
            emptyList()
        }
        return QuickPanelDetail.contentFor(context, QuickPanelController.State(QuickControls.State(withEq, toggles), volume), isPro)
    }

    /** The quick settings inflate it with their own theme, not with the app's. */
    private fun show(content: QuickPanelDetail.Content): View {
        val host = FrameLayout(ContextThemeWrapper(context, android.R.style.Theme_DeviceDefault))
        return detail.viewsFor(content).apply(host.context, host)
    }

    private fun View.all(): List<View> =
        listOf(this) + if (this is ViewGroup) (0 until childCount).flatMap { getChildAt(it).all() } else emptyList()

    private fun View.all(id: Int) = all().filter { it.id == id }

    private fun lastBroadcast() = shadowOf(context as android.app.Application).broadcastIntents.last().action

    @Test
    fun `tapping the volume bar sets the volume`() {
        val view = show(content(volume = 0.6f))
        view.findViewById<ProgressBar>(R.id.panel_volume).progress shouldBe 9

        val steps = view.all(R.id.panel_volume_step)
        steps.size shouldBe 16
        steps[12].performClick()
        lastBroadcast() shouldBe QuickPanelActionReceiver.intent(context, QuickPanelAction.Volume(12)).action
    }

    @Test
    fun `modes, switches and presets do what they say`() {
        val content = content()
        val view = show(content)

        view.all(R.id.panel_mode)[1].performClick()
        lastBroadcast() shouldBe QuickPanelActionReceiver.intent(context, QuickPanelAction.Mode(content.modes[1].mode)).action

        view.all(R.id.panel_tile)[0].performClick()
        lastBroadcast() shouldBe
                QuickPanelActionReceiver.intent(context, QuickPanelAction.Toggle(Control.EQUALIZER, false)).action

        content.presets.count { it.isSelected } shouldBe 1
        view.all(R.id.panel_preset).last().performClick()
        lastBroadcast() shouldBe QuickPanelActionReceiver.intent(context, QuickPanelAction.Preset(null)).action
    }

    @Test
    fun `live listen and the upgrade need an activity`() {
        val view = show(content(isEqOn = false, isPro = false))
        val app = shadowOf(context as android.app.Application)

        view.all(R.id.panel_preset).shouldBeEmpty()
        view.all(R.id.panel_tile)[0].performClick()
        app.nextStartedActivity.component?.className shouldBe MainActivity::class.java.name
        view.all(R.id.panel_tile)[1].performClick()
        app.nextStartedActivity.component?.className shouldBe QuickPanelActivity::class.java.name
    }

    @Test
    fun `without a connection only the volume and the connect button are left`() {
        val view = show(content(MockPodDataProvider.dualPodMonitored()))
        view.all(R.id.panel_tile).shouldBeEmpty()
        view.findViewById<View>(R.id.panel_disconnected).visibility shouldBe View.VISIBLE
        view.findViewById<View>(R.id.panel_connect).visibility shouldBe View.VISIBLE

        val noDevice = show(content(device = null))
        noDevice.findViewById<View>(R.id.panel_connect).visibility shouldBe View.GONE
        noDevice.all().filterIsInstance<TextView>().map { it.text.toString() } shouldContain
                context.getString(R.string.anc_widget_aap_not_connected_label)
    }
}
