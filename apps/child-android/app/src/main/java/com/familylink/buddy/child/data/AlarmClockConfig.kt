package com.familylink.buddy.child.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

/**
 * Configuration and scheduling math for the child tablet's remote-controlled Kid Alarm Clock.
 *
 * Active days use ISO-8601 weekday numbers:
 * 1 = Monday .. 7 = Sunday.
 * An empty [activeDays] list represents a one-time alarm that automatically disables after ringing.
 */
data class AlarmClockConfig(
    val isEnabled: Boolean = false,
    val hour: Int = 7,
    val minute: Int = 0,
    val activeDays: List<Int> = listOf(1, 2, 3, 4, 5),
    val label: String = "",
    val vibrate: Boolean = true,
    val snoozeMinutes: Int = 5,
    val isRinging: Boolean = false
) {
    val isRepeating: Boolean
        get() = activeDays.isNotEmpty()

    /**
     * Returns a sanitized copy with fields clamped to valid bounds and deduplicated sorted weekdays.
     */
    fun sanitized(): AlarmClockConfig {
        return copy(
            hour = hour.coerceIn(0, 23),
            minute = minute.coerceIn(0, 59),
            snoozeMinutes = snoozeMinutes.coerceIn(1, 30),
            activeDays = activeDays.filter { it in 1..7 }.distinct().sorted(),
            label = label.trim().take(60)
        )
    }

    /**
     * Formats the alarm time in 24-hour HH:mm representation.
     */
    fun formattedTime(): String {
        val safeHour = hour.coerceIn(0, 23)
        val safeMinute = minute.coerceIn(0, 59)
        return String.format(Locale.US, "%02d:%02d", safeHour, safeMinute)
    }

    /**
     * Computes the next trigger timestamp in epoch milliseconds strictly after [fromMillis],
     * or -1L if the alarm is disabled.
     */
    fun getNextTriggerMillis(fromMillis: Long = System.currentTimeMillis()): Long {
        if (!isEnabled) return -1L

        val safeHour = hour.coerceIn(0, 23)
        val safeMinute = minute.coerceIn(0, 59)
        val validDays = activeDays.filter { it in 1..7 }.distinct()

        if (validDays.isEmpty()) {
            // One-time alarm: today if still in the future, otherwise tomorrow.
            val candidate = Calendar.getInstance().apply {
                timeInMillis = fromMillis
                set(Calendar.HOUR_OF_DAY, safeHour)
                set(Calendar.MINUTE, safeMinute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            if (candidate.timeInMillis <= fromMillis) {
                candidate.add(Calendar.DAY_OF_YEAR, 1)
            }
            return candidate.timeInMillis
        }

        // Repeating alarm: check today + up to 7 days ahead.
        for (dayOffset in 0..7) {
            val checkCal = Calendar.getInstance().apply {
                timeInMillis = fromMillis
                add(Calendar.DAY_OF_YEAR, dayOffset)
                set(Calendar.HOUR_OF_DAY, safeHour)
                set(Calendar.MINUTE, safeMinute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val isoDay = calendarDayToIso(checkCal.get(Calendar.DAY_OF_WEEK))
            if (validDays.contains(isoDay) && checkCal.timeInMillis > fromMillis) {
                return checkCal.timeInMillis
            }
        }
        return -1L
    }

    /**
     * Serializes this configuration, [nextTriggerMillis], and runtime permission flags
     * into a JSONObject matching the LAN API.
     */
    fun toJsonObject(
        nextTriggerMillis: Long = if (isEnabled) getNextTriggerMillis() else -1L,
        canScheduleExactAlarms: Boolean = true,
        canUseFullScreenIntent: Boolean = true
    ): JSONObject {
        val daysArray = JSONArray()
        activeDays.forEach { daysArray.put(it) }
        return JSONObject().apply {
            put("isEnabled", isEnabled)
            put("hour", hour)
            put("minute", minute)
            put("activeDays", daysArray)
            put("label", label)
            put("vibrate", vibrate)
            put("snoozeMinutes", snoozeMinutes)
            put("isRinging", isRinging)
            put("nextTriggerMillis", nextTriggerMillis)
            put("canScheduleExactAlarms", canScheduleExactAlarms)
            put("canUseFullScreenIntent", canUseFullScreenIntent)
        }
    }

    /**
     * Serializes this configuration into a JSON string.
     */
    fun toJson(
        nextTriggerMillis: Long = if (isEnabled) getNextTriggerMillis() else -1L,
        canScheduleExactAlarms: Boolean = true,
        canUseFullScreenIntent: Boolean = true
    ): String {
        return toJsonObject(
            nextTriggerMillis = nextTriggerMillis,
            canScheduleExactAlarms = canScheduleExactAlarms,
            canUseFullScreenIntent = canUseFullScreenIntent
        ).toString()
    }

    companion object {
        /**
         * Converts a [java.util.Calendar] `DAY_OF_WEEK` constant (1=Sunday..7=Saturday)
         * into an ISO-8601 weekday number (1=Monday..7=Sunday).
         */
        fun calendarDayToIso(calendarDay: Int): Int {
            return if (calendarDay == Calendar.SUNDAY) 7 else calendarDay - 1
        }

        /**
         * Parses an [AlarmClockConfig] from a [JSONObject], applying defaults and sanitization.
         */
        fun fromJsonObject(obj: JSONObject): AlarmClockConfig {
            val isEnabled = when {
                obj.has("isEnabled") && !obj.isNull("isEnabled") -> obj.optBoolean("isEnabled", false)
                obj.has("enabled") && !obj.isNull("enabled") -> obj.optBoolean("enabled", false)
                else -> false
            }
            val hour = obj.optInt("hour", 7)
            val minute = obj.optInt("minute", 0)

            val activeDays = if (obj.has("activeDays") && !obj.isNull("activeDays")) {
                val arr = obj.optJSONArray("activeDays")
                if (arr != null) {
                    (0 until arr.length()).mapNotNull { idx ->
                        arr.optInt(idx, -1).takeIf { it in 1..7 }
                    }
                } else {
                    val str = obj.optString("activeDays", "")
                    if (str.isBlank()) {
                        emptyList()
                    } else {
                        str.split(",").mapNotNull { it.trim().toIntOrNull() }
                    }
                }
            } else {
                listOf(1, 2, 3, 4, 5)
            }

            val label = if (obj.has("label") && !obj.isNull("label")) {
                obj.optString("label", "")
            } else {
                ""
            }
            val vibrate = obj.optBoolean("vibrate", true)
            val snoozeMinutes = obj.optInt("snoozeMinutes", 5)
            val isRinging = obj.optBoolean("isRinging", false)

            return AlarmClockConfig(
                isEnabled = isEnabled,
                hour = hour,
                minute = minute,
                activeDays = activeDays,
                label = label,
                vibrate = vibrate,
                snoozeMinutes = snoozeMinutes,
                isRinging = isRinging
            ).sanitized()
        }

        /**
         * Parses an [AlarmClockConfig] from a raw JSON string, returning defaults on blank or invalid input.
         */
        fun fromJson(jsonStr: String): AlarmClockConfig {
            if (jsonStr.isBlank()) return AlarmClockConfig()
            return try {
                fromJsonObject(JSONObject(jsonStr))
            } catch (e: Exception) {
                AlarmClockConfig()
            }
        }
    }
}
