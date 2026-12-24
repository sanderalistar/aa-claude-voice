package ai.langguard.claudeauto.assistant

import ai.langguard.claudeauto.ClaudeAutoApp
import ai.langguard.claudeauto.DiagLog
import ai.langguard.claudeauto.resume.ClaudeResumer
import ai.langguard.claudeauto.resume.ResumeHelperService
import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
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
    class Trace(
        val baseline: List<Int>,
        val claudeRecordings: Set<Int>,
        val startedInCar: Boolean,
        /** Auto-ends that didn't stop Claude: after a few, stop trying rather than repeat forever. */
        val autoEndFailures: Int,
        /** It was ended, its microphone was seen to close, and it hasn't come on again since. */
        val closed: Boolean,
    )

    private const val MAX_AUTO_END_FAILURES = 2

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

    val trace: Trace? get() = following?.let { Trace(it.baseline, it.claudeRecordings.toSet(), it.startedInCar, it.autoEndFailures, it.closed) }

    val isFollowing: Boolean get() = following != null

    /** The conversation was started in the car, and nobody has tried to end it: a paused Claude may be resumed. */
    val mayResume: Boolean
        get() = following?.let { it.startedInCar && !it.watchOnly && !it.afterFailedEnd && !it.endAgain } == true

    /** Claude's microphone is on right now, as far as can be told. */
    fun microphoneOn(context: Context): Boolean =
        following?.let { Microphones.newSince(ClaudeAssistant.liveRecordings(context), it.baseline) > 0 } == true

    /** Claude never seemed to listen in the followed conversation (which hasn't been ended either). */
    val neverHeard: Boolean get() = _active.value && following?.heardListening == false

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
                autoEndMs = autoEndMs(context),
                afterFailedEnd = false,
                startedInCar = ClaudeAssistant.wokenInCar || previous?.startedInCar == true,
            ),
            // Talking again while Claude is awake: it still is.
            if (_phase.value == Phase.AWAKE) Phase.AWAKE else Phase.STARTING,
        )
        if (following?.startedInCar == true) ClaudeResumer.start(context)
    }

    /**
     * Keeps following after an end that didn't stop Claude, so pause in the car can try again.
     * [failedAuto]: it was auto-end that failed. [endAgain]: see [Follow.endAgain].
     */
    fun followAfterFailedEnd(
        context: Context,
        reported: WakeStatus,
        baseline: List<Int>,
        ended: Trace?,
        pausedMusic: Boolean,
        failedAuto: Boolean,
        endAgain: Boolean,
    ) {
        val failures = (ended?.autoEndFailures ?: 0) + if (failedAuto) 1 else 0
        start(
            Follow(
                app = context.applicationContext as Application,
                reported = reported,
                method = null,
                baseline = baseline,
                pausedMusic = pausedMusic,
                autoEndMs = if (failures < MAX_AUTO_END_FAILURES) autoEndMs(context) else 0,
                afterFailedEnd = true,
                startedInCar = ended?.startedInCar ?: CarState.connected,
                claudeRecordings = ended?.claudeRecordings.orEmpty().toMutableSet(),
                endAgain = endAgain,
                autoEndFailures = failures,
            ),
            // Its microphone is still on.
            Phase.AWAKE,
        )
    }

    /** Watches for a moment after an end that seemed to work: the car offers play meanwhile. */
    fun watchAfterEnd(context: Context, reported: WakeStatus, ended: Trace, endAgain: Boolean, closed: Boolean, auto: Boolean = false) {
        // Counts as a failure only if Claude listens again without having been woken.
        val failures = ended.autoEndFailures + if (auto) 1 else 0
        start(
            Follow(
                app = context.applicationContext as Application,
                reported = reported,
                method = null,
                baseline = ended.baseline,
                pausedMusic = false,
                autoEndMs = if (failures < MAX_AUTO_END_FAILURES) autoEndMs(context) else 0,
                autoEndFailures = failures,
                afterFailedEnd = false,
                startedInCar = ended.startedInCar,
                endAgain = endAgain,
                closed = closed,
                watchOnly = true,
            ),
            Phase.IDLE,
        )
    }

    private fun autoEndMs(context: Context) = ClaudeAutoApp.from(context).settings.autoEndSeconds * 1_000L

    private fun start(follow: Follow, phase: Phase) {
        following?.let(main::removeCallbacks)
        following = follow
        if (follow.startedInCar) KeepAliveService.start(follow.app)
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

    /**
     * Music or a film is playing (by its content type). Claude's voice mode may itself keep a sound open
     * that is labelled so; that one doesn't count.
     */
    fun musicPlaying(context: Context): Boolean = musicSounds(context) > (following?.ownMusic ?: 0)

    private fun musicSounds(context: Context): Int =
        context.getSystemService(AudioManager::class.java).activePlaybackConfigurations.count {
            val type = it.audioAttributes.contentType
            type == AudioAttributes.CONTENT_TYPE_MUSIC || type == AudioAttributes.CONTENT_TYPE_MOVIE
        }

    /** A media player (music, podcast, video, game) is playing; not Claude, navigation or other sounds. */
    fun mediaPlaying(context: Context): Boolean = mediaSounds(context) > (following?.ownMedia ?: 0)

    private fun mediaSounds(context: Context): Int =
        context.getSystemService(AudioManager::class.java).activePlaybackConfigurations.count {
            val usage = it.audioAttributes.usage
            usage == AudioAttributes.USAGE_MEDIA || usage == AudioAttributes.USAGE_GAME
        }

    private class Follow(
        val app: Application,
        var reported: WakeStatus,
        val method: WakeMethod?,
        val baseline: List<Int>,
        pausedMusic: Boolean,
        autoEndMs: Long,
        val afterFailedEnd: Boolean,
        val startedInCar: Boolean,
        /** The recordings taken to be Claude's, to recognise them while a phone call silences them. */
        val claudeRecordings: MutableSet<Int> = mutableSetOf(),
        /** The phone left the car and Claude may not have stopped: end it once more if it listens. */
        var endAgain: Boolean = false,
        val autoEndFailures: Int = 0,
        /** See [Trace.closed]. */
        var closed: Boolean = false,
        val watchOnly: Boolean = false,
    ) : Runnable {
        private val music = OwedMusic(pausedMusic)
        val pausedMusic: Boolean get() = music.owed

        private val startedAt = SystemClock.elapsedRealtime()
        private val tracker = ConversationTracker(
            startedAt,
            autoEndMs,
            dormantMs = if (watchOnly) AFTER_END_WATCH_MS else ConversationTracker.DORMANT_MS,
            startsOver = watchOnly,
            startsHeard = afterFailedEnd,
        )

        /** After a failed end, leave "Claude may still be listening" showing rather than "listening". */
        var heardListening = afterFailedEnd
            private set

        /**
         * Sounds that were there all the while Claude listened. The music was paused before Claude
         * started, so they are Claude's own: at most one.
         */
        var ownMusic = 0
            private set
        var ownMedia = 0
            private set
        private var ownSoundsKnown = false

        private fun learnOwnSounds() {
            val music = musicSounds(app).coerceAtMost(1)
            val media = mediaSounds(app).coerceAtMost(1)
            ownMusic = if (ownSoundsKnown) minOf(ownMusic, music) else music
            ownMedia = if (ownSoundsKnown) minOf(ownMedia, media) else media
            ownSoundsKnown = true
        }

        private var loggedActivity = ""

        /** Only changes, so the log shows what Claude and the phone did without filling up. */
        private fun logActivity(recording: Boolean, onHold: Boolean, phoneCall: Boolean) {
            val sounds = app.getSystemService(AudioManager::class.java).activePlaybackConfigurations
                .map { "${it.audioAttributes.usage}/${it.audioAttributes.contentType}" }.distinct().sorted()
            val activity = "mic=$recording onHold=$onHold call=$phoneCall playing=$sounds " +
                "screenOn=${app.getSystemService(PowerManager::class.java).isInteractive} " +
                "locked=${app.getSystemService(KeyguardManager::class.java).isKeyguardLocked}"
            if (activity != loggedActivity) DiagLog.add("Now: $activity")
            loggedActivity = activity
        }

        override fun run() {
            if (following !== this) return
            step()
            // Ending (or anything else in this step) may have replaced or stopped this.
            if (following === this) main.postDelayed(this, TICK_MS)
        }

        private fun step() {
            val live = ClaudeAssistant.liveRecordings(app)
            val recording = Microphones.newSince(live, baseline) > 0
            if (recording) {
                claudeRecordings += live - baseline.toSet()
                learnOwnSounds()
            }
            // During a phone call Android silences Claude's microphone without closing it: the
            // conversation is on hold, not over. (Without a call, a silenced microphone is just closed to us.)
            val onHold = !recording && ClaudeAssistant.anyCall(app) && ClaudeAssistant.allRecordings(app).any { it in claudeRecordings }
            val phoneCall = ClaudeAssistant.phoneCall(app)
            logActivity(recording, onHold, phoneCall)
            // Back in the car: the usual rules for leaving it apply again.
            if (CarState.connected) endAgain = false
            if (endAgain && recording && !phoneCall && !CarState.connected &&
                ClaudeEnder.end(app, auto = true, leftCar = true, again = true)
            ) return
            // Music doesn't keep a conversation going (pause-music-first may be off).
            val playing = voicePlaying(app)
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
                // Over a PIN lock Claude may be unable to start; trying again wouldn't help.
                val locked = app.getSystemService(KeyguardManager::class.java).isDeviceLocked
                reported = WakeReporter.report(if (locked) WakeState.NEEDS_UNLOCK else WakeState.NOT_LISTENING, method)
            }
            when (tracker.update(SystemClock.elapsedRealtime(), recording, playing, paused = phoneCall || onHold)) {
                ConversationTracker.Event.NONE -> Unit
                ConversationTracker.Event.OVER -> {
                    // If music comes on from here, it isn't Claude's own sound.
                    ownMusic = 0
                    ownMedia = 0
                    // Probably over; keep watching for a while in case Claude was only thinking quietly.
                    setPhase(Phase.IDLE)
                    // If Claude never listened, leave that message up for the driver.
                    if (!reported.state.isProblem && WakeReporter.reportIfCurrent(reported, WakeState.IDLE)) {
                        reported = WakeReporter.status.value
                    }
                }
                ConversationTracker.Event.RESUMED -> {
                    // Resumed only on a recording: Claude is listening again.
                    closed = false
                    music.conversationGoesOn()
                    setPhase(Phase.AWAKE)
                    // Only over our own "over"; anything else showing is newer.
                    if (WakeReporter.status.value === reported) reported = WakeReporter.report(WakeState.LISTENING, method)
                }
                // If the end is ignored as a repeat, the next tick asks again.
                ConversationTracker.Event.AUTO_END -> if (CarState.connected && ClaudeEnder.end(app, auto = true)) return
                // Not in the car (setup tests, or the drive is over): never end Claude under the
                // owner's fingers. Keep following in case the phone connects again.
                ConversationTracker.Event.GONE -> {
                    stop()
                    WakeReporter.reportIfCurrent(reported, WakeState.IDLE)
                    ClaudeResumer.followingOver(app)
                }
            }
            if (!tracker.active) bringMusicBack(phoneCall || onHold)
        }

        /** Closed on the phone, or never started listening: no end by Claude Voice brings the music back. */
        private fun bringMusicBack(call: Boolean) {
            if (!music.owed || !ClaudeAutoApp.from(app).settings.bringsMusicBack) return
            val blocked = call || ClaudeAssistant.anyCall(app) || (startedInCar && !CarState.connected) ||
                // Only paused, not closed: the helper, or the driver, may still resume it.
                ResumeHelperService.instance?.claudeScreen()?.voiceOpen == true
            if (music.bringBack(blocked, mediaPlaying(app))) {
                DiagLog.add("Claude is gone; bringing the music back (heard=$heardListening)")
                ClaudeEnder.bringMusicBack(app, inCar = startedInCar)
            }
        }
    }
}
