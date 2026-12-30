package com.familylink.buddy.child

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.glance.appwidget.updateAll
import com.familylink.buddy.child.data.AccessibilityAutoRecovery
import com.familylink.buddy.child.data.AppLimitsManager
import com.familylink.buddy.child.data.AppUsage
import com.familylink.buddy.child.data.CoinSoundPlayer
import com.familylink.buddy.child.data.TimeBankHelper
import com.familylink.buddy.child.ui.ActivateTimeCoinsDialog
import com.familylink.buddy.child.ui.InAppUpdateDialogs
import com.familylink.buddy.child.ui.checkForAppUpdates
import com.familylink.buddy.child.ui.rememberInAppUpdateUiState
import com.familylink.buddy.child.ui.EmptyLimitsReadyCard
import com.familylink.buddy.child.ui.ParentMenuScreen
import com.familylink.buddy.child.ui.SLICE_PALETTE
import com.familylink.buddy.child.ui.SetupGuideHelper
import com.familylink.buddy.child.ui.SharedPoolPieChartCard
import com.familylink.buddy.child.ui.SharedPoolSlice
import com.familylink.buddy.child.ui.TimeBankImpactCard
import com.familylink.buddy.child.data.FamilyTimeData
import com.familylink.buddy.child.data.FamilyTimeRepository
import com.familylink.buddy.child.data.CommunicationDatabaseHelper
import com.familylink.buddy.child.service.WidgetUpdateService
import com.familylink.buddy.child.widget.FamilyBuddyWidget
import com.familylink.buddy.child.service.CommsActivity
import androidx.activity.compose.BackHandler
import com.familylink.buddy.child.ui.SetupGuideCard
import com.familylink.buddy.child.ui.SetupWizardScreen
import com.familylink.buddy.child.ui.ChildDashboardGate
import com.familylink.buddy.child.ui.ParentPinDialog
import com.familylink.buddy.child.ui.ParentPinDialogMode
import com.familylink.buddy.child.service.WifiAccessibilityHelperService
import com.familylink.buddy.child.service.BedtimeScheduleReceiver
import com.familylink.buddy.child.service.AlarmClockReceiver
import com.familylink.buddy.child.data.AlarmClockConfig
import com.familylink.buddy.child.data.PauseModeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

import android.provider.Settings
import android.net.Uri
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import android.content.Context
import android.media.AudioManager
import android.content.ClipboardManager
import android.content.ClipData
import com.familylink.buddy.child.data.VolumeState
import androidx.compose.ui.graphics.asImageBitmap
import com.familylink.buddy.child.data.QrCodeGenerator
import android.util.Log
import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import java.util.Calendar
import androidx.compose.ui.draw.rotate
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.familylink.buddy.child.data.TimeBankState
import com.familylink.buddy.child.data.BonusTask
import com.familylink.buddy.child.data.RewardItem
import com.familylink.buddy.child.data.RewardClaim
import kotlinx.coroutines.delay



class Particle(var x: Float, var y: Float, val vx: Float, val vy: Float, val size: Float, val color: Color) {
    fun update() {
        x += vx
        y += vy
    }
}

internal enum class CriticalPermission {
    ACCESSIBILITY,
    OVERLAY,
    USAGE_ACCESS
}

internal sealed class AlarmRepeatSummary {
    object Once : AlarmRepeatSummary()
    object EveryDay : AlarmRepeatSummary()
    object SchoolDays : AlarmRepeatSummary()
    data class CustomDays(val isoDays: List<Int>) : AlarmRepeatSummary()
}

internal fun formatPairingCode(codeOrToken: String?): String {
    val trimmed = codeOrToken?.trim()
    if (trimmed.isNullOrEmpty()) return "------"
    if (trimmed.length == 6 && trimmed.all { it.isDigit() }) {
        return trimmed
    }
    val digest = java.security.MessageDigest.getInstance("SHA-256")
        .digest(trimmed.toByteArray(Charsets.UTF_8))
    val value = ((digest[0].toInt() and 0x7F) shl 24) or
        ((digest[1].toInt() and 0xFF) shl 16) or
        ((digest[2].toInt() and 0xFF) shl 8) or
        (digest[3].toInt() and 0xFF)
    return String.format(java.util.Locale.US, "%06d", value % 1_000_000)
}

private const val REQUEST_INITIAL_PERMISSIONS = 101

internal fun computeMissingCriticalPermissions(
    isAccessibilityEnabled: Boolean,
    isAccessibilityMalfunctioning: Boolean,
    hasOverlayPermission: Boolean,
    hasUsageAccess: Boolean
): List<CriticalPermission> = buildList {
    if (!isAccessibilityEnabled && !isAccessibilityMalfunctioning) {
        add(CriticalPermission.ACCESSIBILITY)
    }
    if (!hasOverlayPermission) add(CriticalPermission.OVERLAY)
    if (!hasUsageAccess) add(CriticalPermission.USAGE_ACCESS)
}

