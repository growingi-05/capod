package eu.darken.capod.common.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** What is visible below and including this one, from the top down. */
fun AccessibilityNodeInfo.collectVisible(max: Int): List<AccessibilityNodeInfo> {
    val queue = ArrayDeque(listOf(this))
    val result = mutableListOf<AccessibilityNodeInfo>()
    while (queue.isNotEmpty() && result.size < max) {
        val view = queue.removeFirst()
        if (view.isVisibleToUser) result += view
        for (i in 0 until view.childCount) view.getChild(i)?.let { queue += it }
    }
    return result
}

/** Like a finger that stays for [durationMs]. False if that was refused, or a real finger got in the way. */
suspend fun AccessibilityService.touch(x: Int, y: Int, durationMs: Long): Boolean = suspendCancellableCoroutine { cont ->
    val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
    val gesture = GestureDescription.Builder()
        .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
        .build()
    val callback = object : AccessibilityService.GestureResultCallback() {
        override fun onCompleted(gestureDescription: GestureDescription?) = cont.resume(true)
        override fun onCancelled(gestureDescription: GestureDescription?) = cont.resume(false)
    }
    if (!dispatchGesture(gesture, callback, null)) cont.resume(false)
}
