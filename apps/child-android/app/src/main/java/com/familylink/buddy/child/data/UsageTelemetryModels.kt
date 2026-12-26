package com.familylink.buddy.child.data

import org.json.JSONArray
import org.json.JSONObject

const val MAX_RETENTION_DAYS = 30
const val BLOCKED_REASON_BLACKLIST = "blacklist"
const val BLOCKED_REASON_APP_CAP = "app_cap"
const val BLOCKED_REASON_CATEGORY_CAP = "category_cap"
const val BLOCKED_REASON_OUTSIDE_WINDOW = "outside_window"
val TIME_BUCKETS = listOf("morning", "afternoon", "evening", "night")

/**
 * Maps minutes since midnight (`0..1439`, wrapped safely) into a coarse time-of-day bucket:
 * - `06:00–11:59` (`360..719`) -> `"morning"`
 * - `12:00–17:59` (`720..1079`) -> `"afternoon"`
 * - `18:00–21:59` (`1080..1319`) -> `"evening"`
 * - otherwise -> `"night"`
 */
fun resolveTimeOfDayBucket(minutesOfDay: Int): String {
    val normalized = ((minutesOfDay % 1440) + 1440) % 1440
    return when (normalized) {
        in 360..719 -> "morning"
        in 720..1079 -> "afternoon"
        in 1080..1319 -> "evening"
        else -> "night"
    }
}

data class CategoryDailyTelemetry(
    val id: String,
    val name: String,
    val usageSeconds: Long = 0L,
    val limitMinutes: Int = 0,
    val bonusMinutes: Int = 0,
    val capHitCount: Int = 0,
    val outsideWindowCount: Int = 0
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("usageSeconds", usageSeconds.coerceAtLeast(0L))
        put("limitMinutes", limitMinutes.coerceAtLeast(0))
        put("bonusMinutes", bonusMinutes)
        put("capHitCount", capHitCount.coerceAtLeast(0))
        put("outsideWindowCount", outsideWindowCount.coerceAtLeast(0))
    }

    companion object {
        fun fromJson(json: JSONObject): CategoryDailyTelemetry = CategoryDailyTelemetry(
            id = json.optString("id", ""),
            name = json.optString("name", json.optString("id", "")),
            usageSeconds = json.optLong("usageSeconds", 0L).coerceAtLeast(0L),
            limitMinutes = json.optInt("limitMinutes", 0).coerceAtLeast(0),
            bonusMinutes = json.optInt("bonusMinutes", 0),
            capHitCount = json.optInt("capHitCount", 0).coerceAtLeast(0),
            outsideWindowCount = json.optInt("outsideWindowCount", 0).coerceAtLeast(0)
        )
    }
}

data class PackageDailyTelemetry(
    val packageName: String,
    val appName: String,
    val usageSeconds: Long = 0L,
    val limitMinutes: Int = 0,
    val blockedBlacklistCount: Int = 0,
    val blockedAppCapCount: Int = 0,
    val blockedCategoryCapCount: Int = 0,
    val blockedOutsideWindowCount: Int = 0
) {
    val totalBlockedAttempts: Int
        get() = blockedBlacklistCount.coerceAtLeast(0) +
            blockedAppCapCount.coerceAtLeast(0) +
            blockedCategoryCapCount.coerceAtLeast(0) +
            blockedOutsideWindowCount.coerceAtLeast(0)

    fun toJson(): JSONObject = JSONObject().apply {
        put("packageName", packageName)
        put("appName", appName.ifBlank { packageName })
        put("usageSeconds", usageSeconds.coerceAtLeast(0L))
        put("limitMinutes", limitMinutes.coerceAtLeast(0))
        put("blockedBlacklistCount", blockedBlacklistCount.coerceAtLeast(0))
        put("blockedAppCapCount", blockedAppCapCount.coerceAtLeast(0))
        put("blockedCategoryCapCount", blockedCategoryCapCount.coerceAtLeast(0))
        put("blockedOutsideWindowCount", blockedOutsideWindowCount.coerceAtLeast(0))
        put("totalBlockedAttempts", totalBlockedAttempts)
    }

    companion object {
        fun fromJson(json: JSONObject): PackageDailyTelemetry {
            val pkg = json.optString("packageName", "")
            val appName = json.optString("appName", pkg).ifBlank { pkg }
            return PackageDailyTelemetry(
                packageName = pkg,
                appName = appName,
                usageSeconds = json.optLong("usageSeconds", 0L).coerceAtLeast(0L),
                limitMinutes = json.optInt("limitMinutes", 0).coerceAtLeast(0),
                blockedBlacklistCount = json.optInt("blockedBlacklistCount", 0).coerceAtLeast(0),
                blockedAppCapCount = json.optInt("blockedAppCapCount", 0).coerceAtLeast(0),
                blockedCategoryCapCount = json.optInt("blockedCategoryCapCount", 0).coerceAtLeast(0),
                blockedOutsideWindowCount = json.optInt("blockedOutsideWindowCount", 0).coerceAtLeast(0)
            )
        }
    }
}

