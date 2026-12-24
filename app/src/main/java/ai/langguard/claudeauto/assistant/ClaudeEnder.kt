package ai.langguard.claudeauto.assistant

import ai.langguard.claudeauto.ClaudeAutoApp
import ai.langguard.claudeauto.DiagLog
import ai.langguard.claudeauto.resume.ClaudeResumer
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings as SystemSettings
import android.util.Log
import android.view.KeyEvent

/**
 * Ends a conversation with Claude. Claude's voice mode keeps listening until it's stopped, and in the
 * car nobody can tap its Stop button. Claude Voice only uses what Android offers every app:
 * 1. it closes the assistant session that is showing ([Activity.stopLocalVoiceInteraction], which
 *    Android applies to the current assistant session however it was started, like the home key);
 * 2. it takes audio focus, which tells apps that handle it, as voice apps usually do, to stop;
 * 3. if chosen, it goes to the home screen, so Claude's own screen closes too.
 * Then it checks that Claude's microphone really closed, and tells the driver.
 *
 * Steps 1 and 2 need a Claude Voice screen on top (Android only lets the top app take audio focus),
 * and a background app may only bring one up with "Display over other apps", so [EndActivity] does
 * them. Without that permission, only the audio-focus step is tried, which Android may refuse.
 */
object ClaudeEnder {
    private const val TAG = "ClaudeEnder"

    /** Ignore repeats this close together (pause and stop from the car can both arrive). */
    private const val DEBOUNCE_MS = 2_000L

    /** If the end screen hasn't done its part by then, do what's possible without it. */
    private const val SCREEN_TIMEOUT_MS = EndActivity.FOCUS_WAIT_MS + 1_500L

    /** One retry if Android refused audio focus (the screen may not count as on top quite yet). */
    private const val FOCUS_RETRY_MS = 300L

    /** Hold audio focus this long, so Claude has taken the loss before we give it back. */
    private const val HOLD_FOCUS_MS = 500L

    /** Time for Claude to react before checking its microphone. */
    private const val CONFIRM_DELAY_MS = 1_500L

    /** Time for a player to start after "play", before checking that it did. */
    private const val MUSIC_CHECK_MS = 2_500L
    private const val MUSIC_TRIES = 3

    /** After a longer call, don't surprise anyone with music. */
    private const val MUSIC_CALL_WAIT_MS = 60_000L

    private val main = Handler(Looper.getMainLooper())
    private var lastEnd = Long.MIN_VALUE / 2
    private var nextId = 0
    private var current: Attempt? = null

    private class Attempt(
        val id: Int,
        val auto: Boolean,
        /**
         * Only close the assistant session: no audio focus, no home screen. For voice-like sound with
         * no known conversation, which may be Claude speaking or may be the driver's podcast.
         */
        val quiet: Boolean,
        /**
         * Take audio focus (which also means turning the screen on: a sleeping screen can't have it).
         * Not on the car's first pause or stop: Android Auto also sends those by itself when the driver
         * switches to another media app, which may not be playing yet, and taking audio focus would
         * stop it. If Claude is still listening afterwards, the next pause does take focus.
         */
        val takesFocus: Boolean,
        val goesHome: Boolean,
        /** Recordings from before the conversation; any beyond them is Claude listening. */
        val baseline: List<Int>?,
        /** The recordings when the end began. */
        val recordingsBefore: List<Int>,
        /** Music was playing when Claude was woken. */
        val pausedMusic: Boolean,
        /** Bring that music back after the end, by the user's settings. */
        val resumeMusic: Boolean,
        /** Music was playing when the end began; taking audio focus would stop it for good. */
        val musicPlaying: Boolean,
        /** "End Claude" was chosen: don't rely on what we believe about the conversation. */
        val forced: Boolean,
        val leftCar: Boolean,
        /** The conversation being ended, if it was followed. */
        val trace: ClaudeSession.Trace?,
        /** Claude's microphone was on when the end began. */
        val listening: Boolean,
        val again: Boolean,
        val ending: WakeStatus,
    ) {
        var silenced = false
    }

    /**
     * Ends the conversation. Safe to call from the background (the car entries). [auto]: ended by
     * the auto-end timer rather than by the driver. [fromCarPause]: the car's pause/stop button.
     * [forced]: "End Claude" was chosen, so take any recording for Claude's, even if we lost track of
     * the conversation. [leftCar]: the phone left the car, so don't start music again.
     * [again]: the second and last try at that. Returns false if this was ignored as a repeat.
     */
    fun end(
        context: Context,
        auto: Boolean = false,
        fromCarPause: Boolean = false,
        forced: Boolean = false,
        leftCar: Boolean = false,
        again: Boolean = false,
    ): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (now - lastEnd < DEBOUNCE_MS) return false
        // An end still under way: this press is part of it, and its result is coming.
        if (current != null) return false
        lastEnd = now
        // A paused Claude must stay paused from here on.
        ClaudeResumer.stop()
        DiagLog.add("End: auto=$auto fromCarPause=$fromCarPause forced=$forced leftCar=$leftCar phase=${ClaudeSession.phase.value}")
        // A wake still on its way would otherwise start Claude right after this.
        ClaudeAssistant.cancelPendingWakes()

