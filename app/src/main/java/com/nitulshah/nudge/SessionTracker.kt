package com.nitulshah.nudge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import androidx.core.content.ContextCompat
import com.nitulshah.nudge.data.DayBoundary
import com.nitulshah.nudge.data.NudgeRepository
import com.nitulshah.nudge.data.UnlockDay
import com.nitulshah.nudge.TrackingState._avgSessionMin
import com.nitulshah.nudge.TrackingState._firstUnlockMs
import com.nitulshah.nudge.TrackingState._lastUnlockMs
import com.nitulshah.nudge.TrackingState._longestSessionMin
import com.nitulshah.nudge.TrackingState._unlockCount
import com.nitulshah.nudge.TrackingState.hourlyScrollCounts
import com.nitulshah.nudge.TrackingState.resetScrollCount
import com.nitulshah.nudge.TrackingState.resetUnlockCount
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * Unlock, session-length and call-time tracking.
 *
 * This work used to live inside the accessibility service, so it stopped whenever
 * that service did. It is now owned by whichever host is alive: the accessibility
 * service (scroll tracking) and the watcher service each [acquire] it on start and
 * [release] it on stop. It runs while at least one host holds it, so the two can
 * overlap without double counting.
 */
object SessionTracker {

    private var holders = 0
    private var scope: CoroutineScope? = null
    private var appContext: Context? = null

    private var lastUnlockSaveTime = 0L
    private val hourlyUnlockCounts = java.util.concurrent.ConcurrentHashMap<Int, Int>()

