package com.familylink.buddy.child

import com.familylink.buddy.child.data.AppLimitsManager
import com.familylink.buddy.child.data.AppRules
import com.familylink.buddy.child.data.AppUsage
import com.familylink.buddy.child.data.CategoryConfig
import com.familylink.buddy.child.data.FamilyTimeData
import com.familylink.buddy.child.data.FamilyTimeRepository
import com.familylink.buddy.child.data.TimeBankState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FamilyTimeDataTest {

    @Test
    fun testSerializationDeserialization() {
        val usages = listOf(
            AppUsage("com.google.android.youtube", "YouTube", 15, 30),
            AppUsage("com.mojang.minecraftpe", "Minecraft", 20, 60)
        )
        val serialized = FamilyTimeRepository.serializeAppUsages(usages)
        val deserialized = FamilyTimeRepository.deserializeAppUsages(serialized)

        assertEquals(2, deserialized.size)
        assertEquals("com.google.android.youtube", deserialized[0].packageName)
        assertEquals("YouTube", deserialized[0].appName)
        assertEquals(15, deserialized[0].usedMinutes)
        assertEquals(30, deserialized[0].limitMinutes)
        assertEquals(15, deserialized[0].remainingMinutes)

        assertEquals("com.mojang.minecraftpe", deserialized[1].packageName)
        assertEquals(40, deserialized[1].remainingMinutes)
    }

    @Test
    fun testPreserveNonSystemAppLimits() {
        // Mock currentData in DataStore containing Minecraft limit
        val currentAppUsages = listOf(
            AppUsage("com.google.android.youtube", "YouTube", 15, 30),
            AppUsage("com.mojang.minecraftpe", "Minecraft", 20, 60)
        )

        // Mock new app list query (Minecraft is not installed, so it is missing from launcher apps list)
        val updatedAppUsages = listOf(
            AppUsage("com.google.android.youtube", "YouTube", 10, 30) // youtube is installed, minecraft is not
        )

        // Run the preservation logic
        val updatedPackageNames = updatedAppUsages.map { it.packageName }.toSet()
        val preservedUsages = currentAppUsages.filter {
            it.packageName !in updatedPackageNames && it.limitMinutes < 1440
        }
        val finalAppUsages = updatedAppUsages + preservedUsages

        // Verify that Minecraft is preserved and not deleted
        assertEquals(2, finalAppUsages.size)
        
        val youtube = finalAppUsages.first { it.packageName == "com.google.android.youtube" }
        assertEquals(10, youtube.usedMinutes) // updated usage
        assertEquals(30, youtube.limitMinutes)

        val minecraft = finalAppUsages.first { it.packageName == "com.mojang.minecraftpe" }
        assertEquals(20, minecraft.usedMinutes) // preserved usage
        assertEquals(60, minecraft.limitMinutes) // preserved limit!
    }

    @Test
    fun testSafeRemainingMinutesAndLegacyCsvDeserialization() {
        assertEquals(0, FamilyTimeData(totalRemainingMinutes = -5).safeRemainingMinutes)
        assertEquals(0, FamilyTimeData(totalRemainingMinutes = 0).safeRemainingMinutes)
        assertEquals(18, FamilyTimeData(totalRemainingMinutes = 18).safeRemainingMinutes)

        assertEquals(0, AppUsage("com.a", "A", usedMinutes = 40, limitMinutes = 30).remainingMinutes)
        assertEquals(0, AppUsage("com.a", "A", usedMinutes = 30, limitMinutes = 30).remainingMinutes)
        assertEquals(12, AppUsage("com.a", "A", usedMinutes = 18, limitMinutes = 30).remainingMinutes)

        // Legacy CSV format + edge cases
        val legacy = FamilyTimeRepository.deserializeAppUsages(
            "com.a;App A;12;30|malformed;entry|com.b;App B;bad;45"
        )
        assertEquals(2, legacy.size)
        assertEquals(AppUsage("com.a", "App A", 12, 30), legacy[0])
        assertEquals(AppUsage("com.b", "App B", 0, 45), legacy[1])

        assertTrue(FamilyTimeRepository.deserializeAppUsages("").isEmpty())
        assertTrue(FamilyTimeRepository.deserializeAppUsages("[]").isEmpty())
        assertTrue(FamilyTimeRepository.deserializeAppUsages("[not valid json").isEmpty())
    }

    @Test
    fun testParseActiveDaysCsvAndFallbackTimeBankUpdate() {
        val defaultWeekdays = listOf(1, 2, 3, 4, 5)
        assertEquals(defaultWeekdays, FamilyTimeRepository.parseActiveDaysCsv(null, defaultWeekdays))
        assertTrue(FamilyTimeRepository.parseActiveDaysCsv("", defaultWeekdays).isEmpty())
        assertTrue(FamilyTimeRepository.parseActiveDaysCsv("   ", defaultWeekdays).isEmpty())
        assertEquals(listOf(1, 3, 5, 7), FamilyTimeRepository.parseActiveDaysCsv("1, 3, bad, 5 , 7", defaultWeekdays))

        val current = FamilyTimeData(
            totalRemainingMinutes = 20,
            totalLimitMinutes = 60,
            lastUpdatedMillis = 100L,
            baseLimitMinutes = 60
        )
        // Zero delta returns identical instance
        assertEquals(
            current,
            FamilyTimeRepository.computeFallbackTimeBankUpdate(current, TimeBankState(todayDeltaMinutes = 10, deltaDate = "2026-12-13"), 0, "2026-12-13", 999L)
        )

        // Matching date applies effectiveTodayDelta & fallbackDeltaAmount
        val plus = FamilyTimeRepository.computeFallbackTimeBankUpdate(
            current = current,
            timeBankState = TimeBankState(todayDeltaMinutes = 15, deltaDate = "2026-12-13"),
            fallbackDeltaAmount = 15,
            todayDate = "2026-12-13",
            nowMillis = 500L
        )
        assertEquals(15, plus.timeBankDeltaMinutes)
        assertEquals(75, plus.totalLimitMinutes)
        assertEquals(35, plus.totalRemainingMinutes)
        assertEquals(500L, plus.lastUpdatedMillis)

        // Stale deltaDate resets todayDeltaMinutes to 0; large negative delta clamps >= 0
        val clamped = FamilyTimeRepository.computeFallbackTimeBankUpdate(
            current = current,
            timeBankState = TimeBankState(todayDeltaMinutes = -100, deltaDate = "2026-12-12"),
            fallbackDeltaAmount = -50,
            todayDate = "2026-12-13",
            nowMillis = 600L
        )
        assertEquals(0, clamped.timeBankDeltaMinutes)
        assertEquals(60, clamped.totalLimitMinutes)
        assertEquals(0, clamped.totalRemainingMinutes)
    }

    @Test
    fun testAppUsageEffectiveRemainingMinutes_withCategoryRemaining() {
        // With categoryRemainingMinutes >= 0, effective remaining is clamped to category pool
        val app = AppUsage("com.game", "Game", usedMinutes = 18, limitMinutes = 30,
            categoryId = "cat_shared", categoryName = "Shared", categoryRemainingMinutes = 3, hasIndividualCap = false)
        assertEquals(3, app.effectiveRemainingMinutes)

        // When categoryRemainingMinutes is -1 (unknown), effective = regular remaining
        val appUnknown = AppUsage("com.game", "Game", usedMinutes = 18, limitMinutes = 30,
            categoryId = "", categoryName = "", categoryRemainingMinutes = -1, hasIndividualCap = false)
        assertEquals(12, appUnknown.effectiveRemainingMinutes) // 30 - 18 = 12

        // When remaining > categoryRemaining, effective clamps to categoryRemaining
        val appClamp = AppUsage("com.game", "Game", usedMinutes = 5, limitMinutes = 30,
            categoryId = "cat_shared", categoryName = "Shared", categoryRemainingMinutes = 7, hasIndividualCap = false)
        assertEquals(7, appClamp.effectiveRemainingMinutes) // min(25, 7) = 7

        // When usedMinutes >= limitMinutes, remaining = 0, effective = 0
        val appUsedUp = AppUsage("com.game", "Game", usedMinutes = 30, limitMinutes = 30,
            categoryId = "cat_shared", categoryName = "Shared", categoryRemainingMinutes = 5, hasIndividualCap = false)
        assertEquals(0, appUsedUp.effectiveRemainingMinutes)
    }

    @Test
    fun testComputeSyncedFamilyTimeDataDeduplicationPerAppCapAndNegativeClamp() {
        val manager = AppLimitsManager()
        val sharedPkg = "com.shared.app"
        val otherPkg = "com.other.app"
        val cat1 = CategoryConfig(
            id = "cat1",
            name = "Games",
            dailyMinutes = 30,
            packages = setOf(sharedPkg),
            perAppLimitsMinutes = mapOf(sharedPkg to 15)
        )
        val cat2 = CategoryConfig(
            id = "cat2",
            name = "Video",
            dailyMinutes = 20,
            packages = setOf(sharedPkg, otherPkg)
        )
        manager.updateRules(AppRules(categories = listOf(cat1, cat2)))
        manager.setCategoryUsageSeconds("cat1", 40 * 60L) // exceeds 30m -> clamps remaining to 0
        manager.setCategoryUsageSeconds("cat2", 5 * 60L)
        manager.setPackageUsageSeconds(sharedPkg, 10 * 60L)
        manager.setPackageUsageSeconds(otherPkg, 5 * 60L)
        // Global delta -15m -> cat1 effective = 15m, cat2 effective = 5m (remaining = 0 on both)
        manager.adjustGlobalTimeBankDelta(-15)

        val synced = FamilyTimeRepository.computeSyncedFamilyTimeData(
            appLimitsManager = manager,
            existingAppUsages = listOf(AppUsage(sharedPkg, "Shared App", 0, 0))
        )

        assertEquals(50, synced.baseLimitMinutes)
        assertEquals(20, synced.totalLimitMinutes) // 15 + 5
        assertEquals(0, synced.totalRemainingMinutes) // clamped >= 0
        assertEquals(-30, synced.timeBankDeltaMinutes) // 20 - 50

        // sharedPkg appears only once (deduplicated) and uses per-app cap (15) from cat1
        assertEquals(2, synced.appUsages.size)
        val sharedUsage = synced.appUsages.first { it.packageName == sharedPkg }
        assertEquals("Shared App", sharedUsage.appName)
        assertEquals(10, sharedUsage.usedMinutes)
        assertEquals(15, sharedUsage.limitMinutes)

        val otherUsage = synced.appUsages.first { it.packageName == otherPkg }
        assertEquals(5, otherUsage.usedMinutes)
        assertEquals(5, otherUsage.limitMinutes)
    }

    @Test
    fun testWalletDepositDoesNotMutateFallbackPoolWhileActivationDoes() {
        val current = FamilyTimeData(
            totalRemainingMinutes = 25,
            totalLimitMinutes = 60,
            lastUpdatedMillis = 100L,
            baseLimitMinutes = 60
        )
        // Wallet deposit leaves todayDeltaMinutes = 0 and fallbackDeltaAmount = 0 -> pool untouched
        val afterDeposit = FamilyTimeRepository.computeFallbackTimeBankUpdate(
            current = current,
            timeBankState = TimeBankState(balance = 40, todayDeltaMinutes = 0, deltaDate = "2026-12-15"),
            fallbackDeltaAmount = 0,
            todayDate = "2026-12-15",
            nowMillis = 200L
        )
        assertEquals(current, afterDeposit)

        // Kid activates 15 coins -> todayDeltaMinutes = 15, fallbackDeltaAmount = 15 -> pool gains +15m
        val afterActivation = FamilyTimeRepository.computeFallbackTimeBankUpdate(
            current = current,
            timeBankState = TimeBankState(balance = 25, todayDeltaMinutes = 15, deltaDate = "2026-12-15"),
            fallbackDeltaAmount = 15,
            todayDate = "2026-12-15",
            nowMillis = 300L
        )
        assertEquals(15, afterActivation.timeBankDeltaMinutes)
        assertEquals(75, afterActivation.totalLimitMinutes)
        assertEquals(40, afterActivation.totalRemainingMinutes)
    }

    @Test
    fun testCategorySummaryAndExtendedAppUsageSerializationAndBackwardsCompat() {
        val categories = listOf(
            com.familylink.buddy.child.data.CategoryTimeSummary(
                id = "cat-games",
                name = "Games",
                icon = "sports_esports",
                usedMinutes = 12,
                baseLimitMinutes = 30,
                effectiveLimitMinutes = 35,
                remainingMinutes = 23,
                appCount = 7,
                timeWindowEnabled = true,
                allowedTimeWindowLabel = "15:00 – 19:00",
                isOutsideTimeWindow = false
            ),
            com.familylink.buddy.child.data.CategoryTimeSummary(
                id = "cat-learning",
                name = "Learning",
                usedMinutes = 10,
                baseLimitMinutes = 60,
                effectiveLimitMinutes = 60,
                remainingMinutes = 50,
                appCount = 3
            )
        )
        val serializedCats = FamilyTimeRepository.serializeCategorySummaries(categories)
        val restoredCats = FamilyTimeRepository.deserializeCategorySummaries(serializedCats)
        assertEquals(categories, restoredCats)
        assertTrue(FamilyTimeRepository.deserializeCategorySummaries("").isEmpty())
        assertTrue(FamilyTimeRepository.deserializeCategorySummaries("[]").isEmpty())
        assertTrue(FamilyTimeRepository.deserializeCategorySummaries("{broken").isEmpty())

        val usages = listOf(
            AppUsage(
                packageName = "com.game.one",
                appName = "Game 1",
                usedMinutes = 12,
                limitMinutes = 35,
                categoryId = "cat-games",
                categoryName = "Games",
                categoryRemainingMinutes = 23,
                hasIndividualCap = false,
                lastUsedMillis = 1_700_000_500_000L
            ),
            AppUsage(
                packageName = "com.game.capped",
                appName = "Capped Game",
                usedMinutes = 5,
                limitMinutes = 15,
                categoryId = "cat-games",
                categoryName = "Games",
                categoryRemainingMinutes = 23,
                hasIndividualCap = true,
                lastUsedMillis = 1_700_000_900_000L
            )
        )
        val restoredUsages = FamilyTimeRepository.deserializeAppUsages(
            FamilyTimeRepository.serializeAppUsages(usages)
        )
        assertEquals(usages, restoredUsages)

        // Legacy JSON without new fields still deserializes cleanly with defaults
        val legacyJson = """[{"pkg":"com.old","name":"Old App","used":7,"limit":30}]"""
        val legacyRestored = FamilyTimeRepository.deserializeAppUsages(legacyJson)
        assertEquals(1, legacyRestored.size)
        assertEquals("", legacyRestored[0].categoryId)
        assertEquals("", legacyRestored[0].categoryName)
        assertEquals(-1, legacyRestored[0].categoryRemainingMinutes)
        assertEquals(false, legacyRestored[0].hasIndividualCap)
        assertEquals(0L, legacyRestored[0].lastUsedMillis)
    }

    @Test
    fun testComputeSyncedFamilyTimeDataMultiCategoryAndLastUsedPersistence() {
        var currentDay = "2026-12-27"
        var nowMs = 1_700_000_000_000L
        val prefs = ManagersAndServicesLogicTest.InMemorySharedPreferences()
        val manager = AppLimitsManager(currentDateProvider = { currentDay }).apply {
            setTimeMillisProvider { nowMs }
        }
        val gamePackages = (1..7).map { "com.game.g$it" }.toSet()
        val learningPackages = (1..3).map { "com.learn.l$it" }.toSet()

        val gamesCat = CategoryConfig(
            id = "cat-games",
            name = "Games",
            dailyMinutes = 30,
            packages = gamePackages,
            perAppLimitsMinutes = mapOf("com.game.g2" to 12)
        )
        val learningCat = CategoryConfig(
            id = "cat-learning",
            name = "Learning",
            dailyMinutes = 60,
            packages = learningPackages
        )
        manager.updateRules(AppRules(categories = listOf(gamesCat, learningCat)), prefs)
        manager.setCategoryUsageSeconds("cat-games", 20 * 60L) // 10 min left
        manager.setCategoryUsageSeconds("cat-learning", 10 * 60L) // 50 min left
        manager.setPackageUsageSeconds("com.game.g1", 15 * 60L)
        manager.setPackageUsageSeconds("com.game.g2", 5 * 60L)
        manager.setPackageUsageSeconds("com.learn.l1", 10 * 60L)

        // Track last-used timestamp via onPackageChanged + onTick + SharedPreferences persistence
        manager.onPackageChanged("com.game.g1", "Game 1")
        nowMs += 5_000L
        manager.onTick(isScreenInteractive = true)
        val g1LastUsed = manager.getPackageLastUsedMillis("com.game.g1")
        assertEquals(nowMs, g1LastUsed)
        manager.saveToPreferences(prefs)

        val synced = FamilyTimeRepository.computeSyncedFamilyTimeData(
            appLimitsManager = manager,
            lastUsedLookup = { pkg ->
                when (pkg) {
                    "com.learn.l1" -> nowMs - 2_000L
                    else -> manager.getPackageLastUsedMillis(pkg)
                }
            }
        )

        assertEquals(90, synced.totalLimitMinutes)
        assertEquals(60, synced.totalRemainingMinutes)
        assertEquals(2, synced.categories.size)

        val gamesSummary = synced.categories.first { it.id == "cat-games" }
        assertEquals("Games", gamesSummary.name)
        assertEquals(30, gamesSummary.effectiveLimitMinutes)
        assertEquals(10, gamesSummary.remainingMinutes)
        assertEquals(7, gamesSummary.appCount)

        val learningSummary = synced.categories.first { it.id == "cat-learning" }
        assertEquals("Learning", learningSummary.name)
        assertEquals(60, learningSummary.effectiveLimitMinutes)
        assertEquals(50, learningSummary.remainingMinutes)
        assertEquals(3, learningSummary.appCount)

        // Every game carries Games' remaining pool (10), never the 60m combined total
        val syncedGames = synced.appUsages.filter { it.categoryId == "cat-games" }
        assertEquals(7, syncedGames.size)
        assertTrue(syncedGames.all { it.categoryRemainingMinutes == 10 })
        val g1 = syncedGames.first { it.packageName == "com.game.g1" }
        assertEquals(false, g1.hasIndividualCap)
        assertEquals(nowMs, g1.lastUsedMillis)
        val g2 = syncedGames.first { it.packageName == "com.game.g2" }
        assertEquals(true, g2.hasIndividualCap)
        assertEquals(12, g2.limitMinutes)

        val l1 = synced.appUsages.first { it.packageName == "com.learn.l1" }
        assertEquals(50, l1.categoryRemainingMinutes)
        assertEquals(nowMs - 2_000L, l1.lastUsedMillis)

        // Midnight rollover clears daily usage seconds but PRESERVES packageLastUsedMillis
        currentDay = "2026-12-28"
        val reloaded = AppLimitsManager(currentDateProvider = { currentDay })
        reloaded.loadFromPreferences(prefs)
        assertEquals(0L, reloaded.getPackageUsageSeconds("com.game.g1"))
        assertEquals(nowMs, reloaded.getPackageLastUsedMillis("com.game.g1"))
    }
}
