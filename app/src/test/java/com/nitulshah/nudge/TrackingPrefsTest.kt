package com.nitulshah.nudge

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TrackingPrefsTest {

    private lateinit var prefs: TrackingPrefs

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences(TrackingPrefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        prefs = TrackingPrefs(ctx)
    }

    // ── Mode resolution ───────────────────────────────────────────────────────

    @Test fun freshInstall_mustChoose() = assertNull(prefs.mode(accessibilityServiceEnabled = false))

    @Test fun setUpBeforeModesExisted_staysPrecision() =
        assertEquals(TrackingMode.PRECISION, prefs.mode(accessibilityServiceEnabled = true))

    @Test fun storedChoice_winsOverEverything() {
        prefs.chooseMode(TrackingMode.STANDARD)
        assertEquals(TrackingMode.STANDARD, prefs.mode(accessibilityServiceEnabled = true))
    }

    @Test fun unknownStoredValue_isTreatedAsUnset() {
        assertNull(resolveMode("SOMETHING_ELSE", false))
        assertEquals(TrackingMode.PRECISION, resolveMode("SOMETHING_ELSE", true))
    }

    // ── Defaults and choices ──────────────────────────────────────────────────

    @Test fun choosingPrecision_turnsConflictPausingOn() {
        prefs.chooseMode(TrackingMode.PRECISION)
        assertTrue(prefs.pauseForConflicts)
    }

    @Test fun choosingStandard_turnsConflictPausingOffAndClearsPause() {
        prefs.markPaused("com.example.bank", 1L)
        prefs.chooseMode(TrackingMode.STANDARD)
        assertFalse(prefs.pauseForConflicts)
        assertFalse(prefs.pausedByNudge)
    }

    @Test fun legacyUsers_haveConflictPausingOffByDefault() = assertFalse(prefs.pauseForConflicts)

    @Test fun listsDefaultToPresets_andCanBeEdited() {
        assertEquals(AppLists.defaultConflictApps, prefs.conflictApps)
        assertEquals(AppLists.defaultFeedApps, prefs.feedApps)
        prefs.conflictApps = setOf("x")
        prefs.feedApps = emptySet()
        assertEquals(setOf("x"), prefs.conflictApps)
        assertEquals(emptySet<String>(), prefs.feedApps)
    }

    @Test fun presets_includeTheApps_theUserNamed() {
        val f = AppLists.defaultFeedApps
        assertTrue("com.instagram.android" in f)
        assertTrue("com.google.android.youtube" in f)
        assertTrue("com.reddit.frontpage" in f)
        assertTrue("com.twitter.android" in f)
        assertTrue("com.whatsapp" in f)
        assertTrue(AppLists.defaultConflictApps.isNotEmpty())
        assertTrue(AppLists.defaultFeedApps.intersect(AppLists.defaultConflictApps).isEmpty())
    }

    // ── Pause state ───────────────────────────────────────────────────────────

    @Test fun pauseLifecycle() {
        assertFalse(prefs.pausedByNudge)
        prefs.markPaused("com.example.bank", 5L)
        assertTrue(prefs.pausedByNudge)
        assertEquals("com.example.bank", prefs.pausedForPackage)

        prefs.recordPrompt(100L)
        prefs.recordPrompt(200L)
        assertEquals(2, prefs.ignoredPrompts)
        assertEquals(200L, prefs.lastPromptAt)

        prefs.clearPause()
        assertFalse(prefs.pausedByNudge)
        assertNull(prefs.pausedForPackage)
        assertEquals(0, prefs.ignoredPrompts)
        assertEquals(0L, prefs.lastPromptAt)
    }

    @Test fun newPause_resetsPromptCounters() {
        prefs.markPaused("a", 1L)
        prefs.recordPrompt(10L)
        prefs.markPaused("b", 20L)
        assertEquals(0, prefs.ignoredPrompts)
        assertEquals("b", prefs.pausedForPackage)
    }
}
