package com.familylink.buddy.parent

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import org.json.JSONObject

/**
 * Posts text-only high-importance bedtime activity alert notifications received over
 * the existing WLAN SSE / `/volume_report` stream in ChatMonitorForegroundService.
 * Never triggers silent screenshots automatically; offers 1-tap Lock Screen, Stop Audio,
 * and Snooze 5 min actions routed to the non-exported BedtimeAlertActionReceiver.
 */
object BedtimeAlertNotificationManager {
    const val CHANNEL_ID = "bedtime_activity_alerts"
    const val PREFS_NAME = "bedtime_alert_notif_prefs"

    const val ACTION_BEDTIME_LOCK = "com.familylink.buddy.parent.action.BEDTIME_LOCK"
    const val ACTION_BEDTIME_STOP_AUDIO = "com.familylink.buddy.parent.action.BEDTIME_STOP_AUDIO"
    const val ACTION_BEDTIME_SNOOZE_5M = "com.familylink.buddy.parent.action.BEDTIME_SNOOZE_5M"

    const val EXTRA_DEVICE_ID = "extra_bedtime_alert_device_id"
    const val EXTRA_DEVICE_NAME = "extra_bedtime_alert_device_name"
    const val EXTRA_NOTIFICATION_ID = "extra_bedtime_alert_notification_id"
    const val EXTRA_OPEN_SCREEN_SCREENSHOT = "screenshot"

    private const val KEY_LAST_TS_PREFIX = "last_notified_bedtime_alert_ts_"
    private const val KEY_LAST_ID_PREFIX = "last_notified_bedtime_alert_id_"
    private const val NOTIFICATION_ID_BASE = 9200
    private val ALERT_VIBRATION_PATTERN = longArrayOf(0L, 250L, 120L, 250L)

    private val dedupLock = Any()

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun notificationIdForDevice(deviceId: String): Int =
        NOTIFICATION_ID_BASE + (deviceId.trim().hashCode() and 0x0FFF)

