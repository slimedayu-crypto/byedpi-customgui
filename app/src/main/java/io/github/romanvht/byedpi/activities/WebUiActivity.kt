package io.github.romanvht.byedpi.activities

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.util.Log
import android.view.ViewGroup
import io.github.romanvht.byedpi.ui.chooseTargets
import io.github.romanvht.byedpi.ui.confirmTikTokTest
import io.github.romanvht.byedpi.ui.summary
import io.github.romanvht.byedpi.utility.CheckTargets
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import io.github.romanvht.byedpi.services.HealthMonitor
import io.github.romanvht.byedpi.utility.getProxyIpAndPort
import io.github.romanvht.byedpi.utility.effectiveVpnDns
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.edit
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.romanvht.byedpi.BuildConfig
import io.github.romanvht.byedpi.R
import io.github.romanvht.byedpi.data.*
import io.github.romanvht.byedpi.services.appStatus
import io.github.romanvht.byedpi.services.ServiceManager
import io.github.romanvht.byedpi.services.TestService
import io.github.romanvht.byedpi.utility.AppStyles
import io.github.romanvht.byedpi.utility.AutoTuneUtils
import io.github.romanvht.byedpi.utility.HistoryUtils
import io.github.romanvht.byedpi.utility.PermissionUtils
import io.github.romanvht.byedpi.utility.SettingsUtils
import io.github.romanvht.byedpi.utility.ThemeFx
import io.github.romanvht.byedpi.utility.getCmdArgs
import io.github.romanvht.byedpi.utility.getPreferences
import io.github.romanvht.byedpi.utility.getStringNotNull
import io.github.romanvht.byedpi.utility.mode
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * HTML/CSS presentation layer. All four main tabs live inside one WebView and talk to Android
 * through [Bridge]; heavier sub-screens (editors, domain lists, strategy testing) stay native.
 */
