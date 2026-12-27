package eu.darken.capod.reaction.core.camera

/** Recognises the shutter button among the views of a camera app. */
object ShutterFinder {

    data class Node(
        val viewId: String?,
        val description: String?,
        val text: String?,
        val className: String?,
        val isClickable: Boolean,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
    ) {
        val centerX: Int get() = (left + right) / 2
        val centerY: Int get() = (top + bottom) / 2
        val width: Int get() = right - left
        val height: Int get() = bottom - top
    }

    /** Index of the shutter in [nodes], or null when nothing resembles one. */
    fun find(nodes: List<Node>, screenWidth: Int, screenHeight: Int): Int? = nodes
        .withIndex()
        .map { (index, node) -> index to score(node, screenWidth, screenHeight) }
        .filter { (_, score) -> score > 0 }
        .maxByOrNull { (_, score) -> score }
        ?.first

    private fun score(node: Node, screenWidth: Int, screenHeight: Int): Int {
        if (node.width < MIN_SIZE_PX || node.height < MIN_SIZE_PX) return 0
        // A container that spans the screen would put the tap on whatever is in its middle.
        if (node.width > screenWidth / 2 || node.height > screenHeight / 2) return 0

        val id = node.viewId?.substringAfterLast('/')?.lowercase().orEmpty()
        val label = listOfNotNull(node.description, node.text).joinToString(" ").lowercase()
        if (NOT_SHUTTER.any { it in label } || NOT_SHUTTER_IDS.any { it in id }) return 0

        val byName = when {
            "shutter" in id -> 100
            SHUTTER_LABELS.any { it in label } -> 80
            SHUTTER_IDS.any { it in id } -> 60
            else -> 0
        }
        val isCentered = kotlin.math.abs(node.centerX - screenWidth / 2) < screenWidth / 12
        val isLow = node.centerY > screenHeight * 6 / 10
        return when {
            byName > 0 -> byName + (if (node.isClickable) 10 else 0) + (if (isCentered && isLow) 5 else 0)
            // Camera apps put the shutter in the middle below the preview. Only an unlabelled button counts, the
            // mode names next to it have text.
            node.isClickable && isCentered && isLow && label.isBlank() && node.width > screenWidth / 10 -> 20
            else -> 0
        }
    }

    private const val MIN_SIZE_PX = 40

    private val SHUTTER_IDS = listOf("center_button", "capture_button", "take_picture", "record_button")
    private val SHUTTER_LABELS = listOf(
        "shutter", "take picture", "take photo", "take a photo", "capture", "record", "stop",
        "셔터", "촬영", "사진 찍기", "녹화", "중지",
    )
    private val NOT_SHUTTER_IDS = listOf("setting", "thumbnail", "switch", "mode_", "quick", "timer", "flash")
    private val NOT_SHUTTER = listOf(
        "setting", "mode", "ratio", "size", "resolution", "timer", "pause", "gallery", "switch", "sound",
        "설정", "모드", "비율", "크기", "해상도", "타이머", "일시", "갤러리", "전환", "소리",
    )
}
