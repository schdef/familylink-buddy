package com.familylink.buddy.child.data

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Manages real `.m4a` AAC voice recording, waveform sampling, and playback for Family Chat.
 */
class WalkieTalkieAudioManager(
    private val context: Context,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
) {
    /**
     * Result returned by [stopRecording] containing the recorded file, duration, and 24-bar waveform.
     */
    data class RecordingResult(
        val file: File,
        val durationMs: Long,
        val waveform: List<Int>
    )

    companion object {
        private const val TAG = "WalkieTalkieAudio"
        const val AUDIO_DIR_NAME = "walkie_talkie_audio"
        const val DEFAULT_WAVEFORM_BARS = 24
        private const val SAMPLE_INTERVAL_MS = 80L
        private const val PLAYBACK_POLL_MS = 100L
        private const val MAX_RECORDING_MS = 120_000L

        /**
         * Resolves and ensures the local directory holding walkie-talkie `.m4a` clips under [filesDir].
         */
        fun getAudioDir(filesDir: File): File {
            return File(filesDir, AUDIO_DIR_NAME).apply {
                if (!exists()) mkdirs()
            }
        }

        /**
         * Resolves and ensures the local directory holding walkie-talkie `.m4a` clips.
         */
        fun getAudioDir(context: Context): File = getAudioDir(context.filesDir)

        /**
         * Resolves a safe `.m4a` file inside [filesDir]/[AUDIO_DIR_NAME] using sanitized message ID.
         */
        fun resolveAudioFile(filesDir: File, messageId: String): File {
            val dir = getAudioDir(filesDir)
            val safeId = FamilyChatMessage.sanitizeMessageId(messageId)
            val candidate = File(dir, "$safeId.m4a")
            if (!candidate.canonicalPath.startsWith(dir.canonicalPath + File.separator)) {
                throw SecurityException("Invalid audio file path")
            }
            return candidate
        }

        /**
         * Resolves a safe `.m4a` file inside [getAudioDir] using sanitized message ID.
         */
        fun getAudioFile(context: Context, messageId: String): File =
            resolveAudioFile(context.filesDir, messageId)

        /**
         * Normalizes [MediaRecorder.getMaxAmplitude] (0..32767) into a perceptual 0..100 integer.
         */
        fun normalizeAmplitude(rawMaxAmplitude: Int): Int {
            if (rawMaxAmplitude <= 0) return 0
            val clamped = rawMaxAmplitude.coerceAtMost(32767)
            val ratio = sqrt(clamped / 32767.0)
            return (ratio * 100.0).roundToInt().coerceIn(0, 100)
        }

        /**
         * Resamples raw amplitude samples to exactly [targetBars] bars bounded in 0..100.
         */
        fun resampleWaveform(samples: List<Int>, targetBars: Int = DEFAULT_WAVEFORM_BARS): List<Int> {
            if (targetBars <= 0) return emptyList()
            if (samples.isEmpty()) return List(targetBars) { 0 }
            if (samples.size == 1) {
                val v = samples[0].coerceIn(0, 100)
                return List(targetBars) { v }
            }
            if (samples.size == targetBars) {
                return samples.map { it.coerceIn(0, 100) }
            }
            if (samples.size < targetBars) {
                return List(targetBars) { barIdx ->
                    val ratio = barIdx.toDouble() * (samples.size - 1) / (targetBars - 1).coerceAtLeast(1)
                    val low = ratio.toInt().coerceIn(0, samples.lastIndex)
                    val high = (low + 1).coerceIn(0, samples.lastIndex)
                    val frac = ratio - low
                    val interpolated = samples[low] + (samples[high] - samples[low]) * frac
                    interpolated.roundToInt().coerceIn(0, 100)
                }
            }
            // Downsample by averaging buckets so peaks and cadence remain representative.
            return List(targetBars) { barIdx ->
                val start = (barIdx * samples.size) / targetBars
                val end = (((barIdx + 1) * samples.size) / targetBars).coerceAtLeast(start + 1).coerceAtMost(samples.size)
                var sum = 0
                for (i in start until end) {
                    sum += samples[i].coerceIn(0, 100)
                }
                (sum / (end - start)).coerceIn(0, 100)
            }
        }

        /**
         * Formats a duration in milliseconds as `m:ss` (e.g., `4200` -> `"0:04"`).
         */
        fun formatDurationMs(durationMs: Long): String {
            val totalSeconds = durationMs.coerceAtLeast(0L) / 1000L
            val minutes = totalSeconds / 60L
            val seconds = totalSeconds % 60L
            return String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _recordingDurationMs = MutableStateFlow(0L)
    val recordingDurationMs: StateFlow<Long> = _recordingDurationMs.asStateFlow()

    private val _liveAmplitude = MutableStateFlow(0)
    val liveAmplitude: StateFlow<Int> = _liveAmplitude.asStateFlow()

    private val _liveWaveform = MutableStateFlow<List<Int>>(emptyList())
    val liveWaveform: StateFlow<List<Int>> = _liveWaveform.asStateFlow()

    private val _playingMessageId = MutableStateFlow<String?>(null)
    val playingMessageId: StateFlow<String?> = _playingMessageId.asStateFlow()

    private val _isPlaybackPlaying = MutableStateFlow(false)
    val isPlaybackPlaying: StateFlow<Boolean> = _isPlaybackPlaying.asStateFlow()

    private val _playbackPositionMs = MutableStateFlow(0L)
    val playbackPositionMs: StateFlow<Long> = _playbackPositionMs.asStateFlow()

    private val _playbackDurationMs = MutableStateFlow(0L)
    val playbackDurationMs: StateFlow<Long> = _playbackDurationMs.asStateFlow()

    private var mediaRecorder: MediaRecorder? = null
    private var activeRecordingFile: File? = null
    private var recordingStartMs: Long = 0L
    private val recordedSamples = mutableListOf<Int>()
    private var samplingJob: Job? = null

    private var mediaPlayer: MediaPlayer? = null
    private var playbackJob: Job? = null

    /**
     * Begins recording an AAC `.m4a` voice message for [messageId]. Returns true if started.
     */
    fun startRecording(messageId: String): Boolean {
        stopPlayback()
        cancelRecording()

        val targetFile = try {
            getAudioFile(context, messageId)
        } catch (t: Throwable) {
            Log.e(TAG, "Invalid recording target for $messageId", t)
            return false
        }

        val recorder = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed constructing MediaRecorder", t)
            return false
        }

        return try {
            recorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(44100)
                setAudioEncodingBitRate(48000)
                setAudioChannels(1)
                setOutputFile(targetFile.absolutePath)
                prepare()
                start()
            }

            mediaRecorder = recorder
            activeRecordingFile = targetFile
            recordingStartMs = System.currentTimeMillis()
            recordedSamples.clear()
            _isRecording.value = true
            _recordingDurationMs.value = 0L
            _liveAmplitude.value = 0
            _liveWaveform.value = emptyList()

            samplingJob = scope.launch {
                while (isActive && _isRecording.value) {
                    val elapsed = (System.currentTimeMillis() - recordingStartMs).coerceAtLeast(0L)
                    _recordingDurationMs.value = elapsed
                    val amp = try {
                        normalizeAmplitude(mediaRecorder?.maxAmplitude ?: 0)
                    } catch (_: Throwable) {
                        0
                    }
                    _liveAmplitude.value = amp
                    recordedSamples.add(amp)
                    _liveWaveform.value = recordedSamples.takeLast(DEFAULT_WAVEFORM_BARS)
                    if (elapsed >= MAX_RECORDING_MS) {
                        break
                    }
                    delay(SAMPLE_INTERVAL_MS)
                }
            }
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed starting MediaRecorder", t)
            safeReleaseRecorder(recorder, stopFirst = false)
            try {
                targetFile.delete()
            } catch (_: Throwable) {}
            resetRecordingState()
            false
        }
    }

    /**
     * Stops active recording and returns [RecordingResult], or null if recording failed or was empty.
     */
    fun stopRecording(): RecordingResult? {
        val recorder = mediaRecorder ?: return null
        val file = activeRecordingFile
        val elapsed = (System.currentTimeMillis() - recordingStartMs).coerceAtLeast(0L)
        val samplesSnapshot = recordedSamples.toList()

        samplingJob?.cancel()
        samplingJob = null
        mediaRecorder = null
        activeRecordingFile = null

        val stoppedCleanly = safeReleaseRecorder(recorder, stopFirst = true)
        resetRecordingState()

        if (!stoppedCleanly || file == null || !file.exists() || file.length() == 0L) {
            try {
                file?.delete()
            } catch (_: Throwable) {}
            return null
        }

        val finalSamples = if (samplesSnapshot.isEmpty()) listOf(18, 32, 24, 18) else samplesSnapshot
        return RecordingResult(
            file = file,
            durationMs = elapsed.coerceAtLeast(400L),
            waveform = resampleWaveform(finalSamples, DEFAULT_WAVEFORM_BARS)
        )
    }

    /**
     * Cancels active recording and removes any temporary `.m4a` file from disk.
     */
    fun cancelRecording() {
        samplingJob?.cancel()
        samplingJob = null
        val recorder = mediaRecorder
        val file = activeRecordingFile
        mediaRecorder = null
        activeRecordingFile = null
        if (recorder != null) {
            safeReleaseRecorder(recorder, stopFirst = true)
        }
        try {
            if (file != null && file.exists()) {
                file.delete()
            }
        } catch (_: Throwable) {}
        resetRecordingState()
    }

    /**
     * Plays [file] for [messageId], or pauses/resumes if [messageId] is already active.
     */
    fun playOrPause(messageId: String, file: File, fallbackDurationMs: Long = 0L) {
        val currentPlayer = mediaPlayer
        if (_playingMessageId.value == messageId && currentPlayer != null) {
            try {
                if (currentPlayer.isPlaying) {
                    currentPlayer.pause()
                    playbackJob?.cancel()
                    playbackJob = null
                    _isPlaybackPlaying.value = false
                } else {
                    currentPlayer.start()
                    _isPlaybackPlaying.value = true
                    startPlaybackPolling()
                }
                return
            } catch (t: Throwable) {
                Log.w(TAG, "Error toggling playback for $messageId", t)
                stopPlayback()
            }
        }

        stopPlayback()
        if (!file.exists() || file.length() == 0L) {
            Log.w(TAG, "Cannot play missing or empty audio file: ${file.absolutePath}")
            return
        }

        var player: MediaPlayer? = null
        try {
            player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(file.absolutePath)
                prepare()
                setOnCompletionListener {
                    stopPlayback()
                }
                setOnErrorListener { _, what, extra ->
                    Log.e(TAG, "MediaPlayer error what=$what extra=$extra")
                    stopPlayback()
                    true
                }
                start()
            }

            mediaPlayer = player
            _playingMessageId.value = messageId
            _isPlaybackPlaying.value = true
            _playbackPositionMs.value = 0L
            val actualDuration = try {
                player.duration.toLong().takeIf { it > 0L } ?: fallbackDurationMs
            } catch (_: Throwable) {
                fallbackDurationMs
            }
            _playbackDurationMs.value = actualDuration.coerceAtLeast(0L)
            startPlaybackPolling()
        } catch (t: Throwable) {
            Log.e(TAG, "Failed playing audio file ${file.absolutePath}", t)
            safeReleasePlayer(player)
            stopPlayback()
        }
    }

    /**
     * Stops and releases active playback safely.
     */
    fun stopPlayback() {
        playbackJob?.cancel()
        playbackJob = null
        val player = mediaPlayer
        mediaPlayer = null
        safeReleasePlayer(player)
        _playingMessageId.value = null
        _isPlaybackPlaying.value = false
        _playbackPositionMs.value = 0L
        _playbackDurationMs.value = 0L
    }

    /**
     * Releases all recording and playback resources.
     */
    fun release() {
        cancelRecording()
        stopPlayback()
    }

    private fun startPlaybackPolling() {
        playbackJob?.cancel()
        playbackJob = scope.launch {
            while (isActive && _isPlaybackPlaying.value) {
                val player = mediaPlayer ?: break
                try {
                    if (player.isPlaying) {
                        _playbackPositionMs.value = player.currentPosition.toLong().coerceAtLeast(0L)
                    }
                } catch (_: Throwable) {}
                delay(PLAYBACK_POLL_MS)
            }
        }
    }

    private fun resetRecordingState() {
        recordedSamples.clear()
        _isRecording.value = false
        _recordingDurationMs.value = 0L
        _liveAmplitude.value = 0
        _liveWaveform.value = emptyList()
    }

    private fun safeReleaseRecorder(recorder: MediaRecorder, stopFirst: Boolean): Boolean {
        var stoppedOk = true
        if (stopFirst) {
            try {
                recorder.stop()
            } catch (t: Throwable) {
                Log.w(TAG, "MediaRecorder.stop failed: ${t.message}")
                stoppedOk = false
            }
        }
        try {
            recorder.reset()
        } catch (_: Throwable) {}
        try {
            recorder.release()
        } catch (t: Throwable) {
            Log.w(TAG, "MediaRecorder.release failed: ${t.message}")
        }
        return stoppedOk
    }

    private fun safeReleasePlayer(player: MediaPlayer?) {
        if (player == null) return
        try {
            if (player.isPlaying) {
                player.stop()
            }
        } catch (_: Throwable) {}
        try {
            player.release()
        } catch (t: Throwable) {
            Log.w(TAG, "MediaPlayer.release failed: ${t.message}")
        }
    }
}
