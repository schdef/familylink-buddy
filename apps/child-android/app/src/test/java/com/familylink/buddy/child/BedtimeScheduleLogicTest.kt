package com.familylink.buddy.child

import android.content.Intent
import com.familylink.buddy.child.data.AlarmTriggerType
import com.familylink.buddy.child.data.BedtimeEnforcementState
import com.familylink.buddy.child.data.BedtimeSchedule
import com.familylink.buddy.child.data.BedtimeWifiPolicy
import com.familylink.buddy.child.data.ManualOverrideMode
import com.familylink.buddy.child.data.WifiAction
import com.familylink.buddy.child.service.BedtimeScheduleReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class BedtimeScheduleLogicTest {

    @Test
    fun testDefaultValues() {
        val schedule = BedtimeSchedule()
        assertFalse(schedule.isEnabled)
        assertEquals(20, schedule.bedtimeHour)
        assertEquals(30, schedule.bedtimeMinute)
        assertEquals(6, schedule.wakeupHour)
        assertEquals(45, schedule.wakeupMinute)
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7), schedule.activeDays)
        assertFalse(schedule.isCurrentlyBlocked)
        assertTrue(schedule.isOvernight)
    }

    @Test
    fun testMapSerializationRoundtrip() {
        val original = BedtimeSchedule(
            isEnabled = true,
            bedtimeHour = 21,
            bedtimeMinute = 15,
            wakeupHour = 7,
            wakeupMinute = 0,
            activeDays = listOf(1, 2, 3, 4, 5),
            isCurrentlyBlocked = true
        )

        val map = original.toMap()
        assertEquals(true, map["isEnabled"])
        assertEquals(21, map["bedtimeHour"])
        assertEquals(15, map["bedtimeMinute"])
        assertEquals(7, map["wakeupHour"])
        assertEquals(0, map["wakeupMinute"])
        assertEquals(listOf(1, 2, 3, 4, 5), map["activeDays"])
        assertEquals(true, map["isCurrentlyBlocked"])

        val deserialized = BedtimeSchedule.fromMap(map)
        assertEquals(original, deserialized)
    }

    @Test
    fun testJsonSerializationRoundtrip() {
        val original = BedtimeSchedule(
            isEnabled = true,
            bedtimeHour = 22,
            bedtimeMinute = 0,
            wakeupHour = 8,
            wakeupMinute = 30,
            activeDays = listOf(6, 7),
            isCurrentlyBlocked = false
        )

        val json = original.toJson()
        val deserialized = BedtimeSchedule.fromJson(json)
        assertEquals(original, deserialized)
    }

    @Test
    fun testCalendarDayToIsoConversion() {
        assertEquals(7, BedtimeSchedule.calendarDayToIso(Calendar.SUNDAY))
        assertEquals(1, BedtimeSchedule.calendarDayToIso(Calendar.MONDAY))
        assertEquals(2, BedtimeSchedule.calendarDayToIso(Calendar.TUESDAY))
        assertEquals(3, BedtimeSchedule.calendarDayToIso(Calendar.WEDNESDAY))
        assertEquals(4, BedtimeSchedule.calendarDayToIso(Calendar.THURSDAY))
        assertEquals(5, BedtimeSchedule.calendarDayToIso(Calendar.FRIDAY))
        assertEquals(6, BedtimeSchedule.calendarDayToIso(Calendar.SATURDAY))

        assertEquals(Calendar.SUNDAY, BedtimeSchedule.isoToCalendarDay(7))
        assertEquals(Calendar.MONDAY, BedtimeSchedule.isoToCalendarDay(1))
        assertEquals(Calendar.SATURDAY, BedtimeSchedule.isoToCalendarDay(6))
    }

    @Test
    fun testNextBedtimeMillis_SameDayUpcoming() {
        val schedule = BedtimeSchedule(
            isEnabled = true,
            bedtimeHour = 20,
            bedtimeMinute = 30,
            wakeupHour = 6,
            wakeupMinute = 45,
            activeDays = listOf(1, 2, 3, 4, 5, 6, 7)
        )

        // Fixed point: Monday 14:00:00.000
        val mondayCal = Calendar.getInstance().apply {
            set(Calendar.YEAR, 2026)
            set(Calendar.MONTH, Calendar.OCTOBER)
            set(Calendar.DAY_OF_MONTH, 19) // Monday Oct 19, 2026
            set(Calendar.HOUR_OF_DAY, 14)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val fromMillis = mondayCal.timeInMillis

        val nextBedtimeMillis = schedule.getNextBedtimeMillis(fromMillis)

        val expectedCal = (mondayCal.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 20)
            set(Calendar.MINUTE, 30)
        }
        assertEquals(expectedCal.timeInMillis, nextBedtimeMillis)
    }

    @Test
    fun testNextBedtimeMillis_DayRollover() {
        val schedule = BedtimeSchedule(
            isEnabled = true,
            bedtimeHour = 20,
            bedtimeMinute = 30,
            wakeupHour = 6,
            wakeupMinute = 45,
            activeDays = listOf(1, 2, 3, 4, 5, 6, 7)
        )

        // Monday 21:00 (past Monday bedtime)
        val mondayCal = Calendar.getInstance().apply {
            set(Calendar.YEAR, 2026)
            set(Calendar.MONTH, Calendar.OCTOBER)
            set(Calendar.DAY_OF_MONTH, 19) // Monday
            set(Calendar.HOUR_OF_DAY, 21)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        val nextBedtimeMillis = schedule.getNextBedtimeMillis(mondayCal.timeInMillis)

        // Expected: Tuesday Oct 20 at 20:30
        val expectedCal = (mondayCal.clone() as Calendar).apply {
            add(Calendar.DAY_OF_MONTH, 1) // Tuesday
            set(Calendar.HOUR_OF_DAY, 20)
            set(Calendar.MINUTE, 30)
        }
        assertEquals(expectedCal.timeInMillis, nextBedtimeMillis)
    }

    @Test
    fun testNextBedtimeMillis_SkipInactiveDays() {
        // Only active on Friday (5)
        val schedule = BedtimeSchedule(
            isEnabled = true,
            bedtimeHour = 20,
            bedtimeMinute = 30,
            wakeupHour = 6,
            wakeupMinute = 45,
            activeDays = listOf(5)
        )

        // Monday Oct 19 at 10:00
        val mondayCal = Calendar.getInstance().apply {
            set(Calendar.YEAR, 2026)
            set(Calendar.MONTH, Calendar.OCTOBER)
            set(Calendar.DAY_OF_MONTH, 19) // Monday (1)
            set(Calendar.HOUR_OF_DAY, 10)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        val nextBedtimeMillis = schedule.getNextBedtimeMillis(mondayCal.timeInMillis)

        // Expected: Friday Oct 23 at 20:30
        val expectedCal = (mondayCal.clone() as Calendar).apply {
            set(Calendar.DAY_OF_MONTH, 23) // Friday (5)
            set(Calendar.HOUR_OF_DAY, 20)
            set(Calendar.MINUTE, 30)
        }
        assertEquals(expectedCal.timeInMillis, nextBedtimeMillis)
    }

    @Test
    fun testWakeupAndBedtimeStatus_DuringOvernightBedtime() {
        val schedule = BedtimeSchedule(
            isEnabled = true,
            bedtimeHour = 20,
            bedtimeMinute = 30,
            wakeupHour = 6,
            wakeupMinute = 45,
            activeDays = listOf(1, 2, 3, 4, 5, 6, 7)
        )

        // Monday Oct 19 at 22:30 (during bedtime)
        val mondayNightCal = Calendar.getInstance().apply {
            set(Calendar.YEAR, 2026)
            set(Calendar.MONTH, Calendar.OCTOBER)
            set(Calendar.DAY_OF_MONTH, 19)
            set(Calendar.HOUR_OF_DAY, 22)
            set(Calendar.MINUTE, 30)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        assertTrue(schedule.isBedtimeActive(mondayNightCal.timeInMillis))

        // Next wakeup should be Tuesday morning 06:45
        val nextWakeupMillis = schedule.getNextWakeupMillis(mondayNightCal.timeInMillis)
        val expectedWakeupCal = (mondayNightCal.clone() as Calendar).apply {
            add(Calendar.DAY_OF_MONTH, 1) // Tuesday
            set(Calendar.HOUR_OF_DAY, 6)
            set(Calendar.MINUTE, 45)
        }
        assertEquals(expectedWakeupCal.timeInMillis, nextWakeupMillis)
    }

    @Test
    fun testWakeupAndBedtimeStatus_EarlyMorningBeforeWakeup() {
        val schedule = BedtimeSchedule(
            isEnabled = true,
            bedtimeHour = 20,
            bedtimeMinute = 30,
            wakeupHour = 6,
            wakeupMinute = 45,
            activeDays = listOf(1, 2, 3, 4, 5, 6, 7)
        )

        // Tuesday Oct 20 at 05:00 (started Monday night, still before 06:45)
        val tuesdayMorningCal = Calendar.getInstance().apply {
            set(Calendar.YEAR, 2026)
            set(Calendar.MONTH, Calendar.OCTOBER)
            set(Calendar.DAY_OF_MONTH, 20)
            set(Calendar.HOUR_OF_DAY, 5)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        assertTrue(schedule.isBedtimeActive(tuesdayMorningCal.timeInMillis))

        val nextWakeupMillis = schedule.getNextWakeupMillis(tuesdayMorningCal.timeInMillis)
        val expectedWakeupCal = (tuesdayMorningCal.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 6)
            set(Calendar.MINUTE, 45)
        }
        assertEquals(expectedWakeupCal.timeInMillis, nextWakeupMillis)
    }

    @Test
    fun testWakeupAndBedtimeStatus_DaytimeOutsideBedtime() {
        val schedule = BedtimeSchedule(
            isEnabled = true,
            bedtimeHour = 20,
            bedtimeMinute = 30,
            wakeupHour = 6,
            wakeupMinute = 45,
            activeDays = listOf(1, 2, 3, 4, 5, 6, 7)
        )

        // Tuesday Oct 20 at 12:00
        val tuesdayNoonCal = Calendar.getInstance().apply {
            set(Calendar.YEAR, 2026)
            set(Calendar.MONTH, Calendar.OCTOBER)
            set(Calendar.DAY_OF_MONTH, 20)
            set(Calendar.HOUR_OF_DAY, 12)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        assertFalse(schedule.isBedtimeActive(tuesdayNoonCal.timeInMillis))

        // Next wakeup follows Tuesday night's bedtime -> Wednesday morning 06:45
        val nextWakeupMillis = schedule.getNextWakeupMillis(tuesdayNoonCal.timeInMillis)
        val expectedWakeupCal = (tuesdayNoonCal.clone() as Calendar).apply {
            add(Calendar.DAY_OF_MONTH, 1) // Wednesday
            set(Calendar.HOUR_OF_DAY, 6)
            set(Calendar.MINUTE, 45)
        }
        assertEquals(expectedWakeupCal.timeInMillis, nextWakeupMillis)
    }

    @Test
    fun testDisabledScheduleReturnsInactive() {
        val schedule = BedtimeSchedule(
            isEnabled = false,
            bedtimeHour = 20,
            bedtimeMinute = 30,
            wakeupHour = 6,
            wakeupMinute = 45
        )

        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 0)
        }

        assertFalse(schedule.isBedtimeActive(cal.timeInMillis))
    }

    @Test
    fun testEmptyActiveDaysReturnsMinusOne() {
        val schedule = BedtimeSchedule(
            isEnabled = true,
            activeDays = emptyList()
        )

        val now = System.currentTimeMillis()
        assertEquals(-1L, schedule.getNextBedtimeMillis(now))
        assertEquals(-1L, schedule.getNextWakeupMillis(now))
        assertFalse(schedule.isBedtimeActive(now))
    }

    @Test
    fun testBedtimeScheduleReceiverRescheduleActions() {
        assertEquals("android.intent.action.MY_PACKAGE_REPLACED", BedtimeScheduleReceiver.ACTION_MY_PACKAGE_REPLACED)
        assertTrue(BedtimeScheduleReceiver.isRescheduleAction(Intent.ACTION_BOOT_COMPLETED))
        assertTrue(BedtimeScheduleReceiver.isRescheduleAction(Intent.ACTION_MY_PACKAGE_REPLACED))
        assertTrue(BedtimeScheduleReceiver.isRescheduleAction(BedtimeScheduleReceiver.ACTION_MY_PACKAGE_REPLACED))
        assertTrue(BedtimeScheduleReceiver.isRescheduleAction(BedtimeScheduleReceiver.ACTION_QUICKBOOT_POWERON))
        assertTrue(
            BedtimeScheduleReceiver.isRescheduleAction(
                BedtimeScheduleReceiver.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
            )
        )
        assertTrue(BedtimeScheduleReceiver.isRescheduleAction(BedtimeScheduleReceiver.ACTION_TIME_CHANGED))
        assertTrue(BedtimeScheduleReceiver.isRescheduleAction(BedtimeScheduleReceiver.ACTION_TIMEZONE_CHANGED))

        assertFalse(BedtimeScheduleReceiver.isRescheduleAction(BedtimeScheduleReceiver.ACTION_TRIGGER_BEDTIME))
        assertFalse(BedtimeScheduleReceiver.isRescheduleAction(BedtimeScheduleReceiver.ACTION_TRIGGER_WAKEUP))
        assertFalse(BedtimeScheduleReceiver.isRescheduleAction(null))
        assertFalse(BedtimeScheduleReceiver.isRescheduleAction("android.intent.action.SOME_OTHER_ACTION"))
    }

    @Test
    fun testSameDayNonOvernightWakeupEqualTimesIsoDaysAndMalformedParsing() {
        // Equal bedtime & wakeup -> isOvernight == true
        val equalTimes = BedtimeSchedule(
            isEnabled = true,
            bedtimeHour = 21,
            bedtimeMinute = 0,
            wakeupHour = 21,
            wakeupMinute = 0
        )
        assertTrue(equalTimes.isOvernight)

        // Same-day non-overnight getNextWakeupMillis
        val sameDay = BedtimeSchedule(
            isEnabled = true,
            bedtimeHour = 13,
            bedtimeMinute = 0,
            wakeupHour = 15,
            wakeupMinute = 30,
            activeDays = listOf(1, 3) // Mon, Wed
        )
        assertFalse(sameDay.isOvernight)

        // Monday 14:00 -> next wakeup is Monday 15:30
        val monAfternoon = Calendar.getInstance().apply {
            set(2026, Calendar.OCTOBER, 19, 14, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val expectedMonWakeup = (monAfternoon.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 15)
            set(Calendar.MINUTE, 30)
        }
        assertEquals(expectedMonWakeup.timeInMillis, sameDay.getNextWakeupMillis(monAfternoon.timeInMillis))

        // Monday 16:00 (after Mon 15:30) -> skips Tue (2) -> Wednesday 15:30
        val monEvening = (monAfternoon.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 16)
        }
        val expectedWedWakeup = (monAfternoon.clone() as Calendar).apply {
            add(Calendar.DAY_OF_YEAR, 2)
            set(Calendar.HOUR_OF_DAY, 15)
            set(Calendar.MINUTE, 30)
        }
        assertEquals(expectedWedWakeup.timeInMillis, sameDay.getNextWakeupMillis(monEvening.timeInMillis))

        // isoToCalendarDay(2..5)
        assertEquals(Calendar.TUESDAY, BedtimeSchedule.isoToCalendarDay(2))
        assertEquals(Calendar.WEDNESDAY, BedtimeSchedule.isoToCalendarDay(3))
        assertEquals(Calendar.THURSDAY, BedtimeSchedule.isoToCalendarDay(4))
        assertEquals(Calendar.FRIDAY, BedtimeSchedule.isoToCalendarDay(5))

        // Malformed fromJson & fromMap fallbacks
        assertEquals(BedtimeSchedule(), BedtimeSchedule.fromJson(""))
        assertEquals(BedtimeSchedule(), BedtimeSchedule.fromJson("   "))
        assertEquals(BedtimeSchedule(), BedtimeSchedule.fromJson("{not-json"))
        assertEquals(BedtimeSchedule(), BedtimeSchedule.fromJson("""{"activeDays":[]}"""))
        assertEquals(
            BedtimeSchedule(),
            BedtimeSchedule.fromMap(mapOf("activeDays" to listOf("bad", null)))
        )
    }

    @Test
    fun testBedtimeWifiPolicyRemainingBranches() {
        val schedule = BedtimeSchedule(
            isEnabled = true,
            bedtimeHour = 20,
            bedtimeMinute = 30,
            wakeupHour = 6,
            wakeupMinute = 45,
            activeDays = listOf(1, 2, 3, 4, 5, 6, 7),
            isCurrentlyBlocked = true
        )
        val mondayNight = Calendar.getInstance().apply {
            set(2026, Calendar.OCTOBER, 19, 22, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val mondayDay = Calendar.getInstance().apply {
            set(2026, Calendar.OCTOBER, 19, 14, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val tuesdayMorning = Calendar.getInstance().apply {
            set(2026, Calendar.OCTOBER, 20, 8, 15, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        // 1. evaluateOnScheduleUpdate with canShowWifiPanel = false (disabling & outside window)
        val disableLocked = BedtimeWifiPolicy.evaluateOnScheduleUpdate(
            previous = schedule,
            incoming = schedule.copy(isEnabled = false),
            currentState = BedtimeEnforcementState(),
            isWifiCurrentlyOn = false,
            canShowWifiPanel = false,
            nowMillis = mondayNight
        )
        assertEquals(WifiAction.NONE, disableLocked.wifiAction)
        assertTrue(disableLocked.updatedSchedule.isCurrentlyBlocked)
        assertTrue(disableLocked.updatedEnforcementState.pendingWifiRestore)
        assertTrue(disableLocked.shouldCancelAlarms)

        val outsideLocked = BedtimeWifiPolicy.evaluateOnScheduleUpdate(
            previous = schedule,
            incoming = schedule,
            currentState = BedtimeEnforcementState(),
            isWifiCurrentlyOn = false,
            canShowWifiPanel = false,
            nowMillis = mondayDay
        )
        assertEquals(WifiAction.NONE, outsideLocked.wifiAction)
        assertTrue(outsideLocked.updatedSchedule.isCurrentlyBlocked)
        assertTrue(outsideLocked.updatedEnforcementState.pendingWifiRestore)
        assertTrue(outsideLocked.shouldScheduleAlarms)

        // 2. evaluateOnScheduleUpdate preserves MANUAL_BLOCK when disabling or updating outside window
        val manualState = BedtimeEnforcementState(overrideMode = ManualOverrideMode.MANUAL_BLOCK)
        val preserveDisable = BedtimeWifiPolicy.evaluateOnScheduleUpdate(
            previous = schedule,
            incoming = schedule.copy(isEnabled = false),
            currentState = manualState,
            isWifiCurrentlyOn = false,
            canShowWifiPanel = true,
            nowMillis = mondayDay
        )
        assertEquals(WifiAction.NONE, preserveDisable.wifiAction)
        assertTrue(preserveDisable.updatedSchedule.isCurrentlyBlocked)
        assertEquals(ManualOverrideMode.MANUAL_BLOCK, preserveDisable.updatedEnforcementState.overrideMode)

        val preserveEnabledOutside = BedtimeWifiPolicy.evaluateOnScheduleUpdate(
            previous = schedule,
            incoming = schedule,
            currentState = manualState,
            isWifiCurrentlyOn = false,
            canShowWifiPanel = true,
            nowMillis = mondayDay
        )
        assertEquals(WifiAction.NONE, preserveEnabledOutside.wifiAction)
        assertTrue(preserveEnabledOutside.updatedSchedule.isCurrentlyBlocked)
        assertEquals(ManualOverrideMode.MANUAL_BLOCK, preserveEnabledOutside.updatedEnforcementState.overrideMode)

        // 3. evaluateOnAlarmTrigger: delayed BEDTIME past wakeup while blocked restores or defers
        val delayedUnlocked = BedtimeWifiPolicy.evaluateOnAlarmTrigger(
            triggerType = AlarmTriggerType.BEDTIME,
            schedule = schedule,
            currentState = BedtimeEnforcementState(),
            isWifiCurrentlyOn = false,
            canShowWifiPanel = true,
            nowMillis = tuesdayMorning
        )
        assertEquals(WifiAction.TURN_ON, delayedUnlocked.wifiAction)
        assertFalse(delayedUnlocked.updatedSchedule.isCurrentlyBlocked)

        val delayedLocked = BedtimeWifiPolicy.evaluateOnAlarmTrigger(
            triggerType = AlarmTriggerType.BEDTIME,
            schedule = schedule,
            currentState = BedtimeEnforcementState(),
            isWifiCurrentlyOn = false,
            canShowWifiPanel = false,
            nowMillis = tuesdayMorning
        )
        assertEquals(WifiAction.NONE, delayedLocked.wifiAction)
        assertTrue(delayedLocked.updatedSchedule.isCurrentlyBlocked)
        assertTrue(delayedLocked.updatedEnforcementState.pendingWifiRestore)

        // WAKEUP while stillInBedtime == true -> no-op, schedules next alarm with buffer
        val earlyWakeup = BedtimeWifiPolicy.evaluateOnAlarmTrigger(
            triggerType = AlarmTriggerType.WAKEUP,
            schedule = schedule,
            currentState = BedtimeEnforcementState(),
            isWifiCurrentlyOn = false,
            canShowWifiPanel = true,
            nowMillis = mondayNight
        )
        assertEquals(WifiAction.NONE, earlyWakeup.wifiAction)
        assertTrue(earlyWakeup.shouldScheduleAlarms)
        assertEquals(mondayNight + BedtimeWifiPolicy.ALARM_RESCHEDULE_BUFFER_MS, earlyWakeup.minWakeupFromMillis)

        // 4. evaluateOnManualToggle when disabled
        val disabledSchedule = schedule.copy(isEnabled = false, isCurrentlyBlocked = false)
        val manualOffDisabled = BedtimeWifiPolicy.evaluateOnManualToggle(disabledSchedule, turnOn = false, nowMillis = mondayNight)
        assertEquals(WifiAction.TURN_OFF, manualOffDisabled.wifiAction)
        assertTrue(manualOffDisabled.updatedSchedule.isCurrentlyBlocked)
        assertEquals(ManualOverrideMode.MANUAL_BLOCK, manualOffDisabled.updatedEnforcementState.overrideMode)

        val manualOnDisabled = BedtimeWifiPolicy.evaluateOnManualToggle(disabledSchedule.copy(isCurrentlyBlocked = true), turnOn = true, nowMillis = mondayNight)
        assertEquals(WifiAction.TURN_ON, manualOnDisabled.wifiAction)
        assertFalse(manualOnDisabled.updatedSchedule.isCurrentlyBlocked)
        assertEquals(ManualOverrideMode.NONE, manualOnDisabled.updatedEnforcementState.overrideMode)

        // 5. evaluatePeriodicEnforcement sync inside window when Wi-Fi already off & stale MANUAL_ALLOW_WINDOW clear outside window
        val syncInside = BedtimeWifiPolicy.evaluatePeriodicEnforcement(
            schedule = schedule.copy(isCurrentlyBlocked = false),
            currentState = BedtimeEnforcementState(),
            isWifiCurrentlyOn = false,
            canShowWifiPanel = true,
            nowMillis = mondayNight
        )
        assertNotNull(syncInside)
        assertEquals(WifiAction.NONE, syncInside!!.wifiAction)
        assertTrue(syncInside.updatedSchedule.isCurrentlyBlocked)
        assertEquals(ManualOverrideMode.NONE, syncInside.updatedEnforcementState.overrideMode)

        val clearStaleAllow = BedtimeWifiPolicy.evaluatePeriodicEnforcement(
            schedule = schedule.copy(isCurrentlyBlocked = false),
            currentState = BedtimeEnforcementState(
                overrideMode = ManualOverrideMode.MANUAL_ALLOW_WINDOW,
                overrideWindowStartMillis = 12345L
            ),
            isWifiCurrentlyOn = true,
            canShowWifiPanel = true,
            nowMillis = mondayDay
        )
        assertNotNull(clearStaleAllow)
        assertEquals(WifiAction.NONE, clearStaleAllow!!.wifiAction)
        assertEquals(BedtimeEnforcementState(), clearStaleAllow.updatedEnforcementState)
    }
}
