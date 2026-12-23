package ai.langguard.claudeauto.resume

/** One element on Claude's screen, copied out of Android's accessibility tree so the rules can be unit tested. */
class ScreenNode(
    val text: String = "",
    val label: String = "",
    val clickable: Boolean = false,
    val enabled: Boolean = true,
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0,
    /** The Android element this was copied from. */
    val source: Any? = null,
) {
    var parent: ScreenNode? = null
        private set
    private val children = mutableListOf<ScreenNode>()

    val width get() = maxOf(0, right - left)
    val height get() = maxOf(0, bottom - top)
    val centerX get() = (left + right) / 2
    val centerY get() = (top + bottom) / 2

    fun add(child: ScreenNode): ScreenNode {
        child.parent = this
        children += child
        return this
    }

    /** This element and everything inside it. */
    fun all(): Sequence<ScreenNode> = sequence {
        yield(this@ScreenNode)
        for (child in children) yieldAll(child.all())
    }

    /** This element, then the ones around it, from the inside out. */
    fun andParents(): Sequence<ScreenNode> = generateSequence(this) { it.parent }
}
