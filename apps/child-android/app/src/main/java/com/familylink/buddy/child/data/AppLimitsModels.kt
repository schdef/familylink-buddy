package com.familylink.buddy.child.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class CategoryConfig(
    val id: String,
    val name: String,
    val dailyMinutes: Int,
    val packages: Set<String> = emptySet(),
    val icon: String? = null,
    val perAppLimitsMinutes: Map<String, Int> = emptyMap(),
    val timeWindowEnabled: Boolean = false,
    val allowedStartHour: Int = DEFAULT_ALLOWED_START_HOUR,
    val allowedStartMinute: Int = DEFAULT_ALLOWED_START_MINUTE,
    val allowedEndHour: Int = DEFAULT_ALLOWED_END_HOUR,
    val allowedEndMinute: Int = DEFAULT_ALLOWED_END_MINUTE,
    val dailyLimitsByDay: Map<Int, Int> = emptyMap()
) {
    /**
     * Resolves the base daily limit (in minutes) for the given ISO-8601 weekday
     * (`1` = Monday .. `7` = Sunday), falling back to [dailyMinutes] when no
     * per-day override is configured.
     */
    fun limitMinutesForDay(isoDayOfWeek: Int): Int =
        (dailyLimitsByDay[isoDayOfWeek] ?: dailyMinutes).coerceIn(0, MAX_DAILY_MINUTES)
    /**
     * Formats the configured allowed daily window as `"HH:mm – HH:mm"`.
     */
    fun formatAllowedTimeWindow(): String = String.format(
        Locale.US,
        "%02d:%02d \u2013 %02d:%02d",
        allowedStartHour.coerceIn(0, 23),
        allowedStartMinute.coerceIn(0, 59),
        allowedEndHour.coerceIn(0, 23),
        allowedEndMinute.coerceIn(0, 59)
    )

    /**
     * Evaluates whether [minutesOfDay] falls within the half-open `[start, end)` allowed window.
     * Returns `true` when [timeWindowEnabled] is `false` or when start and end times are equal.
     */
    fun isWithinAllowedTimeWindow(minutesOfDay: Int): Boolean {
        if (!timeWindowEnabled) return true
        val startMin = allowedStartHour.coerceIn(0, 23) * 60 + allowedStartMinute.coerceIn(0, 59)
        val endMin = allowedEndHour.coerceIn(0, 23) * 60 + allowedEndMinute.coerceIn(0, 59)
        if (startMin == endMin) return true
        val normalizedNow = ((minutesOfDay % 1440) + 1440) % 1440
        return if (startMin < endMin) {
            normalizedNow in startMin until endMin
        } else {
            normalizedNow >= startMin || normalizedNow < endMin
        }
    }

    fun toMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "name" to name,
        "dailyMinutes" to dailyMinutes,
        "dailyLimitMinutes" to dailyMinutes,
        "packages" to packages.toList(),
        "packageNames" to packages.toList(),
        "icon" to icon,
        "iconName" to icon,
        "perAppLimitsMinutes" to perAppLimitsMinutes,
        "timeWindowEnabled" to timeWindowEnabled,
        "allowedStartHour" to allowedStartHour.coerceIn(0, 23),
        "allowedStartMinute" to allowedStartMinute.coerceIn(0, 59),
        "allowedEndHour" to allowedEndHour.coerceIn(0, 23),
        "allowedEndMinute" to allowedEndMinute.coerceIn(0, 59),
        "dailyLimitsByDay" to sanitizeDailyLimitsByDay(dailyLimitsByDay)
            .toSortedMap()
            .map { (day, min) -> day.toString() to min }
            .toMap()
    )

    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("dailyMinutes", dailyMinutes)
        put("dailyLimitMinutes", dailyMinutes)
        if (icon != null) {
            put("icon", icon)
            put("iconName", icon)
        }
        val pkgsArray = JSONArray()
        packages.forEach { pkgsArray.put(it) }
        put("packages", pkgsArray)
        val pkgNamesArray = JSONArray()
        packages.forEach { pkgNamesArray.put(it) }
        put("packageNames", pkgNamesArray)
        val perAppObj = JSONObject()
        perAppLimitsMinutes.forEach { (pkg, min) -> perAppObj.put(pkg, min) }
        put("perAppLimitsMinutes", perAppObj)
        put("timeWindowEnabled", timeWindowEnabled)
        put("allowedStartHour", allowedStartHour.coerceIn(0, 23))
        put("allowedStartMinute", allowedStartMinute.coerceIn(0, 59))
        put("allowedEndHour", allowedEndHour.coerceIn(0, 23))
        put("allowedEndMinute", allowedEndMinute.coerceIn(0, 59))
        val dailyByDayObj = JSONObject()
        sanitizeDailyLimitsByDay(dailyLimitsByDay)
            .toSortedMap()
            .forEach { (day, min) -> dailyByDayObj.put(day.toString(), min) }
        put("dailyLimitsByDay", dailyByDayObj)
    }

    companion object {
        const val MAX_DAILY_MINUTES = 1440
        const val DEFAULT_ALLOWED_START_HOUR = 15
        const val DEFAULT_ALLOWED_START_MINUTE = 0
        const val DEFAULT_ALLOWED_END_HOUR = 19
        const val DEFAULT_ALLOWED_END_MINUTE = 0

        fun sanitizeDailyLimitsByDay(raw: Map<Int, Int>): Map<Int, Int> {
            val result = mutableMapOf<Int, Int>()
            raw.forEach { (day, min) ->
                if (day in 1..7 && min >= 0) {
                    result[day] = min.coerceAtMost(MAX_DAILY_MINUTES)
                }
            }
            return result
        }

        private fun parseNonNegativeDailyMinutes(value: Any?): Int? {
            if (value == null || value === JSONObject.NULL) return null
            return when (value) {
                is Double -> if (value.isFinite() && value >= 0.0) {
                    if (value >= MAX_DAILY_MINUTES) MAX_DAILY_MINUTES else value.toInt()
                } else {
                    null
                }
                is Float -> if (value.isFinite() && value >= 0f) {
                    if (value >= MAX_DAILY_MINUTES) MAX_DAILY_MINUTES else value.toInt()
                } else {
                    null
                }
                is Long -> if (value >= 0L) value.coerceAtMost(MAX_DAILY_MINUTES.toLong()).toInt() else null
                is Number -> value.toInt().takeIf { it >= 0 }?.coerceAtMost(MAX_DAILY_MINUTES)
                is String -> value.trim().toLongOrNull()
                    ?.takeIf { it >= 0L }
                    ?.coerceAtMost(MAX_DAILY_MINUTES.toLong())
                    ?.toInt()
                else -> null
            }
        }

        fun fromMap(map: Map<String, Any?>): CategoryConfig {
            val id = (map["id"] as? String) ?: ""
            val name = (map["name"] as? String) ?: id
            val dailyMinutes = ((map["dailyMinutes"] as? Number)?.toInt()
                ?: (map["dailyLimitMinutes"] as? Number)?.toInt()
                ?: 0).coerceAtLeast(0)
            val rawPkgs = (map["packages"] as? List<*>) ?: emptyList<Any>()
            val rawPkgNames = (map["packageNames"] as? List<*>) ?: emptyList<Any>()
            val packages = (rawPkgs + rawPkgNames)
                .mapNotNull { it?.toString()?.takeIf { s -> s.isNotBlank() } }
                .toSet()
            val icon = (map["icon"] as? String)?.takeIf { it.isNotBlank() }
                ?: (map["iconName"] as? String)?.takeIf { it.isNotBlank() }
            val rawPerApp = (map["perAppLimitsMinutes"] as? Map<*, *>) ?: emptyMap<Any, Any>()
            val perAppLimits = mutableMapOf<String, Int>()
            rawPerApp.forEach { (k, v) ->
                val pkg = k?.toString() ?: return@forEach
                val min = (v as? Number)?.toInt() ?: v?.toString()?.toIntOrNull() ?: 0
                if (min > 0) {
                    perAppLimits[pkg] = min
                }
            }
            val timeWindowEnabled = (map["timeWindowEnabled"] as? Boolean)
                ?: map["timeWindowEnabled"]?.toString()?.toBooleanStrictOrNull()
                ?: false
            val allowedStartHour = parseClampedInt(
                map["allowedStartHour"],
                DEFAULT_ALLOWED_START_HOUR,
                0,
                23
            )
            val allowedStartMinute = parseClampedInt(
                map["allowedStartMinute"],
                DEFAULT_ALLOWED_START_MINUTE,
                0,
                59
            )
            val allowedEndHour = parseClampedInt(
                map["allowedEndHour"],
                DEFAULT_ALLOWED_END_HOUR,
                0,
                23
            )
            val allowedEndMinute = parseClampedInt(
                map["allowedEndMinute"],
                DEFAULT_ALLOWED_END_MINUTE,
                0,
                59
            )
            val rawDailyByDay = (map["dailyLimitsByDay"] as? Map<*, *>) ?: emptyMap<Any, Any>()
            val dailyLimitsByDay = mutableMapOf<Int, Int>()
            rawDailyByDay.forEach { (k, v) ->
                val day = k?.toString()?.trim()?.toIntOrNull() ?: return@forEach
                if (day in 1..7) {
                    val min = parseNonNegativeDailyMinutes(v)
                    if (min != null) {
                        dailyLimitsByDay[day] = min
                    }
                }
            }
            return CategoryConfig(
                id = id,
                name = name,
                dailyMinutes = dailyMinutes,
                packages = packages,
                icon = icon,
                perAppLimitsMinutes = perAppLimits,
                timeWindowEnabled = timeWindowEnabled,
                allowedStartHour = allowedStartHour,
                allowedStartMinute = allowedStartMinute,
                allowedEndHour = allowedEndHour,
                allowedEndMinute = allowedEndMinute,
                dailyLimitsByDay = dailyLimitsByDay
            )
        }

        fun fromJsonObject(json: JSONObject): CategoryConfig {
            val id = json.optString("id", "")
            val name = json.optString("name", id)
            val dailyMinutes = (if (json.has("dailyLimitMinutes") && !json.isNull("dailyLimitMinutes")) {
                json.optInt("dailyLimitMinutes", 0)
            } else {
                json.optInt("dailyMinutes", 0)
            }).coerceAtLeast(0)
            val icon = when {
                json.has("icon") && !json.isNull("icon") -> json.optString("icon").takeIf { it.isNotBlank() }
                json.has("iconName") && !json.isNull("iconName") -> json.optString("iconName").takeIf { it.isNotBlank() }
                else -> null
            }
            val pkgs = mutableSetOf<String>()
            val pkgsArray = json.optJSONArray("packages")
            if (pkgsArray != null) {
                for (j in 0 until pkgsArray.length()) {
                    pkgsArray.optString(j).takeIf { it.isNotBlank() }?.let { pkgs.add(it) }
                }
            }
            val pkgNamesArray = json.optJSONArray("packageNames")
            if (pkgNamesArray != null) {
                for (j in 0 until pkgNamesArray.length()) {
                    pkgNamesArray.optString(j).takeIf { it.isNotBlank() }?.let { pkgs.add(it) }
                }
            }
            val perAppLimits = mutableMapOf<String, Int>()
            val perAppObj = json.optJSONObject("perAppLimitsMinutes")
            if (perAppObj != null) {
                val keys = perAppObj.keys()
                while (keys.hasNext()) {
                    val pkg = keys.next()
                    val min = perAppObj.optInt(pkg, 0)
                    if (min > 0) {
                        perAppLimits[pkg] = min
                    }
                }
            }
            val timeWindowEnabled = if (json.has("timeWindowEnabled") && !json.isNull("timeWindowEnabled")) {
                json.optBoolean("timeWindowEnabled", false)
            } else {
                false
            }
            val allowedStartHour = optClampedInt(json, "allowedStartHour", DEFAULT_ALLOWED_START_HOUR, 0, 23)
            val allowedStartMinute = optClampedInt(json, "allowedStartMinute", DEFAULT_ALLOWED_START_MINUTE, 0, 59)
            val allowedEndHour = optClampedInt(json, "allowedEndHour", DEFAULT_ALLOWED_END_HOUR, 0, 23)
            val allowedEndMinute = optClampedInt(json, "allowedEndMinute", DEFAULT_ALLOWED_END_MINUTE, 0, 59)
            val dailyLimitsByDay = mutableMapOf<Int, Int>()
            val dailyByDayObj = json.optJSONObject("dailyLimitsByDay")
            if (dailyByDayObj != null) {
                val keys = dailyByDayObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val day = key.trim().toIntOrNull() ?: continue
                    if (day in 1..7) {
                        val min = parseNonNegativeDailyMinutes(dailyByDayObj.opt(key))
                        if (min != null) {
                            dailyLimitsByDay[day] = min
                        }
                    }
                }
            }
            return CategoryConfig(
                id = id,
                name = name,
                dailyMinutes = dailyMinutes,
                packages = pkgs,
                icon = icon,
                perAppLimitsMinutes = perAppLimits,
                timeWindowEnabled = timeWindowEnabled,
                allowedStartHour = allowedStartHour,
                allowedStartMinute = allowedStartMinute,
                allowedEndHour = allowedEndHour,
                allowedEndMinute = allowedEndMinute,
                dailyLimitsByDay = dailyLimitsByDay
            )
        }

        private fun parseClampedInt(raw: Any?, defaultValue: Int, min: Int, max: Int): Int {
            val parsed = (raw as? Number)?.toInt() ?: raw?.toString()?.toIntOrNull() ?: defaultValue
            return parsed.coerceIn(min, max)
        }

        private fun optClampedInt(json: JSONObject, key: String, defaultValue: Int, min: Int, max: Int): Int {
            val value = if (json.has(key) && !json.isNull(key)) {
                json.optInt(key, defaultValue)
            } else {
                defaultValue
            }
            return value.coerceIn(min, max)
        }
    }
}

