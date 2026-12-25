package com.familylink.buddy.child.data

import android.Manifest
import android.app.AppOpsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.familylink.buddy.child.BuildConfig
import com.familylink.buddy.child.ui.SetupGuideHelper
import org.json.JSONObject

/**
 * Immutable snapshot of all child-device protection permissions and service states.
 */
data class ProtectionHealthSnapshot(
    val accessibilityConnected: Boolean,
    val accessibilityConfigured: Boolean,
    val accessibilityMalfunctioning: Boolean,
    val overlayGranted: Boolean,
    val usageAccessGranted: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val exactAlarmsGranted: Boolean,
    val fullScreenIntentGranted: Boolean,
    val postNotificationsGranted: Boolean,
    val notificationListenerGranted: Boolean,
    val dndAccessGranted: Boolean,
    val cameraGranted: Boolean,
    val callLogGranted: Boolean,
    val hasParentPin: Boolean,
    val widgetServiceRunning: Boolean,
    val androidSdkInt: Int,
    val appVersion: String
)

/**
 * Pure evaluated protection health report derived from a [ProtectionHealthSnapshot].
 */
data class ProtectionHealthReport(
    val snapshot: ProtectionHealthSnapshot,
    val overallStatus: String,
    val criticalIssuesCount: Int,
    val warningIssuesCount: Int,
    val totalIssuesCount: Int = criticalIssuesCount + warningIssuesCount
) {
    fun toJsonObject(): JSONObject {
        val checks = JSONObject().apply {
            put("accessibilityConnected", snapshot.accessibilityConnected)
            put("accessibilityConfigured", snapshot.accessibilityConfigured)
            put("accessibilityMalfunctioning", snapshot.accessibilityMalfunctioning)
            put("overlayGranted", snapshot.overlayGranted)
            put("usageAccessGranted", snapshot.usageAccessGranted)
            put("batteryOptimizationIgnored", snapshot.batteryOptimizationIgnored)
            put("exactAlarmsGranted", snapshot.exactAlarmsGranted)
            put("fullScreenIntentGranted", snapshot.fullScreenIntentGranted)
            put("postNotificationsGranted", snapshot.postNotificationsGranted)
            put("notificationListenerGranted", snapshot.notificationListenerGranted)
            put("dndAccessGranted", snapshot.dndAccessGranted)
            put("cameraGranted", snapshot.cameraGranted)
            put("callLogGranted", snapshot.callLogGranted)
            put("hasParentPin", snapshot.hasParentPin)
            put("widgetServiceRunning", snapshot.widgetServiceRunning)
        }
        return JSONObject().apply {
            put("status", "success")
            put("overallStatus", overallStatus)
            put("criticalIssuesCount", criticalIssuesCount)
            put("warningIssuesCount", warningIssuesCount)
            put("totalIssuesCount", totalIssuesCount)
            put("androidSdkInt", snapshot.androidSdkInt)
            put("appVersion", snapshot.appVersion)
            put("checks", checks)
        }
    }

    fun appendSummaryTo(target: JSONObject): JSONObject {
        target.put("healthStatus", overallStatus)
        target.put("healthIssueCount", totalIssuesCount)
        target.put("healthCriticalCount", criticalIssuesCount)
        return target
    }

    companion object {
        const val STATUS_HEALTHY = "healthy"
        const val STATUS_WARNING = "warning"
        const val STATUS_CRITICAL = "critical"

        fun fromSnapshot(snapshot: ProtectionHealthSnapshot): ProtectionHealthReport {
            var critical = 0
            // Accessibility broken (disconnected or zombie/malfunctioning) counts once as critical.
            if (!snapshot.accessibilityConnected || snapshot.accessibilityMalfunctioning) {
                critical++
            }
            if (!snapshot.usageAccessGranted) critical++
            if (!snapshot.batteryOptimizationIgnored) critical++
            if (!snapshot.widgetServiceRunning) critical++

            var warning = 0
            if (!snapshot.overlayGranted) warning++
            if (!snapshot.exactAlarmsGranted) warning++
            if (!snapshot.fullScreenIntentGranted) warning++
            if (!snapshot.postNotificationsGranted) warning++
            if (!snapshot.notificationListenerGranted) warning++
            if (!snapshot.dndAccessGranted) warning++
            if (!snapshot.cameraGranted) warning++
            if (!snapshot.callLogGranted) warning++
            if (!snapshot.hasParentPin) warning++

            val overall = when {
                critical > 0 -> STATUS_CRITICAL
                warning > 0 -> STATUS_WARNING
                else -> STATUS_HEALTHY
            }

            return ProtectionHealthReport(
                snapshot = snapshot,
                overallStatus = overall,
                criticalIssuesCount = critical,
                warningIssuesCount = warning,
                totalIssuesCount = critical + warning
            )
        }
    }
}

