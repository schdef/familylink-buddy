package com.familylink.buddy.child

import com.familylink.buddy.child.data.AccessibilityNodeSnapshot
import com.familylink.buddy.child.data.AlarmTriggerType
import com.familylink.buddy.child.data.BedtimeEnforcementState
import com.familylink.buddy.child.data.BedtimeSchedule
import com.familylink.buddy.child.data.BedtimeWifiPolicy
import com.familylink.buddy.child.data.ManualOverrideMode
import com.familylink.buddy.child.data.SwitchClickDecision
import com.familylink.buddy.child.data.WifiAction
import com.familylink.buddy.child.data.WifiSwitchNodeMatcher
import com.familylink.buddy.child.service.LocalHttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class BedtimeWifiEnforcementTest {

    private fun calMillis(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
        second: Int = 0,
        millis: Int = 0
    ): Long {
        return Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, second)
            set(Calendar.MILLISECOND, millis)
        }.timeInMillis
    }

    // -------------------------------------------------------------------------
    // 1. BedtimeSchedule.getCurrentBedtimeWindowStartMillis
    // -------------------------------------------------------------------------

    @Test
    fun testGetCurrentBedtimeWindowStartMillis_overnightPreAndPostMidnightAndBoundaries() {
        val schedule = BedtimeSchedule(
            isEnabled = true,
            bedtimeHour = 20,
            bedtimeMinute = 30,
            wakeupHour = 6,
            wakeupMinute = 45,
            activeDays = listOf(1, 2, 3, 4, 5) // Mon-Fri
        )

        val mondayStart = calMillis(2026, Calendar.OCTOBER, 19, 20, 30)
        // Exact start boundary
        assertEquals(mondayStart, schedule.getCurrentBedtimeWindowStartMillis(mondayStart))
        // Pre-midnight
        assertEquals(mondayStart, schedule.getCurrentBedtimeWindowStartMillis(calMillis(2026, Calendar.OCTOBER, 19, 23, 15)))
        // Post-midnight Tuesday early morning (still Monday's window)
        assertEquals(mondayStart, schedule.getCurrentBedtimeWindowStartMillis(calMillis(2026, Calendar.OCTOBER, 20, 4, 0)))
        // Just before wakeup
        assertEquals(mondayStart, schedule.getCurrentBedtimeWindowStartMillis(calMillis(2026, Calendar.OCTOBER, 20, 6, 44, 59, 999)))
        // Exact wakeup boundary -> inactive
        assertNull(schedule.getCurrentBedtimeWindowStartMillis(calMillis(2026, Calendar.OCTOBER, 20, 6, 45)))
        // Just before bedtime
        assertNull(schedule.getCurrentBedtimeWindowStartMillis(calMillis(2026, Calendar.OCTOBER, 19, 20, 29, 59, 999)))
        // Saturday night (inactive day 6)
        assertNull(schedule.getCurrentBedtimeWindowStartMillis(calMillis(2026, Calendar.OCTOBER, 24, 22, 0)))
        // Disabled schedule
        assertNull(schedule.copy(isEnabled = false).getCurrentBedtimeWindowStartMillis(calMillis(2026, Calendar.OCTOBER, 19, 22, 0)))
    }

    @Test
    fun testGetCurrentBedtimeWindowStartMillis_sameDayWindow() {
        val schedule = BedtimeSchedule(
            isEnabled = true,
            bedtimeHour = 13,
            bedtimeMinute = 0,
            wakeupHour = 15,
            wakeupMinute = 30,
            activeDays = listOf(1, 2, 3, 4, 5, 6, 7)
        )
        assertFalse(schedule.isOvernight)
        val start = calMillis(2026, Calendar.OCTOBER, 19, 13, 0)
        assertEquals(start, schedule.getCurrentBedtimeWindowStartMillis(calMillis(2026, Calendar.OCTOBER, 19, 14, 0)))
        assertNull(schedule.getCurrentBedtimeWindowStartMillis(calMillis(2026, Calendar.OCTOBER, 19, 15, 30)))
    }

    // -------------------------------------------------------------------------
    // 2. BedtimeWifiPolicy.evaluateOnScheduleUpdate
    // -------------------------------------------------------------------------

    @Test
    fun testEvaluateOnScheduleUpdate_enablingDuringActiveBedtimeTurnsWifiOffImmediately() {
        val prev = BedtimeSchedule(isEnabled = false, isCurrentlyBlocked = false)
        val incoming = BedtimeSchedule(
            isEnabled = true,
            bedtimeHour = 20,
            bedtimeMinute = 30,
            wakeupHour = 6,
            wakeupMinute = 45,
            activeDays = listOf(1, 2, 3, 4, 5, 6, 7)
        )
        val now = calMillis(2026, Calendar.OCTOBER, 19, 21, 15) // Monday 21:15

        val decision = BedtimeWifiPolicy.evaluateOnScheduleUpdate(
            previous = prev,
            incoming = incoming,
            currentState = BedtimeEnforcementState(),
            isWifiCurrentlyOn = true,
            canShowWifiPanel = true,
            nowMillis = now
        )

        assertEquals(WifiAction.TURN_OFF, decision.wifiAction)
        assertTrue(decision.updatedSchedule.isCurrentlyBlocked)
        assertTrue(decision.shouldScheduleAlarms)
        assertFalse(decision.shouldCancelAlarms)
    }

    @Test
    fun testEvaluateOnScheduleUpdate_enablingOutsideBedtimeDoesNotTurnWifiOff() {
        val prev = BedtimeSchedule(isEnabled = false, isCurrentlyBlocked = false)
        val incoming = BedtimeSchedule(
            isEnabled = true,
            bedtimeHour = 20,
            bedtimeMinute = 30,
            wakeupHour = 6,
            wakeupMinute = 45
        )
        val now = calMillis(2026, Calendar.OCTOBER, 19, 14, 0) // Monday 14:00

        val decision = BedtimeWifiPolicy.evaluateOnScheduleUpdate(
            previous = prev,
            incoming = incoming,
            currentState = BedtimeEnforcementState(),
            isWifiCurrentlyOn = true,
            canShowWifiPanel = true,
            nowMillis = now
        )

        assertEquals(WifiAction.NONE, decision.wifiAction)
        assertFalse(decision.updatedSchedule.isCurrentlyBlocked)
        assertTrue(decision.shouldScheduleAlarms)
    }

    @Test
    fun testEvaluateOnScheduleUpdate_movingBedtimeEarlierIntoCurrentTimeTurnsWifiOff() {
        val prev = BedtimeSchedule(
            isEnabled = true,
            bedtimeHour = 22,
            bedtimeMinute = 0,
            wakeupHour = 7,
            wakeupMinute = 0,
            isCurrentlyBlocked = false
        )
        val incoming = prev.copy(bedtimeHour = 20, bedtimeMinute = 30)
        val now = calMillis(2026, Calendar.OCTOBER, 19, 21, 0)

        val decision = BedtimeWifiPolicy.evaluateOnScheduleUpdate(
            previous = prev,
            incoming = incoming,
            currentState = BedtimeEnforcementState(),
            isWifiCurrentlyOn = true,
            canShowWifiPanel = true,
            nowMillis = now
        )

        assertEquals(WifiAction.TURN_OFF, decision.wifiAction)
        assertTrue(decision.updatedSchedule.isCurrentlyBlocked)
    }

    @Test
    fun testEvaluateOnScheduleUpdate_disablingWhileBlockedRestoresWifiOnAndCancelsAlarms() {
        val prev = BedtimeSchedule(
            isEnabled = true,
            bedtimeHour = 20,
            bedtimeMinute = 30,
            wakeupHour = 6,
            wakeupMinute = 45,
            isCurrentlyBlocked = true
        )
        val incoming = prev.copy(isEnabled = false, isCurrentlyBlocked = false)
        val now = calMillis(2026, Calendar.OCTOBER, 19, 22, 0)

        val decision = BedtimeWifiPolicy.evaluateOnScheduleUpdate(
            previous = prev,
            incoming = incoming,
            currentState = BedtimeEnforcementState(),
            isWifiCurrentlyOn = false,
            canShowWifiPanel = true,
            nowMillis = now
        )

        assertEquals(WifiAction.TURN_ON, decision.wifiAction)
        assertFalse(decision.updatedSchedule.isCurrentlyBlocked)
        assertTrue(decision.shouldCancelAlarms)
        assertFalse(decision.shouldScheduleAlarms)
    }

    @Test
    fun testEvaluateOnScheduleUpdate_removingTodayFromActiveDaysWhileBlockedRestoresWifi() {
        val prev = BedtimeSchedule(
            isEnabled = true,
            bedtimeHour = 20,
            bedtimeMinute = 30,
            wakeupHour = 6,
            wakeupMinute = 45,
            activeDays = listOf(1, 2, 3, 4, 5, 6, 7),
            isCurrentlyBlocked = true
        )
        // Remove Monday (1) while it is Monday 21:00
        val incoming = prev.copy(activeDays = listOf(2, 3, 4, 5), isCurrentlyBlocked = false)
        val now = calMillis(2026, Calendar.OCTOBER, 19, 21, 0) // Monday

        val decision = BedtimeWifiPolicy.evaluateOnScheduleUpdate(
            previous = prev,
            incoming = incoming,
            currentState = BedtimeEnforcementState(),
            isWifiCurrentlyOn = false,
            canShowWifiPanel = true,
            nowMillis = now
        )

        assertEquals(WifiAction.TURN_ON, decision.wifiAction)
        assertFalse(decision.updatedSchedule.isCurrentlyBlocked)
        assertTrue(decision.shouldScheduleAlarms)
    }

    @Test
    fun testEvaluateOnScheduleUpdate_wifiAlreadyOffDoesNotRequestToggleButMarksBlocked() {
        val prev = BedtimeSchedule(isEnabled = false, isCurrentlyBlocked = false)
        val incoming = prev.copy(isEnabled = true)
        val now = calMillis(2026, Calendar.OCTOBER, 19, 22, 0)

        val decision = BedtimeWifiPolicy.evaluateOnScheduleUpdate(
            previous = prev,
            incoming = incoming,
            currentState = BedtimeEnforcementState(),
            isWifiCurrentlyOn = false,
            canShowWifiPanel = true,
            nowMillis = now
        )

        assertEquals(WifiAction.NONE, decision.wifiAction)
        assertTrue(decision.updatedSchedule.isCurrentlyBlocked)
    }

    @Test
    fun testEvaluateOnScheduleUpdate_emptyActiveDaysCancelsAlarms() {
        val prev = BedtimeSchedule(isEnabled = true, activeDays = listOf(1, 2, 3), isCurrentlyBlocked = false)
        val incoming = prev.copy(activeDays = emptyList())
        val now = calMillis(2026, Calendar.OCTOBER, 19, 14, 0)

        val decision = BedtimeWifiPolicy.evaluateOnScheduleUpdate(
            previous = prev,
            incoming = incoming,
            currentState = BedtimeEnforcementState(),
            isWifiCurrentlyOn = true,
            canShowWifiPanel = true,
            nowMillis = now
        )

        assertEquals(WifiAction.NONE, decision.wifiAction)
        assertTrue(decision.shouldCancelAlarms)
        assertFalse(decision.shouldScheduleAlarms)
    }

    // -------------------------------------------------------------------------
    // 3. BedtimeWifiPolicy.evaluateOnAlarmTrigger
    // -------------------------------------------------------------------------

    @Test
    fun testEvaluateOnAlarmTrigger_bedtimeNormalAndEarlyJitterDoesNotDoubleFire() {
        val schedule = BedtimeSchedule(
            isEnabled = true,
            bedtimeHour = 20,
            bedtimeMinute = 30,
            wakeupHour = 6,
            wakeupMinute = 45,
            activeDays = listOf(1, 2, 3, 4, 5, 6, 7)
        )
        // Fire 50ms early (20:29:59.950 on Monday)
        val jitterNow = calMillis(2026, Calendar.OCTOBER, 19, 20, 29, 59, 950)

        val decision = BedtimeWifiPolicy.evaluateOnAlarmTrigger(
            triggerType = AlarmTriggerType.BEDTIME,
            schedule = schedule,
            currentState = BedtimeEnforcementState(),
            isWifiCurrentlyOn = true,
            canShowWifiPanel = true,
            nowMillis = jitterNow
        )

        assertEquals(WifiAction.TURN_OFF, decision.wifiAction)
        assertTrue(decision.updatedSchedule.isCurrentlyBlocked)
        assertTrue(decision.shouldScheduleAlarms)
        assertNotNull(decision.minBedtimeFromMillis)
        val nextBedtime = schedule.getNextBedtimeMillis(maxOf(jitterNow, decision.minBedtimeFromMillis!!))
        val expectedTuesday = calMillis(2026, Calendar.OCTOBER, 20, 20, 30)
        assertEquals(expectedTuesday, nextBedtime)
    }

    @Test
    fun testEvaluateOnAlarmTrigger_bedtimeWhenDisabledCancelsAndNoOps() {
        val schedule = BedtimeSchedule(isEnabled = false)
        val now = calMillis(2026, Calendar.OCTOBER, 19, 20, 30)

        val decision = BedtimeWifiPolicy.evaluateOnAlarmTrigger(
            triggerType = AlarmTriggerType.BEDTIME,
            schedule = schedule,
            currentState = BedtimeEnforcementState(),
            isWifiCurrentlyOn = true,
            canShowWifiPanel = true,
            nowMillis = now
        )

        assertEquals(WifiAction.NONE, decision.wifiAction)
        assertTrue(decision.shouldCancelAlarms)
        assertFalse(decision.shouldScheduleAlarms)
    }

    @Test
    fun testEvaluateOnAlarmTrigger_dozeDelayedBedtimePastWakeupDoesNotTurnWifiOff() {
        val schedule = BedtimeSchedule(
            isEnabled = true,
            bedtimeHour = 20,
            bedtimeMinute = 30,
            wakeupHour = 6,
            wakeupMinute = 45,
            activeDays = listOf(1, 2, 3, 4, 5, 6, 7),
            isCurrentlyBlocked = false
        )
        val delayedMorning = calMillis(2026, Calendar.OCTOBER, 20, 8, 15)

        val decision = BedtimeWifiPolicy.evaluateOnAlarmTrigger(
            triggerType = AlarmTriggerType.BEDTIME,
            schedule = schedule,
            currentState = BedtimeEnforcementState(),
            isWifiCurrentlyOn = true,
            canShowWifiPanel = true,
            nowMillis = delayedMorning
        )

        assertEquals(WifiAction.NONE, decision.wifiAction)
        assertFalse(decision.updatedSchedule.isCurrentlyBlocked)
        assertTrue(decision.shouldScheduleAlarms)
    }

    @Test
    fun testEvaluateOnAlarmTrigger_wakeupNormalAndScreenLockedDeferred() {
        val schedule = BedtimeSchedule(
            isEnabled = true,
            bedtimeHour = 20,
            bedtimeMinute = 30,
            wakeupHour = 6,
            wakeupMinute = 45,
            isCurrentlyBlocked = true
        )
        val wakeupNow = calMillis(2026, Calendar.OCTOBER, 20, 6, 45)

        // Screen unlocked -> turns Wi-Fi ON
        val unlockedDecision = BedtimeWifiPolicy.evaluateOnAlarmTrigger(
            triggerType = AlarmTriggerType.WAKEUP,
            schedule = schedule,
            currentState = BedtimeEnforcementState(),
            isWifiCurrentlyOn = false,
            canShowWifiPanel = true,
            nowMillis = wakeupNow
        )
        assertEquals(WifiAction.TURN_ON, unlockedDecision.wifiAction)
        assertFalse(unlockedDecision.updatedSchedule.isCurrentlyBlocked)
        assertFalse(unlockedDecision.updatedEnforcementState.pendingWifiRestore)

        // Screen locked -> defers restore until unlock
        val lockedDecision = BedtimeWifiPolicy.evaluateOnAlarmTrigger(
            triggerType = AlarmTriggerType.WAKEUP,
            schedule = schedule,
            currentState = BedtimeEnforcementState(),
            isWifiCurrentlyOn = false,
            canShowWifiPanel = false,
            nowMillis = wakeupNow
        )
        assertEquals(WifiAction.NONE, lockedDecision.wifiAction)
        assertTrue(lockedDecision.updatedSchedule.isCurrentlyBlocked)
        assertTrue(lockedDecision.updatedEnforcementState.pendingWifiRestore)
    }

    // -------------------------------------------------------------------------
    // 4. BedtimeWifiPolicy.evaluateOnManualToggle & Periodic Enforcement
    // -------------------------------------------------------------------------

    @Test
    fun testEvaluateOnManualToggle_daytimeBlockAndBedtimeAllowOverrides() {
        val schedule = BedtimeSchedule(
            isEnabled = true,
            bedtimeHour = 20,
            bedtimeMinute = 30,
            wakeupHour = 6,
            wakeupMinute = 45
        )

        val daytime = calMillis(2026, Calendar.OCTOBER, 19, 14, 0)
        val daytimeBlock = BedtimeWifiPolicy.evaluateOnManualToggle(schedule, turnOn = false, nowMillis = daytime)
        assertEquals(WifiAction.TURN_OFF, daytimeBlock.wifiAction)
        assertTrue(daytimeBlock.updatedSchedule.isCurrentlyBlocked)
        assertEquals(ManualOverrideMode.MANUAL_BLOCK, daytimeBlock.updatedEnforcementState.overrideMode)

        val night = calMillis(2026, Calendar.OCTOBER, 19, 22, 0)
        val nightStart = calMillis(2026, Calendar.OCTOBER, 19, 20, 30)
        val nightAllow = BedtimeWifiPolicy.evaluateOnManualToggle(schedule.copy(isCurrentlyBlocked = true), turnOn = true, nowMillis = night)
        assertEquals(WifiAction.TURN_ON, nightAllow.wifiAction)
        assertFalse(nightAllow.updatedSchedule.isCurrentlyBlocked)
        assertEquals(ManualOverrideMode.MANUAL_ALLOW_WINDOW, nightAllow.updatedEnforcementState.overrideMode)
        assertEquals(nightStart, nightAllow.updatedEnforcementState.overrideWindowStartMillis)
    }

    @Test
    fun testEvaluatePeriodicEnforcement_reEnforcesChildReenableAndRespectsOverridesAndRestoresOnUnlock() {
        val schedule = BedtimeSchedule(
            isEnabled = true,
            bedtimeHour = 20,
            bedtimeMinute = 30,
            wakeupHour = 6,
            wakeupMinute = 45,
            isCurrentlyBlocked = true
        )
        val mondayNight = calMillis(2026, Calendar.OCTOBER, 19, 22, 0)
        val mondayStart = calMillis(2026, Calendar.OCTOBER, 19, 20, 30)

        // Child re-enables Wi-Fi during bedtime (no parent override) -> TURN_OFF
        val reEnforce = BedtimeWifiPolicy.evaluatePeriodicEnforcement(
            schedule = schedule,
            currentState = BedtimeEnforcementState(),
            isWifiCurrentlyOn = true,
            canShowWifiPanel = true,
            nowMillis = mondayNight
        )
        assertNotNull(reEnforce)
        assertEquals(WifiAction.TURN_OFF, reEnforce!!.wifiAction)

        // Parent manually unblocked for tonight -> respected (null)
        val allowTonight = BedtimeEnforcementState(
            overrideMode = ManualOverrideMode.MANUAL_ALLOW_WINDOW,
            overrideWindowStartMillis = mondayStart
        )
        assertNull(
            BedtimeWifiPolicy.evaluatePeriodicEnforcement(
                schedule = schedule.copy(isCurrentlyBlocked = false),
                currentState = allowTonight,
                isWifiCurrentlyOn = true,
                canShowWifiPanel = true,
                nowMillis = mondayNight
            )
        )

        // Next night (Tuesday 21:00) -> old override expired -> TURN_OFF
        val tuesdayNight = calMillis(2026, Calendar.OCTOBER, 20, 21, 0)
        val nextNightDecision = BedtimeWifiPolicy.evaluatePeriodicEnforcement(
            schedule = schedule.copy(isCurrentlyBlocked = false),
            currentState = allowTonight,
            isWifiCurrentlyOn = true,
            canShowWifiPanel = true,
            nowMillis = tuesdayNight
        )
        assertNotNull(nextNightDecision)
        assertEquals(WifiAction.TURN_OFF, nextNightDecision!!.wifiAction)
        assertEquals(ManualOverrideMode.NONE, nextNightDecision.updatedEnforcementState.overrideMode)

        // Daytime manual block -> respected (null)
        val daytime = calMillis(2026, Calendar.OCTOBER, 20, 14, 0)
        assertNull(
            BedtimeWifiPolicy.evaluatePeriodicEnforcement(
                schedule = schedule.copy(isCurrentlyBlocked = true),
                currentState = BedtimeEnforcementState(overrideMode = ManualOverrideMode.MANUAL_BLOCK),
                isWifiCurrentlyOn = false,
                canShowWifiPanel = true,
                nowMillis = daytime
            )
        )

        // Unlock after deferred wakeup restore -> TURN_ON
        val restoreDecision = BedtimeWifiPolicy.evaluatePeriodicEnforcement(
            schedule = schedule.copy(isEnabled = false, isCurrentlyBlocked = true),
            currentState = BedtimeEnforcementState(pendingWifiRestore = true),
            isWifiCurrentlyOn = false,
            canShowWifiPanel = true,
            nowMillis = daytime
        )
        assertNotNull(restoreDecision)
        assertEquals(WifiAction.TURN_ON, restoreDecision!!.wifiAction)
        assertFalse(restoreDecision.updatedSchedule.isCurrentlyBlocked)
        assertFalse(restoreDecision.updatedEnforcementState.pendingWifiRestore)

        // Screen locked -> null (do not launch panel behind keyguard)
        assertNull(
            BedtimeWifiPolicy.evaluatePeriodicEnforcement(
                schedule = schedule,
                currentState = BedtimeEnforcementState(),
                isWifiCurrentlyOn = true,
                canShowWifiPanel = false,
                nowMillis = mondayNight
            )
        )
    }

    // -------------------------------------------------------------------------
    // 5. WifiSwitchNodeMatcher
    // -------------------------------------------------------------------------

    @Test
    fun testWifiSwitchNodeMatcher_packageFilteringAndSwitchSelection() {
        assertFalse(WifiSwitchNodeMatcher.isAllowedWifiSettingsPackage("com.android.chrome"))
        assertFalse(WifiSwitchNodeMatcher.isAllowedWifiSettingsPackage("com.roblox.client"))
        assertFalse(WifiSwitchNodeMatcher.isAllowedWifiSettingsPackage("com.familylink.buddy.child"))
        assertFalse(WifiSwitchNodeMatcher.isAllowedWifiSettingsPackage(null))
        assertTrue(WifiSwitchNodeMatcher.isAllowedWifiSettingsPackage("com.android.settings"))
        assertTrue(WifiSwitchNodeMatcher.isAllowedWifiSettingsPackage("com.android.systemui"))
        assertTrue(WifiSwitchNodeMatcher.isAllowedWifiSettingsPackage("com.google.android.settings"))

        // Android 12-14 Internet Connectivity panel: Mobile data row comes FIRST, Wi-Fi row comes SECOND
        // with sibling TextViews inside each row LinearLayout.
        val internetPanelTree = AccessibilityNodeSnapshot(
            id = 0,
            className = "android.widget.FrameLayout",
            text = null,
            contentDescription = null,
            isCheckable = false,
            isChecked = false,
            isClickable = false,
            children = listOf(
                AccessibilityNodeSnapshot(
                    id = 1,
                    className = "android.widget.LinearLayout",
                    text = null,
                    contentDescription = null,
                    isCheckable = false,
                    isChecked = false,
                    isClickable = true,
                    children = listOf(
                        AccessibilityNodeSnapshot(2, "android.widget.TextView", "Mobile data", null, false, false, false),
                        AccessibilityNodeSnapshot(3, "android.widget.Switch", null, null, true, true, true)
                    )
                ),
                AccessibilityNodeSnapshot(
                    id = 4,
                    className = "android.widget.LinearLayout",
                    text = null,
                    contentDescription = null,
                    isCheckable = false,
                    isChecked = false,
                    isClickable = true,
                    children = listOf(
                        AccessibilityNodeSnapshot(5, "android.widget.TextView", "Wi-Fi", null, false, false, false),
                        AccessibilityNodeSnapshot(6, "android.widget.Switch", null, null, true, true, true)
                    )
                )
            )
        )
        assertEquals(6, WifiSwitchNodeMatcher.findWifiSwitchNodeId(internetPanelTree))

        // German Settings list with excluded WLAN sub-option first and real WLAN toggle second
        val germanSettingsTree = AccessibilityNodeSnapshot(
            id = 10,
            className = "androidx.recyclerview.widget.RecyclerView",
            text = null,
            contentDescription = null,
            isCheckable = false,
            isChecked = false,
            isClickable = false,
            children = listOf(
                AccessibilityNodeSnapshot(
                    id = 11,
                    className = "android.widget.LinearLayout",
                    text = null,
                    contentDescription = null,
                    isCheckable = false,
                    isChecked = false,
                    isClickable = true,
                    children = listOf(
                        AccessibilityNodeSnapshot(12, "android.widget.TextView", "WLAN automatisch aktivieren", null, false, false, false),
                        AccessibilityNodeSnapshot(13, "android.widget.Switch", null, null, true, false, true)
                    )
                ),
                AccessibilityNodeSnapshot(
                    id = 14,
                    className = "android.widget.LinearLayout",
                    text = null,
                    contentDescription = null,
                    isCheckable = false,
                    isChecked = false,
                    isClickable = true,
                    children = listOf(
                        AccessibilityNodeSnapshot(15, "android.widget.TextView", "WLAN", null, false, false, false),
                        AccessibilityNodeSnapshot(16, "android.widget.Switch", null, null, true, true, true)
                    )
                )
            )
        )
        assertEquals(16, WifiSwitchNodeMatcher.findWifiSwitchNodeId(germanSettingsTree))

        // Single switch panel without explicit Wi-Fi label -> fallback picks it
        val singleSwitchPanel = AccessibilityNodeSnapshot(
            id = 20,
            className = "android.widget.LinearLayout",
            text = null,
            contentDescription = null,
            isCheckable = false,
            isChecked = false,
            isClickable = false,
            children = listOf(
                AccessibilityNodeSnapshot(21, "android.widget.Switch", "Ein", null, true, true, true)
            )
        )
        assertEquals(21, WifiSwitchNodeMatcher.findWifiSwitchNodeId(singleSwitchPanel))

        // Multiple unrelated switches without Wi-Fi keyword -> returns null (never clicks random toggle)
        val unrelatedSwitches = AccessibilityNodeSnapshot(
            id = 30,
            className = "android.widget.LinearLayout",
            text = null,
            contentDescription = null,
            isCheckable = false,
            isChecked = false,
            isClickable = false,
            children = listOf(
                AccessibilityNodeSnapshot(31, "android.widget.Switch", "Dark theme", null, true, true, true),
                AccessibilityNodeSnapshot(32, "android.widget.Switch", "Auto-rotate", null, true, false, true)
            )
        )
        assertNull(WifiSwitchNodeMatcher.findWifiSwitchNodeId(unrelatedSwitches))

        // decideSwitchAction states
        assertEquals(SwitchClickDecision.CLICK_AND_DISMISS, WifiSwitchNodeMatcher.decideSwitchAction(isChecked = true, WifiSwitchNodeMatcher.TARGET_STATE_OFF))
        assertEquals(SwitchClickDecision.ALREADY_MATCHED_DISMISS, WifiSwitchNodeMatcher.decideSwitchAction(isChecked = false, WifiSwitchNodeMatcher.TARGET_STATE_OFF))
        assertEquals(SwitchClickDecision.CLICK_AND_DISMISS, WifiSwitchNodeMatcher.decideSwitchAction(isChecked = false, WifiSwitchNodeMatcher.TARGET_STATE_ON))
        assertEquals(SwitchClickDecision.ALREADY_MATCHED_DISMISS, WifiSwitchNodeMatcher.decideSwitchAction(isChecked = true, WifiSwitchNodeMatcher.TARGET_STATE_ON))
        assertEquals(SwitchClickDecision.NONE, WifiSwitchNodeMatcher.decideSwitchAction(isChecked = true, WifiSwitchNodeMatcher.TARGET_STATE_NONE))
    }

    // -------------------------------------------------------------------------
    // 6. LocalHttpServer request parsers
    // -------------------------------------------------------------------------

    @Test
    fun testLocalHttpServerScheduleAndToggleParsers() {
        val fullJson = JSONObject().apply {
            put("isEnabled", true)
            put("bedtimeHour", 21)
            put("bedtimeMinute", 15)
            put("wakeupHour", 7)
            put("wakeupMinute", 30)
            put("activeDays", JSONArray(listOf(1, 2, 3, 4, 5)))
        }
        val parsed = LocalHttpServer.parseSetScheduleRequest(fullJson, emptyMap())
        assertTrue(parsed.isEnabled)
        assertEquals(21, parsed.bedtimeHour)
        assertEquals(15, parsed.bedtimeMinute)
        assertEquals(7, parsed.wakeupHour)
        assertEquals(30, parsed.wakeupMinute)
        assertEquals(listOf(1, 2, 3, 4, 5), parsed.activeDays)

        // Explicit empty activeDays in JSON must remain empty (not overwritten with 1..7)
        val emptyDaysJson = JSONObject().apply {
            put("isEnabled", true)
            put("activeDays", JSONArray())
        }
        val parsedEmptyDays = LocalHttpServer.parseSetScheduleRequest(emptyDaysJson, emptyMap())
        assertTrue(parsedEmptyDays.activeDays.isEmpty())

        // Missing activeDays defaults to 1..7
        val missingDaysJson = JSONObject().apply {
            put("enabled", false)
        }
        val parsedMissingDays = LocalHttpServer.parseSetScheduleRequest(missingDaysJson, emptyMap())
        assertFalse(parsedMissingDays.isEnabled)
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7), parsedMissingDays.activeDays)

        // Toggle Wi-Fi parsing
        assertEquals(Pair(true, false), LocalHttpServer.parseToggleWifiRequest(null, mapOf("block" to "true")))
        assertEquals(Pair(false, true), LocalHttpServer.parseToggleWifiRequest(null, mapOf("block" to "false")))
        assertEquals(Pair(false, false), LocalHttpServer.parseToggleWifiRequest(JSONObject().put("turnOn", false), emptyMap()))
    }
}