        val app = context.applicationContext
        val settings = ClaudeAutoApp.from(app).settings
        if (ClaudeSession.phase.value == ClaudeSession.Phase.IDLE && WakeReporter.status.value.state == WakeState.WAKING) {
            // Stopped while the wake was still on its way: Claude wasn't handed anything, so calling
            // the wake off is the whole end. (Ending properly would take any live recording, perhaps
            // another app's, for Claude.) Bring back music the wake paused, by the same rule.
            WakeReporter.report(WakeState.CANCELLED)
            val pausedForWake = ClaudeAssistant.takePausedMusic()
            if (!leftCar && pausedForWake && settings.bringsMusicBack) bringMusicBack(app, inCar = ClaudeAssistant.wokenInCar)
            return true
        }
        val trace = ClaudeSession.trace
        val live = if (forced) ClaudeAssistant.countedRecordings(app) else ClaudeAssistant.liveRecordings(app)
        // Waking Claude again after losing track of it puts its microphone in the baseline.
        val baseline = if (forced) null else ClaudeSession.baseline
        // Not following a conversation (Claude was started some other way, or following ended):
        // any live recording is taken to be Claude's.
        val listening = if (baseline != null) Microphones.newSince(live, baseline) > 0 else live.isNotEmpty()
        val conversation = listening || ClaudeSession.active.value ||
            (forced && ClaudeAssistant.allRecordings(app).isNotEmpty())
        val voice = ClaudeSession.voicePlaying(app)
        val musicPlaying = ClaudeSession.musicPlaying(app)
        // A pause after an end that didn't stop Claude is deliberate: this time take audio focus.
        val retry = ClaudeSession.afterFailedEnd
        // Music paused for this conversation, or for a wake this end has just cancelled.
        val pausedForWake = ClaudeAssistant.takePausedMusic()
        val pausedMusic = ClaudeSession.pausedMusic || pausedForWake
        // Claude Voice paused the music, or (with that option off) Claude took the audio and would
        // have handed it back; taking audio focus for good stops that, so resume it either way.
        val resumeMusic = !leftCar && pausedMusic && settings.bringsMusicBack
        ClaudeSession.stop()
        // Already ended before the phone left the car: the owner may well open Claude on the phone now,
        // and what is playing is a podcast rather than Claude. Leave it all alone.
        if (leftCar && trace?.closed == true && !conversation) return true

