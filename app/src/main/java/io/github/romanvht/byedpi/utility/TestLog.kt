package io.github.romanvht.byedpi.utility

import android.content.Context
import android.widget.Toast
import io.github.romanvht.byedpi.BuildConfig
import io.github.romanvht.byedpi.R
import io.github.romanvht.byedpi.data.TestState

object TestLog {
    fun copy(context: Context, state: TestState) {
        if (state.strategies.none { it.isCompleted || it.attemptCount > 0 }) {
            Toast.makeText(context, R.string.test_log_empty, Toast.LENGTH_SHORT).show()
            return
        }

        ClipboardUtils.copy(context, format(state), "ByeByeDPI test")
    }

    internal fun format(state: TestState): String {
        val rows = state.strategies.filter { it.isCompleted || it.attemptCount > 0 }
        val first = rows.firstOrNull()
        return buildString {
            appendLine("ByeByeDPI ${BuildConfig.VERSION_NAME}")
            appendLine("Network: ${first?.networkType ?: "unknown"}")
            appendLine("Mode: ${first?.checkMode ?: "unknown"} · IPv6: ${first?.ipv6Enabled ?: "unknown"}")
            appendLine("Completed: ${state.finishedCount} · Started: ${state.startedCount} · Planned: ${state.planned ?: "unknown"}")
            val attempts = rows.sumOf { it.attemptCount }
            appendLine("Running: ${state.isRunning}")
            if (attempts > 0) appendLine("HTTP 2xx attempts: ${rows.sumOf { it.successfulAttempts }} / $attempts")
            appendLine("Failed: ${state.failed} · Interrupted: ${state.wasInterrupted}")
            rows.forEach { strategy ->
                appendLine()
                appendLine("SOCKS · ${strategy.command} · verification=${strategy.verificationStatus}")
                strategy.timeoutSec?.let { appendLine("Timeout: $it s") }
                strategy.engineError?.let { appendLine("Proxy: $it") }
                strategy.controlResult?.let {
                    val detail = it.httpStatus?.let { status -> "HTTP $status" } ?: it.transportError
                    appendLine("Cloudflare control: ${detail ?: "no response"}")
                }
                if (strategy.attemptCount == 0) {
                    appendLine("No completed HTTP attempts")
                } else {
                    if (strategy.isCompleted && strategy.engineError == null) {
                        appendLine("Reachable: ${strategy.successCount}/${strategy.totalRequests} · HTTP 2xx: ${strategy.successfulSites}")
                    }
                    appendLine("HTTP 2xx attempts: ${strategy.successfulAttempts}/${strategy.attemptCount} (${strategy.reliablePercentage}%)")
                }
                strategy.responseLatencyMs?.let {
                    val tail = if (strategy.latencySamples.size > 1) " · p90: ${strategy.p90LatencyMs} ms" else ""
                    appendLine("HTTP 2xx median: $it ms$tail")
                }
                strategy.siteResults.forEach { site ->
                    val details = listOfNotNull(
                        "${site.httpSuccesses}/${site.attemptCount} HTTP 2xx",
                        site.responseLatencyMs?.let { "$it ms" },
                        if (site.attempts.isNullOrEmpty()) site.transportError ?: site.httpStatus?.let { "HTTP $it" } else null,
                    )
                    appendLine("${site.site} — ${details.joinToString(" · ")}")
                    site.attempts?.forEachIndexed { i, outcome ->
                        val elapsed = site.attemptDurationsMs?.getOrNull(i)?.let { " · elapsed $it ms" }.orEmpty()
                        val connect = site.connectDurationsMs?.getOrNull(i)?.let { " · connect $it ms" }.orEmpty()
                        appendLine("  #${i + 1} $outcome$elapsed$connect")
                    }
                }
                strategy.appList.forEach { app ->
                    appendLine("${app.appName} — ${app.status.name} · ${app.latencyMs} ms")
                }
            }
        }
    }
}
