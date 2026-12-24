package ai.langguard.claudeauto.assistant

/**
 * The music that was stopped for a conversation, and is to come back once that conversation is over
 * without Claude Voice having ended it (Claude was closed on the phone). Kept free of Android so the
 * rules can be unit tested.
 */
class OwedMusic(private val stopped: Boolean) {
    /** The music still has to be brought back. */
    var owed = stopped
        private set

    /**
     * Call regularly while the conversation seems over. True once: bring the music back now.
     * @param blocked not now: a call, Claude's voice mode still open, or the phone left the car.
     * @param playing something is playing already: the driver's own choice, so nothing is owed.
     */
    fun bringBack(blocked: Boolean, playing: Boolean): Boolean {
        if (!owed || blocked) return false
        owed = false
        return !playing
    }

    /**
     * Claude goes on after all, which stops what was playing: it is owed again. What seemed to be music
     * may also have been a sound of Claude's own.
     */
    fun conversationGoesOn() {
        owed = stopped
    }
}
