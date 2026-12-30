package com.familylink.buddy.child

import android.content.SharedPreferences
import com.familylink.buddy.child.data.AppUsage
import com.familylink.buddy.child.data.CategoryDailyTelemetry
import com.familylink.buddy.child.data.CategoryTimeSummary
import com.familylink.buddy.child.data.DailyUsageSnapshot
import com.familylink.buddy.child.data.FamilyTimeData
import com.familylink.buddy.child.data.PackageDailyTelemetry
import com.familylink.buddy.child.data.TimeBankState
import com.familylink.buddy.child.ui.CHILD_PIN_KEY
import com.familylink.buddy.child.ui.ChildPinStore
import com.familylink.buddy.child.ui.computeChildSelfDashboardSummary
import com.familylink.buddy.child.ui.sumCategoryCapHits
import com.familylink.buddy.child.ui.sumTotalCapHits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChildSelfDashboardLogicTest {

    private val todayDate = "2026-12-26"

    @Test
    fun testSummaryComputesRemainingBonusAndCapHits() {
        val familyData = FamilyTimeData(
            totalRemainingMinutes = 120,
            totalLimitMinutes = 200,
            appUsages = listOf(
                AppUsage(packageName = "com.a", appName = "App A", usedMinutes = 10, limitMinutes = 30),
                AppUsage(packageName = "com.b", appName = "App B", usedMinutes = 50, limitMinutes = 30),
                AppUsage(packageName = "com.c", appName = "", usedMinutes = 5, limitMinutes = 20)
            )
        )
        val timeBankState = TimeBankState(
            balance = 5,
            todayDeltaMinutes = 30,
            deltaDate = todayDate
        )

        val summary = computeChildSelfDashboardSummary(
            familyData = familyData,
            timeBankState = timeBankState,
            todayDate = todayDate,
            capHitCount = 2
        )

        assertEquals(120, summary.remainingMinutes)
        assertEquals(30, summary.bonusesTodayMinutes)
        assertEquals(2, summary.capHitCount)
        assertEquals(listOf("App A"), summary.remainingApps)
    }

    @Test
    fun testSharedCategoryPoolExhaustedExcludesAppsWithRemainingIndividualMargin() {
        val familyData = FamilyTimeData(
            totalRemainingMinutes = 0,
            totalLimitMinutes = 60,
            appUsages = listOf(
                AppUsage(
                    packageName = "com.game.a",
                    appName = "Game A",
                    usedMinutes = 30,
                    limitMinutes = 60,
                    categoryId = "games",
                    categoryRemainingMinutes = 0,
                    hasIndividualCap = false
                ),
                AppUsage(
                    packageName = "com.game.b",
                    appName = "Game B",
                    usedMinutes = 10,
                    limitMinutes = 30,
                    categoryId = "games",
                    categoryRemainingMinutes = 0,
                    hasIndividualCap = true
                )
            )
        )

        val summary = computeChildSelfDashboardSummary(
            familyData = familyData,
            timeBankState = TimeBankState(),
            todayDate = todayDate,
            capHitCount = 1
        )

        assertEquals(emptyList<String>(), summary.remainingApps)
    }

    @Test
    fun testIndividualCapClampsAgainstSharedCategoryPool() {
        val familyData = FamilyTimeData(
            totalRemainingMinutes = 20,
            totalLimitMinutes = 60,
            appUsages = listOf(
                AppUsage(
                    packageName = "com.capped.exhausted",
                    appName = "Capped Done",
                    usedMinutes = 15,
                    limitMinutes = 15,
                    categoryId = "games",
                    categoryRemainingMinutes = 20,
                    hasIndividualCap = true
                ),
                AppUsage(
                    packageName = "com.capped.ok",
                    appName = "Capped Ok",
                    usedMinutes = 10,
                    limitMinutes = 30,
                    categoryId = "games",
                    categoryRemainingMinutes = 20,
                    hasIndividualCap = true
                ),
                AppUsage(
                    packageName = "com.shared.ok",
                    appName = "Shared Ok",
                    usedMinutes = 5,
                    limitMinutes = 60,
                    categoryId = "games",
                    categoryRemainingMinutes = 20,
                    hasIndividualCap = false
                )
            )
        )

        val summary = computeChildSelfDashboardSummary(
            familyData = familyData,
            timeBankState = TimeBankState(),
            todayDate = todayDate,
            capHitCount = 0
        )

        assertEquals(listOf("Capped Ok", "Shared Ok"), summary.remainingApps)
    }

    @Test
    fun testBlacklistedAndOutsideWindowAppsAreExcluded() {
        val familyData = FamilyTimeData(
            totalRemainingMinutes = 40,
            totalLimitMinutes = 60,
            categories = listOf(
                CategoryTimeSummary(
                    id = "closed",
                    name = "Closed Window",
                    remainingMinutes = 30,
                    timeWindowEnabled = true,
                    isOutsideTimeWindow = true
                ),
                CategoryTimeSummary(
                    id = "open",
                    name = "Open Window",
                    remainingMinutes = 30
                )
            ),
            appUsages = listOf(
                AppUsage(
                    packageName = "com.blocked",
                    appName = "Blocked App",
                    usedMinutes = 0,
                    limitMinutes = 30,
                    categoryId = "open",
                    categoryRemainingMinutes = 30
                ),
                AppUsage(
                    packageName = "com.closed.window",
                    appName = "Outside Window",
                    usedMinutes = 0,
                    limitMinutes = 30,
                    categoryId = "closed",
                    categoryRemainingMinutes = 30
                ),
                AppUsage(
                    packageName = "com.allowed",
                    appName = "Allowed App",
                    usedMinutes = 5,
                    limitMinutes = 30,
                    categoryId = "open",
                    categoryRemainingMinutes = 25
                )
            )
        )

        val summary = computeChildSelfDashboardSummary(
            familyData = familyData,
            timeBankState = TimeBankState(),
            todayDate = todayDate,
            capHitCount = 0,
            blacklistedPackages = setOf("com.blocked")
        )

        assertEquals(listOf("Allowed App"), summary.remainingApps)
    }

    @Test
    fun testSumCategoryCapHitsAggregatesPositiveCounts() {
        val snapshot = DailyUsageSnapshot(
            date = todayDate,
            categories = mapOf(
                "games" to CategoryDailyTelemetry(id = "games", name = "Games", capHitCount = 2),
                "video" to CategoryDailyTelemetry(id = "video", name = "Video", capHitCount = 3),
                "bad" to CategoryDailyTelemetry(id = "bad", name = "Bad", capHitCount = -1)
            )
        )

        assertEquals(5, sumCategoryCapHits(snapshot))
        assertEquals(0, sumCategoryCapHits(null))
    }

    @Test
    fun testSumTotalCapHitsIncludesPerAppCapHits() {
        val snapshot = DailyUsageSnapshot(
            date = todayDate,
            categories = mapOf(
                "games" to CategoryDailyTelemetry(id = "games", name = "Games", capHitCount = 2)
            ),
            packages = mapOf(
                "com.game.a" to PackageDailyTelemetry(
                    packageName = "com.game.a",
                    appName = "Game A",
                    blockedAppCapCount = 3
                ),
                "com.game.b" to PackageDailyTelemetry(
                    packageName = "com.game.b",
                    appName = "Game B",
                    blockedAppCapCount = -2,
                    blockedBlacklistCount = 5
                )
            )
        )

        assertEquals(5, sumTotalCapHits(snapshot))
        assertEquals(0, sumTotalCapHits(null))
    }

    @Test
    fun testBonusPrefersParentGrantedCategoryTimeBankDelta() {
        val familyData = FamilyTimeData(
            totalRemainingMinutes = 75,
            totalLimitMinutes = 75,
            baseLimitMinutes = 60,
            timeBankDeltaMinutes = 15,
            categories = listOf(
                CategoryTimeSummary(id = "games", name = "Games", remainingMinutes = 75)
            )
        )
        val emptyTimeBank = TimeBankState(balance = 0, todayDeltaMinutes = 0, deltaDate = "")

        val summary = computeChildSelfDashboardSummary(
            familyData = familyData,
            timeBankState = emptyTimeBank,
            todayDate = todayDate,
            capHitCount = 0
        )

        assertEquals(15, summary.bonusesTodayMinutes)
    }

    @Test
    fun testNegativeCategoryDeltaClampsToZeroInsteadOfLeakingStaleTimeBank() {
        val familyData = FamilyTimeData(
            totalRemainingMinutes = 45,
            totalLimitMinutes = 45,
            baseLimitMinutes = 60,
            timeBankDeltaMinutes = -15,
            categories = listOf(
                CategoryTimeSummary(id = "games", name = "Games", remainingMinutes = 45)
            )
        )
        val stalePositiveTimeBank = TimeBankState(
            balance = 10,
            todayDeltaMinutes = 20,
            deltaDate = todayDate
        )

        val summary = computeChildSelfDashboardSummary(
            familyData = familyData,
            timeBankState = stalePositiveTimeBank,
            todayDate = todayDate,
            capHitCount = 0
        )

        assertEquals(0, summary.bonusesTodayMinutes)
    }

    @Test
    fun testUninstalledPackagesAreFilteredOut() {
        val familyData = FamilyTimeData(
            totalRemainingMinutes = 30,
            totalLimitMinutes = 60,
            appUsages = listOf(
                AppUsage(packageName = "com.installed", appName = "Installed App", usedMinutes = 10, limitMinutes = 30),
                AppUsage(packageName = "com.removed", appName = "Removed App", usedMinutes = 5, limitMinutes = 30)
            )
        )

        val summary = computeChildSelfDashboardSummary(
            familyData = familyData,
            timeBankState = TimeBankState(),
            todayDate = todayDate,
            capHitCount = 0,
            isPackageInstalled = { it == "com.installed" }
        )

        assertEquals(listOf("Installed App"), summary.remainingApps)
    }

    @Test
    fun testChildPinStoreValidationAndClear() {
        val prefs = InMemorySharedPreferences()

        assertFalse(ChildPinStore.hasPin(prefs))
        assertNull(ChildPinStore.getPin(prefs))

        assertFalse(ChildPinStore.setPin(prefs, "12"))
        assertFalse(ChildPinStore.setPin(prefs, "12a4"))
        assertFalse(ChildPinStore.setPin(prefs, "12345"))
        assertFalse(ChildPinStore.hasPin(prefs))

        assertTrue(ChildPinStore.setPin(prefs, "2580"))
        assertTrue(ChildPinStore.hasPin(prefs))
        assertEquals("2580", ChildPinStore.getPin(prefs))
        assertEquals("2580", prefs.getString(CHILD_PIN_KEY, null))

        ChildPinStore.clearPin(prefs)
        assertFalse(ChildPinStore.hasPin(prefs))
        assertNull(ChildPinStore.getPin(prefs))
    }

    @Test
    fun testBonusIsZeroWhenDeltaDateMismatch() {
        val familyData = FamilyTimeData(totalRemainingMinutes = 60)
        val timeBankState = TimeBankState(
            balance = 5,
            todayDeltaMinutes = 45,
            deltaDate = "2000-01-01"
        )

        val summary = computeChildSelfDashboardSummary(
            familyData = familyData,
            timeBankState = timeBankState,
            todayDate = todayDate,
            capHitCount = 0
        )

        assertEquals(0, summary.bonusesTodayMinutes)
        assertEquals(60, summary.remainingMinutes)
    }

    @Test
    fun testNegativeRemainingIsClampedToZero() {
        val familyData = FamilyTimeData(totalRemainingMinutes = -5)
        val summary = computeChildSelfDashboardSummary(
            familyData = familyData,
            timeBankState = TimeBankState(),
            todayDate = todayDate,
            capHitCount = 0
        )
        assertEquals(0, summary.remainingMinutes)
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun edit(): SharedPreferences.Editor = EditorImpl(data)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        private class EditorImpl(private val target: MutableMap<String, Any?>) : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                if (key != null) pending[key] = value
                return this
            }
            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor {
                if (key != null) pending[key] = values?.toSet()
                return this
            }
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor {
                if (key != null) pending[key] = value
                return this
            }
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor {
                if (key != null) pending[key] = value
                return this
            }
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor {
                if (key != null) pending[key] = value
                return this
            }
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor {
                if (key != null) pending[key] = value
                return this
            }
            override fun remove(key: String?): SharedPreferences.Editor {
                if (key != null) pending[key] = null
                return this
            }
            override fun clear(): SharedPreferences.Editor {
                clearAll = true
                return this
            }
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
