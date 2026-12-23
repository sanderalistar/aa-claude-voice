package ai.langguard.claudeauto.media

import ai.langguard.claudeauto.assistant.ClaudeSession.Phase
import ai.langguard.claudeauto.assistant.WakeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerModeTest {
    @Test
    fun playOnlyWhileClaudeIsNotRunning() {
        for (state in listOf(WakeState.IDLE, WakeState.ENDED, WakeState.AUTO_ENDED, WakeState.NOT_RUNNING, WakeState.FAILED)) {
            val mode = PlayerMode.of(state, Phase.IDLE)
            assertEquals(state.name, PlayerMode.READY, mode)
            assertTrue(mode.offersPlay)
            assertFalse(mode.offersStop)
        }
    }

    @Test
    fun stopWhileClaudeIsBeingWokenOrStarting() {
        assertEquals(PlayerMode.STARTING, PlayerMode.of(WakeState.WAKING, Phase.IDLE))
        assertEquals(PlayerMode.STARTING, PlayerMode.of(WakeState.SENT, Phase.STARTING))
        assertTrue(PlayerMode.STARTING.offersStop)
        assertFalse(PlayerMode.STARTING.offersPlay)
    }

    @Test
    fun stopWhileClaudeIsAwakeWhateverTheMessageSays() {
        for (state in listOf(WakeState.LISTENING, WakeState.IDLE, WakeState.WAKING, WakeState.END_FAILED, WakeState.END_NEEDS_PERMISSION)) {
            assertEquals(state.name, PlayerMode.AWAKE, PlayerMode.of(state, Phase.AWAKE))
        }
        assertTrue(PlayerMode.AWAKE.offersStop)
        assertFalse(PlayerMode.AWAKE.offersPlay)
    }

    @Test
    fun playToTryAgainWhenClaudeIsntListening() {
        for (phase in listOf(Phase.STARTING, Phase.IDLE)) {
            assertEquals(PlayerMode.READY, PlayerMode.of(WakeState.NOT_LISTENING, phase))
            assertEquals(PlayerMode.READY, PlayerMode.of(WakeState.NEEDS_UNLOCK, phase))
        }
        // It listened after all.
        assertEquals(PlayerMode.AWAKE, PlayerMode.of(WakeState.NOT_LISTENING, Phase.AWAKE))
    }

    @Test
    fun noButtonWhileEnding() {
        val mode = PlayerMode.of(WakeState.ENDING, Phase.IDLE)
        assertEquals(PlayerMode.ENDING, mode)
        assertFalse(mode.offersPlay)
        assertFalse(mode.offersStop)
    }

    @Test
    fun setupProblemsStillOfferPlayToTryAgain() {
        val mode = PlayerMode.of(WakeState.NEEDS_PERMISSION, Phase.IDLE)
        assertEquals(PlayerMode.SETUP_PROBLEM, mode)
        assertTrue(mode.offersPlay)
    }
}
