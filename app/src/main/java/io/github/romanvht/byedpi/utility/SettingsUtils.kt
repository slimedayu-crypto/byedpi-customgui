package io.github.romanvht.byedpi.utility

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.edit
import androidx.core.os.LocaleListCompat
import com.google.gson.Gson
import io.github.romanvht.byedpi.BuildConfig
import io.github.romanvht.byedpi.R
import io.github.romanvht.byedpi.data.AppSettings
import java.io.File

object SettingsUtils {
    private const val TAG = "SettingsUtils"
    private const val LIMIT = 2 * 1024 * 1024
    private val flags = setOf(
        "auto_connect", "autostart", "auto_strategy_enable", "ipv6_enable", "prefer_native_interface",
        CheckTargets.QUICK, ThemeFx.KEY_ANIMATIONS, "byedpi_enable_cmd_settings", "byedpi_proxytest_usercommands",
        "byedpi_desync_http", "byedpi_desync_https", "byedpi_desync_udp", "byedpi_no_domain",
        "byedpi_domain_mixed_case", "byedpi_host_mixed_case", "byedpi_host_remove_spaces",
        "byedpi_drop_sack", "byedpi_split_at_host", "byedpi_tcp_fast_open", "byedpi_tlsrec_at_sni",
        "byedpi_tlsrec_enabled"
    )
    private val strings = setOf(
        "app_theme", "language", "applist_type", "byedpi_mode", "dns_ip", "byedpi_cmd_args",
        "auto_strategy_interval", "byedpi_proxy_ip", "byedpi_proxy_port", "byedpi_max_connections",
        "byedpi_buffer_size", "byedpi_default_ttl", "byedpi_desync_method", "byedpi_split_position",
        "byedpi_fake_ttl", "byedpi_fake_sni", "byedpi_fake_offset", "byedpi_hosts_mode",
        "byedpi_hosts_blacklist", "byedpi_hosts_whitelist", "byedpi_oob_data", "byedpi_tlsrec_position",
        "byedpi_udp_fake_count", "byedpi_proxytest_sni", "byedpi_proxytest_commands",
        "byedpi_proxytest_delay", "byedpi_proxytest_requests", "byedpi_proxytest_limit",
        "byedpi_proxytest_timeout", CheckTargets.SITES, CheckTargets.PACKAGES
    )
    private val portable = flags + strings

