package com.familylink.buddy.child.service

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.webrtc.*
import org.webrtc.audio.JavaAudioDeviceModule
import java.nio.ByteBuffer

class WebRtcManager(
    private val context: Context,
    private val coroutineScope: CoroutineScope
) {
    data class ParsedIceCandidate(
        val sdpMid: String,
        val sdpMLineIndex: Int,
        val candidate: String
    )

    enum class SignalingAction {
        OFFER,
        ANSWER,
        ICE_CANDIDATE,
        CLOSE,
        SIMULATED_OFFER,
        IGNORED
    }

    companion object {
        private const val TAG = "WebRtcManager"
        @Volatile
        var activeInstance: WebRtcManager? = null

        @Volatile
        var isWebRtcInitialized = false

        /**
         * Parses an `ICE_CANDIDATE` signaling map into a structured [ParsedIceCandidate].
         */
        fun parseIceCandidateMessage(data: Map<String, Any>): ParsedIceCandidate {
            val sdpMid = data["sdpMid"] as? String ?: ""
            val sdpMLineIndex = (data["sdpMLineIndex"] as? Number)?.toInt() ?: 0
            val candidateSdp = data["candidate"] as? String ?: ""
            return ParsedIceCandidate(sdpMid, sdpMLineIndex, candidateSdp)
        }

        /**
         * Builds the outgoing SDP response payload map (`OFFER` / `ANSWER`).
         */
        fun buildSdpResponsePayload(
            type: String,
            sdp: String,
            sessionId: String,
            timestamp: Long = System.currentTimeMillis()
        ): Map<String, Any> {
            return mapOf(
                "type" to type,
                "sdp" to sdp,
                "sessionId" to sessionId,
                "timestamp" to timestamp
            )
        }

        /**
         * Builds the outgoing `ICE_CANDIDATE` signaling payload map.
         */
        fun buildIceCandidatePayload(
            sdpMid: String,
            sdpMLineIndex: Int,
            candidateSdp: String,
            sessionId: String,
            timestamp: Long = System.currentTimeMillis()
        ): Map<String, Any> {
            return mapOf(
                "type" to "ICE_CANDIDATE",
                "sdpMid" to sdpMid,
                "sdpMLineIndex" to sdpMLineIndex,
                "candidate" to candidateSdp,
                "sessionId" to sessionId,
                "timestamp" to timestamp
            )
        }

        /**
         * Returns true when both [deviceToken] and [sessionId] are non-empty so signaling can start.
         */
        fun canStartListeningToSignaling(deviceToken: String, sessionId: String): Boolean {
            return deviceToken.isNotEmpty() && sessionId.isNotEmpty()
        }

        /**
         * Pure dispatcher for incoming WebRTC signaling payloads.
         */
        fun routeSignalingMessage(
            data: Map<String, Any>,
            isSimulating: Boolean,
            onOffer: (String) -> Unit = {},
            onAnswer: (String) -> Unit = {},
            onIceCandidate: (ParsedIceCandidate) -> Unit = {},
            onClose: () -> Unit = {},
            onSimulatedOffer: () -> Unit = {}
        ): SignalingAction {
            val type = data["type"] as? String ?: return SignalingAction.IGNORED

            if (isSimulating) {
                return when (type) {
                    "OFFER" -> {
                        onSimulatedOffer()
                        SignalingAction.SIMULATED_OFFER
                    }
                    "CLOSE" -> {
                        onClose()
                        SignalingAction.CLOSE
                    }
                    else -> SignalingAction.IGNORED
                }
            }

            return when (type) {
                "OFFER" -> {
                    val sdp = data["sdp"] as? String ?: return SignalingAction.IGNORED
                    onOffer(sdp)
                    SignalingAction.OFFER
                }
                "ANSWER" -> {
                    val sdp = data["sdp"] as? String ?: return SignalingAction.IGNORED
                    onAnswer(sdp)
                    SignalingAction.ANSWER
                }
                "ICE_CANDIDATE" -> {
                    val parsed = parseIceCandidateMessage(data)
                    onIceCandidate(parsed)
                    SignalingAction.ICE_CANDIDATE
                }
                "CLOSE" -> {
                    onClose()
                    SignalingAction.CLOSE
                }
                else -> SignalingAction.IGNORED
            }
        }

        /**
         * Pure helper to detect Android Emulator builds for walkie-talkie simulation fallback.
         */
        fun isEmulatorDevice(
            brand: String,
            device: String,
            hardware: String,
            model: String,
            product: String
        ): Boolean {
            return (brand.startsWith("generic") && device.startsWith("generic"))
                || hardware.contains("goldfish")
                || hardware.contains("ranchu")
                || model.contains("google_sdk")
                || model.contains("Emulator")
                || model.contains("Android SDK built for x86")
                || product.contains("sdk_google")
                || product.contains("google_sdk")
                || product.contains("emulator")
                || product.contains("simulator")
        }
    }

    private var peerConnectionFactory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var localAudioTrack: org.webrtc.AudioTrack? = null
    private var activeSessionId: String? = null
    private var deviceToken: String? = null

    // Callbacks
    var onOutgoingSignalingMessage: ((type: String, payload: Map<String, Any>) -> Unit)? = null

    // Emulator simulate variables
    private var isSimulating = false
    private var simulationJob: Job? = null
    private var audioTrackMock: AudioTrack? = null

    // Callbacks
    var onStreamStateChanged: ((isPlaying: Boolean) -> Unit)? = null
    var onSessionClosed: (() -> Unit)? = null

    init {
        activeInstance = this
        checkEmulatorMode()
        initWebRtc()
    }

    private fun checkEmulatorMode() {
        val brand = Build.BRAND ?: ""
        val device = Build.DEVICE ?: ""
        val hardware = Build.HARDWARE ?: ""
        val model = Build.MODEL ?: ""
        val product = Build.PRODUCT ?: ""

        if (isEmulatorDevice(brand, device, hardware, model, product)) {
            Log.i(TAG, "Running on Android Emulator: forcing Walkie-Talkie Simulation Mode")
            isSimulating = true
        }
    }

    private fun initWebRtc() {
        try {
            // Initialize WebRTC PeerConnectionFactory once per process
            synchronized(Companion) {
                if (!isWebRtcInitialized) {
                    val options = PeerConnectionFactory.InitializationOptions.builder(context)
                        .setEnableInternalTracer(true)
                        .createInitializationOptions()
                    PeerConnectionFactory.initialize(options)
                    isWebRtcInitialized = true
                }
            }

            val factoryOptions = PeerConnectionFactory.Options()
            val audioDeviceModule = JavaAudioDeviceModule.builder(context)
                .setAudioRecordErrorCallback(object : JavaAudioDeviceModule.AudioRecordErrorCallback {
                    override fun onWebRtcAudioRecordInitError(errorMessage: String?) {
                        Log.e(TAG, "WebRTC AudioRecord init error: $errorMessage")
                    }

                    override fun onWebRtcAudioRecordStartError(
                        errorCode: JavaAudioDeviceModule.AudioRecordStartErrorCode?,
                        errorMessage: String?
                    ) {
                        Log.e(TAG, "WebRTC AudioRecord start error ($errorCode): $errorMessage")
                    }

                    override fun onWebRtcAudioRecordError(errorMessage: String?) {
                        Log.e(TAG, "WebRTC AudioRecord error: $errorMessage")
                    }
                })
                .setAudioTrackErrorCallback(object : JavaAudioDeviceModule.AudioTrackErrorCallback {
                    override fun onWebRtcAudioTrackInitError(errorMessage: String?) {
                        Log.e(TAG, "WebRTC AudioTrack init error: $errorMessage")
                    }

                    override fun onWebRtcAudioTrackStartError(
                        errorCode: JavaAudioDeviceModule.AudioTrackStartErrorCode?,
                        errorMessage: String?
                    ) {
                        Log.e(TAG, "WebRTC AudioTrack start error ($errorCode): $errorMessage")
                    }

                    override fun onWebRtcAudioTrackError(errorMessage: String?) {
                        Log.e(TAG, "WebRTC AudioTrack error: $errorMessage")
                    }
                })
                .createAudioDeviceModule()

            peerConnectionFactory = PeerConnectionFactory.builder()
                .setOptions(factoryOptions)
                .setAudioDeviceModule(audioDeviceModule)
                .createPeerConnectionFactory()

            Log.d(TAG, "WebRTC Factory initialized successfully")
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to initialize WebRTC, enabling fallback simulation mode", t)
            isSimulating = true
        }
    }

    /**
     * Set up local signaling session
     */
    fun startListeningToSignaling(deviceToken: String, sessionId: String) {
        if (!canStartListeningToSignaling(deviceToken, sessionId)) return
        this.deviceToken = deviceToken
        closeActiveSession()
        activeSessionId = sessionId
        activeInstance = this
        Log.d(TAG, "WebRtcManager ready for local signaling session: $sessionId")
    }

    fun handleSignalingMessage(data: Map<String, Any>) {
        val type = data["type"] as? String ?: return
        Log.d(TAG, "Incoming signaling payload: type=$type")

        routeSignalingMessage(
            data = data,
            isSimulating = isSimulating,
            onOffer = { sdp -> handleWebRtcOffer(sdp) },
            onAnswer = { sdp -> handleWebRtcAnswer(sdp) },
            onIceCandidate = { parsed ->
                addIceCandidate(parsed.sdpMid, parsed.sdpMLineIndex, parsed.candidate)
            },
            onClose = { closeActiveSession() },
            onSimulatedOffer = {
                Log.d(TAG, "Simulated Offer: establishing local media mockup stream")
                onStreamStateChanged?.invoke(true)
                playSimulatedAudioStream()
            }
        )
    }

    private fun handleWebRtcOffer(sdp: String) {
        createPeerConnection()
        peerConnection?.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() {
                peerConnection?.createAnswer(object : SimpleSdpObserver() {
                    override fun onCreateSuccess(desc: SessionDescription?) {
                        desc?.let { answer ->
                            peerConnection?.setLocalDescription(object : SimpleSdpObserver() {
                                override fun onSetSuccess() {
                                    sendSdpResponse("ANSWER", answer.description)
                                }
                            }, answer)
                        }
                    }
                }, MediaConstraints())
            }
        }, SessionDescription(SessionDescription.Type.OFFER, sdp))
    }

    private fun handleWebRtcAnswer(sdp: String) {
        peerConnection?.setRemoteDescription(object : SimpleSdpObserver(), SdpObserver {
            override fun onSetSuccess() {
                Log.d(TAG, "Remote answer set successfully")
            }
        }, SessionDescription(SessionDescription.Type.ANSWER, sdp))
    }

    private fun addIceCandidate(sdpMid: String, sdpMLineIndex: Int, candidateSdp: String) {
        val candidate = IceCandidate(sdpMid, sdpMLineIndex, candidateSdp)
        peerConnection?.addIceCandidate(candidate)
    }

    private fun createPeerConnection() {
        if (peerConnection != null) return

        val rtcConfig = PeerConnection.RTCConfiguration(listOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer()
        ))
        
        peerConnection = peerConnectionFactory?.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                Log.d(TAG, "ICE Connection State: $state")
                if (state == PeerConnection.IceConnectionState.CONNECTED) {
                    onStreamStateChanged?.invoke(true)
                } else if (state == PeerConnection.IceConnectionState.DISCONNECTED || 
                           state == PeerConnection.IceConnectionState.FAILED) {
                    onStreamStateChanged?.invoke(false)
                }
            }
            override fun onIceConnectionReceivingChange(p0: Boolean) {}
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {}
            override fun onIceCandidate(candidate: IceCandidate?) {
                candidate?.let {
                    sendIceCandidate(it)
                }
            }
            override fun onIceCandidatesRemoved(p0: Array<out IceCandidate>?) {}
            override fun onAddStream(p0: MediaStream?) {
                p0?.audioTracks?.firstOrNull()?.let {
                    Log.d(TAG, "Received remote audio track")
                    onStreamStateChanged?.invoke(true)
                }
            }
            override fun onRemoveStream(p0: MediaStream?) {
                onStreamStateChanged?.invoke(false)
            }
            override fun onDataChannel(p0: DataChannel?) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(receiver: RtpReceiver?, mediaStreams: Array<out MediaStream>?) {}
        })

        // Add local audio
        val audioSource = peerConnectionFactory?.createAudioSource(MediaConstraints())
        val track = peerConnectionFactory?.createAudioTrack("local_audio_track", audioSource)
        localAudioTrack = track
        if (track != null) {
            peerConnection?.addTrack(track, listOf("local_media_stream"))
        }
    }

    private fun sendSdpResponse(type: String, sdp: String) {
        val sessionId = activeSessionId ?: return
        val updates = buildSdpResponsePayload(type, sdp, sessionId)
        onOutgoingSignalingMessage?.invoke(type, updates)
        Log.d(TAG, "Outgoing SDP response generated: type=$type")
    }

    private fun sendIceCandidate(candidate: IceCandidate) {
        val sessionId = activeSessionId ?: return
        val updates = buildIceCandidatePayload(
            sdpMid = candidate.sdpMid,
            sdpMLineIndex = candidate.sdpMLineIndex,
            candidateSdp = candidate.sdp,
            sessionId = sessionId
        )
        onOutgoingSignalingMessage?.invoke("ICE_CANDIDATE", updates)
        Log.d(TAG, "Outgoing ICE candidate generated")
    }

    // --- Emulator Simulation Engine ---
    private fun safeStopAndReleaseAudioTrack(track: AudioTrack?) {
        if (track == null) return
        try {
            if (track.state == AudioTrack.STATE_INITIALIZED &&
                track.playState == AudioTrack.PLAYSTATE_PLAYING
            ) {
                track.stop()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Error stopping AudioTrack safely", t)
        }
        try {
            track.release()
        } catch (t: Throwable) {
            Log.w(TAG, "Error releasing AudioTrack safely", t)
        }
    }

    private fun playSimulatedAudioStream() {
        simulationJob?.cancel()
        safeStopAndReleaseAudioTrack(audioTrackMock)
        audioTrackMock = null
        simulationJob = coroutineScope.launch(Dispatchers.Default) {
            var audioTrack: AudioTrack? = null
            try {
                val sampleRate = 8000
                val bufferSize = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                if (bufferSize <= 0) {
                    Log.w(TAG, "Invalid AudioTrack bufferSize=$bufferSize; skipping simulated audio")
                    return@launch
                }

                audioTrack = AudioTrack(
                    AudioManager.STREAM_MUSIC,
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize,
                    AudioTrack.MODE_STREAM
                )
                if (audioTrack.state != AudioTrack.STATE_INITIALIZED) {
                    Log.w(TAG, "Simulated AudioTrack failed to initialize (state=${audioTrack.state})")
                    return@launch
                }
                audioTrackMock = audioTrack
                audioTrack.play()

                // Play a synthetic repeating tone representing walkie-talkie audio stream
                val frequency = 440.0
                val buffer = ShortArray(bufferSize)
                var angle = 0.0

                while (isActive) {
                    for (i in buffer.indices) {
                        buffer[i] = (Math.sin(angle) * 32767).toInt().toShort()
                        angle += 2.0 * Math.PI * frequency / sampleRate
                    }
                    val written = audioTrack.write(buffer, 0, buffer.size)
                    if (written < 0) {
                        Log.w(TAG, "Simulated AudioTrack write returned $written")
                        break
                    }
                    delay(50)
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Error in simulated audio stream", t)
            } finally {
                safeStopAndReleaseAudioTrack(audioTrack)
                if (audioTrackMock === audioTrack) {
                    audioTrackMock = null
                }
            }
        }
    }

    fun triggerLocalSpeakSimulation() {
        if (!isSimulating) return
        onStreamStateChanged?.invoke(true)
        playSimulatedAudioStream()
    }

    fun stopLocalSpeakSimulation() {
        if (!isSimulating) return
        simulationJob?.cancel()
        simulationJob = null
        safeStopAndReleaseAudioTrack(audioTrackMock)
        audioTrackMock = null
        onStreamStateChanged?.invoke(false)
    }

    fun closeActiveSession() {
        if (activeInstance == this) {
            activeInstance = null
        }

        try {
            peerConnection?.close()
        } catch (t: Throwable) {
            Log.w(TAG, "Error closing PeerConnection", t)
        }
        peerConnection = null
        localAudioTrack = null

        simulationJob?.cancel()
        simulationJob = null
        safeStopAndReleaseAudioTrack(audioTrackMock)
        audioTrackMock = null

        activeSessionId = null
        onSessionClosed?.invoke()
        onStreamStateChanged?.invoke(false)
        Log.d(TAG, "Active WebRTC session closed and cleaned up")
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription?) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(reason: String?) {
            Log.e(TAG, "SDP observer creation error: $reason")
        }
        override fun onSetFailure(reason: String?) {
            Log.e(TAG, "SDP observer set error: $reason")
        }
    }
}
