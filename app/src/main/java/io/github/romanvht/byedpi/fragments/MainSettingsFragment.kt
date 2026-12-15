package io.github.romanvht.byedpi.fragments

import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.edit
import androidx.preference.*
import io.github.romanvht.byedpi.R
import io.github.romanvht.byedpi.BuildConfig
import io.github.romanvht.byedpi.activities.AppFilterActivity
import io.github.romanvht.byedpi.activities.TestActivity
import io.github.romanvht.byedpi.data.Mode
import io.github.romanvht.byedpi.data.PrivateDnsState
import io.github.romanvht.byedpi.services.HealthMonitor
import io.github.romanvht.byedpi.services.ServiceManager
import io.github.romanvht.byedpi.services.appStatus
import io.github.romanvht.byedpi.data.AppStatus
import io.github.romanvht.byedpi.services.TestService
import io.github.romanvht.byedpi.ui.SettingsHeaderPreference
import io.github.romanvht.byedpi.ui.ThemePickerDialog
import io.github.romanvht.byedpi.utility.*
import androidx.core.net.toUri

class MainSettingsFragment : PreferenceFragmentCompat() {
    companion object {
        private val TAG: String = MainSettingsFragment::class.java.simpleName
        private val alwaysHiddenKeys = setOf("dns_ip", "applist_type", "app_theme", "storage_access", "settings_empty")
        private val hiddenFromSearchKeys = setOf("dns_ip", "applist_type", "app_theme", "private_dns")
    }

