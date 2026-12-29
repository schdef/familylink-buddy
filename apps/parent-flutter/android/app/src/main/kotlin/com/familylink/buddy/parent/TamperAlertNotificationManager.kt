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
 * Posts high-importance notifications when a child device reports a Wi-Fi disabled or
 * Airplane Mode tamper event over the local WLAN SSE stream (`tamper_alert` / `chat_update`).
 */
object TamperAlertNotificationManager {
    const val CHANNEL_ID = "connectivity_tamper_alerts"
    const val PREFS_NAME = "tamper_alert_notif_prefs"

    private const val KEY_LAST_TS_PREFIX = "last_notified_tamper_ts_"
    private const val KEY_LAST_ID_PREFIX = "last_notified_tamper_id_"
    private const val NOTIFICATION_ID_BASE = 9400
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
            context.getString(R.string.tamper_alert_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.tamper_alert_channel_desc)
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
        eventId: String,
        eventTs: Long
    ): Boolean {
        val normalizedId = deviceId.trim()
        if (normalizedId.isEmpty()) return false
        synchronized(dedupLock) {
            val sp = prefs(context)
            val lastTs = sp.getLong("$KEY_LAST_TS_PREFIX$normalizedId", 0L)
            val lastEventId = sp.getString("$KEY_LAST_ID_PREFIX$normalizedId", null)
            if (eventId.isNotEmpty() && lastEventId == eventId) {
                return true
            }
            if (eventTs > 0L && lastTs >= eventTs) {
                return true
            }
            return false
        }
    }

    fun markAlertNotified(
        context: Context,
        deviceId: String,
        eventId: String,
        eventTs: Long
    ) {
        val normalizedId = deviceId.trim()
        if (normalizedId.isEmpty()) return
        synchronized(dedupLock) {
            val sp = prefs(context)
            val editor = sp.edit()
            if (eventId.isNotEmpty()) {
                editor.putString("$KEY_LAST_ID_PREFIX$normalizedId", eventId)
            }
            val existingTs = sp.getLong("$KEY_LAST_TS_PREFIX$normalizedId", 0L)
            if (eventTs > existingTs) {
                editor.putLong("$KEY_LAST_TS_PREFIX$normalizedId", eventTs)
            }
            editor.apply()
        }
    }

    fun maybeNotifyFromPayload(
        context: Context,
        device: MonitoredDevice,
        json: JSONObject
    ): Boolean {
        if (!json.has("latestTamperEventTs") || json.isNull("latestTamperEventTs")) {
            return false
        }
        val eventTs = json.optLong("latestTamperEventTs", 0L)
        if (eventTs <= 0L) {
            return false
        }
        val unackCount = json.optInt("unacknowledgedTamperCount", 1)
        if (unackCount <= 0) {
            return false
        }

        val appContext = context.applicationContext
        if (!ChatNotificationManager.hasNotificationPermission(appContext)) {
            return false
        }

        val eventId = json.optString("latestTamperEventId", "").trim()
        if (wasAlertNotified(appContext, device.id, eventId, eventTs)) {
            return false
        }

        val eventType = json.optString("latestTamperEventType", "wifi_disabled").trim()
        val offlineSec = json.optLong("latestTamperOfflineSec", 0L).coerceAtLeast(0L)
        val autoRecovered = json.optBoolean("latestTamperAutoRecovered", false)

        val childName = device.name.ifBlank {
            appContext.getString(R.string.widget_config_device_fallback)
        }
        val title = appContext.getString(R.string.tamper_alert_notif_title, childName)
        val baseBody = when (eventType) {
            "airplane_mode_on" -> {
                if (offlineSec > 0L) {
                    appContext.getString(R.string.tamper_alert_body_airplane_mode_duration, offlineSec)
                } else {
                    appContext.getString(R.string.tamper_alert_body_airplane_mode)
                }
            }
            else -> {
                if (offlineSec > 0L) {
                    appContext.getString(R.string.tamper_alert_body_wifi_disabled_duration, offlineSec)
                } else {
                    appContext.getString(R.string.tamper_alert_body_wifi_disabled)
                }
            }
        }
        val body = if (autoRecovered) {
            "$baseBody ${appContext.getString(R.string.tamper_alert_auto_recovered_suffix)}"
        } else {
            baseBody
        }

        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false
        ensureChannel(appContext, manager)

        val notificationId = notificationIdForDevice(device.id)
        val openIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(TabletGlanceWidgetHelper.EXTRA_OPEN_DEVICE_ID, device.id)
        }
        val openPendingIntent = PendingIntent.getActivity(
            appContext,
            notificationId * 10 + 1,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_widget_alert)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setWhen(eventTs)
            .setShowWhen(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setContentIntent(openPendingIntent)
            .build()

        manager.notify(notificationId, notification)
        markAlertNotified(appContext, device.id, eventId, eventTs)
        return true
    }
}
