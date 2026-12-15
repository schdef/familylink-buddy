package com.familylink.buddy.child.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.familylink.buddy.child.R
import com.familylink.buddy.child.data.CategoryConfig
import com.familylink.buddy.child.data.TimeBankState
import com.familylink.buddy.child.data.TimeBankTransaction
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

val SLICE_PALETTE = listOf(
    Color(0xFF38BDF8), // Sky Blue
    Color(0xFFA855F7), // Purple
    Color(0xFFF59E0B), // Amber
    Color(0xFFEC4899), // Pink
    Color(0xFF6366F1), // Indigo
    Color(0xFFFB923C), // Orange
    Color(0xFF2DD4BF)  // Cyan
)

val REMAINING_SLICE_COLOR = Color(0xFF10B981)
val DEPLETED_RING_COLOR = Color(0xFFEF4444)

data class SharedPoolSlice(
    val packageName: String,
    val appName: String,
    val usedMinutes: Int,
    val appCapMinutes: Int,
    val color: Color
)

internal enum class PoolRemainingSeverity {
    DEPLETED,
    LOW,
    HEALTHY
}

internal data class DonutArcSegment(
    val label: String,
    val startAngle: Float,
    val sweepAngle: Float,
    val isRemaining: Boolean,
    val isDepletedFallback: Boolean = false
)

internal data class AppSliceProgressMetrics(
    val hasIndividualCap: Boolean,
    val isAppCapReached: Boolean,
    val isPoolExhausted: Boolean,
    val effectiveLeftMinutes: Int,
    val progressFraction: Float
)

internal fun classifyPoolRemainingSeverity(remainingMinutes: Int): PoolRemainingSeverity {
    val safeRemaining = remainingMinutes.coerceAtLeast(0)
    return when {
        safeRemaining <= 0 -> PoolRemainingSeverity.DEPLETED
        safeRemaining <= 5 -> PoolRemainingSeverity.LOW
        else -> PoolRemainingSeverity.HEALTHY
    }
}

internal fun computeDonutArcSegments(
    effectiveTotalMinutes: Int,
    remainingMinutes: Int,
    slices: List<SharedPoolSlice>
): List<DonutArcSegment> {
    val safeEffective = effectiveTotalMinutes.coerceAtLeast(0)
    val safeRemaining = remainingMinutes.coerceAtLeast(0)
    val activeSlices = slices.filter { it.usedMinutes > 0 }
    val totalSliceUnits = (activeSlices.sumOf { it.usedMinutes } + safeRemaining).toFloat()

    if (safeEffective <= 0 || (safeRemaining <= 0 && activeSlices.isEmpty())) {
        return listOf(
            DonutArcSegment(
                label = "DEPLETED",
                startAngle = -90f,
                sweepAngle = 360f,
                isRemaining = false,
                isDepletedFallback = true
            )
        )
    }
    if (totalSliceUnits <= 0f) return emptyList()

    val segmentCount = activeSlices.size + (if (safeRemaining > 0) 1 else 0)
    val gapAngle = if (segmentCount > 1) 2.5f else 0f
    val usableDegrees = 360f - (gapAngle * segmentCount)
    var currentStart = -90f
    val result = mutableListOf<DonutArcSegment>()

    activeSlices.forEach { slice ->
        val sweep = (slice.usedMinutes.toFloat() / totalSliceUnits) * usableDegrees
        if (sweep > 0.5f) {
            result.add(
                DonutArcSegment(
                    label = slice.packageName,
                    startAngle = currentStart,
                    sweepAngle = sweep,
                    isRemaining = false
                )
            )
        }
        currentStart += sweep + gapAngle
    }

    if (safeRemaining > 0) {
        val remSweep = (safeRemaining.toFloat() / totalSliceUnits) * usableDegrees
        if (remSweep > 0.5f) {
            result.add(
                DonutArcSegment(
                    label = "REMAINING",
                    startAngle = currentStart,
                    sweepAngle = remSweep,
                    isRemaining = true
                )
            )
        }
    }

    return result
}

