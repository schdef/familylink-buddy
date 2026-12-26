package com.familylink.buddy.parent

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONObject

/**
 * Non-exported BroadcastReceiver handling bedtime alert notification action buttons:
 * Lock Screen (POST /lock_screen), Stop Audio (POST /stop_audio), and
 * Snooze 5 min (POST /bedtime_alerts/snooze with {"minutes": 5}).
 */
class BedtimeAlertActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != BedtimeAlertNotificationManager.ACTION_BEDTIME_LOCK &&
            action != BedtimeAlertNotificationManager.ACTION_BEDTIME_STOP_AUDIO &&
            action != BedtimeAlertNotificationManager.ACTION_BEDTIME_SNOOZE_5M
        ) {
            return
        }

        val appContext = context.applicationContext
        val deviceId = intent.getStringExtra(BedtimeAlertNotificationManager.EXTRA_DEVICE_ID)?.trim().orEmpty()
        val fallbackName = intent.getStringExtra(BedtimeAlertNotificationManager.EXTRA_DEVICE_NAME)?.trim().orEmpty()
        val notificationId = intent.getIntExtra(
            BedtimeAlertNotificationManager.EXTRA_NOTIFICATION_ID,
            BedtimeAlertNotificationManager.notificationIdForDevice(deviceId)
        )

        // Dismiss the notification immediately for snappy feedback.
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.cancel(notificationId)

        val pendingResult = goAsync()
        val queued = TabletGlanceWidgetHelper.runAsync {
            try {
                handleAction(appContext, action, deviceId, fallbackName)
            } finally {
                pendingResult?.finish()
            }
        }
        if (!queued) {
            pendingResult?.finish()
        }
    }

    private fun handleAction(
        context: Context,
        action: String,
        deviceId: String,
        fallbackName: String
    ) {
        // Resolve connection credentials locally from monitored devices or widget prefs.
        val monitored = ChatNotificationManager.loadMonitoredDevices(context)
            .firstOrNull { deviceId.isNotEmpty() && it.id == deviceId }
        val widgetSnap = TabletGlanceWidgetHelper.getSnapshotForDevice(context, deviceId)

        val ip = monitored?.ip?.takeIf { it.isNotBlank() } ?: widgetSnap?.ip
        val port = monitored?.port ?: widgetSnap?.port ?: TabletGlanceWidgetHelper.DEFAULT_PORT
        val token = monitored?.token?.takeIf { it.isNotBlank() } ?: widgetSnap?.token.orEmpty()
        val displayName = (monitored?.name ?: widgetSnap?.deviceName ?: fallbackName)
            .ifBlank { context.getString(R.string.widget_config_device_fallback) }

        if (ip.isNullOrBlank() || token.isBlank()) {
            TabletGlanceWidgetHelper.showToast(
                context,
                context.getString(R.string.widget_toast_not_paired)
            )
            return
        }

        val baseUrl = TabletGlanceWidgetHelper.buildBaseUrl(ip, port)
        val (url, body, successMsg) = when (action) {
            BedtimeAlertNotificationManager.ACTION_BEDTIME_LOCK -> Triple(
                "$baseUrl/lock_screen",
                null,
                context.getString(R.string.widget_toast_lock_ok, displayName)
            )
            BedtimeAlertNotificationManager.ACTION_BEDTIME_STOP_AUDIO -> Triple(
                "$baseUrl/stop_audio",
                null,
                context.getString(R.string.widget_toast_stop_audio_ok, displayName)
            )
            BedtimeAlertNotificationManager.ACTION_BEDTIME_SNOOZE_5M -> Triple(
                "$baseUrl/bedtime_alerts/snooze",
                JSONObject().apply { put("minutes", 5) },
                context.getString(R.string.widget_toast_snooze_ok)
            )
            else -> return
        }

        val statusCode = TabletGlanceWidgetHelper.httpPostJson(url, token, body)
        if (statusCode in 200..299) {
            TabletGlanceWidgetHelper.triggerHaptic(context)
            TabletGlanceWidgetHelper.showToast(context, successMsg)
        } else if (statusCode == -1) {
            TabletGlanceWidgetHelper.showToast(
                context,
                context.getString(R.string.widget_toast_device_offline, displayName)
            )
        } else {
            TabletGlanceWidgetHelper.showToast(
                context,
                context.getString(R.string.widget_toast_command_failed)
            )
        }
    }
}
