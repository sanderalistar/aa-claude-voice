package ai.langguard.claudeauto

import ai.langguard.claudeauto.assistant.CarState
import ai.langguard.claudeauto.settings.Settings
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ShortcutManager
import android.util.Log
import androidx.core.content.edit
import java.io.File
import java.security.KeyStore

class ClaudeAutoApp : Application() {
    lateinit var settings: Settings
        private set

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        DiagLog.open(this)
        DiagLog.add("Claude Voice ${BuildConfig.VERSION_NAME} started")
        removeOldVersionData()
        CarState.watch(this)
    }

    /**
     * Version 0.1 ("Ask Claude") stored an Anthropic API key and conversation data. This version
     * doesn't use any of it, so delete it once, including the encrypted key and its Keystore key.
     */
    private fun removeOldVersionData() {
        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        if (prefs.getBoolean(KEY_CLEANED, false)) return
        runCatching { deleteSharedPreferences("secrets") }
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry("anthropic_api_key") }
        prefs.edit {
            listOf("model", "web_search", "follow_up", "car_messaging", "speech_rate").forEach(::remove)
            putBoolean(KEY_CLEANED, true)
        }
        // WorkManager's database (used for in-car replies in 0.1) and its notification channels/shortcut.
        listOf(noBackupFilesDir, getDatabasePath("x").parentFile).filterNotNull().forEach { dir ->
            listOf("androidx.work.workdb", "androidx.work.workdb-wal", "androidx.work.workdb-shm")
                .forEach { File(dir, it).delete() }
        }
        getSystemService(NotificationManager::class.java)?.let { nm ->
            listOf("claude_chat", "voice_session").forEach(nm::deleteNotificationChannel)
        }
        runCatching { getSystemService(ShortcutManager::class.java)?.removeDynamicShortcuts(listOf("claude")) }
            .onFailure { Log.w(TAG, "Couldn't remove old shortcut", it) }
    }

    companion object {
        private const val TAG = "ClaudeAutoApp"
        private const val KEY_CLEANED = "removed_v0_1_data"

        fun from(context: Context) = context.applicationContext as ClaudeAutoApp
    }
}
