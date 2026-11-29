package com.familylink.buddy.child.data

enum class WifiAction {
    NONE,
    TURN_OFF,
    TURN_ON
}

enum class ManualOverrideMode {
    NONE,
    MANUAL_BLOCK,
    MANUAL_ALLOW_WINDOW
}

data class BedtimeEnforcementState(
    val overrideMode: ManualOverrideMode = ManualOverrideMode.NONE,
    val overrideWindowStartMillis: Long = -1L,
    val pendingWifiRestore: Boolean = false
)

enum class AlarmTriggerType {
    BEDTIME,
    WAKEUP
}

data class BedtimeDecision(
    val updatedSchedule: BedtimeSchedule,
    val wifiAction: WifiAction,
    val shouldScheduleAlarms: Boolean,
    val shouldCancelAlarms: Boolean,
    val updatedEnforcementState: BedtimeEnforcementState,
    val minBedtimeFromMillis: Long? = null,
    val minWakeupFromMillis: Long? = null
)

/**
 * Pure policy engine governing bedtime Wi-Fi enforcement, manual overrides,
 * alarm triggers, and screen-locked deferrals.
 */
object BedtimeWifiPolicy {
    const val EARLY_ALARM_TOLERANCE_MS = 15_000L
    const val ALARM_RESCHEDULE_BUFFER_MS = 60_000L

    fun evaluateOnScheduleUpdate(
        previous: BedtimeSchedule,
        incoming: BedtimeSchedule,
        currentState: BedtimeEnforcementState,
        isWifiCurrentlyOn: Boolean,
        canShowWifiPanel: Boolean,
        nowMillis: Long
    ): BedtimeDecision {
        if (!incoming.isEnabled || incoming.activeDays.isEmpty()) {
            val wasBlockedByBedtime =
                (previous.isCurrentlyBlocked && currentState.overrideMode != ManualOverrideMode.MANUAL_BLOCK) ||
                    currentState.pendingWifiRestore

            if (wasBlockedByBedtime) {
                return if (!isWifiCurrentlyOn) {
                    if (canShowWifiPanel) {
                        BedtimeDecision(
                            updatedSchedule = incoming.copy(isCurrentlyBlocked = false),
                            wifiAction = WifiAction.TURN_ON,
                            shouldScheduleAlarms = false,
                            shouldCancelAlarms = true,
                            updatedEnforcementState = BedtimeEnforcementState()
                        )
                    } else {
                        BedtimeDecision(
                            updatedSchedule = incoming.copy(isCurrentlyBlocked = true),
                            wifiAction = WifiAction.NONE,
                            shouldScheduleAlarms = false,
                            shouldCancelAlarms = true,
                            updatedEnforcementState = BedtimeEnforcementState(pendingWifiRestore = true)
                        )
                    }
                } else {
                    BedtimeDecision(
                        updatedSchedule = incoming.copy(isCurrentlyBlocked = false),
                        wifiAction = WifiAction.NONE,
                        shouldScheduleAlarms = false,
                        shouldCancelAlarms = true,
                        updatedEnforcementState = BedtimeEnforcementState()
                    )
                }
            }

            val preserveManualBlock =
                currentState.overrideMode == ManualOverrideMode.MANUAL_BLOCK && previous.isCurrentlyBlocked
            val nextState = if (preserveManualBlock) currentState else BedtimeEnforcementState()
            return BedtimeDecision(
                updatedSchedule = incoming.copy(isCurrentlyBlocked = preserveManualBlock),
                wifiAction = WifiAction.NONE,
                shouldScheduleAlarms = false,
                shouldCancelAlarms = true,
                updatedEnforcementState = nextState
            )
        }

        // Enabled and has activeDays: clear any prior MANUAL_ALLOW_WINDOW since parent saved a schedule.
        val activeWindowStart = incoming.getCurrentBedtimeWindowStartMillis(nowMillis)
        if (activeWindowStart != null) {
            return BedtimeDecision(
                updatedSchedule = incoming.copy(isCurrentlyBlocked = true),
                wifiAction = if (isWifiCurrentlyOn) WifiAction.TURN_OFF else WifiAction.NONE,
                shouldScheduleAlarms = true,
                shouldCancelAlarms = false,
                updatedEnforcementState = BedtimeEnforcementState()
            )
        }

        // Outside active bedtime window
        val wasBlockedByBedtime =
            (previous.isCurrentlyBlocked && currentState.overrideMode != ManualOverrideMode.MANUAL_BLOCK) ||
                currentState.pendingWifiRestore

        if (wasBlockedByBedtime) {
            return if (!isWifiCurrentlyOn) {
                if (canShowWifiPanel) {
                    BedtimeDecision(
                        updatedSchedule = incoming.copy(isCurrentlyBlocked = false),
                        wifiAction = WifiAction.TURN_ON,
                        shouldScheduleAlarms = true,
                        shouldCancelAlarms = false,
                        updatedEnforcementState = BedtimeEnforcementState()
                    )
                } else {
                    BedtimeDecision(
                        updatedSchedule = incoming.copy(isCurrentlyBlocked = true),
                        wifiAction = WifiAction.NONE,
                        shouldScheduleAlarms = true,
                        shouldCancelAlarms = false,
                        updatedEnforcementState = BedtimeEnforcementState(pendingWifiRestore = true)
                    )
                }
            } else {
                BedtimeDecision(
                    updatedSchedule = incoming.copy(isCurrentlyBlocked = false),
                    wifiAction = WifiAction.NONE,
                    shouldScheduleAlarms = true,
                    shouldCancelAlarms = false,
                    updatedEnforcementState = BedtimeEnforcementState()
                )
            }
        }

        val preserveManualBlock =
            currentState.overrideMode == ManualOverrideMode.MANUAL_BLOCK && previous.isCurrentlyBlocked
        val nextState = if (preserveManualBlock) currentState else BedtimeEnforcementState()
        return BedtimeDecision(
            updatedSchedule = incoming.copy(isCurrentlyBlocked = preserveManualBlock),
            wifiAction = WifiAction.NONE,
            shouldScheduleAlarms = true,
            shouldCancelAlarms = false,
            updatedEnforcementState = nextState
        )
    }

