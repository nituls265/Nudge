package com.nitulshah.nudge

/** What the watcher should do after looking at the app in front. */
enum class PromptDecision { NONE, PROMPT, CLEAR_PAUSE }

/** Facts the prompter needs about the current situation. */
data class PromptInput(
    val foregroundPackage: String?,
    val nowMs: Long,
    val serviceEnabled: Boolean,
    val pausedByNudge: Boolean,
    val lastPromptAt: Long,
    val ignoredPrompts: Int,
    val feedApps: Set<String>,
    val conflictApps: Set<String>
)

/**
 * Decides when to ask the user to turn scroll tracking back on after Nudge paused
 * itself for a conflicting app.
 *
 * Principles: only ask if Nudge itself paused (never nag someone who turned the
 * service off on purpose); only ask when it is useful (a feed app is in front);
 * never ask while a conflicting app is in front; don't ask repeatedly; and stop
 * asking after a few ignored prompts, leaving the in-app status as the way back.
 */
class ReenablePrompter(
    private val stableMs: Long = DEFAULT_STABLE_MS,
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    private val maxIgnored: Int = DEFAULT_MAX_IGNORED
) {
    private var candidate: String? = null
    private var candidateSince = 0L

    fun onTick(input: PromptInput): PromptDecision {
        if (input.serviceEnabled) {
            reset()
            return if (input.pausedByNudge) PromptDecision.CLEAR_PAUSE else PromptDecision.NONE
        }
        if (!input.pausedByNudge) { reset(); return PromptDecision.NONE }

        val fg = input.foregroundPackage
        if (fg == null || fg in input.conflictApps || fg !in input.feedApps) {
            reset()
            return PromptDecision.NONE
        }

        // The feed app must stay in front briefly, so flicking through it on the
        // way somewhere else doesn't trigger a prompt.
        if (candidate != fg) {
            candidate = fg
            candidateSince = input.nowMs
            return PromptDecision.NONE
        }
        if (input.nowMs - candidateSince < stableMs) return PromptDecision.NONE

        if (input.ignoredPrompts >= maxIgnored) return PromptDecision.NONE
        if (input.lastPromptAt != 0L && input.nowMs - input.lastPromptAt < cooldownMs) {
            return PromptDecision.NONE
        }
        // Ask once per visit; the next visit starts a new candidate.
        reset()
        return PromptDecision.PROMPT
    }

    private fun reset() { candidate = null; candidateSince = 0L }

    companion object {
        const val DEFAULT_STABLE_MS = 1_500L
        const val DEFAULT_COOLDOWN_MS = 20 * 60_000L
        const val DEFAULT_MAX_IGNORED = 3
    }
}