/**
 * Returns the initial runtime permissions (`POST_NOTIFICATIONS` on Android 13+, plus `CAMERA`)
 * that are currently missing so they can be requested in a single combined prompt without racing.
 */
internal fun computeMissingInitialRuntimePermissions(
    hasCameraPermission: Boolean,
    hasNotificationPermission: Boolean,
    sdkInt: Int = Build.VERSION.SDK_INT
): List<String> = buildList {
    if (sdkInt >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission) {
        add(Manifest.permission.POST_NOTIFICATIONS)
    }
    if (!hasCameraPermission) {
        add(Manifest.permission.CAMERA)
    }
}

internal fun classifyAlarmRepeatSummary(activeDays: List<Int>): AlarmRepeatSummary {
    return when {
        activeDays.isEmpty() -> AlarmRepeatSummary.Once
        activeDays == listOf(1, 2, 3, 4, 5, 6, 7) -> AlarmRepeatSummary.EveryDay
        activeDays == listOf(1, 2, 3, 4, 5) -> AlarmRepeatSummary.SchoolDays
        else -> AlarmRepeatSummary.CustomDays(activeDays.filter { it in 1..7 })
    }
}

class MainActivity : ComponentActivity() {

    private lateinit var repository: FamilyTimeRepository
    private val canDrawOverlaysState = mutableStateOf(false)
    private val hasUsageAccessState = mutableStateOf(false)
    private val hasCameraPermissionState = mutableStateOf(false)
    private val hasNotificationPermissionState = mutableStateOf(true)
    private val isAccessibilityEnabledState = mutableStateOf(false)
    private val isAccessibilityMalfunctioningState = mutableStateOf(false)
    private val unreadChatCountState = mutableStateOf(0)

    private fun isServiceRunning(): Boolean {
        return getSharedPreferences("widget_service_prefs", Context.MODE_PRIVATE)
            .getBoolean("service_running", false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = FamilyTimeRepository(applicationContext)

        // Attempt accessibility auto-recovery if WRITE_SECURE_SETTINGS is granted
        AccessibilityAutoRecovery.tryAutoEnableAccessibility(applicationContext)

        // Request notification (Android 13+) and camera permissions in one combined call to avoid race
        requestInitialRuntimePermissions()

        // Initialize local pairing token in DataStore
        lifecycleScopeLaunch {
            repository.getOrCreateDeviceToken()
        }

        // Update local volume state on startup
        updateLocalVolumeState()

        // Ensure bedtime alarms are scheduled
        lifecycleScopeLaunch {
            val schedule = repository.bedtimeSchedule.first()
            BedtimeScheduleReceiver.scheduleNextAlarms(applicationContext, schedule)
        }

        // Ensure kid alarm clock is scheduled if enabled
        lifecycleScopeLaunch {
            val alarmConfig = repository.alarmClockConfig.first()
            AlarmClockReceiver.scheduleOrCancel(applicationContext, alarmConfig)
        }

        // Sync initial real state if AppLimitsManager already has categories configured
        lifecycleScopeLaunch {
            val manager = AppLimitsManager.getInstance(applicationContext)
            if (manager.getRules().categories.isNotEmpty()) {
                repository.syncFamilyTimeFromAppLimits(manager)
                FamilyBuddyWidget().updateAll(applicationContext)
            }
        }

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Color(0xFF0B0C10),
                    surface = Color(0xFF1F2833),
                    primary = Color(0xFF66FCF1),
                    secondary = Color(0xFF45A29E)
                )
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    val scope = rememberCoroutineScope()
                    val updateUiState = rememberInAppUpdateUiState()

                    val familyData by repository.familyTimeData.collectAsState(initial = FamilyTimeData())
                    val volumeState by repository.volumeState.collectAsState(initial = VolumeState())
                    val timeBankState by repository.timeBankState.collectAsState(initial = TimeBankState())
                    val timeBankTransactions by repository.timeBankTransactions.collectAsState(initial = emptyList())
                    val alarmConfig by repository.alarmClockConfig.collectAsState(initial = AlarmClockConfig())

                    val showConfetti = remember { mutableStateOf(false) }
                    val particles = remember { mutableStateListOf<Particle>() }

                    var serviceRunning by remember { mutableStateOf(isServiceRunning()) }
                    val hasOverlayPermission by canDrawOverlaysState
                    val hasUsageAccess by hasUsageAccessState
                    val hasCameraPermission by hasCameraPermissionState
                    val isAccessibilityEnabled by isAccessibilityEnabledState
                    val isAccessibilityMalfunctioning by isAccessibilityMalfunctioningState
                    val unreadChatCount by unreadChatCountState
                    val isServiceConnected by WifiAccessibilityHelperService.isConnectedFlow.collectAsState()

                    var pauseModeState by remember {
                        mutableStateOf(AppLimitsManager.getInstance(applicationContext).getPauseModeState())
                    }
                    var pauseNowMillis by remember {
                        mutableStateOf(AppLimitsManager.getInstance(applicationContext).currentTimeMillis())
                    }

                    LaunchedEffect(Unit) {
                        val limitsManager = AppLimitsManager.getInstance(applicationContext)
                        while (true) {
                            pauseModeState = limitsManager.getPauseModeState()
                            pauseNowMillis = limitsManager.currentTimeMillis()
                            delay(1000L)
                        }
                    }

                    LaunchedEffect(Unit) {
                        val dbHelper = CommunicationDatabaseHelper.getInstance(applicationContext)
                        withContext(Dispatchers.IO) {
                            dbHelper.pruneOldFamilyMessages()
                        }
                        unreadChatCountState.value = dbHelper.getUnreadCountForViewer("child")
                        dbHelper.familyMessagesUpdatedFlow.collect {
                            unreadChatCountState.value = dbHelper.getUnreadCountForViewer("child")
                        }
                    }

                    LaunchedEffect(isServiceConnected) {
                        isAccessibilityEnabledState.value = SetupGuideHelper.isAccessibilityServiceEnabled(this@MainActivity)
                        isAccessibilityMalfunctioningState.value = SetupGuideHelper.isAccessibilityServiceMalfunctioning(this@MainActivity)
                    }

                    var showParentMenu by remember { mutableStateOf(false) }
                    var showSetupWizard by remember { mutableStateOf(false) }
                    var showChildDashboard by remember { mutableStateOf(false) }
                    var showPinDialog by remember { mutableStateOf(false) }
                    var showActivateCoinsDialog by remember { mutableStateOf(false) }

                    var pairingCode by remember { mutableStateOf("------") }
                    var qrBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }

