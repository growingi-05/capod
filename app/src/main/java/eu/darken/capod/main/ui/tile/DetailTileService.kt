package eu.darken.capod.main.ui.tile

import android.content.Intent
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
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

    private val connectScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var detailScope: CoroutineScope? = null

    /** What the open panel shows, null if it was not opened yet. */
    @Volatile private var shownContent: QuickPanelDetail.Content? = null

    override fun onStartListening() {
        detailScope?.cancel()
        detailScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scope ->
            panelDetail.content
                .throttleLatest(300)
                .onEach { new -> if (shownContent.let { it != null && it != new }) updateDetailView() }
                .launchIn(scope)
        }
    }

    override fun onStopListening() {
        detailScope?.cancel()
        detailScope = null
        shownContent = null
    }

    override fun onDestroy() {
        detailScope?.cancel()
        connectScope.cancel()
        super.onDestroy()
    }

    /** Stays in the quick settings unless only the bluetooth settings can connect. */
    protected fun connect() {
        connectScope.launch { panelController.connect()?.let { openActivityAndCollapse(it.toIntent(this@DetailTileService)) } }
    }

    private fun updateDetailView() = try {
        TileService::class.java.getMethod("semUpdateDetailView").invoke(this)
        Unit
    } catch (e: ReflectiveOperationException) {
        log(TAG, WARN) { "Can't update the detail view: $e" }
    }

    @Keep
    open fun semGetDetailView(): RemoteViews? {
        // Without a view the quick settings take holding the tile for a tap. The update follows when there is content.
        val content = panelDetail.currentContent() ?: QuickPanelDetail.Content(title = null, volume = 0)
        log(TAG, INFO) { "semGetDetailView(): $content" }
        shownContent = content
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
    }
}
