package com.familylink.buddy.child

import android.content.SharedPreferences
import android.os.BatteryManager
import com.familylink.buddy.child.data.AppInterceptionResult
import com.familylink.buddy.child.data.AppLimitsManager
import com.familylink.buddy.child.data.AppRules
import com.familylink.buddy.child.data.BLOCKED_REASON_APP_CAP
import com.familylink.buddy.child.data.BLOCKED_REASON_BLACKLIST
import com.familylink.buddy.child.data.BLOCKED_REASON_CATEGORY_CAP
import com.familylink.buddy.child.data.BLOCKED_REASON_OUTSIDE_WINDOW
import com.familylink.buddy.child.data.BatteryStatus
import com.familylink.buddy.child.data.BatteryStatusHelper
import com.familylink.buddy.child.data.CategoryConfig
import com.familylink.buddy.child.data.CategoryDailyTelemetry
import com.familylink.buddy.child.data.DailyUsageSnapshot
import com.familylink.buddy.child.data.MAX_RETENTION_DAYS
import com.familylink.buddy.child.data.PackageDailyTelemetry
import com.familylink.buddy.child.data.TIME_BUCKETS
import com.familylink.buddy.child.data.UsageTelemetryManager
import com.familylink.buddy.child.data.resolveTimeOfDayBucket
import com.familylink.buddy.child.service.LocalHttpServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryStatusAndUsageTelemetryTest {

    // ---- Battery telemetry (#1) ----

    @Test
    fun testParseBatteryIntentExtrasEdgeCases() {
        assertEquals(
            BatteryStatus(batteryLevel = 0, isCharging = false),
            BatteryStatusHelper.parseBatteryIntentExtras(0, 100, BatteryManager.BATTERY_STATUS_DISCHARGING)
        )
        assertEquals(
            BatteryStatus(batteryLevel = 100, isCharging = true),
            BatteryStatusHelper.parseBatteryIntentExtras(100, 100, BatteryManager.BATTERY_STATUS_FULL)
        )
        assertEquals(
            BatteryStatus(batteryLevel = 42, isCharging = true),
            BatteryStatusHelper.parseBatteryIntentExtras(42, 100, BatteryManager.BATTERY_STATUS_CHARGING)
        )
        assertEquals(
            BatteryStatus(batteryLevel = 75, isCharging = false),
            BatteryStatusHelper.parseBatteryIntentExtras(3, 4, BatteryManager.BATTERY_STATUS_NOT_CHARGING)
        )
        assertEquals(
            BatteryStatus(batteryLevel = 100, isCharging = true),
            BatteryStatusHelper.parseBatteryIntentExtras(150, 100, BatteryManager.BATTERY_STATUS_CHARGING)
        )
        assertEquals(
            BatteryStatus(batteryLevel = -1, isCharging = false),
            BatteryStatusHelper.parseBatteryIntentExtras(-1, 100, BatteryManager.BATTERY_STATUS_CHARGING)
        )
        assertEquals(
            BatteryStatus(batteryLevel = -1, isCharging = false),
            BatteryStatusHelper.parseBatteryIntentExtras(50, 0, BatteryManager.BATTERY_STATUS_CHARGING)
        )
        assertEquals(
            BatteryStatus(batteryLevel = -1, isCharging = false),
            BatteryStatusHelper.parseBatteryIntentExtras(50, -10, BatteryManager.BATTERY_STATUS_FULL)
        )
    }

    @Test
    fun testBatteryStatusAppendToJson() {
        val json = JSONObject()
        BatteryStatus(batteryLevel = 83, isCharging = true).appendTo(json)
        assertEquals(83, json.getInt("batteryLevel"))
        assertTrue(json.getBoolean("isCharging"))

        val unknownJson = JSONObject()
        BatteryStatus().appendTo(unknownJson)
        assertEquals(-1, unknownJson.getInt("batteryLevel"))
        assertFalse(unknownJson.getBoolean("isCharging"))
    }

    // ---- Telemetry models (#12) ----

    @Test
    fun testResolveTimeOfDayBucketBoundaries() {
        assertEquals("night", resolveTimeOfDayBucket(0))       // 00:00
        assertEquals("night", resolveTimeOfDayBucket(359))     // 05:59
        assertEquals("morning", resolveTimeOfDayBucket(360))   // 06:00
        assertEquals("morning", resolveTimeOfDayBucket(719))   // 11:59
        assertEquals("afternoon", resolveTimeOfDayBucket(720)) // 12:00
        assertEquals("afternoon", resolveTimeOfDayBucket(1079))// 17:59
        assertEquals("evening", resolveTimeOfDayBucket(1080))  // 18:00
        assertEquals("evening", resolveTimeOfDayBucket(1319))  // 21:59
        assertEquals("night", resolveTimeOfDayBucket(1320))    // 22:00
        assertEquals("night", resolveTimeOfDayBucket(1439))    // 23:59
        assertEquals("morning", resolveTimeOfDayBucket(1440 + 360)) // wrapped
    }

    @Test
    fun testDailyUsageSnapshotJsonRoundTripAndPackageCapPreservesBlocked() {
        val categories = linkedMapOf(
            "games" to CategoryDailyTelemetry(
                id = "games",
                name = "Spiele",
                usageSeconds = 1800L,
                limitMinutes = 45,
                bonusMinutes = 10,
                capHitCount = 2,
                outsideWindowCount = 1
            )
        )
        val packages = linkedMapOf<String, PackageDailyTelemetry>()
        for (i in 1..30) {
            packages["com.example.app$i"] = PackageDailyTelemetry(
                packageName = "com.example.app$i",
                appName = "App $i",
                usageSeconds = (i * 10).toLong(),
                limitMinutes = if (i == 30) 5 else 0
            )
        }
        // Low-usage package that was blocked MUST survive maxPackages truncation
        packages["com.blocked.bad"] = PackageDailyTelemetry(
            packageName = "com.blocked.bad",
            appName = "Blocked App",
            usageSeconds = 0L,
            blockedBlacklistCount = 3
        )
        val buckets = mapOf(
            "morning" to 120L,
            "afternoon" to 1500L,
            "evening" to 180L,
            "night" to 0L
        )
        val snapshot = DailyUsageSnapshot(
            date = "2026-12-25",
            categories = categories,
            packages = packages,
            timeOfDayBucketsSeconds = buckets,
            globalTimeBankDeltaMinutes = 15
        )

        assertEquals(1800L, snapshot.totalUsageSeconds)
        assertEquals(3, snapshot.totalBlockedAttempts)

        val wireJson = snapshot.toJson(maxPackages = 5)
        assertEquals("2026-12-25", wireJson.getString("date"))
        assertEquals(1800L, wireJson.getLong("totalUsageSeconds"))
        assertEquals(3, wireJson.getInt("totalBlockedAttempts"))
        assertEquals(15, wireJson.getInt("globalTimeBankDeltaMinutes"))

        val serializedPkgs = wireJson.getJSONArray("packages")
        assertEquals(6, serializedPkgs.length()) // top 5 + 1 blocked package
        val names = (0 until serializedPkgs.length()).map { serializedPkgs.getJSONObject(it).getString("packageName") }
        assertTrue(names.contains("com.example.app30"))
        assertTrue(names.contains("com.example.app26"))
        assertTrue(names.contains("com.blocked.bad"))

        val roundTrip = DailyUsageSnapshot.fromJson(wireJson)
        assertEquals("2026-12-25", roundTrip.date)
        assertEquals(15, roundTrip.globalTimeBankDeltaMinutes)
        assertEquals(1800L, roundTrip.categories["games"]?.usageSeconds)
        assertEquals(10, roundTrip.categories["games"]?.bonusMinutes)
        assertEquals(2, roundTrip.categories["games"]?.capHitCount)
        assertEquals(1, roundTrip.categories["games"]?.outsideWindowCount)
        assertEquals(3, roundTrip.packages["com.blocked.bad"]?.blockedBlacklistCount)
        assertEquals(1500L, roundTrip.timeOfDayBucketsSeconds["afternoon"])
        for (b in TIME_BUCKETS) {
            assertTrue(roundTrip.timeOfDayBucketsSeconds.containsKey(b))
        }
    }

    @Test
    fun testTotalUsageSecondsFallsBackToPackagesWhenNoCategories() {
        val snapshot = DailyUsageSnapshot(
            date = "2026-12-25",
            categories = emptyMap(),
            packages = mapOf(
                "a" to PackageDailyTelemetry("a", "A", usageSeconds = 120L),
                "b" to PackageDailyTelemetry("b", "B", usageSeconds = 240L)
            )
        )
        assertEquals(360L, snapshot.totalUsageSeconds)
    }

    // ---- UsageTelemetryManager (#12) ----

    @Test
    fun testRetentionPruningKeepsExactly30DaysInclusive() {
        val prefs = InMemorySharedPreferences()
        val manager = UsageTelemetryManager(
            currentDateProvider = { "2026-12-31" },
            currentTimeMillisProvider = { 10_000L }
        )

        // Seed 35 consecutive days ending on 2026-12-31:
        // Day 0 = 2026-12-31 (kept), Day 29 = 2026-12-02 (kept), Day 30 = 2026-12-01 (pruned)
        val dates = listOf(
            "2026-11-27", // 34 days ago - pruned
            "2026-11-30", // 31 days ago - pruned
            "2026-12-01", // 30 days ago - pruned
            "2026-12-02", // 29 days ago - kept (boundary)
            "2026-12-20", // 11 days ago - kept
            "2026-12-31"  // 0 days ago - kept
        )
        dates.forEach { d ->
            manager.recordTimeOfDayTick(d, minutesOfDay = 600, seconds = 60L)
        }
        val pruned = manager.pruneOlderThanDays("2026-12-31", MAX_RETENTION_DAYS)
        assertEquals(3, pruned)
        assertFalse(manager.hasSnapshot("2026-11-27"))
        assertFalse(manager.hasSnapshot("2026-11-30"))
        assertFalse(manager.hasSnapshot("2026-12-01"))
        assertTrue(manager.hasSnapshot("2026-12-02"))
        assertTrue(manager.hasSnapshot("2026-12-20"))
        assertTrue(manager.hasSnapshot("2026-12-31"))

        // Archive persistence round-trip
        manager.saveToPreferences(prefs)
        val reloaded = UsageTelemetryManager(currentDateProvider = { "2026-12-31" })
        reloaded.loadFromPreferences(prefs)
        assertEquals(3, reloaded.getAllSnapshots().size)
        assertTrue(reloaded.hasSnapshot("2026-12-02"))
        assertEquals(60L, reloaded.getSnapshot("2026-12-02")?.timeOfDayBucketsSeconds?.get("morning"))
    }

    @Test
    fun testBlockedAttemptDebounceCooldown() {
        val tm = UsageTelemetryManager(
            currentDateProvider = { "2026-12-26" },
            blockEventCooldownMs = 5_000L
        )

        assertTrue(
            tm.recordBlockedAttempt(
                date = "2026-12-26",
                reason = BLOCKED_REASON_CATEGORY_CAP,
                packageName = "com.roblox.client",
                appName = "Roblox",
                categoryId = "games",
                categoryName = "Spiele",
                limitMinutes = 30,
                nowMs = 1_000L
            )
        )
        // Same (date, pkg, reason) inside 5s cooldown -> debounced
        assertFalse(
            tm.recordBlockedAttempt(
                date = "2026-12-26",
                reason = BLOCKED_REASON_CATEGORY_CAP,
                packageName = "com.roblox.client",
                appName = "Roblox",
                categoryId = "games",
                categoryName = "Spiele",
                limitMinutes = 30,
                nowMs = 5_999L
            )
        )
        // Different reason for same package -> recorded immediately
        assertTrue(
            tm.recordBlockedAttempt(
                date = "2026-12-26",
                reason = BLOCKED_REASON_OUTSIDE_WINDOW,
                packageName = "com.roblox.client",
                appName = "Roblox",
                categoryId = "games",
                categoryName = "Spiele",
                limitMinutes = 30,
                nowMs = 2_000L
            )
        )
        // Same reason at exactly 5s elapsed -> recorded
        assertTrue(
            tm.recordBlockedAttempt(
                date = "2026-12-26",
                reason = BLOCKED_REASON_CATEGORY_CAP,
                packageName = "com.roblox.client",
                appName = "Roblox",
                categoryId = "games",
                categoryName = "Spiele",
                limitMinutes = 30,
                nowMs = 6_000L
            )
        )

        val snap = tm.getSnapshot("2026-12-26")
        assertNotNull(snap)
        assertEquals(2, snap!!.packages["com.roblox.client"]?.blockedCategoryCapCount)
        assertEquals(1, snap.packages["com.roblox.client"]?.blockedOutsideWindowCount)
        assertEquals(3, snap.totalBlockedAttempts)
        assertEquals(2, snap.categories["games"]?.capHitCount)
        assertEquals(1, snap.categories["games"]?.outsideWindowCount)
    }

    @Test
    fun testBuildTelemetryResponseClampsDaysAndMergesLiveManager() {
        var today = "2026-12-26" // Saturday (ISO day 6)
        var nowMs = 100_000L
        val tm = UsageTelemetryManager(
            currentDateProvider = { today },
            currentTimeMillisProvider = { nowMs }
        )
        tm.recordTimeOfDayTick("2026-12-24", 480, 300L)
        tm.recordTimeOfDayTick("2026-12-25", 900, 600L)

        val limits = AppLimitsManager(
            currentDateProvider = { today },
            currentMinutesOfDayProvider = { 1000 }
        )
        limits.setTimeMillisProvider { nowMs }
        limits.setTelemetryManagerForTesting(tm)
        limits.updateRules(
            AppRules(
                categories = listOf(
                    CategoryConfig(
                        id = "games",
                        name = "Spiele",
                        dailyMinutes = 30,
                        dailyLimitsByDay = mapOf(6 to 60),
                        packages = setOf("com.roblox.client"),
                        perAppLimitsMinutes = mapOf("com.roblox.client" to 20)
                    )
                )
            )
        )
        limits.onPackageChanged("com.roblox.client", "Roblox")
        limits.onTick(isScreenInteractive = true)
        limits.onTick(isScreenInteractive = true)
        limits.addBonusMinutes("games", 10)
        limits.adjustGlobalTimeBankDelta(5)

        val clampedLow = tm.buildTelemetryResponseJson(daysRequested = 0, liveManager = limits)
        assertEquals("success", clampedLow.getString("status"))
        assertEquals(1, clampedLow.getInt("daysRequested"))
        assertEquals(30, clampedLow.getInt("retentionDays"))
        assertEquals("2026-12-26", clampedLow.getString("todayDate"))
        assertEquals(1, clampedLow.getJSONArray("days").length())

        val todayJson = clampedLow.getJSONArray("days").getJSONObject(0)
        assertEquals("2026-12-26", todayJson.getString("date"))
        assertEquals(2L, todayJson.getLong("totalUsageSeconds"))
        assertEquals(5, todayJson.getInt("globalTimeBankDeltaMinutes"))
        val catJson = todayJson.getJSONArray("categories").getJSONObject(0)
        assertEquals("games", catJson.getString("id"))
        assertEquals(60, catJson.getInt("limitMinutes")) // Saturday override
        assertEquals(10, catJson.getInt("bonusMinutes"))
        val pkgJson = todayJson.getJSONArray("packages").getJSONObject(0)
        assertEquals("Roblox", pkgJson.getString("appName"))
        assertEquals(20, pkgJson.getInt("limitMinutes"))
        assertEquals(2L, pkgJson.getLong("usageSeconds"))
        assertEquals(2L, todayJson.getJSONObject("timeOfDayBucketsSeconds").getLong("afternoon"))

        val clampedHigh = tm.buildTelemetryResponseJson(daysRequested = 99, liveManager = limits)
        assertEquals(30, clampedHigh.getInt("daysRequested"))
        val daysArr = clampedHigh.getJSONArray("days")
        assertEquals(3, daysArr.length())
        assertEquals("2026-12-24", daysArr.getJSONObject(0).getString("date"))
        assertEquals("2026-12-25", daysArr.getJSONObject(1).getString("date"))
        assertEquals("2026-12-26", daysArr.getJSONObject(2).getString("date"))

        // Endpoint auth + query clamping checks
        assertFalse(LocalHttpServer.isAuthorizedRequest("/usage_telemetry", "tok_123", null))
        assertFalse(LocalHttpServer.isAuthorizedRequest("/usage_telemetry", "tok_123", "wrong"))
        assertTrue(LocalHttpServer.isAuthorizedRequest("/usage_telemetry", "tok_123", "tok_123"))
        assertEquals(30, LocalHttpServer.clampUsageTelemetryDays(null))
        assertEquals(1, LocalHttpServer.clampUsageTelemetryDays("0"))
        assertEquals(7, LocalHttpServer.clampUsageTelemetryDays("7"))
        assertEquals(30, LocalHttpServer.clampUsageTelemetryDays("120"))
    }

    // ---- AppLimitsManager integration (#12) ----

    @Test
    fun testMidnightRolloverArchivesClosingDayBeforeClearing() {
        var today = "2026-12-25" // Friday (ISO day 5)
        var minutesOfDay = 1100 // 18:20 -> evening
        var nowMs = 1_000_000L

        val tm = UsageTelemetryManager(
            currentDateProvider = { today },
            currentTimeMillisProvider = { nowMs },
            blockEventCooldownMs = 5_000L
        )
        val limits = AppLimitsManager(
            currentDateProvider = { today },
            currentMinutesOfDayProvider = { minutesOfDay }
        )
        limits.setTimeMillisProvider { nowMs }
        limits.setTelemetryManagerForTesting(tm)

        limits.updateRules(
            AppRules(
                blacklistedPackages = setOf("com.bad.app"),
                categories = listOf(
                    CategoryConfig(
                        id = "games",
                        name = "Spiele",
                        dailyMinutes = 1,
                        dailyLimitsByDay = mapOf(5 to 1),
                        packages = setOf("com.game.a", "com.game.b"),
                        perAppLimitsMinutes = mapOf("com.game.a" to 1),
                        timeWindowEnabled = true,
                        allowedStartHour = 18,
                        allowedStartMinute = 0,
                        allowedEndHour = 20,
                        allowedEndMinute = 0
                    )
                )
            )
        )

        // 1. Blacklist hit
        assertTrue(limits.onPackageChanged("com.bad.app", "Bad App") is AppInterceptionResult.BlockedBlacklist)

        // 2. Outside-window hit (17:50)
        minutesOfDay = 17 * 60 + 50
        nowMs += 10_000L
        assertTrue(limits.onPackageChanged("com.game.a", "Game A") is AppInterceptionResult.BlockedOutsideTimeWindow)

        // 3. Inside window (18:20), consume 60 ticks -> hits per-app cap
        minutesOfDay = 18 * 60 + 20
        nowMs += 10_000L
        assertTrue(limits.onPackageChanged("com.game.a", "Game A") is AppInterceptionResult.Allowed)
        for (i in 1..59) {
            assertTrue(limits.onTick(isScreenInteractive = true) is AppInterceptionResult.None)
        }
        nowMs += 10_000L
        assertTrue(limits.onTick(isScreenInteractive = true) is AppInterceptionResult.BlockedAppLimit)

        // 4. Switch to Game B -> hits category cap immediately
        nowMs += 10_000L
        assertTrue(limits.onPackageChanged("com.game.b", "Game B") is AppInterceptionResult.BlockedCategoryLimit)

        // 5. Add bonus & global delta on closing day
        limits.addBonusMinutes("games", 15)
        limits.adjustGlobalTimeBankDelta(-5)

        // 6. Midnight rollover to 2026-12-26
        today = "2026-12-26"
        assertTrue(limits.checkMidnightReset())

        // Daily live counters are cleared
        assertEquals(0L, limits.getCategoryUsageSeconds("games"))
        assertEquals(0L, limits.getPackageUsageSeconds("com.game.a"))
        assertEquals(0, limits.getBonusMinutes("games"))
        assertEquals(0, limits.getGlobalTimeBankDeltaMinutes())

        // Closing day snapshot is completely archived
        val archived = tm.getSnapshot("2026-12-25")
        assertNotNull(archived)
        assertEquals(60L, archived!!.totalUsageSeconds)
        assertEquals(4, archived.totalBlockedAttempts)
        assertEquals(-5, archived.globalTimeBankDeltaMinutes)
        assertEquals(60L, archived.timeOfDayBucketsSeconds["evening"])

        val gamesCat = archived.categories["games"]!!
        assertEquals(60L, gamesCat.usageSeconds)
        assertEquals(1, gamesCat.limitMinutes)
        assertEquals(15, gamesCat.bonusMinutes)
        assertEquals(1, gamesCat.capHitCount)
        assertEquals(1, gamesCat.outsideWindowCount)

        assertEquals(1, archived.packages["com.bad.app"]?.blockedBlacklistCount)
        assertEquals("Bad App", archived.packages["com.bad.app"]?.appName)
        assertEquals(1, archived.packages["com.game.a"]?.blockedOutsideWindowCount)
        assertEquals(1, archived.packages["com.game.a"]?.blockedAppCapCount)
        assertEquals(60L, archived.packages["com.game.a"]?.usageSeconds)
        assertEquals(1, archived.packages["com.game.b"]?.blockedCategoryCapCount)
        assertEquals("Game B", archived.packages["com.game.b"]?.appName)

        // Reason constants sanity check
        assertEquals("blacklist", BLOCKED_REASON_BLACKLIST)
        assertEquals("app_cap", BLOCKED_REASON_APP_CAP)
        assertEquals("category_cap", BLOCKED_REASON_CATEGORY_CAP)
        assertEquals("outside_window", BLOCKED_REASON_OUTSIDE_WINDOW)
    }

    @Test
    fun testLoadFromPreferencesArchivesPreviousDayOnBootAfterMidnight() {
        val prefs = InMemorySharedPreferences()
        val editor = prefs.edit()
        editor.putString(
            "key_rules_json",
            AppRules(
                categories = listOf(
                    CategoryConfig(id = "video", name = "Videos", dailyMinutes = 45, packages = setOf("com.video.app"))
                )
            ).toJson()
        )
        editor.putString("key_last_date", "2026-12-25")
        editor.putString("key_category_usage", JSONObject().put("video", 900L).toString())
        editor.putString("key_package_usage", JSONObject().put("com.video.app", 900L).toString())
        editor.putString("key_bonus_minutes", JSONObject().put("video", 10).toString())
        editor.putInt("key_global_time_bank_delta", 5)
        editor.apply()

        val tm = UsageTelemetryManager(currentDateProvider = { "2026-12-26" })
        val limits = AppLimitsManager(currentDateProvider = { "2026-12-26" })
        limits.setTelemetryManagerForTesting(tm)
        limits.loadFromPreferences(prefs)

        // Yesterday archived cleanly before reset
        val yesterday = tm.getSnapshot("2026-12-25")
        assertNotNull(yesterday)
        assertEquals(900L, yesterday!!.categories["video"]?.usageSeconds)
        assertEquals(10, yesterday.categories["video"]?.bonusMinutes)
        assertEquals(5, yesterday.globalTimeBankDeltaMinutes)
        assertEquals(900L, yesterday.packages["com.video.app"]?.usageSeconds)

        // Today cleared
        assertEquals(0L, limits.getCategoryUsageSeconds("video"))
        assertEquals(0, limits.getGlobalTimeBankDeltaMinutes())
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? =
            (data[key] as? String) ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? MutableSet<String>) ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun edit(): SharedPreferences.Editor = InMemoryEditor(data)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        private class InMemoryEditor(private val target: MutableMap<String, Any?>) : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) pending[key] = values }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) {
                    target.clear()
                    clearAll = false
                }
                pending.forEach { (k, v) ->
                    if (v == null) target.remove(k) else target[k] = v
                }
                pending.clear()
            }
        }
    }
}
