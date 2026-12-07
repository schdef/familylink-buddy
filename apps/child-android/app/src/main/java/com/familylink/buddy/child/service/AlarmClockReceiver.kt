package com.familylink.buddy.child.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.familylink.buddy.child.MainActivity
import com.familylink.buddy.child.data.AlarmClockConfig
import com.familylink.buddy.child.data.FamilyTimeRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * BroadcastReceiver responsible for scheduling, triggering, snoozing, dismissing,
 * and reboot-rescheduling the Kid Alarm Clock.
 */
class AlarmClockReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        Log.d(TAG, "onReceive action=$action")

        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wakeLock = powerManager?.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "FamilyLinkBuddy:KidAlarmReceiverLock"
        )?.apply {
            acquire(10_000L)
        }

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val appContext = context.applicationContext ?: context
                val repository = FamilyTimeRepository(appContext)
                val now = System.currentTimeMillis()

                when {
                    action == ACTION_TRIGGER_KID_ALARM -> {
                        val config = repository.alarmClockConfig.first()
                        if (config.isEnabled) {
                            ContextCompat.startForegroundService(
                                appContext,
                                KidAlarmService.createStartIntent(appContext, config)
                            )
                            if (config.isRepeating) {
                                // Offset by +60s so early AlarmManager delivery cannot double-ring on the same minute.
                                scheduleOrCancel(appContext, config, nowMillis = now + 60_000L)
                            } else {
                                val disabled = config.copy(isEnabled = false)
                                repository.updateAlarmClockConfig(disabled)
                                cancelMainAlarm(appContext)
                            }
                        } else {
                            cancelMainAlarm(appContext)
                        }
                    }

                    action == ACTION_SNOOZE_KID_ALARM -> {
                        val config = repository.alarmClockConfig.first()
                        ContextCompat.startForegroundService(
                            appContext,
                            KidAlarmService.createStartIntent(appContext, config)
                        )
                    }

                    action == ACTION_DISMISS_KID_ALARM -> {
                        if (KidAlarmService.isCurrentlyRinging) {
                            try {
                                appContext.startService(KidAlarmService.createDismissIntent(appContext))
                            } catch (e: Exception) {
                                Log.w(TAG, "Failed sending dismiss intent to KidAlarmService", e)
                            }
                        }
                        cancelSnooze(appContext)
                    }

                    isRescheduleAction(action) -> {
                        val config = repository.alarmClockConfig.first()
                        scheduleOrCancel(appContext, config, nowMillis = now)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error processing kid alarm receiver event: $action", e)
            } finally {
                try {
                    if (wakeLock?.isHeld == true) {
                        wakeLock.release()
                    }
                } catch (_: Exception) {}
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TAG = "AlarmClockReceiver"

        const val ACTION_TRIGGER_KID_ALARM = "com.familylink.buddy.child.ACTION_TRIGGER_KID_ALARM"
        const val ACTION_SNOOZE_KID_ALARM = "com.familylink.buddy.child.ACTION_SNOOZE_KID_ALARM"
        const val ACTION_DISMISS_KID_ALARM = "com.familylink.buddy.child.ACTION_DISMISS_KID_ALARM"
        const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
        const val ACTION_MY_PACKAGE_REPLACED = "android.intent.action.MY_PACKAGE_REPLACED"
        const val ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED =
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"
        const val ACTION_TIME_CHANGED = "android.intent.action.TIME_SET"
        const val ACTION_TIMEZONE_CHANGED = "android.intent.action.TIMEZONE_CHANGED"

        const val REQUEST_CODE_KID_ALARM = 3001
        const val REQUEST_CODE_KID_ALARM_SNOZE = 3002

        /**
         * Returns true if [action] represents a system boot, app update, exact-alarm permission,
         * or clock/timezone broadcast that requires re-registering pending alarms.
         */
        fun isRescheduleAction(action: String?): Boolean {
            return action == Intent.ACTION_BOOT_COMPLETED ||
                action == ACTION_MY_PACKAGE_REPLACED ||
                action == ACTION_QUICKBOOT_POWERON ||
                action == ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED ||
                action == ACTION_TIME_CHANGED ||
                action == ACTION_TIMEZONE_CHANGED
        }

        /**
         * Schedules the next alarm occurrence when [config] is enabled, or cancels all
         * pending alarms and stops any active ringing when disabled.
         *
         * @return the scheduled trigger timestamp in epoch millis, or -1L if disabled/unscheduled.
         */
        fun scheduleOrCancel(
            context: Context,
            config: AlarmClockConfig,
            nowMillis: Long = System.currentTimeMillis()
        ): Long {
            if (!config.isEnabled) {
                cancelAllAlarms(context)
                if (KidAlarmService.isCurrentlyRinging) {
                    try {
                        context.startService(KidAlarmService.createDismissIntent(context))
                    } catch (e: Exception) {
                        Log.w(TAG, "Could not dismiss active KidAlarmService on disable", e)
                    }
                }
                return -1L
            }

            cancelMainAlarm(context)
            val triggerAt = config.getNextTriggerMillis(nowMillis)
            if (triggerAt <= nowMillis) {
                return -1L
            }

            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            if (alarmManager == null) {
                Log.e(TAG, "AlarmManager unavailable; cannot schedule kid alarm")
                return -1L
            }

            val opPendingIntent = PendingIntent.getBroadcast(
                context,
                REQUEST_CODE_KID_ALARM,
                Intent(context, AlarmClockReceiver::class.java).apply {
                    action = ACTION_TRIGGER_KID_ALARM
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val showPendingIntent = PendingIntent.getActivity(
                context,
                REQUEST_CODE_KID_ALARM,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            scheduleWakeupAlarm(alarmManager, triggerAt, showPendingIntent, opPendingIntent)
            Log.i(TAG, "Scheduled Kid Alarm at $triggerAt (${config.formattedTime()})")
            return triggerAt
        }

        /**
         * Schedules a snooze alarm after [config.snoozeMinutes] minutes from [nowMillis].
         */
        fun scheduleSnooze(
            context: Context,
            config: AlarmClockConfig,
            nowMillis: Long = System.currentTimeMillis()
        ): Long {
            cancelSnooze(context)
            val snoozeMin = config.snoozeMinutes.coerceIn(1, 30)
            val triggerAt = nowMillis + snoozeMin * 60_000L

            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            if (alarmManager == null) {
                Log.e(TAG, "AlarmManager unavailable; cannot schedule snooze")
                return -1L
            }

            val opPendingIntent = PendingIntent.getBroadcast(
                context,
                REQUEST_CODE_KID_ALARM_SNOZE,
                Intent(context, AlarmClockReceiver::class.java).apply {
                    action = ACTION_SNOOZE_KID_ALARM
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val showPendingIntent = PendingIntent.getActivity(
                context,
                REQUEST_CODE_KID_ALARM_SNOZE,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            scheduleWakeupAlarm(alarmManager, triggerAt, showPendingIntent, opPendingIntent)
            Log.i(TAG, "Scheduled Kid Alarm snooze in $snoozeMin min (at $triggerAt)")
            return triggerAt
        }

        /**
         * Cancels both the primary alarm and any pending snooze alarm.
         */
        fun cancelAllAlarms(context: Context) {
            cancelMainAlarm(context)
            cancelSnooze(context)
        }

        /**
         * Cancels the primary scheduled alarm if one exists.
         */
        fun cancelMainAlarm(context: Context) {
            cancelPendingBroadcast(context, REQUEST_CODE_KID_ALARM, ACTION_TRIGGER_KID_ALARM)
        }

        /**
         * Cancels a pending snooze alarm if one exists.
         */
        fun cancelSnooze(context: Context) {
            cancelPendingBroadcast(context, REQUEST_CODE_KID_ALARM_SNOZE, ACTION_SNOOZE_KID_ALARM)
        }

        private fun cancelPendingBroadcast(context: Context, requestCode: Int, actionName: String) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val intent = Intent(context, AlarmClockReceiver::class.java).apply {
                action = actionName
            }
            val pi = PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (pi != null) {
                alarmManager.cancel(pi)
                pi.cancel()
            }
        }

        private fun scheduleWakeupAlarm(
            alarmManager: AlarmManager,
            triggerAt: Long,
            showPendingIntent: PendingIntent,
            opPendingIntent: PendingIntent
        ) {
            try {
                alarmManager.setAlarmClock(
                    AlarmManager.AlarmClockInfo(triggerAt, showPendingIntent),
                    opPendingIntent
                )
            } catch (sec: SecurityException) {
                Log.e(
                    TAG,
                    "Exact alarm permission denied for setAlarmClock; falling back to Doze-throttled alarm (may delay in sleep mode)",
                    sec
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, opPendingIntent)
                } else {
                    try {
                        alarmManager.setExactAndAllowWhileIdle(
                            AlarmManager.RTC_WAKEUP,
                            triggerAt,
                            opPendingIntent
                        )
                    } catch (innerSec: SecurityException) {
                        Log.w(TAG, "setExactAndAllowWhileIdle denied, falling back to setAndAllowWhileIdle", innerSec)
                        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, opPendingIntent)
                    }
                }
            }
        }
    }
}
