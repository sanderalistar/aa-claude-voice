package ai.langguard.claudeauto.assistant

import ai.langguard.claudeauto.ClaudeAutoApp
import ai.langguard.claudeauto.DiagLog
import android.app.Application
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Follows a conversation after Claude was handed it, using what Android shows every app: the
 * microphone recordings and whether anything is playing (see [ConversationTracker]). It reports
 * "Claude is listening", notices when the conversation is over, and ends it when it's gone quiet
 * if the driver chose auto-end (only in the car).
 */
object ClaudeSession {
    private const val TICK_MS = 1_000L

    /** Claude normally listens within a few seconds; after this, tell the driver it isn't. */
    private const val LISTENING_EXPECTED_MS = 8_000L

    /**
     * After an end that seemed to work, watch this long in case Claude was only starting up, or
     * speaking with its microphone off, and listens after all.
     */
    private const val AFTER_END_WATCH_MS = ConversationTracker.START_GRACE_MS

    /** What is known about a followed conversation, for whoever ends or replaces it. */
    class Trace(val baseline: List<Int>, val claudeRecordings: Set<Int>, val startedInCar: Boolean)

    private val main = Handler(Looper.getMainLooper())
    private var following: Follow? = null

    /** Where a followed conversation is, as the car's player shows it. */
    enum class Phase {
        /** No conversation: the player offers play. */
        IDLE,

        /** Claude was handed the conversation but its microphone isn't on yet. */
        STARTING,

        /** Claude is awake: its microphone came on (it may be speaking now). */
        AWAKE,
    }

    private val _phase = MutableStateFlow(Phase.IDLE)
    val phase: StateFlow<Phase> = _phase.asStateFlow()

    private val _active = MutableStateFlow(false)

    /** Claude seems to have the conversation (starting or awake): the car offers stop to end it. */
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private fun setPhase(phase: Phase) {
        _phase.value = phase
        _active.value = phase != Phase.IDLE
    }

    val trace: Trace? get() = following?.let { Trace(it.baseline, it.claudeRecordings.toSet(), it.startedInCar) }

    /** Claude never seemed to listen in the followed conversation (which hasn't been ended either). */
    val neverHeard: Boolean get() = following?.let { !it.heardListening && !it.watchOnly } == true

    /** Microphone recordings from before the followed conversation, or null if none is followed. */
    val baseline: List<Int>? get() = following?.baseline

    /** Music was playing when Claude was woken for the followed conversation. */
    val pausedMusic: Boolean get() = following?.pausedMusic == true

    /** The followed conversation (even one that seems over) was started in the car. */
    val startedInCar: Boolean get() = following?.startedInCar == true

    /** An end didn't stop Claude and we're still following: another pause in the car means "end, harder". */
    val afterFailedEnd: Boolean get() = following?.afterFailedEnd == true

    /**
     * Starts following a hand-off. [sent] is the "Sent to Claude" report; [baseline] is the
     * recordings from just before the hand-off. [interrupted] is the conversation whose end this
     * hand-off cut short, if any: Claude's microphone may still be on from it.
     */
    fun follow(context: Context, sent: WakeStatus, method: WakeMethod, baseline: List<Int>, interrupted: Trace?) {
        val previous = following
        // Talking again while Claude has the conversation: what plays now may be Claude itself, so
        // the music question was settled by the first wake.
        val musicAtThisWake = ClaudeAssistant.takePausedMusic() && !_active.value
        start(
            Follow(
                app = context.applicationContext as Application,
                reported = sent,
                method = method,
                // Talking again while Claude listens: Claude's microphone is in the new baseline, so
                // keep only the recordings from before both wakes.
                baseline = (previous?.baseline ?: interrupted?.baseline)?.let { Microphones.common(it, baseline) } ?: baseline,
                pausedMusic = previous?.pausedMusic == true || musicAtThisWake,
                autoEndMs = ClaudeAutoApp.from(context).settings.autoEndSeconds * 1_000L,
                afterFailedEnd = false,
                startedInCar = ClaudeAssistant.wokenInCar || previous?.startedInCar == true,
            ),
            // Talking again while Claude is awake: it still is.
            if (_phase.value == Phase.AWAKE) Phase.AWAKE else Phase.STARTING,
        )
    }

