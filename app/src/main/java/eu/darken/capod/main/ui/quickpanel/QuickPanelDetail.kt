package eu.darken.capod.main.ui.quickpanel

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.DrawableRes
import androidx.annotation.RequiresApi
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
import eu.darken.capod.main.ui.equalizer.matchingPreset
import eu.darken.capod.monitor.core.PodDevice
import eu.darken.capod.pods.core.apple.aap.protocol.AapSetting
import eu.darken.capod.pods.core.apple.ble.formatBatteryPercent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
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
        val battery: String? = null,
        val isConnected: Boolean = false,
        val isConnecting: Boolean = false,
        val modes: List<Mode> = emptyList(),
        val tiles: List<Tile> = emptyList(),
        val isPro: Boolean = false,
        /** Nothing is known yet. */
        val isLoading: Boolean = false,
    ) {
        fun withoutReadings() = copy(tiles = tiles.map { it.copy(reading = null) })

        /** What it looks like once the quick settings themselves showed the tap. */
        fun after(action: QuickPanelAction): Content = when (action) {
            is QuickPanelAction.Volume -> copy(volume = action.step)
            is QuickPanelAction.Mode -> copy(modes = modes.map { it.copy(isSelected = it.mode == action.mode) })
            is QuickPanelAction.Toggle -> copy(
                tiles = tiles.map { if (it.control == action.control) it.copy(isOn = action.isOn) else it }
            )

            else -> this
        }
    }

    data class Mode(val mode: AapSetting.AncMode.Value, val isSelected: Boolean)
    data class Tile(
        val control: QuickControls.Control,
        val isOn: Boolean,
        /** In place of the label. */
        val detail: String?,
        /** Shown in the button, and only while it is on. */
        val reading: String? = null,
    )

    private val connectTaps = MutableStateFlow(0)

    /** For a while after a tap on connect, because nothing else says whether that is getting anywhere. */
    private val isConnectTapped: Flow<Boolean> = connectTaps.transformLatest { count ->
        if (count > 0) {
            emit(true)
            delay(CONNECT_TIMEOUT_MS)
        }
        emit(false)
    }

    val content: Flow<Content> = combine(
        controller.state,
        upgradeRepo.proFeaturesEnabled,
        isConnectTapped,
    ) { state, isPro, isConnectTapped ->
        contentFor(context, state, isPro, isConnectTapped)
    }.distinctUntilChanged().shareIn(appScope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000, replayExpirationMillis = 0), replay = 1)

    /** Whether a view tells when it is drawn. */
    val isDrawingReported: Boolean get() = PanelDragBars.isSupported(context)

    fun onConnect() = connectTaps.update { it + 1 }

    private val isHeld = MutableStateFlow(false)

    fun onHold() {
        isHeld.value = true
    }

    fun onRelease() {
        isHeld.value = false
    }

    /** A new view would take a bar away from under the finger. Not forever, in case the release got lost. */
    suspend fun awaitRelease() {
        if (withTimeoutOrNull(HOLD_TIMEOUT_MS) { isHeld.first { !it } } == null) onRelease()
    }

    /** Blocks, but not for long: the quick settings wait for the answer. */
    fun currentContent(): Content? {
        // The title and the view are asked for one after the other, that shouldn't take twice as long.
        val timeout = if (SystemClock.elapsedRealtime() - missedAt < MISSED_MS) MISSED_TIMEOUT_MS else FIRST_CONTENT_TIMEOUT_MS
        val current = runBlocking { withTimeoutOrNull(timeout) { content.first() } }
        if (current == null) {
            log(TAG, WARN) { "No content in time" }
            if (timeout == FIRST_CONTENT_TIMEOUT_MS) missedAt = SystemClock.elapsedRealtime()
        }
        return current
    }

    @Volatile private var missedAt = -MISSED_MS

    /**
     * Everything with a state is a check box or radio button: the quick settings switch those themselves the moment
     * they are tapped, and what the earbuds make of it follows with the next update.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    fun viewsFor(content: Content, generation: Int = 0, isOtherLayout: Boolean = false): RemoteViews = RemoteViews(
        context.packageName,
        if (isOtherLayout) R.layout.panel_detail_other else R.layout.panel_detail,
    ).apply {
        val dragBars = if (PanelDragBars.isSupported(context)) PanelDragBars(context, onHold = drag(QuickPanelAction.Hold)) else null
        setViewVisibility(R.id.panel_volume, if (dragBars == null) View.VISIBLE else View.GONE)
        setViewVisibility(R.id.panel_modes, if (dragBars == null) View.VISIBLE else View.GONE)
        setViewVisibility(R.id.panel_volume_icon, if (dragBars == null) View.VISIBLE else View.GONE)
        if (dragBars != null) {
            addView(R.id.panel_signal, dragBars.signal(generation, drag(QuickPanelAction.Drawn(0))))
            addView(
                R.id.panel_volume_drag,
                dragBars.volume(
                    steps = VOLUME_STEPS,
                    step = content.volume.coerceIn(0, VOLUME_STEPS),
                    icon = R.drawable.ic_quick_volume,
                    onMove = drag(QuickPanelAction.VolumeMove),
                    onRelease = drag(QuickPanelAction.VolumeDrag),
                ),
            )
            if (content.modes.isNotEmpty()) {
                addView(
                    R.id.panel_modes_drag,
                    dragBars.choice(
                        icons = content.modes.map { it.mode.iconDrawableRes() },
                        selected = content.modes.indexOfFirst { it.isSelected },
                        onRelease = drag(QuickPanelAction.ModeDrag(content.modes.map { it.mode })),
                    ),
                )
            }
        }

        // Without a slider the bar is a row of steps to tap.
        VOLUME_IDS.forEachIndexed { step, id ->
            setContentDescription(id, "${context.getString(R.string.quick_panel_volume_label)} ${step * 100 / VOLUME_STEPS}%")
            setOnCheckedChangeResponse(id, switchTo(QuickPanelAction.Volume(step)))
        }
        setRadioGroupChecked(R.id.panel_volume, VOLUME_IDS[content.volume.coerceIn(VOLUME_IDS.indices)])

        MODE_IDS.forEachIndexed { index, id ->
            val mode = content.modes.getOrNull(index)
            setViewVisibility(id, if (mode == null) View.GONE else View.VISIBLE)
            if (mode == null) return@forEachIndexed
            val label = context.getString(mode.mode.shortLabelRes())
            setContentDescription(id, label)
            setOnCheckedChangeResponse(id, switchTo(QuickPanelAction.Mode(mode.mode)))
            setTextViewCompoundDrawables(id, 0, mode.mode.iconDrawableRes(), 0, 0)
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

        setViewVisibility(R.id.panel_connected, if (content.isConnected) View.VISIBLE else View.GONE)
        setViewVisibility(R.id.panel_disconnected, if (content.isConnected) View.GONE else View.VISIBLE)
        listOf(R.id.panel_battery, R.id.panel_disconnected_battery).forEach { id ->
            setTextViewText(id, content.battery)
            setViewVisibility(id, if (content.battery == null) View.GONE else View.VISIBLE)
        }
        val hasModes = if (content.modes.isEmpty()) View.GONE else View.VISIBLE
        setViewVisibility(R.id.panel_mode_bar, hasModes)
        setViewVisibility(R.id.panel_mode_labels, hasModes)
        setTextViewText(
            R.id.panel_status,
            context.getString(
                when {
                    content.isLoading -> R.string.quick_panel_loading_label
                    content.isConnecting -> R.string.anc_widget_aap_connecting_label
                    else -> R.string.anc_widget_aap_not_connected_label
                }
            ),
        )
        setViewVisibility(
            R.id.panel_connect,
            when {
                content.title == null -> View.GONE
                // Keeps its place, so that nothing jumps.
                content.isConnecting -> View.INVISIBLE
                else -> View.VISIBLE
            },
        )
        setOnClickPendingIntent(R.id.panel_connect, action(QuickPanelAction.Connect))
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun tileFor(tile: Tile, isPro: Boolean) = item(R.layout.panel_tile) {
        val label = context.getString(tile.control.labelRes)
        setTextViewCompoundDrawables(R.id.panel_tile, 0, tile.control.iconRes, 0, 0)
        setContentDescription(R.id.panel_tile, listOfNotNull(label, tile.detail ?: tile.reading).joinToString())
        if (tile.reading != null) {
            setTextViewText(R.id.panel_tile, tile.reading)
            setViewPadding(R.id.panel_tile, 0, (READING_PADDING_DP * context.resources.displayMetrics.density).roundToInt(), 0, 0)
        }
        // Not whether it is on or off: the color says that, and words would lag behind a tap.
        setTextViewText(R.id.panel_tile_label, tile.detail ?: label)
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
    private fun switchTo(action: QuickPanelAction) = RemoteViews.RemoteResponse.fromPendingIntent(mutable(action))

    /** Mutable, for the quick settings to add where the finger was, see [QuickPanelAction.dragged]. */
    @RequiresApi(Build.VERSION_CODES.S)
    private fun drag(action: QuickPanelAction) = mutable(action)

    @RequiresApi(Build.VERSION_CODES.S)
    private fun mutable(action: QuickPanelAction): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        QuickPanelActionReceiver.intent(context, action),
        PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun activity(intent: Intent): PendingIntent = PendingIntent.getActivity(context, 0, intent, PENDING_INTENT_FLAGS)

    private fun upgrade() = activity(QuickPanelController.Event.OpenUpgrade.toIntent(context))

    companion object {
        private val TAG = logTag("QuickPanel", "Detail")
        const val VOLUME_STEPS = 15
        private const val TILES_PER_LINE = 2
        private const val FIRST_CONTENT_TIMEOUT_MS = 1_500L
        private const val PENDING_INTENT_FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        private const val MISSED_MS = 3_000L
        private const val MISSED_TIMEOUT_MS = 50L
        private const val READING_PADDING_DP = 12
        private const val HOLD_TIMEOUT_MS = 10_000L
        private const val CONNECT_TIMEOUT_MS = 15_000L

        @VisibleForTesting
        internal val VOLUME_IDS = listOf(
            R.id.panel_volume_0, R.id.panel_volume_1, R.id.panel_volume_2, R.id.panel_volume_3,
            R.id.panel_volume_4, R.id.panel_volume_5, R.id.panel_volume_6, R.id.panel_volume_7,
            R.id.panel_volume_8, R.id.panel_volume_9, R.id.panel_volume_10, R.id.panel_volume_11,
            R.id.panel_volume_12, R.id.panel_volume_13, R.id.panel_volume_14, R.id.panel_volume_15,
        )

        @VisibleForTesting
        internal val MODE_IDS = listOf(R.id.panel_mode_0, R.id.panel_mode_1, R.id.panel_mode_2, R.id.panel_mode_3)

        /** What there is room for, the most useful first. The rest is in the app. */
        private const val MAX_TILES = 4
        private val TILE_ORDER = listOf(
            QuickControls.Control.HEART_RATE,
            QuickControls.Control.CONVERSATION,
            QuickControls.Control.LIVE_LISTEN,
            QuickControls.Control.SLEEP,
            QuickControls.Control.EQUALIZER,
            QuickControls.Control.PERSONALIZED_VOLUME,
        )

        @VisibleForTesting
        internal fun contentFor(
            context: Context,
            state: QuickPanelController.State,
            isPro: Boolean,
            isConnectTapped: Boolean = false,
        ): Content {
            val controls = state.controls
            val eq = controls.device?.customEq
            return Content(
                title = state.title(context),
                volume = (state.volume * VOLUME_STEPS).roundToInt(),
                battery = controls.device?.battery(context),
                isConnected = controls.isConnected,
                isConnecting = !controls.isConnected && (isConnectTapped || controls.device?.isSystemConnected == true),
                modes = controls.modes.map { Mode(it, isSelected = it == controls.currentMode) },
                tiles = controls.toggles.sortedBy { TILE_ORDER.indexOf(it.control) }.take(MAX_TILES).map { toggle ->
                    Tile(
                        control = toggle.control,
                        isOn = toggle.isOn,
                        detail = when (toggle.control) {
                            QuickControls.Control.EQUALIZER -> eq?.takeIf { it.enabled }?.let {
                                context.getString(it.matchingPreset()?.labelRes ?: R.string.device_settings_equalizer_state_custom)
                            }

                            else -> toggle.detail(context).takeIf { toggle.bpm == null }
                        },
                        reading = toggle.bpm?.toString(),
                    )
                },
                isPro = isPro,
            )
        }

        private fun PodDevice.battery(context: Context): String = if (hasDualPods) {
            listOfNotNull(
                R.string.quick_panel_battery_left to batteryLeft,
                R.string.quick_panel_battery_right to batteryRight,
                (R.string.quick_panel_battery_case to batteryCase).takeIf { hasCase },
            ).joinToString(" · ") { (label, level) -> context.getString(label, formatBatteryPercent(context, level)) }
        } else {
            formatBatteryPercent(context, batteryHeadset)
        }
    }
}
