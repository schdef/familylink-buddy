package com.familylink.buddy.child.data

import android.content.Context
import android.provider.Settings
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.familylink.buddy.child.R
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.util.UUID

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "family_time_prefs")

class FamilyTimeRepository(private val context: Context) {

    val familyTimeData: Flow<FamilyTimeData> = context.dataStore.data
        .map { preferences ->
            val remaining = preferences[KEY_REMAINING_MINUTES] ?: 0
            val limit = preferences[KEY_LIMIT_MINUTES] ?: 0
            val lastUpdated = preferences[KEY_LAST_UPDATED] ?: System.currentTimeMillis()
            val usagesString = preferences[KEY_APP_USAGES] ?: ""
            val timeBankDelta = preferences[KEY_TIME_BANK_DELTA_MINUTES] ?: 0
            val baseLimit = preferences[KEY_BASE_LIMIT_MINUTES] ?: limit
            val categoriesString = preferences[KEY_CATEGORY_SUMMARIES] ?: ""

            FamilyTimeData(
                totalRemainingMinutes = remaining,
                totalLimitMinutes = limit,
                lastUpdatedMillis = lastUpdated,
                appUsages = deserializeAppUsages(usagesString),
                timeBankDeltaMinutes = timeBankDelta,
                baseLimitMinutes = baseLimit,
                categories = deserializeCategorySummaries(categoriesString)
            )
        }

    val volumeState: Flow<VolumeState> = context.dataStore.data
        .map { preferences ->
            VolumeState(
                mediaVolume = preferences[KEY_VOLUME_MEDIA] ?: -1,
                ringtoneVolume = preferences[KEY_VOLUME_RINGTONE] ?: -1,
                alarmVolume = preferences[KEY_VOLUME_ALARM] ?: -1,
                maxMediaVolume = preferences[KEY_VOLUME_MEDIA_MAX] ?: 15,
                maxRingtoneVolume = preferences[KEY_VOLUME_RINGTONE_MAX] ?: 15,
                maxAlarmVolume = preferences[KEY_VOLUME_ALARM_MAX] ?: 15,
                isMuted = preferences[KEY_VOLUME_MUTED] ?: false,
                deviceToken = preferences[KEY_DEVICE_TOKEN] ?: ""
            )
        }

    val timeBankState: Flow<TimeBankState> = context.dataStore.data
        .map { preferences ->
            TimeBankState(
                isEnabled = preferences[KEY_TIME_BANK_ENABLED] ?: true,
                isChildVisible = preferences[KEY_TIME_BANK_CHILD_VISIBLE] ?: true,
                balance = (preferences[KEY_TIME_BANK_BALANCE] ?: 0).coerceAtLeast(0),
                todayDeltaMinutes = preferences[KEY_TIME_BANK_TODAY_DELTA] ?: 0,
                deltaDate = preferences[KEY_TIME_BANK_DELTA_DATE] ?: ""
            )
        }

    val timeBankTransactions: Flow<List<TimeBankTransaction>> = context.dataStore.data
        .map { preferences ->
            TimeBankTransaction.deserializeList(preferences[KEY_TIME_BANK_TRANSACTIONS] ?: "")
        }

    val bedtimeSchedule: Flow<BedtimeSchedule> = context.dataStore.data
        .map { preferences ->
            val activeDays = parseActiveDaysCsv(
                preferences[KEY_BEDTIME_ACTIVE_DAYS],
                listOf(1, 2, 3, 4, 5, 6, 7)
            )
            BedtimeSchedule(
                isEnabled = preferences[KEY_BEDTIME_ENABLED] ?: false,
                bedtimeHour = preferences[KEY_BEDTIME_HOUR] ?: 20,
                bedtimeMinute = preferences[KEY_BEDTIME_MINUTE] ?: 30,
                wakeupHour = preferences[KEY_WAKEUP_HOUR] ?: 6,
                wakeupMinute = preferences[KEY_WAKEUP_MINUTE] ?: 45,
                activeDays = activeDays,
                isCurrentlyBlocked = preferences[KEY_BEDTIME_CURRENTLY_BLOCKED] ?: false
            )
        }

