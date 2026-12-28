package eu.darken.capod.main.ui.quickpanel

import android.os.Build
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import eu.darken.capod.common.TimeSource
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.Logging.Priority.WARN
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps the open panel in line with the earbuds.
 *
 * Samsung's quick settings fetch a new view whenever they are told to, but One UI 9 goes on showing the first one. So
 * the views report when they are drawn, see [PanelDragBars.signal], and what works to get one on screen is found by
 * trying.
 */
@Singleton
class QuickPanelScreen @Inject constructor(
    private val detail: QuickPanelDetail,
    private val timeSource: TimeSource,
) {

    private enum class Method {
        /** Another layout id, in case the view is only replaced if it looks like a different one. */
        OTHER_LAYOUT,

        /** No view for a moment, so that the next one has to be put in anew. */
        BLANK,
    }

    private class Served(
        val generation: Int,
        val content: QuickPanelDetail.Content,
        val views: RemoteViews,
    )

    /** What is on screen, together with what the quick settings switched themselves since. */
    private val shown = MutableStateFlow<QuickPanelDetail.Content?>(null)

    private val drawn = MutableSharedFlow<Int>(replay = 1, extraBufferCapacity = 16)

    private var lastServed: Served? = null
    private val history = LinkedHashMap<Int, QuickPanelDetail.Content>()
    private var generation = 0
    private var isOtherLayout = false

    @Volatile private var isBlank = false
    @Volatile private var hasSignal = false
    @Volatile private var actionAt = Instant.EPOCH
    private var redrawnAt = Instant.EPOCH

    private var working: Method? = null
    private var failures = 0

    /** Asked for with every frame while the panel opens, so the same content gets the same view. Null to show nothing. */
    @RequiresApi(Build.VERSION_CODES.S)
    fun views(): RemoteViews? {
        if (isBlank) return null
        val content = detail.currentContent() ?: QuickPanelDetail.Content(title = null, volume = 0, isLoading = true)
        return synchronized(this) {
            val served = lastServed?.takeIf { it.content == content } ?: Served(
                generation = ++generation,
                content = content,
                views = detail.viewsFor(content, generation, isOtherLayout),
            ).also {
                log(TAG, INFO) { "Serving #${it.generation}: $content" }
                lastServed = it
                history[it.generation] = content
                if (history.size > MAX_HISTORY) history.remove(history.keys.first())
            }
            // Without a signal the best guess is that it is shown.
            if (!hasSignal) shown.value = content
            served.views
        }
    }

    fun onDrawn(generation: Int) {
        log(TAG, INFO) { "#$generation is on screen" }
        val content = synchronized(this) { history[generation] } ?: return
        hasSignal = true
        shown.value = content
        drawn.tryEmit(generation)
    }

    /** The quick settings show a tap themselves. */
    fun onAction(action: QuickPanelAction) {
        actionAt = timeSource.now()
        shown.update { it?.after(action) }
    }

    /** Until the panel is closed. [update] tells the quick settings to fetch the view, false if they didn't. */
    suspend fun keepCurrent(update: suspend () -> Boolean) {
        // Just opened, so what an earlier view showed doesn't count.
        if (hasSignal) shown.value = null
        while (true) {
            combine(detail.content, shown) { content, shown -> isOutdated(content, shown) }.first { it }
            // What was tapped takes a moment to happen, or doesn't.
            delay((ACTION_SETTLE - Duration.between(actionAt, timeSource.now())).toMillis().coerceIn(MIN_PAUSE_MS, ACTION_SETTLE.toMillis()))
            detail.awaitRelease()
            val content = detail.currentContent() ?: continue
            if (!isOutdated(content, shown.value)) continue
            if (!redraw(update)) break
            redrawnAt = timeSource.now()
        }
        log(TAG, INFO) { "Done, the panel is closed or can't be updated" }
    }

    private fun isOutdated(content: QuickPanelDetail.Content, shown: QuickPanelDetail.Content?): Boolean = when {
        shown == null || content == shown -> false
        !detail.isDrawingReported || working == Method.OTHER_LAYOUT -> true
        // Going blank may be visible, so not with every heartbeat.
        content.withoutReadings() == shown.withoutReadings() ->
            Duration.between(redrawnAt, timeSource.now()) > READING_INTERVAL

        else -> true
    }

    /** False if there is no point in trying again. */
    private suspend fun redraw(update: suspend () -> Boolean): Boolean {
        if (!detail.isDrawingReported) return update() || update()
        val methods = working?.let { listOf(it) } ?: Method.entries
        for (method in methods) {
            val before = synchronized(this) { generation }
            if (!tryMethod(method, update)) return false
            // Nothing will tell whether it worked.
            if (!hasSignal) continue
            if (withTimeoutOrNull(DRAWN_TIMEOUT_MS) { drawn.first { it > before } } != null) {
                if (working != method) log(TAG, INFO) { "$method works" }
                working = method
                failures = 0
                return true
            }
            log(TAG, WARN) { "$method did not get #${before + 1} on screen" }
        }
        working = null
        return ++failures < MAX_FAILURES
    }

    private suspend fun tryMethod(method: Method, update: suspend () -> Boolean): Boolean {
        when (method) {
            Method.OTHER_LAYOUT -> isOtherLayout = !isOtherLayout
            Method.BLANK -> try {
                isBlank = true
                if (!update()) return false
                delay(BLANK_MS)
            } finally {
                isBlank = false
            }
        }
        synchronized(this) { lastServed = null }
        return (update() || update()).also { if (!it) log(TAG, WARN) { "No answer to $method" } }
    }

    companion object {
        private val TAG = logTag("QuickPanel", "Screen")
        private const val MAX_HISTORY = 32
        private const val MAX_FAILURES = 3
        private const val BLANK_MS = 50L
        private const val DRAWN_TIMEOUT_MS = 800L
        private const val MIN_PAUSE_MS = 100L
        private val ACTION_SETTLE = Duration.ofMillis(700)
        private val READING_INTERVAL = Duration.ofSeconds(10)
    }
}
