package com.familylink.buddy.child

import android.content.SharedPreferences
import com.familylink.buddy.child.data.BedtimeAlertConfig
import com.familylink.buddy.child.data.BedtimeAlertEvent
import com.familylink.buddy.child.data.BedtimeAlertManager
import com.familylink.buddy.child.data.MAX_QUEUED_EVENTS
import com.familylink.buddy.child.service.LocalHttpServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BedtimeAlertsAndBonusTest {

    private class FakeSharedPreferences : SharedPreferences {
        private val data = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? =
            (data[key] as? String) ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? MutableSet<String>) ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            (data[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun edit(): SharedPreferences.Editor = FakeEditor(this)
        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) {}
        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) {}

        private class FakeEditor(private val prefs: FakeSharedPreferences) : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private var cleared = false

            override fun putString(key: String?, value: String?) = apply { pending[key ?: ""] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) =
                apply { pending[key ?: ""] = values }
            override fun putInt(key: String?, value: Int) = apply { pending[key ?: ""] = value }
            override fun putLong(key: String?, value: Long) = apply { pending[key ?: ""] = value }
            override fun putFloat(key: String?, value: Float) = apply { pending[key ?: ""] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { pending[key ?: ""] = value }
            override fun remove(key: String?) = apply { pending.remove(key ?: ""); prefs.data.remove(key) }
            override fun clear() = apply { cleared = true; pending.clear() }
            override fun commit(): Boolean {
                if (cleared) prefs.data.clear()
                prefs.data.putAll(pending)
                return true
            }
            override fun apply() {
                commit()
            }
        }
    }

    @Test
    fun testConfigDefaultsJsonRoundTripAndClamping() {
        val defaults = BedtimeAlertConfig()
        assertFalse(defaults.enabled)
        assertEquals(20, defaults.schoolStartHour)
        assertEquals(30, defaults.schoolStartMinute)
        assertEquals(7, defaults.schoolEndHour)
        assertEquals(0, defaults.schoolEndMinute)
        assertEquals(21, defaults.weekendStartHour)
        assertEquals(30, defaults.weekendStartMinute)
        assertEquals(8, defaults.weekendEndHour)
        assertEquals(30, defaults.weekendEndMinute)
        assertEquals(120, defaults.gracePeriodSeconds)
        assertEquals(300, defaults.repeatIntervalSeconds)

        val custom = BedtimeAlertConfig(
            enabled = true,
            schoolStartHour = 25,
            schoolStartMinute = -5,
            schoolEndHour = 6,
            schoolEndMinute = 75,
            weekendStartHour = 22,
            weekendStartMinute = 15,
            weekendEndHour = 9,
            weekendEndMinute = 0,
            tonightOverrideActive = true,
            tonightOverrideDate = " 2026-12-26 ",
            tonightStartHour = 23,
            tonightStartMinute = 0,
            tonightEndHour = 8,
            tonightEndMinute = 30,
            holidayEnabled = true,
            holidayStartDate = " 2026-12-20 ",
            holidayEndDate = " 2027-01-03 ",
            holidayStartHour = 22,
            holidayStartMinute = 30,
            holidayEndHour = 9,
            holidayEndMinute = 15,
            allowedPackages = listOf(" com.spotify.music ", "", "com.spotify.music", "com.audible.application"),
            gracePeriodSeconds = 5,
            repeatIntervalSeconds = 9999
        )

        val roundTrip = BedtimeAlertConfig.fromJson(custom.toJson())
        assertTrue(roundTrip.enabled)
        assertEquals(23, roundTrip.schoolStartHour)
        assertEquals(0, roundTrip.schoolStartMinute)
        assertEquals(6, roundTrip.schoolEndHour)
        assertEquals(59, roundTrip.schoolEndMinute)
        assertEquals("2026-12-26", roundTrip.tonightOverrideDate)
        assertEquals("2026-12-20", roundTrip.holidayStartDate)
        assertEquals("2027-01-03", roundTrip.holidayEndDate)
        assertEquals(listOf("com.spotify.music", "com.audible.application"), roundTrip.allowedPackages)
        assertEquals(30, roundTrip.gracePeriodSeconds)
        assertEquals(1800, roundTrip.repeatIntervalSeconds)
    }

    @Test
    fun testWindowMathAndSchedulePriority() {
        // Overnight window 20:30 -> 07:00
        assertFalse(BedtimeAlertConfig.isMinutesWithinWindow(20 * 60 + 29, 20, 30, 7, 0))
        assertTrue(BedtimeAlertConfig.isMinutesWithinWindow(20 * 60 + 30, 20, 30, 7, 0))
        assertTrue(BedtimeAlertConfig.isMinutesWithinWindow(23 * 60 + 59, 20, 30, 7, 0))
        assertTrue(BedtimeAlertConfig.isMinutesWithinWindow(0, 20, 30, 7, 0))
        assertTrue(BedtimeAlertConfig.isMinutesWithinWindow(6 * 60 + 59, 20, 30, 7, 0))
        assertFalse(BedtimeAlertConfig.isMinutesWithinWindow(7 * 60, 20, 30, 7, 0))

        // Same-day window 13:00 -> 15:00
        assertFalse(BedtimeAlertConfig.isMinutesWithinWindow(12 * 60 + 59, 13, 0, 15, 0))
        assertTrue(BedtimeAlertConfig.isMinutesWithinWindow(13 * 60, 13, 0, 15, 0))
        assertTrue(BedtimeAlertConfig.isMinutesWithinWindow(14 * 60 + 59, 13, 0, 15, 0))
        assertFalse(BedtimeAlertConfig.isMinutesWithinWindow(15 * 60, 13, 0, 15, 0))

        // Equal start and end -> empty window
        assertFalse(BedtimeAlertConfig.isMinutesWithinWindow(12 * 60, 12, 0, 12, 0))

        val cfg = BedtimeAlertConfig(
            enabled = true,
            holidayEnabled = true,
            holidayStartDate = "2026-12-20",
            holidayEndDate = "2026-12-30",
            holidayStartHour = 22,
            holidayStartMinute = 0,
            holidayEndHour = 9,
            holidayEndMinute = 0,
            tonightOverrideActive = true,
            tonightOverrideDate = "2026-12-26",
            tonightStartHour = 23,
            tonightStartMinute = 0,
            tonightEndHour = 8,
            tonightEndMinute = 0
        )

        // Priority 1: Tonight override beats holiday & weekend
        val tonight = cfg.resolveEffectiveWindow("2026-12-26", 6)!!
        assertEquals(BedtimeAlertConfig.WINDOW_SOURCE_TONIGHT_OVERRIDE, tonight.source)
        assertEquals(23, tonight.startHour)

        // Priority 2: Holiday beats school & weekend
        val holidayStart = cfg.resolveEffectiveWindow("2026-12-20", 7)!!
        assertEquals(BedtimeAlertConfig.WINDOW_SOURCE_HOLIDAY, holidayStart.source)
        val holidayEnd = cfg.resolveEffectiveWindow("2026-12-30", 3)!!
        assertEquals(BedtimeAlertConfig.WINDOW_SOURCE_HOLIDAY, holidayEnd.source)

        // Priority 3: After holiday end date reverts to school/weekend
        val afterHolidaySchool = cfg.resolveEffectiveWindow("2026-12-31", 4)!!
        assertEquals(BedtimeAlertConfig.WINDOW_SOURCE_SCHOOL, afterHolidaySchool.source)
        assertEquals(20, afterHolidaySchool.startHour)
        val weekend = cfg.resolveEffectiveWindow("2027-01-02", 6)!!
        assertEquals(BedtimeAlertConfig.WINDOW_SOURCE_WEEKEND, weekend.source)
        assertEquals(21, weekend.startHour)
    }

    @Test
    fun testAudioAndClockPackageHelpers() {
        assertTrue(BedtimeAlertConfig.isKnownAudioApp("com.spotify.music"))
        assertTrue(BedtimeAlertConfig.isKnownAudioApp("com.audible.application"))
        assertTrue(BedtimeAlertConfig.isKnownAudioApp("de.danoeh.antennapod"))
        assertTrue(BedtimeAlertConfig.isKnownAudioApp("com.google.android.apps.youtube.music"))
        assertTrue(BedtimeAlertConfig.isKnownAudioApp("com.bambuna.podcastaddict"))
        assertTrue(BedtimeAlertConfig.isKnownAudioApp("au.com.shiftyjelly.pocketcasts"))
        assertTrue(BedtimeAlertConfig.isKnownAudioApp("deezer.android.app"))
        assertTrue(BedtimeAlertConfig.isKnownAudioApp("com.soundcloud.android"))
        assertTrue(BedtimeAlertConfig.isKnownAudioApp("com.apple.android.music"))
        assertTrue(BedtimeAlertConfig.isKnownAudioApp("com.tonies.mytonies"))
        assertTrue(BedtimeAlertConfig.isKnownAudioApp("de.example.kinderlieder"))
        assertFalse(BedtimeAlertConfig.isKnownAudioApp("com.google.android.youtube"))
        assertFalse(BedtimeAlertConfig.isKnownAudioApp("com.roblox.client"))

        assertTrue(BedtimeAlertConfig.isClockOrAlarmPackage("com.google.android.deskclock"))
        assertTrue(BedtimeAlertConfig.isClockOrAlarmPackage("com.sec.android.app.clockpackage"))
        assertTrue(BedtimeAlertConfig.isClockOrAlarmPackage("com.android.deskclock"))
        assertTrue(BedtimeAlertConfig.isClockOrAlarmPackage("com.vendor.custom.clock"))
        assertFalse(BedtimeAlertConfig.isClockOrAlarmPackage("com.spotify.music"))
    }

    @Test
    fun testEventJsonRoundTrip() {
        val event = BedtimeAlertEvent(
            id = "bta_1",
            packageName = "com.roblox.client",
            appName = "Roblox",
            reason = BedtimeAlertConfig.REASON_NON_ALLOWED_APP,
            activeDurationSeconds = 42L,
            timestampMs = 1_766_780_000_000L,
            delivered = true
        )
        val decoded = BedtimeAlertEvent.fromJson(event.toJson())
        assertEquals(event, decoded)
    }

    @Test
    fun testDetectorDisabledScreenOffAndExempt() {
        var nowDate = "2026-12-26"
        var isoDay = 6
        var minutesOfDay = 22 * 60
        var nowMs = 1_000_000L
        val prefs = FakeSharedPreferences()

        val manager = BedtimeAlertManager(
            currentDateProvider = { nowDate },
            currentDayOfWeekProvider = { isoDay },
            currentMinutesOfDayProvider = { minutesOfDay },
            currentTimeMillisProvider = { nowMs }
        )

        // Disabled by default -> no alert
        assertNull(manager.evaluateActivity("com.roblox.client", "Roblox", true, false, nowMs, prefs))

        // Enable
        manager.updateConfig(BedtimeAlertConfig(enabled = true, allowedPackages = listOf("com.spotify.music")), prefs = prefs)

        // Outside weekend window (21:00 < 21:30)
        minutesOfDay = 21 * 60
        assertFalse(manager.isInActiveAlertWindow())
        assertNull(manager.evaluateActivity("com.roblox.client", "Roblox", true, false, nowMs, prefs))

        // Inside weekend window
        minutesOfDay = 22 * 60
        assertTrue(manager.isInActiveAlertWindow())

        // Screen off audio -> no alert
        assertNull(manager.evaluateActivity("com.spotify.music", "Spotify", false, false, nowMs, prefs))

        // Clock / Alarm exempt -> no alert
        assertNull(manager.evaluateActivity("com.google.android.deskclock", "Clock", true, false, nowMs, prefs))

        // Own / system exempt -> no alert
        assertNull(manager.evaluateActivity("com.familylink.buddy.child", "Buddy", true, true, nowMs, prefs))
    }

    @Test
    fun testDetectorNonAllowedImmediateAndRepeat() {
        var nowMs = 1_000_000L
        val prefs = FakeSharedPreferences()
        val manager = BedtimeAlertManager(
            currentDateProvider = { "2026-12-28" },
            currentDayOfWeekProvider = { 1 }, // Monday school window 20:30-07:00
            currentMinutesOfDayProvider = { 21 * 60 },
            currentTimeMillisProvider = { nowMs }
        )
        manager.updateConfig(BedtimeAlertConfig(enabled = true, repeatIntervalSeconds = 300), prefs = prefs)

        val first = manager.evaluateActivity("com.roblox.client", "Roblox", true, false, nowMs, prefs)
        assertNotNull(first)
        assertEquals(BedtimeAlertConfig.REASON_NON_ALLOWED_APP, first!!.reason)
        assertEquals("com.roblox.client", first.packageName)

        // Before 5 min repeat interval -> suppressed
        nowMs += 299_000L
        assertNull(manager.evaluateActivity("com.roblox.client", "Roblox", true, false, nowMs, prefs))

        // At 5 min -> repeats
        nowMs += 1_000L
        val repeat = manager.evaluateActivity("com.roblox.client", "Roblox", true, false, nowMs, prefs)
        assertNotNull(repeat)
        assertEquals(BedtimeAlertConfig.REASON_NON_ALLOWED_APP, repeat!!.reason)
        assertEquals(300L, repeat.activeDurationSeconds)
    }

    @Test
    fun testDetectorAllowedAppGraceRepeatAndScreenOffReset() {
        var nowMs = 2_000_000L
        val prefs = FakeSharedPreferences()
        val manager = BedtimeAlertManager(
            currentDateProvider = { "2026-12-28" },
            currentDayOfWeekProvider = { 1 },
            currentMinutesOfDayProvider = { 21 * 60 },
            currentTimeMillisProvider = { nowMs }
        )
        manager.updateConfig(
            BedtimeAlertConfig(
                enabled = true,
                allowedPackages = listOf("com.spotify.music"),
                gracePeriodSeconds = 120,
                repeatIntervalSeconds = 300
            ),
            prefs = prefs
        )

        // Start browsing Spotify screen-on
        assertNull(manager.evaluateActivity("com.spotify.music", "Spotify", true, false, nowMs, prefs))

        // At 119s -> still in grace period
        nowMs += 119_000L
        assertNull(manager.evaluateActivity("com.spotify.music", "Spotify", true, false, nowMs, prefs))

        // At 120s -> emits allowed_app_browsing
        nowMs += 1_000L
        val alert1 = manager.evaluateActivity("com.spotify.music", "Spotify", true, false, nowMs, prefs)
        assertNotNull(alert1)
        assertEquals(BedtimeAlertConfig.REASON_ALLOWED_APP_BROWSING, alert1!!.reason)
        assertEquals(120L, alert1.activeDurationSeconds)

        // At +299s -> suppressed
        nowMs += 299_000L
        assertNull(manager.evaluateActivity("com.spotify.music", "Spotify", true, false, nowMs, prefs))

        // At +300s -> repeats
        nowMs += 1_000L
        val alert2 = manager.evaluateActivity("com.spotify.music", "Spotify", true, false, nowMs, prefs)
        assertNotNull(alert2)
        assertEquals(420L, alert2!!.activeDurationSeconds)

        // Screen off resets episode & browsing timer
        nowMs += 10_000L
        assertNull(manager.evaluateActivity("com.spotify.music", "Spotify", false, false, nowMs, prefs))

        // Turn screen back on -> grace period starts fresh
        nowMs += 10_000L
        assertNull(manager.evaluateActivity("com.spotify.music", "Spotify", true, false, nowMs, prefs))
        nowMs += 119_000L
        assertNull(manager.evaluateActivity("com.spotify.music", "Spotify", true, false, nowMs, prefs))
        nowMs += 1_000L
        val alertAfterReset = manager.evaluateActivity("com.spotify.music", "Spotify", true, false, nowMs, prefs)
        assertNotNull(alertAfterReset)
        assertEquals(120L, alertAfterReset!!.activeDurationSeconds)
    }

    @Test
    fun testSnoozeSuppressionAndResumption() {
        var nowMs = 3_000_000L
        val prefs = FakeSharedPreferences()
        val manager = BedtimeAlertManager(
            currentDateProvider = { "2026-12-28" },
            currentDayOfWeekProvider = { 1 },
            currentMinutesOfDayProvider = { 21 * 60 },
            currentTimeMillisProvider = { nowMs }
        )
        manager.updateConfig(
            BedtimeAlertConfig(enabled = true, allowedPackages = listOf("com.spotify.music"), gracePeriodSeconds = 120),
            prefs = prefs
        )

        val snoozedUntil = manager.snooze(5, nowMs, prefs)
        assertEquals(nowMs + 300_000L, snoozedUntil)

        // Start browsing allowed app while snoozed -> timer still tracked, no alert
        assertNull(manager.evaluateActivity("com.spotify.music", "Spotify", true, false, nowMs, prefs))
        nowMs += 150_000L
        assertNull(manager.evaluateActivity("com.spotify.music", "Spotify", true, false, nowMs, prefs))

        // Also clamps snooze minutes
        assertEquals(nowMs + 120 * 60_000L, manager.snooze(999, nowMs, prefs))

        // Reset via fresh manager to verify expiry resumption
        val manager2 = BedtimeAlertManager(
            currentDateProvider = { "2026-12-28" },
            currentDayOfWeekProvider = { 1 },
            currentMinutesOfDayProvider = { 21 * 60 },
            currentTimeMillisProvider = { nowMs }
        )
        manager2.updateConfig(
            BedtimeAlertConfig(enabled = true, allowedPackages = listOf("com.spotify.music"), gracePeriodSeconds = 120),
            prefs = prefs
        )
        manager2.snooze(5, nowMs, prefs)
        assertNull(manager2.evaluateActivity("com.spotify.music", "Spotify", true, false, nowMs, prefs))
        nowMs += 299_000L
        assertNull(manager2.evaluateActivity("com.spotify.music", "Spotify", true, false, nowMs, prefs))
        nowMs += 1_000L
        val resumed = manager2.evaluateActivity("com.spotify.music", "Spotify", true, false, nowMs, prefs)
        assertNotNull(resumed)
        assertEquals(300L, resumed!!.activeDurationSeconds)
    }

    @Test
    fun testTonightOverrideAutoClearsNextDay() {
        var today = "2026-12-26"
        val prefs = FakeSharedPreferences()
        val manager = BedtimeAlertManager(
            currentDateProvider = { today },
            currentDayOfWeekProvider = { 6 },
            currentMinutesOfDayProvider = { 22 * 60 },
            currentTimeMillisProvider = { 4_000_000L }
        )
        manager.updateConfig(
            BedtimeAlertConfig(
                enabled = true,
                tonightOverrideActive = true,
                tonightOverrideDate = "2026-12-26",
                tonightStartHour = 23,
                tonightStartMinute = 0,
                tonightEndHour = 8,
                tonightEndMinute = 0
            ),
            prefs = prefs
        )
        assertTrue(manager.getConfig(prefs).tonightOverrideActive)

        // Move to next day -> override auto-clears
        today = "2026-12-27"
        val cfgNextDay = manager.getConfig(prefs)
        assertFalse(cfgNextDay.tonightOverrideActive)
        assertEquals("", cfgNextDay.tonightOverrideDate)
    }

    @Test
    fun testOfflineQueueBoundMarkDeliveredPersistenceAndSummary() {
        var nowMs = 5_000_000L
        val prefs = FakeSharedPreferences()
        val manager = BedtimeAlertManager(
            currentDateProvider = { "2026-12-28" },
            currentDayOfWeekProvider = { 1 },
            currentMinutesOfDayProvider = { 21 * 60 },
            currentTimeMillisProvider = { nowMs }
        )
        manager.updateConfig(
            BedtimeAlertConfig(enabled = true, repeatIntervalSeconds = 60),
            prefs = prefs
        )

        // Generate 55 events -> bounded to 50
        for (i in 1..55) {
            manager.evaluateActivity("com.roblox.client", "Roblox", true, false, nowMs, prefs)
            nowMs += 60_000L
        }
        assertEquals(MAX_QUEUED_EVENTS, manager.getAllEvents().size)

        // Reload from prefs -> queue persists
        val reloaded = BedtimeAlertManager(
            currentDateProvider = { "2026-12-28" },
            currentDayOfWeekProvider = { 1 },
            currentMinutesOfDayProvider = { 21 * 60 },
            currentTimeMillisProvider = { nowMs }
        )
        reloaded.loadFromPreferences(prefs)
        assertEquals(MAX_QUEUED_EVENTS, reloaded.getAllEvents().size)

        val summaryBefore = JSONObject()
        reloaded.appendSummaryTo(summaryBefore)
        assertEquals(MAX_QUEUED_EVENTS, summaryBefore.getInt("bedtimeAlertCount"))
        assertEquals("com.roblox.client", summaryBefore.getString("latestBedtimeAlertPkg"))
        assertEquals("Roblox", summaryBefore.getString("latestBedtimeAlertApp"))
        assertEquals(BedtimeAlertConfig.REASON_NON_ALLOWED_APP, summaryBefore.getString("latestBedtimeAlertReason"))
        assertTrue(summaryBefore.getBoolean("bedtimeAlertEnabled"))
        assertTrue(summaryBefore.getBoolean("bedtimeAlertInWindow"))

        val delivered = reloaded.getEventsSince(0L, markDelivered = true, prefs = prefs)
        assertEquals(MAX_QUEUED_EVENTS, delivered.size)
        assertTrue(delivered.all { it.delivered })

        val summaryAfter = JSONObject()
        reloaded.appendSummaryTo(summaryAfter)
        assertEquals(0, summaryAfter.getInt("bedtimeAlertCount"))
    }

    @Test
    fun testAlertsUpdatedFlowEmitsOnEvent() = runBlocking {
        val manager = BedtimeAlertManager(
            currentDateProvider = { "2026-12-28" },
            currentDayOfWeekProvider = { 1 },
            currentMinutesOfDayProvider = { 21 * 60 },
            currentTimeMillisProvider = { 6_000_000L }
        )
        manager.updateConfig(BedtimeAlertConfig(enabled = true), prefs = FakeSharedPreferences())

        var emitted = false
        val collector = launch {
            withTimeoutOrNull(2000L) {
                manager.alertsUpdatedFlow.first()
                emitted = true
            }
        }
        // Give coroutine a moment to subscribe
        kotlinx.coroutines.yield()
        assertNotNull(manager.evaluateActivity("com.roblox.client", "Roblox", true, false, 6_000_000L, FakeSharedPreferences()))
        collector.join()
        assertTrue("Expected alertsUpdatedFlow emission when bedtime alert fires", emitted)
    }

    @Test
    fun testPreseedAllowedPackagesRespectsUserEdits() {
        val prefs = FakeSharedPreferences()
        val manager = BedtimeAlertManager()
        assertTrue(manager.preseedAllowedPackagesIfEmpty(listOf("com.spotify.music", "com.audible.application"), prefs))
        assertEquals(listOf("com.spotify.music", "com.audible.application"), manager.getConfig(prefs).allowedPackages)

        // User explicitly clears allowlist
        manager.updateConfig(manager.getConfig(prefs).copy(allowedPackages = emptyList()), markAllowlistEdited = true, prefs = prefs)
        assertFalse(manager.preseedAllowedPackagesIfEmpty(listOf("com.spotify.music"), prefs))
        assertTrue(manager.getConfig(prefs).allowedPackages.isEmpty())
    }

    @Test
    fun testLocalHttpServerGlobalBonusAndBedtimeAlertHelpers() {
        // Global add_bonus_minutes validation
        val globalPos = LocalHttpServer.validateAddBonusMinutesRequest(null, mapOf("minutes" to "15"))
        assertTrue(globalPos.isValid)
        assertTrue(globalPos.isGlobal)
        assertEquals("global", globalPos.categoryId)
        assertEquals(15, globalPos.minutes)

        val globalNeg = LocalHttpServer.validateAddBonusMinutesRequest(
            JSONObject().put("minutes", -10),
            emptyMap()
        )
        assertTrue(globalNeg.isValid)
        assertTrue(globalNeg.isGlobal)
        assertEquals("global", globalNeg.categoryId)
        assertEquals(-10, globalNeg.minutes)

        val zeroMin = LocalHttpServer.validateAddBonusMinutesRequest(null, mapOf("minutes" to "0"))
        assertFalse(zeroMin.isValid)

        val explicitCat = LocalHttpServer.validateAddBonusMinutesRequest(
            JSONObject().put("categoryId", "games").put("minutes", 20),
            emptyMap()
        )
        assertTrue(explicitCat.isValid)
        assertFalse(explicitCat.isGlobal)
        assertEquals("games", explicitCat.categoryId)
        assertEquals(20, explicitCat.minutes)

        // Auth enforcement on new endpoints
        val token = "sec_bta_token"
        for (path in listOf("/bedtime_alerts/config", "/bedtime_alerts/events", "/bedtime_alerts/snooze")) {
            assertFalse(LocalHttpServer.isAuthorizedRequest(path, token, null))
            assertFalse(LocalHttpServer.isAuthorizedRequest(path, token, "wrong"))
            assertTrue(LocalHttpServer.isAuthorizedRequest(path, token, token))
        }

        // Snooze parsing & clamping
        assertEquals(5, LocalHttpServer.parseBedtimeAlertSnoozeMinutes(null, emptyMap()))
        assertEquals(15, LocalHttpServer.parseBedtimeAlertSnoozeMinutes(JSONObject().put("minutes", 15), emptyMap()))
        assertEquals(1, LocalHttpServer.parseBedtimeAlertSnoozeMinutes(null, mapOf("minutes" to "0")))
        assertEquals(120, LocalHttpServer.parseBedtimeAlertSnoozeMinutes(null, mapOf("minutes" to "500")))

        // Config response format
        val cfgResp = LocalHttpServer.buildBedtimeAlertsConfigResponse(
            config = BedtimeAlertConfig(enabled = true, allowedPackages = listOf("com.spotify.music")),
            isInWindow = true,
            snoozedUntilMillis = 12345L,
            suggestedAudioApps = listOf("com.spotify.music" to "Spotify")
        )
        assertEquals("success", cfgResp.getString("status"))
        assertTrue(cfgResp.getBoolean("isInWindow"))
        assertEquals(12345L, cfgResp.getLong("snoozedUntilMillis"))
        assertEquals("Spotify", cfgResp.getJSONArray("suggestedAudioApps").getJSONObject(0).getString("label"))

        // Events response format
        val eventsResp = LocalHttpServer.buildBedtimeAlertEventsResponse(
            events = listOf(
                BedtimeAlertEvent(
                    id = "e1",
                    packageName = "com.roblox.client",
                    appName = "Roblox",
                    reason = BedtimeAlertConfig.REASON_NON_ALLOWED_APP,
                    activeDurationSeconds = 0L,
                    timestampMs = 9999L,
                    delivered = false
                )
            ),
            latestEventTs = 9999L,
            snoozedUntilMillis = 12345L
        )
        assertEquals("success", eventsResp.getString("status"))
        assertEquals(1, eventsResp.getJSONArray("events").length())
        assertEquals(9999L, eventsResp.getLong("latestEventTs"))
        assertEquals(12345L, eventsResp.getLong("snoozedUntilMillis"))
    }
}
