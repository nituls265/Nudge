package com.nitulshah.nudge

/** The slice of persisted state the resume logic reads and updates. */
interface PauseStore {
    val pausedByNudge: Boolean
    val lastPromptAt: Long
    val ignoredPrompts: Int
    val feedApps: Set<String>
    val conflictApps: Set<String>
    fun recordPrompt(nowMs: Long)
    fun clearPause()
}

/** What the resume logic can make happen. */
interface ResumeActions {
    fun showResumePrompt(feedPackage: String)
    fun pauseEnded()
}

/**
 * One step of the "should we ask to resume scroll tracking?" loop. The watcher
 * service calls [tick] about once a second while tracking is paused; tests call
 * it with a scripted clock.
 */
class ResumeWatcher(
    private val store: PauseStore,
    private val actions: ResumeActions,
    private val prompter: ReenablePrompter = ReenablePrompter()
) {
    fun tick(foregroundPackage: String?, serviceEnabled: Boolean, nowMs: Long) {
        val decision = prompter.onTick(
            PromptInput(
                foregroundPackage = foregroundPackage,
                nowMs             = nowMs,
                serviceEnabled    = serviceEnabled,
                pausedByNudge     = store.pausedByNudge,
                lastPromptAt      = store.lastPromptAt,
                ignoredPrompts    = store.ignoredPrompts,
                feedApps          = store.feedApps,
                conflictApps      = store.conflictApps
            )
        )
        when (decision) {
            PromptDecision.PROMPT -> {
                val pkg = foregroundPackage ?: return
                store.recordPrompt(nowMs)
                actions.showResumePrompt(pkg)
            }
            PromptDecision.CLEAR_PAUSE -> {
                store.clearPause()
                actions.pauseEnded()
            }
            PromptDecision.NONE -> Unit
        }
    }
}
