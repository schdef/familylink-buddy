package com.familylink.buddy.child

import com.familylink.buddy.child.data.ProtectionHealthChecker
import com.familylink.buddy.child.data.ProtectionHealthReport
import com.familylink.buddy.child.data.ProtectionHealthSnapshot
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtectionHealthTest {

    private fun healthySnapshot(
        accessibilityConnected: Boolean = true,
        accessibilityConfigured: Boolean = true,
        accessibilityMalfunctioning: Boolean = false,
        overlayGranted: Boolean = true,
        usageAccessGranted: Boolean = true,
        batteryOptimizationIgnored: Boolean = true,
        exactAlarmsGranted: Boolean = true,
        fullScreenIntentGranted: Boolean = true,
        postNotificationsGranted: Boolean = true,
        notificationListenerGranted: Boolean = true,
        dndAccessGranted: Boolean = true,
        cameraGranted: Boolean = true,
        callLogGranted: Boolean = true,
        hasParentPin: Boolean = true,
        widgetServiceRunning: Boolean = true,
        androidSdkInt: Int = 34,
        appVersion: String = "1.2.7"
    ) = ProtectionHealthSnapshot(
        accessibilityConnected = accessibilityConnected,
        accessibilityConfigured = accessibilityConfigured,
        accessibilityMalfunctioning = accessibilityMalfunctioning,
        overlayGranted = overlayGranted,
        usageAccessGranted = usageAccessGranted,
        batteryOptimizationIgnored = batteryOptimizationIgnored,
        exactAlarmsGranted = exactAlarmsGranted,
        fullScreenIntentGranted = fullScreenIntentGranted,
        postNotificationsGranted = postNotificationsGranted,
        notificationListenerGranted = notificationListenerGranted,
        dndAccessGranted = dndAccessGranted,
        cameraGranted = cameraGranted,
        callLogGranted = callLogGranted,
        hasParentPin = hasParentPin,
        widgetServiceRunning = widgetServiceRunning,
        androidSdkInt = androidSdkInt,
        appVersion = appVersion
    )

    @Test
    fun testAllHealthySnapshotReportsHealthyZeroIssues() {
        val report = ProtectionHealthChecker.evaluate(healthySnapshot())

        assertEquals(ProtectionHealthReport.STATUS_HEALTHY, report.overallStatus)
        assertEquals("healthy", report.overallStatus)
        assertEquals(0, report.criticalIssuesCount)
        assertEquals(0, report.warningIssuesCount)
        assertEquals(0, report.totalIssuesCount)
    }

    @Test
    fun testWarningOnlyIssuesReportWarningAndExactCounts() {
        val subsetReport = ProtectionHealthChecker.evaluate(
            healthySnapshot(
                hasParentPin = false,
                cameraGranted = false,
                overlayGranted = false
            )
        )
        assertEquals("warning", subsetReport.overallStatus)
        assertEquals(0, subsetReport.criticalIssuesCount)
        assertEquals(3, subsetReport.warningIssuesCount)
        assertEquals(3, subsetReport.totalIssuesCount)

        // All 9 warning checks failing simultaneously
        val allWarningsReport = ProtectionHealthChecker.evaluate(
            healthySnapshot(
                overlayGranted = false,
                exactAlarmsGranted = false,
                fullScreenIntentGranted = false,
                postNotificationsGranted = false,
                notificationListenerGranted = false,
                dndAccessGranted = false,
                cameraGranted = false,
                callLogGranted = false,
                hasParentPin = false
            )
        )
        assertEquals("warning", allWarningsReport.overallStatus)
        assertEquals(0, allWarningsReport.criticalIssuesCount)
        assertEquals(9, allWarningsReport.warningIssuesCount)
        assertEquals(9, allWarningsReport.totalIssuesCount)
    }

    @Test
    fun testCriticalIssuesAndAccessibilityNotDoubleCounted() {
        // Accessibility disconnected AND malfunctioning -> must count once as critical!
        val zombieA11yReport = ProtectionHealthChecker.evaluate(
            healthySnapshot(
                accessibilityConnected = false,
                accessibilityConfigured = true,
                accessibilityMalfunctioning = true
            )
        )
        assertEquals("critical", zombieA11yReport.overallStatus)
        assertEquals(1, zombieA11yReport.criticalIssuesCount)
        assertEquals(0, zombieA11yReport.warningIssuesCount)
        assertEquals(1, zombieA11yReport.totalIssuesCount)

        // Malfunctioning alone (even if connected flag true) -> counts once as critical
        val malfOnlyReport = ProtectionHealthChecker.evaluate(
            healthySnapshot(
                accessibilityConnected = true,
                accessibilityMalfunctioning = true
            )
        )
        assertEquals("critical", malfOnlyReport.overallStatus)
        assertEquals(1, malfOnlyReport.criticalIssuesCount)

        // All 4 critical checks failing + 2 warnings -> critical=4, warning=2, total=6
        val allCriticalAndTwoWarnings = ProtectionHealthChecker.evaluate(
            healthySnapshot(
                accessibilityConnected = false,
                accessibilityMalfunctioning = true,
                usageAccessGranted = false,
                batteryOptimizationIgnored = false,
                widgetServiceRunning = false,
                cameraGranted = false,
                hasParentPin = false
            )
        )
        assertEquals("critical", allCriticalAndTwoWarnings.overallStatus)
        assertEquals(4, allCriticalAndTwoWarnings.criticalIssuesCount)
        assertEquals(2, allCriticalAndTwoWarnings.warningIssuesCount)
        assertEquals(6, allCriticalAndTwoWarnings.totalIssuesCount)
    }

    @Test
    fun testToJsonObjectExactSchemaAndAppendSummaryTo() {
        val snapshot = healthySnapshot(
            accessibilityConnected = false,
            accessibilityConfigured = true,
            accessibilityMalfunctioning = true,
            overlayGranted = false,
            callLogGranted = false,
            androidSdkInt = 34,
            appVersion = "1.2.7"
        )
        val report = ProtectionHealthChecker.evaluate(snapshot)
        val json = report.toJsonObject()

        assertEquals("success", json.getString("status"))
        assertEquals("critical", json.getString("overallStatus"))
        assertEquals(1, json.getInt("criticalIssuesCount"))
        assertEquals(2, json.getInt("warningIssuesCount"))
        assertEquals(3, json.getInt("totalIssuesCount"))
        assertEquals(34, json.getInt("androidSdkInt"))
        assertEquals("1.2.7", json.getString("appVersion"))

        val checks = json.getJSONObject("checks")
        assertEquals(15, checks.length())
        assertFalse(checks.getBoolean("accessibilityConnected"))
        assertTrue(checks.getBoolean("accessibilityConfigured"))
        assertTrue(checks.getBoolean("accessibilityMalfunctioning"))
        assertFalse(checks.getBoolean("overlayGranted"))
        assertTrue(checks.getBoolean("usageAccessGranted"))
        assertTrue(checks.getBoolean("batteryOptimizationIgnored"))
        assertTrue(checks.getBoolean("exactAlarmsGranted"))
        assertTrue(checks.getBoolean("fullScreenIntentGranted"))
        assertTrue(checks.getBoolean("postNotificationsGranted"))
        assertTrue(checks.getBoolean("notificationListenerGranted"))
        assertTrue(checks.getBoolean("dndAccessGranted"))
        assertTrue(checks.getBoolean("cameraGranted"))
        assertFalse(checks.getBoolean("callLogGranted"))
        assertTrue(checks.getBoolean("hasParentPin"))
        assertTrue(checks.getBoolean("widgetServiceRunning"))

        val target = JSONObject().put("status", "online")
        report.appendSummaryTo(target)
        assertEquals("online", target.getString("status"))
        assertEquals("critical", target.getString("healthStatus"))
        assertEquals(3, target.getInt("healthIssueCount"))
        assertEquals(1, target.getInt("healthCriticalCount"))
    }
}
