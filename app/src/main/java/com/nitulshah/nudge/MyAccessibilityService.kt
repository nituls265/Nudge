package com.nitulshah.nudge

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.util.DisplayMetrics
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import com.nitulshah.nudge.data.DayBoundary
import com.nitulshah.nudge.data.NudgeRepository
import com.nitulshah.nudge.TrackingState._appScrollCounts
import com.nitulshah.nudge.TrackingState._avgSessionMin
import com.nitulshah.nudge.TrackingState._firstUnlockMs
import com.nitulshah.nudge.TrackingState._interventionState
import com.nitulshah.nudge.TrackingState._isBubbleVisible
import com.nitulshah.nudge.TrackingState._isPaused
import com.nitulshah.nudge.TrackingState._lastUnlockMs
import com.nitulshah.nudge.TrackingState._longestSessionMin
import com.nitulshah.nudge.TrackingState._scrollCount
import com.nitulshah.nudge.TrackingState._scrollTimestamps
import com.nitulshah.nudge.TrackingState._unlockCount
import com.nitulshah.nudge.TrackingState.currentDayString
import com.nitulshah.nudge.TrackingState.hourlyScrollCounts
import com.nitulshah.nudge.TrackingState.interventionState
import com.nitulshah.nudge.TrackingState.isBubbleVisible
import com.nitulshah.nudge.TrackingState.resetScrollCount
import com.nitulshah.nudge.TrackingState.resetUnlockCount
import org.json.JSONObject
import java.util.Calendar
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.math.abs

class MyAccessibilityService : AccessibilityService() {

    private var bubbleView: View? = null
    private lateinit var windowManager: WindowManager
    private var bubbleTextView: TextView? = null

    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    // Single persistence coordinator shared with the ViewModel + ResetWorker.
    // `by lazy` defers construction until first use (inside IO coroutines, after
    // the service is attached and applicationContext is valid).
    private val repository by lazy { NudgeRepository.get(applicationContext) }

    // Steps aside when a conflicting app (one that refuses to run beside an
    // accessibility service) comes to the front. See ConflictCoordinator.
    private val trackingPrefs by lazy { TrackingPrefs(applicationContext) }
    private val conflictCoordinator by lazy {
        ConflictCoordinator(
            config = {
                ConflictConfig(
                    pauseForConflicts = trackingPrefs.pauseForConflicts,
                    conflictApps      = trackingPrefs.conflictApps,
                    ownPackage        = packageName
                )
            },
            actions = object : ConflictActions {
                override fun flushCounts() = persistScrollSnapshotNow()
                override fun removeBubble() { this@MyAccessibilityService.removeBubble() }
                override fun markPaused(pkg: String, nowMs: Long) = trackingPrefs.markPaused(pkg, nowMs)
                override fun notifyPaused(pkg: String) = NotificationHelper.sendPaused(
                    applicationContext, NotificationHelper.appLabel(applicationContext, pkg)
                )
                override fun disableService() = disableSelf()
            }
        )
    }

    // Intervention state
    private var interventionScrollBase = 0
    private var cooldownJob: Job? = null
    private var pulseAnimator: ValueAnimator? = null

    // Scroll heuristic state
    private var lastSaveTime = 0L
    private var lastWindowStateChangeTime = 0L
    private var lastTextChangeTime = 0L
    private var lastProgrammaticScrollTime = 0L
    private var previousItemCount = -1
    private var lastScrollEventTime = 0L
    private var lastDiagonalScrollTime = 0L

    // ── Hot-path caches (main-thread only) ────────────────────────────────────
    // onAccessibilityEvent runs on the main thread for EVERY scroll event.
    // Re-deriving the day key and serialising the app map to JSON on each event
    // caused main-thread work and battery drain at high scroll velocity. The
    // memoised day bounds below mean the day key is only recomputed (via
    // DayBoundary) once per day; within the day the hot path is allocation-free.
    // `calendar` is reused only for cheap per-event hour-of-day extraction.
    // NOT thread-safe — only touch from the main thread.
    private val calendar   = Calendar.getInstance()
    private var cachedDate     = ""
    private var dayStartMs     = 0L
    private var nextMidnightMs = 0L

