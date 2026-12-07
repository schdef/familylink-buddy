package com.familylink.buddy.child.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.familylink.buddy.child.R
import com.familylink.buddy.child.data.AlarmClockConfig
import com.familylink.buddy.child.data.FamilyTimeRepository
import java.util.Locale

/**
 * Foreground service that plays the Kid Alarm Clock audio/vibration, posts a high-priority
 * full-screen notification, and launches [KidAlarmActivity].
 */
class KidAlarmService : Service() {

    private var mediaPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var screenWakeLock: PowerManager.WakeLock? = null
    private val safetyHandler = Handler(Looper.getMainLooper())
    private val autoStopRunnable = Runnable {
        Log.i(TAG, "10-minute safety timeout reached; stopping KidAlarmService")
        stopRingingAndService()
    }
    private var hasCleanedUp = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        Log.d(TAG, "onStartCommand action=$action")

        when (action) {
            ACTION_DISMISS -> {
                stopRingingAndService()
                return START_NOT_STICKY
            }

            ACTION_SNOOZE -> {
                val repo = FamilyTimeRepository(applicationContext)
                val stored = repo.getAlarmClockConfigSync()
                val snoozeMin = intent.getIntExtra(EXTRA_SNOOZE_MINUTES, stored.snoozeMinutes)
                    .coerceIn(1, 30)
                AlarmClockReceiver.scheduleSnooze(
                    applicationContext,
                    stored.copy(snoozeMinutes = snoozeMin)
                )
                stopRingingAndService()
                return START_NOT_STICKY
            }

            ACTION_START_RINGING, null -> {
                val hour = intent?.getIntExtra(EXTRA_HOUR, 7) ?: 7
                val minute = intent?.getIntExtra(EXTRA_MINUTE, 0) ?: 0
                val label = intent?.getStringExtra(EXTRA_LABEL) ?: ""
                val vibrate = intent?.getBooleanExtra(EXTRA_VIBRATE, true) ?: true
                val snoozeMinutes = (intent?.getIntExtra(EXTRA_SNOOZE_MINUTES, 5) ?: 5).coerceIn(1, 30)

                startRinging(hour, minute, label, vibrate, snoozeMinutes)
            }
        }
        return START_NOT_STICKY
    }

    private fun startRinging(
        hour: Int,
        minute: Int,
        label: String,
        vibrate: Boolean,
        snoozeMinutes: Int
    ) {
        stopPlaybackAndVibration()
        hasCleanedUp = false
        isCurrentlyRinging = true

        acquireWakeLock()
        createAlarmNotificationChannel()

        val activityIntent = Intent(this, KidAlarmActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
            putExtra(EXTRA_HOUR, hour)
            putExtra(EXTRA_MINUTE, minute)
            putExtra(EXTRA_LABEL, label)
            putExtra(EXTRA_SNOOZE_MINUTES, snoozeMinutes)
        }

        val notification = buildAlarmNotification(
            hour = hour,
            minute = minute,
            label = label,
            snoozeMinutes = snoozeMinutes,
            activityIntent = activityIntent
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        startAlarmAudio()
        if (vibrate) {
            startAlarmVibration()
        }

        safetyHandler.removeCallbacks(autoStopRunnable)
        safetyHandler.postDelayed(autoStopRunnable, AUTO_STOP_TIMEOUT_MS)

        try {
            startActivity(activityIntent)
        } catch (e: Exception) {
            Log.w(TAG, "Direct startActivity failed; relying on fullScreenIntent", e)
        }
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        try {
            if (wakeLock?.isHeld != true) {
                wakeLock = pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "FamilyLinkBuddy:KidAlarmServiceLock"
                ).apply {
                    acquire(11 * 60 * 1000L)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not acquire partial WakeLock", e)
        }

        // Briefly wake the display alongside setTurnScreenOn/fullScreenIntent when emerging from Deep Doze.
        try {
            if (screenWakeLock?.isHeld != true) {
                @Suppress("DEPRECATION")
                screenWakeLock = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                        PowerManager.ACQUIRE_CAUSES_WAKEUP or
                        PowerManager.ON_AFTER_RELEASE,
                    "FamilyLinkBuddy:KidAlarmScreenWakeLock"
                ).apply {
                    acquire(10_000L)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not acquire screen wakeup WakeLock", e)
        }
    }

    private fun createAlarmNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.kid_alarm_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = getString(R.string.kid_alarm_channel_desc)
            setSound(null, null)
            enableVibration(false)
            setBypassDnd(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildAlarmNotification(
        hour: Int,
        minute: Int,
        label: String,
        snoozeMinutes: Int,
        activityIntent: Intent
    ): Notification {
        val fullScreenPi = PendingIntent.getActivity(
            this,
            REQUEST_CODE_FULL_SCREEN,
            activityIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val snoozePi = PendingIntent.getService(
            this,
            REQUEST_CODE_ACTION_SNOOZE,
            createSnoozeIntent(this, snoozeMinutes),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val dismissPi = PendingIntent.getService(
            this,
            REQUEST_CODE_ACTION_DISMISS,
            createDismissIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val formattedTime = String.format(Locale.US, "%02d:%02d", hour.coerceIn(0, 23), minute.coerceIn(0, 59))
        val displayLabel = label.ifBlank { getString(R.string.kid_alarm_default_label) }
        val contentText = "$formattedTime · $displayLabel"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(getString(R.string.kid_alarm_notification_title))
            .setContentText(contentText)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setFullScreenIntent(fullScreenPi, true)
            .setContentIntent(fullScreenPi)
            .addAction(
                android.R.drawable.ic_popup_reminder,
                getString(R.string.kid_alarm_btn_snooze, snoozeMinutes),
                snoozePi
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.kid_alarm_btn_dismiss),
                dismissPi
            )
            .build()
    }

    private fun startAlarmAudio() {
        val uris = listOfNotNull(
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        )
        for (uri in uris) {
            if (tryStartMediaPlayer(uri)) {
                return
            }
        }
        Log.e(TAG, "Failed to play any default alarm/ringtone/notification sound")
    }

    private fun tryStartMediaPlayer(uri: Uri): Boolean {
        return try {
            val player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                setDataSource(applicationContext, uri)
                isLooping = true
                prepare()
                start()
            }
            mediaPlayer = player
            true
        } catch (e: Exception) {
            Log.w(TAG, "Could not start MediaPlayer for uri=$uri", e)
            false
        }
    }

    private fun startAlarmVibration() {
        try {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            vibrator = vib
            if (vib?.hasVibrator() == true) {
                val pattern = longArrayOf(0L, 600L, 400L)
                vib.vibrate(VibrationEffect.createWaveform(pattern, 0))
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not start alarm vibration", e)
        }
    }

    private fun stopPlaybackAndVibration() {
        safetyHandler.removeCallbacks(autoStopRunnable)

        try {
            mediaPlayer?.let { player ->
                if (player.isPlaying) {
                    player.stop()
                }
                player.release()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping MediaPlayer", e)
        } finally {
            mediaPlayer = null
        }

        try {
            vibrator?.cancel()
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping Vibrator", e)
        } finally {
            vibrator = null
        }
    }

    private fun stopRingingAndService() {
        cleanupRingingState()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun cleanupRingingState() {
        if (hasCleanedUp) return
        hasCleanedUp = true
        stopPlaybackAndVibration()
        isCurrentlyRinging = false

        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {}
        wakeLock = null

        try {
            if (screenWakeLock?.isHeld == true) {
                screenWakeLock?.release()
            }
        } catch (_: Exception) {}
        screenWakeLock = null

        sendBroadcast(
            Intent(ACTION_ALARM_STOPPED_BROADCAST).apply {
                setPackage(packageName)
            }
        )
    }

    override fun onDestroy() {
        cleanupRingingState()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "KidAlarmService"
        private const val AUTO_STOP_TIMEOUT_MS = 10 * 60 * 1000L

        const val CHANNEL_ID = "kid_alarm_channel"
        const val NOTIFICATION_ID = 2002

        const val ACTION_START_RINGING = "com.familylink.buddy.child.ACTION_START_RINGING"
        const val ACTION_DISMISS = "com.familylink.buddy.child.ACTION_DISMISS"
        const val ACTION_SNOOZE = "com.familylink.buddy.child.ACTION_SNOOZE"
        const val ACTION_ALARM_STOPPED_BROADCAST = "com.familylink.buddy.child.ACTION_ALARM_STOPPED"

        const val EXTRA_HOUR = "extra_hour"
        const val EXTRA_MINUTE = "extra_minute"
        const val EXTRA_LABEL = "extra_label"
        const val EXTRA_VIBRATE = "extra_vibrate"
        const val EXTRA_SNOOZE_MINUTES = "extra_snooze_minutes"

        private const val REQUEST_CODE_FULL_SCREEN = 3100
        private const val REQUEST_CODE_ACTION_SNOOZE = 3101
        private const val REQUEST_CODE_ACTION_DISMISS = 3102

        @Volatile
        var isCurrentlyRinging: Boolean = false

        /**
         * Creates an intent to start [KidAlarmService] in ringing mode for [config].
         */
        fun createStartIntent(context: Context, config: AlarmClockConfig): Intent {
            return Intent(context, KidAlarmService::class.java).apply {
                action = ACTION_START_RINGING
                putExtra(EXTRA_HOUR, config.hour)
                putExtra(EXTRA_MINUTE, config.minute)
                putExtra(EXTRA_LABEL, config.label)
                putExtra(EXTRA_VIBRATE, config.vibrate)
                putExtra(EXTRA_SNOOZE_MINUTES, config.snoozeMinutes)
            }
        }

        /**
         * Creates an intent to dismiss the active alarm ringing.
         */
        fun createDismissIntent(context: Context): Intent {
            return Intent(context, KidAlarmService::class.java).apply {
                action = ACTION_DISMISS
            }
        }

        /**
         * Creates an intent to snooze the active alarm for [snoozeMinutes].
         */
        fun createSnoozeIntent(context: Context, snoozeMinutes: Int = 5): Intent {
            return Intent(context, KidAlarmService::class.java).apply {
                action = ACTION_SNOOZE
                putExtra(EXTRA_SNOOZE_MINUTES, snoozeMinutes)
            }
        }
    }
}
