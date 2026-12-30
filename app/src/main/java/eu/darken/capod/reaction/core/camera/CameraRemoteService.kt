package eu.darken.capod.reaction.core.camera

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import android.provider.MediaStore
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import dagger.hilt.android.AndroidEntryPoint
import eu.darken.capod.common.accessibility.collectVisible
import eu.darken.capod.common.accessibility.touch
import eu.darken.capod.common.coroutine.DispatcherProvider
import eu.darken.capod.common.debug.logging.Logging.Priority.INFO
import eu.darken.capod.common.debug.logging.Logging.Priority.WARN
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Notices when a camera app is in front and taps its shutter. Apps can't send key events to each other, so this is
 * the only way without root. Views are read only when the user presses the AirPods with the camera open; of other apps
 * nothing but the package name is looked at.
 */
@AndroidEntryPoint
class CameraRemoteService : AccessibilityService() {

    @Inject lateinit var cameraRemote: CameraRemote
    @Inject lateinit var dispatcherProvider: DispatcherProvider

    private var cameraPackages: Set<String> = emptySet()

    override fun onServiceConnected() {
        super.onServiceConnected()
        cameraPackages = packageManager
            .queryIntentActivities(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA), 0)
            .map { it.activityInfo.packageName }
            .toSet() + SAMSUNG_CAMERA
        log(TAG, INFO) { "Connected, camera apps: $cameraPackages" }
        cameraRemote.attach { withContext(dispatcherProvider.Main) { pressShutter() } }
        updateCameraOpen()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = updateCameraOpen()

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        log(TAG, INFO) { "Disconnected" }
        cameraRemote.detach()
        return super.onUnbind(intent)
    }

    private fun updateCameraOpen() {
        // Null while windows change, the next event settles it.
        val front = rootInActiveWindow?.packageName?.toString() ?: return
        cameraRemote.onCameraOpen(front in cameraPackages)
    }

    private suspend fun pressShutter(): Boolean {
        val root = rootInActiveWindow
        if (root == null || root.packageName?.toString() !in cameraPackages) {
            updateCameraOpen()
            return false
        }
        val views = root.collectVisible(MAX_VIEWS)
        val nodes = views.map { it.toNode() }
        val screen = Rect().also { root.getBoundsInScreen(it) }
        val index = ShutterFinder.find(nodes, screen.width(), screen.height())
        if (index == null) {
            log(TAG, WARN) { "No shutter among ${nodes.size} views" }
            cameraRemote.onShutterMissed(describe(root.packageName, screen, nodes))
            return false
        }
        val node = nodes[index]
        log(TAG, INFO) { "Pressing shutter: $node" }
        // Camera shutters react to touch down/up rather than to a click, so a real tap comes first.
        return touch(node.centerX, node.centerY, TAP_MS) || views[index].performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun AccessibilityNodeInfo.toNode(): ShutterFinder.Node {
        val bounds = Rect().also { getBoundsInScreen(it) }
        return ShutterFinder.Node(
            viewId = viewIdResourceName,
            description = contentDescription?.toString(),
            text = text?.toString(),
            className = className?.toString(),
            isClickable = isClickable,
            left = bounds.left,
            top = bounds.top,
            right = bounds.right,
            bottom = bounds.bottom,
        )
    }

    private fun describe(packageName: CharSequence?, screen: Rect, nodes: List<ShutterFinder.Node>): String =
        nodes
            .filter { it.isClickable || it.viewId != null || it.description != null }
            .joinToString(separator = "\n", prefix = "$packageName ${screen.toShortString()}\n") {
                "${it.viewId?.substringAfterLast('/')} | ${it.description} | ${it.text} | " +
                        "${it.className?.substringAfterLast('.')} | click=${it.isClickable} | " +
                        "[${it.left},${it.top}][${it.right},${it.bottom}]"
            }

    companion object {
        private val TAG = logTag("Camera", "Remote", "Service")
        private const val SAMSUNG_CAMERA = "com.sec.android.app.camera"
        private const val MAX_VIEWS = 800
        private const val TAP_MS = 60L
    }
}
