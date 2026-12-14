package io.github.romanvht.byedpi.activities

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import io.github.romanvht.byedpi.R
import java.text.SimpleDateFormat
import java.util.Locale

class FileActivity : BaseActivity() {
    companion object {
        const val EXTRA_MODE = "mode"
        const val EXTRA_TYPE = "type"
        const val EXTRA_PATH = "path"
        const val MODE_OPEN = "open"
        const val MODE_CREATE = "create"
        const val TYPE_SETTINGS = "settings"
        const val TYPE_LOGS = "logs"

        private const val TAG = "FileActivity"
    }

    private val mode by lazy { intent.getStringExtra(EXTRA_MODE) ?: MODE_OPEN }
    private val type by lazy { intent.getStringExtra(EXTRA_TYPE) ?: TYPE_SETTINGS }
    private val mimeType get() = if (type == TYPE_LOGS) "text/plain" else "application/json"
    private val extension get() = if (type == TYPE_LOGS) "log" else "json"
    private val defaultFileName by lazy {
        val format = SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault())
        val prefix = if (type == TYPE_LOGS) "byedpi" else "bbd"
        "${prefix}_${format.format(System.currentTimeMillis())}.$extension"
    }
    private val systemFileLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val resultIntent = result.data
        if (result.resultCode == RESULT_OK && resultIntent?.data != null) {
            val response = Intent()
            response.data = resultIntent.data
            response.flags = resultIntent.flags
            response.putExtra(EXTRA_MODE, mode)
            setResult(RESULT_OK, response)
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        try {
            systemFileLauncher.launch(systemFileIntent())
        } catch (error: Exception) {
            Log.w(TAG, "System file picker unavailable", error)
            Toast.makeText(this, R.string.storage_access_not_granted, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun systemFileIntent(): Intent {
        val action = if (mode == MODE_CREATE) {
            Intent.ACTION_CREATE_DOCUMENT
        } else {
            Intent.ACTION_OPEN_DOCUMENT
        }
        val intent = Intent(action)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = mimeType
        if (mode == MODE_CREATE) {
            intent.putExtra(Intent.EXTRA_TITLE, defaultFileName)
        }
        return intent
    }
}
