package com.nitulshah.nudge

/**
 * Compact value labels drawn above chart bars. The 7-day view has wide bars and
 * uses the full formatter; the 30-day and 3-month (weekly) views have narrow
 * bars (~22-28dp), so their labels must stay within ~4 characters.
 */
internal object ChartLabels {

    /** 0..999 as-is, 1000+ as "1.2k" / "12k" (never rounds up into a longer string). */
    fun compactCount(n: Int): String = when {
        n < 1_000  -> n.toString()
        n < 10_000 -> "${n / 1_000}.${(n % 1_000) / 100}k"
        else       -> "${n / 1_000}k"
    }

    /** Minutes: "45m" under an hour, "2.3h" up to 10h, "12h" beyond. */
    fun compactMinutes(min: Int): String = when {
        min <= 0   -> "–"
        min < 60   -> "${min}m"
        min < 600  -> "${min / 60}.${(min % 60) / 6}h"
        else       -> "${min / 60}h"
    }

    /** Whether a bar value should get a label above it for this range. */
    fun showsValue(timeRange: Int, hasValue: Boolean): Boolean = hasValue && timeRange in setOf(7, 30, 90)
}
