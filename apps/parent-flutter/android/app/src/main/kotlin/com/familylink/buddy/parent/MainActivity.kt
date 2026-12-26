package com.familylink.buddy.parent

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.annotation.NonNull
import androidx.core.content.FileProvider
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity: FlutterActivity() {
    private val CHANNEL = "com.familylink.buddy.parent/updater"
    private val NSD_CHANNEL = "com.familylink.buddy.parent/nsd"
    private val REQUEST_CODE_PICK_APK = 1001
    private var pendingPickerResult: MethodChannel.Result? = null
    private var audioHelper: WalkieTalkieAudioHelper? = null
    private var chatNotificationHelper: ChatNotificationHelper? = null
    private var backupStorageHelper: BackupStorageHelper? = null
    private var widgetHelper: TabletGlanceWidgetHelper? = null

    override fun configureFlutterEngine(@NonNull flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        audioHelper = WalkieTalkieAudioHelper(this)
        MethodChannel(
            flutterEngine.dartExecutor.binaryMessenger,
            WalkieTalkieAudioHelper.CHANNEL_NAME
        ).setMethodCallHandler { call, result ->
            audioHelper?.handleMethodCall(call, result)
        }
        backupStorageHelper = BackupStorageHelper(this)
        MethodChannel(
            flutterEngine.dartExecutor.binaryMessenger,
            BackupStorageHelper.CHANNEL_NAME
        ).setMethodCallHandler { call, result ->
            backupStorageHelper?.handleMethodCall(call, result)
        }
        widgetHelper = TabletGlanceWidgetHelper(this)
        MethodChannel(
            flutterEngine.dartExecutor.binaryMessenger,
            TabletGlanceWidgetHelper.CHANNEL_NAME
        ).setMethodCallHandler { call, result ->
            widgetHelper?.handleMethodCall(call, result)
        }
        val notificationChannel = MethodChannel(
            flutterEngine.dartExecutor.binaryMessenger,
            ChatNotificationHelper.CHANNEL_NAME
        )
        chatNotificationHelper = ChatNotificationHelper(this, notificationChannel).also { helper ->
            helper.handleIntent(intent, notifyChannel = false)
            notificationChannel.setMethodCallHandler { call, result ->
                helper.handleMethodCall(call, result)
            }
        }
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, NSD_CHANNEL).setMethodCallHandler { call, result ->
            when (call.method) {
                "discoverDevice" -> {
                    val deviceId = call.argument<String>("deviceId")?.trim() ?: ""
                    val timeoutMs = (call.argument<Number>("timeoutMs")?.toLong() ?: 1500L).coerceIn(300L, 10000L)
                    discoverDeviceViaNsd(deviceId, timeoutMs, result)
                }
                else -> result.notImplemented()
            }
        }
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, CHANNEL).setMethodCallHandler { call, result ->
            when (call.method) {
                "getAppVersionCode" -> {
                    try {
                        val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
                        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            packageInfo.longVersionCode
                        } else {
                            @Suppress("DEPRECATION")
                            packageInfo.versionCode.toLong()
                        }
                        result.success(versionCode)
                    } catch (e: Exception) {
                        result.error("UNAVAILABLE", "Version code not available.", e.message)
                    }
                }
                "getAppCacheDir" -> {
                    try {
                        result.success(context.cacheDir.absolutePath)
                    } catch (e: Exception) {
                        result.error("UNAVAILABLE", "Cache dir not available: ${e.message}", null)
                    }
                }
                "installApk" -> {
                    val filePath = call.argument<String>("filePath")
                    if (filePath.isNullOrBlank()) {
                        result.error("INVALID_ARGUMENT", "File path is null or empty", null)
                        return@setMethodCallHandler
                    }

                    val sourceFile = File(filePath)
                    if (!sourceFile.exists() || sourceFile.length() < 1024 * 1024L) {
                        result.error("INVALID_FILE", "APK file is missing or smaller than 1MB", null)
                        return@setMethodCallHandler
                    }

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
                        try {
                            val settingsIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                                data = Uri.parse("package:${context.packageName}")
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            context.startActivity(settingsIntent)
                        } catch (e: Exception) {
                            try {
                                val genericIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                context.startActivity(genericIntent)
                            } catch (_: Exception) {}
                        }
                        result.error("PERMISSION_REQUIRED", "Permission to install unknown apps is required. Settings opened.", null)
                        return@setMethodCallHandler
                    }

                    try {
                        val targetFile = if (sourceFile.parentFile?.canonicalPath != context.cacheDir.canonicalPath) {
                            val destFile = File(context.cacheDir, "parent-update.apk")
                            sourceFile.copyTo(destFile, overwrite = true)
                            destFile
                        } else {
                            sourceFile
                        }

                        val apkUri = FileProvider.getUriForFile(context, "com.familylink.buddy.parent.fileprovider", targetFile)
                        val intent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(apkUri, "application/vnd.android.package-archive")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }

                        val resolvedActivities = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            context.packageManager.queryIntentActivities(
                                intent,
                                android.content.pm.PackageManager.ResolveInfoFlags.of(0L)
                            )
                        } else {
                            @Suppress("DEPRECATION")
                            context.packageManager.queryIntentActivities(intent, 0)
                        }
                        for (info in resolvedActivities) {
                            context.grantUriPermission(info.activityInfo.packageName, apkUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }

                        context.startActivity(intent)
                        result.success(true)
                    } catch (e: Exception) {
                        result.error("INSTALL_FAILED", e.message, null)
                    }
                }
                "pickApkFile" -> {
                    if (pendingPickerResult != null) {
                        result.error("ALREADY_ACTIVE", "File picker is already active.", null)
                        return@setMethodCallHandler
                    }
                    pendingPickerResult = result
                    try {
                        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "*/*"
                            val mimeTypes = arrayOf(
                                "application/vnd.android.package-archive",
                                "application/octet-stream",
                                "*/*"
                            )
                            putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes)
                        }
                        startActivityForResult(intent, REQUEST_CODE_PICK_APK)
                    } catch (e: Exception) {
                        pendingPickerResult = null
                        result.error("PICK_ERROR", "Could not launch file picker: ${e.message}", null)
                    }
                }
                else -> {
                    result.notImplemented()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        chatNotificationHelper?.handleIntent(intent, notifyChannel = true)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        if (audioHelper?.onRequestPermissionsResult(requestCode, permissions, grantResults) == true) {
            return
        }
        if (chatNotificationHelper?.onRequestPermissionsResult(requestCode, permissions, grantResults) == true) {
            return
        }
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }

    override fun onDestroy() {
        audioHelper?.destroy()
        audioHelper = null
        chatNotificationHelper?.destroy()
        chatNotificationHelper = null
        backupStorageHelper?.destroy()
        backupStorageHelper = null
        widgetHelper?.destroy()
        widgetHelper = null
        super.onDestroy()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (backupStorageHelper?.onActivityResult(requestCode, resultCode, data) == true) {
            return
        }
        if (requestCode == REQUEST_CODE_PICK_APK) {
            val pickerResult = pendingPickerResult
            pendingPickerResult = null
            if (pickerResult == null) return

            if (resultCode != Activity.RESULT_OK || data?.data == null) {
                pickerResult.success(null)
                return
            }

            val uri = data.data!!
            Thread {
                try {
                    var displayName = "child-update.apk"
                    var reportedSize: Long = -1L

                    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (cursor.moveToFirst()) {
                            if (nameIndex != -1 && !cursor.isNull(nameIndex)) {
                                val name = cursor.getString(nameIndex)
                                if (!name.isNullOrBlank()) {
                                    displayName = name
                                }
                            }
                            if (sizeIndex != -1 && !cursor.isNull(sizeIndex)) {
                                reportedSize = cursor.getLong(sizeIndex)
                            }
                        }
                    }

                    val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    val fileName = if (safeName.endsWith(".apk", ignoreCase = true)) safeName else "$safeName.apk"
                    val tempFile = File(context.cacheDir, "picked_$fileName")

                    context.contentResolver.openInputStream(uri)?.use { inputStream ->
                        FileOutputStream(tempFile).use { outputStream ->
                            inputStream.copyTo(outputStream)
                        }
                    } ?: throw IOException("Could not open input stream for selected file: $uri")

                    val fileSize = if (reportedSize > 0) reportedSize else tempFile.length()

                    runOnUiThread {
                        pickerResult.success(mapOf(
                            "path" to tempFile.absolutePath,
                            "name" to displayName,
                            "size" to fileSize
                        ))
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        pickerResult.error("READ_ERROR", "Failed to process selected file: ${e.message}", null)
                    }
                }
            }.start()
        }
    }

    private fun discoverDeviceViaNsd(
        deviceId: String,
        timeoutMs: Long,
        result: MethodChannel.Result
    ) {
        val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
        if (nsdManager == null) {
            result.success(null)
            return
        }

        val completed = AtomicBoolean(false)
        val discoveryStarted = AtomicBoolean(false)
        val isResolving = AtomicBoolean(false)
        val pendingServices = ConcurrentLinkedQueue<NsdServiceInfo>()
        val mainHandler = Handler(Looper.getMainLooper())
        var discoveryListener: NsdManager.DiscoveryListener? = null
        lateinit var timeoutRunnable: Runnable

        fun finish(ip: String?) {
            if (completed.compareAndSet(false, true)) {
                mainHandler.removeCallbacks(timeoutRunnable)
                pendingServices.clear()
                if (discoveryStarted.get()) {
                    try {
                        discoveryListener?.let { nsdManager.stopServiceDiscovery(it) }
                    } catch (_: Exception) {}
                }
                mainHandler.post {
                    result.success(ip)
                }
            }
        }

        timeoutRunnable = Runnable { finish(null) }

        fun resolveNext() {
            if (completed.get()) return
            if (!isResolving.compareAndSet(false, true)) return
            val next = pendingServices.poll()
            if (next == null) {
                isResolving.set(false)
                return
            }

            try {
                @Suppress("DEPRECATION")
                nsdManager.resolveService(next, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        isResolving.set(false)
                        if (!completed.get()) {
                            resolveNext()
                        }
                    }

                    override fun onServiceResolved(resolvedInfo: NsdServiceInfo) {
                        isResolving.set(false)
                        if (completed.get()) return

                        val resolvedName = resolvedInfo.serviceName ?: ""
                        val attrDeviceIdBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                            resolvedInfo.attributes?.get("deviceId")
                        } else {
                            null
                        }
                        val attrDeviceId = attrDeviceIdBytes?.toString(Charsets.UTF_8)?.trim() ?: ""

                        val matches = deviceId.isBlank() ||
                            resolvedName.contains(deviceId, ignoreCase = true) ||
                            attrDeviceId.equals(deviceId, ignoreCase = true) ||
                            attrDeviceId.contains(deviceId, ignoreCase = true)

                        @Suppress("DEPRECATION")
                        val hostAddress = resolvedInfo.host?.hostAddress
                        if (matches && !hostAddress.isNullOrBlank()) {
                            finish(hostAddress)
                        } else {
                            resolveNext()
                        }
                    }
                })
            } catch (_: Exception) {
                isResolving.set(false)
                if (!completed.get()) {
                    resolveNext()
                }
            }
        }

        discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                discoveryStarted.set(true)
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (completed.get()) return
                pendingServices.add(serviceInfo)
                resolveNext()
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}

            override fun onDiscoveryStopped(serviceType: String) {
                discoveryStarted.set(false)
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                discoveryStarted.set(false)
                finish(null)
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }

        mainHandler.postDelayed(timeoutRunnable, timeoutMs)
        try {
            nsdManager.discoverServices(
                "_familylinkbuddy._tcp",
                NsdManager.PROTOCOL_DNS_SD,
                discoveryListener
            )
        } catch (_: Exception) {
            finish(null)
        }
    }
}
