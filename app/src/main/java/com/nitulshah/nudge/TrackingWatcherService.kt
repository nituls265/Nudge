package com.nitulshah.nudge

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Small always-on service that keeps the parts of tracking running that must not
 * depend on the accessibility service:
 *  - unlock, session and call tracking (shared with the accessibility service);
 *  - in Precision mode, noticing a feed app opening while scroll tracking is
 *    paused, so Nudge can offer to resume it.
 *
 * It does no work between events beyond a cheap check, and only reads usage
 * stats while scroll tracking is paused and the screen is on.
 */
class TrackingWatcherService : Service() {

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val prompter = ReenablePrompter()
    private lateinit var prefs: TrackingPrefs
    private var foreground: UsageAccess.ForegroundWatcher? = null

    override fun onBind(intent: Intent?): IBinder? = null

    // Set once this service holds the shared session tracker, so onDestroy only
    // releases what it acquired (the accessibility service may hold it too).
    private var trackerAcquired = false

    override fun onCreate() {
        super.onCreate()
        prefs = TrackingPrefs(this)
        NotificationHelper.createChannel(applicationContext)
        try {
            startAsForeground()
        } catch (e: Exception) {
            // Android can refuse a foreground start (for example when it restarts
            // this service while the app is in the background). This service shares
            // a process with the accessibility service, so an uncaught exception here
            // would kill it too and wipe the live counters. Stand down instead; the
            // next app open or reboot starts the watcher again from an allowed place.
            e.printStackTrace()
            stopSelf()
            return
        }
        SessionTracker.acquire(applicationContext)
        trackerAcquired = true
        foreground = UsageAccess.ForegroundWatcher(applicationContext)
        scope.launch { loop() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        if (trackerAcquired) {
            trackerAcquired = false
            SessionTracker.release(applicationContext)
        }
        scope.cancel()
        super.onDestroy()
    }

    private fun startAsForeground() {
        val notification = NotificationHelper.watcherNotification(
            this,
            standardMode = currentMode() == TrackingMode.STANDARD
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceCompat.startForeground(
                this, NotificationHelper.WATCHER_NOTIFICATION_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NotificationHelper.WATCHER_NOTIFICATION_ID, notification)
        }
    }

    private fun currentMode(): TrackingMode? =
        prefs.mode(isAccessibilityServiceEnabled(this, MyAccessibilityService::class.java))

    private suspend fun loop() {
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager
        while (scope.isActive) {
            if (!shouldRun(this)) { stopSelf(); return }

            val polling = prefs.pausedByNudge &&
                power.isInteractive &&
                UsageAccess.isGranted(this)

            if (polling) {
                tick()
                delay(POLL_MS)
            } else {
                // Nothing to watch for: forget stale foreground info and check
                // again in a while.
                foreground?.reset()
                delay(IDLE_MS)
            }
        }
    }

    private val resumeWatcher by lazy {
        ResumeWatcher(
            store = prefs,
            actions = object : ResumeActions {
                override fun showResumePrompt(feedPackage: String) =
                    NotificationHelper.sendResumePrompt(
                        applicationContext, NotificationHelper.appLabel(applicationContext, feedPackage)
                    )
                override fun pauseEnded() =
                    NotificationHelper.clearPauseNotifications(applicationContext)
            },
            prompter = prompter
        )
    }

    private fun tick() {
        resumeWatcher.tick(
            foregroundPackage = foreground?.poll(),
            serviceEnabled    = isAccessibilityServiceEnabled(this, MyAccessibilityService::class.java),
            nowMs             = System.currentTimeMillis()
        )
    }

    companion object {
        private const val POLL_MS = 1_000L
        private const val IDLE_MS = 15_000L

        /** Whether the watcher should be running for the current settings. */
        fun shouldRun(context: Context): Boolean {
            val prefs = TrackingPrefs(context)
            val serviceOn = isAccessibilityServiceEnabled(context, MyAccessibilityService::class.java)
            return when (prefs.mode(serviceOn)) {
                TrackingMode.STANDARD  -> true
                // Only worth running once scroll tracking is on, or while it is paused
                // and waiting to be resumed.
                TrackingMode.PRECISION -> prefs.pauseForConflicts && (serviceOn || prefs.pausedByNudge)
                null                   -> false
            }
        }

        /** Starts or stops the watcher to match the settings. Safe to call anytime. */
        fun sync(context: Context) {
            val app = context.applicationContext
            val intent = Intent(app, TrackingWatcherService::class.java)
            if (shouldRun(app)) {
                try {
                    androidx.core.content.ContextCompat.startForegroundService(app, intent)
                } catch (e: Exception) {
                    // Android can refuse to start a foreground service from the
                    // background. The next time the app is opened or the phone
                    // restarts, this runs again from somewhere that is allowed.
                    e.printStackTrace()
                }
            } else {
                app.stopService(intent)
            }
        }
    }
}
