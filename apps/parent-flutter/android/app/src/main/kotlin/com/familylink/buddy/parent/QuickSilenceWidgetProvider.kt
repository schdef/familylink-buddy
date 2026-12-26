package com.familylink.buddy.parent

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/**
 * Compact 1x1 home-screen Quick Silence button widget.
 * Sends POST /stop_audio directly in the background with haptic + Toast feedback
 * without launching the Flutter app UI.
 */
class QuickSilenceWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_QUICK_SILENCE = "com.familylink.buddy.parent.widget.ACTION_QUICK_SILENCE"
        private const val REQUEST_CODE_BASE = 20000

        fun updateSingleWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            snapshot: TabletGlanceWidgetHelper.WidgetSnapshot
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_quick_silence)

            val shortLabel = snapshot.deviceName
                .trim()
                .split(Regex("\\s+"))
                .firstOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?: context.getString(R.string.widget_quick_silence_tap_label)
            views.setTextViewText(R.id.quick_silence_label, shortLabel)

            val statusColor = TabletGlanceWidgetHelper.resolveStatusColor(context, snapshot)
            views.setInt(R.id.quick_silence_status_dot, "setColorFilter", statusColor)

            val intent = Intent(context, QuickSilenceWidgetProvider::class.java).apply {
                action = ACTION_QUICK_SILENCE
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                if (snapshot.deviceId.isNotBlank()) {
                    putExtra(TabletGlanceWidgetHelper.EXTRA_TARGET_DEVICE_ID, snapshot.deviceId)
                }
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                REQUEST_CODE_BASE + appWidgetId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.quick_silence_root, pendingIntent)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            val snapshot = TabletGlanceWidgetHelper.getSnapshotForWidget(context, appWidgetId)
            updateSingleWidget(context, appWidgetManager, appWidgetId, snapshot)
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        for (appWidgetId in appWidgetIds) {
            TabletGlanceWidgetHelper.removeWidgetBinding(context, appWidgetId)
        }
        super.onDeleted(context, appWidgetIds)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_QUICK_SILENCE) {
            val appWidgetId = intent.getIntExtra(
                AppWidgetManager.EXTRA_APPWIDGET_ID,
                AppWidgetManager.INVALID_APPWIDGET_ID
            )
            val deviceId = intent.getStringExtra(TabletGlanceWidgetHelper.EXTRA_TARGET_DEVICE_ID)
            val appContext = context.applicationContext
            val pendingResult = goAsync()
            val queued = TabletGlanceWidgetHelper.runAsync {
                try {
                    TabletGlanceWidgetHelper.executeQuickCommand(
                        context = appContext,
                        deviceId = deviceId,
                        command = TabletGlanceWidgetHelper.CommandType.STOP_AUDIO,
                        appWidgetId = appWidgetId
                    )
                } finally {
                    pendingResult?.finish()
                }
            }
            if (!queued) {
                pendingResult?.finish()
            }
            return
        }
        super.onReceive(context, intent)
    }
}
