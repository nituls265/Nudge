package com.nitulshah.nudge

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.platform.LocalContext
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Renders the mode cards and checks the copy users read and what the buttons do. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModeCardsUiTest {

    @get:Rule val rule = createComposeRule()

    @Test fun chooser_offersBothModesAndReportsTheChoice() {
        var chosen: TrackingMode? = null
        rule.setContent { MaterialTheme { ModeChooserCard { chosen = it } } }

        rule.onNodeWithText("How should Nudge track your phone use?").assertIsDisplayed()
        rule.onNodeWithText("Use Standard").assertIsDisplayed()
        rule.onNodeWithText("Use Precision").assertIsDisplayed()

        rule.onNodeWithText("Use Standard").performClick()
        assertEquals(TrackingMode.STANDARD, chosen)
        rule.onNodeWithText("Use Precision").performClick()
        assertEquals(TrackingMode.PRECISION, chosen)
    }

    @Test fun chooser_explainsTheTradeoffInPlainWords() {
        rule.setContent { MaterialTheme { ModeChooserCard { } } }
        rule.onNodeWithText("Scrolls aren't counted.", substring = true).assertIsDisplayed()
        rule.onNodeWithText("refuse to run beside an accessibility service", substring = true).assertIsDisplayed()
    }

    @Test fun pausedCard_namesTheAppAndOffersToTurnBackOn() {
        rule.setContent {
            MaterialTheme { PausedCard(LocalContext.current, pausedFor = "HDFC Bank", usageGranted = true) }
        }
        rule.onNodeWithText("Scroll tracking is paused").assertIsDisplayed()
        rule.onNodeWithText("HDFC Bank", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Turn back on").assertIsDisplayed()
    }

    @Test fun pausedCard_asksForUsageAccessOnlyWhenMissing() {
        rule.setContent {
            MaterialTheme { PausedCard(LocalContext.current, pausedFor = null, usageGranted = false) }
        }
        rule.onNodeWithText("Allow usage access").assertIsDisplayed()
    }

    @Test fun bankingNotice_hasBothActions() {
        var turnedOn = false
        var dismissed = false
        rule.setContent { MaterialTheme { BankingNoticeCard({ turnedOn = true }, { dismissed = true }) } }

        rule.onNodeWithText("Turn on").performClick()
        rule.onNodeWithText("Not now").performClick()
        assertEquals(true, turnedOn)
        assertEquals(true, dismissed)
    }

    @Test fun usageAccessCard_saysWhatItIsFor() {
        rule.setContent { MaterialTheme { UsageAccessCard(LocalContext.current) } }
        rule.onNodeWithText("See your time in feed apps").assertIsDisplayed()
        rule.onNodeWithText("Allow usage access").assertIsDisplayed()
    }
}
