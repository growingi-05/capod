package eu.darken.capod.main.ui.tile

import dagger.hilt.android.AndroidEntryPoint
import eu.darken.capod.R
import eu.darken.capod.main.ui.quickpanel.QuickControls
import javax.inject.Inject

@AndroidEntryPoint
class HeartRateTileService : ToggleTileService(
    control = QuickControls.Control.HEART_RATE,
    labelRes = R.string.heart_rate_title,
    iconRes = R.drawable.ic_tile_heart_rate,
) {

    @Inject override lateinit var quickControls: QuickControls
}
