package io.github.romanvht.byedpi.data

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.Reader

/** Only attempted strategies belong to a saved report. Do not persist service state. */
internal data class SavedTestRun(
    val strategies: List<StrategyResult> = emptyList(),
    val failed: Boolean = false,
    val interrupted: Boolean = false,
    val planned: Int? = null,
) {
    companion object {
        private val legacyType = object : TypeToken<List<StrategyResult>>() {}.type

        fun read(input: Reader): SavedTestRun {
            val gson = Gson()
            val reader = JsonReader(input)
            val saved = if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                // Versions through 1.8.7 wrote the entire queue, including untested rows.
                SavedTestRun(gson.fromJson(reader, legacyType))
            } else {
                gson.fromJson(reader, SavedTestRun::class.java) ?: return SavedTestRun()
            }
            val attempted = saved.strategies.filter { it.totalRequests > 0 }
            for (row in attempted) {
                // Old verification passes emitted an empty placeholder before every real result.
                row.siteResults.removeAll { it.attempts?.isEmpty() == true }
                if (!row.isCompleted) row.markError("INTERRUPTED")
            }
            return saved.copy(strategies = attempted, interrupted = saved.interrupted ||
                attempted.any { it.engineError == "INTERRUPTED" })
        }
    }
}
