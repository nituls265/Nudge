package com.nitulshah.nudge

import android.content.Context
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import androidx.test.core.app.ApplicationProvider
import com.nitulshah.nudge.data.ScrollDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Counts real scroll events through the real service while the things that can
 * disturb the counter happen around it (unlocks, screen off, a banking-app
 * pause and resume), and checks the count never goes backwards.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScrollCountSoakTest {

    private lateinit var context: Context
    private lateinit var prefs: TrackingPrefs
    private val bank = "com.example.bank"

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(TrackingPrefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        prefs = TrackingPrefs(context)
        prefs.conflictApps = setOf(bank)
        TrackingState.resetScrollCount()
        TrackingState.resetUnlockCount()
        TrackingState._isPaused.value = false
        TrackingState.currentDayString = ""
        // The database and repository are process-wide singletons, so rows saved by
        // an earlier test would otherwise be restored into this one.
        runBlocking(Dispatchers.IO) { ScrollDatabase.getDatabase(context).clearAllTables() }
    }

    private fun connect(): MyAccessibilityService {
        val s = Robolectric.setupService(MyAccessibilityService::class.java)
        MyAccessibilityService::class.java.getDeclaredMethod("onServiceConnected")
            .apply { isAccessible = true }.invoke(s)
        return s
    }

    /** One real, filter-passing vertical scroll in a feed app. */
    private fun scroll(s: MyAccessibilityService) {
        Thread.sleep(450)    // the service ignores scrolls closer than 400 ms
        val e = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_VIEW_SCROLLED).apply {
            packageName = "com.instagram.android"
            className = "androidx.recyclerview.widget.RecyclerView"
            scrollDeltaX = 0      // unset defaults to -1, which the service reads as a diagonal pinch
            scrollDeltaY = 120
        }
        s.onAccessibilityEvent(e)
    }

    private fun count() = TrackingState.scrollCount.value
    private fun idle() = shadowOf(android.os.Looper.getMainLooper()).idle()

    @Test fun countGrowsAcrossUnlocksAndScreenOff() {
        prefs.chooseMode(TrackingMode.PRECISION)
        val s = connect()
        var last = 0
        fun step(label: String) {
            scroll(s); idle()
            assertTrue("count went backwards after $label: $last -> ${count()}", count() >= last)
            last = count()
        }
        repeat(3) { step("start") }
        assertEquals(3, count())

        context.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT)); idle()
        assertTrue("an unlock reset the counter: ${count()}", count() >= last)
        repeat(3) { step("after unlock") }

        context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF)); idle()
        context.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT)); idle()
        repeat(3) { step("after screen off and unlock") }

        assertEquals(9, count())
        s.onDestroy()
    }

    @Test fun countSurvivesAPauseAndResume() {
        prefs.chooseMode(TrackingMode.PRECISION)
        var s = connect()
        repeat(4) { scroll(s) }; idle()
        assertEquals(4, count())

        // A banking app comes to the front: the service saves and steps aside.
        s.onAccessibilityEvent(
            AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply { packageName = bank }
        )
        idle()
        s.onDestroy()                 // Android stops the service
        assertEquals("pause must not change the count", 4, count())

        // The user switches the service back on: a fresh service instance connects.
        s = connect(); idle()
        assertEquals("resuming lost the count", 4, count())
        repeat(2) { scroll(s) }; idle()
        assertEquals(6, count())
        s.onDestroy()
    }

    @Test fun countSurvivesWatcherStartingAndStopping() {
        prefs.chooseMode(TrackingMode.PRECISION)
        val s = connect()
        repeat(3) { scroll(s) }; idle()

        val watcher = Robolectric.buildService(TrackingWatcherService::class.java).create().get()
        idle()
        assertEquals(3, count())
        scroll(s); idle()
        watcher.onDestroy(); idle()
        assertEquals(4, count())
        s.onDestroy()
    }
}
