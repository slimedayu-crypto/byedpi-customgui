package io.github.romanvht.byedpi

import com.google.gson.Gson
import io.github.romanvht.byedpi.data.SavedTestRun
import io.github.romanvht.byedpi.data.SiteResult
import io.github.romanvht.byedpi.data.StrategyResult
import io.github.romanvht.byedpi.data.TestState
import io.github.romanvht.byedpi.utility.AutoTuneUtils
import io.github.romanvht.byedpi.utility.TestLog
import org.junit.Assert.*
import org.junit.Test

class FocusedRunTest {
    private val site = "https://www.tiktok.com/"
    private val timeout = SiteResult(site, 0, 1, successfulResponses = 0, transportError = "TIMEOUT_RESPONSE",
        attempts = listOf("TIMEOUT_RESPONSE"), attemptDurationsMs = listOf(5067), connectDurationsMs = listOf(67))

    @Test fun interruptionIsNotAFifthCompletedStrategy() {
        val rows = List(4) { index ->
            val two = timeout.copy(attempts = listOf("TIMEOUT_RESPONSE", "TIMEOUT_RESPONSE"))
            StrategyResult("command-$index", 0, 1, 1, true, mutableListOf(two))
        } + StrategyResult("stopped", totalRequests = 1).apply { markError("INTERRUPTED") }
        val report = SavedTestRun.read(Gson().toJson(SavedTestRun(rows, interrupted = true, planned = 66)).reader())
        val state = TestState(strategies = report.strategies, wasInterrupted = report.interrupted, planned = report.planned)
        val log = TestLog.format(state)
        assertTrue(log, "Completed: 4 · Started: 5 · Planned: 66" in log)
        assertTrue(log, "HTTP 2xx attempts: 0 / 8" in log)
        assertTrue(log, "No completed HTTP attempts" in log)
        assertTrue(log, "Proxy: INTERRUPTED" in log)
        assertFalse(log, "0/0" in log)
        assertNull(AutoTuneUtils.pickBest(state.strategies))
    }

    @Test fun keepTheFinishedAttemptWhenTheNextOneIsCancelled() {
        val row = StrategyResult("partial", totalRequests = 1)
        row.recordSite(timeout, finished = false)
        row.markError("INTERRUPTED")
        val log = TestLog.format(TestState(strategies = listOf(row), wasInterrupted = true))
        assertTrue(log, "TIMEOUT_RESPONSE · elapsed 5067 ms · connect 67 ms" in log)
        assertEquals(1, row.attemptCount)
        assertEquals(0, row.currentProgress)
        assertNull(AutoTuneUtils.pickBest(listOf(row)))
    }

    @Test fun finalSnapshotReplacesEarlierAttemptsWithoutDuplicatingSites() {
        val row = StrategyResult("retry", totalRequests = 1)
        row.recordSite(timeout, finished = false)
        row.recordSite(timeout.copy(successCount = 1, successfulResponses = 1, attempts =
            listOf("TIMEOUT_RESPONSE", "HTTP 200")), finished = true)
        assertEquals(1, row.currentProgress)
        assertEquals(1, row.siteResults.size)
        assertEquals(1, row.successCount)
        assertEquals(2, row.attemptCount)
        assertEquals(50, row.reliablePercentage)
    }
}
