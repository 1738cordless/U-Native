package org.unative.app.ui.state

import android.content.Context
import org.json.JSONObject

data class PlaytimeStats(
    val titleId: String,
    val totalSeconds: Long = 0L,
    val sessionCount: Int = 0,
    val lastPlayedEpochMs: Long = 0L
)

/**
 * Lightweight, reliable local store for per-game playtime tracking.
 * Persists total seconds played, session count, and last-played timestamp per Title ID.
 */
object PlaytimeStore {
    private const val PREFS_NAME = "unative_playtime_v1"
    private const val KEY_MAP = "playtime_entries"

    fun getAll(context: Context): Map<String, PlaytimeStats> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_MAP, null) ?: return emptyMap()
        val out = linkedMapOf<String, PlaytimeStats>()
        try {
            val root = JSONObject(raw)
            val keys = root.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val obj = root.optJSONObject(id) ?: continue
                out[id] = PlaytimeStats(
                    titleId = id,
                    totalSeconds = obj.optLong("totalSeconds", 0L),
                    sessionCount = obj.optInt("sessionCount", 0),
                    lastPlayedEpochMs = obj.optLong("lastPlayedEpochMs", 0L)
                )
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun getForTitle(context: Context, titleId: String): PlaytimeStats {
        if (titleId.isBlank()) return PlaytimeStats("")
        return getAll(context)[titleId] ?: PlaytimeStats(titleId)
    }

    fun recordSession(context: Context, titleId: String, durationSeconds: Long) {
        if (titleId.isBlank() || durationSeconds <= 0L) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val root = try {
            JSONObject(prefs.getString(KEY_MAP, "{}") ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        val prev = root.optJSONObject(titleId)
        val total = (prev?.optLong("totalSeconds", 0L) ?: 0L) + durationSeconds
        val sessions = (prev?.optInt("sessionCount", 0) ?: 0) + 1
        val updated = JSONObject().apply {
            put("totalSeconds", total)
            put("sessionCount", sessions)
            put("lastPlayedEpochMs", System.currentTimeMillis())
        }
        root.put(titleId, updated)
        prefs.edit().putString(KEY_MAP, root.toString()).apply()
    }

    fun formatPlaytime(totalSeconds: Long): String {
        if (totalSeconds <= 0L) return "Unplayed"
        if (totalSeconds < 60L) return "< 1m"
        val totalMinutes = totalSeconds / 60L
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return when {
            hours == 0L -> "${minutes}m"
            minutes == 0L -> "${hours}h"
            else -> "${hours}h ${minutes}m"
        }
    }

    fun formatCompactPlaytime(totalSeconds: Long): String {
        if (totalSeconds <= 0L) return ""
        if (totalSeconds < 60L) return "<1m"
        val totalMinutes = totalSeconds / 60L
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return if (hours > 0L) "${hours}h ${minutes}m" else "${minutes}m"
    }

    fun formatSessionClock(seconds: Long): String {
        val clamped = seconds.coerceAtLeast(0L)
        val h = clamped / 3600L
        val m = (clamped % 3600L) / 60L
        val s = clamped % 60L
        return if (h > 0L) {
            "%d:%02d:%02d".format(h, m, s)
        } else {
            "%02d:%02d".format(m, s)
        }
    }

    fun formatRelativeLastPlayed(epochMs: Long): String {
        if (epochMs <= 0L) return "Never played"
        val diffSec = ((System.currentTimeMillis() - epochMs) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 60L -> "Just now"
            diffSec < 3600L -> "${diffSec / 60L}m ago"
            diffSec < 86400L -> "${diffSec / 3600L}h ago"
            diffSec < 604800L -> "${diffSec / 86400L}d ago"
            else -> {
                val fmt = java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.getDefault())
                fmt.format(java.util.Date(epochMs))
            }
        }
    }
}
