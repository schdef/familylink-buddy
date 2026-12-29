package com.familylink.buddy.parent

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.IBinder
import android.util.Log
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight WLAN-gated foreground service that listens for incoming family chat
 * updates over local Wi-Fi via SSE (`GET /comms/events`) and catch-up `/volume_report`.
 *
 * When Wi-Fi is disconnected (`onLost`), all sockets and background retries are
 * immediately stopped so zero network activity or battery polling happens outside Wi-Fi.
 */
class ChatMonitorForegroundService : Service() {
    companion object {
        private const val TAG = "ChatMonitorService"
        private const val CONNECT_TIMEOUT_MS = 4000
        private const val REPORT_READ_TIMEOUT_MS = 4000
        private const val ACK_TIMEOUT_MS = 3000
        private const val SSE_READ_TIMEOUT_MS = 65000
        private val BACKOFF_DELAYS_MS = longArrayOf(5000L, 15000L, 30000L, 60000L)
    }

    private val stateLock = Any()
    private val activeWifiNetworks = ConcurrentHashMap.newKeySet<Network>()
    private val workers = mutableMapOf<String, DeviceSseWorker>()
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private val isDestroyed = AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        registerWifiCallback()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startAsForeground()
        if (!ChatNotificationManager.isBackgroundMonitoringEnabled(this) ||
            ChatNotificationManager.loadMonitoredDevices(this).isEmpty()
        ) {
            stopAllWorkers()
            stopSelf()
            return START_NOT_STICKY
        }

