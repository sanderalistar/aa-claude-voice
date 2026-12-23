package ai.langguard.claudeauto.resume

import ai.langguard.claudeauto.DiagLog
import ai.langguard.claudeauto.assistant.ClaudeAssistant
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Optional: presses "Tap to resume" in the Claude app for the driver. Off unless the owner turns it on
 * in Android's accessibility settings. It only looks at the Claude app, keeps nothing it reads, and
 * the app can't go online. [ClaudeResumer] decides when to look and press.
 *
 * Adapted from Talk to Claude (github.com/joshunrau/talk-to-claude, MIT); see THIRD_PARTY_NOTICES.md.
 */
class ResumeHelperService : AccessibilityService() {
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
        instance = null
        DiagLog.add("Resume helper off")
    }

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(event: AccessibilityEvent) = ClaudeResumer.screenChanged()

    /** Copies what Claude is showing. Other apps' windows are skipped without looking inside. */
    fun claudeScreen(): ClaudeScreen {
        // Android keeps a copy of the screen that can be seconds old; this empties it.
        if (Build.VERSION.SDK_INT >= 33) {
            setCacheEnabled(false)
            setCacheEnabled(true)
        }
        val roots = mutableListOf<ScreenNode>()
        try {
            val copier = Copier()
            windows.mapNotNull { it.root }.filter { it.isClaude }.mapTo(roots) { copier.copy(it, 0) }
            if (roots.isEmpty()) rootInActiveWindow?.takeIf { it.isClaude }?.let { roots += copier.copy(it, 0) }
        } catch (e: RuntimeException) {
            DiagLog.add("Couldn't read Claude's screen: ${e.javaClass.simpleName}")
        }
        return ClaudeScreen(roots)
    }

    private val AccessibilityNodeInfo.isClaude get() = packageName?.contentEquals(ClaudeAssistant.PACKAGE) == true

    private class Copier {
        private var left = MAX_NODES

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
                    if (left <= 0) break
                    node.getChild(i)?.let { copy.add(copy(it, depth + 1)) }
                }
            }
            return copy
        }
    }

    fun press(node: ScreenNode): Boolean =
        (node.source as? AccessibilityNodeInfo)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true

    /** A touch lands on whatever is there, so first make sure it is still this element, in Claude, on top. */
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
            val active = rootInActiveWindow ?: return false
            if (!active.isClaude || active.windowId != target.windowId) return false
            val path = Path().apply { moveTo(node.centerX.toFloat(), node.centerY.toFloat()) }
            val tap = GestureDescription.StrokeDescription(path, 0, TAP_MS)
            dispatchGesture(GestureDescription.Builder().addStroke(tap).build(), null, null)
        } catch (e: RuntimeException) {
            DiagLog.add("Couldn't touch Claude's screen: ${e.javaClass.simpleName}")
            false
        }
    }

    companion object {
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
