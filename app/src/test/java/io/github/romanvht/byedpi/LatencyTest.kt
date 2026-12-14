package io.github.romanvht.byedpi

import io.github.romanvht.byedpi.data.SiteResult
import io.github.romanvht.byedpi.data.StrategyResult
import io.github.romanvht.byedpi.data.medianMs
import io.github.romanvht.byedpi.utility.AutoTuneUtils
import org.junit.Assert.*
import org.junit.Test

class LatencyTest {
    private fun sample(name: String, vararg ms: Long) =
        StrategyResult(name, ms.size, ms.size, isCompleted = true, confirmed = true).apply {
            ms.forEachIndexed { i, time ->
                siteResults.add(SiteResult("site-$i", 2, 2, 200, time, 2))
            }
        }

    @Test fun medianUsesSuccessfulResponsesOnly() {
        assertNull(emptyList<Long>().medianMs())
        val result = sample("a", 80, 140)
        result.siteResults.add(SiteResult("error", 1, 1, 403, 2, 0))
        result.siteResults.add(SiteResult("timeout", 0, 1, 200, 3, 0, "TIMEOUT_BODY"))
        assertEquals(110L, result.responseLatencyMs)
        assertEquals(140L, result.p90LatencyMs)
    }

    @Test fun fastErrorsDoNotBeatStableResults() {
        val stable = sample("stable", 220, 240)
        val flaky = sample("flaky", 20, 40)
        flaky.siteResults[0] = flaky.siteResults.first().copy(successfulResponses = 1)
        assertSame(stable, AutoTuneUtils.pickBest(listOf(flaky, stable)))
        flaky.siteResults[0] = flaky.siteResults.first().copy(successfulResponses = 2,
            attempts = listOf("TIMEOUT_RESPONSE", "HTTP 200", "HTTP 200"))
        assertSame(stable, AutoTuneUtils.pickBest(listOf(flaky, stable)))
    }

    @Test fun aSlowTailCanOutweighASmallMedianAdvantage() {
        val stable = sample("stable", 120, 130, 140)
        val spikes = sample("spikes", 100, 110, 2100)
        assertSame(stable, AutoTuneUtils.pickBest(listOf(spikes, stable)))
    }

    @Test fun compareFinalistsAndRequireAMeaningfulImprovement() {
        val current = sample("current", 320)
        val slow = sample("slow", 610)
        val fast = sample("fast", 190)
        val candidates = listOf(current, slow, fast)
        assertFalse(AutoTuneUtils.enoughSamples(candidates.take(1)))
        assertTrue(AutoTuneUtils.enoughSamples(candidates))
        val finalists = AutoTuneUtils.finalists(candidates)
        assertEquals(listOf(fast, current), finalists)
        assertSame(fast, AutoTuneUtils.chooseVerified(finalists, current))
        fast.confirmed = false
        assertSame(current, AutoTuneUtils.chooseVerified(finalists, current))
        assertSame(current, AutoTuneUtils.chooseVerified(listOf(current, sample("jitter", 298)), current))
        current.confirmed = false
        assertNull(AutoTuneUtils.chooseVerified(finalists, current))
    }

    @Test fun coverageComesBeforeSpeed() {
        val slow = sample("all", 450, 500)
        val fast = sample("partial", 20).apply { totalRequests = 2 }
        assertSame(slow, AutoTuneUtils.pickBest(listOf(fast, slow)))
    }
}