data class AppRules(
    val blacklistedPackages: Set<String> = emptySet(),
    val categories: List<CategoryConfig> = emptyList(),
    val bonusMinutes: Map<String, Int> = emptyMap()
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "blacklistedPackages" to blacklistedPackages.toList(),
        "categories" to categories.map { it.toMap() },
        "bonusMinutes" to bonusMinutes
    )

    fun toJson(): String {
        val json = JSONObject()
        val blArray = JSONArray()
        blacklistedPackages.forEach { blArray.put(it) }
        json.put("blacklistedPackages", blArray)

        val catArray = JSONArray()
        categories.forEach { cat ->
            catArray.put(cat.toJsonObject())
        }
        json.put("categories", catArray)

        val bonusObj = JSONObject()
        bonusMinutes.forEach { (k, v) -> bonusObj.put(k, v) }
        json.put("bonusMinutes", bonusObj)

        return json.toString()
    }

    companion object {
        fun fromMap(map: Map<String, Any?>): AppRules {
            val rawBlacklist = (map["blacklistedPackages"] as? List<*>) ?: emptyList<Any>()
            val blacklisted = rawBlacklist.mapNotNull { it?.toString() }.toSet()

            val rawCats = (map["categories"] as? List<*>) ?: emptyList<Any>()
            val categories = rawCats.mapNotNull {
                when (it) {
                    is Map<*, *> -> {
                        @Suppress("UNCHECKED_CAST")
                        CategoryConfig.fromMap(it as Map<String, Any?>)
                    }
                    else -> null
                }
            }

            val rawBonus = (map["bonusMinutes"] as? Map<*, *>) ?: emptyMap<Any, Any>()
            val bonusMap = mutableMapOf<String, Int>()
            rawBonus.forEach { (k, v) ->
                val catId = k?.toString() ?: return@forEach
                val minutes = (v as? Number)?.toInt() ?: v?.toString()?.toIntOrNull() ?: 0
                bonusMap[catId] = minutes
            }
            if (rawBonus.isEmpty()) {
                rawCats.forEach { rawCat ->
                    val catMap = rawCat as? Map<*, *> ?: return@forEach
                    val catId = catMap["id"]?.toString()?.takeIf { it.isNotBlank() } ?: return@forEach
                    if (catMap.containsKey("bonusMinutes")) {
                        val minutes = (catMap["bonusMinutes"] as? Number)?.toInt()
                            ?: catMap["bonusMinutes"]?.toString()?.toIntOrNull()
                        if (minutes != null && !bonusMap.containsKey(catId)) {
                            bonusMap[catId] = minutes
                        }
                    }
                }
            }

            return AppRules(blacklisted, categories, bonusMap)
        }

        fun fromJson(jsonStr: String): AppRules {
            if (jsonStr.isBlank()) return AppRules()
            return try {
                val json = JSONObject(jsonStr)
                val blacklisted = mutableSetOf<String>()
                val blArray = json.optJSONArray("blacklistedPackages")
                if (blArray != null) {
                    for (i in 0 until blArray.length()) {
                        blacklisted.add(blArray.getString(i))
                    }
                }

                val categories = mutableListOf<CategoryConfig>()
                val categoryBonusFallback = mutableMapOf<String, Int>()
                val catArray = json.optJSONArray("categories")
                if (catArray != null) {
                    for (i in 0 until catArray.length()) {
                        val obj = catArray.getJSONObject(i)
                        val cat = CategoryConfig.fromJsonObject(obj)
                        categories.add(cat)
                        if (cat.id.isNotBlank() && obj.has("bonusMinutes") && !obj.isNull("bonusMinutes")) {
                            categoryBonusFallback[cat.id] = obj.optInt("bonusMinutes", 0)
                        }
                    }
                }

                val bonusMinutes = mutableMapOf<String, Int>()
                val bonusObj = json.optJSONObject("bonusMinutes")
                if (bonusObj != null) {
                    val keys = bonusObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        bonusMinutes[k] = bonusObj.optInt(k, 0)
                    }
                } else {
                    bonusMinutes.putAll(categoryBonusFallback)
                }

                AppRules(blacklisted, categories, bonusMinutes)
            } catch (e: Exception) {
                AppRules()
            }
        }
    }
}

