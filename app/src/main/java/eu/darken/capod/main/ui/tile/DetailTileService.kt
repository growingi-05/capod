package eu.darken.capod.main.ui.tile

import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import androidx.annotation.Keep
import eu.darken.capod.R
import eu.darken.capod.main.ui.MainActivity
import eu.darken.capod.main.ui.quickpanel.QuickPanelController
import eu.darken.capod.main.ui.quickpanel.QuickPanelDetail
import eu.darken.capod.main.ui.quickpanel.QuickPanelScreen
import eu.darken.capod.main.ui.quickpanel.toIntent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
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
    @Inject lateinit var panelScreen: QuickPanelScreen
    @Inject lateinit var panelController: QuickPanelController
    @Inject lateinit var tileUpdater: DetailTileUpdater

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile private var loadingJob: Job? = null

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    /** Stays in the quick settings unless only the bluetooth settings can connect. */
    protected fun connect() {
        serviceScope.launch { panelController.connect()?.let { openActivityAndCollapse(it.toIntent(this@DetailTileService)) } }
    }

    @Keep
    open fun semGetDetailView(): RemoteViews? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        // Without a view the quick settings take holding the tile for a tap, so there is always one when they open.
        return panelScreen.views().also {
            // They remember it, so not for longer than needed.
            if (panelScreen.isLoading && loadingJob?.isActive != true) loadingJob = serviceScope.launch {
                panelDetail.content.first()
                tileUpdater.update()
            }
        }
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
}
