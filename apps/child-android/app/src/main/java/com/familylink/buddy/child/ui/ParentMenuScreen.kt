package com.familylink.buddy.child.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.appwidget.updateAll
import com.familylink.buddy.child.BuildConfig
import com.familylink.buddy.child.R
import com.familylink.buddy.child.data.AppLimitsManager
import com.familylink.buddy.child.data.FamilyTimeData
import com.familylink.buddy.child.data.FamilyTimeRepository
import com.familylink.buddy.child.data.TimeBankState
import com.familylink.buddy.child.data.VolumeState
import com.familylink.buddy.child.service.CommsActivity
import com.familylink.buddy.child.service.WidgetUpdateService
import com.familylink.buddy.child.service.WifiAccessibilityHelperService
import com.familylink.buddy.child.widget.FamilyBuddyWidget
import kotlinx.coroutines.launch

internal fun formatVolumeLabel(volume: Int, maxVolume: Int, unavailableFallback: String = "N/A"): String {
    return if (volume >= 0) "$volume/$maxVolume" else unavailableFallback
}

internal fun formatShortToken(token: String, loadingFallback: String): String {
    return if (token.isNotEmpty()) {
        if (token.length > 25) {
            token.substring(0, 10) + "..." + token.substring(token.length - 10)
        } else {
            token
        }
    } else {
        loadingFallback
    }
}

