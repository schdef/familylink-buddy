package com.familylink.buddy.child

import com.familylink.buddy.child.data.TimeBankHelper
import com.familylink.buddy.child.data.TimeBankState
import com.familylink.buddy.child.data.TimeBankTransaction
import com.familylink.buddy.child.data.BonusTask
import com.familylink.buddy.child.data.RewardItem
import com.familylink.buddy.child.data.RewardClaim
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar

class TimeBankDataTest {

    @Test
    fun testTimeBankStateDefaults() {
        val state = TimeBankState()
        assertFalse(state.isEnabled)
        assertFalse(state.isChildVisible)
        assertEquals(0, state.balance)
    }

    @Test
    fun testBonusTaskConstruction() {
        val task = BonusTask(
            id = "task-123",
            title = "Zimmer aufräumen",
            emoji = "🧹",
            reward = 15,
            hasDuration = true,
            durationMinutes = 20,
            status = "IN_PROGRESS"
        )
        assertEquals("task-123", task.id)
        assertEquals("Zimmer aufräumen", task.title)
        assertEquals("🧹", task.emoji)
        assertEquals(15, task.reward)
        assertTrue(task.hasDuration)
        assertEquals(20, task.durationMinutes)
        assertEquals("IN_PROGRESS", task.status)
    }

    @Test
    fun testRewardItemConstruction() {
        val reward = RewardItem(
            id = "reward-1",
            title = "1 Std. Minecraft",
            emoji = "🎮",
            cost = 50
        )
        assertEquals("reward-1", reward.id)
        assertEquals("1 Std. Minecraft", reward.title)
        assertEquals("🎮", reward.emoji)
        assertEquals(50, reward.cost)
    }

    @Test
    fun testRewardClaimConstruction() {
        val claim = RewardClaim(
            id = "claim-5",
            rewardId = "reward-1",
            title = "1 Std. Minecraft",
            emoji = "🎮",
            cost = 50,
            status = "PENDING",
            claimedAt = 1680000000L
        )
        assertEquals("claim-5", claim.id)
        assertEquals("reward-1", claim.rewardId)
        assertEquals("1 Std. Minecraft", claim.title)
        assertEquals("🎮", claim.emoji)
        assertEquals(50, claim.cost)
        assertEquals("PENDING", claim.status)
        assertEquals(1680000000L, claim.claimedAt)
        assertNull(claim.fulfilledAt)
    }

    @Test
    fun testLowCoinsThresholdLogic() {
        val balancesToTest = listOf(0, 1, 3, 5, 6, 10)
        val expectedLowWarning = listOf(false, true, true, true, false, false)

        balancesToTest.forEachIndexed { idx, balance ->
            val isLow = balance in 1..5
            assertEquals(expectedLowWarning[idx], isLow)
        }
    }

    @Test
    fun testTimeBankSignedAdjustmentsTodayDeltaAndTransactionHistory() {
        val initialState = TimeBankState(isEnabled = true, isChildVisible = true, balance = 10)
        val today = "2026-11-29"

        // 1. Positive award (+15m)
        val (afterPlus, txAfterPlus) = TimeBankHelper.applyAdjustment(
            currentState = initialState,
            currentTransactions = emptyList(),
            amount = 15,
            description = "Zimmer aufgeräumt",
            emoji = "🧹",
            todayDate = today,
            timestamp = 1000L,
            transactionId = "tx-1"
        )
        assertEquals(25, afterPlus.balance)
        assertEquals(15, afterPlus.todayDeltaMinutes)
        assertEquals(15, afterPlus.effectiveTodayDelta(today))
        assertEquals(1, txAfterPlus.size)
        assertEquals("MANUAL_AWARD", txAfterPlus[0].type)
        assertEquals(15, txAfterPlus[0].amount)
        assertEquals("🧹", txAfterPlus[0].emoji)

        // 2. Negative deduction (-20m)
        val (afterMinus, txAfterMinus) = TimeBankHelper.applyAdjustment(
            currentState = afterPlus,
            currentTransactions = txAfterPlus,
            amount = -20,
            description = "Zu spät schlafen",
            emoji = "⚠️",
            todayDate = today,
            timestamp = 2000L,
            transactionId = "tx-2"
        )
        assertEquals(5, afterMinus.balance)
        assertEquals(-5, afterMinus.todayDeltaMinutes)
        assertEquals(-5, afterMinus.effectiveTodayDelta(today))
        assertEquals(2, txAfterMinus.size)
        assertEquals("MANUAL_DEDUCT", txAfterMinus[0].type)
        assertEquals(-20, txAfterMinus[0].amount)

        // 3. Serialization roundtrip
        val serialized = TimeBankTransaction.serializeList(txAfterMinus)
        val deserialized = TimeBankTransaction.deserializeList(serialized)
        assertEquals(2, deserialized.size)
        assertEquals("tx-2", deserialized[0].id)
        assertEquals("tx-1", deserialized[1].id)

        // 4. Next day rollover resets effectiveTodayDelta to 0 before applying new delta;
        // balance clamps at >= 0 while todayDeltaMinutes remains signed
        val tomorrow = "2026-11-30"
        assertEquals(0, afterMinus.effectiveTodayDelta(tomorrow))
        val (afterTomorrow, txAfterTomorrow) = TimeBankHelper.applyAdjustment(
            currentState = afterMinus,
            currentTransactions = txAfterMinus,
            amount = -10,
            description = "Abzug",
            emoji = "⚠️",
            todayDate = tomorrow,
            timestamp = 3000L,
            transactionId = "tx-3",
            categoryId = "games"
        )
        assertEquals(0, afterTomorrow.balance)
        assertEquals(-10, afterTomorrow.todayDeltaMinutes)
        assertEquals(-10, afterTomorrow.effectiveTodayDelta(tomorrow))
        assertEquals("games", txAfterTomorrow[0].categoryId)

        // CategoryId survives JSON serialization roundtrip
        val roundtripWithCat = TimeBankTransaction.deserializeList(TimeBankTransaction.serializeList(txAfterTomorrow))
        assertEquals("games", roundtripWithCat[0].categoryId)
        assertNull(roundtripWithCat[1].categoryId)
    }