                    LaunchedEffect(volumeState.deviceToken) {
                        val token = volumeState.deviceToken
                        if (token.isNotEmpty()) {
                            val deviceId = repository.getDeviceIdSync()
                            val deviceName = QrCodeGenerator.getDeviceName(this@MainActivity)
                            val localIp = QrCodeGenerator.getLocalIpAddress(this@MainActivity)
                            val payload = QrCodeGenerator.createPairingPayload(
                                deviceId = deviceId,
                                deviceName = deviceName,
                                ip = localIp,
                                port = 8085,
                                token = token
                            )
                            qrBitmap = QrCodeGenerator.generateQrCode(payload)
                            val code = repository.getOrCreatePairingCode()
                            pairingCode = formatPairingCode(code)
                        }
                    }

                    // Auto-start service on app open for real-time widget testing
                    LaunchedEffect(Unit) {
                        startUpdateService()
                    }

                    val context = LocalContext.current
                    DisposableEffect(context) {
                        val receiver = object : android.content.BroadcastReceiver() {
                            override fun onReceive(ctx: Context, intent: Intent) {
                                if (intent.action == WidgetUpdateService.ACTION_COIN_AWARD) {
                                    showConfetti.value = true
                                    CoinSoundPlayer.playCoinSound(applicationContext)
                                }
                            }
                        }
                        val filter = android.content.IntentFilter(WidgetUpdateService.ACTION_COIN_AWARD)
                        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
                        onDispose {
                            context.unregisterReceiver(receiver)
                        }
                    }

                    LaunchedEffect(showConfetti.value) {
                        if (showConfetti.value) {
                            particles.clear()
                            for (i in 0..100) {
                                particles.add(Particle(
                                    x = (100..900).random().toFloat(),
                                    y = -50f,
                                    vx = (-6..6).random().toFloat(),
                                    vy = (8..22).random().toFloat(),
                                    size = (15..35).random().toFloat(),
                                    color = listOf(Color(0xFFFFD700), Color(0xFFFFC000), Color(0xFFFFA500), Color(0xFFFFE082)).random()
                                ))
                            }
                            val startTime = System.currentTimeMillis()
                            while (System.currentTimeMillis() - startTime < 2500) {
                                delay(16)
                                particles.forEach { it.update() }
                            }
                            showConfetti.value = false
                        }
                    }

                    var wasVisibleBefore by remember { mutableStateOf(false) }
                    LaunchedEffect(timeBankState.isChildVisible) {
                        if (timeBankState.isChildVisible && !wasVisibleBefore) {
                            showConfetti.value = true
                            CoinSoundPlayer.playCoinSound(applicationContext)
                            wasVisibleBefore = true
                        } else if (!timeBankState.isChildVisible) {
                            wasVisibleBefore = false
                        }
                    }

                    val openParentMenu = {
                        val pin = repository.getParentPinSync()
                        if (!pin.isNullOrBlank()) {
                            showPinDialog = true
                        } else {
                            WifiAccessibilityHelperService.unlockAntiTamper()
                            showParentMenu = true
                        }
                    }

