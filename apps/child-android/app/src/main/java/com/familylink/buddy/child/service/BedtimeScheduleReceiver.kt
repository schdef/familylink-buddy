package com.familylink.buddy.child.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.util.Log
import com.familylink.buddy.child.data.AlarmTriggerType
import com.familylink.buddy.child.data.BedtimeEnforcementStore
import com.familylink.buddy.child.data.BedtimeSchedule
import com.familylink.buddy.child.data.BedtimeWifiPolicy
import com.familylink.buddy.child.data.FamilyTimeRepository
import com.familylink.buddy.child.data.WifiAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Offline standalone receiver for scheduling and executing Bedtime Wi-Fi restrictions.
 */
class BedtimeScheduleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        Log.d(TAG, "onReceive action=$action")

        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wakeLock = powerManager?.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "FamilyLinkBuddy:BedtimeScheduleLock"
        )?.apply {
            acquire(10_000L) // Max 10 seconds
        }

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val appContext = context.applicationContext ?: context
                val repository = FamilyTimeRepository(appContext)
                val currentSchedule = repository.bedtimeSchedule.first()
                val now = System.currentTimeMillis()

                when {
                    action == ACTION_TRIGGER_BEDTIME -> {
                        val enforcementState = BedtimeEnforcementStore.load(appContext)
                        val isWifiOn = WifiAccessibilityHelperService.isWifiEnabled(appContext)
                        val canShowPanel = !WifiAccessibilityHelperService.isKeyguardLocked(appContext)
                        val decision = BedtimeWifiPolicy.evaluateOnAlarmTrigger(
                            triggerType = AlarmTriggerType.BEDTIME,
                            schedule = currentSchedule,
                            currentState = enforcementState,
                            isWifiCurrentlyOn = isWifiOn,
                            canShowWifiPanel = canShowPanel,
                            nowMillis = now
                        )
                        applyDecision(appContext, repository, decision, now)
                    }

                    action == ACTION_TRIGGER_WAKEUP -> {
                        val enforcementState = BedtimeEnforcementStore.load(appContext)
                        val isWifiOn = WifiAccessibilityHelperService.isWifiEnabled(appContext)
                        val canShowPanel = !WifiAccessibilityHelperService.isKeyguardLocked(appContext)
                        val decision = BedtimeWifiPolicy.evaluateOnAlarmTrigger(
                            triggerType = AlarmTriggerType.WAKEUP,
                            schedule = currentSchedule,
                            currentState = enforcementState,
                            isWifiCurrentlyOn = isWifiOn,
                            canShowWifiPanel = canShowPanel,
                            nowMillis = now
                        )
                        applyDecision(appContext, repository, decision, now)
                    }

                    isRescheduleAction(action) -> {
                        Log.i(TAG, "Device booted or app replaced ($action). Evaluating bedtime state and scheduling alarms.")
                        evaluateAndReschedule(appContext, currentSchedule, repository, now)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error processing bedtime receiver event: $action", e)
            } finally {
                try {
                    if (wakeLock?.isHeld == true) {
                        wakeLock.release()
                    }
                } catch (ignored: Exception) {}
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TAG = "BedtimeScheduleReceiver"

        const val ACTION_TRIGGER_BEDTIME = "com.familylink.buddy.child.ACTION_TRIGGER_BEDTIME"
        const val ACTION_TRIGGER_WAKEUP = "com.familylink.buddy.child.ACTION_TRIGGER_WAKEUP"
        const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
        const val ACTION_MY_PACKAGE_REPLACED = "android.intent.action.MY_PACKAGE_REPLACED"
        const val ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED =
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"
        const val ACTION_TIME_CHANGED = "android.intent.action.TIME_SET"
        const val ACTION_TIMEZONE_CHANGED = "android.intent.action.TIMEZONE_CHANGED"

        fun isRescheduleAction(action: String?): Boolean {
            return action == Intent.ACTION_BOOT_COMPLETED ||
                    action == Intent.ACTION_MY_PACKAGE_REPLACED ||
                    action == ACTION_QUICKBOOT_POWERON ||
                    action == ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED ||
                    action == ACTION_TIME_CHANGED ||
                    action == ACTION_TIMEZONE_CHANGED
        }

        const val REQUEST_CODE_BEDTIME = 2001
        const val REQUEST_CODE_WAKEUP = 2002

        private suspend fun applyDecision(
            context: Context,
            repository: FamilyTimeRepository,
            decision: com.familylink.buddy.child.data.BedtimeDecision,
            now: Long
        ) {
            BedtimeEnforcementStore.save(context, decision.updatedEnforcementState)
            repository.updateBedtimeSchedule(decision.updatedSchedule)

            if (decision.shouldCancelAlarms) {
                cancelAlarms(context)
            } else if (decision.shouldScheduleAlarms) {
                scheduleNextAlarms(
                    context = context,
                    schedule = decision.updatedSchedule,
                    now = now,
                    minBedtimeFromMillis = decision.minBedtimeFromMillis ?: now,
                    minWakeupFromMillis = decision.minWakeupFromMillis ?: now
                )
            }

            when (decision.wifiAction) {
                WifiAction.TURN_OFF -> {
                    Log.i(TAG, "Bedtime decision: turning Wi-Fi OFF.")
                    WifiAccessibilityHelperService.requestToggle(context, turnOn = false)
                }
                WifiAction.TURN_ON -> {
                    Log.i(TAG, "Bedtime decision: turning Wi-Fi ON.")
                    WifiAccessibilityHelperService.requestToggle(context, turnOn = true)
                }
                WifiAction.NONE -> {}
            }
        }

        /**
         * Evaluates current bedtime window, applies Wi-Fi state if needed, updates repository, and schedules alarms.
         */
        suspend fun evaluateAndReschedule(
            context: Context,
            currentSchedule: BedtimeSchedule,
            repository: FamilyTimeRepository,
            now: Long = System.currentTimeMillis()
        ): BedtimeSchedule {
            val appContext = context.applicationContext ?: context
            val enforcementState = BedtimeEnforcementStore.load(appContext)
            val isWifiOn = WifiAccessibilityHelperService.isWifiEnabled(appContext)
            val canShowPanel = !WifiAccessibilityHelperService.isKeyguardLocked(appContext)
            val decision = BedtimeWifiPolicy.evaluateOnScheduleUpdate(
                previous = currentSchedule,
                incoming = currentSchedule,
                currentState = enforcementState,
                isWifiCurrentlyOn = isWifiOn,
                canShowWifiPanel = canShowPanel,
                nowMillis = now
            )
            applyDecision(appContext, repository, decision, now)
            return decision.updatedSchedule
        }

        internal data class ScheduledTriggerTimes(
            val nextBedtimeMillis: Long,
            val nextWakeupMillis: Long,
            val shouldScheduleBedtime: Boolean,
            val shouldScheduleWakeup: Boolean
        )

        /**
         * Computes the next bedtime and wakeup alarm trigger timestamps, returning `null` if
         * bedtime scheduling is disabled or has no active days.
         */
        internal fun computeScheduledTriggerTimes(
            schedule: BedtimeSchedule,
            now: Long,
            minBedtimeFromMillis: Long = now,
            minWakeupFromMillis: Long = now
        ): ScheduledTriggerTimes? {
            if (!schedule.isEnabled || schedule.activeDays.isEmpty()) {
                return null
            }
            val nextBedtimeMillis = schedule.getNextBedtimeMillis(maxOf(now, minBedtimeFromMillis))
            val nextWakeupMillis = schedule.getNextWakeupMillis(maxOf(now, minWakeupFromMillis))
            return ScheduledTriggerTimes(
                nextBedtimeMillis = nextBedtimeMillis,
                nextWakeupMillis = nextWakeupMillis,
                shouldScheduleBedtime = nextBedtimeMillis > now,
                shouldScheduleWakeup = nextWakeupMillis > now
            )
        }

        /**
         * Schedules the next exact alarms for bedtime and wakeup using AlarmManager.
         */
        fun scheduleNextAlarms(
            context: Context,
            schedule: BedtimeSchedule,
            now: Long = System.currentTimeMillis(),
            minBedtimeFromMillis: Long = now,
            minWakeupFromMillis: Long = now
        ) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            if (alarmManager == null) {
                Log.e(TAG, "AlarmManager not available")
                return
            }

            val triggers = computeScheduledTriggerTimes(
                schedule = schedule,
                now = now,
                minBedtimeFromMillis = minBedtimeFromMillis,
                minWakeupFromMillis = minWakeupFromMillis
            )
            if (triggers == null) {
                Log.i(TAG, "Bedtime schedule disabled or activeDays empty. Canceling alarms.")
                cancelAlarms(context)
                return
            }

            val nextBedtimeMillis = triggers.nextBedtimeMillis
            val nextWakeupMillis = triggers.nextWakeupMillis

            Log.i(TAG, "Scheduling next alarms: bedtimeMillis=$nextBedtimeMillis, wakeupMillis=$nextWakeupMillis (now=$now)")

            // 1. Schedule next Bedtime alarm
            if (triggers.shouldScheduleBedtime) {
                val bedtimeIntent = Intent(context, BedtimeScheduleReceiver::class.java).apply {
                    action = ACTION_TRIGGER_BEDTIME
                }
                val bedtimePi = PendingIntent.getBroadcast(
                    context,
                    REQUEST_CODE_BEDTIME,
                    bedtimeIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                setExactAlarm(alarmManager, nextBedtimeMillis, bedtimePi)
                Log.d(TAG, "Next Bedtime scheduled in ${(nextBedtimeMillis - now) / 1000} seconds")
            }

            // 2. Schedule next Wakeup alarm
            if (triggers.shouldScheduleWakeup) {
                val wakeupIntent = Intent(context, BedtimeScheduleReceiver::class.java).apply {
                    action = ACTION_TRIGGER_WAKEUP
                }
                val wakeupPi = PendingIntent.getBroadcast(
                    context,
                    REQUEST_CODE_WAKEUP,
                    wakeupIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                setExactAlarm(alarmManager, nextWakeupMillis, wakeupPi)
                Log.d(TAG, "Next Wakeup scheduled in ${(nextWakeupMillis - now) / 1000} seconds")
            }
        }

        /**
         * Cancels any pending bedtime and wakeup alarms.
         */
        fun cancelAlarms(context: Context) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return

            val bedtimeIntent = Intent(context, BedtimeScheduleReceiver::class.java).apply {
                action = ACTION_TRIGGER_BEDTIME
            }
            val bedtimePi = PendingIntent.getBroadcast(
                context,
                REQUEST_CODE_BEDTIME,
                bedtimeIntent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (bedtimePi != null) {
                alarmManager.cancel(bedtimePi)
                bedtimePi.cancel()
            }

            val wakeupIntent = Intent(context, BedtimeScheduleReceiver::class.java).apply {
                action = ACTION_TRIGGER_WAKEUP
            }
            val wakeupPi = PendingIntent.getBroadcast(
                context,
                REQUEST_CODE_WAKEUP,
                wakeupIntent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (wakeupPi != null) {
                alarmManager.cancel(wakeupPi)
                wakeupPi.cancel()
            }
            Log.d(TAG, "Pending bedtime and wakeup alarms cancelled.")
        }

        private fun setExactAlarm(alarmManager: AlarmManager, triggerAtMillis: Long, pendingIntent: PendingIntent) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (alarmManager.canScheduleExactAlarms()) {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        triggerAtMillis,
                        pendingIntent
                    )
                } else {
                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        triggerAtMillis,
                        pendingIntent
                    )
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent
                )
            } else {
                alarmManager.setExact(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent
                )
            }
        }
    }
}
