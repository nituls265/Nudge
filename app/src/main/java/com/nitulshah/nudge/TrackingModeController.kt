package com.nitulshah.nudge

import android.content.Context

/** The one place that changes tracking mode, so every side effect happens together. */
object TrackingModeController {

    /** Re-reads the effective mode (call on app start and when returning to the app). */
    fun refresh(context: Context) {
        val app = context.applicationContext
        val prefs = TrackingPrefs(app)
        val serviceOn = isAccessibilityServiceEnabled(app, MyAccessibilityService::class.java)
        prefs.adoptLegacyPrecision(serviceOn)
        TrackingState._mode.value = prefs.mode(serviceOn)
    }

    fun choose(context: Context, mode: TrackingMode) {
        val app = context.applicationContext
        TrackingPrefs(app).chooseMode(mode)
        refresh(app)
        // Standard mode never uses the accessibility service; if it is on, stop it.
        if (mode == TrackingMode.STANDARD) MyAccessibilityService.stopIfRunning()
        TrackingWatcherService.sync(app)
    }

    fun setPauseForConflicts(context: Context, enabled: Boolean) {
        val app = context.applicationContext
        val prefs = TrackingPrefs(app)
        prefs.pauseForConflicts = enabled
        // Turning it off is an answer to the one-time banking notice too.
        if (!enabled) prefs.legacyNoticeDismissed = true
        TrackingWatcherService.sync(app)
    }
}
