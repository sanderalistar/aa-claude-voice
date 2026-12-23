package ai.langguard.claudeauto.resume

/**
 * Decides when to press Claude's "Tap to resume". Kept free of Android so it can be unit tested.
 * Times are elapsedRealtime milliseconds.
 *
 * Adapted from Talk to Claude (github.com/joshunrau/talk-to-claude, MIT); see THIRD_PARTY_NOTICES.md.
 */
class ResumePolicy {
    enum class Action { NONE, PRESS, GIVE_UP, LEAVE_TO_MUSIC }

    private var pausedSince: Long? = null

    /** Claude has been listening, and not been paused, since then. */
    private var goingSince: Long? = null
    private var quietSince = 0L
    private var lastPress = 0L

    /** Claude was well under way before this pause, so it isn't part of starting up. */
    private var wasGoing = false

    /** Presses in a row that didn't last. */
    var presses = 0
        private set
    private var done = false

    /**
     * @param paused Claude's notice is showing
     * @param listening Claude's microphone is on
     * @param music another app plays music, a podcast or a video
     * @param busy a call or a spoken direction has the audio: wait for it to finish
     */
    fun next(now: Long, paused: Boolean, listening: Boolean, music: Boolean, busy: Boolean): Action {
        if (!paused) {
            pausedSince = null
            if (listening && goingSince == null) goingSince = now
            return Action.NONE
        }
        if (pausedSince == null) {
            pausedSince = now
            quietSince = now
            wasGoing = goingSince?.let { now - it >= GOING_MS } == true
            if (wasGoing) {
                presses = 0
                done = false
            }
            goingSince = null
        }
        if (done) return Action.NONE
        if (busy) {
            quietSince = now
            return Action.NONE
        }
        // Music that comes on during a conversation is the driver's choice.
        if (wasGoing && music) {
            done = true
            return Action.LEAVE_TO_MUSIC
        }
        val firstWait = if (wasGoing) LATER_WAIT_MS else WAITS.first()
        if (now - quietSince < firstWait) return Action.NONE
        if (presses > 0 && now - lastPress < WAITS[minOf(presses, WAITS.lastIndex)]) return Action.NONE
        if (presses >= WAITS.size) {
            done = true
            return Action.GIVE_UP
        }
        presses++
        lastPress = now
        return Action.PRESS
    }

    companion object {
        /**
         * Before each press in a row. Android Auto was seen to hold the audio for some 0.6 seconds, and
         * something that keeps taking it must not be fought forever.
         */
        val WAITS = longArrayOf(800, 1_000, 2_000, 3_500, 5_000, 5_000)

        /** In a conversation under way: time for music that is starting to be heard as such. */
        const val LATER_WAIT_MS = 2_000L

        /** Claude listened this long without a pause: the last press worked. */
        const val GOING_MS = 8_000L
    }
}
