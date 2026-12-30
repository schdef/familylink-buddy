package com.familylink.buddy.child

import android.Manifest
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import androidx.compose.ui.graphics.Color
import com.familylink.buddy.child.data.AppInterceptionResult
import com.familylink.buddy.child.data.AppLimitsManager
import com.familylink.buddy.child.data.AppRules
import com.familylink.buddy.child.data.AppUsage
import com.familylink.buddy.child.data.BedtimeSchedule
import com.familylink.buddy.child.data.CategoryConfig
import com.familylink.buddy.child.data.FamilyChatMessage
import com.familylink.buddy.child.data.FamilyTimeData
import com.familylink.buddy.child.data.ForegroundAppTracker
import com.familylink.buddy.child.data.InstalledAppsManager
import com.familylink.buddy.child.data.TimeBankTransaction
import com.familylink.buddy.child.data.UsageEventSnapshot
import com.familylink.buddy.child.service.BedtimeScheduleReceiver
import com.familylink.buddy.child.service.ChatNotificationListenerService
import com.familylink.buddy.child.service.CommsActivity
import com.familylink.buddy.child.service.NsdHelper
import com.familylink.buddy.child.service.WebRtcManager
import com.familylink.buddy.child.service.WidgetUpdateService
import com.familylink.buddy.child.service.WifiAccessibilityHelperService
import com.familylink.buddy.child.ui.InAppUpdateUiState
import com.familylink.buddy.child.ui.PARENT_PIN_KEY_ROWS
import com.familylink.buddy.child.ui.ParentPinDialogMode
import com.familylink.buddy.child.ui.ParentPinInputState
import com.familylink.buddy.child.ui.PinInputError
import com.familylink.buddy.child.ui.PinInputOutcome
import com.familylink.buddy.child.ui.PoolRemainingSeverity
import com.familylink.buddy.child.ui.SetupGuideHelper
import com.familylink.buddy.child.ui.SharedPoolSlice
import com.familylink.buddy.child.ui.classifyPoolRemainingSeverity
import com.familylink.buddy.child.ui.clampCoinActivationAmount
import com.familylink.buddy.child.ui.computeAppSliceProgressMetrics
import com.familylink.buddy.child.ui.computeCoinActivationPresets
import com.familylink.buddy.child.ui.computeDonutArcSegments
import com.familylink.buddy.child.ui.formatShortToken
import com.familylink.buddy.child.ui.formatTimeBankTransactionBadge
import com.familylink.buddy.child.ui.formatVolumeLabel
import com.familylink.buddy.child.ui.isAlarmReady
import com.familylink.buddy.child.ui.reduceParentPinKeyPress
import com.familylink.buddy.child.widget.FamilyBuddyWidget
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class WidgetAndUiLogicTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @After
    fun tearDown() {
        WifiAccessibilityHelperService.lockAntiTamper()
    }

    // -------------------------------------------------------------------------
    // 1. ChatNotificationListenerService
    // -------------------------------------------------------------------------

    @Test
    fun testChatNotificationListenerService_parseFieldsAndMediaRemoval() {
        assertNull(
            ChatNotificationListenerService.parseNotificationFields(
                packageName = "com.unsupported.app",
                conversationTitle = "Group",
                rawTitle = "Alice",
                bigText = "Hi",
                normalText = null,
                postTime = 1000L
            )
        )
        assertNull(
            ChatNotificationListenerService.parseNotificationFields(
                packageName = ChatNotificationListenerService.PKG_WHATSAPP,
                conversationTitle = "Group",
                rawTitle = "Alice",
                bigText = "  ",
                normalText = null,
                postTime = 1000L
            )
        )

        val record = ChatNotificationListenerService.parseNotificationFields(
            packageName = ChatNotificationListenerService.PKG_TELEGRAM,
            conversationTitle = "Family Group",
            rawTitle = "Mom",
            bigText = "Full dinner message",
            normalText = "Short",
            postTime = 0L,
            fallbackTimestamp = 55555L
        )
        assertNotNull(record)
        assertEquals("Telegram", record?.appName)
        assertEquals("Family Group", record?.senderOrChat)
        assertEquals("Full dinner message", record?.text)
        assertEquals(55555L, record?.timestamp)
        assertFalse(record?.isOutgoing ?: true)

        assertEquals(
            ChatNotificationListenerService.MediaRemovalAction.IGNORE,
            ChatNotificationListenerService.decideMediaRemovalAction("com.other", "com.spotify.music", false)
        )
        assertEquals(
            ChatNotificationListenerService.MediaRemovalAction.CLEAR_MEDIA_INFO,
            ChatNotificationListenerService.decideMediaRemovalAction("com.spotify.music", "com.spotify.music", false)
        )
        assertEquals(
            ChatNotificationListenerService.MediaRemovalAction.REFRESH_MEDIA_INFO,
            ChatNotificationListenerService.decideMediaRemovalAction("com.spotify.music", "com.spotify.music", true)
        )
    }

    // -------------------------------------------------------------------------
    // 2. WifiAccessibilityHelperService
    // -------------------------------------------------------------------------

    @Test
    fun testWifiAccessibilityHelperService_antiTamperAndPurePredicates() {
        WifiAccessibilityHelperService.lockAntiTamper()
        assertFalse(WifiAccessibilityHelperService.isParentUnlocked())
        WifiAccessibilityHelperService.unlockAntiTamper(durationMillis = 60_000L)
        assertTrue(WifiAccessibilityHelperService.isParentUnlocked())
        WifiAccessibilityHelperService.lockAntiTamper()
        assertFalse(WifiAccessibilityHelperService.isParentUnlocked())

        // isSendActionFields
        assertFalse(
            WifiAccessibilityHelperService.isSendActionFields(
                eventType = AccessibilityEvent.TYPE_VIEW_FOCUSED,
                contentDescription = "Send",
                eventTexts = listOf("Send"),
                viewIdResourceName = "com.whatsapp:id/send"
            )
        )
        assertTrue(
            WifiAccessibilityHelperService.isSendActionFields(
                eventType = AccessibilityEvent.TYPE_VIEW_CLICKED,
                contentDescription = "Senden",
                eventTexts = emptyList(),
                viewIdResourceName = null
            )
        )
        assertTrue(
            WifiAccessibilityHelperService.isSendActionFields(
                eventType = AccessibilityEvent.TYPE_VIEW_CLICKED,
                contentDescription = null,
                eventTexts = emptyList(),
                viewIdResourceName = "org.telegram.messenger:id/chat_send_button"
            )
        )
        assertFalse(
            WifiAccessibilityHelperService.isSendActionFields(
                eventType = AccessibilityEvent.TYPE_VIEW_CLICKED,
                contentDescription = "Attach",
                eventTexts = listOf("Emoji"),
                viewIdResourceName = "com.whatsapp:id/attach"
            )
        )

        // isLauncherPackageName
        assertFalse(WifiAccessibilityHelperService.isLauncherPackageName(""))
        assertFalse(WifiAccessibilityHelperService.isLauncherPackageName(InstalledAppsManager.GOOGLE_SEARCH_PACKAGE))
        assertTrue(WifiAccessibilityHelperService.isLauncherPackageName("com.google.android.apps.nexuslauncher"))
        assertTrue(WifiAccessibilityHelperService.isLauncherPackageName("com.sec.android.app.launcher"))
        assertTrue(
            WifiAccessibilityHelperService.isLauncherPackageName(
                packageName = "com.custom.home",
                resolvedHomePackageName = "com.custom.home"
            )
        )
        assertFalse(
            WifiAccessibilityHelperService.isLauncherPackageName(
                packageName = "com.mojang.minecraftpe",
                resolvedHomePackageName = "com.custom.home"
            )
        )

        // onLimitsTimerTick minute-boundary predicate
        assertTrue(
            WifiAccessibilityHelperService.shouldSyncOnLimitsTick(
                hitLimit = false,
                activeCategoryId = "games",
                isInteractive = true,
                categoryUsageSeconds = 120L,
                tickerCounter = 7L
            )
        )
        assertFalse(
            WifiAccessibilityHelperService.shouldSyncOnLimitsTick(
                hitLimit = false,
                activeCategoryId = "games",
                isInteractive = false,
                categoryUsageSeconds = 120L,
                tickerCounter = 7L
            )
        )
        assertTrue(
            WifiAccessibilityHelperService.shouldSyncOnLimitsTick(
                hitLimit = false,
                activeCategoryId = "games",
                isInteractive = false,
                categoryUsageSeconds = 65L,
                tickerCounter = 30L
            )
        )
        assertTrue(
            WifiAccessibilityHelperService.shouldSyncOnLimitsTick(
                hitLimit = true,
                activeCategoryId = null,
                isInteractive = false,
                categoryUsageSeconds = 1L,
                tickerCounter = 1L
            )
        )

        // Toast 1500ms deduplication
        assertTrue(
            WifiAccessibilityHelperService.shouldSuppressDuplicateToast(
                nowMs = 2499L,
                lastToastTimeMs = 1000L,
                lastToastMessage = "Blocked",
                newMessage = "Blocked"
            )
        )
        assertFalse(
            WifiAccessibilityHelperService.shouldSuppressDuplicateToast(
                nowMs = 2500L,
                lastToastTimeMs = 1000L,
                lastToastMessage = "Blocked",
                newMessage = "Blocked"
            )
        )
        assertFalse(
            WifiAccessibilityHelperService.shouldSuppressDuplicateToast(
                nowMs = 1200L,
                lastToastTimeMs = 1000L,
                lastToastMessage = "Blocked A",
                newMessage = "Blocked B"
            )
        )

        // 15s pending Wi-Fi toggle expiry
        assertFalse(WifiAccessibilityHelperService.isPendingWifiToggleExpired(16_000L, 1_000L))
        assertTrue(WifiAccessibilityHelperService.isPendingWifiToggleExpired(16_001L, 1_000L))

        // AC-1: Sub-900ms duplicate/zombie tick rejection vs >=900ms acceptance
        assertTrue(WifiAccessibilityHelperService.shouldProcessLimitsTick(1_000L, -1L))
        assertFalse(WifiAccessibilityHelperService.shouldProcessLimitsTick(1_899L, 1_000L))
        assertTrue(WifiAccessibilityHelperService.shouldProcessLimitsTick(1_900L, 1_000L))
        assertTrue(WifiAccessibilityHelperService.shouldProcessLimitsTick(2_000L, 1_000L))

        // AC-2: Keyguard lock screen and null/blank foreground pause active category cleanly
        assertFalse(WifiAccessibilityHelperService.evaluateTickInteractivity(isPowerInteractive = false, isKeyguardLocked = false))
        assertFalse(WifiAccessibilityHelperService.evaluateTickInteractivity(isPowerInteractive = true, isKeyguardLocked = true))
        assertTrue(WifiAccessibilityHelperService.evaluateTickInteractivity(isPowerInteractive = true, isKeyguardLocked = false))

        val lockedDecision = WifiAccessibilityHelperService.evaluateLimitsTickState(
            isPowerInteractive = true,
            isKeyguardLocked = true,
            resolvedForegroundPackage = "com.zeptolab.ctr.ads"
        )
        assertFalse(lockedDecision.shouldTickActive)
        assertTrue(lockedDecision.shouldClearActiveCategory)
        assertNull(lockedDecision.foregroundPackage)

        val unresolvedDecision = WifiAccessibilityHelperService.evaluateLimitsTickState(
            isPowerInteractive = true,
            isKeyguardLocked = false,
            resolvedForegroundPackage = "   "
        )
        assertFalse(unresolvedDecision.shouldTickActive)
        assertTrue(unresolvedDecision.shouldClearActiveCategory)
        assertNull(unresolvedDecision.foregroundPackage)

        val activeDecision = WifiAccessibilityHelperService.evaluateLimitsTickState(
            isPowerInteractive = true,
            isKeyguardLocked = false,
            resolvedForegroundPackage = " com.zeptolab.ctr.ads "
        )
        assertTrue(activeDecision.shouldTickActive)
        assertFalse(activeDecision.shouldClearActiveCategory)
        assertEquals("com.zeptolab.ctr.ads", activeDecision.foregroundPackage)

        // Verify manager clears activeCategoryId and stops ticking when decision clears active category
        val limitsManager = AppLimitsManager { "2026-12-13" }
        limitsManager.updateRules(
            AppRules(
                categories = listOf(
                    CategoryConfig("games", "Games", dailyMinutes = 30, packages = setOf("com.zeptolab.ctr.ads"))
                )
            )
        )
        limitsManager.onPackageChanged("com.zeptolab.ctr.ads", "Cut the Rope")
        assertEquals("games", limitsManager.activeCategoryId)
        assertEquals(AppInterceptionResult.None, limitsManager.onTick(isScreenInteractive = true))
        assertEquals(1L, limitsManager.getCategoryUsageSeconds("games"))

        if (lockedDecision.shouldClearActiveCategory) {
            limitsManager.onSystemOrLauncherActive(null)
        }
        assertNull(limitsManager.activeCategoryId)
        assertEquals(AppInterceptionResult.None, limitsManager.onTick(lockedDecision.shouldTickActive))
        assertEquals(1L, limitsManager.getCategoryUsageSeconds("games"))

        // AC-3: UsageStats fallback gating & strict 15s recency filter
        assertTrue(WifiAccessibilityHelperService.shouldAllowUsageStatsFallback(emptyList()))
        assertTrue(
            WifiAccessibilityHelperService.shouldAllowUsageStatsFallback(
                listOf(UsageEventSnapshot("com.android.systemui", ForegroundAppTracker.EVENT_ACTIVITY_RESUMED, 5_000L))
            )
        )
        assertFalse(
            WifiAccessibilityHelperService.shouldAllowUsageStatsFallback(
                listOf(UsageEventSnapshot("com.zeptolab.ctr.ads", ForegroundAppTracker.EVENT_ACTIVITY_PAUSED, 5_000L))
            )
        )

        val windowStart = 100_000L - 15_000L
        val launcherSet = setOf("com.android.launcher3")
        assertEquals(
            "com.zeptolab.ctr.ads",
            WifiAccessibilityHelperService.selectRecentUsageStatsPackage(
                candidates = listOf(
                    WifiAccessibilityHelperService.UsageStatsCandidate("com.stale.game", windowStart - 1L),
                    WifiAccessibilityHelperService.UsageStatsCandidate("com.android.systemui", 99_500L),
                    WifiAccessibilityHelperService.UsageStatsCandidate("com.familylink.buddy.child", 99_400L),
                    WifiAccessibilityHelperService.UsageStatsCandidate("com.android.launcher3", 99_300L),
                    WifiAccessibilityHelperService.UsageStatsCandidate("com.zeptolab.ctr.ads", 90_000L),
                    WifiAccessibilityHelperService.UsageStatsCandidate("com.older.valid", 86_000L)
                ),
                windowStartMs = windowStart,
                ownPackageName = "com.familylink.buddy.child",
                isLauncher = { launcherSet.contains(it) }
            )
        )
        assertNull(
            WifiAccessibilityHelperService.selectRecentUsageStatsPackage(
                candidates = listOf(
                    WifiAccessibilityHelperService.UsageStatsCandidate("com.zeptolab.ctr.ads", windowStart - 500L),
                    WifiAccessibilityHelperService.UsageStatsCandidate("com.android.launcher3", 99_000L)
                ),
                windowStartMs = windowStart,
                ownPackageName = "com.familylink.buddy.child",
                isLauncher = { launcherSet.contains(it) }
            )
        )
    }

    // -------------------------------------------------------------------------
    // 3. BedtimeScheduleReceiver
    // -------------------------------------------------------------------------

    @Test
    fun testBedtimeScheduleReceiver_computeScheduledTriggerTimes() {
        val disabled = BedtimeSchedule(isEnabled = false, activeDays = listOf(1, 2, 3))
        assertNull(BedtimeScheduleReceiver.computeScheduledTriggerTimes(disabled, now = 1000L))

        val noDays = BedtimeSchedule(isEnabled = true, activeDays = emptyList())
        assertNull(BedtimeScheduleReceiver.computeScheduledTriggerTimes(noDays, now = 1000L))

        val cal = Calendar.getInstance().apply {
            set(Calendar.YEAR, 2026)
            set(Calendar.MONTH, Calendar.OCTOBER)
            set(Calendar.DAY_OF_MONTH, 19) // Monday
            set(Calendar.HOUR_OF_DAY, 18)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val now = cal.timeInMillis
        val schedule = BedtimeSchedule(
            isEnabled = true,
            bedtimeHour = 20,
            bedtimeMinute = 30,
            wakeupHour = 7,
            wakeupMinute = 0,
            activeDays = listOf(1, 2, 3, 4, 5, 6, 7)
        )
        val result = BedtimeScheduleReceiver.computeScheduledTriggerTimes(schedule, now = now)
        assertNotNull(result)
        assertTrue(result!!.shouldScheduleBedtime)
        assertTrue(result.shouldScheduleWakeup)
        assertTrue(result.nextBedtimeMillis > now)
        assertTrue(result.nextWakeupMillis > result.nextBedtimeMillis)
    }

    // -------------------------------------------------------------------------
    // 4. NsdHelper & WebRtcManager
    // -------------------------------------------------------------------------

    @Test
    fun testNsdHelperAndWebRtcManagerPureHelpers() {
        val addresses = listOf(
            InetAddress.getByName("127.0.0.1"),
            InetAddress.getByName("::1"),
            InetAddress.getByName("192.168.1.50"),
            InetAddress.getByName("10.0.0.12"),
            null
        )
        assertEquals(
            setOf("192.168.1.50", "10.0.0.12"),
            NsdHelper.filterNonLoopbackIpv4(addresses)
        )

        val parsedIce = WebRtcManager.parseIceCandidateMessage(
            mapOf(
                "type" to "ICE_CANDIDATE",
                "sdpMid" to "audio",
                "sdpMLineIndex" to 1L,
                "candidate" to "candidate:1 1 UDP 2130706431 192.168.1.2 5000 typ host"
            )
        )
        assertEquals("audio", parsedIce.sdpMid)
        assertEquals(1, parsedIce.sdpMLineIndex)
        assertTrue(parsedIce.candidate.startsWith("candidate:1"))

        val sdpPayload = WebRtcManager.buildSdpResponsePayload("ANSWER", "v=0...", "sess-1", timestamp = 999L)
        assertEquals("ANSWER", sdpPayload["type"])
        assertEquals("v=0...", sdpPayload["sdp"])
        assertEquals("sess-1", sdpPayload["sessionId"])
        assertEquals(999L, sdpPayload["timestamp"])

        val icePayload = WebRtcManager.buildIceCandidatePayload("0", 0, "cand", "sess-1", timestamp = 1000L)
        assertEquals("ICE_CANDIDATE", icePayload["type"])
        assertEquals("0", icePayload["sdpMid"])
        assertEquals(0, icePayload["sdpMLineIndex"])
        assertEquals("cand", icePayload["candidate"])
        assertEquals("sess-1", icePayload["sessionId"])

        // Signaling dispatch
        var offeredSdp: String? = null
        var answeredSdp: String? = null
        var iceReceived: WebRtcManager.ParsedIceCandidate? = null
        var closedCount = 0

        assertEquals(
            WebRtcManager.SignalingAction.OFFER,
            WebRtcManager.routeSignalingMessage(
                data = mapOf("type" to "OFFER", "sdp" to "offer-sdp"),
                isSimulating = false,
                onOffer = { offeredSdp = it }
            )
        )
        assertEquals("offer-sdp", offeredSdp)

        assertEquals(
            WebRtcManager.SignalingAction.ANSWER,
            WebRtcManager.routeSignalingMessage(
                data = mapOf("type" to "ANSWER", "sdp" to "answer-sdp"),
                isSimulating = false,
                onAnswer = { answeredSdp = it }
            )
        )
        assertEquals("answer-sdp", answeredSdp)

        assertEquals(
            WebRtcManager.SignalingAction.ICE_CANDIDATE,
            WebRtcManager.routeSignalingMessage(
                data = mapOf("type" to "ICE_CANDIDATE", "sdpMid" to "0", "sdpMLineIndex" to 0, "candidate" to "c"),
                isSimulating = false,
                onIceCandidate = { iceReceived = it }
            )
        )
        assertEquals("c", iceReceived?.candidate)

        assertEquals(
            WebRtcManager.SignalingAction.CLOSE,
            WebRtcManager.routeSignalingMessage(
                data = mapOf("type" to "CLOSE"),
                isSimulating = false,
                onClose = { closedCount++ }
            )
        )
        assertEquals(1, closedCount)

        // Invalid fields
        assertEquals(
            WebRtcManager.SignalingAction.IGNORED,
            WebRtcManager.routeSignalingMessage(mapOf("type" to "OFFER"), isSimulating = false)
        )
        assertEquals(
            WebRtcManager.SignalingAction.IGNORED,
            WebRtcManager.routeSignalingMessage(mapOf("sdp" to "missing-type"), isSimulating = false)
        )
        assertEquals(
            WebRtcManager.SignalingAction.IGNORED,
            WebRtcManager.routeSignalingMessage(mapOf("type" to "UNKNOWN"), isSimulating = false)
        )

        // startListeningToSignaling empty-arg guard
        assertFalse(WebRtcManager.canStartListeningToSignaling("", "sess-1"))
        assertFalse(WebRtcManager.canStartListeningToSignaling("tok-1", ""))
        assertTrue(WebRtcManager.canStartListeningToSignaling("tok-1", "sess-1"))
    }

    // -------------------------------------------------------------------------
    // 5. WidgetUpdateService
    // -------------------------------------------------------------------------

    @Test
    fun testWidgetUpdateService_overlayStateDimensionsPresetsJsonAndForeground() {
        val noLimits = WidgetUpdateService.evaluateOverlayLockState(
            data = FamilyTimeData(totalRemainingMinutes = 0, totalLimitMinutes = 0, appUsages = emptyList()),
            foregroundPkg = "com.game",
            hasConfiguredCategoryLimits = false,
            isOverlayShown = false,
            previousLockedAppPackage = null,
            currentOverlaySecondsRemaining = 180
        )
        assertFalse(noLimits.shouldShow)

        val lockedPool = WidgetUpdateService.evaluateOverlayLockState(
            data = FamilyTimeData(totalRemainingMinutes = 0, totalLimitMinutes = 60),
            foregroundPkg = "com.game",
            hasConfiguredCategoryLimits = true,
            isOverlayShown = false,
            previousLockedAppPackage = null,
            currentOverlaySecondsRemaining = 120
        )
        assertTrue(lockedPool.shouldShow)
        assertEquals(0, lockedPool.overlaySecondsRemaining)

        val appGoingToLock = AppUsage("com.game", "Game", usedMinutes = 18, limitMinutes = 20)
        val appWarning = WidgetUpdateService.evaluateOverlayLockState(
            data = FamilyTimeData(totalRemainingMinutes = 30, totalLimitMinutes = 60, appUsages = listOf(appGoingToLock)),
            foregroundPkg = "com.game",
            hasConfiguredCategoryLimits = true,
            isOverlayShown = false,
            previousLockedAppPackage = null,
            currentOverlaySecondsRemaining = 180
        )
        assertTrue(appWarning.shouldShow)
        assertEquals(appGoingToLock, appWarning.foregroundLockedApp)
        assertEquals(120, appWarning.overlaySecondsRemaining)

        assertEquals(Pair(320, 160), WidgetUpdateService.getPresetDimensions(0, 2.0f))
        assertEquals(Pair(480, 240), WidgetUpdateService.getPresetDimensions(1, 2.0f))
        assertEquals(Pair(640, 320), WidgetUpdateService.getPresetDimensions(2, 2.0f))
        assertEquals(1, WidgetUpdateService.nextSizePreset(0))
        assertEquals(2, WidgetUpdateService.nextSizePreset(1))
        assertEquals(0, WidgetUpdateService.nextSizePreset(2))

        val parsedUsages = WidgetUpdateService.parseDirectAppUsagesJson(
            """[{"packageName":"com.a","appName":"App A","usedMinutes":10,"limitMinutes":30}]"""
        )
        assertEquals(1, parsedUsages.size)
        assertEquals("com.a", parsedUsages[0].packageName)
        assertEquals(30, parsedUsages[0].limitMinutes)
        assertTrue(WidgetUpdateService.parseDirectAppUsagesJson("invalid-json").isEmpty())

        val fg = WidgetUpdateService.selectForegroundPackage(
            usageCandidates = listOf(
                "com.android.systemui" to 5000L,
                "com.child.own" to 4500L,
                "com.custom.home" to 4200L,
                "com.older.app" to 1000L,
                "com.active.game" to 3000L
            ),
            ownPackageName = "com.child.own",
            homePackageName = "com.custom.home"
        )
        assertEquals("com.active.game", fg)
    }

    @Test
    fun testWidgetUpdateService_overlayDismissKeyAndSuppressionLifecycle() {
        // 1. Returns null when overlay should not be shown
        val hiddenData = FamilyTimeData(totalRemainingMinutes = 20, totalLimitMinutes = 60)
        val hiddenEval = WidgetUpdateService.evaluateOverlayLockState(
            data = hiddenData,
            foregroundPkg = "com.game",
            hasConfiguredCategoryLimits = false,
            isOverlayShown = false,
            previousLockedAppPackage = null,
            currentOverlaySecondsRemaining = 0
        )
        assertFalse(hiddenEval.shouldShow)
        assertNull(WidgetUpdateService.computeOverlayDismissKey(hiddenData, hiddenEval))

        // 2. Returns isLocked = false during 1-3m countdown (device pool & foreground app)
        val countdownData = FamilyTimeData(totalRemainingMinutes = 2, totalLimitMinutes = 60)
        val countdownEval = WidgetUpdateService.evaluateOverlayLockState(
            data = countdownData,
            foregroundPkg = "com.game",
            hasConfiguredCategoryLimits = false,
            isOverlayShown = false,
            previousLockedAppPackage = null,
            currentOverlaySecondsRemaining = 0
        )
        val countdownKey = WidgetUpdateService.computeOverlayDismissKey(countdownData, countdownEval)
        assertEquals(WidgetUpdateService.Companion.OverlayDismissKey(isLocked = false, lockedPackageName = null), countdownKey)

        val appCountdownUsage = AppUsage("com.game", "Game", usedMinutes = 18, limitMinutes = 20)
        val appCountdownData = FamilyTimeData(
            totalRemainingMinutes = 30,
            totalLimitMinutes = 60,
            appUsages = listOf(appCountdownUsage)
        )
        val appCountdownEval = WidgetUpdateService.evaluateOverlayLockState(
            data = appCountdownData,
            foregroundPkg = "com.game",
            hasConfiguredCategoryLimits = true,
            isOverlayShown = false,
            previousLockedAppPackage = null,
            currentOverlaySecondsRemaining = 0
        )
        val appCountdownKey = WidgetUpdateService.computeOverlayDismissKey(appCountdownData, appCountdownEval)
        assertEquals(WidgetUpdateService.Companion.OverlayDismissKey(isLocked = false, lockedPackageName = "com.game"), appCountdownKey)

        // 3. Returns isLocked = true when totalRemainingMinutes <= 0 or foregroundLockedApp has 0 remaining
        val deviceLockedData = FamilyTimeData(totalRemainingMinutes = 0, totalLimitMinutes = 60)
        val deviceLockedEval = WidgetUpdateService.evaluateOverlayLockState(
            data = deviceLockedData,
            foregroundPkg = "com.game",
            hasConfiguredCategoryLimits = true,
            isOverlayShown = false,
            previousLockedAppPackage = null,
            currentOverlaySecondsRemaining = 0
        )
        val deviceLockedKey = WidgetUpdateService.computeOverlayDismissKey(deviceLockedData, deviceLockedEval)
        assertEquals(WidgetUpdateService.Companion.OverlayDismissKey(isLocked = true, lockedPackageName = null), deviceLockedKey)

        val appLockedUsage = AppUsage("com.game", "Game", usedMinutes = 20, limitMinutes = 20)
        val appLockedData = FamilyTimeData(
            totalRemainingMinutes = 30,
            totalLimitMinutes = 60,
            appUsages = listOf(appLockedUsage)
        )
        val appLockedEval = WidgetUpdateService.evaluateOverlayLockState(
            data = appLockedData,
            foregroundPkg = "com.game",
            hasConfiguredCategoryLimits = true,
            isOverlayShown = false,
            previousLockedAppPackage = null,
            currentOverlaySecondsRemaining = 0
        )
        val appLockedKey = WidgetUpdateService.computeOverlayDismissKey(appLockedData, appLockedEval)
        assertEquals(WidgetUpdateService.Companion.OverlayDismissKey(isLocked = true, lockedPackageName = "com.game"), appLockedKey)

        // 4. Suppression lifecycle:
        // Dismissed countdown stays hidden during countdown (e.g. 2m -> 1m still isLocked=false)
        assertTrue(WidgetUpdateService.shouldSuppressDismissedOverlay(countdownKey, countdownKey))
        val oneMinuteLeftData = FamilyTimeData(totalRemainingMinutes = 1, totalLimitMinutes = 60)
        val oneMinuteLeftEval = WidgetUpdateService.evaluateOverlayLockState(
            data = oneMinuteLeftData,
            foregroundPkg = "com.game",
            hasConfiguredCategoryLimits = false,
            isOverlayShown = false,
            previousLockedAppPackage = null,
            currentOverlaySecondsRemaining = 0
        )
        val oneMinuteLeftKey = WidgetUpdateService.computeOverlayDismissKey(oneMinuteLeftData, oneMinuteLeftEval)
        assertTrue(WidgetUpdateService.shouldSuppressDismissedOverlay(countdownKey, oneMinuteLeftKey))

        // Transition to "Gesperrt" (isLocked = true) when timer reaches 0 is NOT suppressed
        assertFalse(WidgetUpdateService.shouldSuppressDismissedOverlay(countdownKey, deviceLockedKey))

        // Dismissed "Gesperrt" stays suppressed across repeated foreground monitor ticks
        assertTrue(WidgetUpdateService.shouldSuppressDismissedOverlay(deviceLockedKey, deviceLockedKey))

        // Null dismissedKey (after shouldShow=false / bonus reset) allows re-showing
        assertFalse(WidgetUpdateService.shouldSuppressDismissedOverlay(null, deviceLockedKey))
        assertFalse(WidgetUpdateService.shouldSuppressDismissedOverlay(deviceLockedKey, null))
    }

    // -------------------------------------------------------------------------
    // 5b. WidgetUpdateService — #38 shared category countdown overlay regression
    // -------------------------------------------------------------------------

    /**
     * Bug #38 AC-1: Shared pool with multiple apps — when a 30-min shared category has
     * App A (20 min used) + App B in foreground (7 min used), only 3 min remain in the
     * shared category. App B's per-app remaining (23) is clamped by
     * categoryRemainingMinutes (3), so the 3-minute countdown warning overlay must appear
     * even though another category still has minutes left (totalRemainingMinutes > 3).
     */
    @Test
    fun testOverlayCountdown_sharedPoolWithMultipleAppsInExpiringCategory() {
        val appA = AppUsage("com.app.a", "App A", usedMinutes = 20, limitMinutes = 30,
            categoryId = "cat_games", categoryName = "Games", categoryRemainingMinutes = 3)
        val appB = AppUsage("com.app.b", "App B", usedMinutes = 7, limitMinutes = 30,
            categoryId = "cat_games", categoryName = "Games", categoryRemainingMinutes = 3)
        val otherCategoryApp = AppUsage("com.other.app", "Other", usedMinutes = 5, limitMinutes = 60,
            categoryId = "cat_learning", categoryName = "Learning", categoryRemainingMinutes = 55)
        val data = FamilyTimeData(
            totalRemainingMinutes = 58, // 3 (games) + 55 (learning): well above 3
            totalLimitMinutes = 90,
            appUsages = listOf(appA, appB, otherCategoryApp)
        )

        val evaluation = WidgetUpdateService.evaluateOverlayLockState(
            data = data,
            foregroundPkg = "com.app.b",
            hasConfiguredCategoryLimits = true,
            isOverlayShown = false,
            previousLockedAppPackage = null,
            currentOverlaySecondsRemaining = 0
        )

        // Before the fix, effectiveLeft = min(23, 58) = 23 > 3 and the overlay never triggered.
        assertTrue(evaluation.shouldShow)
        assertEquals(appB, evaluation.foregroundLockedApp)
        assertEquals(3 * 60, evaluation.overlaySecondsRemaining)
    }

    /**
     * Bug #38 AC-2: Multi-category isolation — the countdown appears for an app in the
     * expiring category (3 min left) even though another category has 55 min remaining,
     * and hides when the child switches to an app in the non-expiring category.
     */
    @Test
    fun testOverlayCountdown_multiCategoryIsolationShowsAndHides() {
        val expiringApp = AppUsage("com.game.expiring", "Expiring Game", usedMinutes = 27, limitMinutes = 30,
            categoryId = "cat_games", categoryName = "Games", categoryRemainingMinutes = 3)
        val healthyApp = AppUsage("com.learning.healthy", "Healthy Learning", usedMinutes = 5, limitMinutes = 60,
            categoryId = "cat_learning", categoryName = "Learning", categoryRemainingMinutes = 55)
        val data = FamilyTimeData(
            totalRemainingMinutes = 58,
            totalLimitMinutes = 90,
            appUsages = listOf(expiringApp, healthyApp)
        )

        // Child is in the expiring category's app -> countdown shows
        val expiringEval = WidgetUpdateService.evaluateOverlayLockState(
            data = data,
            foregroundPkg = "com.game.expiring",
            hasConfiguredCategoryLimits = true,
            isOverlayShown = false,
            previousLockedAppPackage = null,
            currentOverlaySecondsRemaining = 0
        )
        assertTrue(expiringEval.shouldShow)
        assertEquals(expiringApp, expiringEval.foregroundLockedApp)
        assertEquals(180, expiringEval.overlaySecondsRemaining)

        // Child switches to the non-expiring category's app -> overlay hides
        val healthyEval = WidgetUpdateService.evaluateOverlayLockState(
            data = data,
            foregroundPkg = "com.learning.healthy",
            hasConfiguredCategoryLimits = true,
            isOverlayShown = false,
            previousLockedAppPackage = null,
            currentOverlaySecondsRemaining = 0
        )
        assertFalse(healthyEval.shouldShow)
        assertNull(healthyEval.foregroundLockedApp)
    }

    /**
     * Bug #38 AC-3: Per-app cap + shared category cap — the overlay triggers when
     * min(perAppRemaining, categoryRemaining) <= 3 min, whichever pool runs dry first.
     */
    @Test
    fun testOverlayCountdown_perAppCapCombinedWithSharedCategoryCap() {
        // Per-app cap (10 min) is the binding constraint: 8 used -> 2 left, category has 5 left
        val perAppBinding = AppUsage("com.game.capped", "Capped Game", usedMinutes = 8, limitMinutes = 10,
            categoryId = "cat_games", categoryName = "Games",
            categoryRemainingMinutes = 5, hasIndividualCap = true)
        val dataPerApp = FamilyTimeData(
            totalRemainingMinutes = 45,
            totalLimitMinutes = 90,
            appUsages = listOf(perAppBinding)
        )
        val perAppEval = WidgetUpdateService.evaluateOverlayLockState(
            data = dataPerApp,
            foregroundPkg = "com.game.capped",
            hasConfiguredCategoryLimits = true,
            isOverlayShown = false,
            previousLockedAppPackage = null,
            currentOverlaySecondsRemaining = 0
        )
        assertTrue(perAppEval.shouldShow)
        assertEquals(perAppBinding, perAppEval.foregroundLockedApp)
        assertEquals(2 * 60, perAppEval.overlaySecondsRemaining)

        // Category cap is the binding constraint: per-app 15 left, category only 3 left
        val categoryBinding = AppUsage("com.game.pooled", "Pooled Game", usedMinutes = 15, limitMinutes = 30,
            categoryId = "cat_games", categoryName = "Games", categoryRemainingMinutes = 3)
        val dataCategory = FamilyTimeData(
            totalRemainingMinutes = 43,
            totalLimitMinutes = 90,
            appUsages = listOf(categoryBinding)
        )
        val categoryEval = WidgetUpdateService.evaluateOverlayLockState(
            data = dataCategory,
            foregroundPkg = "com.game.pooled",
            hasConfiguredCategoryLimits = true,
            isOverlayShown = false,
            previousLockedAppPackage = null,
            currentOverlaySecondsRemaining = 0
        )
        assertTrue(categoryEval.shouldShow)
        assertEquals(categoryBinding, categoryEval.foregroundLockedApp)
        assertEquals(3 * 60, categoryEval.overlaySecondsRemaining)
    }

    /**
     * Bug #38 AC-1/AC-3 extension: category exhausted (0 left) locks the foreground app
     * even when its per-app remaining is still positive and other categories remain.
     */
    @Test
    fun testOverlayLock_categoryExhaustedLocksForegroundDespiteOtherCategoriesRemaining() {
        val exhaustedApp = AppUsage("com.game.over", "Over Game", usedMinutes = 20, limitMinutes = 30,
            categoryId = "cat_games", categoryName = "Games", categoryRemainingMinutes = 0)
        val data = FamilyTimeData(
            totalRemainingMinutes = 55, // other categories still have plenty
            totalLimitMinutes = 90,
            appUsages = listOf(exhaustedApp)
        )
        val evaluation = WidgetUpdateService.evaluateOverlayLockState(
            data = data,
            foregroundPkg = "com.game.over",
            hasConfiguredCategoryLimits = true,
            isOverlayShown = false,
            previousLockedAppPackage = null,
            currentOverlaySecondsRemaining = 0
        )
        assertTrue(evaluation.shouldShow)
        assertEquals(exhaustedApp, evaluation.foregroundLockedApp)
        assertEquals(0, evaluation.overlaySecondsRemaining)
        // Dismiss key must be flagged locked so it stays suppressed until state changes
        val key = WidgetUpdateService.computeOverlayDismissKey(data, evaluation)
        assertEquals(WidgetUpdateService.Companion.OverlayDismissKey(isLocked = true, lockedPackageName = "com.game.over"), key)
    }

    /**
     * Bug #38 AC-5: Dismissing the warning in one category must not suppress warnings for
     * another category (different foreground app / dismiss key) — and once the countdown
     * for a different app starts, the stale suppression must not collide.
     */
    @Test
    fun testOverlayDismissKey_noCrossCategorySuppressionCollision() {
        val gamesApp = AppUsage("com.game.warned", "Warned Game", usedMinutes = 27, limitMinutes = 30,
            categoryId = "cat_games", categoryName = "Games", categoryRemainingMinutes = 3)
        val learningApp = AppUsage("com.learn.warned", "Warned Learning", usedMinutes = 57, limitMinutes = 60,
            categoryId = "cat_learning", categoryName = "Learning", categoryRemainingMinutes = 3)
        val data = FamilyTimeData(
            totalRemainingMinutes = 6, // 3 + 3
            totalLimitMinutes = 90,
            appUsages = listOf(gamesApp, learningApp)
        )

        val gamesEval = WidgetUpdateService.evaluateOverlayLockState(
            data = data, foregroundPkg = "com.game.warned",
            hasConfiguredCategoryLimits = true, isOverlayShown = false,
            previousLockedAppPackage = null, currentOverlaySecondsRemaining = 0
        )
        val gamesKey = WidgetUpdateService.computeOverlayDismissKey(data, gamesEval)
        assertEquals(WidgetUpdateService.Companion.OverlayDismissKey(isLocked = false, lockedPackageName = "com.game.warned"), gamesKey)

        val learningEval = WidgetUpdateService.evaluateOverlayLockState(
            data = data, foregroundPkg = "com.learn.warned",
            hasConfiguredCategoryLimits = true, isOverlayShown = false,
            previousLockedAppPackage = null, currentOverlaySecondsRemaining = 0
        )
        val learningKey = WidgetUpdateService.computeOverlayDismissKey(data, learningEval)
        assertEquals(WidgetUpdateService.Companion.OverlayDismissKey(isLocked = false, lockedPackageName = "com.learn.warned"), learningKey)

        // Dismissing the games warning must NOT suppress the learning warning
        assertFalse(WidgetUpdateService.shouldSuppressDismissedOverlay(gamesKey, learningKey))
        // Re-showing the same dismissed warning IS suppressed
        assertTrue(WidgetUpdateService.shouldSuppressDismissedOverlay(gamesKey, gamesKey))

        // Bonus minutes reset: when the category gains bonus time its effective limit grows
        // (30 -> 50), so the app is no longer expiring; the key clears (null) and a fresh
        // warning can appear again later
        val refreshedGamesApp = gamesApp.copy(limitMinutes = 50, categoryRemainingMinutes = 20)
        val refreshedData = data.copy(
            totalRemainingMinutes = 43, // 20 (games) + 23... learning also gained bonus headroom
            appUsages = listOf(refreshedGamesApp, learningApp.copy(limitMinutes = 60, categoryRemainingMinutes = 23))
        )
        val refreshedEval = WidgetUpdateService.evaluateOverlayLockState(
            data = refreshedData, foregroundPkg = "com.game.warned",
            hasConfiguredCategoryLimits = true, isOverlayShown = false,
            previousLockedAppPackage = null, currentOverlaySecondsRemaining = 0
        )
        assertFalse(refreshedEval.shouldShow)
        assertNull(WidgetUpdateService.computeOverlayDismissKey(refreshedData, refreshedEval))
    }

    /**
     * Bug #38 review follow-up: startOverlayCountdown() must classify an exhausted shared
     * category as locked even when per-app remainingMinutes > 0 and other categories remain.
     */
    @Test
    fun testIsOverlayLocked_sharedCategoryExhaustedWithOtherCategoryRemaining() {
        val exhaustedSharedApp = AppUsage(
            packageName = "com.game.b",
            appName = "Game B",
            usedMinutes = 10,
            limitMinutes = 30,
            categoryId = "cat_games",
            categoryName = "Games",
            categoryRemainingMinutes = 0
        )
        val appWith3MinLeft = exhaustedSharedApp.copy(categoryRemainingMinutes = 3)

        assertTrue(WidgetUpdateService.isOverlayLocked(55, exhaustedSharedApp))
        assertFalse(WidgetUpdateService.isOverlayLocked(55, appWith3MinLeft))
        assertTrue(WidgetUpdateService.isOverlayLocked(0, null))
        assertFalse(WidgetUpdateService.isOverlayLocked(5, null))
    }

    /**
     * Bug #38 AC-4 review follow-up: resolveForegroundPackage prefers non-blank live tracking
     * (without calling fallback) and falls back when live package is null or blank.
     */
    @Test
    fun testResolveForegroundPackage_prefersLiveAndIgnoresBlank() {
        var fallbackCalls = 0
        val liveResult = WidgetUpdateService.resolveForegroundPackage("com.game.live") {
            fallbackCalls++
            "com.fallback"
        }
        assertEquals("com.game.live", liveResult)
        assertEquals(0, fallbackCalls)

        assertEquals(
            "com.fallback",
            WidgetUpdateService.resolveForegroundPackage(null) { "com.fallback" }
        )
        assertEquals(
            "com.fallback",
            WidgetUpdateService.resolveForegroundPackage("") { "com.fallback" }
        )
        assertEquals(
            "com.fallback",
            WidgetUpdateService.resolveForegroundPackage("   ") { "com.fallback" }
        )
    }

    // -------------------------------------------------------------------------
    // 6. FamilyBuddyWidget
    // -------------------------------------------------------------------------

    @Test
    fun testFamilyBuddyWidget_progressTopAppsAndRowState() {
        assertEquals(0f, FamilyBuddyWidget.computeWidgetProgress(10, 0), 0.001f)
        assertEquals(0.5f, FamilyBuddyWidget.computeWidgetProgress(30, 60), 0.001f)
        assertEquals(1f, FamilyBuddyWidget.computeWidgetProgress(90, 60), 0.001f)

        val apps = listOf(
            AppUsage("com.unused.unlimited", "Unused", 0, 1440),
            AppUsage("com.uninstalled", "Gone", 20, 30),
            AppUsage("com.unlimited.heavy", "Heavy", 40, 1440),
            AppUsage("com.capped.low", "CappedLow", 5, 30),
            AppUsage("com.capped.high", "CappedHigh", 15, 30),
            AppUsage("com.capped.mid", "CappedMid", 10, 30)
        )
        val top = FamilyBuddyWidget.selectTopWidgetApps(
            appUsages = apps,
            isInstalled = { it != "com.uninstalled" }
        )
        assertEquals(listOf("com.capped.high", "com.capped.mid", "com.capped.low"), top.map { it.packageName })

        val unlimitedRow = FamilyBuddyWidget.computeAppRowState(
            app = AppUsage("com.unlimited", "Unlim", usedMinutes = 12, limitMinutes = 1440),
            deviceRemainingMinutes = 8,
            deviceRemainingPercent = 0.25f
        )
        assertTrue(unlimitedRow.isUnlimited)
        assertEquals(8, unlimitedRow.actualRemainingMinutes)
        assertEquals(0.25f, unlimitedRow.appPercent, 0.001f)
        assertEquals(FamilyBuddyWidget.Companion.WidgetProgressSeverity.WARNING, unlimitedRow.severity)

        val criticalCapped = FamilyBuddyWidget.computeAppRowState(
            app = AppUsage("com.capped", "Cap", usedMinutes = 28, limitMinutes = 30),
            deviceRemainingMinutes = 20,
            deviceRemainingPercent = 0.5f
        )
        assertFalse(criticalCapped.isUnlimited)
        assertEquals(2, criticalCapped.actualRemainingMinutes)
        assertEquals(2f / 30f, criticalCapped.appPercent, 0.001f)
        assertEquals(FamilyBuddyWidget.Companion.WidgetProgressSeverity.CRITICAL, criticalCapped.severity)
    }

    @Test
    fun testFamilyBuddyWidget_categoriesHighlightsAndFullScrollableSections() {
        val gamesSummary = com.familylink.buddy.child.data.CategoryTimeSummary(
            id = "cat-games",
            name = "Games",
            usedMinutes = 20,
            baseLimitMinutes = 30,
            effectiveLimitMinutes = 30,
            remainingMinutes = 10,
            appCount = 7
        )
        val learningSummary = com.familylink.buddy.child.data.CategoryTimeSummary(
            id = "cat-learning",
            name = "Learning",
            usedMinutes = 10,
            baseLimitMinutes = 60,
            effectiveLimitMinutes = 60,
            remainingMinutes = 50,
            appCount = 2,
            timeWindowEnabled = true,
            allowedTimeWindowLabel = "14:00 – 19:00",
            isOutsideTimeWindow = true
        )

        val gamesCard = FamilyBuddyWidget.computeCategoryCardState(gamesSummary)
        assertEquals(10, gamesCard.remainingMinutes)
        assertEquals(30, gamesCard.limitMinutes)
        assertEquals(10f / 30f, gamesCard.progressPercent, 0.001f)
        assertEquals(FamilyBuddyWidget.Companion.WidgetProgressSeverity.WARNING, gamesCard.severity)

        val learningCard = FamilyBuddyWidget.computeCategoryCardState(learningSummary)
        assertEquals(50, learningCard.remainingMinutes)
        assertEquals(FamilyBuddyWidget.Companion.WidgetProgressSeverity.WARNING, learningCard.severity) // outside window

        // 7 games + 2 learning apps — NONE should be truncated
        val allApps = listOf(
            AppUsage("com.game.1", "Minecraft", usedMinutes = 12, limitMinutes = 30, categoryId = "cat-games", categoryName = "Games", categoryRemainingMinutes = 10, lastUsedMillis = 5000L),
            AppUsage("com.game.2", "Roblox", usedMinutes = 8, limitMinutes = 30, categoryId = "cat-games", categoryName = "Games", categoryRemainingMinutes = 10, lastUsedMillis = 4000L),
            AppUsage("com.game.3", "Brawl Stars", usedMinutes = 0, limitMinutes = 30, categoryId = "cat-games", categoryName = "Games", categoryRemainingMinutes = 10, lastUsedMillis = 9000L),
            AppUsage("com.game.4", "CappedGame", usedMinutes = 10, limitMinutes = 12, categoryId = "cat-games", categoryName = "Games", categoryRemainingMinutes = 10, hasIndividualCap = true, lastUsedMillis = 1000L),
            AppUsage("com.game.5", "Chess", usedMinutes = 0, limitMinutes = 30, categoryId = "cat-games", categoryName = "Games", categoryRemainingMinutes = 10, lastUsedMillis = 0L),
            AppUsage("com.game.6", "Arcade", usedMinutes = 0, limitMinutes = 30, categoryId = "cat-games", categoryName = "Games", categoryRemainingMinutes = 10, lastUsedMillis = 0L),
            AppUsage("com.game.7", "Puzzle", usedMinutes = 0, limitMinutes = 30, categoryId = "cat-games", categoryName = "Games", categoryRemainingMinutes = 10, lastUsedMillis = 0L),
            AppUsage("com.learn.1", "Duolingo", usedMinutes = 10, limitMinutes = 60, categoryId = "cat-learning", categoryName = "Learning", categoryRemainingMinutes = 50, lastUsedMillis = 8000L),
            AppUsage("com.learn.2", "Anton", usedMinutes = 0, limitMinutes = 60, categoryId = "cat-learning", categoryName = "Learning", categoryRemainingMinutes = 50, lastUsedMillis = 0L)
        )

        // Category-scoped remaining time: unplayed game shows Games' 10m left, NOT 30m and NOT 60m combined total!
        val unplayedGameState = FamilyBuddyWidget.computeAppRowState(
            app = allApps.first { it.packageName == "com.game.5" },
            deviceRemainingMinutes = 60,
            deviceRemainingPercent = 60f / 90f
        )
        assertFalse(unplayedGameState.isUnlimited)
        assertEquals(10, unplayedGameState.actualRemainingMinutes)
        assertEquals(10f / 30f, unplayedGameState.appPercent, 0.001f)
        assertEquals(FamilyBuddyWidget.Companion.WidgetProgressSeverity.WARNING, unplayedGameState.severity)

        // Per-app cap clamps to min(capRemaining=2, categoryRemaining=10) = 2 -> CRITICAL
        val cappedGameState = FamilyBuddyWidget.computeAppRowState(
            app = allApps.first { it.packageName == "com.game.4" },
            deviceRemainingMinutes = 60,
            deviceRemainingPercent = 60f / 90f
        )
        assertEquals(2, cappedGameState.actualRemainingMinutes)
        assertEquals(2f / 12f, cappedGameState.appPercent, 0.001f)
        assertEquals(FamilyBuddyWidget.Companion.WidgetProgressSeverity.CRITICAL, cappedGameState.severity)

        // Highlights: most used by usedMinutes desc; recent by lastUsedMillis desc
        val highlights = FamilyBuddyWidget.computeUsageHighlights(allApps, maxItems = 2)
        assertEquals(listOf("Minecraft", "Duolingo"), highlights.mostUsed.map { it.appName })
        assertEquals(listOf("Brawl Stars", "Duolingo"), highlights.recent.map { it.appName })

        // Sections keep ALL 7 games and ALL 2 learning apps ordered by usedMinutes desc, lastUsedMillis desc, name asc
        val sections = FamilyBuddyWidget.buildWidgetCategorySections(
            FamilyTimeData(
                totalRemainingMinutes = 60,
                totalLimitMinutes = 90,
                appUsages = allApps,
                categories = listOf(gamesSummary, learningSummary)
            )
        )
        assertEquals(2, sections.size)
        assertEquals("cat-games", sections[0].category?.id)
        assertEquals(7, sections[0].apps.size)
        assertEquals(
            listOf("Minecraft", "CappedGame", "Roblox", "Brawl Stars", "Arcade", "Chess", "Puzzle"),
            sections[0].apps.map { it.appName }
        )
        assertEquals("cat-learning", sections[1].category?.id)
        assertEquals(listOf("Duolingo", "Anton"), sections[1].apps.map { it.appName })
    }

    // -------------------------------------------------------------------------
    // 7. SharedPoolDashboard & ParentPinDialog
    // -------------------------------------------------------------------------

    @Test
    fun testSharedPoolDashboardAndParentPinDialogLogic() {
        assertEquals(PoolRemainingSeverity.DEPLETED, classifyPoolRemainingSeverity(0))
        assertEquals(PoolRemainingSeverity.DEPLETED, classifyPoolRemainingSeverity(-3))
        assertEquals(PoolRemainingSeverity.LOW, classifyPoolRemainingSeverity(5))
        assertEquals(PoolRemainingSeverity.HEALTHY, classifyPoolRemainingSeverity(15))

        val depletedSegments = computeDonutArcSegments(0, 0, emptyList())
        assertEquals(1, depletedSegments.size)
        assertTrue(depletedSegments[0].isDepletedFallback)
        assertEquals(360f, depletedSegments[0].sweepAngle, 0.01f)

        val slices = listOf(
            SharedPoolSlice("com.a", "A", usedMinutes = 15, appCapMinutes = 30, color = Color.Cyan),
            SharedPoolSlice("com.b", "B", usedMinutes = 15, appCapMinutes = 0, color = Color.Magenta)
        )
        val segments = computeDonutArcSegments(effectiveTotalMinutes = 60, remainingMinutes = 30, slices = slices)
        assertEquals(3, segments.size)
        assertEquals(-90f, segments[0].startAngle, 0.01f)
        // 3 segments => 3 * 2.5 = 7.5 gap => usable = 352.5
        val totalSweep = segments.sumOf { it.sweepAngle.toDouble() }.toFloat()
        assertEquals(352.5f, totalSweep, 0.05f)
        assertTrue(segments[2].isRemaining)

        val capMetrics = computeAppSliceProgressMetrics(
            usedMinutes = 25,
            appCapMinutes = 20,
            poolRemainingMinutes = 30,
            poolEffectiveMinutes = 60
        )
        assertTrue(capMetrics.hasIndividualCap)
        assertTrue(capMetrics.isAppCapReached)
        assertFalse(capMetrics.isPoolExhausted)
        assertEquals(0, capMetrics.effectiveLeftMinutes)
        assertEquals(1f, capMetrics.progressFraction, 0.001f)

        // Keypad layout
        assertEquals(4, PARENT_PIN_KEY_ROWS.size)
        assertEquals(listOf("CANCEL", "0", "BACK"), PARENT_PIN_KEY_ROWS[3])

        // ENTER_PIN wrong then correct
        var enterState = ParentPinInputState()
        for (d in listOf("1", "1", "1", "1")) {
            enterState = reduceParentPinKeyPress(enterState, d, ParentPinDialogMode.ENTER_PIN, storedPin = "2580")
        }
        assertEquals(PinInputError.WRONG_PIN, enterState.error)
        assertEquals("", enterState.enteredPin)

        enterState = reduceParentPinKeyPress(enterState, "2", ParentPinDialogMode.ENTER_PIN, "2580")
        enterState = reduceParentPinKeyPress(enterState, "9", ParentPinDialogMode.ENTER_PIN, "2580")
        enterState = reduceParentPinKeyPress(enterState, "BACK", ParentPinDialogMode.ENTER_PIN, "2580")
        assertEquals("2", enterState.enteredPin)
        for (d in listOf("5", "8", "0")) {
            enterState = reduceParentPinKeyPress(enterState, d, ParentPinDialogMode.ENTER_PIN, "2580")
        }
        assertEquals(PinInputOutcome.UNLOCKED, enterState.outcome)

        val cancelledState = reduceParentPinKeyPress(ParentPinInputState(), "CANCEL", ParentPinDialogMode.ENTER_PIN, "2580")
        assertEquals(PinInputOutcome.DISMISSED, cancelledState.outcome)

        // SET_PIN two-step: mismatch then match
        var setState = ParentPinInputState()
        for (d in listOf("1", "2", "3", "4")) {
            setState = reduceParentPinKeyPress(setState, d, ParentPinDialogMode.SET_PIN, null)
        }
        assertEquals("1234", setState.firstEnteredPin)
        assertEquals("", setState.enteredPin)
        for (d in listOf("9", "9", "9", "9")) {
            setState = reduceParentPinKeyPress(setState, d, ParentPinDialogMode.SET_PIN, null)
        }
        assertEquals(PinInputError.MISMATCH_PIN, setState.error)
        assertNull(setState.firstEnteredPin)

        for (d in listOf("4", "3", "2", "1", "4", "3", "2", "1")) {
            setState = reduceParentPinKeyPress(setState, d, ParentPinDialogMode.SET_PIN, null)
        }
        assertEquals(PinInputOutcome.PIN_CONFIRMED, setState.outcome)
        assertEquals("4321", setState.confirmedPin)
    }

    // -------------------------------------------------------------------------
    // 8. CommsActivity
    // -------------------------------------------------------------------------

    @Test
    fun testCommsActivity_timeFormattingAudioResolveAndPlaybackProgress() {
        val sampleTs = 1700000000000L
        val expectedTime = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(sampleTs))
        assertEquals(expectedTime, CommsActivity.formatMessageTime(sampleTs))

        val audioDir = tempFolder.newFolder("audio_dir")
        val textMsg = FamilyChatMessage(id = "t1", sender = "parent", type = "text", text = "Hi")
        assertNull(CommsActivity.resolveAudioFileForMessage(audioDir, textMsg))

        val voiceMsg = FamilyChatMessage(id = "v1", sender = "child", type = "voice", audioFileName = "clip_v1.m4a")
        val resolved = CommsActivity.resolveAudioFileForMessage(audioDir, voiceMsg)
        assertEquals(File(audioDir, "clip_v1.m4a").canonicalPath, resolved?.canonicalPath)

        val traversalVoice = FamilyChatMessage(id = "v2", sender = "parent", type = "voice", audioFileName = "../../etc/passwd")
        assertNull(CommsActivity.resolveAudioFileForMessage(audioDir, traversalVoice))

        assertEquals(0f, CommsActivity.computePlaybackProgress(false, 2000L, 4000L, 4000L), 0.001f)
        assertEquals(0.5f, CommsActivity.computePlaybackProgress(true, 2000L, 4000L, 8000L), 0.001f)
        assertEquals(0.25f, CommsActivity.computePlaybackProgress(true, 1000L, 0L, 4000L), 0.001f)
        assertEquals(1f, CommsActivity.computePlaybackProgress(true, 9000L, 4000L, 4000L), 0.001f)
        assertEquals(0f, CommsActivity.computePlaybackProgress(true, 1000L, 0L, 0L), 0.001f)
    }

    // -------------------------------------------------------------------------
    // 9. MainActivity, SetupWizardScreen, SetupGuideDialog, InAppUpdateDialogs, ParentMenuScreen
    // -------------------------------------------------------------------------

    @Test
    fun testUiStateAndFormattingHelpers() {
        val updateState = InAppUpdateUiState().apply {
            downloadProgress = 0.65f
            showUpdateDialog = true
        }
        updateState.resetDownloadAndDismiss()
        assertEquals(-1f, updateState.downloadProgress, 0.001f)
        assertFalse(updateState.showUpdateDialog)

        val prefs = ManagersAndServicesLogicTest.InMemorySharedPreferences()
        assertFalse(SetupGuideHelper.isFamilyLinkAlwaysAllowedAcknowledged(prefs))
        SetupGuideHelper.setFamilyLinkAlwaysAllowedAcknowledged(prefs, true)
        assertTrue(SetupGuideHelper.isFamilyLinkAlwaysAllowedAcknowledged(prefs))
        SetupGuideHelper.setFamilyLinkAlwaysAllowedAcknowledged(prefs, false)
        assertFalse(SetupGuideHelper.isFamilyLinkAlwaysAllowedAcknowledged(prefs))

        assertEquals("------", formatPairingCode(null))
        assertEquals("------", formatPairingCode(""))
        assertEquals("001234", formatPairingCode("001234"))
        assertTrue(Regex("^\\d{6}$").matches(formatPairingCode("abc")))
        assertEquals(formatPairingCode("ab12cd99"), formatPairingCode("ab12cd99"))
        assertTrue(Regex("^\\d{6}$").matches(formatPairingCode("ab12cd99")))

        assertEquals(AlarmRepeatSummary.Once, classifyAlarmRepeatSummary(emptyList()))
        assertEquals(AlarmRepeatSummary.EveryDay, classifyAlarmRepeatSummary(listOf(1, 2, 3, 4, 5, 6, 7)))
        assertEquals(AlarmRepeatSummary.SchoolDays, classifyAlarmRepeatSummary(listOf(1, 2, 3, 4, 5)))
        assertEquals(
            AlarmRepeatSummary.CustomDays(listOf(2, 6, 7)),
            classifyAlarmRepeatSummary(listOf(2, 6, 7, 99))
        )

        assertTrue(
            computeMissingCriticalPermissions(
                isAccessibilityEnabled = true,
                isAccessibilityMalfunctioning = false,
                hasOverlayPermission = true,
                hasUsageAccess = true
            ).isEmpty()
        )
        assertEquals(
            listOf(CriticalPermission.OVERLAY, CriticalPermission.USAGE_ACCESS),
            computeMissingCriticalPermissions(
                isAccessibilityEnabled = false,
                isAccessibilityMalfunctioning = true,
                hasOverlayPermission = false,
                hasUsageAccess = false
            )
        )
        assertEquals(
            listOf(CriticalPermission.ACCESSIBILITY),
            computeMissingCriticalPermissions(
                isAccessibilityEnabled = false,
                isAccessibilityMalfunctioning = false,
                hasOverlayPermission = true,
                hasUsageAccess = true
            )
        )

        assertTrue(isAlarmReady(canScheduleExactAlarms = true, canUseFullScreenIntent = true))
        assertFalse(isAlarmReady(canScheduleExactAlarms = true, canUseFullScreenIntent = false))
        assertFalse(isAlarmReady(canScheduleExactAlarms = false, canUseFullScreenIntent = true))

        assertEquals("Loading...", formatShortToken("", "Loading..."))
        assertEquals("short_token", formatShortToken("short_token", "Loading..."))
        assertEquals(
            "0123456789...QRSTUVWXYZ",
            formatShortToken("0123456789abcdefghijQRSTUVWXYZ", "Loading...")
        )

        assertEquals("7/15", formatVolumeLabel(7, 15))
        assertEquals("N/A", formatVolumeLabel(-1, 15))

        // Combined initial runtime permission request (avoids API 33+ launch race)
        assertEquals(
            listOf(Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.CAMERA),
            computeMissingInitialRuntimePermissions(
                hasCameraPermission = false,
                hasNotificationPermission = false,
                sdkInt = Build.VERSION_CODES.TIRAMISU
            )
        )
        assertEquals(
            listOf(Manifest.permission.POST_NOTIFICATIONS),
            computeMissingInitialRuntimePermissions(
                hasCameraPermission = true,
                hasNotificationPermission = false,
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE
            )
        )
        assertEquals(
            listOf(Manifest.permission.CAMERA),
            computeMissingInitialRuntimePermissions(
                hasCameraPermission = false,
                hasNotificationPermission = false,
                sdkInt = Build.VERSION_CODES.S
            )
        )
        assertTrue(
            computeMissingInitialRuntimePermissions(
                hasCameraPermission = true,
                hasNotificationPermission = true,
                sdkInt = Build.VERSION_CODES.TIRAMISU
            ).isEmpty()
        )
    }

    @Test
    fun testCoinActivationPresetsClampingAndTransactionBadges() {
        assertTrue(computeCoinActivationPresets(0).isEmpty())
        assertEquals(listOf(3), computeCoinActivationPresets(3))
        assertEquals(listOf(5, 10), computeCoinActivationPresets(10))
        assertEquals(listOf(5, 10, 15, 25), computeCoinActivationPresets(25))

        assertEquals(0, clampCoinActivationAmount(5, 0))
        assertEquals(1, clampCoinActivationAmount(0, 12))
        assertEquals(8, clampCoinActivationAmount(8, 12))
        assertEquals(12, clampCoinActivationAmount(99, 12))

        val activationBadge = formatTimeBankTransactionBadge(
            tx = TimeBankTransaction(type = "COIN_ACTIVATION", amount = -15),
            minuteUnit = "Min.",
            coinUnit = "Coins",
            activatedBadgeFormat = "-%1\$d 🪙 · +%2\$d %3\$s"
        )
        assertEquals("-15 🪙 · +15 Min.", activationBadge)

        val awardBadge = formatTimeBankTransactionBadge(
            tx = TimeBankTransaction(type = "MANUAL_AWARD", amount = 20),
            minuteUnit = "Min.",
            coinUnit = "Coins",
            activatedBadgeFormat = "-%1\$d 🪙 · +%2\$d %3\$s"
        )
        assertEquals("↑ +20 Coins", awardBadge)

        val deductBadge = formatTimeBankTransactionBadge(
            tx = TimeBankTransaction(type = "MANUAL_DEDUCT", amount = -5),
            minuteUnit = "Min.",
            coinUnit = "Coins",
            activatedBadgeFormat = "-%1\$d 🪙 · +%2\$d %3\$s"
        )
        assertEquals("↓ -5 Coins", deductBadge)
    }
}