internal fun computeAppSliceProgressMetrics(
    usedMinutes: Int,
    appCapMinutes: Int,
    poolRemainingMinutes: Int,
    poolEffectiveMinutes: Int
): AppSliceProgressMetrics {
    val hasIndividualCap = appCapMinutes > 0
    val isAppCapReached = hasIndividualCap && usedMinutes >= appCapMinutes
    val isPoolExhausted = poolRemainingMinutes <= 0
    val effectiveLeft = if (hasIndividualCap) {
        minOf((appCapMinutes - usedMinutes).coerceAtLeast(0), poolRemainingMinutes)
    } else {
        poolRemainingMinutes
    }
    val progressFraction = when {
        hasIndividualCap && appCapMinutes > 0 ->
            (usedMinutes.toFloat() / appCapMinutes.toFloat()).coerceIn(0f, 1f)
        poolEffectiveMinutes > 0 ->
            (usedMinutes.toFloat() / poolEffectiveMinutes.toFloat()).coerceIn(0f, 1f)
        else -> 0f
    }
    return AppSliceProgressMetrics(
        hasIndividualCap = hasIndividualCap,
        isAppCapReached = isAppCapReached,
        isPoolExhausted = isPoolExhausted,
        effectiveLeftMinutes = effectiveLeft,
        progressFraction = progressFraction
    )
}

