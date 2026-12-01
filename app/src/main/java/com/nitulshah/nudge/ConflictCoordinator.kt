package com.nitulshah.nudge

/** What happens when Nudge steps aside for a conflicting app. */
interface ConflictActions {
    /** Persist counters now, because the service is about to stop. */
    fun flushCounts()
    fun removeBubble()
    fun markPaused(pkg: String, nowMs: Long)
    fun notifyPaused(pkg: String)
    fun disableService()
}

/** The settings the coordinator reads on every event. */
data class ConflictConfig(
    val pauseForConflicts: Boolean,
    val conflictApps: Set<String>,
    val ownPackage: String
)

/**
 * Decides, per accessibility event, whether to switch the service off because a
 * conflicting app (one that refuses to run beside an accessibility service) just
 * came to the front. Pure logic: every side effect goes through [ConflictActions].
 */
class ConflictCoordinator(
    private val config: () -> ConflictConfig,
    private val actions: ConflictActions,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private var lastPauseAt = 0L

    /**
     * @return true when this event made the service pause, so the caller must
     * stop handling it.
     */
    fun onEvent(packageName: String): Boolean {
        if (packageName.isEmpty()) return false
        val c = config()
        if (!c.pauseForConflicts) return false
        if (packageName == c.ownPackage) return false
        if (packageName !in c.conflictApps) return false

        // Several events from the same window arrive before the service stops;
        // pause once.
        val now = clock()
        if (lastPauseAt != 0L && now - lastPauseAt < DEDUPE_MS) return true
        lastPauseAt = now

        // Order matters: save and notify first, switch off last.
        actions.flushCounts()
        actions.removeBubble()
        actions.markPaused(packageName, now)
        actions.notifyPaused(packageName)
        actions.disableService()
        return true
    }

    companion object {
        const val DEDUPE_MS = 5_000L
    }
}
