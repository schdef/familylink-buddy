package com.familylink.buddy.child

import com.familylink.buddy.child.data.AlarmClockConfig
import com.familylink.buddy.child.data.AppLimitsManager
import com.familylink.buddy.child.data.AppRules
import com.familylink.buddy.child.data.AudioPlaybackManager
import com.familylink.buddy.child.data.BedtimeSchedule
import com.familylink.buddy.child.data.CategoryConfig
import com.familylink.buddy.child.data.FamilyChatMessage
import com.familylink.buddy.child.data.PauseModeState
import com.familylink.buddy.child.data.ProtectionHealthChecker
import com.familylink.buddy.child.data.ProtectionHealthSnapshot
import com.familylink.buddy.child.data.TimeBankState
import com.familylink.buddy.child.data.UpdateManager
import com.familylink.buddy.child.service.LocalHttpServer
import com.familylink.buddy.child.ui.CoinCelebrationActivity
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class LocalHttpServerLogicTest {

    @Test
    fun testPortConstant() {
        assertEquals(8085, LocalHttpServer.PORT)
    }

    @Test
    fun testStopServerClearsInstance() {
        LocalHttpServer.stopServer()
        assertNull(LocalHttpServer.getInstance())
    }

    @Test
    fun testVolumeReportWithMediaInfo() {
        AudioPlaybackManager.updateMediaInfo("Test Track", "Test Artist", "com.spotify.music")

        val isMusicActive = true
        val responseJson = JSONObject().apply {
            put("type", "VOLUME_REPORT")
            put("mediaVolume", 10)
            put("ringtoneVolume", 7)
            put("alarmVolume", 8)
            put("maxMediaVolume", 15)
            put("maxRingtoneVolume", 15)
            put("maxAlarmVolume", 15)
            put("isMuted", false)
            put("isMusicActive", isMusicActive)
            if (isMusicActive) {
                put("mediaTitle", AudioPlaybackManager.currentMediaTitle ?: "")
                put("mediaArtist", AudioPlaybackManager.currentMediaArtist ?: "")
                put("mediaPackage", AudioPlaybackManager.currentMediaPackage ?: "")
            }
            put("timestamp", 1700000000000L)
        }

        assertEquals("VOLUME_REPORT", responseJson.getString("type"))
        assertTrue(responseJson.getBoolean("isMusicActive"))
        assertEquals("Test Track", responseJson.getString("mediaTitle"))
        assertEquals("Test Artist", responseJson.getString("mediaArtist"))
        assertEquals("com.spotify.music", responseJson.getString("mediaPackage"))

        AudioPlaybackManager.clearMediaInfo()
    }

    @Test
    fun testStatusResponseWithMediaInfo() {
        AudioPlaybackManager.updateMediaInfo("Pod Title", "Pod Host", "com.google.android.apps.podcasts")
        val isMusicActive = true

        val responseJson = JSONObject().apply {
            put("status", "online")
            put("deviceId", "tab-1234")
            put("deviceName", "Test Tablet")
            put("version", "1.0.0")
            put("hasParentPin", true)
            put("isMusicActive", isMusicActive)
            if (isMusicActive) {
                put("mediaTitle", AudioPlaybackManager.currentMediaTitle ?: "")
                put("mediaArtist", AudioPlaybackManager.currentMediaArtist ?: "")
                put("mediaPackage", AudioPlaybackManager.currentMediaPackage ?: "")
            }
        }

        assertEquals("online", responseJson.getString("status"))
        assertTrue(responseJson.getBoolean("isMusicActive"))
        assertEquals("Pod Title", responseJson.getString("mediaTitle"))
        assertEquals("Pod Host", responseJson.getString("mediaArtist"))
        assertEquals("com.google.android.apps.podcasts", responseJson.getString("mediaPackage"))

        AudioPlaybackManager.clearMediaInfo()
    }

    @Test
    fun testAppHistoryPayloadStructure() {
        val historyArray = JSONArray().apply {
            put(JSONObject().apply {
                put("packageName", "com.roblox.client")
                put("label", "Roblox")
                put("timestamp", 1731440000000L)
            })
            put(JSONObject().apply {
                put("packageName", "com.google.android.googlequicksearchbox")
                put("label", "Google")
                put("timestamp", 1731440050000L)
            })
        }

        val responseJson = JSONObject().apply {
            put("status", "success")
            put("history", historyArray)
        }

        assertEquals("success", responseJson.getString("status"))
        assertEquals(2, responseJson.getJSONArray("history").length())
        val firstItem = responseJson.getJSONArray("history").getJSONObject(0)
        assertEquals("com.roblox.client", firstItem.getString("packageName"))
        assertEquals("Roblox", firstItem.getString("label"))
        assertEquals(1731440000000L, firstItem.getLong("timestamp"))
    }

    @Test
    fun testToggleBlockAppJsonPayloadAndResponse() {
        // Simulating JSON body
        val bodyJson = JSONObject().apply {
            put("package", "com.roblox.client")
            put("blocked", true)
        }
        val targetPkg = bodyJson.optString("package")
        val isBlocked = bodyJson.getBoolean("blocked")

        val responseJson = JSONObject().apply {
            put("status", "success")
            put("package", targetPkg)
            put("isBlocked", isBlocked)
            put("blacklistedPackages", JSONArray().put(targetPkg))
        }

        assertEquals("success", responseJson.getString("status"))
        assertEquals("com.roblox.client", responseJson.getString("package"))
        assertTrue(responseJson.getBoolean("isBlocked"))
        assertEquals(1, responseJson.getJSONArray("blacklistedPackages").length())
        assertEquals("com.roblox.client", responseJson.getJSONArray("blacklistedPackages").getString(0))
    }

    @Test
    fun testToggleBlockAppQueryParamsFallback() {
        val queryParams = mapOf("packageName" to "com.zhiliaoapp.musically", "isBlocked" to "false")
        val targetPackage = queryParams["package"] ?: queryParams["packageName"] ?: ""
        val isBlocked = queryParams["blocked"]?.toBooleanStrictOrNull()
            ?: queryParams["isBlocked"]?.toBooleanStrictOrNull()
            ?: true

        assertEquals("com.zhiliaoapp.musically", targetPackage)
        assertFalse(isBlocked)

        val responseJson = JSONObject().apply {
            put("status", "success")
            put("package", targetPackage)
            put("isBlocked", isBlocked)
            put("blacklistedPackages", JSONArray())
        }
        assertEquals("success", responseJson.getString("status"))
        assertFalse(responseJson.getBoolean("isBlocked"))
        assertEquals(0, responseJson.getJSONArray("blacklistedPackages").length())
    }

    @Test
    fun testToggleBlockAppMissingPackageError() {
        val queryParams = emptyMap<String, String>()
        val targetPackage = queryParams["package"] ?: queryParams["packageName"] ?: ""

        assertTrue(targetPackage.isBlank())
        val responseJson = JSONObject().apply {
            put("status", "error")
            put("message", "Missing 'package' parameter")
        }
        assertEquals("error", responseJson.getString("status"))
        assertEquals("Missing 'package' parameter", responseJson.getString("message"))
    }

    @Test
    fun testSetAppRulesResponseCounts() {
        val responseJson = JSONObject().apply {
            put("status", "success")
            put("blacklistedCount", 3)
            put("categoriesCount", 2)
            put("bonusCount", 1)
        }

        assertEquals("success", responseJson.getString("status"))
        assertEquals(3, responseJson.getInt("blacklistedCount"))
        assertEquals(2, responseJson.getInt("categoriesCount"))
        assertEquals(1, responseJson.getInt("bonusCount"))
    }

    @Test
    fun testStatusResponseWithBedtimeFields() {
        val responseJson = JSONObject().apply {
            put("status", "online")
            put("deviceId", "tab-1234")
            put("deviceName", "Test Tablet")
            put("version", "1.0.0")
            put("hasParentPin", true)
            put("isMusicActive", false)
            put("bedtimeEnabled", true)
            put("isBedtimeBlocked", false)
        }

        assertEquals("online", responseJson.getString("status"))
        assertTrue(responseJson.getBoolean("bedtimeEnabled"))
        assertFalse(responseJson.getBoolean("isBedtimeBlocked"))
    }

    @Test
    fun testGetScheduleResponsePayloadStructureAndParsing() {
        val scheduleJson = JSONObject().apply {
            put("isEnabled", true)
            put("bedtimeHour", 20)
            put("bedtimeMinute", 30)
            put("wakeupHour", 6)
            put("wakeupMinute", 45)
            val daysArray = JSONArray().apply {
                listOf(1, 2, 3, 4, 5, 6, 7).forEach { put(it) }
            }
            put("activeDays", daysArray)
            put("isCurrentlyBlocked", false)
        }

        val responseJson = JSONObject().apply {
            put("status", "success")
            put("schedule", scheduleJson)
        }

        assertEquals("success", responseJson.getString("status"))
        val returnedSchedule = responseJson.getJSONObject("schedule")
        assertTrue(returnedSchedule.getBoolean("isEnabled"))
        assertEquals(20, returnedSchedule.getInt("bedtimeHour"))
        assertEquals(30, returnedSchedule.getInt("bedtimeMinute"))
        assertEquals(6, returnedSchedule.getInt("wakeupHour"))
        assertEquals(45, returnedSchedule.getInt("wakeupMinute"))
        assertEquals(7, returnedSchedule.getJSONArray("activeDays").length())
        assertFalse(returnedSchedule.getBoolean("isCurrentlyBlocked"))

        // Verify BedtimeSchedule model parses this JSON accurately
        val parsedSchedule = BedtimeSchedule.fromJson(returnedSchedule.toString())
        assertTrue(parsedSchedule.isEnabled)
        assertEquals(20, parsedSchedule.bedtimeHour)
        assertEquals(30, parsedSchedule.bedtimeMinute)
        assertEquals(6, parsedSchedule.wakeupHour)
        assertEquals(45, parsedSchedule.wakeupMinute)
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7), parsedSchedule.activeDays)
        assertFalse(parsedSchedule.isCurrentlyBlocked)
    }

    @Test
    fun testAuthenticationPolicyForGetSchedule() {
        val pairedToken = "sec_test_secret_token_123"
        val publicPaths = setOf("/status", "/pair")
        val path = "/get_schedule"

        assertFalse("Path $path must require authentication", publicPaths.contains(path))

        val checkAuth = { incomingToken: String? ->
            pairedToken.isNotEmpty() && !publicPaths.contains(path) && (incomingToken == null || incomingToken != pairedToken)
        }

        // Missing token -> unauthorized
        assertTrue(checkAuth(null))

        // Wrong token -> unauthorized
        assertTrue(checkAuth("wrong_token"))

        // Correct token -> authorized
        assertFalse(checkAuth("sec_test_secret_token_123"))
    }

    @Test
    fun testTriggerUpdateDownloadUrlParsingFromBody() {
        val allowedUrl = "https://github.com/schdef/familylink-buddy/releases/download/v1.2.15/child-app-release.apk"
        val bodyJson = JSONObject().apply {
            put("downloadUrl", allowedUrl)
        }
        assertEquals(allowedUrl, LocalHttpServer.parseDownloadUrl(bodyJson, emptyMap()))

        val untrustedBody = JSONObject().apply {
            put("downloadUrl", "https://example.com/builds/child-v2.apk")
        }
        assertEquals(UpdateManager.FALLBACK_DOWNLOAD_URL, LocalHttpServer.parseDownloadUrl(untrustedBody, emptyMap()))
    }

    @Test
    fun testTriggerUpdateDownloadUrlParsingFromQueryParams() {
        val allowedUrl = "https://raw.githubusercontent.com/schdef/familylink-buddy/main/build/child-app-release.apk"
        assertEquals(allowedUrl, LocalHttpServer.parseDownloadUrl(null, mapOf("downloadUrl" to allowedUrl)))

        val untrustedQuery = mapOf("downloadUrl" to "https://example.com/query/child.apk")
        assertEquals(UpdateManager.FALLBACK_DOWNLOAD_URL, LocalHttpServer.parseDownloadUrl(null, untrustedQuery))
    }

    @Test
    fun testTriggerUpdateDownloadUrlFallbackWhenMissingOrBlank() {
        // Null body and empty query params
        val urlFromEmpty = LocalHttpServer.parseDownloadUrl(null, emptyMap())
        assertEquals(UpdateManager.FALLBACK_DOWNLOAD_URL, urlFromEmpty)

        // Blank string in body
        val blankBody = JSONObject().apply {
            put("downloadUrl", "   ")
        }
        val urlFromBlankBody = LocalHttpServer.parseDownloadUrl(blankBody, emptyMap())
        assertEquals(UpdateManager.FALLBACK_DOWNLOAD_URL, urlFromBlankBody)

        // Blank query param
        val blankQuery = mapOf("downloadUrl" to "")
        val urlFromBlankQuery = LocalHttpServer.parseDownloadUrl(null, blankQuery)
        assertEquals(UpdateManager.FALLBACK_DOWNLOAD_URL, urlFromBlankQuery)
    }

    @Test
    fun testTriggerUpdateResponseJsonStructure() {
        val responseJson = JSONObject().apply {
            put("status", "success")
            put("message", "Update download started")
        }
        assertEquals("success", responseJson.getString("status"))
        assertEquals("Update download started", responseJson.getString("message"))
    }

    @Test
    fun testAuthenticationPolicyForTriggerUpdate() {
        val pairedToken = "sec_test_secret_token_123"
        val publicPaths = setOf("/status", "/pair")
        val path = "/trigger_update"

        assertFalse("Path $path must require authentication", publicPaths.contains(path))

        val checkAuth = { incomingToken: String? ->
            pairedToken.isNotEmpty() && !publicPaths.contains(path) && (incomingToken == null || incomingToken != pairedToken)
        }

        // Missing token -> unauthorized
        assertTrue(checkAuth(null))

        // Wrong token -> unauthorized
        assertTrue(checkAuth("wrong_token"))

        // Correct token -> authorized
        assertFalse(checkAuth("sec_test_secret_token_123"))
    }

    @Test
    fun testSignedIntParamParsingHandlesNegativeValuesIncludingMinusOne() {
        val bodyMinusOne = JSONObject().put("amount", -1).put("minutes", -15)
        assertEquals(-1, LocalHttpServer.parseIntParam(bodyMinusOne, emptyMap(), "amount", 0))
        assertEquals(-15, LocalHttpServer.parseIntParam(bodyMinusOne, emptyMap(), "minutes", 0))

        val queryMinusTen = mapOf("amount" to "-10")
        assertEquals(-10, LocalHttpServer.parseIntParam(null, queryMinusTen, "amount", 0))
    }

    @Test
    fun testTimeBankTransactionAndCategoryJsonContract() {
        val cat = com.familylink.buddy.child.data.CategoryConfig(
            id = "games",
            name = "Games",
            dailyMinutes = 30,
            packages = setOf("com.a", "com.b"),
            icon = "sports_esports",
            perAppLimitsMinutes = mapOf("com.a" to 15)
        )
        val catJson = cat.toJsonObject()
        assertEquals(30, catJson.getInt("dailyMinutes"))
        assertEquals(30, catJson.getInt("dailyLimitMinutes"))
        assertEquals(2, catJson.getJSONArray("packages").length())
        assertEquals(2, catJson.getJSONArray("packageNames").length())
        assertEquals("sports_esports", catJson.getString("icon"))
        assertEquals("sports_esports", catJson.getString("iconName"))
        assertEquals(15, catJson.getJSONObject("perAppLimitsMinutes").getInt("com.a"))

        val tx = com.familylink.buddy.child.data.TimeBankTransaction(
            id = "tx-1",
            timestamp = 1731440000000L,
            type = "MANUAL_DEDUCT",
            amount = -15,
            description = "Too late",
            emoji = "⚠️",
            date = "2026-11-29",
            categoryId = "games"
        )
        val txJson = tx.toJsonObject()
        assertEquals(-15, txJson.getInt("amount"))
        assertEquals("MANUAL_DEDUCT", txJson.getString("type"))
        assertEquals("games", txJson.getString("categoryId"))
    }

    @Test
    fun testParseQueryParamsDecodingAndEdgeCases() {
        assertTrue(LocalHttpServer.parseQueryParams("").isEmpty())
        assertTrue(LocalHttpServer.parseQueryParams("   ").isEmpty())
        assertTrue(LocalHttpServer.parseQueryParams("noequals").isEmpty())

        val parsed = LocalHttpServer.parseQueryParams("a=1&name=Max%20Mustermann&empty=&bad=%ZZ&only=x=y")
        assertEquals("1", parsed["a"])
        assertEquals("Max Mustermann", parsed["name"])
        assertEquals("", parsed["empty"])
        assertEquals("%ZZ", parsed["bad"])
        assertEquals("x=y", parsed["only"])
    }

    @Test
    fun testExtractAuthTokenAndIsAuthorizedRequest() {
        assertEquals(
            "hdr_tok",
            LocalHttpServer.extractAuthToken(
                mapOf("x-buddy-token" to "hdr_tok", "authorization" to "Bearer auth_tok"),
                mapOf("token" to "qry_tok")
            )
        )
        assertEquals(
            "auth_tok",
            LocalHttpServer.extractAuthToken(
                mapOf("authorization" to "Bearer   auth_tok  "),
                mapOf("token" to "qry_tok")
            )
        )
        assertEquals(
            "qry_tok",
            LocalHttpServer.extractAuthToken(emptyMap(), mapOf("token" to "qry_tok"))
        )
        assertNull(LocalHttpServer.extractAuthToken(emptyMap(), emptyMap()))

        val token = "sec_123"
        assertTrue(LocalHttpServer.isAuthorizedRequest("/status", token, null))
        assertTrue(LocalHttpServer.isAuthorizedRequest("/pair", token, "wrong"))
        assertFalse(LocalHttpServer.isAuthorizedRequest("/volume_report", "", null))
        assertFalse(LocalHttpServer.isAuthorizedRequest("/volume_report", token, null))
        assertFalse(LocalHttpServer.isAuthorizedRequest("/volume_report", token, "wrong"))
        assertTrue(LocalHttpServer.isAuthorizedRequest("/volume_report", token, token))

        val chatPaths = listOf("/comms/messages", "/comms/messages/edit", "/comms/messages/react", "/comms/messages/read", "/comms/messages/delete")
        chatPaths.forEach { chatPath ->
            assertFalse("$chatPath must reject missing token", LocalHttpServer.isAuthorizedRequest(chatPath, token, null))
            assertFalse("$chatPath must reject wrong token", LocalHttpServer.isAuthorizedRequest(chatPath, token, "wrong"))
            assertTrue("$chatPath must allow valid token", LocalHttpServer.isAuthorizedRequest(chatPath, token, token))
        }
    }

    @Test
    fun testParseSetPinValueAndValidation() {
        assertEquals("1234", LocalHttpServer.parseSetPinValue(JSONObject().put("pin", "1234"), mapOf("pin" to "9999")))
        assertEquals("9999", LocalHttpServer.parseSetPinValue(null, mapOf("pin" to "9999")))
        assertEquals("9999", LocalHttpServer.parseSetPinValue(JSONObject(), mapOf("pin" to "9999")))
        assertEquals("", LocalHttpServer.parseSetPinValue(JSONObject().put("pin", JSONObject.NULL), mapOf("pin" to "9999")))
        assertEquals("", LocalHttpServer.parseSetPinValue(JSONObject().put("pin", ""), mapOf("pin" to "9999")))

        val cleared = LocalHttpServer.validateSetPin("  ")
        assertEquals(LocalHttpServer.Companion.SetPinOutcome.CLEAR, cleared.outcome)
        assertEquals(200, cleared.httpStatus)
        assertEquals(false, cleared.hasParentPin)

        val setValid = LocalHttpServer.validateSetPin("0451")
        assertEquals(LocalHttpServer.Companion.SetPinOutcome.SET, setValid.outcome)
        assertEquals(200, setValid.httpStatus)
        assertEquals(true, setValid.hasParentPin)

        val invalid = LocalHttpServer.validateSetPin("12a4")
        assertEquals(LocalHttpServer.Companion.SetPinOutcome.INVALID, invalid.outcome)
        assertEquals(400, invalid.httpStatus)
        assertNull(invalid.hasParentPin)
    }

    @Test
    fun testParseToggleBlockAppRequestAllFormats() {
        // JSON package + blocked
        val jsonPrimary = LocalHttpServer.parseToggleBlockAppRequest(
            JSONObject().put("package", "com.roblox.client").put("blocked", false),
            emptyMap(),
            ""
        )
        assertEquals(Pair("com.roblox.client", false), jsonPrimary)

        // JSON packageName + isBlocked
        val jsonAlias = LocalHttpServer.parseToggleBlockAppRequest(
            JSONObject().put("packageName", "com.youtube").put("isBlocked", true),
            emptyMap(),
            ""
        )
        assertEquals(Pair("com.youtube", true), jsonAlias)

        // Form-urlencoded body
        val form = LocalHttpServer.parseToggleBlockAppRequest(
            null,
            emptyMap(),
            "package=com.game.app&blocked=false"
        )
        assertEquals(Pair("com.game.app", false), form)

        val formAlias = LocalHttpServer.parseToggleBlockAppRequest(
            null,
            emptyMap(),
            "packageName=com.game.two&isBlocked=1"
        )
        assertEquals(Pair("com.game.two", true), formAlias)

        // Query params fallback + default blocked=true
        val queryDefault = LocalHttpServer.parseToggleBlockAppRequest(
            null,
            mapOf("packageName" to "com.query.app"),
            ""
        )
        assertEquals(Pair("com.query.app", true), queryDefault)

        // Missing package
        val missing = LocalHttpServer.parseToggleBlockAppRequest(null, emptyMap(), "")
        assertEquals(Pair("", true), missing)
    }

    @Test
    fun testResolveSetAppRulesPayload() {
        val sampleJson = """{"blacklistedPackages":["com.a"],"categories":[{"id":"g","name":"Games","dailyMinutes":20,"packages":["com.b"]}],"bonusMinutes":{"g":5}}"""
        val fromBodyJson = LocalHttpServer.resolveSetAppRulesPayload(JSONObject(sampleJson), emptyMap(), "")
        assertEquals(setOf("com.a"), fromBodyJson.blacklistedPackages)
        assertEquals(1, fromBodyJson.categories.size)
        assertEquals(5, fromBodyJson.bonusMinutes["g"])

        val fromQuery = LocalHttpServer.resolveSetAppRulesPayload(null, mapOf("rules" to sampleJson), "")
        assertEquals(setOf("com.a"), fromQuery.blacklistedPackages)

        val fromBodyString = LocalHttpServer.resolveSetAppRulesPayload(null, emptyMap(), sampleJson)
        assertEquals(setOf("com.a"), fromBodyString.blacklistedPackages)

        val empty = LocalHttpServer.resolveSetAppRulesPayload(null, emptyMap(), "   ")
        assertEquals(AppRules(), empty)
    }

    @Test
    fun testParseSetScreenTimeParams() {
        assertEquals(
            Pair(45, 90),
            LocalHttpServer.parseSetScreenTimeParams(
                JSONObject().put("totalRemainingMinutes", 45).put("totalLimitMinutes", 90),
                emptyMap()
            )
        )
        assertEquals(
            Pair(0, 0),
            LocalHttpServer.parseSetScreenTimeParams(
                JSONObject().put("totalRemainingMinutes", 0).put("totalLimitMinutes", 0),
                mapOf("remaining" to "10", "limit" to "60")
            )
        )
        assertEquals(
            Pair(25, 180),
            LocalHttpServer.parseSetScreenTimeParams(
                null,
                mapOf("remaining" to "25", "limit" to "180")
            )
        )
        assertEquals(
            Pair(-1, 120),
            LocalHttpServer.parseSetScreenTimeParams(null, emptyMap())
        )
    }

    @Test
    fun testParseTimeBankAdjustAndSettingsRequests() {
        // Positive default description/emoji and literal "null" categoryId normalized to null
        val pos = LocalHttpServer.parseTimeBankAdjustRequest(
            JSONObject().put("amount", 15).put("categoryId", "null"),
            emptyMap()
        )
        assertEquals(15, pos.amount)
        assertEquals("Bonus", pos.description)
        assertEquals("⏳", pos.emoji)
        assertNull(pos.categoryId)

        // Negative default description/emoji and explicit categoryId via query params
        val neg = LocalHttpServer.parseTimeBankAdjustRequest(
            null,
            mapOf("amount" to "-10", "categoryId" to "games")
        )
        assertEquals(-10, neg.amount)
        assertEquals("Abzug", neg.description)
        assertEquals("⚠️", neg.emoji)
        assertEquals("games", neg.categoryId)

        // Custom description/emoji
        val custom = LocalHttpServer.parseTimeBankAdjustRequest(
            JSONObject().put("amount", 5).put("description", "Dishes").put("emoji", "🍽️"),
            emptyMap()
        )
        assertEquals("Dishes", custom.description)
        assertEquals("🍽️", custom.emoji)

        // Settings request preserves balance/delta while updating flags
        val current = TimeBankState(isEnabled = true, isChildVisible = false, balance = 42, todayDeltaMinutes = 10, deltaDate = "2026-12-13")
        val updatedJson = LocalHttpServer.parseTimeBankSettingsRequest(
            JSONObject().put("enabled", false).put("childVisible", true),
            emptyMap(),
            current
        )
        assertFalse(updatedJson.isEnabled)
        assertTrue(updatedJson.isChildVisible)
        assertEquals(42, updatedJson.balance)
        assertEquals(10, updatedJson.todayDeltaMinutes)

        val updatedDefault = LocalHttpServer.parseTimeBankSettingsRequest(null, emptyMap(), current)
        assertEquals(current, updatedDefault)
    }

    @Test
    fun testParseTakeCameraPhotoParamsAndClampHelpers() {
        assertEquals(Pair("front", false), LocalHttpServer.parseTakeCameraPhotoParams(null, emptyMap()))
        assertEquals(
            Pair("back", true),
            LocalHttpServer.parseTakeCameraPhotoParams(
                JSONObject().put("facing", "BACK").put("flash", true),
                emptyMap()
            )
        )
        assertEquals(
            Pair("back", true),
            LocalHttpServer.parseTakeCameraPhotoParams(
                JSONObject().put("facing", JSONObject.NULL),
                mapOf("facing" to "Back", "flash" to "1")
            )
        )
        assertEquals(
            Pair("front", true),
            LocalHttpServer.parseTakeCameraPhotoParams(null, mapOf("flash" to "TRUE"))
        )

        // clampAppHistoryDays
        assertEquals(5, LocalHttpServer.clampAppHistoryDays(null))
        assertEquals(5, LocalHttpServer.clampAppHistoryDays("abc"))
        assertEquals(1, LocalHttpServer.clampAppHistoryDays("0"))
        assertEquals(1, LocalHttpServer.clampAppHistoryDays("-7"))
        assertEquals(30, LocalHttpServer.clampAppHistoryDays("99"))
        assertEquals(14, LocalHttpServer.clampAppHistoryDays("14"))

        // clampLogsLimit
        assertEquals(100, LocalHttpServer.clampLogsLimit(null, defaultVal = 100, maxVal = 500))
        assertEquals(200, LocalHttpServer.clampLogsLimit("bad", defaultVal = 200, maxVal = 500))
        assertEquals(1, LocalHttpServer.clampLogsLimit("0", defaultVal = 100, maxVal = 500))
        assertEquals(500, LocalHttpServer.clampLogsLimit("999", defaultVal = 100, maxVal = 500))
        assertEquals(75, LocalHttpServer.clampLogsLimit("75", defaultVal = 100, maxVal = 500))

        // jsonObjectToMap
        val map = LocalHttpServer.jsonObjectToMap(JSONObject().put("type", "offer").put("sdp", "v=0").put("seq", 3))
        assertEquals(mapOf("type" to "offer", "sdp" to "v=0", "seq" to 3), map)
    }

    @Test
    fun testParseParamHelpers() {
        val body = JSONObject()
            .put("str", "hello")
            .put("blankStr", "   ")
            .put("nullField", JSONObject.NULL)
            .put("flag", true)
            .put("num", 42)
        val query = mapOf(
            "str" to "fromQuery",
            "blankStr" to "fallbackQuery",
            "nullField" to "fromQueryNull",
            "qFlag1" to "1",
            "qFlagTrue" to "TrUe",
            "qFlagFalse" to "false",
            "qNum" to "17",
            "badNum" to "xyz"
        )

        assertEquals("hello", LocalHttpServer.parseStringParam(body, query, "str", "def"))
        assertEquals("fallbackQuery", LocalHttpServer.parseStringParam(body, query, "blankStr", "def"))
        assertEquals("fromQueryNull", LocalHttpServer.parseStringParam(body, query, "nullField", "def"))
        assertEquals("def", LocalHttpServer.parseStringParam(body, query, "missing", "def"))

        assertTrue(LocalHttpServer.parseBooleanParam(body, query, listOf("missing", "flag"), false))
        assertTrue(LocalHttpServer.parseBooleanParam(body, query, listOf("qFlag1"), false))
        assertTrue(LocalHttpServer.parseBooleanParam(body, query, listOf("qFlagTrue"), false))
        assertFalse(LocalHttpServer.parseBooleanParam(body, query, listOf("qFlagFalse"), true))
        assertTrue(LocalHttpServer.parseBooleanParam(body, query, listOf("absent"), true))

        assertEquals(42, LocalHttpServer.parseIntParam(body, query, "num", 9))
        assertEquals(17, LocalHttpServer.parseIntParam(body, query, "qNum", 9))
        assertEquals(9, LocalHttpServer.parseIntParam(body, query, "badNum", 9))
    }

    @Test
    fun testParseSetScheduleAndToggleWifiEdgeCases() {
        // Comma-separated activeDays in body string
        val csvBody = LocalHttpServer.parseSetScheduleRequest(
            JSONObject().put("enabled", false).put("activeDays", "1, 3, 5, bad"),
            emptyMap()
        )
        assertFalse(csvBody.isEnabled)
        assertEquals(listOf(1, 3, 5), csvBody.activeDays)

        // Query params with empty activeDays=""
        val emptyCsvQuery = LocalHttpServer.parseSetScheduleRequest(
            null,
            mapOf(
                "isEnabled" to "1",
                "bedtimeHour" to "21",
                "bedtimeMinute" to "45",
                "wakeupHour" to "7",
                "wakeupMinute" to "15",
                "activeDays" to ""
            )
        )
        assertTrue(emptyCsvQuery.isEnabled)
        assertEquals(21, emptyCsvQuery.bedtimeHour)
        assertEquals(45, emptyCsvQuery.bedtimeMinute)
        assertEquals(7, emptyCsvQuery.wakeupHour)
        assertEquals(15, emptyCsvQuery.wakeupMinute)
        assertTrue(emptyCsvQuery.activeDays.isEmpty())

        // Query params comma-separated activeDays
        val csvQuery = LocalHttpServer.parseSetScheduleRequest(
            null,
            mapOf("enabled" to "false", "activeDays" to "6,7")
        )
        assertFalse(csvQuery.isEnabled)
        assertEquals(listOf(6, 7), csvQuery.activeDays)

        // parseToggleWifiRequest defaults, block-only, and turnOn override
        assertEquals(Pair(false, true), LocalHttpServer.parseToggleWifiRequest(null, emptyMap()))
        assertEquals(Pair(true, false), LocalHttpServer.parseToggleWifiRequest(JSONObject().put("block", true), emptyMap()))
        assertEquals(
            Pair(true, true),
            LocalHttpServer.parseToggleWifiRequest(JSONObject().put("block", true).put("turnOn", true), emptyMap())
        )
        assertEquals(
            Pair(false, false),
            LocalHttpServer.parseToggleWifiRequest(null, mapOf("block" to "0", "turnOn" to "false"))
        )
    }

    @Test
    fun testValidateAndBuildFamilyMessageAdditionalEdges() {
        // Blank id auto-generates, timestamp <= 0 uses current time
        val before = System.currentTimeMillis()
        val textRes = LocalHttpServer.validateAndBuildFamilyMessage(
            JSONObject()
                .put("id", "   ")
                .put("sender", "CHILD")
                .put("type", "TEXT")
                .put("text", "Hi Mom")
                .put("timestamp", 0L)
        )
        val after = System.currentTimeMillis()
        assertEquals(200, textRes.httpStatus)
        val textMsg = textRes.message!!
        assertTrue(textMsg.id.startsWith("msg_"))
        assertEquals("child", textMsg.sender)
        assertEquals("text", textMsg.type)
        assertTrue(textMsg.timestamp in before..after)

        // Missing audioBase64
        val missingAudio = LocalHttpServer.validateAndBuildFamilyMessage(
            JSONObject().put("sender", "parent").put("type", "voice")
        )
        assertEquals(400, missingAudio.httpStatus)

        // Empty decoded audioBase64 (valid base64 of empty string)
        val emptyAudio = LocalHttpServer.validateAndBuildFamilyMessage(
            JSONObject().put("sender", "parent").put("type", "voice").put("audioBase64", "   ")
        )
        assertEquals(400, emptyAudio.httpStatus)

        // Voice with caption, negative durationMs clamped to 0, out-of-range waveform clamped to 0..100
        val encoded = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3, 4))
        val voiceRes = LocalHttpServer.validateAndBuildFamilyMessage(
            JSONObject()
                .put("sender", "child")
                .put("type", "voice")
                .put("text", "  Voice caption  ")
                .put("durationMs", -250L)
                .put("waveform", JSONArray(listOf(-5, 50, 200)))
                .put("audioBase64", encoded)
                .put("timestamp", -10L)
        )
        assertEquals(200, voiceRes.httpStatus)
        val voiceMsg = voiceRes.message!!
        assertEquals("Voice caption", voiceMsg.text)
        assertEquals(0L, voiceMsg.durationMs)
        assertEquals(listOf(0, 50, 100), voiceMsg.waveform)
        assertTrue(voiceMsg.timestamp > 0L)
        assertNotNull(voiceRes.decodedAudioBytes)
    }

    @Test
    fun testEmptyChatSummaryFieldsOnStatusAndVolumeReport() {
        val dbHelper = com.familylink.buddy.child.data.CommunicationDatabaseHelper.createInMemoryForTesting()
        val json = JSONObject()
        LocalHttpServer.appendChatSummaryToStatusJson(json, dbHelper)
        assertEquals(0, json.getInt("unreadChatCount"))
        assertEquals("", json.getString("latestChildChatId"))
        assertEquals("", json.getString("latestChildChatType"))
        assertEquals("", json.getString("latestChildChatText"))
        assertEquals(0L, json.getLong("latestChildChatDurationMs"))
        assertEquals(0L, json.getLong("latestChildChatTimestamp"))
    }

    @Test
    fun testCommsEventsSseAuthAndPayloadFormatting() {
        val token = "sec_sse_token_99"
        assertFalse(LocalHttpServer.isAuthorizedRequest("/comms/events", token, null))
        assertFalse(LocalHttpServer.isAuthorizedRequest("/comms/events", token, "wrong_token"))
        assertTrue(LocalHttpServer.isAuthorizedRequest("/comms/events", token, token))

        val emptyPayload = LocalHttpServer.buildChatSseEventPayload(0, null)
        assertFalse(emptyPayload.contains("\n"))
        val emptyObj = JSONObject(emptyPayload)
        assertEquals(0, emptyObj.getInt("unreadChatCount"))
        assertEquals("", emptyObj.getString("latestChildChatId"))
        assertEquals(0L, emptyObj.getLong("latestChildChatTimestamp"))

        val childMsg = FamilyChatMessage(
            id = "c_sse_1",
            sender = "child",
            type = "text",
            text = "Line 1\nLine 2",
            timestamp = 1734000123000L
        )
        val payload = LocalHttpServer.buildChatSseEventPayload(3, childMsg)
        assertFalse("SSE payload must stay single-line", payload.contains("\n"))
        val obj = JSONObject(payload)
        assertEquals(3, obj.getInt("unreadChatCount"))
        assertEquals("c_sse_1", obj.getString("latestChildChatId"))
        assertEquals("text", obj.getString("latestChildChatType"))
        assertEquals("Line 1\nLine 2", obj.getString("latestChildChatText"))
        assertEquals(1734000123000L, obj.getLong("latestChildChatTimestamp"))
        assertEquals(0L, obj.getLong("latestChildChatDurationMs"))

        val sseFrame = LocalHttpServer.formatSseEvent("chat_update", payload)
        assertEquals("event: chat_update\ndata: $payload\n\n", sseFrame)
        assertEquals(": keepalive\n\n", LocalHttpServer.SSE_KEEPALIVE_COMMENT)
    }

    @Test
    fun testDeliveredEndpointAuthChannelIdAndSseReceiptCursors() {
        val token = "sec_receipt_token_42"
        assertFalse(LocalHttpServer.isAuthorizedRequest("/comms/messages/delivered", token, null))
        assertFalse(LocalHttpServer.isAuthorizedRequest("/comms/messages/delivered", token, "bad"))
        assertTrue(LocalHttpServer.isAuthorizedRequest("/comms/messages/delivered", token, token))

        assertEquals("family_chat_messages_v2", LocalHttpServer.FAMILY_CHAT_CHANNEL_ID)

        val beforeRead = LocalHttpServer.buildChatSseEventPayload(
            unreadCount = 1,
            latestChildMsg = null,
            parentLastReadTs = 100L,
            childLastReadTs = 200L,
            parentLastDeliveredTs = 150L,
            childLastDeliveredTs = 250L
        )
        val afterChildRead = LocalHttpServer.buildChatSseEventPayload(
            unreadCount = 1,
            latestChildMsg = null,
            parentLastReadTs = 100L,
            childLastReadTs = 500L,
            parentLastDeliveredTs = 150L,
            childLastDeliveredTs = 500L
        )
        assertFalse("SSE payload must differ when child read cursor advances", beforeRead == afterChildRead)
        val obj = JSONObject(afterChildRead)
        assertEquals(100L, obj.getLong("parentLastReadTs"))
        assertEquals(500L, obj.getLong("childLastReadTs"))
        assertEquals(150L, obj.getLong("parentLastDeliveredTs"))
        assertEquals(500L, obj.getLong("childLastDeliveredTs"))

        val dbHelper = com.familylink.buddy.child.data.CommunicationDatabaseHelper.createInMemoryForTesting()
        dbHelper.markFamilyMessagesDelivered("parent", 1000L)
        dbHelper.markFamilyMessagesRead("child", 2000L)
        val statusJson = JSONObject()
        LocalHttpServer.appendChatSummaryToStatusJson(statusJson, dbHelper)
        assertEquals(1000L, statusJson.getLong("parentLastDeliveredTs"))
        assertEquals(0L, statusJson.getLong("parentLastReadTs"))
        assertEquals(2000L, statusJson.getLong("childLastDeliveredTs"))
        assertEquals(2000L, statusJson.getLong("childLastReadTs"))
    }

    @Test
    fun testAppendFocusSummaryToVolumeReport() {
        val manager = AppLimitsManager { "2026-12-14" }

        // Empty categories & disabled alarm
        val emptyJson = JSONObject()
        LocalHttpServer.appendFocusSummaryToVolumeReport(
            emptyJson,
            AlarmClockConfig(isEnabled = false, hour = 7, minute = 0, activeDays = listOf(1, 2, 3, 4, 5)),
            manager
        )
        assertFalse(emptyJson.getBoolean("alarmEnabled"))
        assertEquals(7, emptyJson.getInt("alarmHour"))
        assertEquals(0, emptyJson.getInt("alarmMinute"))
        assertEquals(5, emptyJson.getJSONArray("alarmDays").length())
        assertEquals("", emptyJson.getString("sharedPoolCategoryName"))
        assertEquals(0, emptyJson.getInt("sharedPoolTotalMinutes"))
        assertEquals(0, emptyJson.getInt("sharedPoolRemainingMinutes"))

        // Active alarm + categories with usage & bonus
        manager.updateRules(
            AppRules(
                categories = listOf(
                    CategoryConfig("games", "Games", dailyMinutes = 40, packages = setOf("com.game.a")),
                    CategoryConfig("video", "Video", dailyMinutes = 20, packages = setOf("com.video.b"))
                )
            )
        )
        manager.setCategoryUsageSeconds("games", 14 * 60L) // 14 min used -> 26 min left
        manager.setCategoryUsageSeconds("video", 5 * 60L) // 5 min used -> 15 min left
        manager.addBonusMinutes("games", 10) // games effective 50 -> 36 min left

        val activeJson = JSONObject()
        LocalHttpServer.appendFocusSummaryToVolumeReport(
            activeJson,
            AlarmClockConfig(isEnabled = true, hour = 6, minute = 45, activeDays = listOf(1, 3, 5)),
            manager
        )
        assertTrue(activeJson.getBoolean("alarmEnabled"))
        assertEquals(6, activeJson.getInt("alarmHour"))
        assertEquals(45, activeJson.getInt("alarmMinute"))
        val daysArr = activeJson.getJSONArray("alarmDays")
        assertEquals(listOf(1, 3, 5), (0 until daysArr.length()).map { daysArr.getInt(it) })
        assertEquals("Games", activeJson.getString("sharedPoolCategoryName"))
        assertEquals(70, activeJson.getInt("sharedPoolTotalMinutes"))
        assertEquals(51, activeJson.getInt("sharedPoolRemainingMinutes"))
        assertFalse(activeJson.has("sharedPoolTimeWindow"))
        assertFalse(activeJson.has("sharedPoolOutsideWindow"))

        // Primary category with timeWindowEnabled emits sharedPoolTimeWindow and sharedPoolOutsideWindow
        var nowMinutes = 16 * 60 // inside 15:00 - 19:00
        manager.setMinutesOfDayProvider { nowMinutes }
        manager.updateRules(
            AppRules(
                categories = listOf(
                    CategoryConfig(
                        id = "games",
                        name = "Games",
                        dailyMinutes = 40,
                        packages = setOf("com.game.a"),
                        timeWindowEnabled = true,
                        allowedStartHour = 15,
                        allowedStartMinute = 0,
                        allowedEndHour = 19,
                        allowedEndMinute = 0
                    )
                )
            )
        )

        val insideWindowJson = JSONObject()
        LocalHttpServer.appendFocusSummaryToVolumeReport(
            insideWindowJson,
            AlarmClockConfig(isEnabled = false, hour = 7, minute = 0, activeDays = listOf(1, 2, 3, 4, 5)),
            manager
        )
        assertEquals("15:00 \u2013 19:00", insideWindowJson.getString("sharedPoolTimeWindow"))
        assertFalse(insideWindowJson.getBoolean("sharedPoolOutsideWindow"))

        nowMinutes = 19 * 60 // outside [15:00, 19:00)
        val outsideWindowJson = JSONObject()
        LocalHttpServer.appendFocusSummaryToVolumeReport(
            outsideWindowJson,
            AlarmClockConfig(isEnabled = false, hour = 7, minute = 0, activeDays = listOf(1, 2, 3, 4, 5)),
            manager
        )
        assertEquals("15:00 \u2013 19:00", outsideWindowJson.getString("sharedPoolTimeWindow"))
        assertTrue(outsideWindowJson.getBoolean("sharedPoolOutsideWindow"))
    }

    @Test
    fun testCoinNotificationChannelConstantsFormattingAndCelebrationIntentExtras() {
        assertEquals("time_coin_awards", LocalHttpServer.TIME_COIN_CHANNEL_ID)
        assertEquals(2402, LocalHttpServer.TIME_COIN_NOTIFICATION_ID)

        val withReason = LocalHttpServer.formatCoinNotificationText(
            amount = 15,
            description = "Zimmer aufgeräumt",
            emoji = "🧹",
            newBalance = 45,
            bodyWithReasonFormat = "+%1\$d Coins (%2\$s %3\$s) · Kontostand: %4\$d",
            bodySimpleFormat = "+%1\$d Coins für dein Zeitkonto · Kontostand: %2\$d"
        )
        assertEquals("+15 Coins (🧹 Zimmer aufgeräumt) · Kontostand: 45", withReason)

        val simpleWithBlankEmoji = LocalHttpServer.formatCoinNotificationText(
            amount = 10,
            description = "   ",
            emoji = " ",
            newBalance = 10,
            bodyWithReasonFormat = "+%1\$d Coins (%2\$s %3\$s) · Kontostand: %4\$d",
            bodySimpleFormat = "+%1\$d Coins für dein Zeitkonto · Kontostand: %2\$d"
        )
        assertEquals("+10 Coins für dein Zeitkonto · Kontostand: 10", simpleWithBlankEmoji)

        val extras = CoinCelebrationActivity.buildCoinCelebrationIntentExtras(
            amount = 20,
            description = "  Mathe geübt  ",
            emoji = "  ",
            newBalance = 55
        )
        assertEquals(20, extras[CoinCelebrationActivity.EXTRA_COIN_AMOUNT])
        assertEquals("Mathe geübt", extras[CoinCelebrationActivity.EXTRA_COIN_DESCRIPTION])
        assertEquals("🪙", extras[CoinCelebrationActivity.EXTRA_COIN_EMOJI])
        assertEquals(55, extras[CoinCelebrationActivity.EXTRA_NEW_BALANCE])

        val parsed = CoinCelebrationActivity.parseCoinCelebrationExtras(
            amount = -3,
            description = null,
            emoji = "",
            newBalance = -1
        )
        assertEquals(0, parsed.amount)
        assertEquals("", parsed.description)
        assertEquals("🪙", parsed.emoji)
        assertEquals(0, parsed.newBalance)
    }

    @Test
    fun testAppRulesJsonContractPreservesDailyLimitsByDayAndTimeWindow() {
        val incomingSetRulesPayload = """
            {
              "blacklistedPackages": ["com.blocked.app"],
              "categories": [
                {
                  "id": "cat-games",
                  "name": "Games",
                  "dailyMinutes": 30,
                  "dailyLimitMinutes": 30,
                  "dailyLimitsByDay": {
                    "1": 30,
                    "2": 30,
                    "3": 0,
                    "4": 30,
                    "5": 30,
                    "6": 60,
                    "7": 60
                  },
                  "packages": ["com.example.game"],
                  "packageNames": ["com.example.game"],
                  "perAppLimitsMinutes": {"com.example.game": 20},
                  "timeWindowEnabled": true,
                  "allowedStartHour": 15,
                  "allowedStartMinute": 0,
                  "allowedEndHour": 19,
                  "allowedEndMinute": 30
                }
              ],
              "bonusMinutes": {}
            }
        """.trimIndent()

        // Mirrors /set_app_rules deserialization -> manager storage -> /get_app_rules serialization
        val parsedRules = com.familylink.buddy.child.data.AppRules.fromJson(incomingSetRulesPayload)
        assertEquals(1, parsedRules.categories.size)
        val cat = parsedRules.categories[0]
        assertEquals(
            mapOf(1 to 30, 2 to 30, 3 to 0, 4 to 30, 5 to 30, 6 to 60, 7 to 60),
            cat.dailyLimitsByDay
        )
        assertTrue(cat.timeWindowEnabled)
        assertEquals(15, cat.allowedStartHour)
        assertEquals(19, cat.allowedEndHour)
        assertEquals(30, cat.allowedEndMinute)

        val manager = AppLimitsManager(
            currentDateProvider = { "2026-03-07" }, // Saturday (ISO 6 -> 60m)
            currentMinutesOfDayProvider = { 16 * 60 }
        )
        manager.updateRules(parsedRules)
        assertEquals(60, manager.getBaseDailyLimitMinutes(manager.getRules().categories[0]))

        val emittedResponse = JSONObject().apply {
            put("status", "success")
            put("rules", JSONObject(manager.getRules().toJson()))
        }
        val returnedCat = emittedResponse
            .getJSONObject("rules")
            .getJSONArray("categories")
            .getJSONObject(0)
        val returnedByDay = returnedCat.getJSONObject("dailyLimitsByDay")
        assertEquals(30, returnedByDay.getInt("1"))
        assertEquals(30, returnedByDay.getInt("2"))
        assertEquals(0, returnedByDay.getInt("3"))
        assertEquals(30, returnedByDay.getInt("4"))
        assertEquals(30, returnedByDay.getInt("5"))
        assertEquals(60, returnedByDay.getInt("6"))
        assertEquals(60, returnedByDay.getInt("7"))
        assertTrue(returnedCat.getBoolean("timeWindowEnabled"))
        assertEquals(15, returnedCat.getInt("allowedStartHour"))
        assertEquals(19, returnedCat.getInt("allowedEndHour"))
        assertEquals(30, returnedCat.getInt("allowedEndMinute"))

        // Also verify /volume_report focus summary uses Saturday's 60m per-day limit + time window
        manager.setCategoryUsageSeconds("cat-games", 10 * 60L)
        val volumeSummary = JSONObject()
        LocalHttpServer.appendFocusSummaryToVolumeReport(
            volumeSummary,
            AlarmClockConfig(isEnabled = false, hour = 7, minute = 0, activeDays = listOf(1, 2, 3, 4, 5)),
            manager
        )
        assertEquals(60, volumeSummary.getInt("sharedPoolTotalMinutes"))
        assertEquals(50, volumeSummary.getInt("sharedPoolRemainingMinutes"))
        assertEquals("15:00 \u2013 19:30", volumeSummary.getString("sharedPoolTimeWindow"))
        assertFalse(volumeSummary.getBoolean("sharedPoolOutsideWindow"))
    }

    @Test
    fun testHealthStatusEndpointAuthAndSummaryJsonContract() {
        val token = "sec_health_token_88"
        assertFalse(
            "/health_status must reject missing token",
            LocalHttpServer.isAuthorizedRequest("/health_status", token, null)
        )
        assertFalse(
            "/health_status must reject invalid token",
            LocalHttpServer.isAuthorizedRequest("/health_status", token, "wrong_token")
        )
        assertTrue(
            "/health_status must allow valid X-Buddy-Token",
            LocalHttpServer.isAuthorizedRequest("/health_status", token, token)
        )

        val report = ProtectionHealthChecker.evaluate(
            ProtectionHealthSnapshot(
                accessibilityConnected = true,
                accessibilityConfigured = true,
                accessibilityMalfunctioning = false,
                overlayGranted = true,
                usageAccessGranted = true,
                batteryOptimizationIgnored = true,
                exactAlarmsGranted = true,
                fullScreenIntentGranted = true,
                postNotificationsGranted = true,
                notificationListenerGranted = true,
                dndAccessGranted = true,
                cameraGranted = false,
                callLogGranted = true,
                hasParentPin = false,
                widgetServiceRunning = true,
                androidSdkInt = 34,
                appVersion = "1.2.7"
            )
        )

        val volumeJson = JSONObject()
        LocalHttpServer.appendFocusSummaryToVolumeReport(
            volumeJson,
            AlarmClockConfig(isEnabled = false, hour = 7, minute = 0, activeDays = listOf(1, 2, 3, 4, 5)),
            AppLimitsManager { "2026-12-25" },
            report
        )
        assertEquals("warning", volumeJson.getString("healthStatus"))
        assertEquals(2, volumeJson.getInt("healthIssueCount"))
        assertEquals(0, volumeJson.getInt("healthCriticalCount"))

        val statusJson = JSONObject().put("status", "online")
        report.appendSummaryTo(statusJson)
        assertEquals("warning", statusJson.getString("healthStatus"))
        assertEquals(2, statusJson.getInt("healthIssueCount"))
        assertEquals(0, statusJson.getInt("healthCriticalCount"))
    }

    @Test
    fun testPauseModeEndpointsAuthParsingAndSummaryContract() {
        val token = "sec_pause_token_42"
        // Auth required on /pause_mode and /resume_mode
        assertFalse(LocalHttpServer.isAuthorizedRequest("/pause_mode", token, null))
        assertFalse(LocalHttpServer.isAuthorizedRequest("/pause_mode", token, "bad_token"))
        assertTrue(LocalHttpServer.isAuthorizedRequest("/pause_mode", token, token))
        assertFalse(LocalHttpServer.isAuthorizedRequest("/resume_mode", token, null))
        assertFalse(LocalHttpServer.isAuthorizedRequest("/resume_mode", token, "bad_token"))
        assertTrue(LocalHttpServer.isAuthorizedRequest("/resume_mode", token, token))

        // Dinner preset JSON body parsing
        val dinnerBody = JSONObject().apply {
            put("durationMinutes", 30)
            put("label", "  Dinner  ")
            put("preset", "dinner")
        }
        val dinnerParams = LocalHttpServer.parsePauseModeRequest(dinnerBody, emptyMap())
        assertFalse(dinnerParams.shouldClear)
        assertEquals(30, dinnerParams.durationMinutes)
        assertEquals("Dinner", dinnerParams.label)
        assertEquals("dinner", dinnerParams.preset)
        assertFalse(dinnerParams.allowLearningApps)
        assertTrue(dinnerParams.stopAudio)

        // Homework preset defaults allowLearningApps = true when omitted
        val homeworkBody = JSONObject().apply {
            put("durationMinutes", 45)
            put("preset", "homework")
            put("stopAudio", false)
        }
        val homeworkParams = LocalHttpServer.parsePauseModeRequest(homeworkBody, emptyMap())
        assertFalse(homeworkParams.shouldClear)
        assertEquals(45, homeworkParams.durationMinutes)
        assertEquals("homework", homeworkParams.preset)
        assertTrue(homeworkParams.allowLearningApps)
        assertFalse(homeworkParams.stopAudio)

        // Homework preset with explicit allowLearningApps = false honors explicit value
        val homeworkStrict = LocalHttpServer.parsePauseModeRequest(
            JSONObject().apply {
                put("durationMinutes", 45)
                put("preset", "homework")
                put("allowLearningApps", false)
            },
            emptyMap()
        )
        assertFalse(homeworkStrict.allowLearningApps)

        // Query param clamping (max 720) and label truncation (max 60)
        val clampedParams = LocalHttpServer.parsePauseModeRequest(
            null,
            mapOf(
                "durationMinutes" to "9999",
                "label" to "X".repeat(80),
                "preset" to "unknown"
            )
        )
        assertFalse(clampedParams.shouldClear)
        assertEquals(720, clampedParams.durationMinutes)
        assertEquals(60, clampedParams.label.length)
        assertEquals("custom", clampedParams.preset)
        assertFalse(clampedParams.allowLearningApps)

        // durationMinutes <= 0 or active == false clears pause mode
        assertTrue(
            LocalHttpServer.parsePauseModeRequest(
                JSONObject().put("durationMinutes", 0),
                emptyMap()
            ).shouldClear
        )
        assertTrue(
            LocalHttpServer.parsePauseModeRequest(
                JSONObject().put("durationMinutes", 30).put("active", false),
                emptyMap()
            ).shouldClear
        )

        // Summary fields on /volume_report and /status match shared contract
        var now = 1_735_123_456_000L
        val manager = AppLimitsManager(currentDateProvider = { "2026-12-25" })
        manager.setTimeMillisProvider { now }
        manager.activatePauseMode(
            durationMinutes = 30,
            label = "Dinner",
            preset = PauseModeState.PRESET_DINNER,
            allowLearningApps = false
        )

        val volumeJson = JSONObject()
        LocalHttpServer.appendFocusSummaryToVolumeReport(
            volumeJson,
            AlarmClockConfig(isEnabled = false, hour = 7, minute = 0, activeDays = listOf(1, 2, 3, 4, 5)),
            manager
        )
        assertTrue(volumeJson.getBoolean("pauseActive"))
        assertEquals("Dinner", volumeJson.getString("pauseLabel"))
        assertEquals("dinner", volumeJson.getString("pausePreset"))
        assertEquals(now + 1_800_000L, volumeJson.getLong("pauseEndsAtMillis"))
        assertEquals(1800L, volumeJson.getLong("pauseRemainingSeconds"))
        assertFalse(volumeJson.getBoolean("pauseAllowLearning"))

        val statusJson2 = JSONObject().put("status", "online")
        manager.getPauseModeState().appendSummaryTo(statusJson2, manager.currentTimeMillis())
        assertTrue(statusJson2.getBoolean("pauseActive"))
        assertEquals("Dinner", statusJson2.getString("pauseLabel"))
        assertEquals("dinner", statusJson2.getString("pausePreset"))
        assertEquals(now + 1_800_000L, statusJson2.getLong("pauseEndsAtMillis"))
        assertEquals(1800L, statusJson2.getLong("pauseRemainingSeconds"))
        assertFalse(statusJson2.getBoolean("pauseAllowLearning"))

        // Auto-expiry reflected in summary & GET /pause_mode payload
        now += 1_800_000L
        val expiredPayload = manager.getPauseModeState().toJsonObject(manager.currentTimeMillis())
        assertFalse(expiredPayload.getBoolean("isActive"))
        assertEquals(0L, expiredPayload.getLong("remainingSeconds"))

        val volumeJsonAfterExpiry = JSONObject()
        LocalHttpServer.appendFocusSummaryToVolumeReport(
            volumeJsonAfterExpiry,
            AlarmClockConfig(isEnabled = false, hour = 7, minute = 0, activeDays = listOf(1, 2, 3, 4, 5)),
            manager
        )
        assertFalse(volumeJsonAfterExpiry.getBoolean("pauseActive"))
        assertEquals(0L, volumeJsonAfterExpiry.getLong("pauseRemainingSeconds"))
    }

    @Test
    fun testLaunchAppRequestParsingAndDecision() {
        val jsonBody = JSONObject().apply {
            put("packageName", "  com.example.learning  ")
            put("intentFlags", android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val fromBody = LocalHttpServer.parseLaunchAppRequest(jsonBody, emptyMap())
        assertEquals("com.example.learning", fromBody.packageName)
        assertEquals(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP, fromBody.intentFlags)

        val fromQuery = LocalHttpServer.parseLaunchAppRequest(
            null,
            mapOf("packageName" to "com.example.reader", "intentFlags" to "67108864")
        )
        assertEquals("com.example.reader", fromQuery.packageName)
        assertEquals(67108864, fromQuery.intentFlags)

        val blank = LocalHttpServer.parseLaunchAppRequest(null, mapOf("intentFlags" to "-5"))
        assertEquals("", blank.packageName)
        assertNull(blank.intentFlags)

        val blacklist = setOf("com.blocked.app")
        assertEquals(
            LocalHttpServer.LaunchAppDecision.MISSING_PACKAGE,
            LocalHttpServer.evaluateLaunchAppDecision("  ", blacklist)
        )
        assertEquals(
            LocalHttpServer.LaunchAppDecision.BLACKLISTED,
            LocalHttpServer.evaluateLaunchAppDecision("com.blocked.app", blacklist)
        )
        assertEquals(
            LocalHttpServer.LaunchAppDecision.ALLOWED,
            LocalHttpServer.evaluateLaunchAppDecision("com.example.learning", blacklist)
        )

        val defaultFlags = LocalHttpServer.resolveLaunchAppIntentFlags(null)
        assertEquals(android.content.Intent.FLAG_ACTIVITY_NEW_TASK, defaultFlags)

        val combinedFlags = LocalHttpServer.resolveLaunchAppIntentFlags(
            android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
        )
        assertEquals(
            android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP,
            combinedFlags
        )

        val negativeIgnored = LocalHttpServer.resolveLaunchAppIntentFlags(-1)
        assertEquals(android.content.Intent.FLAG_ACTIVITY_NEW_TASK, negativeIgnored)

        val disallowedFlags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
            android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
            android.content.Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or
            android.content.Intent.FLAG_ACTIVITY_NO_HISTORY
        val sanitizedOnlyDisallowed = LocalHttpServer.resolveLaunchAppIntentFlags(disallowedFlags)
        assertEquals(android.content.Intent.FLAG_ACTIVITY_NEW_TASK, sanitizedOnlyDisallowed)

        val mixedFlags = LocalHttpServer.resolveLaunchAppIntentFlags(
            disallowedFlags or
                android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or
                android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
        )
        assertEquals(
            android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or
                android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP,
            mixedFlags
        )

        // /launch_app must never be public
        val pairedToken = "sec_launch_token_123"
        assertFalse(LocalHttpServer.isAuthorizedRequest("/launch_app", pairedToken, null))
        assertFalse(LocalHttpServer.isAuthorizedRequest("/launch_app", pairedToken, "wrong"))
        assertTrue(LocalHttpServer.isAuthorizedRequest("/launch_app", pairedToken, pairedToken))
    }
}