    /**
     * Keeps following after an end that didn't stop Claude, so pause in the car can try again.
     * Auto-end stays on unless it was what failed ([autoEnd] false), or it would retry forever.
     * [endWhenBack]: the phone left the car during a phone call; end Claude once the call is over.
     */
    fun followAfterFailedEnd(
        context: Context,
        reported: WakeStatus,
        baseline: List<Int>,
        claudeRecordings: Set<Int>,
        pausedMusic: Boolean,
        autoEnd: Boolean,
        endWhenBack: Boolean,
    ) {
        start(
            Follow(
                app = context.applicationContext as Application,
                reported = reported,
                method = null,
                baseline = baseline,
                pausedMusic = pausedMusic,
                autoEndMs = if (autoEnd) ClaudeAutoApp.from(context).settings.autoEndSeconds * 1_000L else 0,
                afterFailedEnd = true,
                // The car asked for that end, or the drive is over: leaving the car should end it.
                startedInCar = true,
                claudeRecordings = claudeRecordings.toMutableSet(),
                endWhenBack = endWhenBack,
            ),
            // Its microphone is still on.
            Phase.AWAKE,
        )
    }

    /** Watches for a moment after an end that seemed to work: the car offers play meanwhile. */
    fun watchAfterEnd(context: Context, reported: WakeStatus, ended: Trace) {
        start(
            Follow(
                app = context.applicationContext as Application,
                reported = reported,
                method = null,
                baseline = ended.baseline,
                pausedMusic = false,
                autoEndMs = ClaudeAutoApp.from(context).settings.autoEndSeconds * 1_000L,
                afterFailedEnd = false,
                startedInCar = ended.startedInCar,
                watchOnly = true,
            ),
            Phase.IDLE,
        )
    }

    private fun start(follow: Follow, phase: Phase) {
        following?.let(main::removeCallbacks)
        following = follow
        main.post(follow)
        setPhase(phase)
    }

    /** Stops following (the conversation ended, or Claude Voice is ending it). */
    fun stop() {
        following?.let(main::removeCallbacks)
        following = null
        setPhase(Phase.IDLE)
    }

    /**
     * Something that could be Claude speaking is playing: anything but music, films and games.
     * Claude Voice plays nothing itself; this may also be a podcast or a navigation prompt.
     */
    fun voicePlaying(context: Context): Boolean =
        context.getSystemService(AudioManager::class.java).activePlaybackConfigurations.any {
            val attributes = it.audioAttributes
            attributes.contentType != AudioAttributes.CONTENT_TYPE_MUSIC &&
                attributes.contentType != AudioAttributes.CONTENT_TYPE_MOVIE &&
                attributes.usage != AudioAttributes.USAGE_GAME
        }

    /** Music or a film is playing (by its content type). Claude's voice wouldn't be labelled so. */
    fun musicPlaying(context: Context): Boolean =
        context.getSystemService(AudioManager::class.java).activePlaybackConfigurations.any {
            val type = it.audioAttributes.contentType
            type == AudioAttributes.CONTENT_TYPE_MUSIC || type == AudioAttributes.CONTENT_TYPE_MOVIE
        }

    /** A media player (music, podcast, video, game) is playing; not navigation or other sounds. */
    fun mediaPlaying(context: Context): Boolean =
        context.getSystemService(AudioManager::class.java).activePlaybackConfigurations.any {
            val usage = it.audioAttributes.usage
            usage == AudioAttributes.USAGE_MEDIA || usage == AudioAttributes.USAGE_GAME
        }

