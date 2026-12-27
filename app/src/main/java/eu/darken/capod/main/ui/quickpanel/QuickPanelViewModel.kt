package eu.darken.capod.main.ui.quickpanel

import dagger.hilt.android.lifecycle.HiltViewModel
import eu.darken.capod.common.coroutine.DispatcherProvider
import eu.darken.capod.common.flow.SingleEventFlow
import eu.darken.capod.common.uix.ViewModel4
import eu.darken.capod.main.ui.equalizer.EqPreset
import eu.darken.capod.pods.core.apple.aap.protocol.AapSetting
import javax.inject.Inject

@HiltViewModel
class QuickPanelViewModel @Inject constructor(
    dispatcherProvider: DispatcherProvider,
    private val controller: QuickPanelController,
) : ViewModel4(dispatcherProvider) {

    val events = SingleEventFlow<QuickPanelController.Event>()

    val state = controller.state.asLiveState()

    fun setMode(mode: AapSetting.AncMode.Value) = controller.setMode(mode)

    fun setVolume(volume: Float) = controller.setVolume(volume)

    fun setPreset(preset: EqPreset?) = launch { controller.setPreset(preset)?.let { events.emit(it) } }

    fun setControl(control: QuickControls.Control, isOn: Boolean) = launch {
        controller.setControl(control, isOn)?.let { events.emit(it) }
    }

    fun connect() = launch { controller.connect()?.let { events.emit(it) } }
}
