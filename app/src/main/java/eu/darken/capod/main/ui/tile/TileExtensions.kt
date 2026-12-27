package eu.darken.capod.main.ui.tile

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.DrawableRes
import eu.darken.capod.common.hasApiLevel

@SuppressLint("NewApi")
internal fun Tile.show(context: Context, label: String, subtitle: String?, @DrawableRes iconRes: Int, state: Int) {
    icon = Icon.createWithResource(context, iconRes)
    this.state = state
    if (hasApiLevel(29)) {
        this.label = label
        this.subtitle = subtitle
    } else {
        // Pre-API 29 tiles can't show a subtitle; fold it into the label.
        this.label = listOfNotNull(label, subtitle).joinToString(" · ")
    }
    if (hasApiLevel(30)) stateDescription = subtitle
    updateTile()
}

@SuppressLint("NewApi")
internal fun TileService.openActivityAndCollapse(intent: Intent) {
    if (hasApiLevel(34)) {
        startActivityAndCollapse(
            PendingIntent.getActivity(
                this,
                intent.filterHashCode(),
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        )
    } else {
        @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
        startActivityAndCollapse(intent)
    }
}
