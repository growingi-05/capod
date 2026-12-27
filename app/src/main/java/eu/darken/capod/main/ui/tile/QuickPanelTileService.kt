package eu.darken.capod.main.ui.tile

import android.service.quicksettings.Tile
import dagger.hilt.android.AndroidEntryPoint
import eu.darken.capod.R
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import eu.darken.capod.common.flow.throttleLatest
import eu.darken.capod.main.ui.quickpanel.QuickControls
import eu.darken.capod.main.ui.quickpanel.QuickPanelActivity
import eu.darken.capod.main.ui.quickpanel.QuickPanelOverlay
import eu.darken.capod.monitor.ui.lowestKnownPercent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import javax.inject.Inject

/** Opens the panel with the volume bar and everything else, without leaving the quick settings where possible. */
@AndroidEntryPoint
class QuickPanelTileService : DetailTileService() {

    @Inject lateinit var quickControls: QuickControls
    @Inject lateinit var overlay: QuickPanelOverlay

    private var listenScope: CoroutineScope? = null

    override fun onStartListening() {
        super.onStartListening()
        listenScope?.cancel()
        listenScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scope ->
            quickControls.state.throttleLatest(500).onEach { render(it) }.launchIn(scope)
        }
    }

    override fun onStopListening() {
        super.onStopListening()
        listenScope?.cancel()
        listenScope = null
    }

    override fun onDestroy() {
        listenScope?.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        log(TAG, INFO) { "onClick()" }
        if (!overlay.show()) openActivityAndCollapse(QuickPanelActivity.intent(this))
    }

    private fun render(state: QuickControls.State) {
        val percent = state.device?.let { device ->
            if (device.hasDualPods) lowestKnownPercent(device.batteryLeft, device.batteryRight)
            else lowestKnownPercent(device.batteryHeadset)
        }
        qsTile?.show(
            context = this,
            label = getString(R.string.app_name),
            subtitle = when {
                !state.isConnected -> getString(R.string.anc_widget_aap_not_connected_label)
                else -> percent?.let { "$it%" }
            },
            iconRes = R.drawable.device_earbuds_generic_both,
            state = if (state.isConnected) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE,
        )
    }

    companion object {
        private val TAG = logTag("Tile", "QuickPanel")
    }
}
