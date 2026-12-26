package com.familylink.buddy.parent

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.view.View
import android.widget.RemoteViews

/**
 * Native Android 4x2 Home Screen "Tablet Glance" widget showing the bound child tablet's
 * status, battery percentage & charging state, daily screen-time progress bar, active audio,
 * latest screenshot thumbnail, and Refresh / Stop Audio / Lock Screen / Capture actions.
 */
class TabletGlanceWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_REFRESH = "com.familylink.buddy.parent.widget.ACTION_REFRESH"
        const val ACTION_CAPTURE_SCREENSHOT = "com.familylink.buddy.parent.widget.ACTION_CAPTURE_SCREENSHOT"
        const val ACTION_STOP_AUDIO = "com.familylink.buddy.parent.widget.ACTION_GLANCE_STOP_AUDIO"
        const val ACTION_LOCK_SCREEN = "com.familylink.buddy.parent.widget.ACTION_GLANCE_LOCK_SCREEN"

        private const val REQUEST_CODE_BASE = 10000

        fun updateSingleWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            snapshot: TabletGlanceWidgetHelper.WidgetSnapshot,
            screenshotBitmap: Bitmap?
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_tablet_glance)

            // Device title
            val displayName = snapshot.deviceName.ifBlank {
                context.getString(R.string.widget_glance_name)
            }
            views.setTextViewText(R.id.widget_device_name, displayName)

            // Status pill & dot color
            val statusLabel = when {
                !snapshot.isPaired -> context.getString(R.string.widget_glance_not_paired)
                snapshot.isBedtime -> context.getString(R.string.widget_glance_bedtime)
                snapshot.isOnline -> context.getString(R.string.widget_glance_online)
                else -> context.getString(R.string.widget_glance_offline)
            }
            val statusColor = TabletGlanceWidgetHelper.resolveStatusColor(context, snapshot)
            views.setTextViewText(R.id.widget_status_text, statusLabel)
            views.setTextColor(R.id.widget_status_text, statusColor)
            views.setInt(R.id.widget_status_dot, "setColorFilter", statusColor)

            // Last updated timestamp (HH:mm)
            val updatedAt = TabletGlanceWidgetHelper.formatTimeHm(snapshot.updatedAtMillis)
            if (snapshot.isPaired && updatedAt.isNotEmpty()) {
                views.setTextViewText(
                    R.id.widget_updated_at,
                    context.getString(R.string.widget_glance_updated_at, updatedAt)
                )
                views.setViewVisibility(R.id.widget_updated_at, View.VISIBLE)
            } else {
                views.setViewVisibility(R.id.widget_updated_at, View.GONE)
            }

            // Battery percentage & charging indicator
            val batteryLabel = TabletGlanceWidgetHelper.formatBatteryLabel(
                batteryLevel = snapshot.batteryLevel,
                isCharging = snapshot.isCharging,
                context = context
            )
            val batteryColor = TabletGlanceWidgetHelper.resolveBatteryColor(context, snapshot.batteryLevel)
            views.setTextViewText(R.id.widget_battery_text, batteryLabel)
            views.setTextColor(R.id.widget_battery_text, batteryColor)
            views.setInt(R.id.widget_battery_icon, "setColorFilter", batteryColor)

            // Daily screen-time progress bar (used / total)
            val screenTime = if (snapshot.isPaired) {
                TabletGlanceWidgetHelper.formatScreenTimeProgress(
                    context = context,
                    totalMinutes = snapshot.sharedPoolTotalMinutes,
                    remainingMinutes = snapshot.sharedPoolRemainingMinutes
                )
            } else {
                null
            }
            if (screenTime != null) {
                views.setTextViewText(R.id.widget_screen_time_text, screenTime.label)
                views.setProgressBar(R.id.widget_screen_time_progress, 100, screenTime.percent, false)
                views.setContentDescription(
                    R.id.widget_screen_time_container,
                    context.getString(
                        R.string.widget_glance_screen_time_cd,
                        screenTime.usedLabel,
                        screenTime.totalLabel
                    )
                )
                views.setViewVisibility(R.id.widget_screen_time_container, View.VISIBLE)
            } else {
                views.setViewVisibility(R.id.widget_screen_time_container, View.GONE)
            }

            // Active audio row
            if (snapshot.isPaired && snapshot.isMusicActive) {
                val audioText = snapshot.mediaTitle?.takeIf { it.isNotBlank() }
                    ?: context.getString(R.string.widget_glance_audio_playing)
                views.setTextViewText(R.id.widget_audio_text, audioText)
                views.setViewVisibility(R.id.widget_audio_row, View.VISIBLE)
            } else {
                views.setViewVisibility(R.id.widget_audio_row, View.GONE)
            }

            // Screenshot thumbnail or empty placeholder
            if (screenshotBitmap != null) {
                views.setImageViewBitmap(R.id.widget_screenshot_image, screenshotBitmap)
                views.setViewVisibility(R.id.widget_screenshot_image, View.VISIBLE)
                views.setViewVisibility(R.id.widget_screenshot_placeholder, View.GONE)
            } else {
                views.setViewVisibility(R.id.widget_screenshot_image, View.GONE)
                views.setViewVisibility(R.id.widget_screenshot_placeholder, View.VISIBLE)
            }

            // Whole-card & thumbnail tap opens MainActivity with open_device_id extra
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                if (snapshot.deviceId.isNotBlank()) {
                    putExtra(TabletGlanceWidgetHelper.EXTRA_OPEN_DEVICE_ID, snapshot.deviceId)
                }
            }
            val openPendingIntent = PendingIntent.getActivity(
                context,
                REQUEST_CODE_BASE + appWidgetId * 10 + 1,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, openPendingIntent)
            views.setOnClickPendingIntent(R.id.widget_screenshot_container, openPendingIntent)

            // Refresh button
            views.setOnClickPendingIntent(
                R.id.widget_btn_refresh,
                buildActionPendingIntent(context, ACTION_REFRESH, appWidgetId, snapshot.deviceId, 2)
            )

            // Capture Screenshot button
            views.setOnClickPendingIntent(
                R.id.widget_btn_capture,
                buildActionPendingIntent(context, ACTION_CAPTURE_SCREENSHOT, appWidgetId, snapshot.deviceId, 3)
            )

            // Mini Stop Audio button
            views.setOnClickPendingIntent(
                R.id.widget_btn_stop_audio,
                buildActionPendingIntent(context, ACTION_STOP_AUDIO, appWidgetId, snapshot.deviceId, 4)
            )

            // Mini Lock Screen button
            views.setOnClickPendingIntent(
                R.id.widget_btn_lock,
                buildActionPendingIntent(context, ACTION_LOCK_SCREEN, appWidgetId, snapshot.deviceId, 5)
            )

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        private fun buildActionPendingIntent(
            context: Context,
            action: String,
            appWidgetId: Int,
            deviceId: String,
            slot: Int
        ): PendingIntent {
            val intent = Intent(context, TabletGlanceWidgetProvider::class.java).apply {
                this.action = action
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                if (deviceId.isNotBlank()) {
                    putExtra(TabletGlanceWidgetHelper.EXTRA_TARGET_DEVICE_ID, deviceId)
                }
            }
            return PendingIntent.getBroadcast(
                context,
                REQUEST_CODE_BASE + appWidgetId * 10 + slot,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            val snapshot = TabletGlanceWidgetHelper.getSnapshotForWidget(context, appWidgetId)
            val bitmap = TabletGlanceWidgetHelper.loadScreenshotBitmap(context, snapshot.deviceId)
            updateSingleWidget(context, appWidgetManager, appWidgetId, snapshot, bitmap)
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        for (appWidgetId in appWidgetIds) {
            TabletGlanceWidgetHelper.removeWidgetBinding(context, appWidgetId)
        }
        super.onDeleted(context, appWidgetIds)
    }

    override fun onReceive(context: Context, intent: Intent) {
        val appWidgetId = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        )
        val deviceId = intent.getStringExtra(TabletGlanceWidgetHelper.EXTRA_TARGET_DEVICE_ID)
        when (intent.action) {
            ACTION_REFRESH -> runAsyncWithGoAsync {
                val targetId = deviceId ?: TabletGlanceWidgetHelper.getBoundDeviceId(context, appWidgetId)
                TabletGlanceWidgetHelper.fetchAndUpdateFromChild(context.applicationContext, targetId)
            }
            ACTION_CAPTURE_SCREENSHOT -> runAsyncWithGoAsync {
                val targetId = deviceId ?: TabletGlanceWidgetHelper.getBoundDeviceId(context, appWidgetId)
                TabletGlanceWidgetHelper.captureScreenshotFromChild(context.applicationContext, targetId)
            }
            ACTION_STOP_AUDIO -> runAsyncWithGoAsync {
                TabletGlanceWidgetHelper.executeQuickCommand(
                    context = context.applicationContext,
                    deviceId = deviceId,
                    command = TabletGlanceWidgetHelper.CommandType.STOP_AUDIO,
                    appWidgetId = appWidgetId
                )
            }
            ACTION_LOCK_SCREEN -> runAsyncWithGoAsync {
                TabletGlanceWidgetHelper.executeQuickCommand(
                    context = context.applicationContext,
                    deviceId = deviceId,
                    command = TabletGlanceWidgetHelper.CommandType.LOCK_SCREEN,
                    appWidgetId = appWidgetId
                )
            }
            AppWidgetManager.ACTION_APPWIDGET_UPDATE -> {
                super.onReceive(context, intent)
                val appContext = context.applicationContext
                val ids = intent.getIntArrayExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS)
                val deviceIdsToFetch = if (ids != null && ids.isNotEmpty()) {
                    ids.toList().mapNotNull { id ->
                        val snap = TabletGlanceWidgetHelper.getSnapshotForWidget(appContext, id)
                        if (!snap.ip.isNullOrBlank() && snap.token.isNotBlank()) snap.deviceId.ifBlank { "" } else null
                    }.distinct()
                } else {
                    emptyList()
                }
                if (deviceIdsToFetch.isNotEmpty()) {
                    runAsyncWithGoAsync {
                        for (id in deviceIdsToFetch) {
                            TabletGlanceWidgetHelper.fetchAndUpdateFromChild(appContext, id.ifBlank { null })
                        }
                    }
                }
            }
            else -> super.onReceive(context, intent)
        }
    }

    private fun runAsyncWithGoAsync(work: () -> Unit) {
        val pendingResult = goAsync()
        val queued = TabletGlanceWidgetHelper.runAsync {
            try {
                work()
            } finally {
                pendingResult?.finish()
            }
        }
        if (!queued) {
            pendingResult?.finish()
        }
    }
}
