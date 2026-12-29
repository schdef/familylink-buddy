package com.familylink.buddy.child.service

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Base64
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import com.familylink.buddy.child.R
import com.familylink.buddy.child.data.AccessibilityAutoRecovery
import com.familylink.buddy.child.data.AccessibilityNodeSnapshot
import com.familylink.buddy.child.data.AppInterceptionResult
import com.familylink.buddy.child.data.AppLimitsManager
import com.familylink.buddy.child.data.AppRules
import com.familylink.buddy.child.data.AudioPlaybackManager
import com.familylink.buddy.child.data.AntiTamperDetector
import com.familylink.buddy.child.data.BedtimeAlertManager
import com.familylink.buddy.child.data.BedtimeEnforcementStore
import com.familylink.buddy.child.data.BedtimeWifiPolicy
import com.familylink.buddy.child.data.ChatMessageRecord
import com.familylink.buddy.child.data.CommunicationDatabaseHelper
import com.familylink.buddy.child.data.ConnectivityTamperManager
import com.familylink.buddy.child.data.FamilyTimeRepository
import com.familylink.buddy.child.data.ForegroundAppTracker
import com.familylink.buddy.child.data.ForegroundWindowCandidate
import com.familylink.buddy.child.data.PauseModeState
import com.familylink.buddy.child.data.SwitchClickDecision
import com.familylink.buddy.child.data.UsageEventSnapshot
import com.familylink.buddy.child.data.WifiAction
import com.familylink.buddy.child.data.WifiSwitchNodeMatcher
import com.familylink.buddy.child.widget.FamilyBuddyWidget
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream

/**
 * Automated Wi-Fi toggling service using Android AccessibilityService.
 * Controls the physical Wi-Fi switch via Settings.Panel.ACTION_WIFI to toggle
 * Wi-Fi on or off during bedtime schedules without requiring root or system signature.
 */
class WifiAccessibilityHelperService : AccessibilityService() {

    private val tickerHandler = Handler(Looper.getMainLooper())
    private var tickerCounter = 0L
    private var lastToastTime = 0L
    private var lastToastMessage: String? = null

    // Outgoing chat composition tracking
    private var lastComposedChatText: String? = null
    private var lastComposedChatPackage: String? = null
    private var lastComposedChatTime: Long = 0L

    // Real-time app opening recording
    private var lastRecordedAppPackage: String? = null
    private var lastRecordedAppTime: Long = 0L

    private val tickerRunnable = object : Runnable {
        override fun run() {
            if (instance !== this@WifiAccessibilityHelperService) {
                stopLimitsTicker()
                return
            }
            onLimitsTimerTick()
            if (instance === this@WifiAccessibilityHelperService) {
                tickerHandler.postDelayed(this, 1000L)
            }
        }
    }

