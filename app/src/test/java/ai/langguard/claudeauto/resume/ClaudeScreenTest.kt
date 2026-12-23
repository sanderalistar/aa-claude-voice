package ai.langguard.claudeauto.resume

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ClaudeScreenTest {
    private fun sheet() = ScreenNode(right = 1080, bottom = 2400).add(ScreenNode(label = "Mute Claude", clickable = true))

    private val text = ScreenNode(NOTICE, left = 60, top = 200, right = 800, bottom = 300)

    private fun card(vararg inside: ScreenNode) =
        ScreenNode(clickable = true, left = 40, top = 180, right = 1040, bottom = 320).apply { inside.forEach(::add) }

    @Test
    fun theNoticeIsPressedOnItsCard() {
        val card = card(text, ScreenNode(label = "Dismiss", clickable = true, left = 900, top = 210, right = 980, bottom = 290))
        val screen = ClaudeScreen(listOf(sheet().add(card)))
        assertSame(card, screen.notice!!.button)
        assertTrue(screen.notice!!.certain)
        assertTrue(screen.voiceOpen)
    }

    @Test
    fun aCloseIconWithoutALabelAlsoIdentifiesIt() {
        val card = card(text, ScreenNode(clickable = true, left = 900, top = 210, right = 980, bottom = 290))
        assertTrue(ClaudeScreen(listOf(sheet().add(card))).notice!!.certain)
    }

    @Test
    fun otherWordingsAreRecognised() {
        for (words in listOf("Paused while another app uses audio. Tap to resume.", "Another app is using the audio", "Audio paused. Tap to resume")) {
            assertNotNull(words, ClaudeScreen(listOf(ScreenNode(words, right = 600, bottom = 80))).notice)
        }
        for (words in listOf("Tap to talk", "Paused", "I use another app for audio books")) {
            assertNull(words, ClaudeScreen(listOf(ScreenNode(words, right = 600, bottom = 80))).notice)
        }
    }

    @Test
    fun aMentionInAConversationIsNotCertainAndTheWholeSheetIsNeverPressed() {
        val screen = ClaudeScreen(listOf(ScreenNode(clickable = true, right = 1080, bottom = 2400).add(text)))
        assertFalse(screen.notice!!.certain)
        assertNull(screen.notice!!.button)
    }

    @Test
    fun theRealNoticeWinsFromAMention() {
        val mention = ScreenNode(NOTICE, left = 0, top = 1000, right = 300, bottom = 1040)
        val card = card(text, ScreenNode(label = "Dismiss", clickable = true, left = 900, top = 210, right = 980, bottom = 290))
        assertSame(text, ClaudeScreen(listOf(sheet().add(mention).add(card))).notice!!.text)
    }

    @Test
    fun unmuteOnlyWhileMuted() {
        assertNull(ClaudeScreen(listOf(sheet())).unmute)
        val unmute = ScreenNode(label = "Unmute Claude", clickable = true)
        assertSame(unmute, ClaudeScreen(listOf(ScreenNode().add(unmute))).unmute)
    }

    @Test
    fun anEmptyScreen() {
        val screen = ClaudeScreen(emptyList())
        assertTrue(screen.isEmpty)
        assertEquals(null, screen.notice)
    }

    private companion object {
        const val NOTICE = "Paused while another app is using audio. Tap to resume."
    }
}
