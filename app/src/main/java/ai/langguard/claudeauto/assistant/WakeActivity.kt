package ai.langguard.claudeauto.assistant

import android.app.Activity
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Invisible hand-off screen on the phone. Started (from the background) by the car entries, or by a
 * "play Claude Voice" voice search, it:
 * 1. turns the screen on and shows over the lock screen (manifest: showWhenLocked, turnScreenOn);
 * 2. if the lock screen can be dismissed without a PIN (swipe, or kept unlocked by a trusted device
 *    such as the car), dismisses it; it never pops up the PIN pad;
 * 3. wakes Claude with each planned method in turn until one is accepted.
 *
 * Every attempt ends in a reported result: a watchdog and an onDestroy safety net make sure the car
 * never keeps showing "Waking Claude…".
 */
class WakeActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private var methods: List<WakeMethod> = emptyList()
    private var next = 0
    private var securelyLocked = false
    private var ready = false
    private var waitingForFocus = false
    private var showAssistRetried = false
    private var sessionPending = false
    private var sessionBaseline = emptyList<Int>()
    private var handedOff: WakeMethod? = null
    private var done = false
    private var checkIn: WakeStatus? = null

    /** [ClaudeAssistant.epoch] when this wake was asked for; if it changes, Claude was ended since. */
    private var epoch = 0

    private val sessionTimeout = Runnable {
        // No session came up in time. Don't stop anything here: Android may have ignored our request
        // because another session (perhaps one the driver is talking to) is already running.
        if (sessionPending) {
            sessionPending = false
            runNext()
        }
    }

    /** Nothing was handed off in time (focus never came, a dialog was in the way…): give up cleanly. */
    private val watchdog = Runnable { if (handedOff == null) finishWith(WakeState.FAILED) }

    /**
     * If window focus hasn't arrived by now, try the methods that don't need it first; the focus ones
     * stay at the end in case focus comes later.
     */
    private val focusBudget = Runnable {
        if (!waitingForFocus || done) return@Runnable
        waitingForFocus = false
        val tried = methods.take(next)
        val rest = methods.drop(next)
        methods = tried + rest.filterNot { it.needsFocus } + rest.filter { it.needsFocus }
        runNext()
    }

    /** Staying (invisibly) for as long as the conversation lasts, or until a lock screen is unlocked. */
    private var staysUntilOver = false

    private val leaveWhenOver = object : Runnable {
        override fun run() {
            val over = ClaudeSession.phase.value == ClaudeSession.Phase.IDLE
            val unlocked = handedOff != WakeMethod.VOICE_SESSION && !getSystemService(KeyguardManager::class.java).isKeyguardLocked
            if (over || unlocked) finish()
            else main.postDelayed(this, LOCK_CHECK_MS)
        }
    }

    private val finishLater = Runnable { finish() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            // Recreated by the system after the original attempt was torn down; that one already reported.
            done = true
            finish()
            return
        }
        epoch = intent.getIntExtra(EXTRA_EPOCH, ClaudeAssistant.epoch)
        // The driver pressed End after asking for this wake: don't start Claude now.
        if (epoch != ClaudeAssistant.epoch) return finishQuietly()
        methods = intent.getStringArrayExtra(EXTRA_METHODS).orEmpty()
            .mapNotNull { name -> WakeMethod.entries.firstOrNull { it.name == name } }
        // Check in, so the caller knows Android let this screen start.
        checkIn = WakeReporter.report(WakeState.WAKING)
        main.postDelayed(watchdog, WATCHDOG_MS)

        val keyguard = getSystemService(KeyguardManager::class.java)
        securelyLocked = keyguard.isDeviceLocked
        when {
            !keyguard.isKeyguardLocked -> becomeReady()
            !securelyLocked -> keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                // Swipe-only, or kept unlocked by a trusted device: this dismisses without any input.
                override fun onDismissSucceeded() = becomeReady()
                override fun onDismissCancelled() = finishWith(WakeState.NEEDS_UNLOCK)
                override fun onDismissError() = finishWith(WakeState.NEEDS_UNLOCK)
            })
            else -> {
                // Securely locked: don't open the PIN pad. Only an assistant session can show above the lock.
                methods = WakeMethod.usableWhileSecurelyLocked(methods, ClaudeAssistant.assistantInfo(this).mode)
                if (methods.isEmpty()) finishWith(WakeState.NEEDS_UNLOCK) else becomeReady()
            }
        }
    }

    private fun becomeReady() {
        if (methods.isEmpty()) return finishWith(WakeState.FAILED)
        ready = true
        main.postDelayed(focusBudget, FOCUS_BUDGET_MS)
        runNext()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && waitingForFocus) {
            waitingForFocus = false
            runNext()
        }
        // Losing focus after an assistant hand-off means its UI came up on top of us.
        val method = handedOff
        if (!hasFocus && !staysUntilOver && (method == WakeMethod.POWER_BUTTON || method == WakeMethod.SHOW_ASSIST)) {
            finishSoon(LOSE_FOCUS_FINISH_MS)
        }
    }

    private fun runNext() {
        if (!ready || done || handedOff != null || sessionPending) return
        // Ended while this wake was on its way (waiting for the lock screen or focus): stop here.
        if (epoch != ClaudeAssistant.epoch) return finishQuietly()
        while (next < methods.size) {
            val method = methods[next]
            if (method.needsFocus && !hasWindowFocus()) {
                // Android only accepts these from the focused window; resume in onWindowFocusChanged.
                waitingForFocus = true
                return
            }
            next++
            val baseline = ClaudeAssistant.liveRecordings(this)
            when (method) {
                WakeMethod.POWER_BUTTON -> if (ClaudeAssistant.launchSystemAssist(this)) return handOff(method, baseline)
                WakeMethod.SHOW_ASSIST -> {
                    if (showAssist(Bundle())) return handOff(method, baseline)
                    if (!showAssistRetried) {
                        // Right after a launch the window may not count as "top" yet; try once more.
                        showAssistRetried = true
                        next--
                        main.postDelayed({ runNext() }, SHOW_ASSIST_RETRY_MS)
                        return
                    }
                }
                WakeMethod.VOICE_SESSION -> if (!ClaudeAssistant.voiceSessionActive && startSession(baseline)) return
                else -> if (startIntent(method)) return handOff(method, baseline, finishNow = true)
            }
        }
        finishWith(WakeState.FAILED)
    }

    private fun startSession(baseline: List<Int>): Boolean {
        if (!isLocalVoiceInteractionSupported) return false
        return try {
            sessionPending = true
            sessionBaseline = baseline
            startLocalVoiceInteraction(Bundle())
            main.postDelayed(sessionTimeout, SESSION_TIMEOUT_MS)
            true
        } catch (e: RuntimeException) {
            Log.w(TAG, "Voice session refused", e)
            sessionPending = false
            false
        }
    }

    override fun onLocalVoiceInteractionStarted() {
        super.onLocalVoiceInteractionStarted()
        main.removeCallbacks(sessionTimeout)
        if (sessionPending && epoch != ClaudeAssistant.epoch) {
            // Claude was ended while this session was starting: close it and leave quietly.
            runCatching { stopLocalVoiceInteraction() }
            return finishQuietly()
        }
        if (!sessionPending || done || isFinishing) {
            // Our own request, arriving after we gave up on it: close it rather than leave it orphaned.
            runCatching { stopLocalVoiceInteraction() }
            return
        }
        sessionPending = false
        ClaudeAssistant.voiceSessionActive = true
        // The session is tied to this activity: stay (invisibly) until it ends.
        handOff(WakeMethod.VOICE_SESSION, sessionBaseline)
    }

    override fun onLocalVoiceInteractionStopped() {
        super.onLocalVoiceInteractionStopped()
        if (handedOff == WakeMethod.VOICE_SESSION) {
            ClaudeAssistant.voiceSessionActive = false
            finish()
        }
    }

    private fun startIntent(method: WakeMethod): Boolean {
        val intent = ClaudeAssistant.intentFor(this, method, securelyLocked) ?: return false
        return try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (e: ActivityNotFoundException) {
            false
        } catch (e: SecurityException) {
            Log.w(TAG, "Claude refused ${method.name}", e)
            false
        }
    }

    private fun handOff(method: WakeMethod, baseline: List<Int>, finishNow: Boolean = false) {
        handedOff = method
        done = true
        main.removeCallbacks(watchdog)
        main.removeCallbacks(focusBudget)
        ClaudeAssistant.reportSent(this, method, baseline)
        if (method == WakeMethod.VOICE_SESSION ||
            (securelyLocked && (method == WakeMethod.POWER_BUTTON || method == WakeMethod.SHOW_ASSIST))
        ) {
            // A voice session is tied to this screen. And leaving brings a secure lock screen back, and Android then tells the assistant to hide.
            staysUntilOver = true
            main.postDelayed(leaveWhenOver, LOCK_CHECK_MS)
            return
        }
        // An assistant session may close if we leave too early, so stay until it takes focus (or a limit).
        if (finishNow) finish() else finishSoon(MAX_STAY_MS)
    }

    private fun finishSoon(delayMs: Long) {
        main.removeCallbacks(finishLater)
        main.postDelayed(finishLater, delayMs)
    }

    private fun finishWith(state: WakeState) {
        if (done) return
        done = true
        sessionPending = false
        main.removeCallbacksAndMessages(null)
        if (WakeReporter.reportIfCurrent(checkIn, state)) ClaudeAssistant.wakeFailed(this)
        finish()
    }

    /** Nothing to report: Claude was ended since. */
    private fun finishQuietly() {
        done = true
        sessionPending = false
        main.removeCallbacksAndMessages(null)
        finish()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        if (handedOff == WakeMethod.VOICE_SESSION) ClaudeAssistant.voiceSessionActive = false
        // Closed mid-attempt (Back, system, a lost keyguard callback, a restart for a configuration
        // change, which never resumes the attempt): don't leave "Waking…" behind.
        if (!done && WakeReporter.reportIfCurrent(checkIn, WakeState.FAILED)) ClaudeAssistant.wakeFailed(this)
        super.onDestroy()
    }

    companion object {
        const val EXTRA_METHODS = "ai.langguard.claudeauto.extra.METHODS"
        const val EXTRA_EPOCH = "ai.langguard.claudeauto.extra.EPOCH"
        private const val TAG = "WakeActivity"
        private const val WATCHDOG_MS = 8_000L
        private const val SESSION_TIMEOUT_MS = 3_000L
        private const val SHOW_ASSIST_RETRY_MS = 300L
        private const val LOSE_FOCUS_FINISH_MS = 500L
        private const val LOCK_CHECK_MS = 1_000L
        private const val MAX_STAY_MS = 5_000L
        private const val FOCUS_BUDGET_MS = 1_500L
    }
}
