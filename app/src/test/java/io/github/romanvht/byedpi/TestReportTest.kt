package io.github.romanvht.byedpi

import com.google.gson.Gson
import io.github.romanvht.byedpi.data.SavedTestRun
import io.github.romanvht.byedpi.data.SiteResult
import io.github.romanvht.byedpi.data.StrategyResult
import io.github.romanvht.byedpi.utility.AutoTuneUtils
import org.junit.Assert.*
import org.junit.Test

class TestReportTest {
    private val good = SiteResult("example.org", 1, 1, 200, 164, 1, attempts = listOf("HTTP 200"))

    @Test fun verificationReplacesInitialSamplesOnce() {
        val row = StrategyResult("a", 1, 1, 1, true, mutableListOf(good), confirmed = true)
        row.beginVerification(12)
        assertEquals(0, row.attemptCount)
        assertTrue(row.siteResults.isEmpty())
        assertFalse(row.confirmed)
        assertEquals("checking", row.verificationStatus)
        row.siteResults.add(good.copy(totalCount = 2, successfulResponses = 2, attempts = listOf("HTTP 200", "HTTP 200")))
        row.isCompleted = true
        assertEquals(1, row.siteResults.size)
        assertEquals(2, row.attemptCount)
        assertTrue(AutoTuneUtils.confirmed(100, row))
    }

    @Test fun restoreOldQueueWithoutFictitiousResults() {
        val blank = SiteResult(good.site, 0, 2, attempts = emptyList())
        val row = StrategyResult("tested", 1, 1, 1, true, mutableListOf(blank, good))
        val old = Gson().toJson(listOf(row, StrategyResult("pending")))
        val report = SavedTestRun.read(old.reader())
        assertFalse(report.interrupted)
        assertEquals(listOf(good), report.strategies.single().siteResults)
    }

    @Test fun interruptedProbeKeepsActualSamplesButCannotWin() {
        val row = StrategyResult("partial", 1, 2, 1, false, mutableListOf(good))
        row.markError("INTERRUPTED")
        val saved = SavedTestRun(listOf(row), interrupted = true)
        val report = SavedTestRun.read(Gson().toJson(saved).reader())
        assertTrue(report.interrupted)
        assertEquals(1, report.strategies.single().attemptCount)
        assertNull(AutoTuneUtils.pickBest(report.strategies))
        assertTrue(SavedTestRun.read(Gson().toJson(SavedTestRun(failed = true)).reader()).failed)
    }

    @Test fun aRedirectOrARepeatOnlySuccessIsNotASteadyConnection() {
        assertTrue(AutoTuneUtils.healthyProbe(listOf(good)))
        val retried = good.copy(attempts = listOf("TIMEOUT_RESPONSE", "HTTP 200"))
        val redirect = SiteResult("redirect", 1, 1, 302, successfulResponses = 0)
        assertFalse(AutoTuneUtils.healthyProbe(listOf(retried)))
        assertFalse(AutoTuneUtils.healthyProbe(listOf(redirect)))
        assertFalse(AutoTuneUtils.healthyProbe(emptyList()))
        assertTrue(AutoTuneUtils.healthyProbe(List(7) { good } + redirect))
    }
}
