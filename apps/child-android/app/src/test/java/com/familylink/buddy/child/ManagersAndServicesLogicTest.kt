package com.familylink.buddy.child

import android.content.SharedPreferences
import android.content.pm.PackageInstaller
import android.hardware.camera2.CameraCharacteristics
import android.media.AudioManager
import android.os.Build
import com.familylink.buddy.child.data.AccessibilityAutoRecovery
import com.familylink.buddy.child.data.AccessibilityNodeSnapshot
import com.familylink.buddy.child.data.AntiTamperDetector
import com.familylink.buddy.child.data.AudioPlaybackManager
import com.familylink.buddy.child.data.CallLogManager
import com.familylink.buddy.child.data.CallType
import com.familylink.buddy.child.data.CameraDimension
import com.familylink.buddy.child.data.InstallCallbackOutcome
import com.familylink.buddy.child.data.InstallOutcomeType
import com.familylink.buddy.child.data.InstalledAppsManager
import com.familylink.buddy.child.data.PackageInstallerHelper
import com.familylink.buddy.child.data.PackageInstallerStatusBus
import com.familylink.buddy.child.data.QrCodeGenerator
import com.familylink.buddy.child.data.SilentCameraManager
import com.familylink.buddy.child.data.UpdateManager
import com.familylink.buddy.child.data.WalkieTalkieAudioManager
import com.familylink.buddy.child.data.WifiSwitchNodeMatcher
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ManagersAndServicesLogicTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @After
    fun tearDown() {
        AudioPlaybackManager.clearMediaInfo()
        PackageInstallerStatusBus.clearForTest()
    }

    // -------------------------------------------------------------------------
    // 1. WifiSwitchNodeMatcher (direct tests, read-only target)
    // -------------------------------------------------------------------------

    @Test
    fun testWifiSwitchNodeMatcher_emptyTreeAndExcludedSingleSwitches() {
        val emptyRoot = AccessibilityNodeSnapshot(
            id = 1,
            className = "android.widget.LinearLayout",
            text = "Network & internet",
            contentDescription = null,
            isCheckable = false,
            isChecked = false,
            isClickable = false
        )
        assertNull(WifiSwitchNodeMatcher.findWifiSwitchNodeId(emptyRoot))

        val hotspotOnlyRoot = AccessibilityNodeSnapshot(
            id = 1,
            className = "android.widget.LinearLayout",
            text = null,
            contentDescription = null,
            isCheckable = false,
            isChecked = false,
            isClickable = false,
            children = listOf(
                AccessibilityNodeSnapshot(
                    id = 2,
                    className = "android.widget.TextView",
                    text = "Hotspot",
                    contentDescription = null,
                    isCheckable = false,
                    isChecked = false,
                    isClickable = false
                ),
                AccessibilityNodeSnapshot(
                    id = 3,
                    className = "android.widget.Switch",
                    text = null,
                    contentDescription = null,
                    isCheckable = true,
                    isChecked = true,
                    isClickable = true
                )
            )
        )
        assertNull(WifiSwitchNodeMatcher.findWifiSwitchNodeId(hotspotOnlyRoot))

        val bluetoothOnlyRoot = AccessibilityNodeSnapshot(
            id = 1,
            className = "android.widget.LinearLayout",
            text = null,
            contentDescription = null,
            isCheckable = false,
            isChecked = false,
            isClickable = false,
            children = listOf(
                AccessibilityNodeSnapshot(
                    id = 2,
                    className = "android.widget.TextView",
                    text = "Bluetooth",
                    contentDescription = null,
                    isCheckable = false,
                    isChecked = false,
                    isClickable = false
                ),
                AccessibilityNodeSnapshot(
                    id = 3,
                    className = "android.widget.Switch",
                    text = null,
                    contentDescription = null,
                    isCheckable = true,
                    isChecked = false,
                    isClickable = true
                )
            )
        )
        assertNull(WifiSwitchNodeMatcher.findWifiSwitchNodeId(bluetoothOnlyRoot))
    }

    @Test
    fun testWifiSwitchNodeMatcher_contentDescAndCompoundButtonAndMultiSwitchBarrier() {
        // contentDescription-only match with CompoundButton
        val contentDescRoot = AccessibilityNodeSnapshot(
            id = 1,
            className = "android.widget.FrameLayout",
            text = null,
            contentDescription = null,
            isCheckable = false,
            isChecked = false,
            isClickable = false,
            children = listOf(
                AccessibilityNodeSnapshot(
                    id = 2,
                    className = "android.widget.CompoundButton",
                    text = null,
                    contentDescription = "WLAN",
                    isCheckable = false,
                    isChecked = true,
                    isClickable = true
                )
            )
        )
        assertEquals(2, WifiSwitchNodeMatcher.findWifiSwitchNodeId(contentDescRoot))

        // Multi-switch ancestor barrier: parent list contains Mobile data row + Wi-Fi row.
        // Grandparent/parent has 2 switches, so row text collection stops at each individual row.
        val multiRowRoot = AccessibilityNodeSnapshot(
            id = 1,
            className = "androidx.recyclerview.widget.RecyclerView",
            text = null,
            contentDescription = null,
            isCheckable = false,
            isChecked = false,
            isClickable = false,
            children = listOf(
                AccessibilityNodeSnapshot(
                    id = 10,
                    className = "android.widget.LinearLayout",
                    text = null,
                    contentDescription = null,
                    isCheckable = false,
                    isChecked = false,
                    isClickable = true,
                    children = listOf(
                        AccessibilityNodeSnapshot(
                            id = 11,
                            className = "android.widget.TextView",
                            text = "Mobile data",
                            contentDescription = null,
                            isCheckable = false,
                            isChecked = false,
                            isClickable = false
                        ),
                        AccessibilityNodeSnapshot(
                            id = 12,
                            className = "android.widget.Switch",
                            text = null,
                            contentDescription = null,
                            isCheckable = true,
                            isChecked = true,
                            isClickable = true
                        )
                    )
                ),
                AccessibilityNodeSnapshot(
                    id = 20,
                    className = "android.widget.LinearLayout",
                    text = null,
                    contentDescription = null,
                    isCheckable = false,
                    isChecked = false,
                    isClickable = true,
                    children = listOf(
                        AccessibilityNodeSnapshot(
                            id = 21,
                            className = "android.widget.TextView",
                            text = "Wi-Fi",
                            contentDescription = null,
                            isCheckable = false,
                            isChecked = false,
                            isClickable = false
                        ),
                        AccessibilityNodeSnapshot(
                            id = 22,
                            className = "android.widget.CheckBox",
                            text = null,
                            contentDescription = null,
                            isCheckable = true,
                            isChecked = true,
                            isClickable = true
                        )
                    )
                )
            )
        )
        assertEquals(22, WifiSwitchNodeMatcher.findWifiSwitchNodeId(multiRowRoot))
    }

    @Test
    fun testWifiSwitchNodeMatcher_allowedWifiSettingsPackages() {
        assertTrue(WifiSwitchNodeMatcher.isAllowedWifiSettingsPackage("com.vendor.settings.wifi"))
        assertTrue(WifiSwitchNodeMatcher.isAllowedWifiSettingsPackage("com.miui.securitycenter"))
        assertTrue(WifiSwitchNodeMatcher.isAllowedWifiSettingsPackage("com.coloros.safecenter"))
        assertTrue(WifiSwitchNodeMatcher.isAllowedWifiSettingsPackage("com.android.systemui"))
        assertTrue(WifiSwitchNodeMatcher.isAllowedWifiSettingsPackage("com.samsung.settings"))
        assertFalse(WifiSwitchNodeMatcher.isAllowedWifiSettingsPackage("com.example.browser"))
        assertFalse(WifiSwitchNodeMatcher.isAllowedWifiSettingsPackage("   "))
        assertFalse(WifiSwitchNodeMatcher.isAllowedWifiSettingsPackage(null))
    }

    // -------------------------------------------------------------------------
    // 2. InstalledAppsManager
    // -------------------------------------------------------------------------

    @Test
    fun testInstalledAppsManager_toMapAndExclusionsAndFilterSort() {
        val info = InstalledAppsManager.InstalledAppInfo(
            packageName = "com.example.game",
            label = "Fun Game"
        )
        assertEquals(
            mapOf("packageName" to "com.example.game", "label" to "Fun Game"),
            info.toMap()
        )

        assertTrue(InstalledAppsManager.isAllowedExcludedApp(null, ""))
        assertTrue(InstalledAppsManager.isAllowedExcludedApp(null, "   "))
        assertTrue(InstalledAppsManager.isAllowedExcludedApp(null, "com.oem.settings"))
        assertTrue(InstalledAppsManager.isAllowedExcludedApp(null, "com.oem.phone"))
        assertTrue(InstalledAppsManager.isAllowedExcludedApp(null, "com.custom.dialer.ui"))
        assertTrue(InstalledAppsManager.isAllowedExcludedApp(null, "com.android.contacts"))
        assertTrue(InstalledAppsManager.isAllowedExcludedApp(null, "com.google.android.contacts"))
        assertTrue(InstalledAppsManager.isAllowedExcludedApp(null, "com.android.server.telecom"))
        assertTrue(
            InstalledAppsManager.isAllowedExcludedApp(
                context = null,
                packageName = "COM.FAMILY.CHILD",
                ownPackage = "com.family.child"
            )
        )
        assertFalse(InstalledAppsManager.isAllowedExcludedApp(null, "com.mojang.minecraftpe"))

        val candidates = listOf(
            InstalledAppsManager.InstalledAppInfo("com.z.app", "Zebra"),
            InstalledAppsManager.InstalledAppInfo("com.android.settings", "Settings"),
            InstalledAppsManager.InstalledAppInfo("com.a.app", "alpha"),
            InstalledAppsManager.InstalledAppInfo("com.a.app", "Duplicate Alpha"),
            InstalledAppsManager.InstalledAppInfo("com.b.blank", "   "),
            InstalledAppsManager.InstalledAppInfo("   ", "BlankPkg")
        )
        val sorted = InstalledAppsManager.filterAndSortInstalledApps(candidates) { pkg ->
            InstalledAppsManager.isAllowedExcludedApp(null, pkg, ownPackage = "com.family.child")
        }
        assertEquals(
            listOf(
                mapOf("packageName" to "com.a.app", "label" to "alpha"),
                mapOf("packageName" to "com.b.blank", "label" to "com.b.blank"),
                mapOf("packageName" to "com.z.app", "label" to "Zebra")
            ),
            sorted
        )
    }

    // -------------------------------------------------------------------------
    // 3. CallLogManager
    // -------------------------------------------------------------------------

    @Test
    fun testCallLogManager_clampSyncLimitAndBuildCallRecord() {
        assertEquals(1, CallLogManager.clampSyncLimit(-10))
        assertEquals(1, CallLogManager.clampSyncLimit(0))
        assertEquals(100, CallLogManager.clampSyncLimit(100))
        assertEquals(500, CallLogManager.clampSyncLimit(999))

        val withId = CallLogManager.buildCallRecord(
            rawId = "42",
            phoneNumber = "+49123456",
            contactName = "Mom",
            callLogType = 2, // OUTGOING
            timestamp = 1700000000L,
            durationSeconds = 95L
        )
        assertEquals("call_42", withId.id)
        assertEquals("+49123456", withId.phoneNumber)
        assertEquals("Mom", withId.contactName)
        assertEquals(CallType.OUTGOING, withId.callType)
        assertEquals(1700000000L, withId.timestamp)
        assertEquals(95L, withId.durationSeconds)

        val fallbackId = CallLogManager.buildCallRecord(
            rawId = "   ",
            phoneNumber = null,
            contactName = null,
            callLogType = 3, // MISSED
            timestamp = 1700000100L,
            durationSeconds = 0L
        )
        assertEquals("call_1700000100_${"Unknown".hashCode()}", fallbackId.id)
        assertEquals("Unknown", fallbackId.phoneNumber)
        assertNull(fallbackId.contactName)
        assertEquals(CallType.MISSED, fallbackId.callType)
    }

    // -------------------------------------------------------------------------
    // 4. AudioPlaybackManager
    // -------------------------------------------------------------------------

    @Test
    fun testAudioPlaybackManager_mediaInfoControllerSelectionAndVolumeHelpers() {
        AudioPlaybackManager.updateMediaInfo("Song One", "Artist A", "com.spotify.music")
        // Null/null preserves existing state
        AudioPlaybackManager.updateMediaInfo(null, null, "com.other.app")
        assertEquals("Song One", AudioPlaybackManager.currentMediaTitle)
        assertEquals("Artist A", AudioPlaybackManager.currentMediaArtist)
        assertEquals("com.spotify.music", AudioPlaybackManager.currentMediaPackage)

        // New title with null artist clears artist
        AudioPlaybackManager.updateMediaInfo("New Song", null, "com.youtube.music")
        assertEquals("New Song", AudioPlaybackManager.currentMediaTitle)
        assertNull(AudioPlaybackManager.currentMediaArtist)
        assertEquals("com.youtube.music", AudioPlaybackManager.currentMediaPackage)

        val playingOther = AudioPlaybackManager.PlaybackControllerInfo("com.other", 3) // STATE_PLAYING=3
        val pausedCurrent = AudioPlaybackManager.PlaybackControllerInfo("com.current", 2) // STATE_PAUSED=2
        val playingCurrent = AudioPlaybackManager.PlaybackControllerInfo("com.current", 6) // STATE_BUFFERING=6

        // Prefers active currentPackage
        assertEquals(
            playingCurrent,
            AudioPlaybackManager.selectTargetControllerInfo(
                listOf(playingOther, playingCurrent),
                currentPackage = "com.current",
                isAudioActive = true
            )
        )
        // Falls back to other active when current is paused
        assertEquals(
            playingOther,
            AudioPlaybackManager.selectTargetControllerInfo(
                listOf(pausedCurrent, playingOther),
                currentPackage = "com.current",
                isAudioActive = true
            )
        )
        // Falls back to first controller when none active in PlaybackState but isAudioActive=true
        assertEquals(
            pausedCurrent,
            AudioPlaybackManager.selectTargetControllerInfo(
                listOf(pausedCurrent),
                currentPackage = "com.current",
                isAudioActive = true
            )
        )
        // Returns null when nothing active and isAudioActive=false
        assertNull(
            AudioPlaybackManager.selectTargetControllerInfo(
                listOf(pausedCurrent),
                currentPackage = "com.current",
                isAudioActive = false
            )
        )

        // parseLevelParam with JSONObject.NULL and non-int
        val nullLevelBody = JSONObject().put("level", JSONObject.NULL)
        assertEquals(7, AudioPlaybackManager.parseLevelParam(nullLevelBody, mapOf("level" to "7")))
        assertEquals(0, AudioPlaybackManager.parseLevelParam(nullLevelBody, emptyMap()))
        val nonIntBody = JSONObject().put("level", "not-an-int")
        assertEquals(0, AudioPlaybackManager.parseLevelParam(nonIntBody, emptyMap()))
        assertEquals(0, AudioPlaybackManager.parseLevelParam(null, mapOf("level" to "bad")))

        // shouldClearMediaInfo
        assertTrue(AudioPlaybackManager.shouldClearMediaInfo(emptyList(), isAudioActive = false))
        assertFalse(AudioPlaybackManager.shouldClearMediaInfo(emptyList(), isAudioActive = true))
        assertTrue(AudioPlaybackManager.shouldClearMediaInfo(listOf(pausedCurrent), isAudioActive = false))
        assertFalse(AudioPlaybackManager.shouldClearMediaInfo(listOf(playingOther), isAudioActive = false))

        // Ring volume DND safety & clamping
        assertFalse(
            AudioPlaybackManager.canModifyStreamVolume(
                streamType = AudioManager.STREAM_RING,
                sdkInt = Build.VERSION_CODES.M,
                isNotificationPolicyAccessGranted = false
            )
        )
        assertTrue(
            AudioPlaybackManager.canModifyStreamVolume(
                streamType = AudioManager.STREAM_RING,
                sdkInt = Build.VERSION_CODES.M,
                isNotificationPolicyAccessGranted = true
            )
        )
        assertTrue(
            AudioPlaybackManager.canModifyStreamVolume(
                streamType = AudioManager.STREAM_MUSIC,
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
                isNotificationPolicyAccessGranted = false
            )
        )
        assertEquals(0, AudioPlaybackManager.clampVolumeLevel(-4, 15))
        assertEquals(15, AudioPlaybackManager.clampVolumeLevel(30, 15))
        assertEquals(0, AudioPlaybackManager.clampVolumeLevel(5, -2))
    }

    // -------------------------------------------------------------------------
    // 5. SilentCameraManager
    // -------------------------------------------------------------------------

    @Test
    fun testSilentCameraManager_resolutionAndCameraIdSelection() {
        val allAbove1080p = listOf(
            CameraDimension(4000, 3000),
            CameraDimension(3840, 2160)
        )
        assertEquals(CameraDimension(4000, 3000), SilentCameraManager.selectOptimalResolution(allAbove1080p))

        val portraitSizes = listOf(
            CameraDimension(720, 1280),
            CameraDimension(1080, 1920),
            CameraDimension(2160, 3840)
        )
        assertEquals(CameraDimension(1080, 1920), SilentCameraManager.selectOptimalResolution(portraitSizes))

        val cameras = listOf(
            "0" to CameraCharacteristics.LENS_FACING_BACK,
            "1" to CameraCharacteristics.LENS_FACING_FRONT
        )
        assertEquals("1", SilentCameraManager.selectCameraId(cameras, CameraCharacteristics.LENS_FACING_FRONT))
        assertEquals("0", SilentCameraManager.selectCameraId(cameras, CameraCharacteristics.LENS_FACING_BACK))
        assertEquals("0", SilentCameraManager.selectCameraId(cameras, CameraCharacteristics.LENS_FACING_EXTERNAL))
        assertNull(SilentCameraManager.selectCameraId(emptyList(), CameraCharacteristics.LENS_FACING_FRONT))
    }

    // -------------------------------------------------------------------------
    // 6. QrCodeGenerator
    // -------------------------------------------------------------------------

    @Test
    fun testQrCodeGenerator_ipFormattingInterfaceSelectionAndDefaultPort() {
        // 192.168.1.42 in little-endian int: (42 shl 24) or (1 shl 16) or (168 shl 8) or 192
        val ipInt = (42 shl 24) or (1 shl 16) or (168 shl 8) or 192
        assertEquals("192.168.1.42", QrCodeGenerator.formatWifiIpInt(ipInt))
        assertNull(QrCodeGenerator.formatWifiIpInt(0))
        val loopbackInt = (1 shl 24) or 127
        assertNull(QrCodeGenerator.formatWifiIpInt(loopbackInt))

        val selected = QrCodeGenerator.selectPreferredIpv4Address(
            listOf(
                "tun0" to listOf("10.8.0.2"),
                "p2p0" to listOf("192.168.49.1"),
                "dummy0" to listOf("192.168.99.1"),
                "rmnet0" to listOf("100.64.1.2"),
                "wlan0" to listOf("127.0.0.1", "192.168.1.88")
            )
        )
        assertEquals("192.168.1.88", selected)

        val publicFallback = QrCodeGenerator.selectPreferredIpv4Address(
            listOf("eth0" to listOf("203.0.113.10"))
        )
        assertEquals("203.0.113.10", publicFallback)
        assertNull(QrCodeGenerator.selectPreferredIpv4Address(listOf("lo" to listOf("127.0.0.1"))))

        val payloadJson = JSONObject(
            QrCodeGenerator.createPairingPayload(
                deviceId = "tab-1",
                deviceName = "Tab",
                ip = "192.168.1.88",
                token = "tok123"
            )
        )
        assertEquals(8085, payloadJson.getInt("port"))
    }

    // -------------------------------------------------------------------------
    // 7. WalkieTalkieAudioManager
    // -------------------------------------------------------------------------

    @Test
    fun testWalkieTalkieAudioManager_resampleEdgeCasesAndResolveAudioFile() {
        assertEquals(emptyList<Int>(), WalkieTalkieAudioManager.resampleWaveform(listOf(10, 20), 0))
        assertEquals(emptyList<Int>(), WalkieTalkieAudioManager.resampleWaveform(listOf(10, 20), -4))

        assertEquals(
            listOf(0, 50, 100),
            WalkieTalkieAudioManager.resampleWaveform(listOf(-15, 50, 150), targetBars = 3)
        )
        assertEquals(
            listOf(100, 100, 100),
            WalkieTalkieAudioManager.resampleWaveform(listOf(250), targetBars = 3)
        )

        val filesDir = tempFolder.newFolder("app_files")
        val audioDir = WalkieTalkieAudioManager.getAudioDir(filesDir)
        val traversal1 = WalkieTalkieAudioManager.resolveAudioFile(filesDir, "../../etc/passwd")
        val traversal2 = WalkieTalkieAudioManager.resolveAudioFile(filesDir, "../secret/clip")
        val emptyIdFile = WalkieTalkieAudioManager.resolveAudioFile(filesDir, "")

        assertTrue(traversal1.canonicalPath.startsWith(audioDir.canonicalPath + java.io.File.separator))
        assertTrue(traversal2.canonicalPath.startsWith(audioDir.canonicalPath + java.io.File.separator))
        assertTrue(emptyIdFile.canonicalPath.startsWith(audioDir.canonicalPath + java.io.File.separator))
        assertTrue(traversal1.name.endsWith(".m4a"))
    }

    // -------------------------------------------------------------------------
    // 8. AccessibilityAutoRecovery & AntiTamperDetector
    // -------------------------------------------------------------------------

    @Test
    fun testAccessibilityAutoRecoveryAndAntiTamper() {
        // Short-form entry already present should not duplicate
        val updated = AccessibilityAutoRecovery.buildUpdatedAccessibilityServices(
            currentServices = "com.other/.Svc:com.familylink.buddy.child/.service.WifiAccessibilityHelperService",
            packageName = "com.familylink.buddy.child",
            serviceClassName = "com.familylink.buddy.child.service.WifiAccessibilityHelperService"
        )
        assertEquals(
            "com.other/.Svc:com.familylink.buddy.child/.service.WifiAccessibilityHelperService",
            updated
        )

        assertEquals(
            AccessibilityAutoRecovery.AutoRecoveryAction.ALREADY_HEALTHY,
            AccessibilityAutoRecovery.evaluateAutoRecoveryAction(
                isConfiguredInSettings = true,
                isServiceConnected = true,
                hasWriteSecureSettings = false,
                bounceAlreadyScheduled = false,
                lastBounceElapsedMs = 0L
            )
        )
        assertEquals(
            AccessibilityAutoRecovery.AutoRecoveryAction.NO_PERMISSION,
            AccessibilityAutoRecovery.evaluateAutoRecoveryAction(
                isConfiguredInSettings = false,
                isServiceConnected = false,
                hasWriteSecureSettings = false,
                bounceAlreadyScheduled = false,
                lastBounceElapsedMs = 0L
            )
        )
        assertEquals(
            AccessibilityAutoRecovery.AutoRecoveryAction.ENABLE_IMMEDIATELY,
            AccessibilityAutoRecovery.evaluateAutoRecoveryAction(
                isConfiguredInSettings = false,
                isServiceConnected = false,
                hasWriteSecureSettings = true,
                bounceAlreadyScheduled = false,
                lastBounceElapsedMs = 0L
            )
        )
        assertEquals(
            AccessibilityAutoRecovery.AutoRecoveryAction.SCHEDULE_BOUNCE,
            AccessibilityAutoRecovery.evaluateAutoRecoveryAction(
                isConfiguredInSettings = true,
                isServiceConnected = false,
                hasWriteSecureSettings = true,
                bounceAlreadyScheduled = false,
                lastBounceElapsedMs = 30_000L
            )
        )
        assertEquals(
            AccessibilityAutoRecovery.AutoRecoveryAction.NONE,
            AccessibilityAutoRecovery.evaluateAutoRecoveryAction(
                isConfiguredInSettings = true,
                isServiceConnected = false,
                hasWriteSecureSettings = true,
                bounceAlreadyScheduled = true,
                lastBounceElapsedMs = 30_000L
            )
        )

        // AntiTamperDetector cases
        assertTrue(
            AntiTamperDetector.isAccessibilityOrSettingsTamperAttempt(
                packageName = "com.android.settings",
                className = "com.android.settings.SubSettings",
                windowTexts = listOf("Barrierefreiheit")
            )
        )
        assertTrue(
            AntiTamperDetector.isAccessibilityOrSettingsTamperAttempt(
                packageName = "com.android.settings",
                className = "com.android.settings.SubSettings",
                windowTexts = listOf("Eingabehilfe")
            )
        )
        assertFalse(
            AntiTamperDetector.isAccessibilityOrSettingsTamperAttempt(
                packageName = "com.android.settings",
                className = "com.android.settings.SubSettings",
                windowTexts = listOf("Display & Brightness")
            )
        )
        assertTrue(
            AntiTamperDetector.isAccessibilityOrSettingsTamperAttempt(
                packageName = "com.android.settings",
                className = "com.android.settings.accessibility.ToggleServicePreferenceFragment"
            )
        )
        assertTrue(
            AntiTamperDetector.isAccessibilityOrSettingsTamperAttempt(
                packageName = "com.android.settings",
                className = "com.android.settings.accessibility.InstalledServicesActivity"
            )
        )
        assertTrue(
            AntiTamperDetector.isAccessibilityOrSettingsTamperAttempt(
                packageName = "com.miui.securitycenter",
                className = null,
                windowTexts = listOf("WifiAccessibilityHelperService", "Force stop")
            )
        )
        assertTrue(
            AntiTamperDetector.shouldEnforceTamperProtection(
                packageName = "com.android.settings",
                className = "com.android.settings.SubSettings",
                windowTexts = listOf("Accessibility"),
                isPinConfigured = true,
                isParentUnlocked = false
            )
        )
        assertFalse(
            AntiTamperDetector.shouldEnforceTamperProtection(
                packageName = "com.android.settings",
                className = "com.android.settings.SubSettings",
                windowTexts = listOf("Accessibility"),
                isPinConfigured = false,
                isParentUnlocked = false
            )
        )
        assertFalse(
            AntiTamperDetector.shouldEnforceTamperProtection(
                packageName = "com.android.settings",
                className = "com.android.settings.SubSettings",
                windowTexts = listOf("Accessibility"),
                isPinConfigured = true,
                isParentUnlocked = true
            )
        )
    }

    // -------------------------------------------------------------------------
    // 9. UpdateManager, PackageInstallerHelper, BootReceiver, InstallStatusReceiver
    // -------------------------------------------------------------------------

    @Test
    fun testUpdateManager_parseReleaseInfoRedirectsAndSemverEdgeCases() {
        val releaseJson = JSONObject().apply {
            put("tag_name", "v1.3.0")
            put("name", "v1.3.0")
            put("body", "Notes")
            put(
                "assets",
                JSONArray().apply {
                    put(
                        JSONObject()
                            .put("name", "parent-app-release.apk")
                            .put("browser_download_url", "https://example.com/parent.apk")
                    )
                    put(
                        JSONObject()
                            .put("name", "child-app-release.apk")
                            .put("browser_download_url", "https://example.com/child.apk")
                    )
                }
            )
        }.toString()

        val parsed = UpdateManager.parseReleaseInfo(releaseJson, currentVersion = "1.2.0")
        assertNotNull(parsed)
        assertEquals("v1.3.0", parsed?.tagName)
        assertEquals("https://example.com/child.apk", parsed?.downloadUrl)
        assertTrue(parsed?.isNewer == true)

        val fallbackJson = JSONObject().put("tag_name", "1.2.0").toString()
        val parsedFallback = UpdateManager.parseReleaseInfo(fallbackJson, currentVersion = "1.2.0")
        assertNotNull(parsedFallback)
        assertEquals(UpdateManager.FALLBACK_DOWNLOAD_URL, parsedFallback?.downloadUrl)
        assertFalse(parsedFallback?.isNewer == true)

        assertNull(UpdateManager.parseReleaseInfo("{not valid json", currentVersion = "1.2.0"))

        assertTrue(UpdateManager.isRedirectStatusCode(301))
        assertTrue(UpdateManager.isRedirectStatusCode(302))
        assertTrue(UpdateManager.isRedirectStatusCode(307))
        assertTrue(UpdateManager.isRedirectStatusCode(308))
        assertFalse(UpdateManager.isRedirectStatusCode(200))
        assertFalse(UpdateManager.isRedirectStatusCode(404))

        // Unequal lengths & pre-release
        assertTrue(UpdateManager.isVersionNewer("1.2", "1.1.9"))
        assertTrue(UpdateManager.isVersionNewer("1.2.0.1", "1.2"))
        assertFalse(UpdateManager.isVersionNewer("1.2", "1.2.0"))
        assertTrue(UpdateManager.isVersionNewer("1.2.0-beta.1", "1.1.9"))
        assertFalse(UpdateManager.isVersionNewer("1.2.0-rc1", "1.2.0"))
    }

    @Test
    fun testPackageInstallerHelper_prefsOverloadsAndBusLifoFallthrough() {
        val prefs = InMemorySharedPreferences()
        PackageInstallerHelper.recordActiveSession(prefs, -1)
        assertFalse(PackageInstallerHelper.isActiveSession(prefs, -1))

        PackageInstallerHelper.recordActiveSession(prefs, 101)
        PackageInstallerHelper.recordActiveSession(prefs, 202)
        assertTrue(PackageInstallerHelper.isActiveSession(prefs, 101))
        assertTrue(PackageInstallerHelper.isActiveSession(prefs, 202))

        PackageInstallerHelper.clearActiveSession(prefs, 101)
        assertFalse(PackageInstallerHelper.isActiveSession(prefs, 101))
        assertTrue(PackageInstallerHelper.isActiveSession(prefs, 202))

        PackageInstallerHelper.clearAllActiveSessions(prefs)
        assertFalse(PackageInstallerHelper.isActiveSession(prefs, 202))

        // LIFO order & fall-through on PackageInstallerStatusBus.dispatchPendingUserAction
        val calls = mutableListOf<String>()
        val unregFirst = PackageInstallerStatusBus.registerPendingActionHandler {
            calls.add("first")
            true
        }
        val unregSecond = PackageInstallerStatusBus.registerPendingActionHandler {
            calls.add("second-declines")
            false
        }
        val unregThird = PackageInstallerStatusBus.registerPendingActionHandler {
            calls.add("third-declines")
            false
        }
        val intent = allocateStubInstance(android.content.Intent::class.java)
        val handled = PackageInstallerStatusBus.dispatchPendingUserAction(intent)
        assertTrue(handled)
        assertEquals(listOf("third-declines", "second-declines", "first"), calls)

        unregThird()
        unregSecond()
        unregFirst()

        val callsStopAtFirstTrue = mutableListOf<String>()
        PackageInstallerStatusBus.registerPendingActionHandler {
            callsStopAtFirstTrue.add("older")
            true
        }
        PackageInstallerStatusBus.registerPendingActionHandler {
            callsStopAtFirstTrue.add("newer-accepts")
            true
        }
        assertTrue(PackageInstallerStatusBus.dispatchPendingUserAction(intent))
        assertEquals(listOf("newer-accepts"), callsStopAtFirstTrue)
    }

    @Test
    fun testBootReceiverAndInstallStatusReceiverPureLogic() {
        assertTrue(BootReceiver.isSupportedAction(android.content.Intent.ACTION_BOOT_COMPLETED))
        assertTrue(BootReceiver.isSupportedAction(BootReceiver.ACTION_QUICKBOOT_POWERON))
        assertTrue(BootReceiver.isSupportedAction(android.content.Intent.ACTION_MY_PACKAGE_REPLACED))
        assertFalse(BootReceiver.isSupportedAction("android.intent.action.AIRPLANE_MODE"))
        assertFalse(BootReceiver.isSupportedAction(null))

        assertTrue(BootReceiver.shouldResetInstallSessions(android.content.Intent.ACTION_MY_PACKAGE_REPLACED))
        assertFalse(BootReceiver.shouldResetInstallSessions(android.content.Intent.ACTION_BOOT_COMPLETED))
        assertFalse(BootReceiver.shouldResetInstallSessions(null))

        // InstallStatusReceiver.processInstallStatus
        val activeSessions = mutableSetOf(42, 43)
        var notifCancelled = 0
        val outcomes = mutableListOf<InstallCallbackOutcome>()

        // Wrong action ignored
        val wrongAction = InstallStatusReceiver.processInstallStatus(
            action = "WRONG_ACTION",
            sessionId = 42,
            status = PackageInstaller.STATUS_SUCCESS,
            statusMessage = null,
            confirmPayload = null as String?,
            isActiveSession = { it in activeSessions },
            clearActiveSession = { activeSessions.remove(it) },
            cancelNotification = { notifCancelled++ },
            dispatchForegroundAction = { false },
            postNotificationFallback = {},
            dispatchOutcome = { outcomes.add(it) }
        )
        assertEquals(InstallStatusProcessResult.IGNORED_WRONG_ACTION, wrongAction)
        assertTrue(42 in activeSessions)

        // Untracked sessionId ignored
        val untracked = InstallStatusReceiver.processInstallStatus(
            action = PackageInstallerHelper.ACTION_INSTALL_STATUS,
            sessionId = 999,
            status = PackageInstaller.STATUS_SUCCESS,
            statusMessage = null,
            confirmPayload = null as String?,
            isActiveSession = { it in activeSessions },
            clearActiveSession = { activeSessions.remove(it) },
            cancelNotification = { notifCancelled++ },
            dispatchForegroundAction = { false },
            postNotificationFallback = {},
            dispatchOutcome = { outcomes.add(it) }
        )
        assertEquals(InstallStatusProcessResult.IGNORED_UNTRACKED_SESSION, untracked)

        // PENDING_USER_ACTION with NO_CONFIRM_INTENT clears session and dispatches FAILURE
        val missingConfirm = InstallStatusReceiver.processInstallStatus(
            action = PackageInstallerHelper.ACTION_INSTALL_STATUS,
            sessionId = 42,
            status = PackageInstaller.STATUS_PENDING_USER_ACTION,
            statusMessage = "Need confirm",
            confirmPayload = null as String?,
            isActiveSession = { it in activeSessions },
            clearActiveSession = { activeSessions.remove(it) },
            cancelNotification = { notifCancelled++ },
            dispatchForegroundAction = { false },
            postNotificationFallback = {},
            dispatchOutcome = { outcomes.add(it) }
        )
        assertEquals(InstallStatusProcessResult.PENDING_USER_ACTION_MISSING_INTENT, missingConfirm)
        assertFalse(42 in activeSessions)
        assertEquals(InstallOutcomeType.FAILURE, outcomes.last().type)

        // Terminal SUCCESS clears session, cancels notification, and dispatches outcome
        val terminal = InstallStatusReceiver.processInstallStatus(
            action = PackageInstallerHelper.ACTION_INSTALL_STATUS,
            sessionId = 43,
            status = PackageInstaller.STATUS_SUCCESS,
            statusMessage = "Installed",
            confirmPayload = null as String?,
            isActiveSession = { it in activeSessions },
            clearActiveSession = { activeSessions.remove(it) },
            cancelNotification = { notifCancelled++ },
            dispatchForegroundAction = { false },
            postNotificationFallback = {},
            dispatchOutcome = { outcomes.add(it) }
        )
        assertEquals(InstallStatusProcessResult.TERMINAL_OUTCOME_DISPATCHED, terminal)
        assertFalse(43 in activeSessions)
        assertEquals(1, notifCancelled)
        assertEquals(InstallOutcomeType.SUCCESS, outcomes.last().type)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> allocateStubInstance(clazz: Class<T>): T {
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val field = unsafeClass.getDeclaredField("theUnsafe")
        field.isAccessible = true
        val unsafe = field.get(null)
        val allocMethod = unsafeClass.getMethod("allocateInstance", Class::class.java)
        return allocMethod.invoke(unsafe, clazz) as T
    }

    internal class InMemorySharedPreferences : SharedPreferences {
        private val store = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = store.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? =
            (store[key] as? String) ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (store[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = (store[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (store[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (store[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (store[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = store.containsKey(key)

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private val removals = mutableSetOf<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
                if (key != null) pending[key] = values?.toSet()
            }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) removals.add(key) }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) store.clear()
                removals.forEach { store.remove(it) }
                pending.forEach { (k, v) ->
                    if (v == null) store.remove(k) else store[k] = v
                }
            }
        }

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }
}
