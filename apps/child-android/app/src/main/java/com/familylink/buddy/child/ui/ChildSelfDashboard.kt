package com.familylink.buddy.child.ui

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.familylink.buddy.child.R
import com.familylink.buddy.child.data.AppLimitsManager
import com.familylink.buddy.child.data.AppUsage
import com.familylink.buddy.child.data.DailyUsageSnapshot
import com.familylink.buddy.child.data.FamilyTimeData
import com.familylink.buddy.child.data.ParentPinManager
import com.familylink.buddy.child.data.TimeBankState
import com.familylink.buddy.child.data.UsageTelemetryManager
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

const val CHILD_PIN_PREFS = "child_mode_prefs"
const val CHILD_PIN_KEY = "child_pin"

/**
 * Stores the 4-digit child-mode PIN separately from the parent anti-tamper PIN (#36).
 */
object ChildPinStore {

    internal fun getPin(prefs: SharedPreferences): String? =
        prefs.getString(CHILD_PIN_KEY, null)

    internal fun setPin(prefs: SharedPreferences, pin: String): Boolean {
        if (!ParentPinManager.isValidPinFormat(pin)) return false
        prefs.edit().putString(CHILD_PIN_KEY, pin).apply()
        return true
    }

    internal fun clearPin(prefs: SharedPreferences) {
        prefs.edit().remove(CHILD_PIN_KEY).apply()
    }

    internal fun hasPin(prefs: SharedPreferences): Boolean = !getPin(prefs).isNullOrBlank()

    fun getPin(context: Context): String? =
        getPin(context.getSharedPreferences(CHILD_PIN_PREFS, Context.MODE_PRIVATE))

    fun setPin(context: Context, pin: String): Boolean =
        setPin(context.getSharedPreferences(CHILD_PIN_PREFS, Context.MODE_PRIVATE), pin)