    fun ensureChannel(context: Context, manager: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.bedtime_alert_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.bedtime_alert_channel_desc)
            setSound(soundUri, audioAttrs)
            enableVibration(true)
            vibrationPattern = ALERT_VIBRATION_PATTERN
            enableLights(true)
            setShowBadge(true)
        }
        manager.createNotificationChannel(channel)
    }

    fun wasAlertNotified(
        context: Context,
        deviceId: String,
        alertId: String,
        alertTs: Long
    ): Boolean {
        val normalizedId = deviceId.trim()
        if (normalizedId.isEmpty()) return false
        synchronized(dedupLock) {
            val sp = prefs(context)
            val lastTs = sp.getLong("$KEY_LAST_TS_PREFIX$normalizedId", 0L)
            val lastAlertId = sp.getString("$KEY_LAST_ID_PREFIX$normalizedId", null)
            if (alertId.isNotEmpty() && lastAlertId == alertId) {
                return true
            }
            if (alertTs > 0L && lastTs >= alertTs) {
                return true
            }
            return false
        }
    }

    fun markAlertNotified(
        context: Context,
        deviceId: String,
        alertId: String,
        alertTs: Long
    ) {
        val normalizedId = deviceId.trim()
        if (normalizedId.isEmpty()) return
        synchronized(dedupLock) {
            val sp = prefs(context)
            val editor = sp.edit()
            if (alertId.isNotEmpty()) {
                editor.putString("$KEY_LAST_ID_PREFIX$normalizedId", alertId)
            }
            val existingTs = sp.getLong("$KEY_LAST_TS_PREFIX$normalizedId", 0L)
            if (alertTs > existingTs) {
                editor.putLong("$KEY_LAST_TS_PREFIX$normalizedId", alertTs)
            }
            editor.apply()
        }
    }

    fun maybeNotifyFromPayload(
        context: Context,
        device: MonitoredDevice,
        json: JSONObject
    ): Boolean {
        if (!json.has("latestBedtimeAlertTs") || json.isNull("latestBedtimeAlertTs")) {
            return false
        }
        val alertTs = json.optLong("latestBedtimeAlertTs", 0L)
        if (alertTs <= 0L) {
            return false
        }

        val appContext = context.applicationContext
        if (!ChatNotificationManager.hasNotificationPermission(appContext)) {
            return false
        }

        val alertId = json.optString("latestBedtimeAlertId", "").trim()
        if (wasAlertNotified(appContext, device.id, alertId, alertTs)) {
            return false
        }

        val appName = json.optString("latestBedtimeAlertApp", "").trim()
            .ifEmpty { json.optString("latestBedtimeAlertPkg", "").trim() }
            .ifEmpty { appContext.getString(R.string.bedtime_alert_unknown_app) }
        val reason = json.optString("latestBedtimeAlertReason", "non_allowed_app").trim()
        val durationSec = json.optLong("latestBedtimeAlertDurationSec", 0L).coerceAtLeast(0L)

        val childName = device.name.ifBlank {
            appContext.getString(R.string.widget_config_device_fallback)
        }
        val title = appContext.getString(R.string.bedtime_alert_notif_title, childName)
        val body = when (reason) {
            "allowed_app_browsing" -> {
                val minutes = (durationSec / 60L).toInt()
                if (minutes >= 1) {
                    appContext.getString(R.string.bedtime_alert_body_browsing, appName, minutes)
                } else {
                    appContext.getString(R.string.bedtime_alert_body_browsing_under_min, appName)
                }
            }
            else -> appContext.getString(R.string.bedtime_alert_body_non_allowed, appName)
        }

        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false
        ensureChannel(appContext, manager)

        val notificationId = notificationIdForDevice(device.id)

        // Tap opens MainActivity on the device's screenshot/inspection screen.
        val openIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(TabletGlanceWidgetHelper.EXTRA_OPEN_DEVICE_ID, device.id)
            putExtra(TabletGlanceWidgetHelper.EXTRA_OPEN_SCREEN, EXTRA_OPEN_SCREEN_SCREENSHOT)
        }
        val openPendingIntent = PendingIntent.getActivity(
            appContext,
            notificationId * 10 + 1,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val lockPendingIntent = buildActionPendingIntent(
            context = appContext,
            action = ACTION_BEDTIME_LOCK,
            device = device,
            notificationId = notificationId,
            slot = 2
        )
        val stopAudioPendingIntent = buildActionPendingIntent(
            context = appContext,
            action = ACTION_BEDTIME_STOP_AUDIO,
            device = device,
            notificationId = notificationId,
            slot = 3
        )
        val snoozePendingIntent = buildActionPendingIntent(
            context = appContext,
            action = ACTION_BEDTIME_SNOOZE_5M,
            device = device,
            notificationId = notificationId,
            slot = 4
        )

        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_widget_alert)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setWhen(alertTs)
            .setShowWhen(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setContentIntent(openPendingIntent)
            .addAction(
                R.drawable.ic_widget_lock,
                appContext.getString(R.string.bedtime_alert_action_lock),
                lockPendingIntent
            )
            .addAction(
                R.drawable.ic_widget_stop_audio,
                appContext.getString(R.string.bedtime_alert_action_stop_audio),
                stopAudioPendingIntent
            )
            .addAction(
                0,
                appContext.getString(R.string.bedtime_alert_action_snooze_5m),
                snoozePendingIntent
            )
            .build()

        manager.notify(notificationId, notification)
        markAlertNotified(appContext, device.id, alertId, alertTs)
        return true
    }

    private fun buildActionPendingIntent(
        context: Context,
        action: String,
        device: MonitoredDevice,
        notificationId: Int,
        slot: Int
    ): PendingIntent {
        // Only pass deviceId (never embed auth tokens in PendingIntent extras).
        val intent = Intent(context, BedtimeAlertActionReceiver::class.java).apply {
            this.action = action
            putExtra(EXTRA_DEVICE_ID, device.id)
            putExtra(EXTRA_DEVICE_NAME, device.name)
            putExtra(EXTRA_NOTIFICATION_ID, notificationId)
        }
        return PendingIntent.getBroadcast(
            context,
            notificationId * 10 + slot,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
