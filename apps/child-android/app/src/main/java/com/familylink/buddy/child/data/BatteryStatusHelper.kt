package com.familylink.buddy.child.data

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import org.json.JSONObject

/**
 * Snapshot of the child device's battery percentage and charging state.
 * [batteryLevel] is `0..100`, or `-1` when unknown/unavailable.
 */
data class BatteryStatus(
    val batteryLevel: Int = -1,
    val isCharging: Boolean = false
) {
    fun appendTo(json: JSONObject): JSONObject {
        json.put("batteryLevel", batteryLevel)
        json.put("isCharging", isCharging)
        return json
    }
}

/**
 * Reads device battery state via Android's sticky `ACTION_BATTERY_CHANGED` broadcast
 * (with `BatteryManager` property fallback). Requires zero runtime permissions.
 */
object BatteryStatusHelper {

    /**
     * Pure parser converting raw `ACTION_BATTERY_CHANGED` intent extras into a [BatteryStatus].
     * Returns `BatteryStatus(-1, false)` when [scale] <= 0 or [level] < 0.
     */
    fun parseBatteryIntentExtras(level: Int, scale: Int, status: Int): BatteryStatus {
        if (scale <= 0 || level < 0) {
            return BatteryStatus(batteryLevel = -1, isCharging = false)
        }
        val pct = ((level * 100f) / scale.toFloat()).toInt().coerceIn(0, 100)
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        return BatteryStatus(batteryLevel = pct, isCharging = isCharging)
    }

    /**
     * Reads the current battery level and charging status without requiring runtime permissions.
     */
    fun read(context: Context): BatteryStatus {
        return try {
            val batteryIntent = context.registerReceiver(
                null,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            )
            if (batteryIntent != null) {
                val level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                val status = batteryIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                return parseBatteryIntentExtras(level = level, scale = scale, status = status)
            }

            val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
                ?: return BatteryStatus()
            val capacity = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            val status = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATUS)
            val level = if (capacity in 0..100) capacity else -1
            val scale = if (level >= 0) 100 else -1
            parseBatteryIntentExtras(level = level, scale = scale, status = status)
        } catch (_: Throwable) {
            BatteryStatus()
        }
    }
}
