package ai.langguard.claudeauto.resume

import ai.langguard.claudeauto.DiagLog
import ai.langguard.claudeauto.assistant.ClaudeAssistant
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Region
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Optional: presses "Tap to resume" in the Claude app for the driver. Off unless the owner turns it on
 * in Android's accessibility settings. It only looks at the Claude app, keeps nothing it reads, and
 * the app can't go online. [ClaudeResumer] decides when to look and press.
 *
 * Adapted from Talk to Claude (github.com/joshunrau/talk-to-claude, MIT); see THIRD_PARTY_NOTICES.md.
 */
class ResumeHelperService : AccessibilityService() {
    /** Claude's windows, known from its own events. No other window's content is ever asked for. */
    private val claudeWindows = mutableSetOf<Int>()
    private var screenOn: View? = null
    private var loggedCutShort = false

    override fun onServiceConnected() {
        instance = this
        DiagLog.add("Resume helper on")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        gone()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        gone()
        super.onDestroy()
    }

    private fun gone() {
        if (instance !== this) return
        keepScreenOn(false)
        instance = null
        DiagLog.add("Resume helper off")
    }

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        // Android only sends Claude's events here (see resume_helper.xml); make sure all the same.
        if (event.packageName?.contentEquals(ClaudeAssistant.PACKAGE) != true) return
        if (event.windowId < 0) return
        // Not dropped when missing from Android's list: it can lag behind, and a paused Claude may not
        // send another event. Android doesn't use a number twice, so old ones do no harm.
        if (claudeWindows.add(event.windowId) && claudeWindows.size > MAX_WINDOWS) claudeWindows.remove(claudeWindows.first())
        ClaudeResumer.screenChanged(this, event.windowId)
    }

    /** The windows Claude has had, open or not. */
    fun knownWindows(): Set<Int> = claudeWindows.toSet()

    /** Copies what Claude is showing. */
    fun claudeScreen(): ClaudeScreen {
        // Android keeps a copy of the screen that can be seconds old; this empties it.
        if (Build.VERSION.SDK_INT >= 33) clearCache()
        val roots = mutableListOf<ScreenNode>()
        val copier = Copier()
        try {
            for (window in windows) {
                if (window.id !in claudeWindows) continue
                window.root?.takeIf { it.isClaude }?.let { roots += copier.copy(it, 0) }
            }
        } catch (e: RuntimeException) {
            DiagLog.add("Couldn't read Claude's screen: ${e.javaClass.simpleName}")
        }
        if (copier.cutShort && !loggedCutShort) {
            loggedCutShort = true
            DiagLog.add("Claude's screen was too much to read in time")
        }
        return ClaudeScreen(roots, complete = !copier.cutShort)
    }

    private val AccessibilityNodeInfo.isClaude get() = packageName?.contentEquals(ClaudeAssistant.PACKAGE) == true

    private class Copier {
        private var left = MAX_NODES
        var cutShort = false
            private set
        private val until = SystemClock.elapsedRealtime() + MAX_COPY_MS

        fun copy(node: AccessibilityNodeInfo, depth: Int): ScreenNode {
            val at = Rect().also(node::getBoundsInScreen)
            val copy = ScreenNode(
                text = node.text?.toString().orEmpty(),
                label = node.contentDescription?.toString().orEmpty(),
                clickable = node.isClickable,
                enabled = node.isEnabled,
                left = at.left,
                top = at.top,
                right = at.right,
                bottom = at.bottom,
                source = node,
            )
            left--
            if (depth < MAX_DEPTH) {
                for (i in 0 until node.childCount) {
                    if (left <= 0 || SystemClock.elapsedRealtime() > until) {
                        cutShort = true
                        break
                    }
                    node.getChild(i)?.let { copy.add(copy(it, depth + 1)) }
                }
            }
            return copy
        }
    }

    fun press(node: ScreenNode): Boolean =
        (node.source as? AccessibilityNodeInfo)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true

    /** A touch lands on whatever is there, so first make sure it is still this element, with nothing above it. */
    fun touch(node: ScreenNode): Boolean {
        val target = node.source as? AccessibilityNodeInfo ?: return false
        return try {
            if (!target.refresh() || !target.isClaude || !target.isVisibleToUser) return false
            if (target.text?.toString().orEmpty() != node.text) return false
            if (target.contentDescription?.toString().orEmpty() != node.label) return false
            val bounds = Rect().also(target::getBoundsInScreen)
            if (bounds != Rect(node.left, node.top, node.right, node.bottom) || bounds.isEmpty) return false
            val metrics = resources.displayMetrics
            if (node.centerX !in 0 until metrics.widthPixels || node.centerY !in 0 until metrics.heightPixels) return false
            val open = windows
            val window = open.find { it.id == target.windowId } ?: return false
            // Where another window (a notification, a chat bubble) is, never look inside it.
            if (open.any { it.layer > window.layer && it.covers(node.centerX, node.centerY) }) {
                DiagLog.add("Something covers Claude's notice")
                return false
            }
            val path = Path().apply { moveTo(node.centerX.toFloat(), node.centerY.toFloat()) }
            val tap = GestureDescription.StrokeDescription(path, 0, TAP_MS)
            dispatchGesture(GestureDescription.Builder().addStroke(tap).build(), null, null)
        } catch (e: RuntimeException) {
            DiagLog.add("Couldn't touch Claude's screen: ${e.javaClass.simpleName}")
            false
        }
    }

    private fun AccessibilityWindowInfo.covers(x: Int, y: Int): Boolean =
        if (Build.VERSION.SDK_INT >= 33) Region().also { getRegionInScreen(it) }.contains(x, y)
        else Rect().also { getBoundsInScreen(it) }.contains(x, y)

    /**
     * An invisible view of one pixel that keeps the screen from switching off: Claude's assistant is
     * hidden once the lock screen appears, and a paused Claude can't be resumed on a dark screen.
     */
    fun keepScreenOn(on: Boolean) {
        val manager = getSystemService(WindowManager::class.java)
        val view = screenOn
        try {
            if (on && view == null) {
                val layout = WindowManager.LayoutParams(
                    1, 1,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT,
                )
                layout.gravity = Gravity.TOP or Gravity.START
                val pixel = View(this)
                manager.addView(pixel, layout)
                screenOn = pixel
            } else if (!on && view != null) {
                screenOn = null
                manager.removeView(view)
            }
        } catch (e: RuntimeException) {
            DiagLog.add("Couldn't keep the screen on: ${e.javaClass.simpleName}")
        }
    }

    companion object {
        /** A slow screen must not hold up ending Claude, which runs on the same thread. */
        private const val MAX_COPY_MS = 1_000L
        private const val MAX_WINDOWS = 20
        private const val MAX_NODES = 1_500
        private const val MAX_DEPTH = 60
        private const val TAP_MS = 60L

        /** The running helper, or null while it's off. */
        var instance: ResumeHelperService? = null
            private set

        /** Turned on in Android's settings, whether or not Android is running it right now. */
        fun isTurnedOn(context: Context): Boolean {
            val on = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            val self = ComponentName(context, ResumeHelperService::class.java)
            return on.orEmpty().split(':').any { ComponentName.unflattenFromString(it) == self }
        }
    }
}
