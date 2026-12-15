package io.github.romanvht.byedpi.activities

import io.github.romanvht.byedpi.ui.chooseTargets
import io.github.romanvht.byedpi.ui.confirmTikTokTest
import io.github.romanvht.byedpi.ui.summary
import io.github.romanvht.byedpi.utility.CheckTargets
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.WindowManager
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import io.github.romanvht.byedpi.R
import io.github.romanvht.byedpi.adapters.StrategyResultAdapter
import io.github.romanvht.byedpi.data.AppCheckStatus
import io.github.romanvht.byedpi.data.AppStatus
import io.github.romanvht.byedpi.data.Mode
import io.github.romanvht.byedpi.data.StrategyResult
import io.github.romanvht.byedpi.data.TestState
import io.github.romanvht.byedpi.services.HealthMonitor
import io.github.romanvht.byedpi.services.ServiceManager
import io.github.romanvht.byedpi.services.TestService
import io.github.romanvht.byedpi.services.appStatus
import io.github.romanvht.byedpi.utility.HistoryUtils
import io.github.romanvht.byedpi.utility.getCmdEnable
import io.github.romanvht.byedpi.utility.getPreferences
import io.github.romanvht.byedpi.utility.mode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TestActivity : BaseActivity() {

    private lateinit var strategiesRecyclerView: RecyclerView
    private lateinit var progressTextView: TextView
    private lateinit var testProgressBar: ProgressBar
    private lateinit var summaryTextView: TextView
    private lateinit var disclaimerTextView: TextView
    private lateinit var startStopButton: MaterialButton
    private lateinit var strategyAdapter: StrategyResultAdapter
    private lateinit var cmdHistoryUtils: HistoryUtils

    private val strategies = mutableListOf<StrategyResult>()
    private var renderedRunId = -1L
    private val isTesting: Boolean get() = TestService.isRunning
    private val prefs by lazy { getPreferences() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ServiceManager.refresh(this)
        setContentView(R.layout.activity_proxy_test)
        setupToolbar()
        cmdHistoryUtils = HistoryUtils(this)
        strategiesRecyclerView = findViewById(R.id.strategiesRecyclerView)
        startStopButton = findViewById(R.id.startStopButton)
        progressTextView = findViewById(R.id.progressTextView)
        testProgressBar = findViewById(R.id.testProgressBar)
        summaryTextView = findViewById(R.id.summaryTextView)
        disclaimerTextView = findViewById(R.id.disclaimerTextView)

        strategyAdapter = StrategyResultAdapter(this,
            onApply = { command ->
                addToHistory(command)
            }
        )

        strategiesRecyclerView.layoutManager = LinearLayoutManager(this)
        strategiesRecyclerView.adapter = strategyAdapter

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                TestService.state.collect { state ->
                    renderState(state)
                    if (!state.isLoaded && !state.isRunning) TestService.loadResults(applicationContext)
                }
            }
        }

        val targets = findViewById<TextView>(R.id.checkTargets)
        fun updateTargets() { targets.text = CheckTargets.read(this).summary() }
        updateTargets()
        targets.setOnClickListener {
            chooseTargets {
                updateTargets()
                renderRecheck()
            }
        }
        findViewById<MaterialButton>(R.id.recheckBest).setOnClickListener { TestService.recheck(this) }
        startStopButton.setOnClickListener {
            val current = TestService.state.value
            when {
                current.isStopping -> return@setOnClickListener
                current.isRunning -> TestService.stop()
                ServiceManager.connectionPending.value ->
                    Toast.makeText(this, R.string.test_unavailable, Toast.LENGTH_SHORT).show()
                else -> TestService.start(this)
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!isTesting && appStatus.first == AppStatus.Running) {
                    val intent = Intent(this@TestActivity, MainActivity::class.java)
                    intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    startActivity(intent)
                }
                finish()
            }
        })

        supportActionBar?.setDisplayHomeAsUpEnabled(true)
    }

    override fun onCreateOptionsMenu(menu: Menu?): Boolean {
        menuInflater.inflate(R.menu.menu_test, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_test_tiktok -> {
                if (!TestService.isRunning) confirmTikTokTest()
                true
            }

            R.id.action_copy_log -> {
                copyLog()
                true
            }
            R.id.action_settings -> {
                if (!isTesting) {
                    val intent = Intent(this, TestSettingsActivity::class.java)
                    startActivity(intent)
                } else {
                    Toast.makeText(this, R.string.test_unavailable, Toast.LENGTH_SHORT).show()
                }
                true
            }
            android.R.id.home -> {
                onBackPressedDispatcher.onBackPressed()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun renderRecheck() {
        val count = TestService.recheckCount(this)
        findViewById<MaterialButton>(R.id.recheckBest).apply {
            visibility = if (count > 0) View.VISIBLE else View.GONE
            if (count > 0) text = getString(R.string.recheck_best, count)
        }
    }

    private fun renderState(state: TestState) {
        renderRecheck()
        startStopButton.setText(when {
            state.isStopping -> R.string.test_stopping
            state.isRunning -> R.string.test_stop
            else -> R.string.test_start
        })
        findViewById<View>(R.id.checkTargets).isEnabled = !state.isRunning
        startStopButton.isEnabled = !state.isStopping
        if (state.isRunning) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        progressTextView.text = when {
            state.isRunning && state.currentStrategy > 0 -> getString(R.string.test_process, state.currentStrategy, state.strategies.size)
            state.isRunning -> ""
            state.failed -> getString(R.string.test_proxy_error)
            state.wasInterrupted -> getString(R.string.test_interrupted)
            state.strategies.isNotEmpty() -> getString(R.string.test_complete)
            else -> ""
        }
        disclaimerTextView.visibility = if (!state.isRunning && state.strategies.isEmpty()) View.VISIBLE else View.GONE
        disclaimerTextView.setText(R.string.test_disclaimer)

        if (state.isRunning && state.strategies.isNotEmpty()) {
            testProgressBar.visibility = View.VISIBLE
            testProgressBar.max = state.strategies.size
            testProgressBar.progress = state.currentStrategy
        } else {
            testProgressBar.visibility = View.GONE
        }

        val best = state.strategies
            .filter { it.isCompleted && it.totalRequests > 0 && it.engineError == null }
            .maxWithOrNull(StrategyResult.qualityOrder)
        summaryTextView.visibility = if (!state.isRunning && best != null) View.VISIBLE else View.GONE
        if (best != null) {
            summaryTextView.text = buildString {
                append(getString(R.string.test_best_short, best.displayScore, best.displayTotal, best.displayPercent))
                best.responseLatencyMs?.let { append(" · ").append(getString(R.string.app_check_latency, it)) }
                appendLine()
                if (best.usesAttemptScore) append(getString(R.string.attempts_label))
                else append(getString(R.string.attempts_summary, best.successfulAttempts, best.attemptCount))
                when {
                    best.confirmed -> append(getString(R.string.repeat_pass))
                    best.verificationAttempted -> append(getString(R.string.repeat_fail))
                    best.attemptCount == 1 -> append(getString(R.string.one_sample))
                }
                if (best.appList.isNotEmpty()) {
                    val appsOk = best.appList.count { it.status != AppCheckStatus.FAILED }
                    append(getString(R.string.test_best_apps, appsOk, best.appList.size))
                }
            }
        }

        strategyAdapter.setTestingState(state.isRunning)
        val replace = renderedRunId != state.runId || strategies.map { it.command } != state.strategies.map { it.command }
        val reorder = replace || strategies.indices.any { strategies[it].isCompleted != state.strategies[it].isCompleted }
        if (replace) {
            strategies.clear()
            strategies.addAll(
                state.strategies.map {
                    it.copy(
                        siteResults = it.siteResults.toMutableList(),
                        appResults = it.appList.toMutableList(),
                    )
                }
            )
            renderedRunId = state.runId
        } else {
            strategies.forEachIndexed { index, strategy ->
                val value = state.strategies[index]
                if (strategy.copy(isExpanded = value.isExpanded) != value) {
                    strategy.successCount = value.successCount
                    strategy.totalRequests = value.totalRequests
                    strategy.currentProgress = value.currentProgress
                    strategy.isCompleted = value.isCompleted
                    strategy.siteResults.clear()
                    strategy.siteResults.addAll(value.siteResults)
                    strategy.confirmed = value.confirmed
                    strategy.verificationAttempted = value.verificationAttempted
                    strategy.timeoutSec = value.timeoutSec
                    strategy.controlResult = value.controlResult
                    strategy.engineError = value.engineError
                    strategy.appPoints = value.appPoints
                    strategy.appMaxPoints = value.appMaxPoints
                    strategy.appResults = value.appList.toMutableList()
                    if (!reorder) strategyAdapter.updateStrategy(strategy)
                }
            }
        }
        if (reorder) strategyAdapter.updateStrategies(strategies)
    }

    private fun addToHistory(command: String) {
        if (isTesting || ServiceManager.connectionPending.value) {
            Toast.makeText(this, R.string.test_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        prefs.edit {
            putBoolean("byedpi_enable_cmd_settings", true)
            putString("byedpi_cmd_args", command)
        }
        lifecycleScope.launch(Dispatchers.IO) {
            cmdHistoryUtils.addCommand(command)

            val mode = prefs.mode()

            val toastText = withContext(Dispatchers.Main) {
                if (!isTesting && appStatus.first == AppStatus.Running &&
                    (mode != Mode.VPN || VpnService.prepare(this@TestActivity) == null)) {
                    ServiceManager.restart(this@TestActivity, mode)
                    R.string.service_restart
                } else {
                    R.string.cmd_history_applied
                }
            }

            withContext(Dispatchers.Main) {
                Toast.makeText(this@TestActivity, toastText, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun copyLog() {
        io.github.romanvht.byedpi.utility.TestLog.copy(this, TestService.state.value)
    }
}
