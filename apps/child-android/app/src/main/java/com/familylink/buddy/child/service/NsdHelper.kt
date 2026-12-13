package com.familylink.buddy.child.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.familylink.buddy.child.BuildConfig
import java.net.Inet4Address

class NsdHelper(
    private val context: Context,
    private val deviceId: String,
    private val version: String = BuildConfig.VERSION_NAME
) {
    companion object {
        private const val TAG = "NsdHelper"
        const val SERVICE_TYPE = "_familylinkbuddy._tcp"
        const val PORT = 8085
        const val REREGISTER_DEBOUNCE_MS = 600L
        const val UNREGISTER_TIMEOUT_MS = 1500L

        /**
         * Filters a collection of [InetAddress] objects down to non-loopback IPv4 host strings.
         */
        fun filterNonLoopbackIpv4(addresses: Iterable<java.net.InetAddress?>): Set<String> {
            return addresses
                .filterIsInstance<Inet4Address>()
                .filter { !it.isLoopbackAddress }
                .mapNotNull { it.hostAddress }
                .toSet()
        }

        /**
         * Extracts non-loopback IPv4 host addresses from Android [LinkProperties].
         */
        fun extractIpv4Addresses(linkProperties: LinkProperties?): Set<String> {
            if (linkProperties == null) return emptySet()
            return filterNonLoopbackIpv4(linkProperties.linkAddresses.map { it.address })
        }

        /**
         * Pure decision helper determining whether a Wi-Fi network callback update requires
         * re-registering the mDNS/NSD service.
         */
        fun evaluateNetworkUpdate(
            previousSnapshot: WifiNetworkSnapshot?,
            incomingSnapshot: WifiNetworkSnapshot,
            isServiceRegistered: Boolean,
            hadNetworkLoss: Boolean
        ): NetworkEvaluationResult {
            if (hadNetworkLoss) {
                return NetworkEvaluationResult(
                    shouldReregister = true,
                    nextSnapshot = incomingSnapshot,
                    nextHadNetworkLoss = false,
                    reason = "wifi_reconnected_after_loss"
                )
            }

            if (previousSnapshot == null) {
                return if (isServiceRegistered) {
                    NetworkEvaluationResult(
                        shouldReregister = false,
                        nextSnapshot = incomingSnapshot,
                        nextHadNetworkLoss = false,
                        reason = "initial_network_already_registered"
                    )
                } else {
                    NetworkEvaluationResult(
                        shouldReregister = true,
                        nextSnapshot = incomingSnapshot,
                        nextHadNetworkLoss = false,
                        reason = "initial_network_not_registered"
                    )
                }
            }

            if (previousSnapshot.networkHandle != incomingSnapshot.networkHandle) {
                return NetworkEvaluationResult(
                    shouldReregister = true,
                    nextSnapshot = incomingSnapshot,
                    nextHadNetworkLoss = false,
                    reason = "network_handle_changed"
                )
            }

            if (previousSnapshot.ipv4Addresses != incomingSnapshot.ipv4Addresses) {
                return if (incomingSnapshot.ipv4Addresses.isNotEmpty()) {
                    NetworkEvaluationResult(
                        shouldReregister = true,
                        nextSnapshot = incomingSnapshot,
                        nextHadNetworkLoss = false,
                        reason = "ipv4_addresses_changed"
                    )
                } else {
                    NetworkEvaluationResult(
                        shouldReregister = false,
                        nextSnapshot = previousSnapshot,
                        nextHadNetworkLoss = false,
                        reason = "transient_empty_ipv4_ignored"
                    )
                }
            }

            return if (!isServiceRegistered) {
                NetworkEvaluationResult(
                    shouldReregister = true,
                    nextSnapshot = incomingSnapshot,
                    nextHadNetworkLoss = false,
                    reason = "service_not_registered_on_active_network"
                )
            } else {
                NetworkEvaluationResult(
                    shouldReregister = false,
                    nextSnapshot = previousSnapshot,
                    nextHadNetworkLoss = false,
                    reason = "unchanged"
                )
            }
        }
    }

    data class WifiNetworkSnapshot(
        val networkHandle: Long,
        val ipv4Addresses: Set<String>
    )

    data class NetworkEvaluationResult(
        val shouldReregister: Boolean,
        val nextSnapshot: WifiNetworkSnapshot?,
        val nextHadNetworkLoss: Boolean,
        val reason: String
    )

    interface DelayedTaskScheduler {
        fun schedule(delayMs: Long, action: Runnable): Any
        fun cancel(handle: Any)
    }

    /**
     * Stateful, thread-safe coordinator that tracks Wi-Fi network changes and debounces
     * re-registration triggers so rapid ConnectivityManager callbacks coalesce cleanly.
     */
    class NetworkChangeController(
        private val debounceMs: Long = REREGISTER_DEBOUNCE_MS,
        private val scheduler: DelayedTaskScheduler,
        private val onReregister: () -> Unit
    ) {
        private var currentSnapshot: WifiNetworkSnapshot? = null
        private var hadNetworkLoss: Boolean = false
        private var pendingReregisterHandle: Any? = null

        @Synchronized
        fun onNetworkUpdated(
            snapshot: WifiNetworkSnapshot,
            isServiceRegistered: Boolean
        ): NetworkEvaluationResult {
            val result = evaluateNetworkUpdate(
                previousSnapshot = currentSnapshot,
                incomingSnapshot = snapshot,
                isServiceRegistered = isServiceRegistered,
                hadNetworkLoss = hadNetworkLoss
            )
            currentSnapshot = result.nextSnapshot
            hadNetworkLoss = result.nextHadNetworkLoss

            if (result.shouldReregister) {
                pendingReregisterHandle?.let { scheduler.cancel(it) }
                val task = object : Runnable {
                    override fun run() {
                        synchronized(this@NetworkChangeController) {
                            pendingReregisterHandle = null
                        }
                        onReregister()
                    }
                }
                pendingReregisterHandle = scheduler.schedule(debounceMs, task)
            }

            return result
        }

        @Synchronized
        fun onNetworkLost(networkHandle: Long) {
            if (currentSnapshot == null || currentSnapshot?.networkHandle == networkHandle) {
                hadNetworkLoss = true
                currentSnapshot = null
                pendingReregisterHandle?.let { scheduler.cancel(it) }
                pendingReregisterHandle = null
            }
        }

        @Synchronized
        fun hasTrackedNetworkOrLoss(): Boolean = currentSnapshot != null || hadNetworkLoss

        @Synchronized
        fun reset() {
            currentSnapshot = null
            hadNetworkLoss = false
            pendingReregisterHandle?.let { scheduler.cancel(it) }
            pendingReregisterHandle = null
        }
    }

    private val nsdManager: NsdManager? by lazy {
        context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    }

    private val mainHandler: Handler by lazy {
        Handler(Looper.getMainLooper())
    }

    private val mainScheduler: DelayedTaskScheduler by lazy {
        object : DelayedTaskScheduler {
            override fun schedule(delayMs: Long, action: Runnable): Any {
                mainHandler.postDelayed(action, delayMs)
                return action
            }

            override fun cancel(handle: Any) {
                if (handle is Runnable) {
                    mainHandler.removeCallbacks(handle)
                }
            }
        }
    }

    private val networkChangeController: NetworkChangeController by lazy {
        NetworkChangeController(
            debounceMs = REREGISTER_DEBOUNCE_MS,
            scheduler = mainScheduler,
            onReregister = { reregisterService() }
        )
    }

    private var registrationListener: NsdManager.RegistrationListener? = null
    private var registeredServiceName: String? = null
    private var isUnregistering: Boolean = false
    private var pendingReregister: Boolean = false
    private var unregisterTimeoutRunnable: Runnable? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    @Synchronized
    fun isRegisteredOrPending(): Boolean = registrationListener != null && !isUnregistering

    fun registerService() {
        val listener: NsdManager.RegistrationListener
        synchronized(this) {
            if (isUnregistering) {
                Log.d(TAG, "Unregistration in progress; queuing service registration")
                pendingReregister = true
                return
            }
            if (registrationListener != null) {
                Log.w(TAG, "Service is already registered or registration is pending")
                return
            }

            listener = createRegistrationListener()
            registrationListener = listener
        }

        acquireMulticastLock()

        val serviceInfo = NsdServiceInfo().apply {
            serviceName = "FamilyLinkBuddy-$deviceId"
            serviceType = SERVICE_TYPE
            port = PORT
            setAttribute("deviceId", deviceId)
            setAttribute("version", version)
        }

        try {
            val manager = nsdManager
            if (manager == null) {
                Log.w(TAG, "NsdManager unavailable; skipping registerService")
                synchronized(this) {
                    if (registrationListener === listener) {
                        registrationListener = null
                    }
                }
                releaseMulticastLock()
                return
            }
            manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
            Log.d(TAG, "Initiated NSD service registration: FamilyLinkBuddy-$deviceId type=$SERVICE_TYPE port=$PORT")
        } catch (e: Exception) {
            Log.e(TAG, "Exception during registerService", e)
            synchronized(this) {
                if (registrationListener === listener) {
                    registrationListener = null
                }
            }
            releaseMulticastLock()
        }
    }

    fun unregisterService() {
        var listenerToUnregister: NsdManager.RegistrationListener? = null
        synchronized(this) {
            pendingReregister = false
            val current = registrationListener
            if (current == null) {
                isUnregistering = false
                registeredServiceName = null
                cancelUnregisterTimeoutLocked()
            } else if (!isUnregistering) {
                isUnregistering = true
                listenerToUnregister = current
            }
        }

        if (listenerToUnregister != null) {
            performUnregister(listenerToUnregister!!, releaseLockOnComplete = true)
        } else {
            releaseMulticastLock()
        }
    }

    /**
     * Thread-safely unregisters any active/pending NSD registration and registers a fresh
     * service advertisement on port [PORT]. Handles asynchronous [NsdManager.RegistrationListener.onServiceUnregistered]
     * callbacks so the fresh registration is never skipped due to an in-flight unregistration.
     */
    fun reregisterService() {
        var listenerToUnregister: NsdManager.RegistrationListener? = null
        var shouldRegisterNow = false

        synchronized(this) {
            val current = registrationListener
            if (current == null) {
                if (isUnregistering) {
                    pendingReregister = true
                } else {
                    shouldRegisterNow = true
                }
            } else {
                pendingReregister = true
                if (!isUnregistering) {
                    isUnregistering = true
                    listenerToUnregister = current
                }
            }
        }

        if (shouldRegisterNow) {
            Log.i(TAG, "Re-registering NSD service directly (no active registration)")
            registerService()
            return
        }

        if (listenerToUnregister != null) {
            Log.i(TAG, "Unregistering existing NSD service before fresh re-registration")
            performUnregister(listenerToUnregister!!, releaseLockOnComplete = false)
        }
    }

    fun startNetworkMonitoring() {
        synchronized(this) {
            if (networkCallback != null) {
                Log.d(TAG, "Wi-Fi network monitoring already active")
                return
            }

            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm == null) {
                Log.w(TAG, "ConnectivityManager unavailable; cannot monitor Wi-Fi changes")
                return
            }

            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()

            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val linkProperties = try {
                        cm.getLinkProperties(network)
                    } catch (e: Exception) {
                        null
                    }
                    val ipv4s = extractIpv4Addresses(linkProperties)
                    if (ipv4s.isNotEmpty() || networkChangeController.hasTrackedNetworkOrLoss()) {
                        val result = networkChangeController.onNetworkUpdated(
                            snapshot = WifiNetworkSnapshot(network.networkHandle, ipv4s),
                            isServiceRegistered = isRegisteredOrPending()
                        )
                        Log.d(TAG, "Wi-Fi onAvailable handle=${network.networkHandle} ips=$ipv4s -> ${result.reason} (reregister=${result.shouldReregister})")
                    }
                }

                override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                    val ipv4s = extractIpv4Addresses(linkProperties)
                    val result = networkChangeController.onNetworkUpdated(
                        snapshot = WifiNetworkSnapshot(network.networkHandle, ipv4s),
                        isServiceRegistered = isRegisteredOrPending()
                    )
                    Log.d(TAG, "Wi-Fi onLinkPropertiesChanged handle=${network.networkHandle} ips=$ipv4s -> ${result.reason} (reregister=${result.shouldReregister})")
                }

                override fun onLost(network: Network) {
                    Log.d(TAG, "Wi-Fi onLost handle=${network.networkHandle}")
                    networkChangeController.onNetworkLost(network.networkHandle)
                }
            }

            try {
                cm.registerNetworkCallback(request, callback)
                networkCallback = callback
                Log.d(TAG, "Started Wi-Fi network monitoring for NSD")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to register Wi-Fi network callback", e)
            }
        }
    }

    fun stopNetworkMonitoring() {
        val cm: ConnectivityManager?
        val callbackToUnregister: ConnectivityManager.NetworkCallback?
        synchronized(this) {
            networkChangeController.reset()
            callbackToUnregister = networkCallback
            networkCallback = null
            cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        }

        if (callbackToUnregister != null) {
            try {
                cm?.unregisterNetworkCallback(callbackToUnregister)
                Log.d(TAG, "Stopped Wi-Fi network monitoring for NSD")
            } catch (e: Exception) {
                Log.w(TAG, "Error unregistering Wi-Fi network callback", e)
            }
        }
    }

    private fun createRegistrationListener(): NsdManager.RegistrationListener {
        return object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                synchronized(this@NsdHelper) {
                    if (registrationListener === this) {
                        registeredServiceName = serviceInfo.serviceName
                    }
                }
                Log.i(TAG, "NSD service successfully registered: ${serviceInfo.serviceName} on port ${serviceInfo.port}")
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.e(TAG, "NSD service registration failed for ${serviceInfo.serviceName}: errorCode=$errorCode")
                var shouldReregister = false
                var wasCurrentListener = false
                synchronized(this@NsdHelper) {
                    if (registrationListener === this) {
                        wasCurrentListener = true
                        cancelUnregisterTimeoutLocked()
                        registrationListener = null
                        registeredServiceName = null
                        isUnregistering = false
                        if (pendingReregister) {
                            pendingReregister = false
                            shouldReregister = true
                        }
                    }
                }
                if (shouldReregister) {
                    registerService()
                } else if (wasCurrentListener) {
                    releaseMulticastLock()
                }
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                Log.i(TAG, "NSD service successfully unregistered: ${serviceInfo.serviceName}")
                handleUnregisterCompletion(this)
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.e(TAG, "NSD service unregistration failed for ${serviceInfo.serviceName}: errorCode=$errorCode")
                handleUnregisterCompletion(this)
            }
        }
    }

    private fun handleUnregisterCompletion(listener: NsdManager.RegistrationListener) {
        var shouldReregister = false
        synchronized(this) {
            if (registrationListener === listener) {
                cancelUnregisterTimeoutLocked()
                registrationListener = null
                registeredServiceName = null
                isUnregistering = false
                if (pendingReregister) {
                    pendingReregister = false
                    shouldReregister = true
                }
            }
        }
        if (shouldReregister) {
            registerService()
        }
    }

    private fun performUnregister(
        listener: NsdManager.RegistrationListener,
        releaseLockOnComplete: Boolean
    ) {
        scheduleUnregisterTimeout(listener)
        try {
            val manager = nsdManager
            if (manager == null) {
                Log.w(TAG, "NsdManager unavailable during unregister")
                handleUnregisterCompletion(listener)
                if (releaseLockOnComplete) releaseMulticastLock()
                return
            }
            manager.unregisterService(listener)
            Log.d(TAG, "Initiated NSD service unregistration")
        } catch (e: Exception) {
            Log.e(TAG, "Exception during unregisterService", e)
            handleUnregisterCompletion(listener)
        } finally {
            if (releaseLockOnComplete) {
                releaseMulticastLock()
            }
        }
    }

    private fun scheduleUnregisterTimeout(listener: NsdManager.RegistrationListener) {
        synchronized(this) {
            cancelUnregisterTimeoutLocked()
            val timeoutTask = Runnable {
                var shouldReregister = false
                synchronized(this@NsdHelper) {
                    if (registrationListener === listener && isUnregistering) {
                        Log.w(TAG, "Timed out waiting for onServiceUnregistered; clearing state")
                        registrationListener = null
                        registeredServiceName = null
                        isUnregistering = false
                        unregisterTimeoutRunnable = null
                        if (pendingReregister) {
                            pendingReregister = false
                            shouldReregister = true
                        }
                    }
                }
                if (shouldReregister) {
                    registerService()
                }
            }
            unregisterTimeoutRunnable = timeoutTask
            try {
                mainHandler.postDelayed(timeoutTask, UNREGISTER_TIMEOUT_MS)
            } catch (e: Exception) {
                Log.w(TAG, "Could not schedule unregister timeout", e)
            }
        }
    }

    private fun cancelUnregisterTimeoutLocked() {
        unregisterTimeoutRunnable?.let { runnable ->
            try {
                mainHandler.removeCallbacks(runnable)
            } catch (e: Exception) {
                Log.w(TAG, "Could not cancel unregister timeout", e)
            }
            unregisterTimeoutRunnable = null
        }
    }

    private fun acquireMulticastLock() {
        try {
            synchronized(this) {
                if (multicastLock?.isHeld == true) return
                val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                if (wifiManager == null) {
                    Log.w(TAG, "WifiManager unavailable; skipping MulticastLock")
                    return
                }
                val lock = wifiManager.createMulticastLock("FamilyLinkBuddy:NsdMulticastLock").apply {
                    setReferenceCounted(false)
                    acquire()
                }
                multicastLock = lock
                Log.d(TAG, "Acquired WifiManager.MulticastLock")
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Missing CHANGE_WIFI_MULTICAST_STATE permission for MulticastLock", e)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to acquire MulticastLock", e)
        }
    }

    private fun releaseMulticastLock() {
        try {
            synchronized(this) {
                multicastLock?.let { lock ->
                    if (lock.isHeld) {
                        lock.release()
                        Log.d(TAG, "Released WifiManager.MulticastLock")
                    }
                }
                multicastLock = null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to release MulticastLock", e)
        }
    }
}
