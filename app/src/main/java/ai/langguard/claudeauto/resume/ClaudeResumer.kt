package ai.langguard.claudeauto.resume

import ai.langguard.claudeauto.DiagLog
import ai.langguard.claudeauto.assistant.CarState
import ai.langguard.claudeauto.assistant.ClaudeAssistant
import ai.langguard.claudeauto.assistant.ClaudeSession
import android.app.Application
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Gets a paused Claude going again during a conversation started in the car, with
 * [ResumeHelperService] if the owner turned it on. Claude pauses its voice mode when another app uses
 * the audio, as Android Auto tends to do just as Claude starts, and only a press on its screen resumes
 * it. Never after the driver, auto-end or leaving the car has ended the conversation.
 */
object ClaudeResumer {
    private const val TICK_MS = 400L
    private const val SLOW_TICK_MS = 1_500L

    /** Claude's start is when it gets paused; look closely then, and less often later. */
    private const val START_MS = 30_000L

    /** Later than this, a muted microphone is the driver's own choice. */
    private const val UNMUTE_WITHIN_MS = 20_000L

    private val main = Handler(Looper.getMainLooper())
    private var running: Watch? = null
    private var changed = false

    /** Claude's screen changed (called by the helper, on the main thread). */
    fun screenChanged() {
        changed = true
    }

    /** Claude was handed a new conversation. */
    fun start(context: Context) {
        running?.let(main::removeCallbacks)
        running = Watch(context.applicationContext as Application).also { main.postDelayed(it, TICK_MS) }
    }

    private class Watch(val app: Application) : Runnable {
        private val startedAt = SystemClock.elapsedRealtime()
        private val policy = ResumePolicy(startedAt)
        private var seen = ""
        private var paused = false
        private var heard = false
        private var unmuted = false

        override fun run() {
            if (running !== this) return
            if (!ClaudeSession.mayResume) {
                running = null
                return
            }
            val now = SystemClock.elapsedRealtime()
            val starting = now - startedAt < START_MS
            val helper = ResumeHelperService.instance
            if (helper != null && CarState.connected && (starting || paused || changed)) {
                changed = false
                look(helper, now)
            }
            main.postDelayed(this, if (starting || paused) TICK_MS else SLOW_TICK_MS)
        }

        private fun look(helper: ResumeHelperService, now: Long) {
            val screen = helper.claudeScreen()
            val listening = ClaudeSession.microphoneOn(app)
            if (listening) heard = true
            // A conversation can mention the notice too; Claude isn't paused while it listens.
            val notice = screen.notice?.takeIf { it.certain || !listening }
            paused = notice != null
            // Only these fixed facts, never anything read from the screen.
            val facts = "claude=${!screen.isEmpty} voice=${screen.voiceOpen} paused=$paused " +
                "certain=${notice?.certain} button=${notice?.button != null} muted=${screen.unmute != null}"
            if (facts != seen) DiagLog.add("Claude's screen: $facts")
            seen = facts

            when (policy.next(now, paused, music = musicPlaying(), busy = busy())) {
                ResumePolicy.Action.PRESS -> if (notice != null) {
                    // Every other time touch it instead, in case Claude doesn't react to the press.
                    val button = notice.button?.takeIf { policy.presses % 2 == 1 }
                    val done = if (button != null) helper.press(button) else helper.touch(notice.text)
                    DiagLog.add("Resume ${policy.presses} by ${if (button != null) "press" else "touch"}: $done")
                }
                ResumePolicy.Action.GIVE_UP -> DiagLog.add("Claude keeps getting paused; giving up")
                ResumePolicy.Action.LEAVE_TO_MUSIC -> DiagLog.add("Music was started; leaving Claude paused")
                ResumePolicy.Action.NONE -> if (!paused && !heard && !unmuted && now - startedAt < UNMUTE_WITHIN_MS) {
                    screen.unmute?.let {
                        unmuted = true
                        DiagLog.add("Unmute: ${helper.press(it)}")
                    }
                }
            }
        }

        private val audio get() = app.getSystemService(AudioManager::class.java)

        private fun musicPlaying(): Boolean {
            val playing = audio.activePlaybackConfigurations.map { it.audioAttributes }
            return playing.any {
                it.usage == AudioAttributes.USAGE_MEDIA && it.contentType == AudioAttributes.CONTENT_TYPE_MUSIC
            }
        }

        private fun busy(): Boolean = ClaudeAssistant.phoneCall(app) || audio.mode == AudioManager.MODE_RINGTONE ||
            audio.activePlaybackConfigurations.any {
                it.audioAttributes.usage == AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE
            }
    }
}
