package com.familylink.buddy.child.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.net.wifi.WifiManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.util.Base64
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.TaskStackBuilder
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.glance.appwidget.updateAll
import com.familylink.buddy.child.BuildConfig
import com.familylink.buddy.child.MainActivity
import com.familylink.buddy.child.R
import com.familylink.buddy.child.data.AlarmClockConfig
import com.familylink.buddy.child.data.AppLimitsManager
import com.familylink.buddy.child.data.AppRules
import com.familylink.buddy.child.data.AudioPlaybackManager
import com.familylink.buddy.child.data.BatteryStatus
import com.familylink.buddy.child.data.BatteryStatusHelper
import com.familylink.buddy.child.data.BedtimeAlertConfig
import com.familylink.buddy.child.data.BedtimeAlertEvent
import com.familylink.buddy.child.data.BedtimeAlertManager
import com.familylink.buddy.child.data.BedtimeEnforcementStore
import com.familylink.buddy.child.data.BedtimeSchedule
import com.familylink.buddy.child.data.BedtimeWifiPolicy
import com.familylink.buddy.child.data.CallLogManager
import com.familylink.buddy.child.data.ConnectivityTamperEvent
import com.familylink.buddy.child.data.ConnectivityTamperManager
import com.familylink.buddy.child.data.ConnectivityTamperPolicy
import com.familylink.buddy.child.data.CoinSoundPlayer
import com.familylink.buddy.child.data.CommunicationDatabaseHelper
import com.familylink.buddy.child.data.AccessibilityAutoRecovery
import com.familylink.buddy.child.data.FamilyChatMessage
import com.familylink.buddy.child.data.FamilyMessageEditOutcome
import com.familylink.buddy.child.data.PackageInstallerHelper
import com.familylink.buddy.child.data.FamilyTimeRepository
import com.familylink.buddy.child.data.InstalledAppsManager
import com.familylink.buddy.child.data.ParentPinManager
import com.familylink.buddy.child.data.PauseModeState
import com.familylink.buddy.child.data.ProtectionHealthChecker
import com.familylink.buddy.child.data.ProtectionHealthReport
import com.familylink.buddy.child.data.SilentCameraManager
import com.familylink.buddy.child.data.TimeBankHelper
import com.familylink.buddy.child.data.TimeBankState
import com.familylink.buddy.child.data.UpdateManager
import com.familylink.buddy.child.data.UsageTelemetryManager
import com.familylink.buddy.child.data.VolumeState
import com.familylink.buddy.child.data.WalkieTalkieAudioManager
import com.familylink.buddy.child.data.WifiAction
import com.familylink.buddy.child.data.toJsonArray
import com.familylink.buddy.child.ui.CoinCelebrationActivity
import com.familylink.buddy.child.ui.SetupGuideHelper
import com.familylink.buddy.child.widget.FamilyBuddyWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class LocalHttpServer(
    private val context: Context,
    private val repository: FamilyTimeRepository
) {
    companion object {
        private const val TAG = "LocalHttpServer"
        const val PORT = 8085
        const val MAX_JSON_BODY_BYTES = 10 * 1024 * 1024
        const val MAX_VOICE_AUDIO_BYTES = 8 * 1024 * 1024
        const val MIN_APK_UPLOAD_BYTES = 1024L * 1024L
        const val MAX_APK_UPLOAD_BYTES = 50L * 1024L * 1024L
        const val FAMILY_CHAT_CHANNEL_ID = "family_chat_messages_v2"
        const val FAMILY_CHAT_NOTIFICATION_ID = 2401
        const val TIME_COIN_CHANNEL_ID = "time_coin_awards"
        const val TIME_COIN_NOTIFICATION_ID = 2402
        const val SSE_KEEPALIVE_INTERVAL_MS = 25_000L
        const val SSE_KEEPALIVE_COMMENT = ": keepalive\n\n"
        const val SSE_RESPONSE_HEADERS =
            "HTTP/1.1 200 OK\r\n" +
                "Content-Type: text/event-stream\r\n" +
                "Cache-Control: no-cache\r\n" +
                "Connection: keep-alive\r\n\r\n"
        @Volatile private var instance: LocalHttpServer? = null

        data class PairRequestDecision(
            val httpStatus: Int,
            val httpStatusText: String,
            val includeToken: Boolean = false,
            val newTokenToPersist: String? = null,
            val errorMessage: String? = null
        )

        data class UploadLengthValidationResult(
            val isValid: Boolean,
            val contentLength: Long = 0L,
            val httpStatus: Int = 200,
            val httpStatusText: String = "OK",
            val errorMessage: String? = null
        )

        /**
         * Thread-safe per-IP sliding-window rate limiter for `/pair` requests.
         */
        class PairRateLimiter(
            private val maxAttempts: Int = 3,
            private val windowMs: Long = 30_000L,
            private val clock: () -> Long = { System.currentTimeMillis() }
        ) {
            private val attemptsByIp = mutableMapOf<String, MutableList<Long>>()

            @Synchronized
            fun allowAttempt(clientIp: String): Boolean {
                val key = clientIp.trim().ifEmpty { "unknown" }
                val now = clock()
                val timestamps = attemptsByIp.getOrPut(key) { mutableListOf() }
                timestamps.removeAll { now - it >= windowMs }
                if (timestamps.size >= maxAttempts) {
                    return false
                }
                timestamps.add(now)
                return true
            }
        }

        /**
         * Constant-time string equality check using SHA-256 digests so length differences
         * do not short-circuit.
         */
        fun constantTimeEquals(a: String?, b: String?): Boolean {
            if (a == null || b == null) return false
            val md = java.security.MessageDigest.getInstance("SHA-256")
            val digestA = md.digest(a.toByteArray(Charsets.UTF_8))
            md.reset()
            val digestB = md.digest(b.toByteArray(Charsets.UTF_8))
            return java.security.MessageDigest.isEqual(digestA, digestB)
        }

        /**
         * Restricts CORS `Access-Control-Allow-Origin` strictly to loopback dev origins.
         * Returns `null` for all other origins (never emits wildcard `*`).
         */
        fun resolveAllowedCorsOrigin(originHeader: String?): String? {
            val trimmed = originHeader?.trim() ?: return null
            if (trimmed.isEmpty() || trimmed == "*") return null
            return try {
                val uri = java.net.URI(trimmed)
                val scheme = uri.scheme?.lowercase(Locale.US) ?: return null
                if (scheme != "http" && scheme != "https") return null
                val host = uri.host?.lowercase(Locale.US) ?: return null
                if (host != "localhost" && host != "127.0.0.1") return null
                if (uri.path.isNotEmpty() && uri.path != "/") return null
                if (uri.query != null || uri.fragment != null || uri.userInfo != null) return null
                trimmed
            } catch (_: Exception) {
                null
            }
        }

        /**
         * Builds SSE response headers, emitting CORS headers only for a validated loopback origin.
         */
        fun buildSseResponseHeaders(allowedOrigin: String? = null): String {
            return if (allowedOrigin != null) {
                "HTTP/1.1 200 OK\r\n" +
                    "Content-Type: text/event-stream\r\n" +
                    "Cache-Control: no-cache\r\n" +
                    "Connection: keep-alive\r\n" +
                    "Access-Control-Allow-Origin: $allowedOrigin\r\n" +
                    "Vary: Origin\r\n\r\n"
            } else {
                SSE_RESPONSE_HEADERS
            }
        }

        /**
         * Redacts query parameters from an HTTP request line before writing to Logcat so tokens
         * passed via `?token=...` never leak into logs.
         */
        fun sanitizeRequestLineForLog(firstLine: String): String {
            if (firstLine.isEmpty()) return ""
            val parts = firstLine.split(" ")
            if (parts.size < 2) return firstLine
            val target = parts[1]
            val qIdx = target.indexOf('?')
            if (qIdx < 0) return firstLine
            val sanitizedTarget = target.substring(0, qIdx)
            return buildString {
                append(parts[0])
                append(' ')
                append(sanitizedTarget)
                for (i in 2 until parts.size) {
                    append(' ')
                    append(parts[i])
                }
            }
        }

        /**
         * Validates `Content-Length` strictly for `/upload_update` APK uploads (must be present,
         * numeric, > 1MB, and <= 50MB).
         */
        fun validateUploadContentLength(contentLengthHeader: String?): UploadLengthValidationResult {
            val raw = contentLengthHeader?.trim()
            val parsed = raw?.toLongOrNull()
            if (parsed == null || parsed <= 0L) {
                return UploadLengthValidationResult(
                    isValid = false,
                    httpStatus = 411,
                    httpStatusText = "Length Required",
                    errorMessage = "Missing or invalid Content-Length header"
                )
            }
            if (parsed > MAX_APK_UPLOAD_BYTES) {
                return UploadLengthValidationResult(
                    isValid = false,
                    httpStatus = 413,
                    httpStatusText = "Payload Too Large",
                    errorMessage = "APK exceeds maximum allowed size of 50 MB"
                )
            }
            if (parsed <= MIN_APK_UPLOAD_BYTES) {
                return UploadLengthValidationResult(
                    isValid = false,
                    httpStatus = 400,
                    httpStatusText = "Bad Request",
                    errorMessage = "File size must be greater than 1MB"
                )
            }
            return UploadLengthValidationResult(
                isValid = true,
                contentLength = parsed
            )
        }

        /**
         * Evaluates `/pair` requests without disclosing or overwriting the stored device token
         * for unauthenticated callers.
         */
        fun evaluatePairRequest(
            method: String,
            storedToken: String,
            storedPairingCode: String,
            incomingAuthToken: String?,
            requestedToken: String?,
            providedPairingCode: String?
        ): PairRequestDecision {
            if (method.equals("GET", ignoreCase = true)) {
                return PairRequestDecision(
                    httpStatus = 200,
                    httpStatusText = "OK",
                    includeToken = false
                )
            }

            val reqTok = requestedToken?.trim().orEmpty()
            val authTok = incomingAuthToken?.trim().orEmpty()
            val pairCode = providedPairingCode?.trim().orEmpty()

            if (reqTok.isNotEmpty()) {
                if (storedToken.isBlank()) {
                    return PairRequestDecision(
                        httpStatus = 403,
                        httpStatusText = "Forbidden",
                        errorMessage = "Initial token must be set via QR pairing on the child device"
                    )
                }
                if (authTok.isEmpty() || !constantTimeEquals(authTok, storedToken)) {
                    return PairRequestDecision(
                        httpStatus = 401,
                        httpStatusText = "Unauthorized",
                        errorMessage = "Valid current X-Buddy-Token required to update token"
                    )
                }
                return PairRequestDecision(
                    httpStatus = 200,
                    httpStatusText = "OK",
                    includeToken = true,
                    newTokenToPersist = reqTok
                )
            }

            val hasValidToken = storedToken.isNotBlank() && authTok.isNotEmpty() &&
                constantTimeEquals(authTok, storedToken)
            val hasValidPairingCode = storedToken.isNotBlank() &&
                storedPairingCode.isNotBlank() &&
                pairCode.isNotEmpty() &&
                constantTimeEquals(pairCode, storedPairingCode)

            return if (hasValidToken || hasValidPairingCode) {
                PairRequestDecision(
                    httpStatus = 200,
                    httpStatusText = "OK",
                    includeToken = true
                )
            } else {
                PairRequestDecision(
                    httpStatus = 401,
                    httpStatusText = "Unauthorized",
                    errorMessage = "Valid pairingCode or X-Buddy-Token required"
                )
            }
        }

        data class FamilyMessageValidationResult(
            val message: FamilyChatMessage? = null,
            val decodedAudioBytes: ByteArray? = null,
            val httpStatus: Int = 200,
            val httpStatusText: String = "OK",
            val errorMessage: String? = null
        )

        data class FamilyDeleteValidationResult(
            val existing: FamilyChatMessage? = null,
            val httpStatus: Int = 200,
            val httpStatusText: String = "OK",
            val errorMessage: String? = null
        )

        data class FamilyEditValidationResult(
            val updatedMessage: FamilyChatMessage? = null,
            val httpStatus: Int = 200,
            val httpStatusText: String = "OK",
            val errorMessage: String? = null
        )

        data class FamilyReactValidationResult(
            val updatedMessage: FamilyChatMessage? = null,
            val httpStatus: Int = 200,
            val httpStatusText: String = "OK",
            val errorMessage: String? = null
        )

        data class FamilyReadValidationResult(
            val viewer: String? = null,
            val timestamp: Long = 0L,
            val lastDeliveredTs: Long = 0L,
            val unreadCount: Int = 0,
            val httpStatus: Int = 200,
            val httpStatusText: String = "OK",
            val errorMessage: String? = null
        )

        data class FamilyDeliveredValidationResult(
            val viewer: String? = null,
            val lastDeliveredTs: Long = 0L,
            val lastReadTs: Long = 0L,
            val httpStatus: Int = 200,
            val httpStatusText: String = "OK",
            val errorMessage: String? = null
        )

        /**
         * Returns true when a non-streaming request exceeds [MAX_JSON_BODY_BYTES].
         */
        fun isContentLengthTooLarge(path: String, contentLength: Int): Boolean {
            return path != "/upload_update" && contentLength > MAX_JSON_BODY_BYTES
        }

        /**
         * Validates and builds a [FamilyChatMessage] (plus decoded `.m4a` bytes for voice messages)
         * from a `POST /comms/messages` JSON body.
         */
        fun validateAndBuildFamilyMessage(bodyJson: JSONObject?): FamilyMessageValidationResult {
            if (bodyJson == null) {
                return FamilyMessageValidationResult(
                    httpStatus = 400,
                    httpStatusText = "Bad Request",
                    errorMessage = "Invalid or missing JSON body"
                )
            }

            val sender = bodyJson.optString("sender", "").trim().lowercase()
            if (sender != "parent" && sender != "child") {
                return FamilyMessageValidationResult(
                    httpStatus = 400,
                    httpStatusText = "Bad Request",
                    errorMessage = "Invalid sender: must be 'parent' or 'child'"
                )
            }

            val type = bodyJson.optString("type", "").trim().lowercase()
            if (type != "text" && type != "voice") {
                return FamilyMessageValidationResult(
                    httpStatus = 400,
                    httpStatusText = "Bad Request",
                    errorMessage = "Invalid type: must be 'text' or 'voice'"
                )
            }

            val rawId = bodyJson.optString("id", "").trim()
            val safeId = if (rawId.isNotEmpty()) {
                FamilyChatMessage.sanitizeMessageId(rawId)
            } else {
                FamilyChatMessage.sanitizeMessageId(
                    "msg_${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(8)}"
                )
            }
            val rawTimestamp = bodyJson.optLong("timestamp", 0L)
            val timestamp = if (rawTimestamp > 0L) rawTimestamp else System.currentTimeMillis()

            if (type == "text") {
                val text = bodyJson.optString("text", "")
                if (text.isBlank()) {
                    return FamilyMessageValidationResult(
                        httpStatus = 400,
                        httpStatusText = "Bad Request",
                        errorMessage = "Text message cannot be blank"
                    )
                }
                return FamilyMessageValidationResult(
                    message = FamilyChatMessage(
                        id = safeId,
                        sender = sender,
                        type = "text",
                        text = text.trim(),
                        audioFileName = "",
                        durationMs = 0L,
                        waveform = emptyList(),
                        timestamp = timestamp
                    )
                )
            }

            val rawAudioBase64 = bodyJson.optString("audioBase64", "").trim()
            if (rawAudioBase64.isBlank()) {
                return FamilyMessageValidationResult(
                    httpStatus = 400,
                    httpStatusText = "Bad Request",
                    errorMessage = "Missing audioBase64 for voice message"
                )
            }

            val decodedBytes = try {
                val compact = rawAudioBase64.replace(Regex("\\s+"), "")
                java.util.Base64.getDecoder().decode(compact)
            } catch (_: IllegalArgumentException) {
                return FamilyMessageValidationResult(
                    httpStatus = 400,
                    httpStatusText = "Bad Request",
                    errorMessage = "Invalid Base64 audioBase64 payload"
                )
            }

            if (decodedBytes.isEmpty()) {
                return FamilyMessageValidationResult(
                    httpStatus = 400,
                    httpStatusText = "Bad Request",
                    errorMessage = "Decoded audioBase64 payload is empty"
                )
            }

            if (decodedBytes.size > MAX_VOICE_AUDIO_BYTES) {
                return FamilyMessageValidationResult(
                    httpStatus = 413,
                    httpStatusText = "Payload Too Large",
                    errorMessage = "Voice audio exceeds 8 MB limit"
                )
            }

            val durationMs = bodyJson.optLong("durationMs", 0L).coerceAtLeast(0L)
            val waveArr = bodyJson.optJSONArray("waveform")
            val waveform = if (waveArr != null) {
                (0 until waveArr.length()).map { idx -> waveArr.optInt(idx, 0).coerceIn(0, 100) }
            } else {
                emptyList()
            }
            val caption = bodyJson.optString("text", "").trim()

            return FamilyMessageValidationResult(
                message = FamilyChatMessage(
                    id = safeId,
                    sender = sender,
                    type = "voice",
                    text = caption,
                    audioFileName = "$safeId.m4a",
                    durationMs = durationMs,
                    waveform = waveform,
                    timestamp = timestamp
                ),
                decodedAudioBytes = decodedBytes
            )
        }

        /**
         * Validates sender-only deletion for `DELETE /comms/messages` and `POST /comms/messages/delete`.
         */
        fun validateDeleteFamilyMessage(
            dbHelper: CommunicationDatabaseHelper,
            messageId: String,
            requester: String
        ): FamilyDeleteValidationResult {
            val trimmedId = messageId.trim()
            if (trimmedId.isBlank()) {
                return FamilyDeleteValidationResult(
                    httpStatus = 400,
                    httpStatusText = "Bad Request",
                    errorMessage = "Missing message id"
                )
            }
            val normalizedRequester = requester.trim().lowercase()
            if (normalizedRequester != "parent" && normalizedRequester != "child") {
                return FamilyDeleteValidationResult(
                    httpStatus = 400,
                    httpStatusText = "Bad Request",
                    errorMessage = "Invalid requester: must be 'parent' or 'child'"
                )
            }
            val existing = dbHelper.getFamilyMessageById(trimmedId)
                ?: return FamilyDeleteValidationResult(
                    httpStatus = 404,
                    httpStatusText = "Not Found",
                    errorMessage = "Message not found"
                )
            if (existing.sender != normalizedRequester) {
                return FamilyDeleteValidationResult(
                    httpStatus = 403,
                    httpStatusText = "Forbidden",
                    errorMessage = "Only the sender can delete this message"
                )
            }
            return FamilyDeleteValidationResult(existing = existing)
        }

        /**
         * Validates and applies a sender-only text edit for `POST /comms/messages/edit` and
         * `PUT /comms/messages`.
         */
        fun validateAndEditFamilyMessage(
            dbHelper: CommunicationDatabaseHelper,
            bodyJson: JSONObject?,
            queryParams: Map<String, String> = emptyMap(),
            editedAt: Long = System.currentTimeMillis()
        ): FamilyEditValidationResult {
            val id = parseStringParam(bodyJson, queryParams, "id", "").trim()
            if (id.isBlank()) {
                return FamilyEditValidationResult(
                    httpStatus = 400,
                    httpStatusText = "Bad Request",
                    errorMessage = "Missing message id"
                )
            }

            val rawRequester = parseStringParam(bodyJson, queryParams, "requester", "")
                .ifBlank { parseStringParam(bodyJson, queryParams, "sender", "") }
                .trim()
                .lowercase()
            if (rawRequester != "parent" && rawRequester != "child") {
                return FamilyEditValidationResult(
                    httpStatus = 400,
                    httpStatusText = "Bad Request",
                    errorMessage = "Invalid requester: must be 'parent' or 'child'"
                )
            }

            val newText = parseStringParam(bodyJson, queryParams, "text", "").trim()
            if (newText.isBlank()) {
                return FamilyEditValidationResult(
                    httpStatus = 400,
                    httpStatusText = "Bad Request",
                    errorMessage = "Text message cannot be blank"
                )
            }

            return when (val outcome = dbHelper.editFamilyMessageWithOutcome(id, rawRequester, newText, editedAt)) {
                is FamilyMessageEditOutcome.Success -> FamilyEditValidationResult(updatedMessage = outcome.message)
                FamilyMessageEditOutcome.NotFound -> FamilyEditValidationResult(
                    httpStatus = 404,
                    httpStatusText = "Not Found",
                    errorMessage = "Message not found"
                )
                FamilyMessageEditOutcome.Forbidden -> FamilyEditValidationResult(
                    httpStatus = 403,
                    httpStatusText = "Forbidden",
                    errorMessage = "Only the sender can edit this message"
                )
                FamilyMessageEditOutcome.NotTextMessage -> FamilyEditValidationResult(
                    httpStatus = 400,
                    httpStatusText = "Bad Request",
                    errorMessage = "Only text messages can be edited"
                )
                FamilyMessageEditOutcome.InvalidInput -> FamilyEditValidationResult(
                    httpStatus = 400,
                    httpStatusText = "Bad Request",
                    errorMessage = "Invalid message edit payload"
                )
            }
        }

        /**
         * Validates and toggles an emoji reaction on a chat message for `POST /comms/messages/react`.
         */
        fun validateAndToggleFamilyReaction(
            dbHelper: CommunicationDatabaseHelper,
            bodyJson: JSONObject?,
            queryParams: Map<String, String> = emptyMap()
        ): FamilyReactValidationResult {
            val id = parseStringParam(bodyJson, queryParams, "id", "").trim()
            if (id.isBlank()) {
                return FamilyReactValidationResult(
                    httpStatus = 400,
                    httpStatusText = "Bad Request",
                    errorMessage = "Missing message id"
                )
            }

            val reactor = parseStringParam(bodyJson, queryParams, "reactor", "")
                .ifBlank { parseStringParam(bodyJson, queryParams, "sender", "") }
                .trim()
                .lowercase()
            if (reactor != "parent" && reactor != "child") {
                return FamilyReactValidationResult(
                    httpStatus = 400,
                    httpStatusText = "Bad Request",
                    errorMessage = "Invalid reactor: must be 'parent' or 'child'"
                )
            }

            val emoji = parseStringParam(bodyJson, queryParams, "emoji", "").trim()
            if (emoji.length > 16) {
                return FamilyReactValidationResult(
                    httpStatus = 400,
                    httpStatusText = "Bad Request",
                    errorMessage = "Reaction emoji too long"
                )
            }

            val updated = dbHelper.toggleFamilyMessageReaction(id, reactor, emoji)
                ?: return FamilyReactValidationResult(
                    httpStatus = 404,
                    httpStatusText = "Not Found",
                    errorMessage = "Message not found"
                )
            return FamilyReactValidationResult(updatedMessage = updated)
        }

        /**
         * Validates and updates the read cursor for a viewer (`parent` or `child`) via
         * `POST /comms/messages/read`.
         */
        fun validateAndMarkFamilyMessagesRead(
            dbHelper: CommunicationDatabaseHelper,
            bodyJson: JSONObject?,
            queryParams: Map<String, String> = emptyMap(),
            nowMs: Long = System.currentTimeMillis()
        ): FamilyReadValidationResult {
            val viewer = parseStringParam(bodyJson, queryParams, "viewer", "parent")
                .trim()
                .lowercase()
            if (viewer != "parent" && viewer != "child") {
                return FamilyReadValidationResult(
                    httpStatus = 400,
                    httpStatusText = "Bad Request",
                    errorMessage = "Invalid viewer: must be 'parent' or 'child'"
                )
            }

            val oppositeSender = if (viewer == "parent") "child" else "parent"
            val maxOppositeTs = dbHelper.getLatestMessageFromSender(oppositeSender)?.timestamp ?: 0L
            val rawTimestamp = bodyJson?.optLong("timestamp", 0L)
                ?: queryParams["timestamp"]?.toLongOrNull()
                ?: 0L
            val requestedTs = if (rawTimestamp > 0L) rawTimestamp else nowMs
            // Anchor read cursor strictly to stored opposite-sender timestamps to prevent
            // cross-device clock skew from suppressing future unread notifications.
            val effectiveTimestamp = if (maxOppositeTs <= 0L) 0L else minOf(requestedTs, maxOppositeTs)

            dbHelper.markFamilyMessagesRead(viewer, effectiveTimestamp)
            val remainingUnread = dbHelper.getUnreadCountForViewer(viewer)
            val lastDelivered = dbHelper.getLastDeliveredTimestamp(viewer)
            return FamilyReadValidationResult(
                viewer = viewer,
                timestamp = effectiveTimestamp,
                lastDeliveredTs = lastDelivered,
                unreadCount = remainingUnread
            )
        }

        /**
         * Validates and advances the delivery cursor for a viewer (`parent` or `child`) via
         * `POST /comms/messages/delivered`, clamped to stored opposite-sender timestamps.
         */
        fun validateAndMarkFamilyMessagesDelivered(
            dbHelper: CommunicationDatabaseHelper,
            bodyJson: JSONObject?,
            queryParams: Map<String, String> = emptyMap(),
            nowMs: Long = System.currentTimeMillis()
        ): FamilyDeliveredValidationResult {
            val viewer = parseStringParam(bodyJson, queryParams, "viewer", "parent")
                .trim()
                .lowercase()
            if (viewer != "parent" && viewer != "child") {
                return FamilyDeliveredValidationResult(
                    httpStatus = 400,
                    httpStatusText = "Bad Request",
                    errorMessage = "Invalid viewer: must be 'parent' or 'child'"
                )
            }

            val oppositeSender = if (viewer == "parent") "child" else "parent"
            val maxOppositeTs = dbHelper.getLatestMessageFromSender(oppositeSender)?.timestamp ?: 0L
            val rawTimestamp = bodyJson?.optLong("timestamp", 0L)
                ?: queryParams["timestamp"]?.toLongOrNull()
                ?: 0L
            val requestedTs = if (rawTimestamp > 0L) rawTimestamp else nowMs
            val clampedTs = if (maxOppositeTs <= 0L) 0L else minOf(requestedTs, maxOppositeTs)

            val storedDeliveredTs = if (clampedTs > 0L) {
                dbHelper.markFamilyMessagesDelivered(viewer, clampedTs)
            } else {
                dbHelper.getLastDeliveredTimestamp(viewer)
            }
            return FamilyDeliveredValidationResult(
                viewer = viewer,
                lastDeliveredTs = storedDeliveredTs,
                lastReadTs = dbHelper.getLastReadTimestamp(viewer)
            )
        }

        private fun appendReceiptCursorFields(
            json: JSONObject,
            parentLastReadTs: Long,
            childLastReadTs: Long,
            parentLastDeliveredTs: Long,
            childLastDeliveredTs: Long
        ) {
            json.put("parentLastReadTs", parentLastReadTs)
            json.put("childLastReadTs", childLastReadTs)
            json.put("parentLastDeliveredTs", parentLastDeliveredTs)
            json.put("childLastDeliveredTs", childLastDeliveredTs)
        }

        private fun appendReceiptCursorFieldsFromDb(
            json: JSONObject,
            dbHelper: CommunicationDatabaseHelper
        ) {
            appendReceiptCursorFields(
                json = json,
                parentLastReadTs = dbHelper.getLastReadTimestamp("parent"),
                childLastReadTs = dbHelper.getLastReadTimestamp("child"),
                parentLastDeliveredTs = dbHelper.getLastDeliveredTimestamp("parent"),
                childLastDeliveredTs = dbHelper.getLastDeliveredTimestamp("child")
            )
        }

        /**
         * Builds the JSON response for `GET /comms/messages`, including `unreadCount` and all
         * delivery/read cursor timestamps. When fetched by `parent`, auto-advances the parent
         * delivery cursor to the latest stored child message timestamp.
         */
        fun buildFamilyMessagesListResponse(
            dbHelper: CommunicationDatabaseHelper,
            limit: Int,
            viewerParam: String? = null,
            pruneBeforeQuery: Boolean = false,
            nowMs: Long = System.currentTimeMillis()
        ): JSONObject {
            if (pruneBeforeQuery) {
                dbHelper.pruneOldFamilyMessages(nowMs = nowMs)
            }
            val viewer = viewerParam?.trim()?.lowercase()?.takeIf { it == "parent" || it == "child" } ?: "parent"
            if (viewer == "parent") {
                val latestChildTs = dbHelper.getLatestMessageFromSender("child")?.timestamp ?: 0L
                if (latestChildTs > 0L) {
                    dbHelper.markFamilyMessagesDelivered("parent", latestChildTs)
                }
            }
            val messages = dbHelper.getFamilyMessages(limit)
            val messagesArray = JSONArray()
            messages.forEach { messagesArray.put(it.toJson()) }
            return JSONObject().apply {
                put("status", "success")
                put("messages", messagesArray)
                put("unreadCount", dbHelper.getUnreadCountForViewer(viewer))
                appendReceiptCursorFieldsFromDb(this, dbHelper)
            }
        }

        data class AddBonusMinutesValidation(
            val isValid: Boolean,
            val isGlobal: Boolean,
            val categoryId: String,
            val minutes: Int,
            val errorMessage: String? = null
        )

        /**
         * Validates `POST /add_bonus_minutes` parameters. Allows omitting `categoryId`
         * for global Time Bank adjustments as long as `minutes != 0`.
         */
        fun validateAddBonusMinutesRequest(
            bodyJson: JSONObject?,
            queryParams: Map<String, String>
        ): AddBonusMinutesValidation {
            val rawCategoryId = parseStringParam(bodyJson, queryParams, "categoryId", "").trim()
            val minutes = parseIntParam(bodyJson, queryParams, "minutes", 0)
            if (minutes == 0) {
                return AddBonusMinutesValidation(
                    isValid = false,
                    isGlobal = rawCategoryId.isBlank(),
                    categoryId = rawCategoryId,
                    minutes = 0,
                    errorMessage = "Missing non-zero minutes"
                )
            }
            val isGlobal = rawCategoryId.isBlank()
            return AddBonusMinutesValidation(
                isValid = true,
                isGlobal = isGlobal,
                categoryId = if (isGlobal) "global" else rawCategoryId,
                minutes = minutes
            )
        }

        /**
         * Parses `POST /bedtime_alerts/snooze` minutes parameter (default 5, clamped 1..120).
         */
        fun parseBedtimeAlertSnoozeMinutes(
            bodyJson: JSONObject?,
            queryParams: Map<String, String>
        ): Int {
            val raw = parseIntParam(
                bodyJson,
                queryParams,
                "minutes",
                BedtimeAlertManager.DEFAULT_SNOOZE_MINUTES
            )
            return raw.coerceIn(
                BedtimeAlertManager.MIN_SNOOZE_MINUTES,
                BedtimeAlertManager.MAX_SNOOZE_MINUTES
            )
        }

        /**
         * Builds the `GET /bedtime_alerts/config` JSON response payload.
         */
        fun buildBedtimeAlertsConfigResponse(
            config: BedtimeAlertConfig,
            isInWindow: Boolean,
            snoozedUntilMillis: Long,
            suggestedAudioApps: List<Pair<String, String>>
        ): JSONObject = JSONObject().apply {
            put("status", "success")
            put("config", config.toJson())
            put("isInWindow", isInWindow)
            put("isCurrentlyInAlertWindow", isInWindow)
            put("snoozedUntilMillis", snoozedUntilMillis)
            val suggestedArray = JSONArray()
            for ((pkg, label) in suggestedAudioApps) {
                suggestedArray.put(JSONObject().apply {
                    put("packageName", pkg)
                    put("label", label)
                })
            }
            put("suggestedAudioApps", suggestedArray)
        }

        /**
         * Builds the `GET /bedtime_alerts/events` JSON response payload.
         */
        fun buildBedtimeAlertEventsResponse(
            events: List<BedtimeAlertEvent>,
            latestEventTs: Long,
            snoozedUntilMillis: Long
        ): JSONObject = JSONObject().apply {
            put("status", "success")
            val eventsArray = JSONArray()
            for (event in events) {
                eventsArray.put(event.toJson())
            }
            put("events", eventsArray)
            put("latestEventTs", latestEventTs)
            put("snoozedUntilMillis", snoozedUntilMillis)
        }

        /**
         * Parses a `POST /set_tamper_policy` request body onto an existing policy baseline.
         */
        fun parseTamperPolicyUpdate(
            bodyJson: JSONObject?,
            currentPolicy: ConnectivityTamperPolicy
        ): ConnectivityTamperPolicy {
            if (bodyJson == null) return currentPolicy
            val source = bodyJson.optJSONObject("policy") ?: bodyJson
            return ConnectivityTamperPolicy(
                wifiLockEnabled = if (source.has("wifiLockEnabled")) {
                    source.optBoolean("wifiLockEnabled", currentPolicy.wifiLockEnabled)
                } else {
                    currentPolicy.wifiLockEnabled
                },
                autoRecoverWifi = if (source.has("autoRecoverWifi")) {
                    source.optBoolean("autoRecoverWifi", currentPolicy.autoRecoverWifi)
                } else {
                    currentPolicy.autoRecoverWifi
                }
            )
        }

        /**
         * Builds the JSON response for `GET /get_tamper_policy` and `POST /set_tamper_policy`.
         */
        fun buildTamperPolicyResponse(
            policy: ConnectivityTamperPolicy,
            unacknowledgedCount: Int
        ): JSONObject = JSONObject().apply {
            put("status", "success")
            put("policy", policy.toJson())
            put("wifiLockEnabled", policy.wifiLockEnabled)
            put("autoRecoverWifi", policy.autoRecoverWifi)
            put("unacknowledgedTamperCount", unacknowledgedCount)
        }

        /**
         * Builds the JSON response for `GET /tamper_events`.
         */
        fun buildTamperEventsResponse(
            events: List<ConnectivityTamperEvent>,
            unacknowledgedCount: Int,
            latestEventTs: Long
        ): JSONObject = JSONObject().apply {
            put("status", "success")
            val eventsArray = JSONArray()
            for (event in events.sortedByDescending { it.timestampMillis }) {
                eventsArray.put(event.toJson())
            }
            put("events", eventsArray)
            put("unacknowledgedTamperCount", unacknowledgedCount)
            put("latestTamperEventTs", latestEventTs)
        }

        /**
         * Parses a `POST /tamper_events/ack` request body returning `(upToTimestamp, eventIds)`.
         */
        fun parseTamperAckRequest(bodyJson: JSONObject?): Pair<Long, Set<String>?> {
            if (bodyJson == null) return 0L to null
            val upTo = bodyJson.optLong("upToTimestamp", 0L).coerceAtLeast(0L)
            val idsArray = bodyJson.optJSONArray("eventIds")
            val ids = if (idsArray != null && idsArray.length() > 0) {
                buildSet {
                    for (i in 0 until idsArray.length()) {
                        val id = idsArray.optString(i, "").trim()
                        if (id.isNotEmpty()) add(id)
                    }
                }.takeIf { it.isNotEmpty() }
            } else {
                null
            }
            return upTo to ids
        }

        /**
         * Builds the compact parent-facing chat summary JSON payload shared by `/status`,
         * `/volume_report`, and the `GET /comms/events` SSE stream.
         */
        fun buildChatSummaryJson(
            unreadCount: Int,
            latestChildMsg: FamilyChatMessage?,
            parentLastReadTs: Long = 0L,
            childLastReadTs: Long = 0L,
            parentLastDeliveredTs: Long = 0L,
            childLastDeliveredTs: Long = 0L
        ): JSONObject {
            return JSONObject().apply {
                put("unreadChatCount", unreadCount)
                if (latestChildMsg != null) {
                    put("latestChildChatId", latestChildMsg.id)
                    put("latestChildChatType", latestChildMsg.type)
                    put("latestChildChatText", latestChildMsg.text)
                    put("latestChildChatDurationMs", latestChildMsg.durationMs)
                    put("latestChildChatTimestamp", latestChildMsg.timestamp)
                } else {
                    put("latestChildChatId", "")
                    put("latestChildChatType", "")
                    put("latestChildChatText", "")
                    put("latestChildChatDurationMs", 0L)
                    put("latestChildChatTimestamp", 0L)
                }
                appendReceiptCursorFields(
                    json = this,
                    parentLastReadTs = parentLastReadTs,
                    childLastReadTs = childLastReadTs,
                    parentLastDeliveredTs = parentLastDeliveredTs,
                    childLastDeliveredTs = childLastDeliveredTs
                )
            }
        }

        /**
         * Builds a single-line JSON string for `GET /comms/events` SSE `chat_update` events.
         */
        fun buildChatSseEventPayload(
            unreadCount: Int,
            latestChildMsg: FamilyChatMessage?,
            parentLastReadTs: Long = 0L,
            childLastReadTs: Long = 0L,
            parentLastDeliveredTs: Long = 0L,
            childLastDeliveredTs: Long = 0L
        ): String = buildChatSummaryJson(
            unreadCount = unreadCount,
            latestChildMsg = latestChildMsg,
            parentLastReadTs = parentLastReadTs,
            childLastReadTs = childLastReadTs,
            parentLastDeliveredTs = parentLastDeliveredTs,
            childLastDeliveredTs = childLastDeliveredTs
        ).toString()

        /**
         * Formats an SSE event frame (`event: <name>\ndata: <json>\n\n`).
         */
        fun formatSseEvent(eventName: String, dataJson: String): String {
            return "event: $eventName\ndata: $dataJson\n\n"
        }

        /**
         * Appends parent-facing unread chat count, receipt cursor timestamps, and latest child
         * chat message metadata to `/status` and `/volume_report` JSON responses.
         */
        fun appendChatSummaryToStatusJson(
            json: JSONObject,
            dbHelper: CommunicationDatabaseHelper
        ) {
            val unreadCount = dbHelper.getUnreadCountForViewer("parent")
            val latestChild = dbHelper.getLatestMessageFromSender("child")
            val summary = buildChatSummaryJson(
                unreadCount = unreadCount,
                latestChildMsg = latestChild,
                parentLastReadTs = dbHelper.getLastReadTimestamp("parent"),
                childLastReadTs = dbHelper.getLastReadTimestamp("child"),
                parentLastDeliveredTs = dbHelper.getLastDeliveredTimestamp("parent"),
                childLastDeliveredTs = dbHelper.getLastDeliveredTimestamp("child")
            )
            val keys = summary.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                json.put(key, summary.get(key))
            }
        }

        /**
         * Appends live Kid Alarm Clock and Shared App Pool summary fields to `/volume_report`
         * for the parent Focus Dashboard.
         */
        fun appendFocusSummaryToVolumeReport(
            json: JSONObject,
            alarmConfig: AlarmClockConfig,
            appLimitsManager: AppLimitsManager,
            healthReport: ProtectionHealthReport? = null
        ) {
            val safeAlarm = alarmConfig.sanitized()
            json.put("alarmEnabled", safeAlarm.isEnabled)
            json.put("alarmHour", safeAlarm.hour)
            json.put("alarmMinute", safeAlarm.minute)
            json.put("alarmDays", JSONArray(safeAlarm.activeDays))

            appLimitsManager.checkMidnightReset()
            val categories = appLimitsManager.getRules().categories
            if (categories.isEmpty()) {
                json.put("sharedPoolCategoryName", "")
                json.put("sharedPoolTotalMinutes", 0)
                json.put("sharedPoolRemainingMinutes", 0)
            } else {
                val primary = categories.firstOrNull { it.packages.isNotEmpty() } ?: categories.first()
                val totalMinutes = categories.sumOf {
                    appLimitsManager.getEffectiveCategoryLimitMinutes(it)
                }
                val remainingMinutes = categories.sumOf { cat ->
                    val eff = appLimitsManager.getEffectiveCategoryLimitMinutes(cat)
                    val usedMin = (appLimitsManager.getCategoryUsageSeconds(cat.id) / 60L).toInt()
                    (eff - usedMin).coerceAtLeast(0)
                }
                json.put("sharedPoolCategoryName", primary.name)
                json.put("sharedPoolTotalMinutes", totalMinutes)
                json.put("sharedPoolRemainingMinutes", remainingMinutes)
                if (primary.timeWindowEnabled) {
                    json.put("sharedPoolTimeWindow", primary.formatAllowedTimeWindow())
                    json.put(
                        "sharedPoolOutsideWindow",
                        !appLimitsManager.isCategoryWithinAllowedTimeWindow(primary)
                    )
                }
            }
            if (healthReport != null) {
                try {
                    healthReport.appendSummaryTo(json)
                } catch (_: Throwable) {
                }
            }
            try {
                appLimitsManager.getPauseModeState().appendSummaryTo(json, appLimitsManager.currentTimeMillis())
            } catch (_: Throwable) {
            }
        }

        /**
         * Eagerly creates the high-priority Family Chat notification channel so channel settings
         * are available before the first parent message arrives.
         */
        fun ensureFamilyChatNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    ?: return
                val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                val audioAttrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                val channel = NotificationChannel(
                    FAMILY_CHAT_CHANNEL_ID,
                    context.getString(R.string.comms_notif_channel_name),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = context.getString(R.string.comms_notif_channel_desc)
                    setSound(soundUri, audioAttrs)
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0L, 220L, 120L, 220L)
                    enableLights(true)
                    setShowBadge(true)
                }
                manager.createNotificationChannel(channel)
            }
        }

        /**
         * Eagerly creates the high-priority Time Coin award notification channel so channel
         * settings are available before the first parent coin award arrives.
         */
        fun ensureTimeCoinNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    ?: return
                val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                val audioAttrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                val channel = NotificationChannel(
                    TIME_COIN_CHANNEL_ID,
                    context.getString(R.string.time_coin_notif_channel_name),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = context.getString(R.string.time_coin_notif_channel_desc)
                    setSound(soundUri, audioAttrs)
                    enableVibration(true)
                }
                manager.createNotificationChannel(channel)
            }
        }

        /**
         * Formats the notification body for a positive Time Coin wallet deposit.
         */
        fun formatCoinNotificationText(
            amount: Int,
            description: String,
            emoji: String,
            newBalance: Int,
            bodyWithReasonFormat: String,
            bodySimpleFormat: String
        ): String {
            val cleanEmoji = emoji.trim().ifBlank { "🪙" }
            val cleanDesc = description.trim()
            return if (cleanDesc.isNotEmpty()) {
                String.format(Locale.getDefault(), bodyWithReasonFormat, amount, cleanEmoji, cleanDesc, newBalance)
            } else {
                String.format(Locale.getDefault(), bodySimpleFormat, amount, newBalance)
            }
        }

        fun startServer(context: Context, repository: FamilyTimeRepository): LocalHttpServer {
            try {
                AccessibilityAutoRecovery.tryAutoEnableAccessibility(context.applicationContext)
            } catch (e: Exception) {
                Log.w(TAG, "Could not auto-enable accessibility on startServer", e)
            }
            return instance?.also { if (!it.isRunning) it.start() } ?: synchronized(this) {
                instance?.also { if (!it.isRunning) it.start() } ?: LocalHttpServer(context.applicationContext, repository).also {
                    instance = it
                    it.start()
                }
            }
        }

        fun stopServer() {
            synchronized(this) {
                instance?.stop()
                instance = null
            }
        }

        fun getInstance(): LocalHttpServer? = instance

        fun parseDownloadUrl(bodyJson: JSONObject?, queryParams: Map<String, String>): String {
            val fromBody = bodyJson?.optString("downloadUrl")?.takeIf { it.isNotBlank() }
            val fromQuery = queryParams["downloadUrl"]?.takeIf { it.isNotBlank() }
            val candidate = fromBody ?: fromQuery
            return if (candidate != null && UpdateManager.isAllowedDownloadUrl(candidate)) {
                candidate.trim()
            } else {
                UpdateManager.FALLBACK_DOWNLOAD_URL
            }
        }

        fun parseIntParam(
            bodyJson: JSONObject?,
            queryParams: Map<String, String>,
            key: String,
            defaultValue: Int = 0
        ): Int {
            if (bodyJson != null && bodyJson.has(key) && !bodyJson.isNull(key)) {
                return bodyJson.optInt(key, defaultValue)
            }
            return queryParams[key]?.toIntOrNull() ?: defaultValue
        }

        fun parseLaunchAppRequest(
            bodyJson: JSONObject?,
            queryParams: Map<String, String>
        ): LaunchAppRequest {
            val packageName = parseStringParam(bodyJson, queryParams, "packageName").trim()
            val intentFlags = when {
                bodyJson != null && bodyJson.has("intentFlags") && !bodyJson.isNull("intentFlags") ->
                    bodyJson.optInt("intentFlags", -1).takeIf { it >= 0 }
                queryParams["intentFlags"] != null ->
                    queryParams["intentFlags"]?.toIntOrNull()?.takeIf { it >= 0 }
                else -> null
            }
            return LaunchAppRequest(packageName = packageName, intentFlags = intentFlags)
        }

        /**
         * Explicit allowlist of safe Activity launch flags accepted over `POST /launch_app`.
         * Arbitrary flags (e.g. URI permission grants or recents/history overrides) are stripped.
         */
        val ALLOWED_LAUNCH_APP_INTENT_FLAGS: Int =
            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TASK or
                Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT

        fun resolveLaunchAppIntentFlags(requestedFlags: Int?): Int {
            val sanitized = (requestedFlags?.takeIf { it >= 0 } ?: 0) and ALLOWED_LAUNCH_APP_INTENT_FLAGS
            return Intent.FLAG_ACTIVITY_NEW_TASK or sanitized
        }

        fun evaluateLaunchAppDecision(
            packageName: String,
            blacklistedPackages: Set<String>
        ): LaunchAppDecision = when {
            packageName.isBlank() -> LaunchAppDecision.MISSING_PACKAGE
            blacklistedPackages.contains(packageName) -> LaunchAppDecision.BLACKLISTED
            else -> LaunchAppDecision.ALLOWED
        }

        fun parseStringParam(
            bodyJson: JSONObject?,
            queryParams: Map<String, String>,
            key: String,
            defaultValue: String = ""
        ): String {
            val fromBody = if (bodyJson != null && bodyJson.has(key) && !bodyJson.isNull(key)) {
                bodyJson.optString(key, "").takeIf { it.isNotBlank() }
            } else null
            return fromBody ?: queryParams[key]?.takeIf { it.isNotBlank() } ?: defaultValue
        }

        fun parseBooleanParam(
            bodyJson: JSONObject?,
            queryParams: Map<String, String>,
            keys: List<String>,
            defaultValue: Boolean
        ): Boolean {
            for (key in keys) {
                if (bodyJson != null && bodyJson.has(key) && !bodyJson.isNull(key)) {
                    return bodyJson.optBoolean(key, defaultValue)
                }
                if (queryParams.containsKey(key)) {
                    val v = queryParams[key]
                    return v.equals("true", ignoreCase = true) || v == "1"
                }
            }
            return defaultValue
        }

        fun parseSetScheduleRequest(
            bodyJson: JSONObject?,
            queryParams: Map<String, String>
        ): BedtimeSchedule {
            val isEnabled = if (bodyJson?.has("enabled") == true) {
                bodyJson.getBoolean("enabled")
            } else if (bodyJson?.has("isEnabled") == true) {
                bodyJson.getBoolean("isEnabled")
            } else if (queryParams.containsKey("enabled")) {
                queryParams["enabled"]?.equals("true", ignoreCase = true) == true || queryParams["enabled"] == "1"
            } else if (queryParams.containsKey("isEnabled")) {
                queryParams["isEnabled"]?.equals("true", ignoreCase = true) == true || queryParams["isEnabled"] == "1"
            } else {
                true
            }

            val bedtimeHour = if (bodyJson?.has("bedtimeHour") == true) {
                bodyJson.getInt("bedtimeHour")
            } else {
                queryParams["bedtimeHour"]?.toIntOrNull() ?: 20
            }

            val bedtimeMinute = if (bodyJson?.has("bedtimeMinute") == true) {
                bodyJson.getInt("bedtimeMinute")
            } else {
                queryParams["bedtimeMinute"]?.toIntOrNull() ?: 30
            }

            val wakeupHour = if (bodyJson?.has("wakeupHour") == true) {
                bodyJson.getInt("wakeupHour")
            } else {
                queryParams["wakeupHour"]?.toIntOrNull() ?: 6
            }

            val wakeupMinute = if (bodyJson?.has("wakeupMinute") == true) {
                bodyJson.getInt("wakeupMinute")
            } else {
                queryParams["wakeupMinute"]?.toIntOrNull() ?: 45
            }

            val activeDays = if (bodyJson?.has("activeDays") == true) {
                val arr = bodyJson.optJSONArray("activeDays")
                if (arr != null) {
                    (0 until arr.length()).map { arr.getInt(it) }
                } else {
                    val str = bodyJson.optString("activeDays", "")
                    if (str.isBlank()) emptyList()
                    else str.split(",").mapNotNull { it.trim().toIntOrNull() }
                }
            } else if (queryParams.containsKey("activeDays")) {
                val str = queryParams["activeDays"].orEmpty()
                if (str.isBlank()) emptyList()
                else str.split(",").mapNotNull { it.trim().toIntOrNull() }
            } else {
                listOf(1, 2, 3, 4, 5, 6, 7)
            }

            return BedtimeSchedule(
                isEnabled = isEnabled,
                bedtimeHour = bedtimeHour,
                bedtimeMinute = bedtimeMinute,
                wakeupHour = wakeupHour,
                wakeupMinute = wakeupMinute,
                activeDays = activeDays
            )
        }

        fun parseToggleWifiRequest(
            bodyJson: JSONObject?,
            queryParams: Map<String, String>
        ): Pair<Boolean, Boolean> {
            val block = if (bodyJson?.has("block") == true) {
                bodyJson.getBoolean("block")
            } else if (queryParams.containsKey("block")) {
                queryParams["block"]?.equals("true", ignoreCase = true) == true || queryParams["block"] == "1"
            } else {
                false
            }

            val turnOn = if (bodyJson?.has("turnOn") == true) {
                bodyJson.getBoolean("turnOn")
            } else if (queryParams.containsKey("turnOn")) {
                queryParams["turnOn"]?.equals("true", ignoreCase = true) == true || queryParams["turnOn"] == "1"
            } else {
                !block
            }

            return Pair(block, turnOn)
        }

        fun parseSetAlarmRequest(
            bodyJson: JSONObject?,
            queryParams: Map<String, String>,
            existing: AlarmClockConfig = AlarmClockConfig()
        ): AlarmClockConfig {
            val isEnabled = when {
                bodyJson?.has("isEnabled") == true && !bodyJson.isNull("isEnabled") ->
                    bodyJson.optBoolean("isEnabled", existing.isEnabled)
                bodyJson?.has("enabled") == true && !bodyJson.isNull("enabled") ->
                    bodyJson.optBoolean("enabled", existing.isEnabled)
                queryParams.containsKey("isEnabled") ->
                    queryParams["isEnabled"].equals("true", ignoreCase = true) || queryParams["isEnabled"] == "1"
                queryParams.containsKey("enabled") ->
                    queryParams["enabled"].equals("true", ignoreCase = true) || queryParams["enabled"] == "1"
                else -> existing.isEnabled
            }

            val hour = when {
                bodyJson?.has("hour") == true && !bodyJson.isNull("hour") ->
                    bodyJson.optInt("hour", existing.hour)
                else -> queryParams["hour"]?.toIntOrNull() ?: existing.hour
            }

            val minute = when {
                bodyJson?.has("minute") == true && !bodyJson.isNull("minute") ->
                    bodyJson.optInt("minute", existing.minute)
                else -> queryParams["minute"]?.toIntOrNull() ?: existing.minute
            }

            val activeDays = when {
                bodyJson?.has("activeDays") == true && !bodyJson.isNull("activeDays") -> {
                    val arr = bodyJson.optJSONArray("activeDays")
                    if (arr != null) {
                        (0 until arr.length()).mapNotNull { idx ->
                            arr.optInt(idx, -1).takeIf { it in 1..7 }
                        }
                    } else {
                        val str = bodyJson.optString("activeDays", "")
                        if (str.isBlank()) emptyList()
                        else str.split(",").mapNotNull { it.trim().toIntOrNull() }
                    }
                }
                queryParams.containsKey("activeDays") -> {
                    val str = queryParams["activeDays"].orEmpty()
                    if (str.isBlank()) emptyList()
                    else str.split(",").mapNotNull { it.trim().toIntOrNull() }
                }
                else -> existing.activeDays
            }

            val label = when {
                bodyJson?.has("label") == true && !bodyJson.isNull("label") ->
                    bodyJson.optString("label", "")
                queryParams.containsKey("label") ->
                    queryParams["label"].orEmpty()
                else -> existing.label
            }

            val vibrate = parseBooleanParam(
                bodyJson = bodyJson,
                queryParams = queryParams,
                keys = listOf("vibrate"),
                defaultValue = existing.vibrate
            )

            val snoozeMinutes = when {
                bodyJson?.has("snoozeMinutes") == true && !bodyJson.isNull("snoozeMinutes") ->
                    bodyJson.optInt("snoozeMinutes", existing.snoozeMinutes)
                else -> queryParams["snoozeMinutes"]?.toIntOrNull() ?: existing.snoozeMinutes
            }

            return AlarmClockConfig(
                isEnabled = isEnabled,
                hour = hour,
                minute = minute,
                activeDays = activeDays,
                label = label,
                vibrate = vibrate,
                snoozeMinutes = snoozeMinutes
            ).sanitized()
        }

        fun parseToggleAlarmRequest(
            bodyJson: JSONObject?,
            queryParams: Map<String, String>,
            currentEnabled: Boolean
        ): Boolean {
            return parseBooleanParam(
                bodyJson = bodyJson,
                queryParams = queryParams,
                keys = listOf("enabled", "isEnabled"),
                defaultValue = !currentEnabled
            )
        }

        enum class SetPinOutcome { CLEAR, SET, INVALID }

        data class SetPinValidationResult(
            val outcome: SetPinOutcome,
            val pin: String,
            val httpStatus: Int,
            val httpStatusText: String,
            val message: String,
            val hasParentPin: Boolean? = null
        )

        data class TimeBankAdjustParams(
            val amount: Int,
            val description: String,
            val emoji: String,
            val categoryId: String?
        )

        data class PauseModeRequestParams(
            val shouldClear: Boolean,
            val durationMinutes: Int,
            val label: String,
            val preset: String,
            val allowLearningApps: Boolean,
            val stopAudio: Boolean
        )

        /**
         * Parses `POST /pause_mode` parameters from JSON body or query params.
         * - Clamps `durationMinutes` to `1..720`; if `<= 0` or `active == false`, marks [PauseModeRequestParams.shouldClear] = `true`.
         * - Trims `label` to max 60 chars.
         * - Normalizes `preset` to `"dinner" | "homework" | "custom"` (default `"custom"`).
         * - Defaults `allowLearningApps` to `true` when `preset == "homework"` and field omitted, otherwise `false`.
         * - Defaults `stopAudio` to `true`.
         */
        fun parsePauseModeRequest(
            bodyJson: JSONObject?,
            queryParams: Map<String, String>
        ): PauseModeRequestParams {
            val activeExplicitFalse = (bodyJson != null && bodyJson.has("active") && !bodyJson.isNull("active") && !bodyJson.optBoolean("active", true)) ||
                (bodyJson != null && bodyJson.has("isActive") && !bodyJson.isNull("isActive") && !bodyJson.optBoolean("isActive", true)) ||
                (queryParams.containsKey("active") && !(queryParams["active"].equals("true", ignoreCase = true) || queryParams["active"] == "1")) ||
                (queryParams.containsKey("isActive") && !(queryParams["isActive"].equals("true", ignoreCase = true) || queryParams["isActive"] == "1"))

            val rawDuration = parseIntParam(bodyJson, queryParams, "durationMinutes", 0)
            val shouldClear = activeExplicitFalse || rawDuration <= 0
            val clampedDuration = if (shouldClear) {
                0
            } else {
                rawDuration.coerceIn(PauseModeState.MIN_DURATION_MINUTES, PauseModeState.MAX_DURATION_MINUTES)
            }

            val preset = PauseModeState.normalizePreset(
                parseStringParam(bodyJson, queryParams, "preset", PauseModeState.PRESET_CUSTOM)
            )
            val label = PauseModeState.sanitizeLabel(
                parseStringParam(bodyJson, queryParams, "label", "")
            )
            val hasExplicitAllowLearning = (bodyJson != null && bodyJson.has("allowLearningApps") && !bodyJson.isNull("allowLearningApps")) ||
                queryParams.containsKey("allowLearningApps")
            val defaultAllowLearning = preset == PauseModeState.PRESET_HOMEWORK
            val allowLearningApps = if (hasExplicitAllowLearning) {
                parseBooleanParam(bodyJson, queryParams, listOf("allowLearningApps"), defaultAllowLearning)
            } else {
                defaultAllowLearning
            }
            val stopAudio = parseBooleanParam(bodyJson, queryParams, listOf("stopAudio"), true)

            return PauseModeRequestParams(
                shouldClear = shouldClear,
                durationMinutes = clampedDuration,
                label = label,
                preset = preset,
                allowLearningApps = allowLearningApps,
                stopAudio = stopAudio
            )
        }

        /**
         * Parses URL-encoded query or form strings (`a=1&b=2`) into decoded key/value pairs.
         */
        fun parseQueryParams(queryString: String): Map<String, String> {
            if (queryString.isBlank()) return emptyMap()
            return queryString.split("&").filter { it.contains("=") }.associate {
                val kv = it.split("=", limit = 2)
                try {
                    URLDecoder.decode(kv[0], "UTF-8") to URLDecoder.decode(kv.getOrElse(1) { "" }, "UTF-8")
                } catch (_: Exception) {
                    kv[0] to kv.getOrElse(1) { "" }
                }
            }
        }

        /**
         * Extracts an auth token from lowercased HTTP headers (`x-buddy-token`, `authorization`) or `token` query param.
         */
        fun extractAuthToken(headers: Map<String, String>, queryParams: Map<String, String>): String? {
            return headers["x-buddy-token"]
                ?: headers["authorization"]?.removePrefix("Bearer ")?.trim()
                ?: queryParams["token"]
        }

        /**
         * Checks whether a request for [path] is authorized given the stored [pairingToken] and [incomingToken].
         */
        fun isAuthorizedRequest(path: String, pairingToken: String, incomingToken: String?): Boolean {
            val isPublicPath = path == "/status" || path == "/pair"
            if (isPublicPath) return true
            if (pairingToken.isBlank()) return false
            if (incomingToken.isNullOrBlank()) return false
            return constantTimeEquals(incomingToken, pairingToken)
        }

        /**
         * Extracts the PIN value from `/set_pin` JSON body or query parameters.
         */
        fun parseSetPinValue(bodyJson: JSONObject?, queryParams: Map<String, String>): String {
            if (bodyJson != null && bodyJson.has("pin")) {
                return if (bodyJson.isNull("pin")) "" else bodyJson.optString("pin", "")
            }
            return queryParams["pin"] ?: ""
        }

        /**
         * Validates a parsed `/set_pin` value into clear, valid-set, or invalid HTTP responses.
         */
        fun validateSetPin(pin: String): SetPinValidationResult {
            return if (pin.isBlank()) {
                SetPinValidationResult(
                    outcome = SetPinOutcome.CLEAR,
                    pin = "",
                    httpStatus = 200,
                    httpStatusText = "OK",
                    message = "PIN removed",
                    hasParentPin = false
                )
            } else if (ParentPinManager.isValidPinFormat(pin)) {
                SetPinValidationResult(
                    outcome = SetPinOutcome.SET,
                    pin = pin,
                    httpStatus = 200,
                    httpStatusText = "OK",
                    message = "PIN set",
                    hasParentPin = true
                )
            } else {
                SetPinValidationResult(
                    outcome = SetPinOutcome.INVALID,
                    pin = pin,
                    httpStatus = 400,
                    httpStatusText = "Bad Request",
                    message = "Invalid PIN format: must be 4 digits",
                    hasParentPin = null
                )
            }
        }

        /**
         * Parses `/toggle_block_app` parameters from JSON, form-urlencoded body, or query parameters.
         */
        fun parseToggleBlockAppRequest(
            bodyJson: JSONObject?,
            queryParams: Map<String, String>,
            bodyString: String
        ): Pair<String, Boolean> {
            val bodyParams = if (bodyString.contains("=") && !bodyString.trim().startsWith("{")) {
                parseQueryParams(bodyString)
            } else {
                emptyMap()
            }

            val targetPackage = bodyJson?.takeIf { it.has("package") && !it.isNull("package") }
                ?.optString("package")?.takeIf { it.isNotBlank() }
                ?: bodyJson?.takeIf { it.has("packageName") && !it.isNull("packageName") }
                    ?.optString("packageName")?.takeIf { it.isNotBlank() }
                ?: bodyParams["package"]?.takeIf { it.isNotBlank() }
                ?: bodyParams["packageName"]?.takeIf { it.isNotBlank() }
                ?: queryParams["package"]?.takeIf { it.isNotBlank() }
                ?: queryParams["packageName"]?.takeIf { it.isNotBlank() }
                ?: ""

            val isBlocked = if (bodyJson != null && bodyJson.has("blocked") && !bodyJson.isNull("blocked")) {
                bodyJson.getBoolean("blocked")
            } else if (bodyJson != null && bodyJson.has("isBlocked") && !bodyJson.isNull("isBlocked")) {
                bodyJson.getBoolean("isBlocked")
            } else if (bodyParams.containsKey("blocked")) {
                bodyParams["blocked"].equals("true", ignoreCase = true) || bodyParams["blocked"] == "1"
            } else if (bodyParams.containsKey("isBlocked")) {
                bodyParams["isBlocked"].equals("true", ignoreCase = true) || bodyParams["isBlocked"] == "1"
            } else if (queryParams.containsKey("blocked")) {
                queryParams["blocked"].equals("true", ignoreCase = true) || queryParams["blocked"] == "1"
            } else if (queryParams.containsKey("isBlocked")) {
                queryParams["isBlocked"].equals("true", ignoreCase = true) || queryParams["isBlocked"] == "1"
            } else {
                true
            }

            return Pair(targetPackage, isBlocked)
        }

        /**
         * Resolves [AppRules] from `/set_app_rules` JSON body, `rules` query parameter, or raw body string.
         */
        fun resolveSetAppRulesPayload(
            bodyJson: JSONObject?,
            queryParams: Map<String, String>,
            bodyString: String
        ): AppRules {
            return if (bodyJson != null) {
                AppRules.fromJson(bodyJson.toString())
            } else if (queryParams.containsKey("rules")) {
                AppRules.fromJson(queryParams["rules"] ?: "")
            } else if (bodyString.isNotBlank()) {
                AppRules.fromJson(bodyString)
            } else {
                AppRules()
            }
        }

        /**
         * Parses `(totalRemainingMinutes, totalLimitMinutes)` for `/set_screen_time`.
         */
        fun parseSetScreenTimeParams(
            bodyJson: JSONObject?,
            queryParams: Map<String, String>
        ): Pair<Int, Int> {
            val remaining = bodyJson?.optInt("totalRemainingMinutes", -1).let {
                if (it != null && it != -1) it else queryParams["remaining"]?.toIntOrNull() ?: -1
            }
            val limit = bodyJson?.optInt("totalLimitMinutes", -1).let {
                if (it != null && it != -1) it else queryParams["limit"]?.toIntOrNull() ?: 120
            }
            return Pair(remaining, limit)
        }

        /**
         * Parses `/time_bank/adjust` request parameters including `categoryId == "null"` normalization.
         */
        fun parseTimeBankAdjustRequest(
            bodyJson: JSONObject?,
            queryParams: Map<String, String>,
            defaultBonusDescription: String = "Bonus",
            defaultDeductDescription: String = "Abzug"
        ): TimeBankAdjustParams {
            val amount = parseIntParam(bodyJson, queryParams, "amount", 0)
            val description = parseStringParam(
                bodyJson,
                queryParams,
                "description",
                if (amount >= 0) defaultBonusDescription else defaultDeductDescription
            )
            val emoji = parseStringParam(
                bodyJson,
                queryParams,
                "emoji",
                if (amount >= 0) "⏳" else "⚠️"
            )
            val categoryId = parseStringParam(bodyJson, queryParams, "categoryId", "")
                .takeIf { it.isNotBlank() && it != "null" }
            return TimeBankAdjustParams(
                amount = amount,
                description = description,
                emoji = emoji,
                categoryId = categoryId
            )
        }

        /**
         * Parses `/time_bank/settings` updates against the [current] [TimeBankState].
         */
        fun parseTimeBankSettingsRequest(
            bodyJson: JSONObject?,
            queryParams: Map<String, String>,
            current: TimeBankState
        ): TimeBankState {
            val isEnabled = parseBooleanParam(
                bodyJson,
                queryParams,
                listOf("isEnabled", "enabled"),
                current.isEnabled
            )
            val isChildVisible = parseBooleanParam(
                bodyJson,
                queryParams,
                listOf("isChildVisible", "childVisible"),
                current.isChildVisible
            )
            return current.copy(
                isEnabled = isEnabled,
                isChildVisible = isChildVisible
            )
        }

        /**
         * Parses `(facing, flash)` for `/take_camera_photo`.
         */
        fun parseTakeCameraPhotoParams(
            bodyJson: JSONObject?,
            queryParams: Map<String, String>
        ): Pair<String, Boolean> {
            val facing = (bodyJson?.takeIf { it.has("facing") && !it.isNull("facing") }
                ?.optString("facing")?.takeIf { it.isNotBlank() }
                ?: queryParams["facing"]?.takeIf { it.isNotBlank() }
                ?: "front").lowercase()
            val flash = if (bodyJson != null && bodyJson.has("flash") && !bodyJson.isNull("flash")) {
                bodyJson.optBoolean("flash", false)
            } else {
                queryParams["flash"].equals("true", ignoreCase = true) || queryParams["flash"] == "1"
            }
            return Pair(facing, flash)
        }

        /**
         * Clamps `/app_history?days=...` into `1..30` with default `5`.
         */
        fun clampAppHistoryDays(raw: String?): Int =
            raw?.toIntOrNull()?.coerceIn(1, 30) ?: 5

        /**
         * Clamps `/usage_telemetry?days=...` into `1..30` with default `30`.
         */
        fun clampUsageTelemetryDays(raw: String?): Int =
            raw?.toIntOrNull()?.coerceIn(1, 30) ?: 30

        /**
         * Clamps log query limits into `1..[maxVal]` with [defaultVal] fallback.
         */
        fun clampLogsLimit(raw: String?, defaultVal: Int = 100, maxVal: Int = 500): Int =
            raw?.toIntOrNull()?.coerceIn(1, maxVal) ?: defaultVal

        /**
         * Converts top-level keys of a [JSONObject] into a Kotlin [Map].
         */
        fun jsonObjectToMap(json: JSONObject): Map<String, Any> {
            val map = mutableMapOf<String, Any>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = json.get(k)
            }
            return map
        }
    }

    private var serverSocket: ServerSocket? = null
    private var wifiLock: WifiManager.WifiLock? = null
    @Volatile
    private var isRunning = false
    private val isRunningFlow = MutableStateFlow(false)
    private val scope = CoroutineScope(Dispatchers.IO)
    private val pairRateLimiter = PairRateLimiter()
    private val currentAllowedOrigin = ThreadLocal<String?>()

    fun start() {
        if (isRunning) return
        isRunning = true
        isRunningFlow.value = true

        try {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            wifiLock = wifiManager?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "FamilyLinkBuddy:HttpServerLock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
            Log.d(TAG, "Acquired WifiLock for LocalHttpServer")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to acquire WifiLock", e)
        }

        Thread {
            try {
                serverSocket = ServerSocket().apply {
                    reuseAddress = true
                    bind(java.net.InetSocketAddress("0.0.0.0", PORT), 50)
                }
                Log.d(TAG, "Local developer HTTP server started on port $PORT")
                while (isRunning) {
                    val client = serverSocket?.accept() ?: break
                    Thread {
                        handleClient(client)
                    }.start()
                }
            } catch (e: SocketException) {
                if (isRunning) {
                    Log.e(TAG, "SocketException in server loop", e)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Exception in server loop", e)
            } finally {
                isRunning = false
                isRunningFlow.value = false
            }
        }.start()
    }

    fun stop() {
        isRunning = false
        isRunningFlow.value = false
        try {
            wifiLock?.let {
                if (it.isHeld) {
                    it.release()
                }
            }
            wifiLock = null
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing WifiLock", e)
        }
        try {
            serverSocket?.close()
            serverSocket = null
            Log.d(TAG, "Local developer HTTP server stopped")
        } catch (e: Exception) {
            Log.e(TAG, "Error closing server socket", e)
        }
    }

    private fun handleClient(client: Socket) {
        try {
            val rawInput = client.getInputStream()
            val writer = PrintWriter(client.getOutputStream())

            val firstLine = readLineFromStream(rawInput) ?: ""
            Log.d(TAG, "Received request: ${sanitizeRequestLineForLog(firstLine)}")
            if (firstLine.isEmpty()) {
                client.close()
                return
            }

            // Read HTTP headers
            val headers = mutableMapOf<String, String>()
            while (true) {
                val headerLine = readLineFromStream(rawInput) ?: break
                if (headerLine.isEmpty()) break
                val colonIdx = headerLine.indexOf(':')
                if (colonIdx > 0) {
                    val key = headerLine.substring(0, colonIdx).trim().lowercase()
                    val value = headerLine.substring(colonIdx + 1).trim()
                    headers[key] = value
                }
            }

            currentAllowedOrigin.set(resolveAllowedCorsOrigin(headers["origin"]))
            val contentLengthHeader = headers["content-length"]
            val contentLength = contentLengthHeader?.toIntOrNull() ?: 0
            val clientIp = client.inetAddress?.hostAddress ?: "unknown"

            val parts = firstLine.split(" ")
            val method = parts.getOrNull(0) ?: "GET"
            val pathAndQuery = parts.getOrNull(1) ?: "/"
            val queryIdx = pathAndQuery.indexOf('?')
            val path = if (queryIdx >= 0) pathAndQuery.substring(0, queryIdx) else pathAndQuery
            val queryString = if (queryIdx >= 0) pathAndQuery.substring(queryIdx + 1) else ""

            val queryParams = parseQueryParams(queryString)

            if (method.equals("OPTIONS", ignoreCase = true)) {
                sendHttpResponse(writer, 200, "OK", "")
                client.close()
                return
            }

            // Security token verification
            val pairingToken = repository.getOrCreateDeviceTokenSync()
            val incomingToken = extractAuthToken(headers, queryParams)

            if (!isAuthorizedRequest(path, pairingToken, incomingToken)) {
                Log.w(TAG, "Unauthorized request to $path: provided token was invalid or missing")
                val responseJson = JSONObject().apply {
                    put("status", "error")
                    put("error", "Unauthorized")
                    put("message", "Invalid or missing X-Buddy-Token")
                }
                sendHttpResponse(writer, 401, "Unauthorized", responseJson.toString())
                client.close()
                return
            }

            if (isContentLengthTooLarge(path, contentLength)) {
                Log.w(TAG, "Rejected oversized request ($contentLength bytes) for $path")
                val responseJson = JSONObject().apply {
                    put("status", "error")
                    put("message", "Payload exceeds 10 MB limit")
                }
                sendHttpResponse(writer, 413, "Payload Too Large", responseJson.toString())
                client.close()
                return
            }

            if (path == "/status") {
                handleStatus(writer)
            } else if (path == "/health_status") {
                handleHealthStatus(writer)
            } else if (path == "/set_pin") {
                val bodyString = readBodyString(rawInput, contentLength)
                val bodyJson = try {
                    if (bodyString.isNotBlank()) JSONObject(bodyString) else null
                } catch (e: Exception) {
                    null
                }
                handleSetPin(writer, queryParams, bodyJson)
            } else if (path == "/pair") {
                val bodyString = readBodyString(rawInput, contentLength)
                val bodyJson = try {
                    if (bodyString.isNotBlank()) JSONObject(bodyString) else null
                } catch (e: Exception) {
                    null
                }
                handlePair(
                    writer = writer,
                    method = method,
                    clientIp = clientIp,
                    incomingAuthToken = incomingToken,
                    queryParams = queryParams,
                    bodyJson = bodyJson
                )
            } else if (path == "/upload_update" && method.equals("POST", ignoreCase = true)) {
                handleUploadUpdate(rawInput, writer, contentLengthHeader)
            } else if (path == "/trigger_update" && method.equals("POST", ignoreCase = true)) {
                readBodyString(rawInput, contentLength)
                handleTriggerUpdate(writer)
            } else if (path == "/set_schedule") {
                val bodyString = readBodyString(rawInput, contentLength)
                val bodyJson = try {
                    if (bodyString.isNotBlank()) JSONObject(bodyString) else null
                } catch (e: Exception) {
                    null
                }
                handleSetSchedule(writer, queryParams, bodyJson)
            } else if (path == "/get_schedule") {
                handleGetSchedule(writer)
            } else if (path == "/get_alarm") {
                handleGetAlarm(writer)
            } else if (path == "/set_alarm") {
                val bodyString = readBodyString(rawInput, contentLength)
                val bodyJson = try {
                    if (bodyString.isNotBlank()) JSONObject(bodyString) else null
                } catch (e: Exception) {
                    null
                }
                handleSetAlarm(writer, queryParams, bodyJson)
            } else if (path == "/toggle_alarm") {
                val bodyString = readBodyString(rawInput, contentLength)
                val bodyJson = try {
                    if (bodyString.isNotBlank()) JSONObject(bodyString) else null
                } catch (e: Exception) {
                    null
                }
                handleToggleAlarm(writer, queryParams, bodyJson)
            } else if (path == "/stop_alarm") {
                handleStopAlarm(writer)
            } else if (path == "/toggle_wifi") {
                val bodyString = readBodyString(rawInput, contentLength)
                val bodyJson = try {
                    if (bodyString.isNotBlank()) JSONObject(bodyString) else null
                } catch (e: Exception) {
                    null
                }
                handleToggleWifi(writer, queryParams, bodyJson)
            } else if (path == "/set_volume") {
                val bodyString = readBodyString(rawInput, contentLength)
                val bodyJson = try {
                    if (bodyString.isNotBlank()) JSONObject(bodyString) else null
                } catch (e: Exception) {
                    null
                }
                val stream = AudioPlaybackManager.parseStreamParam(bodyJson, queryParams)
                val level = AudioPlaybackManager.parseLevelParam(bodyJson, queryParams)

                AudioPlaybackManager.applyVolumeChangeOnMainLooper(context, stream, level)

                val state = readCurrentVolumeState()
                scope.launch {
                    repository.updateVolumeState(state)
                }

                val responseJson = AudioPlaybackManager.buildSetVolumeResponse(stream, level, state)
                sendHttpResponse(writer, 200, "OK", responseJson.toString())
            } else if (path == "/volume_report") {
                AudioPlaybackManager.refreshMediaInfo(context)
                val state = readCurrentVolumeState()
                val isMusicActive = AudioPlaybackManager.isMusicActive(context)
                val schedule = repository.getBedtimeScheduleSync()
                val responseJson = JSONObject().apply {
                    put("type", "VOLUME_REPORT")
                    put("mediaVolume", state.mediaVolume)
                    put("ringtoneVolume", state.ringtoneVolume)
                    put("alarmVolume", state.alarmVolume)
                    put("maxMediaVolume", state.maxMediaVolume)
                    put("maxRingtoneVolume", state.maxRingtoneVolume)
                    put("maxAlarmVolume", state.maxAlarmVolume)
                    put("isMuted", state.isMuted)
                    put("isMusicActive", isMusicActive)
                    if (isMusicActive) {
                        put("mediaTitle", AudioPlaybackManager.currentMediaTitle ?: "")
                        put("mediaArtist", AudioPlaybackManager.currentMediaArtist ?: "")
                        put("mediaPackage", AudioPlaybackManager.currentMediaPackage ?: "")
                    }
                    put("bedtimeEnabled", schedule.isEnabled)
                    put("isBedtimeBlocked", schedule.isCurrentlyBlocked)
                    put("timestamp", System.currentTimeMillis())
                    try {
                        BatteryStatusHelper.read(context).appendTo(this)
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed collecting battery status for /volume_report", e)
                        BatteryStatus().appendTo(this)
                    }
                    appendChatSummaryToStatusJson(this, CommunicationDatabaseHelper.getInstance(context))
                    val healthReport = try {
                        ProtectionHealthChecker.collect(context, repository)
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed collecting protection health for /volume_report", e)
                        null
                    }
                    appendFocusSummaryToVolumeReport(
                        this,
                        repository.getAlarmClockConfigSync(),
                        AppLimitsManager.getInstance(context),
                        healthReport
                    )
                    try {
                        BedtimeAlertManager.getInstance(context).appendSummaryTo(this)
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed collecting bedtime alert summary for /volume_report", e)
                    }
                    try {
                        ConnectivityTamperManager.getInstance(context).appendSummaryTo(this)
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed collecting tamper summary for /volume_report", e)
                    }
                }

                sendHttpResponse(writer, 200, "OK", responseJson.toString())
            } else if (path == "/stop_audio") {
                handleStopAudio(writer)
            } else if (path == "/take_camera_photo") {
                val bodyString = readBodyString(rawInput, contentLength)
                val bodyJson = try {
                    if (bodyString.isNotBlank()) JSONObject(bodyString) else null
                } catch (e: Exception) {
                    null
                }
                val (facing, flash) = parseTakeCameraPhotoParams(bodyJson, queryParams)
                handleTakeCameraPhoto(writer, facing, flash)
            } else if (path.contains("/comms/walkie-talkie/simulate_receive")) {
                try {
                    val intent = Intent(context, CommsActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        putExtra("action", "SIMULATE_RECEIVE")
                    }
                    context.startActivity(intent)
                    sendHttpResponse(writer, 200, "OK", "{\"status\":\"success\",\"mode\":\"simulated_receive\"}")
                } catch (e: Exception) {
                    Log.e(TAG, "Error starting simulated comms overlay", e)
                    sendHttpResponse(writer, 500, "Internal Server Error", "{\"error\":\"${e.message}\"}")
                }
            } else if (path == "/take_screenshot") {
                handleTakeScreenshot(writer)
            } else if (path == "/close_app") {
                handleCloseApp(writer)
            } else if (path == "/launch_app" && method.equals("POST", ignoreCase = true)) {
                handleLaunchApp(writer, queryParams, parseOptionalJsonBody(rawInput, contentLength))
            } else if (path == "/lock_screen") {
                handleLockScreen(writer)
            } else if (path == "/toggle_block_app") {
                val bodyString = readBodyString(rawInput, contentLength)
                val bodyJson = try {
                    if (bodyString.isNotBlank()) JSONObject(bodyString) else null
                } catch (e: Exception) {
                    null
                }
                handleToggleBlockApp(writer, queryParams, bodyJson, bodyString)
            } else if (path == "/set_app_rules") {
                val bodyString = readBodyString(rawInput, contentLength)
                val bodyJson = try {
                    if (bodyString.isNotBlank()) JSONObject(bodyString) else null
                } catch (e: Exception) {
                    null
                }
                handleSetAppRules(writer, queryParams, bodyJson, bodyString)
            } else if (path == "/get_app_rules") {
                handleGetAppRules(writer)
            } else if (path == "/installed_apps") {
                handleGetInstalledApps(writer)
            } else if (path == "/app_history") {
                val days = clampAppHistoryDays(queryParams["days"])
                handleGetAppHistory(writer, days)
            } else if (path == "/usage_telemetry" && method.equals("GET", ignoreCase = true)) {
                handleGetUsageTelemetry(writer, queryParams)
            } else if (path == "/add_bonus_minutes") {
                val bodyString = readBodyString(rawInput, contentLength)
                val bodyJson = try {
                    if (bodyString.isNotBlank()) JSONObject(bodyString) else null
                } catch (e: Exception) {
                    null
                }
                handleAddBonusMinutes(writer, queryParams, bodyJson)
            } else if (path == "/pause_mode" && method.equals("GET", ignoreCase = true)) {
                handleGetPauseMode(writer)
            } else if (path == "/pause_mode") {
                val bodyString = readBodyString(rawInput, contentLength)
                val bodyJson = try {
                    if (bodyString.isNotBlank()) JSONObject(bodyString) else null
                } catch (e: Exception) {
                    null
                }
                handleSetPauseMode(writer, queryParams, bodyJson)
            } else if (path == "/resume_mode") {
                handleResumeMode(writer)
            } else if (path == "/bedtime_alerts/config" && method.equals("GET", ignoreCase = true)) {
                handleGetBedtimeAlertsConfig(writer)
            } else if (path == "/bedtime_alerts/config") {
                handleSetBedtimeAlertsConfig(writer, parseOptionalJsonBody(rawInput, contentLength))
            } else if (path == "/bedtime_alerts/events") {
                handleGetBedtimeAlertEvents(writer, queryParams)
            } else if (path == "/bedtime_alerts/snooze") {
                handleSnoozeBedtimeAlerts(writer, queryParams, parseOptionalJsonBody(rawInput, contentLength))
            } else if (path == "/get_tamper_policy" && method.equals("GET", ignoreCase = true)) {
                handleGetTamperPolicy(writer)
            } else if (path == "/set_tamper_policy") {
                handleSetTamperPolicy(writer, parseOptionalJsonBody(rawInput, contentLength))
            } else if (path == "/tamper_events" && method.equals("GET", ignoreCase = true)) {
                handleGetTamperEvents(writer)
            } else if (path == "/tamper_events/ack") {
                handleAckTamperEvents(writer, parseOptionalJsonBody(rawInput, contentLength))
            } else if (path == "/time_bank/state") {
                handleGetTimeBankState(writer)
            } else if (path == "/time_bank/adjust") {
                val bodyString = readBodyString(rawInput, contentLength)
                val bodyJson = try {
                    if (bodyString.isNotBlank()) JSONObject(bodyString) else null
                } catch (e: Exception) {
                    null
                }
                handleTimeBankAdjust(writer, queryParams, bodyJson)
            } else if (path == "/time_bank/settings") {
                val bodyString = readBodyString(rawInput, contentLength)
                val bodyJson = try {
                    if (bodyString.isNotBlank()) JSONObject(bodyString) else null
                } catch (e: Exception) {
                    null
                }
                handleTimeBankSettings(writer, queryParams, bodyJson)
            } else if (path == "/award_coins") {
                val bodyString = readBodyString(rawInput, contentLength)
                val bodyJson = try {
                    if (bodyString.isNotBlank()) JSONObject(bodyString) else null
                } catch (e: Exception) {
                    null
                }
                val amount = parseIntParam(bodyJson, queryParams, "amount", 0)
                val description = parseStringParam(bodyJson, queryParams, "description", "")
                val emoji = parseStringParam(bodyJson, queryParams, "emoji", "⏳")

                val manager = AppLimitsManager.getInstance(context)
                val updatedBalance = runBlocking {
                    val balanceAfter = if (amount != 0) {
                        val (updatedState, _) = repository.recordTimeBankAdjustment(
                            amount = amount,
                            description = description,
                            emoji = emoji,
                            applyToTodayDelta = false
                        )
                        repository.syncFamilyTimeFromAppLimits(manager, fallbackDeltaAmount = 0)
                        updatedState.balance
                    } else {
                        repository.timeBankState.first().balance
                    }
                    FamilyBuddyWidget().updateAll(context)
                    balanceAfter
                }

                if (amount > 0) {
                    postCoinAwardNotification(context, amount, description, emoji, updatedBalance)
                    val intent = Intent(WidgetUpdateService.ACTION_COIN_AWARD).apply {
                        putExtra("amount", amount)
                        putExtra("description", description)
                        putExtra("emoji", emoji)
                        putExtra("balance", updatedBalance)
                    }
                    context.sendBroadcast(intent)
                }

                sendHttpResponse(writer, 200, "OK", "{\"status\":\"success\",\"awarded\":$amount,\"balance\":$updatedBalance}")
            } else if (path == "/set_screen_time") {
                val bodyString = readBodyString(rawInput, contentLength)
                val bodyJson = try {
                    if (bodyString.isNotBlank()) JSONObject(bodyString) else null
                } catch (e: Exception) {
                    null
                }
                val (remaining, limit) = parseSetScreenTimeParams(bodyJson, queryParams)
                if (remaining >= 0) {
                    scope.launch {
                        val current = repository.familyTimeData.first()
                        repository.updateFamilyTimeData(
                            current.copy(
                                totalRemainingMinutes = remaining,
                                totalLimitMinutes = limit,
                                lastUpdatedMillis = System.currentTimeMillis()
                            )
                        )
                    }
                    sendHttpResponse(writer, 200, "OK", "{\"status\":\"success\"}")
                } else {
                    sendHttpResponse(writer, 400, "Bad Request", "{\"status\":\"error\",\"message\":\"Missing totalRemainingMinutes\"}")
                }
            } else if (path == "/comms/events" && method.equals("GET", ignoreCase = true)) {
                handleCommsEventsSse(client)
            } else if (path == "/comms/messages" && method.equals("GET", ignoreCase = true)) {
                handleGetFamilyMessages(writer, queryParams)
            } else if (path == "/comms/messages" && method.equals("POST", ignoreCase = true)) {
                handlePostFamilyMessages(writer, parseOptionalJsonBody(rawInput, contentLength))
            } else if (path == "/comms/messages" && method.equals("PUT", ignoreCase = true)) {
                handleEditFamilyMessage(writer, queryParams, parseOptionalJsonBody(rawInput, contentLength))
            } else if (path == "/comms/messages" && method.equals("DELETE", ignoreCase = true)) {
                handleDeleteFamilyMessage(writer, queryParams, null)
            } else if (path == "/comms/messages/audio" && method.equals("GET", ignoreCase = true)) {
                handleGetFamilyMessageAudio(writer, queryParams)
            } else if (path == "/comms/messages/edit" && method.equals("POST", ignoreCase = true)) {
                handleEditFamilyMessage(writer, queryParams, parseOptionalJsonBody(rawInput, contentLength))
            } else if (path == "/comms/messages/react" && method.equals("POST", ignoreCase = true)) {
                handleReactFamilyMessage(writer, queryParams, parseOptionalJsonBody(rawInput, contentLength))
            } else if (path == "/comms/messages/read" && method.equals("POST", ignoreCase = true)) {
                handleMarkFamilyMessagesRead(writer, queryParams, parseOptionalJsonBody(rawInput, contentLength))
            } else if (path == "/comms/messages/delivered" && method.equals("POST", ignoreCase = true)) {
                handleMarkFamilyMessagesDelivered(writer, queryParams, parseOptionalJsonBody(rawInput, contentLength))
            } else if (path == "/comms/messages/delete" && method.equals("POST", ignoreCase = true)) {
                handleDeleteFamilyMessage(writer, queryParams, parseOptionalJsonBody(rawInput, contentLength))
            } else if (path == "/comms/signaling") {
                val bodyString = readBodyString(rawInput, contentLength)
                val bodyJson = try {
                    if (bodyString.isNotBlank()) JSONObject(bodyString) else null
                } catch (e: Exception) {
                    null
                }
                val instance = WebRtcManager.activeInstance
                if (instance != null && bodyJson != null) {
                    instance.handleSignalingMessage(jsonObjectToMap(bodyJson))
                    sendHttpResponse(writer, 200, "OK", "{\"status\":\"success\"}")
                } else {
                    try {
                        val intent = Intent(context, CommsActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                            putExtra("action", "RECEIVE")
                        }
                        context.startActivity(intent)
                        sendHttpResponse(writer, 200, "OK", "{\"status\":\"launched\"}")
                    } catch (e: Exception) {
                        sendHttpResponse(writer, 500, "Internal Server Error", "{\"error\":\"${e.message}\"}")
                    }
                }
            } else if (path == "/call_logs") {
                handleGetCallLogs(writer, queryParams)
            } else if (path == "/chat_logs") {
                handleGetChatLogs(writer, queryParams)
            } else if (path == "/clear_communication_history") {
                handleClearCommunicationHistory(writer)
            } else {
                sendHttpResponse(writer, 404, "Not Found", "{\"error\":\"Not Found\"}")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error handling client request", e)
        } finally {
            currentAllowedOrigin.remove()
            try { client.close() } catch (_: Exception) {}
        }
    }

    private fun handleUploadUpdate(
        rawInput: InputStream,
        writer: PrintWriter,
        contentLengthHeader: String?
    ) {
        val lengthValidation = validateUploadContentLength(contentLengthHeader)
        if (!lengthValidation.isValid) {
            Log.w(TAG, "Rejected /upload_update Content-Length: ${lengthValidation.errorMessage}")
            val errJson = JSONObject().apply {
                put("status", "error")
                put("message", lengthValidation.errorMessage ?: "Invalid Content-Length")
            }
            sendHttpResponse(writer, lengthValidation.httpStatus, lengthValidation.httpStatusText, errJson.toString())
            return
        }

        val apkFile = File(context.cacheDir, "update_p2p.apk")
        if (apkFile.exists()) {
            apkFile.delete()
        }
        var fileOut: FileOutputStream? = null
        try {
            fileOut = FileOutputStream(apkFile)
            val buffer = ByteArray(8192)
            var bytesRemaining = lengthValidation.contentLength
            var totalRead = 0L

            while (bytesRemaining > 0) {
                val toRead = if (bytesRemaining < buffer.size) bytesRemaining.toInt() else buffer.size
                val read = rawInput.read(buffer, 0, toRead)
                if (read == -1) break
                totalRead += read
                if (totalRead > MAX_APK_UPLOAD_BYTES) {
                    throw IllegalStateException("APK exceeds maximum allowed size of 50 MB")
                }
                fileOut.write(buffer, 0, read)
                bytesRemaining -= read
            }
            fileOut.flush()
        } catch (e: Exception) {
            apkFile.delete()
            Log.e(TAG, "Error saving uploaded APK", e)
            sendHttpResponse(writer, 500, "Internal Server Error", "{\"status\":\"error\",\"message\":\"Failed to save uploaded APK\"}")
            return
        } finally {
            try {
                fileOut?.close()
            } catch (_: Exception) {}
        }

        if (!PackageInstallerHelper.isApkValid(apkFile)) {
            val size = apkFile.length()
            apkFile.delete()
            Log.w(TAG, "Uploaded APK validation failed: size is $size bytes")
            sendHttpResponse(writer, 400, "Bad Request", "{\"status\":\"error\",\"message\":\"Invalid APK file size\"}")
            return
        }

        if (!PackageInstallerHelper.verifyApkSignatureMatchesCurrentApp(context, apkFile)) {
            apkFile.delete()
            Log.w(TAG, "Uploaded APK rejected: signature or package name mismatch")
            sendHttpResponse(writer, 403, "Forbidden", "{\"status\":\"error\",\"message\":\"APK signature verification failed\"}")
            return
        }

        try {
            val result = PackageInstallerHelper.installApkWithResult(context, apkFile)
            if (result.isSuccess) {
                val responseJson = JSONObject().apply {
                    put("status", "success")
                    put("message", "APK verified, installer launched")
                }
                sendHttpResponse(writer, 200, "OK", responseJson.toString())
            } else {
                sendHttpResponse(writer, 500, "Internal Server Error", "{\"status\":\"error\",\"message\":\"Failed to launch installer\"}")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error launching package installer for uploaded APK", e)
            sendHttpResponse(writer, 500, "Internal Server Error", "{\"status\":\"error\",\"message\":\"Failed to launch installer\"}")
        }
    }

    private fun handleTriggerUpdate(writer: PrintWriter) {
        scope.launch(Dispatchers.IO) {
            try {
                val release = UpdateManager.checkLatestRelease()
                val verifiedUrl = if (release != null && UpdateManager.isAllowedDownloadUrl(release.downloadUrl)) {
                    release.downloadUrl
                } else {
                    UpdateManager.FALLBACK_DOWNLOAD_URL
                }
                Log.i(TAG, "Triggering verified repository update download")
                UpdateManager.downloadAndInstallApk(context, verifiedUrl)
            } catch (e: Exception) {
                Log.e(TAG, "Error downloading and installing update", e)
            }
        }
        val responseJson = JSONObject().apply {
            put("status", "success")
            put("message", "Update download started")
        }
        sendHttpResponse(writer, 200, "OK", responseJson.toString())
    }

    private fun handleStopAudio(writer: PrintWriter) {
        AudioPlaybackManager.stopPlayback(context)
        scope.launch {
            val state = readCurrentVolumeState()
            repository.updateVolumeState(state)
        }
        val responseJson = JSONObject().apply {
            put("status", "success")
            put("isMusicActive", false)
        }
        sendHttpResponse(writer, 200, "OK", responseJson.toString())
    }

    private fun handleTakeCameraPhoto(writer: PrintWriter, facing: String, flash: Boolean) {
        val latch = CountDownLatch(1)
        var resultBytes: ByteArray? = null
        var errorMessage: String? = null

        SilentCameraManager.capturePhoto(context, facing, flash) { result ->
            result.fold(
                onSuccess = { bytes ->
                    resultBytes = bytes
                },
                onFailure = { error ->
                    errorMessage = error.message ?: context.getString(R.string.err_camera_capture_failed)
                }
            )
            latch.countDown()
        }

        val completed = try {
            latch.await(7, TimeUnit.SECONDS)
        } catch (e: InterruptedException) {
            false
        }

        if (!completed) {
            val responseJson = JSONObject().apply {
                put("status", "error")
                put("source", "camera")
                put("screenInteractive", WifiAccessibilityHelperService.isScreenInteractive(context))
                put("keyguardLocked", WifiAccessibilityHelperService.isKeyguardLocked(context))
                put("message", context.getString(R.string.err_camera_timeout))
            }
            sendHttpResponse(writer, 500, "Internal Server Error", responseJson.toString())
            return
        }

        val bytes = resultBytes
        if (bytes != null) {
            val base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            val responseJson = JSONObject().apply {
                put("status", "success")
                put("base64Image", base64)
                put("facing", facing)
                put("flash", flash)
                put("timestamp", System.currentTimeMillis())
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } else {
            val responseJson = JSONObject().apply {
                put("status", "error")
                put("source", "camera")
                put("screenInteractive", WifiAccessibilityHelperService.isScreenInteractive(context))
                put("keyguardLocked", WifiAccessibilityHelperService.isKeyguardLocked(context))
                put("message", errorMessage ?: context.getString(R.string.err_camera_unknown))
            }
            sendHttpResponse(writer, 500, "Internal Server Error", responseJson.toString())
        }
    }

    private fun handleTakeScreenshot(writer: PrintWriter) {
        val latch = CountDownLatch(1)
        var resultBase64: String? = null
        var resultForegroundApp = context.getString(R.string.unknown_app)
        var resultForegroundPackage = ""
        var errorMessage: String? = null

        WifiAccessibilityHelperService.captureScreenshot(context) { base64, foregroundApp, foregroundPackage, error ->
            resultBase64 = base64
            resultForegroundApp = foregroundApp
            resultForegroundPackage = foregroundPackage
            errorMessage = error
            latch.countDown()
        }

        val completed = try {
            latch.await(10, TimeUnit.SECONDS)
        } catch (e: InterruptedException) {
            false
        }

        if (!completed) {
            val responseJson = JSONObject().apply {
                put("status", "error")
                put("source", "screenshot")
                put("screenInteractive", WifiAccessibilityHelperService.isScreenInteractive(context))
                put("keyguardLocked", WifiAccessibilityHelperService.isKeyguardLocked(context))
                put("message", context.getString(R.string.err_screenshot_timeout))
            }
            sendHttpResponse(writer, 500, "Internal Server Error", responseJson.toString())
            return
        }

        if (resultBase64 != null) {
            val responseJson = JSONObject().apply {
                put("status", "success")
                put("base64Image", resultBase64)
                put("foregroundApp", resultForegroundApp)
                put("foregroundPackage", resultForegroundPackage)
                put("timestamp", System.currentTimeMillis())
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } else {
            val finalError = if (
                WifiAccessibilityHelperService.instance == null &&
                SetupGuideHelper.isAccessibilityServiceConfiguredInSettings(context)
            ) {
                context.getString(R.string.err_a11y_not_connected_detail)
            } else {
                errorMessage ?: context.getString(R.string.err_screenshot_unknown_generic)
            }
            val responseJson = JSONObject().apply {
                put("status", "error")
                put("source", "screenshot")
                put("screenInteractive", WifiAccessibilityHelperService.isScreenInteractive(context))
                put("keyguardLocked", WifiAccessibilityHelperService.isKeyguardLocked(context))
                put("message", finalError)
            }
            sendHttpResponse(writer, 500, "Internal Server Error", responseJson.toString())
        }
    }

    private fun handleCloseApp(writer: PrintWriter) {
        try {
            WifiAccessibilityHelperService.closeCurrentApp(context)
            val responseJson = JSONObject().apply {
                put("status", "success")
                put("message", context.getString(R.string.msg_foreground_app_closed))
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error closing current app", e)
            val responseJson = JSONObject().apply {
                put("status", "error")
                put("message", "Failed to close foreground app: ${e.message}")
            }
            sendHttpResponse(writer, 500, "Internal Server Error", responseJson.toString())
        }
    }

    enum class LaunchAppDecision {
        MISSING_PACKAGE,
        BLACKLISTED,
        ALLOWED
    }

    data class LaunchAppRequest(
        val packageName: String,
        val intentFlags: Int? = null
    )

    /**
     * Launches an installed non-blacklisted package over LAN (`POST /launch_app`).
     *
     * Note: Only blacklisted packages are rejected here; active Pause Mode, allowed time windows,
     * and exhausted daily limits continue to be enforced by [WifiAccessibilityHelperService].
     * On Android 10+, background launches from this service rely on `SYSTEM_ALERT_WINDOW` to
     * bypass BAL restrictions; the response reports `canDrawOverlays` so callers can detect risk.
     */
    private fun handleLaunchApp(
        writer: PrintWriter,
        queryParams: Map<String, String>,
        bodyJson: JSONObject?
    ) {
        try {
            val request = parseLaunchAppRequest(bodyJson, queryParams)
            val packageName = request.packageName
            val manager = AppLimitsManager.getInstance(context)

            when (evaluateLaunchAppDecision(packageName, manager.getRules().blacklistedPackages)) {
                LaunchAppDecision.MISSING_PACKAGE -> {
                    val responseJson = JSONObject().apply {
                        put("status", "error")
                        put("message", "Missing 'packageName' parameter")
                    }
                    sendHttpResponse(writer, 400, "Bad Request", responseJson.toString())
                    return
                }
                LaunchAppDecision.BLACKLISTED -> {
                    Log.w(TAG, "Refusing to launch blacklisted app: $packageName")
                    val responseJson = JSONObject().apply {
                        put("status", "blocked")
                        put("packageName", packageName)
                        put("message", "Package is blacklisted")
                    }
                    sendHttpResponse(writer, 403, "Forbidden", responseJson.toString())
                    return
                }
                LaunchAppDecision.ALLOWED -> Unit
            }

            // Null when the package is not installed or has no launchable activity. A bare
            // "package:" data URI cannot be used here: it never resolves to the app's own activity.
            val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
            if (launchIntent == null) {
                Log.w(TAG, "Cannot launch app, package not found: $packageName")
                val responseJson = JSONObject().apply {
                    put("status", "error")
                    put("message", "Package not found: $packageName")
                }
                sendHttpResponse(writer, 404, "Not Found", responseJson.toString())
                return
            }

            val canDrawOverlays = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Settings.canDrawOverlays(context)
            } else {
                true
            }
            if (!canDrawOverlays) {
                Log.w(TAG, "Launching $packageName from background without SYSTEM_ALERT_WINDOW; Android 10+ BAL may suppress the launch")
            }

            launchIntent.addFlags(resolveLaunchAppIntentFlags(request.intentFlags))
            context.startActivity(launchIntent)
            Log.i(TAG, "Launched app over LAN: $packageName")

            val responseJson = JSONObject().apply {
                put("status", "success")
                put("packageName", packageName)
                put("message", "App launched")
                put("canDrawOverlays", canDrawOverlays)
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error launching app over LAN", e)
            val responseJson = JSONObject().apply {
                put("status", "error")
                put("message", "Failed to launch app: ${e.message}")
            }
            sendHttpResponse(writer, 500, "Internal Server Error", responseJson.toString())
        }
    }

    private fun handleLockScreen(writer: PrintWriter) {
        try {
            val success = WifiAccessibilityHelperService.lockScreen(context)
            if (success) {
                val responseJson = JSONObject().apply {
                    put("status", "success")
                    put("message", "Screen locked")
                }
                sendHttpResponse(writer, 200, "OK", responseJson.toString())
            } else {
                val responseJson = JSONObject().apply {
                    put("status", "error")
                    put("message", "Failed to lock screen (accessibility service may not be running)")
                }
                sendHttpResponse(writer, 500, "Internal Server Error", responseJson.toString())
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error locking screen", e)
            val responseJson = JSONObject().apply {
                put("status", "error")
                put("message", "Failed to lock screen: ${e.message}")
            }
            sendHttpResponse(writer, 500, "Internal Server Error", responseJson.toString())
        }
    }

    private fun handleSetSchedule(
        writer: PrintWriter,
        queryParams: Map<String, String>,
        bodyJson: JSONObject?
    ) {
        val incoming = parseSetScheduleRequest(bodyJson, queryParams)
        val now = System.currentTimeMillis()

        val decision = runBlocking {
            val previous = repository.bedtimeSchedule.first()
            val enforcementState = BedtimeEnforcementStore.load(context)
            val isWifiOn = WifiAccessibilityHelperService.isWifiEnabled(context)
            val canShowPanel = !WifiAccessibilityHelperService.isKeyguardLocked(context)
            val computed = BedtimeWifiPolicy.evaluateOnScheduleUpdate(
                previous = previous,
                incoming = incoming,
                currentState = enforcementState,
                isWifiCurrentlyOn = isWifiOn,
                canShowWifiPanel = canShowPanel,
                nowMillis = now
            )
            BedtimeEnforcementStore.save(context, computed.updatedEnforcementState)
            repository.updateBedtimeSchedule(computed.updatedSchedule)
            computed
        }

        if (decision.shouldCancelAlarms) {
            BedtimeScheduleReceiver.cancelAlarms(context)
        } else if (decision.shouldScheduleAlarms) {
            BedtimeScheduleReceiver.scheduleNextAlarms(context, decision.updatedSchedule, now = now)
        }

        when (decision.wifiAction) {
            WifiAction.TURN_OFF -> WifiAccessibilityHelperService.requestToggle(context, turnOn = false)
            WifiAction.TURN_ON -> WifiAccessibilityHelperService.requestToggle(context, turnOn = true)
            WifiAction.NONE -> {}
        }

        Log.d(TAG, "Updated bedtime schedule via LocalHttpServer: ${decision.updatedSchedule}, action=${decision.wifiAction}")

        val scheduleJson = JSONObject().apply {
            put("isEnabled", decision.updatedSchedule.isEnabled)
            put("bedtimeHour", decision.updatedSchedule.bedtimeHour)
            put("bedtimeMinute", decision.updatedSchedule.bedtimeMinute)
            put("wakeupHour", decision.updatedSchedule.wakeupHour)
            put("wakeupMinute", decision.updatedSchedule.wakeupMinute)
            val daysArray = JSONArray()
            decision.updatedSchedule.activeDays.forEach { daysArray.put(it) }
            put("activeDays", daysArray)
            put("isCurrentlyBlocked", decision.updatedSchedule.isCurrentlyBlocked)
        }
        val responseJson = JSONObject().apply {
            put("status", "success")
            put("schedule", scheduleJson)
        }
        sendHttpResponse(writer, 200, "OK", responseJson.toString())
    }

    private fun handleGetSchedule(writer: PrintWriter) {
        val schedule = repository.getBedtimeScheduleSync()
        val scheduleJson = JSONObject().apply {
            put("isEnabled", schedule.isEnabled)
            put("bedtimeHour", schedule.bedtimeHour)
            put("bedtimeMinute", schedule.bedtimeMinute)
            put("wakeupHour", schedule.wakeupHour)
            put("wakeupMinute", schedule.wakeupMinute)
            val daysArray = JSONArray()
            schedule.activeDays.forEach { daysArray.put(it) }
            put("activeDays", daysArray)
            put("isCurrentlyBlocked", schedule.isCurrentlyBlocked)
        }
        val responseJson = JSONObject().apply {
            put("status", "success")
            put("schedule", scheduleJson)
        }
        sendHttpResponse(writer, 200, "OK", responseJson.toString())
    }

    private fun buildAlarmPayload(config: AlarmClockConfig, nextMillis: Long, isRinging: Boolean): JSONObject {
        return config.copy(isRinging = isRinging).toJsonObject(
            nextTriggerMillis = nextMillis,
            canScheduleExactAlarms = SetupGuideHelper.canScheduleExactAlarms(context),
            canUseFullScreenIntent = SetupGuideHelper.canUseFullScreenIntent(context)
        )
    }

    private fun handleGetAlarm(writer: PrintWriter) {
        val config = repository.getAlarmClockConfigSync()
        val nextMillis = if (config.isEnabled) config.getNextTriggerMillis() else -1L
        val responseJson = JSONObject().apply {
            put("status", "success")
            put("alarm", buildAlarmPayload(config, nextMillis, KidAlarmService.isCurrentlyRinging))
        }
        sendHttpResponse(writer, 200, "OK", responseJson.toString())
    }

    private fun handleSetAlarm(
        writer: PrintWriter,
        queryParams: Map<String, String>,
        bodyJson: JSONObject?
    ) {
        val existing = repository.getAlarmClockConfigSync()
        val incoming = parseSetAlarmRequest(bodyJson, queryParams, existing)
        runBlocking {
            repository.updateAlarmClockConfig(incoming)
        }
        val nextMillis = AlarmClockReceiver.scheduleOrCancel(context, incoming)
        val responseJson = JSONObject().apply {
            put("status", "success")
            put("alarm", buildAlarmPayload(incoming, nextMillis, KidAlarmService.isCurrentlyRinging))
        }
        sendHttpResponse(writer, 200, "OK", responseJson.toString())
    }

    private fun handleToggleAlarm(
        writer: PrintWriter,
        queryParams: Map<String, String>,
        bodyJson: JSONObject?
    ) {
        val existing = repository.getAlarmClockConfigSync()
        val newEnabled = parseToggleAlarmRequest(bodyJson, queryParams, existing.isEnabled)
        val updated = existing.copy(isEnabled = newEnabled)
        runBlocking {
            repository.updateAlarmClockConfig(updated)
        }
        val nextMillis = AlarmClockReceiver.scheduleOrCancel(context, updated)
        val responseJson = JSONObject().apply {
            put("status", "success")
            put("alarm", buildAlarmPayload(updated, nextMillis, KidAlarmService.isCurrentlyRinging))
        }
        sendHttpResponse(writer, 200, "OK", responseJson.toString())
    }

    private fun handleStopAlarm(writer: PrintWriter) {
        if (KidAlarmService.isCurrentlyRinging) {
            try {
                context.startService(KidAlarmService.createDismissIntent(context))
            } catch (e: Exception) {
                Log.w(TAG, "Failed stopping KidAlarmService over LAN", e)
            }
        }
        AlarmClockReceiver.cancelSnooze(context)
        val config = repository.getAlarmClockConfigSync()
        val nextMillis = if (config.isEnabled) config.getNextTriggerMillis() else -1L
        val responseJson = JSONObject().apply {
            put("status", "success")
            put("alarm", buildAlarmPayload(config, nextMillis, isRinging = false))
        }
        sendHttpResponse(writer, 200, "OK", responseJson.toString())
    }

    private fun handleToggleWifi(
        writer: PrintWriter,
        queryParams: Map<String, String>,
        bodyJson: JSONObject?
    ) {
        val (_, turnOn) = parseToggleWifiRequest(bodyJson, queryParams)
        val now = System.currentTimeMillis()

        val decision = runBlocking {
            val current = repository.bedtimeSchedule.first()
            val computed = BedtimeWifiPolicy.evaluateOnManualToggle(current, turnOn, now)
            BedtimeEnforcementStore.save(context, computed.updatedEnforcementState)
            repository.updateBedtimeSchedule(computed.updatedSchedule)
            computed
        }

        Log.i(TAG, "LocalHttpServer requestToggle: turnOn=$turnOn, blocked=${decision.updatedSchedule.isCurrentlyBlocked}")
        WifiAccessibilityHelperService.requestToggle(context, turnOn)

        val responseJson = JSONObject().apply {
            put("status", "success")
            put("isCurrentlyBlocked", decision.updatedSchedule.isCurrentlyBlocked)
            put("turnOn", turnOn)
        }
        sendHttpResponse(writer, 200, "OK", responseJson.toString())
    }

    private fun readLineFromStream(input: InputStream): String? {
        val sb = StringBuilder()
        var b = input.read()
        if (b == -1) return null
        while (b != -1) {
            if (b == '\n'.code) {
                if (sb.isNotEmpty() && sb.last() == '\r') {
                    sb.deleteCharAt(sb.length - 1)
                }
                return sb.toString()
            }
            sb.append(b.toChar())
            b = input.read()
        }
        return sb.toString()
    }

    private fun readBodyString(input: InputStream, contentLength: Int): String {
        if (contentLength <= 0) return ""
        if (contentLength > MAX_JSON_BODY_BYTES) {
            throw IllegalArgumentException("Payload too large: $contentLength bytes")
        }
        val bytes = ByteArray(contentLength)
        var totalRead = 0
        while (totalRead < contentLength) {
            val read = input.read(bytes, totalRead, contentLength - totalRead)
            if (read == -1) break
            totalRead += read
        }
        return String(bytes, 0, totalRead, Charsets.UTF_8)
    }

    private fun applyVolumeChange(stream: String, level: Int) {
        AudioPlaybackManager.applyVolumeChangeOnMainLooper(context, stream, level)
        scope.launch {
            val state = readCurrentVolumeState()
            repository.updateVolumeState(state)
        }
    }

    private fun setStreamVolume(audioManager: AudioManager, streamType: Int, level: Int) {
        AudioPlaybackManager.setStreamVolume(context, audioManager, streamType, level)
    }

    private fun readCurrentVolumeState(): VolumeState {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val isMuted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            audioManager.isStreamMute(AudioManager.STREAM_MUSIC) || audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0
        } else {
            audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0
        }
        return VolumeState(
            mediaVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC),
            ringtoneVolume = audioManager.getStreamVolume(AudioManager.STREAM_RING),
            alarmVolume = audioManager.getStreamVolume(AudioManager.STREAM_ALARM),
            maxMediaVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
            maxRingtoneVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_RING),
            maxAlarmVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM),
            isMuted = isMuted,
            isMusicActive = AudioPlaybackManager.isMusicActive(context)
        )
    }

    private fun handleToggleBlockApp(
        writer: PrintWriter,
        queryParams: Map<String, String>,
        bodyJson: JSONObject?,
        bodyString: String
    ) {
        try {
            val (targetPackage, isBlocked) = parseToggleBlockAppRequest(bodyJson, queryParams, bodyString)

            if (targetPackage.isBlank()) {
                val responseJson = JSONObject().apply {
                    put("status", "error")
                    put("message", "Missing 'package' parameter")
                }
                sendHttpResponse(writer, 400, "Bad Request", responseJson.toString())
                return
            }

            val manager = AppLimitsManager.getInstance(context)
            val prefs = context.getSharedPreferences(AppLimitsManager.PREFS_NAME, Context.MODE_PRIVATE)
            val updatedBlacklist = synchronized(manager) {
                manager.toggleAppBlacklist(targetPackage, isBlocked, prefs)
            }

            // Immediately check and intercept foreground app if currently running
            WifiAccessibilityHelperService.checkAndInterceptForeground(context)

            runBlocking {
                repository.syncFamilyTimeFromAppLimits(manager)
                FamilyBuddyWidget().updateAll(context)
            }

            val array = JSONArray()
            updatedBlacklist.forEach { array.put(it) }

            val responseJson = JSONObject().apply {
                put("status", "success")
                put("package", targetPackage)
                put("isBlocked", isBlocked)
                put("blacklistedPackages", array)
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error toggling app blacklist over LAN", e)
            sendHttpResponse(writer, 500, "Internal Server Error", "{\"status\":\"error\",\"message\":\"${e.message}\"}")
        }
    }

    private fun handleSetAppRules(
        writer: PrintWriter,
        queryParams: Map<String, String>,
        bodyJson: JSONObject?,
        bodyString: String
    ) {
        try {
            val rules = resolveSetAppRulesPayload(bodyJson, queryParams, bodyString)

            val manager = AppLimitsManager.getInstance(context)
            synchronized(manager) {
                WifiAccessibilityHelperService.updateAppRules(context, rules)
            }

            runBlocking {
                repository.syncFamilyTimeFromAppLimits(manager, clearWhenEmpty = true)
                FamilyBuddyWidget().updateAll(context)
            }

            val currentRules = manager.getRules()
            val responseJson = JSONObject().apply {
                put("status", "success")
                put("blacklistedCount", currentRules.blacklistedPackages.size)
                put("categoriesCount", currentRules.categories.size)
                put("bonusCount", currentRules.bonusMinutes.size)
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error setting app rules over LAN", e)
            sendHttpResponse(writer, 400, "Bad Request", "{\"status\":\"error\",\"message\":\"${e.message}\"}")
        }
    }

    private fun handleGetAppRules(writer: PrintWriter) {
        try {
            val manager = AppLimitsManager.getInstance(context)
            manager.checkMidnightReset()
            val rules = manager.getRules()
            val usage = manager.getAllCategoryUsageSeconds()
            val perAppUsage = manager.getAllPerAppUsageSeconds()
            val bonus = manager.getAllBonusMinutes()
            val globalDelta = manager.getGlobalTimeBankDeltaMinutes()

            val responseJson = JSONObject().apply {
                put("status", "success")
                put("rules", JSONObject(rules.toJson()))
                val usageObj = JSONObject()
                usage.forEach { (k, v) -> usageObj.put(k, v) }
                put("categoryUsageSeconds", usageObj)
                val perAppObj = JSONObject()
                perAppUsage.forEach { (k, v) -> perAppObj.put(k, v) }
                put("perAppUsageSeconds", perAppObj)
                val bonusObj = JSONObject()
                bonus.forEach { (k, v) -> bonusObj.put(k, v) }
                put("bonusMinutes", bonusObj)
                put("globalTimeBankDeltaMinutes", globalDelta)
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error getting app rules over LAN", e)
            sendHttpResponse(writer, 500, "Internal Server Error", "{\"status\":\"error\",\"message\":\"${e.message}\"}")
        }
    }

    private fun handleGetInstalledApps(writer: PrintWriter) {
        try {
            val apps = InstalledAppsManager.scanInstalledLauncherApps(context)
            val array = JSONArray()
            apps.forEach { app ->
                val obj = JSONObject()
                obj.put("packageName", app["packageName"])
                obj.put("label", app["label"])
                array.put(obj)
            }
            val responseJson = JSONObject().apply {
                put("status", "success")
                put("installedApps", array)
                put("count", apps.size)
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error getting installed apps over LAN", e)
            sendHttpResponse(writer, 500, "Internal Server Error", "{\"status\":\"error\",\"message\":\"${e.message}\"}")
        }
    }

    private fun handleAddBonusMinutes(
        writer: PrintWriter,
        queryParams: Map<String, String>,
        bodyJson: JSONObject?
    ) {
        try {
            val validation = validateAddBonusMinutesRequest(bodyJson, queryParams)
            if (!validation.isValid) {
                val errJson = JSONObject().apply {
                    put("status", "error")
                    put("message", validation.errorMessage ?: "Missing non-zero minutes")
                }
                sendHttpResponse(writer, 400, "Bad Request", errJson.toString())
                return
            }

            val manager = AppLimitsManager.getInstance(context)
            if (validation.isGlobal) {
                manager.adjustGlobalTimeBankDelta(validation.minutes)
            } else {
                WifiAccessibilityHelperService.addBonusMinutes(
                    context,
                    validation.categoryId,
                    validation.minutes
                )
            }
            runBlocking {
                repository.syncFamilyTimeFromAppLimits(manager)
                FamilyBuddyWidget().updateAll(context)
            }

            val responseJson = JSONObject().apply {
                put("status", "success")
                put("categoryId", validation.categoryId)
                put("addedMinutes", validation.minutes)
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error adding bonus minutes over LAN", e)
            sendHttpResponse(writer, 500, "Internal Server Error", "{\"status\":\"error\",\"message\":\"${e.message}\"}")
        }
    }

    private fun handleGetBedtimeAlertsConfig(writer: PrintWriter) {
        try {
            val manager = BedtimeAlertManager.getInstance(context)
            val suggested = BedtimeAlertManager.detectSuggestedAudioApps(context)
            manager.preseedAllowedPackagesIfEmpty(suggested.map { it.first })
            val config = manager.getConfig()
            val responseJson = buildBedtimeAlertsConfigResponse(
                config = config,
                isInWindow = manager.isInActiveAlertWindow(),
                snoozedUntilMillis = manager.getSnoozedUntilMillis(),
                suggestedAudioApps = suggested
            )
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error reading bedtime alerts config", e)
            val errJson = JSONObject().apply {
                put("status", "error")
                put("message", e.message ?: "Failed to read bedtime alerts config")
            }
            sendHttpResponse(writer, 500, "Internal Server Error", errJson.toString())
        }
    }

    private fun handleSetBedtimeAlertsConfig(writer: PrintWriter, bodyJson: JSONObject?) {
        try {
            if (bodyJson == null) {
                sendHttpResponse(
                    writer,
                    400,
                    "Bad Request",
                    "{\"status\":\"error\",\"message\":\"Missing JSON body\"}"
                )
                return
            }
            val configObj = bodyJson.optJSONObject("config") ?: bodyJson
            val manager = BedtimeAlertManager.getInstance(context)
            val saved = manager.updateConfig(
                newConfig = BedtimeAlertConfig.fromJson(configObj),
                markAllowlistEdited = true
            )
            val inWindow = manager.isInActiveAlertWindow()
            val responseJson = JSONObject().apply {
                put("status", "success")
                put("config", saved.toJson())
                put("isInWindow", inWindow)
                put("isCurrentlyInAlertWindow", inWindow)
                put("snoozedUntilMillis", manager.getSnoozedUntilMillis())
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error saving bedtime alerts config", e)
            val errJson = JSONObject().apply {
                put("status", "error")
                put("message", e.message ?: "Failed to save bedtime alerts config")
            }
            sendHttpResponse(writer, 500, "Internal Server Error", errJson.toString())
        }
    }

    private fun handleGetBedtimeAlertEvents(
        writer: PrintWriter,
        queryParams: Map<String, String>
    ) {
        try {
            val sinceMs = queryParams["since"]?.toLongOrNull() ?: 0L
            val markDelivered = queryParams["markDelivered"]
                ?.let { it.equals("true", ignoreCase = true) || it == "1" }
                ?: false
            val manager = BedtimeAlertManager.getInstance(context)
            val events = manager.getEventsSince(sinceMs, markDelivered = markDelivered)
            val responseJson = buildBedtimeAlertEventsResponse(
                events = events,
                latestEventTs = manager.getLatestEventTimestamp(),
                snoozedUntilMillis = manager.getSnoozedUntilMillis()
            )
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error reading bedtime alert events", e)
            val errJson = JSONObject().apply {
                put("status", "error")
                put("message", e.message ?: "Failed to read bedtime alert events")
            }
            sendHttpResponse(writer, 500, "Internal Server Error", errJson.toString())
        }
    }

    private fun handleSnoozeBedtimeAlerts(
        writer: PrintWriter,
        queryParams: Map<String, String>,
        bodyJson: JSONObject?
    ) {
        try {
            val minutes = parseBedtimeAlertSnoozeMinutes(bodyJson, queryParams)
            val manager = BedtimeAlertManager.getInstance(context)
            val snoozedUntil = manager.snooze(minutes)
            val responseJson = JSONObject().apply {
                put("status", "success")
                put("snoozedUntilMillis", snoozedUntil)
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error snoozing bedtime alerts", e)
            val errJson = JSONObject().apply {
                put("status", "error")
                put("message", e.message ?: "Failed to snooze bedtime alerts")
            }
            sendHttpResponse(writer, 500, "Internal Server Error", errJson.toString())
        }
    }

    private fun handleGetTamperPolicy(writer: PrintWriter) {
        try {
            val manager = ConnectivityTamperManager.getInstance(context)
            val responseJson = buildTamperPolicyResponse(
                policy = manager.getPolicy(),
                unacknowledgedCount = manager.getUnacknowledgedCount()
            )
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error reading tamper policy", e)
            val errJson = JSONObject().apply {
                put("status", "error")
                put("message", e.message ?: "Failed to read tamper policy")
            }
            sendHttpResponse(writer, 500, "Internal Server Error", errJson.toString())
        }
    }

    private fun handleSetTamperPolicy(writer: PrintWriter, bodyJson: JSONObject?) {
        try {
            if (bodyJson == null) {
                sendHttpResponse(
                    writer,
                    400,
                    "Bad Request",
                    "{\"status\":\"error\",\"message\":\"Missing JSON body\"}"
                )
                return
            }
            val manager = ConnectivityTamperManager.getInstance(context)
            val updated = parseTamperPolicyUpdate(bodyJson, manager.getPolicy())
            val saved = manager.updatePolicy(updated)
            val responseJson = buildTamperPolicyResponse(
                policy = saved,
                unacknowledgedCount = manager.getUnacknowledgedCount()
            )
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error saving tamper policy", e)
            val errJson = JSONObject().apply {
                put("status", "error")
                put("message", e.message ?: "Failed to save tamper policy")
            }
            sendHttpResponse(writer, 500, "Internal Server Error", errJson.toString())
        }
    }

    private fun handleGetTamperEvents(writer: PrintWriter) {
        try {
            val manager = ConnectivityTamperManager.getInstance(context)
            val responseJson = buildTamperEventsResponse(
                events = manager.getEvents(),
                unacknowledgedCount = manager.getUnacknowledgedCount(),
                latestEventTs = manager.getLatestUnacknowledgedEvent()?.timestampMillis ?: 0L
            )
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error reading tamper events", e)
            val errJson = JSONObject().apply {
                put("status", "error")
                put("message", e.message ?: "Failed to read tamper events")
            }
            sendHttpResponse(writer, 500, "Internal Server Error", errJson.toString())
        }
    }

    private fun handleAckTamperEvents(writer: PrintWriter, bodyJson: JSONObject?) {
        try {
            val (upToTimestamp, eventIds) = parseTamperAckRequest(bodyJson)
            val manager = ConnectivityTamperManager.getInstance(context)
            val ackedCount = manager.acknowledgeEvents(
                upToTimestamp = upToTimestamp,
                eventIds = eventIds
            )
            val responseJson = JSONObject().apply {
                put("status", "success")
                put("acknowledgedCount", ackedCount)
                put("unacknowledgedTamperCount", manager.getUnacknowledgedCount())
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error acknowledging tamper events", e)
            val errJson = JSONObject().apply {
                put("status", "error")
                put("message", e.message ?: "Failed to acknowledge tamper events")
            }
            sendHttpResponse(writer, 500, "Internal Server Error", errJson.toString())
        }
    }

    private fun handleGetPauseMode(writer: PrintWriter) {
        try {
            val manager = AppLimitsManager.getInstance(context)
            val state = manager.getPauseModeState()
            val responseJson = JSONObject().apply {
                put("status", "success")
                put("pauseMode", state.toJsonObject(manager.currentTimeMillis()))
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error reading pause mode state over LAN", e)
            sendHttpResponse(writer, 500, "Internal Server Error", "{\"status\":\"error\",\"message\":\"${e.message}\"}")
        }
    }

    private fun handleSetPauseMode(
        writer: PrintWriter,
        queryParams: Map<String, String>,
        bodyJson: JSONObject?
    ) {
        try {
            val params = parsePauseModeRequest(bodyJson, queryParams)
            val state = if (params.shouldClear) {
                WifiAccessibilityHelperService.resumePauseMode(context)
            } else {
                WifiAccessibilityHelperService.activatePauseMode(
                    context = context,
                    durationMinutes = params.durationMinutes,
                    label = params.label,
                    preset = params.preset,
                    allowLearningApps = params.allowLearningApps,
                    stopAudio = params.stopAudio
                )
            }
            val manager = AppLimitsManager.getInstance(context)
            val responseJson = JSONObject().apply {
                put("status", "success")
                put("pauseMode", state.toJsonObject(manager.currentTimeMillis()))
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error setting pause mode over LAN", e)
            sendHttpResponse(writer, 500, "Internal Server Error", "{\"status\":\"error\",\"message\":\"${e.message}\"}")
        }
    }

    private fun handleResumeMode(writer: PrintWriter) {
        try {
            val state = WifiAccessibilityHelperService.resumePauseMode(context)
            val manager = AppLimitsManager.getInstance(context)
            val responseJson = JSONObject().apply {
                put("status", "success")
                put("pauseMode", state.toJsonObject(manager.currentTimeMillis()))
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error resuming pause mode over LAN", e)
            sendHttpResponse(writer, 500, "Internal Server Error", "{\"status\":\"error\",\"message\":\"${e.message}\"}")
        }
    }

    private fun handleGetTimeBankState(writer: PrintWriter) {
        try {
            val today = TimeBankHelper.currentDateString()
            val (state, transactions) = runBlocking {
                repository.timeBankState.first() to repository.timeBankTransactions.first()
            }
            val txArray = JSONArray()
            transactions.forEach { txArray.put(it.toJsonObject()) }
            val responseJson = JSONObject().apply {
                put("status", "success")
                put("isEnabled", state.isEnabled)
                put("isChildVisible", state.isChildVisible)
                put("balance", state.balance)
                put("todayDeltaMinutes", state.effectiveTodayDelta(today))
                put("transactions", txArray)
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error reading Time Bank state", e)
            sendHttpResponse(writer, 500, "Internal Server Error", "{\"status\":\"error\",\"message\":\"${e.message}\"}")
        }
    }

    private fun handleTimeBankAdjust(
        writer: PrintWriter,
        queryParams: Map<String, String>,
        bodyJson: JSONObject?
    ) {
        try {
            val parsed = parseTimeBankAdjustRequest(
                bodyJson = bodyJson,
                queryParams = queryParams,
                defaultBonusDescription = context.getString(com.familylink.buddy.child.R.string.time_bank_default_bonus),
                defaultDeductDescription = context.getString(com.familylink.buddy.child.R.string.time_bank_default_deduct)
            )
            val amount = parsed.amount
            if (amount == 0) {
                sendHttpResponse(writer, 400, "Bad Request", "{\"status\":\"error\",\"message\":\"Missing or zero 'amount' parameter\"}")
                return
            }

            val description = parsed.description
            val emoji = parsed.emoji
            val categoryId = parsed.categoryId

            val manager = AppLimitsManager.getInstance(context)
            val (updatedState, updatedTransactions) = runBlocking {
                val res = repository.recordTimeBankAdjustment(
                    amount = amount,
                    description = description,
                    emoji = emoji,
                    categoryId = categoryId,
                    applyToTodayDelta = false
                )
                repository.syncFamilyTimeFromAppLimits(manager, fallbackDeltaAmount = 0)
                FamilyBuddyWidget().updateAll(context)
                res
            }

            if (amount > 0) {
                postCoinAwardNotification(context, amount, description, emoji, updatedState.balance)
                val intent = Intent(WidgetUpdateService.ACTION_COIN_AWARD).apply {
                    putExtra("amount", amount)
                    putExtra("description", description)
                    putExtra("emoji", emoji)
                    putExtra("balance", updatedState.balance)
                }
                context.sendBroadcast(intent)
            }

            val txArray = JSONArray()
            updatedTransactions.forEach { txArray.put(it.toJsonObject()) }
            val responseJson = JSONObject().apply {
                put("status", "success")
                put("balance", updatedState.balance)
                put("todayDeltaMinutes", updatedState.effectiveTodayDelta(TimeBankHelper.currentDateString()))
                put("amount", amount)
                put("transactions", txArray)
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error adjusting Time Bank over LAN", e)
            sendHttpResponse(writer, 500, "Internal Server Error", "{\"status\":\"error\",\"message\":\"${e.message}\"}")
        }
    }

    private fun handleTimeBankSettings(
        writer: PrintWriter,
        queryParams: Map<String, String>,
        bodyJson: JSONObject?
    ) {
        try {
            val current = runBlocking { repository.timeBankState.first() }
            val updated = parseTimeBankSettingsRequest(bodyJson, queryParams, current)
            runBlocking {
                repository.updateTimeBankState(updated)
                FamilyBuddyWidget().updateAll(context)
            }

            val responseJson = JSONObject().apply {
                put("status", "success")
                put("isEnabled", updated.isEnabled)
                put("isChildVisible", updated.isChildVisible)
                put("balance", updated.balance)
                put("todayDeltaMinutes", updated.effectiveTodayDelta(TimeBankHelper.currentDateString()))
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error updating Time Bank settings over LAN", e)
            sendHttpResponse(writer, 500, "Internal Server Error", "{\"status\":\"error\",\"message\":\"${e.message}\"}")
        }
    }

    private fun handleGetAppHistory(writer: PrintWriter, days: Int) {
        try {
            val now = System.currentTimeMillis()
            val startTime = now - (days * 24 * 60 * 60 * 1000L)
            val historyArray = JSONArray()

            val dbRecords = CommunicationDatabaseHelper.getInstance(context).getAppHistorySince(startTime, limit = 500)
            if (dbRecords.isNotEmpty()) {
                for (record in dbRecords) {
                    val item = JSONObject().apply {
                        put("packageName", record.packageName)
                        put("label", record.appLabel)
                        put("timestamp", record.timestamp)
                    }
                    historyArray.put(item)
                }
            } else {
                val usageStatsManager = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
                if (usageStatsManager != null) {
                    val events = usageStatsManager.queryEvents(startTime, now)
                    val event = UsageEvents.Event()
                    val pm = context.packageManager
                    val labelCache = HashMap<String, String>()

                    while (events != null && events.hasNextEvent()) {
                        events.getNextEvent(event)
                        if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                            val pkg = event.packageName ?: continue

                            // Filter out system UI, launchers, and allowed apps (Spotify, child app, settings, dialer)
                            if (pkg == "com.android.systemui" ||
                                WifiAccessibilityHelperService.isLauncherPackage(context, pkg) ||
                                InstalledAppsManager.isAllowedExcludedApp(context, pkg)) {
                                continue
                            }

                            val label = labelCache.getOrPut(pkg) {
                                try {
                                    val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
                                    } else {
                                        @Suppress("DEPRECATION")
                                        pm.getApplicationInfo(pkg, 0)
                                    }
                                    val l = pm.getApplicationLabel(appInfo).toString()
                                    if (l.isNotBlank()) l else pkg
                                } catch (e: Exception) {
                                    pkg
                                }
                            }

                            val item = JSONObject().apply {
                                put("packageName", pkg)
                                put("label", label)
                                put("timestamp", event.timeStamp)
                            }
                            historyArray.put(item)
                        }
                    }
                }
            }

            val responseJson = JSONObject().apply {
                put("status", "success")
                put("history", historyArray)
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error querying app history over LAN", e)
            sendHttpResponse(writer, 500, "Internal Server Error", "{\"status\":\"error\",\"message\":\"${e.message}\"}")
        }
    }

    private fun handleGetUsageTelemetry(writer: PrintWriter, queryParams: Map<String, String>) {
        try {
            val days = clampUsageTelemetryDays(queryParams["days"])
            val responseJson = UsageTelemetryManager.getInstance(context).buildTelemetryResponseJson(
                daysRequested = days,
                liveManager = AppLimitsManager.getInstance(context)
            )
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error handling GET /usage_telemetry", e)
            val errJson = JSONObject().apply {
                put("status", "error")
                put("message", e.message ?: "Failed to load usage telemetry")
            }
            sendHttpResponse(writer, 500, "Internal Server Error", errJson.toString())
        }
    }

    private fun handleStatus(writer: PrintWriter) {
        AudioPlaybackManager.refreshMediaInfo(context)
        val deviceId = repository.getDeviceIdSync()
        val deviceName = getDeviceName()
        val isMusicActive = AudioPlaybackManager.isMusicActive(context)
        val schedule = repository.getBedtimeScheduleSync()
        val alarm = repository.getAlarmClockConfigSync()
        val responseJson = JSONObject().apply {
            put("status", "online")
            put("deviceId", deviceId)
            put("deviceName", deviceName)
            put("version", BuildConfig.VERSION_NAME)
            put("hasParentPin", repository.isPinConfiguredSync())
            put("isMusicActive", isMusicActive)
            if (isMusicActive) {
                put("mediaTitle", AudioPlaybackManager.currentMediaTitle ?: "")
                put("mediaArtist", AudioPlaybackManager.currentMediaArtist ?: "")
                put("mediaPackage", AudioPlaybackManager.currentMediaPackage ?: "")
            }
            put("bedtimeEnabled", schedule.isEnabled)
            put("isBedtimeBlocked", schedule.isCurrentlyBlocked)
            put("alarmEnabled", alarm.isEnabled)
            put("alarmHour", alarm.hour)
            put("alarmMinute", alarm.minute)
            put("alarmRinging", KidAlarmService.isCurrentlyRinging)
            put("accessibilityConnected", WifiAccessibilityHelperService.instance != null)
            put("accessibilityConfigured", SetupGuideHelper.isAccessibilityServiceConfiguredInSettings(context))
            try {
                BatteryStatusHelper.read(context).appendTo(this)
            } catch (e: Exception) {
                Log.w(TAG, "Failed collecting battery status for /status", e)
                BatteryStatus().appendTo(this)
            }
            appendChatSummaryToStatusJson(this, CommunicationDatabaseHelper.getInstance(context))
            try {
                ProtectionHealthChecker.collect(context, repository).appendSummaryTo(this)
            } catch (e: Exception) {
                Log.w(TAG, "Failed collecting protection health for /status", e)
            }
            try {
                val limitsManager = AppLimitsManager.getInstance(context)
                limitsManager.getPauseModeState().appendSummaryTo(this, limitsManager.currentTimeMillis())
            } catch (e: Exception) {
                Log.w(TAG, "Failed collecting pause mode summary for /status", e)
            }
            try {
                ConnectivityTamperManager.getInstance(context).appendSummaryTo(this)
            } catch (e: Exception) {
                Log.w(TAG, "Failed collecting tamper summary for /status", e)
            }
        }
        sendHttpResponse(writer, 200, "OK", responseJson.toString())
    }

    private fun handleHealthStatus(writer: PrintWriter) {
        try {
            val report = ProtectionHealthChecker.collect(context, repository)
            sendHttpResponse(writer, 200, "OK", report.toJsonObject().toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error collecting protection health status", e)
            val errJson = JSONObject().apply {
                put("status", "error")
                put("message", e.message ?: "Failed to collect health status")
            }
            sendHttpResponse(writer, 500, "Internal Server Error", errJson.toString())
        }
    }

    private fun handleSetPin(
        writer: PrintWriter,
        queryParams: Map<String, String>,
        bodyJson: JSONObject?
    ) {
        val pin = parseSetPinValue(bodyJson, queryParams)
        val validation = validateSetPin(pin)
        when (validation.outcome) {
            SetPinOutcome.CLEAR -> {
                scope.launch {
                    repository.setParentPin(null)
                }
                val responseJson = JSONObject().apply {
                    put("status", "success")
                    put("message", validation.message)
                    put("hasParentPin", false)
                }
                sendHttpResponse(writer, validation.httpStatus, validation.httpStatusText, responseJson.toString())
            }
            SetPinOutcome.SET -> {
                scope.launch {
                    repository.setParentPin(validation.pin)
                }
                val responseJson = JSONObject().apply {
                    put("status", "success")
                    put("message", validation.message)
                    put("hasParentPin", true)
                }
                sendHttpResponse(writer, validation.httpStatus, validation.httpStatusText, responseJson.toString())
            }
            SetPinOutcome.INVALID -> {
                val responseJson = JSONObject().apply {
                    put("status", "error")
                    put("message", validation.message)
                }
                sendHttpResponse(writer, validation.httpStatus, validation.httpStatusText, responseJson.toString())
            }
        }
    }

    private fun handlePair(
        writer: PrintWriter,
        method: String,
        clientIp: String,
        incomingAuthToken: String?,
        queryParams: Map<String, String>,
        bodyJson: JSONObject?
    ) {
        if (!pairRateLimiter.allowAttempt(clientIp)) {
            Log.w(TAG, "Rate limit exceeded on /pair")
            val errJson = JSONObject().apply {
                put("status", "error")
                put("error", "Too Many Requests")
                put("message", "Too many pairing attempts; try again later")
            }
            sendHttpResponse(writer, 429, "Too Many Requests", errJson.toString())
            return
        }

        val deviceId = repository.getDeviceIdSync()
        val deviceName = getDeviceName()
        val storedToken = repository.getOrCreateDeviceTokenSync()
        val storedPairingCode = repository.getOrCreatePairingCodeSync()
        val effectiveAuthToken = incomingAuthToken
            ?: bodyJson?.optString("currentToken")?.takeIf { it.isNotBlank() }
        val requestedToken = bodyJson?.optString("token")?.takeIf { it.isNotBlank() }
            ?: queryParams["token"]?.takeIf { it.isNotBlank() }
        val providedPairingCode = bodyJson?.optString("pairingCode")?.takeIf { it.isNotBlank() }
            ?: queryParams["pairingCode"]?.takeIf { it.isNotBlank() }

        val decision = evaluatePairRequest(
            method = method,
            storedToken = storedToken,
            storedPairingCode = storedPairingCode,
            incomingAuthToken = effectiveAuthToken,
            requestedToken = requestedToken,
            providedPairingCode = providedPairingCode
        )

        if (decision.httpStatus !in 200..299) {
            val errJson = JSONObject().apply {
                put("status", "error")
                put("error", decision.httpStatusText)
                put("message", decision.errorMessage ?: "Pairing request rejected")
            }
            sendHttpResponse(writer, decision.httpStatus, decision.httpStatusText, errJson.toString())
            return
        }

        val tokenToUse = if (!decision.newTokenToPersist.isNullOrBlank()) {
            runBlocking {
                repository.updateDeviceToken(decision.newTokenToPersist)
            }
            decision.newTokenToPersist
        } else {
            storedToken
        }

        val responseJson = JSONObject().apply {
            put("status", if (method.equals("GET", ignoreCase = true)) "ready" else "paired")
            put("deviceId", deviceId)
            put("deviceName", deviceName)
            if (decision.includeToken && tokenToUse.isNotBlank()) {
                put("token", tokenToUse)
            }
        }
        sendHttpResponse(writer, decision.httpStatus, decision.httpStatusText, responseJson.toString())
    }

    private fun handleGetCallLogs(writer: PrintWriter, queryParams: Map<String, String>) {
        try {
            val since = queryParams["since"]?.toLongOrNull() ?: 0L
            val limit = clampLogsLimit(queryParams["limit"], defaultVal = 100, maxVal = 500)

            if (CallLogManager.hasCallLogPermission(context)) {
                CallLogManager.syncCallLogs(context, since, limit)
            }

            val calls = CommunicationDatabaseHelper.getInstance(context).getCallsSince(since, limit)
            val responseJson = JSONObject().apply {
                put("status", "success")
                put("calls", calls.toJsonArray())
                put("count", calls.size)
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error handling getCallLogs: ${e.message}", e)
            sendHttpResponse(writer, 500, "Internal Server Error", "{\"status\":\"error\",\"message\":\"${e.message}\"}")
        }
    }

    private fun handleGetChatLogs(writer: PrintWriter, queryParams: Map<String, String>) {
        try {
            val since = queryParams["since"]?.toLongOrNull() ?: 0L
            val pkg = queryParams["package"]?.takeIf { it.isNotBlank() }
            val limit = clampLogsLimit(queryParams["limit"], defaultVal = 200, maxVal = 500)

            val chats = CommunicationDatabaseHelper.getInstance(context).getChatsSince(since, pkg, limit)
            val responseJson = JSONObject().apply {
                put("status", "success")
                put("chats", chats.toJsonArray())
                put("count", chats.size)
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error handling getChatLogs: ${e.message}", e)
            sendHttpResponse(writer, 500, "Internal Server Error", "{\"status\":\"error\",\"message\":\"${e.message}\"}")
        }
    }

    private fun handleClearCommunicationHistory(writer: PrintWriter) {
        try {
            CommunicationDatabaseHelper.getInstance(context).clearAll()
            val responseJson = JSONObject().apply {
                put("status", "success")
                put("message", "Communication history cleared")
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error clearing communication history: ${e.message}", e)
            sendHttpResponse(writer, 500, "Internal Server Error", "{\"status\":\"error\",\"message\":\"${e.message}\"}")
        }
    }

    private fun parseOptionalJsonBody(rawInput: InputStream, contentLength: Int): JSONObject? {
        val bodyString = readBodyString(rawInput, contentLength)
        return try {
            if (bodyString.isNotBlank()) JSONObject(bodyString) else null
        } catch (_: Exception) {
            null
        }
    }

    private fun handleCommsEventsSse(client: Socket) {
        try {
            client.tcpNoDelay = true
            val out = BufferedWriter(OutputStreamWriter(client.getOutputStream(), Charsets.UTF_8))
            out.write(buildSseResponseHeaders(currentAllowedOrigin.get()))
            out.flush()

            val dbHelper = CommunicationDatabaseHelper.getInstance(context)
            val bedtimeAlertManager = BedtimeAlertManager.getInstance(context)
            val tamperManager = ConnectivityTamperManager.getInstance(context)

            fun currentEventPayload(): String {
                val unread = dbHelper.getUnreadCountForViewer("parent")
                val latestChild = dbHelper.getLatestMessageFromSender("child")
                val json = buildChatSummaryJson(
                    unreadCount = unread,
                    latestChildMsg = latestChild,
                    parentLastReadTs = dbHelper.getLastReadTimestamp("parent"),
                    childLastReadTs = dbHelper.getLastReadTimestamp("child"),
                    parentLastDeliveredTs = dbHelper.getLastDeliveredTimestamp("parent"),
                    childLastDeliveredTs = dbHelper.getLastDeliveredTimestamp("child")
                )
                try {
                    bedtimeAlertManager.appendSummaryTo(json)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed collecting bedtime alert summary for SSE", e)
                }
                try {
                    tamperManager.appendSummaryTo(json)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed collecting tamper summary for SSE", e)
                }
                return json.toString()
            }

            fun currentTamperPayloadIfPending(): Pair<Long, String>? {
                return try {
                    val json = JSONObject()
                    tamperManager.appendSummaryTo(json)
                    val ts = json.optLong("latestTamperEventTs", 0L)
                    if (ts > 0L) ts to json.toString() else null
                } catch (e: Exception) {
                    Log.w(TAG, "Failed building tamper_alert SSE payload", e)
                    null
                }
            }

            runBlocking {
                val updates = Channel<Unit>(Channel.CONFLATED)
                val collectorJob = launch(Dispatchers.IO) {
                    dbHelper.familyMessagesUpdatedFlow.collect {
                        updates.trySend(Unit)
                    }
                }
                val bedtimeAlertCollectorJob = launch(Dispatchers.IO) {
                    bedtimeAlertManager.alertsUpdatedFlow.collect {
                        updates.trySend(Unit)
                    }
                }
                val tamperCollectorJob = launch(Dispatchers.IO) {
                    tamperManager.tamperUpdatedFlow.collect {
                        updates.trySend(Unit)
                    }
                }
                val stopWatcherJob = launch(Dispatchers.IO) {
                    isRunningFlow.first { !it }
                    updates.close()
                }
                try {
                    var lastSentPayload = currentEventPayload()
                    out.write(formatSseEvent("chat_update", lastSentPayload))
                    var lastSentTamperPayload = ""
                    currentTamperPayloadIfPending()?.let { (_, tamperJson) ->
                        out.write(formatSseEvent("tamper_alert", tamperJson))
                        lastSentTamperPayload = tamperJson
                    }
                    out.flush()

                    while (isRunning && !client.isClosed) {
                        val signal = withTimeoutOrNull(SSE_KEEPALIVE_INTERVAL_MS) {
                            updates.receiveCatching()
                        }
                        if (!isRunning || client.isClosed) break
                        if (signal == null) {
                            out.write(SSE_KEEPALIVE_COMMENT)
                            out.flush()
                        } else if (signal.isClosed) {
                            break
                        } else {
                            val nextPayload = currentEventPayload()
                            var flushed = false
                            if (nextPayload != lastSentPayload) {
                                out.write(formatSseEvent("chat_update", nextPayload))
                                lastSentPayload = nextPayload
                                flushed = true
                            }
                            val tamperPending = currentTamperPayloadIfPending()
                            if (tamperPending != null && tamperPending.second != lastSentTamperPayload) {
                                out.write(formatSseEvent("tamper_alert", tamperPending.second))
                                lastSentTamperPayload = tamperPending.second
                                flushed = true
                            } else if (tamperPending == null) {
                                lastSentTamperPayload = ""
                            }
                            if (flushed) {
                                out.flush()
                            }
                        }
                    }
                } finally {
                    collectorJob.cancel()
                    bedtimeAlertCollectorJob.cancel()
                    tamperCollectorJob.cancel()
                    stopWatcherJob.cancel()
                    updates.close()
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "SSE /comms/events client closed: ${e.message}")
        }
    }

    private fun handleGetFamilyMessages(writer: PrintWriter, queryParams: Map<String, String>) {
        try {
            val limit = clampLogsLimit(queryParams["limit"], defaultVal = 200, maxVal = 500)
            val dbHelper = CommunicationDatabaseHelper.getInstance(context)
            val responseJson = buildFamilyMessagesListResponse(
                dbHelper = dbHelper,
                limit = limit,
                viewerParam = queryParams["viewer"],
                pruneBeforeQuery = true
            )
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error handling GET /comms/messages: ${e.message}", e)
            sendHttpResponse(writer, 500, "Internal Server Error", "{\"status\":\"error\",\"message\":\"${e.message}\"}")
        }
    }

    private fun handlePostFamilyMessages(writer: PrintWriter, bodyJson: JSONObject?) {
        try {
            val validation = validateAndBuildFamilyMessage(bodyJson)
            val message = validation.message
            if (message == null) {
                val errJson = JSONObject().apply {
                    put("status", "error")
                    put("message", validation.errorMessage ?: "Invalid family message payload")
                }
                sendHttpResponse(writer, validation.httpStatus, validation.httpStatusText, errJson.toString())
                return
            }

            val audioBytes = validation.decodedAudioBytes
            if (message.type == "voice" && audioBytes != null) {
                val audioFile = WalkieTalkieAudioManager.getAudioFile(context, message.id)
                FileOutputStream(audioFile).use { out ->
                    out.write(audioBytes)
                    out.flush()
                }
            }

            val dbHelper = CommunicationDatabaseHelper.getInstance(context)
            val storedMessage = dbHelper.insertFamilyMessageMonotonic(message)
            dbHelper.pruneOldFamilyMessages()

            if (storedMessage.sender == "parent") {
                // HTTP 200 proves delivery of the parent message to the child tablet.
                dbHelper.markFamilyMessagesDelivered("child", storedMessage.timestamp)
                if (CommsActivity.isForegroundActive) {
                    dbHelper.markFamilyMessagesRead("child", storedMessage.timestamp)
                    playIncomingChatChime(context)
                } else {
                    postIncomingFamilyMessageNotification(context, storedMessage)
                    scope.launch {
                        try {
                            FamilyBuddyWidget().updateAll(context.applicationContext)
                        } catch (t: Throwable) {
                            Log.w(TAG, "Failed updating widget on incoming chat message", t)
                        }
                    }
                }
            }

            val responseJson = JSONObject().apply {
                put("status", "success")
                put("message", storedMessage.toJson())
                put("childLastDeliveredTs", dbHelper.getLastDeliveredTimestamp("child"))
                put("childLastReadTs", dbHelper.getLastReadTimestamp("child"))
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error handling POST /comms/messages: ${e.message}", e)
            sendHttpResponse(writer, 500, "Internal Server Error", "{\"status\":\"error\",\"message\":\"${e.message}\"}")
        }
    }

    private fun handleEditFamilyMessage(
        writer: PrintWriter,
        queryParams: Map<String, String>,
        bodyJson: JSONObject?
    ) {
        try {
            val dbHelper = CommunicationDatabaseHelper.getInstance(context)
            val result = validateAndEditFamilyMessage(dbHelper, bodyJson, queryParams)
            val updated = result.updatedMessage
            if (updated == null) {
                val errJson = JSONObject().apply {
                    put("status", "error")
                    put("message", result.errorMessage ?: "Cannot edit message")
                }
                sendHttpResponse(writer, result.httpStatus, result.httpStatusText, errJson.toString())
                return
            }
            val responseJson = JSONObject().apply {
                put("status", "success")
                put("message", updated.toJson())
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error handling edit family message: ${e.message}", e)
            sendHttpResponse(writer, 500, "Internal Server Error", "{\"status\":\"error\",\"message\":\"${e.message}\"}")
        }
    }

    private fun handleReactFamilyMessage(
        writer: PrintWriter,
        queryParams: Map<String, String>,
        bodyJson: JSONObject?
    ) {
        try {
            val dbHelper = CommunicationDatabaseHelper.getInstance(context)
            val result = validateAndToggleFamilyReaction(dbHelper, bodyJson, queryParams)
            val updated = result.updatedMessage
            if (updated == null) {
                val errJson = JSONObject().apply {
                    put("status", "error")
                    put("message", result.errorMessage ?: "Cannot update reaction")
                }
                sendHttpResponse(writer, result.httpStatus, result.httpStatusText, errJson.toString())
                return
            }
            val responseJson = JSONObject().apply {
                put("status", "success")
                put("message", updated.toJson())
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error handling react family message: ${e.message}", e)
            sendHttpResponse(writer, 500, "Internal Server Error", "{\"status\":\"error\",\"message\":\"${e.message}\"}")
        }
    }

    private fun handleMarkFamilyMessagesRead(
        writer: PrintWriter,
        queryParams: Map<String, String>,
        bodyJson: JSONObject?
    ) {
        try {
            val dbHelper = CommunicationDatabaseHelper.getInstance(context)
            val result = validateAndMarkFamilyMessagesRead(dbHelper, bodyJson, queryParams)
            val viewer = result.viewer
            if (viewer == null) {
                val errJson = JSONObject().apply {
                    put("status", "error")
                    put("message", result.errorMessage ?: "Invalid read request")
                }
                sendHttpResponse(writer, result.httpStatus, result.httpStatusText, errJson.toString())
                return
            }
            if (viewer == "child") {
                try {
                    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    manager?.cancel(FAMILY_CHAT_NOTIFICATION_ID)
                } catch (_: Throwable) {}
                scope.launch {
                    try {
                        FamilyBuddyWidget().updateAll(context.applicationContext)
                    } catch (t: Throwable) {
                        Log.w(TAG, "Failed updating widget after marking child messages read", t)
                    }
                }
            }
            val responseJson = JSONObject().apply {
                put("status", "success")
                put("viewer", viewer)
                put("lastReadTs", result.timestamp)
                put("lastDeliveredTs", result.lastDeliveredTs)
                put("unreadCount", result.unreadCount)
                appendReceiptCursorFieldsFromDb(this, dbHelper)
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error handling mark family messages read: ${e.message}", e)
            sendHttpResponse(writer, 500, "Internal Server Error", "{\"status\":\"error\",\"message\":\"${e.message}\"}")
        }
    }

    private fun handleMarkFamilyMessagesDelivered(
        writer: PrintWriter,
        queryParams: Map<String, String>,
        bodyJson: JSONObject?
    ) {
        try {
            val dbHelper = CommunicationDatabaseHelper.getInstance(context)
            val result = validateAndMarkFamilyMessagesDelivered(dbHelper, bodyJson, queryParams)
            val viewer = result.viewer
            if (viewer == null) {
                val errJson = JSONObject().apply {
                    put("status", "error")
                    put("message", result.errorMessage ?: "Invalid delivered request")
                }
                sendHttpResponse(writer, result.httpStatus, result.httpStatusText, errJson.toString())
                return
            }
            val responseJson = JSONObject().apply {
                put("status", "success")
                put("viewer", viewer)
                put("lastDeliveredTs", result.lastDeliveredTs)
                put("lastReadTs", result.lastReadTs)
                appendReceiptCursorFieldsFromDb(this, dbHelper)
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error handling mark family messages delivered: ${e.message}", e)
            sendHttpResponse(writer, 500, "Internal Server Error", "{\"status\":\"error\",\"message\":\"${e.message}\"}")
        }
    }

    private fun handleGetFamilyMessageAudio(writer: PrintWriter, queryParams: Map<String, String>) {
        try {
            val rawId = queryParams["id"]?.trim().orEmpty()
            if (rawId.isBlank()) {
                sendHttpResponse(writer, 400, "Bad Request", "{\"status\":\"error\",\"message\":\"Missing message id\"}")
                return
            }
            val dbHelper = CommunicationDatabaseHelper.getInstance(context)
            val message = dbHelper.getFamilyMessageById(rawId)
            if (message == null || message.type != "voice" || message.audioFileName.isBlank()) {
                sendHttpResponse(writer, 404, "Not Found", "{\"status\":\"error\",\"message\":\"Voice message audio not found\"}")
                return
            }
            val audioDir = WalkieTalkieAudioManager.getAudioDir(context)
            val audioFile = File(audioDir, message.audioFileName)
            if (!audioFile.canonicalPath.startsWith(audioDir.canonicalPath) || !audioFile.exists()) {
                sendHttpResponse(writer, 404, "Not Found", "{\"status\":\"error\",\"message\":\"Audio file missing on disk\"}")
                return
            }
            val bytes = audioFile.readBytes()
            val encoded = java.util.Base64.getEncoder().encodeToString(bytes)
            val responseJson = JSONObject().apply {
                put("status", "success")
                put("id", message.id)
                put("mimeType", "audio/mp4")
                put("audioBase64", encoded)
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error handling GET /comms/messages/audio: ${e.message}", e)
            sendHttpResponse(writer, 500, "Internal Server Error", "{\"status\":\"error\",\"message\":\"${e.message}\"}")
        }
    }

    private fun handleDeleteFamilyMessage(
        writer: PrintWriter,
        queryParams: Map<String, String>,
        bodyJson: JSONObject?
    ) {
        try {
            val id = parseStringParam(bodyJson, queryParams, "id", "")
            val requester = parseStringParam(bodyJson, queryParams, "requester", "")
            val dbHelper = CommunicationDatabaseHelper.getInstance(context)
            val validation = validateDeleteFamilyMessage(dbHelper, id, requester)
            val existing = validation.existing
            if (existing == null) {
                val errJson = JSONObject().apply {
                    put("status", "error")
                    put("message", validation.errorMessage ?: "Cannot delete message")
                }
                sendHttpResponse(writer, validation.httpStatus, validation.httpStatusText, errJson.toString())
                return
            }

            if (existing.audioFileName.isNotBlank()) {
                try {
                    val audioDir = WalkieTalkieAudioManager.getAudioDir(context)
                    val audioFile = File(audioDir, existing.audioFileName)
                    if (audioFile.canonicalPath.startsWith(audioDir.canonicalPath) && audioFile.exists()) {
                        audioFile.delete()
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "Failed deleting audio file for ${existing.id}", t)
                }
            }

            dbHelper.deleteFamilyMessage(existing.id)
            val responseJson = JSONObject().apply {
                put("status", "success")
                put("deletedId", existing.id)
            }
            sendHttpResponse(writer, 200, "OK", responseJson.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error handling delete family message: ${e.message}", e)
            sendHttpResponse(writer, 500, "Internal Server Error", "{\"status\":\"error\",\"message\":\"${e.message}\"}")
        }
    }

    private fun postIncomingFamilyMessageNotification(context: Context, message: FamilyChatMessage) {
        try {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            ensureFamilyChatNotificationChannel(context)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val hasPermission = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!hasPermission) {
                    Log.w(TAG, "Skipping Family Chat notification: POST_NOTIFICATIONS not granted")
                    return
                }
            }

            val mainIntent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            val openIntent = Intent(context, CommsActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            val pendingIntent = TaskStackBuilder.create(context).run {
                addNextIntent(mainIntent)
                addNextIntent(openIntent)
                getPendingIntent(
                    FAMILY_CHAT_NOTIFICATION_ID,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }

            val formatNotificationText: (FamilyChatMessage) -> String = { msg ->
                if (msg.type == "voice") {
                    context.getString(
                        R.string.comms_notif_voice_body,
                        WalkieTalkieAudioManager.formatDurationMs(msg.durationMs)
                    )
                } else {
                    msg.text
                }
            }

            val parentTitle = context.getString(R.string.comms_notif_title_parent)
            val mePerson = Person.Builder()
                .setName(context.getString(R.string.comms_sender_you))
                .setKey("child")
                .build()
            val parentPerson = Person.Builder()
                .setName(parentTitle)
                .setKey("parent")
                .build()
            val unreadMessages = CommunicationDatabaseHelper.getInstance(context)
                .getRecentUnreadMessagesForViewer("child", limit = 6)
                .ifEmpty { listOf(message) }
            val messagingStyle = NotificationCompat.MessagingStyle(mePerson)
            unreadMessages.forEach { msg ->
                messagingStyle.addMessage(formatNotificationText(msg), msg.timestamp, parentPerson)
            }
            val contentText = formatNotificationText(message)

            val notification = NotificationCompat.Builder(context, FAMILY_CHAT_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.sym_action_chat)
                .setContentTitle(parentTitle)
                .setContentText(contentText)
                .setStyle(messagingStyle)
                .setWhen(message.timestamp)
                .setShowWhen(true)
                .setOnlyAlertOnce(false)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            manager.notify(FAMILY_CHAT_NOTIFICATION_ID, notification)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed posting incoming Family Chat notification", t)
        }
    }

    private fun postCoinAwardNotification(
        context: Context,
        amount: Int,
        description: String,
        emoji: String,
        newBalance: Int
    ) {
        if (amount <= 0) return
        try {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            ensureTimeCoinNotificationChannel(context)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val hasPermission = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!hasPermission) {
                    Log.w(TAG, "Skipping Time Coin notification: POST_NOTIFICATIONS not granted")
                    return
                }
            }

            val launchIntent = CoinCelebrationActivity.createLaunchIntent(
                context = context,
                amount = amount,
                description = description,
                emoji = emoji,
                newBalance = newBalance
            )
            val pendingIntent = PendingIntent.getActivity(
                context,
                TIME_COIN_NOTIFICATION_ID,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val title = context.getString(R.string.time_coin_notif_title, amount)
            val contentText = formatCoinNotificationText(
                amount = amount,
                description = description,
                emoji = emoji,
                newBalance = newBalance,
                bodyWithReasonFormat = context.getString(R.string.time_coin_notif_body_with_reason),
                bodySimpleFormat = context.getString(R.string.time_coin_notif_body_simple)
            )

            val notification = NotificationCompat.Builder(context, TIME_COIN_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.btn_star_big_on)
                .setContentTitle(title)
                .setContentText(contentText)
                .setStyle(NotificationCompat.BigTextStyle().bigText(contentText))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            manager.notify(TIME_COIN_NOTIFICATION_ID, notification)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed posting Time Coin award notification", t)
        }
    }

    private fun playIncomingChatChime(context: Context) {
        triggerIncomingChatVibration(context)
        val playedRingtone = try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val ringtone = if (uri != null) RingtoneManager.getRingtone(context, uri) else null
            if (ringtone != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    ringtone.audioAttributes = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                }
                ringtone.play()
                true
            } else {
                false
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed playing incoming chat ringtone", t)
            false
        }
        if (!playedRingtone) {
            playIncomingChatToneFallback(context)
        }
    }

    private fun playIncomingChatToneFallback(context: Context) {
        Thread {
            var toneGenerator: ToneGenerator? = null
            try {
                toneGenerator = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
                toneGenerator.startTone(ToneGenerator.TONE_PROP_BEEP, 180)
                Thread.sleep(200L)
            } catch (t: Throwable) {
                Log.w(TAG, "ToneGenerator fallback failed, using synthesized chime", t)
                CoinSoundPlayer.playCoinSound(context)
            } finally {
                runCatching { toneGenerator?.release() }
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun triggerIncomingChatVibration(context: Context) {
        try {
            val pattern = longArrayOf(0L, 120L, 80L, 120L)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator?.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                @Suppress("DEPRECATION")
                val v = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                v?.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                @Suppress("DEPRECATION")
                val v = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                @Suppress("DEPRECATION")
                v?.vibrate(pattern, -1)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed triggering gentle chat vibration", t)
        }
    }

    private fun getDeviceName(): String {
        return try {
            Settings.Global.getString(context.contentResolver, "device_name")
                ?: Settings.Secure.getString(context.contentResolver, "bluetooth_name")
                ?: Build.MODEL
        } catch (e: Exception) {
            Build.MODEL
        } ?: context.getString(R.string.default_child_device_name)
    }

    private fun sendHttpResponse(
        writer: PrintWriter,
        statusCode: Int,
        statusText: String,
        body: String,
        allowedOrigin: String? = currentAllowedOrigin.get()
    ) {
        writer.println("HTTP/1.1 $statusCode $statusText")
        writer.println("Content-Type: application/json")
        writer.println("Content-Length: ${body.toByteArray(Charsets.UTF_8).size}")
        if (allowedOrigin != null) {
            writer.println("Access-Control-Allow-Origin: $allowedOrigin")
            writer.println("Vary: Origin")
            writer.println("Access-Control-Allow-Methods: GET, POST, OPTIONS, PUT, DELETE")
            writer.println("Access-Control-Allow-Headers: X-Buddy-Token, Authorization, Content-Type, Accept, Origin")
            writer.println("Access-Control-Max-Age: 86400")
        }
        writer.println()
        writer.print(body)
        writer.flush()
    }
}
