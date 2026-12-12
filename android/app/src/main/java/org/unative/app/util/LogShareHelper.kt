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

object LogShareHelper {

    private const val CRASH_FILE = "last_crash.txt"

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
