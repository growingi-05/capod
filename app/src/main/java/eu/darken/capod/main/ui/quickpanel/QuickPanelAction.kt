package eu.darken.capod.main.ui.quickpanel

import eu.darken.capod.pods.core.apple.aap.protocol.AapSetting
import kotlin.math.roundToInt

/** A tap in the panel that the quick settings show, as the text that fits in an intent's action. */
sealed interface QuickPanelAction {

    /** 0..[QuickPanelDetail.VOLUME_STEPS] */
    data class Volume(val step: Int) : QuickPanelAction
    data class Mode(val mode: AapSetting.AncMode.Value) : QuickPanelAction
    data class Toggle(val control: QuickControls.Control, val isOn: Boolean) : QuickPanelAction
    data object Connect : QuickPanelAction

    /** A finger is on one of the [PanelDragBars]. */
    data object Hold : QuickPanelAction

    /** The finger reached another step of the volume bar, see [dragged]. */
    data object VolumeMove : QuickPanelAction

    /** A view came on screen, see [dragged] and [QuickPanelScreen]. */
    data class Drawn(val generation: Int) : QuickPanelAction

    /** The finger left the volume bar, see [dragged]. */
    data object VolumeDrag : QuickPanelAction

    /** The finger left the bar with these [modes], see [dragged]. */
    data class ModeDrag(val modes: List<AapSetting.AncMode.Value>) : QuickPanelAction

    fun serialize(): String = when (this) {
        is Volume -> "volume/$step"
        is Mode -> "mode/${mode.name}"
        is Toggle -> "toggle/${control.name}/$isOn"
        Connect -> "connect"
        Hold -> "hold"
        VolumeMove -> "volumemove"
        is Drawn -> "drawn/$generation"
        VolumeDrag -> "volumedrag"
        is ModeDrag -> "modedrag/${modes.joinToString(",") { it.name }}"
    }

    /** After a tap on something with a state. Null if there is nothing to do: choosing one also unchecks another. */
    fun switched(isChecked: Boolean): QuickPanelAction? = when (this) {
        is Toggle -> copy(isOn = isChecked)
        else -> takeIf { isChecked }
    }

    /** What a report from a drawing comes down to, given the value it came with. Null if that is nowhere. */
    fun dragged(value: String?): QuickPanelAction? {
        val position = value?.trim()?.toFloatOrNull()?.takeIf { it.isFinite() }?.roundToInt()
        return when (this) {
            is Drawn -> position?.let { Drawn(it) }
            VolumeMove, VolumeDrag -> position?.let { Volume(it.coerceIn(0, QuickPanelDetail.VOLUME_STEPS)) }
            is ModeDrag -> position?.let { modes.getOrNull(it) }?.let { Mode(it) }
            else -> this
        }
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

                "connect" -> Connect
                "hold" -> Hold
                "volumemove" -> VolumeMove
                "drawn" -> value.toIntOrNull()?.let { Drawn(it) }
                "volumedrag" -> VolumeDrag
                "modedrag" -> ModeDrag(
                    value.split(',').mapNotNull { name -> AapSetting.AncMode.Value.entries.firstOrNull { it.name == name } }
                )

                else -> null
            }
        }
    }
}
