package com.nitulshah.nudge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A day with no scrolls and no unlocks scores 100 (every component gives full
 * credit on missing input). That's right once tracking has started (the phone
 * wasn't used), so hasData only reports whether anything was recorded; the
 * view model decides whether the day is scored at all.
 */
class WellnessCalculatorTest {

    private fun score(scrolls: Int, unlocks: Int) = WellnessCalculator.calculate(
        todayScrolls      = scrolls,
        sevenDayAvg       = 0f,
        unlockCount       = unlocks,
        avgSessionMin     = 0f,
        longestSessionMin = 0,
        firstUnlockMs     = 0L,
        lastUnlockMs      = 0L,
        topApps           = emptyList()
    )

    @Test
    fun `a day with nothing recorded scores 100 and reports no data`() {
        val s = score(scrolls = 0, unlocks = 0)
        assertEquals(100, s.total)
        assertFalse(s.hasData)
    }

    @Test
    fun `any scroll or unlock counts as tracked`() {
        assertTrue(score(scrolls = 1, unlocks = 0).hasData)
        assertTrue(score(scrolls = 0, unlocks = 1).hasData)
    }

    // ── Standard mode: scrolls are not tracked ────────────────────────────────

    private fun noScrolls(
        unlocks: Int = 10,
        avgSession: Float = 3f,
        longest: Int = 10
    ) = WellnessCalculator.calculate(
        todayScrolls      = 0,
        sevenDayAvg       = 0f,
        unlockCount       = unlocks,
        avgSessionMin     = avgSession,
        longestSessionMin = longest,
        firstUnlockMs     = 0L,
        lastUnlockMs      = 0L,
        topApps           = emptyList(),
        scrollsTracked    = false
    )

    @Test
    fun `scroll components are excluded when scrolls are not tracked`() {
        val s = noScrolls()
        assertEquals(-1, s.scrollVolume)
        assertEquals(-1, s.appQuality)
    }

    @Test
    fun `an ideal day still scores 100 without scrolls`() {
        // 20 + 15 + 20 earned of a possible 55, scaled to 100.
        assertEquals(100, noScrolls().total)
    }

    @Test
    fun `a heavy day is not inflated by free scroll points`() {
        // Session 0 (avg>=20, longest>=45), unlocks 0 pts (>=65), hygiene full 20 by default.
        val heavy = noScrolls(unlocks = 80, avgSession = 25f, longest = 60)
        // Only the 20 hygiene points are earned: 20 of 55 = 36, not 20 + 45 free = 65.
        assertEquals(36, heavy.total)
    }

    @Test
    fun `the same heavy day scored with scrolls tracked gets the free points`() {
        val withScrolls = WellnessCalculator.calculate(
            todayScrolls = 0, sevenDayAvg = 0f, unlockCount = 80, avgSessionMin = 25f,
            longestSessionMin = 60, firstUnlockMs = 0L, lastUnlockMs = 0L, topApps = emptyList()
        )
        assertEquals(65, withScrolls.total)
    }

    @Test
    fun `total stays within 0 to 100 without scrolls`() {
        for (unlocks in listOf(0, 30, 50, 70)) for (avg in listOf(1f, 8f, 15f, 30f)) for (longest in listOf(5, 20, 40, 90)) {
            val t = noScrolls(unlocks, avg, longest).total
            assertTrue("total $t out of range", t in 0..100)
        }
    }

    @Test
    fun `scrollsTrackedFor keeps old scored days intact`() {
        assertTrue(WellnessCalculator.scrollsTrackedFor(TrackingMode.PRECISION, 0))
        assertTrue(WellnessCalculator.scrollsTrackedFor(null, 0))
        assertFalse(WellnessCalculator.scrollsTrackedFor(TrackingMode.STANDARD, 0))
        assertTrue(WellnessCalculator.scrollsTrackedFor(TrackingMode.STANDARD, 120))
    }
}
