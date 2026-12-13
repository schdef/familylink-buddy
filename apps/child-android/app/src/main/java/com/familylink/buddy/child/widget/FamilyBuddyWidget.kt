package com.familylink.buddy.child.widget

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.*
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.*
import androidx.glance.text.*
import androidx.glance.unit.ColorProvider
import com.familylink.buddy.child.R
import com.familylink.buddy.child.data.AppUsage
import com.familylink.buddy.child.data.CommunicationDatabaseHelper
import com.familylink.buddy.child.data.FamilyTimeData
import com.familylink.buddy.child.data.FamilyTimeRepository
import java.text.SimpleDateFormat
import java.util.*

import kotlinx.coroutines.flow.first
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState

import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import com.familylink.buddy.child.data.TimeBankHelper
import com.familylink.buddy.child.data.TimeBankState
import com.familylink.buddy.child.MainActivity
import com.familylink.buddy.child.service.CommsActivity

class FamilyBuddyWidget : GlanceAppWidget() {

    companion object {
        internal enum class WidgetProgressSeverity {
            CRITICAL,
            WARNING,
            NORMAL
        }

        internal data class WidgetAppRowState(
            val isUnlimited: Boolean,
            val actualRemainingMinutes: Int,
            val appPercent: Float,
            val severity: WidgetProgressSeverity
        )

        internal fun computeWidgetProgress(remainingMinutes: Int, limitMinutes: Int): Float {
            return if (limitMinutes > 0) {
                (remainingMinutes.toFloat() / limitMinutes.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
        }

        internal fun selectTopWidgetApps(
            appUsages: List<AppUsage>,
            isInstalled: (String) -> Boolean = { true },
            maxCount: Int = 3
        ): List<AppUsage> {
            return appUsages
                .filter { (it.usedMinutes > 0 || it.limitMinutes < 1440) && isInstalled(it.packageName) }
                .sortedWith(
                    compareByDescending<AppUsage> { it.limitMinutes < 1440 }
                        .thenByDescending { it.usedMinutes }
                )
                .take(maxCount)
        }

        internal fun computeAppRowState(
            app: AppUsage,
            deviceRemainingMinutes: Int,
            deviceRemainingPercent: Float
        ): WidgetAppRowState {
            val isUnlimited = app.limitMinutes >= 1440
            val actualRemaining = if (isUnlimited) {
                deviceRemainingMinutes.coerceAtLeast(0)
            } else {
                minOf(app.remainingMinutes, deviceRemainingMinutes.coerceAtLeast(0))
            }
            val appPercent = if (isUnlimited) {
                deviceRemainingPercent
            } else {
                if (app.limitMinutes > 0) {
                    (actualRemaining.toFloat() / app.limitMinutes.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
            }
            val severity = when {
                actualRemaining <= 3 -> WidgetProgressSeverity.CRITICAL
                actualRemaining <= 10 -> WidgetProgressSeverity.WARNING
                else -> WidgetProgressSeverity.NORMAL
            }
            return WidgetAppRowState(
                isUnlimited = isUnlimited,
                actualRemainingMinutes = actualRemaining,
                appPercent = appPercent,
                severity = severity
            )
        }
    }

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appContext = context.applicationContext
        val repository = FamilyTimeRepository(appContext)
        val unreadChatCount = try {
            CommunicationDatabaseHelper.getInstance(appContext).getUnreadCountForViewer("child")
        } catch (_: Throwable) {
            0
        }

        provideContent {
            val dataState by repository.familyTimeData.collectAsState(FamilyTimeData())
            val timeBankState by repository.timeBankState.collectAsState(TimeBankState())
            // Build the widget UI
            WidgetContent(context, dataState, timeBankState, unreadChatCount)
        }
    }

    @Composable
    private fun WidgetContent(
        context: Context,
        data: FamilyTimeData,
        timeBankState: TimeBankState,
        unreadChatCount: Int = 0
    ) {
        val remainingMinutes = data.safeRemainingMinutes
        val limitMinutes = data.totalLimitMinutes
        val lastUpdated = data.lastUpdatedMillis

        val remainingPercent = computeWidgetProgress(remainingMinutes, limitMinutes)

        val formattedTime = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(lastUpdated))

        // Root container (premium dark blue/black scheme)
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(ColorProvider(Color(0xFF0F1016)))
                .padding(12.dp)
                .clickable(actionStartActivity<MainActivity>())
        ) {
            // Header
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Pulse Green Status Indicator
                Box(
                    modifier = GlanceModifier
                        .size(8.dp)
                        .background(ColorProvider(Color(0xFF22C55E)))
                ) {}
                Spacer(modifier = GlanceModifier.width(6.dp))
                Text(
                    text = context.getString(R.string.widget_header),
                    style = TextStyle(
                        color = ColorProvider(Color(0xFF94A3B8)),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                )
                Spacer(modifier = GlanceModifier.width(8.dp))
                // 💬 Chat Action Button (with unread count when present)
                val chatLabel = if (unreadChatCount > 0) {
                    context.getString(R.string.widget_talk_action_unread, unreadChatCount)
                } else {
                    context.getString(R.string.widget_talk_action)
                }
                val chatLabelColor = if (unreadChatCount > 0) Color(0xFF66FCF1) else Color(0xFF818CF8)
                Text(
                    text = chatLabel,
                    style = TextStyle(
                        color = ColorProvider(chatLabelColor),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    modifier = GlanceModifier
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                        .clickable(actionStartActivity<CommsActivity>())
                )
                Spacer(modifier = GlanceModifier.defaultWeight())
                Text(
                    text = context.getString(R.string.widget_sync, formattedTime),
                    style = TextStyle(
                        color = ColorProvider(Color(0xFF64748B)),
                        fontSize = 10.sp
                    )
                )
            }

            Spacer(modifier = GlanceModifier.height(10.dp))

            // Large remaining time text
            Text(
                text = if (limitMinutes > 0) {
                    context.getString(R.string.widget_min_left, remainingMinutes)
                } else {
                    context.getString(R.string.widget_no_limits)
                },
                style = TextStyle(
                    color = ColorProvider(Color(0xFFF8FAFC)),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                )
            )

            if (data.baseLimitMinutes > 0 && data.timeBankDeltaMinutes != 0) {
                val sign = if (data.timeBankDeltaMinutes > 0) "+" else "-"
                val deltaColor = if (data.timeBankDeltaMinutes > 0) Color(0xFF10B981) else Color(0xFFEF4444)
                val minuteUnit = context.getString(R.string.short_minute_unit)
                Spacer(modifier = GlanceModifier.height(2.dp))
                Text(
                    text = context.getString(
                        R.string.widget_pool_breakdown,
                        data.baseLimitMinutes,
                        "$sign${kotlin.math.abs(data.timeBankDeltaMinutes)} $minuteUnit",
                        limitMinutes
                    ),
                    style = TextStyle(
                        color = ColorProvider(deltaColor),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium
                    )
                )
            }

            Spacer(modifier = GlanceModifier.height(8.dp))

            // Custom Progress Bar (Electric Indigo Accent)
            Box(
                modifier = GlanceModifier
                    .width(220.dp)
                    .height(6.dp)
                    .background(ColorProvider(Color(0xFF1E293B)))
            ) {
                if (remainingPercent > 0f) {
                    val progressWidth = (220 * remainingPercent).dp
                    Box(
                        modifier = GlanceModifier
                            .width(progressWidth)
                            .fillMaxHeight()
                            .background(ColorProvider(Color(0xFF6366F1)))
                    ) {}
                }
            }

            Spacer(modifier = GlanceModifier.height(12.dp))

            // App list breakdown
            Column(modifier = GlanceModifier.fillMaxWidth()) {
                if (data.appUsages.isEmpty()) {
                    Text(
                        text = context.getString(R.string.widget_no_limits),
                        style = TextStyle(
                            color = ColorProvider(Color(0xFF64748B)),
                            fontSize = 11.sp
                        )
                    )
                } else {
                    val activeApps = selectTopWidgetApps(
                        appUsages = data.appUsages,
                        isInstalled = { pkg -> isPackageInstalled(context, pkg) }
                    )

                    if (activeApps.isEmpty()) {
                        Text(
                            text = context.getString(R.string.widget_no_limits),
                            style = TextStyle(
                                color = ColorProvider(Color(0xFF64748B)),
                                fontSize = 11.sp
                            )
                        )
                    } else {
                        activeApps.forEach { app ->
                            AppUsageRow(app, remainingMinutes, remainingPercent, context)
                            Spacer(modifier = GlanceModifier.height(6.dp))
                        }
                    }
                }
            }

            val todayDelta = timeBankState.effectiveTodayDelta(TimeBankHelper.currentDateString())
            if (timeBankState.shouldShowToChild) {
                Spacer(modifier = GlanceModifier.height(10.dp))
                Row(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .background(ColorProvider(Color(0xFF1E293B)))
                        .padding(8.dp)
                        .clickable(actionStartActivity<MainActivity>()),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = context.getString(R.string.widget_coins_balance, timeBankState.balance),
                        style = TextStyle(
                            color = ColorProvider(Color(0xFFFFD700)),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                    if (todayDelta != 0) {
                        Spacer(modifier = GlanceModifier.width(8.dp))
                        val minuteUnit = context.getString(R.string.short_minute_unit)
                        val deltaStr = if (todayDelta > 0) "+$todayDelta $minuteUnit" else "$todayDelta $minuteUnit"
                        val deltaColor = if (todayDelta > 0) Color(0xFF10B981) else Color(0xFFEF4444)
                        Text(
                            text = deltaStr,
                            style = TextStyle(
                                color = ColorProvider(deltaColor),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                    Spacer(modifier = GlanceModifier.defaultWeight())
                    Text(
                        text = context.getString(R.string.widget_tap_to_open),
                        style = TextStyle(
                            color = ColorProvider(Color(0xFF64748B)),
                            fontSize = 9.sp
                        )
                    )
                }
            }
        }
    }

    @Composable
    private fun AppUsageRow(app: AppUsage, deviceRemainingMinutes: Int, deviceRemainingPercent: Float, context: Context) {
        val rowState = computeAppRowState(app, deviceRemainingMinutes, deviceRemainingPercent)
        val isUnlimited = rowState.isUnlimited
        val actualRemaining = rowState.actualRemainingMinutes
        val appPercent = rowState.appPercent

        val progressColor = when (rowState.severity) {
            WidgetProgressSeverity.CRITICAL -> Color(0xFFEF4444)  // Red alert when under 3 mins
            WidgetProgressSeverity.WARNING -> Color(0xFFF59E0B) // Orange warning
            WidgetProgressSeverity.NORMAL -> Color(0xFF10B981)  // Green normal
        }

        Column(modifier = GlanceModifier.fillMaxWidth()) {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = app.appName,
                    style = TextStyle(
                        color = ColorProvider(Color(0xFFE2E8F0)),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                )
                Spacer(modifier = GlanceModifier.defaultWeight())
                Text(
                    text = if (isUnlimited) {
                        context.getString(R.string.widget_app_pool_usage, app.usedMinutes, actualRemaining)
                    } else {
                        context.getString(R.string.widget_app_usage_cap, app.usedMinutes, app.limitMinutes, actualRemaining)
                    },
                    style = TextStyle(
                        color = ColorProvider(progressColor),
                        fontSize = 11.sp
                    )
                )
            }
            Spacer(modifier = GlanceModifier.height(4.dp))
            // Mini progress bar
            Box(
                modifier = GlanceModifier
                    .width(220.dp)
                    .height(3.dp)
                    .background(ColorProvider(Color(0xFF1E293B)))
            ) {
                if (appPercent > 0f) {
                    val progressWidth = (220 * appPercent).dp
                    Box(
                        modifier = GlanceModifier
                            .width(progressWidth)
                            .fillMaxHeight()
                            .background(ColorProvider(progressColor))
                    ) {}
                }
            }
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
