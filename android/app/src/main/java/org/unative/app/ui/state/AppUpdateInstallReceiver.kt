package org.unative.app.ui.state

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Outcome emitted by Android's PackageInstaller.Session commit callback.
 */
sealed class AppUpdateInstallEvent {
    data class PendingUserAction(val confirmIntent: Intent) : AppUpdateInstallEvent()
    data object Success : AppUpdateInstallEvent()
    data object Aborted : AppUpdateInstallEvent()
    data class Failure(val friendlyMessage: String, val rawStatusMessage: String?) : AppUpdateInstallEvent()
}

/**
 * Lightweight main-thread event bus connecting [AppUpdateInstallReceiver] to the foreground
 * [org.unative.app.MainActivity] so confirmation prompts launch from the live Activity context
 * (avoiding Android 13/14+ background activity launch blocks) and failure details render directly
 * inside UpdateAvailableSheet.
 */
object AppUpdateInstallBus {
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var listener: ((AppUpdateInstallEvent) -> Unit)? = null

    fun setListener(l: ((AppUpdateInstallEvent) -> Unit)?) {
        listener = l
    }

    fun dispatch(context: Context, event: AppUpdateInstallEvent) {
        mainHandler.post {
            val activeListener = listener
            if (activeListener != null) {
                activeListener(event)
            } else if (event is AppUpdateInstallEvent.PendingUserAction) {
                // Fallback if MainActivity was temporarily detached: launch system confirmation directly.
                runCatching {
                    event.confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(event.confirmIntent)
                }
            }
        }
    }
}

/**
 * Explicit BroadcastReceiver for Android's PackageInstaller.Session self-update flow.
 * Declared android:exported="false" in AndroidManifest.xml so PendingIntent.FLAG_MUTABLE
 * complies cleanly with Android 14/15 (targetSdk 35).
 */
class AppUpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_INSTALL_STATUS) return

        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val rawMsg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        val otherPkg = intent.getStringExtra(PackageInstaller.EXTRA_OTHER_PACKAGE_NAME)

        Log.i(TAG, "PackageInstaller status=$status otherPkg=$otherPkg msg=$rawMsg")

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirmIntent != null) {
                    AppUpdateInstallBus.dispatch(context, AppUpdateInstallEvent.PendingUserAction(confirmIntent))
                } else {
                    AppUpdateInstallBus.dispatch(
                        context,
                        AppUpdateInstallEvent.Failure(
                            friendlyMessage = "Android PackageInstaller did not provide a confirmation dialog.",
                            rawStatusMessage = rawMsg
                        )
                    )
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                AppUpdateInstallBus.dispatch(context, AppUpdateInstallEvent.Success)
            }

            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                AppUpdateInstallBus.dispatch(context, AppUpdateInstallEvent.Aborted)
            }

            PackageInstaller.STATUS_FAILURE_CONFLICT -> {
                val detail = rawMsg?.takeIf { it.isNotBlank() } ?: "Package conflict with existing installation"
                val hint = if (detail.contains("signature", ignoreCase = true) ||
                    detail.contains("UPDATE_INCOMPATIBLE", ignoreCase = true)
                ) {
                    "Installed build uses a different signing key. Uninstall once (your games, builds & saves stay safe), then install this release — future in-app updates will work seamlessly."
                } else {
                    "Package conflict: $detail"
                }
                AppUpdateInstallBus.dispatch(context, AppUpdateInstallEvent.Failure(hint, rawMsg))
            }

            PackageInstaller.STATUS_FAILURE_STORAGE -> {
                AppUpdateInstallBus.dispatch(
                    context,
                    AppUpdateInstallEvent.Failure(
                        friendlyMessage = "Not enough free internal storage to install update.",
                        rawStatusMessage = rawMsg
                    )
                )
            }

            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> {
                AppUpdateInstallBus.dispatch(
                    context,
                    AppUpdateInstallEvent.Failure(
                        friendlyMessage = "Update APK is incompatible with this device (${rawMsg ?: "ABI/SDK mismatch"}).",
                        rawStatusMessage = rawMsg
                    )
                )
            }

            PackageInstaller.STATUS_FAILURE_INVALID -> {
                AppUpdateInstallBus.dispatch(
                    context,
                    AppUpdateInstallEvent.Failure(
                        friendlyMessage = "Downloaded update APK was invalid or corrupted (${rawMsg ?: "parse error"}). Tap Retry Download.",
                        rawStatusMessage = rawMsg
                    )
                )
            }

            else -> {
                val detail = rawMsg?.takeIf { it.isNotBlank() } ?: "Installer error code $status"
                AppUpdateInstallBus.dispatch(
                    context,
                    AppUpdateInstallEvent.Failure(
                        friendlyMessage = "Update failed: $detail",
                        rawStatusMessage = rawMsg
                    )
                )
            }
        }
    }

    companion object {
        const val ACTION_INSTALL_STATUS = "org.unative.app.action.UPDATE_INSTALL_STATUS"
        private const val TAG = "UNativeUpdater"
    }
}
