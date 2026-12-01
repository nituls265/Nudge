package com.nitulshah.nudge

import org.junit.Assert.assertEquals
import org.junit.Test

class ReenablePrompterTest {

    private val feed = setOf("com.instagram.android", "com.google.android.youtube")
    private val conflicts = setOf("com.example.bank")
    private val min = 60_000L

    private fun input(
        fg: String?,
        now: Long,
        serviceEnabled: Boolean = false,
        paused: Boolean = true,
        lastPrompt: Long = 0L,
        ignored: Int = 0
    ) = PromptInput(fg, now, serviceEnabled, paused, lastPrompt, ignored, feed, conflicts)

    @Test fun feedAppOpened_promptsOnceItStaysInFront() {
        val p = ReenablePrompter()
        assertEquals(PromptDecision.NONE, p.onTick(input("com.instagram.android", 0)))
        assertEquals(PromptDecision.NONE, p.onTick(input("com.instagram.android", 1_000)))
        assertEquals(PromptDecision.PROMPT, p.onTick(input("com.instagram.android", 1_600)))
    }

    @Test fun quickPassThroughFeedApp_doesNotPrompt() {
        val p = ReenablePrompter()
        p.onTick(input("com.instagram.android", 0))
        assertEquals(PromptDecision.NONE, p.onTick(input("com.android.launcher", 800)))
        assertEquals(PromptDecision.NONE, p.onTick(input("com.instagram.android", 1_000)))
        assertEquals(PromptDecision.NONE, p.onTick(input("com.instagram.android", 1_500)))
    }

    @Test fun nonFeedApp_neverPrompts() {
        val p = ReenablePrompter()
        for (t in 0..10_000 step 500) {
            assertEquals(PromptDecision.NONE, p.onTick(input("com.android.settings", t.toLong())))
        }
    }

    @Test fun conflictingAppInFront_neverPrompts() {
        val p = ReenablePrompter()
        for (t in 0..10_000 step 500) {
            assertEquals(PromptDecision.NONE, p.onTick(input("com.example.bank", t.toLong())))
        }
    }

    @Test fun userTurnedServiceOffThemselves_isNeverNagged() {
        val p = ReenablePrompter()
        for (t in 0..10_000 step 500) {
            assertEquals(
                PromptDecision.NONE,
                p.onTick(input("com.instagram.android", t.toLong(), paused = false))
            )
        }
    }

    @Test fun serviceBackOn_clearsPause() {
        val p = ReenablePrompter()
        assertEquals(PromptDecision.CLEAR_PAUSE, p.onTick(input("com.instagram.android", 0, serviceEnabled = true)))
        assertEquals(PromptDecision.NONE, p.onTick(input("com.instagram.android", 100, serviceEnabled = true, paused = false)))
    }

    @Test fun cooldown_blocksRepeatPrompts_thenAllowsLater() {
        val p = ReenablePrompter()
        val last = 10 * min
        p.onTick(input("com.instagram.android", last + 1 * min, lastPrompt = last, ignored = 1))
        assertEquals(
            PromptDecision.NONE,
            p.onTick(input("com.instagram.android", last + 1 * min + 2_000, lastPrompt = last, ignored = 1))
        )
        // Still in the same feed app when the cooldown ends: it asks right then.
        val later = last + 25 * min
        assertEquals(
            PromptDecision.PROMPT,
            p.onTick(input("com.instagram.android", later, lastPrompt = last, ignored = 1))
        )
    }

    @Test fun cooldownOver_butNewVisit_stillWaitsForStability() {
        val p = ReenablePrompter()
        val last = 10 * min
        val later = last + 25 * min
        assertEquals(
            PromptDecision.NONE,
            p.onTick(input("com.instagram.android", later, lastPrompt = last, ignored = 1))
        )
        assertEquals(
            PromptDecision.PROMPT,
            p.onTick(input("com.instagram.android", later + 2_000, lastPrompt = last, ignored = 1))
        )
    }

    @Test fun afterThreeIgnoredPrompts_stopsAsking() {
        val p = ReenablePrompter()
        p.onTick(input("com.instagram.android", 100 * min, ignored = 3))
        assertEquals(
            PromptDecision.NONE,
            p.onTick(input("com.instagram.android", 100 * min + 5_000, ignored = 3))
        )
    }

    @Test fun oneVisit_promptsOnlyOnce() {
        val p = ReenablePrompter()
        p.onTick(input("com.instagram.android", 0))
        assertEquals(PromptDecision.PROMPT, p.onTick(input("com.instagram.android", 2_000)))
        // Same visit continues; the caller records the prompt, so cooldown now applies.
        assertEquals(
            PromptDecision.NONE,
            p.onTick(input("com.instagram.android", 4_000, lastPrompt = 2_000, ignored = 1))
        )
    }

    @Test fun switchingBetweenFeedApps_restartsTheStabilityWait() {
        val p = ReenablePrompter()
        p.onTick(input("com.instagram.android", 0))
        assertEquals(PromptDecision.NONE, p.onTick(input("com.google.android.youtube", 1_400)))
        assertEquals(PromptDecision.NONE, p.onTick(input("com.google.android.youtube", 2_000)))
        assertEquals(PromptDecision.PROMPT, p.onTick(input("com.google.android.youtube", 3_000)))
    }
}
