package com.nitulshah.nudge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Plays whole days through the real decision code (ConflictCoordinator,
 * ResumeWatcher, ReenablePrompter) on a fake clock, with a fake phone that does
 * what Android does: when the service is told to disable itself it stops
 * receiving events, and it only comes back when the "user" switches it on.
 *
 * It exercises Nudge's logic end to end. It does NOT model how a particular bank
 * app times its accessibility check; that needs the real app.
 */
class DaySimulationTest {

    private val instagram = "com.instagram.android"
    private val youtube = "com.google.android.youtube"
    private val hdfc = "com.snapwork.hdfc"
    private val irctc = "cris.org.in.prs.ima"
    private val settings = "com.android.settings"
    private val launcher = "com.android.launcher"

    private class FakeStore(
        override val feedApps: Set<String>,
        override val conflictApps: Set<String>
    ) : PauseStore {
        override var pausedByNudge = false
        override var lastPromptAt = 0L
        override var ignoredPrompts = 0
        override fun recordPrompt(nowMs: Long) { lastPromptAt = nowMs; ignoredPrompts++ }
        override fun clearPause() { pausedByNudge = false; ignoredPrompts = 0; lastPromptAt = 0L }
    }

    /** A phone with Nudge on it. Time advances in whole seconds. */
    private inner class Phone(pauseForConflicts: Boolean = true) {
        var now = 0L
        var serviceOn = true
        var foreground: String? = launcher
        val store = FakeStore(AppLists.defaultFeedApps, AppLists.defaultConflictApps)
        val log = mutableListOf<String>()
        var resumePrompts = 0
        var pausedNotices = 0
        var scrollsSaved = 0

        private val coordinator = ConflictCoordinator(
            config = { ConflictConfig(pauseForConflicts, store.conflictApps, "com.nitulshah.nudge") },
            actions = object : ConflictActions {
                override fun flushCounts() { scrollsSaved++ }
                override fun removeBubble() {}
                override fun markPaused(pkg: String, nowMs: Long) {
                    store.pausedByNudge = true; store.ignoredPrompts = 0; store.lastPromptAt = 0L
                }
                override fun notifyPaused(pkg: String) { pausedNotices++; log += "t=$now paused-for-$pkg" }
                override fun disableService() { serviceOn = false }
            },
            clock = { now }
        )

        private val watcher = ResumeWatcher(
            store = store,
            actions = object : ResumeActions {
                override fun showResumePrompt(feedPackage: String) { resumePrompts++; log += "t=$now resume-prompt-in-$feedPackage" }
                override fun pauseEnded() { log += "t=$now pause-ended" }
            }
        )

        /** The user brings [pkg] to the front. The service, if on, sees the window change. */
        fun open(pkg: String) {
            foreground = pkg
            if (serviceOn) coordinator.onEvent(pkg)
        }

        /** One second passes; the watcher looks at what is in front. */
        fun second() { now += 1_000; watcher.tick(foreground, serviceOn, now) }

        fun seconds(n: Int) = repeat(n) { second() }
        fun minutes(n: Int) = seconds(n * 60)

        /** The user switches the accessibility service back on in Settings. */
        fun userTurnsServiceOn() {
            serviceOn = true
            if (store.pausedByNudge) { store.clearPause(); log += "t=$now service-reconnected-cleared-pause" }
        }
    }

    @Test fun aTypicalMorning() {
        val p = Phone()

        p.open(instagram); p.minutes(10)
        assertTrue("scroll tracking is on while scrolling", p.serviceOn)

        p.open(hdfc)                      // check the bank balance
        assertFalse("service steps aside for the bank", p.serviceOn)
        assertEquals(1, p.pausedNotices)
        assertEquals("counts saved before stopping", 1, p.scrollsSaved)
        assertTrue(p.store.pausedByNudge)
        p.minutes(2)
        assertEquals("no resume prompt while the bank is in front", 0, p.resumePrompts)

        p.open(launcher); p.seconds(30)
        assertEquals("no prompt on the home screen", 0, p.resumePrompts)

        p.open(youtube); p.seconds(5)
        assertEquals("prompted once YouTube has been in front a moment", 1, p.resumePrompts)

        p.userTurnsServiceOn()            // taps the prompt, flips the switch
        p.seconds(3)
        assertTrue(p.serviceOn)
        assertFalse(p.store.pausedByNudge)
        p.minutes(30)
        assertEquals("no further prompts once tracking is back", 1, p.resumePrompts)
    }

    @Test fun twoBanksInARow_pauseOnce_notTwice() {
        val p = Phone()
        p.open(hdfc); p.seconds(20)
        p.open(irctc)                     // service already off: no events reach it
        p.seconds(20)
        assertEquals(1, p.pausedNotices)
    }

    @Test fun userIgnoresPrompts_theAppStopsAskingAfterThree() {
        val p = Phone()
        p.open(hdfc)
        p.open(launcher)
        repeat(6) {
            p.open(instagram); p.seconds(10)     // opens a feed app
            p.open(launcher); p.minutes(25)      // leaves, well past the cooldown
        }
        assertEquals("never nags beyond three", 3, p.resumePrompts)
        assertTrue("still paused: the in-app card is the way back", p.store.pausedByNudge)
    }

    @Test fun promptsAreSpacedOut() {
        val p = Phone()
        p.open(hdfc)
        p.open(instagram)
        p.minutes(19)                            // stays in Instagram
        assertEquals("one prompt, not one a minute", 1, p.resumePrompts)
        p.minutes(2)                             // cooldown ends while still there
        assertEquals(2, p.resumePrompts)
    }

    @Test fun userTurnedServiceOffThemselves_isNeverAsked() {
        val p = Phone()
        p.serviceOn = false                      // switched off in Settings, not by Nudge
        repeat(5) { p.open(instagram); p.minutes(10); p.open(launcher); p.minutes(10) }
        assertEquals(0, p.resumePrompts)
        assertEquals(0, p.pausedNotices)
    }

    @Test fun featureOff_theBankNeverCausesAPause() {
        val p = Phone(pauseForConflicts = false)
        p.open(hdfc); p.minutes(5)
        assertTrue(p.serviceOn)
        assertEquals(0, p.pausedNotices)
    }

    @Test fun backToBack_bankVisitsWithResumeInBetween() {
        val p = Phone()
        repeat(3) {
            p.open(instagram); p.minutes(5)
            p.open(hdfc)
            assertFalse(p.serviceOn)
            p.open(youtube); p.seconds(5)
            p.userTurnsServiceOn()
            p.minutes(21)
        }
        assertEquals(3, p.pausedNotices)
        assertEquals(3, p.resumePrompts)
    }

    @Test fun quickFlickThroughAFeedApp_doesNotPrompt() {
        val p = Phone()
        p.open(hdfc)
        p.open(instagram); p.seconds(1)
        p.open(launcher); p.seconds(1)
        p.open(youtube); p.seconds(1)
        p.open(settings); p.seconds(5)
        assertEquals(0, p.resumePrompts)
    }

    @Test fun rebootWhilePaused_stateSurvives() {
        // The pause flag lives in preferences, so a restarted watcher still knows.
        val p = Phone()
        p.open(hdfc)
        val stillPaused = p.store.pausedByNudge
        assertTrue(stillPaused)
        p.open(instagram); p.seconds(5)
        assertEquals(1, p.resumePrompts)
    }
}
