package eu.darken.capod.main.ui.quickpanel

import eu.darken.capod.main.ui.equalizer.EqPreset
import eu.darken.capod.pods.core.apple.aap.protocol.AapSetting
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import testhelpers.BaseTest

class QuickPanelActionTest : BaseTest() {

    @Test
    fun `every action survives the trip through an intent`() {
        val actions = listOf(QuickPanelAction.Connect, QuickPanelAction.Preset(null)) +
                (0..QuickPanelDetail.VOLUME_STEPS).map { QuickPanelAction.Volume(it) } +
                AapSetting.AncMode.Value.entries.map { QuickPanelAction.Mode(it) } +
                EqPreset.entries.map { QuickPanelAction.Preset(it) } +
                QuickControls.Control.entries.flatMap {
                    listOf(QuickPanelAction.Toggle(it, true), QuickPanelAction.Toggle(it, false))
                }

        actions.forEach { withClue(it) { QuickPanelAction.parse(it.serialize()) shouldBe it } }
        actions.map { it.serialize() }.toSet().size shouldBe actions.size
    }

    @Test
    fun `anything else is ignored`() {
        listOf("", "volume/", "mode/LOUD", "toggle/NOPE/true", "preset/NOPE", "other").forEach {
            withClue(it) { QuickPanelAction.parse(it) shouldBe null }
        }
    }
}