    // Set once this service holds the shared session tracker, so onDestroy only
    // releases what it acquired.
    private var trackerAcquired = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this

        // Standard mode never uses this service. If it was switched on anyway,
        // switch it straight off again.
        if (TrackingPrefs(applicationContext).storedMode == TrackingMode.STANDARD.name) {
            disableSelf()
            return
        }
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        currentDayString = DayBoundary.today()

        val prefs = getSharedPreferences("NudgePrefs", Context.MODE_PRIVATE)

        val lastSavedDate = prefs.getString("LAST_SCROLL_DATE", "") ?: ""
        val isStale = lastSavedDate.isNotEmpty() && lastSavedDate != currentDayString

        if (isStale) {
            prefs.edit()
                .putInt("CURRENT_SCROLL_COUNT", 0)
                .putInt("CURRENT_UNLOCK_COUNT", 0)
                .putLong("SESSION_START_MS", 0L)
                .putLong("TODAY_FIRST_UNLOCK_MS", 0L)
                .putLong("TODAY_LAST_UNLOCK_MS", 0L)
                .putLong("TODAY_TOTAL_SESSION_MS", 0L)
                .putInt("TODAY_COMPLETED_SESSIONS", 0)
                .putFloat("TODAY_AVG_SESSION_MIN", 0f)
                .putInt("TODAY_LONGEST_SESSION_MIN", 0)
                .putString("APP_SCROLL_COUNTS", "{}")
                .apply()
        }

        val savedScrollCount = if (isStale) 0 else prefs.getInt("CURRENT_SCROLL_COUNT", 0)
        _scrollCount.value = savedScrollCount

        if (!isStale) {
            val json = JSONObject(prefs.getString("APP_SCROLL_COUNTS", "{}") ?: "{}")
            val map = mutableMapOf<String, Int>()
            json.keys().forEach { key -> map[key] = json.getInt(key) }
            _appScrollCounts.value = map
        }

        // Stamp today as the active date immediately.
        // ResetWorker sets LAST_SCROLL_DATE = yesterday at midnight; without this,
        // any mid-day service restart sees isStale=true and wipes today's count.
        prefs.edit().putString("LAST_SCROLL_DATE", currentDayString).apply()

        serviceScope.launch(Dispatchers.IO) {
            try {
                // Always prefer the DB entry for today — it is saved every 2 s
                // and survives a force-stop better than in-memory SharedPrefs.
                repository.scrollDay(currentDayString)?.let { today ->
                    if (today.count > _scrollCount.value) {
                        _scrollCount.value = today.count
                        // Sync SharedPrefs so the next restart gets this value
                        prefs.edit().putInt("CURRENT_SCROLL_COUNT", today.count).apply()
                    }
                }
                repository.scrollHoursForDate(currentDayString)
                    .forEach { hourlyScrollCounts[it.hour] = it.count }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        // Unlock, session and call tracking is shared with the watcher service.
        SessionTracker.acquire(applicationContext)
        trackerAcquired = true

        // Scroll tracking is on (again): any pause Nudge made is over.
        if (trackingPrefs.pausedByNudge) {
            trackingPrefs.clearPause()
            NotificationHelper.clearPauseNotifications(applicationContext)
        }
        TrackingWatcherService.sync(applicationContext)

        serviceScope.launch {
            isBubbleVisible.collect { if (it) showBubble() else removeBubble() }
        }

        // Observe intervention state: drive cooldown timer and bubble visuals
        serviceScope.launch {
            interventionState.collect { state ->
                when (state) {
                    InterventionState.Cooldown -> {
                        cooldownJob?.cancel()
                        cooldownJob = serviceScope.launch {
                            delay(45 * 60_000L)
                            _interventionState.value = InterventionState.Idle
                        }
                    }
                    else -> {
                        cooldownJob?.cancel()
                        cooldownJob = null
                    }
                }
                when (state) {
                    InterventionState.Level1 -> if (isBubbleVisible.value) startAmberPulse()
                    else -> stopAmberPulse()
                }
            }
        }
    }

    // ── Bubble UI ─────────────────────────────────────────────────────────────

    private fun showBubble() {
        if (bubbleView != null) return
        val inflater = LayoutInflater.from(this)
        bubbleView = inflater.inflate(R.layout.bubble_layout, null)
        bubbleTextView = bubbleView?.findViewById(R.id.bubble_text_view)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0; y = 300
        }

        bubbleView?.setOnTouchListener(object : View.OnTouchListener {
            private var initialX = 0; private var initialY = 0
            private var initialTouchX = 0f; private var initialTouchY = 0f
            private var isDragging = false

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x; initialY = params.y
                        initialTouchX = event.rawX; initialTouchY = event.rawY
                        isDragging = false; return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - initialTouchX; val dy = event.rawY - initialTouchY
                        if (abs(dx) > 10 || abs(dy) > 10) isDragging = true
                        if (isDragging) {
                            params.x = initialX + dx.toInt(); params.y = initialY + dy.toInt()
                            windowManager.updateViewLayout(bubbleView, params)
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> { if (isDragging) snapToEdge(params); return true }
                }
                return false
            }
        })

