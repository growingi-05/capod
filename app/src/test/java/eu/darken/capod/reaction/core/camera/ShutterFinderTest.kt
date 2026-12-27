package eu.darken.capod.reaction.core.camera

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import testhelpers.BaseTest

class ShutterFinderTest : BaseTest() {

    private fun node(
        x: Int,
        y: Int,
        size: Int = 200,
        id: String? = null,
        description: String? = null,
        text: String? = null,
        isClickable: Boolean = true,
    ) = ShutterFinder.Node(
        viewId = id?.let { "com.sec.android.app.camera:id/$it" },
        description = description,
        text = text,
        className = "android.view.View",
        isClickable = isClickable,
        left = x - size / 2,
        top = y - size / 2,
        right = x + size / 2,
        bottom = y + size / 2,
    )

    private fun find(vararg nodes: ShutterFinder.Node) = ShutterFinder.find(nodes.toList(), WIDTH, HEIGHT)

    @Test
    fun `finds the shutter by id or label`() {
        val gallery = node(200, 2000, id = "gallery", description = "갤러리")
        val switch = node(880, 2000, id = "camera_switch", description = "카메라 전환")
        find(gallery, switch, node(540, 2000, id = "shutter_button")) shouldBe 2
        find(gallery, node(540, 2000, description = "사진 촬영"), switch) shouldBe 1
        find(gallery, switch, node(540, 2000, description = "녹화 중지")) shouldBe 2
        find(gallery, node(540, 2000, description = "Take picture"), switch) shouldBe 1
    }

    @Test
    fun `controls that mention taking photos are not the shutter`() {
        find(node(540, 2000, description = "촬영 모드")) shouldBe null
        find(node(540, 2000, description = "녹화 일시중지")) shouldBe null
        find(node(100, 100, description = "카메라 설정")) shouldBe null
    }

    @Test
    fun `an unlabelled button in the middle below the preview counts as shutter`() {
        find(node(200, 2000), node(540, 2000), node(880, 2000)) shouldBe 1
        find(node(540, 1800, text = "사진")) shouldBe null
        find(node(540, 300)) shouldBe null
        find(node(540, 2000, isClickable = false)) shouldBe null
    }

    @Test
    fun `containers are skipped`() {
        find(node(540, 1700, size = 1000, id = "shutter_area"), node(540, 2000, id = "shutter")) shouldBe 1
    }

    companion object {
        private const val WIDTH = 1080
        private const val HEIGHT = 2340
    }
}
