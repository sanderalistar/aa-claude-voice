package ai.langguard.claudeauto

import ai.langguard.claudeauto.assistant.CarState
import ai.langguard.claudeauto.assistant.ClaudeAssistant
import ai.langguard.claudeauto.resume.ResumeHelperService
import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * A short record of what Claude Voice did (wakes, ends, car connections), kept on the phone so a
 * problem in the car can be looked at afterwards without a computer. Nothing is sent anywhere: the
 * owner reads it on the setup screen and chooses whether to share it. Conversations are never in here,
 * also not when the resume helper looks at Claude's screen: log fixed facts only, no text from it.
 */
object DiagLog {
    private const val TAG = "DiagLog"
    private const val MAX_LINES = 600

    private val lines = ArrayDeque<String>()
    private val writer = Executors.newSingleThreadExecutor()
    private var file: File? = null

    /** Call once, at app start. Until then (and in unit tests) [add] only keeps lines in memory. */
    fun open(context: Context) = synchronized(lines) {
        val stored = File(context.noBackupFilesDir, "diagnostics.txt")
        file = stored
        runCatching { if (stored.exists()) stored.readLines().takeLast(MAX_LINES).forEach(lines::addLast) }
            .onFailure { Log.w(TAG, "Couldn't read the log", it) }
        Unit
    }

    fun add(event: String) = synchronized(lines) {
        val time = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
        lines.addLast("$time $event")
        while (lines.size > MAX_LINES) lines.removeFirst()
        save()
    }

    fun clear() = synchronized(lines) {
        lines.clear()
        save()
    }

    private fun save() {
        val target = file ?: return
        val text = lines.joinToString("\n", postfix = "\n")
        writer.execute {
            runCatching { target.writeText(text) }.onFailure { Log.w(TAG, "Couldn't save the log", it) }
        }
    }

    /** The phone's setup followed by the events, oldest first. */
    fun report(context: Context): String {
        val status = ClaudeAssistant.status(context)
        val settings = ClaudeAutoApp.from(context).settings
        val events = synchronized(lines) { lines.toList() }
        return buildString {
            appendLine("Claude Voice ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Claude app: ${status.versionName ?: "not installed"}")
            appendLine("Assistant: ${status.assistant.mode} ${status.assistant.component?.let { "${it.packageName}/${it.className}" } ?: "-"}")
            appendLine("Available: ${status.available.joinToString()}")
            appendLine("Chosen: ${settings.wakeMethod ?: "automatic"}; failed tests: ${settings.failedMethods.joinToString().ifEmpty { "none" }}")
            appendLine("Display over other apps: ${status.canWakeFromBackground}; auto-end: ${settings.autoEndSeconds} s; end when leaving car: ${settings.endOnCarDisconnect}")
            appendLine("In car now: ${CarState.connected}")
            appendLine("Resume helper: turned on=${ResumeHelperService.isTurnedOn(context)} running=${ResumeHelperService.instance != null}")
            appendLine()
            if (events.isEmpty()) append("Nothing recorded yet.") else append(events.joinToString("\n"))
        }
    }
}
