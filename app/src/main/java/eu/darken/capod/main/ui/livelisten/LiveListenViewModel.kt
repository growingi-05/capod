package eu.darken.capod.main.ui.livelisten

import dagger.hilt.android.lifecycle.HiltViewModel
import eu.darken.capod.common.coroutine.DispatcherProvider
import eu.darken.capod.common.datastore.value
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import eu.darken.capod.common.livelisten.LiveListen
import eu.darken.capod.common.uix.ViewModel4
import eu.darken.capod.main.core.GeneralSettings
import kotlinx.coroutines.flow.combine
import javax.inject.Inject

@HiltViewModel
class LiveListenViewModel @Inject constructor(
    dispatcherProvider: DispatcherProvider,
    liveListen: LiveListen,
    private val generalSettings: GeneralSettings,
) : ViewModel4(dispatcherProvider) {

    val state = combine(liveListen.status, generalSettings.liveListenGain.flow) { status, gain ->
        State(status, gain)
    }.asLiveState()

    data class State(
        val status: LiveListen.Status = LiveListen.Status.OFF,
        val gain: Float = LiveListen.GAIN_RANGE.start,
    )

    fun setGain(gain: Float) = launch {
        log(TAG, INFO) { "setGain($gain)" }
        generalSettings.liveListenGain.value(gain)
    }

    companion object {
        private val TAG = logTag("LiveListen", "VM")
    }
}
