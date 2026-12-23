package ai.langguard.claudeauto.resume

import ai.langguard.claudeauto.resume.ResumePolicy.Action
import org.junit.Assert.assertEquals
import org.junit.Test

class ResumePolicyTest {
    private val start = 1_000_000L
    private val policy = ResumePolicy(start)

    private fun next(at: Long, paused: Boolean, music: Boolean = false, busy: Boolean = false) =
        policy.next(start + at, paused, music, busy)

    @Test
    fun pressesShortlyAfterTheNoticeAppears() {
        assertEquals(Action.NONE, next(0, paused = false))
        assertEquals(Action.NONE, next(1_000, paused = true))
        assertEquals(Action.PRESS, next(1_500, paused = true))
        assertEquals(Action.NONE, next(1_900, paused = true))
    }

    @Test
    fun givesUpOnSomethingThatKeepsTakingTheAudio() {
        val actions = (0L..120_000L step 400).map { next(it, paused = true) }.filter { it != Action.NONE }
        assertEquals(List(ResumePolicy.WAITS.size) { Action.PRESS } + Action.GIVE_UP, actions)
    }

    @Test
    fun comingBackBrieflyDoesntStartTheCountAgain() {
        // Pressed, resumed for two seconds, paused again: over and over.
        val actions = (0L..200_000L step 400).map { next(it, paused = it % 4_000 < 2_000) }
        assertEquals(ResumePolicy.WAITS.size, actions.count { it == Action.PRESS })
    }

    @Test
    fun aPressThatLastedStartsTheCountAgain() {
        for (at in 0L..60_000L step 400) next(at, paused = true)
        assertEquals(Action.NONE, next(61_000, paused = false))
        assertEquals(Action.NONE, next(61_000 + ResumePolicy.STABLE_MS, paused = false))
        assertEquals(Action.NONE, next(100_000, paused = true))
        assertEquals(Action.PRESS, next(100_500, paused = true))
    }

    @Test
    fun waitsForACallOrASpokenDirection() {
        for (at in 0L..60_000L step 400) assertEquals(Action.NONE, next(at, paused = true, busy = true))
        assertEquals(Action.PRESS, next(61_000, paused = true))
    }

    @Test
    fun musicAtTheStartIsPushedAsideButMusicLaterWins() {
        next(0, paused = true, music = true)
        assertEquals(Action.PRESS, next(600, paused = true, music = true))
        next(1_000, paused = false)
        next(1_000 + ResumePolicy.STABLE_MS, paused = false)
        assertEquals(Action.LEAVE_TO_MUSIC, next(20_000, paused = true, music = true))
        assertEquals(Action.NONE, next(30_000, paused = true, music = false))
    }
}
