package com.familylink.buddy.child.data

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Thread-safe manager and activity detector for optional Bedtime Activity Alert Notifications.
 *
 * Persists configuration, allowlist pre-seed state, snooze deadline, and bounded offline event
 * queue in [SharedPreferences] (`bedtime_alert_prefs`). Emits on [alertsUpdatedFlow] whenever a
 * new alert event is recorded so `LocalHttpServer`'s SSE stream can push it immediately.
 */
class BedtimeAlertManager(
    private var currentDateProvider: () -> String = {
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    },
    private var currentDayOfWeekProvider: () -> Int = {
        AppLimitsManager.resolveIsoDayOfWeek(
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        )
    },
    private var currentMinutesOfDayProvider: () -> Int = {
        val cal = Calendar.getInstance()
        cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    },
    private var currentTimeMillisProvider: () -> Long = { System.currentTimeMillis() }
) {
    private var appContext: Context? = null
    private var hasLoadedFromPrefs: Boolean = false

    private var config: BedtimeAlertConfig = BedtimeAlertConfig()
    private var hasUserEditedAllowlist: Boolean = false
    private var snoozedUntilMillis: Long = 0L

    // Runtime detector episode state
    private var activeBrowsingPackage: String? = null
    private var activeBrowsingStartedMs: Long = 0L
    private var lastAlertSentMs: Long = 0L
    private var lastAlertReason: String? = null
    private var episodeActive: Boolean = false

    private val queuedEvents = mutableListOf<BedtimeAlertEvent>()

    private val _alertsUpdatedFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    val alertsUpdatedFlow: SharedFlow<Unit> = _alertsUpdatedFlow.asSharedFlow()

    @Synchronized
    fun setContext(context: Context) {
        this.appContext = context.applicationContext
    }

    @Synchronized
    fun getConfig(prefs: SharedPreferences? = null): BedtimeAlertConfig {
        clearExpiredTonightOverrideIfNeeded(prefs)
        return config
    }

    @Synchronized
    fun hasUserEditedAllowlist(): Boolean = hasUserEditedAllowlist

    @Synchronized
    fun getSnoozedUntilMillis(): Long = snoozedUntilMillis

    @Synchronized
    fun setDateProvider(provider: () -> String) {
        currentDateProvider = provider
    }

    @Synchronized
    fun setDayOfWeekProvider(provider: () -> Int) {
        currentDayOfWeekProvider = provider
    }

    @Synchronized
    fun setMinutesOfDayProvider(provider: () -> Int) {
        currentMinutesOfDayProvider = provider
    }

    @Synchronized
    fun setTimeMillisProvider(provider: () -> Long) {
        currentTimeMillisProvider = provider
    }

    @Synchronized
    fun preseedAllowedPackagesIfEmpty(
        detectedPackages: List<String>,
        prefs: SharedPreferences? = null
    ): Boolean {
        if (hasUserEditedAllowlist || config.allowedPackages.isNotEmpty()) {
            return false
        }
        val cleaned = detectedPackages
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        if (cleaned.isEmpty()) {
            return false
        }
        config = config.copy(allowedPackages = cleaned).sanitized()
        persistPreferences(prefs, "preseedAllowedPackagesIfEmpty")
        return true
    }

    @Synchronized
    fun updateConfig(
        newConfig: BedtimeAlertConfig,
        markAllowlistEdited: Boolean = true,
        prefs: SharedPreferences? = null
    ): BedtimeAlertConfig {
        val sanitized = newConfig.sanitized()
        val today = currentDateProvider()
        val effective = if (isTonightOverrideExpired(sanitized, today)) {
            sanitized.copy(tonightOverrideActive = false, tonightOverrideDate = "")
        } else {
            sanitized
        }
        config = effective
        if (markAllowlistEdited) {
            hasUserEditedAllowlist = true
        }
        if (!config.enabled) {
            resetEpisodeState()
        }
        persistPreferences(prefs, "updateConfig")
        return config
    }

    @Synchronized
    fun snooze(
        minutes: Int,
        nowMs: Long = currentTimeMillisProvider(),
        prefs: SharedPreferences? = null
    ): Long {
        val clampedMinutes = minutes.coerceIn(MIN_SNOOZE_MINUTES, MAX_SNOOZE_MINUTES)
        val target = nowMs + clampedMinutes * 60_000L
        snoozedUntilMillis = maxOf(snoozedUntilMillis, target)
        persistPreferences(prefs, "snooze")
        return snoozedUntilMillis
    }

    @Synchronized
    fun isInActiveAlertWindow(
        nowDate: String = currentDateProvider(),
        isoDayOfWeek: Int = currentDayOfWeekProvider(),
        minutesOfDay: Int = currentMinutesOfDayProvider()
    ): Boolean {
        if (!config.enabled) return false
        val effectiveWindow = config.resolveEffectiveWindow(nowDate, isoDayOfWeek) ?: return false
        return effectiveWindow.containsMinutesOfDay(minutesOfDay)
    }

    @Synchronized
    fun evaluateActivity(
        packageName: String?,
        appName: String?,
        isScreenInteractive: Boolean,
        isExemptOwnOrSystem: Boolean,
        nowMs: Long = currentTimeMillisProvider(),
        prefs: SharedPreferences? = null
    ): BedtimeAlertEvent? {
        clearExpiredTonightOverrideIfNeeded(prefs)

        val nowDate = currentDateProvider()
        val isoDay = currentDayOfWeekProvider()
        val minutesOfDay = currentMinutesOfDayProvider()

        if (!config.enabled || !isInActiveAlertWindow(nowDate, isoDay, minutesOfDay)) {
            resetEpisodeState()
            return null
        }

        if (!isScreenInteractive ||
            packageName.isNullOrBlank() ||
            isExemptOwnOrSystem ||
            BedtimeAlertConfig.isClockOrAlarmPackage(packageName)
        ) {
            resetEpisodeState()
            return null
        }

        val normalizedPkg = packageName.trim()
        val resolvedAppName = appName?.trim().takeUnless { it.isNullOrEmpty() } ?: normalizedPkg
        val isAllowedApp = config.allowedPackages.any { it.equals(normalizedPkg, ignoreCase = true) }

        if (nowMs < snoozedUntilMillis) {
            if (isAllowedApp) {
                if (activeBrowsingPackage != normalizedPkg || activeBrowsingStartedMs <= 0L) {
                    activeBrowsingPackage = normalizedPkg
                    activeBrowsingStartedMs = nowMs
                }
            }
            return null
        }

        if (isAllowedApp) {
            if (activeBrowsingPackage != normalizedPkg || activeBrowsingStartedMs <= 0L) {
                activeBrowsingPackage = normalizedPkg
                activeBrowsingStartedMs = nowMs
                episodeActive = false
                lastAlertReason = null
            }
            val elapsedSeconds = ((nowMs - activeBrowsingStartedMs) / 1000L).coerceAtLeast(0L)
            if (elapsedSeconds < config.gracePeriodSeconds) {
                return null
            }
            val repeatIntervalMs = config.repeatIntervalSeconds * 1000L
            val shouldEmit = !episodeActive ||
                lastAlertReason != BedtimeAlertConfig.REASON_ALLOWED_APP_BROWSING ||
                (nowMs - lastAlertSentMs) >= repeatIntervalMs
            if (!shouldEmit) {
                return null
            }
            return recordAndEmitEvent(
                packageName = normalizedPkg,
                appName = resolvedAppName,
                reason = BedtimeAlertConfig.REASON_ALLOWED_APP_BROWSING,
                activeDurationSeconds = elapsedSeconds,
                nowMs = nowMs,
                prefs = prefs
            )
        }

        // Non-allowed foreground app
        if (activeBrowsingPackage != normalizedPkg || activeBrowsingStartedMs <= 0L) {
            activeBrowsingPackage = normalizedPkg
            activeBrowsingStartedMs = nowMs
        }
        val elapsedSeconds = ((nowMs - activeBrowsingStartedMs) / 1000L).coerceAtLeast(0L)
        val repeatIntervalMs = config.repeatIntervalSeconds * 1000L
        val shouldEmit = !episodeActive ||
            lastAlertReason != BedtimeAlertConfig.REASON_NON_ALLOWED_APP ||
            (nowMs - lastAlertSentMs) >= repeatIntervalMs
        if (!shouldEmit) {
            return null
        }
        return recordAndEmitEvent(
            packageName = normalizedPkg,
            appName = resolvedAppName,
            reason = BedtimeAlertConfig.REASON_NON_ALLOWED_APP,
            activeDurationSeconds = elapsedSeconds,
            nowMs = nowMs,
            prefs = prefs
        )
    }

    @Synchronized
    fun getEventsSince(
        sinceMs: Long,
        markDelivered: Boolean = false,
        prefs: SharedPreferences? = null
    ): List<BedtimeAlertEvent> {
        val result = mutableListOf<BedtimeAlertEvent>()
        var changed = false
        for (i in queuedEvents.indices) {
            val event = queuedEvents[i]
            if (event.timestampMs > sinceMs) {
                if (markDelivered && !event.delivered) {
                    val updated = event.copy(delivered = true)
                    queuedEvents[i] = updated
                    result.add(updated)
                    changed = true
                } else {
                    result.add(event)
                }
            }
        }
        if (changed) {
            persistPreferences(prefs, "getEventsSince_markDelivered")
        }
        return result.sortedBy { it.timestampMs }
    }

    @Synchronized
    fun getAllEvents(): List<BedtimeAlertEvent> = queuedEvents.toList()

    @Synchronized
    fun getLatestEventTimestamp(): Long = queuedEvents.maxOfOrNull { it.timestampMs } ?: 0L

    @Synchronized
    fun appendSummaryTo(json: JSONObject) {
        val undeliveredCount = queuedEvents.count { !it.delivered }
        val latest = queuedEvents.maxByOrNull { it.timestampMs }
        val nowDate = currentDateProvider()
        val isoDay = currentDayOfWeekProvider()
        val minutesOfDay = currentMinutesOfDayProvider()

        json.put("bedtimeAlertCount", undeliveredCount)
        json.put("latestBedtimeAlertId", latest?.id ?: "")
        json.put("latestBedtimeAlertPkg", latest?.packageName ?: "")
        json.put("latestBedtimeAlertApp", latest?.appName ?: "")
        json.put("latestBedtimeAlertReason", latest?.reason ?: "")
        json.put("latestBedtimeAlertDurationSec", latest?.activeDurationSeconds ?: 0L)
        json.put("latestBedtimeAlertTs", latest?.timestampMs ?: 0L)
        json.put("bedtimeAlertSnoozedUntilMs", snoozedUntilMillis)
        json.put("bedtimeAlertEnabled", config.enabled)
        json.put("bedtimeAlertInWindow", isInActiveAlertWindow(nowDate, isoDay, minutesOfDay))
    }

    @Synchronized
    fun saveToPreferences(prefs: SharedPreferences) {
        val eventsArray = JSONArray()
        queuedEvents.forEach { eventsArray.put(it.toJson()) }
        prefs.edit()
            .putString(KEY_CONFIG_JSON, config.toJson().toString())
            .putBoolean(KEY_ALLOWLIST_EDITED, hasUserEditedAllowlist)
            .putLong(KEY_SNOOZED_UNTIL_MS, snoozedUntilMillis)
            .putString(KEY_EVENTS_JSON, eventsArray.toString())
            .apply()
    }

    @Synchronized
    fun loadFromPreferences(prefs: SharedPreferences) {
        hasLoadedFromPrefs = true
        hasUserEditedAllowlist = prefs.getBoolean(KEY_ALLOWLIST_EDITED, false)
        snoozedUntilMillis = prefs.getLong(KEY_SNOOZED_UNTIL_MS, 0L)

        val configJsonStr = prefs.getString(KEY_CONFIG_JSON, null)
        config = if (!configJsonStr.isNullOrBlank()) {
            try {
                BedtimeAlertConfig.fromJson(JSONObject(configJsonStr))
            } catch (e: Exception) {
                Log.w(TAG, "Failed parsing bedtime alert config JSON", e)
                BedtimeAlertConfig()
            }
        } else {
            BedtimeAlertConfig()
        }

        val today = currentDateProvider()
        if (isTonightOverrideExpired(config, today)) {
            config = config.copy(tonightOverrideActive = false, tonightOverrideDate = "")
        }

        queuedEvents.clear()
        val eventsJsonStr = prefs.getString(KEY_EVENTS_JSON, null)
        if (!eventsJsonStr.isNullOrBlank()) {
            try {
                val arr = JSONArray(eventsJsonStr)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    queuedEvents.add(BedtimeAlertEvent.fromJson(obj))
                }
                trimQueuedEvents()
            } catch (e: Exception) {
                Log.w(TAG, "Failed parsing bedtime alert events JSON", e)
            }
        }
    }

    private fun recordAndEmitEvent(
        packageName: String,
        appName: String,
        reason: String,
        activeDurationSeconds: Long,
        nowMs: Long,
        prefs: SharedPreferences?
    ): BedtimeAlertEvent {
        val event = BedtimeAlertEvent(
            id = "bta_${nowMs}_${UUID.randomUUID().toString().take(8)}",
            packageName = packageName,
            appName = appName,
            reason = reason,
            activeDurationSeconds = activeDurationSeconds,
            timestampMs = nowMs,
            delivered = false
        )
        queuedEvents.add(event)
        trimQueuedEvents()
        episodeActive = true
        lastAlertSentMs = nowMs
        lastAlertReason = reason
        persistPreferences(prefs, "recordAndEmitEvent")
        _alertsUpdatedFlow.tryEmit(Unit)
        return event
    }

    private fun trimQueuedEvents() {
        while (queuedEvents.size > MAX_QUEUED_EVENTS) {
            queuedEvents.removeAt(0)
        }
    }

    private fun resetEpisodeState() {
        activeBrowsingPackage = null
        activeBrowsingStartedMs = 0L
        lastAlertSentMs = 0L
        lastAlertReason = null
        episodeActive = false
    }

    private fun clearExpiredTonightOverrideIfNeeded(prefs: SharedPreferences?) {
        val today = currentDateProvider()
        if (isTonightOverrideExpired(config, today)) {
            config = config.copy(tonightOverrideActive = false, tonightOverrideDate = "")
            persistPreferences(prefs, "clearExpiredTonightOverride")
        }
    }

    private fun isTonightOverrideExpired(cfg: BedtimeAlertConfig, today: String): Boolean {
        return cfg.tonightOverrideActive &&
            BedtimeAlertConfig.isValidIsoDate(cfg.tonightOverrideDate) &&
            BedtimeAlertConfig.isValidIsoDate(today) &&
            cfg.tonightOverrideDate < today
    }

    private fun persistPreferences(prefs: SharedPreferences?, caller: String) {
        val target = prefs ?: appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        target?.let {
            try {
                saveToPreferences(it)
            } catch (e: Exception) {
                Log.w(TAG, "Failed persisting bedtime alert prefs ($caller)", e)
            }
        }
    }

    companion object {
        private const val TAG = "BedtimeAlertManager"
        const val PREFS_NAME = "bedtime_alert_prefs"
        const val MIN_SNOOZE_MINUTES = 1
        const val MAX_SNOOZE_MINUTES = 120
        const val DEFAULT_SNOOZE_MINUTES = 5

        private const val KEY_CONFIG_JSON = "key_config_json"
        private const val KEY_ALLOWLIST_EDITED = "key_allowlist_edited"
        private const val KEY_SNOOZED_UNTIL_MS = "key_snoozed_until_ms"
        private const val KEY_EVENTS_JSON = "key_events_json"

        @Volatile
        private var instance: BedtimeAlertManager? = null

        fun getInstance(context: Context? = null): BedtimeAlertManager {
            val existing = instance
            if (existing != null) {
                if (context != null) {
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
                return existing
            }

            return synchronized(this) {
                instance ?: BedtimeAlertManager().also { manager ->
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
        fun setInstanceForTesting(manager: BedtimeAlertManager?) {
            synchronized(this) {
                instance = manager
            }
        }

        /**
         * Detects installed audio / audiobook / podcast apps that make good defaults for the
         * bedtime allowlist. Returns `(packageName, label)` pairs sorted alphabetically by label.
         */
        fun detectSuggestedAudioApps(context: Context): List<Pair<String, String>> {
            return try {
                val pm = context.packageManager
                val ownPkg = context.packageName
                val discovered = linkedMapOf<String, String>()

                val intents = listOf(
                    Intent(Intent.ACTION_MAIN, null).apply {
                        addCategory(Intent.CATEGORY_LAUNCHER)
                    },
                    Intent(Intent.ACTION_MAIN, null).apply {
                        addCategory(Intent.CATEGORY_APP_MUSIC)
                    }
                )

                for ((index, intent) in intents.withIndex()) {
                    val isMusicCategoryQuery = index == 1
                    val resolves = try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            pm.queryIntentActivities(
                                intent,
                                PackageManager.ResolveInfoFlags.of(0)
                            )
                        } else {
                            @Suppress("DEPRECATION")
                            pm.queryIntentActivities(intent, 0)
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Error querying activities for audio suggestions", e)
                        emptyList()
                    }

                    for (resolveInfo in resolves) {
                        val pkg = resolveInfo.activityInfo?.packageName?.trim() ?: continue
                        if (pkg.isEmpty() || pkg.equals(ownPkg, ignoreCase = true)) continue
                        if (BedtimeAlertConfig.isClockOrAlarmPackage(pkg) ||
                            AntiTamperDetector.isSettingsApp(pkg)
                        ) {
                            continue
                        }
                        if (!isMusicCategoryQuery && !BedtimeAlertConfig.isKnownAudioApp(pkg)) {
                            continue
                        }
                        if (!discovered.containsKey(pkg)) {
                            val label = try {
                                resolveInfo.loadLabel(pm)?.toString()?.trim()
                                    ?.takeIf { it.isNotEmpty() } ?: pkg
                            } catch (_: Exception) {
                                pkg
                            }
                            discovered[pkg] = label
                        }
                    }
                }

                discovered.entries
                    .sortedBy { it.value.lowercase(Locale.ROOT) }
                    .map { it.key to it.value }
            } catch (e: Exception) {
                Log.w(TAG, "Failed detecting suggested audio apps", e)
                emptyList()
            }
        }
    }
}
