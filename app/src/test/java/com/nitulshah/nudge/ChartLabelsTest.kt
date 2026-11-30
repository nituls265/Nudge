package com.nitulshah.nudge

import org.junit.Assert.*
import org.junit.Test

class ChartLabelsTest {
    @Test fun countsUnderThousandAreVerbatim() {
        assertEquals("0", ChartLabels.compactCount(0))
        assertEquals("999", ChartLabels.compactCount(999))
    }
    @Test fun countsAboveThousandAreCompact() {
        assertEquals("1.0k", ChartLabels.compactCount(1000))
        assertEquals("1.2k", ChartLabels.compactCount(1299))
        assertEquals("9.9k", ChartLabels.compactCount(9999))
        assertEquals("10k", ChartLabels.compactCount(10_000))
        assertEquals("25k", ChartLabels.compactCount(25_400))
    }
    @Test fun minutesFormats() {
        assertEquals("–", ChartLabels.compactMinutes(0))
        assertEquals("45m", ChartLabels.compactMinutes(45))
        assertEquals("1.0h", ChartLabels.compactMinutes(60))
        assertEquals("2.3h", ChartLabels.compactMinutes(140))
        assertEquals("9.9h", ChartLabels.compactMinutes(599))
        assertEquals("10h", ChartLabels.compactMinutes(600))
    }
    @Test fun labelsAreNarrowEnoughForBars() {
        for (n in listOf(0, 7, 99, 999, 1234, 9999, 12345, 99999)) assertTrue(ChartLabels.compactCount(n).length <= 4)
        for (m in 1..1440) assertTrue("m=$m", ChartLabels.compactMinutes(m).length <= 4)
    }
    @Test fun valueShownForAllRangesWhenPresent() {
        for (r in listOf(7, 30, 90)) {
            assertTrue(ChartLabels.showsValue(r, true))
            assertFalse(ChartLabels.showsValue(r, false))
        }
    }
}
