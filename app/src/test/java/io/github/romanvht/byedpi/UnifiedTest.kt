package io.github.romanvht.byedpi

import io.github.romanvht.byedpi.data.AppSettings
import io.github.romanvht.byedpi.data.SiteResult
import io.github.romanvht.byedpi.data.StrategyResult
import io.github.romanvht.byedpi.utility.AutoTuneUtils
import io.github.romanvht.byedpi.utility.CheckTargets
import io.github.romanvht.byedpi.utility.SettingsUtils
import org.junit.Assert.*
import org.junit.Test

class UnifiedTest {
    @Test fun targetsAreDistinctAndDoNotFallBackToUnrelatedHosts() {
        val pkg = "com.zhiliaoapp.musically"
        val app = CheckTargets.parse("", listOf(pkg))
        assertEquals(listOf("https://www.tiktok.com/"), app.urls)
        val mixed = CheckTargets.parse("EXAMPLE.org, https://example.org/\nwww.tiktok.com", listOf(pkg, pkg))
        assertEquals(listOf("https://example.org/", "https://www.tiktok.com/"), mixed.urls)
        assertEquals(mixed, CheckTargets.parse(mixed.sites.joinToString("\n"), mixed.packages))
        assertTrue(CheckTargets.parse("", emptyList()).urls.isEmpty())
        assertEquals("https://xn--e1afmkfd.xn--p1ai/", CheckTargets.parse("пример.рф", emptyList()).urls.single())
    }

    @Test fun malformedTargetsAreRejected() {
        for (host in listOf("127.0.0.1", "abc", "https://a.org/private", "a.org:22", "name@a.org")) {
            assertThrows(IllegalArgumentException::class.java) { CheckTargets.parse(host, emptyList()) }
        }
        assertThrows(IllegalArgumentException::class.java) { CheckTargets.parse("", listOf("missing")) }
    }

    @Test fun aSingleLuckyResponseDoesNotConfirmAProfile() {
        val result = StrategyResult("demo", 1, 1, isCompleted = true)
        result.siteResults.add(SiteResult("example.org", 1, 2, 200, 12, 1))
        assertFalse(AutoTuneUtils.confirmed(100, result))
        result.siteResults[0] = result.siteResults[0].copy(successCount = 2, successfulResponses = 2)
        assertTrue(AutoTuneUtils.confirmed(100, result))
        result.engineError = "PROXY_STOPPED"
        assertFalse(AutoTuneUtils.confirmed(100, result))
    }

    @Test fun migrationChecksSchemaAndRejectsWrongPreferenceTypes() {
        val old = AppSettings("io.github.romanvht.byedpi.preview.tiktok2", "1.8.2", null, null, null,
            mapOf("byedpi_mode" to "proxy", "is_test_running" to true), 0)
        assertEquals(mapOf("byedpi_mode" to "proxy"), SettingsUtils.validate(old).settings)
        for (bad in listOf(old.copy(schema = 2), old.copy(schema = 1), old.copy(app = "other"),
            old.copy(settings = mapOf("dns_ip" to false)), old.copy(settings = mapOf("byedpi_proxy_port" to "70000")),
            old.copy(settings = mapOf("byedpi_proxy_ip" to "0.0.0.0")))) {
            assertThrows(IllegalArgumentException::class.java) { SettingsUtils.validate(bad) }
        }
    }
}
