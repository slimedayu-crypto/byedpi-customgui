package io.github.romanvht.byedpi.utility

import android.content.Context
import android.widget.Toast
import io.github.romanvht.byedpi.BuildConfig
import io.github.romanvht.byedpi.R
import io.github.romanvht.byedpi.data.TestState

object TestLog {
    fun copy(context: Context, state: TestState) {
        val completed = state.strategies.filter { it.isCompleted }
        if (completed.isEmpty()) {
            Toast.makeText(context, R.string.test_log_empty, Toast.LENGTH_SHORT).show()
            return
        }

        val text = buildString {
            appendLine("ByeByeDPI ${BuildConfig.VERSION_NAME}")
            appendLine("Network: ${AutoTuneUtils.networkKey(context).substringBefore(':')}")
            appendLine("Failed: ${state.failed} · Interrupted: ${state.wasInterrupted}")
            completed.forEach { strategy ->
                appendLine()
                appendLine("SOCKS · ${strategy.command} · confirmed=${strategy.confirmed}")
                strategy.engineError?.let { appendLine("Proxy: $it") }
                strategy.controlResult?.let {
                    val detail = it.httpStatus?.let { status -> "HTTP $status" } ?: it.transportError
                    appendLine("Cloudflare control: ${detail ?: "no response"}")
                }
                appendLine("Reachable: ${strategy.successCount}/${strategy.totalRequests} · HTTP 2xx: ${strategy.successfulSites}")
                strategy.responseLatencyMs?.let {
                    appendLine("HTTP 2xx median: $it ms · p90: ${strategy.p90LatencyMs} ms · success/attempts: ${strategy.reliablePercentage}%")
                }
                strategy.siteResults.forEach { site ->
                    val details = listOfNotNull(
                        "${site.successCount}/${site.totalCount}",
                        site.httpStatus?.let { "HTTP $it" },
                        site.responseLatencyMs?.let { "$it ms" },
                        site.transportError,
                    )
                    appendLine("${site.site} — ${details.joinToString(" · ")}")
                    site.attempts?.forEachIndexed { i, outcome -> appendLine("  #${i + 1} $outcome") }
                }
                strategy.appList.forEach { app ->
                    appendLine("${app.appName} — ${app.status.name} · ${app.latencyMs} ms")
                }
            }
        }
        ClipboardUtils.copy(context, text, "ByeByeDPI test")
    }
}