    val alarmClockConfig: Flow<AlarmClockConfig> = context.dataStore.data
        .map { preferences ->
            val activeDays = parseActiveDaysCsv(
                preferences[KEY_ALARM_ACTIVE_DAYS],
                listOf(1, 2, 3, 4, 5)
            )
            AlarmClockConfig(
                isEnabled = preferences[KEY_ALARM_ENABLED] ?: false,
                hour = preferences[KEY_ALARM_HOUR] ?: 7,
                minute = preferences[KEY_ALARM_MINUTE] ?: 0,
                activeDays = activeDays,
                label = preferences[KEY_ALARM_LABEL] ?: "",
                vibrate = preferences[KEY_ALARM_VIBRATE] ?: true,
                snoozeMinutes = preferences[KEY_ALARM_SNOOZE_MINUTES] ?: 5
            ).sanitized()
        }

    val parentPin: Flow<String?> = context.dataStore.data
        .map { preferences -> preferences[KEY_PARENT_PIN] }

    suspend fun setParentPin(pin: String?) {
        context.dataStore.edit { preferences ->
            if (pin.isNullOrBlank()) {
                preferences.remove(KEY_PARENT_PIN)
            } else {
                require(ParentPinManager.isValidPinFormat(pin)) {
                    "Parent PIN must be exactly 4 digits"
                }
                preferences[KEY_PARENT_PIN] = pin
            }
        }
    }

    suspend fun getParentPin(): String? {
        return context.dataStore.data.first()[KEY_PARENT_PIN]
    }

    fun getParentPinSync(): String? {
        return runBlocking { getParentPin() }
    }

    suspend fun isPinConfigured(): Boolean {
        val pin = getParentPin()
        return !pin.isNullOrBlank() && ParentPinManager.isValidPinFormat(pin)
    }

    fun isPinConfiguredSync(): Boolean {
        return runBlocking { isPinConfigured() }
    }

    fun verifyParentPin(enteredPin: String): Boolean {
        val configured = getParentPinSync()
        return ParentPinManager.verifyPin(enteredPin, configured)
    }

    fun getBedtimeScheduleSync(): BedtimeSchedule {
        return runBlocking {
            bedtimeSchedule.first()
        }
    }

    fun isBedtimeCurrentlyBlockedSync(): Boolean {
        return runBlocking {
            context.dataStore.data.first()[KEY_BEDTIME_CURRENTLY_BLOCKED] ?: false
        }
    }

    suspend fun updateBedtimeSchedule(schedule: BedtimeSchedule) {
        context.dataStore.edit { preferences ->
            preferences[KEY_BEDTIME_ENABLED] = schedule.isEnabled
            preferences[KEY_BEDTIME_HOUR] = schedule.bedtimeHour
            preferences[KEY_BEDTIME_MINUTE] = schedule.bedtimeMinute
            preferences[KEY_WAKEUP_HOUR] = schedule.wakeupHour
            preferences[KEY_WAKEUP_MINUTE] = schedule.wakeupMinute
            preferences[KEY_BEDTIME_ACTIVE_DAYS] = schedule.activeDays.joinToString(",")
            preferences[KEY_BEDTIME_CURRENTLY_BLOCKED] = schedule.isCurrentlyBlocked
        }
    }

    fun getAlarmClockConfigSync(): AlarmClockConfig {
        return runBlocking {
            alarmClockConfig.first()
        }
    }

    suspend fun updateAlarmClockConfig(config: AlarmClockConfig) {
        val sanitized = config.sanitized()
        context.dataStore.edit { preferences ->
            preferences[KEY_ALARM_ENABLED] = sanitized.isEnabled
            preferences[KEY_ALARM_HOUR] = sanitized.hour
            preferences[KEY_ALARM_MINUTE] = sanitized.minute
            preferences[KEY_ALARM_ACTIVE_DAYS] = sanitized.activeDays.joinToString(",")
            preferences[KEY_ALARM_LABEL] = sanitized.label
            preferences[KEY_ALARM_VIBRATE] = sanitized.vibrate
            preferences[KEY_ALARM_SNOOZE_MINUTES] = sanitized.snoozeMinutes
        }
    }

    suspend fun updateTimeBankState(state: TimeBankState) {
        context.dataStore.edit { preferences ->
            preferences[KEY_TIME_BANK_ENABLED] = state.isEnabled
            preferences[KEY_TIME_BANK_CHILD_VISIBLE] = state.isChildVisible
            preferences[KEY_TIME_BANK_BALANCE] = state.balance.coerceAtLeast(0)
            preferences[KEY_TIME_BANK_TODAY_DELTA] = state.todayDeltaMinutes
            preferences[KEY_TIME_BANK_DELTA_DATE] = state.deltaDate
        }
    }

