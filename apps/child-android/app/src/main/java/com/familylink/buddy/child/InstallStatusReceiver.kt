package com.familylink.buddy.child

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.familylink.buddy.child.data.InstallCallbackOutcome
import com.familylink.buddy.child.data.InstallOutcomeType
import com.familylink.buddy.child.data.PackageInstallerHelper
import com.familylink.buddy.child.data.PackageInstallerStatusBus
import com.familylink.buddy.child.data.PendingUserActionRouteResult

internal enum class InstallStatusProcessResult {
    IGNORED_WRONG_ACTION,
    IGNORED_UNTRACKED_SESSION,
    ROUTED_PENDING_USER_ACTION,
    PENDING_USER_ACTION_MISSING_INTENT,
    TERMINAL_OUTCOME_DISPATCHED
}

/**
 * Unexported receiver dedicated to handling [PackageInstaller] session commit callbacks.
 */
class InstallStatusReceiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "InstallStatusReceiver"
        private const val INSTALL_CHANNEL_ID = "apk_update_install_channel"

        /**
         * Pure coordinator for [PackageInstallerHelper.ACTION_INSTALL_STATUS] callbacks.
         */
        internal fun <T> processInstallStatus(
            action: String?,
            sessionId: Int,
            status: Int,
            statusMessage: String?,
            confirmPayload: T?,
            isActiveSession: (Int) -> Boolean,
            clearActiveSession: (Int) -> Unit,
            cancelNotification: () -> Unit,
            dispatchForegroundAction: (T) -> Boolean,
            postNotificationFallback: (T) -> Unit,
            tryOverlayLaunch: (T) -> Unit = {},
            dispatchOutcome: (InstallCallbackOutcome) -> Unit
        ): InstallStatusProcessResult {
            if (action != PackageInstallerHelper.ACTION_INSTALL_STATUS) {
                return InstallStatusProcessResult.IGNORED_WRONG_ACTION
            }
            if (!isActiveSession(sessionId)) {
                return InstallStatusProcessResult.IGNORED_UNTRACKED_SESSION
            }

            val outcome = PackageInstallerHelper.classifyInstallStatus(status, statusMessage)
            return when (outcome.type) {
                InstallOutcomeType.PENDING_USER_ACTION -> {
                    val route = PackageInstallerHelper.routePendingUserAction(
                        confirmPayload = confirmPayload,
                        dispatchForeground = dispatchForegroundAction,
                        postNotificationFallback = postNotificationFallback,
                        tryOverlayLaunch = tryOverlayLaunch
                    )
                    if (route == PendingUserActionRouteResult.NO_CONFIRM_INTENT) {
                        clearActiveSession(sessionId)
                        dispatchOutcome(
                            InstallCallbackOutcome(
                                type = InstallOutcomeType.FAILURE,
                                statusCode = status,
                                message = outcome.message
                            )
                        )
                        InstallStatusProcessResult.PENDING_USER_ACTION_MISSING_INTENT
                    } else {
                        InstallStatusProcessResult.ROUTED_PENDING_USER_ACTION
                    }
                }
                InstallOutcomeType.SUCCESS,
                InstallOutcomeType.CANCELLED,
                InstallOutcomeType.FAILURE -> {
                    clearActiveSession(sessionId)
                    cancelNotification()
                    dispatchOutcome(outcome)
                    InstallStatusProcessResult.TERMINAL_OUTCOME_DISPATCHED
                }
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext ?: context
        val sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val statusMessage = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        val confirmIntent = extractConfirmIntent(intent)

        val result = processInstallStatus(
            action = intent.action,
            sessionId = sessionId,
            status = status,
            statusMessage = statusMessage,
            confirmPayload = confirmIntent,
            isActiveSession = { id -> PackageInstallerHelper.isActiveSession(appContext, id) },
            clearActiveSession = { id -> PackageInstallerHelper.clearActiveSession(appContext, id) },
            cancelNotification = { PackageInstallerHelper.cancelInstallConfirmationNotification(appContext) },
            dispatchForegroundAction = { confirm -> PackageInstallerStatusBus.dispatchPendingUserAction(confirm) },
            postNotificationFallback = { confirm -> postInstallConfirmationNotification(appContext, confirm) },
            tryOverlayLaunch = { confirm -> tryLaunchViaOverlayPermission(appContext, confirm) },
            dispatchOutcome = { outcome ->
                Log.i(TAG, "PackageInstaller terminal outcome: ${outcome.type} (status=${outcome.statusCode}, msg=${outcome.message})")
                PackageInstallerStatusBus.dispatchOutcome(outcome)
            }
        )

        when (result) {
            InstallStatusProcessResult.IGNORED_UNTRACKED_SESSION ->
                Log.w(TAG, "Ignoring install status callback for untracked sessionId=$sessionId")
            InstallStatusProcessResult.PENDING_USER_ACTION_MISSING_INTENT ->
                Log.w(TAG, "STATUS_PENDING_USER_ACTION received without Intent.EXTRA_INTENT")
            else -> {}
        }
    }

    private fun extractConfirmIntent(intent: Intent): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_INTENT)
        }
    }

    private fun tryLaunchViaOverlayPermission(appContext: Context, confirmIntent: Intent) {
        if (!Settings.canDrawOverlays(appContext)) {
            return
        }
        try {
            val launchIntent = Intent(confirmIntent).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(launchIntent)
        } catch (e: Exception) {
            Log.w(TAG, "Overlay-assisted confirmIntent launch failed: ${e.message}", e)
        }
    }

    private fun postInstallConfirmationNotification(appContext: Context, confirmIntent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "POST_NOTIFICATIONS permission missing; cannot post install confirmation notification")
            return
        }

        try {
            val notificationManager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    INSTALL_CHANNEL_ID,
                    appContext.getString(R.string.update_install_notif_channel_name),
                    NotificationManager.IMPORTANCE_HIGH
                )
                notificationManager.createNotificationChannel(channel)
            }

            val launchIntent = Intent(confirmIntent).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val pendingIntent = PendingIntent.getActivity(
                appContext,
                PackageInstallerHelper.INSTALL_NOTIFICATION_ID,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(appContext, INSTALL_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(appContext.getString(R.string.update_install_notif_title))
                .setContentText(appContext.getString(R.string.update_install_notif_body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            NotificationManagerCompat.from(appContext)
                .notify(PackageInstallerHelper.INSTALL_NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Notification permission missing for install confirmation fallback", e)
        } catch (e: Exception) {
            Log.e(TAG, "Failed posting install confirmation notification", e)
        }
    }
}
