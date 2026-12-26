package com.familylink.buddy.parent

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/**
 * 4x1 (resizable) Quick Action Bar home-screen widget displaying the bound child's
 * status dot, name, battery %, and 1-tap Stop Audio, Lock Screen, and +15m Bonus buttons.
 */
class QuickActionBarWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_STOP_AUDIO = "com.familylink.buddy.parent.widget.ACTION_BAR_STOP_AUDIO"
        const val ACTION_LOCK_SCREEN = "com.familylink.buddy.parent.widget.ACTION_BAR_LOCK_SCREEN"
        const val ACTION_BONUS_15 = "com.familylink.buddy.parent.widget.ACTION_BAR_BONUS_15"
        private const val REQUEST_CODE_BASE = 30000

        fun updateSingleWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            snapshot: TabletGlanceWidgetHelper.WidgetSnapshot
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_quick_action_bar)

            val displayName = snapshot.deviceName.ifBlank {
                context.getString(R.string.widget_glance_name)
            }
            views.setTextViewText(R.id.qab_device_name, displayName)

            val statusColor = TabletGlanceWidgetHelper.resolveStatusColor(context, snapshot)
            views.setInt(R.id.qab_status_dot, "setColorFilter", statusColor)

            val batteryLabel = TabletGlanceWidgetHelper.formatBatteryLabel(
                batteryLevel = snapshot.batteryLevel,
                isCharging = snapshot.isCharging,
                context = context
            )
            val batteryColor = TabletGlanceWidgetHelper.resolveBatteryColor(context, snapshot.batteryLevel)
            views.setTextViewText(R.id.qab_battery_text, batteryLabel)
            views.setTextColor(R.id.qab_battery_text, batteryColor)
            views.setInt(R.id.qab_battery_icon, "setColorFilter", batteryColor)

            // Info section opens MainActivity for the bound child device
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
            views.setOnClickPendingIntent(R.id.qab_info_container, openPendingIntent)

            // 1-tap Stop Audio
            views.setOnClickPendingIntent(
                R.id.qab_btn_stop_audio,
                buildActionPendingIntent(context, ACTION_STOP_AUDIO, appWidgetId, snapshot.deviceId, 2)
            )

            // 1-tap Lock Screen
            views.setOnClickPendingIntent(
                R.id.qab_btn_lock,
                buildActionPendingIntent(context, ACTION_LOCK_SCREEN, appWidgetId, snapshot.deviceId, 3)
            )

            // 1-tap +15m Bonus
            views.setOnClickPendingIntent(
                R.id.qab_btn_bonus_15,
                buildActionPendingIntent(context, ACTION_BONUS_15, appWidgetId, snapshot.deviceId, 4)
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
            val intent = Intent(context, QuickActionBarWidgetProvider::class.java).apply {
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
        val appWidgetId = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        )
        val deviceId = intent.getStringExtra(TabletGlanceWidgetHelper.EXTRA_TARGET_DEVICE_ID)
        val command = when (intent.action) {
            ACTION_STOP_AUDIO -> TabletGlanceWidgetHelper.CommandType.STOP_AUDIO
            ACTION_LOCK_SCREEN -> TabletGlanceWidgetHelper.CommandType.LOCK_SCREEN
            ACTION_BONUS_15 -> TabletGlanceWidgetHelper.CommandType.ADD_BONUS_15
            else -> null
        }
        if (command != null) {
            val appContext = context.applicationContext
            val pendingResult = goAsync()
            val queued = TabletGlanceWidgetHelper.runAsync {
                try {
                    TabletGlanceWidgetHelper.executeQuickCommand(
                        context = appContext,
                        deviceId = deviceId,
                        command = command,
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
