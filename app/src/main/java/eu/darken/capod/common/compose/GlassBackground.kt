package eu.darken.capod.common.compose

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.annotation.RequiresApi
import java.util.function.Consumer

private const val DEFAULT_BLUR_RADIUS_DP = 32

/**
 * Blurs what is behind this window, inside of rounded corners. The system can turn the blur off at any time, e.g. in
 * battery saver, [onBlurChanged] tells when the content has to become more opaque.
 */
@RequiresApi(Build.VERSION_CODES.S)
fun Window.setGlassBackground(
    cornerPx: Float,
    blurRadiusDp: Int = DEFAULT_BLUR_RADIUS_DP,
    onBlurChanged: (Boolean) -> Unit,
) {
    // Reading the decor view creates it, without one the blur radius crashes.
    val decor = decorView
    // The blur takes its corners from the outline of this drawable.
    setBackgroundDrawable(
        GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            cornerRadius = cornerPx
        }
    )
    setBackgroundBlurRadius((blurRadiusDp * context.resources.displayMetrics.density).toInt())

    val windowManager = context.getSystemService(WindowManager::class.java)
    onBlurChanged(windowManager.isCrossWindowBlurEnabled)
    val listener = Consumer<Boolean> { onBlurChanged(it) }
    decor.addOnAttachStateChangeListener(
        object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = windowManager.addCrossWindowBlurEnabledListener(listener)
            override fun onViewDetachedFromWindow(view: View) = windowManager.removeCrossWindowBlurEnabledListener(listener)
        }
    )
}
