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
import eu.darken.capod.main.ui.equalizer.matchingPreset
import eu.darken.capod.main.ui.heartrate.HeartRatePopUpActivity
import eu.darken.capod.main.ui.widget.RingBitmap
import eu.darken.capod.monitor.core.PodDevice
import eu.darken.capod.pods.core.apple.aap.protocol.AapSetting
import eu.darken.capod.pods.core.apple.ble.formatBatteryPercent
import eu.darken.capod.pods.core.apple.ble.isKnownBattery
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
        val batteries: List<Battery> = emptyList(),
        val isConnected: Boolean = false,
        val isConnecting: Boolean = false,
        val modes: List<Mode> = emptyList(),
        val tiles: List<Tile> = emptyList(),
        val isPro: Boolean = false,
        /** Nothing is known yet. */
        val isLoading: Boolean = false,
    ) {
        fun withoutReadings() = copy(tiles = tiles.map { it.copy(reading = null) })
    }

    data class Battery(
        @DrawableRes val icon: Int,
        /** Null if it is the only one. */
        val label: String?,
        val percent: String,
        /** 0..1, null if unknown */
        val fraction: Float?,
    )

    data class Mode(val mode: AapSetting.AncMode.Value, val isSelected: Boolean)
    data class Tile(
        val control: QuickControls.Control,
        val isOn: Boolean,
        /** For screen readers. */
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

    fun onConnect() = connectTaps.update { it + 1 }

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
     * they are tapped, because they never replace a view that is on screen.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    fun viewsFor(content: Content): RemoteViews = RemoteViews(context.packageName, R.layout.panel_detail).apply {
        val dragBars = if (PanelDragBars.isSupported(context)) PanelDragBars(context) else null
        setViewVisibility(R.id.panel_volume_steps, if (dragBars == null) View.VISIBLE else View.GONE)
        setViewVisibility(R.id.panel_modes, if (dragBars == null) View.VISIBLE else View.GONE)
        if (dragBars != null) {
            addView(
                R.id.panel_volume_drag,
                dragBars.volume(
                    steps = VOLUME_STEPS,
                    step = content.volume.coerceIn(0, VOLUME_STEPS),
                    onMove = drag(QuickPanelAction.VolumeMove),
                    onRelease = drag(QuickPanelAction.VolumeDrag),
                ),
            )
            if (content.modes.isNotEmpty()) {
                addView(
                    R.id.panel_modes_drag,
                    dragBars.choice(
                        items = content.modes.map {
                            PanelDragBars.Item(it.mode.iconDrawableRes(), context.getString(it.mode.shortLabelRes()))
                        },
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
            setTextViewText(id, context.getString(mode.mode.shortLabelRes()))
            setOnCheckedChangeResponse(id, switchTo(QuickPanelAction.Mode(mode.mode)))
            setTextViewCompoundDrawables(id, 0, mode.mode.iconDrawableRes(), 0, 0)
        }
        content.modes.indexOfFirst { it.isSelected }.let { MODE_IDS.getOrNull(it) }
            ?.let { setRadioGroupChecked(R.id.panel_modes, it) }

        content.tiles.forEach { addView(R.id.panel_tiles, tileFor(it, content.isPro)) }

        setViewVisibility(R.id.panel_connected, if (content.isConnected) View.VISIBLE else View.GONE)
        setViewVisibility(R.id.panel_disconnected, if (content.isConnected) View.GONE else View.VISIBLE)
        if (content.isConnected) content.batteries.forEach { addView(R.id.panel_rings, ringFor(it)) }
        setTextViewText(
            R.id.panel_disconnected_battery,
            content.batteries.joinToString(" · ") { listOfNotNull(it.label, it.percent).joinToString(" ") },
        )
        setViewVisibility(R.id.panel_disconnected_battery, if (content.batteries.isEmpty()) View.GONE else View.VISIBLE)
        setViewVisibility(R.id.panel_mode_bar, if (content.modes.isEmpty()) View.GONE else View.VISIBLE)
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
            R.id.panel_connect_place,
            when {
                content.title == null -> View.GONE
                // Keeps its place, so that nothing jumps.
                content.isConnecting -> View.INVISIBLE
                else -> View.VISIBLE
            },
        )
        // A check box too, see the layout. Unchecking only brings the button back, for another try.
        setCompoundButtonChecked(R.id.panel_connect, false)
        setOnCheckedChangeResponse(R.id.panel_connect, switchTo(QuickPanelAction.Connect))
    }

    private fun ringFor(battery: Battery) = item(R.layout.panel_ring) {
        setImageViewBitmap(
            R.id.panel_ring,
            RingBitmap.create(
                context = context,
                sizeDp = RING_SIZE_DP,
                fraction = battery.fraction,
                progressColor = RING_COLOR,
                trackColor = RING_TRACK_COLOR,
                charging = false,
                strokeFraction = RING_STROKE,
            ),
        )
        setImageViewResource(R.id.panel_ring_icon, battery.icon)
        setTextViewText(R.id.panel_ring_percent, battery.percent)
        setTextViewText(R.id.panel_ring_label, battery.label)
        setViewVisibility(R.id.panel_ring_label, if (battery.label == null) View.GONE else View.VISIBLE)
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
        setCompoundButtonChecked(R.id.panel_tile, tile.isOn)
        val turnOn = !tile.isOn
        setOnCheckedChangeResponse(
            R.id.panel_tile,
            when {
                // The panel can't show how the pulse goes on, so that has a popup of its own.
                tile.control == QuickControls.Control.HEART_RATE -> RemoteViews.RemoteResponse.fromPendingIntent(
                    activity(HeartRatePopUpActivity.intent(context))
                )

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
        private const val FIRST_CONTENT_TIMEOUT_MS = 1_500L
        private const val PENDING_INTENT_FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        private const val MISSED_MS = 3_000L
        private const val MISSED_TIMEOUT_MS = 50L
        private const val READING_PADDING_DP = 11
        private const val RING_SIZE_DP = 78
        private const val RING_STROKE = 0.05f
        private const val RING_COLOR = 0xFFFFFFFF.toInt()
        private const val RING_TRACK_COLOR = 0x33FFFFFF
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
                batteries = controls.device?.batteries(context).orEmpty(),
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

        private fun PodDevice.batteries(context: Context): List<Battery> {
            fun battery(@DrawableRes icon: Int, @StringRes label: Int?, level: Float) = Battery(
                icon = icon,
                label = label?.let { context.getString(it) },
                percent = formatBatteryPercent(context, level),
                fraction = level.takeIf { isKnownBattery(it) },
            )
            return if (hasDualPods) {
                listOfNotNull(
                    battery(leftPodIcon, R.string.quick_panel_battery_left, batteryLeft),
                    battery(rightPodIcon, R.string.quick_panel_battery_right, batteryRight),
                    if (hasCase) battery(caseIcon, R.string.quick_panel_battery_case, batteryCase) else null,
                )
            } else {
                listOf(battery(iconRes, null, batteryHeadset))
            }
        }
    }
}
