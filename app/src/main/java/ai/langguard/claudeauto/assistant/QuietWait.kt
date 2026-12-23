package ai.langguard.claudeauto.assistant

/**
 * Decides when Claude can be started after asking the music to pause. A player takes a moment to
 * stop, and Claude pauses its own voice mode if another app is still using the audio when it starts.
 *
 * Kept free of Android so the rules can be unit tested. Times are elapsedRealtime milliseconds.
 */
class QuietWait(private val startedAt: Long) {
    private var quietSince: Long? = null

    /** True once it has been quiet for a moment, or it is no use waiting longer. */
    fun isOver(now: Long, playing: Boolean): Boolean {
        if (playing) quietSince = null else if (quietSince == null) quietSince = now
        val quiet = quietSince?.let { now - it >= SETTLE_MS } == true
        return quiet || now - startedAt >= MAX_MS
    }

    companion object {
        /** Long enough for the player to let go of the audio after its sound stops. */
        const val SETTLE_MS = 700L

        /** The music may not react to pause at all; Claude is then started anyway. */
        const val MAX_MS = 4_000L
    }
}
