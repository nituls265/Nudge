package com.nitulshah.nudge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConflictCoordinatorTest {

    private class Recorder : ConflictActions {
        val calls = mutableListOf<String>()
        override fun flushCounts() { calls += "flush" }
        override fun removeBubble() { calls += "bubble" }
        override fun markPaused(pkg: String, nowMs: Long) { calls += "mark:$pkg" }
        override fun notifyPaused(pkg: String) { calls += "notify:$pkg" }
        override fun disableService() { calls += "disable" }
    }

    private val bank = "com.example.bank"
    private var now = 1_000_000L

    private fun coordinator(
        rec: Recorder,
        enabled: Boolean = true,
        conflicts: Set<String> = setOf(bank)
    ) = ConflictCoordinator(
        config = { ConflictConfig(enabled, conflicts, ownPackage = "com.nitulshah.nudge") },
        actions = rec,
        clock = { now }
    )

    @Test fun conflictingApp_savesNotifiesAndSwitchesOffLast() {
        val rec = Recorder()
        assertTrue(coordinator(rec).onEvent(bank))
        assertEquals(listOf("flush", "bubble", "mark:$bank", "notify:$bank", "disable"), rec.calls)
    }

    @Test fun ordinaryApp_isIgnored() {
        val rec = Recorder()
        assertFalse(coordinator(rec).onEvent("com.instagram.android"))
        assertTrue(rec.calls.isEmpty())
    }

    @Test fun featureOff_neverPauses() {
        val rec = Recorder()
        assertFalse(coordinator(rec, enabled = false).onEvent(bank))
        assertTrue(rec.calls.isEmpty())
    }

    @Test fun ownApp_neverPausesEvenIfListed() {
        val rec = Recorder()
        val c = coordinator(rec, conflicts = setOf("com.nitulshah.nudge"))
        assertFalse(c.onEvent("com.nitulshah.nudge"))
        assertTrue(rec.calls.isEmpty())
    }

    @Test fun emptyPackage_isIgnored() {
        val rec = Recorder()
        assertFalse(coordinator(rec).onEvent(""))
        assertTrue(rec.calls.isEmpty())
    }

    @Test fun burstOfEventsFromSameWindow_pausesOnce() {
        val rec = Recorder()
        val c = coordinator(rec)
        assertTrue(c.onEvent(bank))
        now += 200
        assertTrue(c.onEvent(bank))      // still handled, but no second pause
        now += 200
        assertTrue(c.onEvent(bank))
        assertEquals(1, rec.calls.count { it == "disable" })
        assertEquals(1, rec.calls.count { it.startsWith("notify") })
    }

    @Test fun laterVisit_pausesAgain() {
        val rec = Recorder()
        val c = coordinator(rec)
        c.onEvent(bank)
        now += ConflictCoordinator.DEDUPE_MS + 1
        c.onEvent(bank)
        assertEquals(2, rec.calls.count { it == "disable" })
    }
}
