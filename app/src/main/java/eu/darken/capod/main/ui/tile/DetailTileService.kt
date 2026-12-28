package eu.darken.capod.main.ui.tile

import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import androidx.annotation.Keep
import eu.darken.capod.R
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.Logging.Priority.WARN
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import eu.darken.capod.common.flow.throttleLatest
import eu.darken.capod.main.ui.MainActivity
import eu.darken.capod.main.ui.quickpanel.QuickPanelController
import eu.darken.capod.main.ui.quickpanel.QuickPanelDetail
import eu.darken.capod.main.ui.quickpanel.toIntent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/**
 * A tile that opens the panel inside the quick settings when it is held, on Samsung phones.
 *
 * Their TileService has more methods than Android's, and these override them by name and signature. The quick
 * settings ask for them if the manifest says SEM_SUPPORT_DETAIL_VIEW. They call on a binder thread and wait. On other
 * phones nothing calls them, and holding the tile opens [eu.darken.capod.main.ui.quickpanel.QuickPanelActivity].
 */
abstract class DetailTileService : TileService() {

    @Inject lateinit var panelDetail: QuickPanelDetail
    @Inject lateinit var panelController: QuickPanelController

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var updateJob: Job? = null

    /** What the open panel shows. */
    @Volatile private var shownContent: QuickPanelDetail.Content? = null

    /** Completed once the quick settings came back for the view they were told to update. */
    @Volatile private var updateAnswer: CompletableDeferred<Unit>? = null

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    /**
     * Not tied to listening: the tiles are hidden behind the open panel, and may be told to stop then. Instead it
     * ends when updates go unanswered, because then the panel is closed.
     */
    private fun keepUpdated() {
        if (updateJob?.isActive == true) return
        updateJob = serviceScope.launch {
            withTimeoutOrNull(MAX_OPEN_MS) {
                merge(panelDetail.content.filter { it != shownContent }, panelDetail.taps)
                    .throttleLatest(300)
                    .first {
                        panelDetail.awaitRelease()
                        // Twice: missing one while the earbuds connect would leave the panel at that forever.
                        !updateDetailView() && !updateDetailView()
                    }
            }
            log(TAG) { "Detail view is closed" }
        }
    }

    /** Stays in the quick settings unless only the bluetooth settings can connect. */
    protected fun connect() {
        serviceScope.launch { panelController.connect()?.let { openActivityAndCollapse(it.toIntent(this@DetailTileService)) } }
    }

    /** False if nobody wanted the update. */
    private suspend fun updateDetailView(): Boolean {
        val answer = CompletableDeferred<Unit>().also { updateAnswer = it }
        try {
            TileService::class.java.getMethod("semUpdateDetailView").invoke(this)
        } catch (e: ReflectiveOperationException) {
            log(TAG, WARN) { "Can't update the detail view: $e" }
            return false
        }
        return withTimeoutOrNull(ANSWER_MS) { answer.await() } != null
    }

    @Keep
    open fun semGetDetailView(): RemoteViews? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        // Without a view the quick settings take holding the tile for a tap. The update follows when there is content.
        val content = panelDetail.currentContent() ?: QuickPanelDetail.Content(title = null, volume = 0)
        log(TAG, INFO) { "semGetDetailView(): $content" }
        shownContent = content
        updateAnswer?.complete(Unit)
        serviceScope.launch { keepUpdated() }
        return panelDetail.viewsFor(content)
    }

    @Keep
    open fun semGetDetailViewTitle(): CharSequence =
        panelDetail.currentContent()?.title ?: getString(R.string.pods_none_label_short)

    /** Behind the "Details" button next to "Done". */
    @Keep
    open fun semGetSettingsIntent(): Intent? = Intent(this, MainActivity::class.java)

    /** Null for the system's own wording. */
    @Keep
    open fun semGetDetailViewSettingButtonName(): CharSequence? = null

    @Keep
    open fun semIsToggleButtonExists(): Boolean = false

    @Keep
    open fun semIsToggleButtonChecked(): Boolean = false

    @Keep
    open fun semSetToggleButtonChecked(checked: Boolean) = Unit

    companion object {
        private val TAG = logTag("Tile", "Detail")
        private const val ANSWER_MS = 3_000L
        private const val MAX_OPEN_MS = 10 * 60_000L
    }
}