data class PauseModeState(
    val isActive: Boolean = false,
    val label: String = "",
    val preset: String = PRESET_CUSTOM,
    val startsAtMillis: Long = 0L,
    val endsAtMillis: Long = 0L,
    val allowLearningApps: Boolean = false
) {
    fun isCurrentlyActive(nowMillis: Long = System.currentTimeMillis()): Boolean =
        isActive && endsAtMillis > nowMillis

    fun remainingSeconds(nowMillis: Long = System.currentTimeMillis()): Long =
        if (isCurrentlyActive(nowMillis)) ((endsAtMillis - nowMillis) + 999L) / 1000L else 0L

    fun remainingMinutesCeil(nowMillis: Long = System.currentTimeMillis()): Int {
        val secs = remainingSeconds(nowMillis)
        return if (secs <= 0L) 0 else ((secs + 59L) / 60L).toInt()
    }

    fun toJsonObject(nowMillis: Long = System.currentTimeMillis()): JSONObject {
        val active = isCurrentlyActive(nowMillis)
        return JSONObject().apply {
            put("isActive", active)
            put("label", if (active) sanitizeLabel(label) else "")
            put("preset", if (active) normalizePreset(preset) else PRESET_CUSTOM)
            put("startsAtMillis", if (active) startsAtMillis else 0L)
            put("endsAtMillis", if (active) endsAtMillis else 0L)
            put("remainingSeconds", remainingSeconds(nowMillis))
            put("allowLearningApps", if (active) allowLearningApps else false)
        }
    }

    fun appendSummaryTo(target: JSONObject, nowMillis: Long = System.currentTimeMillis()) {
        val active = isCurrentlyActive(nowMillis)
        target.put("pauseActive", active)
        target.put("pauseLabel", if (active) sanitizeLabel(label) else "")
        target.put("pausePreset", if (active) normalizePreset(preset) else PRESET_CUSTOM)
        target.put("pauseEndsAtMillis", if (active) endsAtMillis else 0L)
        target.put("pauseRemainingSeconds", remainingSeconds(nowMillis))
        target.put("pauseAllowLearning", if (active) allowLearningApps else false)
    }

    companion object {
        const val PRESET_DINNER = "dinner"
        const val PRESET_HOMEWORK = "homework"
        const val PRESET_CUSTOM = "custom"
        const val MIN_DURATION_MINUTES = 1
        const val MAX_DURATION_MINUTES = 720
        const val MAX_LABEL_LENGTH = 60

        val INACTIVE = PauseModeState()

        fun normalizePreset(raw: String?): String = when (raw?.trim()?.lowercase(Locale.US)) {
            PRESET_DINNER -> PRESET_DINNER
            PRESET_HOMEWORK -> PRESET_HOMEWORK
            else -> PRESET_CUSTOM
        }

        fun sanitizeLabel(raw: String?): String =
            raw?.trim()?.take(MAX_LABEL_LENGTH).orEmpty()

        fun formatCountdown(remainingSeconds: Long): String {
            val safeSec = remainingSeconds.coerceAtLeast(0L)
            val hours = safeSec / 3600L
            val minutes = (safeSec % 3600L) / 60L
            val seconds = safeSec % 60L
            return if (hours > 0L) {
                String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
            } else {
                String.format(Locale.US, "%02d:%02d", minutes, seconds)
            }
        }
    }
}

