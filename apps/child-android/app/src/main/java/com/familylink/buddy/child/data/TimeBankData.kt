package com.familylink.buddy.child.data

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class TimeBankState(
    val isEnabled: Boolean = false,
    val isChildVisible: Boolean = false,
    val balance: Int = 0,
    val todayDeltaMinutes: Int = 0,
    val deltaDate: String = ""
) {
    val shouldShowToChild: Boolean
        get() = isEnabled && isChildVisible

    fun effectiveTodayDelta(todayDate: String): Int =
        if (deltaDate == todayDate) todayDeltaMinutes else 0
}

data class TimeBankTransaction(
    val id: String = "",
    val timestamp: Long = 0,
    val type: String = "MANUAL_AWARD", // BONUS, USAGE, MANUAL_AWARD, MANUAL_DEDUCT, TASK_COMPLETE
    val amount: Int = 0,
    val description: String = "",
    val emoji: String = "⏳",
    val date: String = "",
    val categoryId: String? = null
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("id", id)
        put("timestamp", timestamp)
        put("type", type)
        put("amount", amount)
        put("description", description)
        put("emoji", emoji)
        put("date", date)
        if (!categoryId.isNullOrBlank()) {
            put("categoryId", categoryId)
        }
    }

    companion object {
        fun fromJsonObject(json: JSONObject): TimeBankTransaction = TimeBankTransaction(
            id = json.optString("id", ""),
            timestamp = json.optLong("timestamp", 0L),
            type = json.optString("type", "MANUAL_AWARD"),
            amount = json.optInt("amount", 0),
            description = json.optString("description", ""),
            emoji = json.optString("emoji", "⏳"),
            date = json.optString("date", ""),
            categoryId = if (json.has("categoryId") && !json.isNull("categoryId")) {
                json.optString("categoryId").takeIf { it.isNotBlank() }
            } else null
        )

        fun serializeList(list: List<TimeBankTransaction>): String {
            val array = JSONArray()
            list.forEach { array.put(it.toJsonObject()) }
            return array.toString()
        }

        fun deserializeList(raw: String): List<TimeBankTransaction> {
            if (raw.isBlank() || raw == "[]") return emptyList()
            return try {
                val array = JSONArray(raw)
                (0 until array.length()).map { i ->
                    fromJsonObject(array.getJSONObject(i))
                }
            } catch (e: Exception) {
                emptyList()
            }
        }
    }
}

object TimeBankHelper {
    const val MAX_STORED_TRANSACTIONS = 50

    fun currentDateString(nowMillis: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMillis))

    /**
     * Applies a signed Time Bank adjustment ([amount] != 0) to [currentState] and prepends a
     * [TimeBankTransaction] to [currentTransactions]. Resets [TimeBankState.todayDeltaMinutes]
     * cleanly when [todayDate] rolls over to a new day.
     */
    fun applyAdjustment(
        currentState: TimeBankState,
        currentTransactions: List<TimeBankTransaction>,
        amount: Int,
        description: String,
        emoji: String,
        todayDate: String = currentDateString(),
        timestamp: Long = System.currentTimeMillis(),
        transactionId: String = UUID.randomUUID().toString(),
        categoryId: String? = null,
        defaultBonusDescription: String = "Bonus",
        defaultDeductDescription: String = "Abzug"
    ): Pair<TimeBankState, List<TimeBankTransaction>> {
        val baseTodayDelta = currentState.effectiveTodayDelta(todayDate)
        val newTodayDelta = baseTodayDelta + amount
        val newBalance = (currentState.balance + amount).coerceAtLeast(0)

        val newTx = TimeBankTransaction(
            id = transactionId,
            timestamp = timestamp,
            type = if (amount >= 0) "MANUAL_AWARD" else "MANUAL_DEDUCT",
            amount = amount,
            description = description.ifBlank { if (amount >= 0) defaultBonusDescription else defaultDeductDescription },
            emoji = emoji.ifBlank { if (amount >= 0) "⏳" else "⚠️" },
            date = todayDate,
            categoryId = categoryId?.takeIf { it.isNotBlank() }
        )

        val updatedState = currentState.copy(
            balance = newBalance,
            todayDeltaMinutes = newTodayDelta,
            deltaDate = todayDate
        )
        val updatedTransactions = (listOf(newTx) + currentTransactions).take(MAX_STORED_TRANSACTIONS)
        return updatedState to updatedTransactions
    }
}

data class BonusTask(
    val id: String = "",
    val title: String = "",
    val emoji: String = "📋",
    val reward: Int = 0,
    val hasDuration: Boolean = false,
    val durationMinutes: Int = 0,
    val requiresApproval: Boolean = false,
    val status: String = "AVAILABLE" // AVAILABLE, IN_PROGRESS, PENDING_APPROVAL, COMPLETED
)

data class RewardItem(
    val id: String = "",
    val title: String = "",
    val emoji: String = "🎁",
    val cost: Int = 0
)

data class RewardClaim(
    val id: String = "",
    val rewardId: String = "",
    val title: String = "",
    val emoji: String = "🎁",
    val cost: Int = 0,
    val status: String = "PENDING", // PENDING, FULFILLED
    val claimedAt: Long = 0,
    val fulfilledAt: Long? = null
)
