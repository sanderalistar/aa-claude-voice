package ai.langguard.claudeauto.assistant

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuietWaitTest {
    private val start = 1_000_000L

    @Test
    fun waitsUntilTheMusicHasBeenQuietForAMoment() {
        val wait = QuietWait(start)
        assertFalse(wait.isOver(start, playing = true))
        assertFalse(wait.isOver(start + 800, playing = true))
        assertFalse(wait.isOver(start + 900, playing = false))
        assertFalse(wait.isOver(start + 900 + QuietWait.SETTLE_MS - 1, playing = false))
        assertTrue(wait.isOver(start + 900 + QuietWait.SETTLE_MS, playing = false))
    }

    @Test
    fun musicThatStartsAgainRestartsTheWait() {
        val wait = QuietWait(start)
        assertFalse(wait.isOver(start + 100, playing = false))
        assertFalse(wait.isOver(start + 600, playing = true))
        assertFalse(wait.isOver(start + 900, playing = false))
        assertTrue(wait.isOver(start + 900 + QuietWait.SETTLE_MS, playing = false))
    }

    @Test
    fun inTheCarItWaitsEvenIfNothingPlays() {
        val wait = QuietWait(start, atLeastMs = QuietWait.CAR_MS)
        assertFalse(wait.isOver(start, playing = false))
        assertFalse(wait.isOver(start + QuietWait.CAR_MS - 1, playing = false))
        assertTrue(wait.isOver(start + QuietWait.CAR_MS, playing = false))
    }

    @Test
    fun givesUpWaitingForMusicThatWontStop() {
        val wait = QuietWait(start)
        assertFalse(wait.isOver(start + QuietWait.MAX_MS - 1, playing = true))
        assertTrue(wait.isOver(start + QuietWait.MAX_MS, playing = true))
    }
}
