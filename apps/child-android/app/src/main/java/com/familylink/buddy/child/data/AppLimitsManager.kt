package com.familylink.buddy.child.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.familylink.buddy.child.R
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class AppLimitsManager(
    private var currentDateProvider: () -> String = {
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    }
) {
    private var currentDayOfWeekProvider: (() -> Int)? = null
    private var currentMinutesOfDayProvider: () -> Int = {
        val cal = Calendar.getInstance()
        cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    }
    private var currentTimeMillisProvider: () -> Long = { System.currentTimeMillis() }

    constructor(
        currentDateProvider: () -> String,
        currentMinutesOfDayProvider: () -> Int
    ) : this(currentDateProvider) {
        this.currentMinutesOfDayProvider = currentMinutesOfDayProvider
    }

    constructor(
        currentDateProvider: () -> String = {
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        },
        currentDayOfWeekProvider: (() -> Int)?,
        currentMinutesOfDayProvider: () -> Int = {
            val cal = Calendar.getInstance()
            cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        }
    ) : this(currentDateProvider) {
        this.currentDayOfWeekProvider = currentDayOfWeekProvider
        this.currentMinutesOfDayProvider = currentMinutesOfDayProvider
    }
    private var appContext: Context? = null
    private var hasLoadedFromPrefs: Boolean = false
    private var telemetryManager: UsageTelemetryManager? = null
    private val knownAppNames = mutableMapOf<String, String>()
    private var ticksSinceLastTelemetryArchive: Int = 0
    private var rules = AppRules()
    private val categoryUsageTodaySeconds = mutableMapOf<String, Long>()
    private val packageUsageTodaySeconds = mutableMapOf<String, Long>()
    private val packageLastUsedMillis = mutableMapOf<String, Long>()
    private val bonusMinutes = mutableMapOf<String, Int>()
    private var globalTimeBankDeltaMinutes: Int = 0
    private var pauseModeState: PauseModeState = PauseModeState.INACTIVE
    private var lastEvaluationDate = currentDateProvider()

    var activePackageName: String? = null
        private set
    var activeAppName: String? = null
        private set
    var activeCategoryId: String? = null
        private set

    @Synchronized
    fun setContext(context: Context) {
        this.appContext = context.applicationContext
    }

    private fun resolveTelemetryManager(): UsageTelemetryManager? {
        telemetryManager?.let { return it }
        val ctx = appContext ?: return null
        return try {
            UsageTelemetryManager.getInstance(ctx).also { telemetryManager = it }
        } catch (_: Exception) {
            null
        }
    }

    @androidx.annotation.VisibleForTesting
    @Synchronized
    fun setTelemetryManagerForTesting(manager: UsageTelemetryManager?) {
        this.telemetryManager = manager
    }

    @Synchronized
    fun getLastEvaluationDate(): String = lastEvaluationDate

    @Synchronized
    fun getKnownAppNamesSnapshot(): Map<String, String> = knownAppNames.toMap()

    private fun archiveSnapshotForDate(
        date: String,
        catUsage: Map<String, Long>,
        pkgUsage: Map<String, Long>,
        bonus: Map<String, Int>,
        globalDelta: Int,
        rulesSnapshot: AppRules = rules,
        appNamesSnapshot: Map<String, String> = knownAppNames.toMap(),
        isoDayOfWeek: Int = resolveIsoDayOfWeek(date),
        onlyIfHasData: Boolean = false
    ) {
        val tm = resolveTelemetryManager() ?: return
        val hasActivity = catUsage.values.any { it > 0L } ||
            pkgUsage.values.any { it > 0L } ||
            bonus.values.any { it != 0 } ||
            globalDelta != 0 ||
            tm.hasSnapshot(date)
        if (onlyIfHasData && !hasActivity) return
        tm.archiveDay(
            date = date,
            categoryUsageSeconds = catUsage,
            packageUsageSeconds = pkgUsage,
            rules = rulesSnapshot,
            bonusMinutes = bonus,
            globalTimeBankDeltaMinutes = globalDelta,
            isoDayOfWeek = isoDayOfWeek,
            appNames = appNamesSnapshot
        )
    }

    @Synchronized
    fun getRules(): AppRules = rules

    @Synchronized
    fun getCategoryUsageSeconds(categoryId: String): Long = categoryUsageTodaySeconds[categoryId] ?: 0L

    @Synchronized
    fun getAllCategoryUsageSeconds(): Map<String, Long> = categoryUsageTodaySeconds.toMap()

    @Synchronized
    fun getPackageUsageSeconds(packageName: String): Long = packageUsageTodaySeconds[packageName] ?: 0L

    /**
     * Returns a snapshot of daily foreground usage in seconds keyed by package name.
     * Tracked alongside category pool usage and reset on daily date rollover.
     */
    @Synchronized
    fun getAllPerAppUsageSeconds(): Map<String, Long> = packageUsageTodaySeconds.toMap()

    @Synchronized
    fun getPackageLastUsedMillis(packageName: String): Long = packageLastUsedMillis[packageName] ?: 0L

    @Synchronized
    fun setPackageLastUsedMillis(packageName: String, timestampMillis: Long) {
        if (packageName.isNotBlank() && timestampMillis > 0L) {
            packageLastUsedMillis[packageName] = timestampMillis
        }
    }

    @Synchronized
    fun getBonusMinutes(categoryId: String): Int = bonusMinutes[categoryId] ?: 0

    @Synchronized
    fun getAllBonusMinutes(): Map<String, Int> = bonusMinutes.toMap()

    @Synchronized
    fun getGlobalTimeBankDeltaMinutes(): Int = globalTimeBankDeltaMinutes

    /**
     * Returns the current ISO-8601 day of week (`1` = Monday .. `7` = Sunday),
     * derived from [currentDayOfWeekProvider] if explicitly injected, or parsed from
     * [currentDateProvider] so midnight date rollovers stay automatically in sync.
     */
    @Synchronized
    fun getCurrentIsoDayOfWeek(): Int {
        val explicit = currentDayOfWeekProvider?.invoke()
        if (explicit != null && explicit in 1..7) {
            return explicit
        }
        return resolveIsoDayOfWeek(currentDateProvider())
    }

    /**
     * Returns today's base daily limit (in minutes) for [category], respecting any
     * per-weekday override in [CategoryConfig.dailyLimitsByDay] and falling back to
     * [CategoryConfig.dailyMinutes].
     */
    @Synchronized
    fun getBaseDailyLimitMinutes(category: CategoryConfig): Int =
        category.limitMinutesForDay(getCurrentIsoDayOfWeek())

    /**
     * Computes the effective daily limit (in minutes) for [category] by combining today's
     * base limit with any category-specific [bonusMinutes] and the daily [globalTimeBankDeltaMinutes]
     * (applied uniformly when a Time Bank adjustment has no specific target category), clamped >= 0.
     */
    @Synchronized
    fun getEffectiveCategoryLimitMinutes(category: CategoryConfig): Int =
        (getBaseDailyLimitMinutes(category) + (bonusMinutes[category.id] ?: 0) + globalTimeBankDeltaMinutes).coerceAtLeast(0)

    @Synchronized
    fun setCategoryUsageSeconds(categoryId: String, seconds: Long) {
        categoryUsageTodaySeconds[categoryId] = seconds.coerceAtLeast(0L)
    }

    @Synchronized
    fun setPackageUsageSeconds(packageName: String, seconds: Long) {
        packageUsageTodaySeconds[packageName] = seconds.coerceAtLeast(0L)
    }

    @Synchronized
    fun setDateProvider(provider: () -> String) {
        this.currentDateProvider = provider
    }

    @Synchronized
    fun setDayOfWeekProvider(provider: (() -> Int)?) {
        this.currentDayOfWeekProvider = provider
    }

    @Synchronized
    fun setMinutesOfDayProvider(provider: () -> Int) {
        this.currentMinutesOfDayProvider = provider
    }

    @Synchronized
    fun setTimeMillisProvider(provider: () -> Long) {
        this.currentTimeMillisProvider = provider
    }

    @Synchronized
    fun currentTimeMillis(): Long = currentTimeMillisProvider()

    @Synchronized
    fun getPauseModeState(prefs: SharedPreferences? = null): PauseModeState {
        val now = currentTimeMillisProvider()
        if (pauseModeState.isActive && now >= pauseModeState.endsAtMillis) {
            pauseModeState = PauseModeState.INACTIVE
            persistPreferences(prefs, "getPauseModeState_expired")
        }
        return pauseModeState
    }

    @Synchronized
    fun activatePauseMode(
        durationMinutes: Int,
        label: String,
        preset: String,
        allowLearningApps: Boolean,
        prefs: SharedPreferences? = null
    ): PauseModeState {
        if (durationMinutes <= 0) {
            return clearPauseMode(prefs)
        }
        val clampedMinutes = durationMinutes.coerceIn(
            PauseModeState.MIN_DURATION_MINUTES,
            PauseModeState.MAX_DURATION_MINUTES
        )
        val now = currentTimeMillisProvider()
        pauseModeState = PauseModeState(
            isActive = true,
            label = PauseModeState.sanitizeLabel(label),
            preset = PauseModeState.normalizePreset(preset),
            startsAtMillis = now,
            endsAtMillis = now + clampedMinutes * 60_000L,
            allowLearningApps = allowLearningApps
        )
        persistPreferences(prefs, "activatePauseMode")
        return pauseModeState
    }

    @Synchronized
    fun clearPauseMode(prefs: SharedPreferences? = null): PauseModeState {
        pauseModeState = PauseModeState.INACTIVE
        persistPreferences(prefs, "clearPauseMode")
        return pauseModeState
    }

    @Synchronized
    fun isPackageAllowedInLearningMode(packageName: String): Boolean {
        if (packageName.isBlank()) return false
        return rules.categories.any { category ->
            category.packages.contains(packageName) && isLearningCategory(category)
        }
    }

    private fun resolvePauseDisplayLabel(state: PauseModeState): String {
        if (state.label.isNotBlank()) return state.label
        return when (state.preset) {
            PauseModeState.PRESET_DINNER -> appContext?.getString(R.string.pause_mode_preset_dinner) ?: "Abendessen"
            PauseModeState.PRESET_HOMEWORK -> appContext?.getString(R.string.pause_mode_preset_homework) ?: "Hausaufgaben"
            else -> appContext?.getString(R.string.pause_mode_preset_custom) ?: "Pause"
        }
    }

    private fun buildPauseModeBlock(
        state: PauseModeState,
        nowMillis: Long
    ): AppInterceptionResult.BlockedPauseMode {
        val displayLabel = resolvePauseDisplayLabel(state)
        val remainingMin = state.remainingMinutesCeil(nowMillis).coerceAtLeast(1)
        val message = appContext?.getString(
            R.string.pause_mode_blocked_toast,
            displayLabel,
            remainingMin
        ) ?: AppInterceptionResult.formatPauseModeMessage(displayLabel, remainingMin)
        return AppInterceptionResult.BlockedPauseMode(
            label = displayLabel,
            preset = state.preset,
            remainingMinutes = remainingMin,
            allowLearningApps = state.allowLearningApps,
            message = message
        )
    }

    /**
     * Evaluates whether [category] is currently inside its configured allowed daily time window.
     */
    @Synchronized
    fun isCategoryWithinAllowedTimeWindow(category: CategoryConfig): Boolean =
        category.isWithinAllowedTimeWindow(currentMinutesOfDayProvider())

    private fun buildOutsideTimeWindowBlock(category: CategoryConfig): AppInterceptionResult.BlockedOutsideTimeWindow {
        val allowedWindow = category.formatAllowedTimeWindow()
        val message = appContext?.getString(
            R.string.category_outside_window_toast,
            category.name,
            allowedWindow
        ) ?: AppInterceptionResult.formatOutsideWindowMessage(category.name, allowedWindow)
        return AppInterceptionResult.BlockedOutsideTimeWindow(
            categoryId = category.id,
            categoryName = category.name,
            allowedWindow = allowedWindow,
            message = message
        )
    }

    @Synchronized
    fun checkMidnightReset(prefs: SharedPreferences? = null): Boolean {
        val today = currentDateProvider()
        if (today != lastEvaluationDate) {
            val closingDate = lastEvaluationDate
            archiveSnapshotForDate(
                date = closingDate,
                catUsage = categoryUsageTodaySeconds.toMap(),
                pkgUsage = packageUsageTodaySeconds.toMap(),
                bonus = bonusMinutes.toMap(),
                globalDelta = globalTimeBankDeltaMinutes,
                onlyIfHasData = true
            )
            categoryUsageTodaySeconds.clear()
            packageUsageTodaySeconds.clear()
            bonusMinutes.clear()
            knownAppNames.clear()
            globalTimeBankDeltaMinutes = 0
            ticksSinceLastTelemetryArchive = 0
            lastEvaluationDate = today
            persistPreferences(prefs, "checkMidnightReset")
            return true
        }
        return false
    }

    @Synchronized
    fun updateRules(newRules: AppRules, prefs: SharedPreferences? = null): AppInterceptionResult {
        checkMidnightReset()
        rules = newRules
        // Overwrite or update bonus minutes from rules if provided
        newRules.bonusMinutes.forEach { (catId, minutes) ->
            bonusMinutes[catId] = minutes
        }

        persistPreferences(prefs, "updateRules")

        val pkg = activePackageName
        if (!pkg.isNullOrBlank()) {
            return onPackageChanged(pkg, activeAppName)
        }
        return AppInterceptionResult.None
    }

    /**
     * Atomically adds or removes an individual package from the blacklist without
     * overwriting rules concurrently modified by other parent devices.
     */
    @Synchronized
    fun toggleAppBlacklist(packageName: String, isBlocked: Boolean, prefs: SharedPreferences? = null): Set<String> {
        checkMidnightReset()
        val currentBlacklist = rules.blacklistedPackages.toMutableSet()
        if (isBlocked) {
            currentBlacklist.add(packageName)
        } else {
            currentBlacklist.remove(packageName)
        }
        rules = rules.copy(blacklistedPackages = currentBlacklist)

        persistPreferences(prefs, "toggleAppBlacklist")

        if (isBlocked && activePackageName == packageName) {
            onPackageChanged(packageName, activeAppName)
        }

        return rules.blacklistedPackages
    }

    @Synchronized
    fun addBonusMinutes(categoryId: String, extraMinutes: Int, prefs: SharedPreferences? = null): AppInterceptionResult {
        checkMidnightReset()
        if (extraMinutes == 0) {
            return AppInterceptionResult.None
        }
        val current = bonusMinutes[categoryId] ?: 0
        bonusMinutes[categoryId] = current + extraMinutes

        persistPreferences(prefs, "addBonusMinutes")

        val pkg = activePackageName
        if (!pkg.isNullOrBlank()) {
            return onPackageChanged(pkg, activeAppName)
        }
        return AppInterceptionResult.None
    }

    /**
     * Adjusts the daily net global Time Bank delta (in minutes) applied across categories
     * when no specific target categoryId is specified. Accepts positive or negative values.
     */
    @Synchronized
    fun adjustGlobalTimeBankDelta(deltaMinutes: Int, prefs: SharedPreferences? = null): AppInterceptionResult {
        checkMidnightReset()
        if (deltaMinutes == 0) {
            return AppInterceptionResult.None
        }
        globalTimeBankDeltaMinutes += deltaMinutes

        persistPreferences(prefs, "adjustGlobalTimeBankDelta")

        val pkg = activePackageName
        if (!pkg.isNullOrBlank()) {
            return onPackageChanged(pkg, activeAppName)
        }
        return AppInterceptionResult.None
    }

    @Synchronized
    fun resetDailyUsageAndBonuses(prefs: SharedPreferences? = null) {
        categoryUsageTodaySeconds.clear()
        packageUsageTodaySeconds.clear()
        bonusMinutes.clear()
        globalTimeBankDeltaMinutes = 0
        lastEvaluationDate = currentDateProvider()
        activeCategoryId = null
        persistPreferences(prefs, "resetDailyUsageAndBonuses")
    }

    private fun persistPreferences(prefs: SharedPreferences?, caller: String) {
        val targetPrefs = prefs ?: appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        targetPrefs?.let {
            try {
                saveToPreferences(it)
            } catch (e: Exception) {
                Log.e(TAG, "Error saving preferences in $caller", e)
            }
        }
    }

    @Synchronized
    fun onPackageChanged(packageName: String, appName: String?): AppInterceptionResult {
        checkMidnightReset()
        activePackageName = packageName
        if (!appName.isNullOrBlank()) {
            knownAppNames[packageName] = appName
        }
        val displayName = if (!appName.isNullOrBlank()) appName else (knownAppNames[packageName] ?: packageName)
        activeAppName = displayName

        // 0. Pause Mode takes highest priority (unless learning apps are allowed and package is a learning app)
        val nowMillis = currentTimeMillisProvider()
        if (packageName.isNotBlank() && nowMillis > 0L) {
            packageLastUsedMillis[packageName] = nowMillis
        }
        val activePause = getPauseModeState()
        if (activePause.isCurrentlyActive(nowMillis)) {
            if (!(activePause.allowLearningApps && isPackageAllowedInLearningMode(packageName))) {
                activeCategoryId = null
                return buildPauseModeBlock(activePause, nowMillis)
            }
        }

        // 1. Blacklist check
        if (rules.blacklistedPackages.contains(packageName)) {
            activeCategoryId = null
            resolveTelemetryManager()?.recordBlockedAttempt(
                date = lastEvaluationDate,
                reason = BLOCKED_REASON_BLACKLIST,
                packageName = packageName,
                appName = displayName,
                nowMs = nowMillis
            )
            val message = appContext?.getString(R.string.app_blocked_toast, displayName)
                ?: AppInterceptionResult.formatBlacklistMessage(displayName)
            return AppInterceptionResult.BlockedBlacklist(
                packageName = packageName,
                appName = displayName,
                message = message
            )
        }

        // 2. Category match
        val matchingCategory = rules.categories.firstOrNull { it.packages.contains(packageName) }
        if (matchingCategory != null) {
            // Check allowed daily time window before per-app cap and category quota
            if (!isCategoryWithinAllowedTimeWindow(matchingCategory)) {
                activeCategoryId = null
                resolveTelemetryManager()?.recordBlockedAttempt(
                    date = lastEvaluationDate,
                    reason = BLOCKED_REASON_OUTSIDE_WINDOW,
                    packageName = packageName,
                    appName = displayName,
                    categoryId = matchingCategory.id,
                    categoryName = matchingCategory.name,
                    limitMinutes = getBaseDailyLimitMinutes(matchingCategory),
                    nowMs = nowMillis
                )
                return buildOutsideTimeWindowBlock(matchingCategory)
            }

            // Check individual per-app cap next
            val appCapMin = matchingCategory.perAppLimitsMinutes[packageName]
            if (appCapMin != null && appCapMin > 0) {
                val appUsedSeconds = packageUsageTodaySeconds[packageName] ?: 0L
                if (appUsedSeconds >= appCapMin * 60L) {
                    activeCategoryId = null
                    resolveTelemetryManager()?.recordBlockedAttempt(
                        date = lastEvaluationDate,
                        reason = BLOCKED_REASON_APP_CAP,
                        packageName = packageName,
                        appName = displayName,
                        categoryId = matchingCategory.id,
                        categoryName = matchingCategory.name,
                        limitMinutes = appCapMin,
                        nowMs = nowMillis
                    )
                    val message = appContext?.getString(R.string.app_limit_toast, displayName, appCapMin)
                        ?: AppInterceptionResult.formatAppLimitMessage(displayName, appCapMin)
                    return AppInterceptionResult.BlockedAppLimit(
                        packageName = packageName,
                        appName = displayName,
                        categoryId = matchingCategory.id,
                        categoryName = matchingCategory.name,
                        appLimitMinutes = appCapMin,
                        message = message
                    )
                }
            }

            val usedSeconds = categoryUsageTodaySeconds[matchingCategory.id] ?: 0L
            val totalAllowedSeconds = getEffectiveCategoryLimitMinutes(matchingCategory) * 60L

            if (usedSeconds >= totalAllowedSeconds) {
                activeCategoryId = null
                resolveTelemetryManager()?.recordBlockedAttempt(
                    date = lastEvaluationDate,
                    reason = BLOCKED_REASON_CATEGORY_CAP,
                    packageName = packageName,
                    appName = displayName,
                    categoryId = matchingCategory.id,
                    categoryName = matchingCategory.name,
                    limitMinutes = getBaseDailyLimitMinutes(matchingCategory),
                    nowMs = nowMillis
                )
                val message = appContext?.getString(R.string.category_limit_toast, matchingCategory.name)
                    ?: AppInterceptionResult.formatCategoryLimitMessage(matchingCategory.name)
                return AppInterceptionResult.BlockedCategoryLimit(
                    categoryId = matchingCategory.id,
                    categoryName = matchingCategory.name,
                    message = message
                )
            } else {
                activeCategoryId = matchingCategory.id
                return AppInterceptionResult.Allowed(activeCategoryId = matchingCategory.id)
            }
        } else {
            activeCategoryId = null
            return AppInterceptionResult.Allowed(activeCategoryId = null)
        }
    }

    @Synchronized
    fun onSystemOrLauncherActive(packageName: String? = null) {
        checkMidnightReset()
        activePackageName = packageName
        activeAppName = null
        activeCategoryId = null
    }

    @Synchronized
    fun onTick(isScreenInteractive: Boolean): AppInterceptionResult {
        checkMidnightReset()
        if (!isScreenInteractive) {
            return AppInterceptionResult.None
        }
        val pkg = activePackageName ?: return AppInterceptionResult.None

        // Re-check active Pause Mode first so foreground apps are immediately evicted without accumulating usage
        val nowMillis = currentTimeMillisProvider()
        val activePause = getPauseModeState()
        if (activePause.isCurrentlyActive(nowMillis)) {
            if (!(activePause.allowLearningApps && isPackageAllowedInLearningMode(pkg))) {
                activeCategoryId = null
                return buildPauseModeBlock(activePause, nowMillis)
            }
        }

        val catId = activeCategoryId ?: return AppInterceptionResult.None
        val cat = rules.categories.firstOrNull { it.id == catId } ?: return AppInterceptionResult.None

        // Check allowed time window before consuming any usage seconds
        if (!isCategoryWithinAllowedTimeWindow(cat)) {
            activeCategoryId = null
            val displayName = knownAppNames[pkg] ?: activeAppName?.takeIf { it.isNotBlank() } ?: pkg
            resolveTelemetryManager()?.recordBlockedAttempt(
                date = lastEvaluationDate,
                reason = BLOCKED_REASON_OUTSIDE_WINDOW,
                packageName = pkg,
                appName = displayName,
                categoryId = cat.id,
                categoryName = cat.name,
                limitMinutes = getBaseDailyLimitMinutes(cat),
                nowMs = nowMillis
            )
            return buildOutsideTimeWindowBlock(cat)
        }

        val currentCatSeconds = (categoryUsageTodaySeconds[catId] ?: 0L) + 1L
        categoryUsageTodaySeconds[catId] = currentCatSeconds

        val currentPkgSeconds = (packageUsageTodaySeconds[pkg] ?: 0L) + 1L
        packageUsageTodaySeconds[pkg] = currentPkgSeconds
        if (nowMillis > 0L) {
            packageLastUsedMillis[pkg] = nowMillis
        }

        resolveTelemetryManager()?.recordTimeOfDayTick(
            date = lastEvaluationDate,
            minutesOfDay = currentMinutesOfDayProvider(),
            seconds = 1L
        )
        ticksSinceLastTelemetryArchive++
        if (ticksSinceLastTelemetryArchive >= TELEMETRY_ARCHIVE_TICK_INTERVAL) {
            ticksSinceLastTelemetryArchive = 0
            archiveSnapshotForDate(
                date = lastEvaluationDate,
                catUsage = categoryUsageTodaySeconds.toMap(),
                pkgUsage = packageUsageTodaySeconds.toMap(),
                bonus = bonusMinutes.toMap(),
                globalDelta = globalTimeBankDeltaMinutes
            )
        }

        val appCapMin = cat.perAppLimitsMinutes[pkg]
        if (appCapMin != null && appCapMin > 0 && currentPkgSeconds >= appCapMin * 60L) {
            activeCategoryId = null
            val displayName = knownAppNames[pkg] ?: activeAppName?.takeIf { it.isNotBlank() } ?: pkg
            resolveTelemetryManager()?.recordBlockedAttempt(
                date = lastEvaluationDate,
                reason = BLOCKED_REASON_APP_CAP,
                packageName = pkg,
                appName = displayName,
                categoryId = cat.id,
                categoryName = cat.name,
                limitMinutes = appCapMin,
                nowMs = nowMillis
            )
            val message = appContext?.getString(R.string.app_limit_toast, displayName, appCapMin)
                ?: AppInterceptionResult.formatAppLimitMessage(displayName, appCapMin)
            return AppInterceptionResult.BlockedAppLimit(
                packageName = pkg,
                appName = displayName,
                categoryId = cat.id,
                categoryName = cat.name,
                appLimitMinutes = appCapMin,
                message = message
            )
        }

        val totalAllowedSeconds = getEffectiveCategoryLimitMinutes(cat) * 60L

        if (currentCatSeconds >= totalAllowedSeconds) {
            activeCategoryId = null
            val displayName = knownAppNames[pkg] ?: activeAppName?.takeIf { it.isNotBlank() } ?: pkg
            resolveTelemetryManager()?.recordBlockedAttempt(
                date = lastEvaluationDate,
                reason = BLOCKED_REASON_CATEGORY_CAP,
                packageName = pkg,
                appName = displayName,
                categoryId = cat.id,
                categoryName = cat.name,
                limitMinutes = getBaseDailyLimitMinutes(cat),
                nowMs = nowMillis
            )
            val message = appContext?.getString(R.string.category_limit_toast, cat.name)
                ?: AppInterceptionResult.formatCategoryLimitMessage(cat.name)
            return AppInterceptionResult.BlockedCategoryLimit(
                categoryId = cat.id,
                categoryName = cat.name,
                message = message
            )
        }

        return AppInterceptionResult.None
    }

    @Synchronized
    fun saveToPreferences(prefs: SharedPreferences) {
        val editor = prefs.edit()
        editor.putString(KEY_RULES_JSON, rules.toJson())
        editor.putString(KEY_LAST_DATE, lastEvaluationDate)
        editor.putString(KEY_CATEGORY_USAGE, longMapToJsonString(categoryUsageTodaySeconds))
        editor.putString(KEY_PACKAGE_USAGE, longMapToJsonString(packageUsageTodaySeconds))
        editor.putString(KEY_PACKAGE_LAST_USED, longMapToJsonString(packageLastUsedMillis))

        val bonusJson = JSONObject()
        bonusMinutes.forEach { (k, v) -> bonusObjPut(bonusJson, k, v) }
        editor.putString(KEY_BONUS_MINUTES, bonusJson.toString())
        editor.putInt(KEY_GLOBAL_TIME_BANK_DELTA, globalTimeBankDeltaMinutes)
        editor.putBoolean(KEY_PAUSE_ACTIVE, pauseModeState.isActive)
        editor.putString(KEY_PAUSE_LABEL, pauseModeState.label)
        editor.putString(KEY_PAUSE_PRESET, pauseModeState.preset)
        editor.putLong(KEY_PAUSE_STARTS_AT_MS, pauseModeState.startsAtMillis)
        editor.putLong(KEY_PAUSE_ENDS_AT_MS, pauseModeState.endsAtMillis)
        editor.putBoolean(KEY_PAUSE_ALLOW_LEARNING, pauseModeState.allowLearningApps)

        editor.apply()
    }

    private fun longMapToJsonString(map: Map<String, Long>): String {
        val json = JSONObject()
        map.forEach { (k, v) -> json.put(k, v) }
        return json.toString()
    }

    private fun readLongMapFromJsonString(jsonStr: String?, target: MutableMap<String, Long>) {
        target.clear()
        if (jsonStr.isNullOrBlank()) return
        try {
            val obj = JSONObject(jsonStr)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                target[k] = obj.optLong(k, 0L)
            }
        } catch (ignored: Exception) {}
    }

    private fun bonusObjPut(json: JSONObject, key: String, value: Int) {
        try {
            json.put(key, value)
        } catch (e: Exception) {
            Log.e(TAG, "Error adding bonus to JSON", e)
        }
    }

    @Synchronized
    fun loadFromPreferences(prefs: SharedPreferences) {
        hasLoadedFromPrefs = true
        val rulesStr = prefs.getString(KEY_RULES_JSON, null)
        if (!rulesStr.isNullOrBlank()) {
            rules = AppRules.fromJson(rulesStr)
        }

        val loadedPause = PauseModeState(
            isActive = prefs.getBoolean(KEY_PAUSE_ACTIVE, false),
            label = PauseModeState.sanitizeLabel(prefs.getString(KEY_PAUSE_LABEL, "")),
            preset = PauseModeState.normalizePreset(prefs.getString(KEY_PAUSE_PRESET, PauseModeState.PRESET_CUSTOM)),
            startsAtMillis = prefs.getLong(KEY_PAUSE_STARTS_AT_MS, 0L),
            endsAtMillis = prefs.getLong(KEY_PAUSE_ENDS_AT_MS, 0L),
            allowLearningApps = prefs.getBoolean(KEY_PAUSE_ALLOW_LEARNING, false)
        )
        val nowMillis = currentTimeMillisProvider()
        pauseModeState = if (loadedPause.isCurrentlyActive(nowMillis)) loadedPause else PauseModeState.INACTIVE

        val today = currentDateProvider()
        val savedDate = prefs.getString(KEY_LAST_DATE, null)
        // Always load packageLastUsedMillis so recent-app history survives midnight rollover.
        readLongMapFromJsonString(prefs.getString(KEY_PACKAGE_LAST_USED, null), packageLastUsedMillis)

        if (savedDate == today) {
            lastEvaluationDate = today
            readLongMapFromJsonString(prefs.getString(KEY_CATEGORY_USAGE, null), categoryUsageTodaySeconds)
            readLongMapFromJsonString(prefs.getString(KEY_PACKAGE_USAGE, null), packageUsageTodaySeconds)

            bonusMinutes.clear()
            val bonusStr = prefs.getString(KEY_BONUS_MINUTES, null)
            if (!bonusStr.isNullOrBlank()) {
                try {
                    val obj = JSONObject(bonusStr)
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        bonusMinutes[k] = obj.optInt(k, 0)
                    }
                } catch (ignored: Exception) {}
            }
            globalTimeBankDeltaMinutes = prefs.getInt(KEY_GLOBAL_TIME_BANK_DELTA, 0)
        } else {
            if (!savedDate.isNullOrBlank()) {
                val savedCatUsage = mutableMapOf<String, Long>()
                readLongMapFromJsonString(prefs.getString(KEY_CATEGORY_USAGE, null), savedCatUsage)
                val savedPkgUsage = mutableMapOf<String, Long>()
                readLongMapFromJsonString(prefs.getString(KEY_PACKAGE_USAGE, null), savedPkgUsage)
                val savedBonus = mutableMapOf<String, Int>()
                val bonusStr = prefs.getString(KEY_BONUS_MINUTES, null)
                if (!bonusStr.isNullOrBlank()) {
                    try {
                        val obj = JSONObject(bonusStr)
                        val keys = obj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            savedBonus[k] = obj.optInt(k, 0)
                        }
                    } catch (ignored: Exception) {}
                }
                val savedGlobalDelta = prefs.getInt(KEY_GLOBAL_TIME_BANK_DELTA, 0)
                archiveSnapshotForDate(
                    date = savedDate,
                    catUsage = savedCatUsage,
                    pkgUsage = savedPkgUsage,
                    bonus = savedBonus,
                    globalDelta = savedGlobalDelta,
                    onlyIfHasData = true
                )
            }
            lastEvaluationDate = today
            categoryUsageTodaySeconds.clear()
            packageUsageTodaySeconds.clear()
            bonusMinutes.clear()
            knownAppNames.clear()
            globalTimeBankDeltaMinutes = 0
            ticksSinceLastTelemetryArchive = 0
            saveToPreferences(prefs)
        }
    }

    companion object {
        private const val TAG = "AppLimitsManager"
        const val PREFS_NAME = "app_limits_prefs"
        private const val KEY_RULES_JSON = "key_rules_json"
        private const val KEY_LAST_DATE = "key_last_date"
        private const val KEY_CATEGORY_USAGE = "key_category_usage"
        private const val KEY_PACKAGE_USAGE = "key_package_usage"
        private const val KEY_PACKAGE_LAST_USED = "key_package_last_used"
        private const val KEY_BONUS_MINUTES = "key_bonus_minutes"
        private const val KEY_GLOBAL_TIME_BANK_DELTA = "key_global_time_bank_delta"
        private const val KEY_PAUSE_ACTIVE = "key_pause_active"
        private const val KEY_PAUSE_LABEL = "key_pause_label"
        private const val KEY_PAUSE_PRESET = "key_pause_preset"
        private const val KEY_PAUSE_STARTS_AT_MS = "key_pause_starts_at_ms"
        private const val KEY_PAUSE_ENDS_AT_MS = "key_pause_ends_at_ms"
        private const val KEY_PAUSE_ALLOW_LEARNING = "key_pause_allow_learning"
        private const val TELEMETRY_ARCHIVE_TICK_INTERVAL = 60
        private val LEARNING_NAME_KEYWORDS = listOf(
            "learn",
            "lernen",
            "schule",
            "school",
            "homework",
            "hausaufgaben",
            "study"
        )
        private val STRICT_ISO_DATE_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}$")

        fun isLearningCategory(category: CategoryConfig): Boolean {
            if (category.id.equals("cat-learning", ignoreCase = true)) return true
            if (category.icon?.equals("school", ignoreCase = true) == true) return true
            val lowerName = category.name.lowercase(Locale.ROOT)
            return LEARNING_NAME_KEYWORDS.any { lowerName.contains(it) }
        }

        /**
         * Parses a strict `yyyy-MM-dd` date string into an ISO-8601 weekday (`1` = Monday .. `7` = Sunday),
         * falling back to the current system [Calendar.getInstance] if [dateStr] cannot be parsed.
         */
        fun resolveIsoDayOfWeek(dateStr: String): Int {
            val calendar = Calendar.getInstance()
            val trimmed = dateStr.trim()
            if (STRICT_ISO_DATE_REGEX.matches(trimmed)) {
                try {
                    val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                        isLenient = false
                    }
                    val parsed = sdf.parse(trimmed)
                    if (parsed != null) {
                        calendar.time = parsed
                    }
                } catch (_: Exception) {
                    // Fall back to Calendar.getInstance()
                }
            }
            return when (calendar.get(Calendar.DAY_OF_WEEK)) {
                Calendar.MONDAY -> 1
                Calendar.TUESDAY -> 2
                Calendar.WEDNESDAY -> 3
                Calendar.THURSDAY -> 4
                Calendar.FRIDAY -> 5
                Calendar.SATURDAY -> 6
                Calendar.SUNDAY -> 7
                else -> 1
            }
        }

        @Volatile
        private var instance: AppLimitsManager? = null

        fun getInstance(context: Context? = null): AppLimitsManager {
            val existing = instance
            if (existing != null) {
                if (context != null) {
                    if (existing.appContext == null) {
                        existing.appContext = context.applicationContext
                    }
                    if (!existing.hasLoadedFromPrefs) {
                        val prefs = context.applicationContext.getSharedPreferences(
                            PREFS_NAME,
                            Context.MODE_PRIVATE
                        )
                        existing.loadFromPreferences(prefs)
                    }
                }
                return existing
            }

            return synchronized(this) {
                instance ?: AppLimitsManager().also { manager ->
                    if (context != null) {
                        manager.appContext = context.applicationContext
                        val prefs = context.applicationContext.getSharedPreferences(
                            PREFS_NAME,
                            Context.MODE_PRIVATE
                        )
                        manager.loadFromPreferences(prefs)
                    }
                    instance = manager
                }
            }
        }

        @androidx.annotation.VisibleForTesting
        fun setInstanceForTesting(manager: AppLimitsManager?) {
            synchronized(this) {
                instance = manager
            }
        }
    }
}
