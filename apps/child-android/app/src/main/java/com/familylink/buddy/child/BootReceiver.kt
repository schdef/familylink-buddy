package com.familylink.buddy.child

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.familylink.buddy.child.data.AccessibilityAutoRecovery
import com.familylink.buddy.child.data.FamilyTimeRepository
import com.familylink.buddy.child.data.PackageInstallerHelper
import com.familylink.buddy.child.service.AlarmClockReceiver
import com.familylink.buddy.child.service.BedtimeScheduleReceiver
import com.familylink.buddy.child.service.LocalHttpServer
import com.familylink.buddy.child.service.WidgetUpdateService

/**
 * Handles system boot and package-replacement recovery for background services, accessibility,
 * and non-exported bedtime / alarm schedule receivers.
 */
class BootReceiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "BootReceiver"
        internal const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
        internal const val ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED =
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"
        internal const val ACTION_TIME_CHANGED = "android.intent.action.TIME_SET"
        internal const val ACTION_TIMEZONE_CHANGED = "android.intent.action.TIMEZONE_CHANGED"

        /**
         * Returns true if [action] should trigger background service and accessibility recovery.
         */
        fun isSupportedAction(action: String?): Boolean {
            return action == Intent.ACTION_BOOT_COMPLETED ||
                action == ACTION_QUICKBOOT_POWERON ||
                action == Intent.ACTION_MY_PACKAGE_REPLACED
        }

        /**
         * Returns true if [action] should trigger rescheduling of bedtime and kid alarm receivers.
         */
        fun isScheduleRescheduleAction(action: String?): Boolean {
            return isSupportedAction(action) ||
                action == ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED ||
                action == ACTION_TIME_CHANGED ||
                action == ACTION_TIMEZONE_CHANGED
        }

        /**
         * Returns true if [action] indicates the app package was replaced and stale install
         * sessions/notifications should be cleared.
         */
        fun shouldResetInstallSessions(action: String?): Boolean {
            return action == Intent.ACTION_MY_PACKAGE_REPLACED
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        Log.i(TAG, "Received broadcast action: $action")
        val appContext = context.applicationContext ?: context

        if (isSupportedAction(action)) {
            if (shouldResetInstallSessions(action)) {
                PackageInstallerHelper.cancelInstallConfirmationNotification(appContext)
                PackageInstallerHelper.clearAllActiveSessions(appContext)
            }

            // Auto-recover accessibility service if WRITE_SECURE_SETTINGS is granted
            try {
                AccessibilityAutoRecovery.tryAutoEnableAccessibility(appContext)
            } catch (e: Exception) {
                Log.e(TAG, "Failed auto-recovering accessibility: ${e.message}", e)
            }

            // Restart LocalHttpServer immediately upon boot or APK update
            try {
                val repository = FamilyTimeRepository(appContext)
                LocalHttpServer.startServer(appContext, repository)
            } catch (e: Exception) {
                Log.e(TAG, "Failed starting LocalHttpServer: ${e.message}", e)
            }

            // Start or restart WidgetUpdateService foreground service
            val serviceIntent = Intent(appContext, WidgetUpdateService::class.java).apply {
                this.action = WidgetUpdateService.ACTION_START
            }
            try {
                ContextCompat.startForegroundService(appContext, serviceIntent)
            } catch (e: Exception) {
                Log.e(TAG, "Failed starting WidgetUpdateService: ${e.message}", e)
            }
        }

        if (action != null && isScheduleRescheduleAction(action)) {
            try {
                appContext.sendBroadcast(
                    Intent(appContext, BedtimeScheduleReceiver::class.java).apply {
                        this.action = action
                    }
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed forwarding $action to BedtimeScheduleReceiver", e)
            }
            try {
                appContext.sendBroadcast(
                    Intent(appContext, AlarmClockReceiver::class.java).apply {
                        this.action = action
                    }
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed forwarding $action to AlarmClockReceiver", e)
            }
        }
    }
}
