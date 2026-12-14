package io.github.romanvht.byedpi.ui

import android.content.Intent
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import io.github.romanvht.byedpi.services.TestService
import io.github.romanvht.byedpi.utility.AppCheckProfiles
import io.github.romanvht.byedpi.utility.CheckTargets
import io.github.romanvht.byedpi.utility.getPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI

fun CheckTargets.summary(): String {
    val label = if (quick) "Быстро · до 6 стратегий" else "Цели проверки"
    return if (urls.isEmpty()) "$label · активные списки" else "$label · адресов ${urls.size}"
}

fun AppCompatActivity.chooseTargets(onSave: () -> Unit) {
    if (TestService.isRunning) return
    val targets = CheckTargets.read(this)
    val pad = (20 * resources.displayMetrics.density).toInt()
    val panel = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(pad, pad / 2, pad, 0)
    }
    panel.addView(TextView(this).apply {
        text = "Проверка через SOCKS5 временно остановит подключение. Выбранные адреса используются и для автоподбора. Фильтр VPN не меняется."
    })
    val quick = CheckBox(this).apply {
        text = "Быстро · до 6 стратегий, один запрос на адрес"
        isChecked = targets.quick
    }
    panel.addView(quick)
    val input = EditText(this).apply {
        hint = "Сайты через пробел или с новой строки"
        minLines = 2
        setText(targets.sites.joinToString("\n") { URI(it).host })
    }
    panel.addView(input)
    panel.addView(TextView(this).apply {
        text = "Приложения с известными адресами. Для других добавьте сайт вручную."
    })
    val selected = targets.packages.toMutableSet()
    val dialog = AlertDialog.Builder(this).setTitle("Что проверить")
        .setView(ScrollView(this).apply { addView(panel) })
        .setPositiveButton("Применить", null)
        .setNeutralButton("Все списки") { _, _ ->
            CheckTargets(emptyList(), emptyList(), quick.isChecked).save(this)
            onSave()
        }
        .setNegativeButton(android.R.string.cancel, null).show()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val parsed = runCatching { CheckTargets.parse(input.text.toString(), selected.toList()) }.getOrNull()
        if (parsed == null || parsed.urls.isEmpty()) {
            input.error = "Выберите приложение или введите домены без пути и порта. До 64 целей."
            return@setOnClickListener
        }
        parsed.copy(quick = quick.isChecked).save(this)
        dialog.dismiss()
        onSave()
    }
    lifecycleScope.launch {
        val apps = withContext(Dispatchers.IO) {
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val installed = packageManager.queryIntentActivities(launcher, 0)
                .mapNotNull { it.activityInfo?.packageName }.toSet()
            (AppCheckProfiles.supportedPackages.intersect(installed) + targets.packages).map { pkg ->
                pkg to runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }
                    .getOrDefault(pkg)
            }.sortedBy { it.second.lowercase() }
        }
        if (!dialog.isShowing) return@launch
        apps.sortedByDescending { it.first in selected }.forEach { (pkg, name) ->
            val box = CheckBox(this@chooseTargets).apply {
                text = "$name · ${URI(AppCheckProfiles.endpointFor(pkg)!!.url).host}"
                isChecked = pkg in selected
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selected.add(pkg) else selected.remove(pkg)
                }
            }
            panel.addView(box, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }
}

fun AppCompatActivity.confirmTikTokTest() {
    if (TestService.isRunning) return
    val effect = when (getPreferences().getString("applist_type", "disable")) {
        "whitelist" -> "Установленные версии TikTok будут добавлены в список VPN."
        "blacklist" -> "Версии TikTok будут удалены из исключений VPN."
        else -> "Фильтр VPN останется без изменений."
    }
    AlertDialog.Builder(this).setTitle("Веб-ресурсы TikTok")
        .setMessage("Отдельная проверка через SOCKS5 временно остановит подключение. Если стратегия подтвердится, она будет применена. $effect После подключения проверьте ленту в самом TikTok.")
        .setPositiveButton("Проверить") { _, _ -> TestService.startTikTok(this) }
        .setNegativeButton(android.R.string.cancel, null).show()
}
