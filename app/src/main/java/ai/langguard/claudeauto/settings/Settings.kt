package ai.langguard.claudeauto.settings

import ai.langguard.claudeauto.assistant.WakeMethod
import android.content.Context
import androidx.core.content.edit

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** A wake method confirmed on the setup screen, or null for "automatic". */
    var wakeMethod: WakeMethod?
        get() = prefs.getString(KEY_WAKE_METHOD, null)?.let(::methodOrNull)
        set(value) = prefs.edit { if (value == null) remove(KEY_WAKE_METHOD) else putString(KEY_WAKE_METHOD, value.name) }

    /** Methods a test showed don't work on this phone; automatic mode skips them. */
    var failedMethods: Set<WakeMethod>
        get() = prefs.getStringSet(KEY_FAILED, emptySet()).orEmpty().mapNotNull(::methodOrNull).toSet()
        set(value) = prefs.edit { putStringSet(KEY_FAILED, value.map { it.name }.toSet()) }

    /** Pause music before waking Claude, since Claude's voice mode may not start while other audio plays. */
    var pauseMusicFirst: Boolean
        get() = prefs.getBoolean(KEY_PAUSE_MUSIC, true)
        set(value) = prefs.edit { putBoolean(KEY_PAUSE_MUSIC, value) }

    /**
     * End the conversation once Claude has listened this many seconds since it last spoke or started
     * listening, with nothing playing (0 = never). Claude's voice mode otherwise keeps listening until
     * it's closed on the phone. Generous, because a driver who is talking looks the same as silence.
     */
    var autoEndSeconds: Int
        get() = prefs.getInt(KEY_AUTO_END, AUTO_END_DEFAULT).takeIf { it in AUTO_END_CHOICES } ?: AUTO_END_DEFAULT
        set(value) = prefs.edit { putInt(KEY_AUTO_END, value) }

    /**
     * End a conversation started in the car once the phone leaves the car, so Claude's microphone
     * isn't left on after parking. It doesn't depend on silence, so it never cuts off a pause.
     */
    var endOnCarDisconnect: Boolean
        get() = prefs.getBoolean(KEY_END_ON_DISCONNECT, true)
        set(value) = prefs.edit { putBoolean(KEY_END_ON_DISCONNECT, value) }

    /** When ending Claude, also go to the phone's home screen, so Claude's screen closes too. */
    var homeOnEnd: Boolean
        get() = prefs.getBoolean(KEY_HOME_ON_END, true)
        set(value) = prefs.edit { putBoolean(KEY_HOME_ON_END, value) }

    /** After ending Claude, resume the music that was playing when Claude was woken. */
    var resumeMusicAfterEnd: Boolean
        get() = prefs.getBoolean(KEY_RESUME_MUSIC, true)
        set(value) = prefs.edit { putBoolean(KEY_RESUME_MUSIC, value) }

    /**
     * Whether music stopped for a conversation comes back after it. With [pauseMusicFirst] off it always
     * does: Claude took the audio then, and would have handed it back.
     */
    val bringsMusicBack: Boolean get() = resumeMusicAfterEnd || !pauseMusicFirst

    private fun methodOrNull(name: String) = WakeMethod.entries.firstOrNull { it.name == name }

    companion object {
        /** Auto-end choices in seconds, 0 = off. */
        val AUTO_END_CHOICES = listOf(0, 30, 45, 60, 120)
        const val AUTO_END_DEFAULT = 60

        private const val KEY_AUTO_END = "auto_end_seconds"
        private const val KEY_END_ON_DISCONNECT = "end_on_car_disconnect"
        private const val KEY_HOME_ON_END = "home_on_end"
        private const val KEY_RESUME_MUSIC = "resume_music_after_end"
        private const val KEY_WAKE_METHOD = "wake_method"
        private const val KEY_FAILED = "failed_methods"
        private const val KEY_PAUSE_MUSIC = "pause_music_first"
    }
}
