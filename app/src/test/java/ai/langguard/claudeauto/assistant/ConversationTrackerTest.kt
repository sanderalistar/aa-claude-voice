package ai.langguard.claudeauto.assistant

import ai.langguard.claudeauto.assistant.ConversationTracker.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationTrackerTest {
    private val start = 1_000_000L

    @Test
    fun aQuietListeningClaudeIsEndedAfterTheLimit() {
        val tracker = ConversationTracker(start, autoEndMs = 45_000)
        assertEquals(Event.NONE, tracker.update(start + 2_000, recording = true, playing = false))
        // Claude answers for a while; the quiet time starts again when it stops speaking.
        assertEquals(Event.NONE, tracker.update(start + 20_000, recording = true, playing = true))
        assertEquals(Event.NONE, tracker.update(start + 64_000, recording = true, playing = false))
        assertEquals(Event.AUTO_END, tracker.update(start + 65_000, recording = true, playing = false))
    }

    @Test
    fun theQuietTimeStartsWhenClaudeStartsListeningNotAtTheHandOff() {
        val tracker = ConversationTracker(start, autoEndMs = 30_000)
        // Claude takes a while to start up.
        assertEquals(Event.NONE, tracker.update(start + 10_000, recording = false, playing = false))
        assertEquals(Event.NONE, tracker.update(start + 12_000, recording = true, playing = false))
        assertEquals(Event.NONE, tracker.update(start + 41_000, recording = true, playing = false))
        assertEquals(Event.AUTO_END, tracker.update(start + 42_000, recording = true, playing = false))
    }

    @Test
    fun aNewListeningTurnRestartsTheQuietTime() {
        val tracker = ConversationTracker(start, autoEndMs = 30_000)
        tracker.update(start + 1_000, recording = true, playing = false)
        // Claude closes its microphone briefly to think, then listens again for the next turn.
        val thinking = start + 1_000 + ConversationTracker.OVER_AFTER_MS / 2
        assertEquals(Event.NONE, tracker.update(thinking, recording = false, playing = false))
        val nextTurn = thinking + 2_000
        assertEquals(Event.NONE, tracker.update(nextTurn, recording = true, playing = false))
        assertEquals(Event.NONE, tracker.update(nextTurn + 29_000, recording = true, playing = false))
        assertEquals(Event.AUTO_END, tracker.update(nextTurn + 30_000, recording = true, playing = false))
    }

    @Test
    fun autoEndOffKeepsListening() {
        val tracker = ConversationTracker(start, autoEndMs = 0)
        assertEquals(Event.NONE, tracker.update(start + 10 * 60_000, recording = true, playing = false))
    }

    @Test
    fun onceClaudeHasListenedSoundKeepsItGoingWithTheMicrophoneOff() {
        val tracker = ConversationTracker(start, autoEndMs = 30_000)
        assertEquals(Event.NONE, tracker.update(start + 2_000, recording = true, playing = false))
        // Claude speaks a long answer with its microphone off: never auto-ended, never over.
        assertEquals(Event.NONE, tracker.update(start + 60_000, recording = false, playing = true))
        assertEquals(Event.NONE, tracker.update(start + 70_000, recording = false, playing = false))
    }

    @Test
    fun soundAloneDoesntKeepAWakeThatNeverListenedGoing() {
        // A podcast resuming (or a wake that never reached Claude): no microphone, only sound.
        val tracker = ConversationTracker(start, autoEndMs = 30_000)
        assertEquals(Event.NONE, tracker.update(start + ConversationTracker.START_GRACE_MS - 1, recording = false, playing = true))
        assertEquals(Event.OVER, tracker.update(start + ConversationTracker.START_GRACE_MS, recording = false, playing = true))
    }

    @Test
    fun claudeGetsTheStartGraceToOpenItsMicrophone() {
        val tracker = ConversationTracker(start, autoEndMs = 0)
        // Longer than the quiet time that applies once Claude has listened.
        assertEquals(Event.NONE, tracker.update(start + ConversationTracker.OVER_AFTER_MS + 5_000, recording = false, playing = false))
        assertEquals(Event.NONE, tracker.update(start + ConversationTracker.START_GRACE_MS - 1_000, recording = true, playing = false))
        assertTrue(tracker.active)
    }

    @Test
    fun silenceWithNoMicrophoneMeansTheConversationIsOver() {
        val tracker = ConversationTracker(start, autoEndMs = 0)
        assertEquals(Event.NONE, tracker.update(start + 5_000, recording = true, playing = false))
        val lastHeard = start + 5_000
        assertEquals(Event.NONE, tracker.update(lastHeard + ConversationTracker.OVER_AFTER_MS - 1, recording = false, playing = false))
        assertEquals(Event.OVER, tracker.update(lastHeard + ConversationTracker.OVER_AFTER_MS, recording = false, playing = false))
        assertFalse(tracker.active)
    }

    @Test
    fun aConversationThatSeemedOverResumesWhenClaudeListensAgain() {
        val tracker = ConversationTracker(start, autoEndMs = 30_000)
        tracker.update(start + 1_000, recording = true, playing = false)
        assertEquals(Event.OVER, tracker.update(start + 31_000, recording = false, playing = false))
        assertEquals(Event.NONE, tracker.update(start + 60_000, recording = false, playing = false))
        assertEquals(Event.RESUMED, tracker.update(start + 61_000, recording = true, playing = false))
        assertTrue(tracker.active)
        // The quiet time starts again from the resume, not from before.
        assertEquals(Event.NONE, tracker.update(start + 90_000, recording = true, playing = false))
        assertEquals(Event.AUTO_END, tracker.update(start + 91_000, recording = true, playing = false))
    }

    @Test
    fun soundAloneDoesntReviveAConversationThatSeemedOver() {
        val tracker = ConversationTracker(start, autoEndMs = 30_000)
        assertEquals(Event.OVER, tracker.update(start + 30_000, recording = false, playing = false))
        // A podcast or a navigation prompt, not necessarily Claude.
        assertEquals(Event.NONE, tracker.update(start + 50_000, recording = false, playing = true))
        assertFalse(tracker.active)
    }

    @Test
    fun aConversationThatStaysOverIsLetGo() {
        val tracker = ConversationTracker(start, autoEndMs = 0)
        assertEquals(Event.OVER, tracker.update(start + ConversationTracker.START_GRACE_MS, recording = false, playing = false))
        val overAt = start + ConversationTracker.START_GRACE_MS
        assertEquals(Event.NONE, tracker.update(overAt + ConversationTracker.DORMANT_MS - 1, recording = false, playing = false))
        assertEquals(Event.GONE, tracker.update(overAt + ConversationTracker.DORMANT_MS, recording = false, playing = false))
    }

    @Test
    fun aLongConversationIsntLostWhenClaudeAnswers() {
        val tracker = ConversationTracker(start, autoEndMs = 0)
        val late = start + ConversationTracker.MAX_MS + 60_000
        assertEquals(Event.NONE, tracker.update(late, recording = true, playing = false))
        assertEquals(Event.NONE, tracker.update(late + 5_000, recording = false, playing = true))
    }

    @Test
    fun afterAnEndClaudeListeningAfterAllIsNoticed() {
        val tracker = ConversationTracker(start, autoEndMs = 60_000, dormantMs = 30_000, startsOver = true)
        assertFalse(tracker.active)
        assertEquals(Event.NONE, tracker.update(start + 5_000, recording = false, playing = true))
        assertEquals(Event.RESUMED, tracker.update(start + 6_000, recording = true, playing = false))
        assertEquals(Event.AUTO_END, tracker.update(start + 66_000, recording = true, playing = false))
    }

    @Test
    fun afterAnEndThatWorkedWatchingStopsSoon() {
        val tracker = ConversationTracker(start, autoEndMs = 60_000, dormantMs = 30_000, startsOver = true)
        assertEquals(Event.NONE, tracker.update(start + 29_000, recording = false, playing = false))
        assertEquals(Event.GONE, tracker.update(start + 30_000, recording = false, playing = false))
    }

    @Test
    fun afterAnEndClaudeMayFinishALongAnswerFirst() {
        val tracker = ConversationTracker(start, autoEndMs = 60_000, dormantMs = 30_000, startsOver = true)
        assertEquals(Event.NONE, tracker.update(start + 60_000, recording = false, playing = true))
        assertEquals(Event.RESUMED, tracker.update(start + 62_000, recording = true, playing = false))
        // From here it is a conversation like any other: over after a silence, but not let go so soon.
        assertEquals(Event.OVER, tracker.update(start + 90_000, recording = false, playing = false))
        assertEquals(Event.NONE, tracker.update(start + 150_000, recording = false, playing = false))
    }

    @Test
    fun soundAloneOnlyKeepsAConversationGoingSoLong() {
        val tracker = ConversationTracker(start, autoEndMs = 0)
        tracker.update(start + 1_000, recording = true, playing = false)
        // Claude is gone and a podcast plays on.
        val limit = start + 1_000 + ConversationTracker.SOUND_ONLY_MS
        assertEquals(Event.NONE, tracker.update(limit - 1, recording = false, playing = true))
        assertEquals(Event.OVER, tracker.update(limit, recording = false, playing = true))
        assertEquals(Event.RESUMED, tracker.update(limit + 1_000, recording = true, playing = false))
    }

    @Test
    fun aLongPhoneCallDoesntCount() {
        // Also after a stop during the call that couldn't close Claude's microphone.
        for (heard in listOf(true, false)) {
            val tracker = ConversationTracker(start, autoEndMs = 60_000, startsHeard = heard)
            if (!heard) tracker.update(start, recording = true, playing = false)
            var now = start
            repeat(1_200) {
                now += 1_000
                assertEquals(Event.NONE, tracker.update(now, recording = false, playing = true, paused = true))
            }
            assertTrue(tracker.active)
            assertEquals(Event.NONE, tracker.update(now + 1_000, recording = true, playing = false))
            assertEquals(Event.AUTO_END, tracker.update(now + 61_000, recording = true, playing = false))
        }
    }

    @Test
    fun aMicrophoneThatIsStillOnIsFollowedPastTheMaximum() {
        val tracker = ConversationTracker(start, autoEndMs = 0)
        assertEquals(Event.NONE, tracker.update(start + ConversationTracker.MAX_MS, recording = true, playing = false))
        assertTrue(tracker.active)
    }
}
