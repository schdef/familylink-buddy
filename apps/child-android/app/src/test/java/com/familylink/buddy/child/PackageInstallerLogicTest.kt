package com.familylink.buddy.child

import android.content.pm.PackageInstaller
import com.familylink.buddy.child.data.InstallAttemptResult
import com.familylink.buddy.child.data.InstallCallbackOutcome
import com.familylink.buddy.child.data.InstallLaunchStatus
import com.familylink.buddy.child.data.InstallOutcomeType
import com.familylink.buddy.child.data.PackageInstallerHelper
import com.familylink.buddy.child.data.PackageInstallerStatusBus
import com.familylink.buddy.child.data.PendingUserActionRouteResult
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class PackageInstallerLogicTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @After
    fun tearDown() {
        PackageInstallerStatusBus.clearForTest()
    }

    @Test
    fun testIsApkValidWithNullOrNonExistentFile() {
        assertFalse(PackageInstallerHelper.isApkValid(null))
        assertFalse(PackageInstallerHelper.isApkValid(File("non_existent_path.apk")))
    }

    @Test
    fun testIsApkValidWithEmptyOrSmallFile() {
        val emptyFile = tempFolder.newFile("empty.apk")
        assertFalse(PackageInstallerHelper.isApkValid(emptyFile))

        // 500 KB file (still too small for valid release apk)
        val smallFile = tempFolder.newFile("small.apk")
        val rafSmall = RandomAccessFile(smallFile, "rw")
        rafSmall.setLength(500 * 1024)
        rafSmall.close()
        assertFalse(PackageInstallerHelper.isApkValid(smallFile))
    }

    @Test
    fun testIsApkValidWithPlausibleSize() {
        // File > 1MB (e.g. 2MB)
        val validFile = tempFolder.newFile("release.apk")
        val rafValid = RandomAccessFile(validFile, "rw")
        rafValid.setLength(2 * 1024 * 1024)
        rafValid.close()
        assertTrue(PackageInstallerHelper.isApkValid(validFile))
    }

    @Test
    fun testActionInstallStatusConstant() {
        assertEquals(
            "com.familylink.buddy.child.ACTION_INSTALL_STATUS",
            PackageInstallerHelper.ACTION_INSTALL_STATUS
        )
    }

    @Test
    fun testInstallAttemptResultIsSuccessMapping() {
        assertTrue(InstallAttemptResult(InstallLaunchStatus.SESSION_COMMITTED).isSuccess)
        assertTrue(InstallAttemptResult(InstallLaunchStatus.FALLBACK_ACTIVITY_LAUNCHED).isSuccess)
        assertFalse(InstallAttemptResult(InstallLaunchStatus.PERMISSION_REQUIRED, "Need permission").isSuccess)
        assertFalse(InstallAttemptResult(InstallLaunchStatus.INVALID_APK, "Invalid").isSuccess)
        assertFalse(InstallAttemptResult(InstallLaunchStatus.FAILED, "IO error").isSuccess)
    }

    @Test
    fun testClassifyInstallStatusCoversAllOutcomes() {
        val pending = PackageInstallerHelper.classifyInstallStatus(
            PackageInstaller.STATUS_PENDING_USER_ACTION,
            "  User confirmation needed  "
        )
        assertEquals(InstallOutcomeType.PENDING_USER_ACTION, pending.type)
        assertEquals(PackageInstaller.STATUS_PENDING_USER_ACTION, pending.statusCode)
        assertEquals("User confirmation needed", pending.message)

        val success = PackageInstallerHelper.classifyInstallStatus(
            PackageInstaller.STATUS_SUCCESS,
            "   "
        )
        assertEquals(InstallOutcomeType.SUCCESS, success.type)
        assertEquals(PackageInstaller.STATUS_SUCCESS, success.statusCode)
        assertNull(success.message)

        val cancelled = PackageInstallerHelper.classifyInstallStatus(
            PackageInstaller.STATUS_FAILURE_ABORTED,
            "Cancelled by user"
        )
        assertEquals(InstallOutcomeType.CANCELLED, cancelled.type)
        assertEquals(PackageInstaller.STATUS_FAILURE_ABORTED, cancelled.statusCode)
        assertEquals("Cancelled by user", cancelled.message)

        val failureCodes = listOf(
            PackageInstaller.STATUS_FAILURE,
            PackageInstaller.STATUS_FAILURE_BLOCKED,
            PackageInstaller.STATUS_FAILURE_CONFLICT,
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE,
            PackageInstaller.STATUS_FAILURE_INVALID,
            PackageInstaller.STATUS_FAILURE_STORAGE,
            999
        )
        for (code in failureCodes) {
            val outcome = PackageInstallerHelper.classifyInstallStatus(code, "Failure $code")
            assertEquals(InstallOutcomeType.FAILURE, outcome.type)
            assertEquals(code, outcome.statusCode)
            assertEquals("Failure $code", outcome.message)
        }
    }

    @Test
    fun testStatusBusPendingActionHandlerRegistrationLifecycle() {
        assertFalse(PackageInstallerStatusBus.hasPendingActionHandler())

        val unregisterFirst = PackageInstallerStatusBus.registerPendingActionHandler { true }
        assertTrue(PackageInstallerStatusBus.hasPendingActionHandler())

        val unregisterSecond = PackageInstallerStatusBus.registerPendingActionHandler { false }
        assertTrue(PackageInstallerStatusBus.hasPendingActionHandler())

        unregisterFirst()
        assertTrue(PackageInstallerStatusBus.hasPendingActionHandler())

        unregisterSecond()
        assertFalse(PackageInstallerStatusBus.hasPendingActionHandler())
    }

    @Test
    fun testStatusBusOutcomeDispatchAndUnregister() = runBlocking {
        val received = mutableListOf<InstallCallbackOutcome>()
        val unregister = PackageInstallerStatusBus.registerOutcomeListener { received.add(it) }

        val firstFlowValue = async {
            withTimeout(2000) {
                PackageInstallerStatusBus.outcomes.first()
            }
        }
        // Yield briefly so collector subscribes before tryEmit fires
        kotlinx.coroutines.yield()

        val cancelled = InstallCallbackOutcome(
            type = InstallOutcomeType.CANCELLED,
            statusCode = PackageInstaller.STATUS_FAILURE_ABORTED,
            message = "aborted"
        )
        PackageInstallerStatusBus.dispatchOutcome(cancelled)

        assertEquals(listOf(cancelled), received)
        assertEquals(cancelled, firstFlowValue.await())

        unregister()
        PackageInstallerStatusBus.dispatchOutcome(
            InstallCallbackOutcome(InstallOutcomeType.SUCCESS, PackageInstaller.STATUS_SUCCESS)
        )
        assertEquals(1, received.size)
    }

    @Test
    fun testRoutePendingUserActionForegroundTakesPrecedence() {
        var notifCalled = false
        var overlayCalled = false

        val result = PackageInstallerHelper.routePendingUserAction(
            confirmPayload = "confirm-intent",
            dispatchForeground = { it == "confirm-intent" },
            postNotificationFallback = {
                notifCalled = true
            },
            tryOverlayLaunch = {
                overlayCalled = true
            }
        )

        assertEquals(PendingUserActionRouteResult.HANDLED_IN_FOREGROUND, result)
        assertFalse(notifCalled)
        assertFalse(overlayCalled)
    }

    @Test
    fun testRoutePendingUserActionAlwaysPostsNotificationWhenForegroundDoesNotHandle() {
        var notifPayload: String? = null
        var overlayPayload: String? = null

        val notifResult = PackageInstallerHelper.routePendingUserAction(
            confirmPayload = "confirm-intent",
            dispatchForeground = { false },
            postNotificationFallback = { notifPayload = it },
            tryOverlayLaunch = { overlayPayload = it }
        )
        assertEquals(PendingUserActionRouteResult.POSTED_NOTIFICATION_FALLBACK, notifResult)
        assertEquals("confirm-intent", notifPayload)
        assertEquals("confirm-intent", overlayPayload)

        var missingNotifCalled = false
        val missingResult = PackageInstallerHelper.routePendingUserAction<String>(
            confirmPayload = null,
            dispatchForeground = { true },
            postNotificationFallback = { missingNotifCalled = true }
        )
        assertEquals(PendingUserActionRouteResult.NO_CONFIRM_INTENT, missingResult)
        assertFalse(missingNotifCalled)
    }
}
