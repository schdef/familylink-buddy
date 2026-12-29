package com.familylink.buddy.child

import android.content.SharedPreferences
import com.familylink.buddy.child.data.AntiTamperDetector
import com.familylink.buddy.child.data.ConnectivityTamperEvent
import com.familylink.buddy.child.data.ConnectivityTamperManager
import com.familylink.buddy.child.data.ConnectivityTamperPolicy
import com.familylink.buddy.child.service.LocalHttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiTamperLockTest {

    // -------------------------------------------------------------------------
    // AntiTamperDetector Wi-Fi & Airplane Mode tests
    // -------------------------------------------------------------------------

    @Test
    fun detector_blocksSettingsWifiAndAirplaneScreens() {
        assertTrue(
            AntiTamperDetector.isWifiOrAirplaneTamperAttempt(
                packageName = "com.android.settings",
                className = "com.android.settings.Settings\$WifiSettingsActivity"
            )
        )
        assertTrue(
            AntiTamperDetector.isWifiOrAirplaneTamperAttempt(
                packageName = "com.android.settings",
                className = "com.android.settings.SubSettings",
                windowTexts = listOf("WLAN", "Verbunden")
            )
        )
        assertTrue(
            AntiTamperDetector.isWifiOrAirplaneTamperAttempt(
                packageName = "com.android.settings",
                className = "com.android.settings.SubSettings",
                windowTexts = listOf("Flugmodus", "Ausschalten")
            )
        )
        assertTrue(
            AntiTamperDetector.isWifiOrAirplaneTamperAttempt(
                packageName = "com.android.settings",
                className = "com.android.settings.panel.InternetPanelActivity"
            )
        )
    }

    @Test
    fun detector_blocksSystemUiQuickSettingsWifiAndAirplaneClicks() {
        assertTrue(
            AntiTamperDetector.isWifiOrAirplaneTamperAttempt(
                packageName = "com.android.systemui",
                className = "android.widget.Switch",
                eventTexts = listOf("WLAN"),
                isViewClicked = true
            )
        )
        assertTrue(
            AntiTamperDetector.isWifiOrAirplaneTamperAttempt(
                packageName = "com.android.systemui",
                className = "android.widget.FrameLayout",
                eventTexts = listOf("Wi-Fi, On"),
                isViewClicked = true
            )
        )
        assertTrue(
            AntiTamperDetector.isWifiOrAirplaneTamperAttempt(
                packageName = "com.android.systemui",
                className = "android.widget.FrameLayout",
                eventTexts = listOf("Internet"),
                isViewClicked = true
            )
        )
        assertTrue(
            AntiTamperDetector.isWifiOrAirplaneTamperAttempt(
                packageName = "com.android.systemui",
                className = "android.widget.FrameLayout",
                eventTexts = listOf("Flugmodus"),
                isViewClicked = true
            )
        )
        assertTrue(
            AntiTamperDetector.isWifiOrAirplaneTamperAttempt(
                packageName = "com.android.systemui",
                className = "com.android.systemui.qs.tiles.dialog.InternetDialog"
            )
        )
    }

    @Test
    fun detector_allowsMobileDataAndGeneralNotificationShade() {
        assertFalse(
            AntiTamperDetector.isWifiOrAirplaneTamperAttempt(
                packageName = "com.android.systemui",
                className = "android.widget.FrameLayout",
                eventTexts = listOf("Mobile Daten"),
                isViewClicked = true
            )
        )
        assertFalse(
            AntiTamperDetector.isWifiOrAirplaneTamperAttempt(
                packageName = "com.android.systemui",
                className = "android.widget.FrameLayout",
                eventTexts = listOf("Mobile Data"),
                isViewClicked = true
            )
        )
        assertFalse(
            AntiTamperDetector.isWifiOrAirplaneTamperAttempt(
                packageName = "com.android.systemui",
                className = "com.android.systemui.shade.NotificationShadeWindowView",
                windowTexts = listOf("WLAN", "Benachrichtigungen"),
                isViewClicked = false
            )
        )
        assertFalse(
            AntiTamperDetector.isWifiOrAirplaneTamperAttempt(
                packageName = "com.android.settings",
                className = "com.android.settings.network.MobileNetworkActivity",
                windowTexts = listOf("Mobile Daten", "5G", "SIM-Karte")
            )
        )
    }

    @Test
    fun detector_respectsAllPolicyAndLifecycleExemptions() {
        assertFalse(
            AntiTamperDetector.shouldEnforceWifiLockProtection(
                packageName = "com.android.settings",
                className = "com.android.settings.Settings\$WifiSettingsActivity",
                wifiLockEnabled = false,
                isParentUnlocked = false,
                isAutomatedTogglePending = false,
                isBedtimeOrManualParentBlocked = false
            )
        )
        assertFalse(
            AntiTamperDetector.shouldEnforceWifiLockProtection(
                packageName = "com.android.settings",
                className = "com.android.settings.Settings\$WifiSettingsActivity",
                wifiLockEnabled = true,
                isParentUnlocked = true,
                isAutomatedTogglePending = false,
                isBedtimeOrManualParentBlocked = false
            )
        )
        assertFalse(
            AntiTamperDetector.shouldEnforceWifiLockProtection(
                packageName = "com.android.settings",
                className = "com.android.settings.Settings\$WifiSettingsActivity",
                wifiLockEnabled = true,
                isParentUnlocked = false,
                isAutomatedTogglePending = true,
                isBedtimeOrManualParentBlocked = false
            )
        )
        assertFalse(
            AntiTamperDetector.shouldEnforceWifiLockProtection(
                packageName = "com.android.settings",
                className = "com.android.settings.Settings\$WifiSettingsActivity",
                wifiLockEnabled = true,
                isParentUnlocked = false,
                isAutomatedTogglePending = false,
                isBedtimeOrManualParentBlocked = true
            )
        )
        assertTrue(
            AntiTamperDetector.shouldEnforceWifiLockProtection(
                packageName = "com.android.settings",
                className = "com.android.settings.Settings\$WifiSettingsActivity",
                wifiLockEnabled = true,
                isParentUnlocked = false,
                isAutomatedTogglePending = false,
                isBedtimeOrManualParentBlocked = false
            )
        )
    }

    // -------------------------------------------------------------------------
    // ConnectivityTamperManager watchdog & persistence tests
    // -------------------------------------------------------------------------

    @Test
    fun manager_defaultsToLockDisabledAndAutoRecoverEnabled() {
        val manager = ConnectivityTamperManager()
        val policy = manager.getPolicy()
        assertFalse(policy.wifiLockEnabled)
        assertTrue(policy.autoRecoverWifi)
        assertEquals(0, manager.getUnacknowledgedCount())
    }

    @Test
    fun manager_exemptsBedtimeManualBlockParentUnlockAndDisabledPolicy() {
        val prefs = InMemorySharedPreferences()
        val manager = ConnectivityTamperManager { 1_000_000L }

        // Policy disabled
        val r1 = manager.onWifiRadioStateChanged(
            eventType = ConnectivityTamperEvent.TYPE_WIFI_DISABLED,
            isDisabled = true,
            isBedtimeOrManualParentBlocked = false,
            isParentUnlocked = false,
            prefs = prefs
        )
        assertNull(r1.loggedEvent)
        assertFalse(r1.shouldTriggerWifiAutoRecovery)

        manager.updatePolicy(ConnectivityTamperPolicy(wifiLockEnabled = true, autoRecoverWifi = true), prefs)

        // Bedtime or manual parent block
        val r2 = manager.onWifiRadioStateChanged(
            eventType = ConnectivityTamperEvent.TYPE_WIFI_DISABLED,
            isDisabled = true,
            isBedtimeOrManualParentBlocked = true,
            isParentUnlocked = false,
            prefs = prefs
        )
        assertNull(r2.loggedEvent)
        assertFalse(r2.shouldTriggerWifiAutoRecovery)

        // Parent unlocked with PIN
        val r3 = manager.onWifiRadioStateChanged(
            eventType = ConnectivityTamperEvent.TYPE_WIFI_DISABLED,
            isDisabled = true,
            isBedtimeOrManualParentBlocked = false,
            isParentUnlocked = true,
            prefs = prefs
        )
        assertNull(r3.loggedEvent)
        assertFalse(r3.shouldTriggerWifiAutoRecovery)

        // Leaving home Wi-Fi range (radio remains enabled)
        val r4 = manager.onWifiRadioStateChanged(
            eventType = ConnectivityTamperEvent.TYPE_WIFI_DISABLED,
            isDisabled = false,
            isBedtimeOrManualParentBlocked = false,
            isParentUnlocked = false,
            prefs = prefs
        )
        assertNull(r4.loggedEvent)
        assertNull(r4.restoredEvent)
        assertEquals(0, manager.getEvents().size)
    }

    @Test
    fun manager_logsRestoresAndAttributesAutoRecoveryWithinWindow() {
        var now = 10_000L
        val prefs = InMemorySharedPreferences()
        val manager = ConnectivityTamperManager { now }
        manager.updatePolicy(ConnectivityTamperPolicy(wifiLockEnabled = true, autoRecoverWifi = true), prefs)

        val disabledAction = manager.onWifiRadioStateChanged(
            eventType = ConnectivityTamperEvent.TYPE_WIFI_DISABLED,
            isDisabled = true,
            isBedtimeOrManualParentBlocked = false,
            isParentUnlocked = false,
            nowMs = now,
            prefs = prefs
        )
        assertNotNull(disabledAction.loggedEvent)
        assertTrue(disabledAction.shouldTriggerWifiAutoRecovery)
        assertEquals(1, manager.getUnacknowledgedCount())

        // Restored 12 seconds later (within 30s auto-recovery attribution window)
        now += 12_000L
        val restoredAction = manager.onWifiRadioStateChanged(
            eventType = ConnectivityTamperEvent.TYPE_WIFI_DISABLED,
            isDisabled = false,
            isBedtimeOrManualParentBlocked = false,
            isParentUnlocked = false,
            nowMs = now,
            prefs = prefs
        )
        assertNotNull(restoredAction.restoredEvent)
        assertEquals(12L, restoredAction.restoredEvent!!.offlineDurationSec)
        assertTrue(restoredAction.restoredEvent!!.autoRecovered)
    }

    @Test
    fun manager_upgradesWifiDisabledToAirplaneModeAndRespectsAirplaneOnDuplicate() {
        var now = 20_000L
        val prefs = InMemorySharedPreferences()
        val manager = ConnectivityTamperManager { now }
        manager.updatePolicy(ConnectivityTamperPolicy(wifiLockEnabled = true, autoRecoverWifi = true), prefs)

        // Start with airplane mode ON first (no auto-recovery for airplane mode)
        val apAction = manager.onWifiRadioStateChanged(
            eventType = ConnectivityTamperEvent.TYPE_AIRPLANE_MODE_ON,
            isDisabled = true,
            isBedtimeOrManualParentBlocked = false,
            isParentUnlocked = false,
            nowMs = now,
            prefs = prefs
        )
        assertNotNull(apAction.loggedEvent)
        assertEquals(ConnectivityTamperEvent.TYPE_AIRPLANE_MODE_ON, apAction.loggedEvent!!.type)
        assertFalse(apAction.shouldTriggerWifiAutoRecovery)

        // Subsequent WIFI_STATE_DISABLED while airplane mode episode is active must NOT duplicate or trigger recovery
        now += 500L
        val dupWifiAction = manager.onWifiRadioStateChanged(
            eventType = ConnectivityTamperEvent.TYPE_WIFI_DISABLED,
            isDisabled = true,
            isBedtimeOrManualParentBlocked = false,
            isParentUnlocked = false,
            nowMs = now,
            prefs = prefs
        )
        assertNull(dupWifiAction.loggedEvent)
        assertFalse(dupWifiAction.shouldTriggerWifiAutoRecovery)
        assertEquals(1, manager.getEvents().size)
        assertEquals(ConnectivityTamperEvent.TYPE_AIRPLANE_MODE_ON, manager.getEvents().first().type)

        // Close episode and verify wifi_disabled -> airplane_mode_on upgrade without duplication
        now += 5_000L
        manager.onWifiRadioStateChanged(
            eventType = ConnectivityTamperEvent.TYPE_AIRPLANE_MODE_ON,
            isDisabled = false,
            isBedtimeOrManualParentBlocked = false,
            isParentUnlocked = false,
            nowMs = now,
            prefs = prefs
        )

        now += 70_000L
        val wifiFirst = manager.onWifiRadioStateChanged(
            eventType = ConnectivityTamperEvent.TYPE_WIFI_DISABLED,
            isDisabled = true,
            isBedtimeOrManualParentBlocked = false,
            isParentUnlocked = false,
            nowMs = now,
            prefs = prefs
        )
        assertNotNull(wifiFirst.loggedEvent)
        assertTrue(wifiFirst.shouldTriggerWifiAutoRecovery)

        now += 200L
        val upgraded = manager.onWifiRadioStateChanged(
            eventType = ConnectivityTamperEvent.TYPE_AIRPLANE_MODE_ON,
            isDisabled = true,
            isBedtimeOrManualParentBlocked = false,
            isParentUnlocked = false,
            nowMs = now,
            prefs = prefs
        )
        assertNotNull(upgraded.loggedEvent)
        assertEquals(ConnectivityTamperEvent.TYPE_AIRPLANE_MODE_ON, upgraded.loggedEvent!!.type)
        assertEquals(2, manager.getEvents().size)
    }

    @Test
    fun manager_neverAutoRecoversDuringAirplaneModeOnScreenOn() {
        var now = 200_000L
        val prefs = InMemorySharedPreferences()
        val manager = ConnectivityTamperManager { now }
        manager.updatePolicy(ConnectivityTamperPolicy(wifiLockEnabled = true, autoRecoverWifi = true), prefs)

        // Direct airplane mode ON
        val ap = manager.onWifiRadioStateChanged(
            eventType = ConnectivityTamperEvent.TYPE_AIRPLANE_MODE_ON,
            isDisabled = true,
            isBedtimeOrManualParentBlocked = false,
            isParentUnlocked = false,
            nowMs = now,
            prefs = prefs
        )
        assertFalse(ap.shouldTriggerWifiAutoRecovery)

        // Screen ON immediately and after 60s cooldown must NOT trigger Wi-Fi auto-recovery
        assertFalse(
            manager.evaluatePendingAutoRecovery(
                isWifiStillDisabled = true,
                isBedtimeOrManualParentBlocked = false,
                isParentUnlocked = false,
                nowMs = now + 1_000L,
                prefs = prefs
            ).shouldTriggerWifiAutoRecovery
        )
        assertFalse(
            manager.evaluatePendingAutoRecovery(
                isWifiStillDisabled = true,
                isBedtimeOrManualParentBlocked = false,
                isParentUnlocked = false,
                nowMs = now + 90_000L,
                prefs = prefs
            ).shouldTriggerWifiAutoRecovery
        )

        // Close airplane mode, trigger wifi_disabled within cooldown, then upgrade to airplane mode
        now += 95_000L
        manager.onWifiRadioStateChanged(
            eventType = ConnectivityTamperEvent.TYPE_AIRPLANE_MODE_ON,
            isDisabled = false,
            isBedtimeOrManualParentBlocked = false,
            isParentUnlocked = false,
            nowMs = now,
            prefs = prefs
        )
        now += 1_000L
        assertTrue(
            manager.onWifiRadioStateChanged(
                eventType = ConnectivityTamperEvent.TYPE_WIFI_DISABLED,
                isDisabled = true,
                isBedtimeOrManualParentBlocked = false,
                isParentUnlocked = false,
                nowMs = now,
                prefs = prefs
            ).shouldTriggerWifiAutoRecovery
        )
        now += 5_000L
        manager.onWifiRadioStateChanged(
            eventType = ConnectivityTamperEvent.TYPE_WIFI_DISABLED,
            isDisabled = false,
            isBedtimeOrManualParentBlocked = false,
            isParentUnlocked = false,
            nowMs = now,
            prefs = prefs
        )
        now += 5_000L
        // Starts within cooldown -> pendingAutoRecoveryPending would be set
        assertFalse(
            manager.onWifiRadioStateChanged(
                eventType = ConnectivityTamperEvent.TYPE_WIFI_DISABLED,
                isDisabled = true,
                isBedtimeOrManualParentBlocked = false,
                isParentUnlocked = false,
                nowMs = now,
                prefs = prefs
            ).shouldTriggerWifiAutoRecovery
        )
        // Upgraded to airplane_mode_on -> clears pending recovery
        now += 500L
        manager.onWifiRadioStateChanged(
            eventType = ConnectivityTamperEvent.TYPE_AIRPLANE_MODE_ON,
            isDisabled = true,
            isBedtimeOrManualParentBlocked = false,
            isParentUnlocked = false,
            nowMs = now,
            prefs = prefs
        )
        now += 90_000L
        assertFalse(
            manager.evaluatePendingAutoRecovery(
                isWifiStillDisabled = true,
                isBedtimeOrManualParentBlocked = false,
                isParentUnlocked = false,
                nowMs = now,
                prefs = prefs
            ).shouldTriggerWifiAutoRecovery
        )
    }

    @Test
    fun manager_enforces60sAutoRecoveryCooldownAndPendingRecovery() {
        var now = 100_000L
        val prefs = InMemorySharedPreferences()
        val manager = ConnectivityTamperManager { now }
        manager.updatePolicy(ConnectivityTamperPolicy(wifiLockEnabled = true, autoRecoverWifi = true), prefs)

        // First disable triggers recovery immediately
        val first = manager.onWifiRadioStateChanged(
            eventType = ConnectivityTamperEvent.TYPE_WIFI_DISABLED,
            isDisabled = true,
            isBedtimeOrManualParentBlocked = false,
            isParentUnlocked = false,
            nowMs = now,
            prefs = prefs
        )
        assertTrue(first.shouldTriggerWifiAutoRecovery)

        // Restore at +10s
        now += 10_000L
        manager.onWifiRadioStateChanged(
            eventType = ConnectivityTamperEvent.TYPE_WIFI_DISABLED,
            isDisabled = false,
            isBedtimeOrManualParentBlocked = false,
            isParentUnlocked = false,
            nowMs = now,
            prefs = prefs
        )

        // Second disable at +25s is rate-limited by 60s cooldown
        now += 15_000L
        val second = manager.onWifiRadioStateChanged(
            eventType = ConnectivityTamperEvent.TYPE_WIFI_DISABLED,
            isDisabled = true,
            isBedtimeOrManualParentBlocked = false,
            isParentUnlocked = false,
            nowMs = now,
            prefs = prefs
        )
        assertFalse(second.shouldTriggerWifiAutoRecovery)

        // Screen on at +45s still within cooldown
        now += 20_000L
        assertFalse(
            manager.evaluatePendingAutoRecovery(
                isWifiStillDisabled = true,
                isBedtimeOrManualParentBlocked = false,
                isParentUnlocked = false,
                nowMs = now,
                prefs = prefs
            ).shouldTriggerWifiAutoRecovery
        )

        // Screen on at +65s after first attempt now triggers pending auto-recovery
        now += 20_000L
        assertTrue(
            manager.evaluatePendingAutoRecovery(
                isWifiStillDisabled = true,
                isBedtimeOrManualParentBlocked = false,
                isParentUnlocked = false,
                nowMs = now,
                prefs = prefs
            ).shouldTriggerWifiAutoRecovery
        )
    }

    @Test
    fun manager_trimsTo50PersistsAcrossReloadAndAcknowledgesCorrectly() {
        val prefs = InMemorySharedPreferences()
        var now = 1_000_000L
        val manager = ConnectivityTamperManager { now }
        manager.updatePolicy(ConnectivityTamperPolicy(wifiLockEnabled = true, autoRecoverWifi = false), prefs)

        for (i in 0 until 55) {
            now += 1_000L
            manager.onWifiRadioStateChanged(
                eventType = ConnectivityTamperEvent.TYPE_WIFI_DISABLED,
                isDisabled = true,
                isBedtimeOrManualParentBlocked = false,
                isParentUnlocked = false,
                nowMs = now,
                prefs = prefs
            )
            now += 1_000L
            manager.onWifiRadioStateChanged(
                eventType = ConnectivityTamperEvent.TYPE_WIFI_DISABLED,
                isDisabled = false,
                isBedtimeOrManualParentBlocked = false,
                isParentUnlocked = false,
                nowMs = now,
                prefs = prefs
            )
        }
        assertEquals(ConnectivityTamperManager.MAX_EVENTS, manager.getEvents().size)
        assertEquals(50, manager.getUnacknowledgedCount())

        // Reload into a fresh manager instance (simulating process restart / reboot)
        val reloaded = ConnectivityTamperManager { now }
        reloaded.loadFromPreferences(prefs)
        assertTrue(reloaded.getPolicy().wifiLockEnabled)
        assertFalse(reloaded.getPolicy().autoRecoverWifi)
        assertEquals(50, reloaded.getEvents().size)

        val summary = JSONObject()
        reloaded.appendSummaryTo(summary)
        assertTrue(summary.getBoolean("wifiLockEnabled"))
        assertFalse(summary.getBoolean("autoRecoverWifi"))
        assertEquals(50, summary.getInt("unacknowledgedTamperCount"))
        assertEquals(ConnectivityTamperEvent.TYPE_WIFI_DISABLED, summary.getString("latestTamperEventType"))

        // Ack by ID
        val firstEventId = reloaded.getEvents().first().id
        assertEquals(1, reloaded.acknowledgeEvents(eventIds = setOf(firstEventId), prefs = prefs))
        assertEquals(49, reloaded.getUnacknowledgedCount())

        // Ack by upToTimestamp
        val fifthTs = reloaded.getEvents()[4].timestampMillis
        assertEquals(4, reloaded.acknowledgeEvents(upToTimestamp = fifthTs, prefs = prefs))
        assertEquals(45, reloaded.getUnacknowledgedCount())

        // Ack all
        assertEquals(45, reloaded.acknowledgeEvents(prefs = prefs))
        assertEquals(0, reloaded.getUnacknowledgedCount())
    }

    // -------------------------------------------------------------------------
    // LocalHttpServer pure companion parser/builder tests
    // -------------------------------------------------------------------------

    @Test
    fun localHttpServer_tamperParsersAndBuildersRoundTrip() {
        val base = ConnectivityTamperPolicy(wifiLockEnabled = false, autoRecoverWifi = true)
        val partialUpdate = LocalHttpServer.parseTamperPolicyUpdate(
            JSONObject().put("wifiLockEnabled", true),
            base
        )
        assertTrue(partialUpdate.wifiLockEnabled)
        assertTrue(partialUpdate.autoRecoverWifi)

        val nestedUpdate = LocalHttpServer.parseTamperPolicyUpdate(
            JSONObject().put(
                "policy",
                JSONObject().put("wifiLockEnabled", false).put("autoRecoverWifi", false)
            ),
            partialUpdate
        )
        assertFalse(nestedUpdate.wifiLockEnabled)
        assertFalse(nestedUpdate.autoRecoverWifi)

        val policyJson = LocalHttpServer.buildTamperPolicyResponse(partialUpdate, unacknowledgedCount = 3)
        assertEquals("success", policyJson.getString("status"))
        assertTrue(policyJson.getBoolean("wifiLockEnabled"))
        assertEquals(3, policyJson.getInt("unacknowledgedTamperCount"))

        val events = listOf(
            ConnectivityTamperEvent(id = "e1", type = ConnectivityTamperEvent.TYPE_WIFI_DISABLED, timestampMillis = 100L),
            ConnectivityTamperEvent(id = "e2", type = ConnectivityTamperEvent.TYPE_AIRPLANE_MODE_ON, timestampMillis = 200L)
        )
        val eventsJson = LocalHttpServer.buildTamperEventsResponse(events, unacknowledgedCount = 2, latestEventTs = 200L)
        assertEquals("e2", eventsJson.getJSONArray("events").getJSONObject(0).getString("id"))
        assertEquals(200L, eventsJson.getLong("latestTamperEventTs"))

        val (upTo, ids) = LocalHttpServer.parseTamperAckRequest(
            JSONObject()
                .put("upToTimestamp", 5000L)
                .put("eventIds", JSONArray().put("e1").put(" "))
        )
        assertEquals(5000L, upTo)
        assertEquals(setOf("e1"), ids)
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            data[key] as? MutableSet<String> ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun edit(): SharedPreferences.Editor = EditorImpl(data)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        private class EditorImpl(private val target: MutableMap<String, Any?>) : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private val removals = mutableSetOf<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                if (key != null) pending[key] = value
                return this
            }

            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor {
                if (key != null) pending[key] = values?.toMutableSet()
                return this
            }

            override fun putInt(key: String?, value: Int): SharedPreferences.Editor {
                if (key != null) pending[key] = value
                return this
            }

            override fun putLong(key: String?, value: Long): SharedPreferences.Editor {
                if (key != null) pending[key] = value
                return this
            }

            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor {
                if (key != null) pending[key] = value
                return this
            }

            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor {
                if (key != null) pending[key] = value
                return this
            }

            override fun remove(key: String?): SharedPreferences.Editor {
                if (key != null) removals.add(key)
                return this
            }

            override fun clear(): SharedPreferences.Editor {
                clearAll = true
                return this
            }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearAll) target.clear()
                removals.forEach { target.remove(it) }
                target.putAll(pending)
            }
        }
    }
}
