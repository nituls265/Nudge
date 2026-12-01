package com.nitulshah.nudge

import com.nitulshah.nudge.UsageSample.Kind.BACKGROUND
import com.nitulshah.nudge.UsageSample.Kind.FOREGROUND
import com.nitulshah.nudge.UsageSample.Kind.SCREEN_OFF
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsageLogicTest {

    private fun fg(pkg: String, t: Long) = UsageSample(pkg, FOREGROUND, t)
    private fun bg(pkg: String, t: Long) = UsageSample(pkg, BACKGROUND, t)
    private fun off(t: Long) = UsageSample("", SCREEN_OFF, t)

    // ── ForegroundResolver ────────────────────────────────────────────────────

    @Test fun resolver_noEvents_isNull() = assertNull(ForegroundResolver.latest(emptyList()))

    @Test fun resolver_lastForegroundWins() {
        val events = listOf(fg("a", 1), bg("a", 2), fg("b", 3))
        assertEquals("b", ForegroundResolver.latest(events))
    }

    @Test fun resolver_backgroundOfCurrentClearsIt() {
        assertNull(ForegroundResolver.latest(listOf(fg("a", 1), bg("a", 2))))
    }

    @Test fun resolver_lateBackgroundOfOldAppDoesNotClearNewOne() {
        // The platform can report the previous app pausing after the next resumes.
        val events = listOf(fg("a", 1), fg("b", 2), bg("a", 3))
        assertEquals("b", ForegroundResolver.latest(events))
    }

    @Test fun resolver_screenOffClears() {
        assertNull(ForegroundResolver.latest(listOf(fg("a", 1), off(2))))
    }

    @Test fun resolver_sortsOutOfOrderInput() {
        val events = listOf(fg("b", 3), fg("a", 1), bg("a", 2))
        assertEquals("b", ForegroundResolver.latest(events))
    }

    @Test fun resolver_apply_continuesFromKnownState() {
        assertEquals("a", ForegroundResolver.apply("a", emptyList()))
        assertEquals("b", ForegroundResolver.apply("a", listOf(fg("b", 5))))
        assertNull(ForegroundResolver.apply("a", listOf(bg("a", 5))))
    }

    @Test fun resolver_apply_overlappingWindowIsIdempotent() {
        val first = listOf(fg("a", 1), bg("a", 2), fg("a", 3))
        val state = ForegroundResolver.apply(null, first)
        // Next poll re-reads the tail of the previous window.
        assertEquals("a", ForegroundResolver.apply(state, listOf(bg("a", 2), fg("a", 3))))
    }

    // ── FeedTimeAggregator ────────────────────────────────────────────────────

    private val feed = setOf("a", "b")

    @Test fun aggregate_simpleInterval() {
        val r = FeedTimeAggregator.aggregate(listOf(fg("a", 1_000), bg("a", 4_000)), feed, 10_000)
        assertEquals(mapOf("a" to 3_000L), r)
    }

    @Test fun aggregate_ignoresAppsOutsideTheSet() {
        val r = FeedTimeAggregator.aggregate(listOf(fg("x", 0), bg("x", 5_000)), feed, 10_000)
        assertEquals(emptyMap<String, Long>(), r)
    }

    @Test fun aggregate_directSwitchBetweenApps() {
        val r = FeedTimeAggregator.aggregate(listOf(fg("a", 0), fg("b", 2_000), bg("b", 5_000)), feed, 10_000)
        assertEquals(mapOf("a" to 2_000L, "b" to 3_000L), r)
    }

    @Test fun aggregate_openIntervalCountsToRangeEnd() {
        val r = FeedTimeAggregator.aggregate(listOf(fg("a", 4_000)), feed, 10_000)
        assertEquals(mapOf("a" to 6_000L), r)
    }

    @Test fun aggregate_screenOffClosesInterval() {
        val r = FeedTimeAggregator.aggregate(listOf(fg("a", 0), off(3_000), fg("a", 8_000)), feed, 9_000)
        assertEquals(mapOf("a" to 4_000L), r)
    }

    @Test fun aggregate_repeatedForegroundOfSameAppDoesNotResetStart() {
        val r = FeedTimeAggregator.aggregate(listOf(fg("a", 0), fg("a", 1_000), bg("a", 3_000)), feed, 9_000)
        assertEquals(mapOf("a" to 3_000L), r)
    }

    @Test fun aggregate_lateBackgroundOfOtherAppIsIgnored() {
        val r = FeedTimeAggregator.aggregate(listOf(fg("a", 0), fg("b", 1_000), bg("a", 1_100), bg("b", 4_000)), feed, 9_000)
        assertEquals(mapOf("a" to 1_000L, "b" to 3_000L), r)
    }

    @Test fun totalMs_sums() {
        assertEquals(5L, FeedTimeAggregator.totalMs(mapOf("a" to 2L, "b" to 3L)))
    }
}
