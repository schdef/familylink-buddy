package com.familylink.buddy.parent

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import android.util.Base64
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.io.File
import kotlin.math.sqrt

class WalkieTalkieAudioHelper(private val activity: Activity) {

    companion object {
        const val CHANNEL_NAME = "com.familylink.buddy.parent/audio"
        private const val REQUEST_CODE_RECORD_AUDIO = 2001
    }

    private var pendingPermissionResult: MethodChannel.Result? = null
    private var mediaRecorder: MediaRecorder? = null
    private var recordingFile: File? = null
    private var recordingStartTimeMs: Long = 0L

    private var mediaPlayer: MediaPlayer? = null
    private var currentMessageId: String? = null
    private var isCompleted: Boolean = false

    fun handleMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "hasRecordPermission" -> {
                result.success(hasRecordPermission())
            }
            "requestRecordPermission" -> {
                requestRecordPermission(result)
            }
            "startRecording" -> {
                startRecording(result)
            }
            "getRecordingAmplitude" -> {
                getRecordingAmplitude(result)
            }
            "stopRecording" -> {
                stopRecording(result)
            }
            "cancelRecording" -> {
                cancelRecordingInternal()
                result.success(true)
            }
            "playAudio" -> {
                val messageId = call.argument<String>("messageId") ?: ""
                val audioBase64 = call.argument<String>("audioBase64")
                val filePath = call.argument<String>("filePath")
                playAudio(messageId, audioBase64, filePath, result)
            }
            "pauseAudio" -> {
                pauseAudio(result)
            }
            "stopAudio" -> {
                stopAudioInternal()
                result.success(true)
            }
            "getPlaybackStatus" -> {
                getPlaybackStatus(result)
            }
            else -> result.notImplemented()
        }
    }

    private fun hasRecordPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            activity,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestRecordPermission(result: MethodChannel.Result) {
        if (hasRecordPermission()) {
            result.success(true)
            return
        }
        if (pendingPermissionResult != null) {
            result.error("ALREADY_ACTIVE", "Permission request already in progress", null)
            return
        }
        pendingPermissionResult = result
        ActivityCompat.requestPermissions(
            activity,
            arrayOf(Manifest.permission.RECORD_AUDIO),
            REQUEST_CODE_RECORD_AUDIO
        )
    }

    fun onRequestPermissionsResult(
        requestCode: Int,
        @Suppress("UNUSED_PARAMETER") permissions: Array<out String>,
        grantResults: IntArray
    ): Boolean {
        if (requestCode != REQUEST_CODE_RECORD_AUDIO) return false
        val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        pendingPermissionResult?.success(granted)
        pendingPermissionResult = null
        return true
    }

    private fun startRecording(result: MethodChannel.Result) {
        if (!hasRecordPermission()) {
            result.error("PERMISSION_DENIED", "RECORD_AUDIO permission not granted", null)
            return
        }

        stopAudioInternal()
        cancelRecordingInternal()

        val outFile = File(activity.cacheDir, "wt_rec_${System.currentTimeMillis()}.m4a")
        try {
            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(activity)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            recorder.setAudioSamplingRate(44100)
            recorder.setAudioEncodingBitRate(48000)
            recorder.setAudioChannels(1)
            recorder.setOutputFile(outFile.absolutePath)
            recorder.prepare()
            recorder.start()

            mediaRecorder = recorder
            recordingFile = outFile
            recordingStartTimeMs = SystemClock.elapsedRealtime()
            result.success(true)
        } catch (e: Exception) {
            try {
                mediaRecorder?.release()
            } catch (_: Exception) {}
            mediaRecorder = null
            recordingFile = null
            if (outFile.exists()) {
                outFile.delete()
            }
            result.error("RECORD_ERROR", "Failed to start recording: ${e.message}", null)
        }
    }

    private fun getRecordingAmplitude(result: MethodChannel.Result) {
        val recorder = mediaRecorder
        if (recorder == null) {
            result.success(0)
            return
        }
        val raw = try {
            recorder.maxAmplitude
        } catch (_: Exception) {
            0
        }
        val normalized = (sqrt(raw.coerceIn(0, 32767) / 32767.0) * 100.0)
            .toInt()
            .coerceIn(0, 100)
        result.success(normalized)
    }

    private fun stopRecording(result: MethodChannel.Result) {
        val recorder = mediaRecorder
        val file = recordingFile
        val startMs = recordingStartTimeMs

        mediaRecorder = null
        recordingFile = null
        recordingStartTimeMs = 0L

        if (recorder == null || file == null) {
            result.error("NOT_RECORDING", "No active recording", null)
            return
        }

        val durationMs = (SystemClock.elapsedRealtime() - startMs).toInt().coerceAtLeast(0)
        try {
            recorder.stop()
        } catch (e: RuntimeException) {
            try {
                recorder.release()
            } catch (_: Exception) {}
            if (file.exists()) {
                file.delete()
            }
            result.error("RECORD_TOO_SHORT", "Recording stopped too quickly: ${e.message}", null)
            return
        }

        try {
            recorder.release()
        } catch (_: Exception) {}

        if (!file.exists() || file.length() == 0L) {
            result.error("EMPTY_RECORDING", "Recorded file is empty", null)
            return
        }

        try {
            val bytes = file.readBytes()
            val audioBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            result.success(
                mapOf(
                    "path" to file.absolutePath,
                    "durationMs" to durationMs,
                    "audioBase64" to audioBase64
                )
            )
        } catch (e: Exception) {
            result.error("READ_ERROR", "Failed to read recorded audio: ${e.message}", null)
        }
    }

    private fun cancelRecordingInternal() {
        val recorder = mediaRecorder
        val file = recordingFile
        mediaRecorder = null
        recordingFile = null
        recordingStartTimeMs = 0L

        if (recorder != null) {
            try {
                recorder.stop()
            } catch (_: Exception) {}
            try {
                recorder.release()
            } catch (_: Exception) {}
        }
        if (file != null && file.exists()) {
            try {
                file.delete()
            } catch (_: Exception) {}
        }
    }

    private fun playAudio(
        messageId: String,
        audioBase64: String?,
        filePath: String?,
        result: MethodChannel.Result
    ) {
        if (messageId.isBlank()) {
            result.error("INVALID_ARGUMENT", "messageId must not be blank", null)
            return
        }

        // Resume if the same message is currently paused
        val existingPlayer = mediaPlayer
        if (existingPlayer != null && currentMessageId == messageId && !isCompleted) {
            try {
                if (!existingPlayer.isPlaying) {
                    existingPlayer.start()
                }
                result.success(true)
                return
            } catch (_: Exception) {
                stopAudioInternal()
            }
        }

        stopAudioInternal()

        val safeId = messageId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val targetFile: File = if (!filePath.isNullOrBlank() && File(filePath).exists()) {
            File(filePath)
        } else {
            val audioDir = File(activity.cacheDir, "wt_audio").apply { mkdirs() }
            val cachedFile = File(audioDir, "$safeId.m4a")
            if (!cachedFile.exists() && !audioBase64.isNullOrBlank()) {
                try {
                    val decoded = Base64.decode(audioBase64, Base64.DEFAULT)
                    cachedFile.writeBytes(decoded)
                } catch (e: Exception) {
                    result.error("DECODE_ERROR", "Failed to decode audioBase64: ${e.message}", null)
                    return
                }
            }
            cachedFile
        }

        if (!targetFile.exists() || targetFile.length() == 0L) {
            result.error("AUDIO_NOT_FOUND", "Audio file not found for message $messageId", null)
            return
        }

        try {
            val player = MediaPlayer()
            player.setDataSource(targetFile.absolutePath)
            player.setOnCompletionListener {
                isCompleted = true
                currentMessageId = null
            }
            player.prepare()
            player.start()

            mediaPlayer = player
            currentMessageId = messageId
            isCompleted = false
            result.success(true)
        } catch (e: Exception) {
            stopAudioInternal()
            result.error("PLAY_ERROR", "Failed to play audio: ${e.message}", null)
        }
    }

    private fun pauseAudio(result: MethodChannel.Result) {
        try {
            val player = mediaPlayer
            if (player != null && player.isPlaying) {
                player.pause()
            }
            result.success(true)
        } catch (e: Exception) {
            result.error("PAUSE_ERROR", "Failed to pause audio: ${e.message}", null)
        }
    }

    private fun stopAudioInternal() {
        val player = mediaPlayer
        mediaPlayer = null
        currentMessageId = null
        isCompleted = false
        if (player != null) {
            try {
                if (player.isPlaying) {
                    player.stop()
                }
            } catch (_: Exception) {}
            try {
                player.release()
            } catch (_: Exception) {}
        }
    }

    private fun getPlaybackStatus(result: MethodChannel.Result) {
        val player = mediaPlayer
        if (player == null || isCompleted) {
            result.success(
                mapOf(
                    "isPlaying" to false,
                    "positionMs" to 0,
                    "durationMs" to 0,
                    "currentMessageId" to null
                )
            )
            return
        }

        val playing = try {
            player.isPlaying
        } catch (_: Exception) {
            false
        }
        val duration = try {
            player.duration.coerceAtLeast(0)
        } catch (_: Exception) {
            0
        }
        val position = try {
            player.currentPosition.coerceIn(0, if (duration > 0) duration else Int.MAX_VALUE)
        } catch (_: Exception) {
            0
        }

        result.success(
            mapOf(
                "isPlaying" to playing,
                "positionMs" to position,
                "durationMs" to duration,
                "currentMessageId" to currentMessageId
            )
        )
    }

    fun destroy() {
        cancelRecordingInternal()
        stopAudioInternal()
        pendingPermissionResult = null
    }
}
