package ai.langguard.claudeauto.assistant

import ai.langguard.claudeauto.R
import android.content.Context

/**
 * What to tell the driver for each wake result. Shared by the car screen and the media entry, so
 * it's short, and anything needing the phone says to do it when parked.
 */
object WakeMessages {
    fun title(context: Context, status: WakeStatus): String = context.getString(
        when (status.state) {
            WakeState.IDLE -> R.string.wake_idle_title
            WakeState.WAKING -> R.string.wake_waking_title
            WakeState.SENT -> R.string.wake_sent_title
            WakeState.LISTENING -> R.string.wake_listening_title
            WakeState.NOT_LISTENING -> R.string.wake_not_listening_title
            WakeState.NEEDS_UNLOCK -> R.string.wake_needs_unlock_title
            WakeState.NEEDS_PERMISSION -> R.string.wake_needs_permission_title
            WakeState.NOT_ASSISTANT -> R.string.wake_not_assistant_title
            WakeState.NOT_INSTALLED -> R.string.wake_not_installed_title
            WakeState.FAILED -> R.string.wake_failed_title
            WakeState.ENDING -> R.string.wake_ending_title
            WakeState.ENDED -> R.string.wake_ended_title
            WakeState.AUTO_ENDED -> R.string.wake_auto_ended_title
            WakeState.END_FAILED, WakeState.END_NEEDS_PERMISSION -> R.string.wake_end_failed_title
            WakeState.NOT_RUNNING -> R.string.wake_not_running_title
            WakeState.END_ASKED -> R.string.wake_end_asked_title
            WakeState.CANCELLED -> R.string.wake_cancelled_title
        }
    )

    fun detail(context: Context, status: WakeStatus): String = context.getString(
        when (status.state) {
            WakeState.IDLE -> R.string.wake_idle_detail
            WakeState.WAKING -> R.string.wake_waking_detail
            WakeState.SENT -> R.string.wake_sent_detail
            WakeState.LISTENING -> R.string.wake_listening_detail
            WakeState.NOT_LISTENING -> R.string.wake_not_listening_detail
            WakeState.NEEDS_UNLOCK -> R.string.wake_needs_unlock_detail
            WakeState.NEEDS_PERMISSION -> R.string.wake_needs_permission_detail
            WakeState.NOT_ASSISTANT -> R.string.wake_not_assistant_detail
            WakeState.NOT_INSTALLED -> R.string.wake_not_installed_detail
            WakeState.FAILED -> R.string.wake_failed_detail
            WakeState.ENDING -> R.string.wake_ending_detail
            WakeState.ENDED -> R.string.wake_ended_detail
            WakeState.AUTO_ENDED -> R.string.wake_auto_ended_detail
            WakeState.END_FAILED -> R.string.wake_end_failed_detail
            WakeState.END_NEEDS_PERMISSION -> R.string.wake_end_needs_permission_detail
            WakeState.NOT_RUNNING -> R.string.wake_not_running_detail
            WakeState.END_ASKED -> R.string.wake_end_asked_detail
            WakeState.CANCELLED -> R.string.wake_cancelled_detail
        }
    )
}
