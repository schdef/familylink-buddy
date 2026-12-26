package com.familylink.buddy.parent

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Base64
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import org.json.JSONArray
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
 * Shared persistence, multi-device bindings, bitmap downscaling, LAN HTTP actions,
 * haptic/toast feedback, and Flutter MethodChannel bridge for all native Android
 * parent home-screen widgets (4x2 Glance, 1x1 Quick Silence, 4x1 Quick Action Bar).
 */
class TabletGlanceWidgetHelper(context: Context) {

    private val appContext: Context = context.applicationContext

    enum class CommandType(val path: String) {
        STOP_AUDIO("/stop_audio"),
        LOCK_SCREEN("/lock_screen"),
        ADD_BONUS_15("/add_bonus_minutes?minutes=15")
    }

    data class ScreenTimeDisplay(
        val usedMinutes: Int,
        val totalMinutes: Int,
        val percent: Int,
        val label: String,
        val usedLabel: String,
        val totalLabel: String
    )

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
        val sharedPoolTotalMinutes: Int = UNKNOWN_POOL,
        val sharedPoolRemainingMinutes: Int = UNKNOWN_POOL,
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
        const val EXTRA_OPEN_SCREEN = "open_screen"
        const val EXTRA_TARGET_DEVICE_ID = "extra_widget_target_device_id"
        const val DEFAULT_PORT = 8085
        const val UNKNOWN_BATTERY = -1
        const val UNKNOWN_POOL = -1

        private const val CONNECT_TIMEOUT_MS = 2000
        private const val READ_TIMEOUT_MS = 4000
        private const val COMMAND_READ_TIMEOUT_MS = 5000
        private const val SCREENSHOT_READ_TIMEOUT_MS = 7000
        private const val MAX_SCREENSHOT_BYTES = 15 * 1024 * 1024
        private const val MAX_JSON_BYTES = 16 * 1024 * 1024
        private const val HAPTIC_DURATION_MS = 35L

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
        private const val KEY_SHARED_POOL_TOTAL = "sharedPoolTotalMinutes"
        private const val KEY_SHARED_POOL_REMAINING = "sharedPoolRemainingMinutes"
        private const val KEY_UPDATED_AT_MILLIS = "updatedAtMillis"
        private const val KEY_SCREENSHOT_UPDATED_AT_MILLIS = "screenshotUpdatedAtMillis"
        private const val KEY_PAIRED_DEVICES_JSON = "paired_devices_json"
        private const val KEY_WIDGET_DEVICE_PREFIX = "widget_device_"

        private val SAFE_FILE_CHARS = Regex("[^a-zA-Z0-9._-]")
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

        fun showToast(context: Context, message: String) {
            val appCtx = context.applicationContext
            mainHandler.post {
                try {
                    Toast.makeText(appCtx, message, Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to show widget toast", e)
                }
            }
        }

        @Suppress("DEPRECATION")
        fun triggerHaptic(context: Context) {
            val appCtx = context.applicationContext
            try {
                val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val vm = appCtx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                    vm?.defaultVibrator
                } else {
                    appCtx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                }
                if (vibrator != null && vibrator.hasVibrator()) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        vibrator.vibrate(
                            VibrationEffect.createOneShot(
                                HAPTIC_DURATION_MS,
                                VibrationEffect.DEFAULT_AMPLITUDE
                            )
                        )
                    } else {
                        vibrator.vibrate(HAPTIC_DURATION_MS)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Haptic feedback failed", e)
            }
        }

        fun loadSnapshot(context: Context): WidgetSnapshot {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            synchronized(prefsLock) {
                return readPrimarySnapshotLocked(prefs)
            }
        }

        fun loadPairedDevices(context: Context): List<WidgetSnapshot> {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            synchronized(prefsLock) {
                val list = readPairedDevicesLocked(prefs)
                if (list.isNotEmpty()) {
                    return list
                }
                val primary = readPrimarySnapshotLocked(prefs)
                return if (primary.isPaired) listOf(primary) else emptyList()
            }
        }

        fun bindWidgetToDevice(context: Context, appWidgetId: Int, deviceId: String) {
            if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            synchronized(prefsLock) {
                prefs.edit()
                    .putString("$KEY_WIDGET_DEVICE_PREFIX$appWidgetId", deviceId.trim())
                    .apply()
            }
        }

        fun getBoundDeviceId(context: Context, appWidgetId: Int): String? {
            if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return null
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            synchronized(prefsLock) {
                return prefs.getString("$KEY_WIDGET_DEVICE_PREFIX$appWidgetId", null)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
            }
        }

        fun removeWidgetBinding(context: Context, appWidgetId: Int) {
            if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            synchronized(prefsLock) {
                prefs.edit().remove("$KEY_WIDGET_DEVICE_PREFIX$appWidgetId").apply()
            }
        }