    private val preferenceListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key in setOf("byedpi_mode", "byedpi_proxy_ip", "byedpi_proxy_port", "ipv6_enable") &&
                appStatus.first == AppStatus.Running && !TestService.isRunning) {
                val context = requireContext()
                val mode = context.getPreferences().mode()
                if (mode == Mode.VPN && android.net.VpnService.prepare(context) != null) {
                    ServiceManager.stop()
                    Toast.makeText(context, R.string.vpn_permission_denied, Toast.LENGTH_LONG).show()
                } else ServiceManager.restart(context, mode)
            }
            if (key == AutoTuneUtils.KEY_ENABLED) HealthMonitor.refresh(requireContext())
            updatePreferences()
        }

    private var searchQuery = ""
    private val baseVisibility = mutableMapOf<String, Boolean>()

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.main_settings, rootKey)

        setEditTextPreferenceListener("byedpi_proxy_ip") { it == "127.0.0.1" || it == "::1" }
        setEditTestPreferenceListenerPort("byedpi_proxy_port")
        setEditTestPreferenceListenerInt("auto_strategy_interval", 15, 3600)
        setEditTextPreferenceListener("dns_ip") { it.isBlank() || checkNotLocalIp(it) }

        findPreferenceNotNull<SwitchPreference>("ipv6_enable")
            .setOnPreferenceChangeListener { _, _ ->
                if (!TestService.isRunning) return@setOnPreferenceChangeListener true
                Toast.makeText(requireContext(), R.string.test_unavailable, Toast.LENGTH_SHORT).show()
                false
            }

        findPreferenceNotNull<ListPreference>("language")
            .setOnPreferenceChangeListener { _, newValue ->
                SettingsUtils.setLang(newValue as String)
                true
            }

        findPreferenceNotNull<ListPreference>("app_theme")
            .setOnPreferenceChangeListener { _, newValue ->
                SettingsUtils.setTheme(newValue as String)
                // Re-create so the selected style overlay is applied right away
                view?.post { activity?.recreate() }
                true
            }

        findPreferenceNotNull<Preference>("proxy_test")
            .setOnPreferenceClickListener {
                val intent = Intent(context, TestActivity::class.java)
                startActivity(intent)
                true
            }

        findPreferenceNotNull<Preference>("selected_apps")
            .setOnPreferenceClickListener {
                startActivity(Intent(requireContext(), AppFilterActivity::class.java))
                true
            }

        findPreferenceNotNull<Preference>("auto_strategy_reset")
            .setOnPreferenceClickListener {
                showResetAutoStrategyDialog()
                true
            }

        findPreferenceNotNull<Preference>("auto_strategy_run_now")
            .setOnPreferenceClickListener {
                when {
                    TestService.isRunning ->
                        Toast.makeText(requireContext(), R.string.test_unavailable, Toast.LENGTH_SHORT).show()
                    !requireContext().getPreferences().getCmdEnable() ->
                        Toast.makeText(requireContext(), R.string.auto_strategy_run_now_need_cmd, Toast.LENGTH_LONG).show()
                    else -> {
                        TestService.startAuto(requireContext())
                        Toast.makeText(requireContext(), R.string.auto_strategy_run_now_started, Toast.LENGTH_SHORT).show()
                    }
                }
                true
            }

        findPreferenceNotNull<Preference>("battery_optimization")
            .setOnPreferenceClickListener {
                PermissionUtils.requestBatteryOptimization(requireContext())
                true
            }

        findPreferenceNotNull<Preference>("storage_access").isVisible = false

        findPreferenceNotNull<Preference>("donate")
            .setOnPreferenceClickListener {
                showDonateDialog()
                true
            }

        findPreferenceNotNull<Preference>("dns_ip_picker")
            .setOnPreferenceClickListener {
                if (PrivateDnsUtils.getState(requireContext()) is PrivateDnsState.Configured) {
                    updatePreferences()
                    PrivateDnsUtils.openSettings(requireContext())
                } else {
                    showDnsDialog()
                }
                true
            }

        findPreferenceNotNull<Preference>("private_dns")
            .setOnPreferenceClickListener {
                PrivateDnsUtils.openSettings(requireContext())
                true
            }

        findPreference<Preference>("license")?.setOnPreferenceClickListener {
            AlertDialog.Builder(requireContext())
                .setTitle(R.string.license_title)
                .setMessage(R.string.license_message)
                .setPositiveButton(R.string.license_open) { _, _ ->
                    startActivity(
                        Intent(
                            Intent.ACTION_VIEW,
                            "https://www.gnu.org/licenses/gpl-3.0.html".toUri()
                        )
                    )
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            true
        }

        findPreferenceNotNull<Preference>("version").summary = BuildConfig.VERSION_NAME
        findPreferenceNotNull<Preference>("byedpi_version").summary = "0.17.3 (ba53229)"

        findPreferenceNotNull<SettingsHeaderPreference>("settings_header").apply {
            themeName = themeDisplayName()
            animationsOn = requireContext().getPreferences()
                .getBoolean(ThemeFx.KEY_ANIMATIONS, true)
            onThemeClick = { showThemePicker() }
            onQueryChanged = { query ->
                searchQuery = query
                if (query.isBlank()) updatePreferences() else applySearchFilter()
            }
        }

        updatePreferences()
    }

    override fun onResume() {
        super.onResume()
        sharedPreferences?.registerOnSharedPreferenceChangeListener(preferenceListener)
        updatePreferences()
    }

    override fun onPause() {
        super.onPause()
        sharedPreferences?.unregisterOnSharedPreferenceChangeListener(preferenceListener)
    }

    private fun updatePreferences() {
        resetSearchVisibility()

        findPreference<SettingsHeaderPreference>("settings_header")?.apply {
            themeName = themeDisplayName()
            animationsOn = requireContext().getPreferences()
                .getBoolean(ThemeFx.KEY_ANIMATIONS, true)
        }

        val cmdEnable = findPreferenceNotNull<SwitchPreference>("byedpi_enable_cmd_settings").isChecked
        val mode = findPreferenceNotNull<ListPreference>("byedpi_mode").value.let { Mode.fromString(it) }
        val dns = findPreferenceNotNull<Preference>("dns_ip_picker")
        val dnsEdit = findPreferenceNotNull<EditTextPreference>("dns_ip")
        val privateDns = findPreferenceNotNull<Preference>("private_dns")
        val privateDnsState = PrivateDnsUtils.getState(requireContext())
        val ipv6 = findPreferenceNotNull<SwitchPreference>("ipv6_enable")
        val proxy = findPreferenceNotNull<PreferenceCategory>("byedpi_proxy_category")

        val applistType = findPreferenceNotNull<ListPreference>("applist_type")
        val selectedApps = findPreferenceNotNull<Preference>("selected_apps")
        val batteryOptimization = findPreferenceNotNull<Preference>("battery_optimization")

        val uiSettings = findPreferenceNotNull<Preference>("byedpi_ui_settings")
        val cmdSettings = findPreferenceNotNull<Preference>("byedpi_cmd_settings")
        val proxyTest = findPreferenceNotNull<Preference>("proxy_test")
        val autoStrategyReset = findPreferenceNotNull<Preference>("auto_strategy_reset")

        autoStrategyReset.summary =
            getString(R.string.auto_strategy_reset_summary, AutoTuneUtils.profileCount(requireContext()))

        if (cmdEnable) {
            val (cmdIp, cmdPort) = sharedPreferences?.checkIpAndPortInCmd() ?: Pair(null, null)
            proxy.isVisible = cmdIp == null && cmdPort == null
        } else {
            proxy.isVisible = true
        }

        uiSettings.isEnabled = !cmdEnable
        cmdSettings.isEnabled = cmdEnable
        proxyTest.isEnabled = cmdEnable

        ipv6.isVisible = true
        ipv6.summary = getString(if (ipv6.isChecked) R.string.ipv6_enabled_info else R.string.ipv6_disabled_info)
        dns.summary = dnsSummary()
        dnsEdit.isVisible = false
        privateDns.summary = (privateDnsState as? PrivateDnsState.Configured)?.hostname
        privateDns.isVisible = mode == Mode.VPN && privateDnsState is PrivateDnsState.Configured

        when (mode) {
            Mode.VPN -> {
                dns.isVisible = privateDnsState !is PrivateDnsState.Configured

                val type = applistType.value
                val selectedCount = sharedPreferences?.getSelectedApps()?.size ?: 0

                // The mode is selected on the app filter screen, keep this technical
                // preference hidden to avoid duplicating the control.
                applistType.isVisible = false
                selectedApps.isVisible = true
                selectedApps.summary = when {
                    type == "whitelist" ->
                        getString(R.string.app_filter_summary_whitelist, selectedCount)
                    type == "blacklist" && selectedCount > 0 ->
                        getString(R.string.app_filter_summary_blacklist, selectedCount)
                    else -> getString(R.string.app_filter_summary_all)
                }
            }

            Mode.Proxy -> {
                dns.isVisible = false
                applistType.isVisible = false
                selectedApps.isVisible = false
            }
        }

        if (PermissionUtils.isBatteryOptimizationDisabled(requireContext())) {
            batteryOptimization.summary = getString(R.string.battery_optimization_disabled_summary)
        } else {
            batteryOptimization.summary = getString(R.string.battery_optimization_summary)
        }

        snapshotVisibility()
        applySearchFilter()
    }

    /** Restores every row before functional visibility rules run again, so clearing the search does not leave gaps. */
    private fun childPreferences(group: PreferenceGroup): List<Preference> =
        (0 until group.preferenceCount).map { group.getPreference(it) }

    private fun resetSearchVisibility() {
        childPreferences(preferenceScreen).forEach { preference ->
            if (preference is PreferenceCategory) {
                preference.isVisible = true
                childPreferences(preference).forEach { child ->
                    val key = child.key ?: return@forEach
                    if (key !in alwaysHiddenKeys) child.isVisible = true
                }
            } else {
                val key = preference.key ?: return@forEach
                if (key !in alwaysHiddenKeys && key != "settings_header" && key != "settings_empty") {
                    preference.isVisible = true
                }
            }
        }
    }

    private fun snapshotVisibility() {
        baseVisibility.clear()
        childPreferences(preferenceScreen).forEach { preference ->
            preference.key?.let { baseVisibility[it] = preference.isVisible }
            if (preference is PreferenceCategory) {
                childPreferences(preference).forEach { child ->
                    child.key?.let { baseVisibility[it] = child.isVisible }
                }
            }
        }
    }

    private fun applySearchFilter() {
        val empty = findPreference<Preference>("settings_empty")
        if (searchQuery.isBlank()) {
            empty?.isVisible = false
            return
        }

        val query = searchQuery.trim().lowercase()
        var anyVisible = false

        for (preference in childPreferences(preferenceScreen)) {
            if (preference !is PreferenceCategory) continue
            var categoryVisible = false
            for (child in childPreferences(preference)) {
                val key = child.key ?: continue
                val base = baseVisibility[key] ?: child.isVisible
                val matched = base && matchesQuery(child, query)
                child.isVisible = matched
                if (matched) categoryVisible = true
            }
            preference.isVisible = categoryVisible
            if (categoryVisible) anyVisible = true
        }

        empty?.isVisible = !anyVisible
    }

    private fun matchesQuery(preference: Preference, query: String): Boolean {
        if (preference.key in hiddenFromSearchKeys) return false
        val title = preference.title?.toString()?.lowercase().orEmpty()
        val summary = preference.summary?.toString()?.lowercase().orEmpty()
        return title.contains(query) || summary.contains(query)
    }

    private fun themeDisplayName(): String {
        val current = ThemePickerDialog.currentTheme(requireContext())
        val names = resources.getStringArray(R.array.themes_short)
        val values = resources.getStringArray(R.array.themes_entries)
        val index = values.indexOf(current)
        return if (index >= 0) names[index] else getString(R.string.theme_tab_system)
    }

    private fun showThemePicker() {
        ThemePickerDialog(this, ThemePickerDialog.currentTheme(requireContext())) {
            SettingsUtils.setTheme(it)
            view?.post { activity?.recreate() }
        }.show()
    }

    private val dnsPresets: List<Pair<String, String>>
        get() = listOf(
            "" to getString(R.string.dns_system),
            "8.8.8.8" to getString(R.string.dns_google),
            "1.1.1.1" to getString(R.string.dns_cloudflare),
            "9.9.9.9" to getString(R.string.dns_quad9),
            "77.88.8.8" to getString(R.string.dns_yandex),
        )

    private fun dnsSummary(): String {
        val ip = sharedPreferences?.effectiveVpnDns() ?: "1.1.1.1"
        val preset = dnsPresets.firstOrNull { it.first == ip } ?: return ip
        return if (preset.first.isBlank()) preset.second else "${preset.second} ($ip)"
    }

    private fun showDnsDialog() {
        val context = requireContext()
        val presets = dnsPresets

        val items = (presets.map { it.second } + getString(R.string.dns_custom)).toTypedArray()
        val dnsPref = findPreferenceNotNull<EditTextPreference>("dns_ip")

        AlertDialog.Builder(context)
            .setTitle(getString(R.string.dbs_ip_setting))
            .setItems(items) { _, which ->
                if (which < presets.size) {
                    sharedPreferences?.edit { putString("dns_ip", presets[which].first) }
                } else {
                    onDisplayPreferenceDialog(dnsPref)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showResetAutoStrategyDialog() {
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.auto_strategy_reset_title)
            .setMessage(R.string.auto_strategy_reset_confirm)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                AutoTuneUtils.clearProfiles(requireContext())
                updatePreferences()
                Toast.makeText(requireContext(), R.string.auto_strategy_reset_done, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showDonateDialog() {
        val context = requireContext()

        val items = arrayOf(
            getString(R.string.donate_message),
            getString(R.string.donate_cloudtips),
            getString(R.string.donate_boosty),
            getString(R.string.donate_telegram_bot),
            getString(R.string.donate_thanks),
        )

        AlertDialog.Builder(context)
            .setTitle(getString(R.string.donate))
            .setItems(items) { _, which ->
                when (which) {
                    1 -> openUrl("https://pay.cloudtips.ru/p/92c754db")
                    2 -> openUrl("https://boosty.to/romanvht/donate")
                    3 -> openUrl("https://t.me/romanvht_donate_bot")
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun openUrl(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, url.toUri())
        startActivity(intent)
    }
}
