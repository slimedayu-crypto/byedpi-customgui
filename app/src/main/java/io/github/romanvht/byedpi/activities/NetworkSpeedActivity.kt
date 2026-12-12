package io.github.romanvht.byedpi.activities

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.lifecycle.lifecycleScope
import io.github.romanvht.byedpi.R
import io.github.romanvht.byedpi.databinding.ActivityNetworkSpeedBinding
import io.github.romanvht.byedpi.services.NativeEngine
import io.github.romanvht.byedpi.services.TestService
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

class NetworkSpeedActivity : BaseActivity() {
    private lateinit var binding: ActivityNetworkSpeedBinding

    private data class Sample(val bytes: Int, val bodyMs: Long, val headersMs: Long)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityNetworkSpeedBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupToolbar()
        setTitle(R.string.speed_title)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.startSpeed.setOnClickListener { measure() }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun measure() {
        val service = NativeEngine.running(this)
        val network = currentNetwork()
        val config = runCatching { NativeEngine.configuration(this) }.getOrNull()
        if (service == null || network == null || config == null || TestService.isRunning ||
            (config.appListType == "whitelist" && packageName in config.apps)
        ) {
            binding.speedStatus.setText(R.string.speed_need_connection)
            return
        }

        val proxyHost = when (config.host) {
            "0.0.0.0" -> "127.0.0.1"
            "::", "[::]", "[::1]" -> "::1"
            else -> config.host
        }
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved(proxyHost, config.port))
        // The Android VPN excludes this app. NO_PROXY goes directly, while the
        // second route connects explicitly to the running local SOCKS server.
        binding.startSpeed.isEnabled = false
        binding.speedDirect.text = "—"
        binding.speedProxy.text = "—"
        lifecycleScope.launch {
            val direct = mutableListOf<Sample>()
            val throughProxy = mutableListOf<Sample>()
            val routes = listOf(Proxy.NO_PROXY, proxy, proxy, Proxy.NO_PROXY)
            try {
                for ((index, route) in routes.withIndex()) {
                    if (currentNetwork() != network || NativeEngine.running(this@NetworkSpeedActivity) != service ||
                        TestService.isRunning
                    ) {
                        binding.speedStatus.setText(R.string.speed_changed)
                        return@launch
                    }
                    binding.speedStatus.text = getString(R.string.speed_progress, index + 1, routes.size)
                    val sample = withContext(Dispatchers.IO) {
                        try {
                            download(route)
                        } catch (_: IOException) {
                            null
                        }
                    }
                    if (sample != null) {
                        if (route == Proxy.NO_PROXY) direct.add(sample) else throughProxy.add(sample)
                    }
                }
                if (currentNetwork() != network || NativeEngine.running(this@NetworkSpeedActivity) != service ||
                    TestService.isRunning
                ) {
                    binding.speedStatus.setText(R.string.speed_changed)
                    return@launch
                }
                binding.speedDirect.text = format(direct)
                binding.speedProxy.text = format(throughProxy)
                binding.speedStatus.setText(
                    if (direct.size == 2 && throughProxy.size == 2) R.string.speed_complete
                    else R.string.speed_incomplete
                )
            } catch (e: CancellationException) {
                throw e
            } finally {
                binding.startSpeed.isEnabled = true
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun currentNetwork(): Any? {
        val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) manager.activeNetwork
        else manager.activeNetworkInfo?.takeIf { it.isConnected }?.type
    }

    private fun format(samples: List<Sample>): String {
        if (samples.isEmpty()) return getString(R.string.speed_no_sample)
        val mbps = samples.sumOf { it.bytes.toLong() } * 8.0 /
            (samples.sumOf { it.bodyMs }.coerceAtLeast(1) * 1000.0)
        val latency = samples.map { it.headersMs }.average().toLong()
        return getString(R.string.speed_result, mbps, latency, samples.size)
    }

    private suspend fun download(proxy: Proxy): Sample {
        val start = SystemClock.elapsedRealtime()
        val url = URL("https://speed.cloudflare.com/__down?bytes=$SAMPLE_BYTES&nonce=${System.nanoTime()}")
        val connection = url.openConnection(proxy) as HttpURLConnection
        try {
            connection.connectTimeout = 8000
            connection.readTimeout = 8000
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.setRequestProperty("Accept-Encoding", "identity")
            connection.setRequestProperty("Connection", "close")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")
            val headers = SystemClock.elapsedRealtime()
            var bytes = 0
            connection.inputStream.use { input ->
                val buffer = ByteArray(32 * 1024)
                while (bytes < SAMPLE_BYTES) {
                    coroutineContext.ensureActive()
                    if (SystemClock.elapsedRealtime() - start > 20_000) throw IOException("Download timed out")
                    val count = input.read(buffer, 0, minOf(buffer.size, SAMPLE_BYTES - bytes))
                    if (count == -1) throw IOException("Incomplete download")
                    bytes += count
                }
            }
            return Sample(bytes, (SystemClock.elapsedRealtime() - headers).coerceAtLeast(1), headers - start)
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val SAMPLE_BYTES = 5_000_000
    }
}