    suspend fun clearTimeBankTransactions() {
        context.dataStore.edit { preferences ->
            preferences.remove(KEY_TIME_BANK_TRANSACTIONS)
        }
    }

    suspend fun recordTimeBankAdjustment(
        amount: Int,
        description: String,
        emoji: String,
        todayDate: String = TimeBankHelper.currentDateString(),
        categoryId: String? = null,
        applyToTodayDelta: Boolean = false
    ): Pair<TimeBankState, List<TimeBankTransaction>> {
        var resultState = TimeBankState()
        var resultTransactions = emptyList<TimeBankTransaction>()
        context.dataStore.edit { preferences ->
            val currentState = TimeBankState(
                isEnabled = preferences[KEY_TIME_BANK_ENABLED] ?: true,
                isChildVisible = preferences[KEY_TIME_BANK_CHILD_VISIBLE] ?: true,
                balance = (preferences[KEY_TIME_BANK_BALANCE] ?: 0).coerceAtLeast(0),
                todayDeltaMinutes = preferences[KEY_TIME_BANK_TODAY_DELTA] ?: 0,
                deltaDate = preferences[KEY_TIME_BANK_DELTA_DATE] ?: ""
            )
            val currentTransactions = TimeBankTransaction.deserializeList(
                preferences[KEY_TIME_BANK_TRANSACTIONS] ?: ""
            )
            val (updatedState, updatedTransactions) = TimeBankHelper.applyAdjustment(
                currentState = currentState,
                currentTransactions = currentTransactions,
                amount = amount,
                description = description,
                emoji = emoji,
                todayDate = todayDate,
                categoryId = categoryId,
                defaultBonusDescription = context.getString(R.string.time_bank_default_bonus),
                defaultDeductDescription = context.getString(R.string.time_bank_default_deduct),
                applyToTodayDelta = applyToTodayDelta
            )
            preferences[KEY_TIME_BANK_BALANCE] = updatedState.balance
            preferences[KEY_TIME_BANK_TODAY_DELTA] = updatedState.todayDeltaMinutes
            preferences[KEY_TIME_BANK_DELTA_DATE] = updatedState.deltaDate
            preferences[KEY_TIME_BANK_TRANSACTIONS] = TimeBankTransaction.serializeList(updatedTransactions)
            resultState = updatedState
            resultTransactions = updatedTransactions
        }
        return resultState to resultTransactions
    }

    /**
     * Atomically redeems [amount] Time Coins from the persistent wallet into today's screen-time
     * quota, returning the updated `(TimeBankState, List<TimeBankTransaction>)` pair or `null` if
     * the wallet balance is insufficient or [amount] <= 0.
     */
    suspend fun activateTimeCoins(
        amount: Int,
        categoryId: String? = null,
        description: String? = null,
        emoji: String = "🎮",
        todayDate: String = TimeBankHelper.currentDateString()
    ): Pair<TimeBankState, List<TimeBankTransaction>>? {
        var result: Pair<TimeBankState, List<TimeBankTransaction>>? = null
        context.dataStore.edit { preferences ->
            val currentState = TimeBankState(
                isEnabled = preferences[KEY_TIME_BANK_ENABLED] ?: true,
                isChildVisible = preferences[KEY_TIME_BANK_CHILD_VISIBLE] ?: true,
                balance = (preferences[KEY_TIME_BANK_BALANCE] ?: 0).coerceAtLeast(0),
                todayDeltaMinutes = preferences[KEY_TIME_BANK_TODAY_DELTA] ?: 0,
                deltaDate = preferences[KEY_TIME_BANK_DELTA_DATE] ?: ""
            )
            val currentTransactions = TimeBankTransaction.deserializeList(
                preferences[KEY_TIME_BANK_TRANSACTIONS] ?: ""
            )
            val outcome = TimeBankHelper.activateCoins(
                currentState = currentState,
                currentTransactions = currentTransactions,
                amount = amount,
                description = description.orEmpty(),
                emoji = emoji,
                todayDate = todayDate,
                categoryId = categoryId,
                defaultActivationDescription = context.getString(R.string.time_bank_activation_default_desc)
            ) ?: return@edit

            val (updatedState, updatedTransactions) = outcome
            preferences[KEY_TIME_BANK_BALANCE] = updatedState.balance
            preferences[KEY_TIME_BANK_TODAY_DELTA] = updatedState.todayDeltaMinutes
            preferences[KEY_TIME_BANK_DELTA_DATE] = updatedState.deltaDate
            preferences[KEY_TIME_BANK_TRANSACTIONS] = TimeBankTransaction.serializeList(updatedTransactions)
            result = outcome
        }
        return result
    }

