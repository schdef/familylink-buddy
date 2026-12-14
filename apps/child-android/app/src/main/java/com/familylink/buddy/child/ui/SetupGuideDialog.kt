package com.familylink.buddy.child.ui

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.ClipboardManager
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.familylink.buddy.child.data.AccessibilityAutoRecovery
import com.familylink.buddy.child.service.WifiAccessibilityHelperService
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.familylink.buddy.child.R

/**
 * Helper object providing hardware and permission state checks and intent launchers
 * for the child companion setup checklist.
 */
object SetupGuideHelper {
    private const val TAG = "SetupGuideHelper"
    private const val PREFS_NAME = "setup_guide_prefs"
    private const val KEY_FAMILY_LINK_CONFIRMED = "key_family_link_always_allowed_confirmed"

    /**
     * Pure JVM-testable helper indicating whether the accessibility service is healthy
     * (configured/bound AND live service instance connected).
     */
    fun isAccessibilityHealthOk(
        isConfiguredInSettings: Boolean,
        isServiceInstanceConnected: Boolean
    ): Boolean = isConfiguredInSettings && isServiceInstanceConnected

    /**
     * Pure JVM-testable helper indicating whether the accessibility service is in Android's
     * malfunctioning / zombie state (enabled in Settings, but service instance is not connected).
     */
    fun isAccessibilityMalfunctioning(
        isConfiguredInSettings: Boolean,
        isServiceInstanceConnected: Boolean
    ): Boolean = isConfiguredInSettings && !isServiceInstanceConnected

    /**
     * Checks if the Accessibility Service is configured as enabled in Android Secure Settings.
     */
    fun isAccessibilityServiceConfiguredInSettings(context: Context): Boolean {
        val targetService1 = "${context.packageName}/com.familylink.buddy.child.service.WifiAccessibilityHelperService"
        val targetService2 = "${context.packageName}/.service.WifiAccessibilityHelperService"

        val enabledServicesSetting = try {
            Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error checking accessibility services", e)
            null
        } ?: return false

        val colonSplitter = TextUtils.SimpleStringSplitter(':')
        colonSplitter.setString(enabledServicesSetting)

        while (colonSplitter.hasNext()) {
            val componentNameString = colonSplitter.next()
            if (componentNameString.equals(targetService1, ignoreCase = true) ||
                componentNameString.equals(targetService2, ignoreCase = true) ||
                (componentNameString.contains(context.packageName) && componentNameString.contains("WifiAccessibilityHelperService"))
            ) {
                return true
            }
        }
        return false
    }

    private fun isBoundInAccessibilityManager(context: Context): Boolean {
        return try {
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            val enabledList = am?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                ?: return false
            enabledList.any { info ->
                val serviceInfo = info.resolveInfo?.serviceInfo
                serviceInfo?.packageName == context.packageName &&
                    serviceInfo?.name == WifiAccessibilityHelperService::class.java.name
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error querying AccessibilityManager enabled services", e)
            false
        }
    }

    /**
     * Checks if the Accessibility Service is actually live and connected (not in a zombie state).
     */
    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val isServiceConnected = WifiAccessibilityHelperService.instance != null
        val isConfiguredOrBound =
            isAccessibilityServiceConfiguredInSettings(context) || isBoundInAccessibilityManager(context)
        return isAccessibilityHealthOk(
            isConfiguredInSettings = isConfiguredOrBound,
            isServiceInstanceConnected = isServiceConnected
        )
    }

    /**
     * Returns true when Accessibility is enabled in Settings, yet the live service instance is not bound.
     */
    fun isAccessibilityServiceMalfunctioning(context: Context): Boolean {
        return isAccessibilityMalfunctioning(
            isConfiguredInSettings = isAccessibilityServiceConfiguredInSettings(context),
            isServiceInstanceConnected = WifiAccessibilityHelperService.instance != null
        )
    }

