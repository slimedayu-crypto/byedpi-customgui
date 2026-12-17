package io.github.romanvht.byedpi.data

data class TestState(
    val runId: Long = 0,
    val isLoaded: Boolean = false,
    val isRunning: Boolean = false,
    val isStopping: Boolean = false,
    val currentStrategy: Int = 0,
    val strategies: List<StrategyResult> = emptyList(),
    val failed: Boolean = false,
    val wasInterrupted: Boolean = false,
    val planned: Int? = null,
) {
    val finishedCount: Int get() = strategies.count { it.isCompleted && it.engineError == null }
    val startedCount: Int get() = strategies.count { it.totalRequests > 0 }
}
