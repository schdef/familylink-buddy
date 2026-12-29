package com.familylink.buddy.child.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Thread-safe manager and watchdog for Always-On Wi-Fi Lock & Tamper Alerts (#10).
 *
 * Persists policy, bounded event history (max [MAX_EVENTS]), active offline episode,
 * and auto-recovery cooldown state in [SharedPreferences] (`connectivity_tamper_prefs`).
 * Emits on [tamperUpdatedFlow] whenever a tamper event is logged, restored, acknowledged,
 * or policy changes so `LocalHttpServer`'s SSE stream can push updates promptly.
 */
class ConnectivityTamperManager(
    private var currentTimeMillisProvider: () -> Long = { System.currentTimeMillis() }
) {
    private var appContext: Context? = null
    private var hasLoadedFromPrefs: Boolean = false

    private var policy: ConnectivityTamperPolicy = ConnectivityTamperPolicy()
    private val events = mutableListOf<ConnectivityTamperEvent>()

    private var activeEventId: String? = null
    private var lastAutoRecoveryAttemptMs: Long = 0L
    private var pendingAutoRecoveryPending: Boolean = false

    private val _tamperUpdatedFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    val tamperUpdatedFlow: SharedFlow<Unit> = _tamperUpdatedFlow.asSharedFlow()

    @Synchronized
    fun setContext(context: Context) {
        this.appContext = context.applicationContext
    }

    @Synchronized
    fun setTimeMillisProvider(provider: () -> Long) {
        currentTimeMillisProvider = provider
    }

    @Synchronized
    fun getPolicy(): ConnectivityTamperPolicy = policy

    @Synchronized
    fun updatePolicy(
        newPolicy: ConnectivityTamperPolicy,
        prefs: SharedPreferences? = null
    ): ConnectivityTamperPolicy {
        policy = newPolicy
        if (!policy.wifiLockEnabled || !policy.autoRecoverWifi) {
            pendingAutoRecoveryPending = false
        }
        persistPreferences(prefs, "updatePolicy")
        _tamperUpdatedFlow.tryEmit(Unit)
        return policy
    }

    @Synchronized
    fun getEvents(): List<ConnectivityTamperEvent> = events.toList()

    @Synchronized
    fun getUnacknowledgedCount(): Int = events.count { !it.acknowledged }

    @Synchronized
    fun getLatestUnacknowledgedEvent(): ConnectivityTamperEvent? =
        events.filter { !it.acknowledged }.maxByOrNull { it.timestampMillis }

    @Synchronized
    fun getLatestEventTimestamp(): Long = events.maxOfOrNull { it.timestampMillis } ?: 0L

    /**
     * Handles a definitive Wi-Fi or Airplane Mode radio state change.
     *
     * Note: Leaving home Wi-Fi range while the Wi-Fi radio remains enabled does NOT invoke
     * this with `isDisabled = true` and therefore never triggers false-positive tamper events.
     */
    @Synchronized
    fun onWifiRadioStateChanged(
        eventType: String,
        isDisabled: Boolean,
        isBedtimeOrManualParentBlocked: Boolean,
        isParentUnlocked: Boolean,
        nowMs: Long = currentTimeMillisProvider(),
        prefs: SharedPreferences? = null
    ): TamperWatchdogAction {
        val normalizedType = if (eventType == ConnectivityTamperEvent.TYPE_AIRPLANE_MODE_ON) {
            ConnectivityTamperEvent.TYPE_AIRPLANE_MODE_ON
        } else {
            ConnectivityTamperEvent.TYPE_WIFI_DISABLED
        }

        if (!isDisabled) {
            // Radio turned back ON (or airplane mode turned OFF): always close any open episode cleanly
            val restored = closeActiveEpisodeIfOpen(nowMs, prefs)
            pendingAutoRecoveryPending = false
            return TamperWatchdogAction(
                shouldTriggerWifiAutoRecovery = false,
                restoredEvent = restored
            )
        }

        // Exempt when policy is disabled, bedtime/manual parent Wi-Fi block is active,
        // or parent has temporarily unlocked with PIN.
        if (!policy.wifiLockEnabled || isBedtimeOrManualParentBlocked || isParentUnlocked) {
            return TamperWatchdogAction()
        }

        // Avoid duplicate event if an episode is already open (e.g. airplane mode also disables Wi-Fi).
        // If airplane mode arrives while a wifi_disabled episode is open, upgrade the type so the
        // more specific cause is preserved.
        val existingIdx = activeEventId?.let { id -> events.indexOfFirst { it.id == id } } ?: -1
        if (existingIdx >= 0) {
            val existing = events[existingIdx]
            var loggedUpgrade: ConnectivityTamperEvent? = null
            val effectiveType = if (existing.type == ConnectivityTamperEvent.TYPE_WIFI_DISABLED &&
                normalizedType == ConnectivityTamperEvent.TYPE_AIRPLANE_MODE_ON
            ) {
                val upgraded = existing.copy(type = ConnectivityTamperEvent.TYPE_AIRPLANE_MODE_ON)
                events[existingIdx] = upgraded
                loggedUpgrade = upgraded
                pendingAutoRecoveryPending = false
                persistPreferences(prefs, "upgradeActiveEventToAirplane")
                _tamperUpdatedFlow.tryEmit(Unit)
                ConnectivityTamperEvent.TYPE_AIRPLANE_MODE_ON
            } else {
                existing.type
            }
            val shouldRecover = maybeScheduleAutoRecovery(effectiveType, nowMs, prefs)
            return TamperWatchdogAction(
                shouldTriggerWifiAutoRecovery = shouldRecover,
                loggedEvent = loggedUpgrade
            )
        }

        val event = ConnectivityTamperEvent(
            id = "tmp_${nowMs}_${UUID.randomUUID().toString().take(8)}",
            type = normalizedType,
            timestampMillis = nowMs
        )
        events.add(event)
        trimEvents()
        activeEventId = event.id

        val shouldRecover = maybeScheduleAutoRecovery(normalizedType, nowMs, prefs)
        persistPreferences(prefs, "onWifiRadioStateChanged_disabled")
        _tamperUpdatedFlow.tryEmit(Unit)

        return TamperWatchdogAction(
            shouldTriggerWifiAutoRecovery = shouldRecover,
            loggedEvent = event
        )
    }

    /**
     * Re-evaluates whether a pending auto-recovery attempt should run now (e.g., on screen on /
     * after keyguard unlock) while respecting the 60s cooldown, Airplane Mode exclusion, and all
     * exemptions.
     */
    @Synchronized
    fun evaluatePendingAutoRecovery(
        isWifiStillDisabled: Boolean,
        isBedtimeOrManualParentBlocked: Boolean,
        isParentUnlocked: Boolean,
        nowMs: Long = currentTimeMillisProvider(),
        prefs: SharedPreferences? = null
    ): TamperWatchdogAction {
        if (!isWifiStillDisabled) {
            val restored = closeActiveEpisodeIfOpen(nowMs, prefs)
            pendingAutoRecoveryPending = false
            return TamperWatchdogAction(restoredEvent = restored)
        }

        val activeEvent = activeEventId?.let { id -> events.firstOrNull { it.id == id } }
        if (!policy.wifiLockEnabled || !policy.autoRecoverWifi ||
            isBedtimeOrManualParentBlocked || isParentUnlocked ||
            activeEvent?.type == ConnectivityTamperEvent.TYPE_AIRPLANE_MODE_ON
        ) {
            pendingAutoRecoveryPending = false
            persistPreferences(prefs, "evaluatePendingAutoRecovery_clear")
            return TamperWatchdogAction()
        }

        if (!pendingAutoRecoveryPending && activeEventId == null) {
            return TamperWatchdogAction()
        }

        val elapsed = nowMs - lastAutoRecoveryAttemptMs
        if (lastAutoRecoveryAttemptMs > 0L && elapsed < AUTO_RECOVERY_COOLDOWN_MS) {
            return TamperWatchdogAction()
        }

        lastAutoRecoveryAttemptMs = nowMs
        pendingAutoRecoveryPending = false
        persistPreferences(prefs, "evaluatePendingAutoRecovery")
        return TamperWatchdogAction(shouldTriggerWifiAutoRecovery = true)
    }

    /**
     * Marks matching events acknowledged by ID and/or `timestampMillis <= upToTimestamp`.
     * If both `eventIds` is null/empty and `upToTimestamp <= 0`, acknowledges all events.
     */
    @Synchronized
    fun acknowledgeEvents(
        upToTimestamp: Long = 0L,
        eventIds: Set<String>? = null,
        prefs: SharedPreferences? = null
    ): Int {
        val hasIds = !eventIds.isNullOrEmpty()
        val ackAll = !hasIds && upToTimestamp <= 0L
        var changedCount = 0

        for (i in events.indices) {
            val event = events[i]
            if (event.acknowledged) continue
            val matches = ackAll ||
                (hasIds && eventIds!!.contains(event.id)) ||
                (upToTimestamp > 0L && event.timestampMillis <= upToTimestamp)
            if (matches) {
                events[i] = event.copy(acknowledged = true)
                changedCount++
            }
        }

        if (changedCount > 0) {
            persistPreferences(prefs, "acknowledgeEvents")
            _tamperUpdatedFlow.tryEmit(Unit)
        }
        return changedCount
    }

    @Synchronized
    fun appendSummaryTo(json: JSONObject) {
        val unackCount = getUnacknowledgedCount()
        val latest = getLatestUnacknowledgedEvent()

        json.put("wifiLockEnabled", policy.wifiLockEnabled)
        json.put("autoRecoverWifi", policy.autoRecoverWifi)
        json.put("unacknowledgedTamperCount", unackCount)
        json.put("latestTamperEventId", latest?.id ?: "")
        json.put("latestTamperEventType", latest?.type ?: "")
        json.put("latestTamperEventTs", latest?.timestampMillis ?: 0L)
        json.put("latestTamperOfflineSec", latest?.offlineDurationSec ?: 0L)
        json.put("latestTamperAutoRecovered", latest?.autoRecovered ?: false)
    }

    @Synchronized
    fun saveToPreferences(prefs: SharedPreferences) {
        val eventsArray = JSONArray()
        events.forEach { eventsArray.put(it.toJson()) }
        prefs.edit()
            .putString(KEY_POLICY_JSON, policy.toJson().toString())
            .putString(KEY_EVENTS_JSON, eventsArray.toString())
            .putString(KEY_ACTIVE_EVENT_ID, activeEventId ?: "")
            .putLong(KEY_LAST_AUTO_RECOVERY_MS, lastAutoRecoveryAttemptMs)
            .putBoolean(KEY_PENDING_AUTO_RECOVERY, pendingAutoRecoveryPending)
            .apply()
    }

    @Synchronized
    fun loadFromPreferences(prefs: SharedPreferences) {
        hasLoadedFromPrefs = true

        val policyStr = prefs.getString(KEY_POLICY_JSON, null)
        policy = if (!policyStr.isNullOrBlank()) {
            try {
                ConnectivityTamperPolicy.fromJson(JSONObject(policyStr))
            } catch (e: Exception) {
                Log.w(TAG, "Failed parsing connectivity tamper policy JSON", e)
                ConnectivityTamperPolicy()
            }
        } else {
            ConnectivityTamperPolicy()
        }

        events.clear()
        val eventsStr = prefs.getString(KEY_EVENTS_JSON, null)
        if (!eventsStr.isNullOrBlank()) {
            try {
                val arr = JSONArray(eventsStr)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    events.add(ConnectivityTamperEvent.fromJson(obj))
                }
                trimEvents()
            } catch (e: Exception) {
                Log.w(TAG, "Failed parsing connectivity tamper events JSON", e)
            }
        }

        val savedActiveId = prefs.getString(KEY_ACTIVE_EVENT_ID, "") ?: ""
        activeEventId = savedActiveId.takeIf { id ->
            id.isNotEmpty() && events.any { it.id == id && it.restoredAtMillis == 0L }
        }
        lastAutoRecoveryAttemptMs = prefs.getLong(KEY_LAST_AUTO_RECOVERY_MS, 0L)
        pendingAutoRecoveryPending = prefs.getBoolean(KEY_PENDING_AUTO_RECOVERY, false)
    }

    private fun maybeScheduleAutoRecovery(
        eventType: String,
        nowMs: Long,
        prefs: SharedPreferences?
    ): Boolean {
        if (!policy.autoRecoverWifi || eventType == ConnectivityTamperEvent.TYPE_AIRPLANE_MODE_ON) {
            return false
        }
        val elapsed = nowMs - lastAutoRecoveryAttemptMs
        if (lastAutoRecoveryAttemptMs > 0L && elapsed < AUTO_RECOVERY_COOLDOWN_MS) {
            pendingAutoRecoveryPending = true
            persistPreferences(prefs, "maybeScheduleAutoRecovery_pending")
            return false
        }
        lastAutoRecoveryAttemptMs = nowMs
        pendingAutoRecoveryPending = false
        persistPreferences(prefs, "maybeScheduleAutoRecovery")
        return true
    }

    private fun closeActiveEpisodeIfOpen(
        nowMs: Long,
        prefs: SharedPreferences?
    ): ConnectivityTamperEvent? {
        val id = activeEventId ?: return null
        val idx = events.indexOfFirst { it.id == id }
        activeEventId = null
        if (idx < 0) return null

        val current = events[idx]
        if (current.restoredAtMillis > 0L) return null

        val durationSec = ((nowMs - current.timestampMillis) / 1000L).coerceAtLeast(0L)
        val withinAttribution = lastAutoRecoveryAttemptMs > 0L &&
            nowMs >= lastAutoRecoveryAttemptMs &&
            (nowMs - lastAutoRecoveryAttemptMs) <= AUTO_RECOVERY_ATTRIBUTION_WINDOW_MS
        val updated = current.copy(
            restoredAtMillis = nowMs,
            offlineDurationSec = durationSec,
            autoRecovered = current.autoRecovered || withinAttribution
        )
        events[idx] = updated
        persistPreferences(prefs, "closeActiveEpisodeIfOpen")
        _tamperUpdatedFlow.tryEmit(Unit)
        return updated
    }

    private fun trimEvents() {
        while (events.size > MAX_EVENTS) {
            val removed = events.removeAt(0)
            if (removed.id == activeEventId) {
                activeEventId = null
            }
        }
    }

    private fun persistPreferences(prefs: SharedPreferences?, caller: String) {
        val target = prefs ?: appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        target?.let {
            try {
                saveToPreferences(it)
            } catch (e: Exception) {
                Log.w(TAG, "Failed persisting connectivity tamper prefs ($caller)", e)
            }
        }
    }

    companion object {
        private const val TAG = "ConnectivityTamperMgr"
        const val PREFS_NAME = "connectivity_tamper_prefs"
        const val MAX_EVENTS = 50
        const val AUTO_RECOVERY_COOLDOWN_MS = 60_000L
        const val AUTO_RECOVERY_ATTRIBUTION_WINDOW_MS = 30_000L

        private const val KEY_POLICY_JSON = "key_policy_json"
        private const val KEY_EVENTS_JSON = "key_events_json"
        private const val KEY_ACTIVE_EVENT_ID = "key_active_event_id"
        private const val KEY_LAST_AUTO_RECOVERY_MS = "key_last_auto_recovery_ms"
        private const val KEY_PENDING_AUTO_RECOVERY = "key_pending_auto_recovery"

        @Volatile
        private var instance: ConnectivityTamperManager? = null

        fun getInstance(context: Context? = null): ConnectivityTamperManager {
            val existing = instance
            if (existing != null) {
                if (context != null && (existing.appContext == null || !existing.hasLoadedFromPrefs)) {
                    synchronized(this) {
                        if (existing.appContext == null) {
                            existing.appContext = context.applicationContext
                        }
                        if (!existing.hasLoadedFromPrefs) {
                            val prefs = context.applicationContext.getSharedPreferences(
                                PREFS_NAME,
                                Context.MODE_PRIVATE
                            )
                            existing.loadFromPreferences(prefs)
                        }
                    }
                }
                return existing
            }

            return synchronized(this) {
                instance ?: ConnectivityTamperManager().also { manager ->
                    if (context != null) {
                        manager.appContext = context.applicationContext
                        val prefs = context.applicationContext.getSharedPreferences(
                            PREFS_NAME,
                            Context.MODE_PRIVATE
                        )
                        manager.loadFromPreferences(prefs)
                    }
                    instance = manager
                }
            }
        }

        @androidx.annotation.VisibleForTesting
        fun setInstanceForTesting(manager: ConnectivityTamperManager?) {
            synchronized(this) {
                instance = manager
            }
        }
    }
}
