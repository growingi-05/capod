package eu.darken.capod.main.ui.quickpanel

import eu.darken.capod.main.ui.equalizer.EqPreset
import eu.darken.capod.pods.core.apple.aap.protocol.AapSetting

/** A tap in the panel that the quick settings show, as the text that fits in an intent's action. */
sealed interface QuickPanelAction {

    /** 0..[QuickPanelDetail.VOLUME_STEPS] */
    data class Volume(val step: Int) : QuickPanelAction
    data class Mode(val mode: AapSetting.AncMode.Value) : QuickPanelAction
    data class Toggle(val control: QuickControls.Control, val isOn: Boolean) : QuickPanelAction
    data class Preset(val preset: EqPreset?) : QuickPanelAction
    data object Connect : QuickPanelAction

    fun serialize(): String = when (this) {
        is Volume -> "volume/$step"
        is Mode -> "mode/${mode.name}"
        is Toggle -> "toggle/${control.name}/$isOn"
        is Preset -> "preset/${preset?.name.orEmpty()}"
        Connect -> "connect"
    }

    /** After a tap on something with a state. Null if there is nothing to do: choosing one also unchecks another. */
    fun switched(isChecked: Boolean): QuickPanelAction? = when (this) {
        is Toggle -> copy(isOn = isChecked)
        else -> takeIf { isChecked }
    }

    companion object {
        fun parse(text: String): QuickPanelAction? {
            val parts = text.split('/')
            val value = parts.getOrNull(1).orEmpty()
            return when (parts[0]) {
                "volume" -> value.toIntOrNull()?.let { Volume(it) }
                "mode" -> AapSetting.AncMode.Value.entries.firstOrNull { it.name == value }?.let { Mode(it) }
                "toggle" -> QuickControls.Control.entries.firstOrNull { it.name == value }
                    ?.let { Toggle(it, isOn = parts.getOrNull(2).toBoolean()) }

                "preset" -> if (value.isEmpty()) {
                    Preset(null)
                } else {
                    EqPreset.entries.firstOrNull { it.name == value }?.let { Preset(it) }
                }

                "connect" -> Connect
                else -> null
            }
        }
    }
}
