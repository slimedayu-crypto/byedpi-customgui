package io.github.romanvht.byedpi.utility

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.telephony.TelephonyManager
import androidx.core.content.edit
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import io.github.romanvht.byedpi.R
import io.github.romanvht.byedpi.data.AppCheckStatus
import io.github.romanvht.byedpi.data.SiteResult
import io.github.romanvht.byedpi.data.StrategyResult

/**
 * Helpers for automatic strategy selection: preference keys, per-network profiles
 * and ranking of test results.
 */
object AutoTuneUtils {
    const val KEY_ENABLED = "auto_strategy_enable"
    const val KEY_INTERVAL = "auto_strategy_interval"
    const val KEY_NETWORK_PROFILES = "byedpi_network_profiles"

    const val DEFAULT_INTERVAL_SEC = 60
    const val MIN_INTERVAL_SEC = 15

    /** Strategy counts as "good enough" to stop the auto test early. */
    const val GOOD_ENOUGH_PERCENT = 90

    /** Below this success rate a strategy is not applied automatically. */
    const val MIN_APPLY_PERCENT = 40

    /** When whitelisted apps are checked, at least this many app points must be scored. */
    const val MIN_APP_PERCENT = 50

    /** A verified strategy may lose at most this many points compared to the first pass. */
    const val VERIFY_TOLERANCE_PERCENT = 15

    // Search longer when even the best reliable candidate has slow responses.
    private const val LATENCY_GOAL_MS = 200L
    private const val MAX_CANDIDATES = 16
    private const val MAX_TEST_SITES = 12
    private val gson = Gson()

    fun isEnabled(context: Context): Boolean =
        context.getPreferences().getBoolean(KEY_ENABLED, false)

    fun intervalSec(context: Context): Int =
        context.getPreferences().getIntStringNotNull(KEY_INTERVAL, DEFAULT_INTERVAL_SEC)
            .coerceAtLeast(MIN_INTERVAL_SEC)

