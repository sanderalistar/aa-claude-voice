package ai.langguard.claudeauto.assistant

import ai.langguard.claudeauto.ClaudeAutoApp
import ai.langguard.claudeauto.DiagLog
import ai.langguard.claudeauto.resume.ResumeHelperService
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.SearchManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings as SystemSettings
import android.speech.RecognizerIntent
import android.util.Log
import android.view.Display
import android.view.KeyEvent
import java.lang.reflect.Method
import java.util.Locale

/**
 * Finds and wakes the official Claude app as your phone's assistant. This app never talks to
 * Anthropic itself: it only asks Android to start Claude, which then handles the conversation.
 */
object ClaudeAssistant {
    const val PACKAGE = "com.anthropic.claude"
    private const val TAG = "ClaudeAssistant"

    /** If the wake screen hasn't checked in by then, Android most likely blocked the launch. */
    private const val CHECK_IN_TIMEOUT_MS = 2_500L

    private const val QUIET_POLL_MS = 100L
    private const val OWN_PAUSE_MS = 1_000L

    /** Ignore repeat taps (and duplicate callbacks) this close together. */
    private const val DEBOUNCE_MS = 2_000L

    private val main = Handler(Looper.getMainLooper())
    private var lastWake = 0L

    /** Changes when Claude is ended, so a wake still on its way knows to give up. */
    @Volatile
    var epoch = 0
        private set

    /** Called when Claude is ended: wakes already on their way must not start Claude after it. */
    fun cancelPendingWakes() {
        epoch++
    }

    /**
     * A wake screen is holding a voice session with the assistant. Android ignores a second one, so
     * skip that method meanwhile rather than wait for it to time out.
     */
    @Volatile
    var voiceSessionActive = false

    /** The latest wake was asked for in the car (which it may have left before Claude started). */
    @Volatile
    var wokenInCar = false
        private set

    /** Counts the wakes asked for, to notice a newer one. */
    @Volatile
    var wakes = 0
        private set

    data class Status(
        val installed: Boolean,
        val versionName: String?,
        val assistant: AssistantInfo,
        val available: Set<WakeMethod>,
        /** "Display over other apps" is on: Claude Voice may bring up its wake screen from the background. */
        val canWakeFromBackground: Boolean,
        val screenOn: Boolean,
        /** Lock screen showing. */
        val locked: Boolean,
        /** Lock screen showing and it needs a PIN/pattern/biometric (not swipe, not kept unlocked by a trusted device). */
        val securelyLocked: Boolean,
    ) {
        val claudeIsAssistant: Boolean? get() = assistant.isPackage(PACKAGE)
    }

    fun status(context: Context): Status {
        val info = runCatching { context.packageManager.getPackageInfo(PACKAGE, 0) }.getOrNull()
        val assistant = assistantInfo(context)
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        return Status(
            installed = info != null,
            versionName = info?.versionName,
            assistant = assistant,
            available = if (info == null) emptySet() else available(context, assistant),
            canWakeFromBackground = SystemSettings.canDrawOverlays(context),
            screenOn = context.getSystemService(PowerManager::class.java).isInteractive,
            locked = keyguard.isKeyguardLocked,
            securelyLocked = keyguard.isDeviceLocked,
        )
    }

    /**
     * Wakes Claude. Safe to call from the background (the car entries): the power-button path goes
     * through the system UI; everything else goes through [WakeActivity] on the phone's display.
     */
    fun wake(context: Context, ignoreDebounce: Boolean = false, fromCar: Boolean = false) {
        val app = context.applicationContext
        if (!ignoreDebounce && !claimWake()) {
            DiagLog.add("Wake ignored: another one was asked for moments ago")
            return
        }
        wakes++
        // A tap in the car can come before this app has heard that the phone is connected.
        wokenInCar = fromCar || CarState.connected
        val prepared = prepare(app) ?: return
        if (!prepared.askedMusicToPause && !wokenInCar) return launch(app, prepared.plan)

        WakeReporter.report(WakeState.WAKING)
        val askedFor = epoch
        val startedAt = SystemClock.elapsedRealtime()
        val wait = QuietWait(startedAt, atLeastMs = if (wokenInCar) QuietWait.CAR_MS else 0)
        val whenQuiet = object : Runnable {
            override fun run() {
                if (waitingForQuiet !== this) return
                val playing = ClaudeSession.mediaPlaying(app)
                val now = SystemClock.elapsedRealtime()
                if (!wait.isOver(now, playing)) {
                    main.postDelayed(this, QUIET_POLL_MS)
                    return
                }
                waitingForQuiet = null
                // Ended or cancelled while waiting: don't start Claude now.
                if (askedFor != epoch) return
                DiagLog.add("Waited ${now - startedAt} ms before starting Claude; music still playing: $playing, " +
                    "audio mode ${app.getSystemService(AudioManager::class.java).mode}")
                launch(app, prepared.plan)
            }
        }
        waitingForQuiet = whenQuiet
        whenQuiet.run()
    }

