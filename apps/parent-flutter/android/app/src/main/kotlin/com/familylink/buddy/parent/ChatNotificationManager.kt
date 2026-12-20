package com.familylink.buddy.parent

import android.Manifest
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

data class MonitoredDevice(
    val id: String,
    val name: String,
    val ip: String,
    val port: Int,
    val token: String
)

data class RecentUnreadMessage(
    val id: String,
    val text: String,
    val ts: Long
)

/**
 * Context-safe manager for chat notifications, persisted deduplication,
 * and background monitoring configuration/service lifecycle.
 */
object ChatNotificationManager {
    private const val TAG = "ChatNotificationMgr"
    const val FAMILY_CHAT_CHANNEL_ID = "family_chat_parent_v2"
    const val BG_MONITOR_CHANNEL_ID = "family_chat_bg_monitor"
    const val EXTRA_OPEN_CHAT_DEVICE_ID = "extra_open_chat_device_id"
    const val BG_MONITOR_NOTIFICATION_ID = 7101

    const val PREFS_NAME = "familylink_chat_monitor_prefs"
    const val KEY_MONITORED_DEVICES_JSON = "monitored_devices_json"
    const val KEY_BG_NOTIFICATIONS_ENABLED = "bg_notifications_enabled"
    private const val KEY_LAST_MSG_ID_PREFIX = "last_notified_msg_id_"
    private const val KEY_LAST_MSG_TS_PREFIX = "last_notified_ts_"
    private const val KEY_RECENT_UNREAD_MSGS_PREFIX = "recent_unread_msgs_"
    private const val MAX_RECENT_UNREAD_MESSAGES = 6
    private val CHAT_VIBRATION_PATTERN = longArrayOf(0L, 220L, 120L, 220L)
    private val CHIME_VIBRATION_PATTERN = longArrayOf(0L, 90L, 60L, 90L)

