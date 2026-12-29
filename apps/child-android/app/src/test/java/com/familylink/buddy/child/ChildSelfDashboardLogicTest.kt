package com.familylink.buddy.child

import com.familylink.buddy.child.data.AppUsage
import com.familylink.buddy.child.data.FamilyTimeData
import com.familylink.buddy.child.data.TimeBankState
import com.familylink.buddy.child.ui.computeChildSelfDashboardSummary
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
    }}
