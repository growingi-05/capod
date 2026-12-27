package eu.darken.capod.main.ui.quickpanel

import android.content.Context
import eu.darken.capod.common.MediaVolume
import eu.darken.capod.common.bluetooth.BluetoothAddress
import eu.darken.capod.common.bluetooth.BluetoothManager2
import eu.darken.capod.common.bluetooth.NudgeAttemptResult
import eu.darken.capod.common.bluetooth.NudgeAvailability
import eu.darken.capod.common.bluetooth.NudgeCapabilityStore
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.Logging.Priority.WARN
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import eu.darken.capod.common.upgrade.UpgradeRepo
import eu.darken.capod.common.upgrade.hasProAccess
import eu.darken.capod.main.ui.equalizer.EqPreset
import eu.darken.capod.pods.core.apple.aap.protocol.AapCommand
import eu.darken.capod.pods.core.apple.aap.protocol.AapSetting
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/** What the panel shows and does, for the activity and for the quick settings. */
class QuickPanelController @Inject constructor(
    private val quickControls: QuickControls,
    private val mediaVolume: MediaVolume,
    private val bluetoothManager: BluetoothManager2,
    private val nudgeCapabilityStore: NudgeCapabilityStore,
    private val upgradeRepo: UpgradeRepo,
) {

    /** What only an activity can do. */
    sealed interface Event {
        data object OpenBluetoothSettings : Event
        data object OpenUpgrade : Event
    }

    private val bondedNames: Flow<Map<BluetoothAddress, String?>> = bluetoothManager.bondedDevices()
        .map { devices -> devices.associate { it.address to it.name } }
        .catch { e ->
            log(TAG, WARN) { "No bluetooth names: ${e.message}" }
            emit(emptyMap())
        }

    val state: Flow<State> = combine(quickControls.state, mediaVolume.level, bondedNames) { controls, volume, names ->
        State(controls = controls, volume = volume, systemName = controls.device?.address?.let { names[it] })
    }

    data class State(
        val controls: QuickControls.State,
        /** 0..1 */
        val volume: Float = 0f,
        /** What the system's bluetooth settings call the earbuds. */
        val systemName: String? = null,
    ) {
        fun title(context: Context): String? = systemName ?: controls.device?.let { it.label ?: it.getLabel(context) }
    }

    fun setMode(mode: AapSetting.AncMode.Value) = quickControls.setMode(mode)

    fun setVolume(volume: Float) = mediaVolume.set(volume)

    /** Null for the tuning the earbuds come with. */
    suspend fun setPreset(preset: EqPreset?): Event? {
        log(TAG, INFO) { "setPreset($preset)" }
        if (preset == null) {
            quickControls.set(QuickControls.Control.EQUALIZER, false)
        } else if (!upgradeRepo.hasProAccess()) {
            return Event.OpenUpgrade
        } else {
            quickControls.send { AapCommand.SetCustomEq(enabled = true, low = preset.low, mid = preset.mid, high = preset.high) }
        }
        return null
    }

    suspend fun setControl(control: QuickControls.Control, isOn: Boolean): Event? {
        // Turning it off is always allowed.
        if (control == QuickControls.Control.EQUALIZER && isOn && !upgradeRepo.hasProAccess()) {
            return Event.OpenUpgrade
        }
        quickControls.set(control, isOn)
        return null
    }

    suspend fun connect(): Event? {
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
        return if (result == NudgeAttemptResult.Accepted) null else Event.OpenBluetoothSettings
    }

    companion object {
        private val TAG = logTag("QuickPanel", "Controller")
    }
}
