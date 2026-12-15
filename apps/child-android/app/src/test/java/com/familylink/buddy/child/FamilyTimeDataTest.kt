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
}
