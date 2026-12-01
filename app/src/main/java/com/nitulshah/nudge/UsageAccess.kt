package com.nitulshah.nudge

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings

/** Reads which app is in front, and for how long, from Android's usage stats. */
object UsageAccess {

    /** Whether the user has granted "Usage access" to Nudge. */
    fun isGranted(context: Context): Boolean {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun settingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Usage events in [fromMs, toMs], reduced to foreground/background/screen-off. */
    fun samples(context: Context, fromMs: Long, toMs: Long): List<UsageSample> {
        if (!isGranted(context)) return emptyList()
        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val events = try {
            manager.queryEvents(fromMs, toMs)
        } catch (e: Exception) {
            return emptyList()
        }
        val out = ArrayList<UsageSample>()
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            val kind = when (e.eventType) {
                EVENT_FOREGROUND -> UsageSample.Kind.FOREGROUND
                EVENT_BACKGROUND -> UsageSample.Kind.BACKGROUND
                EVENT_SCREEN_NON_INTERACTIVE -> UsageSample.Kind.SCREEN_OFF
                else -> continue
            }
            out += UsageSample(e.packageName ?: "", kind, e.timeStamp)
        }
        return out
    }

    /** Remembers the app in front between polls, reading only new events each time. */
    class ForegroundWatcher(private val context: Context) {
        private var current: String? = null
        private var lastQueryMs = 0L

        fun poll(nowMs: Long = System.currentTimeMillis()): String? {
            val from = if (lastQueryMs == 0L) nowMs - INITIAL_LOOKBACK_MS else lastQueryMs - OVERLAP_MS
            current = ForegroundResolver.apply(current, samples(context, from, nowMs))
            lastQueryMs = nowMs
            return current
        }

        /** Forget what we knew, e.g. after the screen was off for a while. */
        fun reset() { current = null; lastQueryMs = 0L }
    }

    /** Milliseconds per app in [apps] since local midnight. */
    fun timeSinceMidnight(context: Context, apps: Set<String>, nowMs: Long = System.currentTimeMillis()): Map<String, Long> {
        val start = com.nitulshah.nudge.data.DayBoundary.startOfDayMillis(nowMs)
        return FeedTimeAggregator.aggregate(samples(context, start, nowMs), apps, nowMs)
    }

    // Event type values, spelled out because the named constants changed across API levels.
    private const val EVENT_FOREGROUND = 1              // MOVE_TO_FOREGROUND / ACTIVITY_RESUMED
    private const val EVENT_BACKGROUND = 2              // MOVE_TO_BACKGROUND / ACTIVITY_PAUSED
    private const val EVENT_SCREEN_NON_INTERACTIVE = 16

    // First read looks back far enough to catch the last foreground event even if
    // the user hasn't switched apps for a while; later reads overlap slightly so
    // an event landing between two polls is never missed.
    private const val INITIAL_LOOKBACK_MS = 2 * 60 * 60_000L
    private const val OVERLAP_MS = 2_000L
}
