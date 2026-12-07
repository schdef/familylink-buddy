package com.familylink.buddy.child

import android.content.Intent
import com.familylink.buddy.child.data.AlarmClockConfig
import com.familylink.buddy.child.service.AlarmClockReceiver
import com.familylink.buddy.child.service.LocalHttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class AlarmClockLogicTest {

    private fun calendarAt(
        year: Int,
        month: Int,
        dayOfMonth: Int,
        hour: Int,
        minute: Int,
        second: Int = 0,
        millisecond: Int = 0
    ): Calendar {
        return Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month)
            set(Calendar.DAY_OF_MONTH, dayOfMonth)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, second)
            set(Calendar.MILLISECOND, millisecond)
        }
    }

    @Test
    fun testDefaultsAndFormattedTime() {
        val config = AlarmClockConfig()
        assertFalse(config.isEnabled)
        assertEquals(7, config.hour)
        assertEquals(0, config.minute)
        assertEquals(listOf(1, 2, 3, 4, 5), config.activeDays)
        assertEquals("", config.label)
        assertTrue(config.vibrate)
        assertEquals(5, config.snoozeMinutes)
        assertFalse(config.isRinging)
        assertTrue(config.isRepeating)
        assertEquals("07:00", config.formattedTime())

        val oneTime = config.copy(activeDays = emptyList(), hour = 18, minute = 5)
        assertFalse(oneTime.isRepeating)
        assertEquals("18:05", oneTime.formattedTime())
    }

    @Test
    fun testSanitizedClampsAndDeduplicates() {
        val longLabel = "  " + "A".repeat(80) + "  "
        val dirty = AlarmClockConfig(
            isEnabled = true,
            hour = 99,
            minute = -5,
            activeDays = listOf(5, 0, 2, 8, 5, 1, 2),
            label = longLabel,
            vibrate = false,
            snoozeMinutes = 120,
            isRinging = true
        )
        val clean = dirty.sanitized()
        assertEquals(23, clean.hour)
        assertEquals(0, clean.minute)
        assertEquals(listOf(1, 2, 5), clean.activeDays)
        assertEquals(60, clean.label.length)
        assertEquals("A".repeat(60), clean.label)
        assertEquals(30, clean.snoozeMinutes)
        assertFalse(clean.vibrate)
        assertTrue(clean.isRinging)

        val minClamped = AlarmClockConfig(hour = -2, minute = 75, snoozeMinutes = 0).sanitized()
        assertEquals(0, minClamped.hour)
        assertEquals(59, minClamped.minute)
        assertEquals(1, minClamped.snoozeMinutes)
    }

    @Test
    fun testJsonRoundTripAndFallbacks() {
        val original = AlarmClockConfig(
            isEnabled = true,
            hour = 6,
            minute = 45,
            activeDays = listOf(1, 3, 5),
            label = "School Morning",
            vibrate = false,
            snoozeMinutes = 10,
            isRinging = true
        )
        val json = original.toJson(nextTriggerMillis = 123456789L)
        val parsedObj = JSONObject(json)
        assertEquals(123456789L, parsedObj.getLong("nextTriggerMillis"))
        assertEquals(true, parsedObj.getBoolean("isRinging"))

        val roundTripped = AlarmClockConfig.fromJson(json)
        assertEquals(original, roundTripped)

        // One-time empty activeDays preserved across JSON round-trip
        val oneTime = original.copy(activeDays = emptyList())
        val oneTimeParsed = AlarmClockConfig.fromJson(oneTime.toJson())
        assertTrue(oneTimeParsed.activeDays.isEmpty())
        assertFalse(oneTimeParsed.isRepeating)

        // Malformed / blank JSON falls back to defaults
        assertEquals(AlarmClockConfig(), AlarmClockConfig.fromJson(""))
        assertEquals(AlarmClockConfig(), AlarmClockConfig.fromJson("{not-json"))
    }

    @Test
    fun testCalendarDayToIso() {
        assertEquals(1, AlarmClockConfig.calendarDayToIso(Calendar.MONDAY))
        assertEquals(2, AlarmClockConfig.calendarDayToIso(Calendar.TUESDAY))
        assertEquals(3, AlarmClockConfig.calendarDayToIso(Calendar.WEDNESDAY))
        assertEquals(4, AlarmClockConfig.calendarDayToIso(Calendar.THURSDAY))
        assertEquals(5, AlarmClockConfig.calendarDayToIso(Calendar.FRIDAY))
        assertEquals(6, AlarmClockConfig.calendarDayToIso(Calendar.SATURDAY))
        assertEquals(7, AlarmClockConfig.calendarDayToIso(Calendar.SUNDAY))
    }

    @Test
    fun testGetNextTriggerMillis_DisabledReturnsMinusOne() {
        val config = AlarmClockConfig(isEnabled = false, hour = 7, minute = 0)
        assertEquals(-1L, config.getNextTriggerMillis(1_700_000_000_000L))
    }

    @Test
    fun testGetNextTriggerMillis_OneTimeTodayAndTomorrow() {
        // Monday Oct 19, 2026 at 06:30
        val mondayMorning = calendarAt(2026, Calendar.OCTOBER, 19, 6, 30)
        val oneTime = AlarmClockConfig(
            isEnabled = true,
            hour = 7,
            minute = 15,
            activeDays = emptyList()
        )
        val expectedToday = calendarAt(2026, Calendar.OCTOBER, 19, 7, 15).timeInMillis
        assertEquals(expectedToday, oneTime.getNextTriggerMillis(mondayMorning.timeInMillis))

        // At exact alarm time (07:15:00.000), must schedule for tomorrow (Tuesday Oct 20)
        val atExactTime = calendarAt(2026, Calendar.OCTOBER, 19, 7, 15)
        val expectedTomorrow = calendarAt(2026, Calendar.OCTOBER, 20, 7, 15).timeInMillis
        assertEquals(expectedTomorrow, oneTime.getNextTriggerMillis(atExactTime.timeInMillis))
    }

    @Test
    fun testGetNextTriggerMillis_RepeatingSameDayAndNextDay() {
        val schoolAlarm = AlarmClockConfig(
            isEnabled = true,
            hour = 7,
            minute = 0,
            activeDays = listOf(1, 2, 3, 4, 5)
        )

        // Monday Oct 19, 2026 at 06:45 -> rings Monday at 07:00
        val beforeMonday = calendarAt(2026, Calendar.OCTOBER, 19, 6, 45)
        assertEquals(
            calendarAt(2026, Calendar.OCTOBER, 19, 7, 0).timeInMillis,
            schoolAlarm.getNextTriggerMillis(beforeMonday.timeInMillis)
        )

        // Monday Oct 19, 2026 at 08:00 -> rings Tuesday Oct 20 at 07:00
        val afterMonday = calendarAt(2026, Calendar.OCTOBER, 19, 8, 0)
        assertEquals(
            calendarAt(2026, Calendar.OCTOBER, 20, 7, 0).timeInMillis,
            schoolAlarm.getNextTriggerMillis(afterMonday.timeInMillis)
        )
    }

    @Test
    fun testGetNextTriggerMillis_RepeatingWeekWrapAroundAndEarlyDeliveryOffset() {
        val schoolAlarm = AlarmClockConfig(
            isEnabled = true,
            hour = 7,
            minute = 0,
            activeDays = listOf(1, 2, 3, 4, 5)
        )

        // Friday Oct 23, 2026 at 06:59:55 (early AlarmManager delivery 5s before 07:00)
        // With +60_000L offset -> 07:00:55 on Friday, so next trigger skips weekend to Monday Oct 26 07:00
        val earlyFriday = calendarAt(2026, Calendar.OCTOBER, 23, 6, 59, second = 55)
        val expectedMonday = calendarAt(2026, Calendar.OCTOBER, 26, 7, 0).timeInMillis
        assertEquals(
            expectedMonday,
            schoolAlarm.getNextTriggerMillis(earlyFriday.timeInMillis + 60_000L)
        )
    }

    @Test
    fun testParseSetAlarmRequest_JsonAndPartialFallback() {
        val existing = AlarmClockConfig(
            isEnabled = true,
            hour = 7,
            minute = 30,
            activeDays = listOf(1, 2, 3, 4, 5),
            label = "Wake up",
            vibrate = true,
            snoozeMinutes = 5
        )

        // Partial JSON update: change hour & clear label
        val partialBody = JSONObject().apply {
            put("hour", 8)
            put("label", "")
        }
        val partialResult = LocalHttpServer.parseSetAlarmRequest(partialBody, emptyMap(), existing)
        assertTrue(partialResult.isEnabled)
        assertEquals(8, partialResult.hour)
        assertEquals(30, partialResult.minute)
        assertEquals(listOf(1, 2, 3, 4, 5), partialResult.activeDays)
        assertEquals("", partialResult.label)
        assertTrue(partialResult.vibrate)
        assertEquals(5, partialResult.snoozeMinutes)

        // Full JSON update with one-time empty activeDays array and out-of-range values
        val fullBody = JSONObject().apply {
            put("enabled", false)
            put("hour", 25)
            put("minute", -3)
            put("activeDays", JSONArray())
            put("label", "  Weekend Trip  ")
            put("vibrate", false)
            put("snoozeMinutes", 99)
        }
        val fullResult = LocalHttpServer.parseSetAlarmRequest(fullBody, emptyMap(), existing)
        assertFalse(fullResult.isEnabled)
        assertEquals(23, fullResult.hour)
        assertEquals(0, fullResult.minute)
        assertTrue(fullResult.activeDays.isEmpty())
        assertEquals("Weekend Trip", fullResult.label)
        assertFalse(fullResult.vibrate)
        assertEquals(30, fullResult.snoozeMinutes)
    }

    @Test
    fun testParseSetAlarmRequest_QueryParams() {
        val query = mapOf(
            "isEnabled" to "1",
            "hour" to "6",
            "minute" to "15",
            "activeDays" to "6,7",
            "label" to "Soccer",
            "vibrate" to "false",
            "snoozeMinutes" to "10"
        )
        val result = LocalHttpServer.parseSetAlarmRequest(null, query, AlarmClockConfig())
        assertTrue(result.isEnabled)
        assertEquals(6, result.hour)
        assertEquals(15, result.minute)
        assertEquals(listOf(6, 7), result.activeDays)
        assertEquals("Soccer", result.label)
        assertFalse(result.vibrate)
        assertEquals(10, result.snoozeMinutes)

        // Empty activeDays query param -> one-time alarm
        val oneTime = LocalHttpServer.parseSetAlarmRequest(
            null,
            mapOf("activeDays" to ""),
            AlarmClockConfig(activeDays = listOf(1, 2, 3))
        )
        assertTrue(oneTime.activeDays.isEmpty())
    }

    @Test
    fun testParseToggleAlarmRequest() {
        // Omitted -> flips current state
        assertTrue(LocalHttpServer.parseToggleAlarmRequest(null, emptyMap(), currentEnabled = false))
        assertFalse(LocalHttpServer.parseToggleAlarmRequest(null, emptyMap(), currentEnabled = true))

        // Explicit JSON boolean
        assertFalse(
            LocalHttpServer.parseToggleAlarmRequest(
                JSONObject().put("enabled", false),
                emptyMap(),
                currentEnabled = false
            )
        )
        assertTrue(
            LocalHttpServer.parseToggleAlarmRequest(
                JSONObject().put("isEnabled", true),
                emptyMap(),
                currentEnabled = false
            )
        )

        // Query params
        assertTrue(
            LocalHttpServer.parseToggleAlarmRequest(
                null,
                mapOf("enabled" to "1"),
                currentEnabled = false
            )
        )
        assertFalse(
            LocalHttpServer.parseToggleAlarmRequest(
                null,
                mapOf("isEnabled" to "false"),
                currentEnabled = true
            )
        )
    }

    @Test
    fun testAlarmClockReceiverIsRescheduleAction() {
        assertTrue(AlarmClockReceiver.isRescheduleAction(Intent.ACTION_BOOT_COMPLETED))
        assertTrue(AlarmClockReceiver.isRescheduleAction(AlarmClockReceiver.ACTION_MY_PACKAGE_REPLACED))
        assertTrue(AlarmClockReceiver.isRescheduleAction(AlarmClockReceiver.ACTION_QUICKBOOT_POWERON))
        assertTrue(
            AlarmClockReceiver.isRescheduleAction(
                AlarmClockReceiver.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
            )
        )
        assertTrue(AlarmClockReceiver.isRescheduleAction(AlarmClockReceiver.ACTION_TIME_CHANGED))
        assertTrue(AlarmClockReceiver.isRescheduleAction(AlarmClockReceiver.ACTION_TIMEZONE_CHANGED))

        assertFalse(AlarmClockReceiver.isRescheduleAction(null))
        assertFalse(AlarmClockReceiver.isRescheduleAction(""))
        assertFalse(AlarmClockReceiver.isRescheduleAction(AlarmClockReceiver.ACTION_TRIGGER_KID_ALARM))
        assertFalse(AlarmClockReceiver.isRescheduleAction(AlarmClockReceiver.ACTION_SNOOZE_KID_ALARM))
    }

    @Test
    fun testToJsonObjectIncludesPermissionFlags() {
        val config = AlarmClockConfig(isEnabled = true, hour = 6, minute = 40)

        val defaultObj = config.toJsonObject(nextTriggerMillis = 123456L)
        assertTrue(defaultObj.getBoolean("canScheduleExactAlarms"))
        assertTrue(defaultObj.getBoolean("canUseFullScreenIntent"))

        val restrictedObj = config.toJsonObject(
            nextTriggerMillis = 123456L,
            canScheduleExactAlarms = false,
            canUseFullScreenIntent = false
        )
        assertFalse(restrictedObj.getBoolean("canScheduleExactAlarms"))
        assertFalse(restrictedObj.getBoolean("canUseFullScreenIntent"))
    }
}