    fun evaluateOnAlarmTrigger(
        triggerType: AlarmTriggerType,
        schedule: BedtimeSchedule,
        currentState: BedtimeEnforcementState,
        isWifiCurrentlyOn: Boolean,
        canShowWifiPanel: Boolean,
        nowMillis: Long
    ): BedtimeDecision {
        if (!schedule.isEnabled || schedule.activeDays.isEmpty()) {
            return BedtimeDecision(
                updatedSchedule = schedule,
                wifiAction = WifiAction.NONE,
                shouldScheduleAlarms = false,
                shouldCancelAlarms = true,
                updatedEnforcementState = currentState
            )
        }

        val checkMillis = nowMillis + EARLY_ALARM_TOLERANCE_MS
        return when (triggerType) {
            AlarmTriggerType.BEDTIME -> {
                val isActiveNow = schedule.isBedtimeActive(checkMillis)
                if (!isActiveNow) {
                    // Alarm was delayed by Doze past wakeup; do not turn Wi-Fi OFF.
                    val needsRestore =
                        schedule.isCurrentlyBlocked && currentState.overrideMode != ManualOverrideMode.MANUAL_BLOCK
                    if (needsRestore && !isWifiCurrentlyOn) {
                        if (canShowWifiPanel) {
                            BedtimeDecision(
                                updatedSchedule = schedule.copy(isCurrentlyBlocked = false),
                                wifiAction = WifiAction.TURN_ON,
                                shouldScheduleAlarms = true,
                                shouldCancelAlarms = false,
                                updatedEnforcementState = BedtimeEnforcementState(),
                                minBedtimeFromMillis = nowMillis + ALARM_RESCHEDULE_BUFFER_MS
                            )
                        } else {
                            BedtimeDecision(
                                updatedSchedule = schedule.copy(isCurrentlyBlocked = true),
                                wifiAction = WifiAction.NONE,
                                shouldScheduleAlarms = true,
                                shouldCancelAlarms = false,
                                updatedEnforcementState = BedtimeEnforcementState(pendingWifiRestore = true),
                                minBedtimeFromMillis = nowMillis + ALARM_RESCHEDULE_BUFFER_MS
                            )
                        }
                    } else {
                        val updatedBlocked =
                            if (currentState.overrideMode == ManualOverrideMode.MANUAL_BLOCK) schedule.isCurrentlyBlocked else false
                        BedtimeDecision(
                            updatedSchedule = schedule.copy(isCurrentlyBlocked = updatedBlocked),
                            wifiAction = WifiAction.NONE,
                            shouldScheduleAlarms = true,
                            shouldCancelAlarms = false,
                            updatedEnforcementState = if (currentState.overrideMode == ManualOverrideMode.MANUAL_BLOCK) currentState else BedtimeEnforcementState(),
                            minBedtimeFromMillis = nowMillis + ALARM_RESCHEDULE_BUFFER_MS
                        )
                    }
                } else {
                    BedtimeDecision(
                        updatedSchedule = schedule.copy(isCurrentlyBlocked = true),
                        wifiAction = if (isWifiCurrentlyOn) WifiAction.TURN_OFF else WifiAction.NONE,
                        shouldScheduleAlarms = true,
                        shouldCancelAlarms = false,
                        updatedEnforcementState = BedtimeEnforcementState(),
                        minBedtimeFromMillis = nowMillis + ALARM_RESCHEDULE_BUFFER_MS
                    )
                }
            }

            AlarmTriggerType.WAKEUP -> {
                val stillInBedtime = schedule.isBedtimeActive(checkMillis)
                if (stillInBedtime) {
                    BedtimeDecision(
                        updatedSchedule = schedule,
                        wifiAction = WifiAction.NONE,
                        shouldScheduleAlarms = true,
                        shouldCancelAlarms = false,
                        updatedEnforcementState = currentState,
                        minWakeupFromMillis = nowMillis + ALARM_RESCHEDULE_BUFFER_MS
                    )
                } else if (!isWifiCurrentlyOn) {
                    if (canShowWifiPanel) {
                        BedtimeDecision(
                            updatedSchedule = schedule.copy(isCurrentlyBlocked = false),
                            wifiAction = WifiAction.TURN_ON,
                            shouldScheduleAlarms = true,
                            shouldCancelAlarms = false,
                            updatedEnforcementState = BedtimeEnforcementState(),
                            minWakeupFromMillis = nowMillis + ALARM_RESCHEDULE_BUFFER_MS
                        )
                    } else {
                        BedtimeDecision(
                            updatedSchedule = schedule.copy(isCurrentlyBlocked = true),
                            wifiAction = WifiAction.NONE,
                            shouldScheduleAlarms = true,
                            shouldCancelAlarms = false,
                            updatedEnforcementState = BedtimeEnforcementState(pendingWifiRestore = true),
                            minWakeupFromMillis = nowMillis + ALARM_RESCHEDULE_BUFFER_MS
                        )
                    }
                } else {
                    BedtimeDecision(
                        updatedSchedule = schedule.copy(isCurrentlyBlocked = false),
                        wifiAction = WifiAction.NONE,
                        shouldScheduleAlarms = true,
                        shouldCancelAlarms = false,
                        updatedEnforcementState = BedtimeEnforcementState(),
                        minWakeupFromMillis = nowMillis + ALARM_RESCHEDULE_BUFFER_MS
                    )
                }
            }
        }
    }