                    val checkForUpdatesAction = {
                        scope.launch {
                            checkForAppUpdates(this@MainActivity, updateUiState)
                        }
                        Unit
                    }

                    if (!showSetupWizard) {
                        InAppUpdateDialogs(state = updateUiState)
                    }

                    if (showSetupWizard) {
                        BackHandler {
                            showSetupWizard = false
                            if (!showParentMenu) {
                                WifiAccessibilityHelperService.lockAntiTamper()
                            }
                        }
                        SetupWizardScreen(
                            repository = repository,
                            onDismiss = {
                                showSetupWizard = false
                                if (!showParentMenu) {
                                    WifiAccessibilityHelperService.lockAntiTamper()
                                }
                            }
                        )
                    } else if (showParentMenu) {
                        BackHandler {
                            showParentMenu = false
                            WifiAccessibilityHelperService.lockAntiTamper()
                        }
                        ParentMenuScreen(
                            repository = repository,
                            familyData = familyData,
                            volumeState = volumeState,
                            pairingCode = pairingCode,
                            qrBitmap = qrBitmap,
                            hasOverlayPermission = hasOverlayPermission,
                            hasUsageAccess = hasUsageAccess,
                            hasCameraPermission = hasCameraPermission,
                            serviceRunning = serviceRunning,
                            isCheckingUpdate = updateUiState.isCheckingUpdate,
                            onToggleService = { running ->
                                if (running != serviceRunning) {
                                    serviceRunning = running
                                    if (running) startUpdateService() else stopUpdateService()
                                }
                            },
                            onRequestCameraPermission = { requestCameraPermission() },
                            onOpenSetupWizard = { showSetupWizard = true },
                            onCheckUpdates = checkForUpdatesAction,
                            onDismiss = {
                                showParentMenu = false
                                WifiAccessibilityHelperService.lockAntiTamper()
                            }
                        )
                    } else {
                        Box(modifier = Modifier.fillMaxSize()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(horizontal = 20.dp, vertical = 18.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                // Clean Top Bar: App Title + Parent Lock & Child Dashboard Buttons
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 4.dp, bottom = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.main_title),
                                        fontSize = 20.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF66FCF1),
                                        maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )

