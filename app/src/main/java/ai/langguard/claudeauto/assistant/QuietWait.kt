package ai.langguard.claudeauto.assistant

/**
 * Decides when Claude can be started after a tap. Claude pauses its own voice mode if another app
 * uses the audio as it starts. Music takes a moment to stop, and in the car Android Auto seems to
 * take the audio itself for a moment when a media app such as Claude Voice is started.
 *
 * @param atLeastMs wait this long even if it is quiet.
 *
 * Kept free of Android so the rules can be unit tested. Times are elapsedRealtime milliseconds.
 */
class QuietWait(private val startedAt: Long, private val atLeastMs: Long = 0) {
    private var quietSince: Long? = null

    /** True once it has been quiet for a moment, or it is no use waiting longer. */
    fun isOver(now: Long, playing: Boolean): Boolean {
        if (playing) quietSince = null else if (quietSince == null) quietSince = now
        val quiet = quietSince?.let { now - it >= SETTLE_MS } == true
        return (quiet && now - startedAt >= atLeastMs) || now - startedAt >= MAX_MS
    }

    companion object {
        /** Long enough for the player to let go of the audio after its sound stops. */
        const val SETTLE_MS = 700L

        /** For Android Auto to be done with the audio after a tap in the car. */
        const val CAR_MS = 2_000L

        /** The music may not react to pause at all; Claude is then started anyway. */
        const val MAX_MS = 5_000L
    }
}