        fun getSnapshotForWidget(context: Context, appWidgetId: Int): WidgetSnapshot {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            synchronized(prefsLock) {
                val boundId = prefs.getString("$KEY_WIDGET_DEVICE_PREFIX$appWidgetId", null)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                val paired = readPairedDevicesLocked(prefs)
                val primary = readPrimarySnapshotLocked(prefs)
                if (boundId != null) {
                    paired.firstOrNull { it.deviceId == boundId }?.let { return it }
                    if (primary.deviceId == boundId) return primary
                }
                if (primary.isPaired) return primary
                return paired.firstOrNull() ?: WidgetSnapshot()
            }
        }

        fun getSnapshotForDevice(context: Context, deviceId: String?): WidgetSnapshot? {
            val targetId = deviceId?.trim().orEmpty()
            if (targetId.isEmpty()) return null
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            synchronized(prefsLock) {
                val paired = readPairedDevicesLocked(prefs)
                paired.firstOrNull { it.deviceId == targetId }?.let { return it }
                val primary = readPrimarySnapshotLocked(prefs)
                if (primary.deviceId == targetId) return primary
                return null
            }
        }

        private fun readPrimarySnapshotLocked(prefs: SharedPreferences): WidgetSnapshot {
            val rawBattery = prefs.getInt(KEY_BATTERY_LEVEL, UNKNOWN_BATTERY)
            val rawPort = prefs.getInt(KEY_PORT, DEFAULT_PORT)
            val rawPoolTotal = prefs.getInt(KEY_SHARED_POOL_TOTAL, UNKNOWN_POOL)
            val rawPoolRemaining = prefs.getInt(KEY_SHARED_POOL_REMAINING, UNKNOWN_POOL)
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
                sharedPoolTotalMinutes = if (rawPoolTotal >= 0) rawPoolTotal else UNKNOWN_POOL,
                sharedPoolRemainingMinutes = if (rawPoolRemaining >= 0) rawPoolRemaining else UNKNOWN_POOL,
                updatedAtMillis = prefs.getLong(KEY_UPDATED_AT_MILLIS, 0L),
                screenshotUpdatedAtMillis = prefs.getLong(KEY_SCREENSHOT_UPDATED_AT_MILLIS, 0L)
            )
        }

        private fun writePrimarySnapshotLocked(editor: SharedPreferences.Editor, snapshot: WidgetSnapshot) {
            editor
                .putString(KEY_DEVICE_ID, snapshot.deviceId)
                .putString(KEY_DEVICE_NAME, snapshot.deviceName)
                .putString(KEY_IP, snapshot.ip)
                .putInt(KEY_PORT, if (snapshot.port in 1..65535) snapshot.port else DEFAULT_PORT)
                .putString(KEY_TOKEN, snapshot.token)
                .putBoolean(KEY_IS_ONLINE, snapshot.isOnline)
                .putBoolean(KEY_IS_BEDTIME, snapshot.isBedtime)
                .putInt(
                    KEY_BATTERY_LEVEL,
                    if (snapshot.batteryLevel in 0..100) snapshot.batteryLevel else UNKNOWN_BATTERY
                )
                .putBoolean(
                    KEY_IS_CHARGING,
                    if (snapshot.batteryLevel in 0..100) snapshot.isCharging else false
                )
                .putBoolean(KEY_IS_MUSIC_ACTIVE, snapshot.isMusicActive)
                .putString(KEY_MEDIA_TITLE, if (snapshot.isMusicActive) snapshot.mediaTitle else null)
                .putInt(
                    KEY_SHARED_POOL_TOTAL,
                    if (snapshot.sharedPoolTotalMinutes >= 0) snapshot.sharedPoolTotalMinutes else UNKNOWN_POOL
                )
                .putInt(
                    KEY_SHARED_POOL_REMAINING,
                    if (snapshot.sharedPoolRemainingMinutes >= 0) snapshot.sharedPoolRemainingMinutes else UNKNOWN_POOL
                )
                .putLong(KEY_UPDATED_AT_MILLIS, snapshot.updatedAtMillis)
                .putLong(KEY_SCREENSHOT_UPDATED_AT_MILLIS, snapshot.screenshotUpdatedAtMillis)
        }

        private fun readPairedDevicesLocked(prefs: SharedPreferences): List<WidgetSnapshot> {
            val raw = prefs.getString(KEY_PAIRED_DEVICES_JSON, null)?.trim()
            if (raw.isNullOrEmpty()) return emptyList()
            return try {
                val array = JSONArray(raw)
                val out = mutableListOf<WidgetSnapshot>()
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val deviceId = obj.optString(KEY_DEVICE_ID, "").trim()
                    val deviceName = obj.optString(KEY_DEVICE_NAME, "").trim()
                    val ip = optNullableString(obj, KEY_IP)
                    val rawPort = obj.optInt(KEY_PORT, DEFAULT_PORT)
                    val token = obj.optString(KEY_TOKEN, "").trim()
                    val rawBattery = obj.optInt(KEY_BATTERY_LEVEL, UNKNOWN_BATTERY)
                    val battery = if (rawBattery in 0..100) rawBattery else UNKNOWN_BATTERY
                    val isMusicActive = obj.optBoolean(KEY_IS_MUSIC_ACTIVE, false)
                    val rawPoolTotal = obj.optInt(KEY_SHARED_POOL_TOTAL, UNKNOWN_POOL)
                    val rawPoolRem = obj.optInt(KEY_SHARED_POOL_REMAINING, UNKNOWN_POOL)
                    val snap = WidgetSnapshot(
                        deviceId = deviceId,
                        deviceName = deviceName,
                        ip = ip,
                        port = if (rawPort in 1..65535) rawPort else DEFAULT_PORT,
                        token = token,
                        isOnline = obj.optBoolean(KEY_IS_ONLINE, false),
                        isBedtime = obj.optBoolean(KEY_IS_BEDTIME, false),
                        batteryLevel = battery,
                        isCharging = if (battery in 0..100) obj.optBoolean(KEY_IS_CHARGING, false) else false,
                        isMusicActive = isMusicActive,
                        mediaTitle = if (isMusicActive) optNullableString(obj, KEY_MEDIA_TITLE) else null,
                        sharedPoolTotalMinutes = if (rawPoolTotal >= 0) rawPoolTotal else UNKNOWN_POOL,
                        sharedPoolRemainingMinutes = if (rawPoolRem >= 0) rawPoolRem else UNKNOWN_POOL,
                        updatedAtMillis = obj.optLong(KEY_UPDATED_AT_MILLIS, 0L),
                        screenshotUpdatedAtMillis = obj.optLong(KEY_SCREENSHOT_UPDATED_AT_MILLIS, 0L)
                    )
                    if (snap.isPaired) {
                        out.add(snap)
                    }
                }
                out
            } catch (e: Exception) {
                Log.w(TAG, "Failed to parse paired_devices_json", e)
                emptyList()
            }
        }

        private fun writePairedDevicesLocked(editor: SharedPreferences.Editor, devices: List<WidgetSnapshot>) {
            val array = JSONArray()
            for (d in devices) {
                array.put(
                    JSONObject().apply {
                        put(KEY_DEVICE_ID, d.deviceId)
                        put(KEY_DEVICE_NAME, d.deviceName)
                        put(KEY_IP, d.ip ?: JSONObject.NULL)
                        put(KEY_PORT, if (d.port in 1..65535) d.port else DEFAULT_PORT)
                        put(KEY_TOKEN, d.token)
                        put(KEY_IS_ONLINE, d.isOnline)
                        put(KEY_IS_BEDTIME, d.isBedtime)
                        put(KEY_BATTERY_LEVEL, if (d.batteryLevel in 0..100) d.batteryLevel else UNKNOWN_BATTERY)
                        put(KEY_IS_CHARGING, if (d.batteryLevel in 0..100) d.isCharging else false)
                        put(KEY_IS_MUSIC_ACTIVE, d.isMusicActive)
                        put(KEY_MEDIA_TITLE, if (d.isMusicActive) (d.mediaTitle ?: JSONObject.NULL) else JSONObject.NULL)
                        put(KEY_SHARED_POOL_TOTAL, if (d.sharedPoolTotalMinutes >= 0) d.sharedPoolTotalMinutes else UNKNOWN_POOL)
                        put(KEY_SHARED_POOL_REMAINING, if (d.sharedPoolRemainingMinutes >= 0) d.sharedPoolRemainingMinutes else UNKNOWN_POOL)
                        put(KEY_UPDATED_AT_MILLIS, d.updatedAtMillis)
                        put(KEY_SCREENSHOT_UPDATED_AT_MILLIS, d.screenshotUpdatedAtMillis)
                    }
                )
            }
            editor.putString(KEY_PAIRED_DEVICES_JSON, array.toString())
        }

        private fun upsertDeviceSnapshotLocked(
            prefs: SharedPreferences,
            editor: SharedPreferences.Editor,
            snapshot: WidgetSnapshot
        ) {
            if (!snapshot.isPaired) return
            val existing = readPairedDevicesLocked(prefs).toMutableList()
            val matchKey = snapshot.deviceId
            val idx = if (matchKey.isNotEmpty()) {
                existing.indexOfFirst { it.deviceId == matchKey }
            } else {
                existing.indexOfFirst { it.ip == snapshot.ip && it.token == snapshot.token }
            }
            if (idx >= 0) {
                existing[idx] = snapshot
            } else {
                existing.add(snapshot)
            }
            writePairedDevicesLocked(editor, existing)
        }

        fun refreshAllWidgets(context: Context) {
            updateAllWidgetTypes(context)
        }

        fun updateAllWidgetTypes(context: Context) {
            val appCtx = context.applicationContext
            val manager = AppWidgetManager.getInstance(appCtx) ?: return
            val bitmapCache = mutableMapOf<String, Bitmap?>()

            val glanceIds = manager.getAppWidgetIds(ComponentName(appCtx, TabletGlanceWidgetProvider::class.java))
            if (glanceIds != null && glanceIds.isNotEmpty()) {
                for (id in glanceIds) {
                    val snapshot = getSnapshotForWidget(appCtx, id)
                    val cacheKey = snapshot.deviceId.ifBlank { "__default__" }
                    val bitmap = bitmapCache.getOrPut(cacheKey) {
                        loadScreenshotBitmap(appCtx, snapshot.deviceId)
                    }
                    TabletGlanceWidgetProvider.updateSingleWidget(appCtx, manager, id, snapshot, bitmap)
                }
            }

            val silenceIds = manager.getAppWidgetIds(ComponentName(appCtx, QuickSilenceWidgetProvider::class.java))
            if (silenceIds != null && silenceIds.isNotEmpty()) {
                for (id in silenceIds) {
                    val snapshot = getSnapshotForWidget(appCtx, id)
                    QuickSilenceWidgetProvider.updateSingleWidget(appCtx, manager, id, snapshot)
                }
            }

            val barIds = manager.getAppWidgetIds(ComponentName(appCtx, QuickActionBarWidgetProvider::class.java))
            if (barIds != null && barIds.isNotEmpty()) {
                for (id in barIds) {
                    val snapshot = getSnapshotForWidget(appCtx, id)
                    QuickActionBarWidgetProvider.updateSingleWidget(appCtx, manager, id, snapshot)
                }
            }
        }

        fun updateWidgetById(context: Context, appWidgetId: Int) {
            if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return
            val appCtx = context.applicationContext
            val manager = AppWidgetManager.getInstance(appCtx) ?: return
            val info = manager.getAppWidgetInfo(appWidgetId) ?: return
            val snapshot = getSnapshotForWidget(appCtx, appWidgetId)
            when (info.provider?.className) {
                TabletGlanceWidgetProvider::class.java.name -> {
                    val bitmap = loadScreenshotBitmap(appCtx, snapshot.deviceId)
                    TabletGlanceWidgetProvider.updateSingleWidget(appCtx, manager, appWidgetId, snapshot, bitmap)
                }
                QuickSilenceWidgetProvider::class.java.name -> {
                    QuickSilenceWidgetProvider.updateSingleWidget(appCtx, manager, appWidgetId, snapshot)
                }
                QuickActionBarWidgetProvider::class.java.name -> {
                    QuickActionBarWidgetProvider.updateSingleWidget(appCtx, manager, appWidgetId, snapshot)
                }
                else -> updateAllWidgetTypes(appCtx)
            }
        }

        private fun screenshotFileForDevice(context: Context, deviceId: String?): File {
            val cleaned = deviceId?.trim().orEmpty()
            return if (cleaned.isNotEmpty()) {
                val safe = cleaned.replace(SAFE_FILE_CHARS, "_").take(80)
                File(context.applicationContext.filesDir, "widget_latest_screenshot_$safe.jpg")
            } else {
                File(context.applicationContext.filesDir, SCREENSHOT_FILE_NAME)
            }
        }

        fun saveDownscaledScreenshot(
            context: Context,
            imageBytes: ByteArray,
            deviceId: String? = null
        ): Boolean {
            if (imageBytes.isEmpty() || imageBytes.size > MAX_SCREENSHOT_BYTES) {
                return false
            }
            var decoded: Bitmap? = null
            var scaled: Bitmap? = null
            val primaryFile = File(context.applicationContext.filesDir, SCREENSHOT_FILE_NAME)
            val deviceFile = screenshotFileForDevice(context, deviceId)
            val targetFile = deviceFile
            val tempFile = File(context.applicationContext.filesDir, "${targetFile.name}.tmp")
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
                    // Keep legacy screenshot file mirrored for the primary device.
                    val primaryId = loadSnapshot(context).deviceId
                    if (targetFile != primaryFile &&
                        (deviceId.isNullOrBlank() || primaryId.isBlank() || primaryId == deviceId.trim())
                    ) {
                        try {
                            targetFile.copyTo(primaryFile, overwrite = true)
                        } catch (_: Exception) {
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

        fun loadScreenshotBitmap(context: Context, deviceId: String? = null): Bitmap? {
            val cleaned = deviceId?.trim().orEmpty()
            val primaryFile = File(context.applicationContext.filesDir, SCREENSHOT_FILE_NAME)
            val candidateFile = if (cleaned.isNotEmpty()) {
                val deviceFile = screenshotFileForDevice(context, cleaned)
                if (deviceFile.exists() && deviceFile.length() > 0L) {
                    deviceFile
                } else {
                    val primaryId = loadSnapshot(context).deviceId
                    if (primaryId == cleaned || primaryId.isBlank()) primaryFile else null
                }
            } else {
                primaryFile
            }
            if (candidateFile == null) return null

            synchronized(fileLock) {
                if (!candidateFile.exists() || candidateFile.length() <= 0L) return null
                return try {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(candidateFile.absolutePath, bounds)
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

                    val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, MAX_SCREENSHOT_EDGE_PX)
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sampleSize
                        inPreferredConfig = Bitmap.Config.RGB_565
                    }
                    BitmapFactory.decodeFile(candidateFile.absolutePath, opts)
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

        fun resolveSnapshotForAction(
            context: Context,
            deviceId: String?,
            appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID
        ): WidgetSnapshot {
            if (!deviceId.isNullOrBlank()) {
                getSnapshotForDevice(context, deviceId)?.let { return it }
            }
            if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                return getSnapshotForWidget(context, appWidgetId)
            }
            return loadSnapshot(context)
        }

        fun executeQuickCommand(
            context: Context,
            deviceId: String?,
            command: CommandType,
            appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID
        ): Boolean {
            val appCtx = context.applicationContext
            val snapshot = resolveSnapshotForAction(appCtx, deviceId, appWidgetId)
            val ip = snapshot.ip
            if (!snapshot.isPaired || ip.isNullOrBlank() || snapshot.token.isBlank()) {
                showToast(appCtx, appCtx.getString(R.string.widget_toast_not_paired))
                return false
            }

            val displayName = snapshot.deviceName.ifBlank {
                appCtx.getString(R.string.widget_config_device_fallback)
            }
            val url = "${buildBaseUrl(ip, snapshot.port)}${command.path}"
            val statusCode = httpPostJson(url, snapshot.token, null)
            return if (statusCode in 200..299) {
                triggerHaptic(appCtx)
                when (command) {
                    CommandType.STOP_AUDIO -> {
                        showToast(appCtx, appCtx.getString(R.string.widget_toast_stop_audio_ok, displayName))
                        val updated = snapshot.copy(
                            isOnline = true,
                            isMusicActive = false,
                            mediaTitle = null,
                            updatedAtMillis = System.currentTimeMillis()
                        )
                        persistUpdatedDevice(appCtx, updated)
                        updateAllWidgetTypes(appCtx)
                    }
                    CommandType.LOCK_SCREEN -> {
                        showToast(appCtx, appCtx.getString(R.string.widget_toast_lock_ok, displayName))
                    }
                    CommandType.ADD_BONUS_15 -> {
                        showToast(appCtx, appCtx.getString(R.string.widget_toast_bonus_ok, displayName))
                        fetchAndUpdateFromChild(appCtx, snapshot.deviceId.ifBlank { null })
                    }
                }
                true
            } else {
                if (statusCode == -1) {
                    markDeviceOffline(appCtx, snapshot.deviceId.ifBlank { null })
                    updateAllWidgetTypes(appCtx)
                    showToast(appCtx, appCtx.getString(R.string.widget_toast_device_offline, displayName))
                } else {
                    showToast(appCtx, appCtx.getString(R.string.widget_toast_command_failed))
                }
                false
            }
        }

        fun fetchAndUpdateFromChild(context: Context, targetDeviceId: String? = null) {
            val appCtx = context.applicationContext
            val snapshot = resolveSnapshotForAction(appCtx, targetDeviceId)
            val ip = snapshot.ip
            if (ip.isNullOrBlank() || snapshot.token.isBlank()) {
                updateAllWidgetTypes(appCtx)
                return
            }

            val baseUrl = buildBaseUrl(ip, snapshot.port)
            val statusJson = httpGetJson("$baseUrl/status", snapshot.token)
            if (statusJson == null) {
                markDeviceOffline(appCtx, snapshot.deviceId.ifBlank { null })
                updateAllWidgetTypes(appCtx)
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
            var poolTotal = extractNonNegativeInt(statusJson, KEY_SHARED_POOL_TOTAL) ?: snapshot.sharedPoolTotalMinutes
            var poolRemaining = extractNonNegativeInt(statusJson, KEY_SHARED_POOL_REMAINING) ?: snapshot.sharedPoolRemainingMinutes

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
                extractNonNegativeInt(reportJson, KEY_SHARED_POOL_TOTAL)?.let { poolTotal = it }
                extractNonNegativeInt(reportJson, KEY_SHARED_POOL_REMAINING)?.let { poolRemaining = it }
            }

            val updated = snapshot.copy(
                isOnline = true,
                isBedtime = isBedtime,
                batteryLevel = if (batteryLevel in 0..100) batteryLevel else UNKNOWN_BATTERY,
                isCharging = if (batteryLevel in 0..100) isCharging else false,
                isMusicActive = isMusicActive,
                mediaTitle = mediaTitle,
                sharedPoolTotalMinutes = if (poolTotal >= 0) poolTotal else UNKNOWN_POOL,
                sharedPoolRemainingMinutes = if (poolRemaining >= 0) poolRemaining else UNKNOWN_POOL,
                updatedAtMillis = System.currentTimeMillis()
            )
            persistUpdatedDevice(appCtx, updated)
            updateAllWidgetTypes(appCtx)
        }

        fun captureScreenshotFromChild(context: Context, targetDeviceId: String? = null) {
            val appCtx = context.applicationContext
            val snapshot = resolveSnapshotForAction(appCtx, targetDeviceId)
            val ip = snapshot.ip
            if (ip.isNullOrBlank() || snapshot.token.isBlank()) {
                updateAllWidgetTypes(appCtx)
                return
            }

            val url = "${buildBaseUrl(ip, snapshot.port)}/take_screenshot"
            val imageBytes = httpGetScreenshotBytes(url, snapshot.token)
            if (imageBytes == null) {
                markDeviceOffline(appCtx, snapshot.deviceId.ifBlank { null })
                updateAllWidgetTypes(appCtx)
                return
            }

            val saved = saveDownscaledScreenshot(appCtx, imageBytes, snapshot.deviceId.ifBlank { null })
            val now = System.currentTimeMillis()
            val updated = snapshot.copy(
                isOnline = true,
                updatedAtMillis = now,
                screenshotUpdatedAtMillis = if (saved) now else snapshot.screenshotUpdatedAtMillis
            )
            persistUpdatedDevice(appCtx, updated)
            updateAllWidgetTypes(appCtx)
        }

        private fun persistUpdatedDevice(context: Context, updated: WidgetSnapshot) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            synchronized(prefsLock) {
                val editor = prefs.edit()
                val primary = readPrimarySnapshotLocked(prefs)
                if (!primary.isPaired || primary.deviceId.isBlank() || primary.deviceId == updated.deviceId) {
                    writePrimarySnapshotLocked(editor, updated)
                }
                upsertDeviceSnapshotLocked(prefs, editor, updated)
                editor.apply()
            }
        }

        fun formatScreenTimeProgress(
            context: Context,
            totalMinutes: Int,
            remainingMinutes: Int
        ): ScreenTimeDisplay? {
            if (totalMinutes <= 0 || remainingMinutes < 0) return null
            val clampedRemaining = remainingMinutes.coerceIn(0, totalMinutes)
            val usedMinutes = (totalMinutes - clampedRemaining).coerceIn(0, totalMinutes)
            val percent = ((usedMinutes.toFloat() / totalMinutes.toFloat()) * 100f)
                .roundToInt()
                .coerceIn(0, 100)
            val usedLabel = formatDurationCompact(context, usedMinutes)
            val totalLabel = formatDurationCompact(context, totalMinutes)
            val label = context.getString(R.string.widget_glance_screen_time_label, usedLabel, totalLabel)
            return ScreenTimeDisplay(
                usedMinutes = usedMinutes,
                totalMinutes = totalMinutes,
                percent = percent,
                label = label,
                usedLabel = usedLabel,
                totalLabel = totalLabel
            )
        }

        fun formatDurationCompact(context: Context, minutes: Int): String {
            val safe = minutes.coerceAtLeast(0)
            return if (safe >= 60) {
                context.getString(R.string.widget_glance_duration_hm, safe / 60, safe % 60)
            } else {
                context.getString(R.string.widget_glance_duration_m, safe)
            }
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

        fun resolveStatusColor(context: Context, snapshot: WidgetSnapshot): Int {
            val colorRes = when {
                !snapshot.isPaired -> R.color.widget_glance_offline
                snapshot.isBedtime -> R.color.widget_glance_bedtime
                snapshot.isOnline -> R.color.widget_glance_online
                else -> R.color.widget_glance_offline
            }
            return ContextCompat.getColor(context, colorRes)
        }

        fun formatTimeHm(timestampMillis: Long): String {
            if (timestampMillis <= 0L) return ""
            return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestampMillis))
        }

        fun buildBaseUrl(rawHost: String, port: Int): String {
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

        fun httpPostJson(urlString: String, token: String, bodyJson: JSONObject?): Int {
            var conn: HttpURLConnection? = null
            return try {
                conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = COMMAND_READ_TIMEOUT_MS
                    useCaches = false
                    setRequestProperty("X-Buddy-Token", token)
                    setRequestProperty("Accept", "application/json")
                    if (bodyJson != null) {
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json")
                    } else {
                        doOutput = false
                        setRequestProperty("Content-Length", "0")
                    }
                }
                if (bodyJson != null) {
                    val bytes = bodyJson.toString().toByteArray(Charsets.UTF_8)
                    conn.setFixedLengthStreamingMode(bytes.size)
                    conn.outputStream.use { it.write(bytes) }
                }
                conn.responseCode
            } catch (e: Exception) {
                Log.w(TAG, "Widget POST failed for $urlString: ${e.message}")
                -1
            } finally {
                conn?.disconnect()
            }
        }

        private fun markDeviceOffline(context: Context, deviceId: String?) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            synchronized(prefsLock) {
                val editor = prefs.edit()
                val primary = readPrimarySnapshotLocked(prefs)
                if (deviceId.isNullOrBlank() || primary.deviceId == deviceId) {
                    editor.putBoolean(KEY_IS_ONLINE, false)
                }
                if (!deviceId.isNullOrBlank()) {
                    val paired = readPairedDevicesLocked(prefs).toMutableList()
                    val idx = paired.indexOfFirst { it.deviceId == deviceId }
                    if (idx >= 0) {
                        paired[idx] = paired[idx].copy(isOnline = false)
                        writePairedDevicesLocked(editor, paired)
                    }
                }
                editor.apply()
            }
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

                val bodyText = rawBytes.toString(Charsets.UTF_8).trim()
                if (bodyText.startsWith("{")) {
                    val json = JSONObject(bodyText)
                    val encoded = optNullableString(json, "base64Image")
                        ?: optNullableString(json, "imageBase64")
                        ?: optNullableString(json, "screenshot")
                        ?: optNullableString(json, "image")
                    return decodeBase64Image(encoded)
                }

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

        private fun extractNonNegativeInt(json: JSONObject, key: String): Int? {
            if (!json.has(key) || json.isNull(key)) return null
            val value = json.optInt(key, -1)
            return if (value >= 0) value else null
        }

        private fun optNullableString(json: JSONObject, key: String): String? {
            if (!json.has(key) || json.isNull(key)) return null
            return json.optString(key, "").trim().takeIf { it.isNotEmpty() }
        }

        private fun calculateInSampleSize(width: Int, height: Int, maxEdge: Int): Int {
            var inSampleSize = 1
            val halfW = width / 2
            val halfH = height / 2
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
            "syncPairedDevices" -> handleSyncPairedDevices(call, result)
            "refreshWidgets" -> {
                updateAllWidgetTypes(appContext)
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
        val rawPoolTotal = call.argument<Number>("sharedPoolTotalMinutes")?.toInt()
        val rawPoolRemaining = call.argument<Number>("sharedPoolRemainingMinutes")?.toInt()
        val rawUpdatedAt = call.argument<Number>("updatedAtMillis")?.toLong() ?: 0L
        val updatedAtMillis = if (rawUpdatedAt > 0L) rawUpdatedAt else System.currentTimeMillis()

        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        var deviceChanged = false
        synchronized(prefsLock) {
            val previousPrimary = readPrimarySnapshotLocked(prefs)
            deviceChanged = previousPrimary.deviceId.isNotEmpty() &&
                deviceId.isNotEmpty() &&
                previousPrimary.deviceId != deviceId
            val existingForDevice = readPairedDevicesLocked(prefs).firstOrNull {
                deviceId.isNotEmpty() && it.deviceId == deviceId
            }
            val poolTotal = when {
                rawPoolTotal != null && rawPoolTotal >= 0 -> rawPoolTotal
                rawPoolTotal != null && rawPoolTotal < 0 -> UNKNOWN_POOL
                existingForDevice != null -> existingForDevice.sharedPoolTotalMinutes
                !deviceChanged -> previousPrimary.sharedPoolTotalMinutes
                else -> UNKNOWN_POOL
            }
            val poolRemaining = when {
                rawPoolRemaining != null && rawPoolRemaining >= 0 -> rawPoolRemaining
                rawPoolRemaining != null && rawPoolRemaining < 0 -> UNKNOWN_POOL
                existingForDevice != null -> existingForDevice.sharedPoolRemainingMinutes
                !deviceChanged -> previousPrimary.sharedPoolRemainingMinutes
                else -> UNKNOWN_POOL
            }
            val screenshotTs = existingForDevice?.screenshotUpdatedAtMillis
                ?: if (deviceChanged) 0L else previousPrimary.screenshotUpdatedAtMillis

            val snapshot = WidgetSnapshot(
                deviceId = deviceId,
                deviceName = deviceName,
                ip = ip,
                port = port,
                token = token,
                isOnline = isOnline,
                isBedtime = isBedtime,
                batteryLevel = batteryLevel,
                isCharging = isCharging,
                isMusicActive = isMusicActive,
                mediaTitle = if (isMusicActive) mediaTitle else null,
                sharedPoolTotalMinutes = poolTotal,
                sharedPoolRemainingMinutes = poolRemaining,
                updatedAtMillis = updatedAtMillis,
                screenshotUpdatedAtMillis = screenshotTs
            )

            val editor = prefs.edit()
            writePrimarySnapshotLocked(editor, snapshot)
            upsertDeviceSnapshotLocked(prefs, editor, snapshot)
            editor.apply()
        }
        if (deviceChanged) {
            deleteScreenshotFile(appContext)
        }
        updateAllWidgetTypes(appContext)
        result.success(true)
    }

    private fun handleSyncPairedDevices(call: MethodCall, result: MethodChannel.Result) {
        val rawDevices = call.argument<List<*>>("devices") ?: emptyList<Any>()
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        synchronized(prefsLock) {
            val existingById = readPairedDevicesLocked(prefs).associateBy { it.deviceId }
            val primary = readPrimarySnapshotLocked(prefs)
            val updatedList = mutableListOf<WidgetSnapshot>()

            for (entry in rawDevices) {
                val map = entry as? Map<*, *> ?: continue
                val deviceId = (map["deviceId"] as? String)?.trim().orEmpty()
                val deviceName = (map["deviceName"] as? String)?.trim().orEmpty()
                val ip = (map["ip"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                val rawPort = (map["port"] as? Number)?.toInt() ?: DEFAULT_PORT
                val port = if (rawPort in 1..65535) rawPort else DEFAULT_PORT
                val token = (map["token"] as? String)?.trim().orEmpty()
                val prev = existingById[deviceId] ?: if (primary.deviceId == deviceId) primary else null

                val rawBattery = (map["batteryLevel"] as? Number)?.toInt()
                val battery = when {
                    rawBattery != null && rawBattery in 0..100 -> rawBattery
                    rawBattery != null -> UNKNOWN_BATTERY
                    else -> prev?.batteryLevel ?: UNKNOWN_BATTERY
                }
                val isCharging = (map["isCharging"] as? Boolean) ?: prev?.isCharging ?: false
                val isOnline = (map["isOnline"] as? Boolean) ?: prev?.isOnline ?: false
                val isBedtime = (map["isBedtime"] as? Boolean) ?: prev?.isBedtime ?: false
                val isMusicActive = (map["isMusicActive"] as? Boolean) ?: prev?.isMusicActive ?: false
                val mediaTitle = if (map.containsKey("mediaTitle")) {
                    (map["mediaTitle"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                } else {
                    prev?.mediaTitle
                }
                val rawPoolTotal = (map["sharedPoolTotalMinutes"] as? Number)?.toInt()
                val poolTotal = when {
                    rawPoolTotal != null && rawPoolTotal >= 0 -> rawPoolTotal
                    rawPoolTotal != null -> UNKNOWN_POOL
                    else -> prev?.sharedPoolTotalMinutes ?: UNKNOWN_POOL
                }
                val rawPoolRem = (map["sharedPoolRemainingMinutes"] as? Number)?.toInt()
                val poolRemaining = when {
                    rawPoolRem != null && rawPoolRem >= 0 -> rawPoolRem
                    rawPoolRem != null -> UNKNOWN_POOL
                    else -> prev?.sharedPoolRemainingMinutes ?: UNKNOWN_POOL
                }
                val rawUpdatedAt = (map["updatedAtMillis"] as? Number)?.toLong() ?: 0L
                val updatedAt = when {
                    rawUpdatedAt > 0L -> rawUpdatedAt
                    prev != null && prev.updatedAtMillis > 0L -> prev.updatedAtMillis
                    else -> System.currentTimeMillis()
                }
                val screenshotTs = prev?.screenshotUpdatedAtMillis ?: 0L

                val snap = WidgetSnapshot(
                    deviceId = deviceId,
                    deviceName = deviceName,
                    ip = ip,
                    port = port,
                    token = token,
                    isOnline = isOnline,
                    isBedtime = isBedtime,
                    batteryLevel = battery,
                    isCharging = if (battery in 0..100) isCharging else false,
                    isMusicActive = isMusicActive,
                    mediaTitle = if (isMusicActive) mediaTitle else null,
                    sharedPoolTotalMinutes = poolTotal,
                    sharedPoolRemainingMinutes = poolRemaining,
                    updatedAtMillis = updatedAt,
                    screenshotUpdatedAtMillis = screenshotTs
                )
                if (snap.isPaired) {
                    updatedList.add(snap)
                }
            }

            val editor = prefs.edit()
            writePairedDevicesLocked(editor, updatedList)
            if (updatedList.isEmpty()) {
                writePrimarySnapshotLocked(editor, WidgetSnapshot())
            } else {
                val matchingPrimary = updatedList.firstOrNull { it.deviceId == primary.deviceId }
                writePrimarySnapshotLocked(editor, matchingPrimary ?: updatedList.first())
            }
            editor.apply()
        }
        updateAllWidgetTypes(appContext)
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
            val saved = if (bytes != null) {
                saveDownscaledScreenshot(appCtxOrDefault(), bytes, deviceId.ifBlank { null })
            } else {
                false
            }
            if (saved) {
                val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                synchronized(prefsLock) {
                    val editor = prefs.edit()
                    val primary = readPrimarySnapshotLocked(prefs)
                    if (deviceId.isBlank() || primary.deviceId.isBlank() || primary.deviceId == deviceId) {
                        editor.putLong(KEY_SCREENSHOT_UPDATED_AT_MILLIS, capturedAtMillis)
                        if (deviceId.isNotEmpty() && primary.deviceId.isBlank()) {
                            editor.putString(KEY_DEVICE_ID, deviceId)
                        }
                        if (deviceName != null) {
                            editor.putString(KEY_DEVICE_NAME, deviceName)
                        }
                    }
                    if (deviceId.isNotEmpty()) {
                        val paired = readPairedDevicesLocked(prefs).toMutableList()
                        val idx = paired.indexOfFirst { it.deviceId == deviceId }
                        if (idx >= 0) {
                            paired[idx] = paired[idx].copy(
                                deviceName = deviceName ?: paired[idx].deviceName,
                                screenshotUpdatedAtMillis = capturedAtMillis
                            )
                            writePairedDevicesLocked(editor, paired)
                        }
                    }
                    editor.apply()
                }
                updateAllWidgetTypes(appContext)
            }
            mainHandler.post {
                result.success(saved)
            }
        }
        if (!queued) {
            result.success(false)
        }
    }

    private fun appCtxOrDefault(): Context = appContext

    fun destroy() {
        // Shared daemon executor stays alive for AppWidgetProvider broadcasts.
    }
}