                                    Surface(
                                        modifier = Modifier
                                            .clickable { openParentMenu() },
                                        shape = RoundedCornerShape(12.dp),
                                        color = Color(0xFF1F2833),
                                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF45A29E).copy(alpha = 0.35f))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(text = "🔒", fontSize = 14.sp)
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = stringResource(R.string.parent_menu_btn_desc),
                                                fontSize = 11.sp,
                                                color = Color(0xFFC5C6C7),
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }

                                    // Child Dashboard (My Day) entry — PIN-gated (#36)
                                    Surface(
                                        modifier = Modifier
                                            .clickable { showChildDashboard = true },
                                        shape = RoundedCornerShape(12.dp),
                                        color = Color(0xFF1F2833),
                                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF45A29E).copy(alpha = 0.35f))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(text = "🎨", fontSize = 14.sp)
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = stringResource(R.string.child_dashboard_open_btn),
                                                fontSize = 11.sp,
                                                color = Color(0xFFC5C6C7),
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }
                                }

                                // Minimal critical permission alert ONLY if a critical permission is missing or malfunctioning
                                val missingCritical = computeMissingCriticalPermissions(
                                    isAccessibilityEnabled = isAccessibilityEnabled,
                                    isAccessibilityMalfunctioning = isAccessibilityMalfunctioning,
                                    hasOverlayPermission = hasOverlayPermission,
                                    hasUsageAccess = hasUsageAccess
                                ).map { perm ->
                                    when (perm) {
                                        CriticalPermission.ACCESSIBILITY -> stringResource(R.string.perm_name_a11y)
                                        CriticalPermission.OVERLAY -> stringResource(R.string.perm_name_overlay)
                                        CriticalPermission.USAGE_ACCESS -> stringResource(R.string.perm_name_usage)
                                    }
                                }
                                if (missingCritical.isNotEmpty() || isAccessibilityMalfunctioning) {
                                    val bannerText = when {
                                        isAccessibilityMalfunctioning && missingCritical.isNotEmpty() ->
                                            stringResource(
                                                R.string.perm_critical_banner_a11y_malfunctioning_and_missing,
                                                missingCritical.joinToString(", ")
                                            )
                                        isAccessibilityMalfunctioning ->
                                            stringResource(R.string.perm_critical_banner_a11y_malfunctioning)
                                        else ->
                                            stringResource(R.string.perm_critical_banner, missingCritical.joinToString(", "))
                                    }
                                    val onBannerFixClick = {
                                        if (!isAccessibilityEnabled) {
                                            WifiAccessibilityHelperService.unlockAntiTamper()
                                            SetupGuideHelper.openAccessibilitySettings(this@MainActivity)
                                        } else {
                                            openParentMenu()
                                        }
                                    }
                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 14.dp)
                                            .clickable { onBannerFixClick() },
                                        shape = RoundedCornerShape(12.dp),
                                        colors = CardDefaults.cardColors(containerColor = Color(0xFF3A1C20))
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = bannerText,
                                                color = Color.White,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 12.sp,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            TextButton(
                                                onClick = onBannerFixClick,
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                            ) {
                                                Text(
                                                    text = stringResource(R.string.perm_critical_fix_btn),
                                                    color = Color(0xFF66FCF1),
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 12.sp
                                                )
                                            }
                                        }
                                    }
                                }

                                // Calm Pause Mode Banner/Card at the top of the child dashboard when active
                                if (pauseModeState.isCurrentlyActive(pauseNowMillis)) {
                                    PauseModeBannerCard(
                                        pauseModeState = pauseModeState,
                                        nowMillis = pauseNowMillis
                                    )
                                    Spacer(modifier = Modifier.height(14.dp))
                                }

                                // Kid-Friendly Shared Pool Pie/Donut Chart + Per-App Progress
                                val limitsManager = AppLimitsManager.getInstance(applicationContext)
                                limitsManager.checkMidnightReset()
                                val activeRules = remember(familyData) { limitsManager.getRules() }

                                if (activeRules.categories.isNotEmpty()) {
                                    activeRules.categories.forEach { category ->
                                        val baseMin = limitsManager.getBaseDailyLimitMinutes(category)
                                        val effectiveMin = limitsManager.getEffectiveCategoryLimitMinutes(category)
                                        val deltaMin = effectiveMin - baseMin
                                        val catUsedMin = (limitsManager.getCategoryUsageSeconds(category.id) / 60L).toInt()
                                        val catRemainingMin = (effectiveMin - catUsedMin).coerceAtLeast(0)

                                        val categorySlices = category.packages.mapIndexedNotNull { idx, pkg ->
                                            val pkgUsedMin = (limitsManager.getPackageUsageSeconds(pkg) / 60L).toInt()
                                            if (!isPackageInstalled(applicationContext, pkg) && pkgUsedMin <= 0) {
                                                return@mapIndexedNotNull null
                                            }
                                            val label = familyData.appUsages.firstOrNull { it.packageName == pkg }?.appName
                                                ?: resolvePackageLabel(pkg)
                                            SharedPoolSlice(
                                                packageName = pkg,
                                                appName = label,
                                                usedMinutes = pkgUsedMin,
                                                appCapMinutes = category.perAppLimitsMinutes[pkg] ?: 0,
                                                color = SLICE_PALETTE[idx % SLICE_PALETTE.size]
                                            )
                                        }

                                        SharedPoolPieChartCard(
                                            poolTitle = category.name.ifBlank { stringResource(R.string.dashboard_shared_pool_title) },
                                            baseMinutes = baseMin,
                                            timeBankDeltaMinutes = deltaMin,
                                            effectiveTotalMinutes = effectiveMin,
                                            remainingMinutes = catRemainingMin,
                                            slices = categorySlices,
                                            allowedTimeWindow = category.takeIf { it.timeWindowEnabled }?.formatAllowedTimeWindow(),
                                            isOutsideAllowedTimeWindow = category.timeWindowEnabled && !limitsManager.isCategoryWithinAllowedTimeWindow(category)
                                        )
                                        Spacer(modifier = Modifier.height(14.dp))
                                    }
                                } else if (familyData.totalLimitMinutes > 0 || familyData.appUsages.isNotEmpty()) {
                                    val fallbackSlices = familyData.appUsages
                                        .filter { isPackageInstalled(applicationContext, it.packageName) || it.usedMinutes > 0 }
                                        .mapIndexed { idx, app ->
                                            SharedPoolSlice(
                                                packageName = app.packageName,
                                                appName = app.appName,
                                                usedMinutes = app.usedMinutes,
                                                appCapMinutes = if (app.limitMinutes in 1 until 1440) app.limitMinutes else 0,
                                                color = SLICE_PALETTE[idx % SLICE_PALETTE.size]
                                            )
                                        }
                                    val baseMin = if (familyData.baseLimitMinutes > 0) familyData.baseLimitMinutes else familyData.totalLimitMinutes
                                    SharedPoolPieChartCard(
                                        poolTitle = stringResource(R.string.dashboard_shared_pool_title),
                                        baseMinutes = baseMin,
                                        timeBankDeltaMinutes = familyData.timeBankDeltaMinutes,
                                        effectiveTotalMinutes = familyData.totalLimitMinutes,
                                        remainingMinutes = familyData.safeRemainingMinutes,
                                        slices = fallbackSlices
                                    )
                                    Spacer(modifier = Modifier.height(14.dp))
                                } else {
                                    EmptyLimitsReadyCard()
                                    Spacer(modifier = Modifier.height(14.dp))
                                }

                                // Time Bank Visual Impact Card
                                val todayStr = TimeBankHelper.currentDateString()
                                val todayDelta = timeBankState.effectiveTodayDelta(todayStr)
                                if (timeBankState.shouldShowToChild) {
                                    val baseForFormula = if (activeRules.categories.isNotEmpty()) {
                                        activeRules.categories.sumOf { limitsManager.getBaseDailyLimitMinutes(it) }
                                    } else {
                                        familyData.baseLimitMinutes
                                    }
                                    val effectiveForFormula = if (activeRules.categories.isNotEmpty()) {
                                        activeRules.categories.sumOf { limitsManager.getEffectiveCategoryLimitMinutes(it) }
                                    } else {
                                        familyData.totalLimitMinutes
                                    }
                                    val displayDelta = if (activeRules.categories.isNotEmpty() && (effectiveForFormula - baseForFormula) != 0) {
                                        effectiveForFormula - baseForFormula
                                    } else {
                                        todayDelta
                                    }

                                    TimeBankImpactCard(
                                        timeBankState = timeBankState,
                                        todayDeltaMinutes = displayDelta,
                                        baseLimitMinutes = baseForFormula,
                                        effectiveLimitMinutes = effectiveForFormula,
                                        transactions = timeBankTransactions,
                                        onCoinTap = { CoinSoundPlayer.playCoinSound(applicationContext) },
                                        onActivateCoinsClick = { showActivateCoinsDialog = true }
                                    )
                                    Spacer(modifier = Modifier.height(14.dp))
                                }

                                if (showActivateCoinsDialog) {
                                    val activationDescTemplate = stringResource(R.string.time_bank_activation_with_category)
                                    val activationDefaultDesc = stringResource(R.string.time_bank_activation_default_desc)
                                    ActivateTimeCoinsDialog(
                                        balance = timeBankState.balance,
                                        categories = activeRules.categories,
                                        onConfirm = { amount, selectedCategoryId ->
                                            showActivateCoinsDialog = false
                                            scope.launch {
                                                val categoryName = activeRules.categories
                                                    .firstOrNull { it.id == selectedCategoryId }
                                                    ?.name
                                                    ?.takeIf { it.isNotBlank() }
                                                val desc = if (categoryName != null) {
                                                    String.format(java.util.Locale.getDefault(), activationDescTemplate, categoryName)
                                                } else {
                                                    activationDefaultDesc
                                                }
                                                val outcome = repository.activateTimeCoins(
                                                    amount = amount,
                                                    categoryId = selectedCategoryId,
                                                    description = desc
                                                )
                                                if (outcome != null) {
                                                    if (!selectedCategoryId.isNullOrBlank()) {
                                                        WifiAccessibilityHelperService.addBonusMinutes(
                                                            applicationContext,
                                                            selectedCategoryId,
                                                            amount
                                                        )
                                                    } else {
                                                        WifiAccessibilityHelperService.adjustGlobalTimeBankDelta(
                                                            applicationContext,
                                                            amount
                                                        )
                                                    }
                                                    repository.syncFamilyTimeFromAppLimits(
                                                        limitsManager,
                                                        fallbackDeltaAmount = amount
                                                    )
                                                    FamilyBuddyWidget().updateAll(applicationContext)
                                                    CoinSoundPlayer.playJingleSound(applicationContext)
                                                    showConfetti.value = true
                                                }
                                            }
                                        },
                                        onDismiss = { showActivateCoinsDialog = false }
                                    )
                                }

                                // Read-Only Kid Alarm Clock Card (tamper-proof: parent-managed only)
                                if (alarmConfig.isEnabled) {
                                    KidAlarmStatusCard(alarmConfig = alarmConfig)
                                    Spacer(modifier = Modifier.height(14.dp))
                                }

                                // Chat Comms Card (Clean & Kid-Friendly)
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(18.dp),
                                    colors = CardDefaults.cardColors(containerColor = Color(0xFF161F28)),
                                    border = androidx.compose.foundation.BorderStroke(
                                        width = if (unreadChatCount > 0) 1.5.dp else 1.dp,
                                        color = if (unreadChatCount > 0) {
                                            Color(0xFF66FCF1).copy(alpha = 0.65f)
                                        } else {
                                            Color(0xFF6366F1).copy(alpha = 0.25f)
                                        }
                                    )
                                ) {
                                    Column(modifier = Modifier.padding(18.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = stringResource(R.string.walkie_talkie_title),
                                                fontSize = 17.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White
                                            )
                                            if (unreadChatCount > 0) {
                                                Surface(
                                                    shape = RoundedCornerShape(12.dp),
                                                    color = Color(0xFFEF4444)
                                                ) {
                                                    Text(
                                                        text = stringResource(R.string.comms_unread_badge, unreadChatCount),
                                                        color = Color.White,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                                    )
                                                }
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(
                                            text = stringResource(R.string.walkie_talkie_desc),
                                            fontSize = 13.sp,
                                            color = Color(0xFFC5C6C7)
                                        )
                                        Spacer(modifier = Modifier.height(12.dp))
                                        Button(
                                            onClick = {
                                                val intent = Intent(applicationContext, CommsActivity::class.java)
                                                startActivity(intent)
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(12.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF6366F1))
                                        ) {
                                            Text(stringResource(R.string.walkie_talkie_btn), color = Color.White, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(16.dp))
                            }

                            // Particle overlay Canvas
                            if (showConfetti.value) {
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    particles.forEach { particle ->
                                        drawCircle(
                                            color = particle.color,
                                            radius = particle.size / 2f,
                                            center = androidx.compose.ui.geometry.Offset(particle.x, particle.y)
                                        )
                                    }
                                }
                            }

                            // Child self dashboard overlay (#36) — drawn on top of the main UI
                            if (showChildDashboard) {
                                BackHandler {
                                    showChildDashboard = false
                                }
                                ChildDashboardGate(
                                    context = LocalContext.current,
                                    familyData = familyData,
                                    timeBankState = timeBankState,
                                    onDismiss = { showChildDashboard = false }
                                )
                            }
                        }
                    }

                    if (showPinDialog) {
                        ParentPinDialog(
                            mode = ParentPinDialogMode.ENTER_PIN,
                            storedPin = repository.getParentPinSync(),
                            onSuccess = {
                                showPinDialog = false
                                WifiAccessibilityHelperService.unlockAntiTamper()
                                showParentMenu = true
                            },
                            onDismiss = {
                                showPinDialog = false
                            }
                        )
                    }
            }
        }
    }
    }

    private fun startUpdateService() {
        val intent = Intent(this, WidgetUpdateService::class.java).apply {
            action = WidgetUpdateService.ACTION_START
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun checkUsageAccessPermission(): Boolean {
        val appOps = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = appOps.noteOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            android.os.Process.myUid(),
            packageName
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun refreshRealAppUsageData() {
        lifecycleScopeLaunch {
            try {
                val limitsManager = AppLimitsManager.getInstance(applicationContext)
                if (limitsManager.getRules().categories.isNotEmpty()) {
                    repository.syncFamilyTimeFromAppLimits(limitsManager)
                    FamilyBuddyWidget().updateAll(applicationContext)
                    return@lifecycleScopeLaunch
                }

                if (!checkUsageAccessPermission()) {
                    return@lifecycleScopeLaunch
                }

                val currentData = repository.familyTimeData.first()
                if (currentData.appUsages.isEmpty()) {
                    return@lifecycleScopeLaunch
                }

                val usageStatsManager = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
                val calendar = Calendar.getInstance()
                calendar.set(Calendar.HOUR_OF_DAY, 0)
                calendar.set(Calendar.MINUTE, 0)
                calendar.set(Calendar.SECOND, 0)
                val startTime = calendar.timeInMillis
                val endTime = System.currentTimeMillis()
                val usageStats = usageStatsManager.queryAndAggregateUsageStats(startTime, endTime)

                val updatedAppUsages = currentData.appUsages.map { existing ->
                    val timeInForegroundMs = usageStats[existing.packageName]?.totalTimeInForeground ?: 0L
                    val usedMin = (timeInForegroundMs / (1000 * 60)).toInt()
                    existing.copy(usedMinutes = usedMin)
                }

                repository.updateFamilyTimeData(currentData.copy(appUsages = updatedAppUsages))
                FamilyBuddyWidget().updateAll(applicationContext)
            } catch (e: Exception) {
                Log.e("MainActivity", "Error refreshing app usages", e)
            }
        }
    }

    private fun resolvePackageLabel(pkg: String): String {
        return try {
            val pm = packageManager
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(pkg, 0)
            }
            pm.getApplicationLabel(appInfo).toString().takeIf { it.isNotBlank() } ?: pkg
        } catch (e: Exception) {
            pkg
        }
    }

    override fun onResume() {
        super.onResume()
        AccessibilityAutoRecovery.tryAutoEnableAccessibility(applicationContext)
        canDrawOverlaysState.value = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(this)
        } else {
            true
        }
        hasUsageAccessState.value = checkUsageAccessPermission()
        hasCameraPermissionState.value = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        hasNotificationPermissionState.value = SetupGuideHelper.hasPostNotificationsPermission(this)
        isAccessibilityEnabledState.value = SetupGuideHelper.isAccessibilityServiceEnabled(this)
        isAccessibilityMalfunctioningState.value = SetupGuideHelper.isAccessibilityServiceMalfunctioning(this)
        unreadChatCountState.value = CommunicationDatabaseHelper.getInstance(applicationContext).getUnreadCountForViewer("child")
        refreshRealAppUsageData()
    }

    private fun stopUpdateService() {
        val intent = Intent(this, WidgetUpdateService::class.java).apply {
            action = WidgetUpdateService.ACTION_STOP
        }
        startService(intent)
    }

    private fun requestCameraPermission() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 102)
        }
    }

    private fun requestInitialRuntimePermissions() {
        val hasCamera = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        val hasNotifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val missing = computeMissingInitialRuntimePermissions(
            hasCameraPermission = hasCamera,
            hasNotificationPermission = hasNotifications,
            sdkInt = Build.VERSION.SDK_INT
        )
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), REQUEST_INITIAL_PERMISSIONS)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            REQUEST_INITIAL_PERMISSIONS -> {
                permissions.forEachIndexed { index, permission ->
                    val granted = index < grantResults.size &&
                        grantResults[index] == PackageManager.PERMISSION_GRANTED
                    when (permission) {
                        Manifest.permission.CAMERA -> hasCameraPermissionState.value = granted
                        Manifest.permission.POST_NOTIFICATIONS -> hasNotificationPermissionState.value = granted
                    }
                }
            }
            102 -> {
                hasCameraPermissionState.value = grantResults.isNotEmpty() &&
                        grantResults[0] == PackageManager.PERMISSION_GRANTED
            }
        }
    }

    private fun lifecycleScopeLaunch(block: suspend () -> Unit) {
        // Run simple launch block scoped to activity helper
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
            block()
        }
    }

    private fun updateLocalVolumeState() {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val state = VolumeState(
            mediaVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC),
            ringtoneVolume = audioManager.getStreamVolume(AudioManager.STREAM_RING),
            alarmVolume = audioManager.getStreamVolume(AudioManager.STREAM_ALARM),
            maxMediaVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
            maxRingtoneVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_RING),
            maxAlarmVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM),
            isMuted = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0
        )
        lifecycleScopeLaunch {
            repository.updateVolumeState(state)
        }
    }

    private fun isPackageInstalled(context: Context, packageName: String): Boolean {
        if (packageName.isEmpty()) return false
        return try {
            context.packageManager.getPackageInfo(packageName, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }
}

@Composable
private fun KidAlarmStatusCard(alarmConfig: AlarmClockConfig) {
    val repeatSummary = when (val summary = classifyAlarmRepeatSummary(alarmConfig.activeDays)) {
        AlarmRepeatSummary.Once -> stringResource(R.string.kid_alarm_once)
        AlarmRepeatSummary.EveryDay -> stringResource(R.string.kid_alarm_every_day)
        AlarmRepeatSummary.SchoolDays -> stringResource(R.string.kid_alarm_school_days)
        is AlarmRepeatSummary.CustomDays -> summary.isoDays.mapNotNull { day ->
            when (day) {
                1 -> stringResource(R.string.kid_alarm_day_mon)
                2 -> stringResource(R.string.kid_alarm_day_tue)
                3 -> stringResource(R.string.kid_alarm_day_wed)
                4 -> stringResource(R.string.kid_alarm_day_thu)
                5 -> stringResource(R.string.kid_alarm_day_fri)
                6 -> stringResource(R.string.kid_alarm_day_sat)
                7 -> stringResource(R.string.kid_alarm_day_sun)
                else -> null
            }
        }.joinToString(", ")
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.kid_alarm_card_title),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = repeatSummary,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.secondary
                )
                if (alarmConfig.label.isNotBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = alarmConfig.label,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = alarmConfig.formattedTime(),
                fontSize = 28.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun PauseModeBannerCard(
    pauseModeState: PauseModeState,
    nowMillis: Long
) {
    val presetIcon = when (pauseModeState.preset) {
        PauseModeState.PRESET_DINNER -> "🍽️"
        PauseModeState.PRESET_HOMEWORK -> "📚"
        else -> "⏸️"
    }
    val displayTitle = pauseModeState.label.ifBlank {
        when (pauseModeState.preset) {
            PauseModeState.PRESET_DINNER -> stringResource(R.string.pause_mode_preset_dinner)
            PauseModeState.PRESET_HOMEWORK -> stringResource(R.string.pause_mode_preset_homework)
            else -> stringResource(R.string.pause_mode_preset_custom)
        }
    }
    val remainingSeconds = pauseModeState.remainingSeconds(nowMillis)
    val countdownText = PauseModeState.formatCountdown(remainingSeconds)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.5.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = presetIcon,
                        fontSize = 26.sp
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = displayTitle,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.pause_mode_banner_subtitle),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = countdownText,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = stringResource(R.string.pause_mode_remaining_label),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }

            if (pauseModeState.allowLearningApps) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f),
                    border = androidx.compose.foundation.BorderStroke(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)
                    )
                ) {
                    Text(
                        text = stringResource(R.string.pause_mode_learning_allowed_pill),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }
    }
}
