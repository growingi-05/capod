package eu.darken.capod.main.ui.quickpanel

import android.widget.RemoteViews
import eu.darken.capod.common.TimeSource
import eu.darken.capod.main.ui.quickpanel.QuickControls.Control
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import testhelpers.BaseTest
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class QuickPanelScreenTest : BaseTest() {

    private val off = heartRate(isOn = false)
    private val current = MutableStateFlow(off)

    private fun heartRate(isOn: Boolean, reading: String? = null) = QuickPanelDetail.Content(
        title = "AirPods",
        volume = 3,
        isConnected = true,
        tiles = listOf(QuickPanelDetail.Tile(Control.HEART_RATE, isOn, detail = null, reading = reading)),
    )

    /** Quick settings that fetch every view, but only put it on screen if [replaces] says so. */
    private inner class Shade(
        private val scope: TestScope,
        private val replaces: (isOther: Boolean, wasBlank: Boolean) -> Boolean,
    ) {
        private inner class Served(val generation: Int, val content: QuickPanelDetail.Content, val isOther: Boolean)

        private val served = mutableMapOf<RemoteViews, Served>()

        val screen = QuickPanelScreen(
            detail = mockk {
                every { content } returns current
                every { currentContent() } answers { current.value }
                every { isDrawingReported } returns true
                coEvery { awaitRelease() } returns Unit
                every { viewsFor(any(), any(), any()) } answers {
                    mockk<RemoteViews>().also { served[it] = Served(secondArg(), firstArg(), thirdArg()) }
                }
            },
            timeSource = mockk<TimeSource> {
                every { now() } answers { Instant.ofEpochMilli(START_MS + scope.currentTime) }
            },
        )

        var isOpen = true
        var updates = 0
        var onScreen: QuickPanelDetail.Content? = null
        private var isOther = false
        private var wasBlank = false

        fun open(): Job {
            draw(served.getValue(screen.views()!!))
            val job = scope.backgroundScope.launch { screen.keepCurrent(::update) }
            scope.advanceTimeBy(1)
            // A frame later, as on a phone
            screen.onDrawn(1)
            return job
        }

        private fun draw(new: Served) {
            onScreen = new.content
            isOther = new.isOther
            screen.onDrawn(new.generation)
        }

        private fun update(): Boolean {
            if (!isOpen) return false
            updates++
            val new = screen.views()?.let { served.getValue(it) }
            if (new != null && replaces(new.isOther != isOther, wasBlank)) draw(new)
            wasBlank = new == null
            return true
        }
    }

    @Test
    fun `the same content is the same view`() = runTest {
        val shade = Shade(this) { _, _ -> true }
        val first = shade.screen.views()
        shade.screen.views() shouldBeSameInstanceAs first
        current.value = heartRate(isOn = true)
        shade.screen.views() shouldNotBe first
    }

    @Test
    fun `another layout is enough where that gets a view on screen`() = runTest {
        val shade = Shade(this) { isOther, _ -> isOther }
        shade.open()
        shade.updates shouldBe 0

        listOf(heartRate(true, "72"), heartRate(true, "73"), off).forEachIndexed { i, content ->
            current.value = content
            advanceTimeBy(1_000)
            shade.onScreen shouldBe content
            shade.updates shouldBe i + 1
        }
    }

    @Test
    fun `otherwise it goes blank first and readings wait`() = runTest {
        val shade = Shade(this) { _, wasBlank -> wasBlank }
        shade.open()

        current.value = heartRate(true)
        advanceTimeBy(2_000)
        shade.onScreen shouldBe heartRate(true)

        current.value = heartRate(true, "72")
        advanceTimeBy(2_000)
        shade.onScreen shouldBe heartRate(true)
        advanceTimeBy(9_000)
        current.value = heartRate(true, "74")
        advanceTimeBy(1_000)
        shade.onScreen shouldBe heartRate(true, "74")

        // Known by now, so no detour
        val before = shade.updates
        current.value = off
        advanceTimeBy(1_000)
        shade.onScreen shouldBe off
        shade.updates shouldBe before + 2
    }

    @Test
    fun `a tap the quick settings showed themselves needs nothing`() = runTest {
        val shade = Shade(this) { _, _ -> true }
        shade.open()

        shade.screen.onAction(QuickPanelAction.Toggle(Control.HEART_RATE, true))
        advanceTimeBy(300)
        current.value = heartRate(true)
        advanceTimeBy(5_000)
        shade.updates shouldBe 0

        // Unless it didn't happen
        shade.screen.onAction(QuickPanelAction.Toggle(Control.HEART_RATE, false))
        advanceTimeBy(1_000)
        shade.updates shouldBe 1
    }

    @Test
    fun `it gives up when nothing works or the panel is closed`() = runTest {
        val stubborn = Shade(this) { _, _ -> false }
        val job = stubborn.open()
        current.value = heartRate(true)
        advanceTimeBy(60_000)
        job.isActive shouldBe false
        stubborn.updates shouldBeLessThan 12
        stubborn.screen.views() shouldNotBe null

        val closed = Shade(this) { _, _ -> true }
        val other = closed.open()
        closed.isOpen = false
        current.value = off
        advanceTimeBy(5_000)
        other.isActive shouldBe false
    }

    companion object {
        private const val START_MS = 1_000_000L
    }
}
