package eu.darken.capod.main.ui.tile

import android.content.ComponentName
import android.content.Context
import android.service.quicksettings.TileService
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.darken.capod.common.debug.logging.Logging.Priority.WARN
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import eu.darken.capod.common.flow.throttleLatest
import eu.darken.capod.main.ui.quickpanel.QuickPanelDetail
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps what Samsung's quick settings remember of the tiles up to date.
 *
 * They only show the panel of a tile whose service they are bound to, and bind it when they are opened, or not at all
 * while there are too many tiles. Holding the tile before that did nothing. For a tile with
 * SEM_ACTIVE_TILE_SUPPORT_SEM_PLATFORM_VER they keep the last panel instead, but only fetch a new one when asked to.
 */
@Singleton
class DetailTileUpdater @Inject constructor(
    @ApplicationContext private val context: Context,
    private val detail: QuickPanelDetail,
) {

    /** While collected. A pulse changes every second, that often would be a waste. */
    fun monitor(): Flow<Unit> = merge(
        detail.content.map { it.withoutReadings() }.distinctUntilChanged().map { },
        detail.content.map { content -> content.tiles.map { it.reading } }.distinctUntilChanged().map { }
            .throttleLatest(READING_INTERVAL_MS),
    ).throttleLatest(INTERVAL_MS).onEach { update() }

    fun update() = TILES.forEach { tile ->
        try {
            TileService.requestListeningState(context, ComponentName(context, tile))
        } catch (e: Exception) {
            log(TAG, WARN) { "Can't update ${tile.simpleName}: ${e.message}" }
        }
    }

    companion object {
        private val TAG = logTag("Tile", "Detail", "Updater")
        private const val INTERVAL_MS = 500L
        private const val READING_INTERVAL_MS = 5_000L
        private val TILES = listOf(
            QuickPanelTileService::class.java,
            HeartRateTileService::class.java,
            ConversationTileService::class.java,
            LiveListenTileService::class.java,
        )
    }
}
