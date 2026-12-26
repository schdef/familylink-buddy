package com.familylink.buddy.parent

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat

/**
 * Native Android 4x2 Home Screen "Tablet Glance" widget showing the paired child tablet's
 * status, battery percentage & charging state, active audio, latest screenshot thumbnail,
 * and quick Refresh / Capture Screenshot / Open App actions.
 */
class TabletGlanceWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_REFRESH = "com.familylink.buddy.parent.widget.ACTION_REFRESH"
        const val ACTION_CAPTURE_SCREENSHOT = "com.familylink.buddy.parent.widget.ACTION_CAPTURE_SCREENSHOT"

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
            val (statusLabel, statusColorRes) = when {
                !snapshot.isPaired -> {
                    context.getString(R.string.widget_glance_not_paired) to R.color.widget_glance_offline
                }
                snapshot.isBedtime -> {
                    context.getString(R.string.widget_glance_bedtime) to R.color.widget_glance_bedtime
                }
                snapshot.isOnline -> {
                    context.getString(R.string.widget_glance_online) to R.color.widget_glance_online
                }
                else -> {
                    context.getString(R.string.widget_glance_offline) to R.color.widget_glance_offline
                }
            }
            val statusColor = ContextCompat.getColor(context, statusColorRes)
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
                appWidgetId * 10 + 1,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, openPendingIntent)
            views.setOnClickPendingIntent(R.id.widget_screenshot_container, openPendingIntent)

            // Refresh button
            val refreshIntent = Intent(context, TabletGlanceWidgetProvider::class.java).apply {
                action = ACTION_REFRESH
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            val refreshPendingIntent = PendingIntent.getBroadcast(
                context,
                appWidgetId * 10 + 2,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_btn_refresh, refreshPendingIntent)

            // Capture Screenshot button
            val captureIntent = Intent(context, TabletGlanceWidgetProvider::class.java).apply {
                action = ACTION_CAPTURE_SCREENSHOT
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            val capturePendingIntent = PendingIntent.getBroadcast(
                context,
                appWidgetId * 10 + 3,
                captureIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_btn_capture, capturePendingIntent)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val snapshot = TabletGlanceWidgetHelper.loadSnapshot(context)
        val bitmap = TabletGlanceWidgetHelper.loadScreenshotBitmap(context)
        for (appWidgetId in appWidgetIds) {
            updateSingleWidget(context, appWidgetManager, appWidgetId, snapshot, bitmap)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_REFRESH -> {
                val appContext = context.applicationContext
                val pendingResult = goAsync()
                val queued = TabletGlanceWidgetHelper.runAsync {
                    try {
                        TabletGlanceWidgetHelper.fetchAndUpdateFromChild(appContext)
                    } finally {
                        pendingResult?.finish()
                    }
                }
                if (!queued) {
                    pendingResult?.finish()
                }
            }
            ACTION_CAPTURE_SCREENSHOT -> {
                val appContext = context.applicationContext
                val pendingResult = goAsync()
                val queued = TabletGlanceWidgetHelper.runAsync {
                    try {
                        TabletGlanceWidgetHelper.captureScreenshotFromChild(appContext)
                    } finally {
                        pendingResult?.finish()
                    }
                }
                if (!queued) {
                    pendingResult?.finish()
                }
            }
            AppWidgetManager.ACTION_APPWIDGET_UPDATE -> {
                super.onReceive(context, intent)
                val appContext = context.applicationContext
                val snapshot = TabletGlanceWidgetHelper.loadSnapshot(appContext)
                if (!snapshot.ip.isNullOrBlank() && snapshot.token.isNotBlank()) {
                    val pendingResult = goAsync()
                    val queued = TabletGlanceWidgetHelper.runAsync {
                        try {
                            TabletGlanceWidgetHelper.fetchAndUpdateFromChild(appContext)
                        } finally {
                            pendingResult?.finish()
                        }
                    }
                    if (!queued) {
                        pendingResult?.finish()
                    }
                }
            }
            else -> super.onReceive(context, intent)
        }
    }
}
