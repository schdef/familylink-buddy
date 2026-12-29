package com.familylink.buddy.child.data

import org.json.JSONObject

/**
 * Policy configuration for Always-On Wi-Fi Lock & Tamper Alerts (#10).
 */
data class ConnectivityTamperPolicy(
    val wifiLockEnabled: Boolean = false,
    val autoRecoverWifi: Boolean = true
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("wifiLockEnabled", wifiLockEnabled)
        put("autoRecoverWifi", autoRecoverWifi)
    }

    companion object {
        fun fromJson(json: JSONObject?): ConnectivityTamperPolicy {
            if (json == null) return ConnectivityTamperPolicy()
            return ConnectivityTamperPolicy(
                wifiLockEnabled = json.optBoolean("wifiLockEnabled", false),
                autoRecoverWifi = json.optBoolean("autoRecoverWifi", true)
            )
        }
    }
}

/**
 * Persistent record of a Wi-Fi disabled or Airplane Mode tamper event.
 */
data class ConnectivityTamperEvent(
    val id: String,
    val type: String,
    val timestampMillis: Long,
    val restoredAtMillis: Long = 0L,
    val offlineDurationSec: Long = 0L,
    val autoRecovered: Boolean = false,
    val acknowledged: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("type", type)
        put("timestampMillis", timestampMillis)
        put("restoredAtMillis", restoredAtMillis)
        put("offlineDurationSec", offlineDurationSec)
        put("autoRecovered", autoRecovered)
        put("acknowledged", acknowledged)
    }

    companion object {
        const val TYPE_WIFI_DISABLED = "wifi_disabled"
        const val TYPE_AIRPLANE_MODE_ON = "airplane_mode_on"

        fun fromJson(json: JSONObject): ConnectivityTamperEvent {
            val rawType = json.optString("type", TYPE_WIFI_DISABLED)
            val type = if (rawType == TYPE_AIRPLANE_MODE_ON) TYPE_AIRPLANE_MODE_ON else TYPE_WIFI_DISABLED
            return ConnectivityTamperEvent(
                id = json.optString("id", ""),
                type = type,
                timestampMillis = json.optLong("timestampMillis", 0L).coerceAtLeast(0L),
                restoredAtMillis = json.optLong("restoredAtMillis", 0L).coerceAtLeast(0L),
                offlineDurationSec = json.optLong("offlineDurationSec", 0L).coerceAtLeast(0L),
                autoRecovered = json.optBoolean("autoRecovered", false),
                acknowledged = json.optBoolean("acknowledged", false)
            )
        }
    }
}

/**
 * Result returned by [ConnectivityTamperManager] after evaluating a radio state transition
 * or pending auto-recovery check.
 */
data class TamperWatchdogAction(
    val shouldTriggerWifiAutoRecovery: Boolean = false,
    val loggedEvent: ConnectivityTamperEvent? = null,
    val restoredEvent: ConnectivityTamperEvent? = null
)
