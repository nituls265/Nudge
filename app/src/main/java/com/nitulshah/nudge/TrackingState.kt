package com.nitulshah.nudge

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Process-wide live tracking state shared by the accessibility service, the
 * watcher service, the view model and the midnight worker. It lives outside any
 * one Android service so that turning a service off never drops the counters.
 */
object TrackingState {

    // Day key the live counters belong to. Main-thread only.
    internal var currentDayString: String = ""

    // The tracking mode the user is in (null until they have chosen one).
    internal val _mode = MutableStateFlow<TrackingMode?>(null)
    val mode: StateFlow<TrackingMode?> = _mode.asStateFlow()

    // Intervention state
    internal val _interventionState = MutableStateFlow<InterventionState>(InterventionState.Idle)
    val interventionState = _interventionState.asStateFlow()

    fun resetIntervention() {
        _interventionState.value = InterventionState.Idle
    }

    fun startInterventionCooldown() {
        _interventionState.value = InterventionState.Cooldown
    }

    // Scroll state
    internal val _scrollCount = MutableStateFlow(0)
    val scrollCount: StateFlow<Int> = _scrollCount.asStateFlow()

    internal val _scrollTimestamps = MutableStateFlow<List<Long>>(emptyList())
    val scrollTimestamps: StateFlow<List<Long>> = _scrollTimestamps.asStateFlow()

    internal val hourlyScrollCounts = java.util.concurrent.ConcurrentHashMap<Int, Int>()

    // Unlock state
    internal val _unlockCount       = MutableStateFlow(0)
    val unlockCount: StateFlow<Int> = _unlockCount.asStateFlow()

    internal val _firstUnlockMs     = MutableStateFlow(0L)
    val firstUnlockMs: StateFlow<Long> = _firstUnlockMs.asStateFlow()

    internal val _lastUnlockMs      = MutableStateFlow(0L)
    val lastUnlockMs: StateFlow<Long> = _lastUnlockMs.asStateFlow()

    internal val _avgSessionMin     = MutableStateFlow(0f)
    val avgSessionMin: StateFlow<Float> = _avgSessionMin.asStateFlow()

    internal val _longestSessionMin = MutableStateFlow(0)
    val longestSessionMin: StateFlow<Int> = _longestSessionMin.asStateFlow()

    // Per-app scroll state
    internal val _appScrollCounts = MutableStateFlow<Map<String, Int>>(emptyMap())
    val appScrollCounts: StateFlow<Map<String, Int>> = _appScrollCounts.asStateFlow()

    // Shared UI state
    internal val _isBubbleVisible = MutableStateFlow(false)
    val isBubbleVisible: StateFlow<Boolean> = _isBubbleVisible.asStateFlow()

    internal val _isPaused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = _isPaused.asStateFlow()

    fun togglePause()            { _isPaused.update { !it } }
    fun toggleBubbleVisibility() { _isBubbleVisible.update { !it } }

    fun resetScrollCount() {
        _scrollCount.value = 0
        _scrollTimestamps.value = emptyList()
        hourlyScrollCounts.clear()
        _appScrollCounts.value = emptyMap()
        _interventionState.value = InterventionState.Idle
    }

    fun resetUnlockCount() {
        _unlockCount.value       = 0
        _firstUnlockMs.value     = 0L
        _lastUnlockMs.value      = 0L
        _avgSessionMin.value     = 0f
        _longestSessionMin.value = 0
    }
}