        val attempt = when {
            conversation -> Attempt(
                id = ++nextId,
                auto = auto,
                quiet = false,
                // Auto-end with the driver's music playing: that app has taken audio focus from
                // Claude already, and taking it again would only stop the music.
                // The last try does, if that wasn't enough.
                takesFocus = (!fromCarPause || retry) &&
                    !(auto && musicPlaying && !again && (trace?.autoEndFailures ?: 0) == 0),
                goesHome = settings.homeOnEnd,
                baseline = baseline,
                recordingsBefore = live,
                pausedMusic = pausedMusic,
                resumeMusic = resumeMusic,
                musicPlaying = musicPlaying,
                forced = forced,
                leftCar = leftCar,
                trace = trace,
                listening = listening,
                again = again,
                ending = WakeReporter.report(WakeState.ENDING),
            )
            // Something voice-like is playing but no conversation is known (or one seemed over):
            // perhaps Claude speaking with its microphone off, perhaps the driver's podcast or
            // navigation. Only close the assistant session, quietly, and check what happens.
            voice -> Attempt(
                id = ++nextId,
                auto = auto,
                quiet = true,
                takesFocus = false,
                goesHome = false,
                baseline = baseline ?: live,
                recordingsBefore = live,
                pausedMusic = pausedMusic,
                resumeMusic = false,
                musicPlaying = musicPlaying,
                forced = forced,
                leftCar = leftCar,
                trace = trace,
                listening = listening,
                again = again,
                ending = WakeReporter.report(WakeState.ENDING),
            )
            else -> {
                WakeReporter.report(WakeState.NOT_RUNNING)
                // A wake this end cancelled may have paused the music.
                if (resumeMusic) bringMusicBack(app, inCar = trace?.startedInCar ?: ClaudeAssistant.wokenInCar)
                // Claude may only be starting up or thinking.
                if (trace != null) {
                    ClaudeSession.watchAfterEnd(
                        app, WakeReporter.status.value, trace, endAgain = leftCar && !again, closed = trace.closed,
                    )
                }
                return true
            }
        }
        DiagLog.add("Ending: mics=${live.size} heard=$listening focus=${attempt.takesFocus} quiet=${attempt.quiet}")
        current = attempt
        if (SystemSettings.canDrawOverlays(app) && startEndScreen(app, attempt.id)) {
            main.postDelayed({ silence(app, null, attempt) }, SCREEN_TIMEOUT_MS)
        } else {
            silence(app, null, attempt)
        }
        return true
    }

    /** A new wake handed Claude a conversation: an end still under way must not touch it. Returns what that end was ending. */
    fun cancel(): ClaudeSession.Trace? {
        val interrupted = current?.trace
        current = null
        return interrupted
    }

    val isEnding: Boolean get() = current != null

    fun endedWithin(ms: Long): Boolean = SystemClock.elapsedRealtime() - lastEnd < ms

    /** Whether the end screen started for [id] should still do its part. */
    fun isCurrent(id: Int): Boolean = current?.id == id

    /** Whether the end screen for [id] must turn the screen on (only to take audio focus). */
    fun needsAwakeScreen(id: Int): Boolean = current?.takeIf { it.id == id }?.takesFocus == true

    private fun startEndScreen(context: Context, id: Int): Boolean {
        val intent = Intent(context, EndActivity::class.java)
            .putExtra(EndActivity.EXTRA_ATTEMPT, id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        return try {
            context.startActivity(intent, ClaudeAssistant.phoneDisplay())
            true
        } catch (e: RuntimeException) {
            Log.w(TAG, "Couldn't start the end screen", e)
            DiagLog.add("End screen refused: $e")
            false
        }
    }

    /** Steps 2 and 3, by [EndActivity] while it is the top app. Step 1 is the end screen's own. */
    fun silence(screen: Activity, id: Int) {
        val attempt = current?.takeIf { it.id == id } ?: return
        silence(screen, screen, attempt)
    }

    /** Steps 2 and 3, once per attempt; without [screen] as the fallback when the end screen didn't run. */
    private fun silence(context: Context, screen: Activity?, attempt: Attempt) {
        if (current !== attempt || attempt.silenced) return
        attempt.silenced = true
        if (screen == null) DiagLog.add("End screen didn't run; ending without it")
        val app = context.applicationContext
        if (attempt.takesFocus) takeAudioFocus(app, attempt, retry = screen != null)
        if (attempt.goesHome) goHome(screen ?: app, fromScreen = screen != null)
        main.postDelayed({ confirm(app, attempt) }, CONFIRM_DELAY_MS)
    }

    /**
     * Permanent focus: Claude gets AUDIOFOCUS_LOSS and is removed from Android's focus stack, so it
     * doesn't get focus back when we let go (transient focus would hand it straight back). Speech
     * content skips the fade-out delay, so the loss arrives at once. Everything after the first
     * request stops if a new wake replaces this attempt meanwhile.
     */
    private fun takeAudioFocus(context: Context, attempt: Attempt, retry: Boolean) {
        val audio = context.getSystemService(AudioManager::class.java)
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .build()

        fun take(retriesLeft: Int) {
            if (current !== attempt) return
            val granted = try {
                audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            } catch (e: RuntimeException) {
                Log.w(TAG, "Audio focus request failed", e)
                DiagLog.add("Audio focus failed: $e")
                false
            }
            if (!granted && retriesLeft > 0) {
                main.postDelayed({ take(retriesLeft - 1) }, FOCUS_RETRY_MS)
                return
            }
            DiagLog.add("Audio focus granted: $granted")
            if (!granted) Log.i(TAG, "Android didn't give Claude Voice audio focus")
            main.postDelayed({
                if (granted) audio.abandonAudioFocusRequest(request)
                // Our focus stopped the music for good: bring back what the settings say, and any
                // music that was playing just now.
                if (current === attempt && (attempt.resumeMusic || attempt.musicPlaying)) {
                    bringMusicBack(context, inCar = attempt.trace?.startedInCar == true)
                }
            }, HOLD_FOCUS_MS)
        }
        take(retriesLeft = if (retry) 1 else 0)
    }

    private fun goHome(context: Context, fromScreen: Boolean) {
        // A background app may only do this with "Display over other apps".
        if (!fromScreen && !SystemSettings.canDrawOverlays(context)) return
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            if (fromScreen) context.startActivity(home) else context.startActivity(home, ClaudeAssistant.phoneDisplay())
        } catch (e: RuntimeException) {
            Log.w(TAG, "Couldn't go to the home screen", e)
        }
    }

    private fun confirm(context: Context, attempt: Attempt) {
        if (current !== attempt) return
        current = null
        // The microphone tells whether Claude is still listening; anything playing may be the
        // driver's music rather than Claude.
        val live = if (attempt.forced) ClaudeAssistant.countedRecordings(context) else ClaudeAssistant.liveRecordings(context)
        // Silenced by a phone call, but not closed: Claude would listen again after the call.
        val claudeRecordings = attempt.trace?.claudeRecordings.orEmpty()
        val onHold = ClaudeAssistant.countedRecordings(context).any { it in claudeRecordings && it !in live }
        val stillListening = onHold || if (attempt.baseline != null) {
            Microphones.newSince(live, attempt.baseline) > 0
        } else {
            // None of the recordings from before the end has stopped.
            attempt.recordingsBefore.isNotEmpty() && Microphones.newSince(attempt.recordingsBefore, live) == 0
        }
        DiagLog.add("After end: mics=${live.size} onHold=$onHold stillListening=$stillListening")
        val canClose = SystemSettings.canDrawOverlays(context)
        val state = when {
            stillListening && !canClose -> WakeState.END_NEEDS_PERMISSION
            stillListening -> WakeState.END_FAILED
            // Without the end screen a quiet attempt did nothing at all, and nothing is listening.
            attempt.quiet && !canClose -> WakeState.NOT_RUNNING
            // Only the session was closed: say it stopped only if the voice-like sound stopped too.
            attempt.quiet && ClaudeSession.voicePlaying(context) -> WakeState.END_ASKED
            attempt.auto -> WakeState.AUTO_ENDED
            else -> WakeState.ENDED
        }
        // If another wake is already on its way, its status stays; what is known is still kept for it.
        WakeReporter.reportIfCurrent(attempt.ending, state)
        if (stillListening) {
            // Keep following, so another try in the car can go further. The music stays owed: the
            // next try takes audio focus again, which would stop it again.
            ClaudeSession.followAfterFailedEnd(
                context,
                WakeReporter.status.value,
                baseline = attempt.baseline ?: emptyList(),
                ended = attempt.trace,
                pausedMusic = attempt.pausedMusic && !attempt.leftCar,
                failedAuto = attempt.auto && !attempt.leftCar,
                endAgain = attempt.leftCar && !attempt.again,
            )
            return
        }
        // The microphone may only be off because Claude is starting up, thinking or speaking, so watch a
        // little longer. Not if it was on until the phone left the car: whatever records next is then
        // most likely the owner's own doing.
        if (!attempt.listening || !attempt.leftCar) attempt.trace?.let {
            ClaudeSession.watchAfterEnd(
                context, WakeReporter.status.value, it, endAgain = attempt.leftCar && !attempt.again,
                closed = attempt.listening || it.closed, auto = attempt.auto && !attempt.leftCar,
            )
        }
        if (!attempt.takesFocus && attempt.resumeMusic) {
            // Ended without taking audio focus (the car's pause): the music Claude Voice paused when
            // it woke Claude is still paused.
            bringMusicBack(context, inCar = attempt.trace?.startedInCar == true)
        }
    }

    /**
     * Sends "play" if nothing is playing, and looks again a moment later: a player may miss the first
     * one, or a last sound of Claude's may have passed for music. [inCar]: the conversation was in the
     * car, so not if the phone has left it since: the music would come out of the phone.
     */
    fun bringMusicBack(context: Context, inCar: Boolean) {
        val app = context.applicationContext
        val wakes = ClaudeAssistant.wakes
        val giveUpAt = SystemClock.elapsedRealtime() + MUSIC_CALL_WAIT_MS
        var seenPlaying = false
        fun play(triesLeft: Int) {
            if (inCar && !CarState.connected) return
            // Claude was woken again: leave the audio alone.
            if (wakes != ClaudeAssistant.wakes || ClaudeSession.active.value) return
            // A call, or what is left of Claude's voice mode, which may look like one: wait for it.
            if (ClaudeAssistant.anyCall(app)) {
                if (SystemClock.elapsedRealtime() < giveUpAt) main.postDelayed({ play(triesLeft) }, MUSIC_CHECK_MS)
                else DiagLog.add("Not bringing music back: a call goes on")
                return
            }
            val playing = ClaudeSession.mediaPlaying(app)
            DiagLog.add("Bringing music back: playing=$playing, tries left=$triesLeft")
            // Playing at two checks, or since our "play": a pause from here on is the driver's.
            if (triesLeft == 0 || (playing && (seenPlaying || triesLeft < MUSIC_TRIES))) return
            seenPlaying = playing
            if (!playing) sendMediaKey(app, KeyEvent.KEYCODE_MEDIA_PLAY)
            main.postDelayed({ play(triesLeft - 1) }, MUSIC_CHECK_MS)
        }
        play(triesLeft = MUSIC_TRIES)
    }

    fun sendMediaKey(context: Context, keyCode: Int) {
        val audio = context.getSystemService(AudioManager::class.java)
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }
}