@Composable
fun SharedPoolPieChartCard(
    poolTitle: String,
    baseMinutes: Int,
    timeBankDeltaMinutes: Int,
    effectiveTotalMinutes: Int,
    remainingMinutes: Int,
    slices: List<SharedPoolSlice>,
    modifier: Modifier = Modifier,
    allowedTimeWindow: String? = null,
    isOutsideAllowedTimeWindow: Boolean = false
) {
    val safeEffective = effectiveTotalMinutes.coerceAtLeast(0)
    val safeRemaining = remainingMinutes.coerceAtLeast(0)
    val centerNumberColor = when (classifyPoolRemainingSeverity(safeRemaining)) {
        PoolRemainingSeverity.DEPLETED -> DEPLETED_RING_COLOR
        PoolRemainingSeverity.LOW -> Color(0xFFF59E0B)
        PoolRemainingSeverity.HEALTHY -> Color(0xFF66FCF1)
    }

    val minuteUnit = stringResource(R.string.short_minute_unit)

    Card(
        modifier = modifier.fillMaxWidth(),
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
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Card Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = poolTitle,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )

                if (timeBankDeltaMinutes != 0) {
                    val isPositive = timeBankDeltaMinutes > 0
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isPositive) {
                            Color(0xFF10B981).copy(alpha = 0.2f)
                        } else {
                            Color(0xFFEF4444).copy(alpha = 0.2f)
                        }
                    ) {
                        Text(
                            text = if (isPositive) "+${timeBankDeltaMinutes} $minuteUnit" else "${timeBankDeltaMinutes} $minuteUnit",
                            color = if (isPositive) Color(0xFF34D399) else Color(0xFFF87171),
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Donut Chart with Center Callout
            Box(
                modifier = Modifier.size(196.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val strokeWidth = 26.dp.toPx()
                    val diameter = size.minDimension - strokeWidth
                    val topLeft = Offset(strokeWidth / 2f, strokeWidth / 2f)
                    val arcSize = Size(diameter, diameter)

                    // Background track
                    drawArc(
                        color = Color(0xFF1E293B),
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokeWidth)
                    )

                    val segments = computeDonutArcSegments(safeEffective, safeRemaining, slices)
                    val colorByPkg = slices.associate { it.packageName to it.color }
                    segments.forEach { seg ->
                        when {
                            seg.isDepletedFallback -> {
                                drawArc(
                                    color = DEPLETED_RING_COLOR,
                                    startAngle = seg.startAngle,
                                    sweepAngle = seg.sweepAngle,
                                    useCenter = false,
                                    topLeft = topLeft,
                                    size = arcSize,
                                    style = Stroke(width = strokeWidth)
                                )
                            }
                            seg.isRemaining -> {
                                drawArc(
                                    color = REMAINING_SLICE_COLOR,
                                    startAngle = seg.startAngle,
                                    sweepAngle = seg.sweepAngle,
                                    useCenter = false,
                                    topLeft = topLeft,
                                    size = arcSize,
                                    style = Stroke(width = strokeWidth, cap = StrokeCap.Butt)
                                )
                            }
                            else -> {
                                val sliceColor = colorByPkg[seg.label] ?: REMAINING_SLICE_COLOR
                                drawArc(
                                    color = sliceColor,
                                    startAngle = seg.startAngle,
                                    sweepAngle = seg.sweepAngle,
                                    useCenter = false,
                                    topLeft = topLeft,
                                    size = arcSize,
                                    style = Stroke(width = strokeWidth, cap = StrokeCap.Butt)
                                )
                            }
                        }
                    }
                }

                // Bold Center Callout
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 24.dp)
                ) {
                    Text(
                        text = "$safeRemaining $minuteUnit",
                        fontSize = 34.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = centerNumberColor
                    )
                    Text(
                        text = if (safeRemaining > 0) {
                            stringResource(R.string.chart_left_label)
                        } else {
                            stringResource(R.string.chart_limit_reached)
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (safeRemaining > 0) Color(0xFFC5C6C7) else DEPLETED_RING_COLOR,
                        textAlign = TextAlign.Center
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Base + Time Bank = Effective Total Subtitle
            val breakdownText = if (timeBankDeltaMinutes != 0) {
                val deltaFormatted = if (timeBankDeltaMinutes > 0) {
                    "+ ${timeBankDeltaMinutes} $minuteUnit"
                } else {
                    "- ${abs(timeBankDeltaMinutes)} $minuteUnit"
                }
                stringResource(R.string.chart_pool_breakdown, baseMinutes, deltaFormatted, safeEffective)
            } else {
                stringResource(R.string.chart_pool_base_only, safeEffective)
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color(0xFF0B0C10).copy(alpha = 0.7f)
            ) {
                Text(
                    text = breakdownText,
                    fontSize = 12.sp,
                    color = Color(0xFFCBD5E1),
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }

            if (!allowedTimeWindow.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                val pillBg = if (isOutsideAllowedTimeWindow) {
                    Color(0xFFF59E0B).copy(alpha = 0.18f)
                } else {
                    Color(0xFF45A29E).copy(alpha = 0.18f)
                }
                val pillTextColor = if (isOutsideAllowedTimeWindow) {
                    Color(0xFFFBBF24)
                } else {
                    Color(0xFF66FCF1)
                }
                val windowLabel = if (isOutsideAllowedTimeWindow) {
                    stringResource(R.string.chart_outside_window, allowedTimeWindow)
                } else {
                    stringResource(R.string.chart_allowed_window, allowedTimeWindow)
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = pillBg
                ) {
                    Text(
                        text = windowLabel,
                        fontSize = 12.sp,
                        color = pillTextColor,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Legend Chips
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                slices.filter { it.usedMinutes > 0 }.forEach { slice ->
                    LegendChip(
                        color = slice.color,
                        label = "${slice.appName} (${slice.usedMinutes} $minuteUnit)"
                    )
                }
                LegendChip(
                    color = REMAINING_SLICE_COLOR,
                    label = stringResource(R.string.chart_remaining_legend, safeRemaining)
                )
            }

            // Per-App Progress Cards
            if (slices.isNotEmpty()) {
                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider(color = Color(0xFF1E293B))
                Spacer(modifier = Modifier.height(12.dp))

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    slices.forEach { slice ->
                        AppSliceProgressCard(
                            slice = slice,
                            poolRemainingMinutes = safeRemaining,
                            poolEffectiveMinutes = safeEffective
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendChip(color: Color, label: String) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xFF1F2833))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            fontSize = 11.sp,
            color = Color(0xFFE2E8F0),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AppSliceProgressCard(
    slice: SharedPoolSlice,
    poolRemainingMinutes: Int,
    poolEffectiveMinutes: Int
) {
    val metrics = computeAppSliceProgressMetrics(
        usedMinutes = slice.usedMinutes,
        appCapMinutes = slice.appCapMinutes,
        poolRemainingMinutes = poolRemainingMinutes,
        poolEffectiveMinutes = poolEffectiveMinutes
    )
    val hasIndividualCap = metrics.hasIndividualCap
    val isAppCapReached = metrics.isAppCapReached
    val isPoolExhausted = metrics.isPoolExhausted
    val effectiveLeft = metrics.effectiveLeftMinutes
    val progressFraction = metrics.progressFraction

    val barColor = if (isAppCapReached || isPoolExhausted) DEPLETED_RING_COLOR else slice.color

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF1F2833)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(barColor)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = slice.appName,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isAppCapReached || isPoolExhausted) {
                        DEPLETED_RING_COLOR.copy(alpha = 0.2f)
                    } else {
                        Color(0xFF10B981).copy(alpha = 0.15f)
                    }
                ) {
                    Text(
                        text = when {
                            isAppCapReached -> stringResource(R.string.chart_app_cap_reached)
                            isPoolExhausted -> stringResource(R.string.chart_limit_reached)
                            else -> stringResource(R.string.chart_app_left_badge, effectiveLeft)
                        },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isAppCapReached || isPoolExhausted) Color(0xFFF87171) else Color(0xFF34D399),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = if (hasIndividualCap) {
                    stringResource(R.string.chart_app_cap_progress, slice.usedMinutes, slice.appCapMinutes)
                } else {
                    stringResource(R.string.chart_app_pool_progress, slice.usedMinutes)
                },
                fontSize = 12.sp,
                color = Color(0xFF94A3B8)
            )

            Spacer(modifier = Modifier.height(6.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color(0xFF0F172A))
            ) {
                if (progressFraction > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progressFraction)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(3.dp))
                            .background(barColor)
                    )
                }
            }
        }
    }
}

