package eu.darken.capod.main.ui.heartrate

import dagger.hilt.android.lifecycle.HiltViewModel
import eu.darken.capod.common.coroutine.DispatcherProvider
import eu.darken.capod.common.datastore.value
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import eu.darken.capod.common.uix.ViewModel4
import eu.darken.capod.main.core.GeneralSettings
import eu.darken.capod.monitor.core.heartrate.HealthConnectRecorder
import eu.darken.capod.monitor.core.heartrate.HeartRateMonitor
import eu.darken.capod.profiles.core.ProfileId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import javax.inject.Inject

@HiltViewModel
class HeartRateViewModel @Inject constructor(
    dispatcherProvider: DispatcherProvider,
    private val heartRateMonitor: HeartRateMonitor,
    private val generalSettings: GeneralSettings,
    private val healthConnect: HealthConnectRecorder,
) : ViewModel4(dispatcherProvider) {

    private val targetProfileId = MutableStateFlow<ProfileId?>(null)
    private val isRunning = MutableStateFlow(true)
    private val history = MutableStateFlow(HeartRateHistory())
    private val hasAccess = MutableStateFlow(healthConnect.hasPermission)

    fun initialize(profileId: ProfileId) {
        targetProfileId.value = profileId
    }

    /** Cold on purpose: the sensor runs while the screen collects this and stops with it. */
    val state: Flow<State> = targetProfileId.flatMapLatest { profileId ->
        if (profileId == null) return@flatMapLatest emptyFlow()
        val measurement = isRunning
            .flatMapLatest { running ->
                if (running) heartRateMonitor.measure(profileId).map { it as HeartRateMonitor.State? } else flowOf(null)
            }
            .onEach { state ->
                if (state is HeartRateMonitor.State.Reading) {
                    history.update { it.plus(HeartRateHistory.Point(state.bpm, state.at)) }
                }
            }
        combine(
            measurement,
            history,
            generalSettings.isHealthConnectEnabled.flow,
            hasAccess,
        ) { current, points, isHealthConnectOn, hasAccess ->
            State(current, points, (isHealthConnectOn && hasAccess).takeIf { healthConnect.isSupported })
        }.distinctUntilChanged()
    }

    data class State(
        /** Null while the user paused the measurement. */
        val measurement: HeartRateMonitor.State? = null,
        val history: HeartRateHistory = HeartRateHistory(),
        /** Null if this phone has none. */
        val isHealthConnectOn: Boolean? = null,
    )

    val hasHealthConnectAccess: Boolean get() = healthConnect.hasPermission

    fun refreshHealthConnectAccess() {
        hasAccess.value = hasHealthConnectAccess
    }

    fun setHealthConnect(enabled: Boolean) = launch {
        log(TAG, INFO) { "setHealthConnect($enabled)" }
        refreshHealthConnectAccess()
        generalSettings.isHealthConnectEnabled.value(enabled)
    }

    fun toggle() {
        log(TAG, INFO) { "toggle()" }
        isRunning.update { !it }
    }

    companion object {
        private val TAG = logTag("HeartRate", "VM")
    }
}
