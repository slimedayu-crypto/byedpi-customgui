package io.github.romanvht.byedpi.utility

import io.github.romanvht.byedpi.data.StrategyResult

/** A fresh manual comparison, limited to the same explicitly selected addresses. */
class RecheckPlan private constructor(val sites: List<String>, val commands: List<String>) {
    companion object {
        const val REQUESTS = 3
        private const val LIMIT = 3

        fun create(targets: CheckTargets, results: List<StrategyResult>): RecheckPlan? {
            val sites = targets.urls
            if (sites.isEmpty()) return null
            val selected = sites.toSet()
            val commands = results.asSequence()
                .filter { it.isCompleted && it.engineError == null && it.successfulAttempts > 0 }
                .filter { it.totalRequests == sites.size && it.siteResults.map { s -> s.site }.toSet() == selected }
                .sortedWith(java.util.Collections.reverseOrder(StrategyResult.qualityOrder))
                .map { it.command }.filter { it.isNotBlank() }.distinct().take(LIMIT).toList()
            return if (commands.isEmpty()) null else RecheckPlan(sites, commands)
        }

        fun confirmed(result: StrategyResult): Boolean =
            result.isCompleted && result.engineError == null && result.totalRequests > 0 &&
                result.siteResults.size == result.totalRequests &&
                result.siteResults.all { it.attemptCount == REQUESTS && it.successfulResponses == REQUESTS }
    }
}
