package ai.langguard.claudeauto.assistant

/**
 * Ways to wake Claude on the phone, in the order they are tried by default: the power-button path
 * first. Every method starts a hands-free assistant; opening the full Claude app is deliberately
 * not one of them (that needs the driver to use the phone, see the parked-only "Open Claude").
 *
 * Anthropic doesn't document how other apps can start Claude's voice, so the setup screen checks
 * which of these the phone and Claude support, and lets you test and keep the one that works.
 */
enum class WakeMethod(val title: String, val detail: String) {
    POWER_BUTTON(
        "Power-button assist",
        "Asks Android's system UI to start your default assistant, the same path holding the power button uses. " +
            "Uses a system call that some phones may not allow.",
    ),
    SHOW_ASSIST(
        "Assistant session",
        "Opens your default assistant over the current screen, using the standard Android request.",
    ),
    ASSIST_ACTIVITY(
        "Assistant screen",
        "Opens Claude's assistant screen directly (for assistants that are an app screen rather than an overlay).",
    ),
    VOICE_SESSION(
        "Voice session",
        "Starts a voice session with your default assistant from Claude Voice's own (invisible) screen.",
    ),
    VOICE_COMMAND(
        "Voice command",
        "Sends Android's standard \"voice command\" request to the Claude app.",
    ),
    HANDS_FREE(
        "Hands-free search",
        "Sends Android's hands-free voice search request to the Claude app.",
    );

    /** Android only accepts these from the focused window, so the wake screen waits for focus first. */
    val needsFocus: Boolean get() = this == SHOW_ASSIST || this == VOICE_SESSION

    /**
     * Whether automatic mode may use this. The others are reported to open Claude's text chat, with a
     * keyboard on the phone, or to do nothing: never something to fall back to while driving. They can
     * still be chosen by hand after a test.
     */
    val automatic: Boolean get() = this == POWER_BUTTON || this == SHOW_ASSIST || this == VOICE_SESSION

    companion object {
        /**
         * What to try, in order: the method confirmed on the setup screen on its own, while it is still
         * available, or else every [automatic] method this phone supports that hasn't failed a test. (A confirmed
         * assistant method stops being available when Claude is no longer the assistant, and must not
         * wake whichever assistant replaced it.)
         */
        fun plan(pinned: WakeMethod?, available: Set<WakeMethod>, failed: Set<WakeMethod>): List<WakeMethod> {
            if (pinned != null && pinned in available) return listOf(pinned)
            return entries.filter { it.automatic && it in available && it !in failed }
        }

        /**
         * With a PIN, pattern or fingerprint lock, only an assistant session can show (above the lock
         * screen). The power-button path starts the default assistant, which is a session unless the
         * assistant is known to open as an app screen; an app screen would stay hidden behind the lock.
         */
        fun usableWhileSecurelyLocked(methods: List<WakeMethod>, mode: AssistantMode): List<WakeMethod> =
            methods.filter { method ->
                method == SHOW_ASSIST || method == VOICE_SESSION || (method == POWER_BUTTON && mode != AssistantMode.ACTIVITY)
            }
    }
}
