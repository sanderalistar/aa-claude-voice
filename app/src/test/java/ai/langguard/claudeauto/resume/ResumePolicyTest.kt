package ai.langguard.claudeauto.resume

import ai.langguard.claudeauto.resume.ResumePolicy.Action
import org.junit.Assert.assertEquals
import org.junit.Test

class ResumePolicyTest {
    private val start = 1_000_000L
    private val policy = ResumePolicy()

    private fun next(at: Long, paused: Boolean, music: Boolean = false, busy: Boolean = false, listening: Boolean = !paused) =
        policy.next(start + at, paused, listening, music, busy)

    @Test
    fun pressesShortlyAfterTheNoticeAppears() {
        assertEquals(Action.NONE, next(0, paused = false, listening = false))
        assertEquals(Action.NONE, next(1_000, paused = true))
        assertEquals(Action.NONE, next(1_700, paused = true))
        assertEquals(Action.PRESS, next(1_800, paused = true))
        assertEquals(Action.NONE, next(2_200, paused = true))
    }

    @Test
    fun aSlowStartIsStillAStart() {
        // Claude shows nothing and never listens for a while, then turns up paused, with a sound playing.
        for (at in 0L..15_000L step 400) next(at, paused = false, listening = false)
        next(15_400, paused = true, music = true)
        assertEquals(Action.PRESS, next(16_200, paused = true, music = true))
    }

    @Test
    fun givesUpOnSomethingThatKeepsTakingTheAudio() {
        val actions = (0L..120_000L step 400).map { next(it, paused = true) }.filter { it != Action.NONE }
        assertEquals(List(ResumePolicy.WAITS.size) { Action.PRESS } + Action.GIVE_UP, actions)
    }

    @Test
    fun comingBackBrieflyDoesntStartTheCountAgain() {
        // Pressed, listening for two seconds, paused again: over and over.
        val actions = (0L..200_000L step 400).map { next(it, paused = it % 4_000 < 2_000) }
        assertEquals(ResumePolicy.WAITS.size, actions.count { it == Action.PRESS })
    }

    @Test
    fun aPressThatLastedStartsTheCountAgain() {
        for (at in 0L..60_000L step 400) next(at, paused = true)
        next(61_000, paused = false)
        // Claude may close its microphone to speak; that is still going well.
        next(65_000, paused = false, listening = false)
        assertEquals(Action.NONE, next(100_000, paused = true))
        assertEquals(Action.NONE, next(101_900, paused = true))
        assertEquals(Action.PRESS, next(102_000, paused = true))
    }

    @Test
    fun waitsForACallOrASpokenDirection() {
        for (at in 0L..60_000L step 400) assertEquals(Action.NONE, next(at, paused = true, busy = true))
        assertEquals(Action.PRESS, next(61_000, paused = true))
    }

    @Test
    fun musicAtTheStartIsPushedAsideButMusicLaterWins() {
        next(0, paused = true, music = true)
        assertEquals(Action.PRESS, next(800, paused = true, music = true))
        next(1_000, paused = false)
        next(1_000 + ResumePolicy.GOING_MS, paused = false)
        assertEquals(Action.LEAVE_TO_MUSIC, next(20_000, paused = true, music = true))
        assertEquals(Action.NONE, next(30_000, paused = true, music = false))
    }
}
