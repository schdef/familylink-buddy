package com.familylink.buddy.child

import com.familylink.buddy.child.data.AppUsage
import com.familylink.buddy.child.data.CategoryDailyTelemetry
import com.familylink.buddy.child.data.CategoryTimeSummary
import com.familylink.buddy.child.data.DailyUsageSnapshot
import com.familylink.buddy.child.data.FamilyTimeData
import com.familylink.buddy.child.data.TimeBankState
import com.familylink.buddy.child.ui.computeChildSelfDashboardSummary
import com.familylink.buddy.child.ui.sumCategoryCapHits
import org.junit.Assert.assertEquals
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
}
