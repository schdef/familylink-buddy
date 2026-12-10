package com.familylink.buddy.child.service

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Base64
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import com.familylink.buddy.child.R
import com.familylink.buddy.child.data.AccessibilityAutoRecovery
import com.familylink.buddy.child.data.AccessibilityNodeSnapshot
import com.familylink.buddy.child.data.AppInterceptionResult
import com.familylink.buddy.child.data.AppLimitsManager
import com.familylink.buddy.child.data.AppRules
import com.familylink.buddy.child.data.AntiTamperDetector
import com.familylink.buddy.child.data.BedtimeEnforcementStore
import com.familylink.buddy.child.data.BedtimeWifiPolicy
import com.familylink.buddy.child.data.ChatMessageRecord
import com.familylink.buddy.child.data.CommunicationDatabaseHelper
import com.familylink.buddy.child.data.FamilyTimeRepository
import com.familylink.buddy.child.data.SwitchClickDecision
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
            onLimitsTimerTick()
            tickerHandler.postDelayed(this, 1000L)
        }
    }

    private var unlockReceiverRegistered = false
    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action == Intent.ACTION_USER_PRESENT || action == Intent.ACTION_SCREEN_ON) {
                checkAndEnforceBedtimeWifi(forceToggleAttempt = true)
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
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

                if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || latestPackageName == null) {
                    latestPackageName = pkg
                }

                // Real-time app opening recording
                if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                    if (pkg != "com.android.systemui" &&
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
                if (AntiTamperDetector.isSettingsApp(pkg)) {
                    val repository = FamilyTimeRepository(applicationContext)
                    val pinConfigured = try {
                        repository.isPinConfiguredSync()
                    } catch (e: Exception) {
                        false
                    }
                    val isUnlocked = isParentUnlocked()

                    val texts = mutableListOf<String>()
                    event.text.forEach { if (it.isNotBlank()) texts.add(it.toString()) }
                    rootInActiveWindow?.let { root ->
                        collectNodeTexts(root, texts, maxDepth = 4)
                    }
                    val cls = event.className?.toString()

                    if (AntiTamperDetector.shouldEnforceTamperProtection(pkg, cls, texts, pinConfigured, isUnlocked)) {
                        Log.w(TAG, "Anti-tamper: Accessibility settings access prevented for package $pkg ($cls)")
                        performGlobalAction(GLOBAL_ACTION_BACK)
                        showInterceptionToast(getString(R.string.pin_required_toast))
                        return
                    }
                }

                val isPendingWifiSettingsWindow =
                    pendingTargetState != TARGET_STATE_NONE &&
                        WifiSwitchNodeMatcher.isAllowedWifiSettingsPackage(pkg)

                if (!isPendingWifiSettingsWindow &&
                    (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                        pkg == com.familylink.buddy.child.data.InstalledAppsManager.GOOGLE_SEARCH_PACKAGE)
                ) {
                    val interception = checkAndInterceptPackage(pkg)
                    if (interception is AppInterceptionResult.BlockedBlacklist ||
                        interception is AppInterceptionResult.BlockedCategoryLimit ||
                        interception is AppInterceptionResult.BlockedAppLimit) {
                        return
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
        if (System.currentTimeMillis() - pendingRequestTimestamp > 15_000L) {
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

        // Ignore launcher, our own child app, and System UI
        if (isLauncherPackage(this, pkg) || pkg == packageName || pkg == "com.android.systemui") {
            AppLimitsManager.getInstance(this).onSystemOrLauncherActive(pkg)
            return AppInterceptionResult.None
        }

        val appLabel = getAppLabel(pkg)
        val result = manager.onPackageChanged(pkg, appLabel)

        when (result) {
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
            is AppInterceptionResult.Allowed -> {
                Log.d(TAG, "App allowed: $pkg (activeCategory=${result.activeCategoryId})")
            }
            AppInterceptionResult.None -> {}
        }
        return result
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
        if (now - lastToastTime < 1500L && lastToastMessage == message) {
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

    private fun onLimitsTimerTick() {
        try {
            tickerCounter++
            val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
            val isInteractive = powerManager?.isInteractive ?: true
            val manager = AppLimitsManager.getInstance(this)
            val activeCatBeforeTick = manager.activeCategoryId

            val result = manager.onTick(isInteractive)
            val hitLimit = result is AppInterceptionResult.BlockedAppLimit ||
                result is AppInterceptionResult.BlockedCategoryLimit

            when (result) {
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
                else -> {}
            }

            if (hitLimit || tickerCounter % 30 == 0L) {
                try {
                    val prefs = getSharedPreferences(AppLimitsManager.PREFS_NAME, Context.MODE_PRIVATE)
                    manager.saveToPreferences(prefs)
                } catch (e: Exception) {
                    Log.e(TAG, "Error during periodic limits persistence", e)
                }
            }

            val catToSync = manager.activeCategoryId ?: activeCatBeforeTick
            val crossedMinuteBoundary = catToSync != null &&
                isInteractive &&
                (manager.getCategoryUsageSeconds(catToSync) % 60L == 0L)
            if (hitLimit || crossedMinuteBoundary) {
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        FamilyTimeRepository(applicationContext).syncFamilyTimeFromAppLimits(manager)
                        FamilyBuddyWidget().updateAll(applicationContext)
                    } catch (e: Exception) {
                        Log.w(TAG, "Error syncing FamilyTimeRepository / widget on tick", e)
                    }
                }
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
                    val chatTitle = findConversationTitle(root) ?: "Active Chat"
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
        if (event.eventType != AccessibilityEvent.TYPE_VIEW_CLICKED) return false
        val desc = event.contentDescription?.toString()?.lowercase() ?: ""
        val text = event.text.joinToString(" ").lowercase()
        val isSendDesc = desc.contains("send") || desc.contains("senden") || text.contains("send") || text.contains("senden")
        if (isSendDesc) return true

        val source = try { event.source } catch (_: Exception) { null }
        val resId = source?.viewIdResourceName?.lowercase() ?: ""
        if (resId.contains("send")) return true

        return false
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
            Log.i(TAG, "Anti-tamper temporarily unlocked for ${durationMillis / 1000}s")
        }

        fun lockAntiTamper() {
            parentUnlockExpiryTime = 0L
            Log.i(TAG, "Anti-tamper locked")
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
                val currentPkg = latestPackageName ?: service.rootInActiveWindow?.packageName?.toString()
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
            val rawPackage = service?.rootInActiveWindow?.packageName?.toString()
                ?.takeIf { it.isNotBlank() }
                ?: latestPackageName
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
                    rawPackage.contains("systemui", ignoreCase = true) -> "System UI"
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
            if (packageName.contains("launcher", ignoreCase = true) ||
                packageName.contains("nexuslauncher", ignoreCase = true) ||
                packageName.contains("trebuchet", ignoreCase = true) ||
                packageName.contains("quickstep", ignoreCase = true)) {
                return true
            }
            return try {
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
                resolveInfo?.activityInfo?.packageName == packageName
            } catch (e: Exception) {
                false
            }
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
         * Maps Android AccessibilityService screenshot failure error codes to descriptive messages.
         */
        fun describeScreenshotFailure(errorCode: Int): String {
            return when (errorCode) {
                AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR ->
                    "Screenshot internal system error (errorCode=$errorCode)"
                AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS ->
                    "Accessibility screenshot access denied (errorCode=$errorCode)"
                AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT ->
                    "Screenshot rate-limited, please try again (errorCode=$errorCode)"
                AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY ->
                    "Invalid display for screenshot (errorCode=$errorCode)"
                AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_WINDOW ->
                    "Invalid window for screenshot (errorCode=$errorCode)"
                AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW ->
                    "Protected/secure screen cannot be captured (errorCode=$errorCode)"
                else ->
                    "Take screenshot failed (errorCode=$errorCode)"
            }
        }

        /**
         * Captures a screenshot using Android AccessibilityService API (API 30+).
         */
        fun captureScreenshot(
            callback: (base64Jpeg: String?, foregroundApp: String, foregroundPackage: String, error: String?) -> Unit
        ) {
            val service = instance
            if (service == null) {
                callback(null, "Unbekannt", "", "Accessibility Service is not connected")
                return
            }

            val (foregroundApp, foregroundPackage) = try {
                getForegroundAppInfo(service)
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to resolve foreground app info before screenshot", t)
                Pair("Unbekannt", "")
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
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
                                            callback(null, foregroundApp, foregroundPackage, "Failed to wrap HardwareBuffer to Bitmap")
                                            return@launch
                                        }

                                        softwareBitmap = hardwareBitmap.copy(Bitmap.Config.ARGB_8888, false)
                                        try { hardwareBuffer.close() } catch (_: Throwable) {}
                                        hardwareBuffer = null
                                        try { hardwareBitmap.recycle() } catch (_: Throwable) {}
                                        hardwareBitmap = null

                                        if (softwareBitmap == null) {
                                            callback(null, foregroundApp, foregroundPackage, "Failed to copy hardware buffer to software Bitmap")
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
                                            callback(null, foregroundApp, foregroundPackage, "Failed to compress screenshot JPEG")
                                            return@launch
                                        }

                                        val bytes = outputStream.toByteArray()
                                        val base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                                        callback(base64, foregroundApp, foregroundPackage, null)
                                    } catch (t: Throwable) {
                                        Log.e(TAG, "Error processing screenshot bitmap", t)
                                        callback(null, foregroundApp, foregroundPackage, "Error processing screenshot: ${t.message}")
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
                                val failureMessage = describeScreenshotFailure(errorCode)
                                Log.e(TAG, "takeScreenshot failed: $failureMessage")
                                callback(null, foregroundApp, foregroundPackage, failureMessage)
                            }
                        }
                    )
                } catch (t: Throwable) {
                    Log.e(TAG, "Throwable calling takeScreenshot", t)
                    callback(null, foregroundApp, foregroundPackage, "Exception calling takeScreenshot: ${t.message}")
                }
            } else {
                callback(null, foregroundApp, foregroundPackage, "Android 11+ required for background accessibility screenshot")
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
