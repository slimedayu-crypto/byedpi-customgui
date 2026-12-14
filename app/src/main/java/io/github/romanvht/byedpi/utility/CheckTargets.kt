package io.github.romanvht.byedpi.utility

import android.content.Context
import androidx.core.content.edit
import java.net.IDN
import java.net.URI

/** An explicit selection never falls back to the general domain lists. */
data class CheckTargets(val sites: List<String>, val packages: List<String>, val quick: Boolean = false) {
    val urls: List<String> get() = (sites + packages.mapNotNull {
        AppCheckProfiles.endpointFor(it)?.url
    }).distinctBy { URI(it).host.lowercase() }

    fun save(context: Context) {
        context.getPreferences().edit {
            putBoolean(QUICK, quick)
            putString(SITES, sites.joinToString("\n"))
            putString(PACKAGES, packages.joinToString("\n"))
        }
    }

    companion object {
        const val QUICK = "quick_strategy_check"
        const val SITES = "check_targets_sites"
        const val PACKAGES = "check_targets_packages"

        fun read(context: Context): CheckTargets {
            val prefs = context.getPreferences()
            return parse(prefs.getStringNotNull(SITES, ""), prefs.getStringNotNull(PACKAGES, "").lines())
                .copy(quick = prefs.getBoolean(QUICK, false))
        }

        fun parse(input: String, packages: List<String>): CheckTargets {
            val sites = input.split(Regex("[,;\\s]+")).filter(String::isNotEmpty).map { raw ->
                val host = raw.removePrefix("https://").removePrefix("http://").removeSuffix("/")
                val ascii = IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES).lowercase()
                require(ascii.length <= 253 && '.' in ascii && ascii.last().isLetter() &&
                    ascii.split('.').all { it.isNotEmpty() && it.length <= 63 })
                "https://$ascii/"
            }.distinct()
            val apps = packages.filter(String::isNotBlank).distinct()
            require(apps.all { AppCheckProfiles.endpointFor(it) != null })
            require(sites.size + apps.size <= 64)
            return CheckTargets(sites, apps)
        }
    }
}
