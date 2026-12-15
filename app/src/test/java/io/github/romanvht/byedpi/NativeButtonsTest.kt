package io.github.romanvht.byedpi

import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import android.widget.TextView
import io.github.romanvht.byedpi.data.SiteResult
import io.github.romanvht.byedpi.data.StrategyResult
import io.github.romanvht.byedpi.data.TestState
import io.github.romanvht.byedpi.utility.CheckTargets
import androidx.preference.SwitchPreference
import io.github.romanvht.byedpi.fragments.MainSettingsFragment
import io.github.romanvht.byedpi.activities.MainActivity
import io.github.romanvht.byedpi.activities.TestActivity
import io.github.romanvht.byedpi.activities.SettingsActivity
import io.github.romanvht.byedpi.utility.AppStyles
import io.github.romanvht.byedpi.utility.SettingsUtils
import io.github.romanvht.byedpi.services.TestService
import io.github.romanvht.byedpi.utility.getCmdArgs
import io.github.romanvht.byedpi.utility.getCmdEnable
import io.github.romanvht.byedpi.utility.getPreferences
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class NativeButtonsTest {
    private val prefs = RuntimeEnvironment.getApplication().getPreferences()

    // Robolectric records the foreground-service intent but never runs the service's
    // finally block. Restore the process-wide state between simulated activities.
    @org.junit.After
    fun restoreServiceState() = setTestState(TestState())

    @Suppress("UNCHECKED_CAST")
    private fun setTestState(state: TestState) {
        val field = TestService::class.java.getDeclaredField("mutableState")
        field.isAccessible = true
        (field.get(null) as kotlinx.coroutines.flow.MutableStateFlow<TestState>).value = state
    }

    @Test fun doubleTapNavigatesOnlyOnceAndBackKeepsHomeSelected() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        io.github.romanvht.byedpi.utility.SettingsUtils.setTheme("orbit")
        prefs.edit().putString("app_theme", "orbit").putBoolean("battery_optimization_requested", true).apply()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val home = activity.findViewById<ViewGroup>(android.R.id.content)
            .findViewsWithLabel(activity.getString(R.string.nav_home)).single()
        val bar = activity.findViewById<ViewGroup>(android.R.id.content)
        bar.findViewsWithLabel(activity.getString(R.string.nav_strategies)).single().performClick()
        bar.findViewsWithLabel(activity.getString(R.string.nav_apps)).single().performClick()
        assertEquals(TestActivity::class.java.name, shadowOf(activity).nextStartedActivity.component?.className)
        assertNull(shadowOf(activity).nextStartedActivity)
        controller.pause().resume()
        assertTrue(home.isSelected)
        controller.pause().stop().destroy()
    }

    private fun ViewGroup.findViewsWithLabel(label: String) = ArrayList<View>().also {
        findViewsWithText(it, label, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
    }

    private fun android.app.Activity.tab(label: Int): View =
        findViewById<ViewGroup>(android.R.id.content).findViewsWithLabel(getString(label)).single()

    @Test fun settingsToHomeAppliesNewDarkStyleAndSelectsHome() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        SettingsUtils.setTheme("orbit")
        prefs.edit().putString("app_theme", "orbit").putBoolean("battery_optimization_requested", true).apply()
        val home = Robolectric.buildActivity(MainActivity::class.java).setup()
        val original = home.get()
        assertEquals("Орбита пуста", original.findViewById<android.widget.TextView>(R.id.status_text).text.toString())
        original.tab(R.string.nav_settings).performClick()
        val settingsIntent = shadowOf(original).nextStartedActivity
        assertEquals(SettingsActivity::class.java.name, settingsIntent.component?.className)
        home.pause().stop()

        val settings = Robolectric.buildActivity(SettingsActivity::class.java, settingsIntent).setup()
        val looper = shadowOf(android.os.Looper.getMainLooper())
        looper.idle()
        settings.get().findViewById<View>(R.id.theme_card).performClick()
        val picker = ShadowDialog.getLatestDialog()
        val styles = original.resources.getStringArray(R.array.themes_entries).filter { AppStyles.overlay(it) != null }
        picker.findViewById<ViewGroup>(R.id.styles_grid).getChildAt(styles.indexOf("flow")).performClick()
        picker.findViewById<View>(R.id.apply_theme).performClick()
        looper.idle()
        assertEquals("flow", prefs.getString("app_theme", null))
        val activeSettings = settings.get()
        assertTrue(activeSettings.tab(R.string.nav_settings).isSelected)
        activeSettings.tab(R.string.nav_home).performClick()
        val homeIntent = shadowOf(activeSettings).nextStartedActivity
        assertEquals(MainActivity::class.java.name, homeIntent.component?.className)
        settings.pause().stop().destroy()

        home.restart().start().newIntent(homeIntent).resume().visible()
        looper.idle()
        val returned = home.get()
        assertEquals("Поток остановлен", returned.findViewById<android.widget.TextView>(R.id.status_text).text.toString())
        assertTrue(returned.tab(R.string.nav_home).isSelected)
        assertFalse(returned.tab(R.string.nav_settings).isSelected)
        home.pause().stop().destroy()
    }

    @Test fun systemBackRefreshesLightStyleOnceAndKeepsHomeSelected() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        SettingsUtils.setTheme("metro")
        prefs.edit().putString("app_theme", "metro").putBoolean("battery_optimization_requested", true).apply()
        val home = Robolectric.buildActivity(MainActivity::class.java).setup()
        home.get().tab(R.string.nav_settings).performClick()
        home.pause().stop()
        prefs.edit().putString("app_theme", "stamp").apply()
        home.restart().start().resume().visible()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val refreshed = home.get()
        assertEquals("Пропуск не оформлен", refreshed.findViewById<android.widget.TextView>(R.id.status_text).text.toString())
        assertTrue(refreshed.tab(R.string.nav_home).isSelected)
        home.pause().stop().restart().start().resume().visible()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertSame(refreshed, home.get())
        home.pause().stop().destroy()
    }

    @Test fun networkFamilyCannotChangeDuringAComparison() {
        val controller = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        val settings = controller.get().supportFragmentManager.findFragmentById(R.id.settings) as MainSettingsFragment
        val toggle = requireNotNull(settings.findPreference<SwitchPreference>("ipv6_enable"))
        val before = toggle.isChecked
        TestService.start(controller.get())
        assertTrue(TestService.isRunning)
        toggle.performClick()
        assertEquals(before, toggle.isChecked)
        assertEquals(before, prefs.getBoolean("ipv6_enable", false))
        controller.pause().stop().destroy()
    }

    @Test fun recheckOnlyUsesSuccessfulSavedResultsOnTheSameTargets() {
        val app = RuntimeEnvironment.getApplication()
        val targets = CheckTargets.parse("example.org", emptyList())
        targets.save(app)
        val raw = SiteResult(targets.urls.single(), 1, 1, 200, 732, 1,
            attempts = listOf("TIMEOUT_RESPONSE", "HTTP 200"))
        val row = StrategyResult("-s1", 1, 1, 1, true, mutableListOf(raw))
        setTestState(TestState(isLoaded = true, strategies = listOf(row)))
        val controller = Robolectric.buildActivity(TestActivity::class.java).setup()
        val activity = controller.get()
        val summary = activity.findViewById<TextView>(R.id.summaryTextView).text.toString()
        assertTrue(summary, summary.contains("1/2") && summary.contains("50%"))
        val button = activity.findViewById<View>(R.id.recheckBest)
        assertEquals(View.VISIBLE, button.visibility)
        val command = prefs.getCmdArgs()
        button.performClick()
        assertTrue(TestService.isRunning)
        val intent = shadowOf(app).nextStartedService
        assertEquals(TestService::class.java.name, intent.component?.className)
        assertTrue(intent.getBooleanExtra("recheck_selected", false))
        assertEquals(command, prefs.getCmdArgs())
        assertEquals(0, TestService.recheckCount(app))
        controller.pause().stop().destroy()
    }

    @Test fun stopIsAvailableImmediatelyAfterStart() {
        val controller = Robolectric.buildActivity(TestActivity::class.java).setup()
        val button = controller.get().findViewById<View>(R.id.startStopButton)
        button.performClick()
        assertTrue(TestService.isRunning)
        assertTrue(button.isClickable && button.isEnabled)
        button.performClick()
        assertTrue(TestService.state.value.isStopping)
        controller.pause().stop().destroy()
    }

    @Test fun cancellingVpnConsentReenablesBothPowerControls() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        prefs.edit().putBoolean("battery_optimization_requested", true).apply()
        val consent = android.content.Intent("consent")
        org.robolectric.shadows.ShadowVpnService.setPrepareResult(consent)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val power = activity.findViewById<View>(R.id.status_button_card)
        val scene = activity.findViewById<View>(R.id.scene)
        power.performClick()
        assertFalse(power.isEnabled || scene.isEnabled)
        scene.performClick()
        assertEquals("consent", shadowOf(activity).nextStartedActivity.action)
        assertNull(shadowOf(activity).nextStartedActivity)
        shadowOf(activity).receiveResult(consent, android.app.Activity.RESULT_CANCELED, null)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(power.isEnabled && scene.isEnabled)
        controller.pause().stop().destroy()
    }

    @Test fun applyingPinnedCommandEnablesIt() {
        prefs.edit().putBoolean("battery_optimization_requested", true)
            .putBoolean("byedpi_enable_cmd_settings", false)
            .putString("byedpi_command_history", """[{"text":"-s1","pinned":true}]""").apply()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        controller.get().findViewById<View>(R.id.strategy_button).performClick()
        val list = ShadowDialog.getLatestDialog().window!!.decorView.findList()!!
        list.performItemClick(list.adapter.getView(0, null, list), 0, 0)
        assertTrue(prefs.getCmdEnable())
        assertEquals("-s1", prefs.getCmdArgs())
        controller.pause().stop().destroy()
    }

    private fun View.findList(): ListView? = when (this) {
        is ListView -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).findList() }
        else -> null
    }
}
