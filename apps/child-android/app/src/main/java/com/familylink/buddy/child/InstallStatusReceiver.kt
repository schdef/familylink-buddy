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

/**
 * Unexported receiver dedicated to handling [PackageInstaller] session commit callbacks.
 */
class InstallStatusReceiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "InstallStatusReceiver"
        private const val INSTALL_CHANNEL_ID = "apk_update_install_channel"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != PackageInstallerHelper.ACTION_INSTALL_STATUS) {
            return
        }

        val appContext = context.applicationContext ?: context
        val sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        if (!PackageInstallerHelper.isActiveSession(appContext, sessionId)) {
            Log.w(TAG, "Ignoring install status callback for untracked sessionId=$sessionId")
            return
        }

        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val statusMessage = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        val confirmIntent = extractConfirmIntent(intent)
        val outcome = PackageInstallerHelper.classifyInstallStatus(status, statusMessage)

        when (outcome.type) {
            InstallOutcomeType.PENDING_USER_ACTION -> {
                val route = PackageInstallerHelper.routePendingUserAction(
                    confirmPayload = confirmIntent,
                    dispatchForeground = { confirm ->
                        PackageInstallerStatusBus.dispatchPendingUserAction(confirm)
                    },
                    postNotificationFallback = { confirm ->
                        postInstallConfirmationNotification(appContext, confirm)
                    },
                    tryOverlayLaunch = { confirm ->
                        tryLaunchViaOverlayPermission(appContext, confirm)
                    }
                )
                Log.i(TAG, "Installer STATUS_PENDING_USER_ACTION routed via $route")
                if (route == PendingUserActionRouteResult.NO_CONFIRM_INTENT) {
                    Log.w(TAG, "STATUS_PENDING_USER_ACTION received without Intent.EXTRA_INTENT")
                    PackageInstallerHelper.clearActiveSession(appContext, sessionId)
                    PackageInstallerStatusBus.dispatchOutcome(
                        InstallCallbackOutcome(
                            type = InstallOutcomeType.FAILURE,
                            statusCode = status,
                            message = outcome.message
                        )
                    )
                }
            }
            InstallOutcomeType.SUCCESS -> {
                Log.i(TAG, "PackageInstaller install succeeded: ${outcome.message ?: "OK"}")
                PackageInstallerHelper.clearActiveSession(appContext, sessionId)
                PackageInstallerHelper.cancelInstallConfirmationNotification(appContext)
                PackageInstallerStatusBus.dispatchOutcome(outcome)
            }
            InstallOutcomeType.CANCELLED -> {
                Log.w(TAG, "PackageInstaller install cancelled: ${outcome.message ?: "aborted"}")
                PackageInstallerHelper.clearActiveSession(appContext, sessionId)
                PackageInstallerHelper.cancelInstallConfirmationNotification(appContext)
                PackageInstallerStatusBus.dispatchOutcome(outcome)
            }
            InstallOutcomeType.FAILURE -> {
                Log.e(
                    TAG,
                    "PackageInstaller install failed (status=${outcome.statusCode}): ${outcome.message ?: "unknown"}"
                )
                PackageInstallerHelper.clearActiveSession(appContext, sessionId)
                PackageInstallerHelper.cancelInstallConfirmationNotification(appContext)
                PackageInstallerStatusBus.dispatchOutcome(outcome)
            }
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
