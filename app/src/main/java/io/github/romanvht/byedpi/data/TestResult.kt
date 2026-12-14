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

    // Only completed 2xx samples count. Older logs also stored timings for 403s.
    private val timings: List<Long>
        get() = siteResults.mapNotNull { site ->
            val valid = site.successfulResponses?.let { it > 0 } ?: (site.httpStatus in 200..299)
            site.responseLatencyMs?.takeIf { valid && it >= 0 }
        }

    val responseLatencyMs: Long?
        get() = timings.medianMs()

    val p90LatencyMs: Long?
        get() = timings.sorted().let { it.getOrNull((it.size * 9 + 9) / 10 - 1) }

    /** Penalize slow outliers without letting one unusually slow site decide everything. */
    val latencyCostMs: Long?
        get() {
            val median = responseLatencyMs ?: return null
            return median + ((p90LatencyMs ?: median) - median) / 4
        }

    val reliablePercentage: Int
        get() {
            if (siteResults.isEmpty()) return successfulSitePercentage
            val attempts = siteResults.sumOf { maxOf(it.totalCount, it.attempts?.size ?: 0) }
            if (attempts == 0) return 0
            return siteResults.sumOf { it.successfulResponses ?: it.successCount } * 100 / attempts
        }

    val appList: List<AppCheckResult>
        get() = appResults ?: emptyList()

    fun addAppResult(result: AppCheckResult) {
        val list = appResults ?: mutableListOf<AppCheckResult>().also { appResults = it }
        list.removeAll { it.packageName == result.packageName }
        list.add(result)
    }

    fun clearAppResults() {
        appResults = null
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
)
