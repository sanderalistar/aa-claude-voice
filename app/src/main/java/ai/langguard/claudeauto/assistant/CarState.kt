package ai.langguard.claudeauto.assistant

import ai.langguard.claudeauto.ClaudeAutoApp
import ai.langguard.claudeauto.DiagLog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.car.app.connection.CarConnection

/**
 * Whether the phone is connected to Android Auto (or the car runs Android Automotive with this app),
 * from the car host's public connection provider. Auto-end only acts in the car: at home, ending
 * Claude would cut the owner off while they use the phone.
 */
object CarState {
    /**
     * A shorter gap in the connection than this isn't leaving the car. Android may freeze a background
     * app about 10 seconds after the car lets go of it, so this can't be much longer.
     */
    private const val LEFT_CAR_AFTER_MS = 5_000L

    private val main = Handler(Looper.getMainLooper())

    @Volatile
    var connected = false
        private set

    @Volatile
    private var connectedAt = 0L

    /**
     * Counts car connections as this process sees them. A process started while the phone is
     * already connected counts that as a new connection too: it can't tell when the car connected.
     */
    @Volatile
    var connection = 0
        private set

    /** The phone connected to the car (or this process first saw it connected) less than [ms] ago. */
    fun connectedWithin(ms: Long): Boolean = connected && SystemClock.elapsedRealtime() - connectedAt < ms

    /** Call once, on the main thread (Application.onCreate). */
    fun watch(context: Context) {
        val app = context.applicationContext
        val leftCar = Runnable {
            if (!connected && ClaudeSession.startedInCar && ClaudeAutoApp.from(app).settings.endOnCarDisconnect) {
                ClaudeEnder.end(app, auto = true, leftCar = true)
            }
        }
        CarConnection(app).type.observeForever { type ->
            val now = type != CarConnection.CONNECTION_TYPE_NOT_CONNECTED
            if (now && !connected) {
                connectedAt = SystemClock.elapsedRealtime()
                connection++
            }
            if (now != connected) {
                DiagLog.add(if (now) "Car connected" else "Car disconnected")
                main.removeCallbacks(leftCar)
                if (!now) main.postDelayed(leftCar, LEFT_CAR_AFTER_MS)
            }
            connected = now
        }
    }
}