    private var askedMusicToPauseAt = Long.MIN_VALUE / 2

    /** A pause arriving now is most likely our own request to the music, passed on to us. */
    val justAskedMusicToPause: Boolean
        get() = SystemClock.elapsedRealtime() - askedMusicToPauseAt < OWN_PAUSE_MS

    /** The wake that is waiting for the audio to be free, if any. A newer wake replaces it. */
    private var waitingForQuiet: Runnable? = null

    private fun launch(app: Context, methods: List<WakeMethod>) {
        var plan = methods
        // Read afresh: the screen may have gone off, or been locked, while waiting for the music.
        val status = status(app)

        // With the screen on, the power-button path needs nothing from us: no wake screen, no permission.
        // An assistant session shows above the lock screen; an assistant activity would stay hidden
        // behind it, so a locked phone goes through the wake screen first.
        val directOk = !status.locked || status.assistant.mode == AssistantMode.SESSION
        if (plan.first() == WakeMethod.POWER_BUTTON && status.screenOn && directOk) {
            val baseline = liveRecordings(app)
            if (launchSystemAssist(app)) {
                reportSent(app, WakeMethod.POWER_BUTTON, baseline)
                return
            }
            plan = plan.drop(1)
            if (plan.isEmpty()) {
                WakeReporter.report(WakeState.FAILED)
                wakeFailed(app)
                return
            }
        }
        startWakeScreen(app, plan, status.canWakeFromBackground)
    }

