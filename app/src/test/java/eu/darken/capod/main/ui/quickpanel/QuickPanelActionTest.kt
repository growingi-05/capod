package eu.darken.capod.main.ui.quickpanel

import eu.darken.capod.pods.core.apple.aap.protocol.AapSetting
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import testhelpers.BaseTest

class QuickPanelActionTest : BaseTest() {

    @Test
    fun `every action survives the trip through an intent`() {
        val actions = listOf(
            QuickPanelAction.Connect,
            QuickPanelAction.Hold,
            QuickPanelAction.Drawn(12),
            QuickPanelAction.VolumeMove,
            QuickPanelAction.VolumeDrag,
            QuickPanelAction.ModeDrag(AapSetting.AncMode.Value.entries),
        ) +
                (0..QuickPanelDetail.VOLUME_STEPS).map { QuickPanelAction.Volume(it) } +
                AapSetting.AncMode.Value.entries.map { QuickPanelAction.Mode(it) } +
                QuickControls.Control.entries.flatMap {
                    listOf(QuickPanelAction.Toggle(it, true), QuickPanelAction.Toggle(it, false))
                }

        actions.forEach { withClue(it) { QuickPanelAction.parse(it.serialize()) shouldBe it } }
        actions.map { it.serialize() }.toSet().size shouldBe actions.size
    }

    @Test
    fun `anything else is ignored`() {
        listOf("", "volume/", "mode/LOUD", "toggle/NOPE/true", "other").forEach {
            withClue(it) { QuickPanelAction.parse(it) shouldBe null }
        }
    }

    @Test
    fun `a drag ends at what was under the finger`() {
        val modes = listOf(AapSetting.AncMode.Value.OFF, AapSetting.AncMode.Value.ADAPTIVE)
        QuickPanelAction.VolumeDrag.dragged(" 7") shouldBe QuickPanelAction.Volume(7)
        QuickPanelAction.VolumeDrag.dragged("99") shouldBe QuickPanelAction.Volume(QuickPanelDetail.VOLUME_STEPS)
        QuickPanelAction.ModeDrag(modes).dragged("1") shouldBe QuickPanelAction.Mode(AapSetting.AncMode.Value.ADAPTIVE)

        QuickPanelAction.VolumeMove.dragged("7") shouldBe QuickPanelAction.Volume(7)
        QuickPanelAction.Drawn(0).dragged("42") shouldBe QuickPanelAction.Drawn(42)

        listOf(null, "", "NaN", "x").forEach { QuickPanelAction.VolumeDrag.dragged(it) shouldBe null }
        listOf(null, "-1", "2").forEach { QuickPanelAction.ModeDrag(modes).dragged(it) shouldBe null }

        // Everything else has no position.
        QuickPanelAction.Connect.dragged(null) shouldBe QuickPanelAction.Connect
    }
}
