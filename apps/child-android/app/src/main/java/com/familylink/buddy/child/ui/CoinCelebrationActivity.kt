package com.familylink.buddy.child.ui

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.familylink.buddy.child.R
import com.familylink.buddy.child.data.CoinSoundPlayer
import com.familylink.buddy.child.service.LocalHttpServer
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Full-screen celebration overlay launched when the child taps a Time Coin award notification.
 * Displays animated golden coins and sparkles, a count-up medallion, reason pill, and updated
 * balance, then auto-fades out after ~3.2s or closes immediately when tapped.
 */
class CoinCelebrationActivity : ComponentActivity() {

    private var payloadState by mutableStateOf(CoinCelebrationPayload(0, "", "🪙", 0))
    private var payloadGeneration by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyIntentPayload(intent)
        cancelCoinNotification()
        CoinSoundPlayer.playCoinSound(applicationContext)

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Color(0xFF090B10),
                    surface = Color(0xFF1A1E29),
                    primary = Color(0xFFFFD700)
                )
            ) {
                CoinCelebrationScreen(
                    payload = payloadState,
                    generation = payloadGeneration,
                    onFinished = {
                        if (!isFinishing) {
                            finish()
                        }
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyIntentPayload(intent)
        cancelCoinNotification()
        CoinSoundPlayer.playCoinSound(applicationContext)
    }

    private fun applyIntentPayload(sourceIntent: Intent?) {
        val rawAmount = sourceIntent?.getIntExtra(EXTRA_COIN_AMOUNT, 0) ?: 0
        val rawDesc = sourceIntent?.getStringExtra(EXTRA_COIN_DESCRIPTION)
        val rawEmoji = sourceIntent?.getStringExtra(EXTRA_COIN_EMOJI)
        val rawBalance = sourceIntent?.getIntExtra(EXTRA_NEW_BALANCE, 0) ?: 0
        payloadState = parseCoinCelebrationExtras(rawAmount, rawDesc, rawEmoji, rawBalance)
        payloadGeneration += 1
    }

    private fun cancelCoinNotification() {
        runCatching {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            manager?.cancel(LocalHttpServer.TIME_COIN_NOTIFICATION_ID)
        }
    }

    companion object {
        const val EXTRA_COIN_AMOUNT = "extra_coin_amount"
        const val EXTRA_COIN_DESCRIPTION = "extra_coin_description"
        const val EXTRA_COIN_EMOJI = "extra_coin_emoji"
        const val EXTRA_NEW_BALANCE = "extra_new_balance"
        const val AUTO_DISMISS_DELAY_MS = 3200L
        const val FADE_OUT_DURATION_MS = 350

        data class CoinCelebrationPayload(
            val amount: Int,
            val description: String,
            val emoji: String,
            val newBalance: Int
        )

        /**
         * Builds normalized intent extras for launching [CoinCelebrationActivity].
         */
        fun buildCoinCelebrationIntentExtras(
            amount: Int,
            description: String,
            emoji: String,
            newBalance: Int
        ): Map<String, Any> = mapOf(
            EXTRA_COIN_AMOUNT to amount.coerceAtLeast(0),
            EXTRA_COIN_DESCRIPTION to description.trim(),
            EXTRA_COIN_EMOJI to emoji.trim().ifBlank { "🪙" },
            EXTRA_NEW_BALANCE to newBalance.coerceAtLeast(0)
        )

        /**
         * Normalizes raw incoming intent fields into a safe [CoinCelebrationPayload].
         */
        fun parseCoinCelebrationExtras(
            amount: Int,
            description: String?,
            emoji: String?,
            newBalance: Int
        ): CoinCelebrationPayload = CoinCelebrationPayload(
            amount = amount.coerceAtLeast(0),
            description = description?.trim().orEmpty(),
            emoji = emoji?.trim().takeUnless { it.isNullOrBlank() } ?: "🪙",
            newBalance = newBalance.coerceAtLeast(0)
        )

        /**
         * Creates an [Intent] targeting [CoinCelebrationActivity] with normalized coin extras.
         */
        fun createLaunchIntent(
            context: Context,
            amount: Int,
            description: String,
            emoji: String,
            newBalance: Int
        ): Intent = Intent(context, CoinCelebrationActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val extras = buildCoinCelebrationIntentExtras(amount, description, emoji, newBalance)
            putExtra(EXTRA_COIN_AMOUNT, extras[EXTRA_COIN_AMOUNT] as Int)
            putExtra(EXTRA_COIN_DESCRIPTION, extras[EXTRA_COIN_DESCRIPTION] as String)
            putExtra(EXTRA_COIN_EMOJI, extras[EXTRA_COIN_EMOJI] as String)
            putExtra(EXTRA_NEW_BALANCE, extras[EXTRA_NEW_BALANCE] as Int)
        }
    }
}

private data class CoinParticleSpec(
    val xFraction: Float,
    val startYFraction: Float,
    val speed: Float,
    val radiusDp: Float,
    val phaseOffset: Float,
    val isSparkle: Boolean,
    val color: Color
)

@Composable
private fun CoinCelebrationScreen(
    payload: CoinCelebrationActivity.Companion.CoinCelebrationPayload,
    generation: Int,
    onFinished: () -> Unit
) {
    var isDismissing by remember(generation) { mutableStateOf(false) }
    val rootAlpha by animateFloatAsState(
        targetValue = if (isDismissing) 0f else 1f,
        animationSpec = tween(durationMillis = CoinCelebrationActivity.FADE_OUT_DURATION_MS),
        label = "celebrationFadeOut"
    )

    val medallionScale = remember(generation) { Animatable(0.35f) }
    val countAnim = remember(generation) { Animatable(0f) }

    LaunchedEffect(generation) {
        medallionScale.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessLow
            )
        )
    }

    LaunchedEffect(generation, payload.amount) {
        countAnim.animateTo(
            targetValue = payload.amount.toFloat(),
            animationSpec = tween(durationMillis = 750, easing = FastOutSlowInEasing)
        )
    }

    LaunchedEffect(generation) {
        delay(CoinCelebrationActivity.AUTO_DISMISS_DELAY_MS)
        isDismissing = true
        delay(CoinCelebrationActivity.FADE_OUT_DURATION_MS.toLong())
        onFinished()
    }

    val infiniteTransition = rememberInfiniteTransition(label = "coinShower")
    val fallProgress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "fallProgress"
    )
    val coinSpinY by infiniteTransition.animateFloat(
        initialValue = -14f,
        targetValue = 14f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "coinSpinY"
    )

    val particles = remember(generation) {
        val rng = Random(generation * 31 + payload.amount)
        val palette = listOf(
            Color(0xFFFFD700),
            Color(0xFFFBBF24),
            Color(0xFFF59E0B),
            Color(0xFFFFF3B0),
            Color(0xFF66FCF1)
        )
        List(38) { idx ->
            CoinParticleSpec(
                xFraction = rng.nextFloat(),
                startYFraction = rng.nextFloat(),
                speed = 0.7f + rng.nextFloat() * 0.9f,
                radiusDp = if (idx % 3 == 0) 4f + rng.nextFloat() * 4f else 6f + rng.nextFloat() * 8f,
                phaseOffset = rng.nextFloat() * (2f * PI.toFloat()),
                isSparkle = idx % 3 == 0,
                color = palette[idx % palette.size]
            )
        }
    }

    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .alpha(rootAlpha)
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF2B2007),
                        Color(0xFF141118),
                        Color(0xFF080A0F)
                    )
                )
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null
            ) {
                onFinished()
            },
        contentAlignment = Alignment.Center
    ) {
        // Animated falling golden coins and sparkles
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            particles.forEach { p ->
                val yFrac = (p.startYFraction + fallProgress * p.speed) % 1.15f - 0.08f
                val swayPx = sin((fallProgress * 2f * PI + p.phaseOffset).toDouble()).toFloat() * 18.dp.toPx()
                val cx = (p.xFraction * w + swayPx).coerceIn(0f, w)
                val cy = yFrac * h
                val radiusPx = p.radiusDp.dp.toPx()

                if (p.isSparkle) {
                    val pulse = 0.65f + 0.35f * cos((fallProgress * 4f * PI + p.phaseOffset).toDouble()).toFloat()
                    val r = radiusPx * pulse
                    drawLine(
                        color = p.color.copy(alpha = 0.85f),
                        start = Offset(cx - r, cy),
                        end = Offset(cx + r, cy),
                        strokeWidth = 2.dp.toPx()
                    )
                    drawLine(
                        color = p.color.copy(alpha = 0.85f),
                        start = Offset(cx, cy - r),
                        end = Offset(cx, cy + r),
                        strokeWidth = 2.dp.toPx()
                    )
                } else {
                    drawCircle(
                        color = p.color.copy(alpha = 0.85f),
                        radius = radiusPx,
                        center = Offset(cx, cy)
                    )
                    drawCircle(
                        color = Color(0xFFFFF8DC).copy(alpha = 0.6f),
                        radius = radiusPx * 0.68f,
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.5.dp.toPx())
                    )
                }
            }
        }

        // Foreground celebration content
        Column(
            modifier = Modifier
                .padding(horizontal = 28.dp)
                .scale(medallionScale.value),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // Bouncing golden coin medallion
            Box(
                modifier = Modifier
                    .size(136.dp)
                    .graphicsLayer { rotationY = coinSpinY }
                    .background(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0xFFFFF176),
                                Color(0xFFFFD54F),
                                Color(0xFFF59E0B),
                                Color(0xFFB45309)
                            )
                        ),
                        shape = CircleShape
                    )
                    .border(
                        width = 4.dp,
                        color = Color(0xFFFFF8DC).copy(alpha = 0.85f),
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = payload.emoji,
                    fontSize = 54.sp
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            val displayedAmount = countAnim.value.roundToInt().coerceAtLeast(0)
            Text(
                text = "+$displayedAmount",
                fontSize = 62.sp,
                fontWeight = FontWeight.Black,
                color = Color(0xFFFFD700)
            )

            Text(
                text = stringResource(R.string.coin_celebration_unit),
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFFFFF3B0)
            )

            if (payload.description.isNotBlank()) {
                Spacer(modifier = Modifier.height(18.dp))
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xFF1F2833).copy(alpha = 0.92f),
                    border = androidx.compose.foundation.BorderStroke(
                        width = 1.dp,
                        color = Color(0xFFF59E0B).copy(alpha = 0.45f)
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = payload.emoji, fontSize = 18.sp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = payload.description,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xFFF59E0B).copy(alpha = 0.18f),
                border = androidx.compose.foundation.BorderStroke(
                    width = 1.dp,
                    color = Color(0xFFFFD700).copy(alpha = 0.4f)
                )
            ) {
                Text(
                    text = stringResource(R.string.coin_celebration_balance, payload.newBalance),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFFDE68A),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }

            Spacer(modifier = Modifier.height(36.dp))

            Text(
                text = stringResource(R.string.coin_celebration_tap_to_close),
                fontSize = 13.sp,
                color = Color(0xFF94A3B8),
                fontWeight = FontWeight.Medium
            )
        }
    }
}
