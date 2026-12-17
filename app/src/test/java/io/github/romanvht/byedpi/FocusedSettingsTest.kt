package io.github.romanvht.byedpi

import io.github.romanvht.byedpi.data.TestSettings
import io.github.romanvht.byedpi.services.TestService
import io.github.romanvht.byedpi.utility.AutoTuneUtils
import io.github.romanvht.byedpi.utility.CheckTargets
import io.github.romanvht.byedpi.utility.RecheckPlan
import io.github.romanvht.byedpi.utility.getPreferences
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class FocusedSettingsTest {
    @Test fun verifyTargetPriorityAndRequestCountUsingRealPreferences() {
        val controller = Robolectric.buildService(TestService::class.java).create()
        val service = controller.get()
        try {
            val load = TestService::class.java.getDeclaredMethod("loadSettings",
                Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, RecheckPlan::class.java)
            load.isAccessible = true
            fun settings(auto: Boolean = false) = load.invoke(service, auto, false, null) as TestSettings
            val targets = CheckTargets.parse("", listOf("com.zhiliaoapp.musically"))
            targets.save(service)
            val priority = service.assets.open("proxytest_tiktok.list").bufferedReader().use { it.readLines() }
            assertEquals(3, priority.distinct().size)
            val full = settings()
            assertEquals(priority, full.commands.take(3))
            assertEquals(full.commands.distinct(), full.commands)
            assertEquals(1, full.requestsCount)
            assertFalse(full.retrySingleFailure)
            assertTrue(settings(auto = true).retrySingleFailure)
            targets.copy(quick = true).save(service)
            val quick = settings()
            assertTrue(quick.commands.containsAll(priority))
            assertTrue(quick.commands.size <= 6)
            assertEquals(listOf("https://www.tiktok.com/"), quick.sites)
            CheckTargets.parse("example.org", emptyList()).save(service)
            assertEquals(AutoTuneUtils.lightCommands(service), settings().commands.take(4))
            targets.save(service)
            service.getPreferences().edit().putBoolean("byedpi_proxytest_usercommands", true)
                .putString("byedpi_proxytest_commands", "a\nb").putString("byedpi_proxytest_requests", "3").apply()
            val custom = settings()
            assertEquals(listOf("a", "b"), custom.commands)
            assertEquals(3, custom.requestsCount)
        } finally {
            controller.destroy()
        }
    }
}