    /**
     * Key describing the current physical network (VPN transport is ignored, since our own
     * VPN is usually the active network while the service is running).
     */
    @Suppress("DEPRECATION")
    fun physicalNetwork(context: Context): android.net.Network? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        fun valid(n: android.net.Network): Boolean {
            val caps = cm.getNetworkCapabilities(n) ?: return false
            return !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                (android.os.Build.VERSION.SDK_INT < 23 ||
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
        }
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            val active = cm.activeNetwork ?: return null
            if (valid(active)) return active
            val caps = cm.getNetworkCapabilities(active) ?: return null
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return null
        }
        return cm.allNetworks.filter(::valid).singleOrNull()
    }

    @SuppressLint("MissingPermission", "HardwareIds")
    @Suppress("DEPRECATION")
    fun networkKey(context: Context): String {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps = cm.getNetworkCapabilities(physicalNetwork(context) ?: return "none") ?: return "none"
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> {
                    val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                    val ssid = wifi?.connectionInfo?.ssid?.trim('"')
                        ?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
                    "wifi:${ssid ?: "any"}"
                }
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> {
                    val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
                    "cell:${tm?.networkOperator?.takeIf { it.isNotBlank() } ?: "any"}"
                }
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
                else -> "other"
            }
        } catch (_: Exception) {
            "unknown"
        }
    }

    /** True if there is a physical network with validated internet access. */
    fun hasInternet(context: Context): Boolean = physicalNetwork(context) != null

    private fun loadProfiles(context: Context): MutableMap<String, String> {
        val json = context.getPreferences().getString(KEY_NETWORK_PROFILES, null) ?: return mutableMapOf()
        return try {
            gson.fromJson<MutableMap<String, String>>(
                json, object : TypeToken<MutableMap<String, String>>() {}.type
            ) ?: mutableMapOf()
        } catch (_: Exception) {
            mutableMapOf()
        }
    }

    fun getProfile(context: Context, key: String): String? = loadProfiles(context)[key]

    /** Human-readable name of the current network for the main screen. */
    fun networkLabel(context: Context): String {
        val key = networkKey(context)
        return when {
            key.startsWith("wifi:") -> {
                val ssid = key.removePrefix("wifi:")
                if (ssid == "any") context.getString(R.string.auto_network_wifi)
                else context.getString(R.string.auto_network_wifi_named, ssid)
            }
            key.startsWith("cell:") -> {
                val operator = key.removePrefix("cell:")
                if (operator == "any") context.getString(R.string.auto_network_cell)
                else context.getString(R.string.auto_network_cell_named, operator)
            }
            key == "ethernet" -> context.getString(R.string.auto_network_ethernet)
            else -> context.getString(R.string.auto_network_unknown)
        }
    }

    fun profileCount(context: Context): Int = loadProfiles(context).size

    fun clearProfiles(context: Context) {
        context.getPreferences().edit { remove(KEY_NETWORK_PROFILES) }
    }

    fun saveProfile(context: Context, key: String, command: String) {
        if (key == "none" || key == "unknown") return
        val profiles = loadProfiles(context)
        profiles[key] = command
        context.getPreferences().edit { putString(KEY_NETWORK_PROFILES, gson.toJson(profiles)) }
    }

    /** Sites used by the quick auto test: an evenly spread sample so every service is represented. */
    fun sampleSites(sites: List<String>, limit: Int = MAX_TEST_SITES): List<String> {
        if (sites.size <= limit) return sites
        val step = sites.size.toDouble() / limit
        return List(limit) { sites[(it * step).toInt()] }
    }

    fun lightCommands(context: Context): List<String> =
        context.assets.open("proxytest_light.list").bufferedReader().useLines { lines ->
            lines.map(String::trim).filter { it.isNotEmpty() }.distinct().toList()
        }

    /** Change only the order of existing bundled commands. A past response
     * earns a fresh test, never a pass or an automatic application. */
    internal fun initialCommands(context: Context, bundled: List<String>, focusTikTok: Boolean): List<String> {
        val light = lightCommands(context)
        if (!focusTikTok) return light
        val priority = context.assets.open("proxytest_tiktok.list").bufferedReader().useLines { lines ->
            lines.map(String::trim).filter { it in bundled }.toList()
        }
        return (priority + light).distinct()
    }

    // Keep the incumbent at index zero even when the history is long.
    internal fun orderedCandidates(
        current: String, remembered: String?, recent: List<String>,
        bundled: List<String>, initial: List<String>,
    ): List<String> = buildList {
        add(current)
        remembered?.let { add(it) }
        addAll(initial)
        if (initial.isNotEmpty()) bundled.firstOrNull()?.let { add(it) }
        addAll(recent)
        addAll(bundled)
    }.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_CANDIDATES)

    fun candidates(context: Context, bundled: List<String>, initial: List<String>): List<String> {
        val history = HistoryUtils(context)
        val recent = history.getPinnedHistory().map { it.text } + history.getHistory().take(5).map { it.text }
        return orderedCandidates(context.getPreferences().getCmdArgs(), getProfile(context, networkKey(context)),
            recent, bundled, initial)
    }

    /**
     * Best completed strategy. Sites and whitelisted apps are combined with apps weighted
     * higher, so a strategy that actually works in the apps the user selected wins.
     * Faster HTTP responses break ties between equally reliable candidates.
     */
    fun pickBest(results: List<StrategyResult>): StrategyResult? {
        val completed = results.filter { it.isCompleted && it.totalRequests > 0 && it.engineError == null }
        if (completed.isEmpty()) return null

        // If apps were checked, only compare strategies that were checked against them too.
        val checked = completed.filter { it.appMaxPoints > 0 }
        val pool = if (checked.isNotEmpty()) checked else completed

        return pool.filter {
            it.verifiedPercentage >= MIN_APPLY_PERCENT &&
                (it.appMaxPoints == 0 || it.appSuccessPercentage >= MIN_APP_PERCENT)
        }.maxWithOrNull(StrategyResult.qualityOrder)
    }

    // A retry may rescue an individual connection but should not make a
    // persistently unreliable profile look healthy. Require 70% on both axes.
    internal fun healthyProbe(results: List<SiteResult>): Boolean {
        val attempts = results.sumOf { it.attemptCount }
        return attempts > 0 && results.count { it.httpSuccesses > 0 } * 10 >= results.size * 7 &&
            results.sumOf { it.httpSuccesses } * 10 >= attempts * 7
    }

    // Compare several candidates even when the current one is reachable but slow.
    fun enoughSamples(results: List<StrategyResult>): Boolean {
        val tested = results.filter { it.isCompleted }
        if (tested.size < 3) return false
        val reliable = tested.filter {
            it.engineError == null && it.verifiedPercentage >= GOOD_ENOUGH_PERCENT &&
                it.reliablePercentage >= GOOD_ENOUGH_PERCENT && it.latencyCostMs != null
        }
        if (reliable.size < 2) return false
        // A goal is not a timeout. Keep slow but usable results and bound the
        // extra work when the current network cannot meet the target.
        return tested.size >= 8 || reliable.any { (it.p90LatencyMs ?: Long.MAX_VALUE) <= LATENCY_GOAL_MS }
    }

    /** Always remeasure the incumbent when it matches the leader on coverage. */
    fun finalists(results: List<StrategyResult>): List<StrategyResult> {
        val leader = pickBest(results) ?: return emptyList()
        val incumbent = results.first()
        val runnerUp = if (leader !== incumbent &&
            incumbent.verifiedPercentage == leader.verifiedPercentage &&
            pickBest(listOf(incumbent)) != null) incumbent
        else pickBest(results.filterNot { it === leader })
        return listOfNotNull(leader, runnerUp)
    }

    fun chooseVerified(finalists: List<StrategyResult>, current: StrategyResult): StrategyResult? {
        val verified = finalists.filter { it.confirmed }
        val leader = pickBest(verified) ?: return null
        if (leader === current || verified.none { it === current } ||
            pickBest(listOf(current)) == null || current.verifiedPercentage != leader.verifiedPercentage ||
            current.appSuccessPercentage != leader.appSuccessPercentage ||
            current.successfulSitePercentage != leader.successfulSitePercentage ||
            current.reliablePercentage != leader.reliablePercentage) return leader
        val old = current.latencyCostMs ?: return leader
        val new = leader.latencyCostMs ?: return current
        // Avoid switching on jitter: require at least 20 ms and 10% improvement.
        return if (old - new >= maxOf(20L, (old + 9) / 10)) leader else current
    }

    fun confirmed(first: Int, repeat: StrategyResult): Boolean {
        if (pickBest(listOf(repeat)) == null || repeat.verifiedPercentage + VERIFY_TOLERANCE_PERCENT < first) return false
        val consistent = repeat.siteResults.count { it.totalCount >= 2 && it.successfulResponses == it.totalCount }
        return consistent > 0 && consistent * 100 >= repeat.totalRequests * MIN_APPLY_PERCENT
    }

    fun tiktokVerificationCandidates(results: List<StrategyResult>): List<StrategyResult> =
        results.filter { it.engineError == null && it.isCompleted &&
            (it.successfulSites > 0 || it.appList.any { app -> app.status == AppCheckStatus.WORKING })
        }.sortedWith(compareByDescending<StrategyResult> { it.successfulSites }
            .then(java.util.Collections.reverseOrder(StrategyResult.qualityOrder)))
            .take(2)

    fun chooseVerifiedTikTok(candidates: List<StrategyResult>): StrategyResult? =
        tiktokVerificationCandidates(candidates.filter { it.confirmed && tiktokCanApply(it) }).firstOrNull()

    fun tiktokCanApply(result: StrategyResult): Boolean =
        result.engineError == null && result.isCompleted && result.successfulSites >= 2 &&
            result.appList.any { it.status == AppCheckStatus.WORKING }

}