    // AudioManager.MODE_IN_CALL covers native calls, MODE_IN_COMMUNICATION covers
    // VoIP (WhatsApp, Zoom, Meet…). Time in either mode is excluded from the
    // session length so calls don't penalise the Session Behaviour metric.
    private var audioManager: AudioManager? = null
    private var sessionCallMs   = 0L
    private var callModeStartMs = 0L
    private var audioPollingJob: Job? = null
    private var audioModeListener: AudioManager.OnModeChangedListener? = null

    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_USER_PRESENT -> onPhoneUnlocked()
                Intent.ACTION_SCREEN_OFF   -> onScreenOff()
            }
        }
    }

    /** Whether any host currently holds the tracker. */
    val isRunning: Boolean get() = holders > 0

    fun acquire(context: Context) {
        holders++
        if (holders > 1) return
        val app = context.applicationContext
        appContext = app
        scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        audioManager = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        start(app)
    }

    fun release(@Suppress("UNUSED_PARAMETER") context: Context) {
        if (holders == 0) return
        holders--
        if (holders > 0) return
        stop()
    }

    private fun start(app: Context) {
        if (TrackingState.currentDayString.isEmpty()) TrackingState.currentDayString = DayBoundary.today()
        val today = DayBoundary.today()
        val prefs = app.getSharedPreferences("NudgePrefs", Context.MODE_PRIVATE)

        // Unlock state from before this start. A first-unlock stamp from an earlier
        // day means the midnight reset was missed, so that state is stale.
        val firstUnlockMs = prefs.getLong("TODAY_FIRST_UNLOCK_MS", 0L)
        val stale = firstUnlockMs > 0L && DayBoundary.keyOf(firstUnlockMs) != today
        if (stale) {
            resetUnlockCount()
            prefs.edit()
                .putInt("CURRENT_UNLOCK_COUNT", 0)
                .putLong("SESSION_START_MS", 0L)
                .putLong("TODAY_FIRST_UNLOCK_MS", 0L)
                .putLong("TODAY_LAST_UNLOCK_MS", 0L)
                .putLong("TODAY_TOTAL_SESSION_MS", 0L)
                .putInt("TODAY_COMPLETED_SESSIONS", 0)
                .putFloat("TODAY_AVG_SESSION_MIN", 0f)
                .putInt("TODAY_LONGEST_SESSION_MIN", 0)
                .apply()
        } else {
            _unlockCount.value       = prefs.getInt("CURRENT_UNLOCK_COUNT", 0)
            _firstUnlockMs.value     = firstUnlockMs
            _lastUnlockMs.value      = prefs.getLong("TODAY_LAST_UNLOCK_MS", 0L)
            _avgSessionMin.value     = prefs.getFloat("TODAY_AVG_SESSION_MIN", 0f)
            _longestSessionMin.value = prefs.getInt("TODAY_LONGEST_SESSION_MIN", 0)
        }

        scope?.launch(Dispatchers.IO) {
            try {
                NudgeRepository.get(app).unlockHoursForDate(today)
                    .forEach { hourlyUnlockCounts[it.hour] = it.count }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        app.registerReceiver(unlockReceiver, filter)
    }

    private fun stop() {
        stopCallModePolling()
        try { appContext?.unregisterReceiver(unlockReceiver) } catch (e: Exception) { e.printStackTrace() }
        scope?.cancel()
        scope = null
        appContext = null
    }

    // ── Unlock event handlers ─────────────────────────────────────────────────

    private fun onPhoneUnlocked() {
        val app = appContext ?: return
        val now = System.currentTimeMillis()
        val today = DayBoundary.today()
        val repository = NudgeRepository.get(app)

        val currentDayString = TrackingState.currentDayString
        if (currentDayString.isNotEmpty() && currentDayString != today) {
            // A new day started between the last scroll and this unlock.
            // Save yesterday's scroll total and reset so that when the first
            // scroll event arrives today it doesn't inherit the old count.
            val prevDate  = currentDayString
            val prevCount = TrackingState._scrollCount.value
            val prevHours = hourlyScrollCounts.toMap()
            val prevApps  = TrackingState._appScrollCounts.value.toMap()
            scope?.launch(Dispatchers.IO) {
                try {
                    repository.persistScrollDay(prevDate, prevCount, prevHours, prevApps)
                } catch (e: Exception) { e.printStackTrace() }
            }
            resetScrollCount()
            hourlyScrollCounts.clear()
            resetUnlockCount()
            hourlyUnlockCounts.clear()
        }
        TrackingState.currentDayString = today

        val prefs = app.getSharedPreferences("NudgePrefs", Context.MODE_PRIVATE)

        val newCount = _unlockCount.value + 1
        _unlockCount.value = newCount

        prefs.edit().putLong("SESSION_START_MS", now).apply()

        // Reset call exclusion counters for this new session and start polling
        sessionCallMs   = 0L
        callModeStartMs = 0L
        startCallModePolling()

        if (_firstUnlockMs.value == 0L) {
            _firstUnlockMs.value = now
            prefs.edit().putLong("TODAY_FIRST_UNLOCK_MS", now).apply()
        }

        _lastUnlockMs.value = now
        prefs.edit()
            .putInt("CURRENT_UNLOCK_COUNT", newCount)
            .putLong("TODAY_LAST_UNLOCK_MS", now)
            .apply()

        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        hourlyUnlockCounts[hour] = (hourlyUnlockCounts[hour] ?: 0) + 1

        saveUnlockToDatabase(today)
    }

    private fun onScreenOff() {
        val app = appContext ?: return
        val now   = System.currentTimeMillis()
        val prefs = app.getSharedPreferences("NudgePrefs", Context.MODE_PRIVATE)
        val sessionStart = prefs.getLong("SESSION_START_MS", 0L)
        if (sessionStart == 0L) return

        // Stop audio polling and flush any in-progress call segment
        stopCallModePolling(flushAt = now)

        val rawDurationMs = now - sessionStart

        // Subtract time spent on calls/video calls so they don't penalise the
        // Session Behaviour metric.  Clamp to zero in case of any clock skew.
        val billableDurationMs  = (rawDurationMs - sessionCallMs).coerceAtLeast(0L)
        val billableDurationMin = billableDurationMs / 60_000f

        val totalMs           = prefs.getLong("TODAY_TOTAL_SESSION_MS", 0L) + billableDurationMs
        val completedSessions = prefs.getInt("TODAY_COMPLETED_SESSIONS", 0) + 1
        val newAvgMin         = (totalMs / completedSessions / 60_000f)
        val newLongest        = maxOf(_longestSessionMin.value, billableDurationMin.toInt())

        _avgSessionMin.value     = newAvgMin
        _longestSessionMin.value = newLongest

        prefs.edit()
            .putLong("SESSION_START_MS", 0L)
            .putLong("TODAY_TOTAL_SESSION_MS", totalMs)
            .putInt("TODAY_COMPLETED_SESSIONS", completedSessions)
            .putFloat("TODAY_AVG_SESSION_MIN", newAvgMin)
            .putInt("TODAY_LONGEST_SESSION_MIN", newLongest)
            .apply()

        saveUnlockToDatabase(DayBoundary.today())
    }

    // ── Call-mode tracking ────────────────────────────────────────────────────
    // On API 31+ (S) AudioManager.OnModeChangedListener is event-driven. On older
    // levels (24-30) it doesn't exist, so fall back to reading AudioManager.mode
    // every 8 seconds (a single binder read; worst-case ±8 s error on a call).

    private fun isCallMode(am: AudioManager): Boolean =
        am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION

    private fun updateCallMode(isInCall: Boolean, now: Long = System.currentTimeMillis()) {
        if (isInCall) {
            if (callModeStartMs == 0L) callModeStartMs = now   // call just started
        } else {
            if (callModeStartMs > 0L) {
                sessionCallMs  += (now - callModeStartMs)       // call just ended
                callModeStartMs = 0L
            }
        }
    }

    private fun startCallModePolling() {
        val am  = audioManager ?: return
        val app = appContext ?: return
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            audioModeListener?.let { am.removeOnModeChangedListener(it) }
            val listener = AudioManager.OnModeChangedListener { mode ->
                updateCallMode(
                    mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
                )
            }
            audioModeListener = listener
            am.addOnModeChangedListener(ContextCompat.getMainExecutor(app), listener)
            // Capture the mode as it stands right now, in case a call is already in progress.
            updateCallMode(isCallMode(am))
        } else {
            audioPollingJob?.cancel()
            audioPollingJob = scope?.launch {
                while (true) {
                    updateCallMode(isCallMode(am), System.currentTimeMillis())
                    delay(8_000L)
                }
            }
        }
    }

    /** Stop call-mode tracking and flush any open call segment up to [flushAt]. */
    private fun stopCallModePolling(flushAt: Long = System.currentTimeMillis()) {
        val am = audioManager
        if (am != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            audioModeListener?.let { am.removeOnModeChangedListener(it) }
        }
        audioModeListener = null
        audioPollingJob?.cancel()
        audioPollingJob = null
        if (callModeStartMs > 0L) {
            sessionCallMs  += (flushAt - callModeStartMs)
            callModeStartMs = 0L
        }
    }

    private fun saveUnlockToDatabase(date: String) {
        val app = appContext ?: return
        val now = System.currentTimeMillis()
        if (now - lastUnlockSaveTime < 2000) return
        lastUnlockSaveTime = now

        val snapshot = UnlockDay(
            date               = date,
            count              = _unlockCount.value,
            firstUnlockMs      = _firstUnlockMs.value,
            lastUnlockMs       = _lastUnlockMs.value,
            avgSessionMin      = _avgSessionMin.value,
            longestSessionMin  = _longestSessionMin.value
        )
        val hourSnapshot = hourlyUnlockCounts.toMap()

        scope?.launch(Dispatchers.IO) {
            try {
                // Atomic: unlock summary + hourly buckets written all-or-nothing.
                NudgeRepository.get(app).persistUnlockDay(snapshot, hourSnapshot)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    /** Clears the in-memory hourly unlock buckets (used by the midnight reset). */
    internal fun clearHourlyUnlocks() = hourlyUnlockCounts.clear()
}
