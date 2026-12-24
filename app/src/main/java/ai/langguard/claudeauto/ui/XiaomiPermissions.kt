package ai.langguard.claudeauto.ui

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process

/**
 * Xiaomi, Redmi and Poco phones (MIUI, HyperOS) have permissions of their own on top of Android's:
 * "Show on Lock screen" and "Open new windows while running in the background". Without them Android's
 * own flags for showing over the lock screen do nothing. They aren't documented for apps.
 */
object XiaomiPermissions {
    private const val OP_SHOW_WHEN_LOCKED = 10020
    private const val OP_BACKGROUND_START = 10021

    val apply: Boolean get() = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)

    /** Whether Claude Voice itself has both; null if the phone doesn't say. */
    fun granted(context: Context): Boolean? {
        val lockScreen = allowed(context, OP_SHOW_WHEN_LOCKED) ?: return null
        val background = allowed(context, OP_BACKGROUND_START) ?: return null
        return lockScreen && background
    }

    private fun allowed(context: Context, op: Int): Boolean? = runCatching {
        val int = Int::class.javaPrimitiveType
        val check = AppOpsManager::class.java.getMethod("checkOpNoThrow", int, int, String::class.java)
        val ops = context.getSystemService(AppOpsManager::class.java)
        check.invoke(ops, op, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
    }.getOrNull()

    /** Xiaomi's "Other permissions" page of an app. */
    fun editor(packageName: String): Intent = Intent("miui.intent.action.APP_PERM_EDITOR")
        .setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
        .putExtra("extra_pkgname", packageName)
}
