package com.familylink.buddy.child.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import com.familylink.buddy.child.service.WifiAccessibilityHelperService
import com.familylink.buddy.child.ui.SetupGuideHelper

/**
 * Helper to auto-recover and persist Accessibility Service enabled state across app updates,
 * device reboots, and service unbinds using android.permission.WRITE_SECURE_SETTINGS.
 */
object AccessibilityAutoRecovery {
    private const val TAG = "AccessibilityAutoRecovery"
    private const val BOUNCE_CHECK_DELAY_MS = 2500L
    private const val BOUNCE_REENABLE_DELAY_MS = 250L
    internal const val BOUNCE_COOLDOWN_MS = 30_000L

    @Volatile
    private var lastBounceTimestampMs: Long = 0L

    @Volatile
    private var bounceScheduled: Boolean = false

    /**
     * Checks if WRITE_SECURE_SETTINGS has been granted (typically via ADB).
     */
    fun isWriteSecureSettingsGranted(context: Context): Boolean {
        return try {
            context.checkCallingOrSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED
        } catch (e: Exception) {
            Log.w(TAG, "Error checking WRITE_SECURE_SETTINGS permission", e)
            false
        }
    }

    private fun isTargetServiceEntry(
        entry: String,
        packageName: String,
        serviceClassName: String
    ): Boolean {
        val targetService = "$packageName/$serviceClassName"
        val shortClassName = serviceClassName.substringAfterLast('.')
        return entry.equals(targetService, ignoreCase = true) ||
            (entry.contains(packageName) && entry.contains(shortClassName))
    }

    /**
     * Pure logic helper to construct the updated ENABLED_ACCESSIBILITY_SERVICES string.
     */
    fun buildUpdatedAccessibilityServices(
        currentServices: String?,
        packageName: String,
        serviceClassName: String
    ): String {
        val targetService = "$packageName/$serviceClassName"
        if (currentServices.isNullOrBlank()) {
            return targetService
        }

        val services = currentServices.split(":")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toMutableList()

        val alreadyPresent = services.any {
            isTargetServiceEntry(it, packageName, serviceClassName)
        }

        if (!alreadyPresent) {
            services.add(targetService)
        }

        return services.joinToString(":")
    }

    /**
     * Pure logic helper that removes the target service entry from ENABLED_ACCESSIBILITY_SERVICES
     * so Android's AccessibilityManagerService can unbind a zombie service before re-enabling it.
     */
    fun buildAccessibilityServicesWithoutTarget(
        currentServices: String?,
        packageName: String,
        serviceClassName: String
    ): String {
        if (currentServices.isNullOrBlank()) {
            return ""
        }

        return currentServices.split(":")
            .map { it.trim() }
            .filter { it.isNotEmpty() && !isTargetServiceEntry(it, packageName, serviceClassName) }
            .joinToString(":")
    }

    /**
     * Pure logic helper deciding whether a zombie-service bounce recovery should be attempted.
     */
    fun shouldAttemptBounceRecovery(
        isConfiguredInSettings: Boolean,
        isServiceConnected: Boolean,
        hasWriteSecureSettings: Boolean,
        lastBounceElapsedMs: Long,
        minCooldownMs: Long
    ): Boolean {
        return isConfiguredInSettings &&
            !isServiceConnected &&
            hasWriteSecureSettings &&
            lastBounceElapsedMs >= minCooldownMs
    }

    enum class AutoRecoveryAction {
        ALREADY_HEALTHY,
        NO_PERMISSION,
        ENABLE_IMMEDIATELY,
        SCHEDULE_BOUNCE,
        NONE
    }

    /**
     * Pure decision helper deciding which recovery action to take given current settings,
     * service connection, permission, and bounce cooldown state.
     */
    fun evaluateAutoRecoveryAction(
        isConfiguredInSettings: Boolean,
        isServiceConnected: Boolean,
        hasWriteSecureSettings: Boolean,
        bounceAlreadyScheduled: Boolean,
        lastBounceElapsedMs: Long,
        minCooldownMs: Long = BOUNCE_COOLDOWN_MS
    ): AutoRecoveryAction {
        if (isConfiguredInSettings && isServiceConnected) {
            return AutoRecoveryAction.ALREADY_HEALTHY
        }
        if (!hasWriteSecureSettings) {
            return AutoRecoveryAction.NO_PERMISSION
        }
        if (!isConfiguredInSettings) {
            return AutoRecoveryAction.ENABLE_IMMEDIATELY
        }
        return if (!bounceAlreadyScheduled && shouldAttemptBounceRecovery(
                isConfiguredInSettings = true,
                isServiceConnected = false,
                hasWriteSecureSettings = true,
                lastBounceElapsedMs = lastBounceElapsedMs,
                minCooldownMs = minCooldownMs
            )
        ) {
            AutoRecoveryAction.SCHEDULE_BOUNCE
        } else {
            AutoRecoveryAction.NONE
        }
    }