    fun clearPin(context: Context) {
        clearPin(context.getSharedPreferences(CHILD_PIN_PREFS, Context.MODE_PRIVATE))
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
 * Sums per-category cap-hit counters from a daily usage telemetry snapshot (#36).
 */
fun sumCategoryCapHits(snapshot: DailyUsageSnapshot?): Int {
    if (snapshot == null) return 0
    return snapshot.categories.values.sumOf { it.capHitCount.coerceAtLeast(0) }
}

/**
 * Sums both per-category and per-app cap-hit counters from a daily usage telemetry snapshot (#36).
 */
fun sumTotalCapHits(snapshot: DailyUsageSnapshot?): Int {
    if (snapshot == null) return 0
    val categoryHits = sumCategoryCapHits(snapshot)
    val packageAppCapHits = snapshot.packages.values.sumOf { it.blockedAppCapCount.coerceAtLeast(0) }
    return categoryHits + packageAppCapHits
}

/**
 * Sums today's per-category cap-hit counters from the local usage telemetry snapshot (#36).
 */
fun sumCategoryCapHitsToday(usageTelemetryManager: UsageTelemetryManager?, todayDate: String): Int =
    sumCategoryCapHits(usageTelemetryManager?.getSnapshot(todayDate))

/**
 * Sums today's per-category and per-app cap-hit counters from the local usage telemetry snapshot (#36).
 */
fun sumTotalCapHitsToday(usageTelemetryManager: UsageTelemetryManager?, todayDate: String): Int =
    sumTotalCapHits(usageTelemetryManager?.getSnapshot(todayDate))

private fun isChildPackageInstalled(context: Context, packageName: String): Boolean {
    if (packageName.isEmpty()) return false
    return try {
        context.packageManager.getPackageInfo(packageName, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }
}

/**
 * Computes effective remaining minutes for an app, clamping against its shared category pool
 * when [AppUsage.categoryRemainingMinutes] is populated (consistent with `FamilyBuddyWidget`).
 */
internal fun effectiveAppRemainingMinutes(app: AppUsage): Int {
    if (app.categoryRemainingMinutes >= 0) {
        val categoryRemaining = app.categoryRemainingMinutes.coerceAtLeast(0)
        return if (app.hasIndividualCap) {
            minOf(app.remainingMinutes, categoryRemaining)
        } else {
            categoryRemaining
        }
    }
    return app.remainingMinutes
}

/**
 * Pure mapping from repository state into the child-facing summary (#36).
 *
 * - Remaining minutes are clamped to `>= 0`.
 * - Bonuses prefer `familyData.timeBankDeltaMinutes` when categories exist (capturing parent-granted
 *   bonus minutes via `POST /add_bonus_minutes`), falling back to today's Time Bank delta.
 * - The app list shows only names of installed, non-blacklisted apps in active time windows that
 *   still have time left after clamping to their shared category pool.
 */
fun computeChildSelfDashboardSummary(
    familyData: FamilyTimeData,
    timeBankState: TimeBankState,
    todayDate: String,
    capHitCount: Int,
    blacklistedPackages: Set<String> = emptySet(),
    isPackageInstalled: (String) -> Boolean = { true }
): ChildSelfDashboardSummary {
    val remaining = familyData.safeRemainingMinutes
    val rawBonusDelta = if (familyData.categories.isNotEmpty() && familyData.timeBankDeltaMinutes != 0) {
        familyData.timeBankDeltaMinutes
    } else {
        timeBankState.effectiveTodayDelta(todayDate)
    }
    val bonusesToday = rawBonusDelta.coerceAtLeast(0)
    val outsideWindowCategoryIds = familyData.categories
        .filter { it.isOutsideTimeWindow }
        .map { it.id }
        .toSet()
    val remainingApps = familyData.appUsages
        .filter { app ->
            app.appName.isNotBlank() &&
                isPackageInstalled(app.packageName) &&
                app.packageName !in blacklistedPackages &&
                app.categoryId !in outsideWindowCategoryIds &&
                effectiveAppRemainingMinutes(app) > 0
        }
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
        var todayDate by remember { mutableStateOf(childDashboardTodayDate()) }
        var refreshTick by remember { mutableIntStateOf(0) }
        LaunchedEffect(isUnlocked) {
            while (true) {
                delay(60_000L)
                val current = childDashboardTodayDate()
                if (current != todayDate) {
                    todayDate = current
                }
                refreshTick++
            }
        }
        val blacklistedPackages = remember(familyData, todayDate, refreshTick) {
            AppLimitsManager.getInstance(context).getRules().blacklistedPackages
        }
        val summary = remember(familyData, timeBankState, todayDate, blacklistedPackages, refreshTick) {
            computeChildSelfDashboardSummary(
                familyData = familyData,
                timeBankState = timeBankState,
                todayDate = todayDate,
                capHitCount = sumTotalCapHitsToday(
                    UsageTelemetryManager.getInstance(context),
                    todayDate
                ),
                blacklistedPackages = blacklistedPackages,
                isPackageInstalled = { pkg -> isChildPackageInstalled(context, pkg) }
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
            titleEnterRes = R.string.child_pin_dialog_title_enter,
            titleSetRes = R.string.child_pin_dialog_title_set,
            titleConfirmRes = R.string.child_pin_dialog_title_confirm,
            subtitleEnterRes = R.string.child_pin_dialog_subtitle_enter,
            subtitleSetRes = R.string.child_pin_dialog_subtitle_set,
            subtitleConfirmRes = R.string.child_pin_dialog_subtitle_confirm,
            iconEnter = "🎨",
            iconSet = "🔑",
            onSuccess = { isUnlocked = true },
            onPinSet = { pin ->
                if (ChildPinStore.setPin(context, pin)) {
                    storedPin = pin
                    isUnlocked = true
                }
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
    val colorScheme = MaterialTheme.colorScheme
    // Material 3 Surface consumes non-scroll taps so gestures cannot pass through to the main screen behind.
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = stringResource(R.string.child_dashboard_title),
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = colorScheme.primary
            )

            Spacer(modifier = Modifier.height(16.dp))

            ChildDashboardStatCard(
                label = stringResource(R.string.child_dashboard_remaining_label),
                value = stringResource(R.string.child_dashboard_remaining_minutes, data.remainingMinutes),
                valueColor = if (data.remainingMinutes > 0) colorScheme.primary else colorScheme.error
            )

            Spacer(modifier = Modifier.height(12.dp))

            ChildDashboardStatCard(
                label = stringResource(R.string.child_dashboard_bonus_label),
                value = stringResource(R.string.child_dashboard_bonus_today, data.bonusesTodayMinutes),
                valueColor = colorScheme.tertiary
            )

            Spacer(modifier = Modifier.height(12.dp))

            ChildDashboardStatCard(
                label = stringResource(R.string.child_dashboard_cap_hits_label),
                value = pluralStringResource(R.plurals.child_dashboard_cap_hits_today, data.capHitCount, data.capHitCount),
                valueColor = if (data.capHitCount > 0) colorScheme.error else colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = stringResource(R.string.child_dashboard_apps_title),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = colorScheme.onBackground,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))

            if (data.remainingApps.isEmpty()) {
                Text(
                    text = stringResource(R.string.child_dashboard_no_apps),
                    fontSize = 13.sp,
                    color = colorScheme.onSurfaceVariant,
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
                            color = colorScheme.surface
                        ) {
                            Text(
                                text = appName,
                                fontSize = 14.sp,
                                color = colorScheme.onSurface,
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
                    containerColor = colorScheme.surface,
                    contentColor = colorScheme.onSurface
                )
            ) {
                Text(
                    text = stringResource(R.string.btn_close),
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
    val colorScheme = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = colorScheme.secondary.copy(alpha = 0.25f)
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
                color = colorScheme.onSurfaceVariant,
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
