package eu.darken.capod.main.ui.quickpanel

import android.content.Context
import android.view.ViewConfiguration
import eu.darken.capod.main.ui.quickpanel.ShadeFinder.Node
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import testhelpers.BaseTest

@OptIn(ExperimentalCoroutinesApi::class)
class QuickPanelReopenerTest : BaseTest() {

    private val disconnected = QuickPanelDetail.Content(title = "AirPods", volume = 3)
    private val connected = disconnected.copy(isConnected = true)
    private val current = MutableStateFlow(disconnected)

    @BeforeEach
    fun setup() {
        mockkStatic(ViewConfiguration::class)
        every { ViewConfiguration.getLongPressTimeout() } returns 400
    }

    @AfterEach
    fun teardown() = unmockkStatic(ViewConfiguration::class)

    private inner class Shade(
        scope: TestScope,
        private val hasDone: Boolean = true,
        private val failedHolds: Int = 0,
    ) : QuickPanelReopener.Hands {
        /** What the open panel shows, null for the tiles. */
        var panel: QuickPanelDetail.Content? = disconnected
        val actions = mutableListOf<String>()

        val reopener = QuickPanelReopener(
            context = mockk<Context> { every { packageName } returns "app" },
            appScope = scope.backgroundScope,
            detail = mockk { every { content } returns current },
        ).also {
            it.attach(this)
            it.onTileShown("AirPods", "-")
        }

        private fun node(id: String?, text: String, top: Int) = Node(id, text, null, 0, top, 200, top + 100)

        override suspend fun look(): List<Node> = when (panel?.isConnected) {
            null -> listOf(node(null, "AirPods, -", 300))
            true -> listOf(node("app:id/panel_battery", "L 90%", 300))
            false -> listOfNotNull(node("app:id/panel_status", "-", 300), node(null, "Done", 900).takeIf { hasDone })
        }

        override suspend fun touch(point: ShadeFinder.Point, durationMs: Long): Boolean {
            when {
                panel != null -> {
                    actions += "done"
                    panel = null
                }

                durationMs > 400 -> {
                    actions += "hold"
                    if (actions.count { it == "hold" } > failedHolds) panel = current.value
                }

                else -> actions += "tap"
            }
            return true
        }

        override suspend fun back() {
            actions += "back"
            panel = null
        }
    }

    @Test
    fun `it opens again once the earbuds are connected`() = runTest {
        val shade = Shade(this)
        repeat(38) { shade.reopener.onServed(disconnected) }
        advanceTimeBy(20_000)
        shade.actions.shouldBeEmpty()

        current.value = connected
        advanceTimeBy(10_000)
        shade.actions shouldBe listOf("done", "hold")
        shade.panel shouldBe connected

        shade.reopener.onServed(connected)
        advanceTimeBy(60_000)
        shade.actions.size shouldBe 2
    }

    @Test
    fun `nothing happens unless our panel is open`() = runTest {
        val tiles = Shade(this).apply { panel = null }
        tiles.reopener.onServed(disconnected)
        val closed = Shade(this)
        closed.reopener.onServed(disconnected)
        val late = Shade(this)
        late.reopener.onServed(disconnected)
        advanceTimeBy(5_000)
        closed.panel = null
        current.value = connected
        late.reopener.detach()
        advanceTimeBy(20_000)
        listOf(tiles, closed, late).flatMap { it.actions }.shouldBeEmpty()
    }

    @Test
    fun `it goes back without a done button and holds again if needed`() = runTest {
        val shade = Shade(this, hasDone = false, failedHolds = 1)
        shade.reopener.onServed(disconnected)
        current.value = connected
        advanceTimeBy(20_000)
        shade.actions shouldBe listOf("back", "hold", "hold")
        shade.panel shouldBe connected

        val stubborn = Shade(this, failedHolds = 9)
        stubborn.reopener.onServed(disconnected)
        advanceTimeBy(20_000)
        stubborn.actions shouldBe listOf("done", "hold", "hold")
    }
}