/**
 * Collects live Android protection permission/service checks and evaluates them into a
 * [ProtectionHealthReport] for `GET /health_status`, `GET /status`, and `GET /volume_report`.
 */
object ProtectionHealthChecker {
    private const val TAG = "ProtectionHealthChecker"
    private const val WIDGET_SERVICE_PREFS = "widget_service_prefs"
    private const val KEY_SERVICE_RUNNING = "service_running"

    fun evaluate(snapshot: ProtectionHealthSnapshot): ProtectionHealthReport {
        return ProtectionHealthReport.fromSnapshot(snapshot)
    }

    fun collect(
        context: Context,
        repository: FamilyTimeRepository? = null
    ): ProtectionHealthReport {
        val snapshot = ProtectionHealthSnapshot(
            accessibilityConnected = safeCheck("accessibilityConnected") {
                SetupGuideHelper.isAccessibilityServiceEnabled(context)
            },
            accessibilityConfigured = safeCheck("accessibilityConfigured") {
                SetupGuideHelper.isAccessibilityServiceConfiguredInSettings(context)
            },
            accessibilityMalfunctioning = safeCheck("accessibilityMalfunctioning") {
                SetupGuideHelper.isAccessibilityServiceMalfunctioning(context)
            },
            overlayGranted = safeCheck("overlayGranted") {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    Settings.canDrawOverlays(context)
                } else {
                    true
                }
            },
            usageAccessGranted = safeCheck("usageAccessGranted") {
                isUsageAccessGranted(context)
            },
            batteryOptimizationIgnored = safeCheck("batteryOptimizationIgnored") {
                SetupGuideHelper.isBatteryOptimizationIgnored(context)
            },
            exactAlarmsGranted = safeCheck("exactAlarmsGranted") {
                SetupGuideHelper.canScheduleExactAlarms(context)
            },
            fullScreenIntentGranted = safeCheck("fullScreenIntentGranted") {
                SetupGuideHelper.canUseFullScreenIntent(context)
            },
            postNotificationsGranted = safeCheck("postNotificationsGranted") {
                SetupGuideHelper.hasPostNotificationsPermission(context)
            },
            notificationListenerGranted = safeCheck("notificationListenerGranted") {
                NotificationManagerCompat.getEnabledListenerPackages(context)
                    .contains(context.packageName)
            },
            dndAccessGranted = safeCheck("dndAccessGranted") {
                SetupGuideHelper.isNotificationPolicyAccessGranted(context)
            },
            cameraGranted = safeCheck("cameraGranted") {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED
            },
            callLogGranted = safeCheck("callLogGranted") {
                CallLogManager.hasCallLogPermission(context)
            },
            hasParentPin = safeCheck("hasParentPin") {
                (repository ?: FamilyTimeRepository(context)).isPinConfiguredSync()
            },
            widgetServiceRunning = safeCheck("widgetServiceRunning") {
                context.getSharedPreferences(WIDGET_SERVICE_PREFS, Context.MODE_PRIVATE)
                    .getBoolean(KEY_SERVICE_RUNNING, false)
            },
            androidSdkInt = Build.VERSION.SDK_INT,
            appVersion = resolveAppVersion(context)
        )
        return evaluate(snapshot)
    }

    private fun isUsageAccessGranted(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),
                context.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),
                context.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun resolveAppVersion(context: Context): String {
        return try {
            val pm = context.packageManager
            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, 0)
            }
            pkgInfo.versionName?.takeIf { it.isNotBlank() } ?: BuildConfig.VERSION_NAME
        } catch (_: Throwable) {
            BuildConfig.VERSION_NAME
        }
    }

    private inline fun safeCheck(name: String, defaultValue: Boolean = false, block: () -> Boolean): Boolean {
        return try {
            block()
        } catch (t: Throwable) {
            try {
                Log.w(TAG, "Protection health check '$name' failed: ${t.message}")
            } catch (_: Throwable) {
            }
            defaultValue
        }
    }
}
