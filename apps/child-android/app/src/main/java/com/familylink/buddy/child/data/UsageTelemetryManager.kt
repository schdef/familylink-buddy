package com.familylink.buddy.child.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Local-first 30-day rolling usage telemetry ledger persisted in `SharedPreferences`.
 * Captures per-day category/package usage, configured limits, bonuses, debounced blocked attempts,
 * time-of-day usage buckets, and global Time Bank deltas with zero cloud dependencies.
 */
class UsageTelemetryManager(
    private var currentDateProvider: () -> String = {
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    },
    private var currentTimeMillisProvider: () -> Long = { System.currentTimeMillis() },
    private var blockEventCooldownMs: Long = BLOCK_EVENT_COOLDOWN_MS
) {
    private var appContext: Context? = null
    private var hasLoadedFromPrefs: Boolean = false
    private val lock = Any()
    private val snapshots = linkedMapOf<String, DailyUsageSnapshot>()
    private val lastBlockEventMs = mutableMapOf<String, Long>()

    fun setContext(context: Context) {
        synchronized(lock) {
            appContext = context.applicationContext
        }
    }

    fun setDateProvider(provider: () -> String) {
        synchronized(lock) {
            currentDateProvider = provider
        }
    }

    fun setTimeMillisProvider(provider: () -> Long) {
        synchronized(lock) {
            currentTimeMillisProvider = provider
        }
    }

    fun setBlockEventCooldownMs(cooldownMs: Long) {
        synchronized(lock) {
            blockEventCooldownMs = cooldownMs.coerceAtLeast(0L)
        }
    }

    fun hasSnapshot(date: String): Boolean = synchronized(lock) {
        snapshots.containsKey(date)
    }

    fun getSnapshot(date: String): DailyUsageSnapshot? = synchronized(lock) {
        snapshots[date]
    }

    fun getAllSnapshots(): Map<String, DailyUsageSnapshot> = synchronized(lock) {
        snapshots.toMap()
    }

    /**
     * Accumulates active foreground usage seconds into the matching time-of-day bucket for [date].
     */
    fun recordTimeOfDayTick(date: String, minutesOfDay: Int, seconds: Long = 1L) {
        if (!isValidIsoDate(date) || seconds <= 0L) return
        val bucket = resolveTimeOfDayBucket(minutesOfDay)
        synchronized(lock) {
            val current = snapshots[date] ?: DailyUsageSnapshot(date = date)
            val updatedBuckets = current.timeOfDayBucketsSeconds.toMutableMap()
            for (b in TIME_BUCKETS) {
                if (!updatedBuckets.containsKey(b)) updatedBuckets[b] = 0L
            }
            updatedBuckets[bucket] = (updatedBuckets[bucket] ?: 0L) + seconds
            snapshots[date] = current.copy(timeOfDayBucketsSeconds = updatedBuckets)
        }
    }

    /**
     * Records a blocked launch/tick attempt for [packageName] and (when applicable) [categoryId].
     * Applies per-`(date, packageName, reason)` cooldown debouncing so repeated ticks/window events
     * do not inflate counts. Returns `true` when the event was recorded.
     */
    fun recordBlockedAttempt(
        date: String,
        reason: String,
        packageName: String,
        appName: String,
        categoryId: String? = null,
        categoryName: String? = null,
        limitMinutes: Int = 0,
        nowMs: Long = currentTimeMillisProvider()
    ): Boolean {
        if (!isValidIsoDate(date) || packageName.isBlank()) return false
        val debounceKey = "$date|$packageName|$reason"
        synchronized(lock) {
            val lastTs = lastBlockEventMs[debounceKey]
            if (lastTs != null && blockEventCooldownMs > 0L) {
                val elapsed = nowMs - lastTs
                if (elapsed in 0L until blockEventCooldownMs) {
                    return false
                }
            }
            lastBlockEventMs[debounceKey] = nowMs

            val current = snapshots[date] ?: DailyUsageSnapshot(date = date)
            val displayName = appName.ifBlank { packageName }

            val updatedPackages = current.packages.toMutableMap()
            val existingPkg = updatedPackages[packageName] ?: PackageDailyTelemetry(
                packageName = packageName,
                appName = displayName
            )
            val resolvedPkgName = if (appName.isNotBlank()) appName else existingPkg.appName
            val updatedPkg = when (reason) {
                BLOCKED_REASON_BLACKLIST -> existingPkg.copy(
                    appName = resolvedPkgName,
                    blockedBlacklistCount = existingPkg.blockedBlacklistCount + 1
                )
                BLOCKED_REASON_APP_CAP -> existingPkg.copy(
                    appName = resolvedPkgName,
                    limitMinutes = if (limitMinutes > 0) limitMinutes else existingPkg.limitMinutes,
                    blockedAppCapCount = existingPkg.blockedAppCapCount + 1
                )
                BLOCKED_REASON_CATEGORY_CAP -> existingPkg.copy(
                    appName = resolvedPkgName,
                    blockedCategoryCapCount = existingPkg.blockedCategoryCapCount + 1
                )
                BLOCKED_REASON_OUTSIDE_WINDOW -> existingPkg.copy(
                    appName = resolvedPkgName,
                    blockedOutsideWindowCount = existingPkg.blockedOutsideWindowCount + 1
                )
                else -> existingPkg.copy(appName = resolvedPkgName)
            }
            updatedPackages[packageName] = updatedPkg

            val updatedCategories = current.categories.toMutableMap()
            if (!categoryId.isNullOrBlank() &&
                (reason == BLOCKED_REASON_CATEGORY_CAP || reason == BLOCKED_REASON_OUTSIDE_WINDOW)
            ) {
                val existingCat = updatedCategories[categoryId] ?: CategoryDailyTelemetry(
                    id = categoryId,
                    name = categoryName?.takeIf { it.isNotBlank() } ?: categoryId,
                    limitMinutes = limitMinutes.coerceAtLeast(0)
                )
                val resolvedCatName = categoryName?.takeIf { it.isNotBlank() } ?: existingCat.name
                val resolvedLimit = if (existingCat.limitMinutes > 0) existingCat.limitMinutes else limitMinutes.coerceAtLeast(0)
                updatedCategories[categoryId] = when (reason) {
                    BLOCKED_REASON_CATEGORY_CAP -> existingCat.copy(
                        name = resolvedCatName,
                        limitMinutes = resolvedLimit,
                        capHitCount = existingCat.capHitCount + 1
                    )
                    BLOCKED_REASON_OUTSIDE_WINDOW -> existingCat.copy(
                        name = resolvedCatName,
                        limitMinutes = resolvedLimit,
                        outsideWindowCount = existingCat.outsideWindowCount + 1
                    )
                    else -> existingCat
                }
            }

            snapshots[date] = current.copy(
                categories = updatedCategories,
                packages = updatedPackages
            )
            return true
        }
    }

    /**
     * Merges live counters and configured rules for [date] into the stored snapshot without losing
     * accumulated blocked counts, cap hits, outside-window counts, or time-of-day buckets.
     * Prunes entries strictly older than [MAX_RETENTION_DAYS] and persists to [prefs] (or app prefs).
     */
    fun archiveDay(
        date: String,
        categoryUsageSeconds: Map<String, Long>,
        packageUsageSeconds: Map<String, Long>,
        rules: AppRules,
        bonusMinutes: Map<String, Int>,
        globalTimeBankDeltaMinutes: Int,
        isoDayOfWeek: Int,
        appNames: Map<String, String> = emptyMap(),
        prefs: SharedPreferences? = null
    ) {
        if (!isValidIsoDate(date)) return
        synchronized(lock) {
            val existing = snapshots[date]
            snapshots[date] = mergeSnapshotWithLiveData(
                date = date,
                existing = existing,
                categoryUsageSeconds = categoryUsageSeconds,
                packageUsageSeconds = packageUsageSeconds,
                rules = rules,
                bonusMinutes = bonusMinutes,
                globalTimeBankDeltaMinutes = globalTimeBankDeltaMinutes,
                isoDayOfWeek = isoDayOfWeek,
                appNames = appNames
            )
            val today = currentDateProvider()
            val refDate = pickLaterDate(date, today)
            pruneOlderThanDaysLocked(refDate, MAX_RETENTION_DAYS)
            persistPreferencesLocked(prefs)
        }
    }

    /**
     * Prunes snapshots strictly older than [retentionDays] calendar days ending at [referenceDate]
     * (inclusive). Uses strict UTC `yyyy-MM-dd` day math so exactly `[referenceDate - (retentionDays - 1) .. referenceDate]`
     * is retained.
     */
    fun pruneOlderThanDays(
        referenceDate: String = currentDateProvider(),
        retentionDays: Int = MAX_RETENTION_DAYS
    ): Int = synchronized(lock) {
        pruneOlderThanDaysLocked(referenceDate, retentionDays)
    }

    private fun pruneOlderThanDaysLocked(referenceDate: String, retentionDays: Int): Int {
        val safeRetention = retentionDays.coerceAtLeast(1)
        val refMs = parseUtcMidnightMs(referenceDate) ?: return 0
        val toRemove = snapshots.keys.filter { dateKey ->
            val dayMs = parseUtcMidnightMs(dateKey) ?: return@filter true
            val ageDays = (refMs - dayMs) / MILLIS_PER_DAY
            ageDays >= safeRetention
        }
        toRemove.forEach { dateKey ->
            snapshots.remove(dateKey)
            val prefix = "$dateKey|"
            lastBlockEventMs.keys.removeAll { it.startsWith(prefix) }
        }
        return toRemove.size
    }

    /**
     * Builds the authenticated `GET /usage_telemetry` JSON payload covering up to [daysRequested]
     * calendar days (clamped to `1..30`) ending today, sorted ascending by `date`.
     * When [liveManager] is supplied, today's live counters are merged non-destructively in memory.
     */
    fun buildTelemetryResponseJson(
        daysRequested: Int,
        liveManager: AppLimitsManager? = null,
        nowMs: Long = currentTimeMillisProvider()
    ): JSONObject {
        val safeDays = daysRequested.coerceIn(1, MAX_RETENTION_DAYS)
        val today = currentDateProvider()
        val todayMs = parseUtcMidnightMs(today)

        val liveSnapshotPair: Pair<String, DailyUsageSnapshot>? = if (liveManager != null) {
            liveManager.checkMidnightReset()
            val liveDate = liveManager.getLastEvaluationDate()
            val liveRules = liveManager.getRules()
            val liveCatUsage = liveManager.getAllCategoryUsageSeconds()
            val livePkgUsage = liveManager.getAllPerAppUsageSeconds()
            val liveBonus = liveManager.getAllBonusMinutes()
            val liveDelta = liveManager.getGlobalTimeBankDeltaMinutes()
            val liveAppNames = liveManager.getKnownAppNamesSnapshot()
            val liveIsoDay = AppLimitsManager.resolveIsoDayOfWeek(liveDate)
            synchronized(lock) {
                val merged = mergeSnapshotWithLiveData(
                    date = liveDate,
                    existing = snapshots[liveDate],
                    categoryUsageSeconds = liveCatUsage,
                    packageUsageSeconds = livePkgUsage,
                    rules = liveRules,
                    bonusMinutes = liveBonus,
                    globalTimeBankDeltaMinutes = liveDelta,
                    isoDayOfWeek = liveIsoDay,
                    appNames = liveAppNames
                )
                liveDate to merged
            }
        } else {
            null
        }

        val windowSnapshots = synchronized(lock) {
            val combined = linkedMapOf<String, DailyUsageSnapshot>()
            combined.putAll(snapshots)
            if (liveSnapshotPair != null && isValidIsoDate(liveSnapshotPair.first)) {
                combined[liveSnapshotPair.first] = liveSnapshotPair.second
            }
            combined.values
                .filter { snap ->
                    if (todayMs == null) return@filter true
                    val snapMs = parseUtcMidnightMs(snap.date) ?: return@filter false
                    val ageDays = (todayMs - snapMs) / MILLIS_PER_DAY
                    ageDays in 0L until safeDays.toLong()
                }
                .sortedBy { it.date }
        }

        val daysArray = JSONArray()
        windowSnapshots.forEach { daysArray.put(it.toJson(maxPackages = WIRE_MAX_PACKAGES)) }

        return JSONObject().apply {
            put("status", "success")
            put("daysRequested", safeDays)
            put("retentionDays", MAX_RETENTION_DAYS)
            put("todayDate", today)
            put("generatedAtMs", nowMs)
            put("days", daysArray)
        }
    }

    fun loadFromPreferences(prefs: SharedPreferences) {
        synchronized(lock) {
            hasLoadedFromPrefs = true
            snapshots.clear()
            val raw = prefs.getString(KEY_DAILY_SNAPSHOTS, null)
            if (!raw.isNullOrBlank()) {
                try {
                    val root = JSONObject(raw)
                    val keys = root.keys()
                    while (keys.hasNext()) {
                        val dateKey = keys.next()
                        if (!isValidIsoDate(dateKey)) continue
                        val obj = root.optJSONObject(dateKey) ?: continue
                        val snapshot = DailyUsageSnapshot.fromJson(obj)
                        snapshots[dateKey] = if (snapshot.date == dateKey) snapshot else snapshot.copy(date = dateKey)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error loading usage telemetry snapshots", e)
                }
            }
            pruneOlderThanDaysLocked(currentDateProvider(), MAX_RETENTION_DAYS)
        }
    }

    fun saveToPreferences(prefs: SharedPreferences) {
        synchronized(lock) {
            saveToPreferencesLocked(prefs)
        }
    }

    private fun saveToPreferencesLocked(prefs: SharedPreferences) {
        val root = JSONObject()
        snapshots.toSortedMap().forEach { (dateKey, snapshot) ->
            root.put(dateKey, snapshot.toJson(maxPackages = PERSISTED_MAX_PACKAGES))
        }
        prefs.edit().putString(KEY_DAILY_SNAPSHOTS, root.toString()).apply()
    }

    private fun persistPreferencesLocked(prefs: SharedPreferences?) {
        val target = prefs ?: appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) ?: return
        try {
            saveToPreferencesLocked(target)
        } catch (e: Exception) {
            Log.e(TAG, "Error persisting usage telemetry snapshots", e)
        }
    }

    private fun mergeSnapshotWithLiveData(
        date: String,
        existing: DailyUsageSnapshot?,
        categoryUsageSeconds: Map<String, Long>,
        packageUsageSeconds: Map<String, Long>,
        rules: AppRules,
        bonusMinutes: Map<String, Int>,
        globalTimeBankDeltaMinutes: Int,
        isoDayOfWeek: Int,
        appNames: Map<String, String>
    ): DailyUsageSnapshot {
        val mergedCategories = linkedMapOf<String, CategoryDailyTelemetry>()
        existing?.categories?.forEach { (id, cat) -> mergedCategories[id] = cat }

        val pkgCategoryLimitMap = mutableMapOf<String, Int>()
        rules.categories.forEach { cat ->
            val prev = mergedCategories[cat.id]
            val baseLimit = cat.limitMinutesForDay(isoDayOfWeek)
            val used = categoryUsageSeconds[cat.id] ?: prev?.usageSeconds ?: 0L
            val bonus = bonusMinutes[cat.id] ?: prev?.bonusMinutes ?: 0
            mergedCategories[cat.id] = CategoryDailyTelemetry(
                id = cat.id,
                name = cat.name,
                usageSeconds = used.coerceAtLeast(0L),
                limitMinutes = baseLimit.coerceAtLeast(0),
                bonusMinutes = bonus,
                capHitCount = prev?.capHitCount ?: 0,
                outsideWindowCount = prev?.outsideWindowCount ?: 0
            )
            cat.perAppLimitsMinutes.forEach { (pkg, limitMin) ->
                if (limitMin > 0) {
                    pkgCategoryLimitMap[pkg] = limitMin
                }
            }
        }

        categoryUsageSeconds.forEach { (catId, usedSeconds) ->
            if (!mergedCategories.containsKey(catId)) {
                val prev = existing?.categories?.get(catId)
                mergedCategories[catId] = CategoryDailyTelemetry(
                    id = catId,
                    name = prev?.name ?: catId,
                    usageSeconds = usedSeconds.coerceAtLeast(0L),
                    limitMinutes = prev?.limitMinutes ?: 0,
                    bonusMinutes = bonusMinutes[catId] ?: prev?.bonusMinutes ?: 0,
                    capHitCount = prev?.capHitCount ?: 0,
                    outsideWindowCount = prev?.outsideWindowCount ?: 0
                )
            }
        }

        val mergedPackages = linkedMapOf<String, PackageDailyTelemetry>()
        existing?.packages?.forEach { (pkg, data) ->
            val configuredLimit = pkgCategoryLimitMap[pkg] ?: data.limitMinutes
            val resolvedName = appNames[pkg]?.takeIf { it.isNotBlank() } ?: data.appName
            mergedPackages[pkg] = data.copy(
                appName = resolvedName,
                limitMinutes = configuredLimit.coerceAtLeast(0)
            )
        }

        packageUsageSeconds.forEach { (pkg, usedSeconds) ->
            val prev = mergedPackages[pkg]
            val resolvedName = appNames[pkg]?.takeIf { it.isNotBlank() }
                ?: prev?.appName?.takeIf { it.isNotBlank() }
                ?: pkg
            val configuredLimit = pkgCategoryLimitMap[pkg] ?: prev?.limitMinutes ?: 0
            mergedPackages[pkg] = PackageDailyTelemetry(
                packageName = pkg,
                appName = resolvedName,
                usageSeconds = usedSeconds.coerceAtLeast(0L),
                limitMinutes = configuredLimit.coerceAtLeast(0),
                blockedBlacklistCount = prev?.blockedBlacklistCount ?: 0,
                blockedAppCapCount = prev?.blockedAppCapCount ?: 0,
                blockedCategoryCapCount = prev?.blockedCategoryCapCount ?: 0,
                blockedOutsideWindowCount = prev?.blockedOutsideWindowCount ?: 0
            )
        }

        val buckets = linkedMapOf<String, Long>()
        for (bucket in TIME_BUCKETS) {
            buckets[bucket] = (existing?.timeOfDayBucketsSeconds?.get(bucket) ?: 0L).coerceAtLeast(0L)
        }

        return DailyUsageSnapshot(
            date = date,
            categories = mergedCategories,
            packages = mergedPackages,
            timeOfDayBucketsSeconds = buckets,
            globalTimeBankDeltaMinutes = globalTimeBankDeltaMinutes
        )
    }

    companion object {
        private const val TAG = "UsageTelemetryManager"
        const val PREFS_NAME = "usage_telemetry_prefs"
        const val KEY_DAILY_SNAPSHOTS = "key_daily_snapshots_json"
        const val BLOCK_EVENT_COOLDOWN_MS = 5_000L
        private const val WIRE_MAX_PACKAGES = 25
        private const val PERSISTED_MAX_PACKAGES = 50
        private const val MILLIS_PER_DAY = 86_400_000L
        private val STRICT_ISO_DATE_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}$")

        fun isValidIsoDate(dateStr: String): Boolean =
            parseUtcMidnightMs(dateStr) != null

        internal fun parseUtcMidnightMs(dateStr: String): Long? {
            val trimmed = dateStr.trim()
            if (!STRICT_ISO_DATE_REGEX.matches(trimmed)) return null
            return try {
                val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                    isLenient = false
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                sdf.parse(trimmed)?.time
            } catch (_: Exception) {
                null
            }
        }

        private fun pickLaterDate(a: String, b: String): String {
            val aMs = parseUtcMidnightMs(a) ?: return b
            val bMs = parseUtcMidnightMs(b) ?: return a
            return if (aMs >= bMs) a else b
        }

        @Volatile
        private var instance: UsageTelemetryManager? = null

        fun getInstance(context: Context? = null): UsageTelemetryManager {
            val existing = instance
            if (existing != null) {
                if (context != null) {
                    synchronized(existing.lock) {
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
                instance ?: UsageTelemetryManager().also { manager ->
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
        fun setInstanceForTesting(manager: UsageTelemetryManager?) {
            synchronized(this) {
                instance = manager
            }
        }
    }
}
