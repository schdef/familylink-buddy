package com.familylink.buddy.child.data

data class CategoryTimeSummary(
    val id: String,
    val name: String,
    val icon: String? = null,
    val usedMinutes: Int = 0,
    val baseLimitMinutes: Int = 0,
    val effectiveLimitMinutes: Int = 0,
    val remainingMinutes: Int = 0,
    val appCount: Int = 0,
    val timeWindowEnabled: Boolean = false,
    val allowedTimeWindowLabel: String = "",
    val isOutsideTimeWindow: Boolean = false
) {
    val safeRemainingMinutes: Int get() = remainingMinutes.coerceAtLeast(0)
    val bonusDeltaMinutes: Int get() = effectiveLimitMinutes - baseLimitMinutes
}

data class FamilyTimeData(
    val totalRemainingMinutes: Int = 0,
    val totalLimitMinutes: Int = 0,
    val lastUpdatedMillis: Long = System.currentTimeMillis(),
    val appUsages: List<AppUsage> = emptyList(),
    val timeBankDeltaMinutes: Int = 0,
    val baseLimitMinutes: Int = 0,
    val categories: List<CategoryTimeSummary> = emptyList()
) {
    val safeRemainingMinutes: Int get() = totalRemainingMinutes.coerceAtLeast(0)
}

data class AppUsage(
    val packageName: String,
    val appName: String,
    val usedMinutes: Int,
    val limitMinutes: Int,
    val categoryId: String = "",
    val categoryName: String = "",
    val categoryRemainingMinutes: Int = -1,
    val hasIndividualCap: Boolean = false,
    val lastUsedMillis: Long = 0L
) {
    val remainingMinutes: Int
        get() = (limitMinutes - usedMinutes).coerceAtLeast(0)

    /**
     * Returns the effective remaining minutes for this app considering its category's pool.
     * When categoryRemainingMinutes >= 0, the per-app remaining is clamped to the category's
     * remaining pool (prevents "false positive" when other apps in the same category have
     * consumed time and another category still has minutes available).
     */
    val effectiveRemainingMinutes: Int
        get() = if (categoryRemainingMinutes >= 0) {
            minOf(remainingMinutes, categoryRemainingMinutes)
        } else {
            remainingMinutes
        }
}