    /**
     * Checks if battery optimization is disabled for this app.
     */
    fun isBatteryOptimizationIgnored(context: Context): Boolean {
        return try {
            val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true
            } else {
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error checking battery optimization", e)
            false
        }
    }

    /**
     * Checks if Do Not Disturb (Notification Policy) access is granted.
     */
    fun isNotificationPolicyAccessGranted(context: Context): Boolean {
        return try {
            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                notificationManager?.isNotificationPolicyAccessGranted == true
            } else {
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error checking notification policy access", e)
            false
        }
    }

    /**
     * Pure SharedPreferences overload checking whether the parent/user acknowledged marking
     * the app as "Always Allowed" in Google Family Link.
     */
    internal fun isFamilyLinkAlwaysAllowedAcknowledged(prefs: SharedPreferences): Boolean {
        return prefs.getBoolean(KEY_FAMILY_LINK_CONFIRMED, false)
    }

    /**
     * Pure SharedPreferences overload persisting the acknowledgment state for Google Family Link
     * "Always Allowed".
     */
    internal fun setFamilyLinkAlwaysAllowedAcknowledged(prefs: SharedPreferences, acknowledged: Boolean) {
        prefs.edit().putBoolean(KEY_FAMILY_LINK_CONFIRMED, acknowledged).apply()
    }

    /**
     * Checks if the parent/user has acknowledged marking the app as "Always Allowed" in Google Family Link.
     */
    fun isFamilyLinkAlwaysAllowedAcknowledged(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return isFamilyLinkAlwaysAllowedAcknowledged(prefs)
    }

    /**
     * Persists the acknowledgment state for Google Family Link "Always Allowed".
     */
    fun setFamilyLinkAlwaysAllowedAcknowledged(context: Context, acknowledged: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        setFamilyLinkAlwaysAllowedAcknowledged(prefs, acknowledged)
    }

    /**
     * Opens Android Accessibility Settings.
     */
    fun openAccessibilitySettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to open accessibility settings", e)
            Toast.makeText(context, context.getString(R.string.setup_toast_a11y_err), Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Requests battery optimization exemption or opens battery settings.
     */
    fun requestIgnoreBatteryOptimization(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:${context.packageName}")
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                context.startActivity(intent)
            } catch (e: Exception) {
                Log.w(TAG, "Direct battery optimization request failed, falling back to general settings", e)
                try {
                    val fallbackIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    }
                    context.startActivity(fallbackIntent)
                } catch (fallbackEx: Exception) {
                    Log.e(TAG, "Failed to open battery optimization settings", fallbackEx)
                    Toast.makeText(context, context.getString(R.string.setup_toast_battery_err), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    /**
     * Opens Do Not Disturb / Notification Policy Access settings.
     */
    fun openNotificationPolicySettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                context.startActivity(intent)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to open notification policy access settings", e)
                Toast.makeText(context, context.getString(R.string.setup_toast_dnd_err), Toast.LENGTH_SHORT).show()
            }
        }
    }

