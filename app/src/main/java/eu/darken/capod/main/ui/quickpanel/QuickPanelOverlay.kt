package eu.darken.capod.main.ui.quickpanel

import android.accessibilityservice.AccessibilityService
import android.app.Dialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.Build
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import eu.darken.capod.common.compose.OverlayLifecycleOwner
import eu.darken.capod.common.compose.setGlassBackground
import eu.darken.capod.common.debug.logging.Logging.Priority.ERROR
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.asLog
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import eu.darken.capod.common.theming.CapodTheme
import eu.darken.capod.common.upgrade.UpgradeRepo
import eu.darken.capod.main.core.GeneralSettings
import eu.darken.capod.main.core.currentThemeState
import eu.darken.capod.main.core.themeStateInEffect
import eu.darken.capod.main.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The panel above the open quick settings, like the detail screens of the system's own tiles. Starting an activity
 * from a tile closes the quick settings, and of all windows only an accessibility service's lie above them.
 * Main thread only.
 */
@Singleton
class QuickPanelOverlay @Inject constructor(
    private val controller: QuickPanelController,
    private val generalSettings: GeneralSettings,
    private val upgradeRepo: UpgradeRepo,
) {

    /** Set while the user has [QuickPanelService] turned on. */
    private var service: AccessibilityService? = null
    private var shown: Shown? = null

    private class Shown(
        val dialog: Dialog,
        val owner: OverlayLifecycleOwner,
        val scope: CoroutineScope,
        val closeReceiver: BroadcastReceiver,
    )

    fun attach(service: AccessibilityService) {
        this.service = service
    }

    fun detach() {
        dismiss()
        service = null
    }

    /** False if the panel can't be shown here and has to be an activity. */
    fun show(): Boolean {
        val service = service ?: return false
        if (shown != null) return true
        return try {
            open(service)
            true
        } catch (e: Exception) {
            log(TAG, ERROR) { "Failed to open: ${e.asLog()}" }
            dismiss()
            false
        }
    }

    fun dismiss() {
        val current = shown ?: return
        shown = null
        log(TAG, INFO) { "dismiss()" }
        current.scope.cancel()
        service?.unregisterReceiver(current.closeReceiver)
        try {
            current.dialog.dismiss()
        } catch (e: IllegalArgumentException) {
            log(TAG, ERROR) { "Window was already gone: ${e.message}" }
        }
        current.owner.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
    }

    private fun open(service: AccessibilityService) {
        log(TAG, INFO) { "open()" }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val owner = OverlayLifecycleOwner()
        val isBlurred = mutableStateOf(false)
        val dialog = Dialog(service, android.R.style.Theme_Translucent_NoTitleBar)
        // Going home or turning off the screen closes the quick settings, but not the window above them.
        val closeReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = dismiss()
        }
        ContextCompat.registerReceiver(
            service,
            closeReceiver,
            IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
                @Suppress("DEPRECATION")
                addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        shown = Shown(dialog, owner, scope, closeReceiver)

        dialog.setOnDismissListener { if (shown?.dialog === dialog) dismiss() }
        val window = dialog.window!!
        window.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        window.addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
        window.setWindowAnimations(android.R.style.Animation_Toast)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.setGlassBackground(cornerPx = 0f, blurRadiusDp = PANEL_BLUR_RADIUS_DP) { isBlurred.value = it }
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)

        fun perform(action: suspend () -> QuickPanelController.Event?) {
            scope.launch { action()?.let { leaveFor(it.toIntent(service)) } }
        }

        val view = ComposeView(service).apply {
            setContent {
                val themeFlow = remember { generalSettings.themeStateInEffect(upgradeRepo) }
                val themeState by themeFlow.collectAsState(initial = generalSettings.currentThemeState)
                val state by controller.state.collectAsState(initial = null)
                CapodTheme(state = themeState) {
                    state?.let {
                        QuickPanel(
                            state = it,
                            isBlurred = isBlurred.value,
                            onModeSelected = { mode -> controller.setMode(mode) },
                            onVolumeChange = { volume -> controller.setVolume(volume) },
                            onPresetSelected = { preset -> perform { controller.setPreset(preset) } },
                            onToggle = { control, isOn ->
                                if (control == QuickControls.Control.LIVE_LISTEN && isOn) {
                                    // The microphone needs an activity.
                                    leaveFor(QuickPanelActivity.intent(service, startLiveListen = true))
                                } else {
                                    perform { controller.setControl(control, isOn) }
                                }
                            },
                            onConnect = { perform { controller.connect() } },
                            onOpenApp = { leaveFor(Intent(service, MainActivity::class.java)) },
                            onClose = { dismiss() },
                        )
                    }
                }
            }
        }
        window.decorView.apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
        }
        owner.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        dialog.setContentView(view)
        window.attributes = window.attributes.apply {
            title = "CAPod quick panel"
            format = PixelFormat.TRANSLUCENT
            width = ViewGroup.LayoutParams.MATCH_PARENT
            height = ViewGroup.LayoutParams.MATCH_PARENT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) fitInsetsTypes = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        dialog.show()
    }

    private fun leaveFor(intent: Intent) {
        val service = service ?: return
        dismiss()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        }
        service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    companion object {
        private val TAG = logTag("QuickPanel", "Overlay")
    }
}
