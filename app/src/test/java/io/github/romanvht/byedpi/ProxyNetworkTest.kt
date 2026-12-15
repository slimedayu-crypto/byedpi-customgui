package io.github.romanvht.byedpi

import androidx.preference.SwitchPreference
import io.github.romanvht.byedpi.activities.SettingsActivity
import io.github.romanvht.byedpi.fragments.MainSettingsFragment
import io.github.romanvht.byedpi.services.NativeEngine
import io.github.romanvht.byedpi.utility.effectiveVpnDns
import io.github.romanvht.byedpi.utility.getCmdArgs
import io.github.romanvht.byedpi.utility.getPreferences
import io.github.romanvht.byedpi.utility.testConfiguration
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ProxyNetworkTest {
    private val app = RuntimeEnvironment.getApplication()
    private val prefs = app.getPreferences()
    private val ipv4 = listOf("--no-ipv6", "--conn-ip", "0.0.0.0")

    @Test fun defaultRestrictsOutboundSocketsAndKeepsProtocolsLocal() {
        val saved = prefs.getCmdArgs()
        val config = NativeEngine.configuration(app)
        assertEquals("127.0.0.1", config.host)
        val proxy = config.engineArguments(standaloneProxy = true).toList()
        val vpn = config.engineArguments(standaloneProxy = false).toList()
        assertEquals(ipv4, proxy.drop(1).take(3))
        assertEquals(ipv4, vpn.drop(1).take(3))
        assertEquals(listOf("--ip", "socks://127.0.0.1", "--ip", "http://127.0.0.1"), proxy.drop(4).take(4))
        assertEquals(config.args.drop(1), vpn.drop(4))
        assertEquals(config.args.drop(1), proxy.drop(8))
        assertEquals(saved, prefs.getCmdArgs())
    }

    @Test fun aTestUsesItsOwnNetworkSnapshot() {
        val command = "-s1 -d2"
        for (enabled in listOf(true, false)) {
            prefs.edit().putBoolean("ipv6_enable", !enabled).apply()
            val test = testConfiguration(app, command, "127.0.0.1", 1080, ipv6 = enabled)
            assertEquals(!enabled, "--no-ipv6" in test.engineArguments(false))
            assertEquals(enabled, "--no-ipv6" in NativeEngine.configuration(app).engineArguments(true))
            assertEquals(listOf("-s1", "-d2"), test.args.takeLast(2))
        }
    }

    @Test fun ipv6DnsIsSuspendedWithoutOverwritingTheUserChoice() {
        val server = "2606:4700:4700::1111"
        prefs.edit().putString("dns_ip", server).putBoolean("ipv6_enable", false).apply()
        assertEquals("", prefs.effectiveVpnDns())
        prefs.edit().putBoolean("ipv6_enable", true).apply()
        assertEquals(server, prefs.effectiveVpnDns())
        prefs.edit().putString("dns_ip", "1.1.1.1").putBoolean("ipv6_enable", false).apply()
        assertEquals("1.1.1.1", prefs.effectiveVpnDns())
    }

    @Test fun ipv6SwitchControlsTheProxyFromNativeSettings() {
        prefs.edit().putString("byedpi_mode", "proxy").putBoolean("ipv6_enable", true).apply()
        val controller = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        val settings = controller.get().supportFragmentManager.findFragmentById(R.id.settings) as MainSettingsFragment
        val toggle = requireNotNull(settings.findPreference<SwitchPreference>("ipv6_enable"))
        assertTrue(toggle.isVisible && toggle.isEnabled && toggle.isChecked)
        assertFalse("--no-ipv6" in NativeEngine.configuration(app).engineArguments(true))
        toggle.performClick()
        assertTrue("--no-ipv6" in NativeEngine.configuration(app).engineArguments(true))
        controller.pause().stop().destroy()
    }
}