    fun evaluateOnManualToggle(
        schedule: BedtimeSchedule,
        turnOn: Boolean,
        nowMillis: Long
    ): BedtimeDecision {
        val activeWindowStart = if (schedule.isEnabled) {
            schedule.getCurrentBedtimeWindowStartMillis(nowMillis)
        } else {
            null
        }

        return if (turnOn) {
            val overrideState = if (activeWindowStart != null) {
                BedtimeEnforcementState(
                    overrideMode = ManualOverrideMode.MANUAL_ALLOW_WINDOW,
                    overrideWindowStartMillis = activeWindowStart,
                    pendingWifiRestore = false
                )
            } else {
                BedtimeEnforcementState()
            }
            BedtimeDecision(
                updatedSchedule = schedule.copy(isCurrentlyBlocked = false),
                wifiAction = WifiAction.TURN_ON,
                shouldScheduleAlarms = false,
                shouldCancelAlarms = false,
                updatedEnforcementState = overrideState
            )
        } else {
            val overrideState = if (activeWindowStart == null) {
                BedtimeEnforcementState(
                    overrideMode = ManualOverrideMode.MANUAL_BLOCK,
                    overrideWindowStartMillis = -1L,
                    pendingWifiRestore = false
                )
            } else {
                BedtimeEnforcementState()
            }
            BedtimeDecision(
                updatedSchedule = schedule.copy(isCurrentlyBlocked = true),
                wifiAction = WifiAction.TURN_OFF,
                shouldScheduleAlarms = false,
                shouldCancelAlarms = false,
                updatedEnforcementState = overrideState
            )
        }
    }

