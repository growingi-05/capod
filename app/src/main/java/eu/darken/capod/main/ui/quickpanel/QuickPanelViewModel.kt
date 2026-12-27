package eu.darken.capod.main.ui.quickpanel

import android.content.Context
import android.database.ContentObserver
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.darken.capod.common.bluetooth.BluetoothManager2
import eu.darken.capod.common.bluetooth.NudgeAttemptResult
import eu.darken.capod.common.bluetooth.NudgeAvailability
import eu.darken.capod.common.bluetooth.NudgeCapabilityStore
import eu.darken.capod.common.coroutine.DispatcherProvider
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.Logging.Priority.WARN
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import eu.darken.capod.common.flow.SingleEventFlow
import eu.darken.capod.common.uix.ViewModel4
import eu.darken.capod.common.upgrade.UpgradeRepo
import eu.darken.capod.common.upgrade.hasProAccess
import eu.darken.capod.monitor.core.visibleAncModes
import eu.darken.capod.pods.core.apple.aap.protocol.AapCommand
import eu.darken.capod.pods.core.apple.aap.protocol.AapSetting
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import javax.inject.Inject

@HiltViewModel
class QuickPanelViewModel @Inject constructor(
    dispatcherProvider: DispatcherProvider,
    @ApplicationContext private val context: Context,
    private val quickControls: QuickControls,
    private val bluetoothManager: BluetoothManager2,
    private val nudgeCapabilityStore: NudgeCapabilityStore,
    private val upgradeRepo: UpgradeRepo,
) : ViewModel4(dispatcherProvider) {

    sealed interface Event {
        data object OpenBluetoothSettings : Event
        data object OpenUpgrade : Event
    }

    val events = SingleEventFlow<Event>()

    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)

    private val volume = callbackFlow {
        fun current() = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) / maxVolume.toFloat()
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(current())
            }
        }
        context.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, observer)
        send(current())
        awaitClose { context.contentResolver.unregisterContentObserver(observer) }
    }.distinctUntilChanged()

    val state = combine(quickControls.state, volume) { controls, volume ->
        val device = controls.device
        State(
            controls = controls,
            modes = if (device?.isAapReady == true && device.ancMode != null) device.visibleAncModes else emptyList(),
            currentMode = device?.pendingAncMode ?: device?.ancMode?.current,
            volume = volume,
        )
    }.asLiveState()

    data class State(
        val controls: QuickControls.State,
        val modes: List<AapSetting.AncMode.Value> = emptyList(),
        val currentMode: AapSetting.AncMode.Value? = null,
        /** 0..1 */
        val volume: Float = 0f,
    ) {
        val isConnected: Boolean get() = controls.device?.isAapReady == true
    }

    fun setMode(mode: AapSetting.AncMode.Value) {
        log(TAG, INFO) { "setMode($mode)" }
        quickControls.send { AapCommand.SetAncMode(mode) }
    }

    fun setVolume(volume: Float) {
        val index = (volume * maxVolume).toInt().coerceIn(0, maxVolume)
        try {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, index, 0)
        } catch (e: SecurityException) {
            // Do not disturb can refuse muting.
            log(TAG, WARN) { "setVolume($index) refused: ${e.message}" }
        }
    }

    fun setControl(control: QuickControls.Control, isOn: Boolean) = launch {
        // Same as in the equalizer screen
        if (control == QuickControls.Control.EQUALIZER && !upgradeRepo.hasProAccess()) {
            events.emit(Event.OpenUpgrade)
        } else {
            quickControls.set(control, isOn)
        }
    }

    fun connect() = launch {
        val address = quickControls.state.first().device?.address
        val result = try {
            val bonded = bluetoothManager.bondedDevices().first().firstOrNull { it.address == address }
            when {
                bonded == null || nudgeCapabilityStore.availability.value == NudgeAvailability.BROKEN -> null
                else -> bluetoothManager.nudgeConnection(bonded).also { nudgeCapabilityStore.record(it) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log(TAG, WARN) { "connect() failed: ${e.message}" }
            null
        }
        log(TAG, INFO) { "connect(): $result" }
        if (result != NudgeAttemptResult.Accepted) events.emit(Event.OpenBluetoothSettings)
    }

    companion object {
        private val TAG = logTag("QuickPanel", "VM")
    }
}
