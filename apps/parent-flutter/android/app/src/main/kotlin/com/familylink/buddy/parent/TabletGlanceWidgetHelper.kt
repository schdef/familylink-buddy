package com.familylink.buddy.parent

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import androidx.core.content.ContextCompat
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Shared persistence, bitmap downscaling, LAN HTTP refresh/capture, and Flutter
 * MethodChannel bridge for the native Android 4x2 Tablet Glance home-screen widget.
 */
class TabletGlanceWidgetHelper(context: Context) {

    private val appContext: Context = context.applicationContext

    data class WidgetSnapshot(
        val deviceId: String = "",
        val deviceName: String = "",
        val ip: String? = null,
        val port: Int = DEFAULT_PORT,
        val token: String = "",
        val isOnline: Boolean = false,
        val isBedtime: Boolean = false,
        val batteryLevel: Int = UNKNOWN_BATTERY,
        val isCharging: Boolean = false,
        val isMusicActive: Boolean = false,
        val mediaTitle: String? = null,
        val updatedAtMillis: Long = 0L,
        val screenshotUpdatedAtMillis: Long = 0L
    ) {
        val isPaired: Boolean
            get() = deviceId.isNotBlank() || (!ip.isNullOrBlank() && token.isNotBlank())
    }

    companion object {
        private const val TAG = "TabletGlanceWidget"

        const val CHANNEL_NAME = "com.familylink.buddy.parent/widget"
        const val PREFS_NAME = "parent_glance_widget_prefs"
        const val SCREENSHOT_FILE_NAME = "widget_latest_screenshot.jpg"
        const val MAX_SCREENSHOT_EDGE_PX = 480
        const val JPEG_QUALITY = 80
        const val EXTRA_OPEN_DEVICE_ID = "open_device_id"
        const val DEFAULT_PORT = 8085
        const val UNKNOWN_BATTERY = -1

        private const val CONNECT_TIMEOUT_MS = 2000
        private const val READ_TIMEOUT_MS = 4000
        private const val SCREENSHOT_READ_TIMEOUT_MS = 7000
        private const val MAX_SCREENSHOT_BYTES = 15 * 1024 * 1024
        private const val MAX_JSON_BYTES = 16 * 1024 * 1024

        private const val KEY_DEVICE_ID = "deviceId"
        private const val KEY_DEVICE_NAME = "deviceName"
        private const val KEY_IP = "ip"
        private const val KEY_PORT = "port"
        private const val KEY_TOKEN = "token"
        private const val KEY_IS_ONLINE = "isOnline"
        private const val KEY_IS_BEDTIME = "isBedtime"
        private const val KEY_BATTERY_LEVEL = "batteryLevel"
        private const val KEY_IS_CHARGING = "isCharging"
        private const val KEY_IS_MUSIC_ACTIVE = "isMusicActive"
        private const val KEY_MEDIA_TITLE = "mediaTitle"
        private const val KEY_UPDATED_AT_MILLIS = "updatedAtMillis"
        private const val KEY_SCREENSHOT_UPDATED_AT_MILLIS = "screenshotUpdatedAtMillis"

        private val prefsLock = Any()
        private val fileLock = Any()
        private val mainHandler = Handler(Looper.getMainLooper())
        private val backgroundExecutor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "TabletGlanceWidgetWorker").apply { isDaemon = true }
        }

        fun runAsync(task: () -> Unit): Boolean {
            return try {
                backgroundExecutor.execute(task)
                true
            } catch (e: RejectedExecutionException) {
                Log.w(TAG, "Background task rejected", e)
                false
            }
        }

        fun loadSnapshot(context: Context): WidgetSnapshot {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            synchronized(prefsLock) {
                val rawBattery = prefs.getInt(KEY_BATTERY_LEVEL, UNKNOWN_BATTERY)
                val rawPort = prefs.getInt(KEY_PORT, DEFAULT_PORT)
                return WidgetSnapshot(
                    deviceId = prefs.getString(KEY_DEVICE_ID, "")?.trim().orEmpty(),
                    deviceName = prefs.getString(KEY_DEVICE_NAME, "")?.trim().orEmpty(),
                    ip = prefs.getString(KEY_IP, null)?.trim()?.takeIf { it.isNotEmpty() },
                    port = if (rawPort in 1..65535) rawPort else DEFAULT_PORT,
                    token = prefs.getString(KEY_TOKEN, "")?.trim().orEmpty(),
                    isOnline = prefs.getBoolean(KEY_IS_ONLINE, false),
                    isBedtime = prefs.getBoolean(KEY_IS_BEDTIME, false),
                    batteryLevel = if (rawBattery in 0..100) rawBattery else UNKNOWN_BATTERY,
                    isCharging = prefs.getBoolean(KEY_IS_CHARGING, false),
                    isMusicActive = prefs.getBoolean(KEY_IS_MUSIC_ACTIVE, false),
                    mediaTitle = prefs.getString(KEY_MEDIA_TITLE, null)?.trim()?.takeIf { it.isNotEmpty() },
                    updatedAtMillis = prefs.getLong(KEY_UPDATED_AT_MILLIS, 0L),
                    screenshotUpdatedAtMillis = prefs.getLong(KEY_SCREENSHOT_UPDATED_AT_MILLIS, 0L)
                )
            }
        }

        fun refreshAllWidgets(context: Context) {
            val appCtx = context.applicationContext
            val manager = AppWidgetManager.getInstance(appCtx) ?: return
            val componentName = ComponentName(appCtx, TabletGlanceWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(componentName)
            if (ids != null && ids.isNotEmpty()) {
                val snapshot = loadSnapshot(appCtx)
                val bitmap = loadScreenshotBitmap(appCtx)
                for (id in ids) {
                    TabletGlanceWidgetProvider.updateSingleWidget(appCtx, manager, id, snapshot, bitmap)
                }
            }
        }

        fun saveDownscaledScreenshot(context: Context, imageBytes: ByteArray): Boolean {
            if (imageBytes.isEmpty() || imageBytes.size > MAX_SCREENSHOT_BYTES) {
                return false
            }
            var decoded: Bitmap? = null
            var scaled: Bitmap? = null
            val targetFile = File(context.applicationContext.filesDir, SCREENSHOT_FILE_NAME)
            val tempFile = File(context.applicationContext.filesDir, "$SCREENSHOT_FILE_NAME.tmp")
            return try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    return false
                }

                val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, MAX_SCREENSHOT_EDGE_PX)
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                decoded = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, decodeOpts)
                    ?: return false

                val maxDim = max(decoded.width, decoded.height)
                val bitmapToSave = if (maxDim > MAX_SCREENSHOT_EDGE_PX) {
                    val ratio = MAX_SCREENSHOT_EDGE_PX.toFloat() / maxDim.toFloat()
                    val targetWidth = max(1, (decoded.width * ratio).roundToInt())
                    val targetHeight = max(1, (decoded.height * ratio).roundToInt())
                    scaled = Bitmap.createScaledBitmap(decoded, targetWidth, targetHeight, true)
                    scaled
                } else {
                    decoded
                }

                synchronized(fileLock) {
                    if (tempFile.exists()) {
                        tempFile.delete()
                    }
                    FileOutputStream(tempFile).use { out ->
                        val compressed = bitmapToSave.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                        if (!compressed) {
                            return false
                        }
                        out.flush()
                        try {
                            out.fd.sync()
                        } catch (_: Exception) {
                            // Best-effort sync only.
                        }
                    }
                    if (!tempFile.renameTo(targetFile)) {
                        if (targetFile.exists()) {
                            targetFile.delete()
                        }
                        if (!tempFile.renameTo(targetFile)) {
                            tempFile.copyTo(targetFile, overwrite = true)
                            tempFile.delete()
                        }
                    }
                }
                true
            } catch (e: OutOfMemoryError) {
                Log.w(TAG, "OOM while downscaling widget screenshot", e)
                tempFile.delete()
                false
            } catch (e: Exception) {
                Log.w(TAG, "Failed to save widget screenshot", e)
                tempFile.delete()
                false
            } finally {
                if (scaled != null && scaled !== decoded) {
                    scaled.recycle()
                }
                decoded?.recycle()
            }
        }

        fun loadScreenshotBitmap(context: Context): Bitmap? {
            val file = File(context.applicationContext.filesDir, SCREENSHOT_FILE_NAME)
            synchronized(fileLock) {
                if (!file.exists() || file.length() <= 0L) return null
                return try {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.absolutePath, bounds)
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

                    val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, MAX_SCREENSHOT_EDGE_PX)
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sampleSize
                        // RGB_565 halves Binder transaction memory for opaque JPEG thumbnails.
                        inPreferredConfig = Bitmap.Config.RGB_565
                    }
                    BitmapFactory.decodeFile(file.absolutePath, opts)
                } catch (e: OutOfMemoryError) {
                    Log.w(TAG, "OOM while loading widget screenshot", e)
                    null
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to load widget screenshot", e)
                    null
                }
            }
        }

        private fun deleteScreenshotFile(context: Context) {
            val file = File(context.applicationContext.filesDir, SCREENSHOT_FILE_NAME)
            synchronized(fileLock) {
                try {
                    if (file.exists()) {
                        file.delete()
                    }
                } catch (_: Exception) {
                }
            }
        }

        fun decodeBase64Image(rawBase64: String?): ByteArray? {
            if (rawBase64.isNullOrBlank()) return null
            val trimmed = rawBase64.trim()
            val payload = if (trimmed.startsWith("data:", ignoreCase = true)) {
                val commaIdx = trimmed.indexOf(',')
                if (commaIdx <= 0 || commaIdx >= trimmed.length - 1) return null
                val header = trimmed.substring(0, commaIdx)
                if (!header.contains(";base64", ignoreCase = true)) return null
                trimmed.substring(commaIdx + 1)
            } else {
                trimmed
            }
            return try {
                val bytes = Base64.decode(payload, Base64.DEFAULT)
                if (bytes.isEmpty()) null else bytes
            } catch (_: IllegalArgumentException) {
                null
            }
        }

        fun fetchAndUpdateFromChild(context: Context) {
            val appCtx = context.applicationContext
            val snapshot = loadSnapshot(appCtx)
            val ip = snapshot.ip
            if (ip.isNullOrBlank() || snapshot.token.isBlank()) {
                refreshAllWidgets(appCtx)
                return
            }

            val baseUrl = buildBaseUrl(ip, snapshot.port)
            val statusJson = httpGetJson("$baseUrl/status", snapshot.token)
            if (statusJson == null) {
                markOffline(appCtx)
                refreshAllWidgets(appCtx)
                return
            }

            var isBedtime = statusJson.optBoolean(
                "isBedtimeBlocked",
                statusJson.optBoolean(
                    "isBedtime",
                    statusJson.optBoolean(
                        "bedtimeActive",
                        statusJson.optBoolean("bedtime", snapshot.isBedtime)
                    )
                )
            )
            var batteryLevel = extractBatteryLevel(statusJson) ?: snapshot.batteryLevel
            var isCharging = if (statusJson.has("isCharging") && !statusJson.isNull("isCharging")) {
                statusJson.optBoolean("isCharging", snapshot.isCharging)
            } else {
                snapshot.isCharging
            }
            var isMusicActive = snapshot.isMusicActive
            var mediaTitle = snapshot.mediaTitle

            val reportJson = httpGetJson("$baseUrl/volume_report", snapshot.token)
            if (reportJson != null) {
                if (reportJson.has("isBedtimeBlocked") || reportJson.has("isBedtime") || reportJson.has("bedtimeActive") || reportJson.has("bedtime")) {
                    isBedtime = reportJson.optBoolean(
                        "isBedtimeBlocked",
                        reportJson.optBoolean(
                            "isBedtime",
                            reportJson.optBoolean(
                                "bedtimeActive",
                                reportJson.optBoolean("bedtime", isBedtime)
                            )
                        )
                    )
                }
                extractBatteryLevel(reportJson)?.let { batteryLevel = it }
                if (reportJson.has("isCharging") && !reportJson.isNull("isCharging")) {
                    isCharging = reportJson.optBoolean("isCharging", isCharging)
                }
                if (reportJson.has("isMusicActive") || reportJson.has("musicActive")) {
                    isMusicActive = reportJson.optBoolean(
                        "isMusicActive",
                        reportJson.optBoolean("musicActive", false)
                    )
                }
                if (reportJson.has("mediaTitle")) {
                    mediaTitle = optNullableString(reportJson, "mediaTitle")
                }
                if (!isMusicActive) {
                    mediaTitle = null
                }
            }

            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            synchronized(prefsLock) {
                prefs.edit()
                    .putBoolean(KEY_IS_ONLINE, true)
                    .putBoolean(KEY_IS_BEDTIME, isBedtime)
                    .putInt(KEY_BATTERY_LEVEL, if (batteryLevel in 0..100) batteryLevel else UNKNOWN_BATTERY)
                    .putBoolean(KEY_IS_CHARGING, if (batteryLevel in 0..100) isCharging else false)
                    .putBoolean(KEY_IS_MUSIC_ACTIVE, isMusicActive)
                    .putString(KEY_MEDIA_TITLE, mediaTitle)
                    .putLong(KEY_UPDATED_AT_MILLIS, System.currentTimeMillis())
                    .apply()
            }
            refreshAllWidgets(appCtx)
        }

        fun captureScreenshotFromChild(context: Context) {
            val appCtx = context.applicationContext
            val snapshot = loadSnapshot(appCtx)
            val ip = snapshot.ip
            if (ip.isNullOrBlank() || snapshot.token.isBlank()) {
                refreshAllWidgets(appCtx)
                return
            }

            val url = "${buildBaseUrl(ip, snapshot.port)}/take_screenshot"
            val imageBytes = httpGetScreenshotBytes(url, snapshot.token)
            if (imageBytes == null) {
                markOffline(appCtx)
                refreshAllWidgets(appCtx)
                return
            }

            val saved = saveDownscaledScreenshot(appCtx, imageBytes)
            val now = System.currentTimeMillis()
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            synchronized(prefsLock) {
                val editor = prefs.edit()
                    .putBoolean(KEY_IS_ONLINE, true)
                    .putLong(KEY_UPDATED_AT_MILLIS, now)
                if (saved) {
                    editor.putLong(KEY_SCREENSHOT_UPDATED_AT_MILLIS, now)
                }
                editor.apply()
            }
            refreshAllWidgets(appCtx)
        }

        fun formatBatteryLabel(batteryLevel: Int, isCharging: Boolean, context: Context): String {
            if (batteryLevel !in 0..100) {
                return context.getString(R.string.widget_glance_battery_unknown)
            }
            return if (isCharging) {
                context.getString(R.string.widget_glance_battery_charging, batteryLevel)
            } else {
                "$batteryLevel%"
            }
        }

        fun resolveBatteryColor(context: Context, batteryLevel: Int): Int {
            val colorRes = when {
                batteryLevel > 40 -> R.color.widget_glance_battery_high
                batteryLevel in 20..40 -> R.color.widget_glance_battery_medium
                batteryLevel in 0..19 -> R.color.widget_glance_battery_low
                else -> R.color.widget_glance_text_muted
            }
            return ContextCompat.getColor(context, colorRes)
        }

        fun formatTimeHm(timestampMillis: Long): String {
            if (timestampMillis <= 0L) return ""
            return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestampMillis))
        }

        private fun markOffline(context: Context) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            synchronized(prefsLock) {
                // Preserve cached battery, screenshot, and last successful update timestamp.
                prefs.edit()
                    .putBoolean(KEY_IS_ONLINE, false)
                    .apply()
            }
        }

        private fun buildBaseUrl(rawHost: String, port: Int): String {
            val safePort = if (port in 1..65535) port else DEFAULT_PORT
            val cleaned = rawHost.trim()
                .removePrefix("http://")
                .removePrefix("https://")
                .trimEnd('/')
            val formattedHost = if (cleaned.contains(':') && !cleaned.startsWith("[")) {
                "[$cleaned]"
            } else {
                cleaned
            }
            return "http://$formattedHost:$safePort"
        }

        private fun httpGetJson(urlString: String, token: String): JSONObject? {
            var conn: HttpURLConnection? = null
            return try {
                conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    useCaches = false
                    setRequestProperty("X-Buddy-Token", token)
                    setRequestProperty("Accept", "application/json")
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    return null
                }
                val bytes = readBounded(conn.inputStream, MAX_JSON_BYTES) ?: return null
                JSONObject(bytes.toString(Charsets.UTF_8))
            } catch (e: Exception) {
                Log.w(TAG, "Widget GET failed for $urlString: ${e.message}")
                null
            } finally {
                conn?.disconnect()
            }
        }

        private fun httpGetScreenshotBytes(urlString: String, token: String): ByteArray? {
            var conn: HttpURLConnection? = null
            return try {
                conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = SCREENSHOT_READ_TIMEOUT_MS
                    useCaches = false
                    setRequestProperty("X-Buddy-Token", token)
                    setRequestProperty("Accept", "image/*, application/json")
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    return null
                }
                val contentType = conn.contentType?.lowercase(Locale.US).orEmpty()
                val rawBytes = readBounded(conn.inputStream, MAX_SCREENSHOT_BYTES) ?: return null
                if (contentType.startsWith("image/")) {
                    return rawBytes
                }

                // Parse JSON body variants: base64Image (Child Android), imageBase64, screenshot, or image.
                val bodyText = rawBytes.toString(Charsets.UTF_8).trim()
                if (bodyText.startsWith("{")) {
                    val json = JSONObject(bodyText)
                    val encoded = optNullableString(json, "base64Image")
                        ?: optNullableString(json, "imageBase64")
                        ?: optNullableString(json, "screenshot")
                        ?: optNullableString(json, "image")
                    return decodeBase64Image(encoded)
                }

                // Fallback when Content-Type header is omitted for raw JPEG/PNG/WebP bytes.
                if (looksLikeImageMagic(rawBytes)) rawBytes else null
            } catch (e: Exception) {
                Log.w(TAG, "Widget screenshot capture failed: ${e.message}")
                null
            } finally {
                conn?.disconnect()
            }
        }

        private fun looksLikeImageMagic(bytes: ByteArray): Boolean {
            if (bytes.size < 4) return false
            val isJpeg = bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
            val isPng = bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
                bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
            val isWebp = bytes.size >= 12 &&
                bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
                bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
                bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
                bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
            return isJpeg || isPng || isWebp
        }

        private fun readBounded(input: InputStream, maxBytes: Int): ByteArray? {
            return input.use { stream ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = stream.read(buf)
                    if (read == -1) break
                    total += read
                    if (total > maxBytes) {
                        return null
                    }
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
        }

        private fun extractBatteryLevel(json: JSONObject): Int? {
            if (!json.has("batteryLevel") || json.isNull("batteryLevel")) return null
            val value = json.optInt("batteryLevel", UNKNOWN_BATTERY)
            return if (value in 0..100) value else UNKNOWN_BATTERY
        }

        private fun optNullableString(json: JSONObject, key: String): String? {
            if (!json.has(key) || json.isNull(key)) return null
            return json.optString(key, "").trim().takeIf { it.isNotEmpty() }
        }

        private fun calculateInSampleSize(width: Int, height: Int, maxEdge: Int): Int {
            var inSampleSize = 1
            var halfW = width / 2
            var halfH = height / 2
            while (max(halfW / inSampleSize, halfH / inSampleSize) >= maxEdge) {
                inSampleSize *= 2
            }
            return inSampleSize.coerceAtLeast(1)
        }
    }

    fun handleMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "updateStatus" -> handleUpdateStatus(call, result)
            "updateScreenshot" -> handleUpdateScreenshot(call, result)
            "refreshWidgets" -> {
                refreshAllWidgets(appContext)
                result.success(true)
            }
            else -> result.notImplemented()
        }
    }

    private fun handleUpdateStatus(call: MethodCall, result: MethodChannel.Result) {
        val deviceId = call.argument<String>("deviceId")?.trim().orEmpty()
        val deviceName = call.argument<String>("deviceName")?.trim().orEmpty()
        val ip = call.argument<String>("ip")?.trim()?.takeIf { it.isNotEmpty() }
        val rawPort = call.argument<Number>("port")?.toInt() ?: DEFAULT_PORT
        val port = if (rawPort in 1..65535) rawPort else DEFAULT_PORT
        val token = call.argument<String>("token")?.trim().orEmpty()
        val isOnline = call.argument<Boolean>("isOnline") ?: false
        val isBedtime = call.argument<Boolean>("isBedtime") ?: false
        val rawBattery = call.argument<Number>("batteryLevel")?.toInt() ?: UNKNOWN_BATTERY
        val batteryLevel = if (rawBattery in 0..100) rawBattery else UNKNOWN_BATTERY
        val isCharging = if (batteryLevel in 0..100) {
            call.argument<Boolean>("isCharging") ?: false
        } else {
            false
        }
        val isMusicActive = call.argument<Boolean>("isMusicActive") ?: false
        val mediaTitle = call.argument<String>("mediaTitle")?.trim()?.takeIf { it.isNotEmpty() }
        val rawUpdatedAt = call.argument<Number>("updatedAtMillis")?.toLong() ?: 0L
        val updatedAtMillis = if (rawUpdatedAt > 0L) rawUpdatedAt else System.currentTimeMillis()

        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        var deviceChanged = false
        synchronized(prefsLock) {
            val previousDeviceId = prefs.getString(KEY_DEVICE_ID, "")?.trim().orEmpty()
            deviceChanged = previousDeviceId.isNotEmpty() && deviceId.isNotEmpty() && previousDeviceId != deviceId
            val editor = prefs.edit()
                .putString(KEY_DEVICE_ID, deviceId)
                .putString(KEY_DEVICE_NAME, deviceName)
                .putString(KEY_IP, ip)
                .putInt(KEY_PORT, port)
                .putString(KEY_TOKEN, token)
                .putBoolean(KEY_IS_ONLINE, isOnline)
                .putBoolean(KEY_IS_BEDTIME, isBedtime)
                .putInt(KEY_BATTERY_LEVEL, batteryLevel)
                .putBoolean(KEY_IS_CHARGING, isCharging)
                .putBoolean(KEY_IS_MUSIC_ACTIVE, isMusicActive)
                .putString(KEY_MEDIA_TITLE, if (isMusicActive) mediaTitle else null)
                .putLong(KEY_UPDATED_AT_MILLIS, updatedAtMillis)
            if (deviceChanged) {
                editor.putLong(KEY_SCREENSHOT_UPDATED_AT_MILLIS, 0L)
            }
            editor.apply()
        }
        if (deviceChanged) {
            deleteScreenshotFile(appContext)
        }
        refreshAllWidgets(appContext)
        result.success(true)
    }

    private fun handleUpdateScreenshot(call: MethodCall, result: MethodChannel.Result) {
        val deviceId = call.argument<String>("deviceId")?.trim().orEmpty()
        val deviceName = call.argument<String>("deviceName")?.trim()?.takeIf { it.isNotEmpty() }
        val imageBase64 = call.argument<String>("imageBase64")
        val rawCapturedAt = call.argument<Number>("capturedAtMillis")?.toLong() ?: 0L
        val capturedAtMillis = if (rawCapturedAt > 0L) rawCapturedAt else System.currentTimeMillis()

        val queued = runAsync {
            val bytes = decodeBase64Image(imageBase64)
            val saved = if (bytes != null) saveDownscaledScreenshot(appContext, bytes) else false
            if (saved) {
                val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                synchronized(prefsLock) {
                    val editor = prefs.edit()
                        .putLong(KEY_SCREENSHOT_UPDATED_AT_MILLIS, capturedAtMillis)
                    if (deviceId.isNotEmpty() && prefs.getString(KEY_DEVICE_ID, "").isNullOrBlank()) {
                        editor.putString(KEY_DEVICE_ID, deviceId)
                    }
                    if (deviceName != null) {
                        editor.putString(KEY_DEVICE_NAME, deviceName)
                    }
                    editor.apply()
                }
                refreshAllWidgets(appContext)
            }
            mainHandler.post {
                result.success(saved)
            }
        }
        if (!queued) {
            result.success(false)
        }
    }

    fun destroy() {
        // Shared daemon executor stays alive for AppWidgetProvider broadcasts.
    }
}
