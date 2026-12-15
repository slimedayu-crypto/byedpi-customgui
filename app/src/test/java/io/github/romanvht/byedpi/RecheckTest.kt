package io.github.romanvht.byedpi

import com.google.gson.Gson
import io.github.romanvht.byedpi.data.SiteResult
import io.github.romanvht.byedpi.data.StrategyResult
import io.github.romanvht.byedpi.data.TestState
import io.github.romanvht.byedpi.utility.CheckTargets
import io.github.romanvht.byedpi.utility.RecheckPlan
import io.github.romanvht.byedpi.utility.TestLog
import org.junit.Assert.*
import org.junit.Test

class RecheckTest {
    private val targets = CheckTargets.parse("www.tiktok.com", emptyList())

    private fun initial(name: String, time: Long? = null, retry: Boolean = true): StrategyResult {
        val successes = if (time != null) 1 else 0
        val attempts = mutableListOf<String>()
        if (retry) attempts += "TIMEOUT_RESPONSE"
        attempts += if (time != null) "HTTP 200" else "TIMEOUT_RESPONSE"
        val site = SiteResult(targets.urls.single(), successes, 1, if (time != null) 200 else null,
            time, successes, attempts = attempts)
        return StrategyResult(name, successes, 1, 1, true, mutableListOf(site), checkMode = "manual",
            networkType = "wifi", ipv6Enabled = false, timeoutSec = 5)
    }

    @Test fun compareOnlyTheThreeSuccessesInTheSingleTargetReport() {
        val rows = (1..9).map {
            when (it) {
                1 -> initial("1", 732)
                6 -> initial("6", 3657, retry = false)
                7 -> initial("7", 1906)
                else -> initial(it.toString())
            }
        }
        val plan = requireNotNull(RecheckPlan.create(targets, rows))
        assertEquals(listOf("6", "1", "7"), plan.commands)
        assertEquals(targets.urls, plan.sites)
        assertEquals(17, rows.sumOf { it.attemptCount })
        assertEquals(3, rows.sumOf { it.successfulAttempts })
        assertEquals(1, rows.first().displayScore)
        assertEquals(2, rows.first().displayTotal)
        assertEquals(50, rows.first().displayPercent)
        assertEquals(100, rows[5].displayPercent)
        assertFalse(rows.any { it.confirmed })
        assertTrue(rows.all { it.verificationStatus == "not_checked" })
    }

    @Test fun doNotProbeUnselectedSitesOrBrokenCommands() {
        val good = initial("works", 600)
        val rows = listOf(initial("timeout"), good.copy(command = "failed", engineError = "STOPPED"),
            good.copy(command = "partial", isCompleted = false), good, good)
        assertNull(RecheckPlan.create(CheckTargets(emptyList(), emptyList()), rows))
        assertNull(RecheckPlan.create(CheckTargets.parse("example.org", emptyList()), rows))
        assertNull(RecheckPlan.create(targets, rows.take(3)))
        assertEquals(listOf("works"), RecheckPlan.create(targets, rows)?.commands)
        assertEquals(3, RecheckPlan.create(targets, (1..7).map { initial("test-$it", 100) })?.commands?.size)
    }

    @Test fun allThreeFreshProbesOnEveryTargetAreRequired() {
        val one = initial("test", 100, retry = false)
        assertFalse(RecheckPlan.confirmed(one))
        val checked = one.copy(verificationAttempted = true)
        val site = checked.siteResults.single().copy(successCount = 3, totalCount = 3,
            successfulResponses = 3, attempts = List(3) { "HTTP 200" }, headerSamplesMs = listOf(95, 100, 3200))
        checked.siteResults[0] = site
        assertTrue(RecheckPlan.confirmed(checked))
        assertEquals(100L, checked.responseLatencyMs)
        assertEquals(3200L, checked.p90LatencyMs)
        assertEquals(875L, checked.latencyCostMs)
        assertFalse(RecheckPlan.confirmed(checked.copy(engineError = "STOPPED")))
        checked.siteResults[0] = site.copy(successfulResponses = 2, attempts = listOf("HTTP 200", "HTTP 200", "TIMEOUT_RESPONSE"))
        assertEquals("not_confirmed", checked.verificationStatus)
        assertEquals(66, checked.displayPercent)
        assertFalse(RecheckPlan.confirmed(checked))
        checked.totalRequests = 2
        checked.siteResults.add(site.copy(site = "https://example.org/"))
        assertFalse(RecheckPlan.confirmed(checked))
        assertEquals(2, checked.displayScore)
        assertEquals(2, checked.displayTotal)
    }

    @Test fun logSeparatesElapsedTimeFromSuccessfulHeadersAndAvoidsOneSamplePercentiles() {
        val row = initial("test", 732)
        row.siteResults[0] = row.siteResults[0].copy(
            headerSamplesMs = listOf(732L), attemptDurationsMs = listOf(5002L, 824L))
        val text = TestLog.format(TestState(strategies = listOf(row)))
        for (label in listOf("Mode: manual · IPv6: false", "verification=not_checked", "Timeout: 5 s",
            "HTTP 2xx attempts: 1/2 (50%)", "median: 732 ms", "TIMEOUT_RESPONSE · elapsed 5002 ms", "HTTP 200 · elapsed 824 ms")) {
            assertTrue(text, label in text)
        }
        assertFalse("p90" in text)
    }

    @Test fun previousVersionResultsRemainUsable() {
        val legacy = """{"command":"saved","successCount":1,"totalRequests":1,"isCompleted":true,
            "siteResults":[{"site":"https://www.tiktok.com/","successCount":1,"totalCount":1,
            "successfulResponses":1,"responseLatencyMs":732,"httpStatus":200,
            "attempts":["TIMEOUT_RESPONSE","HTTP 200"]}]}"""
        val row = Gson().fromJson(legacy, StrategyResult::class.java)
        assertEquals("unknown", row.verificationStatus)
        assertEquals(50, row.displayPercent)
        assertEquals(732L, row.latencyCostMs)
        assertEquals(listOf("saved"), RecheckPlan.create(targets, listOf(row))?.commands)
    }
}
