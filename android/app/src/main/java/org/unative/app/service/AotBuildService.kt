package org.unative.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.unative.app.BuildConfig
import org.unative.app.MainActivity
import org.unative.app.R
import org.unative.app.model.BuildResultInfo
import org.unative.app.model.WuaGameEntry
import org.unative.app.nativebridge.UNativeBridge
import org.unative.app.storage.StorageManager
import org.unative.app.ui.state.BuildHistoryEntry
import org.unative.app.ui.state.BuildHistoryStore
import org.unative.app.util.LogShareHelper

data class AotBuildRequest(
    val game: WuaGameEntry,
    val buildsVolumeId: String,
    val savesVolumeId: String,
    val customBuildsTreeUri: String,
    val customSavesTreeUri: String,
    val sameBuildsAndSaves: Boolean,
    val keepAwakeScreenOff: Boolean
)

data class AotBuildProgressSnapshot(
    val isBuilding: Boolean = false,
    val activeGame: WuaGameEntry? = null,
    val startedAtElapsedMs: Long = 0L,
    val elapsedSeconds: Int = 0,
    val stageIndex: Int = 0,
    val progress: Float = 0f,
    val filesDone: Long = 0L,
    val filesTotal: Long = 0L,
    val bytesDone: Long = 0L,
    val bytesTotal: Long = 0L,
    val detail: String = "",
    val wakeLockHeld: Boolean = false,
    val lastResult: BuildResultInfo? = null,
    val lastDiagnostics: String = "",
    val lastSavedPackDir: String? = null,
    val completedFilePath: String? = null,
    val completionSeq: Long = 0L,
    val updatedHistory: List<BuildHistoryEntry>? = null
)

/**
 * Process-scoped coordinator bridging AotBuildService and MainActivity.
 * Survives screen-off, lock-screen, app-switch, and Activity recreation cleanly.
 */
object AotBuildCoordinator {
    private val _state = MutableStateFlow(AotBuildProgressSnapshot())
    val state: StateFlow<AotBuildProgressSnapshot> = _state.asStateFlow()

    @Volatile
    internal var pendingRequest: AotBuildRequest? = null

    fun startBuild(context: Context, request: AotBuildRequest): Boolean {
        if (_state.value.isBuilding) return false
        pendingRequest = request
        val intent = Intent(context.applicationContext, AotBuildService::class.java)
        return try {
            ContextCompat.startForegroundService(context.applicationContext, intent)
            true
        } catch (_: Throwable) {
            // Fallback to regular startService if foreground launch is restricted
            try {
                context.applicationContext.startService(intent)
                true
            } catch (_: Throwable) {
                pendingRequest = null
                false
            }
        }
    }

    internal fun update(transform: (AotBuildProgressSnapshot) -> AotBuildProgressSnapshot) {
        _state.value = transform(_state.value)
    }
}

/**
 * Foreground Service holding a PARTIAL_WAKE_LOCK during native AOT compilation so the user
 * can turn the screen completely OFF (or use OLED Sleep Mode) while the build continues at full speed.
 */
class AotBuildService : Service() {

