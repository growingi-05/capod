package eu.darken.capod.main.ui.quickpanel

/** Finds its way around Samsung's quick settings by what they tell a screen reader. */
object ShadeFinder {

    data class Node(
        val viewId: String?,
        val text: String?,
        val description: String?,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
    ) {
        val width get() = right - left
        val height get() = bottom - top
        val centerX get() = (left + right) / 2
        val centerY get() = (top + bottom) / 2
    }

    /** What our tile says. */
    data class Tile(val label: String, val subtitle: String?)

    data class Point(val x: Int, val y: Int)

    /** Whatever our panel shows, it is open. */
    fun isPanelOpen(nodes: List<Node>, packageName: String): Boolean =
        nodes.any { it.viewId?.startsWith("$packageName:id/panel_") == true }

    fun isDisconnectedPanelOpen(nodes: List<Node>, packageName: String): Boolean =
        nodes.any { it.viewId == "$packageName:id/panel_status" }

    /** The button that goes back to the tiles. Next to it is one that leaves for the app, so better none than that. */
    fun findDone(nodes: List<Node>, packageName: String): Point? {
        val panelBottom = nodes.filter { it.viewId?.startsWith("$packageName:id/panel_") == true }.maxOfOrNull { it.bottom }
            ?: return null
        return nodes
            .filter { node -> node.top >= panelBottom && listOf(node.text, node.description).any { it?.trim() in DONE } }
            .maxByOrNull { it.bottom }
            ?.let { Point(it.centerX, it.centerY) }
    }

    /**
     * Other tiles name the earbuds too, so ours has to start with the name, and the more of it fits the better.
     */
    fun findTile(nodes: List<Node>, tile: Tile): Point? {
        val label = tile.label.spoken()
        val subtitle = tile.subtitle?.takeIf { it.isNotBlank() }?.spoken()
        fun Node.score(): Int {
            val says = (description ?: text)?.spoken() ?: return 0
            return when {
                width <= 0 || height <= 0 || !says.startsWith(label, ignoreCase = true) -> 0
                subtitle != null && says.drop(label.length).contains(subtitle, ignoreCase = true) -> 3
                says.drop(label.length).startsWith(",") -> 2
                says.length == label.length -> 1
                else -> 0
            }
        }
        val best = nodes.filter { it.score() > 0 }.maxByOrNull { it.score() } ?: return null
        // A small tile has its name below, which doesn't react.
        val y = if (best.height > best.width) best.top + best.width / 2 else best.centerY
        return Point(best.centerX, y)
    }

    /** The quick settings drop these from what they say. */
    private fun String.spoken() = replace("\n", " ").replace("-", "").trim()

    private val DONE = setOf("완료", "Done")
}
