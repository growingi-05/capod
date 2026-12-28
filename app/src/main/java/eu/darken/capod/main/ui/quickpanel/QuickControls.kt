package eu.darken.capod.main.ui.quickpanel

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.darken.capod.BuildConfig
import eu.darken.capod.R
import eu.darken.capod.common.coroutine.AppScope
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.Logging.Priority.WARN
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import eu.darken.capod.common.livelisten.LiveListen
import eu.darken.capod.common.livelisten.LiveListenService
import eu.darken.capod.monitor.core.DeviceMonitor
import eu.darken.capod.monitor.core.PodDevice
import eu.darken.capod.monitor.core.visibleAncModes
import eu.darken.capod.monitor.core.heartrate.HeartRateMonitor
import eu.darken.capod.monitor.core.heartrate.HeartRateTracker
import eu.darken.capod.pods.core.apple.aap.AapConnectionManager
import eu.darken.capod.pods.core.apple.aap.protocol.AapCommand
import eu.darken.capod.pods.core.apple.aap.protocol.AapSetting
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** The switches shared by the quick settings tiles and the panel behind them. */
@Singleton
class QuickControls @Inject constructor(
    @ApplicationContext private val context: Context,
    @AppScope private val appScope: CoroutineScope,
    private val deviceMonitor: DeviceMonitor,
    private val aapManager: AapConnectionManager,
    private val heartRateTracker: HeartRateTracker,
    liveListen: LiveListen,
) {

    enum class Control { CONVERSATION, HEART_RATE, LIVE_LISTEN, PERSONALIZED_VOLUME, EQUALIZER, SLEEP }

    data class Toggle(
        val control: Control,
        val isOn: Boolean,
        val heartRate: HeartRateMonitor.State? = null,
        val liveListen: LiveListen.Status? = null,
    ) {
        val bpm: Int? get() = (heartRate as? HeartRateMonitor.State.Reading)?.bpm

        /** Null when there is nothing to say beyond on and off. */
        fun detail(context: Context): String? = when {
            heartRate is HeartRateMonitor.State.Reading ->
                "${heartRate.bpm} ${context.getString(R.string.heart_rate_unit_bpm)}"

            heartRate == HeartRateMonitor.State.Measuring -> context.getString(R.string.heart_rate_measuring_short)
            heartRate == HeartRateMonitor.State.NotWorn -> context.getString(R.string.headset_not_being_worn_label)
            heartRate == HeartRateMonitor.State.NoSensor -> context.getString(R.string.heart_rate_no_sensor_short)
            liveListen == LiveListen.Status.NO_HEADPHONES || liveListen == LiveListen.Status.FAILED ->
                context.getString(R.string.live_listen_failed_short)

            else -> null
        }
    }

    data class State(
        val device: PodDevice?,
        /** Only what the connected earbuds support. */
        val toggles: List<Toggle>,
    ) {
        val isConnected: Boolean get() = device?.isAapReady == true

        val modes: List<AapSetting.AncMode.Value>
            get() = if (isConnected && device?.ancMode != null) device.visibleAncModes else emptyList()

        val currentMode: AapSetting.AncMode.Value? get() = device?.pendingAncMode ?: device?.ancMode?.current

        fun toggle(control: Control): Toggle? = toggles.firstOrNull { it.control == control }
    }

    val state: Flow<State> = combine(
        deviceMonitor.primaryDeviceByTier,
        heartRateTracker.state,
        liveListen.status,
    ) { device, heartRate, liveListenStatus ->
        State(device, togglesFor(device, heartRate, liveListenStatus, BuildConfig.WITH_EXTRAS))
    }.distinctUntilChanged()

    fun set(control: Control, isOn: Boolean) {
        log(TAG, INFO) { "set($control, $isOn)" }
        when (control) {
            Control.HEART_RATE -> heartRateTracker.setEnabled(isOn)
            Control.LIVE_LISTEN -> context.startService(
                if (isOn) LiveListenService.startIntent(context) else LiveListenService.stopIntent(context)
            )

            Control.CONVERSATION -> send { AapCommand.SetConversationalAwareness(isOn) }
            Control.PERSONALIZED_VOLUME -> send { AapCommand.SetPersonalizedVolume(isOn) }
            Control.SLEEP -> send { AapCommand.SetSleepDetection(isOn) }
            Control.EQUALIZER -> send { device ->
                device.customEq?.let { AapCommand.SetCustomEq(enabled = isOn, low = it.low, mid = it.mid, high = it.high) }
            }
        }
    }

    fun setMode(mode: AapSetting.AncMode.Value) {
        log(TAG, INFO) { "setMode($mode)" }
        send { AapCommand.SetAncMode(mode) }
    }

    fun send(command: (PodDevice) -> AapCommand?) {
        appScope.launch {
            val device = deviceMonitor.primaryDeviceByTier.first() ?: return@launch
            val address = device.address ?: return@launch
            try {
                command(device)?.let { aapManager.sendCommand(address, it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log(TAG, WARN) { "Failed to send: ${e.message}" }
            }
        }
    }

    companion object {
        private val TAG = logTag("QuickControls")

        internal fun togglesFor(
            device: PodDevice?,
            heartRate: HeartRateMonitor.State?,
            liveListen: LiveListen.Status,
            withLiveListen: Boolean,
        ): List<Toggle> {
            if (device?.isAapReady != true) return emptyList()
            return buildList {
                device.customEq?.let { add(Toggle(Control.EQUALIZER, it.enabled)) }
                if (device.model.features.hasHeartRate) {
                    add(Toggle(Control.HEART_RATE, isOn = heartRate != null, heartRate = heartRate))
                }
                device.conversationalAwareness?.let { add(Toggle(Control.CONVERSATION, it.enabled)) }
                if (withLiveListen) {
                    add(Toggle(Control.LIVE_LISTEN, liveListen == LiveListen.Status.RUNNING, liveListen = liveListen))
                }
                device.personalizedVolume?.let { add(Toggle(Control.PERSONALIZED_VOLUME, it.enabled)) }
                device.sleepDetection?.let { add(Toggle(Control.SLEEP, it.enabled)) }
            }
        }
    }
}
