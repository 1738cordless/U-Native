package org.unative.app.util

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import org.unative.app.BuildConfig
import org.unative.app.nativebridge.UNativeBridge
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CapturedLaunchLog(
    val file: File,
    val timestampMs: Long,
    val sizeBytes: Long,
    val summary: String,
    val displayTime: String
)

object LogShareHelper {

    private const val CRASH_FILE = "last_crash.txt"
    private const val LAUNCH_LOGS_ROOT = "launch_logs"
    private const val MAX_LOGS_PER_GAME = 5

    private fun safeKey(raw: String): String =
        raw.trim().replace(Regex("[^A-Za-z0-9]+"), "_").trim('_').take(48).ifBlank { "session" }

    private fun gameLaunchLogDir(context: Context, titleId: String, titleName: String = ""): File {
        val key = safeKey(titleId.ifBlank { titleName })
        return File(File(context.cacheDir, LAUNCH_LOGS_ROOT), key).apply { mkdirs() }
    }

    /**
     * Automatically captures the latest launch diagnostic report for a game right before
     * GameActivity stops/destroys the native session, keeping the 5 most recent launches.
     */
    fun captureLaunchLog(
        context: Context,
        titleId: String,
        titleName: String,
        extraNotes: String = ""
    ): File? {
        return try {
            val report = buildCompleteReport(context, extraNotes)
            val nowMs = System.currentTimeMillis()
            val dir = gameLaunchLogDir(context, titleId, titleName)
            val safeName = safeKey(titleName.ifBlank { titleId })
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(nowMs))
            val outFile = File(dir, "launch_${nowMs}_${safeName}_${stamp}.txt")
            outFile.writeText(report)

            // Prune older captures beyond MAX_LOGS_PER_GAME
            val all = dir.listFiles { f -> f.isFile && f.extension == "txt" }
                ?.sortedByDescending { it.lastModified() }
                ?: emptyList()
            if (all.size > MAX_LOGS_PER_GAME) {
                all.drop(MAX_LOGS_PER_GAME).forEach { runCatching { it.delete() } }
            }
            outFile
        } catch (e: Exception) {
            Log.e("UNative", "Failed capturing per-game launch log", e)
            null
        }
    }

    /**
     * Lists captured launch logs for a specific game, newest first (like Peanuts Native).
     */
    fun listCapturedLaunchLogs(context: Context, titleId: String, titleName: String = ""): List<CapturedLaunchLog> {
        val dir = gameLaunchLogDir(context, titleId, titleName)
        val files = dir.listFiles { f -> f.isFile && f.extension == "txt" && f.length() > 0L }
            ?.sortedByDescending { parseTimestampMs(it) }
            ?: return emptyList()

        val timeFmt = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault())
        return files.map { file ->
            val ts = parseTimestampMs(file)
            CapturedLaunchLog(
                file = file,
                timestampMs = ts,
                sizeBytes = file.length(),
                summary = extractQuickSummary(file),
                displayTime = timeFmt.format(Date(ts))
            )
        }
    }

    private fun parseTimestampMs(file: File): Long {
        val parts = file.nameWithoutExtension.split('_')
        if (parts.size >= 2 && parts[0] == "launch") {
            parts[1].toLongOrNull()?.let { return it }
        }
        return file.lastModified()
    }

    private fun extractQuickSummary(file: File): String {
        return try {
            var frames: String? = null
            var fps: String? = null
            var halted: String? = null
            file.bufferedReader().useLines { lines ->
                for (line in lines) {
                    val trimmed = line.trim()
                    if (trimmed.startsWith("HLE Calls:") && trimmed.contains("GX2 Frames:")) {
                        Regex("GX2 Frames:\\s*(\\d+)").find(trimmed)?.groupValues?.getOrNull(1)?.let { frames = it }
                        Regex("FPS:\\s*([0-9.]+)").find(trimmed)?.groupValues?.getOrNull(1)?.let { fps = it }
                    } else if (trimmed.startsWith("Halted:")) {
                        halted = trimmed.removePrefix("Halted:").trim()
                    }
                    if (frames != null && halted != null) break
                }
            }
            val sizeKb = ((file.length() + 1023L) / 1024L).coerceAtLeast(1L)
            buildList {
                if (frames != null) add("$frames frames")
                if (fps != null && fps != "0.0") add("$fps FPS")
                if (halted?.startsWith("Yes", ignoreCase = true) == true) add("Halted")
                add("${sizeKb} KB")
            }.joinToString(" • ")
        } catch (_: Exception) {
            val sizeKb = ((file.length() + 1023L) / 1024L).coerceAtLeast(1L)
            "${sizeKb} KB"
        }
    }

    /**
     * Shares a previously captured launch log file via Android's Share Sheet.
     */
    fun shareCapturedLogFile(context: Context, file: File, titleName: String) {
        if (!file.exists()) {
            shareDiagnosticsLog(context, titleTag = titleName)
            return
        }
        val readableTitle = titleName.trim().ifBlank { "Session" }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "U Native Log - $readableTitle")
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "Share Log ($readableTitle)")
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }

    fun installCrashHandler(context: Context) {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val logDir = File(context.cacheDir, "logs").apply { mkdirs() }
                File(logDir, CRASH_FILE).writeText(
                    "Uncaught Exception on thread '${thread.name}' at ${Date()}:\n$sw"
                )
            } catch (e: Exception) {
                Log.e("UNative", "Failed writing crash log", e)
            }
            prev?.uncaughtException(thread, throwable)
        }
    }

    fun buildDeviceHeader(context: Context): String {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val totalRamGb = memInfo.totalMem / (1024.0 * 1024.0 * 1024.0)
        val availRamGb = memInfo.availMem / (1024.0 * 1024.0 * 1024.0)

        return buildString {
            appendLine("============================================================")
            appendLine(" U NATIVE ANDROID DEVICE & ENVIRONMENT INFO")
            appendLine("============================================================")
            appendLine("App Version:   ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Device:        ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
            appendLine("Hardware/SoC:  ${Build.HARDWARE} / ${Build.BOARD}")
            appendLine("Android OS:    Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("ABIs:          ${Build.SUPPORTED_ABIS.joinToString(", ")}")
            appendLine("Memory:        ${"%.2f".format(availRamGb)} GB free / ${"%.2f".format(totalRamGb)} GB total")
            appendLine("Timestamp:     ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US).format(Date())}")
            appendLine()
        }
    }

    fun buildCompleteReport(context: Context, extraNotes: String = ""): String {
        val sb = StringBuilder()
        sb.append(buildDeviceHeader(context))

        val crashFile = File(File(context.cacheDir, "logs"), CRASH_FILE)
        if (crashFile.exists()) {
            sb.appendLine("[PREVIOUS UNCAUGHT ANDROID CRASH]")
            sb.appendLine(crashFile.readText())
            sb.appendLine()
        }

        if (extraNotes.isNotBlank()) {
            sb.appendLine("[APP SESSION NOTES]")
            sb.appendLine(extraNotes)
            sb.appendLine()
        }

        sb.append(UNativeBridge.nativeGetDiagnosticsReport())
        return sb.toString()
    }

    // Writes a clean .txt diagnostic report named after the game and launches Android's Share Sheet
    // (works directly with Google Drive, Discord, Email, Nearby Share, etc.).
    fun shareDiagnosticsLog(context: Context, titleTag: String = "session", extraNotes: String = "") {
        val safeTag = titleTag
            .trim()
            .replace(Regex("[^A-Za-z0-9]+"), "_")
            .trim('_')
            .take(48)
            .ifBlank { "session" }
        val readableTitle = titleTag.trim().ifBlank { "Session" }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val logDir = File(context.cacheDir, "logs").apply { mkdirs() }
        val reportFile = File(logDir, "UNative_Log_${safeTag}_${stamp}.txt")
        reportFile.writeText(buildCompleteReport(context, extraNotes))

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            reportFile
        )

        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "U Native Log - $readableTitle")
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "Share Log ($readableTitle)")
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }
}