    /**
     * Checks if the app is permitted to schedule exact wakeup alarms.
     */
    fun canScheduleExactAlarms(context: Context): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
                alarmManager?.canScheduleExactAlarms() == true
            } else {
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error checking exact alarm permission", e)
            false
        }
    }

    /**
     * Checks if the app can show full-screen alarm notifications over the lock screen (Android 14+).
     */
    fun canUseFullScreenIntent(context: Context): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                notificationManager?.canUseFullScreenIntent() == true
            } else {
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error checking full-screen intent permission", e)
            false
        }
    }

    /**
     * Opens system Exact Alarm ("Alarms & reminders") permission settings on Android 12+.
     */
    fun openExactAlarmSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                    data = Uri.parse("package:${context.packageName}")
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                context.startActivity(intent)
                return
            } catch (e: Exception) {
                Log.w(TAG, "Failed to open exact alarm settings, falling back to app details", e)
            }
        }
        openAppDetailsSettings(context)
    }

    /**
     * Opens system Full-Screen Intent permission settings on Android 14+.
     */
    fun openFullScreenIntentSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                    data = Uri.parse("package:${context.packageName}")
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                context.startActivity(intent)
                return
            } catch (e: Exception) {
                Log.w(TAG, "Failed to open full-screen intent settings, falling back to app details", e)
            }
        }
        openAppDetailsSettings(context)
    }

    /**
     * Checks if system notifications (and `POST_NOTIFICATIONS` on Android 13+) are enabled for the app.
     */
    fun hasPostNotificationsPermission(context: Context): Boolean {
        return try {
            val runtimeGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
            runtimeGranted && NotificationManagerCompat.from(context).areNotificationsEnabled()
        } catch (e: Exception) {
            Log.e(TAG, "Error checking POST_NOTIFICATIONS permission", e)
            false
        }
    }

    /**
     * Opens Android App Notification Settings for FamilyLink Buddy.
     */
    fun openAppNotificationSettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
            return
        } catch (e: Exception) {
            Log.w(TAG, "Failed to open app notification settings, falling back to app details", e)
        }
        openAppDetailsSettings(context)
    }

    /**
     * Opens Android Application Details Settings.
     */
    fun openAppDetailsSettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to open app details settings", e)
        }
    }
}

/**
 * Clean Jetpack Compose Dialog that presents the complete child companion setup checklist.
 */
@Composable
fun SetupGuideDialog(
    onDismissRequest: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.90f)
                .padding(vertical = 16.dp),
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF161F28),
            tonalElevation = 8.dp
        ) {
            SetupGuideContent(
                isDialog = true,
                onDismiss = onDismissRequest
            )
        }
    }
}

/**
 * Embedded Jetpack Compose Card representing the Setup Guide Checklist.
 * Can be embedded directly inside MainActivity or any settings screen.
 */
@Composable
fun SetupGuideCard(
    modifier: Modifier = Modifier,
    onOpenFullDialog: (() -> Unit)? = null
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1F2833))
    ) {
        SetupGuideContent(
            modifier = Modifier.padding(16.dp),
            isDialog = false,
            onOpenFullDialog = onOpenFullDialog
        )
    }
}

/**
 * Internal reusable content layout for the Setup Guide checklist.
 */
