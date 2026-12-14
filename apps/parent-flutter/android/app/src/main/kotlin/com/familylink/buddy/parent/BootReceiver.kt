package com.familylink.buddy.parent

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Restarts [ChatMonitorForegroundService] after device reboot or app update
 * when background notifications are enabled and paired devices exist.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }

        if (!ChatNotificationManager.isBackgroundMonitoringEnabled(context) ||
            ChatNotificationManager.loadMonitoredDevices(context).isEmpty()
        ) {
            return
        }

        try {
            ChatNotificationManager.syncServiceState(context)
        } catch (e: Exception) {
            // Android 14/15 may restrict dataSync foreground services started from BOOT_COMPLETED.
            Log.w("BootReceiver", "Could not start ChatMonitorForegroundService on $action", e)
        }
    }
}
