package com.familylink.buddy.child.data

import android.content.Context

/**
 * Persists lightweight runtime enforcement metadata (manual overrides and deferred Wi-Fi restores)
 * in SharedPreferences for synchronous access by BroadcastReceivers and AccessibilityService.
 */
object BedtimeEnforcementStore {
    private const val PREFS_NAME = "bedtime_enforcement_prefs"
    private const val KEY_OVERRIDE_MODE = "override_mode"
    private const val KEY_OVERRIDE_WINDOW_START = "override_window_start"
    private const val KEY_PENDING_WIFI_RESTORE = "pending_wifi_restore"

    fun load(context: Context): BedtimeEnforcementState {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val modeName = prefs.getString(KEY_OVERRIDE_MODE, ManualOverrideMode.NONE.name)
        val mode = try {
            ManualOverrideMode.valueOf(modeName ?: ManualOverrideMode.NONE.name)
        } catch (_: Exception) {
            ManualOverrideMode.NONE
        }
        val windowStart = prefs.getLong(KEY_OVERRIDE_WINDOW_START, -1L)
        val pendingRestore = prefs.getBoolean(KEY_PENDING_WIFI_RESTORE, false)
        return BedtimeEnforcementState(
            overrideMode = mode,
            overrideWindowStartMillis = windowStart,
            pendingWifiRestore = pendingRestore
        )
    }

    fun save(context: Context, state: BedtimeEnforcementState) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_OVERRIDE_MODE, state.overrideMode.name)
            .putLong(KEY_OVERRIDE_WINDOW_START, state.overrideWindowStartMillis)
            .putBoolean(KEY_PENDING_WIFI_RESTORE, state.pendingWifiRestore)
            .apply()
    }
}
