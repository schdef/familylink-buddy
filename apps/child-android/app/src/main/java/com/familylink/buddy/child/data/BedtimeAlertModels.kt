package com.familylink.buddy.child.data

import org.json.JSONArray
import org.json.JSONObject

const val MAX_QUEUED_EVENTS = 50

data class BedtimeAlertConfig(
    val enabled: Boolean = false,
    val schoolStartHour: Int = DEFAULT_SCHOOL_START_HOUR,
    val schoolStartMinute: Int = DEFAULT_SCHOOL_START_MINUTE,
    val schoolEndHour: Int = DEFAULT_SCHOOL_END_HOUR,
    val schoolEndMinute: Int = DEFAULT_SCHOOL_END_MINUTE,
    val weekendStartHour: Int = DEFAULT_WEEKEND_START_HOUR,
    val weekendStartMinute: Int = DEFAULT_WEEKEND_START_MINUTE,
    val weekendEndHour: Int = DEFAULT_WEEKEND_END_HOUR,
    val weekendEndMinute: Int = DEFAULT_WEEKEND_END_MINUTE,
    val tonightOverrideActive: Boolean = false,
    val tonightOverrideDate: String = "",
    val tonightStartHour: Int = DEFAULT_TONIGHT_START_HOUR,
    val tonightStartMinute: Int = DEFAULT_TONIGHT_START_MINUTE,
    val tonightEndHour: Int = DEFAULT_TONIGHT_END_HOUR,
    val tonightEndMinute: Int = DEFAULT_TONIGHT_END_MINUTE,
    val holidayEnabled: Boolean = false,
    val holidayStartDate: String = "",
    val holidayEndDate: String = "",
    val holidayStartHour: Int = DEFAULT_HOLIDAY_START_HOUR,
    val holidayStartMinute: Int = DEFAULT_HOLIDAY_START_MINUTE,
    val holidayEndHour: Int = DEFAULT_HOLIDAY_END_HOUR,
    val holidayEndMinute: Int = DEFAULT_HOLIDAY_END_MINUTE,
    val allowedPackages: List<String> = emptyList(),
    val gracePeriodSeconds: Int = DEFAULT_GRACE_PERIOD_SECONDS,
    val repeatIntervalSeconds: Int = DEFAULT_REPEAT_INTERVAL_SECONDS
) {
    data class EffectiveWindow(
        val source: String,
        val startHour: Int,
        val startMinute: Int,
        val endHour: Int,
        val endMinute: Int
    ) {
        fun containsMinutesOfDay(minutesOfDay: Int): Boolean =
            isMinutesWithinWindow(minutesOfDay, startHour, startMinute, endHour, endMinute)
    }

    fun sanitized(): BedtimeAlertConfig = copy(
        schoolStartHour = schoolStartHour.coerceIn(0, 23),
        schoolStartMinute = schoolStartMinute.coerceIn(0, 59),
        schoolEndHour = schoolEndHour.coerceIn(0, 23),
        schoolEndMinute = schoolEndMinute.coerceIn(0, 59),
        weekendStartHour = weekendStartHour.coerceIn(0, 23),
        weekendStartMinute = weekendStartMinute.coerceIn(0, 59),
        weekendEndHour = weekendEndHour.coerceIn(0, 23),
        weekendEndMinute = weekendEndMinute.coerceIn(0, 59),
        tonightOverrideDate = tonightOverrideDate.trim(),
        tonightStartHour = tonightStartHour.coerceIn(0, 23),
        tonightStartMinute = tonightStartMinute.coerceIn(0, 59),
        tonightEndHour = tonightEndHour.coerceIn(0, 23),
        tonightEndMinute = tonightEndMinute.coerceIn(0, 59),
        holidayStartDate = holidayStartDate.trim(),
        holidayEndDate = holidayEndDate.trim(),
        holidayStartHour = holidayStartHour.coerceIn(0, 23),
        holidayStartMinute = holidayStartMinute.coerceIn(0, 59),
        holidayEndHour = holidayEndHour.coerceIn(0, 23),
        holidayEndMinute = holidayEndMinute.coerceIn(0, 59),
        allowedPackages = allowedPackages
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct(),
        gracePeriodSeconds = gracePeriodSeconds.coerceIn(
            MIN_GRACE_PERIOD_SECONDS,
            MAX_GRACE_PERIOD_SECONDS
        ),
        repeatIntervalSeconds = repeatIntervalSeconds.coerceIn(
            MIN_REPEAT_INTERVAL_SECONDS,
            MAX_REPEAT_INTERVAL_SECONDS
        )
    )

    /**
     * Resolves the effective bedtime alert window for [dateStr] (`yyyy-MM-dd`) and
     * [isoDayOfWeek] (`1` = Monday .. `7` = Sunday) using priority:
     * 1. Tonight-only override (when active and matching [dateStr])
     * 2. Multi-day holiday range (when enabled and [dateStr] falls inside inclusive range)
     * 3. Mon–Fri (`1..5`) school window / Sat–Sun (`6..7`) weekend window
     */
    fun resolveEffectiveWindow(dateStr: String, isoDayOfWeek: Int): EffectiveWindow? {
        val safe = sanitized()
        val normalizedDate = dateStr.trim()
        if (safe.tonightOverrideActive &&
            safe.tonightOverrideDate.isNotEmpty() &&
            safe.tonightOverrideDate == normalizedDate
        ) {
            return EffectiveWindow(
                source = WINDOW_SOURCE_TONIGHT_OVERRIDE,
                startHour = safe.tonightStartHour,
                startMinute = safe.tonightStartMinute,
                endHour = safe.tonightEndHour,
                endMinute = safe.tonightEndMinute
            )
        }
        if (safe.holidayEnabled &&
            isValidIsoDate(safe.holidayStartDate) &&
            isValidIsoDate(safe.holidayEndDate) &&
            isValidIsoDate(normalizedDate) &&
            safe.holidayStartDate <= safe.holidayEndDate &&
            normalizedDate in safe.holidayStartDate..safe.holidayEndDate
        ) {
            return EffectiveWindow(
                source = WINDOW_SOURCE_HOLIDAY,
                startHour = safe.holidayStartHour,
                startMinute = safe.holidayStartMinute,
                endHour = safe.holidayEndHour,
                endMinute = safe.holidayEndMinute
            )
        }
        return when (isoDayOfWeek) {
            in 1..5 -> EffectiveWindow(
                source = WINDOW_SOURCE_SCHOOL,
                startHour = safe.schoolStartHour,
                startMinute = safe.schoolStartMinute,
                endHour = safe.schoolEndHour,
                endMinute = safe.schoolEndMinute
            )
            6, 7 -> EffectiveWindow(
                source = WINDOW_SOURCE_WEEKEND,
                startHour = safe.weekendStartHour,
                startMinute = safe.weekendStartMinute,
                endHour = safe.weekendEndHour,
                endMinute = safe.weekendEndMinute
            )
            else -> null
        }
    }

    fun toJson(): JSONObject {
        val safe = sanitized()
        return JSONObject().apply {
            put("enabled", safe.enabled)
            put("schoolStartHour", safe.schoolStartHour)
            put("schoolStartMinute", safe.schoolStartMinute)
            put("schoolEndHour", safe.schoolEndHour)
            put("schoolEndMinute", safe.schoolEndMinute)
            put("weekendStartHour", safe.weekendStartHour)
            put("weekendStartMinute", safe.weekendStartMinute)
            put("weekendEndHour", safe.weekendEndHour)
            put("weekendEndMinute", safe.weekendEndMinute)
            put("tonightOverrideActive", safe.tonightOverrideActive)
            put("tonightOverrideDate", safe.tonightOverrideDate)
            put("tonightStartHour", safe.tonightStartHour)
            put("tonightStartMinute", safe.tonightStartMinute)
            put("tonightEndHour", safe.tonightEndHour)
            put("tonightEndMinute", safe.tonightEndMinute)
            put("holidayEnabled", safe.holidayEnabled)
            put("holidayStartDate", safe.holidayStartDate)
            put("holidayEndDate", safe.holidayEndDate)
            put("holidayStartHour", safe.holidayStartHour)
            put("holidayStartMinute", safe.holidayStartMinute)
            put("holidayEndHour", safe.holidayEndHour)
            put("holidayEndMinute", safe.holidayEndMinute)
            put("allowedPackages", JSONArray(safe.allowedPackages))
            put("gracePeriodSeconds", safe.gracePeriodSeconds)
            put("repeatIntervalSeconds", safe.repeatIntervalSeconds)
        }
    }

    companion object {
        const val DEFAULT_SCHOOL_START_HOUR = 20
        const val DEFAULT_SCHOOL_START_MINUTE = 30
        const val DEFAULT_SCHOOL_END_HOUR = 7
        const val DEFAULT_SCHOOL_END_MINUTE = 0

        const val DEFAULT_WEEKEND_START_HOUR = 21
        const val DEFAULT_WEEKEND_START_MINUTE = 30
        const val DEFAULT_WEEKEND_END_HOUR = 8
        const val DEFAULT_WEEKEND_END_MINUTE = 30

        const val DEFAULT_TONIGHT_START_HOUR = 21
        const val DEFAULT_TONIGHT_START_MINUTE = 30
        const val DEFAULT_TONIGHT_END_HOUR = 8
        const val DEFAULT_TONIGHT_END_MINUTE = 0

        const val DEFAULT_HOLIDAY_START_HOUR = 22
        const val DEFAULT_HOLIDAY_START_MINUTE = 0
        const val DEFAULT_HOLIDAY_END_HOUR = 9
        const val DEFAULT_HOLIDAY_END_MINUTE = 0

        const val DEFAULT_GRACE_PERIOD_SECONDS = 120
        const val MIN_GRACE_PERIOD_SECONDS = 30
        const val MAX_GRACE_PERIOD_SECONDS = 600

        const val DEFAULT_REPEAT_INTERVAL_SECONDS = 300
        const val MIN_REPEAT_INTERVAL_SECONDS = 60
        const val MAX_REPEAT_INTERVAL_SECONDS = 1800

        const val WINDOW_SOURCE_TONIGHT_OVERRIDE = "tonight_override"
        const val WINDOW_SOURCE_HOLIDAY = "holiday"
        const val WINDOW_SOURCE_SCHOOL = "school"
        const val WINDOW_SOURCE_WEEKEND = "weekend"

        const val REASON_NON_ALLOWED_APP = "non_allowed_app"
        const val REASON_ALLOWED_APP_BROWSING = "allowed_app_browsing"

        const val MAX_QUEUED_EVENTS = com.familylink.buddy.child.data.MAX_QUEUED_EVENTS

        private val ISO_DATE_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}$")

        private val KNOWN_AUDIO_PACKAGES = setOf(
            "com.spotify.music",
            "com.spotify.lite",
            "com.audible.application",
            "de.danoeh.antennapod",
            "com.google.android.apps.youtube.music",
            "com.bambuna.podcastaddict",
            "au.com.shiftyjelly.pocketcasts",
            "deezer.android.app",
            "com.soundcloud.android",
            "com.apple.android.music",
            "com.tonies.mytonies",
            "com.amazon.mp3",
            "com.aspiro.tidal",
            "com.napster.napster",
            "grit.storytel.app",
            "com.bookbeat.android",
            "com.nextory.nextory",
            "com.google.android.apps.podcasts",
            "com.spotify.kids"
        )

        private val KNOWN_AUDIO_KEYWORDS = listOf(
            "spotify",
            "audible",
            "antennapod",
            "youtube.music",
            "podcast",
            "pocketcasts",
            "deezer",
            "soundcloud",
            "apple.android.music",
            "tonies",
            "kinderlieder",
            "hoerbuch",
            "hörbuch",
            "hoerspiel",
            "hörspiel",
            "audiobook",
            "tigerbox",
            "storytel",
            "bookbeat",
            "tidal",
            "napster",
            "kika.audio",
            "radiodroid",
            "tunein"
        )

        private val KNOWN_CLOCK_PACKAGES = setOf(
            "com.android.deskclock",
            "com.google.android.deskclock",
            "com.sec.android.app.clockpackage",
            "com.samsung.android.app.clockpackage",
            "com.oneplus.deskclock",
            "com.huawei.deskclock",
            "com.miui.clock",
            "com.oppo.alarmclock",
            "com.coloros.alarmclock",
            "com.htc.android.worldclock",
            "com.asus.deskclock",
            "com.sonyericsson.organizer"
        )

        fun isValidIsoDate(dateStr: String): Boolean =
            ISO_DATE_REGEX.matches(dateStr.trim())

        /**
         * Returns `true` when [minutesOfDay] falls within the half-open `[start, end)` window.
         * Supports both same-day windows (e.g. `13:00` -> `15:00`) and overnight windows
         * (e.g. `20:30` -> `07:00`). Equal start and end returns `false` (empty window).
         */
        fun isMinutesWithinWindow(
            minutesOfDay: Int,
            startHour: Int,
            startMin: Int,
            endHour: Int,
            endMin: Int
        ): Boolean {
            val start = startHour.coerceIn(0, 23) * 60 + startMin.coerceIn(0, 59)
            val end = endHour.coerceIn(0, 23) * 60 + endMin.coerceIn(0, 59)
            if (start == end) return false
            val normalized = ((minutesOfDay % 1440) + 1440) % 1440
            return if (start < end) {
                normalized in start until end
            } else {
                normalized >= start || normalized < end
            }
        }

        fun isKnownAudioApp(packageName: String): Boolean {
            val lower = packageName.trim().lowercase()
            if (lower.isEmpty()) return false
            if (KNOWN_AUDIO_PACKAGES.contains(lower)) return true
            return KNOWN_AUDIO_KEYWORDS.any { lower.contains(it) }
        }

        fun isClockOrAlarmPackage(packageName: String): Boolean {
            val lower = packageName.trim().lowercase()
            if (lower.isEmpty()) return false
            if (KNOWN_CLOCK_PACKAGES.contains(lower)) return true
            return lower.contains(".deskclock") ||
                lower.contains(".clockpackage") ||
                lower.contains(".alarmclock") ||
                lower.endsWith(".clock")
        }

        fun fromJson(json: JSONObject): BedtimeAlertConfig {
            val allowed = mutableListOf<String>()
            val allowedArr = json.optJSONArray("allowedPackages")
            if (allowedArr != null) {
                for (i in 0 until allowedArr.length()) {
                    val pkg = allowedArr.optString(i, "").trim()
                    if (pkg.isNotEmpty()) allowed.add(pkg)
                }
            }
            return BedtimeAlertConfig(
                enabled = json.optBoolean("enabled", false),
                schoolStartHour = json.optInt("schoolStartHour", DEFAULT_SCHOOL_START_HOUR),
                schoolStartMinute = json.optInt("schoolStartMinute", DEFAULT_SCHOOL_START_MINUTE),
                schoolEndHour = json.optInt("schoolEndHour", DEFAULT_SCHOOL_END_HOUR),
                schoolEndMinute = json.optInt("schoolEndMinute", DEFAULT_SCHOOL_END_MINUTE),
                weekendStartHour = json.optInt("weekendStartHour", DEFAULT_WEEKEND_START_HOUR),
                weekendStartMinute = json.optInt("weekendStartMinute", DEFAULT_WEEKEND_START_MINUTE),
                weekendEndHour = json.optInt("weekendEndHour", DEFAULT_WEEKEND_END_HOUR),
                weekendEndMinute = json.optInt("weekendEndMinute", DEFAULT_WEEKEND_END_MINUTE),
                tonightOverrideActive = json.optBoolean("tonightOverrideActive", false),
                tonightOverrideDate = json.optString("tonightOverrideDate", ""),
                tonightStartHour = json.optInt("tonightStartHour", DEFAULT_TONIGHT_START_HOUR),
                tonightStartMinute = json.optInt("tonightStartMinute", DEFAULT_TONIGHT_START_MINUTE),
                tonightEndHour = json.optInt("tonightEndHour", DEFAULT_TONIGHT_END_HOUR),
                tonightEndMinute = json.optInt("tonightEndMinute", DEFAULT_TONIGHT_END_MINUTE),
                holidayEnabled = json.optBoolean("holidayEnabled", false),
                holidayStartDate = json.optString("holidayStartDate", ""),
                holidayEndDate = json.optString("holidayEndDate", ""),
                holidayStartHour = json.optInt("holidayStartHour", DEFAULT_HOLIDAY_START_HOUR),
                holidayStartMinute = json.optInt("holidayStartMinute", DEFAULT_HOLIDAY_START_MINUTE),
                holidayEndHour = json.optInt("holidayEndHour", DEFAULT_HOLIDAY_END_HOUR),
                holidayEndMinute = json.optInt("holidayEndMinute", DEFAULT_HOLIDAY_END_MINUTE),
                allowedPackages = allowed,
                gracePeriodSeconds = json.optInt("gracePeriodSeconds", DEFAULT_GRACE_PERIOD_SECONDS),
                repeatIntervalSeconds = json.optInt("repeatIntervalSeconds", DEFAULT_REPEAT_INTERVAL_SECONDS)
            ).sanitized()
        }
    }
}

data class BedtimeAlertEvent(
    val id: String,
    val packageName: String,
    val appName: String,
    val reason: String,
    val activeDurationSeconds: Long,
    val timestampMs: Long,
    val delivered: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("packageName", packageName)
        put("appName", appName)
        put("reason", reason)
        put("activeDurationSeconds", activeDurationSeconds.coerceAtLeast(0L))
        put("timestampMs", timestampMs)
        put("delivered", delivered)
    }

    companion object {
        fun fromJson(json: JSONObject): BedtimeAlertEvent = BedtimeAlertEvent(
            id = json.optString("id", ""),
            packageName = json.optString("packageName", ""),
            appName = json.optString("appName", ""),
            reason = json.optString("reason", BedtimeAlertConfig.REASON_NON_ALLOWED_APP),
            activeDurationSeconds = json.optLong("activeDurationSeconds", 0L).coerceAtLeast(0L),
            timestampMs = json.optLong("timestampMs", 0L),
            delivered = json.optBoolean("delivered", false)
        )
    }
}
