package io.github.romanvht.byedpi.data

data class TestSettings(
    val sites: List<String>,
    val commands: List<String>,
    val host: String,
    val port: Int,
    val delaySec: Int,
    val requestsCount: Int,
    val requestTimeout: Long,
    val requestLimit: Int,
    /** Whitelisted apps that must be checked through each candidate strategy. */
    val appPackages: List<String> = emptyList(),
    val tiktok: Boolean = false,
    val quick: Boolean = false,
    val ipv6: Boolean = false,
    val recheck: Boolean = false,
    val singleManualTarget: Boolean = false,
) {
    val retrySingleFailure: Boolean get() = !tiktok && !quick && !recheck && !singleManualTarget
}
