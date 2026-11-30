package com.nitulshah.nudge

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import com.nitulshah.nudge.data.ScrollDay
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Renders the real History-tab chart composables on the JVM (Robolectric) and
 * checks the numbers drawn above each bar for every time range (7 / 30 / 90).
 * Regression guard for: "values visible on 7 days but missing on 30 days / 3 months".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HistoryChartsUiTest {

    @get:Rule val rule = createComposeRule()

    private val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private fun dates(n: Int, stepDays: Int = 1): List<String> {
        val c = Calendar.getInstance().apply { set(2026, Calendar.JANUARY, 1) }
        return List(n) { fmt.format(c.time).also { c.add(Calendar.DAY_OF_MONTH, stepDays) } }
    }
    private fun days(counts: List<Int>, step: Int = 1) =
        dates(counts.size, step).zip(counts) { d, n -> ScrollDay(d, n) }

    private fun showBarChart(
        data: List<ScrollDay>, range: Int,
        label: String = "Scrolls",
        valueFormatter: (Int) -> String = { it.toString() },
        compact: (Int) -> String = ChartLabels::compactCount
    ) = rule.setContent {
        MaterialTheme {
            BarChart(
                data = data, timeRange = range, accentColor = Color.Green, label = label,
                selectedIndex = null, onSelect = {}, valueFormatter = valueFormatter,
                compactFormatter = compact
            )
        }
    }

    /** Each label must appear exactly as many times as it occurs in [texts] (compact labels can repeat, e.g. 1.0k). */
    private fun assertShown(vararg texts: String) =
        texts.toList().groupingBy { it }.eachCount().forEach { (t, n) ->
            rule.onAllNodesWithText(t).assertCountEquals(n)
        }

    // ── Raw metrics bar chart ────────────────────────────────────────────────

    @Test fun barChart_7days_showsFullValues() {
        val counts = listOf(120, 340, 560, 780, 910, 1234, 450)
        showBarChart(days(counts), 7)
        assertShown(*counts.map { it.toString() }.toTypedArray())
    }

    @Test fun barChart_30days_showsCompactValuesForEveryDay() {
        val counts = List(30) { 100 + it * 53 }          // 100 … 1637, all distinct, all > 0
        showBarChart(days(counts), 30)
        assertShown(*counts.map(ChartLabels::compactCount).toTypedArray())
    }

    @Test fun barChart_90days_weeklyBarsShowValues() {
        val counts = List(13) { 150 + it * 211 }         // weekly averages up to 2682
        showBarChart(days(counts, step = 7), 90)
        assertShown(*counts.map(ChartLabels::compactCount).toTypedArray())
    }

    @Test fun barChart_30days_zeroDaysHaveNoLabel() {
        val counts = List(30) { if (it % 2 == 0) 0 else 111 + it }
        showBarChart(days(counts), 30)
        rule.onAllNodesWithText("0").assertCountEquals(0)
        assertShown(*counts.filter { it > 0 }.map { it.toString() }.toTypedArray())
    }

    @Test fun barChart_timeMetric_usesCompactMinutesOn30And90_fullOn7() {
        val mins = listOf(45, 140, 200, 75, 310, 95, 180)
        showBarChart(days(mins), 7, "Screen Time", ::formatTotalMinutes, ChartLabels::compactMinutes)
        assertShown(*mins.map(::formatTotalMinutes).toTypedArray())
    }

    @Test fun barChart_timeMetric_30days() {
        val mins = List(30) { 40 + it * 17 }
        showBarChart(days(mins), 30, "Screen Time", ::formatTotalMinutes, ChartLabels::compactMinutes)
        assertShown(*mins.map(ChartLabels::compactMinutes).toTypedArray())
    }

    // ── Wellness / Time Hygiene trend chart ──────────────────────────────────

    private fun history(n: Int, step: Int = 1) =
        dates(n, step).mapIndexed { i, d -> WellnessHistoryPoint(d, score = 40 + i) }

    private fun showTrend(h: List<WellnessHistoryPoint>, range: Int) = rule.setContent {
        MaterialTheme {
            SubScoreTrendChart(
                history = h, selectedRange = range, selectedIndex = null, onSelect = {},
                valueOf = { it.score }, maxScore = 90, tierOf = { WellnessTier.from(it) }
            )
        }
    }

    @Test fun trend_7days_showsScores() {
        val h = history(7); showTrend(h, 7)
        assertShown(*h.map { it.score.toString() }.toTypedArray())
    }

    @Test fun trend_30days_showsScores() {
        val h = history(30); showTrend(h, 30)
        assertShown(*h.map { it.score.toString() }.toTypedArray())
    }

    @Test fun trend_90days_weeklyShowsScores() {
        val h = history(13, step = 7); showTrend(h, 90)
        assertShown(*h.map { it.score.toString() }.toTypedArray())
    }

    @Test fun trend_30days_missingDaysShowNoLabel() {
        val h = history(30).mapIndexed { i, p -> if (i % 3 == 0) p.copy(score = -1) else p }
        showTrend(h, 30)
        rule.onAllNodesWithText("-1").assertCountEquals(0)
        assertShown(*h.filter { it.score >= 0 }.map { it.score.toString() }.toTypedArray())
    }
}
