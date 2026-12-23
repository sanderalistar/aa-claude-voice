package ai.langguard.claudeauto.resume

import ai.langguard.claudeauto.DiagLog
import ai.langguard.claudeauto.assistant.CarState
import ai.langguard.claudeauto.assistant.ClaudeAssistant
import ai.langguard.claudeauto.assistant.ClaudeSession
import android.app.Application
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Gets a paused Claude going again in the car, with [ResumeHelperService] if the owner turned it on.
 * Claude pauses its voice mode when another app uses the audio, as Android Auto seems to do just as
 * Claude starts, and only a press on its screen resumes it. Never after the driver, auto-end or
 * leaving the car has ended the conversation, until Claude's voice mode is opened anew.
 *
 * Everything here runs on the main thread.
 */
object ClaudeResumer {
    private const val TICK_MS = 400L
    private const val SLOW_TICK_MS = 1_500L

    /** Claude's start is when it gets paused; look closely then, and less often later. */
    private const val START_MS = 30_000L

    /** Claude opened with the power button, and its voice mode has been gone for this long. */
    private const val GONE_MS = 10_000L

    private const val REOPENED_MS = 3_000L

    /** After a press, recordings that start are Claude's own, even if it is paused again at once. */
    private const val AFTER_PRESS_MS = 5_000L

    /** Music that started this close to a pause is what caused it. */
    private const val MUSIC_STARTED_MS = 2_500L

    private val main = Handler(Looper.getMainLooper())
    private var running: Watch? = null

    /** The conversation was ended; a voice mode that is still open must stay as it is. */
    private var ended = false
    private var endedAt = 0L
    private var windowsAtEnd = emptySet<Int>()

    /** Claude was handed a new conversation from the car's screen. */
    fun start(context: Context) {
        ended = false
        run(Watch(context.applicationContext as Application, handedOff = true))
    }

    /** The conversation is being ended, or the driver chose something else in the car. */
    fun stop() {
        ended = true
        endedAt = SystemClock.elapsedRealtime()
        windowsAtEnd = ResumeHelperService.instance?.knownWindows().orEmpty()
        running?.close()
        running = null
    }

    /**
     * Claude's screen changed (called by the helper). In the car, Claude opened with the phone's power
     * button gets paused just the same, so watch that too.
     */
    fun screenChanged(context: Context, window: Int) {
        // Claude opened in a new window, a while after the end: that is a new conversation.
        if (ended && window !in windowsAtEnd && SystemClock.elapsedRealtime() - endedAt > REOPENED_MS) ended = false
        if (running != null || !CarState.connected || ClaudeSession.isFollowing) return
        run(Watch(context.applicationContext as Application, handedOff = false))
    }

    /** A conversation isn't followed any longer; Claude may have been opened by hand since. */
    fun followingOver(context: Context) {
        // The watch of the hand-off may still be there until its next tick; this one takes over.
        if (running?.handedOff != false && CarState.connected && ResumeHelperService.instance != null) {
            run(Watch(context.applicationContext as Application, handedOff = false))
        }
    }

    private fun run(watch: Watch) {
        running?.close()
        running = watch
        watch.open()
    }

    private class Watch(val app: Application, val handedOff: Boolean) : Runnable {
        private val audio = app.getSystemService(AudioManager::class.java)
        private val startedAt = SystemClock.elapsedRealtime()
        private val policy = ResumePolicy()
        private var paused = false
        private var voiceSeenAt = startedAt
        private var voiceGoneSince: Long? = null
        private var pressedAt = Long.MIN_VALUE / 2
        private var logged = ""
        private var loggedSounds = ""

        /** Media sounds that belong to Claude: its voice mode may keep one open that looks like music. */
        private var ownSounds = 0
        private var sounds = 0
        private var musicStartedAt = Long.MIN_VALUE / 2

        /** Recordings seen while Claude listened. Any other one is another app's, such as a call. */
        private val ownRecordings = mutableSetOf<Int>()
        private val recordingsBefore = ClaudeAssistant.liveRecordings(app).toSet().takeIf { !handedOff }.orEmpty()

        private val playback = object : AudioManager.AudioPlaybackCallback() {
            override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) = playing(configs)
        }

        fun open() {
            sounds = mediaSounds(audio.activePlaybackConfigurations)
            audio.registerAudioPlaybackCallback(playback, main)
            main.postDelayed(this, TICK_MS)
        }

        fun close() {
            main.removeCallbacks(this)
            audio.unregisterAudioPlaybackCallback(playback)
            ResumeHelperService.instance?.keepScreenOn(false)
        }

        private fun playing(configs: List<AudioPlaybackConfiguration>) {
            val now = mediaSounds(configs)
            // Without a call sound, one media sound may well be Claude's own voice.
            val certainlyOther = now > 1 || configs.any { it.audioAttributes.usage == AudioAttributes.USAGE_VOICE_COMMUNICATION }
            if (now > sounds && certainlyOther) musicStartedAt = SystemClock.elapsedRealtime()
            sounds = now
            val all = "${configs.map { "${it.audioAttributes.usage}/${it.audioAttributes.contentType}" }} mode=${audio.mode}"
            if (all != loggedSounds) DiagLog.add("Sounds: $all")
            loggedSounds = all
        }