    suspend fun updateFamilyTimeData(data: FamilyTimeData) {
        context.dataStore.edit { preferences ->
            preferences[KEY_REMAINING_MINUTES] = data.totalRemainingMinutes
            preferences[KEY_LIMIT_MINUTES] = data.totalLimitMinutes
            preferences[KEY_LAST_UPDATED] = data.lastUpdatedMillis
            preferences[KEY_APP_USAGES] = serializeAppUsages(data.appUsages)
            preferences[KEY_TIME_BANK_DELTA_MINUTES] = data.timeBankDeltaMinutes
            preferences[KEY_BASE_LIMIT_MINUTES] = data.baseLimitMinutes
            preferences[KEY_CATEGORY_SUMMARIES] = serializeCategorySummaries(data.categories)
        }
    }

    /**
     * Synchronizes [FamilyTimeData] in DataStore from the live [AppLimitsManager] categories,
     * per-app usages, and Time Bank delta. When no categories are configured yet:
     * - if [clearWhenEmpty] is true (e.g. parent saved empty rules via `/set_app_rules`), clears stored limits/apps;
     * - otherwise, if [fallbackDeltaAmount] != 0, applies the adjustment directly to the stored pool.
     */
    suspend fun syncFamilyTimeFromAppLimits(
        appLimitsManager: AppLimitsManager,
        fallbackDeltaAmount: Int = 0,
        clearWhenEmpty: Boolean = false
    ): FamilyTimeData {
        appLimitsManager.checkMidnightReset()
        val rules = appLimitsManager.getRules()
        val current = familyTimeData.first()

        if (rules.categories.isEmpty()) {
            if (clearWhenEmpty) {
                val cleared = FamilyTimeData(
                    totalRemainingMinutes = 0,
                    totalLimitMinutes = 0,
                    lastUpdatedMillis = System.currentTimeMillis(),
                    appUsages = emptyList(),
                    timeBankDeltaMinutes = 0,
                    baseLimitMinutes = 0,
                    categories = emptyList()
                )
                updateFamilyTimeData(cleared)
                return cleared
            }
            if (fallbackDeltaAmount == 0) {
                return current
            }
            val tbState = timeBankState.first()
            val updated = computeFallbackTimeBankUpdate(
                current = current,
                timeBankState = tbState,
                fallbackDeltaAmount = fallbackDeltaAmount
            )
            updateFamilyTimeData(updated)
            return updated
        }

        val recentHistoryByPkg: Map<String, Long> = try {
            val sinceMs = System.currentTimeMillis() - 7L * 86_400_000L
            CommunicationDatabaseHelper.getInstance(context)
                .getAppHistorySince(sinceMs, limit = 200)
                .groupBy { it.packageName }
                .mapValues { (_, records) -> records.maxOfOrNull { it.timestamp } ?: 0L }
        } catch (_: Exception) {
            emptyMap()
        }

        val synced = computeSyncedFamilyTimeData(
            appLimitsManager = appLimitsManager,
            existingAppUsages = current.appUsages,
            resolveLabel = { pkg, existing -> resolvePackageLabel(pkg, existing) },
            lastUsedLookup = { pkg ->
                maxOf(appLimitsManager.getPackageLastUsedMillis(pkg), recentHistoryByPkg[pkg] ?: 0L)
            }
        )
        updateFamilyTimeData(synced)
        return synced
    }

    private fun resolvePackageLabel(pkg: String, existing: List<AppUsage>): String {
        existing.firstOrNull { it.packageName == pkg && it.appName.isNotBlank() && it.appName != pkg }?.let {
            return it.appName
        }
        return try {
            val pm = context.packageManager
            val appInfo = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(pkg, android.content.pm.PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(pkg, 0)
            }
            pm.getApplicationLabel(appInfo).toString().takeIf { it.isNotBlank() } ?: pkg
        } catch (e: Exception) {
            pkg
        }
    }

