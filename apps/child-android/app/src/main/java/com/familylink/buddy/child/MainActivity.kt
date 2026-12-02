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
import com.familylink.buddy.child.data.TimeBankHelper
import com.familylink.buddy.child.data.UpdateManager
import com.familylink.buddy.child.ui.EmptyLimitsReadyCard
import com.familylink.buddy.child.ui.ParentMenuScreen
import com.familylink.buddy.child.ui.SLICE_PALETTE
import com.familylink.buddy.child.ui.SetupGuideHelper
import com.familylink.buddy.child.ui.SharedPoolPieChartCard
import com.familylink.buddy.child.ui.SharedPoolSlice
import com.familylink.buddy.child.ui.TimeBankImpactCard
import com.familylink.buddy.child.data.FamilyTimeData
import com.familylink.buddy.child.data.FamilyTimeRepository
import com.familylink.buddy.child.service.WidgetUpdateService
import com.familylink.buddy.child.widget.FamilyBuddyWidget
import com.familylink.buddy.child.service.CommsActivity
import androidx.activity.compose.BackHandler
import com.familylink.buddy.child.ui.SetupGuideCard
import com.familylink.buddy.child.ui.SetupWizardScreen
import com.familylink.buddy.child.ui.ParentPinDialog
import com.familylink.buddy.child.ui.ParentPinDialogMode
import com.familylink.buddy.child.service.WifiAccessibilityHelperService
import com.familylink.buddy.child.service.BedtimeScheduleReceiver
import com.familylink.buddy.child.service.AlarmClockReceiver
import com.familylink.buddy.child.data.AlarmClockConfig
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

import android.provider.Settings
import android.net.Uri
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import android.content.Context
import android.media.AudioManager
import android.content.ClipboardManager
import android.content.ClipData
import android.widget.Toast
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
import java.net.URL
import java.net.HttpURLConnection
import java.io.FileOutputStream
import java.io.File
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers



class Particle(var x: Float, var y: Float, val vx: Float, val vy: Float, val size: Float, val color: Color) {
    fun update() {
        x += vx
        y += vy
    }
}

class MainActivity : ComponentActivity() {

    private lateinit var repository: FamilyTimeRepository
    private val canDrawOverlaysState = mutableStateOf(false)
    private val hasUsageAccessState = mutableStateOf(false)
    private val hasCameraPermissionState = mutableStateOf(false)
    private val isAccessibilityEnabledState = mutableStateOf(false)

    private fun playCoinSound() {
        try {
            val sampleRate = 8000
            val duration1 = 0.08
            val duration2 = 0.18
            val numSamples1 = (duration1 * sampleRate).toInt()
            val numSamples2 = (duration2 * sampleRate).toInt()
            val sample1 = DoubleArray(numSamples1)
            val sample2 = DoubleArray(numSamples2)
            val generatedSnd = ByteArray(2 * (numSamples1 + numSamples2))

            for (i in 0 until numSamples1) {
                sample1[i] = Math.sin(2 * Math.PI * i / (sampleRate / 1300.0))
            }
            for (i in 0 until numSamples2) {
                sample2[i] = Math.sin(2 * Math.PI * i / (sampleRate / 1800.0))
            }

            var idx = 0
            for (i in 0 until numSamples1) {
                val valSample = (sample1[i] * 32767).toInt()
                generatedSnd[idx++] = (valSample and 0x00ff).toByte()
                generatedSnd[idx++] = (valSample and 0xff00 ushr 8).toByte()
            }
            for (i in 0 until numSamples2) {
                val valSample = (sample2[i] * 32767).toInt()
                generatedSnd[idx++] = (valSample and 0x00ff).toByte()
                generatedSnd[idx++] = (valSample and 0xff00 ushr 8).toByte()
            }

            val audioTrack = android.media.AudioTrack(
                android.media.AudioManager.STREAM_MUSIC,
                sampleRate,
                android.media.AudioFormat.CHANNEL_OUT_MONO,
                android.media.AudioFormat.ENCODING_PCM_16BIT,
                generatedSnd.size,
                android.media.AudioTrack.MODE_STATIC
            )
            audioTrack.write(generatedSnd, 0, generatedSnd.size)
            audioTrack.play()
        } catch (e: Exception) {
            Log.e("MainActivity", "Error playing synth coin sound", e)
        }
    }

