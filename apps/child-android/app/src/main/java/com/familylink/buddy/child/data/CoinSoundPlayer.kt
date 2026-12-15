package com.familylink.buddy.child.data

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlin.math.sin

/**
 * Thread-safe synthesized coin and jingle audio player safe to call from any Activity or coroutine.
 */
object CoinSoundPlayer {
    private const val TAG = "CoinSoundPlayer"

    /**
     * Plays a bright two-tone golden coin chime asynchronously on a daemon thread,
     * swallowing any audio hardware exceptions safely.
     */
    fun playCoinSound(@Suppress("UNUSED_PARAMETER") context: Context? = null) {
        playAsync {
            val sampleRate = 8000
            val numSamples1 = (0.08 * sampleRate).toInt()
            val numSamples2 = (0.18 * sampleRate).toInt()
            val generatedSnd = ByteArray(2 * (numSamples1 + numSamples2))

            var idx = 0
            for (i in 0 until numSamples1) {
                val sample = sin(2.0 * Math.PI * i / (sampleRate / 1300.0))
                val pcm = (sample * 32767).toInt()
                generatedSnd[idx++] = (pcm and 0x00ff).toByte()
                generatedSnd[idx++] = (pcm and 0xff00 ushr 8).toByte()
            }
            for (i in 0 until numSamples2) {
                val sample = sin(2.0 * Math.PI * i / (sampleRate / 1800.0))
                val pcm = (sample * 32767).toInt()
                generatedSnd[idx++] = (pcm and 0x00ff).toByte()
                generatedSnd[idx++] = (pcm and 0xff00 ushr 8).toByte()
            }

            playPcmStatic(sampleRate, generatedSnd, durationMs = 320L)
        }
    }

    /**
     * Plays an ascending three-note activation jingle asynchronously on a daemon thread,
     * swallowing any audio hardware exceptions safely.
     */
    fun playJingleSound(@Suppress("UNUSED_PARAMETER") context: Context? = null) {
        playAsync {
            val sampleRate = 8000
            val numSamples = (0.12 * sampleRate).toInt()
            val freqs = doubleArrayOf(523.25, 659.25, 783.99)
            val generatedSnd = ByteArray(2 * numSamples * freqs.size)

            var idx = 0
            for (freq in freqs) {
                for (i in 0 until numSamples) {
                    val value = sin(2.0 * Math.PI * i / (sampleRate / freq))
                    val pcm = (value * 32767).toInt()
                    generatedSnd[idx++] = (pcm and 0x00ff).toByte()
                    generatedSnd[idx++] = (pcm and 0xff00 ushr 8).toByte()
                }
            }

            playPcmStatic(sampleRate, generatedSnd, durationMs = 420L)
        }
    }

    private fun playAsync(block: () -> Unit) {
        Thread {
            try {
                block()
            } catch (t: Throwable) {
                Log.w(TAG, "Error playing coin synth sound", t)
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun playPcmStatic(sampleRate: Int, pcmData: ByteArray, durationMs: Long) {
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val format = AudioFormat.Builder()
            .setSampleRate(sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .build()
        val track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setBufferSizeInBytes(pcmData.size)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        try {
            track.write(pcmData, 0, pcmData.size)
            track.play()
            Thread.sleep(durationMs)
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }
}
