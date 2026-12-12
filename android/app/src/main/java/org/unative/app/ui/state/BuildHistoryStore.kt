package org.unative.app.ui.state

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.unative.app.model.BuildResultInfo

data class BuildHistoryEntry(
    val id: String,
    val titleId: String,
    val titleName: String,
    val timestampEpochMs: Long,
    val success: Boolean,
    val functions: Int,
    val instructions: Int,
    val decodedInstructions: Int,
    val nativeArm64Blocks: Int,
    val imports: Int,
    val compileTimeMs: Double,
    val outputPath: String,
    val errorMessage: String?
) {
    val decodeCoveragePercent: Double
        get() = if (instructions > 0) 100.0 * decodedInstructions / instructions else if (success) 100.0 else 0.0
}

/**
 * Persistent chronological history of AOT builds (successes & failures) for the Build tab.
 */
object BuildHistoryStore {
    private const val PREFS_NAME = "unative_build_history_v1"
    private const val KEY_LIST = "entries"
    private const val MAX_ENTRIES = 50

    fun getHistory(context: Context): List<BuildHistoryEntry> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_LIST, null) ?: return emptyList()
        val out = mutableListOf<BuildHistoryEntry>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    BuildHistoryEntry(
                        id = o.optString("id", "$i"),
                        titleId = o.optString("titleId", ""),
                        titleName = o.optString("titleName", "Unknown Title"),
                        timestampEpochMs = o.optLong("timestampEpochMs", 0L),
                        success = o.optBoolean("success", false),
                        functions = o.optInt("functions", 0),
                        instructions = o.optInt("instructions", 0),
                        decodedInstructions = o.optInt("decodedInstructions", 0),
                        nativeArm64Blocks = o.optInt("nativeArm64Blocks", 0),
                        imports = o.optInt("imports", 0),
                        compileTimeMs = o.optDouble("compileTimeMs", 0.0),
                        outputPath = o.optString("outputPath", ""),
                        errorMessage = o.optString("errorMessage").takeIf { it.isNotBlank() }
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun recordBuild(
        context: Context,
        result: BuildResultInfo,
        fallbackTitleName: String,
        fallbackTitleId: String,
        outputPath: String
    ): List<BuildHistoryEntry> {
        val now = System.currentTimeMillis()
        val entry = BuildHistoryEntry(
            id = "${now}_${result.titleId.ifBlank { fallbackTitleId }}",
            titleId = result.titleId.ifBlank { fallbackTitleId },
            titleName = result.titleName.ifBlank { fallbackTitleName },
            timestampEpochMs = now,
            success = result.success,
            functions = result.functions,
            instructions = result.instructions,
            decodedInstructions = result.decodedInstructions,
            nativeArm64Blocks = result.nativeArm64Blocks,
            imports = result.imports,
            compileTimeMs = result.compileTimeMs,
            outputPath = outputPath,
            errorMessage = result.errorMessage
        )
        val merged = (listOf(entry) + getHistory(context)).take(MAX_ENTRIES)
        saveList(context, merged)
        return merged
    }

    fun clearHistory(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_LIST)
            .apply()
    }

    private fun saveList(context: Context, entries: List<BuildHistoryEntry>) {
        val arr = JSONArray()
        entries.forEach { e ->
            arr.put(
                JSONObject().apply {
                    put("id", e.id)
                    put("titleId", e.titleId)
                    put("titleName", e.titleName)
                    put("timestampEpochMs", e.timestampEpochMs)
                    put("success", e.success)
                    put("functions", e.functions)
                    put("instructions", e.instructions)
                    put("decodedInstructions", e.decodedInstructions)
                    put("nativeArm64Blocks", e.nativeArm64Blocks)
                    put("imports", e.imports)
                    put("compileTimeMs", e.compileTimeMs)
                    put("outputPath", e.outputPath)
                    put("errorMessage", e.errorMessage ?: "")
                }
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LIST, arr.toString())
            .apply()
    }
}
