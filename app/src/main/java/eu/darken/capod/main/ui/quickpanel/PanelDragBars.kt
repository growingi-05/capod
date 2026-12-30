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
import androidx.compose.remote.core.operations.Utils
import androidx.compose.remote.creation.CreationDisplayInfo
import androidx.compose.remote.creation.Rc
import androidx.compose.remote.creation.RemoteComposeWriterAndroid
import androidx.compose.remote.creation.actions.HostAction
import androidx.compose.remote.creation.actions.ValueFloatExpressionChange
import androidx.compose.remote.creation.modifiers.RecordingModifier
import androidx.compose.remote.creation.profile.RcPlatformProfiles
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.core.graphics.drawable.toBitmap

/**
 * Bars to drag in someone else's window. Remote views have no slider, but since Android 17 they can carry a drawing
 * that the other side redraws by itself while a finger is on it. It reports back where the finger was when it left,
 * as [EXTRA_VALUE].
 *
 * The library that writes these drawings is an early version, so everything that needs it is in here.
 */
@SuppressLint("RestrictedApi")
@RequiresApi(PanelDragBars.MIN_SDK)
class PanelDragBars(private val context: Context) {

    private val density = context.resources.displayMetrics.density

    data class Item(@DrawableRes val icon: Int, val label: String)

    /** A thin line with a knob, from left to right. Reports 0..[steps], also on the way with [onMove]. */
    fun volume(steps: Int, step: Int, onMove: PendingIntent, onRelease: PendingIntent): RemoteViews =
        bar(onRelease, onMove, initial = step.toFloat()) { width, height ->
            val knob = 12 * density
            val line = 4 * density
            val length = expression(width, 2 * knob, SUB)
            val fraction = whenTouched(
                expression(Rc.Touch.POSITION_X, knob, SUB, length, DIV, 0f, MAX, 1f, MIN),
                otherwise = step / steps.toFloat(),
            )
            val x = expression(fraction, length, MUL, knob, ADD)
            val y = expression(height, 2f, DIV)
            val top = expression(y, line, SUB)
            val bottom = expression(y, line, ADD)

            paint(COLOR_LINE)
            drawRoundRect(0f, top, width, bottom, line, line)
            paint(COLOR_ON)
            drawRoundRect(0f, top, x, bottom, line, line)
            drawCircle(x, y, knob)

            expression(fraction, steps.toFloat(), MUL, ROUND)
        }

    /** One of a row of [items]. Reports its index. */
    fun choice(items: List<Item>, selected: Int, onRelease: PendingIntent): RemoteViews =
        bar(onRelease) { width, height ->
            val padding = 5 * density
            val iconSize = 24 * density
            val cell = expression(width, 2 * padding, SUB, items.size.toFloat(), DIV)
            val index = whenTouched(
                expression(Rc.Touch.POSITION_X, padding, SUB, cell, DIV, FLOOR, 0f, MAX, items.size - 1f, MIN),
                otherwise = selected.toFloat(),
            )
            // Nothing is selected until the earbuds say what they do.
            val isShown = expression(index, 1f, ADD, 1f, MIN)
            val thumb = floatExpression(floatArrayOf(index), anim(THUMB_SECONDS, Rc.Animate.CUBIC_STANDARD, null))
            val left = expression(thumb, cell, MUL, padding, ADD)
            val right = expression(left, cell, isShown, MUL, ADD)
            val bottom = expression(height, padding, SUB)
            val radius = 23 * density
            val iconTop = expression(height, 2f, DIV, 22 * density, SUB)
            val iconBottom = expression(iconTop, iconSize, ADD)
            val labelY = expression(iconBottom, 12 * density, ADD)

            fun items(@ColorInt color: Int) {
                rcPaint.setAntiAlias(true).setColor(color).setTextSize(12 * context.resources.displayMetrics.scaledDensity).commit()
                items.forEachIndexed { i, item ->
                    val center = expression(cell, i + 0.5f, MUL, padding, ADD)
                    val x = expression(center, iconSize / 2, SUB)
                    drawBitmap(
                        item.icon.toBitmap(iconSize.toInt(), color), x, iconTop, expression(x, iconSize, ADD), iconBottom, null,
                    )
                    drawTextAnchored(item.label, center, labelY, 0f, 0f, 0)
                }
            }

            items(COLOR_ICON)
            paint(COLOR_ON)
            drawRoundRect(left, padding, right, bottom, radius, radius)
            // The same again in the other color, as far as the thumb covers it.
            save()
            clipRect(left, padding, right, bottom)
            items(COLOR_ICON_ON)
            restore()
            index
        }

    /** [draw] gets the size, and returns the value to report. */
    private fun bar(
        onRelease: PendingIntent,
        onMove: PendingIntent? = null,
        initial: Float = 0f,
        draw: RemoteComposeWriterAndroid.(width: Float, height: Float) -> Float,
    ): RemoteViews {
        val writer = writer()
        with(writer) {
            // Reserved, because the actions are written before what they report is known.
            val text = nextId()
            val release = HostAction(ID_RELEASE, text)
            root {
                startCanvas(
                    // Without something to do when a finger comes down, its release isn't reported either.
                    RecordingModifier().fillMaxSize()
                        .onTouchDown(HostAction(ID_DOWN)).onTouchUp(release).onTouchCancel(release)
                )
                val value = draw(addComponentWidthValue(), addComponentHeightValue())
                buffer.createTextFromFloat(text, value, 2, 0, Rc.TextFromFloat.PAD_PRE_NONE)
                if (onMove != null) {
                    val reported = addNamedFloat("reported", initial)
                    onceIf(Rc.Condition.NEQ, value, reported) {
                        addAction(
                            HostAction(ID_MOVE, text),
                            ValueFloatExpressionChange(Utils.idFromNan(reported), Utils.idFromNan(value)),
                        )
                    }
                }
                endCanvas()
            }
        }
        return writer.toViews {
            setOnClickPendingIntent(ID_RELEASE, onRelease)
            onMove?.let { setOnClickPendingIntent(ID_MOVE, it) }
        }
    }

    /** Runs [actions] with every frame for which the condition holds, so they have to end it themselves. */
    private fun RemoteComposeWriterAndroid.onceIf(condition: Byte, a: Float, b: Float, actions: () -> Unit) {
        conditionalOperations(condition, a, b)
        startRunActions()
        actions()
        endRunActions()
        endConditionalOperations()
    }

    private fun writer(): RemoteComposeWriterAndroid {
        val metrics = context.resources.displayMetrics
        return RemoteComposeWriterAndroid(
            CreationDisplayInfo(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi),
            null,
            RcPlatformProfiles.WIDGETS_V7,
        )
    }

    private fun RemoteComposeWriterAndroid.toViews(actions: RemoteViews.() -> Unit): RemoteViews =
        RemoteViews(RemoteViews.DrawInstructions.Builder(listOf(encodeToByteArray())).build()).apply(actions)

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
        private const val ID_RELEASE = 1
        private const val ID_MOVE = 2
        private const val ID_DOWN = 3
        private const val THUMB_SECONDS = 0.2f
        private const val COLOR_ON = 0xFFFCFCFF.toInt()
        private const val COLOR_LINE = 0x40FFFFFF
        private const val COLOR_ICON = 0xFFFFFFFF.toInt()
        private const val COLOR_ICON_ON = 0xFF1C1C1E.toInt()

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