    suspend fun updateVolumeState(state: VolumeState) {
        context.dataStore.edit { preferences ->
            preferences[KEY_VOLUME_MEDIA] = state.mediaVolume
            preferences[KEY_VOLUME_RINGTONE] = state.ringtoneVolume
            preferences[KEY_VOLUME_ALARM] = state.alarmVolume
            preferences[KEY_VOLUME_MEDIA_MAX] = state.maxMediaVolume
            preferences[KEY_VOLUME_RINGTONE_MAX] = state.maxRingtoneVolume
            preferences[KEY_VOLUME_ALARM_MAX] = state.maxAlarmVolume
            preferences[KEY_VOLUME_MUTED] = state.isMuted
        }
    }

    suspend fun updateDeviceToken(token: String) {
        context.dataStore.edit { preferences ->
            preferences[KEY_DEVICE_TOKEN] = token
        }
    }

    val deviceToken: Flow<String> = context.dataStore.data
        .map { preferences -> preferences[KEY_DEVICE_TOKEN] ?: "" }

    suspend fun getOrCreateDeviceToken(): String {
        val current = context.dataStore.data.first()[KEY_DEVICE_TOKEN]
        if (!current.isNullOrBlank()) {
            return current
        }
        val newToken = UUID.randomUUID().toString()
        updateDeviceToken(newToken)
        return newToken
    }

    fun getOrCreateDeviceTokenSync(): String {
        return runBlocking {
            getOrCreateDeviceToken()
        }
    }

    suspend fun getOrCreatePairingCode(): String {
        val current = context.dataStore.data.first()[KEY_PAIRING_CODE]
        if (current != null && PAIRING_CODE_REGEX.matches(current)) {
            return current
        }
        val code = String.format(java.util.Locale.US, "%06d", java.security.SecureRandom().nextInt(1_000_000))
        context.dataStore.edit { preferences ->
            preferences[KEY_PAIRING_CODE] = code
        }
        return code
    }

    fun getOrCreatePairingCodeSync(): String {
        return runBlocking {
            getOrCreatePairingCode()
        }
    }