@Composable
fun EmptyLimitsReadyCard(modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth(),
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
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(text = "✨", fontSize = 36.sp)
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.dashboard_empty_title),
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF66FCF1)
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.dashboard_empty_desc),
                fontSize = 13.sp,
                color = Color(0xFFC5C6C7),
                textAlign = TextAlign.Center
            )
        }
    }
}

/**
 * Computes preset coin activation amounts (`5`, `10`, `15`, and `balance` as "All") filtered to
 * positive values `<= balance`.
 */
fun computeCoinActivationPresets(balance: Int): List<Int> {
    if (balance <= 0) return emptyList()
    val base = listOf(5, 10, 15).filter { it < balance }
    return (base + balance).distinct().sorted()
}

/**
 * Clamps a child's coin activation [amount] to `[1, balance]`, or `0` if [balance] <= 0.
 */
fun clampCoinActivationAmount(amount: Int, balance: Int): Int {
    if (balance <= 0) return 0
    return amount.coerceIn(1, balance)
}

/**
 * Formats the right-hand badge label for a [TimeBankTransaction] in [TimeBankImpactCard].
 */
fun formatTimeBankTransactionBadge(
    tx: TimeBankTransaction,
    minuteUnit: String,
    coinUnit: String,
    activatedBadgeFormat: String
): String {
    return when {
        tx.type == "COIN_ACTIVATION" -> {
            val coins = abs(tx.amount)
            String.format(Locale.getDefault(), activatedBadgeFormat, coins, coins, minuteUnit)
        }
        tx.amount >= 0 -> "↑ +${tx.amount} $coinUnit"
        else -> "↓ ${tx.amount} $coinUnit"
    }
}