        reconcileWorkers()
        return START_STICKY
    }

    override fun onDestroy() {
        isDestroyed.set(true)
        unregisterWifiCallback()
        stopAllWorkers()
        super.onDestroy()
    }

    private fun startAsForeground() {
        val notification = ChatNotificationManager.buildBackgroundMonitorNotification(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                ChatNotificationManager.BG_MONITOR_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(
                ChatNotificationManager.BG_MONITOR_NOTIFICATION_ID,
                notification
            )
        }
    }

    private fun registerWifiCallback() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        connectivityManager = cm
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                activeWifiNetworks.add(network)
                reconcileWorkers()
            }

            override fun onLost(network: Network) {
                activeWifiNetworks.remove(network)
                if (!isWifiActive()) {
                    stopAllWorkers()
                }
            }

            override fun onUnavailable() {
                if (!isWifiActive()) {
                    stopAllWorkers()
                }
            }
        }
        networkCallback = callback
        try {
            cm.registerNetworkCallback(request, callback)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register Wi-Fi NetworkCallback", e)
        }
    }

    private fun unregisterWifiCallback() {
        val cm = connectivityManager ?: return
        val cb = networkCallback ?: return
        try {
            cm.unregisterNetworkCallback(cb)
        } catch (_: Exception) {
        } finally {
            networkCallback = null
        }
    }

    @Suppress("DEPRECATION")
    private fun isWifiActive(): Boolean {
        if (activeWifiNetworks.isNotEmpty()) return true
        val cm = connectivityManager
            ?: (getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)
            ?: return false
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val active = cm.activeNetwork ?: return false
                val caps = cm.getNetworkCapabilities(active) ?: return false
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            } else {
                val info = cm.activeNetworkInfo
                info != null && info.isConnected && info.type == ConnectivityManager.TYPE_WIFI
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun reconcileWorkers() {
        if (isDestroyed.get()) return
        if (!ChatNotificationManager.isBackgroundMonitoringEnabled(this)) {
            stopAllWorkers()
            return
        }
        if (!isWifiActive()) {
            stopAllWorkers()
            return
        }

        val devices = ChatNotificationManager.loadMonitoredDevices(this)
        if (devices.isEmpty()) {
            stopAllWorkers()
            return
        }

        synchronized(stateLock) {
            if (isDestroyed.get() || !isWifiActive()) {
                stopAllWorkersLocked()
                return
            }

            val desiredByKey = devices.associateBy { it.id }
            val existingKeys = workers.keys.toList()
            for (key in existingKeys) {
                val desired = desiredByKey[key]
                val current = workers[key]
                if (desired == null || current == null || current.device != desired) {
                    workers.remove(key)?.stop()
                }
            }

            for (device in devices) {
                if (!workers.containsKey(device.id)) {
                    val worker = DeviceSseWorker(device)
                    workers[device.id] = worker
                    worker.start()
                }
            }
        }
    }

    private fun stopAllWorkers() {
        synchronized(stateLock) {
            stopAllWorkersLocked()
        }
    }

    private fun stopAllWorkersLocked() {
        for (worker in workers.values) {
            worker.stop()
        }
        workers.clear()
    }

    private inner class DeviceSseWorker(val device: MonitoredDevice) {
        private val running = AtomicBoolean(true)

        @Volatile
        private var activeConnection: HttpURLConnection? = null

        @Volatile
        private var workerThread: Thread? = null

        @Volatile
        private var lastAckedDeliveredTs: Long = 0L

        fun start() {
            val thread = Thread({
                runLoop()
            }, "BuddySse-${device.id}")
            thread.isDaemon = true
            workerThread = thread
            thread.start()
        }

        fun stop() {
            running.set(false)
            try {
                activeConnection?.disconnect()
            } catch (_: Exception) {
            }
            activeConnection = null
            workerThread?.interrupt()
            workerThread = null
        }

        private fun runLoop() {
            var backoffIdx = 0
            while (running.get() && !isDestroyed.get() && isWifiActive()) {
                var hadSuccessfulStream = false
                try {
                    performCatchUpProbe()
                    if (!running.get() || !isWifiActive()) break
                    hadSuccessfulStream = connectSseStream()
                } catch (e: InterruptedException) {
                    break
                } catch (e: Exception) {
                    Log.d(TAG, "SSE worker error for ${device.id}: ${e.message}")
                }

                if (!running.get() || isDestroyed.get() || !isWifiActive()) {
                    break
                }

                backoffIdx = if (hadSuccessfulStream) {
                    0
                } else {
                    backoffIdx.coerceAtMost(BACKOFF_DELAYS_MS.lastIndex)
                }
                val delayMs = BACKOFF_DELAYS_MS[backoffIdx]
                if (!hadSuccessfulStream && backoffIdx < BACKOFF_DELAYS_MS.lastIndex) {
                    backoffIdx++
                }

                try {
                    Thread.sleep(delayMs)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }

        private fun performCatchUpProbe() {
            val url = URL("http://${device.ip}:${device.port}/volume_report")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = REPORT_READ_TIMEOUT_MS
                setRequestProperty("X-Buddy-Token", device.token)
            }
            activeConnection = conn
            try {
                val code = conn.responseCode
                if (code in 200..299) {
                    val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    if (body.isNotBlank()) {
                        val json = JSONObject(body)
                        ChatNotificationManager.notifyFromSummaryJson(
                            this@ChatMonitorForegroundService,
                            device,
                            json
                        )
                        BedtimeAlertNotificationManager.maybeNotifyFromPayload(
                            this@ChatMonitorForegroundService,
                            device,
                            json
                        )
                        TamperAlertNotificationManager.maybeNotifyFromPayload(
                            this@ChatMonitorForegroundService,
                            device,
                            json
                        )
                        maybeAckDeliveredFromSummary(json)
                    }
                }
            } finally {
                if (activeConnection === conn) {
                    activeConnection = null
                }
                try {
                    conn.disconnect()
                } catch (_: Exception) {
                }
            }
        }

        private fun connectSseStream(): Boolean {
            val url = URL("http://${device.ip}:${device.port}/comms/events")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = SSE_READ_TIMEOUT_MS
                setRequestProperty("X-Buddy-Token", device.token)
                setRequestProperty("Accept", "text/event-stream")
                setRequestProperty("Cache-Control", "no-cache")
            }
            activeConnection = conn
            var connectedOk = false
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    return false
                }
                connectedOk = true
                val reader = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8))
                val dataBuffer = StringBuilder()
                var eventType = ""
                while (running.get() && !isDestroyed.get() && isWifiActive()) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) {
                        if (dataBuffer.isNotEmpty()) {
                            val payload = dataBuffer.toString().trim()
                            dataBuffer.setLength(0)
                            handleSseEvent(eventType, payload)
                            eventType = ""
                        }
                        continue
                    }
                    if (line.startsWith(":")) {
                        // Keepalive comment; ignore
                        continue
                    }
                    if (line.startsWith("event:")) {
                        eventType = line.substringAfter("event:").trim()
                    } else if (line.startsWith("data:")) {
                        if (dataBuffer.isNotEmpty()) dataBuffer.append('\n')
                        dataBuffer.append(line.substringAfter("data:").trim())
                    }
                }
            } finally {
                if (activeConnection === conn) {
                    activeConnection = null
                }
                try {
                    conn.disconnect()
                } catch (_: Exception) {
                }
            }
            return connectedOk
        }

        private fun handleSseEvent(eventType: String, payload: String) {
            if (payload.isEmpty()) return
            try {
                val json = JSONObject(payload)
                var handled = false
                if (json.has("unreadChatCount") && json.has("latestChildChatId")) {
                    ChatNotificationManager.notifyFromSummaryJson(
                        this@ChatMonitorForegroundService,
                        device,
                        json
                    )
                    maybeAckDeliveredFromSummary(json)
                    handled = true
                }
                if (json.has("latestBedtimeAlertTs")) {
                    BedtimeAlertNotificationManager.maybeNotifyFromPayload(
                        this@ChatMonitorForegroundService,
                        device,
                        json
                    )
                    handled = true
                }
                if (json.has("latestTamperEventTs")) {
                    TamperAlertNotificationManager.maybeNotifyFromPayload(
                        this@ChatMonitorForegroundService,
                        device,
                        json
                    )
                    handled = true
                }
                if (!handled && (eventType == "chat_update" || eventType == "summary" || eventType == "bedtime_alert" || eventType == "bedtime_alert_update" || eventType == "tamper_alert")) {
                    performCatchUpProbe()
                }
            } catch (e: Exception) {
                Log.d(TAG, "Ignoring non-JSON SSE payload for ${device.id}: ${e.message}")
            }
        }

        private fun maybeAckDeliveredFromSummary(json: JSONObject) {
            val unreadCount = json.optInt("unreadChatCount", 0)
            val latestTs = json.optLong("latestChildChatTimestamp", 0L)
            if (unreadCount <= 0 || latestTs <= 0L) return
            if (latestTs <= lastAckedDeliveredTs) return
            Thread({
                var conn: HttpURLConnection? = null
                try {
                    val url = URL("http://${device.ip}:${device.port}/comms/messages/delivered")
                    conn = (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = ACK_TIMEOUT_MS
                        readTimeout = ACK_TIMEOUT_MS
                        doOutput = true
                        setRequestProperty("X-Buddy-Token", device.token)
                        setRequestProperty("Content-Type", "application/json")
                    }
                    val payload = JSONObject().apply {
                        put("viewer", "parent")
                        put("timestamp", latestTs)
                    }.toString().toByteArray(Charsets.UTF_8)
                    conn.outputStream.use { it.write(payload) }
                    val code = conn.responseCode
                    if (code in 200..299 && latestTs > lastAckedDeliveredTs) {
                        lastAckedDeliveredTs = latestTs
                    }
                } catch (_: Exception) {
                    // Safely ignore on older child APKs or transient LAN errors.
                } finally {
                    try {
                        conn?.disconnect()
                    } catch (_: Exception) {
                    }
                }
            }, "BuddyAckDelivered-${device.id}").apply {
                isDaemon = true
                start()
            }
        }
    }
}