    fun getDeviceIdSync(): String {
        val androidId = try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        } catch (e: Exception) {
            null
        }
        if (!androidId.isNullOrBlank()) {
            return androidId
        }
        val prefs = context.getSharedPreferences("device_identity", Context.MODE_PRIVATE)
        var cached = prefs.getString("device_id", null)
        if (cached.isNullOrBlank()) {
            cached = UUID.randomUUID().toString().replace("-", "").take(12)
            prefs.edit().putString("device_id", cached).apply()
        }
        return cached
    }

    val isSetupCompleted: Flow<Boolean> = context.dataStore.data
        .map { preferences -> preferences[KEY_SETUP_COMPLETED] ?: false }

    suspend fun setSetupCompleted(completed: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[KEY_SETUP_COMPLETED] = completed
        }
    }

    fun isSetupCompletedSync(): Boolean {
        return runBlocking {
            context.dataStore.data.first()[KEY_SETUP_COMPLETED] ?: false
        }
    }

    suspend fun getOrCreateDeviceId(): String {
        val current = context.dataStore.data.first()[KEY_DEVICE_ID]
        if (!current.isNullOrBlank()) {
            return current
        }
        val id = getDeviceIdSync()
        context.dataStore.edit { preferences ->
            preferences[KEY_DEVICE_ID] = id
        }
        return id
    }

    companion object {
        private val KEY_REMAINING_MINUTES = intPreferencesKey("remaining_minutes")
        private val KEY_LIMIT_MINUTES = intPreferencesKey("limit_minutes")
        private val KEY_LAST_UPDATED = longPreferencesKey("last_updated")
        private val KEY_APP_USAGES = stringPreferencesKey("app_usages")
        private val KEY_TIME_BANK_DELTA_MINUTES = intPreferencesKey("time_bank_delta_minutes")
        private val KEY_BASE_LIMIT_MINUTES = intPreferencesKey("base_limit_minutes")
        private val KEY_CATEGORY_SUMMARIES = stringPreferencesKey("category_summaries_json")
        // Volume state
        private val KEY_VOLUME_MEDIA = intPreferencesKey("volume_media")
        private val KEY_VOLUME_RINGTONE = intPreferencesKey("volume_ringtone")
        private val KEY_VOLUME_ALARM = intPreferencesKey("volume_alarm")
        private val KEY_VOLUME_MEDIA_MAX = intPreferencesKey("volume_media_max")
        private val KEY_VOLUME_RINGTONE_MAX = intPreferencesKey("volume_ringtone_max")
        private val KEY_VOLUME_ALARM_MAX = intPreferencesKey("volume_alarm_max")
        private val KEY_VOLUME_MUTED = booleanPreferencesKey("volume_muted")
        private val KEY_DEVICE_TOKEN = stringPreferencesKey("device_token")
        private val KEY_PAIRING_CODE = stringPreferencesKey("pairing_code")
        private val PAIRING_CODE_REGEX = Regex("^\\d{6}$")
        private val KEY_DEVICE_ID = stringPreferencesKey("device_id")
        private val KEY_TIME_BANK_ENABLED = booleanPreferencesKey("time_bank_enabled")
        private val KEY_TIME_BANK_CHILD_VISIBLE = booleanPreferencesKey("time_bank_child_visible")
        private val KEY_TIME_BANK_BALANCE = intPreferencesKey("time_bank_balance")
        private val KEY_TIME_BANK_TODAY_DELTA = intPreferencesKey("time_bank_today_delta")
        private val KEY_TIME_BANK_DELTA_DATE = stringPreferencesKey("time_bank_delta_date")
        private val KEY_TIME_BANK_TRANSACTIONS = stringPreferencesKey("time_bank_transactions")
        // Bedtime schedule
        private val KEY_BEDTIME_ENABLED = booleanPreferencesKey("bedtime_enabled")
        private val KEY_BEDTIME_HOUR = intPreferencesKey("bedtime_hour")
        private val KEY_BEDTIME_MINUTE = intPreferencesKey("bedtime_minute")
        private val KEY_WAKEUP_HOUR = intPreferencesKey("bedtime_wakeup_hour")
        private val KEY_WAKEUP_MINUTE = intPreferencesKey("bedtime_wakeup_minute")
        private val KEY_BEDTIME_ACTIVE_DAYS = stringPreferencesKey("bedtime_active_days")
        private val KEY_BEDTIME_CURRENTLY_BLOCKED = booleanPreferencesKey("bedtime_currently_blocked")
        // Kid Alarm Clock
        private val KEY_ALARM_ENABLED = booleanPreferencesKey("alarm_clock_enabled")
        private val KEY_ALARM_HOUR = intPreferencesKey("alarm_clock_hour")
        private val KEY_ALARM_MINUTE = intPreferencesKey("alarm_clock_minute")
        private val KEY_ALARM_ACTIVE_DAYS = stringPreferencesKey("alarm_clock_active_days")
        private val KEY_ALARM_LABEL = stringPreferencesKey("alarm_clock_label")
        private val KEY_ALARM_VIBRATE = booleanPreferencesKey("alarm_clock_vibrate")
        private val KEY_ALARM_SNOOZE_MINUTES = intPreferencesKey("alarm_clock_snooze_minutes")
        private val KEY_PARENT_PIN = stringPreferencesKey("parent_pin")
        private val KEY_SETUP_COMPLETED = booleanPreferencesKey("setup_completed")

        /**
         * Parses a comma-separated list of active weekday numbers (`1..7`), returning [defaultDays]
         * when [rawDaysStr] is `null` or `emptyList()` when explicitly blank.
         */
        fun parseActiveDaysCsv(rawDaysStr: String?, defaultDays: List<Int>): List<Int> {
            return when {
                rawDaysStr == null -> defaultDays
                rawDaysStr.isBlank() -> emptyList()
                else -> rawDaysStr.split(",").mapNotNull { it.trim().toIntOrNull() }
            }
        }

        /**
         * Applies a fallback Time Bank delta directly to stored [FamilyTimeData] when no app
         * limit categories are configured yet.
         */
        fun computeFallbackTimeBankUpdate(
            current: FamilyTimeData,
            timeBankState: TimeBankState,
            fallbackDeltaAmount: Int,
            todayDate: String = TimeBankHelper.currentDateString(),
            nowMillis: Long = System.currentTimeMillis()
        ): FamilyTimeData {
            if (fallbackDeltaAmount == 0) return current
            val todayDelta = timeBankState.effectiveTodayDelta(todayDate)
            return current.copy(
                timeBankDeltaMinutes = todayDelta,
                totalLimitMinutes = (current.baseLimitMinutes + todayDelta).coerceAtLeast(0),
                totalRemainingMinutes = (current.totalRemainingMinutes + fallbackDeltaAmount).coerceAtLeast(0),
                lastUpdatedMillis = nowMillis
            )
        }

        fun computeSyncedFamilyTimeData(
            appLimitsManager: AppLimitsManager,
            existingAppUsages: List<AppUsage> = emptyList(),
            clearWhenEmpty: Boolean = false,
            fallbackData: FamilyTimeData? = null,
            resolveLabel: (String, List<AppUsage>) -> String = { pkg, existing ->
                existing.firstOrNull { it.packageName == pkg && it.appName.isNotBlank() && it.appName != pkg }?.appName ?: pkg
            },
            lastUsedLookup: (String) -> Long = { pkg -> appLimitsManager.getPackageLastUsedMillis(pkg) }
        ): FamilyTimeData {
            appLimitsManager.checkMidnightReset()
            val rules = appLimitsManager.getRules()
            if (rules.categories.isEmpty()) {
                if (clearWhenEmpty || fallbackData == null) {
                    return FamilyTimeData(
                        totalRemainingMinutes = 0,
                        totalLimitMinutes = 0,
                        lastUpdatedMillis = System.currentTimeMillis(),
                        appUsages = emptyList(),
                        timeBankDeltaMinutes = 0,
                        baseLimitMinutes = 0,
                        categories = emptyList()
                    )
                }
                return fallbackData
            }

            val baseLimit = rules.categories.sumOf { appLimitsManager.getBaseDailyLimitMinutes(it) }
            val effectiveLimit = rules.categories.sumOf { appLimitsManager.getEffectiveCategoryLimitMinutes(it) }
            val deltaMinutes = effectiveLimit - baseLimit

            val categorySummaries = mutableListOf<CategoryTimeSummary>()
            val appUsages = mutableListOf<AppUsage>()
            val seenPackages = mutableSetOf<String>()
            var totalRemaining = 0

            for (cat in rules.categories) {
                val catBase = appLimitsManager.getBaseDailyLimitMinutes(cat)
                val catEff = appLimitsManager.getEffectiveCategoryLimitMinutes(cat)
                val catUsedMin = (appLimitsManager.getCategoryUsageSeconds(cat.id) / 60L).toInt()
                val catRem = (catEff - catUsedMin).coerceAtLeast(0)
                totalRemaining += catRem

                categorySummaries.add(
                    CategoryTimeSummary(
                        id = cat.id,
                        name = cat.name,
                        icon = cat.icon,
                        usedMinutes = catUsedMin,
                        baseLimitMinutes = catBase,
                        effectiveLimitMinutes = catEff,
                        remainingMinutes = catRem,
                        appCount = cat.packages.size,
                        timeWindowEnabled = cat.timeWindowEnabled,
                        allowedTimeWindowLabel = if (cat.timeWindowEnabled) cat.formatAllowedTimeWindow() else "",
                        isOutsideTimeWindow = !appLimitsManager.isCategoryWithinAllowedTimeWindow(cat)
                    )
                )

                for (pkg in cat.packages) {
                    if (!seenPackages.add(pkg)) continue
                    val usedMin = (appLimitsManager.getPackageUsageSeconds(pkg) / 60L).toInt()
                    val perAppCap = cat.perAppLimitsMinutes[pkg]
                    val hasIndividualCap = perAppCap != null && perAppCap > 0
                    val limitMin = if (hasIndividualCap) perAppCap!! else catEff
                    val label = resolveLabel(pkg, existingAppUsages)
                    val existingLastUsed = existingAppUsages.firstOrNull { it.packageName == pkg }?.lastUsedMillis ?: 0L
                    val lastUsed = maxOf(lastUsedLookup(pkg), existingLastUsed)
                    appUsages.add(
                        AppUsage(
                            packageName = pkg,
                            appName = label,
                            usedMinutes = usedMin,
                            limitMinutes = limitMin,
                            categoryId = cat.id,
                            categoryName = cat.name,
                            categoryRemainingMinutes = catRem,
                            hasIndividualCap = hasIndividualCap,
                            lastUsedMillis = lastUsed
                        )
                    )
                }
            }

            return FamilyTimeData(
                totalRemainingMinutes = totalRemaining,
                totalLimitMinutes = effectiveLimit,
                lastUpdatedMillis = System.currentTimeMillis(),
                appUsages = appUsages,
                timeBankDeltaMinutes = deltaMinutes,
                baseLimitMinutes = baseLimit,
                categories = categorySummaries
            )
        }

        fun serializeCategorySummaries(categories: List<CategoryTimeSummary>): String {
            val array = org.json.JSONArray()
            categories.forEach { cat ->
                val obj = org.json.JSONObject().apply {
                    put("id", cat.id)
                    put("name", cat.name)
                    if (!cat.icon.isNullOrBlank()) put("icon", cat.icon)
                    put("used", cat.usedMinutes)
                    put("baseLimit", cat.baseLimitMinutes)
                    put("effectiveLimit", cat.effectiveLimitMinutes)
                    put("remaining", cat.remainingMinutes)
                    put("appCount", cat.appCount)
                    put("twEnabled", cat.timeWindowEnabled)
                    put("twLabel", cat.allowedTimeWindowLabel)
                    put("twOutside", cat.isOutsideTimeWindow)
                }
                array.put(obj)
            }
            return array.toString()
        }

        fun deserializeCategorySummaries(serialized: String): List<CategoryTimeSummary> {
            if (serialized.isBlank() || serialized == "[]") return emptyList()
            return try {
                val array = org.json.JSONArray(serialized)
                (0 until array.length()).map { i ->
                    val obj = array.getJSONObject(i)
                    val effLimit = obj.optInt("effectiveLimit", 0)
                    CategoryTimeSummary(
                        id = obj.optString("id", ""),
                        name = obj.optString("name", ""),
                        icon = obj.optString("icon", "").takeIf { it.isNotBlank() },
                        usedMinutes = obj.optInt("used", 0),
                        baseLimitMinutes = obj.optInt("baseLimit", effLimit),
                        effectiveLimitMinutes = effLimit,
                        remainingMinutes = obj.optInt("remaining", 0),
                        appCount = obj.optInt("appCount", 0),
                        timeWindowEnabled = obj.optBoolean("twEnabled", false),
                        allowedTimeWindowLabel = obj.optString("twLabel", ""),
                        isOutsideTimeWindow = obj.optBoolean("twOutside", false)
                    )
                }
            } catch (_: Exception) {
                emptyList()
            }
        }

        fun serializeAppUsages(usages: List<AppUsage>): String {
            val array = org.json.JSONArray()
            usages.forEach { app ->
                val obj = org.json.JSONObject().apply {
                    put("pkg", app.packageName)
                    put("name", app.appName)
                    put("used", app.usedMinutes)
                    put("limit", app.limitMinutes)
                    if (app.categoryId.isNotEmpty()) put("catId", app.categoryId)
                    if (app.categoryName.isNotEmpty()) put("catName", app.categoryName)
                    if (app.categoryRemainingMinutes >= 0) put("catRem", app.categoryRemainingMinutes)
                    if (app.hasIndividualCap) put("indCap", true)
                    if (app.lastUsedMillis > 0L) put("lastUsed", app.lastUsedMillis)
                }
                array.put(obj)
            }
            return array.toString()
        }

        fun deserializeAppUsages(serialized: String): List<AppUsage> {
            if (serialized.isEmpty() || serialized == "[]") return emptyList()
            // Legacy CSV format detection
            if (!serialized.startsWith("[")) {
                return deserializeLegacyCsv(serialized)
            }
            return try {
                val array = org.json.JSONArray(serialized)
                (0 until array.length()).map { i ->
                    val obj = array.getJSONObject(i)
                    AppUsage(
                        packageName = obj.optString("pkg", ""),
                        appName = obj.optString("name", ""),
                        usedMinutes = obj.optInt("used", 0),
                        limitMinutes = obj.optInt("limit", 0),
                        categoryId = obj.optString("catId", ""),
                        categoryName = obj.optString("catName", ""),
                        categoryRemainingMinutes = obj.optInt("catRem", -1),
                        hasIndividualCap = obj.optBoolean("indCap", false),
                        lastUsedMillis = obj.optLong("lastUsed", 0L)
                    )
                }
            } catch (e: Exception) {
                emptyList()
            }
        }

        private fun deserializeLegacyCsv(serialized: String): List<AppUsage> {
            if (serialized.isEmpty()) return emptyList()
            return try {
                serialized.split("|").mapNotNull {
                    val parts = it.split(";")
                    if (parts.size == 4) {
                        AppUsage(
                            packageName = parts[0],
                            appName = parts[1],
                            usedMinutes = parts[2].toIntOrNull() ?: 0,
                            limitMinutes = parts[3].toIntOrNull() ?: 0
                        )
                    } else null
                }
            } catch (e: Exception) {
                emptyList()
            }
        }
    }
}
