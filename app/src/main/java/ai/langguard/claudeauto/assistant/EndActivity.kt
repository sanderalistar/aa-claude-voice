package ai.langguard.claudeauto.assistant

import ai.langguard.claudeauto.DiagLog
import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log

/**
 * Invisible screen that ends a conversation with Claude, started (from the background) by
 * [ClaudeEnder]. It closes the assistant session that is showing, then, as the top app, which is
 * what Android requires for audio focus, takes audio focus and goes home if chosen.
 *
 * It shows over the lock screen. When it is to take audio focus it also turns the screen on,
 * because Android doesn't count a screen as on top while the display is asleep. That takes a moment,
 * so it waits for window focus, which only comes once it is on top of an awake display, or a time
 * limit.
 */
class EndActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private var attempt = 0
    private var done = false

    private val giveUpWaiting = Runnable { act() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        attempt = intent.getIntExtra(EXTRA_ATTEMPT, 0)
        // Recreated by the system, or too late: a newer wake may have handed Claude a new conversation.
        if (savedInstanceState != null || !ClaudeEnder.isCurrent(attempt)) {
            done = true
            finish()
            return
        }
        // Only to take audio focus, which a sleeping screen can't have; otherwise leave the phone dark.
        setTurnScreenOn(ClaudeEnder.needsAwakeScreen(attempt))
        // Android closes the current assistant session for this call, whichever app started it.
        try {
            stopLocalVoiceInteraction()
        } catch (e: RuntimeException) {
            Log.w(TAG, "Couldn't close the assistant session", e)
            DiagLog.add("Closing the assistant session failed: $e")
        }
        main.postDelayed(giveUpWaiting, FOCUS_WAIT_MS)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) actWhenAwake()
    }

    /**
     * Window focus over the lock screen can come before the display counts as awake, and audio
     * focus is refused until it does. Wait for that too (up to the time limit), if it matters.
     */
    private fun actWhenAwake() {
        if (done) return
        if (!ClaudeEnder.needsAwakeScreen(attempt) || getSystemService(PowerManager::class.java).isInteractive) {
            act()
        } else {
            main.postDelayed({ actWhenAwake() }, AWAKE_POLL_MS)
        }
    }

    private fun act() {
        if (done) return
        done = true
        main.removeCallbacksAndMessages(null)
        ClaudeEnder.silence(this, attempt)
        finish()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    companion object {
        const val EXTRA_ATTEMPT = "ai.langguard.claudeauto.extra.END_ATTEMPT"
        private const val TAG = "EndActivity"

        /** ClaudeEnder's own fallback must come later than this. */
        const val FOCUS_WAIT_MS = 1_500L
        private const val AWAKE_POLL_MS = 100L
    }
}