    @Test
    fun testChildVisibilityGatingRequiresBothEnabledAndChildVisible() {
        assertFalse(TimeBankState(isEnabled = false, isChildVisible = false, balance = 20).shouldShowToChild)
        assertFalse(TimeBankState(isEnabled = true, isChildVisible = false, balance = 20).shouldShowToChild)
        assertFalse(TimeBankState(isEnabled = false, isChildVisible = true, balance = 20).shouldShowToChild)
        assertTrue(TimeBankState(isEnabled = true, isChildVisible = true, balance = 0).shouldShowToChild)
    }

    @Test
    fun testTransactionFromJsonDeserializeEdgesAndApplyAdjustmentFallbacksTruncation() {
        // fromJsonObject defaults & categoryId blank/null handling
        val minimal = TimeBankTransaction.fromJsonObject(JSONObject())
        assertEquals("", minimal.id)
        assertEquals(0L, minimal.timestamp)
        assertEquals("MANUAL_AWARD", minimal.type)
        assertEquals(0, minimal.amount)
        assertEquals("⏳", minimal.emoji)
        assertNull(minimal.categoryId)

        val nullCat = TimeBankTransaction.fromJsonObject(
            JSONObject().put("id", "t1").put("categoryId", JSONObject.NULL)
        )
        assertNull(nullCat.categoryId)

        val blankCat = TimeBankTransaction.fromJsonObject(
            JSONObject().put("id", "t2").put("categoryId", "   ")
        )
        assertNull(blankCat.categoryId)

        // deserializeList edge inputs
        assertTrue(TimeBankTransaction.deserializeList("").isEmpty())
        assertTrue(TimeBankTransaction.deserializeList("   ").isEmpty())
        assertTrue(TimeBankTransaction.deserializeList("[]").isEmpty())
        assertTrue(TimeBankTransaction.deserializeList("{invalid-json").isEmpty())

        // applyAdjustment blank description/emoji fallbacks & blank categoryId
        val (_, posTxs) = TimeBankHelper.applyAdjustment(
            currentState = TimeBankState(),
            currentTransactions = emptyList(),
            amount = 10,
            description = "   ",
            emoji = "",
            todayDate = "2026-12-13",
            timestamp = 100L,
            transactionId = "pos-1",
            categoryId = "   "
        )
        assertEquals("Bonus", posTxs[0].description)
        assertEquals("⏳", posTxs[0].emoji)
        assertNull(posTxs[0].categoryId)

        val (_, negTxs) = TimeBankHelper.applyAdjustment(
            currentState = TimeBankState(balance = 20),
            currentTransactions = posTxs,
            amount = -5,
            description = "",
            emoji = "  ",
            todayDate = "2026-12-13",
            timestamp = 200L,
            transactionId = "neg-1"
        )
        assertEquals("Abzug", negTxs[0].description)
        assertEquals("⚠️", negTxs[0].emoji)

        // 50-item truncation via MAX_STORED_TRANSACTIONS
        val existing50 = (1..TimeBankHelper.MAX_STORED_TRANSACTIONS).map { idx ->
            TimeBankTransaction(id = "old-$idx", amount = 1, date = "2026-12-13")
        }
        val (_, truncated) = TimeBankHelper.applyAdjustment(
            currentState = TimeBankState(balance = 50),
            currentTransactions = existing50,
            amount = 5,
            description = "Newest",
            emoji = "⭐",
            todayDate = "2026-12-13",
            timestamp = 300L,
            transactionId = "newest"
        )
        assertEquals(TimeBankHelper.MAX_STORED_TRANSACTIONS, truncated.size)
        assertEquals("newest", truncated.first().id)
        assertEquals("old-49", truncated.last().id)

        // currentDateString formatting
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 5, 14, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }
        assertEquals("2026-12-05", TimeBankHelper.currentDateString(cal.timeInMillis))
    }
}
