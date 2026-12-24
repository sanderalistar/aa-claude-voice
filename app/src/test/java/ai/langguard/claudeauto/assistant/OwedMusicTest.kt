package ai.langguard.claudeauto.assistant

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OwedMusicTest {
    private fun OwedMusic.quietNow() = bringBack(heard = true, blocked = false, playing = false)

    @Test
    fun bringsMusicBackOnce() {
        val music = OwedMusic(true)
        assertTrue(music.quietNow())
        assertFalse(music.quietNow())
    }

    @Test
    fun neverStartsMusicThatWasNotPlaying() = assertFalse(OwedMusic(false).quietNow())

    @Test
    fun waitsWhileBlockedOrNotHeard() {
        val music = OwedMusic(true)
        assertFalse(music.bringBack(heard = false, blocked = false, playing = false))
        assertFalse(music.bringBack(heard = true, blocked = true, playing = false))
        assertTrue(music.quietNow())
    }

    @Test
    fun leavesMusicTheDriverStartedAlone() {
        val music = OwedMusic(true)
        assertFalse(music.bringBack(heard = true, blocked = false, playing = true))
        assertFalse(music.quietNow())
    }

    @Test
    fun owesItAgainWhenClaudeGoesOn() {
        val music = OwedMusic(true)
        assertTrue(music.quietNow())
        music.conversationGoesOn()
        assertTrue(music.owed)
        assertTrue(music.quietNow())
    }
}
