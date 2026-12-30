package eu.darken.capod.main.ui.quickpanel

import android.content.Context
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.FrameLayout
import android.widget.RemoteViews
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

    /** The action together with what the quick settings add to it, as the receiver reads it. */
    private fun lastActions(count: Int) = shadowOf(context as android.app.Application).broadcastIntents.takeLast(count)
        .mapNotNull { intent ->
            intent.hasExtra(RemoteViews.EXTRA_CHECKED) shouldBe true
            QuickPanelAction.parse(intent.action!!.substringAfter('/'))
                ?.switched(intent.getBooleanExtra(RemoteViews.EXTRA_CHECKED, false))
        }

    private fun View.isChecked(id: Int) = findViewById<CompoundButton>(id).isChecked

    @Test
    fun `tapping the volume bar moves it at once and sets the volume`() {
        val view = show(content(volume = 0.6f))
        view.isChecked(QuickPanelDetail.VOLUME_IDS[9]) shouldBe true
        // What a step draws reaches far beyond the bar.
        (view.findViewById<View>(R.id.panel_volume).parent as View).clipToOutline shouldBe true

        view.findViewById<View>(QuickPanelDetail.VOLUME_IDS[12]).performClick()
        view.isChecked(QuickPanelDetail.VOLUME_IDS[9]) shouldBe false
        view.isChecked(QuickPanelDetail.VOLUME_IDS[12]) shouldBe true
        lastActions(2) shouldBe listOf(QuickPanelAction.Volume(12))
    }

    @Test
    fun `showing the panel sends nothing`() {
        show(content())
        shadowOf(context as android.app.Application).broadcastIntents.shouldBeEmpty()
    }

    @Test
    fun `modes and switches change at once and do what they say`() {
        val content = content()
        val view = show(content)
        val current = content.modes.indexOfFirst { it.isSelected }
        val other = content.modes.indices.first { it != current }
        view.isChecked(QuickPanelDetail.MODE_IDS[current]) shouldBe true

        view.findViewById<View>(QuickPanelDetail.MODE_IDS[other]).performClick()
        view.isChecked(QuickPanelDetail.MODE_IDS[current]) shouldBe false
        view.isChecked(QuickPanelDetail.MODE_IDS[other]) shouldBe true
        lastActions(2) shouldBe listOf(QuickPanelAction.Mode(content.modes[other].mode))

        // Twice without an update in between
        val equalizer = view.all(R.id.panel_tile)[1] as CompoundButton
        equalizer.isChecked shouldBe true
        equalizer.performClick()
        equalizer.isChecked shouldBe false
        lastActions(1) shouldBe listOf(QuickPanelAction.Toggle(Control.EQUALIZER, false))
        equalizer.performClick()
        lastActions(1) shouldBe listOf(QuickPanelAction.Toggle(Control.EQUALIZER, true))
    }

    @Test
    fun `live listen and the upgrade need an activity`() {
        val view = show(content(isEqOn = false, isPro = false))
        val app = shadowOf(context as android.app.Application)

        view.all(R.id.panel_tile)[1].performClick()
        app.nextStartedActivity.component?.className shouldBe MainActivity::class.java.name
        view.all(R.id.panel_tile)[0].performClick()
        app.nextStartedActivity.component?.className shouldBe QuickPanelActivity::class.java.name
    }

    @Test
    fun `the heart rate opens its own popup, whether it is on or not`() {
        listOf(false, true).forEach { isOn ->
            val view = show(content().copy(tiles = listOf(QuickPanelDetail.Tile(Control.HEART_RATE, isOn, null))))
            view.all(R.id.panel_tile).first().performClick()
            val started = shadowOf(context as android.app.Application).nextStartedActivity
            started.component?.className shouldBe eu.darken.capod.main.ui.heartrate.HeartRatePopUpActivity::class.java.name
        }
    }

    @Test
    fun `every battery has a ring of its own`() {
        val batteries = content().batteries
        batteries.map { it.label } shouldBe listOf(
            R.string.quick_panel_battery_left, R.string.quick_panel_battery_right, R.string.quick_panel_battery_case,
        ).map { context.getString(it) }
        show(content()).all(R.id.panel_ring_percent).map { (it as TextView).text.toString() } shouldBe batteries.map { it.percent }

        val single = content(MockPodDataProvider.singlePodMonitored()).batteries
        single.map { it.label } shouldBe listOf(null)
    }

    @Test
    fun `only the four most useful switches are shown`() {
        val toggles = Control.entries.map { QuickControls.Toggle(it, false) }
        val state = QuickPanelController.State(QuickControls.State(MockPodDataProvider.dualPodFullyLoaded(), toggles))
        QuickPanelDetail.contentFor(context, state, isPro = true).tiles.map { it.control } shouldBe
                listOf(Control.HEART_RATE, Control.CONVERSATION, Control.LIVE_LISTEN, Control.SLEEP)
    }

    @Test
    fun `without a connection only the state and the connect button are left`() {
        val view = show(content(MockPodDataProvider.dualPodMonitored()))
        view.all(R.id.panel_tile).shouldBeEmpty()
        view.findViewById<View>(R.id.panel_connected).visibility shouldBe View.GONE
        view.findViewById<View>(R.id.panel_disconnected).visibility shouldBe View.VISIBLE
        view.findViewById<View>(R.id.panel_connect_place).visibility shouldBe View.VISIBLE

        // The quick settings show the tap themselves, and once is enough.
        view.findViewById<CompoundButton>(R.id.panel_connect).performClick()
        view.isChecked(R.id.panel_connect) shouldBe true
        lastActions(1) shouldBe listOf(QuickPanelAction.Connect)

        val noDevice = show(content(device = null))
        noDevice.findViewById<View>(R.id.panel_connect_place).visibility shouldBe View.GONE
        noDevice.all().filterIsInstance<TextView>().map { it.text.toString() } shouldContain
                context.getString(R.string.anc_widget_aap_not_connected_label)
    }

    @Test
    fun `it says so while the earbuds connect, and shows everything once they are`() {
        val device = MockPodDataProvider.dualPodMonitored()
        content(device).isConnecting shouldBe false
        val connecting = content(device.copy(isSystemConnected = true))
        connecting.isConnecting shouldBe true

        val view = show(connecting)
        view.findViewById<TextView>(R.id.panel_status).text shouldBe context.getString(R.string.anc_widget_aap_connecting_label)
        view.findViewById<View>(R.id.panel_connect_place).visibility shouldBe View.INVISIBLE

        content().isConnecting shouldBe false
        val connected = show(content())
        connected.findViewById<View>(R.id.panel_connected).visibility shouldBe View.VISIBLE
        connected.findViewById<View>(R.id.panel_disconnected).visibility shouldBe View.GONE
    }
}
