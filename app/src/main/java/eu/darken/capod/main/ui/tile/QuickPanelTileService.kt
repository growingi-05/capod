package eu.darken.capod.main.ui.tile

import android.content.Intent
import android.service.quicksettings.Tile
import dagger.hilt.android.AndroidEntryPoint
import eu.darken.capod.R
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import eu.darken.capod.common.flow.throttleLatest
import eu.darken.capod.main.ui.MainActivity
import eu.darken.capod.main.ui.components.iconDrawableRes
import eu.darken.capod.main.ui.components.shortLabel
import eu.darken.capod.main.ui.quickpanel.QuickPanelController
import eu.darken.capod.main.ui.quickpanel.QuickPanelReopener
import eu.darken.capod.monitor.ui.lowestKnownPercent
import eu.darken.capod.pods.core.apple.aap.protocol.AapSetting
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

/**
 * The earbuds as one tile, named like in the bluetooth settings. A tap cycles the noise modes as [AncTileService]
 * does, holding it opens the panel with everything else.
 */
@AndroidEntryPoint
class QuickPanelTileService : DetailTileService() {

    @Inject lateinit var ancState: AncTileStateStore
    @Inject lateinit var ancSender: AncTileSendCoordinator
    @Inject lateinit var panelReopener: QuickPanelReopener

    private var listenScope: CoroutineScope? = null

    override fun onStartListening() {
        super.onStartListening()
        listenScope?.cancel()
        listenScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scope ->
            combine(ancState.state, panelController.state) { anc, panel -> anc to panel }
                .throttleLatest(250)
                .onEach { (anc, panel) -> render(anc, panel) }
                .launchIn(scope)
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
        val state = ancState.currentState()
        log(TAG, INFO) { "onClick(): $state" }
        when (state) {
            AncTileState.NotPro, AncTileState.PermissionRequired -> openActivityAndCollapse(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(MainActivity.EXTRA_NAVIGATE_TO_UPGRADE, true)
            )

            is AncTileState.Active -> {
                val address = state.deviceAddress ?: return
                val next = pickNextMode(state.visible, state.current, state.pending) ?: return
                if (next != (state.pending ?: state.current)) ancSender.scheduleSetAncMode(address, next, 1.seconds)
            }

            AncTileState.NotConnected -> connect()
            AncTileState.BluetoothOff, AncTileState.NoDevice, AncTileState.NoAncSupport, AncTileState.Connecting -> Unit
        }
    }

    private fun render(anc: AncTileState, panel: QuickPanelController.State) {
        val mode = (anc as? AncTileState.Active)?.let { active ->
            active.pending?.takeIf { it in active.visible } ?: active.current
        }
        val percent = panel.controls.device?.let { device ->
            if (device.hasDualPods) lowestKnownPercent(device.batteryLeft, device.batteryRight)
            else lowestKnownPercent(device.batteryHeadset)
        }?.let { "$it%" }
        val label = panel.title(this) ?: getString(R.string.app_name)
        val subtitle = when (anc) {
                is AncTileState.Active -> listOfNotNull(mode?.shortLabel(this), percent).joinToString(" · ")
                AncTileState.NotPro -> getString(R.string.common_upgrade_required_label)
                AncTileState.PermissionRequired -> getString(R.string.tile_anc_subtitle_permission_required)
                AncTileState.BluetoothOff -> getString(R.string.tile_anc_subtitle_bluetooth_off)
                AncTileState.NoDevice -> getString(R.string.tile_anc_subtitle_no_device)
                AncTileState.Connecting -> getString(R.string.anc_widget_aap_connecting_label)
                AncTileState.NotConnected -> getString(R.string.anc_widget_aap_not_connected_label)
                AncTileState.NoAncSupport ->
                    if (panel.controls.isConnected) percent else getString(R.string.anc_widget_aap_not_connected_label)
            }
        panelReopener.onTileShown(label, subtitle)
        qsTile?.show(
            context = this,
            label = label,
            subtitle = subtitle,
            iconRes = mode?.iconDrawableRes() ?: R.drawable.ic_tile_earbuds,
            // Never unavailable: that would block holding the tile too.
            state = when {
                mode == AapSetting.AncMode.Value.OFF -> Tile.STATE_INACTIVE
                panel.controls.isConnected -> Tile.STATE_ACTIVE
                else -> Tile.STATE_INACTIVE
            },
        )
    }

    companion object {
        private val TAG = logTag("Tile", "QuickPanel")
    }
}