sealed class AppInterceptionResult {
    object None : AppInterceptionResult()
    data class Allowed(val activeCategoryId: String?) : AppInterceptionResult()
    data class BlockedPauseMode(
        val label: String,
        val preset: String,
        val remainingMinutes: Int,
        val allowLearningApps: Boolean,
        val message: String = formatPauseModeMessage(label, remainingMinutes)
    ) : AppInterceptionResult()
    data class BlockedBlacklist(
        val packageName: String,
        val appName: String,
        val message: String = formatBlacklistMessage(appName)
    ) : AppInterceptionResult()
    data class BlockedCategoryLimit(
        val categoryId: String,
        val categoryName: String,
        val message: String = formatCategoryLimitMessage(categoryName)
    ) : AppInterceptionResult()
    data class BlockedAppLimit(
        val packageName: String,
        val appName: String,
        val categoryId: String,
        val categoryName: String,
        val appLimitMinutes: Int,
        val message: String = formatAppLimitMessage(appName, appLimitMinutes)
    ) : AppInterceptionResult()
    data class BlockedOutsideTimeWindow(
        val categoryId: String,
        val categoryName: String,
        val allowedWindow: String,
        val message: String = formatOutsideWindowMessage(categoryName, allowedWindow)
    ) : AppInterceptionResult()

