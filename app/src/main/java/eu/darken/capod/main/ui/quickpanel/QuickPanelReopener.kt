package eu.darken.capod.main.ui.quickpanel

import android.content.Context
import android.view.ViewConfiguration
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.darken.capod.R
import eu.darken.capod.common.coroutine.AppScope
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.Logging.Priority.WARN
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Closes and opens the panel once the earbuds connect while it says that they aren't.
 *
 * One UI 9 puts the view on screen when the panel opens and never again, no matter what a tile tells it. So this does
 * what the user would do, with the hands of [QuickPanelReopenService], which only runs while they grant that access.
 */
@Singleton
class QuickPanelReopener @Inject constructor(
    @ApplicationContext private val context: Context,
    @AppScope private val appScope: CoroutineScope,
    private val detail: QuickPanelDetail,
) {

    interface Hands {
        /** What the quick settings show, empty if they are closed. */
        suspend fun look(): List<ShadeFinder.Node>
        suspend fun touch(point: ShadeFinder.Point, durationMs: Long): Boolean
        suspend fun back()
    }

    private val _isServiceRunning = MutableStateFlow(false)
    val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

    @Volatile private var hands: Hands? = null
    @Volatile private var tile: ShadeFinder.Tile? = null
    private var job: Job? = null

    fun attach(hands: Hands) {
        this.hands = hands
        _isServiceRunning.value = true
    }

    fun detach() {
        hands = null
        _isServiceRunning.value = false
        synchronized(this) { job?.cancel() }
    }

    /** What to look for to open the panel again. */
    fun onTileShown(label: String, subtitle: String?) {
        tile = ShadeFinder.Tile(label, subtitle)
    }

    /** The quick settings asked for the panel, which doesn't have to mean that it opens. */
    fun onServed(content: QuickPanelDetail.Content) {
        val hands = hands
        if (content.isConnected || hands == null) return
        synchronized(this) {
            if (job?.isActive == true) return
            job = appScope.launch {
                delay(OPENING_MS)
                if (!ShadeFinder.isDisconnectedPanelOpen(hands.look(), context.packageName)) return@launch
                log(TAG, INFO) { "Open without a connection, waiting for one" }
                withTimeoutOrNull(WAIT_MS) { awaitConnected() } ?: return@launch
                val isOpen = reopen(hands)
                log(TAG, if (isOpen) INFO else WARN) { "Opened again: $isOpen" }
            }
        }
    }

    /** With everything there is to show, because this can only be done once. */
    private suspend fun awaitConnected() {
        detail.content.first { it.isConnected }
        withTimeoutOrNull(COMPLETE_MS) { detail.content.first { it.isConnected && it.modes.isNotEmpty() } }
        delay(SETTLE_MS)
    }

    private suspend fun reopen(hands: Hands): Boolean {
        val open = hands.look()
        if (!ShadeFinder.isDisconnectedPanelOpen(open, context.packageName)) {
            log(TAG, INFO) { "Closed by now, nothing to do" }
            return false
        }
        if (!close(hands, open)) {
            log(TAG, WARN) { "Can't close the panel: ${describe(hands.look())}" }
            return false
        }
        repeat(HOLD_ATTEMPTS) { attempt ->
            val point = findTile(hands)
            if (point == null) {
                log(TAG, WARN) { "Tile not found: ${describe(hands.look())}" }
                return false
            }
            // Too short would be a tap, which switches the noise mode.
            val isHeld = hands.touch(point, ViewConfiguration.getLongPressTimeout() + HOLD_EXTRA_MS)
            log(TAG, INFO) { "Held the tile at $point: $isHeld (${attempt + 1})" }
            if (awaitPanel(hands, isOpen = true, OPEN_TIMEOUT_MS)) return true
        }
        return false
    }

    private suspend fun close(hands: Hands, open: List<ShadeFinder.Node>): Boolean {
        val done = ShadeFinder.findDone(open, context.packageName)
        log(TAG, INFO) { "Closing the panel, done button at $done" }
        if (done != null && hands.touch(done, TAP_MS) && awaitPanel(hands, isOpen = false, CLOSE_TIMEOUT_MS)) return true
        hands.back()
        return awaitPanel(hands, isOpen = false, CLOSE_TIMEOUT_MS)
    }

    private suspend fun awaitPanel(hands: Hands, isOpen: Boolean, timeoutMs: Long): Boolean = withTimeoutOrNull(timeoutMs) {
        while (ShadeFinder.isPanelOpen(hands.look(), context.packageName) != isOpen) delay(LOOK_MS)
        true
    } ?: false

    /** Once it stopped moving. */
    private suspend fun findTile(hands: Hands): ShadeFinder.Point? = withTimeoutOrNull(TILE_TIMEOUT_MS) {
        var last: ShadeFinder.Point? = null
        while (true) {
            val tile = tile ?: ShadeFinder.Tile(context.getString(R.string.app_name), null)
            val point = ShadeFinder.findTile(hands.look(), tile)
            if (point != null && point == last) return@withTimeoutOrNull point
            last = point
            delay(LOOK_MS)
        }
        @Suppress("UNREACHABLE_CODE")
        null
    }

    /** For error reports, so without what is written there. */
    private fun describe(nodes: List<ShadeFinder.Node>): String = nodes.take(MAX_DESCRIBED).joinToString(prefix = "${nodes.size} views ") {
        val isNamed = tile?.let { tile -> listOf(it.text, it.description).any { says -> says?.contains(tile.label) == true } }
        "${it.viewId?.substringAfterLast('/')}[${it.left},${it.top}][${it.right},${it.bottom}] " +
                "text=${it.text?.length} description=${it.description?.length} named=$isNamed"
    }

    companion object {
        private val TAG = logTag("QuickPanel", "Reopener")
        private const val OPENING_MS = 1_500L
        private const val WAIT_MS = 3 * 60_000L
        private const val COMPLETE_MS = 3_000L
        private const val SETTLE_MS = 500L
        private const val LOOK_MS = 100L
        private const val TAP_MS = 60L
        private const val HOLD_EXTRA_MS = 300L
        private const val HOLD_ATTEMPTS = 2
        private const val CLOSE_TIMEOUT_MS = 2_000L
        private const val TILE_TIMEOUT_MS = 3_000L
        private const val OPEN_TIMEOUT_MS = 2_000L
        private const val MAX_DESCRIBED = 80
    }
}