class WebUiActivity : AppCompatActivity() {
    private var webView: WebView? = null
    private var receiverRegistered = false
    private var pageReady = false
    private var lastStatePush = 0L
    private val refreshPage = Runnable {
        val view = webView ?: return@Runnable
        lastStatePush = android.os.SystemClock.elapsedRealtime()
        val json = JSONObject.quote(buildState().toString())
        view.evaluateJavascript("window.UI && UI.refresh($json)", null)
    }
    private lateinit var historyUtils: HistoryUtils
    private val appIconCache = android.util.LruCache<String, String>(96)

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key != "webui_tab") pushState()
    }

    private val vpnRegister =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (it.resultCode == RESULT_OK) {
                ServiceManager.start(this, Mode.VPN)
            } else {
                Toast.makeText(this, R.string.vpn_permission_denied, Toast.LENGTH_SHORT).show()
            }
            pushState()
        }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                STARTED_BROADCAST, STOPPED_BROADCAST, FAILED_BROADCAST -> pushState()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        val prefs = getPreferences()
        SettingsUtils.setLang(prefs.getStringNotNull("language", "system"))
        super.onCreate(savedInstanceState)
        if (!prefs.contains(PREF_NATIVE_INTERFACE)) {
            showInterfaceChoice(prefs)
            return
        }
        if (prefs.getBoolean(PREF_NATIVE_INTERFACE, false)) {
            openNativeInterface()
            return
        }
        historyUtils = HistoryUtils(this)

        val themeName = getPreferences().getStringNotNull("app_theme", "system")
        SettingsUtils.setTheme(themeName)
        AppStyles.overlay(themeName)?.let { theme.applyStyle(it, true) }

        // A transparent WebView forces the whole window into alpha compositing,
        // which makes Chromium's raster/scroll noticeably slower. Use the
        // theme's window background instead.
        val bgValue = android.util.TypedValue()
        theme.resolveAttribute(android.R.attr.colorBackground, bgValue, true)
        val windowBg = if (bgValue.resourceId != 0) {
            androidx.core.content.ContextCompat.getColor(this, bgValue.resourceId)
        } else bgValue.data

        val view = try {
            WebView(this)
        } catch (error: RuntimeException) {
            Log.w(TAG, "Unable to initialize WebView", error)
            openNativeInterface()
            return
        }
        webView = view
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            openNativeInterface()
            return
        }
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this)).build()
        val bridge = Bridge()
        WebViewCompat.addWebMessageListener(view, "Native", setOf(ORIGIN)) { source, message, origin, mainFrame, _ ->
            if (source === webView && mainFrame && origin.toString().trimEnd('/') == ORIGIN && source.url == HOME_URL) {
                message.data?.let { bridge.receive(it) }
            }
        }
        view.apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(windowBg)
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.blockNetworkLoads = true
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): android.webkit.WebResourceResponse? =
                    loader.shouldInterceptRequest(request.url)
                        ?: android.webkit.WebResourceResponse("text/plain", "UTF-8", null)

                override fun onPageFinished(view: WebView, url: String?) {
                    if (view !== webView || url != HOME_URL) return
                    view.evaluateJavascript("Boolean(window.UI && UI.ready)") { result ->
                        if (view !== webView) return@evaluateJavascript
                        if (result != "true") {
                            Log.w(TAG, "Web UI did not start")
                            openNativeInterface()
                            return@evaluateJavascript
                        }
                        if (!pageReady) {
                            pageReady = true
                            initializeConnection()
                        }
                        pushState()
                        pushTune(TestService.state.value)
                    }
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: WebResourceError
                ) {
                    if (request.isForMainFrame) handlePageError(view, request.url.toString())
                }

                @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
                override fun onReceivedError(
                    view: WebView,
                    errorCode: Int,
                    description: String?,
                    failingUrl: String?
                ) {
                    handlePageError(view, failingUrl)
                }

                @RequiresApi(Build.VERSION_CODES.O)
                override fun onRenderProcessGone(
                    view: WebView,
                    detail: RenderProcessGoneDetail
                ): Boolean {
                    if (view !== webView) return false
                    Log.w(TAG, "WebView renderer exited (crashed: ${detail.didCrash()})")
                    openNativeInterface()
                    return true
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest
                ): Boolean {
                    if (request.isForMainFrame && request.hasGesture()) openExternalUrl(request.url)
                    return true
                }

                @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
                override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                    openExternalUrl(Uri.parse(url))
                    return true
                }
            }
        }

        setContentView(view)
        view.loadUrl(HOME_URL)

        lifecycleScope.launch {
            TestService.loadResults(this@WebUiActivity)
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                TestService.state.collect { pushTune(it) }
            }
        }

        val systemDark = resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val dark = if (themeName == "system") systemDark else themeName !in LIGHT_UI_THEMES
        val systemBackground = if (dark) "#101513" else "#f2f4ed"
        WindowCompat.getInsetsController(window, window.decorView)
            .isAppearanceLightStatusBars = !dark
        window.statusBarColor = Color.parseColor(THEME_BG[themeName] ?: systemBackground)

        val filter = IntentFilter().apply {
            addAction(STARTED_BROADCAST)
            addAction(STOPPED_BROADCAST)
            addAction(FAILED_BROADCAST)
        }
        androidx.core.content.ContextCompat.registerReceiver(this, receiver, filter,
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val activeView = webView ?: return
                activeView.evaluateJavascript(
                    "(function(){if(window.UI&&window.UI.back())return '1';return '0';})()"
                ) { result ->
                    if (activeView === webView && result != "\"1\"") {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })
    }

    private fun showInterfaceChoice(prefs: SharedPreferences) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.interface_choice_title)
            .setMessage(R.string.interface_choice_summary)
            .setPositiveButton(R.string.interface_web) { _, _ ->
                prefs.edit { putBoolean(PREF_NATIVE_INTERFACE, false) }
                recreate()
            }
            .setNegativeButton(R.string.interface_native) { _, _ ->
                prefs.edit { putBoolean(PREF_NATIVE_INTERFACE, true) }
                openNativeInterface()
            }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun initializeConnection() {
        if (!PermissionUtils.hasNotificationPermission(this)) {
            PermissionUtils.requestNotificationPermission(this, 1)
        }

        if (!TestService.isRunning && getPreferences().getBoolean("auto_connect", false) &&
            appStatus.first != AppStatus.Running
        ) {
            startService()
        }
    }

    override fun onResume() {
        super.onResume()
        if (webView == null) return
        ServiceManager.refresh(this)
        getPreferences().registerOnSharedPreferenceChangeListener(prefsListener)
        pushState()
    }

    override fun onPause() {
        super.onPause()
        getPreferences().unregisterOnSharedPreferenceChangeListener(prefsListener)
    }

    override fun onDestroy() {
        if (receiverRegistered) unregisterReceiver(receiver)
        destroyWebView()
        super.onDestroy()
    }

    private fun handlePageError(view: WebView, url: String?) {
        if (view !== webView || url != HOME_URL) return
        Log.w(TAG, "Unable to load the bundled web UI")
        openNativeInterface()
    }

    private fun openNativeInterface() {
        destroyWebView()
        if (isFinishing || isDestroyed) return
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
        finish()
    }

    private fun destroyWebView() {
        val view = webView ?: return
        webView = null
        pageReady = false
        view.removeCallbacks(refreshPage)
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroy()
    }

    private fun openExternalUrl(uri: Uri) {
        if (uri.scheme == "https" || uri.scheme == "http") {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
        }
    }

    private fun pushState() {
        runOnUiThread {
            val view = webView ?: return@runOnUiThread
            if (!pageReady) return@runOnUiThread
            val elapsed = android.os.SystemClock.elapsedRealtime() - lastStatePush
            view.removeCallbacks(refreshPage)
            if (elapsed < 120L) view.postDelayed(refreshPage, 120L - elapsed)
            else refreshPage.run()
        }
    }

    private fun restartIfRunning() {
        if (appStatus.first == AppStatus.Running) {
            ServiceManager.restart(this, getPreferences().mode())
        }
    }

    private fun startService() {
        if (TestService.isRunning) {
            Toast.makeText(this, R.string.test_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        if (getPreferences().mode() == Mode.VPN) {
            val prepare = VpnService.prepare(this)
            if (prepare != null) vpnRegister.launch(prepare)
            else ServiceManager.start(this, Mode.VPN)
        } else {
            ServiceManager.start(this, Mode.Proxy)
        }
    }

    private val builtinCommands: List<String> by lazy {
        AutoTuneUtils.lightCommands(this) + runCatching {
            assets.open("proxytest_strategies.list").bufferedReader().use { it.readText() }
        }.getOrDefault("").lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toList()
    }
    private var appLabelCache: List<Pair<String, String>>? = null

    private fun buildState(): JSONObject {
        val prefs = getPreferences()
        val (status, runMode) = appStatus
        val running = status == AppStatus.Running
        val mode = prefs.mode()
        val cmd = prefs.getCmdArgs()
        val pinned = historyUtils.getPinnedHistory()
        val candidates = LinkedHashMap<String, Pair<String, String>>()
        pinned.forEach { candidates.getOrPut(normCmd(it.text)) { it.text to it.name.orEmpty() } }
        builtinCommands.forEach { candidates.getOrPut(normCmd(it)) { it to "" } }
        val live = TestService.state.value.strategies.filter { it.totalRequests > 0 }
        val extras = live.asReversed()
            .filterNot { candidates.containsKey(normCmd(it.command)) }
            .distinctBy { normCmd(it.command) }
            .map { it.command to "" }
        val allCommands = extras + candidates.values
        val cmdKey = normCmd(cmd)
        val matched = pinned.firstOrNull { normCmd(it.text) == cmdKey }
        val resultByCmd = live.associateBy { normCmd(it.command) }
        val bestResult = live.filter { it.isCompleted && it.engineError == null }.maxWithOrNull(StrategyResult.qualityOrder)
        val networkKey = AutoTuneUtils.networkKey(this)
        val networkLabel = when {
            networkKey.startsWith("wifi") -> "Wi-Fi"
            networkKey.startsWith("cell") -> "Mobile"
            networkKey == "ethernet" -> "Ethernet"
            else -> "Сеть"
        }

        return JSONObject().apply {
            put("theme", prefs.getStringNotNull("app_theme", "system"))
            put("tab", prefs.getStringNotNull("webui_tab", "home"))
            put("running", running)
            put("mode", mode.name.lowercase())
            put("runMode", runMode.name.lowercase())
            val (host, port) = prefs.getProxyIpAndPort()
            put("proxy", if (host.contains(':')) "[$host]:$port" else "$host:$port")
            put("targets", CheckTargets.read(this@WebUiActivity).summary())
            put("recheckCount", TestService.recheckCount(this@WebUiActivity))
            put("network", networkLabel)
            put("strategyCmd", cmd)
            put("command", cmd)
            put("strategyName", matched?.name.orEmpty())
            put("cmdEnabled", prefs.getBoolean("byedpi_enable_cmd_settings", true))
            put("animations", ThemeFx.enabled(this@WebUiActivity))
            put("dnsIp", prefs.effectiveVpnDns())
            put("ipv6", prefs.getBoolean("ipv6_enable", false))
            put("autoStrategy", prefs.getBoolean("auto_strategy_enable", false))
            put("autoConnect", prefs.getBoolean("auto_connect", false))
            put("autoStart", prefs.getBoolean("autostart", false))
            put("filterMode", prefs.getStringNotNull("applist_type", "disable"))
            val selectedApps = prefs.getStringSet("selected_apps", emptySet()).orEmpty()
            put("selectedCount", selectedApps.size)
            put("selectedApps", JSONArray(selectedApps))
            put("version", BuildConfig.VERSION_NAME)
            put("strategies", JSONArray().apply {
                allCommands.forEach { pair ->
                    val r = resultByCmd[normCmd(pair.first)]
                    val score = r?.displayScore ?: 0
                    val total = r?.displayTotal ?: 0
                    val done = when {
                        r == null -> 0
                        r.isCompleted || r.usesAttemptScore -> r.displayTotal
                        else -> r.currentProgress
                    }
                    put(JSONObject().apply {
                        put("name", pair.second)
                        put("cmd", pair.first)
                        put("score", score)
                        put("total", total)
                        put("done", done)
                        put("percent", if (done > 0) score * 100 / done else 0)
                        put("latency", r?.responseLatencyMs)
                        put("reliable", r?.reliablePercentage)
                        put("cost", r?.latencyCostMs)
                        put("verification", r?.verificationStatus)
                        put("attemptScore", r?.usesAttemptScore == true)
                        put("error", r?.engineError)
                        put("tested", r != null)
                        put("completed", r?.isCompleted == true)
                    })
                }
            })
            put("best", JSONObject().apply {
                put("cmd", bestResult?.command.orEmpty())
                put("score", bestResult?.displayScore ?: 0)
                put("total", bestResult?.displayTotal ?: 0)
                put("percent", bestResult?.displayPercent ?: 0)
                put("attemptScore", bestResult?.usesAttemptScore == true)
                put("verification", bestResult?.verificationStatus)
                put("reachable", bestResult?.successCount ?: 0)
                put("latency", bestResult?.responseLatencyMs)
            })
        }
    }

    private fun appsJson(): String = JSONArray().apply {
        queryApps().forEach { (label, pkg) ->
            put(JSONObject().put("label", label).put("pkg", pkg))
        }
    }.toString()

    /** Small cached data-URI icon so the HTML list looks like a real launcher. */
    private fun iconData(pkg: String): String {
        appIconCache.get(pkg)?.let { return it }
        val encoded = runCatching {
            val size = 64
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val drawable = packageManager.getApplicationIcon(pkg)
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)
            val stream = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.WEBP, 70, stream)
            bitmap.recycle()
            "data:image/webp;base64," + Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
        }.getOrDefault("")
        appIconCache.put(pkg, encoded)
        return encoded
    }

    private fun pushTune(state: TestState) {
        val view = webView ?: return
        if (!pageReady) return
        val payload = JSONObject.quote(buildTune(state).toString())
        view.evaluateJavascript("window.UI && UI.tune($payload)", null)
    }

    private fun buildTune(state: TestState): JSONObject {
        val completed = state.strategies.filter { it.isCompleted && it.totalRequests > 0 && it.engineError == null }
        val best = completed.maxWithOrNull(StrategyResult.qualityOrder)
        return JSONObject().apply {
            put("loaded", state.isLoaded)
            put("running", state.isRunning)
            put("stopping", state.isStopping)
            put("failed", state.failed)
            put("interrupted", state.wasInterrupted)
            put("current", state.currentStrategy)
            put("total", state.planned ?: state.strategies.size)
            put("finishedCount", state.finishedCount)
            put("bestCommand", best?.command.orEmpty())
            put("bestScore", best?.displayScore ?: 0)
            put("bestTotal", best?.displayTotal ?: 0)
            put("bestReachable", best?.successCount ?: 0)
            put("bestLatency", best?.responseLatencyMs)
            put("bestVerification", best?.verificationStatus)
            put("bestAttemptScore", best?.usesAttemptScore == true)
            put("strategies", JSONArray().apply {
                state.strategies.forEach { result ->
                    val done = when {
                        result.isCompleted || result.usesAttemptScore -> result.displayTotal
                        else -> result.currentProgress
                    }
                    put(JSONObject().apply {
                        put("cmd", result.command)
                        put("success", result.displayScore)
                        put("total", result.displayTotal)
                        put("done", done)
                        put("percent", if (done > 0) result.displayScore * 100 / done else 0)
                        put("attemptScore", result.usesAttemptScore)
                        put("verification", result.verificationStatus)
                        put("error", result.engineError)
                        put("completed", result.isCompleted)
                        put("progress", result.currentProgress)
                        put("latency", result.responseLatencyMs)
                        put("reliable", result.reliablePercentage)
                        put("cost", result.latencyCostMs)
                    })
                }
            })
        }
    }

    /** Command strings come from different sources; compare them whitespace-insensitively. */
    private fun normCmd(cmd: String): String = cmd.trim().replace(COMMAND_WHITESPACE, " ")

    private fun queryApps(): List<Pair<String, String>> {
        // PackageManager lookups are expensive on cold cache; the installed app
        // list does not change while the screen is open, so keep it around.
        val cached = appLabelCache ?: run {
            val pm = packageManager
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val list = pm.queryIntentActivities(launcherIntent, 0)
                .asSequence()
                .mapNotNull { it.activityInfo?.packageName }
                .distinct()
                .filter { it != packageName }
                .map { pkg ->
                    val label = runCatching {
                        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                    }.getOrDefault(pkg)
                    label to pkg
                }
                .sortedBy { it.first.lowercase() }
                .toList()
            appLabelCache = list
            list
        }
        return cached
    }

    private inner class Bridge {
        fun receive(raw: String) {
            if (raw.length > 256 * 1024) return
            try {
                val args = JSONArray(raw)
                val a = args.optString(1)
                val b = args.optString(2)
                when (args.getString(0)) {
                    "state" -> pushState()
                    "toggle" -> toggle()
                    "setPref" -> setPref(a, b)
                    "setTab" -> setTab(a)
                    "applyStrategy", "setCmd" -> if (a.isNotBlank() && a.length <= 16384) applyStrategy(a.trim())
                    "clipboard" -> webView?.evaluateJavascript("UI.paste(${JSONObject.quote(clipboard())})", null)
                    "requestApps" -> requestApps()
                    "requestIcons" -> requestIcons(a)
                    "setApps" -> setApps(a, b)
                    "startTune" -> startTune()
                    "recheckBest" -> runOnUiThread { TestService.recheck(this@WebUiActivity) }
                    "startTikTokTune" -> startTikTokTune()
                    "copyTestLog" -> copyTestLog()
                    "stopTune" -> stopTune()
                    "open" -> open(a)
                    "openUrl" -> openUrl(a)
                    "toast" -> toast(a.take(256))
                }
            } catch (error: Exception) {
                Log.w(TAG, "Invalid UI request", error)
            }
        }

        fun toggle() {
            runOnUiThread {
                when (appStatus.first) {
                    AppStatus.Running -> ServiceManager.stop()
                    AppStatus.Halted -> startService()
                }
            }
        }

        fun setPref(key: String, value: String) {
            runOnUiThread {
                val prefs = getPreferences()
                when (key) {
                    "ipv6", "ipv6_enable" -> {
                        if (TestService.isRunning) {
                            toast(getString(R.string.test_unavailable))
                            pushState()
                            return@runOnUiThread
                        }
                        val enabled = value.toBoolean()
                        if (enabled == prefs.getBoolean("ipv6_enable", false)) return@runOnUiThread
                        prefs.edit {
                            putBoolean("ipv6_enable", enabled)
                            remove("ipv6")
                        }
                        restartIfRunning()
                    }
                    "auto_strategy_enable" -> {
                        prefs.edit { putBoolean(key, value.toBoolean()) }
                        HealthMonitor.refresh(this@WebUiActivity)
                    }
                    "auto_connect", "autostart",
                    "byedpi_enable_cmd_settings" ->
                        prefs.edit { putBoolean(key, value.toBoolean()) }
                    "theme_animations" -> prefs.edit { putBoolean(ThemeFx.KEY_ANIMATIONS, value.toBoolean()) }
                    "app_theme" -> {
                        if (value == prefs.getStringNotNull("app_theme", "system")) return@runOnUiThread
                        prefs.edit { putString("app_theme", value) }
                        SettingsUtils.setTheme(value)
                        if (AppCompatDelegate.getDefaultNightMode() ==
                            AppStyles.nightMode(value) ?: AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                        ) {
                            recreate()
                        }
                    }
                    "byedpi_mode" -> {
                        if (value !in setOf("vpn", "proxy") || value == prefs.mode().name.lowercase()) return@runOnUiThread
                        if (TestService.isRunning) return@runOnUiThread
                        prefs.edit { putString(key, value) }
                        if (appStatus.first == AppStatus.Running) {
                            startService()
                        }
                    }
                    "dns_ip" -> {
                        if (value.isNotBlank() && !io.github.romanvht.byedpi.utility.checkNotLocalIp(value)) {
                            toast("Проверьте адрес DNS")
                            return@runOnUiThread
                        }
                        prefs.edit { putString(key, value) }
                        restartIfRunning()
                    }
                }
                pushState()
            }
        }

        fun setTab(tab: String) {
            getPreferences().edit { putString("webui_tab", tab) }
        }

        fun applyStrategy(cmd: String) {
            runOnUiThread {
                getPreferences().edit {
                    putBoolean("byedpi_enable_cmd_settings", true)
                    putString("byedpi_cmd_args", cmd)
                }
                historyUtils.addCommand(cmd)
                if (appStatus.first == AppStatus.Running) {
                    ServiceManager.restart(this@WebUiActivity, getPreferences().mode())
                }
                pushState()
            }
        }

        fun clipboard(): String {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = cm.primaryClip ?: return ""
            if (clip.itemCount == 0) return ""
            return clip.getItemAt(0).coerceToText(this@WebUiActivity).toString()
        }

        fun requestApps() {
            lifecycleScope.launch {
                val json = withContext(Dispatchers.IO) {
                    runCatching(::appsJson).getOrElse {
                        Log.w(TAG, "Unable to list installed apps", it)
                        "[]"
                    }
                }
                webView?.evaluateJavascript("window.UI && UI.apps(${JSONObject.quote(json)})", null)
            }
        }

        fun requestIcons(packagesJson: String) {
            lifecycleScope.launch {
                val json = withContext(Dispatchers.IO) {
                    val packages = JSONArray(packagesJson)
                    JSONObject().apply {
                        for (index in 0 until minOf(packages.length(), 8)) {
                            val pkg = packages.getString(index)
                            put(pkg, iconData(pkg))
                        }
                    }.toString()
                }
                webView?.evaluateJavascript("window.UI && UI.icons(${JSONObject.quote(json)})", null)
            }
        }

        fun setApps(json: String, mode: String) {
            runOnUiThread {
                val array = JSONArray(json)
                val selected = mutableSetOf<String>()
                for (i in 0 until array.length()) selected.add(array.getString(i))
                selected.remove(packageName)
                val filter = when (mode) {
                    "whitelist" -> "whitelist"
                    "blacklist" -> "blacklist"
                    else -> "disable"
                }
                if (filter == "whitelist" && selected.none { pkg ->
                        runCatching { packageManager.getApplicationInfo(pkg, 0) }.isSuccess
                    }) {
                    toast(getString(R.string.app_filter_need_selection))
                    return@runOnUiThread
                }
                val prefs = getPreferences()
                if (filter != prefs.getString("applist_type", "disable") ||
                    selected != prefs.getStringSet("selected_apps", emptySet()).orEmpty()
                ) {
                    prefs.edit {
                        putStringSet("selected_apps", selected)
                        putString("applist_type", filter)
                    }
                    if (appStatus.second == Mode.VPN) restartIfRunning()
                }
                pushState()
            }
        }

        fun startTune() {
            runOnUiThread { if (!TestService.isRunning) TestService.start(this@WebUiActivity) }
        }

        fun startTikTokTune() {
            runOnUiThread { if (!TestService.isRunning) confirmTikTokTest() }
        }

        fun copyTestLog() {
            runOnUiThread {
                io.github.romanvht.byedpi.utility.TestLog.copy(this@WebUiActivity, TestService.state.value)
            }
        }

        fun stopTune() {
            runOnUiThread { if (TestService.isRunning) TestService.stop() }
        }

        fun open(screen: String) {
            runOnUiThread {
                when (screen) {
                    "targets" -> chooseTargets { pushState() }
                    "cmd" -> startActivity(Intent(this@WebUiActivity, SettingsActivity::class.java)
                        .putExtra("open_fragment", "cmd"))
                    "ui" -> startActivity(Intent(this@WebUiActivity, SettingsActivity::class.java)
                        .putExtra("open_fragment", "ui"))
                    "settings" -> startActivity(Intent(this@WebUiActivity, SettingsActivity::class.java))
                    "domains" -> startActivity(Intent(this@WebUiActivity, TestSettingsActivity::class.java)
                        .putExtra("open_fragment", "domain_lists"))
                    "test", "test-details" -> startActivity(Intent(this@WebUiActivity, TestActivity::class.java))
                    "speed" -> startActivity(Intent(this@WebUiActivity, NetworkSpeedActivity::class.java))
                    "appfilter" -> startActivity(Intent(this@WebUiActivity, AppFilterActivity::class.java))
                    "native" -> {
                        getPreferences().edit { putBoolean(PREF_NATIVE_INTERFACE, true) }
                        openNativeInterface()
                    }
                }
            }
        }

        fun openUrl(url: String) {
            runOnUiThread {
                openExternalUrl(Uri.parse(url))
            }
        }

        fun toast(message: String) {
            runOnUiThread { Toast.makeText(this@WebUiActivity, message, Toast.LENGTH_SHORT).show() }
        }
    }

    companion object {
        const val PREF_NATIVE_INTERFACE = "prefer_native_interface"
        private const val TAG = "WebUiActivity"
        private const val ORIGIN = "https://appassets.androidplatform.net"
        private const val HOME_URL = "$ORIGIN/assets/webui/index.html"
        private val COMMAND_WHITESPACE = Regex("\\s+")

        private val LIGHT_UI_THEMES = setOf(
            "light", "minimal", "brutal", "stamp", "metro", "bricks", "doge", "win98"
        )

        private val THEME_BG = mapOf(
            "light" to "#f2f4ed", "dark" to "#101513",
            "minimal" to "#f7f7f8", "terminal" to "#050807", "bento" to "#101114",
            "aurora" to "#0b0b14", "brutal" to "#f4f4f5", "soft" to "#101725",
            "gauge" to "#2a2117", "dotmatrix" to "#050505", "flow" to "#071c1f",
            "orbit" to "#0d1024", "stamp" to "#f3ecdb", "metro" to "#f2f4f7",
            "tuner" to "#241a10", "bricks" to "#fdf6e3", "pixel" to "#0d1424",
            "doge" to "#ffd93b", "win98" to "#008080", "impact" to "#121212",
            "sigma" to "#0f0e0b"
        )
    }
}
