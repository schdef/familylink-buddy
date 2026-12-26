package com.familylink.buddy.parent

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.ActivityCompat
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel

class ChatNotificationHelper(
    private val activity: Activity,
    private val channel: MethodChannel
) {
    companion object {
        const val CHANNEL_NAME = "com.familylink.buddy.parent/notifications"
        const val FAMILY_CHAT_CHANNEL_ID = ChatNotificationManager.FAMILY_CHAT_CHANNEL_ID
        const val EXTRA_OPEN_CHAT_DEVICE_ID = ChatNotificationManager.EXTRA_OPEN_CHAT_DEVICE_ID
        private const val REQUEST_CODE_POST_NOTIFICATIONS = 2002
    }

    private var pendingPermissionResult: MethodChannel.Result? = null
    private var pendingOpenChatDeviceId: String? = null
    private var pendingOpenTarget: Map<String, String>? = null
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
                val timestamp = call.argument<Number>("timestamp")?.toLong() ?: 0L
                val posted = ChatNotificationManager.showIncomingChatNotification(
                    context = activity,
                    deviceId = deviceId,
                    deviceName = deviceName,
                    messageId = messageId,
                    senderLabel = senderLabel,
                    bodyText = bodyText,
                    timestamp = timestamp
                )
                result.success(posted)
            }
            "cancelChatNotifications" -> {
                val deviceId = call.argument<String>("deviceId")?.trim()
                ChatNotificationManager.cancelChatNotifications(activity, deviceId)
                result.success(true)
            }
            "consumePendingOpenChatDeviceId" -> {
                val pending = consumePendingOpenChatDeviceId()
                result.success(pending)
            }
            "consumePendingOpenScreen" -> {
                result.success(consumePendingOpenScreen())
            }
            "setBackgroundMonitoringEnabled" -> {
                val enabled = call.argument<Boolean>("enabled") ?: true
                ChatNotificationManager.setBackgroundMonitoringEnabled(activity, enabled)
                ChatNotificationManager.syncServiceState(activity)
                result.success(true)
            }
            "isBackgroundMonitoringEnabled" -> {
                result.success(ChatNotificationManager.isBackgroundMonitoringEnabled(activity))
            }
            "syncMonitoredDevices" -> {
                val devicesJson = call.argument<String>("devicesJson") ?: "[]"
                ChatNotificationManager.saveMonitoredDevicesJson(activity, devicesJson)
                ChatNotificationManager.syncServiceState(activity)
                result.success(true)
            }
            "markMessageNotified" -> {
                val deviceId = call.argument<String>("deviceId")?.trim().orEmpty()
                val messageId = call.argument<String>("messageId")?.trim().orEmpty()
                val timestamp = call.argument<Number>("timestamp")?.toLong() ?: 0L
                ChatNotificationManager.markMessageNotified(
                    context = activity,
                    deviceId = deviceId,
                    messageId = messageId,
                    timestamp = timestamp
                )
                result.success(true)
            }
            "playIncomingChatChime" -> {
                ChatNotificationManager.playIncomingChatChime(activity)
                result.success(true)
            }
            else -> result.notImplemented()
        }
    }

    fun handleIntent(intent: Intent?, notifyChannel: Boolean) {
        if (intent == null) return
        val chatDeviceId = intent.getStringExtra(EXTRA_OPEN_CHAT_DEVICE_ID)?.trim()
        if (!chatDeviceId.isNullOrEmpty()) {
            intent.removeExtra(EXTRA_OPEN_CHAT_DEVICE_ID)
            if (notifyChannel) {
                mainHandler.post {
                    channel.invokeMethod("onOpenChat", chatDeviceId)
                }
            } else {
                pendingOpenChatDeviceId = chatDeviceId
            }
        }

        val targetDeviceId = intent.getStringExtra(TabletGlanceWidgetHelper.EXTRA_OPEN_DEVICE_ID)?.trim()
        val targetScreen = intent.getStringExtra(TabletGlanceWidgetHelper.EXTRA_OPEN_SCREEN)?.trim().orEmpty()
        if (!targetDeviceId.isNullOrEmpty()) {
            intent.removeExtra(TabletGlanceWidgetHelper.EXTRA_OPEN_DEVICE_ID)
            intent.removeExtra(TabletGlanceWidgetHelper.EXTRA_OPEN_SCREEN)
            val payload = mapOf(
                "deviceId" to targetDeviceId,
                "screen" to targetScreen
            )
            if (notifyChannel) {
                mainHandler.post {
                    channel.invokeMethod("onOpenScreen", payload)
                }
            } else {
                pendingOpenTarget = payload
            }
        }
    }

    private fun consumePendingOpenScreen(): Map<String, String>? {
        val fromLaunchIntentId = activity.intent?.getStringExtra(TabletGlanceWidgetHelper.EXTRA_OPEN_DEVICE_ID)?.trim()
        if (!fromLaunchIntentId.isNullOrEmpty()) {
            val screen = activity.intent?.getStringExtra(TabletGlanceWidgetHelper.EXTRA_OPEN_SCREEN)?.trim().orEmpty()
            activity.intent?.removeExtra(TabletGlanceWidgetHelper.EXTRA_OPEN_DEVICE_ID)
            activity.intent?.removeExtra(TabletGlanceWidgetHelper.EXTRA_OPEN_SCREEN)
            pendingOpenTarget = null
            return mapOf("deviceId" to fromLaunchIntentId, "screen" to screen)
        }
        val pending = pendingOpenTarget
        pendingOpenTarget = null
        return pending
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

    private fun requestNotificationPermission(result: MethodChannel.Result) {
        if (ChatNotificationManager.hasNotificationPermission(activity)) {
            result.success(true)
            return
        }
        if (pendingPermissionResult != null) {
            result.success(false)
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            result.success(true)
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

    fun destroy() {
        pendingPermissionResult = null
    }
}
