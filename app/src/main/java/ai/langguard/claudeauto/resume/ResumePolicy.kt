package ai.langguard.claudeauto.resume

/**
 * Decides when to press Claude's "Tap to resume". Kept free of Android so it can be unit tested.
 * Times are elapsedRealtime milliseconds.
 *
 * Adapted from Talk to Claude (github.com/joshunrau/talk-to-claude, MIT); see THIRD_PARTY_NOTICES.md.
 */
class ResumePolicy(startedAt: Long) {
    enum class Action { NONE, PRESS, GIVE_UP, LEAVE_TO_MUSIC }

    private var pausedSince: Long? = null
    private var clearSince = startedAt
    private var lastPress = 0L
    private var wasStable = false

    /** Presses in a row that didn't last. */
    var presses = 0
        private set
    private var done = false

    /**
     * @param paused Claude's notice is showing
     * @param music another app plays music or a podcast
     * @param busy a phone call or a spoken direction has the audio: wait for it to finish
     */
    fun next(now: Long, paused: Boolean, music: Boolean, busy: Boolean): Action {
        if (!paused) {
            if (pausedSince != null) {
                pausedSince = null
                clearSince = now
            }
            if (now - clearSince >= STABLE_MS) {
                wasStable = true
                presses = 0
                done = false
            }
            return Action.NONE
        }
        val since = pausedSince ?: now.also { pausedSince = now }
        if (done) return Action.NONE
        if (busy) {
            pausedSince = now
            return Action.NONE
        }
        // Music that comes on during a conversation is the driver's choice.
        if (wasStable && music) {
            done = true
            return Action.LEAVE_TO_MUSIC
        }
        if (now - since < WAITS.first()) return Action.NONE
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
        /** Before each press in a row: something that keeps taking the audio must not be fought forever. */
        val WAITS = longArrayOf(500, 1_000, 2_000, 3_500, 5_000, 5_000)

        /** Without the notice for this long, the last press worked. */
        const val STABLE_MS = 8_000L
    }
}
