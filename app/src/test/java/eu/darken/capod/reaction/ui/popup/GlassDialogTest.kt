package eu.darken.capod.reaction.ui.popup

import android.app.Application
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33], application = Application::class)
class GlassDialogTest {

    private var outsideTouches = 0
    private val context = RuntimeEnvironment.getApplication()
    private val dialog = GlassDialog(context) { outsideTouches++ }.apply { show(View(context)) }
    private val attributes get() = dialog.window!!.attributes

    @Test
    fun `is an overlay that starts out of sight`() {
        dialog.isShowing shouldBe true
        attributes.type shouldBe WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        attributes.alpha shouldBe 0f
    }

    @Test
    fun `the window follows the animation`() {
        dialog.motion.onMove(0f, 1f)
        val rest = attributes.y
        dialog.motion.onMove(100f, 0.5f)
        attributes.y shouldBe rest - 100
        attributes.alpha shouldBe 0.5f
    }

    @Test
    fun `stops taking touches while it leaves`() {
        val flag = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        dialog.setTouchable(false)
        attributes.flags and flag shouldBe flag
        dialog.setTouchable(true)
        attributes.flags and flag shouldBe 0
    }

    @Test
    fun `a touch outside closes`() {
        dialog.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_OUTSIDE, 0f, 0f, 0))
        outsideTouches shouldBe 1
    }
}