        try {
            windowManager.addView(bubbleView, params)
            updateBubbleText()
            if (_interventionState.value == InterventionState.Level1) startAmberPulse()
        } catch (e: Exception) { e.printStackTrace() }
    }

    private fun snapToEdge(params: WindowManager.LayoutParams) {
        val dm = DisplayMetrics().also { windowManager.defaultDisplay.getMetrics(it) }
        val targetX = if (params.x + (bubbleView?.width ?: 0) / 2 < dm.widthPixels / 2) 0
                      else dm.widthPixels - (bubbleView?.width ?: 0)
        ValueAnimator.ofInt(params.x, targetX).apply {
            duration = 200; interpolator = DecelerateInterpolator()
            addUpdateListener { animation ->
                params.x = animation.animatedValue as Int
                if (bubbleView?.isAttachedToWindow == true) windowManager.updateViewLayout(bubbleView, params)
            }
            start()
        }
    }

    private fun removeBubble() {
        stopAmberPulse()
        bubbleView?.let { view ->
            if (view.isAttachedToWindow) try { windowManager.removeView(view) } catch (e: IllegalArgumentException) { e.printStackTrace() }
            bubbleView = null; bubbleTextView = null
        }
    }

    private fun performHeartbeatAnimation(view: View) {
        view.animate().cancel()
        view.animate().scaleX(1.2f).scaleY(1.2f).setDuration(100).withEndAction {
            view.animate().scaleX(1.0f).scaleY(1.0f).setDuration(100).start()
        }.start()
    }

    private fun updateBubbleText() {
        bubbleTextView?.let { tv ->
            tv.text = _scrollCount.value.toString()
            bubbleView?.let { performHeartbeatAnimation(it) }
        }
    }

    private fun startAmberPulse() {
        bubbleTextView?.setTextColor(Color.parseColor("#FFAA00"))
        pulseAnimator?.cancel()
        pulseAnimator = ValueAnimator.ofFloat(1f, 1.25f, 1f).apply {
            duration = 900
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            addUpdateListener { anim ->
                val s = anim.animatedValue as Float
                bubbleView?.scaleX = s
                bubbleView?.scaleY = s
            }
            start()
        }
    }

    private fun stopAmberPulse() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        bubbleView?.scaleX = 1f
        bubbleView?.scaleY = 1f
        bubbleTextView?.setTextColor(Color.WHITE)
    }

    // ── Intervention check ────────────────────────────────────────────────────

    private fun checkIntervention(count: Int) {
        // Only intervene if the user has opted in by enabling the bubble
        if (!_isBubbleVisible.value) return

        val velocity = _scrollTimestamps.value.size

        when (_interventionState.value) {
            InterventionState.Idle -> {
                if (velocity >= VELOCITY_THRESHOLD) {
                    _interventionState.value = InterventionState.Level1
                    interventionScrollBase = count
                    AnalyticsHelper.logInterventionTriggered(1)
                }
            }
            InterventionState.Level1 -> {
                if (count - interventionScrollBase >= ESCALATION_THRESHOLD) {
                    _interventionState.value = InterventionState.Level2
                    interventionScrollBase = count
                    NotificationHelper.sendLevel2Notification(applicationContext)
                    AnalyticsHelper.logInterventionTriggered(2)
                }
            }
            InterventionState.Level2 -> {
                if (count - interventionScrollBase >= ESCALATION_THRESHOLD) {
                    _interventionState.value = InterventionState.Level3
                    try {
                        val intent = Intent(applicationContext, InterventionActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        }
                        applicationContext.startActivity(intent)
                        AnalyticsHelper.logInterventionTriggered(3)
                    } catch (e: Exception) {
                        // Activity launch failed (background launch restriction on Android 12+)
                        // Fall back gracefully — stay at Level3 state without the overlay
                        e.printStackTrace()
                    }
                }
            }
            else -> {}
        }
    }

    // ── Scroll event handling ─────────────────────────────────────────────────

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val packageName = event.packageName?.toString() ?: ""
        // Before anything else, including the user's own pause: a conflicting
        // app must never find the service running.
        if (conflictCoordinator.onEvent(packageName)) return
        if (_isPaused.value) return
        val now = System.currentTimeMillis()

        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            lastWindowStateChangeTime = now; return
        }
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) {
            lastTextChangeTime = now; return
        }
        if (event.eventType != AccessibilityEvent.TYPE_VIEW_SCROLLED) return

        // Never count scrolling inside Nudge itself — e.g. the bottom-nav
        // HorizontalPager fires TYPE_VIEW_SCROLLED as it animates between tabs,
        // which would otherwise log a tab switch as a doom-scroll.
        if (packageName == applicationContext.packageName) return

        if (packageName.contains("inputmethod") || packageName.contains("keyboard") || packageName.contains("gboard")) return
        if (now - lastWindowStateChangeTime < 500) return
        if (now - lastTextChangeTime < 500) return

        val className = event.className?.toString() ?: ""
        if (className.contains("EditText", ignoreCase = true)) return

        val isWebView = className.contains("WebView", ignoreCase = true)
        val isBrowser = packageName == "com.android.chrome"         ||
                        packageName == "org.mozilla.firefox"        ||
                        packageName == "com.microsoft.emmx"         ||
                        packageName == "com.brave.browser"          ||
                        packageName == "com.sec.android.app.sbrowser" ||
                        packageName.startsWith("com.opera")

        // API 28+: scroll deltas are only available on P+. Use them to drop
        // events that aren't genuine vertical feed scrolling.
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            // Zero-delta reflow / auto-scroll in native apps. Browsers are exempt
            // because Chrome's Blink renderer fires real user scrolls with deltas 0.
            if (!isWebView && !isBrowser && event.scrollDeltaX == 0 && event.scrollDeltaY == 0) return

            // Purely horizontal = chart scrub / carousel / gallery — never feed scrolling.
            if (event.scrollDeltaX != 0 && event.scrollDeltaY == 0) return

            // Diagonal (both axes move together) = 2D pan/zoom, e.g. pinch-zooming
            // a document/photo or dragging a map — the focal point shifts in both
            // directions at once. Real feed scrolling only ever moves one axis.
            // Excludes the (-1,-1) "delta unsupported" sentinel, which isn't a
            // real movement and is relied on elsewhere (e.g. launcher swipes).
            if (event.scrollDeltaX != 0 && event.scrollDeltaY != 0 &&
                !(event.scrollDeltaX == -1 && event.scrollDeltaY == -1)) {
                lastDiagonalScrollTime = now
                return
            }

            // A pinch/pan gesture's trailing momentum often decays into a final
            // single-axis delta right as fingers lift, which wouldn't match the
            // diagonal check above on its own. Suppress anything landing shortly
            // after a detected diagonal event so that settle motion doesn't
            // sneak through as a lone "scroll". A slow, deliberate pinch fires
            // accessibility events much less often than a fast flick — gaps of
            // over a second between successive diagonal events are normal — so
            // this window has to be wide enough to bridge those gaps, not just
            // the quick trailing-momentum case.
            if (now - lastDiagonalScrollTime < 2000) return

            // No-usable-vertical-movement signature inside a WebView/browser: NO
            // usable delta (-1 is the "unknown" sentinel) AND the vertical
            // position never moved (sY==0). This covers two cases: an embedded
            // widget absorbing the gesture entirely — e.g. scrubbing a stock
            // chart in Google Search results (cls=WebView, dX=-1 dY=-1 sX=0
            // sY=0) — and a purely horizontal element like a stories/reels tray
            // on a page opened in the browser, which reports a real, moving sX
            // but sY stuck at 0 (cls=View, dX=-1 dY=-1 sX=265→3001 sY=0).
            //
            // Crucially this no longer filters NORMAL browser scrolling: Chrome's
            // compositor fires frequent FrameLayout events with a real, usable
            // delta (dY=265) at position 0/0 — those never hit the sentinel
            // branch, so genuine vertical scroll always keeps counting.
            if ((isWebView || isBrowser) &&
                event.scrollDeltaX == -1 && event.scrollDeltaY == -1 &&
                event.scrollY == 0) return
        }

        // Browser/WebView engines can fire one event per pixel of scroll distance —
        // debounce so a single flick doesn't inflate the count.
        if (isWebView || isBrowser) {
            if (now - lastScrollEventTime < 600) return
        }

        val currentItemCount = event.itemCount
        if (currentItemCount > 0) {
            if (previousItemCount > 0 && currentItemCount != previousItemCount) {
                previousItemCount = currentItemCount; lastProgrammaticScrollTime = now; return
            }
            previousItemCount = currentItemCount
        }
        if (now - lastProgrammaticScrollTime < 500) return

        val timeSinceLastScroll = now - lastScrollEventTime
        lastScrollEventTime = now
        if (timeSinceLastScroll < 400) return

        val today = currentDate(now)
        if (currentDayString.isNotEmpty() && currentDayString != today) {
            val finalDate  = currentDayString
            val finalCount = _scrollCount.value
            val finalHours = hourlyScrollCounts.toMap()
            val finalApps  = _appScrollCounts.value.toMap()
            serviceScope.launch(Dispatchers.IO) {
                try {
                    // Atomic: the final day's total + hours + per-app rows are
                    // written all-or-nothing, so a crash at the rollover boundary
                    // can never leave yesterday half-saved.
                    repository.persistScrollDay(finalDate, finalCount, finalHours, finalApps)
                } catch (e: Exception) { e.printStackTrace() }
            }
            resetScrollCount(); hourlyScrollCounts.clear()

            // Also reset unlock/session state if ResetWorker missed midnight
            resetUnlockCount(); SessionTracker.clearHourlyUnlocks()
            getSharedPreferences("NudgePrefs", Context.MODE_PRIVATE).edit()
                .putInt("CURRENT_UNLOCK_COUNT", 0)
                .putLong("SESSION_START_MS", 0L)
                .putLong("TODAY_FIRST_UNLOCK_MS", 0L)
                .putLong("TODAY_LAST_UNLOCK_MS", 0L)
                .putLong("TODAY_TOTAL_SESSION_MS", 0L)
                .putInt("TODAY_COMPLETED_SESSIONS", 0)
                .putFloat("TODAY_AVG_SESSION_MIN", 0f)
                .putInt("TODAY_LONGEST_SESSION_MIN", 0)
                .apply()
        }
        currentDayString = today

        val newCount = _scrollCount.value + 1
        _scrollCount.value = newCount

        // Trim the rolling 5-min window and append current timestamp atomically
        _scrollTimestamps.update { list -> list.filter { it > now - 5 * 60_000L } + now }

        try { checkIntervention(newCount) } catch (e: Exception) { e.printStackTrace() }

        calendar.timeInMillis = now
        val currentHour = calendar.get(Calendar.HOUR_OF_DAY)
        hourlyScrollCounts[currentHour] = (hourlyScrollCounts[currentHour] ?: 0) + 1

        val pkg = packageName.ifEmpty { "unknown" }
        _appScrollCounts.update { current ->
            current.toMutableMap().also { it[pkg] = (it[pkg] ?: 0) + 1 }
        }

        // Live recovery state (CURRENT_SCROLL_COUNT / LAST_SCROLL_DATE /
        // APP_SCROLL_COUNTS) is no longer serialised + written here on every
        // event. It is now persisted off the main thread inside the debounced
        // saveScrollToDatabase() below, alongside the DB write that is the
        // actual source of truth.
        if (_isBubbleVisible.value) updateBubbleText()
        saveScrollToDatabase(today, _scrollCount.value)
    }

    /**
     * Today's yyyy-MM-dd key, recomputed only when [now] falls outside the cached
     * day window [dayStartMs, nextMidnightMs). Keeps allocation out of the
     * per-scroll hot path while still reacting immediately to a midnight rollover,
     * manual clock change, or timezone shift (any of which moves [now] outside the
     * window). The once-per-day recompute delegates to DayBoundary so the key
     * format matches the ViewModel and ResetWorker exactly. Main-thread only.
     */
    private fun currentDate(now: Long): String {
        if (cachedDate.isEmpty() || now < dayStartMs || now >= nextMidnightMs) {
            cachedDate     = DayBoundary.keyOf(now)
            dayStartMs     = DayBoundary.startOfDayMillis(now)
            nextMidnightMs = DayBoundary.nextMidnightMillis(now)
        }
        return cachedDate
    }

    /**
     * Saves today's scroll counters right now, without the usual 2 s debounce and
     * outside this service's scope (which is cancelled when the service stops).
     */
    private fun persistScrollSnapshotNow() {
        val app   = applicationContext
        val date  = currentDayString.ifEmpty { DayBoundary.today() }
        val count = _scrollCount.value
        val hours = hourlyScrollCounts.toMap()
        val apps  = _appScrollCounts.value.toMap()
        app.getSharedPreferences("NudgePrefs", Context.MODE_PRIVATE).edit()
            .putInt("CURRENT_SCROLL_COUNT", count)
            .putString("LAST_SCROLL_DATE", date)
            .putString("APP_SCROLL_COUNTS", JSONObject(apps as Map<*, *>).toString())
            .commit()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                NudgeRepository.get(app).persistScrollDay(date, count, hours, apps)
            } catch (e: Exception) { e.printStackTrace() }
        }
    }

    private fun saveScrollToDatabase(date: String, count: Int) {
        val now = System.currentTimeMillis()
        if (now - lastSaveTime < 2000) return
        lastSaveTime = now
        val hourSnapshot = hourlyScrollCounts.toMap()
        val appSnapshot  = _appScrollCounts.value.toMap()
        serviceScope.launch(Dispatchers.IO) {
            try {
                // Atomic multi-table write via the repository.
                repository.persistScrollDay(date, count, hourSnapshot, appSnapshot)

                // Crash-recovery snapshot to SharedPreferences — off the main
                // thread and debounced with the DB save (2s). The DB rows above
                // are the source of truth; onServiceConnected prefers them over
                // prefs, so 2s granularity here is safe. JSON serialisation now
                // happens on Dispatchers.IO instead of per-event on main.
                val appJson = JSONObject(appSnapshot as Map<*, *>).toString()
                getSharedPreferences("NudgePrefs", Context.MODE_PRIVATE).edit()
                    .putInt("CURRENT_SCROLL_COUNT", count)
                    .putString("LAST_SCROLL_DATE", date)
                    .putString("APP_SCROLL_COUNTS", appJson)
                    .apply()
            } catch (e: Exception) { e.printStackTrace() }
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        cooldownJob?.cancel()
        removeBubble()
        if (instance === this) instance = null
        if (trackerAcquired) {
            trackerAcquired = false
            SessionTracker.release(applicationContext)
        }
        serviceScope.cancel()
    }

    companion object {
        @Volatile private var instance: MyAccessibilityService? = null

        /** Switches the service off if it is running (used when moving to Standard mode). */
        fun stopIfRunning() {
            instance?.disableSelf()
        }

        // Intervention thresholds
        private const val VELOCITY_THRESHOLD   = 100 // scrolls in 5 min to trigger Level 1
        private const val ESCALATION_THRESHOLD = 50  // additional scrolls per level escalation
    }
}