data class DailyUsageSnapshot(
    val date: String,
    val categories: Map<String, CategoryDailyTelemetry> = emptyMap(),
    val packages: Map<String, PackageDailyTelemetry> = emptyMap(),
    val timeOfDayBucketsSeconds: Map<String, Long> = emptyMap(),
    val globalTimeBankDeltaMinutes: Int = 0
) {
    /**
     * Total foreground usage seconds for the day.
     * Sums category pool usage when any category entries exist; otherwise sums per-package usage.
     */
    val totalUsageSeconds: Long
        get() = if (categories.isNotEmpty()) {
            categories.values.sumOf { it.usageSeconds.coerceAtLeast(0L) }
        } else {
            packages.values.sumOf { it.usageSeconds.coerceAtLeast(0L) }
        }

    /**
     * Double-count-free count of blocked attempts for the day.
     * Every blocked event increments its package counter and (when applicable) its category counter,
     * so summing [PackageDailyTelemetry.totalBlockedAttempts] counts each debounced block event once.
     */
    val totalBlockedAttempts: Int
        get() = packages.values.sumOf { it.totalBlockedAttempts }

    fun toJson(maxPackages: Int = 25): JSONObject {
        val bucketsObj = JSONObject()
        for (bucket in TIME_BUCKETS) {
            bucketsObj.put(bucket, (timeOfDayBucketsSeconds[bucket] ?: 0L).coerceAtLeast(0L))
        }

        val categoriesArray = JSONArray()
        categories.values
            .sortedWith(compareByDescending<CategoryDailyTelemetry> { it.usageSeconds }.thenBy { it.name })
            .forEach { categoriesArray.put(it.toJson()) }

        val sortedPackages = packages.values
            .sortedWith(
                compareByDescending<PackageDailyTelemetry> { it.usageSeconds }
                    .thenByDescending { it.totalBlockedAttempts }
                    .thenBy { it.packageName }
            )
        val safeMax = maxPackages.coerceAtLeast(0)
        val selectedPackages = sortedPackages.filterIndexed { index, pkg ->
            index < safeMax || pkg.totalBlockedAttempts > 0
        }
        val packagesArray = JSONArray()
        selectedPackages.forEach { packagesArray.put(it.toJson()) }

        return JSONObject().apply {
            put("date", date)
            put("totalUsageSeconds", totalUsageSeconds)
            put("totalBlockedAttempts", totalBlockedAttempts)
            put("globalTimeBankDeltaMinutes", globalTimeBankDeltaMinutes)
            put("timeOfDayBucketsSeconds", bucketsObj)
            put("categories", categoriesArray)
            put("packages", packagesArray)
        }
    }

    companion object {
        fun fromJson(json: JSONObject): DailyUsageSnapshot {
            val date = json.optString("date", "")
            val categories = linkedMapOf<String, CategoryDailyTelemetry>()
            val catArray = json.optJSONArray("categories")
            if (catArray != null) {
                for (i in 0 until catArray.length()) {
                    val obj = catArray.optJSONObject(i) ?: continue
                    val cat = CategoryDailyTelemetry.fromJson(obj)
                    if (cat.id.isNotBlank()) {
                        categories[cat.id] = cat
                    }
                }
            }

            val packages = linkedMapOf<String, PackageDailyTelemetry>()
            val pkgArray = json.optJSONArray("packages")
            if (pkgArray != null) {
                for (i in 0 until pkgArray.length()) {
                    val obj = pkgArray.optJSONObject(i) ?: continue
                    val pkg = PackageDailyTelemetry.fromJson(obj)
                    if (pkg.packageName.isNotBlank()) {
                        packages[pkg.packageName] = pkg
                    }
                }
            }

            val buckets = linkedMapOf<String, Long>()
            for (bucket in TIME_BUCKETS) {
                buckets[bucket] = 0L
            }
            val bucketsObj = json.optJSONObject("timeOfDayBucketsSeconds")
            if (bucketsObj != null) {
                for (bucket in TIME_BUCKETS) {
                    buckets[bucket] = bucketsObj.optLong(bucket, 0L).coerceAtLeast(0L)
                }
            }

            return DailyUsageSnapshot(
                date = date,
                categories = categories,
                packages = packages,
                timeOfDayBucketsSeconds = buckets,
                globalTimeBankDeltaMinutes = json.optInt("globalTimeBankDeltaMinutes", 0)
            )
        }
    }
}
