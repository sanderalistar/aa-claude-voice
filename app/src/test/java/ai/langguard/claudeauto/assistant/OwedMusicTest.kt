package ai.langguard.claudeauto.assistant

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OwedMusicTest {
    private fun OwedMusic.quietNow() = bringBack(blocked = false, playing = false)

    @Test
    fun bringsMusicBackOnce() {
        val music = OwedMusic(true)
        assertTrue(music.quietNow())
        assertFalse(music.quietNow())
    }

    @Test
    fun neverStartsMusicThatWasNotPlaying() = assertFalse(OwedMusic(false).quietNow())

    @Test
    fun waitsWhileBlocked() {
        val music = OwedMusic(true)
        assertFalse(music.bringBack(blocked = true, playing = false))
        assertTrue(music.quietNow())
    }

    @Test
    fun leavesMusicTheDriverStartedAlone() {
        val music = OwedMusic(true)
        assertFalse(music.bringBack(blocked = false, playing = true))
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

    @Test
    fun owesItAgainAfterASoundThatPassedForMusic() {
        val music = OwedMusic(true)
        assertFalse(music.bringBack(blocked = false, playing = true))
        music.conversationGoesOn()
        assertTrue(music.quietNow())
    }

    @Test
    fun goingOnNeverMakesUpMusic() {
        val music = OwedMusic(false)
        music.conversationGoesOn()
        assertFalse(music.quietNow())
    }
}
