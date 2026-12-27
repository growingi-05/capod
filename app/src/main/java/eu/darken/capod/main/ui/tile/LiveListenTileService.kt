package eu.darken.capod.main.ui.tile

import dagger.hilt.android.AndroidEntryPoint
import eu.darken.capod.R
import eu.darken.capod.main.ui.quickpanel.QuickControls
import eu.darken.capod.main.ui.quickpanel.QuickPanelActivity
import javax.inject.Inject

@AndroidEntryPoint
class LiveListenTileService : ToggleTileService(
    control = QuickControls.Control.LIVE_LISTEN,
    labelRes = R.string.live_listen_title,
    iconRes = R.drawable.ic_tile_live_listen,
) {

    @Inject override lateinit var quickControls: QuickControls

    /** The microphone can only be opened by something on screen. */
    override fun onToggle(isOn: Boolean) {
        if (isOn) openActivityAndCollapse(QuickPanelActivity.intent(this, startLiveListen = true)) else super.onToggle(false)
    }
}
