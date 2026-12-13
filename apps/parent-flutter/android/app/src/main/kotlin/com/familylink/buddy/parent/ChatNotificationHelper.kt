package com.familylink.buddy.parent

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel

class ChatNotificationHelper(
    private val activity: Activity,
    private val channel: MethodChannel
) {
    companion object {
        const val CHANNEL_NAME = "com.familylink.buddy.parent/notifications"
        const val FAMILY_CHAT_CHANNEL_ID = "family_chat_parent"
        const val EXTRA_OPEN_CHAT_DEVICE_ID = "extra_open_chat_device_id"
        private const val REQUEST_CODE_POST_NOTIFICATIONS = 2002
    }

    private var pendingPermissionResult: MethodChannel.Result? = null
    private var pendingOpenChatDeviceId: String? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    fun handleMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "requestNotificationPermission" -> requestNotificationPermission(result)
            "showIncomingChatNotification" -> {
                val deviceId = call.argument<String>("deviceId")?.trim().orEmpty()
                val deviceName = call.argument<String>("deviceName")?.trim().orEmpty()
                val messageId = call.argument<String>("messageId")?.trim().orEmpty()
                val senderLabel = call.argument<String>("senderLabel")?.trim().orEmpty()
                val bodyText = call.argument<String>("bodyText")?.trim().orEmpty()
                val posted = showIncomingChatNotification(
                    deviceId = deviceId,
                    deviceName = deviceName,
                    messageId = messageId,
                    senderLabel = senderLabel,
                    bodyText = bodyText
                )
                result.success(posted)
            }
            "cancelChatNotifications" -> {
                val deviceId = call.argument<String>("deviceId")?.trim()
                cancelChatNotifications(deviceId)
                result.success(true)
            }
            "consumePendingOpenChatDeviceId" -> {
                val pending = consumePendingOpenChatDeviceId()
                result.success(pending)
            }
            else -> result.notImplemented()
        }
    }

    fun handleIntent(intent: Intent?, notifyChannel: Boolean) {
        if (intent == null) return
        val deviceId = intent.getStringExtra(EXTRA_OPEN_CHAT_DEVICE_ID)?.trim()
        if (deviceId.isNullOrEmpty()) return
        intent.removeExtra(EXTRA_OPEN_CHAT_DEVICE_ID)

        if (notifyChannel) {
            mainHandler.post {
                channel.invokeMethod("onOpenChat", deviceId)
            }
        } else {
            pendingOpenChatDeviceId = deviceId
        }
    }

    private fun consumePendingOpenChatDeviceId(): String? {
        val fromLaunchIntent = activity.intent?.getStringExtra(EXTRA_OPEN_CHAT_DEVICE_ID)?.trim()
        if (!fromLaunchIntent.isNullOrEmpty()) {
            activity.intent?.removeExtra(EXTRA_OPEN_CHAT_DEVICE_ID)
            pendingOpenChatDeviceId = null
            return fromLaunchIntent
        }
        val pending = pendingOpenChatDeviceId
        pendingOpenChatDeviceId = null
        return pending
    }

    private fun hasNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return true
        }
        return ContextCompat.checkSelfPermission(
            activity,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestNotificationPermission(result: MethodChannel.Result) {
        if (hasNotificationPermission()) {
            result.success(true)
            return
        }
        if (pendingPermissionResult != null) {
            result.success(false)
            return
        }
        pendingPermissionResult = result
        ActivityCompat.requestPermissions(
            activity,
            arrayOf(Manifest.permission.POST_NOTIFICATIONS),
            REQUEST_CODE_POST_NOTIFICATIONS
        )
    }

    fun onRequestPermissionsResult(
        requestCode: Int,
        @Suppress("UNUSED_PARAMETER") permissions: Array<out String>,
        grantResults: IntArray
    ): Boolean {
        if (requestCode != REQUEST_CODE_POST_NOTIFICATIONS) return false
        val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        pendingPermissionResult?.success(granted)
        pendingPermissionResult = null
        return true
    }

    private fun ensureNotificationChannel(manager: NotificationManager, deviceName: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val channelName = if (deviceName.isNotEmpty()) {
            "Family Chat"
        } else {
            "Family Chat"
        }
        val notifChannel = NotificationChannel(
            FAMILY_CHAT_CHANNEL_ID,
            channelName,
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Incoming messages from paired child devices"
            setSound(soundUri, audioAttrs)
            enableVibration(true)
        }
        manager.createNotificationChannel(notifChannel)
    }

    private fun showIncomingChatNotification(
        deviceId: String,
        deviceName: String,
        @Suppress("UNUSED_PARAMETER") messageId: String,
        senderLabel: String,
        bodyText: String
    ): Boolean {
        if (!hasNotificationPermission()) {
            return false
        }
        val manager = activity.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false

        ensureNotificationChannel(manager, deviceName)

        val notificationId = if (deviceId.isNotEmpty()) deviceId.hashCode() else 7001
        val openIntent = Intent(activity, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_CHAT_DEVICE_ID, deviceId)
        }
        val pendingIntent = PendingIntent.getActivity(
            activity,
            notificationId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = when {
            senderLabel.isNotEmpty() -> senderLabel
            deviceName.isNotEmpty() -> deviceName
            else -> "Family Chat"
        }
        val text = bodyText.ifEmpty { title }

        val notification = NotificationCompat.Builder(activity, FAMILY_CHAT_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        manager.notify(notificationId, notification)
        return true
    }

    private fun cancelChatNotifications(deviceId: String?) {
        val manager = activity.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        if (!deviceId.isNullOrEmpty()) {
            manager.cancel(deviceId.hashCode())
        } else {
            manager.cancelAll()
        }
    }

    fun destroy() {
        pendingPermissionResult = null
    }
}
