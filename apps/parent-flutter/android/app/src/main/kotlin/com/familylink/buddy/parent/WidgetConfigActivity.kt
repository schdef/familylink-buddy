package com.familylink.buddy.parent

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Native multi-device configuration Activity shared by all 3 home-screen widgets
 * (4x2 Tablet Glance, 1x1 Quick Silence, 4x1 Quick Action Bar).
 * Respects light/dark theme colors and edge-to-edge system bar insets.
 */
class WidgetConfigActivity : Activity() {

    private var appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Always default to CANCELED so backing out cancels widget placement cleanly.
        setResult(RESULT_CANCELED)

        appWidgetId = intent?.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        setContentView(R.layout.activity_widget_config)

        val root = findViewById<View>(R.id.widget_config_root)
        val basePaddingLeft = root.paddingLeft
        val basePaddingTop = root.paddingTop
        val basePaddingRight = root.paddingRight
        val basePaddingBottom = root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(
                basePaddingLeft + bars.left,
                basePaddingTop + bars.top,
                basePaddingRight + bars.right,
                basePaddingBottom + bars.bottom
            )
            insets
        }

        val listContainer = findViewById<LinearLayout>(R.id.widget_config_device_list)
        val emptyState = findViewById<View>(R.id.widget_config_empty_state)
        val openAppBtn = findViewById<Button>(R.id.widget_config_open_app_btn)
        val cancelBtn = findViewById<Button>(R.id.widget_config_cancel_btn)

        cancelBtn.setOnClickListener {
            setResult(RESULT_CANCELED)
            finish()
        }

        openAppBtn.setOnClickListener {
            val launchIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            startActivity(launchIntent)
            finish()
        }

        val devices = TabletGlanceWidgetHelper.loadPairedDevices(this)
        val currentBoundId = TabletGlanceWidgetHelper.getBoundDeviceId(this, appWidgetId)

        if (devices.isEmpty()) {
            listContainer.visibility = View.GONE
            emptyState.visibility = View.VISIBLE
            return
        }

        listContainer.visibility = View.VISIBLE
        emptyState.visibility = View.GONE

        val inflater = LayoutInflater.from(this)
        for (device in devices) {
            val itemView = inflater.inflate(R.layout.item_widget_config_device, listContainer, false)
            val isSelected = currentBoundId != null && currentBoundId == device.deviceId

            if (isSelected) {
                itemView.setBackgroundResource(R.drawable.widget_config_item_selected_bg)
            } else {
                itemView.setBackgroundResource(R.drawable.widget_config_item_bg)
            }

            val dot = itemView.findViewById<ImageView>(R.id.widget_config_item_dot)
            val nameView = itemView.findViewById<TextView>(R.id.widget_config_item_name)
            val metaView = itemView.findViewById<TextView>(R.id.widget_config_item_meta)
            val badgeView = itemView.findViewById<TextView>(R.id.widget_config_item_badge)

            val statusColor = TabletGlanceWidgetHelper.resolveStatusColor(this, device)
            dot.setColorFilter(statusColor)

            val displayName = device.deviceName.ifBlank {
                getString(R.string.widget_config_device_fallback)
            }
            nameView.text = displayName

            val statusText = when {
                device.isBedtime -> getString(R.string.widget_glance_bedtime)
                device.isOnline -> getString(R.string.widget_glance_online)
                else -> getString(R.string.widget_glance_offline)
            }
            val batteryText = TabletGlanceWidgetHelper.formatBatteryLabel(
                batteryLevel = device.batteryLevel,
                isCharging = device.isCharging,
                context = this
            )
            metaView.text = "$statusText · $batteryText"
            badgeView.visibility = if (isSelected) View.VISIBLE else View.GONE

            itemView.setOnClickListener {
                selectDeviceAndFinish(device)
            }
            listContainer.addView(itemView)
        }
    }

    private fun selectDeviceAndFinish(device: TabletGlanceWidgetHelper.WidgetSnapshot) {
        TabletGlanceWidgetHelper.bindWidgetToDevice(this, appWidgetId, device.deviceId)
        TabletGlanceWidgetHelper.updateWidgetById(this, appWidgetId)

        if (!device.ip.isNullOrBlank() && device.token.isNotBlank()) {
            val appCtx = applicationContext
            val targetId = device.deviceId.ifBlank { null }
            TabletGlanceWidgetHelper.runAsync {
                TabletGlanceWidgetHelper.fetchAndUpdateFromChild(appCtx, targetId)
            }
        }

        val resultIntent = Intent().apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        }
        setResult(RESULT_OK, resultIntent)
        finish()
    }
}