    companion object {
        private const val CHANNEL_ID = "unative_aot_build_channel"
        private const val NOTIF_ID_PROGRESS = 4101
        private const val NOTIF_ID_DONE = 4102
        private const val WAKE_LOCK_TIMEOUT_MS = 2 * 60 * 60 * 1000L // 2h safety ceiling
        private val STAGE_LABELS = listOf(
            "Opening Game Archive (.wua)",
            "Unpacking Game Files",
            "Analyzing Executable Code",
            "Building Native Package",
            "Saving Build & Saves Folder"
        )
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var buildJob: Job? = null
    private var tickerJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val req = AotBuildCoordinator.pendingRequest
        if (req == null) {
            if (!AotBuildCoordinator.state.value.isBuilding) {
                stopSelf(startId)
            }
            return START_NOT_STICKY
        }
        AotBuildCoordinator.pendingRequest = null

        val notif = buildProgressNotification(
            titleName = req.game.titleName,
            stageText = STAGE_LABELS.first(),
            elapsedSeconds = 0,
            progressPercent = -1
        )
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIF_ID_PROGRESS,
                    notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIF_ID_PROGRESS, notif)
            }
        } catch (_: Throwable) {
            // Continue gracefully even if OS notification permissions are denied
        }

        runBuildJob(req, startId)
        return START_NOT_STICKY
    }

    private fun runBuildJob(req: AotBuildRequest, startId: Int) {
        buildJob?.cancel()
        tickerJob?.cancel()

        val startMs = SystemClock.elapsedRealtime()
        var lockAcquired = false
        if (req.keepAwakeScreenOff) {
            lockAcquired = acquirePartialWakeLock()
        }

        AotBuildCoordinator.update {
            it.copy(
                isBuilding = true,
                activeGame = req.game,
                startedAtElapsedMs = startMs,
                elapsedSeconds = 0,
                stageIndex = 0,
                progress = 0f,
                filesDone = 0L,
                filesTotal = 0L,
                bytesDone = 0L,
                bytesTotal = 0L,
                detail = STAGE_LABELS.first(),
                wakeLockHeld = lockAcquired
            )
        }

        // Real 250ms native C++ progress poller + 1s foreground notification refresher
        tickerJob = serviceScope.launch {
            var lastNotifSec = -1
            while (isActive) {
                delay(250L)
                val sec = ((SystemClock.elapsedRealtime() - startMs) / 1000L).toInt().coerceAtLeast(0)
                val nativeProg = UNativeBridge.getBuildProgress()
                val stageIdx = nativeProg.stageIndex.coerceIn(0, STAGE_LABELS.lastIndex)
                val pct = if (nativeProg.progress > 0f) (nativeProg.progress * 100f).toInt().coerceIn(0, 100) else -1

                AotBuildCoordinator.update { cur ->
                    if (!cur.isBuilding) cur else cur.copy(
                        elapsedSeconds = sec,
                        stageIndex = stageIdx,
                        progress = nativeProg.progress.coerceIn(0f, 1f),
                        filesDone = nativeProg.filesDone,
                        filesTotal = nativeProg.filesTotal,
                        bytesDone = nativeProg.bytesDone,
                        bytesTotal = nativeProg.bytesTotal,
                        detail = nativeProg.detail.ifBlank { STAGE_LABELS[stageIdx] }
                    )
                }

                if (sec != lastNotifSec) {
                    lastNotifSec = sec
                    val summary = when {
                        nativeProg.filesTotal > 0L -> {
                            val doneMb = nativeProg.bytesDone / (1024 * 1024)
                            val totalMb = nativeProg.bytesTotal / (1024 * 1024)
                            "$pct% • ${nativeProg.filesDone}/${nativeProg.filesTotal} files (${doneMb}/${totalMb} MB)"
                        }
                        nativeProg.detail.isNotBlank() -> nativeProg.detail
                        else -> STAGE_LABELS[stageIdx]
                    }
                    try {
                        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                        nm?.notify(
                            NOTIF_ID_PROGRESS,
                            buildProgressNotification(req.game.titleName, summary, sec, pct)
                        )
                    } catch (_: Throwable) {
                    }
                }
            }
        }

        buildJob = serviceScope.launch {
            val game = req.game
            val targetBuildDir = StorageManager.gameBuildDir(
                this@AotBuildService,
                req.buildsVolumeId,
                game.titleId,
                game.titleName
            ).apply { mkdirs() }

            val result = try {
                if (game.filePath.startsWith("content://")) {
                    UNativeBridge.buildWuaToDirectoryUri(
                        contentResolver,
                        Uri.parse(game.filePath),
                        game.titleName,
                        targetBuildDir.absolutePath
                    )
                } else {
                    UNativeBridge.loadBuiltDirectory(game.filePath)
                }
            } catch (t: Throwable) {
                BuildResultInfo(
                    success = false,
                    titleName = game.titleName,
                    titleId = game.titleId,
                    errorMessage = "Build failed: ${t.message ?: t.javaClass.simpleName}"
                )
            }

            val diag = try {
                LogShareHelper.buildCompleteReport(this@AotBuildService)
            } catch (_: Throwable) {
                ""
            }

            var savedPackDir: String? = null
            if (result.success) {
                val manifest = JSONObject().apply {
                    put("appVersion", BuildConfig.VERSION_NAME)
                    put("titleId", result.titleId)
                    put("titleName", result.titleName)
                    put("standalonePackage", true)
                    put("functions", result.functions)
                    put("instructions", result.instructions)
                    put("decodedInstructions", result.decodedInstructions)
                    put("nativeArm64Blocks", result.nativeArm64Blocks)
                    put("imports", result.imports)
                    put("compileTimeMs", result.compileTimeMs)
                    put("builtAtEpochMs", System.currentTimeMillis())
                }.toString(2)

                savedPackDir = try {
                    StorageManager.saveBuildPack(
                        context = this@AotBuildService,
                        buildsVolumeId = req.buildsVolumeId,
                        savesVolumeId = req.savesVolumeId,
                        titleId = result.titleId.ifBlank { game.titleId },
                        titleName = result.titleName.ifBlank { game.titleName },
                        manifestJson = manifest,
                        diagnosticsReport = diag,
                        customBuildsTreeUri = req.customBuildsTreeUri,
                        customSavesTreeUri = req.customSavesTreeUri,
                        sameBuildsAndSaves = req.sameBuildsAndSaves
                    ).absolutePath
                } catch (_: Throwable) {
                    null
                }
            }

            val updatedHistory = BuildHistoryStore.recordBuild(
                context = this@AotBuildService,
                result = result,
                fallbackTitleName = game.titleName,
                fallbackTitleId = game.titleId,
                outputPath = savedPackDir ?: ""
            )

            tickerJob?.cancel()
            releasePartialWakeLock()

            AotBuildCoordinator.update { cur ->
                cur.copy(
                    isBuilding = false,
                    activeGame = null,
                    wakeLockHeld = false,
                    lastResult = result,
                    lastDiagnostics = diag,
                    lastSavedPackDir = savedPackDir,
                    completedFilePath = if (result.success) game.filePath else null,
                    completionSeq = cur.completionSeq + 1L,
                    updatedHistory = updatedHistory
                )
            }

            postCompletionNotification(game.titleName, result.success, result.errorMessage)
            try {
                ServiceCompat.stopForeground(this@AotBuildService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            } catch (_: Throwable) {
            }
            stopSelf(startId)
        }
    }

    private fun acquirePartialWakeLock(): Boolean {
        return try {
            releasePartialWakeLock()
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
            val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "UNative:AotBuildWakeLock").apply {
                setReferenceCounted(false)
                acquire(WAKE_LOCK_TIMEOUT_MS)
            }
            wakeLock = lock
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun releasePartialWakeLock() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Throwable) {
        }
        wakeLock = null
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val existing = nm.getNotificationChannel(CHANNEL_ID)
        if (existing == null) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Game Builds",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows background build progress while building Wii U games with the screen off"
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildProgressNotification(
        titleName: String,
        stageText: String,
        elapsedSeconds: Int,
        progressPercent: Int
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val mm = elapsedSeconds / 60
        val ss = elapsedSeconds % 60
        val clock = "%02d:%02d".format(mm, ss)

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("Building $titleName")
            .setContentText("$stageText  •  $clock  •  Safe to turn screen off")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pi)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)

        if (progressPercent in 0..100) {
            builder.setProgress(100, progressPercent, false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    private fun postCompletionNotification(titleName: String, success: Boolean, errorMsg: String?) {
        try {
            val openIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pi = PendingIntent.getActivity(
                this,
                1,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notif = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(if (success) "Build Complete: $titleName" else "Build Failed: $titleName")
                .setContentText(
                    if (success) "Ready to play in U Native."
                    else (errorMsg ?: "Open U Native to view build diagnostics.")
                )
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.notify(NOTIF_ID_DONE, notif)
        } catch (_: Throwable) {
        }
    }

    override fun onDestroy() {
        tickerJob?.cancel()
        buildJob?.cancel()
        releasePartialWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }
}
