package io.github.romanvht.byedpi

import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import io.github.romanvht.byedpi.activities.MainActivity
import io.github.romanvht.byedpi.activities.TestActivity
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
    @Suppress("UNCHECKED_CAST")
    fun restoreServiceState() {
        val field = TestService::class.java.getDeclaredField("mutableState")
        field.isAccessible = true
        (field.get(null) as kotlinx.coroutines.flow.MutableStateFlow<io.github.romanvht.byedpi.data.TestState>).value =
            io.github.romanvht.byedpi.data.TestState()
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
