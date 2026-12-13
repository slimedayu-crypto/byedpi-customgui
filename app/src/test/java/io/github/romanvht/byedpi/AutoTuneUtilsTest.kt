package io.github.romanvht.byedpi

import io.github.romanvht.byedpi.data.AppCheckResult
import io.github.romanvht.byedpi.data.AppCheckStatus
import io.github.romanvht.byedpi.data.SiteResult
import io.github.romanvht.byedpi.data.StrategyResult
import io.github.romanvht.byedpi.utility.AutoTuneUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class AutoTuneUtilsTest {

    private fun strategy(
        command: String,
        success: Int,
        total: Int,
        completed: Boolean = true,
    ) = StrategyResult(
        command = command,
        successCount = success,
        totalRequests = total,
        isCompleted = completed,
    )

    @Test
    fun sampleSites_keepsShortListUntouched() {
        val sites = listOf("a.com", "b.com", "c.com")

        assertEquals(sites, AutoTuneUtils.sampleSites(sites, limit = 10))
    }

    @Test
    fun sampleSites_spreadsSitesAcrossTheWholeList() {
        val sites = (1..20).map { "site$it.com" }

        val sample = AutoTuneUtils.sampleSites(sites, limit = 10)

        assertEquals(10, sample.size)
        assertEquals("site1.com", sample.first())
        // Last bucket starts at index 18 (0-based), i.e. 19th site.
        assertEquals("site19.com", sample.last())
        assertEquals(sample.size, sample.distinct().size)
    }

    @Test
    fun pickBest_returnsHighestSuccessRate() {
        val weak = strategy("-o1", success = 4, total = 10)
        val strong = strategy("-o2", success = 9, total = 10)

        assertSame(strong, AutoTuneUtils.pickBest(listOf(weak, strong)))
    }

    @Test
    fun pickBest_prefersEarlierCandidateOnTie() {
        val first = strategy("-o1", success = 8, total = 10)
        val second = strategy("-o2", success = 8, total = 10)

        assertSame(first, AutoTuneUtils.pickBest(listOf(first, second)))
    }

    @Test
    fun pickBest_ignoresIncompleteStrategies() {
        val incomplete = strategy("-o1", success = 10, total = 10, completed = false)
        val completed = strategy("-o2", success = 5, total = 10)

        assertSame(completed, AutoTuneUtils.pickBest(listOf(incomplete, completed)))
    }

    @Test
    fun pickBest_rejectsResultsBelowMinimum() {
        val bad = strategy("-o1", success = 3, total = 10)

        assertNull(AutoTuneUtils.pickBest(listOf(bad)))
    }

    @Test
    fun pickBest_doesNotTreatHttpErrorsAsSuccessfulSites() {
        val reachable = strategy("-o1", success = 10, total = 10)
        repeat(10) {
            reachable.siteResults.add(SiteResult("site$it.com", 1, 1, 403, 100, 0))
        }
        val works = strategy("-o2", success = 8, total = 10)
        repeat(8) {
            works.siteResults.add(SiteResult("site$it.com", 1, 1, 200, 100, 1))
        }

        assertEquals(100, reachable.successPercentage)
        assertEquals(0, reachable.successfulSitePercentage)
        assertNull(AutoTuneUtils.pickBest(listOf(reachable)))
        assertSame(works, AutoTuneUtils.pickBest(listOf(reachable, works)))
    }

    @Test
    fun pickBest_handlesEmptyList() {
        assertNull(AutoTuneUtils.pickBest(emptyList()))
    }
    @Test
    fun tiktokPositiveAppProbeWithZeroSitesTriggersVerificationWithoutApplying() {
        val timedOut = strategy("timeout", success = 0, total = 7)
        val candidate = strategy("candidate", success = 0, total = 7)
        candidate.addAppResult(AppCheckResult("com.zhiliaoapp.musically", "TikTok", AppCheckStatus.WORKING, 2651, true))

        assertEquals(listOf(candidate), AutoTuneUtils.tiktokVerificationCandidates(listOf(timedOut, candidate)))
        assertFalse(AutoTuneUtils.tiktokCanApply(candidate))
        candidate.siteResults.add(SiteResult("one", 1, 1, 200, 100, 1))
        candidate.siteResults.add(SiteResult("two", 1, 1, 200, 100, 1))
        assertTrue(AutoTuneUtils.tiktokCanApply(candidate))
    }

}
