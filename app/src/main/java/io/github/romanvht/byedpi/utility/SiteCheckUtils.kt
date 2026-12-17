package io.github.romanvht.byedpi.utility

import android.os.SystemClock
import android.util.Log
import io.github.romanvht.byedpi.data.SiteResult
import io.github.romanvht.byedpi.data.medianMs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlin.coroutines.coroutineContext

class SiteCheckUtils(
    private val proxyIp: String,
    private val proxyPort: Int
) {

    suspend fun checkSitesAsync(
        sites: List<String>,
        requestsCount: Int,
        requestTimeout: Long,
        concurrentRequests: Int = 20,
        retrySingleFailure: Boolean = true,
        onPartial: (suspend (SiteResult) -> Unit)? = null,
        onSiteChecked: (suspend (SiteResult) -> Unit)? = null
    ): List<SiteResult> {
        val semaphore = Semaphore(concurrentRequests)
        return withContext(Dispatchers.IO) {
            sites.map { site ->
                async {
                    semaphore.withPermit {
                        val result = checkSiteAccess(site, requestsCount, requestTimeout, retrySingleFailure,
                            if (sites.size == 1) onPartial else null)
                        coroutineContext.ensureActive()
                        onSiteChecked?.invoke(result)
                        result
                    }
                }
            }.awaitAll()
        }
    }

    private suspend fun checkSiteAccess(
        site: String,
        requestsCount: Int,
        timeout: Long,
        retrySingleFailure: Boolean,
        onPartial: (suspend (SiteResult) -> Unit)?,
    ): SiteResult {
        val formattedUrl = if (site.startsWith("http://") || site.startsWith("https://")) site
        else "https://$site"

        val url = try {
            URL(formattedUrl)
        } catch (_: Exception) {
            Log.e("SiteChecker", "Invalid URL: $formattedUrl")
            return SiteResult(site, 0, requestsCount, transportError = "INVALID_URL")
        }

        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress(proxyIp, proxyPort))
        val attempts = if (retrySingleFailure) maxOf(requestsCount, 2) else requestsCount
        val latencies = mutableListOf<Long>()
        var reachable = 0
        var lastStatus: Int? = null
        var successfulResponses = 0
        var transportError: String? = null
        val outcomes = mutableListOf<String>()
        val durations = mutableListOf<Long>()
        val connectDurations = mutableListOf<Long?>()
        fun snapshot() = SiteResult(
            site, minOf(reachable, requestsCount), requestsCount, lastStatus,
            latencies.medianMs(), successfulResponses, transportError, outcomes.toList(),
            headerSamplesMs = latencies.toList(), attemptDurationsMs = durations.toList(),
            connectDurationsMs = connectDurations.toList(),
        )
        for (attempt in 0 until attempts) {
            coroutineContext.ensureActive()
            if (successfulResponses >= requestsCount) break
            if (attempt > 0) {
                onPartial?.invoke(snapshot())
                delay(150)
            }

            val attemptStart = SystemClock.elapsedRealtime()
            var connection: HttpURLConnection? = null
            var headersReceived = false
            var connectMs: Long? = null
            transportError = null
            lastStatus = null
            try {
                connection = url.openConnection(proxy) as HttpURLConnection
                val timeoutMs = timeout.coerceIn(1L, 60L).toInt() * 1000
                connection.useCaches = false
                connection.connectTimeout = timeoutMs
                connection.readTimeout = timeoutMs
                connection.setRequestProperty("Connection", "close")
                connection.setRequestProperty("Accept-Encoding", "identity")
                connection.setRequestProperty("User-Agent", USER_AGENT)

                val start = SystemClock.elapsedRealtime()
                // Include connection setup in the reported header time. Record
                // connect() separately to locate a timeout without an extra probe.
                connection.connect()
                connectMs = SystemClock.elapsedRealtime() - start
                val status = connection.responseCode
                headersReceived = status >= 100
                val headersMs = SystemClock.elapsedRealtime() - start
                lastStatus = status.takeIf { it >= 100 } ?: lastStatus
                if (status !in 200..499 || status == 407) continue

                val declared = connection.contentLength.toLong()
                val wanted = if (declared >= 0) minOf(declared, BODY_SAMPLE_BYTES) else BODY_SAMPLE_BYTES
                val input = if (status in 200..299) connection.inputStream else connection.errorStream
                val read = input?.use { stream ->
                    val buffer = ByteArray(8192)
                    var count = 0L
                    while (count < wanted) {
                        coroutineContext.ensureActive()
                        val n = stream.read(buffer, 0, minOf(wanted - count, buffer.size.toLong()).toInt())
                        if (n == -1) break
                        count += n
                    }
                    count
                } ?: 0L

                if (declared >= 0 && read < wanted) {
                    transportError = "INCOMPLETE_BODY"
                    continue
                }
                if (status in 200..299) {
                    if (read == 0L && declared != 0L && status != 204 && status != 205) {
                        transportError = "EMPTY_BODY"
                        continue
                    }
                    successfulResponses++
                    latencies.add(headersMs)
                }
                reachable++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                transportError = when (e) {
                    is UnknownHostException -> "DNS"
                    is SocketTimeoutException -> when {
                        headersReceived -> "TIMEOUT_BODY"
                        connectMs == null -> "TIMEOUT_CONNECT"
                        else -> "TIMEOUT_RESPONSE"
                    }
                    is SSLException -> "TLS"
                    is ConnectException -> "CONNECT"
                    else -> "IO"
                }
                Log.d("SiteChecker", "Could not read $site", e)
            } finally {
                durations.add(SystemClock.elapsedRealtime() - attemptStart)
                connectDurations.add(connectMs)
                outcomes.add(transportError ?: lastStatus?.let { "HTTP $it" } ?: "NO_RESPONSE")
                connection?.disconnect()
            }
        }
        return snapshot()
    }

    private companion object {
        const val BODY_SAMPLE_BYTES = 16L * 1024
        const val USER_AGENT = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
    }
}