    /**
     * Attempts to automatically re-enable the Accessibility Service if disabled,
     * or schedules a bounce recovery if it is configured in Settings but disconnected (zombie state).
     * Returns true if already healthy/connected or if immediate re-enable via WRITE_SECURE_SETTINGS succeeded.
     */
    fun tryAutoEnableAccessibility(context: Context): Boolean {
        try {
            val isConfiguredInSettings = SetupGuideHelper.isAccessibilityServiceConfiguredInSettings(context)
            val isServiceConnected = WifiAccessibilityHelperService.instance != null
            val hasPerm = isWriteSecureSettingsGranted(context)
            val now = System.currentTimeMillis()
            val elapsedMs = if (lastBounceTimestampMs == 0L) Long.MAX_VALUE else (now - lastBounceTimestampMs)

            return when (
                evaluateAutoRecoveryAction(
                    isConfiguredInSettings = isConfiguredInSettings,
                    isServiceConnected = isServiceConnected,
                    hasWriteSecureSettings = hasPerm,
                    bounceAlreadyScheduled = bounceScheduled,
                    lastBounceElapsedMs = elapsedMs,
                    minCooldownMs = BOUNCE_COOLDOWN_MS
                )
            ) {
                AutoRecoveryAction.ALREADY_HEALTHY -> {
                    Log.d(TAG, "Accessibility Service is configured and connected.")
                    true
                }
                AutoRecoveryAction.NO_PERMISSION -> {
                    Log.w(TAG, "Cannot auto-enable/recover Accessibility: WRITE_SECURE_SETTINGS not granted.")
                    false
                }
                AutoRecoveryAction.ENABLE_IMMEDIATELY -> {
                    writeEnableAccessibilityService(context)
                }
                AutoRecoveryAction.SCHEDULE_BOUNCE -> {
                    scheduleBounceRecovery(context.applicationContext ?: context)
                    false
                }
                AutoRecoveryAction.NONE -> false
            }
        } catch (e: Exception) {
            Log.e(TAG, "Exception during tryAutoEnableAccessibility", e)
            return false
        }
    }

    private fun writeEnableAccessibilityService(context: Context): Boolean {
        val cr = context.contentResolver
        val currentServices = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        val updatedServices = buildUpdatedAccessibilityServices(
            currentServices = currentServices,
            packageName = context.packageName,
            serviceClassName = WifiAccessibilityHelperService::class.java.name
        )

        val putServicesSuccess = Settings.Secure.putString(
            cr,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            updatedServices
        )
        val putEnabledSuccess = Settings.Secure.putInt(
            cr,
            Settings.Secure.ACCESSIBILITY_ENABLED,
            1
        )

        Log.i(TAG, "Accessibility auto-recovery executed. Services updated: $putServicesSuccess, Enabled: $putEnabledSuccess")
        return putServicesSuccess && putEnabledSuccess
    }

    private fun scheduleBounceRecovery(appContext: Context) {
        bounceScheduled = true
        val mainHandler = Handler(Looper.getMainLooper())
        mainHandler.postDelayed({
            bounceScheduled = false
            try {
                val stillConfigured = SetupGuideHelper.isAccessibilityServiceConfiguredInSettings(appContext)
                val stillConnected = WifiAccessibilityHelperService.instance != null
                val hasPerm = isWriteSecureSettingsGranted(appContext)
                val now = System.currentTimeMillis()
                val elapsedMs = if (lastBounceTimestampMs == 0L) Long.MAX_VALUE else (now - lastBounceTimestampMs)

                if (!shouldAttemptBounceRecovery(stillConfigured, stillConnected, hasPerm, elapsedMs, BOUNCE_COOLDOWN_MS)) {
                    return@postDelayed
                }

                lastBounceTimestampMs = now
                val cr = appContext.contentResolver
                val currentServices = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                val withoutTarget = buildAccessibilityServicesWithoutTarget(
                    currentServices = currentServices,
                    packageName = appContext.packageName,
                    serviceClassName = WifiAccessibilityHelperService::class.java.name
                )
                val removed = Settings.Secure.putString(
                    cr,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                    withoutTarget
                )
                Log.w(TAG, "Zombie accessibility detected; bounced OFF (removed=$removed), re-enabling shortly.")

                mainHandler.postDelayed({
                    try {
                        val crInner = appContext.contentResolver
                        val latestServices = Settings.Secure.getString(crInner, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                        val reenabledServices = buildUpdatedAccessibilityServices(
                            currentServices = latestServices,
                            packageName = appContext.packageName,
                            serviceClassName = WifiAccessibilityHelperService::class.java.name
                        )
                        val putServicesSuccess = Settings.Secure.putString(
                            crInner,
                            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                            reenabledServices
                        )
                        val putEnabledSuccess = Settings.Secure.putInt(
                            crInner,
                            Settings.Secure.ACCESSIBILITY_ENABLED,
                            1
                        )
                        Log.i(TAG, "Accessibility bounce re-enable completed. Services: $putServicesSuccess, Enabled: $putEnabledSuccess")
                    } catch (t: Throwable) {
                        Log.e(TAG, "Failed re-enabling Accessibility after bounce", t)
                    }
                }, BOUNCE_REENABLE_DELAY_MS)
            } catch (t: Throwable) {
                Log.e(TAG, "Error during scheduled accessibility bounce recovery", t)
            }
        }, BOUNCE_CHECK_DELAY_MS)
    }
}