    private class Follow(
        val app: Application,
        var reported: WakeStatus,
        val method: WakeMethod?,
        val baseline: List<Int>,
        val pausedMusic: Boolean,
        autoEndMs: Long,
        val afterFailedEnd: Boolean,
        val startedInCar: Boolean,
        /** The recordings taken to be Claude's, to recognise them while a phone call silences them. */
        val claudeRecordings: MutableSet<Int> = mutableSetOf(),
        val endWhenBack: Boolean = false,
        val watchOnly: Boolean = false,
    ) : Runnable {
        private val startedAt = SystemClock.elapsedRealtime()
        private val tracker = ConversationTracker(
            startedAt,
            autoEndMs,
            dormantMs = if (watchOnly) AFTER_END_WATCH_MS else ConversationTracker.DORMANT_MS,
            startsOver = watchOnly,
        )

        /** After a failed end, leave "Claude may still be listening" showing rather than "listening". */
        var heardListening = afterFailedEnd
            private set

        override fun run() {
            if (following !== this) return
            val live = ClaudeAssistant.liveRecordings(app)
            val recording = Microphones.newSince(live, baseline) > 0
            if (recording) claudeRecordings += live - baseline.toSet()
            // During a phone call Android silences Claude's microphone without closing it: the
            // conversation is on hold, not over. (Without a call, a silenced microphone is just closed to us.)
            val onHold = !recording && ClaudeAssistant.anyCall(app) && ClaudeAssistant.allRecordings(app).any { it in claudeRecordings }
            if (endWhenBack && !CarState.connected && live.any { it in claudeRecordings }) {
                ClaudeEnder.end(app, auto = true, leftCar = true)
                if (following === this) stop()
                return
            }
            // Music doesn't keep a conversation going (pause-music-first may be off).
            val playing = voicePlaying(app) || onHold
            if (recording && !heardListening) {
                heardListening = true
                DiagLog.add("Microphone on after ${SystemClock.elapsedRealtime() - startedAt} ms")
                if (tracker.active) setPhase(Phase.AWAKE)
                // Only if nothing newer (another wake, an error) was reported meanwhile.
                if (WakeReporter.status.value === reported) reported = WakeReporter.report(WakeState.LISTENING, method)
            }
            if (!heardListening && reported.state == WakeState.SENT &&
                SystemClock.elapsedRealtime() - startedAt >= LISTENING_EXPECTED_MS && WakeReporter.status.value === reported
            ) {
                reported = WakeReporter.report(WakeState.NOT_LISTENING, method)
            }
            when (tracker.update(SystemClock.elapsedRealtime(), recording, playing)) {
                ConversationTracker.Event.NONE -> Unit
                ConversationTracker.Event.OVER -> {
                    // Probably over; keep watching for a while in case Claude was only thinking quietly.
                    setPhase(Phase.IDLE)
                    // If Claude never listened, leave that message up for the driver.
                    if (reported.state != WakeState.NOT_LISTENING && WakeReporter.reportIfCurrent(reported, WakeState.IDLE)) {
                        reported = WakeReporter.status.value
                    }
                }
                ConversationTracker.Event.RESUMED -> {
                    // Resumed only on a recording: Claude is listening again.
                    setPhase(Phase.AWAKE)
                    // Only over our own "over"; anything else showing is newer.
                    if (WakeReporter.status.value === reported) reported = WakeReporter.report(WakeState.LISTENING, method)
                }
                ConversationTracker.Event.AUTO_END -> if (CarState.connected) {
                    ClaudeEnder.end(app, auto = true)
                    // Normally end() stops following; not if it ignored this as a repeat.
                    if (following === this) stop()
                    return
                }
                // Not in the car (setup tests, or the drive is over): never end Claude under the
                // owner's fingers. Keep following in case the phone connects again.
                ConversationTracker.Event.GONE -> {
                    stop()
                    WakeReporter.reportIfCurrent(reported, WakeState.IDLE)
                    return
                }
            }
            main.postDelayed(this, TICK_MS)
        }
    }
}