@Composable
fun TimeBankImpactCard(
    timeBankState: TimeBankState,
    todayDeltaMinutes: Int,
    baseLimitMinutes: Int,
    effectiveLimitMinutes: Int,
    transactions: List<TimeBankTransaction>,
    onCoinTap: () -> Unit,
    modifier: Modifier = Modifier,
    onActivateCoinsClick: () -> Unit = {}
) {
    var coinRotation by remember { mutableStateOf(0f) }
    val rotationAnim by animateFloatAsState(
        targetValue = coinRotation,
        animationSpec = tween(durationMillis = 600, easing = FastOutSlowInEasing),
        label = "coinRotation"
    )

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF161F28)),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = Color(0xFFF59E0B).copy(alpha = 0.25f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.time_bank_card_title),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )

                val deltaBg = when {
                    todayDeltaMinutes > 0 -> Color(0xFF10B981).copy(alpha = 0.2f)
                    todayDeltaMinutes < 0 -> Color(0xFFEF4444).copy(alpha = 0.2f)
                    else -> Color(0xFF334155).copy(alpha = 0.5f)
                }
                val deltaFg = when {
                    todayDeltaMinutes > 0 -> Color(0xFF34D399)
                    todayDeltaMinutes < 0 -> Color(0xFFF87171)
                    else -> Color(0xFF94A3B8)
                }
                val deltaLabel = when {
                    todayDeltaMinutes > 0 -> stringResource(R.string.time_bank_today_plus, todayDeltaMinutes)
                    todayDeltaMinutes < 0 -> stringResource(R.string.time_bank_today_minus, todayDeltaMinutes)
                    else -> stringResource(R.string.time_bank_today_zero)
                }

                Surface(shape = RoundedCornerShape(12.dp), color = deltaBg) {
                    Text(
                        text = deltaLabel,
                        color = deltaFg,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Spin-on-tap Time Coin Balance Circle
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .rotate(rotationAnim)
                        .background(
                            Brush.radialGradient(
                                colors = listOf(Color(0xFFF59E0B), Color(0xFFD97706))
                            ),
                            shape = CircleShape
                        )
                        .clickable {
                            coinRotation += 360f
                            onCoinTap()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "${timeBankState.balance}",
                            fontSize = 22.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White
                        )
                        Text(
                            text = stringResource(R.string.time_bank_coins_label),
                            fontSize = 10.sp,
                            color = Color.White.copy(alpha = 0.85f),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Spacer(modifier = Modifier.width(14.dp))

                Column(modifier = Modifier.weight(1f)) {
                    if (baseLimitMinutes > 0) {
                        val sign = if (todayDeltaMinutes >= 0) "+" else "-"
                        Text(
                            text = stringResource(
                                R.string.time_bank_formula,
                                baseLimitMinutes,
                                sign,
                                abs(todayDeltaMinutes),
                                effectiveLimitMinutes
                            ),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFFE2E8F0)
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.time_bank_welcome),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFFE2E8F0)
                        )
                    }

                    if (timeBankState.balance in 1..5) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.time_bank_low_coins, timeBankState.balance),
                            color = Color(0xFFF87171),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    } else if (timeBankState.balance <= 0) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.time_bank_zero_coins),
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Button(
                onClick = onActivateCoinsClick,
                enabled = timeBankState.balance > 0,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFF59E0B),
                    contentColor = Color(0xFF0B0C10),
                    disabledContainerColor = Color(0xFF1E293B),
                    disabledContentColor = Color(0xFF64748B)
                )
            ) {
                Text(
                    text = if (timeBankState.balance > 0) {
                        "🪙 ${stringResource(R.string.time_bank_activate_btn)}"
                    } else {
                        stringResource(R.string.time_bank_activate_btn_empty)
                    },
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
            HorizontalDivider(color = Color(0xFF1E293B))
            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = stringResource(R.string.time_bank_recent_title),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFF66FCF1)
            )
            Spacer(modifier = Modifier.height(8.dp))

            val recent = transactions.take(5)
            if (recent.isEmpty()) {
                Text(
                    text = stringResource(R.string.time_bank_no_history),
                    fontSize = 12.sp,
                    color = Color(0xFF94A3B8)
                )
            } else {
                val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
                val defaultBonus = stringResource(R.string.time_bank_default_bonus)
                val defaultDeduct = stringResource(R.string.time_bank_default_deduct)
                val defaultActivation = stringResource(R.string.time_bank_activation_default_desc)
                val minuteUnit = stringResource(R.string.short_minute_unit)
                val coinUnit = stringResource(R.string.time_bank_tx_coin_unit)
                val activatedBadgeFormat = stringResource(R.string.time_bank_tx_activated_badge)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    recent.forEach { tx ->
                        val isActivation = tx.type == "COIN_ACTIVATION"
                        val isPositive = tx.amount >= 0
                        val timeText = if (tx.timestamp > 0L) timeFmt.format(Date(tx.timestamp)) else tx.date
                        val fallbackDesc = when {
                            isActivation -> defaultActivation
                            isPositive -> defaultBonus
                            else -> defaultDeduct
                        }
                        val badgeColor = when {
                            isActivation -> Color(0xFF66FCF1)
                            isPositive -> Color(0xFF34D399)
                            else -> Color(0xFFF87171)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF1F2833))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = tx.emoji.ifBlank {
                                        when {
                                            isActivation -> "🎮"
                                            isPositive -> "⏳"
                                            else -> "⚠️"
                                        }
                                    },
                                    fontSize = 18.sp
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = tx.description.ifBlank { fallbackDesc },
                                        fontSize = 13.sp,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (timeText.isNotBlank()) {
                                        Text(
                                            text = if (tx.date.isNotBlank() && tx.timestamp > 0L) "${tx.date} · $timeText" else timeText,
                                            fontSize = 10.sp,
                                            color = Color(0xFF94A3B8)
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = formatTimeBankTransactionBadge(
                                    tx = tx,
                                    minuteUnit = minuteUnit,
                                    coinUnit = coinUnit,
                                    activatedBadgeFormat = activatedBadgeFormat
                                ),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = badgeColor
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Kid-friendly dialog allowing the child to choose how many Time Coins (`1..balance`) to convert
 * into today's daily screen-time quota (and optionally pick a target category when multiple exist).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ActivateTimeCoinsDialog(
    balance: Int,
    categories: List<CategoryConfig>,
    onConfirm: (amount: Int, categoryId: String?) -> Unit,
    onDismiss: () -> Unit
) {
    val safeBalance = balance.coerceAtLeast(0)
    var selectedAmount by remember(safeBalance) {
        mutableIntStateOf(clampCoinActivationAmount(minOf(10, safeBalance), safeBalance))
    }
    var selectedCategoryId by remember(categories) {
        mutableStateOf<String?>(null)
    }
    val presets = remember(safeBalance) { computeCoinActivationPresets(safeBalance) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF161F28),
        titleContentColor = Color.White,
        textContentColor = Color(0xFFE2E8F0),
        title = {
            Text(
                text = stringResource(R.string.time_bank_activate_dialog_title),
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.time_bank_activate_dialog_balance, safeBalance),
                    fontSize = 13.sp,
                    color = Color(0xFFFDE68A),
                    fontWeight = FontWeight.SemiBold
                )

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF10B981).copy(alpha = 0.16f),
                    border = androidx.compose.foundation.BorderStroke(
                        width = 1.dp,
                        color = Color(0xFF10B981).copy(alpha = 0.4f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(R.string.time_bank_activate_preview, selectedAmount),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF34D399),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }

                if (presets.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        presets.forEach { preset ->
                            val isSelected = selectedAmount == preset
                            val label = if (preset == safeBalance) {
                                stringResource(R.string.time_bank_activate_preset_all, preset)
                            } else {
                                "$preset"
                            }
                            FilterChip(
                                selected = isSelected,
                                onClick = { selectedAmount = clampCoinActivationAmount(preset, safeBalance) },
                                label = { Text(label, fontWeight = FontWeight.SemiBold) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFFF59E0B),
                                    selectedLabelColor = Color(0xFF0B0C10),
                                    containerColor = Color(0xFF1F2833),
                                    labelColor = Color(0xFFE2E8F0)
                                )
                            )
                        }
                    }
                }

                // Stepper (- / value / +)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalButton(
                        onClick = {
                            selectedAmount = clampCoinActivationAmount(selectedAmount - 1, safeBalance)
                        },
                        enabled = selectedAmount > 1,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = Color(0xFF1F2833),
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = "−",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Text(
                        text = "$selectedAmount",
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFFFFD700)
                    )

                    FilledTonalButton(
                        onClick = {
                            selectedAmount = clampCoinActivationAmount(selectedAmount + 1, safeBalance)
                        },
                        enabled = selectedAmount < safeBalance,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = Color(0xFF1F2833),
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = "+",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (safeBalance > 1) {
                    Slider(
                        value = selectedAmount.toFloat(),
                        onValueChange = { raw ->
                            selectedAmount = clampCoinActivationAmount(raw.roundToInt(), safeBalance)
                        },
                        valueRange = 1f..safeBalance.toFloat(),
                        steps = if (safeBalance in 2..30) safeBalance - 2 else 0,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFFF59E0B),
                            activeTrackColor = Color(0xFFF59E0B),
                            inactiveTrackColor = Color(0xFF334155)
                        )
                    )
                }

                if (categories.size > 1) {
                    Text(
                        text = stringResource(R.string.time_bank_activate_category_label),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF94A3B8)
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = selectedCategoryId == null,
                            onClick = { selectedCategoryId = null },
                            label = {
                                Text(
                                    text = stringResource(R.string.time_bank_activate_all_categories),
                                    fontSize = 12.sp
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFF66FCF1),
                                selectedLabelColor = Color(0xFF0B0C10),
                                containerColor = Color(0xFF1F2833),
                                labelColor = Color(0xFFE2E8F0)
                            )
                        )
                        categories.forEach { category ->
                            FilterChip(
                                selected = selectedCategoryId == category.id,
                                onClick = { selectedCategoryId = category.id },
                                label = {
                                    Text(
                                        text = category.name.ifBlank { category.id },
                                        fontSize = 12.sp
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFF66FCF1),
                                    selectedLabelColor = Color(0xFF0B0C10),
                                    containerColor = Color(0xFF1F2833),
                                    labelColor = Color(0xFFE2E8F0)
                                )
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (safeBalance > 0 && selectedAmount in 1..safeBalance) {
                        onConfirm(selectedAmount, selectedCategoryId)
                    }
                },
                enabled = safeBalance > 0 && selectedAmount in 1..safeBalance,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFF59E0B),
                    contentColor = Color(0xFF0B0C10)
                )
            ) {
                Text(
                    text = stringResource(R.string.time_bank_activate_confirm, selectedAmount),
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = stringResource(R.string.btn_cancel),
                    color = Color(0xFF94A3B8)
                )
            }
        }
    )
}
