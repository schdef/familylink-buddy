package com.familylink.buddy.child.service

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.familylink.buddy.child.R
import java.util.Locale

/**
 * Full-screen lock-screen-capable ringing screen for the Kid Alarm Clock.
 * Automatically closes when [KidAlarmService] broadcasts [KidAlarmService.ACTION_ALARM_STOPPED_BROADCAST].
 */
class KidAlarmActivity : ComponentActivity() {

    private val hourState = mutableIntStateOf(7)
    private val minuteState = mutableIntStateOf(0)
    private val labelState = mutableStateOf("")
    private val snoozeMinutesState = mutableIntStateOf(5)

    private val alarmStoppedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == KidAlarmService.ACTION_ALARM_STOPPED_BROADCAST) {
                finish()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (keyguardManager != null && keyguardManager.isKeyguardLocked && !keyguardManager.isKeyguardSecure) {
            try {
                keyguardManager.requestDismissKeyguard(this, null)
            } catch (_: Exception) {}
        }

        readExtras(intent)

        ContextCompat.registerReceiver(
            this,
            alarmStoppedReceiver,
            IntentFilter(KidAlarmService.ACTION_ALARM_STOPPED_BROADCAST),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        setContent {
            val alarmColorScheme = darkColorScheme(
                background = Color(0xFF0B0C10),
                surface = Color(0xFF1F2833),
                primary = Color(0xFF66FCF1),
                secondary = Color(0xFF45A29E),
                onBackground = Color(0xFFEAF0F6),
                onSurface = Color(0xFFEAF0F6),
                onPrimary = Color(0xFF0B0C10),
                error = Color(0xFFEF4444),
                onError = Color(0xFFFAFAFA)
            )
            MaterialTheme(colorScheme = alarmColorScheme) {
                BackHandler(enabled = true) {
                    // Require explicit Snooze or Dismiss action while alarm is ringing.
                }
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    KidAlarmRingingScreen(
                        hour = hourState.intValue,
                        minute = minuteState.intValue,
                        label = labelState.value,
                        snoozeMinutes = snoozeMinutesState.intValue,
                        onSnooze = {
                            startService(
                                KidAlarmService.createSnoozeIntent(
                                    applicationContext,
                                    snoozeMinutesState.intValue
                                )
                            )
                            finish()
                        },
                        onDismiss = {
                            startService(KidAlarmService.createDismissIntent(applicationContext))
                            finish()
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readExtras(intent)
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(alarmStoppedReceiver)
        } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun readExtras(intent: Intent?) {
        if (intent == null) return
        hourState.intValue = intent.getIntExtra(KidAlarmService.EXTRA_HOUR, 7).coerceIn(0, 23)
        minuteState.intValue = intent.getIntExtra(KidAlarmService.EXTRA_MINUTE, 0).coerceIn(0, 59)
        labelState.value = intent.getStringExtra(KidAlarmService.EXTRA_LABEL) ?: ""
        snoozeMinutesState.intValue = intent.getIntExtra(KidAlarmService.EXTRA_SNOOZE_MINUTES, 5).coerceIn(1, 30)
    }
}

@Composable
private fun KidAlarmRingingScreen(
    hour: Int,
    minute: Int,
    label: String,
    snoozeMinutes: Int,
    onSnooze: () -> Unit,
    onDismiss: () -> Unit
) {
    val infiniteTransition = rememberInfiniteTransition(label = "alarm_pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 700, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )

    val formattedTime = String.format(Locale.US, "%02d:%02d", hour, minute)
    val displayLabel = label.ifBlank { stringResource(R.string.kid_alarm_default_label) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp, vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Spacer(modifier = Modifier.height(16.dp))

        Column(
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(120.dp)
                    .scale(pulseScale)
                    .background(
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                        shape = CircleShape
                    )
                    .border(
                        width = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "⏰",
                    fontSize = 54.sp
                )
            }

            Spacer(modifier = Modifier.height(28.dp))

            Text(
                text = formattedTime,
                fontSize = 72.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.primary
            )

            Spacer(modifier = Modifier.height(12.dp))

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface
            ) {
                Text(
                    text = displayLabel,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            OutlinedButton(
                onClick = onSnooze,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp),
                shape = RoundedCornerShape(18.dp),
                border = androidx.compose.foundation.BorderStroke(
                    width = 1.5.dp,
                    color = MaterialTheme.colorScheme.primary
                )
            ) {
                Text(
                    text = stringResource(R.string.kid_alarm_btn_snooze, snoozeMinutes),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Button(
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                )
            ) {
                Text(
                    text = stringResource(R.string.kid_alarm_btn_dismiss),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
