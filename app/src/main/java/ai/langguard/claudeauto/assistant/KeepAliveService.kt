package ai.langguard.claudeauto.assistant

import ai.langguard.claudeauto.DiagLog
import ai.langguard.claudeauto.R
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.ServiceCompat

/**
 * Keeps Claude Voice running while it follows a conversation started in the car. Without it, Android
 * freezes the app seconds after Android Auto lets go of it (another media app was chosen, the phone
 * was unplugged), and Claude's microphone could stay on with nobody left to end it. It does nothing
 * else, and stops by itself once there is nothing left to follow.
 */
class KeepAliveService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val check = object : Runnable {
        override fun run() {
            if (ClaudeSession.isFollowing || ClaudeEnder.isEnding) main.postDelayed(this, CHECK_MS) else stopSelf()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.keep_alive_channel), NotificationManager.IMPORTANCE_LOW)
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(getString(R.string.keep_alive_title))
            .setContentText(getString(R.string.keep_alive_detail))
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        } catch (e: RuntimeException) {
            DiagLog.add("Keep-alive refused: $e")
            stopSelf()
            return START_NOT_STICKY
        }
        main.removeCallbacks(check)
        main.postDelayed(check, CHECK_MS)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        main.removeCallbacks(check)
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "following"
        private const val NOTIFICATION_ID = 1
        private const val CHECK_MS = 2_000L

        /** Android may refuse this from the background; everything then works as far as it can without. */
        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, KeepAliveService::class.java))
            } catch (e: RuntimeException) {
                DiagLog.add("Keep-alive refused: $e")
            }
        }
    }
}
