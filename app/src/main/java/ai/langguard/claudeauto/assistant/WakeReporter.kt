package ai.langguard.claudeauto.assistant

import ai.langguard.claudeauto.DiagLog
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class WakeState {
    /** Nothing happening; ready for a tap. */
    IDLE,

    /** The wake request is on its way. */
    WAKING,

    /** Claude was asked to start; we couldn't confirm it is listening. */
    SENT,

    /** A microphone recording started right after the hand-off: Claude is listening. */
    LISTENING,

    /**
     * Claude was asked to start, but no microphone came on in time: Android dropped the request, or
     * Claude opened without listening. It may still be slow, so Claude Voice keeps watching.
     */
    NOT_LISTENING,

    /** The phone is securely locked and Claude can't show over the lock screen. */
    NEEDS_UNLOCK,

    /** Android blocked the launch from the background ("Display over other apps" is off). */
    NEEDS_PERMISSION,

    /** Claude isn't the phone's default digital assistant. */
    NOT_ASSISTANT,

    NOT_INSTALLED,

    /** None of the available wake methods could be started. */
    FAILED,

    /** Claude Voice is ending the conversation. */
    ENDING,

    /** The driver ended the conversation, and Claude's microphone closed (or there was nothing to end). */
    ENDED,

    /** Claude was listening with nobody talking for the auto-end time, so Claude Voice ended it. */
    AUTO_ENDED,

    /** Claude Voice tried to end the conversation, but Claude's microphone is still on. */
    END_FAILED,

    /** As [END_FAILED], without "Display over other apps", which ending needs. */
    END_NEEDS_PERMISSION,

    /** End was asked for, but there was no conversation to end. */
    NOT_RUNNING,

    /**
     * No conversation was known, but something voice-like was playing (Claude speaking with its
     * microphone off, or a podcast): the assistant session was closed, and the sound goes on.
     */
    END_ASKED,

    /** Stopped before Claude was handed the conversation: the wake was called off. */
    CANCELLED;

    /** Something the driver has to fix in setup on the phone (as opposed to a one-off failure). */
    val isSetupProblem: Boolean
        get() = this == NEEDS_PERMISSION || this == NOT_ASSISTANT || this == NOT_INSTALLED || this == END_NEEDS_PERMISSION

    val isProblem: Boolean get() = isSetupProblem || this == NEEDS_UNLOCK || this == FAILED || this == END_FAILED ||
            this == NOT_LISTENING

    /** Claude was handed the conversation (whether or not we've seen it listening yet). */
    val isHandedOff: Boolean get() = this == SENT || this == LISTENING
}

data class WakeStatus(
    val state: WakeState,
    val method: WakeMethod? = null,
    val at: Long = SystemClock.elapsedRealtime(),
    /**
     * Makes every report distinct. StateFlow drops a value equal to the current one, and the
     * "is this still my result?" checks rely on each report being a new, different value.
     */
    val seq: Long = nextSeq.incrementAndGet(),
) {
    private companion object {
        val nextSeq = AtomicLong()
    }
}

/**
 * Shared, observable result of the last wake or end attempt. The car screen and the media entry show
 * it to the driver; the phone setup screen shows it after a test.
 *
 * Every state except IDLE settles back to IDLE after a while, so nothing (a stuck WAKING, an old
 * error) is still showing on the next drive.
 */
object WakeReporter {
    private val main = Handler(Looper.getMainLooper())
    private val _status = MutableStateFlow(WakeStatus(WakeState.IDLE))
    val status: StateFlow<WakeStatus> = _status.asStateFlow()

    fun report(state: WakeState, method: WakeMethod? = null): WakeStatus {
        val status = WakeStatus(state, method)
        _status.value = status
        DiagLog.add("Status: $state" + (method?.let { " ($it)" } ?: ""))
        settleAfter(status)
        return status
    }

    /** Reports [state] only if nothing newer than [expected] has been reported since. */
    fun reportIfCurrent(expected: WakeStatus?, state: WakeState): Boolean {
        if (expected == null || _status.value !== expected) return false
        report(state)
        return true
    }

    private fun settleAfter(status: WakeStatus) {
        val delay = when {
            status.state == WakeState.IDLE -> return
            // Normally replaced within seconds; this only rescues a lost update.
            status.state == WakeState.WAKING || status.state == WakeState.ENDING -> 20_000L
            // Until ClaudeSession gives up on this wake, and a little longer for the driver to see it.
            status.state == WakeState.NOT_LISTENING || status.state == WakeState.NEEDS_UNLOCK -> ConversationTracker.START_GRACE_MS
            status.state.isProblem -> 15_000L
            status.state == WakeState.ENDED || status.state == WakeState.AUTO_ENDED ||
                status.state == WakeState.NOT_RUNNING || status.state == WakeState.END_ASKED ||
                status.state == WakeState.CANCELLED -> 10_000L
            // ClaudeSession reports when the conversation is over; this only rescues a lost update.
            else -> ConversationTracker.MAX_MS + 60_000L
        }
        main.postDelayed({ if (_status.value === status) _status.value = WakeStatus(WakeState.IDLE) }, delay)
    }
}
