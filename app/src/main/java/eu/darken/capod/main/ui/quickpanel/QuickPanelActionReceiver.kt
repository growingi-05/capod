package eu.darken.capod.main.ui.quickpanel

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import eu.darken.capod.common.coroutine.AppScope
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.Logging.Priority.WARN
import eu.darken.capod.common.debug.logging.asLog
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class QuickPanelActionReceiver : BroadcastReceiver() {

    @Inject lateinit var controller: QuickPanelController
    @Inject lateinit var panelDetail: QuickPanelDetail
    @Inject lateinit var panelScreen: QuickPanelScreen
    @Inject @AppScope lateinit var appScope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        val sent = intent.action?.removePrefix(PREFIX)?.let { QuickPanelAction.parse(it) }
        val action = sent?.dragged(intent.getStringExtra(PanelDragBars.EXTRA_VALUE))?.let {
            if (intent.hasExtra(EXTRA_CHECKED)) it.switched(intent.getBooleanExtra(EXTRA_CHECKED, false)) else it
        }
        log(TAG, INFO) { "onReceive(): $sent, $action" }
        if (action is QuickPanelAction.Drawn) return panelScreen.onDrawn(action.generation)
        if (action == QuickPanelAction.Hold) return panelDetail.onHold()
        if (action == null) return panelDetail.onRelease()
        if (action == QuickPanelAction.Connect) panelDetail.onConnect()
        panelScreen.onAction(action)
        val isMoving = sent == QuickPanelAction.VolumeMove
        val pending = goAsync()
        appScope.launch {
            try {
                // Null unless the panel's own state was out of date.
                run(action)?.let { context.startActivity(it.toIntent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log(TAG, WARN) { "$action failed: ${e.asLog()}" }
            } finally {
                if (!isMoving) panelDetail.onRelease()
                pending.finish()
            }
        }
    }

    private suspend fun run(action: QuickPanelAction): QuickPanelController.Event? = when (action) {
        is QuickPanelAction.Volume -> null.also { controller.setVolume(action.step / QuickPanelDetail.VOLUME_STEPS.toFloat()) }
        is QuickPanelAction.Mode -> null.also { controller.setMode(action.mode) }
        is QuickPanelAction.Toggle -> controller.setControl(action.control, action.isOn)
        QuickPanelAction.Connect -> controller.connect()
        QuickPanelAction.Hold, QuickPanelAction.VolumeMove, QuickPanelAction.VolumeDrag, is QuickPanelAction.ModeDrag,
        is QuickPanelAction.Drawn -> null
    }

    companion object {
        private val TAG = logTag("QuickPanel", "ActionReceiver")
        /** RemoteViews.EXTRA_CHECKED, which is newer than the oldest Android version this runs on. */
        private const val EXTRA_CHECKED = "android.widget.extra.CHECKED"
        private const val PREFIX = "eu.darken.capod.quickpanel/"

        /** The action goes into the intent's own action: extras alone don't tell pending intents apart. */
        fun intent(context: Context, action: QuickPanelAction): Intent =
            Intent(context, QuickPanelActionReceiver::class.java).setAction(PREFIX + action.serialize())
    }
}