        override fun run() {
            if (running !== this) return
            val now = SystemClock.elapsedRealtime()
            val over = if (handedOff) !ClaudeSession.mayResume
            else ClaudeSession.isFollowing || !CarState.connected || now - voiceSeenAt > GONE_MS
            if (over) {
                close()
                running = null
                return
            }
            val helper = ResumeHelperService.instance
            // A look that can't see Claude says nothing about whether it is paused, so always look again.
            if (helper != null && CarState.connected) look(helper, now) else helper?.keepScreenOn(false)
            main.postDelayed(this, if (now - startedAt < START_MS || paused) TICK_MS else SLOW_TICK_MS)
        }

        private fun look(helper: ResumeHelperService, now: Long) {
            val screen = helper.claudeScreen()
            val live = ClaudeAssistant.liveRecordings(app)
            val listening = if (handedOff) ClaudeSession.microphoneOn(app)
            else live.any { it !in recordingsBefore } || (live.isNotEmpty() && screen.voiceOpen && screen.notice == null)
            val notice = screen.notice?.takeIf {
                it.certain || (it.complete && screen.voiceOpen) ||
                    (!listening && now - startedAt < START_MS && (handedOff || screen.voiceOpen))
            }
            if (now - pressedAt < AFTER_PRESS_MS) ownRecordings += live
            val busy = busy(live)
            log(screen, notice, listening, busy)
            if (screen.voiceOpen || notice != null) {
                voiceSeenAt = now
                voiceGoneSince = null
            } else if (!screen.isEmpty && screen.complete) {
                // Voice mode is really gone, so if it opens again that is a new conversation.
                val since = voiceGoneSince ?: now.also { voiceGoneSince = now }
                if (now - since >= REOPENED_MS) ended = false
            }
            helper.keepScreenOn(!ended && (handedOff || screen.voiceOpen))
            if (screen.isEmpty || ended) return

            paused = notice != null
            if (!paused && listening) {
                // With silenced ones: another app's that waits in the background isn't a call either.
                ownRecordings += ClaudeAssistant.allRecordings(app)
                ownSounds = if (sounds == 0) 0 else 1
            }
            when (policy.next(now, paused, listening, music = music(now), busy = busy)) {
                ResumePolicy.Action.PRESS -> if (notice != null) resume(helper, notice)
                ResumePolicy.Action.GIVE_UP -> DiagLog.add("Claude keeps getting paused; giving up")
                ResumePolicy.Action.LEAVE_TO_MUSIC -> DiagLog.add("Music was started; leaving Claude paused")
                ResumePolicy.Action.NONE -> Unit
            }
        }

        private fun resume(helper: ResumeHelperService, notice: ClaudeScreen.Notice) {
            // Claude also gets paused as the phone leaves the car, and that news can be late.
            if (!CarState.askNow(app)) {
                DiagLog.add("Not resuming: the phone isn't connected to the car")
                return
            }
            // Every other time touch it instead, in case Claude doesn't react to the press.
            pressedAt = SystemClock.elapsedRealtime()
            val button = notice.button?.takeIf { policy.presses % 2 == 1 }
            val done = if (button != null) helper.press(button) else helper.touch(notice.text)
            DiagLog.add("Resume ${policy.presses} by ${if (button != null) "press" else "touch"}: $done")
        }

        /** Only these fixed facts, never any text from the screen. */
        private fun log(screen: ClaudeScreen, notice: ClaudeScreen.Notice?, listening: Boolean, busy: Boolean) {
            val facts = "claude=${!screen.isEmpty} voice=${screen.voiceOpen} notice=${screen.notice != null} " +
                "accepted=${notice != null} certain=${screen.notice?.certain} button=${screen.notice?.button != null} " +
                "mic=$listening busy=$busy ended=$ended"
            if (facts != logged) DiagLog.add("Claude's screen: $facts")
            logged = facts
        }

        private fun music(now: Long) = sounds > ownSounds || now - musicStartedAt < MUSIC_STARTED_MS

        /** Any player except speech and chimes; Claude's own sound is allowed for in [music]. */
        private fun mediaSounds(configs: List<AudioPlaybackConfiguration>) = configs.count {
            it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA &&
                it.audioAttributes.contentType != AudioAttributes.CONTENT_TYPE_SONIFICATION
        }

        private fun busy(live: List<Int>): Boolean {
            if (ClaudeAssistant.phoneCall(app) || audio.mode == AudioManager.MODE_RINGTONE) return true
            val direction = audio.activePlaybackConfigurations.any {
                it.audioAttributes.usage == AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE
            }
            if (direction) return true
            // An internet call: the call mode, and a microphone that isn't Claude's. As Claude starts, its
            // own recordings aren't known yet, and its voice mode may look like an internet call itself.
            return ownRecordings.isNotEmpty() && ClaudeAssistant.anyCall(app) && live.any { it !in ownRecordings }
        }
    }
}
