package eu.darken.capod.main.ui.heartrate

import dagger.hilt.android.lifecycle.HiltViewModel
import eu.darken.capod.common.coroutine.DispatcherProvider
import eu.darken.capod.common.uix.ViewModel4
import eu.darken.capod.monitor.core.heartrate.HeartRateMonitor
import eu.darken.capod.monitor.core.heartrate.HeartRateTracker
import kotlinx.coroutines.flow.scan
import javax.inject.Inject

/** Opening the popup starts measuring, which goes on without it until the user ends it. */
@HiltViewModel
class HeartRatePopUpViewModel @Inject constructor(
    dispatcherProvider: DispatcherProvider,
    private val tracker: HeartRateTracker,
) : ViewModel4(dispatcherProvider) {

    init {
        tracker.setEnabled(true)
    }

    val state = tracker.state.scan(HeartRateViewModel.State()) { last, measurement ->
        HeartRateViewModel.State(
            measurement = measurement,
            history = (measurement as? HeartRateMonitor.State.Reading)
                ?.let { last.history.plus(HeartRateHistory.Point(it.bpm, it.at)) }
                ?: last.history,
        )
    }.asLiveState()

    fun setMeasuring(isOn: Boolean) = tracker.setEnabled(isOn)
}
