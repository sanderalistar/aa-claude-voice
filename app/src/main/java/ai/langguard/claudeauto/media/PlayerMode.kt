package ai.langguard.claudeauto.media

import ai.langguard.claudeauto.assistant.ClaudeSession
import ai.langguard.claudeauto.assistant.WakeState

/**
 * What the car's player offers, tied to whether Claude is awake: play while Claude isn't running,
 * stop while it is being woken or is awake, nothing while it is being ended. Kept free of Android so
 * the rules can be unit tested.
 */
enum class PlayerMode {
    /** Claude isn't running: ▶ wakes it. */
    READY,

    /** A wake is on its way, or Claude has the conversation but its microphone isn't on yet: ■ cancels. */
    STARTING,

    /** Claude is awake: ■ ends it. */
    AWAKE,

    /** An end is under way: no button until it's done. */
    ENDING,

    /** Something to fix in setup: an error with a button that opens setup; ▶ tries again. */
    SETUP_PROBLEM;

    /** Play wakes Claude in this mode. */
    val offersPlay: Boolean get() = this == READY || this == SETUP_PROBLEM

    /** Stop ends Claude (or cancels the wake) in this mode. */
    val offersStop: Boolean get() = this == STARTING || this == AWAKE

    companion object {
        fun of(state: WakeState, phase: ClaudeSession.Phase): PlayerMode = when {
            state == WakeState.ENDING -> ENDING
            phase == ClaudeSession.Phase.AWAKE -> AWAKE
            // Nothing to stop as far as we can tell: let the driver try again straight away.
            state == WakeState.NOT_LISTENING || state == WakeState.NEEDS_UNLOCK -> READY
            phase == ClaudeSession.Phase.STARTING || state == WakeState.WAKING -> STARTING
            state.isSetupProblem -> SETUP_PROBLEM
            else -> READY
        }
    }
}