    private val dedupLock = Any()

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isBackgroundMonitoringEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_BG_NOTIFICATIONS_ENABLED, true)

    fun setBackgroundMonitoringEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_BG_NOTIFICATIONS_ENABLED, enabled).apply()
    }

    fun saveMonitoredDevicesJson(context: Context, json: String) {
        prefs(context).edit().putString(KEY_MONITORED_DEVICES_JSON, json).apply()
    }

    fun loadMonitoredDevices(context: Context): List<MonitoredDevice> {
        val raw = prefs(context).getString(KEY_MONITORED_DEVICES_JSON, null)?.trim()
        if (raw.isNullOrEmpty()) return emptyList()
        return try {
            val array = JSONArray(raw)
            val result = mutableListOf<MonitoredDevice>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").trim()
                val token = obj.optString("token", "").trim()
                val ip = obj.optString("ip", "").trim()
                val port = obj.optInt("port", 8085).takeIf { it in 1..65535 } ?: 8085
                val name = obj.optString("name", "").trim()
                if (id.isNotEmpty() && token.isNotEmpty() && ip.isNotEmpty()) {
                    result.add(
                        MonitoredDevice(
                            id = id,
                            name = name.ifEmpty { context.getString(R.string.family_chat_fallback_title) },
                            ip = ip,
                            port = port,
                            token = token
                        )
                    )
                }
            }
            result
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse monitored devices JSON", e)
            emptyList()
        }
    }

    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return true
        }
        return ContextCompat.checkSelfPermission(
            context.applicationContext,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun ensureChatNotificationChannel(context: Context, manager: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val channelName = context.getString(R.string.family_chat_channel_name)
        val notifChannel = NotificationChannel(
            FAMILY_CHAT_CHANNEL_ID,
            channelName,
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.family_chat_channel_desc)
            setSound(soundUri, audioAttrs)
            enableVibration(true)
            vibrationPattern = CHAT_VIBRATION_PATTERN
            enableLights(true)
            setShowBadge(true)
        }
        manager.createNotificationChannel(notifChannel)
    }

    fun ensureBackgroundMonitorChannel(context: Context, manager: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            BG_MONITOR_CHANNEL_ID,
            context.getString(R.string.bg_monitor_channel_name),
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = context.getString(R.string.bg_monitor_channel_desc)
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    fun buildBackgroundMonitorNotification(context: Context): Notification {
        val appContext = context.applicationContext
        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (manager != null) {
            ensureBackgroundMonitorChannel(appContext, manager)
        }

        val openIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            BG_MONITOR_NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(appContext, BG_MONITOR_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle(appContext.getString(R.string.bg_monitor_notif_title))
            .setContentText(appContext.getString(R.string.bg_monitor_notif_text))
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setContentIntent(pendingIntent)
            .build()
    }

    fun wasMessageNotified(
        context: Context,
        deviceId: String,
        messageId: String,
        timestamp: Long
    ): Boolean {
        val normalizedDeviceId = deviceId.trim()
        if (normalizedDeviceId.isEmpty()) return false
        val trimmedMsgId = messageId.trim()
        synchronized(dedupLock) {
            val sp = prefs(context)
            val lastId = sp.getString("$KEY_LAST_MSG_ID_PREFIX$normalizedDeviceId", null)
            val lastTs = sp.getLong("$KEY_LAST_MSG_TS_PREFIX$normalizedDeviceId", 0L)
            if (trimmedMsgId.isNotEmpty() && lastId == trimmedMsgId) {
                return true
            }
            if (timestamp > 0L && lastTs >= timestamp) {
                return true
            }
            return false
        }
    }

    fun markMessageNotified(
        context: Context,
        deviceId: String,
        messageId: String,
        timestamp: Long
    ) {
        val normalizedDeviceId = deviceId.trim()
        if (normalizedDeviceId.isEmpty()) return
        val trimmedMsgId = messageId.trim()
        synchronized(dedupLock) {
            val sp = prefs(context)
            val editor = sp.edit()
            if (trimmedMsgId.isNotEmpty()) {
                editor.putString("$KEY_LAST_MSG_ID_PREFIX$normalizedDeviceId", trimmedMsgId)
            }
            if (timestamp > 0L) {
                val existingTs = sp.getLong("$KEY_LAST_MSG_TS_PREFIX$normalizedDeviceId", 0L)
                if (timestamp > existingTs) {
                    editor.putLong("$KEY_LAST_MSG_TS_PREFIX$normalizedDeviceId", timestamp)
                }
            }
            editor.apply()
        }
    }

    fun appendRecentUnreadMessage(
        context: Context,
        deviceId: String,
        messageId: String,
        text: String,
        timestamp: Long
    ): List<RecentUnreadMessage> {
        val normalizedDeviceId = deviceId.trim()
        val entryTs = if (timestamp > 0L) timestamp else System.currentTimeMillis()
        val newEntry = RecentUnreadMessage(
            id = messageId.trim(),
            text = text,
            ts = entryTs
        )
        if (normalizedDeviceId.isEmpty()) {
            return listOf(newEntry)
        }
        synchronized(dedupLock) {
            val sp = prefs(context)
            val key = "$KEY_RECENT_UNREAD_MSGS_PREFIX$normalizedDeviceId"
            val existing = loadRecentUnreadMessagesLocked(sp, key).toMutableList()
            if (newEntry.id.isNotEmpty()) {
                existing.removeAll { it.id == newEntry.id }
            }
            existing.add(newEntry)
            val capped = if (existing.size > MAX_RECENT_UNREAD_MESSAGES) {
                existing.takeLast(MAX_RECENT_UNREAD_MESSAGES)
            } else {
                existing
            }
            val array = JSONArray()
            for (item in capped) {
                array.put(
                    JSONObject().apply {
                        put("id", item.id)
                        put("text", item.text)
                        put("ts", item.ts)
                    }
                )
            }
            sp.edit().putString(key, array.toString()).apply()
            return capped
        }
    }

    fun loadRecentUnreadMessages(
        context: Context,
        deviceId: String
    ): List<RecentUnreadMessage> {
        val normalizedDeviceId = deviceId.trim()
        if (normalizedDeviceId.isEmpty()) return emptyList()
        synchronized(dedupLock) {
            return loadRecentUnreadMessagesLocked(
                prefs(context),
                "$KEY_RECENT_UNREAD_MSGS_PREFIX$normalizedDeviceId"
            )
        }
    }

    private fun loadRecentUnreadMessagesLocked(
        sp: SharedPreferences,
        key: String
    ): List<RecentUnreadMessage> {
        val raw = sp.getString(key, null)?.trim()
        if (raw.isNullOrEmpty()) return emptyList()
        return try {
            val array = JSONArray(raw)
            val result = mutableListOf<RecentUnreadMessage>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").trim()
                val text = obj.optString("text", "")
                val ts = obj.optLong("ts", 0L)
                if (text.isNotEmpty()) {
                    result.add(RecentUnreadMessage(id = id, text = text, ts = ts))
                }
            }
            result
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse recent unread messages buffer", e)
            emptyList()
        }
    }

    fun clearRecentUnreadMessages(context: Context, deviceId: String?) {
        synchronized(dedupLock) {
            val sp = prefs(context)
            val editor = sp.edit()
            if (!deviceId.isNullOrBlank()) {
                editor.remove("$KEY_RECENT_UNREAD_MSGS_PREFIX${deviceId.trim()}")
            } else {
                for (key in sp.all.keys) {
                    if (key.startsWith(KEY_RECENT_UNREAD_MSGS_PREFIX)) {
                        editor.remove(key)
                    }
                }
            }
            editor.apply()
        }
    }

    @Suppress("DEPRECATION")
    fun playIncomingChatChime(context: Context) {
        val appContext = context.applicationContext
        var ringtonePlayed = false
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            if (uri != null) {
                val ringtone = RingtoneManager.getRingtone(appContext, uri)
                if (ringtone != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        ringtone.audioAttributes = AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    }
                    ringtone.play()
                    ringtonePlayed = true
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to play default notification ringtone", e)
        }

        if (!ringtonePlayed) {
            Thread({
                var toneGen: ToneGenerator? = null
                try {
                    toneGen = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
                    toneGen.startTone(ToneGenerator.TONE_PROP_BEEP2, 180)
                    Thread.sleep(260L)
                } catch (e: Exception) {
                    Log.w(TAG, "Fallback ToneGenerator chime failed", e)
                } finally {
                    try {
                        toneGen?.release()
                    } catch (_: Exception) {
                    }
                }
            }, "BuddyChatChime").apply {
                isDaemon = true
                start()
            }
        }

        try {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator != null && vibrator.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(
                        VibrationEffect.createWaveform(CHIME_VIBRATION_PATTERN, -1)
                    )
                } else {
                    vibrator.vibrate(CHIME_VIBRATION_PATTERN, -1)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Subtle chime vibration failed", e)
        }
    }

    fun showIncomingChatNotification(
        context: Context,
        deviceId: String,
        deviceName: String,
        messageId: String,
        senderLabel: String,
        bodyText: String,
        timestamp: Long = 0L
    ): Boolean {
        val appContext = context.applicationContext
        if (!hasNotificationPermission(appContext)) {
            return false
        }
        val normalizedDeviceId = deviceId.trim()
        val trimmedMsgId = messageId.trim()
        if (normalizedDeviceId.isNotEmpty() &&
            wasMessageNotified(appContext, normalizedDeviceId, trimmedMsgId, timestamp)
        ) {
            return false
        }

        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false

        ensureChatNotificationChannel(appContext, manager)

        val notificationId = if (normalizedDeviceId.isNotEmpty()) normalizedDeviceId.hashCode() else 7001
        val openIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_CHAT_DEVICE_ID, normalizedDeviceId)
        }
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            notificationId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = when {
            senderLabel.isNotEmpty() -> senderLabel
            deviceName.isNotEmpty() -> deviceName
            else -> appContext.getString(R.string.family_chat_fallback_title)
        }
        val text = bodyText.ifEmpty { title }
        val effectiveTimestamp = if (timestamp > 0L) timestamp else System.currentTimeMillis()
        val recentMessages = appendRecentUnreadMessage(
            context = appContext,
            deviceId = normalizedDeviceId,
            messageId = trimmedMsgId,
            text = text,
            timestamp = effectiveTimestamp
        )

        val selfPerson = Person.Builder()
            .setName(appContext.getString(R.string.app_name))
            .build()
        val senderName = deviceName.ifBlank { title }
        val senderPerson = Person.Builder()
            .setName(senderName)
            .build()
        val messagingStyle = NotificationCompat.MessagingStyle(selfPerson)
        for (entry in recentMessages) {
            val msgTs = if (entry.ts > 0L) entry.ts else effectiveTimestamp
            messagingStyle.addMessage(entry.text, msgTs, senderPerson)
        }

        val notification = NotificationCompat.Builder(appContext, FAMILY_CHAT_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(messagingStyle)
            .setWhen(effectiveTimestamp)
            .setShowWhen(true)
            .setOnlyAlertOnce(false)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        manager.notify(notificationId, notification)
        if (normalizedDeviceId.isNotEmpty()) {
            markMessageNotified(appContext, normalizedDeviceId, trimmedMsgId, timestamp)
        }
        return true
    }

    fun notifyFromSummaryJson(
        context: Context,
        device: MonitoredDevice,
        json: JSONObject
    ): Boolean {
        val unreadCount = json.optInt("unreadChatCount", 0)
        val latestMsgId = json.optString("latestChildChatId", "").trim()
        if (unreadCount <= 0 || latestMsgId.isEmpty()) {
            return false
        }
        val msgType = json.optString("latestChildChatType", "").trim()
        val msgText = json.optString("latestChildChatText", "").trim()
        val msgTs = json.optLong("latestChildChatTimestamp", 0L)

        val senderLabel = context.getString(
            R.string.family_chat_new_message_from,
            device.name.ifBlank { context.getString(R.string.family_chat_fallback_title) }
        )
        val bodyText = if (msgType.equals("voice", ignoreCase = true)) {
            context.getString(R.string.family_chat_new_voice_message)
        } else {
            msgText.ifEmpty { senderLabel }
        }

        return showIncomingChatNotification(
            context = context,
            deviceId = device.id,
            deviceName = device.name,
            messageId = latestMsgId,
            senderLabel = senderLabel,
            bodyText = bodyText,
            timestamp = msgTs
        )
    }

    fun cancelChatNotifications(context: Context, deviceId: String?) {
        val appContext = context.applicationContext
        clearRecentUnreadMessages(appContext, deviceId)
        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        if (!deviceId.isNullOrBlank()) {
            manager.cancel(deviceId.trim().hashCode())
        } else {
            manager.cancel(7001)
            for (device in loadMonitoredDevices(appContext)) {
                manager.cancel(device.id.hashCode())
            }
        }
    }

    fun syncServiceState(context: Context) {
        val appContext = context.applicationContext
        val shouldRun = isBackgroundMonitoringEnabled(appContext) &&
            loadMonitoredDevices(appContext).isNotEmpty()
        val serviceIntent = Intent(appContext, ChatMonitorForegroundService::class.java)
        if (shouldRun) {
            try {
                ContextCompat.startForegroundService(appContext, serviceIntent)
            } catch (e: Exception) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    e is ForegroundServiceStartNotAllowedException
                ) {
                    Log.w(TAG, "Foreground service start not allowed in current background state", e)
                } else {
                    Log.w(TAG, "Failed to start ChatMonitorForegroundService", e)
                }
            }
        } else {
            try {
                appContext.stopService(serviceIntent)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to stop ChatMonitorForegroundService", e)
            }
        }
    }
}
