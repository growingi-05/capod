package eu.darken.capod.main.ui.quickpanel

import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import testhelpers.BaseTest

class QuickPanelScreenTest : BaseTest() {

    @Test
    fun `the same content is the same view`() {
        var current = QuickPanelDetail.Content(title = "AirPods", volume = 3)
        val screen = QuickPanelScreen(
            detail = mockk {
                every { currentContent() } answers { current }
                every { viewsFor(any()) } answers { mockk() }
            },
            reopener = mockk(relaxed = true),
        )
        val first = screen.views()
        screen.views() shouldBeSameInstanceAs first
        current = current.copy(isConnected = true)
        screen.views() shouldNotBe first
    }
}
