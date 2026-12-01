package com.nitulshah.nudge

import android.app.NotificationManager
import android.content.Context
import android.view.accessibility.AccessibilityEvent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Drives the real accessibility service with events from a "bank" app and checks
 * what it does. The one thing this cannot show is Android actually stopping the
 * service after disableSelf(): Robolectric has no system server behind it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConflictServiceIntegrationTest {

    private val bank = "com.example.bank"
    private lateinit var context: Context
    private lateinit var prefs: TrackingPrefs

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(TrackingPrefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        prefs = TrackingPrefs(context)
        prefs.conflictApps = setOf(bank)
        TrackingState.resetScrollCount()
    }

    private fun connectedService(): MyAccessibilityService {
        val service = Robolectric.setupService(MyAccessibilityService::class.java)
        // The system calls this once the service is bound; it is protected, so
        // reach it the way the system does.
        MyAccessibilityService::class.java.getDeclaredMethod("onServiceConnected")
            .apply { isAccessible = true }
            .invoke(service)
        return service
    }

    private fun windowChangedFrom(pkg: String): AccessibilityEvent =
        AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply {
            packageName = pkg
        }

    private fun postedNotificationTitles(): List<String> {
        val manager = context.getSystemService(NotificationManager::class.java)
        return shadowOf(manager).allNotifications.mapNotNull {
            it.extras.getCharSequence("android.title")?.toString()
        }
    }

    @Test fun conflictingApp_pausesAndTellsTheUser() {
        prefs.chooseMode(TrackingMode.PRECISION)
        val service = connectedService()

        service.onAccessibilityEvent(windowChangedFrom(bank))

        assertTrue(prefs.pausedByNudge)
        assertEquals(bank, prefs.pausedForPackage)
        assertTrue("pause notification missing: ${postedNotificationTitles()}",
            "Scroll tracking paused" in postedNotificationTitles())
        service.onDestroy()
    }

    @Test fun pauseKeepsTodaysCounts() {
        prefs.chooseMode(TrackingMode.PRECISION)
        val service = connectedService()
        TrackingState._scrollCount.value = 42

        service.onAccessibilityEvent(windowChangedFrom(bank))

        val saved = context.getSharedPreferences(TrackingPrefs.FILE, Context.MODE_PRIVATE)
            .getInt("CURRENT_SCROLL_COUNT", -1)
        assertEquals(42, saved)
        assertEquals(42, TrackingState.scrollCount.value)
        service.onDestroy()
    }

    @Test fun ordinaryApp_doesNotPause() {
        prefs.chooseMode(TrackingMode.PRECISION)
        val service = connectedService()

        service.onAccessibilityEvent(windowChangedFrom("com.instagram.android"))

        assertFalse(prefs.pausedByNudge)
        assertTrue(postedNotificationTitles().isEmpty())
        service.onDestroy()
    }

    @Test fun featureOff_neverPauses_evenForListedApp() {
        // Set up before modes existed: no stored mode, conflict pausing off.
        val service = connectedService()

        service.onAccessibilityEvent(windowChangedFrom(bank))

        assertFalse(prefs.pausedByNudge)
        service.onDestroy()
    }

    @Test fun userPause_doesNotStopConflictHandling() {
        prefs.chooseMode(TrackingMode.PRECISION)
        val service = connectedService()
        TrackingState._isPaused.value = true

        service.onAccessibilityEvent(windowChangedFrom(bank))

        assertTrue(prefs.pausedByNudge)
        TrackingState._isPaused.value = false
        service.onDestroy()
    }

    @Test fun serviceComingBackOn_endsThePause() {
        prefs.chooseMode(TrackingMode.PRECISION)
        prefs.markPaused(bank, 1L)

        val service = connectedService()   // user switched it back on

        assertFalse(prefs.pausedByNudge)
        assertNull(prefs.pausedForPackage)
        service.onDestroy()
    }

    @Test fun standardMode_serviceDoesNotStartTracking() {
        prefs.chooseMode(TrackingMode.STANDARD)
        val before = SessionTracker.isRunning

        val service = connectedService()

        assertEquals("service must not acquire the tracker in Standard mode", before, SessionTracker.isRunning)
        service.onDestroy()
    }

    @Test fun serviceStartAndStop_balancesTheSharedTracker() {
        prefs.chooseMode(TrackingMode.PRECISION)
        val before = SessionTracker.isRunning

        val service = connectedService()
        assertTrue(SessionTracker.isRunning)
        service.onDestroy()

        assertEquals(before, SessionTracker.isRunning)
    }

    private fun switchAccessibilityServiceOn() {
        val cr = context.contentResolver
        android.provider.Settings.Secure.putInt(cr, android.provider.Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        android.provider.Settings.Secure.putString(
            cr, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            "com.nitulshah.nudge/com.nitulshah.nudge.MyAccessibilityService"
        )
    }

    @Test fun watcherRunPolicy_followsMode() {
        assertFalse("fresh install: nothing chosen", TrackingWatcherService.shouldRun(context))

        prefs.chooseMode(TrackingMode.STANDARD)
        assertTrue(TrackingWatcherService.shouldRun(context))

        prefs.chooseMode(TrackingMode.PRECISION)
        assertFalse("Precision before the service is switched on: nothing to watch", TrackingWatcherService.shouldRun(context))

        switchAccessibilityServiceOn()
        assertTrue("Precision with the service on and conflict pausing on", TrackingWatcherService.shouldRun(context))

        prefs.pauseForConflicts = false
        assertFalse("Precision without conflict pausing needs no watcher", TrackingWatcherService.shouldRun(context))
    }

    @Test fun watcherKeepsRunningWhileTrackingIsPaused() {
        prefs.chooseMode(TrackingMode.PRECISION)
        // Service is off because Nudge itself switched it off.
        prefs.markPaused(bank, 1L)
        assertTrue(TrackingWatcherService.shouldRun(context))
    }

    @Test fun existingUser_whoTurnsConflictPausingOn_keepsTheirModeAfterAPause() {
        // Set up before modes existed: service on, nothing stored.
        switchAccessibilityServiceOn()
        TrackingModeController.refresh(context)
        TrackingModeController.setPauseForConflicts(context, true)

        // Nudge pauses, so the service is now off.
        val cr = context.contentResolver
        android.provider.Settings.Secure.putString(
            cr, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, ""
        )
        prefs.markPaused(bank, 1L)
        TrackingModeController.refresh(context)

        assertEquals(TrackingMode.PRECISION, TrackingState.mode.value)
        assertTrue("watcher must keep running to offer the resume prompt", TrackingWatcherService.shouldRun(context))
    }

    @Test fun existingUser_isNotSwitchedToConflictPausingBehindTheirBack() {
        switchAccessibilityServiceOn()
        TrackingModeController.refresh(context)
        assertEquals(TrackingMode.PRECISION, TrackingState.mode.value)
        assertFalse(prefs.pauseForConflicts)
    }

    @Test fun turningConflictPausingOff_dismissesTheOneTimeNotice() {
        TrackingModeController.setPauseForConflicts(context, false)
        assertTrue(prefs.legacyNoticeDismissed)
    }

    @Test fun watcher_startsAsForegroundServiceWithItsNotification() {
        prefs.chooseMode(TrackingMode.STANDARD)
        val watcher = Robolectric.buildService(TrackingWatcherService::class.java).create().get()
        assertNotNull(shadowOf(watcher).lastForegroundNotification)
        assertTrue(SessionTracker.isRunning)
        watcher.onDestroy()
    }
}
