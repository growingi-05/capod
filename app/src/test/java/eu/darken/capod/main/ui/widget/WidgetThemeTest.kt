package eu.darken.capod.main.ui.widget

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import testhelpers.BaseTest

class WidgetThemeTest : BaseTest() {

    @Test
    fun `glass and Material You are told apart`() {
        WidgetTheme.matchPreset(WidgetTheme.DEFAULT) shouldBe WidgetTheme.Preset.MATERIAL_YOU
        WidgetTheme.matchPreset(WidgetTheme(isGlass = true, backgroundAlpha = 90)) shouldBe WidgetTheme.Preset.GLASS
    }
}