@Composable
fun SetupGuideContent(
    modifier: Modifier = Modifier,
    isDialog: Boolean = false,
    onDismiss: (() -> Unit)? = null,
    onOpenFullDialog: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isServiceConnected by WifiAccessibilityHelperService.isConnectedFlow.collectAsState()

    var isAccessibilityEnabled by remember { mutableStateOf(SetupGuideHelper.isAccessibilityServiceEnabled(context)) }
    var isAccessibilityMalfunctioning by remember { mutableStateOf(SetupGuideHelper.isAccessibilityServiceMalfunctioning(context)) }
    var isBatteryOptIgnored by remember { mutableStateOf(SetupGuideHelper.isBatteryOptimizationIgnored(context)) }
    var isDndGranted by remember { mutableStateOf(SetupGuideHelper.isNotificationPolicyAccessGranted(context)) }
    var isFamilyLinkAcknowledged by remember { mutableStateOf(SetupGuideHelper.isFamilyLinkAlwaysAllowedAcknowledged(context)) }

    LaunchedEffect(isServiceConnected) {
        isAccessibilityEnabled = SetupGuideHelper.isAccessibilityServiceEnabled(context)
        isAccessibilityMalfunctioning = SetupGuideHelper.isAccessibilityServiceMalfunctioning(context)
    }

    // Re-evaluate states automatically when returning from system settings
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isAccessibilityEnabled = SetupGuideHelper.isAccessibilityServiceEnabled(context)
                isAccessibilityMalfunctioning = SetupGuideHelper.isAccessibilityServiceMalfunctioning(context)
                isBatteryOptIgnored = SetupGuideHelper.isBatteryOptimizationIgnored(context)
                isDndGranted = SetupGuideHelper.isNotificationPolicyAccessGranted(context)
                isFamilyLinkAcknowledged = SetupGuideHelper.isFamilyLinkAlwaysAllowedAcknowledged(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val completedCount = (if (isAccessibilityEnabled) 1 else 0) +
            (if (isFamilyLinkAcknowledged) 1 else 0) +
            (if (isBatteryOptIgnored) 1 else 0) +
            (if (isDndGranted) 1 else 0)

    val allCompleted = completedCount == 4
    val scrollState = rememberScrollState()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(if (isDialog) Modifier.padding(20.dp).verticalScroll(scrollState) else Modifier)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.setup_guide_title),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF66FCF1)
                )
                Text(
                    text = stringResource(R.string.setup_guide_subtitle),
                    fontSize = 13.sp,
                    color = Color(0xFFC5C6C7)
                )
            }

            if (isDialog && onDismiss != null) {
                IconButton(onClick = onDismiss) {
                    Text(text = "✕", fontSize = 18.sp, color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Progress bar indicator
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = if (allCompleted) Color(0xFF064E3B).copy(alpha = 0.6f) else Color(0xFF0B0C10)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (allCompleted) {
                        stringResource(R.string.setup_progress_complete)
                    } else {
                        stringResource(R.string.setup_progress_count, completedCount, 4)
                    },
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (allCompleted) Color(0xFF10B981) else Color(0xFFE2E8F0)
                )

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (allCompleted) Color(0xFF10B981) else Color(0xFF45A29E).copy(alpha = 0.25f)
                ) {
                    Text(
                        text = "${(completedCount * 100) / 4}%",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (allCompleted) Color.Black else Color(0xFF66FCF1),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // 1. WLAN-Nachtruhe Helfer (Accessibility Service)
        SetupItemCard(
            itemNumber = 1,
            title = stringResource(R.string.setup_guide_item1_title),
            subtitle = if (isAccessibilityMalfunctioning) {
                stringResource(R.string.setup_guide_item1_malfunctioning_subtitle)
            } else {
                stringResource(R.string.setup_guide_item1_subtitle)
            },
            description = if (isAccessibilityMalfunctioning) {
                stringResource(R.string.setup_guide_item1_malfunctioning_desc)
            } else {
                stringResource(R.string.setup_guide_item1_desc)
            },
            isCompleted = isAccessibilityEnabled,
            isWarning = isAccessibilityMalfunctioning,
            actionButtonText = when {
                isAccessibilityEnabled -> stringResource(R.string.setup_guide_item1_active)
                isAccessibilityMalfunctioning -> stringResource(R.string.setup_guide_item1_fix)
                else -> stringResource(R.string.setup_guide_item1_enable)
            },
            onActionClick = {
                WifiAccessibilityHelperService.unlockAntiTamper()
                SetupGuideHelper.openAccessibilitySettings(context)
            },
            secondaryActionText = stringResource(R.string.setup_guide_item1_app_info),
            onSecondaryActionClick = {
                WifiAccessibilityHelperService.unlockAntiTamper()
                SetupGuideHelper.openAppDetailsSettings(context)
            }
        )

        Spacer(modifier = Modifier.height(12.dp))

        // 2. Google Family Link: 'Immer zulassen'
        SetupItemCard(
            itemNumber = 2,
            title = stringResource(R.string.setup_guide_item2_title),
            subtitle = stringResource(R.string.setup_guide_item2_subtitle),
            description = stringResource(R.string.setup_guide_item2_desc),
            isCompleted = isFamilyLinkAcknowledged,
            actionButtonText = if (isFamilyLinkAcknowledged) {
                stringResource(R.string.setup_guide_item2_confirmed)
            } else {
                stringResource(R.string.setup_guide_item2_mark)
            },
            onActionClick = {
                val newState = !isFamilyLinkAcknowledged
                isFamilyLinkAcknowledged = newState
                SetupGuideHelper.setFamilyLinkAlwaysAllowedAcknowledged(context, newState)
            },
            secondaryActionText = stringResource(R.string.setup_guide_item2_details),
            onSecondaryActionClick = {
                SetupGuideHelper.openAppDetailsSettings(context)
            }
        )

        Spacer(modifier = Modifier.height(12.dp))

        // 3. Akku-Optimierung deaktiviert
        SetupItemCard(
            itemNumber = 3,
            title = stringResource(R.string.setup_guide_item3_title),
            subtitle = stringResource(R.string.setup_guide_item3_subtitle),
            description = stringResource(R.string.setup_guide_item3_desc),
            isCompleted = isBatteryOptIgnored,
            actionButtonText = if (isBatteryOptIgnored) {
                stringResource(R.string.setup_guide_item3_disabled)
            } else {
                stringResource(R.string.setup_guide_item3_exempt)
            },
            onActionClick = {
                SetupGuideHelper.requestIgnoreBatteryOptimization(context)
            }
        )

        Spacer(modifier = Modifier.height(12.dp))

        // 4. Nicht-Stören-Zugriff (DND)
        SetupItemCard(
            itemNumber = 4,
            title = stringResource(R.string.setup_guide_item4_title),
            subtitle = stringResource(R.string.setup_guide_item4_subtitle),
            description = stringResource(R.string.setup_guide_item4_desc),
            isCompleted = isDndGranted,
            actionButtonText = if (isDndGranted) {
                stringResource(R.string.setup_guide_item4_granted)
            } else {
                stringResource(R.string.setup_guide_item4_grant)
            },
            onActionClick = {
                SetupGuideHelper.openNotificationPolicySettings(context)
            }
        )

        Spacer(modifier = Modifier.height(12.dp))

        // Permanent Accessibility (Survive Updates) via ADB
        PermanentAccessibilityCard()

        if (isDialog && onDismiss != null) {
            Spacer(modifier = Modifier.height(20.dp))
            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF45A29E)),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(
                    text = if (allCompleted) {
                        stringResource(R.string.setup_guide_close)
                    } else {
                        stringResource(R.string.setup_guide_later)
                    },
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
        } else if (!isDialog && onOpenFullDialog != null) {
            Spacer(modifier = Modifier.height(14.dp))
            OutlinedButton(
                onClick = onOpenFullDialog,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = Color(0xFF66FCF1)
                )
            ) {
                Text(stringResource(R.string.setup_guide_open_full), fontSize = 13.sp, color = Color(0xFF66FCF1))
            }
        }
    }
}

