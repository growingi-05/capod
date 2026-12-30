package eu.darken.capod.main.ui.quickpanel

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import dagger.hilt.android.AndroidEntryPoint
import eu.darken.capod.common.accessibility.collectVisible
import eu.darken.capod.common.accessibility.touch
import eu.darken.capod.common.coroutine.DispatcherProvider
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import eu.darken.capod.common.hasApiLevel
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** The hands of [QuickPanelReopener]. Looks at nothing but the quick settings, and only when they ask for our panel. */
@AndroidEntryPoint
class QuickPanelReopenService : AccessibilityService() {

    @Inject lateinit var reopener: QuickPanelReopener
    @Inject lateinit var dispatcherProvider: DispatcherProvider

    private val hands = object : QuickPanelReopener.Hands {
        override suspend fun look(): List<ShadeFinder.Node> = withContext(dispatcherProvider.Default) {
            // Hardly any events are asked for, so nothing says when it is out of date.
            @Suppress("NewApi")
            if (hasApiLevel(33)) clearCache()
            windows
                .mapNotNull { it.root }
                .filter { it.packageName?.toString() == SYSTEM_UI }
                .flatMap { it.collectVisible(MAX_VIEWS) }
                .map { view ->
                    val bounds = Rect().also { view.getBoundsInScreen(it) }
                    ShadeFinder.Node(
                        viewId = view.viewIdResourceName,
                        text = view.text?.toString(),
                        description = view.contentDescription?.toString(),
                        left = bounds.left,
                        top = bounds.top,
                        right = bounds.right,
                        bottom = bounds.bottom,
                    )
                }
        }

        override suspend fun touch(point: ShadeFinder.Point, durationMs: Long): Boolean =
            withContext(dispatcherProvider.Main) { this@QuickPanelReopenService.touch(point.x, point.y, durationMs) }

        override suspend fun back() {
            performGlobalAction(GLOBAL_ACTION_BACK)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        log(TAG, INFO) { "Connected" }
        reopener.attach(hands)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        log(TAG, INFO) { "Disconnected" }
        reopener.detach()
        return super.onUnbind(intent)
    }

    companion object {
        private val TAG = logTag("QuickPanel", "Reopener", "Service")
        private const val SYSTEM_UI = "com.android.systemui"
        private const val MAX_VIEWS = 800
    }
}
