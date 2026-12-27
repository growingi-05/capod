package eu.darken.capod.reaction.ui.popup

import android.app.Dialog
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import eu.darken.capod.common.compose.setGlassBackground
import kotlin.math.roundToInt

/**
 * Overlay window for the glass popup. Blurring only what is behind the card needs a real [android.view.Window], which
 * a view added through the [WindowManager] doesn't have.
 */
@RequiresApi(Build.VERSION_CODES.S)
internal class GlassDialog(
    context: Context,
    private val onTouchOutside: () -> Unit,
) : Dialog(context, android.R.style.Theme_Translucent_NoTitleBar) {

    private val density = context.resources.displayMetrics.density
    private val overlayWindow = window!!
    private val overlayWindowManager = context.getSystemService(WindowManager::class.java)
    private val bottomMarginPx: Int
    private var touchOffsetY = 0f

    private val backgroundState = mutableStateOf(PopUpBackground.GLASS_WITHOUT_BLUR)
    val background: State<PopUpBackground> get() = backgroundState

    val motion: PopUpWindowMotion

    init {
        val metrics = overlayWindowManager.maximumWindowMetrics
        val navigationBar = metrics.windowInsets.getInsets(WindowInsets.Type.navigationBars()).bottom
        // The card rests where the solid one does.
        bottomMarginPx = navigationBar + (REST_MARGIN_DP * density).roundToInt()
        motion = PopUpWindowMotion(bottomMarginPx, ::move)

        overlayWindow.apply {
            setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            addFlags(WINDOW_FLAGS)
            setDecorFitsSystemWindows(false)
            setWindowAnimations(0)
            setGlassBackground(POPUP_CORNER.value * density) { isBlurred ->
                backgroundState.value = if (isBlurred) PopUpBackground.GLASS else PopUpBackground.GLASS_WITHOUT_BLUR
            }
        }
    }

    fun show(content: View) {
        setContentView(content)
        val screen = overlayWindowManager.maximumWindowMetrics.bounds
        overlayWindow.attributes = overlayWindow.attributes.apply {
            title = "CAPod popup"
            format = PixelFormat.TRANSLUCENT
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            width = minOf(
                screen.width() - (2 * WINDOW_MARGIN_DP * density).roundToInt(),
                (MAX_WINDOW_WIDTH_DP * density).roundToInt(),
            ) - (2 * CARD_MARGIN_DP * density).roundToInt()
            height = ViewGroup.LayoutParams.WRAP_CONTENT
            fitInsetsTypes = 0
            // Out of sight until the height is known and the enter animation starts.
            y = -screen.height()
            alpha = 0f
        }
        show()
    }

    fun setTouchable(touchable: Boolean) {
        if (touchable) {
            overlayWindow.clearFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        } else {
            overlayWindow.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        }
    }

    private fun move(offsetPx: Float, alpha: Float) {
        overlayWindow.attributes = overlayWindow.attributes.apply {
            y = bottomMarginPx - offsetPx.roundToInt()
            this.alpha = alpha
        }
    }

    /**
     * A drag moves the window under the finger, which would cancel out the movement the content sees. Report positions
     * relative to where the window was when the finger went down.
     */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) touchOffsetY = event.rawY - event.y
        if (event.actionMasked != MotionEvent.ACTION_OUTSIDE) {
            event.offsetLocation(0f, event.rawY - touchOffsetY - event.y)
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            onTouchOutside()
            return true
        }
        return super.onTouchEvent(event)
    }

    companion object {
        private const val REST_MARGIN_DP = 32
        private const val WINDOW_MARGIN_DP = 24
        private const val MAX_WINDOW_WIDTH_DP = 400
        private const val CARD_MARGIN_DP = 12
        private const val WINDOW_FLAGS = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
    }
}
