package com.nitulshah.nudge

/** One usage-stats event reduced to what Nudge needs. */
data class UsageSample(val packageName: String, val kind: Kind, val timeMs: Long) {
    enum class Kind { FOREGROUND, BACKGROUND, SCREEN_OFF }
}

/** Works out the app in front from a time-ordered list of usage events. */
object ForegroundResolver {
    fun latest(events: List<UsageSample>): String? = apply(null, events)

    /**
     * The app in front after [events] are applied to a known [initial] one. Lets a
     * poller read only the new events each time instead of the whole history.
     */
    fun apply(initial: String?, events: List<UsageSample>): String? {
        var current: String? = initial
        for (e in events.sortedBy { it.timeMs }) {
            when (e.kind) {
                UsageSample.Kind.FOREGROUND -> current = e.packageName
                UsageSample.Kind.BACKGROUND -> if (current == e.packageName) current = null
                UsageSample.Kind.SCREEN_OFF -> current = null
            }
        }
        return current
    }
}

/** Adds up time spent in apps of interest from a time-ordered list of usage events. */
object FeedTimeAggregator {

    /**
     * @param apps the packages to count (everything else is ignored)
     * @param rangeEndMs when an app is still in front at the end of the range, its
     *   open interval is counted up to here
     * @return milliseconds per package, for packages that had any time
     */
    fun aggregate(
        events: List<UsageSample>,
        apps: Set<String>,
        rangeEndMs: Long
    ): Map<String, Long> {
        val totals = HashMap<String, Long>()
        var current: String? = null
        var since = 0L

        fun close(at: Long) {
            val pkg = current
            if (pkg != null && pkg in apps && at > since) {
                totals[pkg] = (totals[pkg] ?: 0L) + (at - since)
            }
            current = null
        }

        for (e in events.sortedBy { it.timeMs }) {
            when (e.kind) {
                UsageSample.Kind.FOREGROUND -> {
                    if (current != null && current != e.packageName) close(e.timeMs)
                    if (current != e.packageName) { current = e.packageName; since = e.timeMs }
                }
                UsageSample.Kind.BACKGROUND -> if (current == e.packageName) close(e.timeMs)
                UsageSample.Kind.SCREEN_OFF -> close(e.timeMs)
            }
        }
        close(rangeEndMs)
        return totals
    }

    fun totalMs(perApp: Map<String, Long>): Long = perApp.values.sum()
}