    companion object {
        fun formatPauseModeMessage(
            label: String,
            remainingMinutes: Int,
            template: String? = null
        ): String {
            val safeLabel = label.ifBlank { "Pause" }
            val safeMin = remainingMinutes.coerceAtLeast(1)
            return if (template != null) {
                String.format(template, safeLabel, safeMin)
            } else {
                "⏸️ $safeLabel aktiv — noch $safeMin Min."
            }
        }

        fun formatBlacklistMessage(
            appName: String,
            template: String? = null
        ): String = if (template != null) String.format(template, appName) else "$appName ist auf diesem Tablet gesperrt"

        fun formatCategoryLimitMessage(
            categoryName: String,
            template: String? = null
        ): String = if (template != null) String.format(template, categoryName) else "Zeitlimit für '$categoryName' heute aufgebraucht"

        fun formatAppLimitMessage(
            appName: String,
            appLimitMinutes: Int,
            template: String? = null
        ): String = if (template != null) {
            String.format(template, appName, appLimitMinutes)
        } else {
            "Zeitlimit für '$appName' ($appLimitMinutes Min.) heute aufgebraucht"
        }

        fun formatOutsideWindowMessage(
            categoryName: String,
            allowedWindow: String,
            template: String? = null
        ): String = if (template != null) {
            String.format(template, categoryName, allowedWindow)
        } else {
            "$categoryName ist nur von $allowedWindow erlaubt"
        }
    }
}
