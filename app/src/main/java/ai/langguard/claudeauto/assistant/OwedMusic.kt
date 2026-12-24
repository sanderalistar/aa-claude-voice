package ai.langguard.claudeauto.assistant

/**
 * The music that was stopped for a conversation, and is to come back once that conversation is over
 * without Claude Voice having ended it (Claude was closed on the phone). Kept free of Android so the
 * rules can be unit tested.
 */
class OwedMusic(owed: Boolean) {
    /** The music still has to be brought back. */
    var owed = owed
        private set

    private var broughtBack = false

    /**
     * Call regularly while the conversation seems over. True once: bring the music back now.
     * @param heard Claude has listened in this conversation; if not, it may still be starting.
     * @param blocked not now: a call, Claude's voice mode still open, or the phone left the car.
     * @param playing something is playing already: the driver's own choice, so nothing is owed.
     */
    fun bringBack(heard: Boolean, blocked: Boolean, playing: Boolean): Boolean {
        if (!owed || !heard || blocked) return false
        owed = false
        if (playing) return false
        broughtBack = true
        return true
    }

    /** Claude goes on after all, which stops the music we brought back: it is owed again. */
    fun conversationGoesOn() {
        if (broughtBack) owed = true
        broughtBack = false
    }
}
