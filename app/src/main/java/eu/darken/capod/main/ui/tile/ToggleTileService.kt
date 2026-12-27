package eu.darken.capod.main.ui.tile

import android.service.quicksettings.Tile
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import eu.darken.capod.R
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import eu.darken.capod.common.flow.throttleLatest
import eu.darken.capod.main.ui.quickpanel.QuickControls
import eu.darken.capod.main.ui.quickpanel.QuickPanelActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach

/** A quick settings tile that switches one of the [QuickControls]. */
abstract class ToggleTileService(
    private val control: QuickControls.Control,
    @StringRes private val labelRes: Int,
    @DrawableRes private val iconRes: Int,
) : DetailTileService() {

    abstract val quickControls: QuickControls

    private var listenScope: CoroutineScope? = null
    private var toggle: QuickControls.Toggle? = null

    override fun onStartListening() {
        super.onStartListening()
        listenScope?.cancel()
        listenScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scope ->
            quickControls.state
                .map { it.toggle(control) }
                .throttleLatest(500)
                .onEach { render(it) }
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
        val current = toggle
        log(TAG, INFO) { "onClick($control): $current" }
        if (current == null) {
            openActivityAndCollapse(QuickPanelActivity.intent(this))
        } else {
            onToggle(!current.isOn)
        }
    }

    protected open fun onToggle(isOn: Boolean) = quickControls.set(control, isOn)

    private fun render(new: QuickControls.Toggle?) {
        toggle = new
        qsTile?.show(
            context = this,
            label = getString(labelRes),
            subtitle = when {
                new == null -> getString(R.string.anc_widget_aap_not_connected_label)
                else -> new.detail(this) ?: getString(if (new.isOn) R.string.quick_toggle_on else R.string.quick_toggle_off)
            },
            iconRes = iconRes,
            state = if (new?.isOn == true) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE,
        )
    }

    companion object {
        private val TAG = logTag("Tile", "Toggle")
    }
}
