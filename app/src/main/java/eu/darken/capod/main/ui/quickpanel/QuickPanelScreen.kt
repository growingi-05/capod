package eu.darken.capod.main.ui.quickpanel

import android.os.Build
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The view for the quick settings. One UI 9 shows the one from when the panel opened until it is closed: there is no
 * way for an app to replace it.
 */
@Singleton
class QuickPanelScreen @Inject constructor(
    private val detail: QuickPanelDetail,
) {

    private var last: Pair<QuickPanelDetail.Content, RemoteViews>? = null

    /** Whether the last view had nothing to show yet. */
    val isLoading: Boolean get() = synchronized(this) { last?.first?.isLoading == true }

    /** Asked for with every frame while the panel opens, so the same content gets the same view. */
    @RequiresApi(Build.VERSION_CODES.S)
    fun views(): RemoteViews {
        val content = detail.currentContent() ?: QuickPanelDetail.Content(title = null, volume = 0, isLoading = true)
        return synchronized(this) {
            last?.takeIf { it.first == content }?.second ?: detail.viewsFor(content).also {
                log(TAG, INFO) { "Serving $content" }
                last = content to it
            }
        }
    }

    companion object {
        private val TAG = logTag("QuickPanel", "Screen")
    }
}