    private fun playJingleSound() {
        try {
            val sampleRate = 8000
            val duration = 0.12
            val numSamples = (duration * sampleRate).toInt()
            val generatedSnd = ByteArray(2 * numSamples * 3)

            val freqs = doubleArrayOf(523.25, 659.25, 783.99)
            var idx = 0
            for (f in freqs) {
                for (i in 0 until numSamples) {
                    val value = Math.sin(2 * Math.PI * i / (sampleRate / f))
                    val valSample = (value * 32767).toInt()
                    generatedSnd[idx++] = (valSample and 0x00ff).toByte()
                    generatedSnd[idx++] = (valSample and 0xff00 ushr 8).toByte()
                }
            }

            val audioTrack = android.media.AudioTrack(
                android.media.AudioManager.STREAM_MUSIC,
                sampleRate,
                android.media.AudioFormat.CHANNEL_OUT_MONO,
                android.media.AudioFormat.ENCODING_PCM_16BIT,
                generatedSnd.size,
                android.media.AudioTrack.MODE_STATIC
            )
            audioTrack.write(generatedSnd, 0, generatedSnd.size)
            audioTrack.play()
        } catch (e: Exception) {
            Log.e("MainActivity", "Error playing synth complete jingle", e)
        }
    }

    private fun isServiceRunning(): Boolean {
        return getSharedPreferences("widget_service_prefs", Context.MODE_PRIVATE)
            .getBoolean("service_running", false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = FamilyTimeRepository(applicationContext)

        // Attempt accessibility auto-recovery if WRITE_SECURE_SETTINGS is granted
        AccessibilityAutoRecovery.tryAutoEnableAccessibility(applicationContext)

        // Request notification permission if Android 13+
        requestNotificationPermission()

        // Request camera runtime permission
        requestCameraPermission()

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

                    // In-App Auto-Updater State
                    var isCheckingUpdate by remember { mutableStateOf(false) }
                    var showUpdateDialog by remember { mutableStateOf(false) }
                    var updateDownloadUrl by remember { mutableStateOf("") }
                    var updateVersionName by remember { mutableStateOf("") }
                    var downloadProgress by remember { mutableStateOf(-1f) }
                    var showUpToDateDialog by remember { mutableStateOf(false) }
                    var updateInfoMessage by remember { mutableStateOf("") }

                    if (showUpdateDialog) {
                        AlertDialog(
                            onDismissRequest = { if (downloadProgress < 0f) showUpdateDialog = false },
                            title = {
                                Text(
                                    text = stringResource(R.string.update_dialog_title),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 20.sp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            },
                            text = {
                                Column {
                                    Text(
                                        text = stringResource(R.string.update_dialog_desc, updateVersionName),
                                        fontSize = 14.sp,
                                        color = Color.White
                                    )
                                    if (downloadProgress >= 0f) {
                                        Spacer(modifier = Modifier.height(16.dp))
                                        LinearProgressIndicator(
                                            progress = { downloadProgress },
                                            modifier = Modifier.fillMaxWidth(),
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Text(
                                            text = stringResource(R.string.update_downloading, (downloadProgress * 100).toInt()),
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.secondary
                                        )
                                    }
                                }
                            },
                            confirmButton = {
                                Button(
                                    onClick = {
                                        if (downloadProgress < 0f) {
                                            downloadProgress = 0f
                                            scope.launch {
                                                val success = UpdateManager.downloadAndInstallApk(this@MainActivity, updateDownloadUrl) { progress ->
                                                    downloadProgress = progress
                                                }
                                                if (!success) {
                                                    downloadProgress = -1f
                                                    Toast.makeText(this@MainActivity, getString(R.string.update_error_title), Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        }
                                    },
                                    enabled = downloadProgress < 0f,
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                                ) {
                                    Text(text = stringResource(R.string.btn_download_install), color = Color.Black)
                                }
                            },
                            dismissButton = {
                                if (downloadProgress < 0f) {
                                    TextButton(onClick = { showUpdateDialog = false }) {
                                        Text(text = stringResource(R.string.btn_cancel), color = Color(0xFFC5C6C7))
                                    }
                                }
                            }
                        )
                    }

                    if (showUpToDateDialog) {
                        AlertDialog(
                            onDismissRequest = { showUpToDateDialog = false },
                            title = {
                                Text(
                                    text = stringResource(R.string.update_latest_title),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 18.sp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            },
                            text = {
                                Text(
                                    text = updateInfoMessage,
                                    fontSize = 14.sp,
                                    color = Color.White
                                )
                            },
                            confirmButton = {
                                Button(
                                    onClick = { showUpToDateDialog = false },
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary)
                                ) {
                                    Text(text = stringResource(R.string.btn_close), color = Color.White)
                                }
                            }
                        )
                    }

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

                    var showParentMenu by remember { mutableStateOf(false) }
                    var showSetupWizard by remember { mutableStateOf(false) }
                    var showPinDialog by remember { mutableStateOf(false) }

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
                            val code = if (token.length >= 6) token.take(6).uppercase() else "123456"
                            pairingCode = code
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
                                    playCoinSound()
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
                            playCoinSound()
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
                            isCheckingUpdate = true
                            val release = UpdateManager.checkLatestRelease()
                            isCheckingUpdate = false
                            if (release != null) {
                                if (release.isNewer) {
                                    updateVersionName = release.tagName
                                    updateDownloadUrl = release.downloadUrl
                                    downloadProgress = -1f
                                    showUpdateDialog = true
                                } else {
                                    updateInfoMessage = getString(R.string.update_latest_desc, BuildConfig.VERSION_NAME)
                                    showUpToDateDialog = true
                                }
                            } else {
                                updateInfoMessage = getString(R.string.update_error_desc)
                                showUpToDateDialog = true
                            }
                        }
                        Unit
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
                            isCheckingUpdate = isCheckingUpdate,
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
                                // Clean Top Bar: App Title + Subtle Parent Lock Button
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 4.dp, bottom = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(R.string.main_title),
                                        fontSize = 22.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF66FCF1)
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
                                }

                                // Minimal critical permission alert ONLY if a critical permission is missing
                                val missingCritical = buildList {
                                    if (!isAccessibilityEnabled) add(stringResource(R.string.perm_name_a11y))
                                    if (!hasOverlayPermission) add(stringResource(R.string.perm_name_overlay))
                                    if (!hasUsageAccess) add(stringResource(R.string.perm_name_usage))
                                }
                                if (missingCritical.isNotEmpty()) {
                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 14.dp)
                                            .clickable {
                                                if (!isAccessibilityEnabled) {
                                                    SetupGuideHelper.openAccessibilitySettings(this@MainActivity)
                                                } else {
                                                    openParentMenu()
                                                }
                                            },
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
                                                text = stringResource(R.string.perm_critical_banner, missingCritical.joinToString(", ")),
                                                color = Color.White,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 12.sp,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            TextButton(
                                                onClick = {
                                                    if (!isAccessibilityEnabled) {
                                                        SetupGuideHelper.openAccessibilitySettings(this@MainActivity)
                                                    } else {
                                                        openParentMenu()
                                                    }
                                                },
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

                                // Kid-Friendly Shared Pool Pie/Donut Chart + Per-App Progress
                                val limitsManager = AppLimitsManager.getInstance(applicationContext)
                                val activeRules = remember(familyData) { limitsManager.getRules() }

                                if (activeRules.categories.isNotEmpty()) {
                                    activeRules.categories.forEach { category ->
                                        val baseMin = category.dailyMinutes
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
                                            slices = categorySlices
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
                                        activeRules.categories.sumOf { it.dailyMinutes }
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
                                        onCoinTap = { playCoinSound() }
                                    )
                                    Spacer(modifier = Modifier.height(14.dp))
                                }

                                // Read-Only Kid Alarm Clock Card (tamper-proof: parent-managed only)
                                if (alarmConfig.isEnabled) {
                                    KidAlarmStatusCard(alarmConfig = alarmConfig)
                                    Spacer(modifier = Modifier.height(14.dp))
                                }

                                // Walkie-Talkie Comms Card (Clean & Kid-Friendly)
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(18.dp),
                                    colors = CardDefaults.cardColors(containerColor = Color(0xFF161F28)),
                                    border = androidx.compose.foundation.BorderStroke(
                                        width = 1.dp,
                                        color = Color(0xFF6366F1).copy(alpha = 0.25f)
                                    )
                                ) {
                                    Column(modifier = Modifier.padding(18.dp)) {
                                        Text(
                                            text = stringResource(R.string.walkie_talkie_title),
                                            fontSize = 17.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White
                                        )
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
        isAccessibilityEnabledState.value = SetupGuideHelper.isAccessibilityServiceEnabled(this)
        refreshRealAppUsageData()
    }

    private fun stopUpdateService() {
        val intent = Intent(this, WidgetUpdateService::class.java).apply {
            action = WidgetUpdateService.ACTION_STOP
        }
        startService(intent)
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val permission = Manifest.permission.POST_NOTIFICATIONS
            if (ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(permission), 1)
            }
        }
    }

    private fun requestCameraPermission() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 102)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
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
    val repeatSummary = when {
        alarmConfig.activeDays.isEmpty() -> stringResource(R.string.kid_alarm_once)
        alarmConfig.activeDays == listOf(1, 2, 3, 4, 5, 6, 7) -> stringResource(R.string.kid_alarm_every_day)
        alarmConfig.activeDays == listOf(1, 2, 3, 4, 5) -> stringResource(R.string.kid_alarm_school_days)
        else -> alarmConfig.activeDays.mapNotNull { day ->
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
