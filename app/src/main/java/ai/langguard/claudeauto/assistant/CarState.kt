package ai.langguard.claudeauto.assistant

import ai.langguard.claudeauto.ClaudeAutoApp
import ai.langguard.claudeauto.DiagLog
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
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

    private val CONNECTION: Uri = Uri.parse("content://androidx.car.app.connection")
    private const val CONNECTION_STATE = "CarConnectionState"
    private const val LEFT_CAR_RETRY_MS = 1_000L

    private val RECHECK_MS = longArrayOf(0, 1_500, 3_000)

    private val main = Handler(Looper.getMainLooper())

    private var type: LiveData<Int>? = null
    private var observer: Observer<Int>? = null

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

    /**
     * Asks Android Auto directly, rather than going by the last news. The same public source that
     * [CarConnection] uses, which has no way to ask and wait. If it can't be asked, [connected].
     */
    fun askNow(context: Context): Boolean = try {
        context.contentResolver.query(CONNECTION, arrayOf(CONNECTION_STATE), null, null, null)?.use { answer ->
            val column = answer.getColumnIndex(CONNECTION_STATE)
            if (column >= 0 && answer.moveToNext()) {
                answer.getInt(column) != CarConnection.CONNECTION_TYPE_NOT_CONNECTED
            } else {
                false
            }
        } ?: false
    } catch (e: RuntimeException) {
        connected
    }

    /** Call once, on the main thread (Application.onCreate). */
    fun watch(context: Context) {
        val app = context.applicationContext
        val leftCar = object : Runnable { override fun run() {
            if (connected) return
            // The car's own stop may have started an end; see how that turns out first.
            if (ClaudeEnder.isEnding) {
                main.postDelayed(this, LEFT_CAR_RETRY_MS)
                return
            }
            // A wake that is still on its way hasn't become a conversation yet; it must not become one now.
            val waking = WakeReporter.status.value.state == WakeState.WAKING && ClaudeAssistant.wokenInCar
            if ((ClaudeSession.startedInCar || waking) && ClaudeAutoApp.from(app).settings.endOnCarDisconnect) {
                // If Claude's microphone was never told apart from others, take any for Claude's.
                val done = ClaudeEnder.end(app, auto = true, leftCar = true, forced = !waking && ClaudeSession.neverHeard)
                if (!done) main.postDelayed(this, LEFT_CAR_RETRY_MS)
            }
        } }
        val changed = Observer<Int> { type ->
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
        observer = changed
        type = CarConnection(app).type.also { it.observeForever(changed) }
    }

    /**
     * Asks again now and in the next seconds. Android can hold back the news of a disconnect for
     * minutes once the car has let go of this app; observing afresh asks the car host directly.
     */
    fun recheck() {
        for (delay in RECHECK_MS) main.postDelayed({
            val source = type ?: return@postDelayed
            val changed = observer ?: return@postDelayed
            source.removeObserver(changed)
            source.observeForever(changed)
        }, delay)
    }
}
