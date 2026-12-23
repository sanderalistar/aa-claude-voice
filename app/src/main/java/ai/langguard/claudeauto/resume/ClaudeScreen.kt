package ai.langguard.claudeauto.resume

import java.util.Locale

/**
 * Finds the one thing Claude Voice may press on Claude's screen: the "Paused while another app is using
 * audio. Tap to resume." notice. Always by wording, never by position alone.
 *
 * Adapted from Talk to Claude (github.com/joshunrau/talk-to-claude, MIT); see THIRD_PARTY_NOTICES.md.
 */
class ClaudeScreen(
    roots: List<ScreenNode>,
    /** Everything was read: what isn't found isn't there. */
    val complete: Boolean = true,
) {
    /**
     * @param text the notice's own text
     * @param button the element to press, or null to touch the text instead
     * @param certain it has the notice's close button beside it. Otherwise it could also be a
     *   conversation that mentions the notice.
     * @param complete it says both that Claude is paused and to tap to resume
     */
    class Notice(val text: ScreenNode, val button: ScreenNode?, val certain: Boolean, val complete: Boolean)

    private val all = roots.flatMap { it.all() }

    val isEmpty: Boolean get() = all.isEmpty()

    /** Claude's voice mode is showing, going by controls only voice mode has. */
    val voiceOpen: Boolean by lazy {
        all.any { node -> clean(node.label).let { label -> VOICE_CONTROLS.any(label::startsWith) } }
    }

    val notice: Notice? by lazy {
        all.filter { it.width > 0 && it.height > 0 && (isNotice(it.text) || isNotice(it.label)) }
            .map { Notice(it, buttonFor(it), hasCloseButton(it), isComplete(it.text) || isComplete(it.label)) }
            .minWithOrNull(compareBy({ !it.certain }, { it.text.width.toLong() * it.text.height }))
    }

    /** A clickable parent counts only if it is about the notice's size: pressing a whole sheet does something else. */
    private fun buttonFor(text: ScreenNode): ScreenNode? =
        text.andParents().take(5).firstOrNull { it.clickable && it.enabled && it.height <= text.height * 3 }

    private fun hasCloseButton(text: ScreenNode): Boolean =
        text.andParents().take(5).takeWhile { it.height <= text.height * 3 }
            .any { card -> card.all().any { isCloseFor(it, text, card) } }

    private fun isCloseFor(node: ScreenNode, text: ScreenNode, card: ScreenNode): Boolean {
        if (node === text || node === card) return false
        if (clean(node.label) == "dismiss") return true
        // The close icon may have no label: a small button beside the text.
        return node.clickable && node.enabled && node.width in 1..card.height && node.height in 1..card.height &&
            node.left >= text.right && node.right <= card.right && node.centerY in text.top..text.bottom
    }

    private fun isComplete(s: String) = clean(s).let { "tap to resume" in it && "paused" in it }

    private fun isNotice(s: String): Boolean {
        val text = clean(s)
        if (text.length > MAX_NOTICE) return false
        return ("tap to resume" in text && ("paused" in text || "audio" in text)) ||
            ("another app" in text && "using" in text && "audio" in text)
    }

    private companion object {
        const val MAX_NOTICE = 100
        val VOICE_CONTROLS = listOf("audio output", "voice model", "mute", "unmute")
        val whitespace = Regex("\\s+")

        fun clean(s: String) = s.trim().lowercase(Locale.ROOT).replace(whitespace, " ")
    }
}