/**
 * Individual checklist row / card component.
 */
@Composable
private fun SetupItemCard(
    itemNumber: Int,
    title: String,
    subtitle: String,
    description: String,
    isCompleted: Boolean,
    actionButtonText: String,
    onActionClick: () -> Unit,
    isWarning: Boolean = false,
    secondaryActionText: String? = null,
    onSecondaryActionClick: (() -> Unit)? = null
) {
    var expanded by remember { mutableStateOf(!isCompleted) }
    LaunchedEffect(isCompleted) {
        if (!isCompleted) {
            expanded = true
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(
                width = 1.dp,
                color = if (isCompleted) Color(0xFF10B981).copy(alpha = 0.35f) else Color(0xFFF59E0B).copy(alpha = 0.3f),
                shape = RoundedCornerShape(12.dp)
            ),
        color = if (isCompleted) Color(0xFF13221B) else Color(0xFF1F2229)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Status / Number badge
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(
                            if (isCompleted) Color(0xFF10B981) else Color(0xFFF59E0B).copy(alpha = 0.2f)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (isCompleted) "✓" else "$itemNumber",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = if (isCompleted) Color.Black else Color(0xFFF59E0B)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isCompleted) Color(0xFFE2E8F0) else Color.White
                    )
                    Text(
                        text = subtitle,
                        fontSize = 12.sp,
                        color = when {
                            isCompleted -> Color(0xFF10B981)
                            isWarning -> Color(0xFFF59E0B)
                            else -> Color(0xFFC5C6C7)
                        }
                    )
                }

                // Expand indicator
                Text(
                    text = if (expanded) "▲" else "▼",
                    fontSize = 12.sp,
                    color = Color(0xFFC5C6C7),
                    modifier = Modifier.padding(start = 6.dp)
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.padding(top = 10.dp)) {
                    Text(
                        text = description,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        color = Color(0xFFCBD5E1),
                        modifier = Modifier.padding(bottom = 12.dp)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (secondaryActionText != null && onSecondaryActionClick != null) {
                            OutlinedButton(
                                onClick = onSecondaryActionClick,
                                modifier = Modifier.padding(end = 8.dp),
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = Color(0xFF66FCF1)
                                )
                            ) {
                                Text(text = secondaryActionText, fontSize = 12.sp)
                            }
                        }

                        Button(
                            onClick = onActionClick,
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isCompleted) Color(0xFF10B981) else Color(0xFFF59E0B)
                            )
                        ) {
                            Text(
                                text = actionButtonText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isCompleted) Color.Black else Color.Black
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Reusable Card for Permanent Accessibility (Survive Updates) via WRITE_SECURE_SETTINGS & ADB.
 */
@Composable
fun PermanentAccessibilityCard(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var isGranted by remember { mutableStateOf(AccessibilityAutoRecovery.isWriteSecureSettingsGranted(context)) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isGranted = AccessibilityAutoRecovery.isWriteSecureSettingsGranted(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    var expanded by remember { mutableStateOf(!isGranted) }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(
                width = 1.dp,
                color = if (isGranted) Color(0xFF10B981).copy(alpha = 0.35f) else Color(0xFF6366F1).copy(alpha = 0.3f),
                shape = RoundedCornerShape(12.dp)
            ),
        color = if (isGranted) Color(0xFF13221B) else Color(0xFF1F2229)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(
                            if (isGranted) Color(0xFF10B981) else Color(0xFF6366F1).copy(alpha = 0.2f)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (isGranted) "✓" else "⚡",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = if (isGranted) Color.Black else Color(0xFF818CF8)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.perm_a11y_title),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isGranted) Color(0xFFE2E8F0) else Color.White
                    )
                    Text(
                        text = if (isGranted) {
                            stringResource(R.string.perm_a11y_status_granted)
                        } else {
                            stringResource(R.string.perm_a11y_status_optional)
                        },
                        fontSize = 12.sp,
                        color = if (isGranted) Color(0xFF10B981) else Color(0xFFF59E0B)
                    )
                }

                Text(
                    text = if (expanded) "▲" else "▼",
                    fontSize = 12.sp,
                    color = Color(0xFFC5C6C7),
                    modifier = Modifier.padding(start = 6.dp)
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.padding(top = 10.dp)) {
                    Text(
                        text = stringResource(R.string.perm_a11y_desc),
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        color = Color(0xFFCBD5E1),
                        modifier = Modifier.padding(bottom = 10.dp)
                    )

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFF0B0C10)
                    ) {
                        Text(
                            text = stringResource(R.string.perm_a11y_adb_command),
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = Color(0xFF66FCF1),
                            modifier = Modifier.padding(10.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val command = context.getString(R.string.perm_a11y_adb_command)
                                val clip = ClipData.newPlainText(context.getString(R.string.clipboard_label_adb_command), command)
                                clipboard.setPrimaryClip(clip)
                                Toast.makeText(context, context.getString(R.string.perm_a11y_copied_toast), Toast.LENGTH_SHORT).show()
                            },
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF45A29E))
                        ) {
                            Text(
                                text = stringResource(R.string.perm_a11y_copy_cmd),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }
                }
            }
        }
    }
}
