package eu.darken.capod.main.ui.quickpanel

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.DrawableRes
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import androidx.annotation.VisibleForTesting
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.darken.capod.R
import eu.darken.capod.common.coroutine.AppScope
import eu.darken.capod.common.debug.logging.Logging.Priority.WARN
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import eu.darken.capod.common.upgrade.UpgradeRepo
import eu.darken.capod.common.upgrade.proFeaturesEnabled
import eu.darken.capod.main.ui.components.iconDrawableRes
import eu.darken.capod.main.ui.components.shortLabelRes
import eu.darken.capod.main.ui.equalizer.EqPreset
import eu.darken.capod.main.ui.equalizer.matchingPreset
import eu.darken.capod.monitor.core.PodDevice
import eu.darken.capod.pods.core.apple.aap.protocol.AapSetting
import eu.darken.capod.pods.core.apple.ble.formatBatteryPercent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/** The panel as Samsung's quick settings show it themselves, see [eu.darken.capod.main.ui.tile.DetailTileService]. */
@Singleton
class QuickPanelDetail @Inject constructor(
    @ApplicationContext private val context: Context,
    @AppScope appScope: CoroutineScope,
    controller: QuickPanelController,
    upgradeRepo: UpgradeRepo,
) {

    /** Only what is on screen: the device itself changes with every advertisement it sends. */
    data class Content(
        val title: String?,
        /** 0..[VOLUME_STEPS] */
        val volume: Int,
        val batteries: List<Battery> = emptyList(),
        val isConnected: Boolean = false,
        val modes: List<Mode> = emptyList(),
        val tiles: List<Tile> = emptyList(),
        /** Empty while the equalizer is off. */
        val presets: List<Preset> = emptyList(),
        val isPro: Boolean = false,
    )

    data class Battery(@DrawableRes val iconRes: Int, val text: String)
    data class Mode(val mode: AapSetting.AncMode.Value, val isSelected: Boolean)
    data class Tile(val control: QuickControls.Control, val isOn: Boolean, val detail: String?)

    /** A null preset is the tuning the earbuds come with. */
    data class Preset(val preset: EqPreset?, val isSelected: Boolean)

    val content: Flow<Content> = combine(controller.state, upgradeRepo.proFeaturesEnabled) { state, isPro ->
        contentFor(context, state, isPro)
    }.distinctUntilChanged().shareIn(appScope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000, replayExpirationMillis = 0), replay = 1)

    private val _taps = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** What was tapped may not have worked, so the panel needs a look at the real state a little later. */
    val taps: Flow<Unit> = _taps.debounce(TAP_SETTLE_MS)

    fun onTap() {
        _taps.tryEmit(Unit)
    }

    /** Blocks, but not for long: the quick settings wait for the answer. */
    fun currentContent(): Content? = runBlocking {
        withTimeoutOrNull(FIRST_CONTENT_TIMEOUT_MS) { content.first() }
    }.also { if (it == null) log(TAG, WARN) { "No content in time" } }

    /**
     * Everything with a state is a check box or radio button: the quick settings switch those themselves the moment
     * they are tapped, and what the earbuds make of it follows with the next update.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    fun viewsFor(content: Content): RemoteViews = RemoteViews(context.packageName, R.layout.panel_detail).apply {
        // Remote views have no slider, so the bar is a row of steps to tap.
        VOLUME_IDS.forEachIndexed { step, id ->
            setContentDescription(id, "${context.getString(R.string.quick_panel_volume_label)} ${step * 100 / VOLUME_STEPS}%")
            setOnCheckedChangeResponse(id, switchTo(QuickPanelAction.Volume(step)))
        }
        setRadioGroupChecked(R.id.panel_volume, VOLUME_IDS[content.volume.coerceIn(VOLUME_IDS.indices)])

        content.batteries.forEach { battery ->
            addView(R.id.panel_batteries, item(R.layout.panel_battery) {
                setImageViewResource(R.id.panel_battery_icon, battery.iconRes)
                setTextViewText(R.id.panel_battery_text, battery.text)
            })
        }

        MODE_IDS.forEachIndexed { index, id ->
            val mode = content.modes.getOrNull(index)
            setViewVisibility(id, if (mode == null) View.GONE else View.VISIBLE)
            if (mode == null) return@forEachIndexed
            val label = context.getString(mode.mode.shortLabelRes())
            setContentDescription(id, label)
            setOnCheckedChangeResponse(id, switchTo(QuickPanelAction.Mode(mode.mode)))
            addView(R.id.panel_mode_icons, item(R.layout.panel_mode) {
                setImageViewResource(R.id.panel_mode_icon, mode.mode.iconDrawableRes())
                setInt(R.id.panel_mode_icon, "setColorFilter", Color.WHITE)
            })
            addView(R.id.panel_mode_labels, item(R.layout.panel_mode_label) {
                setTextViewText(R.id.panel_mode_label, label)
            })
        }
        content.modes.indexOfFirst { it.isSelected }.let { MODE_IDS.getOrNull(it) }
            ?.let { setRadioGroupChecked(R.id.panel_modes, it) }

        content.tiles.chunked(TILES_PER_LINE).forEach { tiles ->
            addView(R.id.panel_tiles, item(R.layout.panel_tile_line) {
                tiles.forEach { addView(R.id.panel_line, tileFor(it, content.isPro)) }
                repeat(TILES_PER_LINE - tiles.size) {
                    addView(R.id.panel_line, item(R.layout.panel_tile) {
                        setViewVisibility(R.id.panel_tile_cell, View.INVISIBLE)
                    })
                }
            })
        }
        content.presets.chunked(PRESETS_PER_LINE).forEach { addView(R.id.panel_tiles, presetLineFor(it, content.isPro)) }

        setViewVisibility(R.id.panel_batteries, if (content.batteries.isEmpty()) View.GONE else View.VISIBLE)
        setViewVisibility(R.id.panel_mode_bar, if (content.modes.isEmpty()) View.GONE else View.VISIBLE)
        setViewVisibility(R.id.panel_mode_labels, if (content.modes.isEmpty()) View.GONE else View.VISIBLE)
        setViewVisibility(R.id.panel_disconnected, if (content.isConnected) View.GONE else View.VISIBLE)
        setViewVisibility(R.id.panel_connect, if (content.title == null) View.GONE else View.VISIBLE)
        setOnClickPendingIntent(R.id.panel_connect, action(QuickPanelAction.Connect))
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun tileFor(tile: Tile, isPro: Boolean) = item(R.layout.panel_tile) {
        setImageViewResource(R.id.panel_tile_icon, tile.control.iconRes)
        setInt(R.id.panel_tile_icon, "setColorFilter", Color.WHITE)
        setTextViewText(R.id.panel_tile, textFor(tile))
        setCompoundButtonChecked(R.id.panel_tile, tile.isOn)
        val turnOn = !tile.isOn
        setOnCheckedChangeResponse(
            R.id.panel_tile,
            when {
                // The microphone can only be opened by something on screen.
                tile.control == QuickControls.Control.LIVE_LISTEN && turnOn -> RemoteViews.RemoteResponse.fromPendingIntent(
                    activity(QuickPanelActivity.intent(context, startLiveListen = true))
                )

                tile.control == QuickControls.Control.EQUALIZER && turnOn && !isPro ->
                    RemoteViews.RemoteResponse.fromPendingIntent(upgrade())

                else -> switchTo(QuickPanelAction.Toggle(tile.control, turnOn))
            },
        )
    }

    /** Not whether it is on or off: the color says that, and words would lag behind a tap. */
    private fun textFor(tile: Tile): CharSequence {
        val label = context.getString(tile.control.labelRes)
        if (tile.detail == null) return label
        return SpannableString("$label\n${tile.detail}").apply {
            setSpan(RelativeSizeSpan(DETAIL_SIZE), label.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun presetLineFor(presets: List<Preset>, isPro: Boolean) = item(R.layout.panel_tile_line) {
        presets.forEach { preset ->
            addView(R.id.panel_line, item(R.layout.panel_preset) {
                setTextViewText(R.id.panel_preset, context.getString(preset.labelRes))
                setTextColor(R.id.panel_preset, if (preset.isSelected) COLOR_ON_ACTIVE else Color.WHITE)
                setInt(
                    R.id.panel_preset,
                    "setBackgroundResource",
                    if (preset.isSelected) R.drawable.panel_chip_on else R.drawable.panel_chip_off,
                )
                setOnClickPendingIntent(
                    R.id.panel_preset,
                    if (preset.preset != null && !isPro) upgrade() else action(QuickPanelAction.Preset(preset.preset)),
                )
            })
        }
    }

    @get:StringRes
    private val Preset.labelRes: Int
        get() = preset?.labelRes ?: R.string.device_settings_equalizer_caption_default

    @get:DrawableRes
    private val QuickControls.Control.iconRes: Int
        get() = when (this) {
            QuickControls.Control.CONVERSATION -> R.drawable.ic_tile_conversation
            QuickControls.Control.HEART_RATE -> R.drawable.ic_tile_heart_rate
            QuickControls.Control.LIVE_LISTEN -> R.drawable.ic_tile_live_listen
            QuickControls.Control.PERSONALIZED_VOLUME -> R.drawable.ic_quick_volume
            QuickControls.Control.EQUALIZER -> R.drawable.ic_quick_equalizer
            QuickControls.Control.SLEEP -> R.drawable.ic_quick_sleep
        }

    private fun item(layoutRes: Int, block: RemoteViews.() -> Unit) = RemoteViews(context.packageName, layoutRes).apply(block)

    private fun action(action: QuickPanelAction): PendingIntent = PendingIntent.getBroadcast(
        context, 0, QuickPanelActionReceiver.intent(context, action), PENDING_INTENT_FLAGS,
    )

    /** Mutable, for the quick settings to add whether it was switched on or off, see [QuickPanelAction.switched]. */
    @RequiresApi(Build.VERSION_CODES.S)
    private fun switchTo(action: QuickPanelAction) = RemoteViews.RemoteResponse.fromPendingIntent(
        PendingIntent.getBroadcast(
            context,
            0,
            QuickPanelActionReceiver.intent(context, action),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    )

    private fun activity(intent: Intent): PendingIntent = PendingIntent.getActivity(context, 0, intent, PENDING_INTENT_FLAGS)

    private fun upgrade() = activity(QuickPanelController.Event.OpenUpgrade.toIntent(context))

    companion object {
        private val TAG = logTag("QuickPanel", "Detail")
        const val VOLUME_STEPS = 15
        private const val TILES_PER_LINE = 2
        private const val PRESETS_PER_LINE = 4
        private const val FIRST_CONTENT_TIMEOUT_MS = 1_500L
        private const val PENDING_INTENT_FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        private const val COLOR_ON_ACTIVE = 0xFF3A3A3C.toInt()
        private const val DETAIL_SIZE = 0.8f
        private const val TAP_SETTLE_MS = 1_500L

        @VisibleForTesting
        internal val VOLUME_IDS = listOf(
            R.id.panel_volume_0, R.id.panel_volume_1, R.id.panel_volume_2, R.id.panel_volume_3,
            R.id.panel_volume_4, R.id.panel_volume_5, R.id.panel_volume_6, R.id.panel_volume_7,
            R.id.panel_volume_8, R.id.panel_volume_9, R.id.panel_volume_10, R.id.panel_volume_11,
            R.id.panel_volume_12, R.id.panel_volume_13, R.id.panel_volume_14, R.id.panel_volume_15,
        )

        @VisibleForTesting
        internal val MODE_IDS = listOf(R.id.panel_mode_0, R.id.panel_mode_1, R.id.panel_mode_2, R.id.panel_mode_3)

        @VisibleForTesting
        internal fun contentFor(context: Context, state: QuickPanelController.State, isPro: Boolean): Content {
            val controls = state.controls
            val eq = controls.device?.customEq
            return Content(
                title = state.title(context),
                volume = (state.volume * VOLUME_STEPS).roundToInt(),
                batteries = controls.device?.batteries(context).orEmpty(),
                isConnected = controls.isConnected,
                modes = controls.modes.map { Mode(it, isSelected = it == controls.currentMode) },
                tiles = controls.toggles.map { toggle ->
                    Tile(
                        control = toggle.control,
                        isOn = toggle.isOn,
                        detail = when (toggle.control) {
                            QuickControls.Control.EQUALIZER -> eq?.takeIf { it.enabled }?.let {
                                context.getString(it.matchingPreset()?.labelRes ?: R.string.device_settings_equalizer_state_custom)
                            }

                            else -> toggle.detail(context)
                        },
                    )
                },
                presets = if (controls.isConnected && eq?.enabled == true) {
                    // The default has the longest name, and the last line the most room.
                    EqPreset.entries.map { Preset(it, isSelected = it == eq.matchingPreset()) } +
                            Preset(null, isSelected = false)
                } else {
                    emptyList()
                },
                isPro = isPro,
            )
        }

        private fun PodDevice.batteries(context: Context): List<Battery> = if (hasDualPods) {
            listOfNotNull(
                leftPodIcon to batteryLeft,
                (caseIcon to batteryCase).takeIf { hasCase },
                rightPodIcon to batteryRight,
            )
        } else {
            listOf(iconRes to batteryHeadset)
        }.map { (icon, level) -> Battery(icon, formatBatteryPercent(context, level)) }
    }
}
