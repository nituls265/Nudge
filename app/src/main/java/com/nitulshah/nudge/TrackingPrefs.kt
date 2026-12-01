package com.nitulshah.nudge

import android.content.Context
import android.content.SharedPreferences

/**
 * How Nudge gathers its numbers.
 *
 * - [STANDARD]: no accessibility service. Unlocks, sessions and time in feed apps
 *   only; scrolls are not counted. Never conflicts with apps that refuse to run
 *   next to an accessibility service.
 * - [PRECISION]: counts scrolls through the accessibility service. Can optionally
 *   pause itself while a conflicting app is open.
 */
enum class TrackingMode { STANDARD, PRECISION;
    companion object {
        fun fromName(name: String?): TrackingMode? = entries.firstOrNull { it.name == name }
    }
}

/**
 * The effective mode. A stored choice always wins. Someone who set Nudge up before
 * modes existed has no stored choice but already runs the accessibility service,
 * so they stay in Precision unchanged. A fresh install has neither, which means
 * the user still has to choose (null).
 */
fun resolveMode(stored: String?, accessibilityServiceEnabled: Boolean): TrackingMode? =
    TrackingMode.fromName(stored)
        ?: if (accessibilityServiceEnabled) TrackingMode.PRECISION else null

/** Persisted mode settings and pause state, in the app's existing prefs file. */
class TrackingPrefs(private val prefs: SharedPreferences) : PauseStore {

    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    )

    // ── Mode ──────────────────────────────────────────────────────────────────

    val storedMode: String? get() = prefs.getString(KEY_MODE, null)

    fun mode(accessibilityServiceEnabled: Boolean): TrackingMode? =
        resolveMode(storedMode, accessibilityServiceEnabled)

    /**
     * Someone who set Nudge up before modes existed has no stored choice, only a
     * running accessibility service. Remember them as Precision, so the mode
     * doesn't vanish the moment the service is switched off (for example when
     * Nudge pauses itself for a banking app). Leaves the conflict-pausing
     * setting alone: they opt in to that.
     */
    fun adoptLegacyPrecision(accessibilityServiceEnabled: Boolean) {
        if (storedMode == null && accessibilityServiceEnabled) {
            prefs.edit().putString(KEY_MODE, TrackingMode.PRECISION.name).apply()
        }
    }

    /** Records the user's choice. Choosing Precision turns conflict pausing on. */
    fun chooseMode(mode: TrackingMode) {
        prefs.edit()
            .putString(KEY_MODE, mode.name)
            .putBoolean(KEY_PAUSE_FOR_CONFLICTS, mode == TrackingMode.PRECISION)
            .apply()
        if (mode == TrackingMode.STANDARD) clearPause()
    }

    // ── Conflict pausing (Precision only) ─────────────────────────────────────

    /** Off for people who set up before modes existed, until they turn it on. */
    var pauseForConflicts: Boolean
        get() = prefs.getBoolean(KEY_PAUSE_FOR_CONFLICTS, false)
        set(value) { prefs.edit().putBoolean(KEY_PAUSE_FOR_CONFLICTS, value).apply() }

    override var conflictApps: Set<String>
        get() = prefs.getStringSet(KEY_CONFLICT_APPS, null) ?: AppLists.defaultConflictApps
        set(value) { prefs.edit().putStringSet(KEY_CONFLICT_APPS, value.toSet()).apply() }

    override var feedApps: Set<String>
        get() = prefs.getStringSet(KEY_FEED_APPS, null) ?: AppLists.defaultFeedApps
        set(value) { prefs.edit().putStringSet(KEY_FEED_APPS, value.toSet()).apply() }

    // ── Pause state ───────────────────────────────────────────────────────────

    /** True only when Nudge itself switched the service off for a conflicting app. */
    override val pausedByNudge: Boolean get() = prefs.getBoolean(KEY_PAUSED, false)
    val pausedForPackage: String? get() = prefs.getString(KEY_PAUSED_PKG, null)
    override val lastPromptAt: Long get() = prefs.getLong(KEY_PROMPT_AT, 0L)
    override val ignoredPrompts: Int get() = prefs.getInt(KEY_PROMPT_IGNORED, 0)

    fun markPaused(pkg: String, nowMs: Long) {
        prefs.edit()
            .putBoolean(KEY_PAUSED, true)
            .putString(KEY_PAUSED_PKG, pkg)
            .putLong(KEY_PAUSED_AT, nowMs)
            .putInt(KEY_PROMPT_IGNORED, 0)
            .putLong(KEY_PROMPT_AT, 0L)
            .apply()
    }

    override fun recordPrompt(nowMs: Long) {
        prefs.edit()
            .putLong(KEY_PROMPT_AT, nowMs)
            .putInt(KEY_PROMPT_IGNORED, ignoredPrompts + 1)
            .apply()
    }

    override fun clearPause() {
        prefs.edit()
            .putBoolean(KEY_PAUSED, false)
            .remove(KEY_PAUSED_PKG)
            .remove(KEY_PAUSED_AT)
            .putInt(KEY_PROMPT_IGNORED, 0)
            .putLong(KEY_PROMPT_AT, 0L)
            .apply()
    }

    // ── One-time notice for people who set up before modes existed ────────────

    var legacyNoticeDismissed: Boolean
        get() = prefs.getBoolean(KEY_LEGACY_NOTICE, false)
        set(value) { prefs.edit().putBoolean(KEY_LEGACY_NOTICE, value).apply() }

    companion object {
        const val FILE = "NudgePrefs"
        const val KEY_MODE = "TRACKING_MODE"
        const val KEY_PAUSE_FOR_CONFLICTS = "PAUSE_FOR_CONFLICTS"
        const val KEY_CONFLICT_APPS = "CONFLICT_APPS"
        const val KEY_FEED_APPS = "FEED_APPS"
        const val KEY_PAUSED = "PAUSED_BY_NUDGE"
        const val KEY_PAUSED_PKG = "PAUSED_FOR_PKG"
        const val KEY_PAUSED_AT = "PAUSED_AT"
        const val KEY_PROMPT_AT = "RESUME_PROMPT_AT"
        const val KEY_PROMPT_IGNORED = "RESUME_PROMPT_IGNORED"
        const val KEY_LEGACY_NOTICE = "LEGACY_BANKING_NOTICE_DISMISSED"
    }
}
