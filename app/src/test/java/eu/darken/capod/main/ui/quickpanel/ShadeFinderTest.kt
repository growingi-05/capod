package eu.darken.capod.main.ui.quickpanel

import eu.darken.capod.main.ui.quickpanel.ShadeFinder.Node
import eu.darken.capod.main.ui.quickpanel.ShadeFinder.Point
import eu.darken.capod.main.ui.quickpanel.ShadeFinder.Tile
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import testhelpers.BaseTest

class ShadeFinderTest : BaseTest() {

    private fun node(says: String? = null, id: String? = null, text: String? = null, top: Int = 0, width: Int = 200, height: Int = 100) =
        Node(id, text, says, left = 0, top = top, right = width, bottom = top + height)

    @Test
    fun `done is only what is below our panel`() {
        val panel = node(id = "app:id/panel_status", top = 500)
        ShadeFinder.findDone(listOf(node(text = "완료", top = 900)), "app") shouldBe null
        ShadeFinder.findDone(listOf(panel, node(text = "완료", top = 100), node(text = "상세설정", top = 900)), "app") shouldBe null
        ShadeFinder.findDone(listOf(panel, node(text = "완료", top = 900)), "app") shouldBe Point(100, 950)
        ShadeFinder.findDone(listOf(panel, node(text = "Done", top = 900)), "other") shouldBe null
    }

    @Test
    fun `our tile is told apart from others that name the earbuds`() {
        val tile = Tile("Kim's AirPods-Pro", "연결되지 않음")
        val bluetooth = node("블루투스, Kim's AirPods Pro", top = 0)
        val player = node("Kim's AirPodsPro", top = 200)
        val ours = node("Kim's AirPodsPro, 연결되지 않음", top = 400)
        ShadeFinder.findTile(listOf(bluetooth, player, ours), tile) shouldBe Point(100, 450)
        ShadeFinder.findTile(listOf(bluetooth), tile) shouldBe null
        // The subtitle may have changed since
        ShadeFinder.findTile(listOf(player, ours), tile.copy(subtitle = "ANC · 100%")) shouldBe Point(100, 450)
    }

    @Test
    fun `a small tile is held at its icon`() {
        ShadeFinder.findTile(listOf(node("AirPods, ANC", width = 100, height = 160)), Tile("AirPods", "ANC")) shouldBe Point(50, 50)
    }
}
