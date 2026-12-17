package io.github.romanvht.byedpi.data

internal fun List<Long>.medianMs(): Long? {
    if (isEmpty()) return null
    val ordered = sorted()
    val low = ordered[(size - 1) / 2]
    return low + (ordered[size / 2] - low) / 2
}

enum class AppCheckStatus(val points: Int) {
    /** App content was loaded through the proxy - the app really works. */
    WORKING(2),

    /** The server answered, but app content was not verified. */
    PARTIAL(1),

    /** No valid response. */
    FAILED(0),
}

data class AppCheckResult(
    val packageName: String,
    val appName: String,
    val status: AppCheckStatus,
    val latencyMs: Long,
    val deep: Boolean,
)

data class StrategyResult(
    val command: String,
    var successCount: Int = 0,
    var totalRequests: Int = 0,
    var currentProgress: Int = 0,
    var isCompleted: Boolean = false,
    val siteResults: MutableList<SiteResult> = mutableListOf(),
    var isExpanded: Boolean = false,
    var appPoints: Int = 0,
    var appMaxPoints: Int = 0,
    // Nullable so old saved results (without this field) stay readable.
    var appResults: MutableList<AppCheckResult>? = null,
    var confirmed: Boolean = false,
    var engineError: String? = null,
    var controlResult: SiteResult? = null,
    var verificationAttempted: Boolean = false,
    val checkMode: String? = null,
    val ipv6Enabled: Boolean? = null,
    val networkType: String? = null,
    var timeoutSec: Long? = null,
) {
    val successPercentage: Int
        get() = if (totalRequests > 0) (successCount * 100) / totalRequests else 0

    /** Apps are weighted more than sites: they are what the user actually uses. */
    val appSuccessPercentage: Int
        get() = if (appMaxPoints > 0) (appPoints * 100) / appMaxPoints else 0

    val weightedPercentage: Int
        get() = if (appMaxPoints > 0) {
            (successPercentage * SITE_WEIGHT + appSuccessPercentage * APP_WEIGHT) /
                (SITE_WEIGHT + APP_WEIGHT)
        } else {
            successPercentage
        }

    val successfulSites: Int
        get() = if (siteResults.none { it.successfulResponses != null }) successCount
            else siteResults.count { (it.successfulResponses ?: it.successCount) > 0 }

    val successfulSitePercentage: Int
        get() = if (totalRequests > 0) successfulSites * 100 / totalRequests else 0

    val verifiedPercentage: Int
        get() = if (appMaxPoints > 0) {
            (successfulSitePercentage * SITE_WEIGHT + appSuccessPercentage * APP_WEIGHT) /
                (SITE_WEIGHT + APP_WEIGHT)
        } else successfulSitePercentage

    val responseLatencyMs: Long?
        get() = siteResults.mapNotNull { it.successfulMedianMs }.medianMs()

    // A median per site hides spikes when a single target is checked repeatedly.
    // Legacy results contain only the median, so retain it as one sample.
    val latencySamples: List<Long>
        get() = siteResults.flatMap { site ->
            site.headerSamplesMs ?: listOfNotNull(site.successfulMedianMs)
        }

    val p90LatencyMs: Long?
        get() = latencySamples.sorted().let { it.getOrNull((it.size * 9 + 9) / 10 - 1) }

    /** Penalize slow outliers without letting one unusually slow site decide everything. */
    val latencyCostMs: Long?
        get() {
            val median = responseLatencyMs ?: return null
            return median + ((p90LatencyMs ?: median) - median) / 4
        }

    val attemptCount: Int get() = siteResults.sumOf { it.attemptCount }
    val successfulAttempts: Int get() = siteResults.sumOf { it.httpSuccesses }

    val reliablePercentage: Int
        get() {
            if (siteResults.isEmpty()) return successfulSitePercentage
            val attempts = attemptCount
            return if (attempts > 0) successfulAttempts * 100 / attempts else 0
        }

    // A single reachable URL can still have multiple failed requests.
    // Keep domain coverage for multi-site and app-weighted comparisons.
    val usesAttemptScore: Boolean get() = totalRequests == 1 && appMaxPoints == 0 && attemptCount > 0
    val displayScore: Int get() = if (usesAttemptScore) successfulAttempts else successfulSites
    val displayTotal: Int get() = if (usesAttemptScore) attemptCount else totalRequests
    val displayPercent: Int get() = if (usesAttemptScore) reliablePercentage else verifiedPercentage

    val verificationStatus: String
        get() = when {
            confirmed -> "confirmed"
            verificationAttempted && !isCompleted -> "checking"
            verificationAttempted -> "not_confirmed"
            checkMode == null -> "unknown"
            else -> "not_checked"
        }

    val appList: List<AppCheckResult>
        get() = appResults ?: emptyList()

    fun addAppResult(result: AppCheckResult) {
        val list = appResults ?: mutableListOf<AppCheckResult>().also { appResults = it }
        list.removeAll { it.packageName == result.packageName }
        list.add(result)
    }

    // Start the second pass with no synthetic site rows. Results arrive once
    // from onSiteChecked and an interruption keeps the responses already seen.
    internal fun beginVerification(timeout: Long) {
        verificationAttempted = true
        timeoutSec = timeout
        isCompleted = false
        confirmed = false
        engineError = null
        controlResult = null
        successCount = 0
        currentProgress = 0
        siteResults.clear()
        appResults = null
        appPoints = 0
        appMaxPoints = 0
    }

    /** A single target can report progress between attempts. Replace its
     * snapshot so a retry never adds a second site or awards another point. */
    internal fun recordSite(result: SiteResult, finished: Boolean) {
        if (totalRequests == 1) {
            siteResults.clear()
            successCount = if (result.successCount > 0) 1 else 0
        } else {
            require(finished)
            if (result.successCount > 0) successCount++
        }
        siteResults.add(result)
        if (finished) currentProgress++
    }

    internal fun markError(reason: String) {
        engineError = reason
        confirmed = false
        isCompleted = true
    }

    companion object {
        val qualityOrder: Comparator<StrategyResult> = compareBy<StrategyResult> { it.engineError == null }
            .thenBy { it.verifiedPercentage }
            .thenBy { it.appSuccessPercentage }
            .thenBy { it.successfulSitePercentage }
            .thenBy { it.reliablePercentage }
            .thenByDescending { it.latencyCostMs ?: Long.MAX_VALUE }
            .thenByDescending { it.responseLatencyMs ?: Long.MAX_VALUE }

        const val SITE_WEIGHT = 2
        const val APP_WEIGHT = 3
    }
}

data class SiteResult(
    val site: String,
    val successCount: Int,
    val totalCount: Int,
    val httpStatus: Int? = null,
    val responseLatencyMs: Long? = null,
    val successfulResponses: Int? = null,
    val transportError: String? = null,
    val attempts: List<String>? = null,
    val headerSamplesMs: List<Long>? = null,
    val attemptDurationsMs: List<Long>? = null,
    val connectDurationsMs: List<Long?>? = null,
) {
    val attemptCount: Int get() = attempts?.size ?: totalCount
    // Older logs also stored timings for 403s.
    val successfulMedianMs: Long? get() = responseLatencyMs?.takeIf { it >= 0 && httpSuccesses > 0 }
    val httpSuccesses: Int get() = successfulResponses ?: if (httpStatus in 200..299) successCount else 0
}
