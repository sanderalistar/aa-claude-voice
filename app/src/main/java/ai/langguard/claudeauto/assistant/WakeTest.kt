package ai.langguard.claudeauto.assistant

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The setup screen's "wake/end Claude in N seconds" tests. They live outside the UI so the countdown
 * keeps going while you lock the phone or leave the app (which is the point of the test), and each
 * keeps its own result until you dismiss it.
 */
object WakeTest {
    enum class Kind { WAKE, END }

    /** Long enough for the wake screen's check-in, watchdog and the listening check, or an end's check. */
    private const val RESULT_WINDOW_MS = 16_000L

    private val main = Handler(Looper.getMainLooper())
    private val scope = MainScope()
    private var watching: Job? = null

    private val _secondsLeft = MutableStateFlow(0)
    val secondsLeft: StateFlow<Int> = _secondsLeft.asStateFlow()

    /** The test counting down or last run. */
    private val _kind = MutableStateFlow<Kind?>(null)
    val kind: StateFlow<Kind?> = _kind.asStateFlow()

    /**
     * The test's own outcome. Wake: SENT/LISTENING (ask "did it work?") or a problem. End: ENDED or
     * a problem. Null when there's nothing to show.
     */
    private val _result = MutableStateFlow<WakeStatus?>(null)
    val result: StateFlow<WakeStatus?> = _result.asStateFlow()

    fun start(context: Context, seconds: Int, kind: Kind) {
        if (_secondsLeft.value > 0) return
        val app = context.applicationContext
        watching?.cancel()
        _result.value = null
        _kind.value = kind
        _secondsLeft.value = seconds
        // Handler delays stop while the CPU sleeps, and the user is told to lock the phone. Each test
        // owns its lock, so a previous test finishing can never release this one.
        val lock = app.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ClaudeVoice:test")
            .apply { acquire(seconds * 1_000L + RESULT_WINDOW_MS) }
        val tick = object : Runnable {
            override fun run() {
                val left = _secondsLeft.value - 1
                _secondsLeft.value = left
                if (left > 0) {
                    main.postDelayed(this, 1_000)
                } else {
                    fire(app, lock, kind)
                }
            }
        }
        main.postDelayed(tick, 1_000)
    }

    private fun fire(app: Context, lock: PowerManager.WakeLock, kind: Kind) {
        watching?.cancel()
        // Everything reported from here on, within the window, belongs to this test.
        val firedAt = SystemClock.elapsedRealtime()
        watching = scope.launch {
            withTimeoutOrNull(RESULT_WINDOW_MS) {
                WakeReporter.status.filter { it.at >= firedAt }.first { status ->
                    when (kind) {
                        Kind.WAKE -> {
                            if (status.state == WakeState.SENT || status.state == WakeState.NOT_LISTENING) _result.value = status
                            // Stop at a definite answer; SENT and NOT_LISTENING may still turn into LISTENING.
                            (status.state == WakeState.LISTENING ||
                                (status.state.isProblem && status.state != WakeState.NOT_LISTENING)).also { final ->
                                if (final) _result.value = status
                            }
                        }
                        Kind.END -> isEndResult(status.state).also { final -> if (final) _result.value = status }
                    }
                }
            }
        }.also { job -> job.invokeOnCompletion { if (lock.isHeld) lock.release() } }
        when (kind) {
            Kind.WAKE -> ClaudeAssistant.wake(app, ignoreDebounce = true)
            Kind.END -> ClaudeEnder.end(app)
        }
    }

    private fun isEndResult(state: WakeState) =
        state == WakeState.ENDED || state == WakeState.AUTO_ENDED || state == WakeState.NOT_RUNNING ||
            state == WakeState.END_ASKED || state == WakeState.CANCELLED || state.isProblem

    /** The user answered (or dismissed) the result. */
    fun answered() {
        watching?.cancel()
        _result.value = null
    }
}
