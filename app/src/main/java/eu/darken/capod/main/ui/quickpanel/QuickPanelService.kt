package eu.darken.capod.main.ui.quickpanel

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import dagger.hilt.android.AndroidEntryPoint
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import javax.inject.Inject

/** Only there to let [QuickPanelOverlay] lie above the quick settings. Asks for no events and no screen content. */
@AndroidEntryPoint
class QuickPanelService : AccessibilityService() {

    @Inject lateinit var overlay: QuickPanelOverlay

    override fun onServiceConnected() {
        super.onServiceConnected()
        log(TAG, INFO) { "Connected" }
        overlay.attach(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        log(TAG, INFO) { "Disconnected" }
        overlay.detach()
        return super.onUnbind(intent)
    }

    companion object {
        private val TAG = logTag("QuickPanel", "Service")

        fun isEnabled(context: Context): Boolean = context.getSystemService(AccessibilityManager::class.java)
            .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any {
                val service = it.resolveInfo?.serviceInfo
                service?.packageName == context.packageName && service.name == QuickPanelService::class.java.name
            }
    }
}
