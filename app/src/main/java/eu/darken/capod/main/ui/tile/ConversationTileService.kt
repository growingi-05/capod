package eu.darken.capod.main.ui.tile

import dagger.hilt.android.AndroidEntryPoint
import eu.darken.capod.R
import eu.darken.capod.main.ui.quickpanel.QuickControls
import javax.inject.Inject

@AndroidEntryPoint
class ConversationTileService : ToggleTileService(
    control = QuickControls.Control.CONVERSATION,
    labelRes = R.string.conversation_awareness_label,
    iconRes = R.drawable.ic_tile_conversation,
) {

    @Inject override lateinit var quickControls: QuickControls
}
