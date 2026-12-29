package com.familylink.buddy.child.ui

import android.content.Context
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.familylink.buddy.child.R
import com.familylink.buddy.child.data.FamilyTimeData
import com.familylink.buddy.child.data.TimeBankState
import com.familylink.buddy.child.data.UsageTelemetryManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

const val CHILD_PIN_PREFS = "child_mode_prefs"
const val CHILD_PIN_KEY = "child_pin"

/**
 * Stores the 4-digit child-mode PIN separately from the parent anti-tamper PIN (#36).
 */
object ChildPinStore {

    fun getPin(context: Context): String? =
        context.getSharedPreferences(CHILD_PIN_PREFS, Context.MODE_PRIVATE)
            .getString(CHILD_PIN_KEY, null)

    fun setPin(context: Context, pin: String) {
        context.getSharedPreferences(CHILD_PIN_PREFS, Context.MODE_PRIVATE)
            .edit().putString(CHILD_PIN_KEY, pin).apply()
    }

    fun clearPin(context: Context) {
        context.getSharedPreferences(CHILD_PIN_PREFS, Context.MODE_PRIVATE)
            .edit().remove(CHILD_PIN_KEY).apply()
    }

    fun hasPin(context: Context): Boolean = !getPin(context).isNullOrBlank()
}

/**
 * Simplified, kid-facing snapshot of today's state (#36).
 * `remainingApps` contains display names only — no usage numbers (per simplified-app-list requirement).
 */
data class ChildSelfDashboardSummary(
    val remainingMinutes: Int,
    val bonusesTodayMinutes: Int,
    val capHitCount: Int,
    val remainingApps: List<String>
)

/**
 * Sums today's per-category cap-hit counters from the local usage telemetry snapshot (#36).
 */
fun sumCategoryCapHitsToday(usageTelemetryManager: UsageTelemetryManager?, todayDate: String): Int {
    val snapshot = usageTelemetryManager?.getSnapshot(todayDate) ?: return 0
    return snapshot.categories.values.sumOf { it.capHitCount.coerceAtLeast(0) }
}

/**
 * Pure mapping from repository state into the child-facing summary (#36).
 *
 * - Remaining minutes are clamped to `>= 0`.
 * - Bonuses only count when the Time Bank delta was recorded today.
 * - The app list shows only names of apps that still have time left.
 */
fun computeChildSelfDashboardSummary(
    familyData: FamilyTimeData,
    timeBankState: TimeBankState,
    todayDate: String,
    capHitCount: Int
): ChildSelfDashboardSummary {
    val remaining = familyData.safeRemainingMinutes
    val bonusesToday = if (timeBankState.deltaDate == todayDate) {
        timeBankState.todayDeltaMinutes.coerceAtLeast(0)
    } else {
        0
    }
    val remainingApps = familyData.appUsages
        .filter { it.remainingMinutes > 0 && it.appName.isNotBlank() }
        .map { it.appName }
        .distinct()
    return ChildSelfDashboardSummary(
        remainingMinutes = remaining,
        bonusesTodayMinutes = bonusesToday,
        capHitCount = capHitCount.coerceAtLeast(0),
        remainingApps = remainingApps
    )
}

internal fun childDashboardTodayDate(nowMillis: Long = System.currentTimeMillis()): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMillis))

/**
 * PIN-gated entry point for the child's own simplified dashboard (#36).
 * Reuses the 4-digit keypad dialog ([ParentPinDialog]) but stores the PIN separately
 * via [ChildPinStore], so it stays independent of the parent anti-tamper PIN.
 */
@Composable
fun ChildDashboardGate(
    context: Context,
    familyData: FamilyTimeData,
    timeBankState: TimeBankState,
    onDismiss: () -> Unit
) {
    var isUnlocked by remember { mutableStateOf(false) }
    var storedPin by remember { mutableStateOf(ChildPinStore.getPin(context)) }

    if (isUnlocked) {
        val todayDate = remember { childDashboardTodayDate() }
        val summary = remember(familyData, timeBankState, todayDate) {
            computeChildSelfDashboardSummary(
                familyData = familyData,
                timeBankState = timeBankState,
                todayDate = todayDate,
                capHitCount = sumCategoryCapHitsToday(
                    UsageTelemetryManager.getInstance(context),
                    todayDate
                )
            )
        }
        ChildSelfDashboardScreen(
            data = summary,
            onDismiss = onDismiss
        )
    } else {
        val mode = if (storedPin.isNullOrBlank()) ParentPinDialogMode.SET_PIN else ParentPinDialogMode.ENTER_PIN
        ParentPinDialog(
            mode = mode,
            storedPin = storedPin,
            onSuccess = { isUnlocked = true },
            onPinSet = { pin ->
                ChildPinStore.setPin(context, pin)
                storedPin = pin
                isUnlocked = true
            },
            onDismiss = onDismiss
        )
    }
}

/**
 * Simplified child-facing dashboard screen (#36): remaining minutes, today's bonus,
 * today's cap-hit count, and a name-only list of apps that still have time left.
 */
@Composable
fun ChildSelfDashboardScreen(
    data: ChildSelfDashboardSummary,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0C10))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = stringResource(R.string.child_dashboard_title),
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF66FCF1)
            )

            Spacer(modifier = Modifier.height(16.dp))

            ChildDashboardStatCard(
                label = stringResource(R.string.child_dashboard_remaining_label),
                value = stringResource(R.string.child_dashboard_remaining_minutes, data.remainingMinutes),
                valueColor = if (data.remainingMinutes > 0) Color(0xFF34D399) else Color(0xFFEF4444)
            )

            Spacer(modifier = Modifier.height(12.dp))

            ChildDashboardStatCard(
                label = stringResource(R.string.child_dashboard_bonus_label),
                value = stringResource(R.string.child_dashboard_bonus_today, data.bonusesTodayMinutes),
                valueColor = Color(0xFFF59E0B)
            )

            Spacer(modifier = Modifier.height(12.dp))

            ChildDashboardStatCard(
                label = stringResource(R.string.child_dashboard_cap_hits_label),
                value = stringResource(R.string.child_dashboard_cap_hits_today, data.capHitCount),
                valueColor = if (data.capHitCount > 0) Color(0xFFF87171) else Color(0xFF94A3B8)
            )

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = stringResource(R.string.child_dashboard_apps_title),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))

            if (data.remainingApps.isEmpty()) {
                Text(
                    text = stringResource(R.string.child_dashboard_no_apps),
                    fontSize = 13.sp,
                    color = Color(0xFF94A3B8),
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    data.remainingApps.forEach { appName ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xFF1F2833)
                        ) {
                            Text(
                                text = appName,
                                fontSize = 14.sp,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF1F2833),
                    contentColor = Color.White
                )
            ) {
                Text(
                    text = stringResource(R.string.btn_cancel),
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun ChildDashboardStatCard(
    label: String,
    value: String,
    valueColor: Color
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF161F28)),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = Color(0xFF45A29E).copy(alpha = 0.25f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = label,
                fontSize = 13.sp,
                color = Color(0xFFC5C6C7),
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = value,
                fontSize = 26.sp,
                fontWeight = FontWeight.ExtraBold,
                color = valueColor,
                textAlign = TextAlign.Center
            )
        }
    }
}