    fun evaluatePeriodicEnforcement(
        schedule: BedtimeSchedule,
        currentState: BedtimeEnforcementState,
        isWifiCurrentlyOn: Boolean,
        canShowWifiPanel: Boolean,
        nowMillis: Long
    ): BedtimeDecision? {
        if (!canShowWifiPanel) return null

        val activeWindowStart = if (schedule.isEnabled) {
            schedule.getCurrentBedtimeWindowStartMillis(nowMillis)
        } else {
            null
        }

        if (activeWindowStart != null) {
            if (currentState.overrideMode == ManualOverrideMode.MANUAL_ALLOW_WINDOW &&
                currentState.overrideWindowStartMillis == activeWindowStart
            ) {
                return null
            }

            if (isWifiCurrentlyOn) {
                return BedtimeDecision(
                    updatedSchedule = schedule.copy(isCurrentlyBlocked = true),
                    wifiAction = WifiAction.TURN_OFF,
                    shouldScheduleAlarms = false,
                    shouldCancelAlarms = false,
                    updatedEnforcementState = BedtimeEnforcementState()
                )
            }

            if (!schedule.isCurrentlyBlocked || currentState != BedtimeEnforcementState()) {
                return BedtimeDecision(
                    updatedSchedule = schedule.copy(isCurrentlyBlocked = true),
                    wifiAction = WifiAction.NONE,
                    shouldScheduleAlarms = false,
                    shouldCancelAlarms = false,
                    updatedEnforcementState = BedtimeEnforcementState()
                )
            }
            return null
        }

        // Not inside an active bedtime window
        val shouldRestore = currentState.pendingWifiRestore ||
            (schedule.isEnabled && schedule.isCurrentlyBlocked && currentState.overrideMode != ManualOverrideMode.MANUAL_BLOCK)

        if (shouldRestore) {
            return BedtimeDecision(
                updatedSchedule = schedule.copy(isCurrentlyBlocked = false),
                wifiAction = if (!isWifiCurrentlyOn) WifiAction.TURN_ON else WifiAction.NONE,
                shouldScheduleAlarms = false,
                shouldCancelAlarms = false,
                updatedEnforcementState = BedtimeEnforcementState()
            )
        }

        if (currentState.overrideMode == ManualOverrideMode.MANUAL_ALLOW_WINDOW) {
            return BedtimeDecision(
                updatedSchedule = schedule,
                wifiAction = WifiAction.NONE,
                shouldScheduleAlarms = false,
                shouldCancelAlarms = false,
                updatedEnforcementState = BedtimeEnforcementState()
            )
        }

        return null
    }
}