    /** False if a wake happened moments ago (double taps, duplicate callbacks). */
    private fun claimWake(): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (now - lastWake < DEBOUNCE_MS) return false
        lastWake = now
        return true
    }

    private class Prepared(val plan: List<WakeMethod>, val askedMusicToPause: Boolean)

    /**
     * Works out what to try, reports why not if nothing can be tried, and pauses music if
     * configured.
     */
    private fun prepare(context: Context): Prepared? {
        val app = context.applicationContext
        val status = status(app)
        DiagLog.add(
            "Wake: assistant=${status.assistant.mode} isClaude=${status.claudeIsAssistant} screenOn=${status.screenOn} " +
                "locked=${status.locked} secure=${status.securelyLocked} overlay=${status.canWakeFromBackground} car=${CarState.connected} " +
                "helper=${ResumeHelperService.instance != null} language=${Locale.getDefault().language}"
        )
        if (!status.installed) {
            WakeReporter.report(WakeState.NOT_INSTALLED)
            return null
        }
        val settings = ClaudeAutoApp.from(app).settings
        var plan = WakeMethod.plan(settings.wakeMethod, status.available, settings.failedMethods)
        if (plan.isEmpty()) {
            WakeReporter.report(if (status.claudeIsAssistant == false) WakeState.NOT_ASSISTANT else WakeState.FAILED)
            return null
        }
        // With a PIN/pattern lock only assistant sessions can show. If none is left, say so now,
        // before pausing the music or lighting up the phone for nothing. (The wake screen checks
        // again, since the lock state can change in between.)
        if (status.locked && status.securelyLocked) {
            plan = WakeMethod.usableWhileSecurelyLocked(plan, status.assistant.mode)
            if (plan.isEmpty()) {
                WakeReporter.report(WakeState.NEEDS_UNLOCK)
                return null
            }
        }
        // Remembered for this wake only: ClaudeSession takes it over once Claude has the conversation.
        // Paused by us now, or by Claude when it takes the audio: either way, it can be resumed after.
        // A media player, not a navigation prompt (which also counts as "music active").
        // If an earlier tap is still waiting for the music to stop, it was already playing then.
        pausedMusic = ClaudeSession.mediaPlaying(app) || (waitingForQuiet != null && pausedMusic)
        waitingForQuiet = null
        pausedMusicAt = SystemClock.elapsedRealtime()
        val pauseMusic = settings.pauseMusicFirst && (pausedMusic || app.getSystemService(AudioManager::class.java).isMusicActive)
        if (pauseMusic) {
            askedMusicToPauseAt = SystemClock.elapsedRealtime()
            ClaudeEnder.sendMediaKey(app, KeyEvent.KEYCODE_MEDIA_PAUSE)
        }
        DiagLog.add("Wake plan: ${plan.joinToString()}")
        return Prepared(plan, askedMusicToPause = pauseMusic)
    }

    private fun startWakeScreen(context: Context, plan: List<WakeMethod>, canWakeFromBackground: Boolean) {
        val sent = WakeReporter.report(WakeState.WAKING)
        val intent = Intent(context, WakeActivity::class.java)
            .putExtra(WakeActivity.EXTRA_METHODS, plan.map { it.name }.toTypedArray())
            .putExtra(WakeActivity.EXTRA_EPOCH, epoch)
            // A fresh task (and so a fresh instance) per wake, even if an earlier one is still finishing.
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        try {
            context.startActivity(intent, phoneDisplay())
        } catch (e: RuntimeException) {
            Log.w(TAG, "Couldn't start the wake screen", e)
            DiagLog.add("Wake screen refused: $e")
            WakeReporter.report(WakeState.FAILED)
            wakeFailed(context)
            return
        }
        // A blocked background launch fails silently; the wake screen checks in when it does start.
        main.postDelayed({
            val state = if (canWakeFromBackground) WakeState.FAILED else WakeState.NEEDS_PERMISSION
            if (WakeReporter.reportIfCurrent(sent, state)) wakeFailed(context)
        }, CHECK_IN_TIMEOUT_MS)
    }

    /**
     * Launch options that put an activity on the phone's own screen. Android Auto's car-app context
     * is tied to a private virtual display, and on newer Android versions a launch from it would
     * otherwise land there, invisible.
     */
    fun phoneDisplay(): Bundle = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle()

    /**
     * The system call behind the power-button assist gesture (SearchManager.launchAssist, a system
     * API, reached by reflection). The system UI then starts whatever the default assistant is.
     * Returns false if this phone doesn't allow it.
     */
    fun launchSystemAssist(context: Context): Boolean {
        val method = launchAssistMethod ?: return false
        return try {
            method.invoke(context.getSystemService(SearchManager::class.java), Bundle())
            true
        } catch (e: ReflectiveOperationException) {
            Log.w(TAG, "launchAssist not allowed", e)
            DiagLog.add("launchAssist not allowed: ${e.cause ?: e}")
            false
        } catch (e: RuntimeException) {
            Log.w(TAG, "launchAssist failed", e)
            DiagLog.add("launchAssist failed: $e")
            false
        }
    }

    private val launchAssistMethod: Method? by lazy {
        runCatching { SearchManager::class.java.getMethod("launchAssist", Bundle::class.java) }.getOrNull()
    }

    /** The explicit intent for an intent-based [method], aimed only at Claude. */
    fun intentFor(context: Context, method: WakeMethod, securelyLocked: Boolean = false): Intent? = when (method) {
        WakeMethod.ASSIST_ACTIVITY -> assistActivityIntent(context, assistantInfo(context))
        WakeMethod.VOICE_COMMAND -> Intent(Intent.ACTION_VOICE_COMMAND).setPackage(PACKAGE)
        WakeMethod.HANDS_FREE -> Intent(RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE)
            .setPackage(PACKAGE)
            .putExtra(RecognizerIntent.EXTRA_SECURE, securelyLocked)
        WakeMethod.POWER_BUTTON, WakeMethod.SHOW_ASSIST, WakeMethod.VOICE_SESSION -> null
    }

    /** Opens the full Claude app. Only for the parked-only "Open Claude" action. */
    fun openAppIntent(context: Context): Intent? = context.packageManager.getLaunchIntentForPackage(PACKAGE)

    /**
     * The microphone recordings on the phone that actually hear something, by audio session id
     * (other apps' are visible, anonymized). A recording Android silences, as it does to an app in
     * the background without a microphone service, hears nothing and isn't included.
     */
    fun liveRecordings(context: Context): List<Int> =
        context.getSystemService(AudioManager::class.java).activeRecordingConfigurations
            .filter { !it.isClientSilenced }
            .map { it.clientAudioSessionId }

    /** As [liveRecordings], with the ones Android is silencing (as it does during a phone call). */
    fun allRecordings(context: Context): List<Int> =
        context.getSystemService(AudioManager::class.java).activeRecordingConfigurations.map { it.clientAudioSessionId }

    /** The recordings that count as Claude possibly listening: a phone call only puts them on hold. */
    fun countedRecordings(context: Context): List<Int> =
        if (phoneCall(context)) allRecordings(context) else liveRecordings(context)

    fun phoneCall(context: Context): Boolean = audioMode(context) == AudioManager.MODE_IN_CALL

    /** A phone or internet call. (Claude's own voice mode may look like an internet call.) */
    fun anyCall(context: Context): Boolean =
        audioMode(context).let { it == AudioManager.MODE_IN_CALL || it == AudioManager.MODE_IN_COMMUNICATION }

    private fun audioMode(context: Context) = context.getSystemService(AudioManager::class.java).mode

    /**
     * Records the hand-off and follows the conversation from there ([ClaudeSession]). [baseline] is
     * the microphone recordings from just before the hand-off was attempted.
     */
    fun reportSent(context: Context, method: WakeMethod, baseline: List<Int>) {
        // An end still under way (End, then Talk straight away) must leave this conversation alone.
        val interrupted = ClaudeEnder.cancel()
        val sent = WakeReporter.report(WakeState.SENT, method)
        ClaudeSession.follow(context, sent, method, baseline, interrupted)
    }

    private fun available(context: Context, assistant: AssistantInfo): Set<WakeMethod> {
        val pm = context.packageManager
        val claudeIsAssistant = assistant.isPackage(PACKAGE)
        val sessionAssistant = claudeIsAssistant != false &&
            (assistant.mode == AssistantMode.SESSION || assistant.mode == AssistantMode.UNKNOWN)
        return WakeMethod.entries.filterTo(mutableSetOf()) { method ->
            when (method) {
                WakeMethod.POWER_BUTTON ->
                    claudeIsAssistant != false && assistant.mode != AssistantMode.NONE && launchAssistMethod != null
                WakeMethod.SHOW_ASSIST, WakeMethod.VOICE_SESSION -> sessionAssistant
                else -> intentFor(context, method)?.let { pm.resolveActivity(it, 0) != null } == true
            }
        }
    }

    private fun assistActivityIntent(context: Context, assistant: AssistantInfo): Intent? {
        val component = assistant.component
        if (assistant.mode == AssistantMode.ACTIVITY && component?.packageName == PACKAGE) {
            return Intent(Intent.ACTION_ASSIST).setComponent(ComponentName(component.packageName, component.className))
        }
        val byPackage = Intent(Intent.ACTION_ASSIST).setPackage(PACKAGE)
        return byPackage.takeIf { context.packageManager.resolveActivity(it, 0) != null }
    }

    /**
     * Reads the default assistant the way the system UI does. These secure settings are readable
     * by apps on current Android versions; if a phone hides them, the mode is reported as unknown.
     */
    fun assistantInfo(context: Context): AssistantInfo {
        val resolver = context.contentResolver
        val assistant = runCatching { SystemSettings.Secure.getString(resolver, "assistant") }.getOrNull()
        val service = runCatching { SystemSettings.Secure.getString(resolver, "voice_interaction_service") }.getOrNull()
        return AssistantInfo.from(assistant, service)
    }

    /**
     * Music was playing when Claude was last woken (Claude Voice paused it first if set to, since
     * Claude's voice mode may not start while other audio plays; otherwise Claude paused it).
     */
    @Volatile
    private var pausedMusic = false

    @Volatile
    private var pausedMusicAt = 0L

    /**
     * Whether music was paused for the latest wake; resets it (ClaudeSession keeps it from here).
     * Only for a wake moments ago: a wake hands over within seconds, and one that failed long ago
     * must not make a later end start music the driver has since left off.
     */
    fun takePausedMusic(): Boolean {
        val fresh = pausedMusic && SystemClock.elapsedRealtime() - pausedMusicAt < PAUSED_MUSIC_MAX_AGE_MS
        pausedMusic = false
        return fresh
    }

    /** Claude wasn't handed anything (a locked phone, a blocked start): bring back music this wake stopped. */
    fun wakeFailed(context: Context) {
        val app = context.applicationContext
        // Talking again while Claude has the conversation: it still does, so the music stays owed to that.
        if (ClaudeSession.active.value) return
        if (takePausedMusic() && ClaudeAutoApp.from(app).settings.bringsMusicBack) {
            ClaudeEnder.bringMusicBack(app, inCar = wokenInCar)
        }
    }

    private const val PAUSED_MUSIC_MAX_AGE_MS = 60_000L
}
