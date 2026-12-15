package io.github.romanvht.byedpi.services

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.AtomicFile
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import io.github.romanvht.byedpi.R
import io.github.romanvht.byedpi.activities.TestActivity
import io.github.romanvht.byedpi.data.*
import io.github.romanvht.byedpi.utility.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

class TestService : Service() {

    companion object {
        private const val TAG = "TestService"
        private const val CHANNEL = "Proxy test"
        private const val RESULTS_FILE = "proxy_test_results.json"
        private const val NOTIFICATION_ID = 4
        private const val EXTRA_RECHECK = "recheck_selected"
        // Auto tune checks whitelisted apps through every candidate. Bounds keep the run
        // predictable on slow networks while covering the apps the user actually uses.
        private const val MAX_AUTO_APPS = 8
        private const val APP_CHECK_TIMEOUT_MS = 5000
        private const val APP_CHECK_CONCURRENCY = 3
        private const val APP_CHECK_BODY_BYTES = 128 * 1024
        private val mutableState = MutableStateFlow(TestState())
        private val resultsLock = Any()
        val state: StateFlow<TestState> = mutableState.asStateFlow()
        val isRunning: Boolean
            get() = state.value.isRunning

        // Set before the service starts and read by it; autoRun is also read from an IO thread.
        @Volatile
        private var autoRun = false
        private var tiktokRun = false
        @Volatile
        private var resumeMode: Mode? = null

        fun start(context: Context) {
            val (status, mode) = appStatus
            begin(context, auto = false, resume = mode.takeIf { status == AppStatus.Running })
        }

        /**
         * Compare promising strategies, repeat the finalists and restore the connection.
         */
        fun startAuto(context: Context) {
            if (isRunning) return
            val (status, mode) = appStatus
            begin(context, auto = true, resume = if (status == AppStatus.Running) mode else null)
        }

        fun startTikTok(context: Context) {
            val (status, mode) = appStatus
            begin(context, auto = false, resume = mode.takeIf { status == AppStatus.Running }, tiktok = true)
        }

        fun recheckCount(context: Context): Int {
            val current = state.value
            if (current.isRunning || current.strategies.isEmpty()) return 0
            return RecheckPlan.create(CheckTargets.read(context), current.strategies)?.commands?.size ?: 0
        }

        fun recheck(context: Context) {
            if (ServiceManager.connectionPending.value || recheckCount(context) == 0) {
                Toast.makeText(context, R.string.test_unavailable, Toast.LENGTH_SHORT).show()
                return
            }
            val (status, mode) = appStatus
            begin(context, auto = false, resume = mode.takeIf { status == AppStatus.Running }, recheck = true)
        }

        private fun begin(
            context: Context, auto: Boolean, resume: Mode?, tiktok: Boolean = false, recheck: Boolean = false
        ) {
            if (isRunning) return
            autoRun = auto
            tiktokRun = tiktok
            resumeMode = resume
            ServiceManager.refresh(context)
            val previous = state.value
            mutableState.value = previous.copy(
                runId = previous.runId + 1,
                isRunning = true,
                isStopping = false,
                currentStrategy = 0,
                failed = false,
                wasInterrupted = false,
            )
            try {
                val intent = Intent(context, TestService::class.java).setAction(START_ACTION)
                    .putExtra(EXTRA_RECHECK, recheck)
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                mutableState.value = previous.copy(failed = true)
                Log.e(TAG, "Failed to start proxy tests", e)
                autoRun = false
                tiktokRun = false
                resumeMode?.let { ServiceManager.restart(context, it) }
                resumeMode = null
            }
        }

        fun stop() {
            if (!isRunning) return
            mutableState.value = state.value.copy(isStopping = true)
        }

        suspend fun awaitStopped() {
            state.first { !it.isRunning }
        }

        suspend fun loadResults(context: Context) {
            val previous = state.value
            if (previous.isLoaded || previous.isRunning) return
            val app = context.applicationContext
            val loaded = withContext(Dispatchers.IO) {
                val results = try {
                    synchronized(resultsLock) {
                        AtomicFile(File(app.filesDir, RESULTS_FILE)).openRead().bufferedReader().use { reader ->
                            val type = object : TypeToken<List<StrategyResult>>() {}.type
                            Gson().fromJson<List<StrategyResult>>(reader, type) ?: emptyList()
                        }
                    }
                } catch (_: Exception) {
                    emptyList()
                }
                previous.copy(
                    isLoaded = true,
                    strategies = results,
                    wasInterrupted = app.getPreferences().getBoolean("is_test_running", false),
                )
            }
            withContext(Dispatchers.Main.immediate) {
                if (mutableState.compareAndSet(previous, loaded)) {
                    app.getPreferences().edit { putBoolean("is_test_running", false) }
                }
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val gson = Gson()
    private val engineMutex = Mutex()
    private var engine: NativeEngine? = null
    private var testJob: Job? = null
    private var lastStartId = 0
    private var destroyed = false
    private var notifiedStrategy = -1
    private var notifiedCompleted = -1

    override fun onCreate() {
        super.onCreate()
        registerNotificationChannel(this, CHANNEL, R.string.title_test)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        when (intent?.action) {
            START_ACTION -> {
                try {
                    startForeground()
                    if (!isRunning) {
                        @Suppress("DEPRECATION")
                        stopForeground(true)
                        stopSelfResult(startId)
                    } else if (testJob == null) {
                        startTesting(intent.getBooleanExtra(EXTRA_RECHECK, false))
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to show proxy test notification", e)
                    if (testJob == null) {
                        mutableState.value = state.value.copy(isRunning = false, isStopping = false, failed = true)
                        stopSelfResult(startId)
                    } else {
                        stop()
                    }
                }
            }
            STOP_ACTION -> {
                stop()
                if (testJob == null) stopSelfResult(startId)
            }
            else -> if (testJob == null) stopSelfResult(startId)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        destroyed = true
        if (testJob != null) stop()
        scope.cancel()
        super.onDestroy()
    }

    private fun startTesting(recheck: Boolean) {
        val previous = state.value.copy(isRunning = false, isStopping = false)
        testJob = scope.launch(start = CoroutineStart.LAZY) {
            val testingJob = coroutineContext.job
            var settings: TestSettings? = null
            var currentStrategy: StrategyResult? = null
            var prepared = false
            var failed = false
            var finishedAll = false
            var pausedConnection = false
            val auto = autoRun
            val tiktok = tiktokRun
            var verifiedTikTok: StrategyResult? = null
            val strategies = mutableListOf<StrategyResult>()
            var verifiedAuto: StrategyResult? = null
            var originalNetwork: android.net.Network? = null
            var networkKey = "none"
            val stopWatcher = launch {
                state.first { it.isStopping }
                testingJob.cancel()
                if (!stopEngine()) failed = true
            }
            val networkWatcher = launch {
                while (isActive) {
                    delay(750)
                    val original = originalNetwork ?: continue
                    if (AutoTuneUtils.physicalNetwork(this@TestService) != original) {
                        failed = true
                        stop()
                        return@launch
                    }
                }
            }

            try {
                if (state.value.isStopping) {
                    throw CancellationException("Proxy test stopped")
                }
                val options = withContext(Dispatchers.IO) {
                    val plan = if (recheck) {
                        require(!auto && !tiktok)
                        requireNotNull(RecheckPlan.create(CheckTargets.read(this@TestService), previous.strategies))
                    } else null
                    loadSettings(auto, tiktok, plan)
                }
                settings = options
                if (options.sites.isEmpty()) {
                    Toast.makeText(this@TestService, R.string.test_settings_domain_empty, Toast.LENGTH_LONG).show()
                    return@launch
                }
                require(options.commands.isNotEmpty())
                originalNetwork = AutoTuneUtils.physicalNetwork(this@TestService)
                networkKey = AutoTuneUtils.networkKey(this@TestService)
                if (auto || tiktok) requireNotNull(originalNetwork) { "No validated physical network" }
                val modeLabel = when {
                    options.recheck -> "recheck"
                    auto -> "auto"
                    tiktok -> "tiktok"
                    options.quick -> "quick"
                    else -> "manual"
                }
                strategies.addAll(options.commands.map {
                    StrategyResult(command = it, checkMode = modeLabel, ipv6Enabled = options.ipv6,
                        networkType = networkKey.substringBefore(':'), timeoutSec = options.requestTimeout)
                })
                prepared = true
                getPreferences().edit(commit = true) { putBoolean("is_test_running", true) }
                publish(strategies, 0)
                pausedConnection = true
                ServiceManager.waitStop()
                val configurations = withContext(Dispatchers.IO) {
                    options.commands.map { command ->
                        runCatching { testConfiguration(this@TestService, command, options.host, options.port, options.ipv6) }
                    }
                }

                for ((index, strategy) in strategies.withIndex()) {
                    ensureActive()
                    currentStrategy = strategy
                    strategy.totalRequests = options.sites.size
                    strategy.verificationAttempted = options.recheck
                    publish(strategies, index + 1)
                    val configuration = configurations[index].getOrNull()
                    if (configuration == null || !checkStrategy(strategy, strategies, configuration, options)) {
                        strategy.engineError = if (configuration == null) "INVALID_STRATEGY" else "PROXY_STOPPED"
                        if (strategy.siteResults.isEmpty()) resetStrategyResult(strategy, options)
                    }
                    strategy.isCompleted = true
                    if (options.recheck) strategy.confirmed = RecheckPlan.confirmed(strategy)
                    publish(strategies)
                    saveResults(strategies)
                    check(stopEngine()) { "Unable to stop test proxy" }
                    currentStrategy = null
                    if (auto && AutoTuneUtils.enoughSamples(strategies)) break
                }
                if (auto) {
                    val finalists = AutoTuneUtils.finalists(strategies)
                    for (candidate in finalists) {
                        ensureActive()
                        currentStrategy = candidate
                        verifyCandidate(candidate, strategies, options)
                        currentStrategy = null
                    }
                    verifiedAuto = AutoTuneUtils.chooseVerified(finalists, strategies.first())
                } else if (tiktok) {
                    val candidates = AutoTuneUtils.tiktokVerificationCandidates(strategies)
                    for (candidate in candidates) {
                        if (verifyCandidate(candidate, strategies, options) &&
                            AutoTuneUtils.tiktokCanApply(candidate)
                        ) {
                            verifiedTikTok = candidate
                            break
                        }
                    }
                }
                finishedAll = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to run proxy tests", e)
                failed = true
            } finally {
                networkWatcher.cancel()
                stopWatcher.cancel()
                withContext(NonCancellable) {
                    mutableState.value = state.value.copy(isStopping = true)
                    settings?.let { options ->
                        currentStrategy?.takeIf { !it.isCompleted }?.let {
                            resetStrategyResult(it, options)
                            it.engineError = "INTERRUPTED"
                            it.isCompleted = true
                        }
                    }
                    if (!stopEngine()) failed = true
                    if (originalNetwork != null && originalNetwork != AutoTuneUtils.physicalNetwork(this@TestService)) failed = true
                    if (prepared) {
                        try {
                            saveResults(strategies)
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed to save proxy test results", e)
                            failed = true
                        }
                        getPreferences().edit(commit = true) { putBoolean("is_test_running", false) }
                    }
                    testJob = null
                    @Suppress("DEPRECATION")
                    stopForeground(true)
                    stopSelfResult(lastStartId)
                    val resume = resumeMode
                    autoRun = false
                    tiktokRun = false
                    resumeMode = null
                    mutableState.value = if (prepared) TestState(
                        runId = previous.runId,
                        isLoaded = true,
                        strategies = snapshot(strategies.filter { it.totalRequests > 0 }),
                        wasInterrupted = !finishedAll && !failed,
                        failed = failed,
                    ) else previous.copy(failed = failed)
                    val canApply = finishedAll && !failed && testingJob.isActive &&
                        originalNetwork == AutoTuneUtils.physicalNetwork(this@TestService)
                    try {
                        if (auto) finishAuto(verifiedAuto, networkKey, apply = canApply)
                        if (tiktok && canApply && applyTikTok(verifiedTikTok) && resume == null) {
                            Toast.makeText(this@TestService, R.string.tiktok_connect_after_test, Toast.LENGTH_LONG).show()
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to apply strategy", e)
                        mutableState.value = state.value.copy(failed = true)
                    } finally {
                        if (pausedConnection) resume?.let { ServiceManager.restart(applicationContext, it) }
                    }
                }
            }
        }
        testJob?.start()
    }

    private suspend fun checkStrategy(
        strategy: StrategyResult,
        strategies: List<StrategyResult>,
        configuration: Configuration,
        settings: TestSettings,
    ): Boolean {
        return try {
            val current = startEngine(configuration)
            supervisorScope {
                val engineExit = async { current.awaitExit() }
                val check = async {
                    // NativeSession has already completed a SOCKS5 greeting.
                    if (settings.delaySec > 0) delay(settings.delaySec * 1000L)
                    val host = configuration.host
                    if (settings.tiktok) {
                        checkApps(strategy, strategies, settings, host, configuration.port)
                    }
                    val siteChecker = SiteCheckUtils(host, configuration.port)
                    siteChecker.checkSitesAsync(
                        sites = settings.sites,
                        requestsCount = settings.requestsCount,
                        requestTimeout = settings.requestTimeout,
                        concurrentRequests = settings.requestLimit,
                        retrySingleFailure = !settings.tiktok && !settings.quick && !settings.recheck,
                        onSiteChecked = { result ->
                            withContext(Dispatchers.Main.immediate) {
                                // One point per reachable site keeps the score comparable
                                // (e.g. "30/32") no matter how many attempts were made.
                                strategy.currentProgress += 1
                                if (result.successCount > 0) strategy.successCount += 1
                                strategy.siteResults.add(result)
                                publish(strategies)
                            }
                        }
                    )
                    if (settings.tiktok && strategy.successCount == 0) {
                        val control = siteChecker.checkSitesAsync(
                            sites = listOf("https://speed.cloudflare.com/__down?bytes=0"),
                            requestsCount = 1,
                            requestTimeout = settings.requestTimeout,
                            retrySingleFailure = false,
                        ).single()
                        strategy.controlResult = control
                    } else if (!settings.tiktok && settings.appPackages.isNotEmpty()) {
                        checkApps(strategy, strategies, settings, host, configuration.port)
                    }
                    true
                }
                try {
                    select {
                        engineExit.onAwait { false }
                        check.onAwait { it }
                    }
                } finally {
                    engineExit.cancel()
                    check.cancel()
                }
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (state.value.isStopping) throw CancellationException("Proxy test stopped")
            Log.e(TAG, "Proxy test engine failed", e)
            Toast.makeText(this, getString(R.string.failed_to_start, Sender.Proxy.name), Toast.LENGTH_SHORT).show()
            false
        }
    }

    /**
     * Deep-checks whitelisted apps through the same candidate engine. App results are
     * weighted higher than sites when the best strategy is picked.
     */
    private suspend fun checkApps(
        strategy: StrategyResult,
        strategies: List<StrategyResult>,
        settings: TestSettings,
        host: String,
        port: Int,
    ) {
        strategy.appMaxPoints = settings.appPackages.size * AppCheckStatus.WORKING.points
        val checker = AppCheckUtils(
            proxyIp = host,
            proxyPort = port,
            timeoutMs = if (settings.tiktok) (settings.requestTimeout * 1000).toInt() else APP_CHECK_TIMEOUT_MS,
            retryFailed = false,
            // Markers live near the top of the page, 128 KB is plenty and saves traffic.
            bodyLimitBytes = APP_CHECK_BODY_BYTES,
        )
        checker.checkApps(settings.appPackages, concurrency = if (settings.tiktok) 1 else APP_CHECK_CONCURRENCY) { result ->
            val status = when (result.status) {
                AppCheckUtils.Status.WORKING -> AppCheckStatus.WORKING
                AppCheckUtils.Status.PARTIAL -> AppCheckStatus.PARTIAL
                AppCheckUtils.Status.FAILED -> AppCheckStatus.FAILED
            }
            // Resolve the label outside the main thread and share one lookup per app.
            val label = appLabel(result.packageName)
            withContext(Dispatchers.Main.immediate) {
                strategy.appPoints += status.points
                strategy.addAppResult(
                    AppCheckResult(
                        packageName = result.packageName,
                        appName = label,
                        status = status,
                        latencyMs = result.latencyMs,
                        deep = result.deep,
                    )
                )
                publish(strategies)
            }
        }
    }

    private val appLabels = mutableMapOf<String, String>()

    private fun appLabel(packageName: String): String = synchronized(appLabels) {
        appLabels.getOrPut(packageName) {
            try {
                val info = packageManager.getApplicationInfo(packageName, 0)
                packageManager.getApplicationLabel(info).toString()
            } catch (_: Exception) {
                packageName
            }
        }
    }

    private suspend fun startEngine(configuration: Configuration): NativeEngine {
        if (state.value.isStopping) throw CancellationException("Proxy test stopped")
        val current = NativeEngine(applicationContext, Mode.Proxy, foreground = false)
        engine = current
        current.start(configuration)
        return current
    }

    private suspend fun stopEngine(): Boolean = withContext(NonCancellable) {
        engineMutex.withLock {
            val current = engine ?: return@withLock true
            try {
                current.stop()
                true
            } catch (e: Exception) {
                Log.e(TAG, "Test proxy shutdown failed", e)
                runCatching { current.abort() }
                false
            } finally {
                engine = null
            }
        }
    }

    private fun loadSettings(auto: Boolean, tiktok: Boolean, plan: RecheckPlan?): TestSettings {
        val prefs = getPreferences()
        val userCommands = prefs.getBoolean("byedpi_proxytest_usercommands", false)
        val sniValue = prefs.getStringNotNull("byedpi_proxytest_sni", "google.com")
        val content = if (plan != null) ""
        else if (userCommands) prefs.getStringNotNull("byedpi_proxytest_commands", "")
        else assets.open("proxytest_strategies.list").bufferedReader().use { it.readText() }
        val lines = content.replace("{sni}", "\"${sniValue}\"").lines().map { it.trim() }.filter { it.isNotEmpty() }
        val targets = if (tiktok) CheckTargets(emptyList(), emptyList()) else CheckTargets.read(this)
        val quick = plan == null && targets.quick && !auto && !tiktok
        val commands = when {
            plan != null -> plan.commands
            auto || tiktok -> AutoTuneUtils.candidates(this, lines)
            quick && !userCommands -> AutoTuneUtils.candidates(this, lines).take(6)
            quick -> lines.distinct().take(6)
            else -> lines.distinct()
        }
        val host = prefs.getStringNotNull("byedpi_proxy_ip", "127.0.0.1")
        val port = prefs.getIntStringNotNull("byedpi_proxy_port", 1080)
        val delaySec = prefs.getIntStringNotNull("byedpi_proxytest_delay", 0).coerceAtLeast(0)
        val requestsCount = prefs.getIntStringNotNull("byedpi_proxytest_requests", 1).coerceAtLeast(1)
        val requestTimeout = prefs.getLongStringNotNull("byedpi_proxytest_timeout", 5).coerceIn(1L, 60L)
        val requestLimit = prefs.getIntStringNotNull("byedpi_proxytest_limit", 20).coerceAtLeast(1)
        if (plan == null && targets.urls.isEmpty() && !tiktok) DomainListUtils.syncLists(this)
        val sites = plan?.sites ?: if (targets.urls.isNotEmpty()) targets.urls else if (tiktok) {
            assets.open("proxytest_tiktok.sites").bufferedReader().useLines { lines ->
                lines.map(String::trim).filter { it.isNotEmpty() }.distinct().toList()
            }
        } else DomainListUtils.getActiveDomains(this).toList()
        val appPackages = when {
            tiktok -> AppCheckProfiles.tiktokPackages.filter { packageName ->
                runCatching { packageManager.getApplicationInfo(packageName, 0) }.isSuccess
            }.ifEmpty { listOf("com.zhiliaoapp.musically") }
            targets.urls.isNotEmpty() -> emptyList() // App URLs are already in the site pass.
            auto -> whitelistedApps()
            else -> emptyList()
        }
        return TestSettings(
            if (auto && targets.urls.isEmpty()) AutoTuneUtils.sampleSites(sites) else sites,
            commands, host, port, delaySec.coerceAtMost(30),
            when {
                plan != null -> RecheckPlan.REQUESTS
                auto || tiktok || quick -> 1
                else -> requestsCount.coerceAtMost(20)
            },
            if (tiktok) 7L else requestTimeout,
            if (tiktok) 2 else requestLimit.coerceAtMost(if (auto) 8 else 50),
            appPackages, tiktok, quick, ipv6 = prefs.getBoolean("ipv6_enable", false), recheck = plan != null,
        )
    }

    /** Apps that ByeDPI processes (whitelist) are checked with every auto candidate. */
    private fun whitelistedApps(): List<String> {
        val prefs = getPreferences()
        if (prefs.getStringNotNull("applist_type", "blacklist") != "whitelist") return emptyList()
        return prefs.getStringSet("selected_apps", emptySet())
            .orEmpty()
            .filter { it != packageName }
            .sorted()
            .take(MAX_AUTO_APPS)
    }

    private fun resetStrategyResult(strategy: StrategyResult, settings: TestSettings) {
        strategy.successCount = 0
        strategy.currentProgress = 0
        strategy.siteResults.clear()
        strategy.siteResults.addAll(settings.sites.map { SiteResult(it, 0, settings.requestsCount, attempts = emptyList()) })
        strategy.clearAppResults()
        strategy.appPoints = 0
        strategy.appMaxPoints = 0
    }

    /**
     * Re-runs the best automatic candidate before applying it. A single lucky pass should not
     * silently replace a working bypass; the second pass uses at least two attempts per site.
     */
    private suspend fun verifyCandidate(
        best: StrategyResult, strategies: MutableList<StrategyResult>, settings: TestSettings
    ): Boolean {

        val configuration = try {
            testConfiguration(this, best.command, settings.host, settings.port, settings.ipv6)
        } catch (e: Exception) {
            Log.e(TAG, "Cannot prepare strategy verification", e)
            return false
        }

        val verifySettings = settings.copy(
            requestsCount = maxOf(2, settings.requestsCount),
            requestTimeout = if (settings.tiktok) 12L else settings.requestTimeout,
        )
        best.verificationAttempted = true
        best.timeoutSec = verifySettings.requestTimeout
        val firstScore = best.verifiedPercentage
        best.controlResult = null
        resetStrategyResult(best, verifySettings)
        best.isCompleted = false
        publish(strategies)
        val verified = checkStrategy(best, strategies, configuration, verifySettings)
        if (!verified) {
            best.engineError = "VERIFICATION_PROXY_STOPPED"
            if (best.siteResults.isEmpty()) resetStrategyResult(best, settings)
        }
        best.isCompleted = true
        best.confirmed = verified && AutoTuneUtils.confirmed(firstScore, best)
        publish(strategies)
        saveResults(strategies)
        check(stopEngine()) { "Unable to stop verification proxy" }
        return best.confirmed
    }

    private fun applyTikTok(strategy: StrategyResult?): Boolean {
        if (strategy == null) {
            Toast.makeText(this, R.string.tiktok_strategy_not_found, Toast.LENGTH_LONG).show()
            return false
        }
        val prefs = getPreferences()
        val selected = prefs.getStringSet("selected_apps", emptySet()).orEmpty()
        prefs.edit(commit = true) {
            putBoolean("byedpi_enable_cmd_settings", true)
            putString("byedpi_cmd_args", strategy.command)
            when (prefs.getString("applist_type", "disable")) {
                "blacklist" -> putStringSet("selected_apps", selected - AppCheckProfiles.tiktokPackages)
                "whitelist" -> {
                    val installed = AppCheckProfiles.tiktokPackages.filter {
                        runCatching { packageManager.getApplicationInfo(it, 0) }.isSuccess
                    }
                    putStringSet("selected_apps", selected + installed)
                }
            }
        }
        HistoryUtils(this).addCommand(strategy.command)
        Toast.makeText(this, R.string.tiktok_strategy_applied, Toast.LENGTH_LONG).show()
        return true
    }

    private fun finishAuto(candidate: StrategyResult?, key: String, apply: Boolean) {
        val app = applicationContext
        val best = candidate?.takeIf { apply && it.confirmed }
        if (best != null) {
            app.getPreferences().edit(commit = true) {
                putBoolean("byedpi_enable_cmd_settings", true)
                putString("byedpi_cmd_args", best.command)
            }
            HistoryUtils(app).addCommand(best.command)
            AutoTuneUtils.saveProfile(app, key, best.command)
            Toast.makeText(app, R.string.auto_strategy_switched, Toast.LENGTH_LONG).show()
        } else if (apply) {
            Toast.makeText(app, R.string.auto_strategy_not_found, Toast.LENGTH_LONG).show()
        }
        HealthMonitor.onTuneFinished(best != null)
    }

    private fun snapshot(strategies: List<StrategyResult>): List<StrategyResult> =
        strategies.map {
            it.copy(
                siteResults = it.siteResults.toMutableList(),
                appResults = it.appList.toMutableList(),
            )
        }

    private suspend fun saveResults(strategies: List<StrategyResult>) {
        val results = snapshot(strategies)
        withContext(Dispatchers.IO) {
            synchronized(resultsLock) {
                val file = AtomicFile(File(filesDir, RESULTS_FILE))
                val output = file.startWrite()
                try {
                    output.write(gson.toJson(results).toByteArray(Charsets.UTF_8))
                    file.finishWrite(output)
                } catch (e: Exception) {
                    file.failWrite(output)
                    throw e
                }
            }
        }
    }

    private fun publish(strategies: List<StrategyResult>, currentStrategy: Int = state.value.currentStrategy) {
        mutableState.value = state.value.copy(isLoaded = true, strategies = snapshot(strategies), currentStrategy = currentStrategy)
        val completed = strategies.count { it.isCompleted }
        if (!destroyed && (notifiedStrategy != currentStrategy || notifiedCompleted != completed)) {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIFICATION_ID, notification())
            notifiedStrategy = currentStrategy
            notifiedCompleted = completed
        }
    }

    private fun notification(): Notification {
        val value = state.value
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.title_test))
            .setContentText(getString(R.string.test_process, value.currentStrategy, value.strategies.size))
            .setProgress(value.strategies.size, value.strategies.count { it.isCompleted }, value.currentStrategy == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, TestActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .addAction(0, getString(R.string.test_stop), PendingIntent.getService(this, 0,
                Intent(this, TestService::class.java).setAction(STOP_ACTION), PendingIntent.FLAG_IMMUTABLE))
            .build()
    }

    private fun startForeground() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification())
        }
        notifiedStrategy = state.value.currentStrategy
        notifiedCompleted = state.value.strategies.count { it.isCompleted }
    }
}
