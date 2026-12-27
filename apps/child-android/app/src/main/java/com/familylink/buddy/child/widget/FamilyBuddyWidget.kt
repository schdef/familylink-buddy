package com.familylink.buddy.child.widget

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.familylink.buddy.child.MainActivity
import com.familylink.buddy.child.R
import com.familylink.buddy.child.data.AppUsage
import com.familylink.buddy.child.data.CategoryTimeSummary
import com.familylink.buddy.child.data.CommunicationDatabaseHelper
import com.familylink.buddy.child.data.FamilyTimeData
import com.familylink.buddy.child.data.FamilyTimeRepository
import com.familylink.buddy.child.data.TimeBankHelper
import com.familylink.buddy.child.data.TimeBankState
import com.familylink.buddy.child.service.CommsActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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

        internal data class WidgetCategoryCardState(
            val category: CategoryTimeSummary,
            val remainingMinutes: Int,
            val limitMinutes: Int,
            val progressPercent: Float,
            val severity: WidgetProgressSeverity
        )

        internal data class WidgetUsageHighlights(
            val mostUsed: List<AppUsage>,
            val recent: List<AppUsage>
        )

        internal data class WidgetCategoryAppSection(
            val category: CategoryTimeSummary?,
            val apps: List<AppUsage>
        )

        internal fun classifySeverity(
            remainingMinutes: Int,
            isOutsideTimeWindow: Boolean = false
        ): WidgetProgressSeverity = when {
            isOutsideTimeWindow -> WidgetProgressSeverity.WARNING
            remainingMinutes <= 3 -> WidgetProgressSeverity.CRITICAL
            remainingMinutes <= 10 -> WidgetProgressSeverity.WARNING
            else -> WidgetProgressSeverity.NORMAL
        }

        internal fun computeWidgetProgress(remainingMinutes: Int, limitMinutes: Int): Float {
            return if (limitMinutes > 0) {
                (remainingMinutes.toFloat() / limitMinutes.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
        }

        internal fun computeCategoryCardState(category: CategoryTimeSummary): WidgetCategoryCardState {
            val remaining = category.safeRemainingMinutes
            val limit = category.effectiveLimitMinutes.coerceAtLeast(0)
            return WidgetCategoryCardState(
                category = category,
                remainingMinutes = remaining,
                limitMinutes = limit,
                progressPercent = computeWidgetProgress(remaining, limit),
                severity = classifySeverity(remaining, category.isOutsideTimeWindow)
            )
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

        internal fun computeUsageHighlights(
            appUsages: List<AppUsage>,
            isInstalled: (String) -> Boolean = { true },
            maxItems: Int = 2
        ): WidgetUsageHighlights {
            val installed = appUsages.filter { isInstalled(it.packageName) }
            val mostUsed = installed
                .filter { it.usedMinutes > 0 }
                .sortedWith(
                    compareByDescending<AppUsage> { it.usedMinutes }
                        .thenByDescending { it.lastUsedMillis }
                        .thenBy { it.appName.lowercase(Locale.ROOT) }
                )
                .take(maxItems)
            val recent = installed
                .filter { it.lastUsedMillis > 0L }
                .sortedWith(
                    compareByDescending<AppUsage> { it.lastUsedMillis }
                        .thenByDescending { it.usedMinutes }
                        .thenBy { it.appName.lowercase(Locale.ROOT) }
                )
                .take(maxItems)
            return WidgetUsageHighlights(mostUsed = mostUsed, recent = recent)
        }

        internal fun buildWidgetCategorySections(
            data: FamilyTimeData,
            isInstalled: (String) -> Boolean = { true }
        ): List<WidgetCategoryAppSection> {
            val installedApps = data.appUsages.filter { isInstalled(it.packageName) }
            if (data.categories.isEmpty()) {
                val sortedLegacy = installedApps
                    .filter { it.usedMinutes > 0 || it.limitMinutes < 1440 }
                    .sortedWith(
                        compareByDescending<AppUsage> { it.limitMinutes < 1440 }
                            .thenByDescending { it.usedMinutes }
                            .thenByDescending { it.lastUsedMillis }
                            .thenBy { it.appName.lowercase(Locale.ROOT) }
                    )
                return if (sortedLegacy.isEmpty()) {
                    emptyList()
                } else {
                    listOf(WidgetCategoryAppSection(category = null, apps = sortedLegacy))
                }
            }

            val sections = mutableListOf<WidgetCategoryAppSection>()
            val assignedPackages = mutableSetOf<String>()
            val appComparator = compareByDescending<AppUsage> { it.usedMinutes }
                .thenByDescending { it.lastUsedMillis }
                .thenBy { it.appName.lowercase(Locale.ROOT) }

            for (cat in data.categories) {
                val matchingApps = installedApps
                    .filter { it.categoryId == cat.id }
                    .sortedWith(appComparator)
                matchingApps.forEach { assignedPackages.add(it.packageName) }
                sections.add(WidgetCategoryAppSection(category = cat, apps = matchingApps))
            }

            val uncategorized = installedApps
                .filter { it.packageName !in assignedPackages && (it.usedMinutes > 0 || it.limitMinutes < 1440) }
                .sortedWith(appComparator)
            if (uncategorized.isNotEmpty()) {
                sections.add(WidgetCategoryAppSection(category = null, apps = uncategorized))
            }

            return sections
        }

        internal fun computeAppRowState(
            app: AppUsage,
            deviceRemainingMinutes: Int,
            deviceRemainingPercent: Float
        ): WidgetAppRowState {
            // Category-scoped calculation when category remaining time is populated
            if (app.categoryRemainingMinutes >= 0) {
                val categoryRemaining = app.categoryRemainingMinutes.coerceAtLeast(0)
                val actualRemaining = if (app.hasIndividualCap) {
                    minOf(app.remainingMinutes, categoryRemaining)
                } else {
                    categoryRemaining
                }
                val appPercent = computeWidgetProgress(actualRemaining, app.limitMinutes)
                return WidgetAppRowState(
                    isUnlimited = false,
                    actualRemainingMinutes = actualRemaining,
                    appPercent = appPercent,
                    severity = classifySeverity(actualRemaining)
                )
            }

            // Legacy fallback when categoryRemainingMinutes is not supplied
            val isUnlimited = app.limitMinutes >= 1440
            val actualRemaining = if (isUnlimited) {
                deviceRemainingMinutes.coerceAtLeast(0)
            } else {
                minOf(app.remainingMinutes, deviceRemainingMinutes.coerceAtLeast(0))
            }
            val appPercent = if (isUnlimited) {
                deviceRemainingPercent
            } else {
                computeWidgetProgress(actualRemaining, app.limitMinutes)
            }
            return WidgetAppRowState(
                isUnlimited = isUnlimited,
                actualRemainingMinutes = actualRemaining,
                appPercent = appPercent,
                severity = classifySeverity(actualRemaining)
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
        val minuteUnit = context.getString(R.string.short_minute_unit)
        val isInstalledFn: (String) -> Boolean = { pkg -> isPackageInstalled(context, pkg) }

        val highlights = computeUsageHighlights(data.appUsages, isInstalled = isInstalledFn, maxItems = 2)
        val sections = buildWidgetCategorySections(data, isInstalled = isInstalledFn)
        val hasAnyApps = sections.any { it.apps.isNotEmpty() }
        val todayDelta = timeBankState.effectiveTodayDelta(TimeBankHelper.currentDateString())

        // Root container (dark blue/black scheme) with pinned header + scrollable LazyColumn body
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(ColorProvider(Color(0xFF0F1016)))
                .padding(12.dp)
        ) {
            // Fixed Header
            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .clickable(actionStartActivity<MainActivity>()),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = GlanceModifier
                        .size(8.dp)
                        .cornerRadius(4.dp)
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

            Spacer(modifier = GlanceModifier.height(8.dp))

            // Scrollable overview body
            LazyColumn(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .defaultWeight()
            ) {
                if (data.categories.isNotEmpty()) {
                    if (data.categories.size > 1) {
                        item {
                            Text(
                                text = context.getString(
                                    R.string.widget_total_categories_hint,
                                    remainingMinutes,
                                    data.categories.size
                                ),
                                style = TextStyle(
                                    color = ColorProvider(Color(0xFF64748B)),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                modifier = GlanceModifier
                                    .fillMaxWidth()
                                    .padding(bottom = 6.dp)
                                    .clickable(actionStartActivity<MainActivity>())
                            )
                        }
                    }

                    items(data.categories) { category ->
                        CategoryTimeCard(
                            category = category,
                            singleCategoryMode = data.categories.size == 1,
                            minuteUnit = minuteUnit,
                            context = context
                        )
                    }
                } else {
                    // Legacy aggregate fallback when no categories are configured
                    item {
                        LegacySummaryBlock(
                            data = data,
                            remainingMinutes = remainingMinutes,
                            limitMinutes = limitMinutes,
                            remainingPercent = remainingPercent,
                            minuteUnit = minuteUnit,
                            context = context
                        )
                    }
                }

                // Most-used & recent apps overview card
                if (highlights.mostUsed.isNotEmpty() || highlights.recent.isNotEmpty()) {
                    item {
                        UsageHighlightsCard(
                            highlights = highlights,
                            minuteUnit = minuteUnit,
                            context = context
                        )
                    }
                }

                // Full per-category scrollable app lists (no 3-app cap)
                if (!hasAnyApps) {
                    if (data.categories.isEmpty()) {
                        item {
                            Text(
                                text = context.getString(R.string.widget_no_limits),
                                style = TextStyle(
                                    color = ColorProvider(Color(0xFF64748B)),
                                    fontSize = 11.sp
                                ),
                                modifier = GlanceModifier
                                    .padding(vertical = 4.dp)
                                    .clickable(actionStartActivity<MainActivity>())
                            )
                        }
                    }
                } else {
                    sections.forEach { section ->
                        val cat = section.category
                        if (cat != null && section.apps.isNotEmpty()) {
                            item {
                                val catSeverityColor = severityColor(
                                    classifySeverity(cat.safeRemainingMinutes, cat.isOutsideTimeWindow)
                                )
                                Row(
                                    modifier = GlanceModifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp, bottom = 4.dp)
                                        .clickable(actionStartActivity<MainActivity>()),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = context.getString(
                                            R.string.widget_category_apps_count,
                                            cat.name,
                                            section.apps.size
                                        ),
                                        style = TextStyle(
                                            color = ColorProvider(Color(0xFF94A3B8)),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    )
                                    Spacer(modifier = GlanceModifier.defaultWeight())
                                    Text(
                                        text = context.getString(
                                            R.string.widget_app_remaining,
                                            cat.safeRemainingMinutes
                                        ),
                                        style = TextStyle(
                                            color = ColorProvider(catSeverityColor),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    )
                                }
                            }
                        }

                        if (section.apps.isNotEmpty()) {
                            items(section.apps) { app ->
                                Box(
                                    modifier = GlanceModifier
                                        .fillMaxWidth()
                                        .padding(bottom = 6.dp)
                                        .clickable(actionStartActivity<MainActivity>())
                                ) {
                                    AppUsageRow(app, remainingMinutes, remainingPercent, context)
                                }
                            }
                        }
                    }
                }

                // Time Bank Coins Banner
                if (timeBankState.shouldShowToChild) {
                    item {
                        Column(modifier = GlanceModifier.fillMaxWidth()) {
                            Spacer(modifier = GlanceModifier.height(4.dp))
                            Row(
                                modifier = GlanceModifier
                                    .fillMaxWidth()
                                    .cornerRadius(8.dp)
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
            }
        }
    }

    @Composable
    private fun CategoryTimeCard(
        category: CategoryTimeSummary,
        singleCategoryMode: Boolean,
        minuteUnit: String,
        context: Context
    ) {
        val state = computeCategoryCardState(category)
        val accentColor = severityColor(state.severity)
        val barWidthDp = 220f

        Column(
            modifier = GlanceModifier
                .fillMaxWidth()
                .padding(bottom = 6.dp)
                .cornerRadius(8.dp)
                .background(ColorProvider(Color(0xFF161B26)))
                .padding(horizontal = 10.dp, vertical = 8.dp)
                .clickable(actionStartActivity<MainActivity>())
        ) {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = category.name,
                    style = TextStyle(
                        color = ColorProvider(Color(0xFFF8FAFC)),
                        fontSize = if (singleCategoryMode) 13.sp else 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                )
                Spacer(modifier = GlanceModifier.defaultWeight())
                Text(
                    text = if (category.isOutsideTimeWindow && category.allowedTimeWindowLabel.isNotBlank()) {
                        context.getString(R.string.widget_category_outside_window, category.allowedTimeWindowLabel)
                    } else if (singleCategoryMode) {
                        context.getString(R.string.widget_min_left, state.remainingMinutes)
                    } else {
                        context.getString(
                            R.string.widget_category_remaining,
                            state.remainingMinutes,
                            state.limitMinutes
                        )
                    },
                    style = TextStyle(
                        color = ColorProvider(accentColor),
                        fontSize = if (singleCategoryMode) 14.sp else 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                )
            }

            if (category.bonusDeltaMinutes != 0) {
                val sign = if (category.bonusDeltaMinutes > 0) "+" else "-"
                val deltaColor = if (category.bonusDeltaMinutes > 0) Color(0xFF10B981) else Color(0xFFEF4444)
                Spacer(modifier = GlanceModifier.height(2.dp))
                Text(
                    text = if (singleCategoryMode) {
                        context.getString(
                            R.string.widget_pool_breakdown,
                            category.baseLimitMinutes,
                            "$sign${kotlin.math.abs(category.bonusDeltaMinutes)} $minuteUnit",
                            state.limitMinutes
                        )
                    } else {
                        context.getString(
                            R.string.widget_category_bonus_suffix,
                            "$sign${kotlin.math.abs(category.bonusDeltaMinutes)} $minuteUnit"
                        )
                    },
                    style = TextStyle(
                        color = ColorProvider(deltaColor),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium
                    )
                )
            }

            Spacer(modifier = GlanceModifier.height(5.dp))
            Box(
                modifier = GlanceModifier
                    .width(barWidthDp.dp)
                    .height(5.dp)
                    .cornerRadius(3.dp)
                    .background(ColorProvider(Color(0xFF1E293B)))
            ) {
                if (state.progressPercent > 0f) {
                    Box(
                        modifier = GlanceModifier
                            .width((barWidthDp * state.progressPercent).dp)
                            .fillMaxHeight()
                            .cornerRadius(3.dp)
                            .background(ColorProvider(accentColor))
                    ) {}
                }
            }
        }
    }

    @Composable
    private fun LegacySummaryBlock(
        data: FamilyTimeData,
        remainingMinutes: Int,
        limitMinutes: Int,
        remainingPercent: Float,
        minuteUnit: String,
        context: Context
    ) {
        Column(
            modifier = GlanceModifier
                .fillMaxWidth()
                .padding(bottom = 10.dp)
                .clickable(actionStartActivity<MainActivity>())
        ) {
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
            Box(
                modifier = GlanceModifier
                    .width(220.dp)
                    .height(6.dp)
                    .cornerRadius(3.dp)
                    .background(ColorProvider(Color(0xFF1E293B)))
            ) {
                if (remainingPercent > 0f) {
                    Box(
                        modifier = GlanceModifier
                            .width((220 * remainingPercent).dp)
                            .fillMaxHeight()
                            .cornerRadius(3.dp)
                            .background(ColorProvider(Color(0xFF6366F1)))
                    ) {}
                }
            }
        }
    }

    @Composable
    private fun UsageHighlightsCard(
        highlights: WidgetUsageHighlights,
        minuteUnit: String,
        context: Context
    ) {
        Column(
            modifier = GlanceModifier
                .fillMaxWidth()
                .padding(bottom = 6.dp)
                .cornerRadius(8.dp)
                .background(ColorProvider(Color(0xFF1E293B)))
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .clickable(actionStartActivity<MainActivity>())
        ) {
            if (highlights.mostUsed.isNotEmpty()) {
                val summary = highlights.mostUsed.joinToString(", ") {
                    "${it.appName} (${it.usedMinutes} $minuteUnit)"
                }
                Text(
                    text = context.getString(R.string.widget_overview_most_used, summary),
                    style = TextStyle(
                        color = ColorProvider(Color(0xFFE2E8F0)),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium
                    )
                )
            }
            if (highlights.mostUsed.isNotEmpty() && highlights.recent.isNotEmpty()) {
                Spacer(modifier = GlanceModifier.height(2.dp))
            }
            if (highlights.recent.isNotEmpty()) {
                val summary = highlights.recent.joinToString(", ") { it.appName }
                Text(
                    text = context.getString(R.string.widget_overview_recent, summary),
                    style = TextStyle(
                        color = ColorProvider(Color(0xFF94A3B8)),
                        fontSize = 10.sp
                    )
                )
            }
        }
    }

    @Composable
    private fun AppUsageRow(
        app: AppUsage,
        deviceRemainingMinutes: Int,
        deviceRemainingPercent: Float,
        context: Context
    ) {
        val rowState = computeAppRowState(app, deviceRemainingMinutes, deviceRemainingPercent)
        val isUnlimited = rowState.isUnlimited
        val actualRemaining = rowState.actualRemainingMinutes
        val appPercent = rowState.appPercent
        val progressColor = severityColor(rowState.severity)

        val detailText = when {
            app.categoryRemainingMinutes >= 0 && app.hasIndividualCap ->
                context.getString(R.string.widget_app_usage_cap, app.usedMinutes, app.limitMinutes, actualRemaining)
            app.categoryRemainingMinutes >= 0 && app.usedMinutes == 0 ->
                context.getString(R.string.widget_app_not_used_today, actualRemaining)
            app.categoryRemainingMinutes >= 0 ->
                context.getString(R.string.widget_app_pool_usage, app.usedMinutes, actualRemaining)
            isUnlimited ->
                context.getString(R.string.widget_app_pool_usage, app.usedMinutes, actualRemaining)
            else ->
                context.getString(R.string.widget_app_usage_cap, app.usedMinutes, app.limitMinutes, actualRemaining)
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
                    text = detailText,
                    style = TextStyle(
                        color = ColorProvider(progressColor),
                        fontSize = 11.sp
                    )
                )
            }
            Spacer(modifier = GlanceModifier.height(3.dp))
            Box(
                modifier = GlanceModifier
                    .width(220.dp)
                    .height(3.dp)
                    .cornerRadius(2.dp)
                    .background(ColorProvider(Color(0xFF1E293B)))
            ) {
                if (appPercent > 0f) {
                    Box(
                        modifier = GlanceModifier
                            .width((220 * appPercent).dp)
                            .fillMaxHeight()
                            .cornerRadius(2.dp)
                            .background(ColorProvider(progressColor))
                    ) {}
                }
            }
        }
    }

    private fun severityColor(severity: WidgetProgressSeverity): Color = when (severity) {
        WidgetProgressSeverity.CRITICAL -> Color(0xFFEF4444)
        WidgetProgressSeverity.WARNING -> Color(0xFFF59E0B)
        WidgetProgressSeverity.NORMAL -> Color(0xFF10B981)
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