    private fun java.io.InputStream.readLimited(): String {
        val bytes = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = read(buffer)
            if (count < 0) break
            require(bytes.size() + count <= LIMIT)
            bytes.write(buffer, 0, count)
        }
        return bytes.toString("UTF-8")
    }

    internal fun validate(settings: AppSettings): AppSettings {
        require(settings.schema in 0..1)
        require(settings.app in setOf(BuildConfig.APPLICATION_ID, "io.github.romanvht.byedpi",
            "io.github.romanvht.byedpi.preview.tiktok2"))
        settings.apps?.forEach { require(it.length in 1..255 && it.matches(Regex("[a-zA-Z0-9_.]+"))) }
        settings.history?.forEach { require(it.text.isNotBlank() && it.text.length <= 16384) }
        settings.domainLists?.forEach {
            require(it.id.isNotBlank() && it.name.isNotBlank())
            it.domains.forEach { domain -> require(domain.isNotBlank() && domain.length <= 2048) }
        }
        val values = settings.settings ?: return settings
        for ((key, value) in values) {
            if (key !in portable) {
                require(settings.schema == 0) // Ignore obsolete, device-local keys in legacy files.
                continue
            }
            if (key in flags) {
                require(value is Boolean)
                continue
            }
            require(value is String)
            when (key) {
                "byedpi_mode" -> require(value in setOf("proxy", "vpn"))
                "applist_type", "byedpi_hosts_mode" -> require(value in setOf("disable", "blacklist", "whitelist"))
                "byedpi_desync_method" -> io.github.romanvht.byedpi.data.UISettings.DesyncMethod.fromName(value)
                "byedpi_proxy_ip" -> require(value == "127.0.0.1" || value == "::1")
                "byedpi_proxy_port" -> require(value.toInt() in 1..65535)
                "byedpi_proxytest_requests" -> require(value.toInt() in 1..20)
                "byedpi_proxytest_limit" -> require(value.toInt() in 1..50)
                "byedpi_proxytest_timeout" -> require(value.toInt() in 1..15)
                "byedpi_proxytest_delay" -> require(value.toInt() in 0..10)
                "auto_strategy_interval" -> require(value.toInt() in 15..3600)
                "app_theme" -> require(themeByName(value) != null)
                "language" -> require(value == "system" || localeByName(value) != null)
                "dns_ip" -> require(value.isBlank() || checkNotLocalIp(value))
            }
        }
        CheckTargets.parse(values[CheckTargets.SITES] as? String ?: "",
            (values[CheckTargets.PACKAGES] as? String).orEmpty().lines())
        return settings.copy(settings = values.filterKeys { it in portable })
    }

    enum class Section {
        SETTINGS,
        HISTORY,
        APPS,
        DOMAIN_LISTS
    }

    fun getCurrentLanguage(context: Context): String {
        val lang = context.getPreferences().getStringNotNull("language", "system")
        if (lang != "system") return lang

        val locales = AppCompatDelegate.getApplicationLocales()
        return locales[0]?.language ?: java.util.Locale.getDefault().language
    }

    fun setLang(lang: String) {
        val appLocale = localeByName(lang) ?: LocaleListCompat.getEmptyLocaleList()

        if (AppCompatDelegate.getApplicationLocales().toLanguageTags() != appLocale.toLanguageTags()) {
            AppCompatDelegate.setApplicationLocales(appLocale)
        }
    }

    private fun localeByName(lang: String): LocaleListCompat? = when (lang) {
        "system" -> LocaleListCompat.getEmptyLocaleList()
        "ru" -> LocaleListCompat.forLanguageTags("ru")
        "en" -> LocaleListCompat.forLanguageTags("en")
        "tr" -> LocaleListCompat.forLanguageTags("tr")
        "kk" -> LocaleListCompat.forLanguageTags("kk")
        "vi" -> LocaleListCompat.forLanguageTags("vi")
        else -> {
            Log.w(TAG, "Invalid value for language: $lang")
            null
        }
    }

    fun setTheme(name: String) {
        val appTheme = themeByName(name) ?: AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM

        if (AppCompatDelegate.getDefaultNightMode() != appTheme) {
            AppCompatDelegate.setDefaultNightMode(appTheme)
        }
    }

    private fun themeByName(name: String): Int? = AppStyles.nightMode(name) ?: when (name) {
        "system" -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        "light" -> AppCompatDelegate.MODE_NIGHT_NO
        "dark" -> AppCompatDelegate.MODE_NIGHT_YES
        else -> {
            Log.w(TAG, "Invalid value for app_theme: $name")
            null
        }
    }

    fun exportSettings(context: Context, uri: Uri, sections: Set<Section>) {
        try {
            context.contentResolver.openOutputStream(uri)?.use { outputStream ->
                outputStream.write(settingsJson(context, sections).toByteArray())
            }
        } catch (e: Exception) {
            exportFailed(context, e)
        }
    }

    fun exportSettings(context: Context, file: File, sections: Set<Section>) {
        try {
            file.writeText(settingsJson(context, sections))
        } catch (e: Exception) {
            exportFailed(context, e)
        }
    }

    fun readSettings(context: Context, uri: Uri): AppSettings? {
        return try {
            val json = context.contentResolver.openInputStream(uri)?.use { inputStream ->
                inputStream.readLimited()
            } ?: return null

            parseSettings(context, json)
        } catch (e: Exception) {
            importFailed(context, e)
            null
        }
    }

    fun readSettings(context: Context, file: File): AppSettings? {
        return try {
            parseSettings(context, file.inputStream().use { it.readLimited() })
        } catch (e: Exception) {
            importFailed(context, e)
            null
        }
    }

    private fun settingsJson(context: Context, sections: Set<Section>): String {
        val prefs = context.getPreferences()
        val export = AppSettings(
            app = BuildConfig.APPLICATION_ID,
            version = BuildConfig.VERSION_NAME,
            history = if (Section.HISTORY in sections) {
                HistoryUtils(context).getHistory()
            } else {
                null
            },
            apps = if (Section.APPS in sections) prefs.getSelectedApps() else null,
            domainLists = if (Section.DOMAIN_LISTS in sections) {
                DomainListUtils.getAllLists(context)
            } else {
                null
            },
            settings = if (Section.SETTINGS in sections) {
                prefs.all.filterKeys { it in portable }
            } else {
                null
            }
        )
        return Gson().toJson(export)
    }

    private fun parseSettings(context: Context, json: String): AppSettings? {
        val settings = Gson().fromJson(json, AppSettings::class.java)
        if (settings != null) return validate(settings)

        Toast.makeText(context, R.string.import_failed, Toast.LENGTH_LONG).show()
        return null
    }

    private fun exportFailed(context: Context, exception: Exception) {
        Log.e(TAG, "Failed to export settings", exception)
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(context, R.string.export_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun importFailed(context: Context, exception: Exception) {
        Log.e(TAG, "Failed to read settings", exception)
        Toast.makeText(context, R.string.import_failed, Toast.LENGTH_SHORT).show()
    }

    fun getAvailableSections(settings: AppSettings): Set<Section> = buildSet {
        if (settings.settings != null) add(Section.SETTINGS)
        if (settings.history != null) add(Section.HISTORY)
        if (settings.apps != null) add(Section.APPS)
        if (settings.domainLists != null) add(Section.DOMAIN_LISTS)
    }

    fun importSettings(
        context: Context,
        import: AppSettings,
        sections: Set<Section>,
        onRestart: () -> Unit
    ) {
        try {
            val prefs = context.getPreferences()

            val checked = validate(import)
            val editor = prefs.edit()
            val before = prefs.all
            val oldLists = DomainListUtils.getAllLists(context)
            val replaceLists = Section.DOMAIN_LISTS in sections && checked.domainLists != null
            if (Section.SETTINGS in sections && checked.settings != null) {
                portable.forEach { editor.remove(it) }
                checked.settings.forEach { (key, value) ->
                    when (value) {
                        is Boolean -> editor.putBoolean(key, value)
                        is String -> editor.putString(key, value)
                    }
                }
            }
            if (Section.APPS in sections && checked.apps != null) {
                editor.putStringSet("selected_apps", checked.apps.toSet() - context.packageName)
            }
            if (Section.HISTORY in sections && checked.history != null) {
                editor.putString("byedpi_command_history", Gson().toJson(checked.history))
            }
            try {
                if (replaceLists) DomainListUtils.saveLists(context, checked.domainLists!!)
                check(editor.commit())
            } catch (error: Exception) {
                if (replaceLists) DomainListUtils.saveLists(context, oldLists)
                prefs.edit(commit = true) {
                    (portable + "selected_apps" + "byedpi_command_history").forEach { key ->
                        when (val old = before[key]) {
                            is Boolean -> putBoolean(key, old)
                            is String -> putString(key, old)
                            is Set<*> -> putStringSet(key, old.filterIsInstance<String>().toSet())
                            else -> remove(key)
                        }
                    }
                }
                throw error
            }

            if (Section.SETTINGS in sections) {
                val newLang = prefs.getString("language", "system") ?: "system"
                val newTheme = prefs.getString("app_theme", "system") ?: "system"
                setLang(newLang)
                setTheme(newTheme)
            }

            Handler(Looper.getMainLooper()).post {
                onRestart()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to import settings", e)
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(context, R.string.import_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun resetSettings(context: Context, onRestart: () -> Unit) {
        try {
            val prefs = context.getPreferences()

            prefs.edit(commit = true) {
                clear()
            }

            HistoryUtils(context).saveHistory(emptyList())
            DomainListUtils.resetLists(context)

            setLang("system")
            setTheme("system")

            Handler(Looper.getMainLooper()).post {
                onRestart()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to reset settings", e)
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(context, "Failed to reset settings", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