@Composable
fun ParentMenuScreen(
    repository: FamilyTimeRepository,
    familyData: FamilyTimeData,
    volumeState: VolumeState,
    pairingCode: String,
    qrBitmap: Bitmap?,
    hasOverlayPermission: Boolean,
    hasUsageAccess: Boolean,
    hasCameraPermission: Boolean,
    serviceRunning: Boolean,
    isCheckingUpdate: Boolean,
    onToggleService: (Boolean) -> Unit,
    onRequestCameraPermission: () -> Unit,
    onOpenSetupWizard: () -> Unit,
    onCheckUpdates: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var hasChildPin by remember { mutableStateOf(ChildPinStore.hasPin(context)) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0C10))
            .verticalScroll(rememberScrollState())
            .padding(20.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(onClick = onDismiss) {
                Text(
                    text = stringResource(R.string.setup_wizard_back),
                    color = Color(0xFF66FCF1),
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color(0xFF45A29E).copy(alpha = 0.2f)
            ) {
                Text(
                    text = "${stringResource(R.string.setup_wizard_parent_mode)} · v${BuildConfig.VERSION_NAME}",
                    color = Color(0xFF66FCF1),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = stringResource(R.string.parent_menu_title),
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF66FCF1)
        )
        Text(
            text = stringResource(R.string.parent_menu_subtitle),
            fontSize = 13.sp,
            color = Color(0xFFC5C6C7),
            modifier = Modifier.padding(top = 2.dp, bottom = 20.dp)
        )

        // 1. Setup & Permissions Section
        Text(
            text = stringResource(R.string.parent_menu_setup_section),
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF66FCF1),
            modifier = Modifier.padding(bottom = 10.dp)
        )

        Button(
            onClick = onOpenSetupWizard,
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1F2833)),
            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF66FCF1).copy(alpha = 0.5f))
        ) {
            Text(
                text = stringResource(R.string.setup_wizard_btn),
                color = Color(0xFF66FCF1),
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp
            )
        }

        if (hasChildPin) {
            Button(
                onClick = {
                    ChildPinStore.clearPin(context)
                    hasChildPin = false
                    Toast.makeText(
                        context,
                        context.getString(R.string.child_pin_reset_toast),
                        Toast.LENGTH_SHORT
                    ).show()
                },
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1F2833)),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.5f))
            ) {
                Text(
                    text = stringResource(R.string.child_pin_reset_btn),
                    color = Color(0xFFF59E0B),
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp
                )
            }
        }

        if (!hasOverlayPermission) {
            PermissionWarningCard(
                title = stringResource(R.string.perm_title),
                desc = stringResource(R.string.perm_desc),
                btnText = stringResource(R.string.perm_btn),
                containerColor = Color(0xFF3A1C20),
                accentColor = Color(0xFFEF4444),
                onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${context.packageName}")
                        ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                        context.startActivity(intent)
                    }
                }
            )
        }

        if (!hasUsageAccess) {
            PermissionWarningCard(
                title = stringResource(R.string.perm_usage_title),
                desc = stringResource(R.string.perm_usage_desc),
                btnText = stringResource(R.string.perm_usage_btn),
                containerColor = Color(0xFF3A2D1C),
                accentColor = Color(0xFFF59E0B),
                onClick = {
                    val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                        data = Uri.parse("package:${context.packageName}")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    try {
                        context.startActivity(intent)
                    } catch (e: Exception) {
                        context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        })
                    }
                }
            )
        }

        if (!hasCameraPermission) {
            PermissionWarningCard(
                title = stringResource(R.string.perm_camera_title),
                desc = stringResource(R.string.perm_camera_desc),
                btnText = stringResource(R.string.perm_camera_btn),
                containerColor = Color(0xFF1E293B),
                accentColor = Color(0xFF38BDF8),
                onClick = onRequestCameraPermission
            )
        }

        SetupGuideCard(
            modifier = Modifier.fillMaxWidth(),
            onOpenFullDialog = onOpenSetupWizard
        )

        Spacer(modifier = Modifier.height(20.dp))

        // 2. Pairing & Volume Card
        Text(
            text = stringResource(R.string.parent_menu_pairing_section),
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF66FCF1),
            modifier = Modifier.padding(bottom = 10.dp)
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1F2833))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = stringResource(R.string.volume_card_title),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
                Spacer(modifier = Modifier.height(8.dp))
                val unavailableLabel = stringResource(R.string.volume_unavailable)
                VolumeRow(
                    label = stringResource(R.string.volume_media_label),
                    value = formatVolumeLabel(volumeState.mediaVolume, volumeState.maxMediaVolume, unavailableLabel)
                )
                VolumeRow(
                    label = stringResource(R.string.volume_ringtone_label),
                    value = formatVolumeLabel(volumeState.ringtoneVolume, volumeState.maxRingtoneVolume, unavailableLabel)
                )
                VolumeRow(
                    label = stringResource(R.string.volume_alarm_label),
                    value = formatVolumeLabel(volumeState.alarmVolume, volumeState.maxAlarmVolume, unavailableLabel)
                )

                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = stringResource(R.string.volume_device_id_label),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF66FCF1)
                )
                Spacer(modifier = Modifier.height(4.dp))

                val token = volumeState.deviceToken
                val loadingTokenText = stringResource(R.string.volume_loading_token)
                val displayToken = formatShortToken(token, loadingTokenText)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = displayToken,
                        color = Color.White,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f)
                    )
                    if (token.isNotEmpty()) {
                        Button(
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val clip = ClipData.newPlainText(context.getString(R.string.clipboard_label_device_token), token)
                                clipboard.setPrimaryClip(clip)
                                Toast.makeText(context, context.getString(R.string.toast_copied), Toast.LENGTH_SHORT).show()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF45A29E)),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text(stringResource(R.string.volume_copy_btn), fontSize = 11.sp, color = Color.White)
                        }
                    }
                }

                if (qrBitmap != null) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = stringResource(R.string.wizard_step4_qr_desc),
                            modifier = Modifier.size(130.dp).background(Color.White).padding(8.dp)
                        )
                        Spacer(modifier = Modifier.width(16.dp))
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(stringResource(R.string.pairing_code_label), color = Color(0xFFC5C6C7), fontSize = 13.sp)
                            Text(
                                text = pairingCode,
                                color = Color(0xFF66FCF1),
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // 3. Updates & Background Service
        Text(
            text = stringResource(R.string.parent_menu_updates_section),
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF66FCF1),
            modifier = Modifier.padding(bottom = 10.dp)
        )

        Button(
            onClick = onCheckUpdates,
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1F2833)),
            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF45A29E).copy(alpha = 0.5f))
        ) {
            if (isCheckingUpdate) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    color = Color(0xFF66FCF1),
                    strokeWidth = 2.dp
                )
            } else {
                Text(
                    text = stringResource(R.string.btn_check_updates),
                    color = Color(0xFF66FCF1),
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp
                )
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1F2833))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.main_sync_title), color = Color.White, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.main_sync_desc), fontSize = 11.sp, color = Color(0xFFC5C6C7))
                }
                Switch(
                    checked = serviceRunning,
                    onCheckedChange = onToggleService,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF66FCF1),
                        checkedTrackColor = Color(0xFF45A29E)
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // 4. Developer / Testing Tools
        Text(
            text = stringResource(R.string.parent_menu_dev_tools),
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF66FCF1),
            modifier = Modifier.padding(bottom = 10.dp)
        )

        val testBonusLabel = stringResource(R.string.time_bank_test_bonus)
        val testDeductLabel = stringResource(R.string.time_bank_test_deduct)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    scope.launch {
                        WifiAccessibilityHelperService.adjustGlobalTimeBankDelta(context, 15)
                        repository.recordTimeBankAdjustment(15, testBonusLabel, "⏳", applyToTodayDelta = true)
                        repository.syncFamilyTimeFromAppLimits(AppLimitsManager.getInstance(context), fallbackDeltaAmount = 15)
                        FamilyBuddyWidget().updateAll(context)
                    }
                },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF45A29E))
            ) {
                Text(stringResource(R.string.btn_add_time))
            }

            Button(
                onClick = {
                    scope.launch {
                        WifiAccessibilityHelperService.adjustGlobalTimeBankDelta(context, -15)
                        repository.recordTimeBankAdjustment(-15, testDeductLabel, "⚠️", applyToTodayDelta = true)
                        repository.syncFamilyTimeFromAppLimits(AppLimitsManager.getInstance(context), fallbackDeltaAmount = -15)
                        FamilyBuddyWidget().updateAll(context)
                    }
                },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF45A29E))
            ) {
                Text(stringResource(R.string.btn_sub_time))
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    scope.launch {
                        val newData = familyData.copy(
                            totalRemainingMinutes = 3,
                            appUsages = familyData.appUsages.map {
                                it.copy(usedMinutes = (it.limitMinutes - 3).coerceAtLeast(0))
                            }
                        )
                        repository.updateFamilyTimeData(newData)
                        FamilyBuddyWidget().updateAll(context)
                    }
                },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE53935))
            ) {
                Text(stringResource(R.string.btn_mock_alert))
            }

            Button(
                onClick = {
                    val intent = Intent(context, WidgetUpdateService::class.java).apply {
                        action = WidgetUpdateService.ACTION_MOCK_ROCKET
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startForegroundService(intent)
                    } else {
                        context.startService(intent)
                    }
                },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF6366F1))
            ) {
                Text(stringResource(R.string.btn_mock_rocket))
            }
        }

        Button(
            onClick = {
                val intent = Intent(context, CommsActivity::class.java).apply {
                    putExtra("action", "SIMULATE_RECEIVE")
                }
                context.startActivity(intent)
            },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF818CF8))
        ) {
            Text(stringResource(R.string.btn_mock_comms))
        }

        Spacer(modifier = Modifier.height(10.dp))

        Button(
            onClick = {
                scope.launch {
                    val limitsManager = AppLimitsManager.getInstance(context)
                    val prefs = context.getSharedPreferences(AppLimitsManager.PREFS_NAME, Context.MODE_PRIVATE)
                    limitsManager.resetDailyUsageAndBonuses(prefs)
                    val reset = FamilyTimeData(
                        totalRemainingMinutes = 0,
                        totalLimitMinutes = 0,
                        appUsages = emptyList(),
                        timeBankDeltaMinutes = 0,
                        baseLimitMinutes = 0
                    )
                    repository.updateFamilyTimeData(reset)
                    repository.updateTimeBankState(TimeBankState(isEnabled = true, isChildVisible = true))
                    repository.clearTimeBankTransactions()
                    if (limitsManager.getRules().categories.isNotEmpty()) {
                        repository.syncFamilyTimeFromAppLimits(limitsManager)
                    }
                    FamilyBuddyWidget().updateAll(context)
                }
            },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1F2833))
        ) {
            Text(stringResource(R.string.btn_reset_data), color = Color(0xFF66FCF1))
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun VolumeRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, color = Color(0xFFC5C6C7), fontSize = 13.sp)
        Text(text = value, color = Color.White, fontSize = 13.sp)
    }
}

@Composable
private fun PermissionWarningCard(
    title: String,
    desc: String,
    btnText: String,
    containerColor: Color,
    accentColor: Color,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = accentColor
            )
            Text(
                text = desc,
                fontSize = 12.sp,
                color = Color(0xFFE2E8F0),
                modifier = Modifier.padding(top = 4.dp, bottom = 10.dp)
            )
            Button(
                onClick = onClick,
                colors = ButtonDefaults.buttonColors(containerColor = accentColor)
            ) {
                Text(btnText, color = Color.White, fontSize = 12.sp)
            }
        }
    }
}
