package eu.darken.capod.monitor.core.heartrate

import eu.darken.capod.common.coroutine.AppScope
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import eu.darken.capod.monitor.core.DeviceMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps measuring without an open screen, for the notification and the quick settings. Not remembered across app
 * restarts, so the sensor never drains the earbuds without the user having turned it on.
 */
@Singleton
class HeartRateTracker @Inject constructor(
    @AppScope appScope: CoroutineScope,
    deviceMonitor: DeviceMonitor,
    heartRateMonitor: HeartRateMonitor,
) {

    private val isEnabled = MutableStateFlow(false)

    /** Null while turned off. */
    val state: StateFlow<HeartRateMonitor.State?> = isEnabled
        .flatMapLatest { enabled ->
            if (!enabled) return@flatMapLatest flowOf(null)
            deviceMonitor.primaryDeviceByTier
                .map { device -> device?.takeIf { it.model.features.hasHeartRate }?.profileId }
                .distinctUntilChanged()
                .flatMapLatest { profileId ->
                    if (profileId == null) flowOf(HeartRateMonitor.State.NotConnected)
                    else heartRateMonitor.measure(profileId)
                }
        }
        .distinctUntilChanged()
        .transformLatest { state ->
            emit(state)
            if (state == HeartRateMonitor.State.NotConnected) {
                delay(DISCONNECT_TIMEOUT_MS)
                log(TAG, INFO) { "Still not connected, turning off" }
                isEnabled.value = false
            }
        }
        .stateIn(appScope, SharingStarted.Eagerly, null)

    fun setEnabled(enabled: Boolean) {
        log(TAG, INFO) { "setEnabled($enabled)" }
        isEnabled.value = enabled
    }

    companion object {
        private val TAG = logTag("Monitor", "HeartRate", "Tracker")
        internal const val DISCONNECT_TIMEOUT_MS = 60_000L
    }
}
