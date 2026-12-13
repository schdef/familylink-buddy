package com.familylink.buddy.child.data

import org.json.JSONArray
import org.json.JSONObject

data class CategoryConfig(
    val id: String,
    val name: String,
    val dailyMinutes: Int,
    val packages: Set<String> = emptySet(),
    val icon: String? = null,
    val perAppLimitsMinutes: Map<String, Int> = emptyMap()
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "name" to name,
        "dailyMinutes" to dailyMinutes,
        "dailyLimitMinutes" to dailyMinutes,
        "packages" to packages.toList(),
        "packageNames" to packages.toList(),
        "icon" to icon,
        "iconName" to icon,
        "perAppLimitsMinutes" to perAppLimitsMinutes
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
    }

    companion object {
        fun fromMap(map: Map<String, Any?>): CategoryConfig {
            val id = (map["id"] as? String) ?: ""
            val name = (map["name"] as? String) ?: id
            val dailyMinutes = (map["dailyMinutes"] as? Number)?.toInt()
                ?: (map["dailyLimitMinutes"] as? Number)?.toInt()
                ?: 0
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
            return CategoryConfig(id, name, dailyMinutes, packages, icon, perAppLimits)
        }

        fun fromJsonObject(json: JSONObject): CategoryConfig {
            val id = json.optString("id", "")
            val name = json.optString("name", id)
            val dailyMinutes = if (json.has("dailyLimitMinutes")) {
                json.optInt("dailyLimitMinutes", 0)
            } else {
                json.optInt("dailyMinutes", 0)
            }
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
            return CategoryConfig(id, name, dailyMinutes, pkgs, icon, perAppLimits)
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

sealed class AppInterceptionResult {
    object None : AppInterceptionResult()
    data class Allowed(val activeCategoryId: String?) : AppInterceptionResult()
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

    companion object {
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
    }
}