    private var unlockReceiverRegistered = false
    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action == Intent.ACTION_USER_PRESENT || action == Intent.ACTION_SCREEN_ON) {
                checkAndEnforceBedtimeWifi(forceToggleAttempt = true)
                if (action == Intent.ACTION_USER_PRESENT) {
                    tickerHandler.post { checkAndInterceptForeground(applicationContext) }
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        val old = instance
        if (old != null && old !== this) {
            old.stopLimitsTicker()
        }
        instance = this
        _isConnectedFlow.value = true
        try {
            Log.i(TAG, "WifiAccessibilityHelperService connected")
            val repository = FamilyTimeRepository(applicationContext)
            LocalHttpServer.startServer(applicationContext, repository)
            AccessibilityAutoRecovery.tryAutoEnableAccessibility(applicationContext)
            AppLimitsManager.getInstance(this)
            startLimitsTicker()
            registerUnlockReceiver()
            tickerHandler.post { checkAndInterceptForeground(applicationContext) }
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val schedule = repository.bedtimeSchedule.first()
                    BedtimeScheduleReceiver.evaluateAndReschedule(applicationContext, schedule, repository)
                } catch (e: Exception) {
                    Log.e(TAG, "Error evaluating bedtime schedule on service connected", e)
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Error during onServiceConnected", t)
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        try {
            stopLimitsTicker()
            unregisterUnlockReceiver()
        } catch (t: Throwable) {
            Log.e(TAG, "Error during onUnbind cleanup", t)
        }
        if (instance == this) {
            instance = null
            _isConnectedFlow.value = false
        } else if (instance == null) {
            _isConnectedFlow.value = false
        }
        Log.i(TAG, "WifiAccessibilityHelperService unbound")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            stopLimitsTicker()
            unregisterUnlockReceiver()
            val prefs = getSharedPreferences(AppLimitsManager.PREFS_NAME, Context.MODE_PRIVATE)
            AppLimitsManager.getInstance(this).saveToPreferences(prefs)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed saving app limits preferences on destroy", t)
        }
        if (instance == this) {
            instance = null
            _isConnectedFlow.value = false
        } else if (instance == null) {
            _isConnectedFlow.value = false
        }
        Log.i(TAG, "WifiAccessibilityHelperService destroyed")
    }

    private fun registerUnlockReceiver() {
        if (unlockReceiverRegistered) return
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_SCREEN_ON)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(unlockReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(unlockReceiver, filter)
            }
            unlockReceiverRegistered = true
        } catch (e: Exception) {
            Log.w(TAG, "Failed registering unlock receiver", e)
        }
    }

    private fun unregisterUnlockReceiver() {
        if (!unlockReceiverRegistered) return
        try {
            unregisterReceiver(unlockReceiver)
        } catch (e: Exception) {
            Log.w(TAG, "Failed unregistering unlock receiver", e)
        } finally {
            unlockReceiverRegistered = false
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        try {
            // Media playback detection via active notifications
            if (event.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
                val parcelable = event.parcelableData
                if (parcelable is android.app.Notification) {
                    val extras = parcelable.extras
                    val title = extras?.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString()
                    val text = extras?.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString()
                    val subText = extras?.getCharSequence(android.app.Notification.EXTRA_SUB_TEXT)?.toString()
                    val artist = if (!text.isNullOrBlank()) text else subText
                    val eventPkg = event.packageName?.toString()
                    if (!title.isNullOrBlank() || !artist.isNullOrBlank()) {
                        com.familylink.buddy.child.data.AudioPlaybackManager.updateMediaInfo(title, artist, eventPkg)
                    }
                }
            }

            val pkg = event.packageName?.toString()
            if (!pkg.isNullOrBlank()) {
                if (ChatNotificationListenerService.SUPPORTED_PACKAGES.contains(pkg)) {
                    handleMessagingAccessibilityEvent(event, pkg)
                }

                if (!ForegroundAppTracker.isTransientOverlayPackage(pkg) &&
                    (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || latestPackageName == null)
                ) {
                    latestPackageName = pkg
                }

                if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                    !ForegroundAppTracker.isTransientOverlayPackage(pkg)
                ) {
                    evaluateBedtimeActivity(pkg, isScreenInteractive = true)
                }

                // Real-time app opening recording
                if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                    if (!ForegroundAppTracker.isTransientOverlayPackage(pkg) &&
                        pkg != packageName &&
                        !isLauncherPackage(this, pkg) &&
                        !com.familylink.buddy.child.data.InstalledAppsManager.isAllowedExcludedApp(this, pkg)
                    ) {
                        val now = System.currentTimeMillis()
                        if (pkg != lastRecordedAppPackage || (now - lastRecordedAppTime > 3000L)) {
                            val label = getAppLabel(pkg)
                            CommunicationDatabaseHelper.getInstance(this).insertAppOpening(pkg, label, now)
                            lastRecordedAppPackage = pkg
                            lastRecordedAppTime = now
                        }
                    }
                }

                // Anti-tamper check: prevent child from disabling accessibility or uninstalling
                val isSettingsPkg = AntiTamperDetector.isSettingsApp(pkg)
                val isSystemUiPkg = AntiTamperDetector.isSystemUiPackage(pkg)
                if (isSettingsPkg || isSystemUiPkg) {
                    val isUnlocked = isParentUnlocked()
                    val tamperPolicy = ConnectivityTamperManager.getInstance(applicationContext).getPolicy()
                    val isRelevantSystemUiEvent =
                        tamperPolicy.wifiLockEnabled &&
                            !isUnlocked &&
                            pendingTargetState == TARGET_STATE_NONE &&
                            (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED ||
                                event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)

                    if (isSettingsPkg || isRelevantSystemUiEvent) {
                        val repository = FamilyTimeRepository(applicationContext)
                        val cls = event.className?.toString()
                        val eventTexts = mutableListOf<String>()
                        event.text.forEach { if (it.isNotBlank()) eventTexts.add(it.toString()) }
                        event.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { eventTexts.add(it) }

                        val texts = mutableListOf<String>()
                        texts.addAll(eventTexts)
                        rootInActiveWindow?.let { root ->
                            collectNodeTexts(root, texts, maxDepth = 4)
                        }

                        if (isSettingsPkg) {
                            val pinConfigured = try {
                                repository.isPinConfiguredSync()
                            } catch (e: Exception) {
                                false
                            }
                            if (AntiTamperDetector.shouldEnforceTamperProtection(pkg, cls, texts, pinConfigured, isUnlocked)) {
                                Log.w(TAG, "Anti-tamper: Accessibility settings access prevented for package $pkg ($cls)")
                                performGlobalAction(GLOBAL_ACTION_BACK)
                                showInterceptionToast(getString(R.string.pin_required_toast))
                                return
                            }
                        }

                        val isWifiLockEventType = if (isSystemUiPkg) {
                            isRelevantSystemUiEvent
                        } else {
                            event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                                event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
                                event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED
                        }
                        if (isWifiLockEventType &&
                            tamperPolicy.wifiLockEnabled &&
                            !isUnlocked &&
                            pendingTargetState == TARGET_STATE_NONE
                        ) {
                            val isAttempt = AntiTamperDetector.isWifiOrAirplaneTamperAttempt(
                                packageName = pkg,
                                className = cls,
                                windowTexts = texts,
                                eventTexts = eventTexts,
                                isViewClicked = event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED
                            )
                            if (isAttempt) {
                                val isBedtimeBlocked = try {
                                    repository.isBedtimeCurrentlyBlockedSync()
                                } catch (e: Exception) {
                                    false
                                }
                                val shouldBlockWifi = AntiTamperDetector.shouldEnforceWifiLockProtection(
                                    packageName = pkg,
                                    className = cls,
                                    windowTexts = texts,
                                    eventTexts = eventTexts,
                                    isViewClicked = event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED,
                                    wifiLockEnabled = tamperPolicy.wifiLockEnabled,
                                    isParentUnlocked = isUnlocked,
                                    isAutomatedTogglePending = pendingTargetState != TARGET_STATE_NONE,
                                    isBedtimeOrManualParentBlocked = isBedtimeBlocked
                                )
                                if (shouldBlockWifi) {
                                    Log.w(TAG, "Wi-Fi lock: blocked toggle attempt in $pkg ($cls)")
                                    performGlobalAction(GLOBAL_ACTION_BACK)
                                    showInterceptionToast(getString(R.string.pin_required_toast))
                                    return
                                }
                            }
                        }
                    }
                }

                val isPendingWifiSettingsWindow =
                    pendingTargetState != TARGET_STATE_NONE &&
                        WifiSwitchNodeMatcher.isAllowedWifiSettingsPackage(pkg)

                if (!isPendingWifiSettingsWindow &&
                    (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                        pkg == com.familylink.buddy.child.data.InstalledAppsManager.GOOGLE_SEARCH_PACKAGE)
                ) {
                    if (ForegroundAppTracker.isTransientOverlayPackage(pkg)) {
                        val livePkg = resolveLiveForegroundPackage()
                        if (!livePkg.isNullOrBlank() && !ForegroundAppTracker.isTransientOverlayPackage(livePkg)) {
                            val manager = AppLimitsManager.getInstance(this)
                            if (livePkg == packageName || isLauncherPackage(this, livePkg)) {
                                checkAndInterceptPackage(livePkg)
                            } else if (manager.activePackageName != livePkg || manager.activeCategoryId == null) {
                                val interception = checkAndInterceptPackage(livePkg)
                                if (isBlockedResult(interception)) {
                                    return
                                }
                            }
                        }
                    } else {
                        val interception = checkAndInterceptPackage(pkg)
                        if (isBlockedResult(interception)) {
                            return
                        }
                    }
                }
            }

            if (pendingTargetState == TARGET_STATE_NONE) return
            tryProcessPendingWifiToggle()
        } catch (t: Throwable) {
            Log.e(TAG, "Error handling accessibility event", t)
        }
    }

    fun tryProcessPendingWifiToggle() {
        val targetState = pendingTargetState
        if (targetState == TARGET_STATE_NONE) return

        // Auto-expire pending requests older than 15 seconds
        if (isPendingWifiToggleExpired(System.currentTimeMillis(), pendingRequestTimestamp)) {
            Log.w(TAG, "Pending Wi-Fi toggle request timed out; resetting state.")
            pendingTargetState = TARGET_STATE_NONE
            return
        }

        val rootNode = rootInActiveWindow ?: return
        val rootPkg = rootNode.packageName?.toString()
        if (!WifiSwitchNodeMatcher.isAllowedWifiSettingsPackage(rootPkg)) {
            Log.d(TAG, "Ignoring non-settings window $rootPkg while waiting for Wi-Fi panel")
            return
        }

        try {
            val nodeMap = mutableMapOf<Int, AccessibilityNodeInfo>()
            var nextId = 0
            fun buildSnapshot(node: AccessibilityNodeInfo): AccessibilityNodeSnapshot {
                val id = nextId++
                nodeMap[id] = node
                val children = mutableListOf<AccessibilityNodeSnapshot>()
                for (i in 0 until node.childCount) {
                    val child = node.getChild(i) ?: continue
                    children.add(buildSnapshot(child))
                }
                return AccessibilityNodeSnapshot(
                    id = id,
                    className = node.className?.toString(),
                    text = node.text?.toString(),
                    contentDescription = node.contentDescription?.toString(),
                    isCheckable = node.isCheckable,
                    isChecked = node.isChecked,
                    isClickable = node.isClickable,
                    children = children
                )
            }

            val rootSnapshot = buildSnapshot(rootNode)
            val matchedId = WifiSwitchNodeMatcher.findWifiSwitchNodeId(rootSnapshot) ?: return
            val switchNode = nodeMap[matchedId] ?: return

            val isChecked = switchNode.isChecked
            val decision = WifiSwitchNodeMatcher.decideSwitchAction(isChecked, targetState)
            Log.d(TAG, "Matched Wi-Fi switch in $rootPkg: isChecked=$isChecked, targetState=$targetState, decision=$decision")

            when (decision) {
                SwitchClickDecision.CLICK_AND_DISMISS -> {
                    var clicked = switchNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    if (!clicked) {
                        var ancestor = switchNode.parent
                        var depth = 0
                        while (ancestor != null && depth < 3 && !clicked) {
                            if (ancestor.isClickable) {
                                clicked = ancestor.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                            }
                            ancestor = ancestor.parent
                            depth++
                        }
                    }
                    Log.i(TAG, "Toggled Wi-Fi switch (target=$targetState, clicked=$clicked)")
                    pendingTargetState = TARGET_STATE_NONE
                    tickerHandler.postDelayed({
                        try {
                            performGlobalAction(GLOBAL_ACTION_BACK)
                        } catch (e: Exception) {
                            Log.w(TAG, "Error dismissing Wi-Fi panel", e)
                        }
                    }, 350L)
                }

                SwitchClickDecision.ALREADY_MATCHED_DISMISS -> {
                    Log.i(TAG, "Wi-Fi switch already in target state ($targetState); dismissing panel.")
                    pendingTargetState = TARGET_STATE_NONE
                    tickerHandler.postDelayed({
                        try {
                            performGlobalAction(GLOBAL_ACTION_BACK)
                        } catch (e: Exception) {
                            Log.w(TAG, "Error dismissing Wi-Fi panel", e)
                        }
                    }, 150L)
                }

                SwitchClickDecision.NONE -> {}
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error handling accessibility event for Wi-Fi toggle", e)
        }
    }

    private fun searchNode(
        node: AccessibilityNodeInfo?,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        if (node == null) return null
        if (predicate(node)) return node

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = searchNode(child, predicate)
            if (found != null) return found
        }
        return null
    }

    private fun collectNodeTexts(node: AccessibilityNodeInfo?, list: MutableList<String>, maxDepth: Int) {
        if (node == null || maxDepth <= 0 || list.size >= 25) return
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let { list.add(it) }
        node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { list.add(it) }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectNodeTexts(child, list, maxDepth - 1)
            if (list.size >= 25) break
        }
    }

    override fun onInterrupt() {
        Log.w(TAG, "WifiAccessibilityHelperService interrupted")
        pendingTargetState = TARGET_STATE_NONE
    }

    fun getForegroundAppInfo(context: Context = this): Pair<String, String> =
        Companion.getForegroundAppInfo(context)

    fun closeCurrentApp(context: Context = this): Boolean =
        Companion.closeCurrentApp(context)

    fun lockScreen(context: Context = this): Boolean =
        Companion.lockScreen(context)

    fun checkAndInterceptPackage(pkg: String): AppInterceptionResult {
        if (pkg.isBlank()) return AppInterceptionResult.None

        val manager = AppLimitsManager.getInstance(this)
        val pauseState = manager.getPauseModeState()
        val isPauseActive = pauseState.isCurrentlyActive(manager.currentTimeMillis())

        // Check active Pause Mode BEFORE any InstalledAppsManager.isAllowedExcludedApp() exemption:
        // only strictly essential packages (own app, launcher, transient overlays, Settings [PIN-protected],
        // and dialer/phone/emergency/contacts) are exempt during Pause Mode. Spotify is NOT exempt.
        if (isPauseActive) {
            if (ForegroundAppTracker.isTransientOverlayPackage(pkg)) {
                return AppInterceptionResult.None
            }
            if (isEssentialPauseExemptPackage(this, pkg)) {
                manager.onSystemOrLauncherActive(null)
                return AppInterceptionResult.None
            }
            val appLabel = getAppLabel(pkg)
            val result = manager.onPackageChanged(pkg, appLabel)
            handleInterceptionResult(pkg, appLabel, result)
            return result
        }

        // Always check blacklist first! Ensure com.google.android.googlequicksearchbox
        // or any blacklisted package is intercepted immediately.
        val isBlacklisted = manager.getRules().blacklistedPackages.contains(pkg)
        if (isBlacklisted) {
            val appLabel = getAppLabel(pkg)
            val result = manager.onPackageChanged(pkg, appLabel)
            if (result is AppInterceptionResult.BlockedBlacklist) {
                Log.w(TAG, "Blocking blacklisted app: $pkg ($appLabel)")
                performGlobalAction(GLOBAL_ACTION_HOME)
                showInterceptionToast(getString(R.string.app_blocked_toast, appLabel))
                return result
            }
        }

        // Do not wipe activeCategoryId when a transient overlay (SystemUI, IME, GMS, permissions) appears
        if (ForegroundAppTracker.isTransientOverlayPackage(pkg)) {
            return AppInterceptionResult.None
        }

        // Ignore launcher and our own child app (pauses active category timer)
        if (isLauncherPackage(this, pkg) || pkg == packageName) {
            AppLimitsManager.getInstance(this).onSystemOrLauncherActive(pkg)
            return AppInterceptionResult.None
        }

        val appLabel = getAppLabel(pkg)
        val result = manager.onPackageChanged(pkg, appLabel)
        handleInterceptionResult(pkg, appLabel, result)
        return result
    }

    private fun handleInterceptionResult(pkg: String, appLabel: String, result: AppInterceptionResult) {
        when (result) {
            is AppInterceptionResult.BlockedPauseMode -> {
                Log.w(TAG, "Blocking app during Pause Mode (${result.label}): $pkg ($appLabel)")
                performGlobalAction(GLOBAL_ACTION_HOME)
                showInterceptionToast(
                    getString(R.string.pause_mode_blocked_toast, result.label, result.remainingMinutes)
                )
            }
            is AppInterceptionResult.BlockedBlacklist -> {
                Log.w(TAG, "Blocking blacklisted app: $pkg ($appLabel)")
                performGlobalAction(GLOBAL_ACTION_HOME)
                showInterceptionToast(getString(R.string.app_blocked_toast, appLabel))
            }
            is AppInterceptionResult.BlockedAppLimit -> {
                Log.w(TAG, "Blocking app-limited app: $pkg ($appLabel) - Cap: ${result.appLimitMinutes}m")
                performGlobalAction(GLOBAL_ACTION_HOME)
                showInterceptionToast(getString(R.string.app_limit_toast, result.appName, result.appLimitMinutes))
            }
            is AppInterceptionResult.BlockedCategoryLimit -> {
                Log.w(TAG, "Blocking category-limited app: $pkg ($appLabel) - Category: ${result.categoryName}")
                performGlobalAction(GLOBAL_ACTION_HOME)
                showInterceptionToast(getString(R.string.category_limit_toast, result.categoryName))
            }
            is AppInterceptionResult.BlockedOutsideTimeWindow -> {
                Log.w(TAG, "Blocking app outside time window: $pkg ($appLabel) - Category: ${result.categoryName} (${result.allowedWindow})")
                performGlobalAction(GLOBAL_ACTION_HOME)
                showInterceptionToast(
                    getString(R.string.category_outside_window_toast, result.categoryName, result.allowedWindow)
                )
            }
            is AppInterceptionResult.Allowed -> {
                Log.d(TAG, "App allowed: $pkg (activeCategory=${result.activeCategoryId})")
            }
            AppInterceptionResult.None -> {}
        }
    }

    private fun isBlockedResult(result: AppInterceptionResult): Boolean =
        result is AppInterceptionResult.BlockedPauseMode ||
            result is AppInterceptionResult.BlockedBlacklist ||
            result is AppInterceptionResult.BlockedCategoryLimit ||
            result is AppInterceptionResult.BlockedAppLimit ||
            result is AppInterceptionResult.BlockedOutsideTimeWindow

    private fun evaluateBedtimeActivity(
        pkg: String?,
        isScreenInteractive: Boolean,
        forceExempt: Boolean = false
    ) {
        try {
            val isExempt = forceExempt ||
                pkg.isNullOrBlank() ||
                pkg == packageName ||
                ForegroundAppTracker.isTransientOverlayPackage(pkg) ||
                isLauncherPackage(this, pkg)
            val label = if (!isExempt && !pkg.isNullOrBlank()) getAppLabel(pkg) else null
            BedtimeAlertManager.getInstance(applicationContext).evaluateActivity(
                packageName = pkg,
                appName = label,
                isScreenInteractive = isScreenInteractive,
                isExemptOwnOrSystem = isExempt
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Error evaluating bedtime activity alert", t)
        }
    }

    private fun getAppLabel(pkg: String): String {
        return try {
            val pm = packageManager
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(pkg, 0)
            }
            val label = pm.getApplicationLabel(appInfo).toString()
            if (label.isNotBlank()) label else pkg
        } catch (e: Exception) {
            pkg
        }
    }

    private fun showInterceptionToast(message: String) {
        val now = System.currentTimeMillis()
        if (shouldSuppressDuplicateToast(now, lastToastTime, lastToastMessage, message)) {
            return
        }
        lastToastTime = now
        lastToastMessage = message

        Handler(Looper.getMainLooper()).post {
            try {
                Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to display toast: $message", e)
            }
        }
    }

    private fun startLimitsTicker() {
        tickerHandler.removeCallbacks(tickerRunnable)
        tickerHandler.postDelayed(tickerRunnable, 1000L)
    }

    private fun stopLimitsTicker() {
        tickerHandler.removeCallbacks(tickerRunnable)
    }

    /**
     * Resolves the live foreground app package using interactive `TYPE_APPLICATION` windows,
     * `rootInActiveWindow`, and `UsageStatsManager` fallback while filtering out transient overlays.
     */
    internal fun resolveLiveForegroundPackage(): String? {
        val windowCandidates = try {
            windows?.mapNotNull { window ->
                if (window.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                    val pkg = try {
                        window.root?.packageName?.toString()
                    } catch (_: Throwable) {
                        null
                    }
                    if (!pkg.isNullOrBlank()) {
                        ForegroundWindowCandidate(
                            packageName = pkg,
                            isActive = window.isActive,
                            isFocused = window.isFocused
                        )
                    } else {
                        null
                    }
                } else {
                    null
                }
            } ?: emptyList()
        } catch (t: Throwable) {
            Log.w(TAG, "Error reading accessibility windows", t)
            emptyList()
        }

        val rootWindowPkg = try {
            rootInActiveWindow?.packageName?.toString()
        } catch (_: Throwable) {
            null
        }

        val isLauncherCheck: (String) -> Boolean = { pkg -> isLauncherPackage(this, pkg) }
        val fromWindowsOrRoot = ForegroundAppTracker.resolveEffectiveForegroundPackage(
            windowCandidates = windowCandidates,
            rootWindowPkg = rootWindowPkg,
            usageStatsPkg = null,
            ownPackageName = packageName,
            isLauncher = isLauncherCheck
        )
        if (!fromWindowsOrRoot.isNullOrBlank()) {
            return fromWindowsOrRoot
        }

        val usageStatsPkg = resolveForegroundFromUsageStats()
        return ForegroundAppTracker.resolveEffectiveForegroundPackage(
            windowCandidates = windowCandidates,
            rootWindowPkg = rootWindowPkg,
            usageStatsPkg = usageStatsPkg,
            ownPackageName = packageName,
            isLauncher = isLauncherCheck
        )
    }

    private fun resolveForegroundFromUsageStats(): String? {
        return try {
            val usm = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return null
            val now = System.currentTimeMillis()
            val events = usm.queryEvents(now - 120_000L, now)
            val snapshots = mutableListOf<UsageEventSnapshot>()
            val event = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val pkg = event.packageName
                if (!pkg.isNullOrBlank() &&
                    (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED ||
                        event.eventType == UsageEvents.Event.ACTIVITY_PAUSED ||
                        event.eventType == UsageEvents.Event.ACTIVITY_STOPPED)
                ) {
                    snapshots.add(UsageEventSnapshot(pkg, event.eventType, event.timeStamp))
                }
            }
            val isLauncherCheck: (String) -> Boolean = { isLauncherPackage(this, it) }
            val fromEvents = ForegroundAppTracker.extractLatestForegroundFromUsageEvents(
                events = snapshots,
                ownPackageName = packageName,
                isLauncher = isLauncherCheck
            )
            if (!fromEvents.isNullOrBlank()) return fromEvents
            if (!shouldAllowUsageStatsFallback(snapshots)) return null

            val windowStartMs = now - 15_000L
            val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_BEST, windowStartMs, now)
                ?.map { UsageStatsCandidate(it.packageName, it.lastTimeUsed) }
                ?: emptyList()
            selectRecentUsageStatsPackage(
                candidates = stats,
                windowStartMs = windowStartMs,
                ownPackageName = packageName,
                isLauncher = isLauncherCheck
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Failed resolving foreground package from UsageStatsManager", t)
            null
        }
    }

    private fun persistAppLimits(manager: AppLimitsManager) {
        try {
            val prefs = getSharedPreferences(AppLimitsManager.PREFS_NAME, Context.MODE_PRIVATE)
            manager.saveToPreferences(prefs)
        } catch (e: Exception) {
            Log.e(TAG, "Error during periodic limits persistence", e)
        }
    }

    private fun syncRepositoryAndWidget(manager: AppLimitsManager) {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                FamilyTimeRepository(applicationContext).syncFamilyTimeFromAppLimits(manager)
                FamilyBuddyWidget().updateAll(applicationContext)
            } catch (e: Exception) {
                Log.w(TAG, "Error syncing FamilyTimeRepository / widget on tick", e)
            }
        }
    }

    private fun onLimitsTimerTick() {
        try {
            val nowElapsed = SystemClock.elapsedRealtime()
            if (!shouldProcessLimitsTick(nowElapsed, lastLimitsTickElapsedMs)) {
                return
            }
            lastLimitsTickElapsedMs = nowElapsed

            tickerCounter++
            val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
            val isPowerInteractive = powerManager?.isInteractive ?: true
            val keyguardLocked = isKeyguardLocked(this)
            val isEffectivelyInteractive = evaluateTickInteractivity(isPowerInteractive, keyguardLocked)
            val manager = AppLimitsManager.getInstance(this)

            val resolvedPkg = if (isEffectivelyInteractive) resolveLiveForegroundPackage() else null
            val decision = evaluateLimitsTickState(isPowerInteractive, keyguardLocked, resolvedPkg)

            if (!isEffectivelyInteractive) {
                evaluateBedtimeActivity(null, isScreenInteractive = false)
            } else if (decision.shouldClearActiveCategory) {
                evaluateBedtimeActivity(resolvedPkg, isScreenInteractive = true, forceExempt = true)
            } else {
                evaluateBedtimeActivity(decision.foregroundPackage, isScreenInteractive = true)
            }

            if (decision.shouldClearActiveCategory) {
                manager.onSystemOrLauncherActive(null)
            } else {
                val fgPkg = decision.foregroundPackage!!
                if (!ForegroundAppTracker.isTransientOverlayPackage(fgPkg)) {
                    latestPackageName = fgPkg
                }
                if (fgPkg != manager.activePackageName || manager.activeCategoryId == null) {
                    val preInterception = checkAndInterceptPackage(fgPkg)
                    if (isBlockedResult(preInterception)) {
                        persistAppLimits(manager)
                        syncRepositoryAndWidget(manager)
                        return
                    }
                }
            }

            val activeCatBeforeTick = manager.activeCategoryId
            val result = manager.onTick(decision.shouldTickActive)
            val hitLimit = result is AppInterceptionResult.BlockedPauseMode ||
                result is AppInterceptionResult.BlockedAppLimit ||
                result is AppInterceptionResult.BlockedCategoryLimit ||
                result is AppInterceptionResult.BlockedOutsideTimeWindow

            when (result) {
                is AppInterceptionResult.BlockedPauseMode -> {
                    Log.i(TAG, "Pause Mode (${result.label}) active during foreground usage; returning to Home")
                    performGlobalAction(GLOBAL_ACTION_HOME)
                    showInterceptionToast(
                        getString(R.string.pause_mode_blocked_toast, result.label, result.remainingMinutes)
                    )
                }
                is AppInterceptionResult.BlockedAppLimit -> {
                    Log.i(TAG, "Per-app limit reached during active foreground usage for ${result.appName} (${result.appLimitMinutes}m)")
                    performGlobalAction(GLOBAL_ACTION_HOME)
                    showInterceptionToast(getString(R.string.app_limit_toast, result.appName, result.appLimitMinutes))
                }
                is AppInterceptionResult.BlockedCategoryLimit -> {
                    Log.i(TAG, "Limit reached during active foreground usage for category ${result.categoryName}")
                    performGlobalAction(GLOBAL_ACTION_HOME)
                    showInterceptionToast(getString(R.string.category_limit_toast, result.categoryName))
                }
                is AppInterceptionResult.BlockedOutsideTimeWindow -> {
                    Log.i(TAG, "Category ${result.categoryName} exited allowed time window (${result.allowedWindow}) during active usage")
                    performGlobalAction(GLOBAL_ACTION_HOME)
                    showInterceptionToast(
                        getString(R.string.category_outside_window_toast, result.categoryName, result.allowedWindow)
                    )
                }
                else -> {}
            }

            if (hitLimit || tickerCounter % 15L == 0L) {
                persistAppLimits(manager)
            }

            val catToSync = manager.activeCategoryId ?: activeCatBeforeTick
            val catUsageSeconds = catToSync?.let { manager.getCategoryUsageSeconds(it) } ?: 0L
            if (shouldSyncOnLimitsTick(hitLimit, catToSync, decision.shouldTickActive, catUsageSeconds, tickerCounter)) {
                syncRepositoryAndWidget(manager)
            }

            if (tickerCounter % 15L == 0L) {
                checkAndEnforceBedtimeWifi(forceToggleAttempt = false)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Error in onLimitsTimerTick", t)
        }
    }

    private fun checkAndEnforceBedtimeWifi(forceToggleAttempt: Boolean) {
        val now = System.currentTimeMillis()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val appContext = applicationContext
                val repository = FamilyTimeRepository(appContext)
                val schedule = repository.bedtimeSchedule.first()
                val state = BedtimeEnforcementStore.load(appContext)
                val isWifiOn = isWifiEnabled(appContext)
                val canShowPanel = isScreenInteractive(appContext) && !isKeyguardLocked(appContext)

                val decision = BedtimeWifiPolicy.evaluatePeriodicEnforcement(
                    schedule = schedule,
                    currentState = state,
                    isWifiCurrentlyOn = isWifiOn,
                    canShowWifiPanel = canShowPanel,
                    nowMillis = now
                ) ?: return@launch

                BedtimeEnforcementStore.save(appContext, decision.updatedEnforcementState)
                repository.updateBedtimeSchedule(decision.updatedSchedule)

                if (decision.wifiAction != WifiAction.NONE) {
                    val elapsedSinceAttempt = now - lastPeriodicWifiToggleAttemptMs
                    if (forceToggleAttempt || elapsedSinceAttempt >= 20_000L) {
                        lastPeriodicWifiToggleAttemptMs = now
                        requestToggle(appContext, turnOn = decision.wifiAction == WifiAction.TURN_ON)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error in periodic bedtime Wi-Fi enforcement", e)
            }
        }
    }

    private fun handleMessagingAccessibilityEvent(event: AccessibilityEvent, pkg: String) {
        try {
            // Track text being composed in EditText
            if (event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) {
                val enteredText = event.text.joinToString(" ").trim()
                if (enteredText.isNotEmpty()) {
                    lastComposedChatText = enteredText
                    lastComposedChatPackage = pkg
                    lastComposedChatTime = System.currentTimeMillis()
                }
            }

            // Also check current active EditText if text is blank but user is interacting
            if (lastComposedChatText.isNullOrBlank() && event.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED) {
                rootInActiveWindow?.let { root ->
                    val editNode = searchNode(root) { node ->
                        node.className?.toString()?.contains("EditText", ignoreCase = true) == true &&
                                !node.text.isNullOrBlank()
                    }
                    editNode?.text?.toString()?.trim()?.let {
                        if (it.isNotEmpty()) {
                            lastComposedChatText = it
                            lastComposedChatPackage = pkg
                            lastComposedChatTime = System.currentTimeMillis()
                        }
                    }
                }
            }

            // Check if Send button was clicked
            if (isSendAction(event)) {
                val textToSend = lastComposedChatText
                val recentTime = System.currentTimeMillis() - lastComposedChatTime < 15_000L
                if (!textToSend.isNullOrBlank() && recentTime) {
                    val root = rootInActiveWindow
                    val chatTitle = findConversationTitle(root) ?: getString(R.string.chat_active_default_title)
                    val appName = ChatNotificationListenerService.getFriendlyAppName(pkg)
                    val recordId = "chat_out_${pkg}_${System.currentTimeMillis()}_${(textToSend.hashCode() and 0x7FFFFFFF)}"

                    val record = ChatMessageRecord(
                        id = recordId,
                        appPackage = pkg,
                        appName = appName,
                        senderOrChat = chatTitle,
                        text = textToSend,
                        isOutgoing = true,
                        timestamp = System.currentTimeMillis()
                    )

                    Log.d(TAG, "Captured outgoing chat message in $appName to $chatTitle: ${textToSend.take(30)}...")
                    CommunicationDatabaseHelper.getInstance(applicationContext).insertChatMessage(record)
                    lastComposedChatText = null
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error handling messaging accessibility event: ${e.message}", e)
        }
    }

    private fun isSendAction(event: AccessibilityEvent): Boolean {
        val source = try { event.source } catch (_: Exception) { null }
        return isSendActionFields(
            eventType = event.eventType,
            contentDescription = event.contentDescription?.toString(),
            eventTexts = event.text.map { it.toString() },
            viewIdResourceName = source?.viewIdResourceName
        )
    }

    private fun findConversationTitle(root: AccessibilityNodeInfo?): String? {
        if (root == null) return null
        val found = searchNode(root) { node ->
            val resId = node.viewIdResourceName?.lowercase() ?: ""
            val isHeader = resId.contains("conversation_title") ||
                    resId.contains("toolbar") ||
                    resId.contains("action_bar_title") ||
                    resId.contains("contact_name") ||
                    resId.contains("chat_title")
            isHeader && !node.text.isNullOrBlank()
        }
        return found?.text?.toString()?.trim()
    }

    internal data class LimitsTickDecision(
        val shouldTickActive: Boolean,
        val shouldClearActiveCategory: Boolean,
        val foregroundPackage: String?
    )

    internal data class UsageStatsCandidate(
        val packageName: String?,
        val lastTimeUsed: Long
    )

    companion object {
        private const val TAG = "WifiAccessibility"

        @Volatile
        var instance: WifiAccessibilityHelperService? = null

        private val _isConnectedFlow = MutableStateFlow(false)
        val isConnectedFlow: StateFlow<Boolean> = _isConnectedFlow.asStateFlow()

        @Volatile
        var latestPackageName: String? = null

        @Volatile
        var childToken: String? = null

        @Volatile
        private var parentUnlockExpiryTime: Long = 0L

        fun isParentUnlocked(): Boolean {
            return System.currentTimeMillis() < parentUnlockExpiryTime
        }

        fun unlockAntiTamper(durationMillis: Long = 3 * 60 * 1000L) {
            parentUnlockExpiryTime = System.currentTimeMillis() + durationMillis
            try {
                Log.i(TAG, "Anti-tamper temporarily unlocked for ${durationMillis / 1000}s")
            } catch (_: Throwable) {
            }
        }

        fun lockAntiTamper() {
            parentUnlockExpiryTime = 0L
            try {
                Log.i(TAG, "Anti-tamper locked")
            } catch (_: Throwable) {
            }
        }

        internal const val TOAST_DEDUP_WINDOW_MS = 1500L
        internal const val PENDING_WIFI_TOGGLE_TIMEOUT_MS = 15_000L
        internal const val MIN_LIMITS_TICK_INTERVAL_MS = 900L

        @Volatile
        internal var lastLimitsTickElapsedMs: Long = -1L

        /**
         * Guards against duplicate or zombie accessibility timer ticks firing faster than [minIntervalMs].
         */
        internal fun shouldProcessLimitsTick(
            nowElapsedMs: Long,
            lastTickElapsedMs: Long,
            minIntervalMs: Long = MIN_LIMITS_TICK_INTERVAL_MS
        ): Boolean = lastTickElapsedMs < 0L || (nowElapsedMs - lastTickElapsedMs) >= minIntervalMs

        /**
         * Returns true only when the screen is interactive AND the keyguard/lock screen is unlocked.
         */
        internal fun evaluateTickInteractivity(
            isPowerInteractive: Boolean,
            isKeyguardLocked: Boolean
        ): Boolean = isPowerInteractive && !isKeyguardLocked

        /**
         * Decides whether a limits timer tick should accumulate usage or pause/clear active category tracking.
         */
        internal fun evaluateLimitsTickState(
            isPowerInteractive: Boolean,
            isKeyguardLocked: Boolean,
            resolvedForegroundPackage: String?
        ): LimitsTickDecision {
            if (!evaluateTickInteractivity(isPowerInteractive, isKeyguardLocked)) {
                return LimitsTickDecision(
                    shouldTickActive = false,
                    shouldClearActiveCategory = true,
                    foregroundPackage = null
                )
            }
            val cleanPkg = resolvedForegroundPackage?.trim()?.takeIf { it.isNotBlank() }
            if (cleanPkg == null) {
                return LimitsTickDecision(
                    shouldTickActive = false,
                    shouldClearActiveCategory = true,
                    foregroundPackage = null
                )
            }
            return LimitsTickDecision(
                shouldTickActive = true,
                shouldClearActiveCategory = false,
                foregroundPackage = cleanPkg
            )
        }

        /**
         * Only permits `queryUsageStats` fallback when recent `UsageEvents` had no non-transient lifecycle
         * events (meaning UsageEvents didn't already observe the foreground app pause or stop).
         */
        internal fun shouldAllowUsageStatsFallback(events: List<UsageEventSnapshot>): Boolean =
            events.none { it.packageName.isNotBlank() && !ForegroundAppTracker.isTransientOverlayPackage(it.packageName) }

        /**
         * Selects the most recently used non-transient, non-launcher, non-own package strictly within
         * `[windowStartMs, now]` from `UsageStatsManager.queryUsageStats` candidates.
         */
        internal fun selectRecentUsageStatsPackage(
            candidates: List<UsageStatsCandidate>,
            windowStartMs: Long,
            ownPackageName: String,
            isLauncher: (String) -> Boolean
        ): String? {
            return candidates
                .asSequence()
                .mapNotNull { candidate ->
                    val pkg = candidate.packageName?.trim()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    if (candidate.lastTimeUsed <= 0L || candidate.lastTimeUsed < windowStartMs) return@mapNotNull null
                    if (ForegroundAppTracker.isTransientOverlayPackage(pkg)) return@mapNotNull null
                    if (pkg == ownPackageName || isLauncher(pkg)) return@mapNotNull null
                    pkg to candidate.lastTimeUsed
                }
                .maxByOrNull { it.second }
                ?.first
        }

        internal fun isSendActionFields(
            eventType: Int,
            contentDescription: String?,
            eventTexts: List<String>,
            viewIdResourceName: String?
        ): Boolean {
            if (eventType != AccessibilityEvent.TYPE_VIEW_CLICKED) return false
            val desc = contentDescription?.lowercase() ?: ""
            val text = eventTexts.joinToString(" ").lowercase()
            val isSendDesc = desc.contains("send") || desc.contains("senden") ||
                text.contains("send") || text.contains("senden")
            if (isSendDesc) return true

            val resId = viewIdResourceName?.lowercase() ?: ""
            return resId.contains("send")
        }

        internal fun isLauncherPackageName(
            packageName: String,
            resolvedHomePackageName: String? = null
        ): Boolean {
            if (packageName.isBlank()) return false
            if (packageName == com.familylink.buddy.child.data.InstalledAppsManager.GOOGLE_SEARCH_PACKAGE) {
                return false
            }
            if (packageName.contains("launcher", ignoreCase = true) ||
                packageName.contains("nexuslauncher", ignoreCase = true) ||
                packageName.contains("trebuchet", ignoreCase = true) ||
                packageName.contains("quickstep", ignoreCase = true)
            ) {
                return true
            }
            return resolvedHomePackageName == packageName
        }

        internal fun shouldSyncOnLimitsTick(
            hitLimit: Boolean,
            activeCategoryId: String?,
            isInteractive: Boolean,
            categoryUsageSeconds: Long,
            tickerCounter: Long
        ): Boolean {
            val crossedMinuteBoundary = activeCategoryId != null &&
                isInteractive &&
                (categoryUsageSeconds % 60L == 0L)
            return hitLimit || crossedMinuteBoundary || (activeCategoryId != null && tickerCounter % 30L == 0L)
        }

        internal fun shouldSuppressDuplicateToast(
            nowMs: Long,
            lastToastTimeMs: Long,
            lastToastMessage: String?,
            newMessage: String
        ): Boolean {
            return (nowMs - lastToastTimeMs) < TOAST_DEDUP_WINDOW_MS && lastToastMessage == newMessage
        }

        internal fun isPendingWifiToggleExpired(
            nowMs: Long,
            pendingRequestTimestampMs: Long
        ): Boolean {
            return (nowMs - pendingRequestTimestampMs) > PENDING_WIFI_TOGGLE_TIMEOUT_MS
        }

        fun updateAppRules(context: Context, rules: AppRules) {
            val manager = AppLimitsManager.getInstance(context)
            manager.updateRules(rules)
            try {
                val prefs = context.getSharedPreferences(AppLimitsManager.PREFS_NAME, Context.MODE_PRIVATE)
                manager.saveToPreferences(prefs)
            } catch (e: Exception) {
                Log.e(TAG, "Error saving rules to preferences", e)
            }

            // Immediately check current foreground app
            checkAndInterceptForeground(context)
        }

        fun checkAndInterceptForeground(@Suppress("UNUSED_PARAMETER") context: Context? = null) {
            val service = instance
            if (service != null) {
                val currentPkg = service.resolveLiveForegroundPackage()
                    ?: latestPackageName?.takeUnless { ForegroundAppTracker.isTransientOverlayPackage(it) }
                if (!currentPkg.isNullOrBlank()) {
                    service.checkAndInterceptPackage(currentPkg)
                }
            }
        }

        fun addBonusMinutes(context: Context, categoryId: String, extraMinutes: Int) {
            val manager = AppLimitsManager.getInstance(context)
            manager.addBonusMinutes(categoryId, extraMinutes)
            try {
                val prefs = context.getSharedPreferences(AppLimitsManager.PREFS_NAME, Context.MODE_PRIVATE)
                manager.saveToPreferences(prefs)
            } catch (e: Exception) {
                Log.e(TAG, "Error saving bonus minutes to preferences", e)
            }

            checkAndInterceptForeground(context)
        }

        fun adjustGlobalTimeBankDelta(context: Context, deltaMinutes: Int) {
            val manager = AppLimitsManager.getInstance(context)
            manager.adjustGlobalTimeBankDelta(deltaMinutes)
            try {
                val prefs = context.getSharedPreferences(AppLimitsManager.PREFS_NAME, Context.MODE_PRIVATE)
                manager.saveToPreferences(prefs)
            } catch (e: Exception) {
                Log.e(TAG, "Error saving global Time Bank delta to preferences", e)
            }

            checkAndInterceptForeground(context)
        }

        /**
         * Returns `true` ONLY for packages that remain strictly essential during Pause Mode:
         * own app, launcher, transient system overlays, Settings (still Parent-PIN guarded),
         * and phone/dialer/emergency/telecom/contacts.
         * Explicitly does NOT exempt Spotify or entertainment apps!
         */
        fun isEssentialPauseExemptPackage(context: Context, packageName: String): Boolean {
            val defaultDialer = try {
                val tm = context.getSystemService(Context.TELECOM_SERVICE) as? android.telecom.TelecomManager
                tm?.defaultDialerPackage
            } catch (_: Exception) {
                null
            }
            return isEssentialPauseExemptPackage(
                packageName = packageName,
                ownPackageName = context.packageName,
                isLauncher = isLauncherPackage(context, packageName),
                defaultDialerPackage = defaultDialer
            )
        }

        internal fun isEssentialPauseExemptPackage(
            packageName: String,
            ownPackageName: String?,
            isLauncher: Boolean = isLauncherPackageName(packageName),
            defaultDialerPackage: String? = null
        ): Boolean {
            if (packageName.isBlank()) return true
            if (ownPackageName != null && packageName.equals(ownPackageName, ignoreCase = true)) return true
            if (isLauncher) return true
            if (ForegroundAppTracker.isTransientOverlayPackage(packageName)) return true
            if (AntiTamperDetector.isSettingsApp(packageName)) return true
            if (!defaultDialerPackage.isNullOrBlank() && packageName.equals(defaultDialerPackage, ignoreCase = true)) {
                return true
            }
            val lower = packageName.lowercase(java.util.Locale.US)
            if (lower == "com.android.phone") return true
            if (lower.contains("dialer") ||
                lower.contains("telecom") ||
                lower.contains("emergency") ||
                lower.contains("contacts") ||
                lower.contains("incallui")
            ) {
                return true
            }
            return false
        }

        fun activatePauseMode(
            context: Context,
            durationMinutes: Int,
            label: String,
            preset: String,
            allowLearningApps: Boolean,
            stopAudio: Boolean = true
        ): PauseModeState {
            val appContext = context.applicationContext ?: context
            val manager = AppLimitsManager.getInstance(appContext)
            val prefs = appContext.getSharedPreferences(AppLimitsManager.PREFS_NAME, Context.MODE_PRIVATE)
            val state = manager.activatePauseMode(
                durationMinutes = durationMinutes,
                label = label,
                preset = preset,
                allowLearningApps = allowLearningApps,
                prefs = prefs
            )
            if (stopAudio && state.isCurrentlyActive(manager.currentTimeMillis())) {
                try {
                    AudioPlaybackManager.stopPlayback(appContext)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed stopping audio during Pause Mode activation", e)
                }
            }
            checkAndInterceptForeground(appContext)
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    FamilyBuddyWidget().updateAll(appContext)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed updating widget on Pause Mode activation", e)
                }
            }
            return state
        }

        fun resumePauseMode(context: Context): PauseModeState {
            val appContext = context.applicationContext ?: context
            val manager = AppLimitsManager.getInstance(appContext)
            val prefs = appContext.getSharedPreferences(AppLimitsManager.PREFS_NAME, Context.MODE_PRIVATE)
            val state = manager.clearPauseMode(prefs)
            checkAndInterceptForeground(appContext)
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    FamilyBuddyWidget().updateAll(appContext)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed updating widget on Pause Mode resume", e)
                }
            }
            return state
        }

        const val TARGET_STATE_NONE = WifiSwitchNodeMatcher.TARGET_STATE_NONE
        const val TARGET_STATE_OFF = WifiSwitchNodeMatcher.TARGET_STATE_OFF
        const val TARGET_STATE_ON = WifiSwitchNodeMatcher.TARGET_STATE_ON

        @Volatile
        var pendingTargetState: Int = TARGET_STATE_NONE

        @Volatile
        var pendingRequestTimestamp: Long = 0L

        @Volatile
        private var lastPeriodicWifiToggleAttemptMs: Long = 0L

        /**
         * Detects the currently active foreground application's label and package name.
         */
        fun getForegroundAppInfo(context: Context): Pair<String, String> {
            val service = instance
            val rawPackage = service?.resolveLiveForegroundPackage()
                ?.takeIf { it.isNotBlank() }
                ?: service?.rootInActiveWindow?.packageName?.toString()?.takeIf {
                    it.isNotBlank() && !ForegroundAppTracker.isTransientOverlayPackage(it)
                }
                ?: latestPackageName?.takeIf {
                    it.isNotBlank() && !ForegroundAppTracker.isTransientOverlayPackage(it)
                }
                ?: context.packageName

            val pm = context.packageManager

            if (isLauncherPackage(context, rawPackage)) {
                return Pair(context.getString(R.string.label_home_screen), rawPackage)
            }
            if (rawPackage == context.packageName) {
                return Pair("FamilyLink Buddy", rawPackage)
            }

            val label = try {
                val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getApplicationInfo(rawPackage, PackageManager.ApplicationInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getApplicationInfo(rawPackage, 0)
                }
                pm.getApplicationLabel(appInfo).toString()
            } catch (e: Exception) {
                when {
                    rawPackage.contains("launcher", ignoreCase = true) ||
                    rawPackage.contains("nexuslauncher", ignoreCase = true) ||
                    rawPackage.contains("trebuchet", ignoreCase = true) ||
                    rawPackage.contains("quickstep", ignoreCase = true) -> context.getString(R.string.label_home_screen)
                    rawPackage.contains("systemui", ignoreCase = true) -> context.getString(R.string.label_system_ui)
                    rawPackage == context.packageName -> "FamilyLink Buddy"
                    else -> rawPackage
                }
            }

            val finalLabel = if (label.isNotBlank()) label else rawPackage
            return Pair(finalLabel, rawPackage)
        }

        fun isLauncherPackage(context: Context, packageName: String): Boolean {
            if (packageName.isBlank()) return false
            if (packageName == com.familylink.buddy.child.data.InstalledAppsManager.GOOGLE_SEARCH_PACKAGE) {
                return false
            }
            if (isLauncherPackageName(packageName)) {
                return true
            }
            val resolvedHome = try {
                val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                val resolveInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.packageManager.resolveActivity(
                        homeIntent,
                        PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
                    )
                } else {
                    @Suppress("DEPRECATION")
                    context.packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
                }
                resolveInfo?.activityInfo?.packageName
            } catch (e: Exception) {
                null
            }
            return isLauncherPackageName(packageName, resolvedHome)
        }

        /**
         * Closes the current open app by pressing HOME via accessibility action and Intent,
         * and displaying a notification/toast to the child.
         */
        fun closeCurrentApp(context: Context): Boolean {
            var executed = false
            val service = instance
            if (service != null) {
                val actionSuccess = service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                if (actionSuccess) {
                    executed = true
                }
            }

            try {
                val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(homeIntent)
                executed = true
            } catch (e: Exception) {
                Log.e(TAG, "Failed to dispatch home intent fallback in closeCurrentApp", e)
            }

            try {
                Handler(Looper.getMainLooper()).post {
                    try {
                        Toast.makeText(
                            context.applicationContext,
                            context.getString(R.string.toast_app_closed_by_parent),
                            Toast.LENGTH_SHORT
                        ).show()
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to display toast notification", e)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to post toast to main looper", e)
            }

            return executed
        }

        /**
         * Locks the screen / turns off the display using AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN
         * and displays a toast notification to the child.
         */
        fun lockScreen(context: Context): Boolean {
            var executed = false
            val service = instance
            if (service != null) {
                val actionSuccess = service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                if (actionSuccess) {
                    executed = true
                    Log.i(TAG, "GLOBAL_ACTION_LOCK_SCREEN executed successfully")
                } else {
                    Log.w(TAG, "performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) returned false")
                }
            } else {
                Log.w(TAG, "lockScreen: AccessibilityService instance is null")
            }

            try {
                Handler(Looper.getMainLooper()).post {
                    try {
                        Toast.makeText(
                            context.applicationContext,
                            context.getString(R.string.toast_screen_locked_by_parent),
                            Toast.LENGTH_SHORT
                        ).show()
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to display lock screen toast notification", e)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to post lock screen toast to main looper", e)
            }

            return executed
        }

        /**
         * Returns `true` ONLY when Android reports a display state that is definitively
         * off or dozing (`STATE_OFF`, `STATE_DOZE`, `STATE_DOZE_SUSPEND`). Ambiguous or
         * active states such as `STATE_ON`, `STATE_ON_SUSPEND`, `STATE_VR`, `STATE_UNKNOWN`,
         * or `null` return `false` to prevent false-positive sleep rejections.
         */
        fun isDisplayStateDefinitivelyOff(displayState: Int?): Boolean {
            return displayState == Display.STATE_OFF ||
                displayState == Display.STATE_DOZE ||
                displayState == Display.STATE_DOZE_SUSPEND
        }

        /**
         * Returns `true` only when BOTH PowerManager reports non-interactive AND the default
         * display reports a definitively off/dozing state.
         */
        fun isScreenDefinitivelyOff(
            screenInteractive: Boolean,
            displayState: Int?
        ): Boolean {
            return !screenInteractive && isDisplayStateDefinitivelyOff(displayState)
        }

        /**
         * Determines whether a failed `takeScreenshot` call should be retried once after a short delay.
         */
        fun shouldRetryScreenshotError(
            errorCode: Int,
            attempt: Int,
            screenDefinitivelyOff: Boolean,
            keyguardLocked: Boolean
        ): Boolean {
            return errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR &&
                attempt == 0 &&
                !screenDefinitivelyOff &&
                !keyguardLocked
        }

        /**
         * Maps Android AccessibilityService screenshot failure error codes to descriptive messages.
         */
        fun describeScreenshotFailure(
            errorCode: Int,
            context: Context? = null,
            screenDefinitivelyOff: Boolean = false,
            keyguardLocked: Boolean = false
        ): String {
            return when (errorCode) {
                AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR ->
                    when {
                        screenDefinitivelyOff ->
                            context?.getString(R.string.err_screenshot_screen_off)
                                ?: "Child tablet screen is off or asleep — display must be active to capture a screenshot"
                        keyguardLocked ->
                            context?.getString(R.string.err_screenshot_locked_or_secure, errorCode)
                                ?: "Tablet screen is locked or showing a protected view (errorCode=$errorCode)"
                        else ->
                            context?.getString(R.string.err_screenshot_internal, errorCode)
                                ?: "Screenshot internal system error (errorCode=$errorCode)"
                    }
                AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS ->
                    context?.getString(R.string.err_screenshot_no_access, errorCode)
                        ?: "Accessibility screenshot access denied (errorCode=$errorCode)"
                AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT ->
                    context?.getString(R.string.err_screenshot_rate_limited, errorCode)
                        ?: "Screenshot rate-limited, please try again (errorCode=$errorCode)"
                AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY ->
                    context?.getString(R.string.err_screenshot_invalid_display, errorCode)
                        ?: "Invalid display for screenshot (errorCode=$errorCode)"
                AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_WINDOW ->
                    context?.getString(R.string.err_screenshot_invalid_window, errorCode)
                        ?: "Invalid window for screenshot (errorCode=$errorCode)"
                AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW ->
                    context?.getString(R.string.err_screenshot_secure_window, errorCode)
                        ?: "Protected/secure screen cannot be captured (errorCode=$errorCode)"
                else ->
                    context?.getString(R.string.err_screenshot_unknown, errorCode)
                        ?: "Take screenshot failed (errorCode=$errorCode)"
            }
        }

        /**
         * Captures a screenshot using Android AccessibilityService API (API 30+).
         */
        fun captureScreenshot(
            context: Context? = null,
            callback: (base64Jpeg: String?, foregroundApp: String, foregroundPackage: String, error: String?) -> Unit
        ) {
            val service = instance
            if (service == null) {
                val unknownApp = context?.getString(R.string.unknown_app) ?: "Unbekannt"
                val notConnected = context?.getString(R.string.err_a11y_not_connected)
                    ?: "Accessibility Service is not connected"
                callback(null, unknownApp, "", notConnected)
                return
            }

            val resolvedContext = context ?: service
            val (foregroundApp, foregroundPackage) = try {
                getForegroundAppInfo(service)
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to resolve foreground app info before screenshot", t)
                Pair(resolvedContext.getString(R.string.unknown_app), "")
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fun attemptTakeScreenshot(attempt: Int) {
                    try {
                        service.takeScreenshot(
                            Display.DEFAULT_DISPLAY,
                            service.mainExecutor,
                            object : TakeScreenshotCallback {
                                override fun onSuccess(screenshotResult: ScreenshotResult) {
                                    CoroutineScope(Dispatchers.Default).launch {
                                        var hardwareBuffer: android.hardware.HardwareBuffer? = null
                                        var hardwareBitmap: Bitmap? = null
                                        var softwareBitmap: Bitmap? = null
                                        var finalBitmap: Bitmap? = null
                                        try {
                                            hardwareBuffer = screenshotResult.hardwareBuffer
                                            val colorSpace = screenshotResult.colorSpace
                                            hardwareBitmap = Bitmap.wrapHardwareBuffer(hardwareBuffer, colorSpace)
                                            if (hardwareBitmap == null) {
                                                callback(null, foregroundApp, foregroundPackage, resolvedContext.getString(R.string.err_screenshot_wrap_bitmap))
                                                return@launch
                                            }

                                            softwareBitmap = hardwareBitmap.copy(Bitmap.Config.ARGB_8888, false)
                                            try { hardwareBuffer.close() } catch (_: Throwable) {}
                                            hardwareBuffer = null
                                            try { hardwareBitmap.recycle() } catch (_: Throwable) {}
                                            hardwareBitmap = null

                                            if (softwareBitmap == null) {
                                                callback(null, foregroundApp, foregroundPackage, resolvedContext.getString(R.string.err_screenshot_copy_bitmap))
                                                return@launch
                                            }

                                            finalBitmap = if (softwareBitmap.width > 1280) {
                                                val ratio = 1280f / softwareBitmap.width
                                                val targetHeight = (softwareBitmap.height * ratio).toInt().coerceAtLeast(1)
                                                val scaled = Bitmap.createScaledBitmap(softwareBitmap, 1280, targetHeight, true)
                                                if (scaled != softwareBitmap) {
                                                    try { softwareBitmap.recycle() } catch (_: Throwable) {}
                                                }
                                                softwareBitmap = null
                                                scaled
                                            } else {
                                                val same = softwareBitmap
                                                softwareBitmap = null
                                                same
                                            }

                                            val outputStream = ByteArrayOutputStream()
                                            val compressed = finalBitmap.compress(Bitmap.CompressFormat.JPEG, 75, outputStream)
                                            try { finalBitmap.recycle() } catch (_: Throwable) {}
                                            finalBitmap = null

                                            if (!compressed) {
                                                callback(null, foregroundApp, foregroundPackage, resolvedContext.getString(R.string.err_screenshot_compress_jpeg))
                                                return@launch
                                            }

                                            val bytes = outputStream.toByteArray()
                                            val base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                                            callback(base64, foregroundApp, foregroundPackage, null)
                                        } catch (t: Throwable) {
                                            Log.e(TAG, "Error processing screenshot bitmap", t)
                                            callback(null, foregroundApp, foregroundPackage, resolvedContext.getString(R.string.err_screenshot_processing, t.message ?: ""))
                                        } finally {
                                            try { hardwareBuffer?.close() } catch (_: Throwable) {}
                                            try {
                                                if (hardwareBitmap != null && !hardwareBitmap.isRecycled) {
                                                    hardwareBitmap.recycle()
                                                }
                                            } catch (_: Throwable) {}
                                            try {
                                                if (softwareBitmap != null && !softwareBitmap.isRecycled) {
                                                    softwareBitmap.recycle()
                                                }
                                            } catch (_: Throwable) {}
                                            try {
                                                if (finalBitmap != null && !finalBitmap.isRecycled) {
                                                    finalBitmap.recycle()
                                                }
                                            } catch (_: Throwable) {}
                                        }
                                    }
                                }

                                override fun onFailure(errorCode: Int) {
                                    val nowInteractive = isScreenInteractive(resolvedContext)
                                    val nowDisplayState = getDefaultDisplayState(resolvedContext)
                                    val nowLocked = isKeyguardLocked(resolvedContext)
                                    val screenDefinitivelyOff = isScreenDefinitivelyOff(nowInteractive, nowDisplayState)
                                    if (shouldRetryScreenshotError(errorCode, attempt, screenDefinitivelyOff, nowLocked)) {
                                        Log.w(TAG, "takeScreenshot transient internal error (attempt 0, interactive=$nowInteractive, displayState=$nowDisplayState); retrying in 250ms")
                                        Handler(Looper.getMainLooper()).postDelayed(
                                            { attemptTakeScreenshot(1) },
                                            250L
                                        )
                                        return
                                    }
                                    val failureMessage = describeScreenshotFailure(
                                        errorCode,
                                        resolvedContext,
                                        screenDefinitivelyOff = screenDefinitivelyOff,
                                        keyguardLocked = nowLocked
                                    )
                                    Log.e(TAG, "takeScreenshot failed (attempt=$attempt, interactive=$nowInteractive, displayState=$nowDisplayState, locked=$nowLocked): $failureMessage")
                                    callback(null, foregroundApp, foregroundPackage, failureMessage)
                                }
                            }
                        )
                    } catch (t: Throwable) {
                        Log.e(TAG, "Throwable calling takeScreenshot", t)
                        callback(null, foregroundApp, foregroundPackage, resolvedContext.getString(R.string.err_screenshot_exception, t.message ?: ""))
                    }
                }
                attemptTakeScreenshot(0)
            } else {
                callback(null, foregroundApp, foregroundPackage, resolvedContext.getString(R.string.err_screenshot_android11_required))
            }
        }

        fun getDefaultDisplayState(context: Context): Int? {
            return try {
                val displayManager = context.applicationContext.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
                displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.state
            } catch (e: Exception) {
                Log.w(TAG, "Failed to query DisplayManager.getDisplay(DEFAULT_DISPLAY).state", e)
                null
            }
        }

        fun isDisplayOn(context: Context): Boolean {
            val state = getDefaultDisplayState(context)
            return if (state != null) {
                !isDisplayStateDefinitivelyOff(state)
            } else {
                isScreenInteractive(context)
            }
        }

        fun isWifiEnabled(context: Context): Boolean {
            return try {
                val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                wifiManager?.isWifiEnabled ?: true
            } catch (e: Exception) {
                Log.w(TAG, "Failed to query WifiManager.isWifiEnabled", e)
                true
            }
        }

        fun isKeyguardLocked(context: Context): Boolean {
            return try {
                val keyguardManager = context.applicationContext.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                keyguardManager?.isKeyguardLocked ?: false
            } catch (e: Exception) {
                Log.w(TAG, "Failed to query KeyguardManager.isKeyguardLocked", e)
                false
            }
        }

        fun isScreenInteractive(context: Context): Boolean {
            return try {
                val powerManager = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
                powerManager?.isInteractive ?: true
            } catch (e: Exception) {
                Log.w(TAG, "Failed to query PowerManager.isInteractive", e)
                true
            }
        }

        /**
         * Requests toggling physical Wi-Fi state via Settings Panel and Accessibility Service.
         */
        fun requestToggle(context: Context, turnOn: Boolean): Boolean {
            val appContext = context.applicationContext ?: context
            val currentWifiEnabled = isWifiEnabled(appContext)
            if (currentWifiEnabled == turnOn) {
                Log.i(TAG, "Wi-Fi is already ${if (turnOn) "ON" else "OFF"}; skipping Settings Panel launch.")
                pendingTargetState = TARGET_STATE_NONE
                return true
            }

            if (isKeyguardLocked(appContext)) {
                Log.i(TAG, "Keyguard is locked; deferring Wi-Fi toggle (turnOn=$turnOn) until screen unlock.")
                return false
            }

            if (!isScreenInteractive(appContext)) {
                try {
                    val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
                    @Suppress("DEPRECATION")
                    val wakeLock = pm?.newWakeLock(
                        PowerManager.SCREEN_DIM_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                        "FamilyLinkBuddy:WifiPanelWake"
                    )
                    wakeLock?.acquire(8_000L)
                } catch (e: Exception) {
                    Log.w(TAG, "Could not briefly wake screen for Wi-Fi panel", e)
                }
            }

            pendingTargetState = if (turnOn) TARGET_STATE_ON else TARGET_STATE_OFF
            pendingRequestTimestamp = System.currentTimeMillis()
            Log.i(TAG, "Requesting Wi-Fi toggle: turnOn=$turnOn (targetState=$pendingTargetState)")

            val launcher: Context = instance ?: appContext
            val pm = launcher.packageManager
            val candidateActions = buildList {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    add(Settings.Panel.ACTION_WIFI)
                    add(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
                }
                add(Settings.ACTION_WIFI_SETTINGS)
            }

            var launched = false
            for (action in candidateActions) {
                try {
                    val intent = Intent(action).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (intent.resolveActivity(pm) != null) {
                        launcher.startActivity(intent)
                        launched = true
                        break
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to launch Wi-Fi UI with action $action", e)
                }
            }

            if (!launched) {
                try {
                    val fallbackIntent = Intent(Settings.ACTION_WIFI_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    launcher.startActivity(fallbackIntent)
                    launched = true
                } catch (ex: Exception) {
                    Log.e(TAG, "Failed to launch fallback Wi-Fi settings", ex)
                }
            }

            if (launched) {
                Handler(Looper.getMainLooper()).postDelayed({
                    instance?.tryProcessPendingWifiToggle()
                }, 600L)
            }

            return launched
        }
    }
}
