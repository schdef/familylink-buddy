package com.familylink.buddy.child

import android.accessibilityservice.AccessibilityService
import com.familylink.buddy.child.data.AccessibilityAutoRecovery
import com.familylink.buddy.child.service.WifiAccessibilityHelperService
import com.familylink.buddy.child.ui.SetupGuideHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityAutoRecoveryLogicTest {

    private val testPackage = "com.familylink.buddy.child"
    private val testServiceClass = "com.familylink.buddy.child.service.WifiAccessibilityHelperService"
    private val expectedService = "$testPackage/$testServiceClass"

    @Test
    fun testBuildUpdatedServicesWhenNullOrEmpty() {
        val resultNull = AccessibilityAutoRecovery.buildUpdatedAccessibilityServices(
            currentServices = null,
            packageName = testPackage,
            serviceClassName = testServiceClass
        )
        assertEquals(expectedService, resultNull)

        val resultEmpty = AccessibilityAutoRecovery.buildUpdatedAccessibilityServices(
            currentServices = "",
            packageName = testPackage,
            serviceClassName = testServiceClass
        )
        assertEquals(expectedService, resultEmpty)

        val resultBlank = AccessibilityAutoRecovery.buildUpdatedAccessibilityServices(
            currentServices = "   ",
            packageName = testPackage,
            serviceClassName = testServiceClass
        )
        assertEquals(expectedService, resultBlank)
    }

    @Test
    fun testBuildUpdatedServicesWhenAlreadyPresent() {
        val current = expectedService
        val result = AccessibilityAutoRecovery.buildUpdatedAccessibilityServices(
            currentServices = current,
            packageName = testPackage,
            serviceClassName = testServiceClass
        )
        assertEquals(expectedService, result)

        val multipleWithTarget = "com.google.android.talkback/.TalkBackService:$expectedService"
        val resultMultiple = AccessibilityAutoRecovery.buildUpdatedAccessibilityServices(
            currentServices = multipleWithTarget,
            packageName = testPackage,
            serviceClassName = testServiceClass
        )
        assertEquals(multipleWithTarget, resultMultiple)
    }

    @Test
    fun testBuildUpdatedServicesWhenOtherServicesPresent() {
        val otherService = "com.google.android.marvin.talkback/.TalkBackService"
        val result = AccessibilityAutoRecovery.buildUpdatedAccessibilityServices(
            currentServices = otherService,
            packageName = testPackage,
            serviceClassName = testServiceClass
        )
        assertEquals("$otherService:$expectedService", result)
    }

    @Test
    fun testBuildUpdatedServicesHandlesWhitespaceAndColonsCleanly() {
        val messy = "  com.foo/.Service1 :  com.bar/.Service2  "
        val result = AccessibilityAutoRecovery.buildUpdatedAccessibilityServices(
            currentServices = messy,
            packageName = testPackage,
            serviceClassName = testServiceClass
        )
        assertEquals("com.foo/.Service1:com.bar/.Service2:$expectedService", result)
    }

    @Test
    fun testBuildWithoutTargetWhenNullOrEmpty() {
        assertEquals(
            "",
            AccessibilityAutoRecovery.buildAccessibilityServicesWithoutTarget(null, testPackage, testServiceClass)
        )
        assertEquals(
            "",
            AccessibilityAutoRecovery.buildAccessibilityServicesWithoutTarget("", testPackage, testServiceClass)
        )
        assertEquals(
            "",
            AccessibilityAutoRecovery.buildAccessibilityServicesWithoutTarget("   ", testPackage, testServiceClass)
        )
    }

    @Test
    fun testBuildWithoutTargetRemovesFullAndShortEntries() {
        assertEquals(
            "",
            AccessibilityAutoRecovery.buildAccessibilityServicesWithoutTarget(
                expectedService,
                testPackage,
                testServiceClass
            )
        )

        val shortForm = "$testPackage/.service.WifiAccessibilityHelperService"
        assertEquals(
            "",
            AccessibilityAutoRecovery.buildAccessibilityServicesWithoutTarget(
                shortForm,
                testPackage,
                testServiceClass
            )
        )

        val mixed = " com.foo/.Service1 : $expectedService : com.bar/.Service2 "
        assertEquals(
            "com.foo/.Service1:com.bar/.Service2",
            AccessibilityAutoRecovery.buildAccessibilityServicesWithoutTarget(
                mixed,
                testPackage,
                testServiceClass
            )
        )
    }

    @Test
    fun testBuildWithoutTargetPreservesUnrelatedServices() {
        val other = "com.google.android.marvin.talkback/.TalkBackService:com.other/.Helper"
        assertEquals(
            other,
            AccessibilityAutoRecovery.buildAccessibilityServicesWithoutTarget(
                other,
                testPackage,
                testServiceClass
            )
        )
    }

    @Test
    fun testShouldAttemptBounceRecovery() {
        assertTrue(
            AccessibilityAutoRecovery.shouldAttemptBounceRecovery(
                isConfiguredInSettings = true,
                isServiceConnected = false,
                hasWriteSecureSettings = true,
                lastBounceElapsedMs = 30_000L,
                minCooldownMs = 30_000L
            )
        )

        // Not configured in settings -> should not bounce (immediate enable handles it)
        assertFalse(
            AccessibilityAutoRecovery.shouldAttemptBounceRecovery(
                isConfiguredInSettings = false,
                isServiceConnected = false,
                hasWriteSecureSettings = true,
                lastBounceElapsedMs = 60_000L,
                minCooldownMs = 30_000L
            )
        )

        // Already connected -> healthy, no bounce needed
        assertFalse(
            AccessibilityAutoRecovery.shouldAttemptBounceRecovery(
                isConfiguredInSettings = true,
                isServiceConnected = true,
                hasWriteSecureSettings = true,
                lastBounceElapsedMs = 60_000L,
                minCooldownMs = 30_000L
            )
        )

        // Missing WRITE_SECURE_SETTINGS -> cannot bounce
        assertFalse(
            AccessibilityAutoRecovery.shouldAttemptBounceRecovery(
                isConfiguredInSettings = true,
                isServiceConnected = false,
                hasWriteSecureSettings = false,
                lastBounceElapsedMs = 60_000L,
                minCooldownMs = 30_000L
            )
        )

        // Within cooldown window -> skip to avoid loop
        assertFalse(
            AccessibilityAutoRecovery.shouldAttemptBounceRecovery(
                isConfiguredInSettings = true,
                isServiceConnected = false,
                hasWriteSecureSettings = true,
                lastBounceElapsedMs = 29_999L,
                minCooldownMs = 30_000L
            )
        )
    }

    @Test
    fun testAccessibilityHealthAndMalfunctioningHelpers() {
        // Healthy: configured in settings AND live service connected
        assertTrue(SetupGuideHelper.isAccessibilityHealthOk(isConfiguredInSettings = true, isServiceInstanceConnected = true))
        assertFalse(SetupGuideHelper.isAccessibilityMalfunctioning(isConfiguredInSettings = true, isServiceInstanceConnected = true))

        // Zombie / malfunctioning: configured in settings, NOT connected
        assertFalse(SetupGuideHelper.isAccessibilityHealthOk(isConfiguredInSettings = true, isServiceInstanceConnected = false))
        assertTrue(SetupGuideHelper.isAccessibilityMalfunctioning(isConfiguredInSettings = true, isServiceInstanceConnected = false))

        // Not granted at all: neither healthy nor malfunctioning
        assertFalse(SetupGuideHelper.isAccessibilityHealthOk(isConfiguredInSettings = false, isServiceInstanceConnected = false))
        assertFalse(SetupGuideHelper.isAccessibilityMalfunctioning(isConfiguredInSettings = false, isServiceInstanceConnected = false))

        // Edge case: instance connected but not in settings string
        assertFalse(SetupGuideHelper.isAccessibilityHealthOk(isConfiguredInSettings = false, isServiceInstanceConnected = true))
        assertFalse(SetupGuideHelper.isAccessibilityMalfunctioning(isConfiguredInSettings = false, isServiceInstanceConnected = true))
    }

    @Test
    fun testDescribeScreenshotFailureMapsKnownAndUnknownCodes() {
        val internal = WifiAccessibilityHelperService.describeScreenshotFailure(
            AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR
        )
        assertTrue(internal.contains("internal", ignoreCase = true))
        assertTrue(internal.contains("errorCode=1"))

        val noAccess = WifiAccessibilityHelperService.describeScreenshotFailure(
            AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS
        )
        assertTrue(noAccess.contains("denied", ignoreCase = true))
        assertTrue(noAccess.contains("errorCode=2"))

        val rateLimited = WifiAccessibilityHelperService.describeScreenshotFailure(
            AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT
        )
        assertTrue(rateLimited.contains("rate-limited", ignoreCase = true))
        assertTrue(rateLimited.contains("errorCode=3"))

        val invalidDisplay = WifiAccessibilityHelperService.describeScreenshotFailure(
            AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY
        )
        assertTrue(invalidDisplay.contains("display", ignoreCase = true))
        assertTrue(invalidDisplay.contains("errorCode=4"))

        val invalidWindow = WifiAccessibilityHelperService.describeScreenshotFailure(
            AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_WINDOW
        )
        assertTrue(invalidWindow.contains("window", ignoreCase = true))
        assertTrue(invalidWindow.contains("errorCode=5"))

        val secureWindow = WifiAccessibilityHelperService.describeScreenshotFailure(
            AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW
        )
        assertTrue(secureWindow.contains("secure", ignoreCase = true))
        assertTrue(secureWindow.contains("errorCode=6"))

        val unknown = WifiAccessibilityHelperService.describeScreenshotFailure(999)
        assertTrue(unknown.contains("errorCode=999"))
    }
}
