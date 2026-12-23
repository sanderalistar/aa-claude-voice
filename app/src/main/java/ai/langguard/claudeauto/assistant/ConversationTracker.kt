package ai.langguard.claudeauto.assistant

/**
 * Decides, from what Android shows every app, whether a conversation with Claude is still going.
 * Claude Voice never records or plays audio itself, so after the hand-off:
 * - a microphone recording means Claude is listening;
 * - audio playing means Claude (or perhaps a navigation prompt) is speaking.
 *
 * Nothing can tell a driver who is talking from silence, so auto-end measures the time since Claude
 * last spoke or started listening for a new turn, and the choices are generous.
 *
 * Kept free of Android so the rules can be unit tested. Times are elapsedRealtime milliseconds.
 *
 * @param autoEndMs end the conversation once Claude has been listening this long with nothing
 *   playing; 0 turns this off.
 * @param dormantMs how long to keep watching once it seems over.
 * @param startsOver start as over, watching only in case Claude listens after all.
 * @param startsHeard Claude has already been listening in this conversation.
 */
class ConversationTracker(
    private var startedAt: Long,
    private val autoEndMs: Long,
    private var dormantMs: Long = DORMANT_MS,
    startsOver: Boolean = false,
    startsHeard: Boolean = false,
) {
    enum class Event {
        NONE,

        /** Nothing recording or playing for a while: Claude closed, or was closed on the phone. */
        OVER,

        /**
         * After [OVER], Claude started listening again (it was only thinking quietly). Sound alone
         * doesn't count: it may be a podcast or navigation, not Claude.
         */
        RESUMED,

        /** Still listening, but quiet for [autoEndMs]: time to end it. */
        AUTO_END,

        /** Stop following: over for good. */
        GONE,
    }

    /** False between [Event.OVER] and [Event.RESUMED]. */
    var active = !startsOver
        private set

    private var lastActivityAt = startedAt
    private var lastSoundAt = startedAt
    private var overAt = startedAt

    /** As [overAt], but moved along while something plays: Claude may still be answering. */
    private var quietSinceAt = startedAt
    private var lastRecordingAt = startedAt
    private var lastUpdateAt = startedAt
    private var wasRecording = false

    /** Claude's microphone has been on at least once in this conversation. */
    private var heardRecording = startsHeard

    /**
     * @param paused a phone call has Claude's microphone on hold: nothing can be concluded from
     *   silence, so the time doesn't count.
     */
    fun update(now: Long, recording: Boolean, playing: Boolean, paused: Boolean = false): Event {
        val elapsed = now - lastUpdateAt
        lastUpdateAt = now
        if (paused && !recording) {
            startedAt += elapsed
            lastActivityAt += elapsed
            lastSoundAt += elapsed
            lastRecordingAt += elapsed
            overAt += elapsed
            quietSinceAt += elapsed
            return Event.NONE
        }
        // Claude starting to listen begins a turn: the quiet time counts from there.
        val startedListening = recording && !wasRecording
        wasRecording = recording
        if (recording) lastRecordingAt = now
        if (!active) {
            if (playing && now - overAt < SOUND_ONLY_MS) quietSinceAt = now
            return when {
                recording -> {
                    active = true
                    // A conversation like any other from here on.
                    dormantMs = DORMANT_MS
                    heardRecording = true
                    lastActivityAt = now
                    lastSoundAt = now
                    Event.RESUMED
                }
                now - quietSinceAt >= dormantMs -> Event.GONE
                else -> Event.NONE
            }
        }
        if (recording) heardRecording = true
        if (recording || playing) lastActivityAt = now
        if (playing || startedListening) lastSoundAt = now
        // Until Claude's microphone has come on, sound doesn't count: it may be the driver's podcast
        // resuming, not Claude, and Claude only gets so long to start listening.
        val over = if (heardRecording) {
            // Sound alone keeps it going only so long: by then it is a podcast rather than Claude.
            !recording && (now - lastActivityAt >= OVER_AFTER_MS || now - lastRecordingAt >= SOUND_ONLY_MS)
        } else {
            now - startedAt >= START_GRACE_MS
        }
        return when {
            over -> {
                active = false
                overAt = now
                quietSinceAt = now
                Event.OVER
            }
            autoEndMs > 0 && recording && !playing && now - lastSoundAt >= autoEndMs -> Event.AUTO_END
            else -> Event.NONE
        }
    }

    companion object {
        /**
         * After Claude has listened: nothing recording or playing this long means it's gone. Long
         * enough for gaps while it thinks with the microphone off, short enough that the car's player
         * offers play again soon. A longer quiet think is caught by [DORMANT_MS]: the conversation
         * resumes when Claude listens again.
         */
        const val OVER_AFTER_MS = 20_000L

        /** After the hand-off, Claude's microphone must come on within this, or it didn't start. */
        const val START_GRACE_MS = 30_000L

        /** After it seems over, keep watching this long in case Claude was only thinking quietly. */
        const val DORMANT_MS = 3 * 60_000L

        /** The longest answer Claude is expected to speak with its microphone off. */
        const val SOUND_ONLY_MS = 3 * 60_000L

        /** Longer than any status should stay up; see [WakeReporter]. */
        const val MAX_MS = 2 * 60 * 60_000L
    }
}
