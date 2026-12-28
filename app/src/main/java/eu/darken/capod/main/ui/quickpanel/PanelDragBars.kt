package eu.darken.capod.main.ui.quickpanel

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.view.accessibility.AccessibilityManager
import android.widget.RemoteViews
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.annotation.RequiresApi
import androidx.compose.remote.creation.CreationDisplayInfo
import androidx.compose.remote.creation.Rc
import androidx.compose.remote.creation.RemoteComposeWriterAndroid
import androidx.compose.remote.creation.actions.HostAction
import androidx.compose.remote.creation.modifiers.RecordingModifier
import androidx.compose.remote.creation.profile.RcPlatformProfiles
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.core.graphics.drawable.toBitmap

/**
 * Bars to drag in someone else's window. Remote views have no slider, but since Android 17 they can carry a drawing
 * that the other side redraws by itself while a finger is on it. It reports back twice: when a finger comes down, and
 * where it was when it left, as [EXTRA_VALUE].
 *
 * The library that writes these drawings is an early version, so everything that needs it is in here.
 */
@SuppressLint("RestrictedApi")
@RequiresApi(PanelDragBars.MIN_SDK)
class PanelDragBars(private val context: Context, private val onHold: PendingIntent) {

    private val density = context.resources.displayMetrics.density

    /** Fills from the bottom up. Reports 0..[steps]. */
    fun volume(steps: Int, step: Int, onRelease: PendingIntent): RemoteViews = bar(onRelease) { width, height ->
        val fraction = whenTouched(
            expression(1f, Rc.Touch.POSITION_Y, height, DIV, SUB, 0f, MAX, 1f, MIN),
            otherwise = step / steps.toFloat(),
        )
        paint(COLOR_ON)
        drawRect(0f, expression(1f, fraction, SUB, height, MUL), width, height)
        expression(fraction, steps.toFloat(), MUL, ROUND)
    }

    /** One of a row of [icons]. Reports its index. */
    fun choice(@DrawableRes icons: List<Int>, selected: Int, onRelease: PendingIntent): RemoteViews =
        bar(onRelease) { width, height ->
            val padding = 5 * density
            val iconSize = 24 * density
            val cell = expression(width, 2 * padding, SUB, icons.size.toFloat(), DIV)
            val index = whenTouched(
                expression(Rc.Touch.POSITION_X, padding, SUB, cell, DIV, FLOOR, 0f, MAX, icons.size - 1f, MIN),
                otherwise = selected.toFloat(),
            )
            // Nothing is selected until the earbuds say what they do.
            val isShown = expression(index, 1f, ADD, 1f, MIN)
            val thumb = floatExpression(floatArrayOf(index), anim(THUMB_SECONDS, Rc.Animate.CUBIC_STANDARD, null))
            val left = expression(thumb, cell, MUL, padding, ADD)
            val right = expression(left, cell, isShown, MUL, ADD)
            val bottom = expression(height, padding, SUB)
            val radius = expression(height, 2f, DIV, padding, SUB)

            fun icons(@ColorInt color: Int) = icons.forEachIndexed { i, icon ->
                val x = expression(cell, i + 0.5f, MUL, padding, ADD, iconSize / 2, SUB)
                val y = expression(height, iconSize, SUB, 2f, DIV)
                drawBitmap(
                    icon.toBitmap(iconSize.toInt(), color), x, y,
                    expression(x, iconSize, ADD), expression(y, iconSize, ADD), null,
                )
            }

            paint(COLOR_ON)
            icons(COLOR_ICON)
            drawRoundRect(left, padding, right, bottom, radius, radius)
            // The same icons in the other color, as far as the thumb covers them.
            save()
            clipRect(left, padding, right, bottom)
            icons(COLOR_ICON_ON)
            restore()
            index
        }

    /** [draw] gets the size, and returns the value to report. */
    private fun bar(
        onRelease: PendingIntent,
        draw: RemoteComposeWriterAndroid.(width: Float, height: Float) -> Float,
    ): RemoteViews {
        val metrics = context.resources.displayMetrics
        val writer = RemoteComposeWriterAndroid(
            CreationDisplayInfo(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi),
            null,
            RcPlatformProfiles.WIDGETS_V7,
        )
        with(writer) {
            // Reserved, because the actions are written before what they report is known.
            val text = nextId()
            val release = HostAction(ID_RELEASE, text)
            root {
                startCanvas(
                    RecordingModifier().fillMaxSize()
                        .onTouchDown(HostAction(ID_HOLD)).onTouchUp(release).onTouchCancel(release)
                )
                val value = draw(addComponentWidthValue(), addComponentHeightValue())
                buffer.createTextFromFloat(text, value, 2, 0, Rc.TextFromFloat.PAD_PRE_NONE)
                endCanvas()
            }
        }
        val drawing = RemoteViews.DrawInstructions.Builder(listOf(writer.encodeToByteArray())).build()
        return RemoteViews(drawing).apply {
            setOnClickPendingIntent(ID_HOLD, onHold)
            setOnClickPendingIntent(ID_RELEASE, onRelease)
        }
    }

    private fun RemoteComposeWriterAndroid.expression(vararg value: Float): Float = floatExpression(*value)

    /** Stays where the finger was. The library's own value would run on after a quick swipe. */
    private fun RemoteComposeWriterAndroid.whenTouched(value: Float, otherwise: Float): Float {
        val isTouched = addTouch(0f, 0f, 1f, Rc.Touch.STOP_ABSOLUTE_POS, 0f, 0, null, null, 1f)
        return expression(value, otherwise, SUB, isTouched, MUL, otherwise, ADD)
    }

    private fun RemoteComposeWriterAndroid.paint(@ColorInt color: Int) =
        rcPaint.setAntiAlias(true).setColor(color).commit()

    private fun Int.toBitmap(size: Int, @ColorInt color: Int): Bitmap =
        ContextCompat.getDrawable(context, this)!!.mutate().apply { setTint(color) }.toBitmap(size, size)

    companion object {
        const val MIN_SDK = Build.VERSION_CODES.CINNAMON_BUN

        /** A bar that is only a picture is no use to a screen reader, unlike the buttons it replaces. */
        @ChecksSdkIntAtLeast(api = MIN_SDK)
        fun isSupported(context: Context): Boolean = Build.VERSION.SDK_INT >= MIN_SDK &&
                RemoteViews.DrawInstructions.getSupportedVersion() >= MIN_VERSION &&
                context.getSystemService<AccessibilityManager>()?.isTouchExplorationEnabled != true

        /** What Android calls it, a text. */
        const val EXTRA_VALUE = "remotecompose_metadata"

        private const val MIN_VERSION = 7L
        private const val ID_HOLD = 1
        private const val ID_RELEASE = 2
        private const val THUMB_SECONDS = 0.2f
        private const val COLOR_ON = 0xFFFCFCFF.toInt()
        private const val COLOR_ICON = 0xFFFFFFFF.toInt()
        private const val COLOR_ICON_ON = 0xFF1E88F0.toInt()

        private val ADD = Rc.FloatExpression.ADD
        private val SUB = Rc.FloatExpression.SUB
        private val MUL = Rc.FloatExpression.MUL
        private val DIV = Rc.FloatExpression.DIV
        private val MIN = Rc.FloatExpression.MIN
        private val MAX = Rc.FloatExpression.MAX
        private val FLOOR = Rc.FloatExpression.FLOOR
        private val ROUND = Rc.FloatExpression.ROUND
    }
}
