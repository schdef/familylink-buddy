package com.familylink.buddy.child

import com.familylink.buddy.child.data.CommunicationDatabaseHelper
import com.familylink.buddy.child.data.FamilyChatMessage
import com.familylink.buddy.child.data.FamilyMessageEditOutcome
import com.familylink.buddy.child.data.MessageReceiptStatus
import com.familylink.buddy.child.data.WalkieTalkieAudioManager
import com.familylink.buddy.child.service.CommsActivity
import com.familylink.buddy.child.service.LocalHttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Base64

class WalkieTalkieChatLogicTest {

    private lateinit var dbHelper: CommunicationDatabaseHelper

    @Before
    fun setUp() {
        dbHelper = CommunicationDatabaseHelper.createInMemoryForTesting()
        CommunicationDatabaseHelper.setInstanceForTesting(dbHelper)
    }

    @After
    fun tearDown() {
        dbHelper.clearFamilyMessages()
        CommunicationDatabaseHelper.setInstanceForTesting(null)
    }

    @Test
    fun testFamilyMessagesSchemaAndMigrationConstants() {
        assertEquals(4, CommunicationDatabaseHelper.DATABASE_VERSION)
        assertEquals("family_messages", CommunicationDatabaseHelper.TABLE_FAMILY_MESSAGES)
        assertTrue(CommunicationDatabaseHelper.SQL_CREATE_FAMILY_MESSAGES_TABLE.contains("family_messages"))
        assertTrue(CommunicationDatabaseHelper.SQL_CREATE_FAMILY_MESSAGES_TABLE.contains("audio_file TEXT NOT NULL"))
        assertTrue(CommunicationDatabaseHelper.SQL_CREATE_FAMILY_MESSAGES_TABLE.contains("duration_ms INTEGER NOT NULL"))
        assertTrue(CommunicationDatabaseHelper.SQL_CREATE_FAMILY_MESSAGES_TABLE.contains("waveform TEXT NOT NULL"))
        assertTrue(CommunicationDatabaseHelper.SQL_CREATE_FAMILY_MESSAGES_TABLE.contains("edited_at INTEGER"))
        assertTrue(CommunicationDatabaseHelper.SQL_CREATE_FAMILY_MESSAGES_TABLE.contains("reactions_json TEXT NOT NULL DEFAULT '{}'"))
        assertTrue(CommunicationDatabaseHelper.SQL_INDEX_FAMILY_MESSAGES_TIMESTAMP.contains("idx_family_messages_timestamp"))
    }

    @Test
    fun testFamilyMessagesInsertAscendingOrderGetAndDelete() {
        val m1 = FamilyChatMessage(
            id = "m_1",
            sender = "parent",
            type = "text",
            text = "Time for dinner!",
            timestamp = 1734000001000L
        )
        val m3 = FamilyChatMessage(
            id = "m_3",
            sender = "parent",
            type = "voice",
            audioFileName = "m_3.m4a",
            durationMs = 4200L,
            waveform = listOf(10, 45, 80, 30),
            timestamp = 1734000003000L
        )
        val m2 = FamilyChatMessage(
            id = "m_2",
            sender = "child",
            type = "text",
            text = "Coming!",
            timestamp = 1734000002000L
        )

        // Insert out of chronological order
        dbHelper.insertFamilyMessage(m3)
        dbHelper.insertFamilyMessage(m1)
        dbHelper.insertFamilyMessage(m2)

        val ordered = dbHelper.getFamilyMessages(limit = 200)
        assertEquals(listOf("m_1", "m_2", "m_3"), ordered.map { it.id })

        // Limit returns most recent N in ascending order
        val limited = dbHelper.getFamilyMessages(limit = 2)
        assertEquals(listOf("m_2", "m_3"), limited.map { it.id })

        // Lookup by ID
        val found = dbHelper.getFamilyMessageById("m_3")
        assertNotNull(found)
        assertEquals("voice", found?.type)
        assertEquals(4200L, found?.durationMs)
        assertEquals(listOf(10, 45, 80, 30), found?.waveform)
        assertNull(dbHelper.getFamilyMessageById("missing_id"))

        // Delete existing & missing
        assertTrue(dbHelper.deleteFamilyMessage("m_2"))
        assertFalse(dbHelper.deleteFamilyMessage("m_2"))
        assertEquals(listOf("m_1", "m_3"), dbHelper.getFamilyMessages().map { it.id })

        // Clear all
        dbHelper.clearFamilyMessages()
        assertTrue(dbHelper.getFamilyMessages().isEmpty())
    }

    @Test
    fun testSanitizeMessageIdPreventsPathTraversal() {
        assertEquals("msg-123_ABC", FamilyChatMessage.sanitizeMessageId("msg-123_ABC"))
        val traversal = FamilyChatMessage.sanitizeMessageId("../../../etc/passwd")
        assertFalse(traversal.contains(".."))
        assertFalse(traversal.contains("/"))
        assertFalse(traversal.contains("\\"))
        assertTrue(traversal.matches(Regex("^[a-zA-Z0-9_-]+$")))

        val allInvalid = FamilyChatMessage.sanitizeMessageId("///...   ")
        assertTrue(allInvalid.isNotEmpty())
        assertTrue(allInvalid.matches(Regex("^[a-zA-Z0-9_-]+$")))
    }

    @Test
    fun testFamilyChatMessageJsonSerialization() {
        val msg = FamilyChatMessage(
            id = "voice_1",
            sender = "child",
            type = "voice",
            text = "",
            audioFileName = "voice_1.m4a",
            durationMs = 4200L,
            waveform = listOf(12, 35, 110, -5),
            timestamp = 1734000000000L
        )
        val json = msg.toJson()
        assertEquals("voice_1", json.getString("id"))
        assertEquals("child", json.getString("sender"))
        assertEquals("voice", json.getString("type"))
        assertEquals(4200L, json.getLong("durationMs"))
        assertEquals(1734000000000L, json.getLong("timestamp"))
        val wave = json.getJSONArray("waveform")
        assertEquals(4, wave.length())
        assertEquals(12, wave.getInt(0))
        assertEquals(35, wave.getInt(1))
        assertEquals(100, wave.getInt(2))
        assertEquals(0, wave.getInt(3))
    }

    @Test
    fun testLocalHttpServerPayloadSizeGuard() {
        assertFalse(LocalHttpServer.isContentLengthTooLarge("/comms/messages", 1024))
        assertFalse(LocalHttpServer.isContentLengthTooLarge("/comms/messages", LocalHttpServer.MAX_JSON_BODY_BYTES))
        assertTrue(LocalHttpServer.isContentLengthTooLarge("/comms/messages", LocalHttpServer.MAX_JSON_BODY_BYTES + 1))
        // Streaming APK upload is exempt from the JSON 10 MB body limit
        assertFalse(LocalHttpServer.isContentLengthTooLarge("/upload_update", 30 * 1024 * 1024))
    }

    @Test
    fun testValidateAndBuildFamilyMessageTextAndVoice() {
        // Invalid cases
        assertEquals(400, LocalHttpServer.validateAndBuildFamilyMessage(null).httpStatus)
        assertEquals(
            400,
            LocalHttpServer.validateAndBuildFamilyMessage(
                JSONObject().put("sender", "stranger").put("type", "text").put("text", "hi")
            ).httpStatus
        )
        assertEquals(
            400,
            LocalHttpServer.validateAndBuildFamilyMessage(
                JSONObject().put("sender", "parent").put("type", "video").put("text", "hi")
            ).httpStatus
        )
        assertEquals(
            400,
            LocalHttpServer.validateAndBuildFamilyMessage(
                JSONObject().put("sender", "parent").put("type", "text").put("text", "   ")
            ).httpStatus
        )
        assertEquals(
            400,
            LocalHttpServer.validateAndBuildFamilyMessage(
                JSONObject().put("sender", "parent").put("type", "voice").put("audioBase64", "not!valid!base64!")
            ).httpStatus
        )

        // Valid text message
        val validText = LocalHttpServer.validateAndBuildFamilyMessage(
            JSONObject()
                .put("id", "../evil/text_1")
                .put("sender", "parent")
                .put("type", "text")
                .put("text", "  Brush your teeth!  ")
                .put("timestamp", 1734000005000L)
        )
        assertEquals(200, validText.httpStatus)
        assertNotNull(validText.message)
        assertEquals("eviltext_1", validText.message?.id)
        assertEquals("Brush your teeth!", validText.message?.text)
        assertNull(validText.decodedAudioBytes)

        // Valid voice message
        val rawAudio = ByteArray(128) { it.toByte() }
        val encoded = Base64.getEncoder().encodeToString(rawAudio)
        val validVoice = LocalHttpServer.validateAndBuildFamilyMessage(
            JSONObject()
                .put("id", "voice_42")
                .put("sender", "parent")
                .put("type", "voice")
                .put("durationMs", 3500L)
                .put("waveform", JSONArray(listOf(10, 50, 90)))
                .put("audioBase64", encoded)
                .put("timestamp", 1734000006000L)
        )
        assertEquals(200, validVoice.httpStatus)
        assertEquals("voice_42.m4a", validVoice.message?.audioFileName)
        assertEquals(3500L, validVoice.message?.durationMs)
        assertEquals(listOf(10, 50, 90), validVoice.message?.waveform)
        assertEquals(128, validVoice.decodedAudioBytes?.size)

        // Voice audio exceeding 8 MB limit -> 413
        val oversizedAudio = Base64.getEncoder().encodeToString(ByteArray(LocalHttpServer.MAX_VOICE_AUDIO_BYTES + 1))
        val oversizedRes = LocalHttpServer.validateAndBuildFamilyMessage(
            JSONObject()
                .put("id", "huge_voice")
                .put("sender", "parent")
                .put("type", "voice")
                .put("audioBase64", oversizedAudio)
        )
        assertEquals(413, oversizedRes.httpStatus)
    }

    @Test
    fun testValidateDeleteFamilyMessageEnforcesSenderOnly() {
        val parentMsg = FamilyChatMessage(
            id = "p_1",
            sender = "parent",
            type = "text",
            text = "From parent",
            timestamp = 1000L
        )
        val childMsg = FamilyChatMessage(
            id = "c_1",
            sender = "child",
            type = "text",
            text = "From child",
            timestamp = 2000L
        )
        dbHelper.insertFamilyMessage(parentMsg)
        dbHelper.insertFamilyMessage(childMsg)

        // Validation errors
        assertEquals(400, LocalHttpServer.validateDeleteFamilyMessage(dbHelper, "", "parent").httpStatus)
        assertEquals(400, LocalHttpServer.validateDeleteFamilyMessage(dbHelper, "p_1", "unknown").httpStatus)
        assertEquals(404, LocalHttpServer.validateDeleteFamilyMessage(dbHelper, "missing", "parent").httpStatus)

        // Forbidden cross-sender deletion
        val childDeletesParent = LocalHttpServer.validateDeleteFamilyMessage(dbHelper, "p_1", "child")
        assertEquals(403, childDeletesParent.httpStatus)
        assertEquals("Only the sender can delete this message", childDeletesParent.errorMessage)

        val parentDeletesChild = LocalHttpServer.validateDeleteFamilyMessage(dbHelper, "c_1", "parent")
        assertEquals(403, parentDeletesChild.httpStatus)

        // Allowed same-sender deletion
        val parentDeletesOwn = LocalHttpServer.validateDeleteFamilyMessage(dbHelper, "p_1", "parent")
        assertEquals(200, parentDeletesOwn.httpStatus)
        assertEquals("p_1", parentDeletesOwn.existing?.id)

        val childDeletesOwn = LocalHttpServer.validateDeleteFamilyMessage(dbHelper, "c_1", "child")
        assertEquals(200, childDeletesOwn.httpStatus)
        assertEquals("c_1", childDeletesOwn.existing?.id)
    }

    @Test
    fun testAudioManagerPureHelpers() {
        // normalizeAmplitude
        assertEquals(0, WalkieTalkieAudioManager.normalizeAmplitude(-100))
        assertEquals(0, WalkieTalkieAudioManager.normalizeAmplitude(0))
        assertEquals(100, WalkieTalkieAudioManager.normalizeAmplitude(32767))
        assertEquals(100, WalkieTalkieAudioManager.normalizeAmplitude(50000))
        val mid = WalkieTalkieAudioManager.normalizeAmplitude(8192)
        assertTrue(mid in 40..60)

        // resampleWaveform
        assertEquals(List(24) { 0 }, WalkieTalkieAudioManager.resampleWaveform(emptyList(), 24))
        assertEquals(List(24) { 55 }, WalkieTalkieAudioManager.resampleWaveform(listOf(55), 24))

        val upsampled = WalkieTalkieAudioManager.resampleWaveform(listOf(0, 50, 100), 24)
        assertEquals(24, upsampled.size)
        assertEquals(0, upsampled.first())
        assertEquals(100, upsampled.last())
        assertTrue(upsampled.all { it in 0..100 })

        val downsampled = WalkieTalkieAudioManager.resampleWaveform((1..96).toList(), 24)
        assertEquals(24, downsampled.size)
        assertTrue(downsampled.all { it in 0..100 })
        assertTrue(downsampled.first() < downsampled.last())

        // formatDurationMs
        assertEquals("0:00", WalkieTalkieAudioManager.formatDurationMs(-500L))
        assertEquals("0:00", WalkieTalkieAudioManager.formatDurationMs(0L))
        assertEquals("0:04", WalkieTalkieAudioManager.formatDurationMs(4200L))
        assertEquals("1:05", WalkieTalkieAudioManager.formatDurationMs(65000L))
        assertEquals("10:00", WalkieTalkieAudioManager.formatDurationMs(600000L))
    }

    @Test
    fun testFamilyChatMessageEditReactionSerializationAndRoundTrip() {
        val msg = FamilyChatMessage(
            id = "m_edit_1",
            sender = "parent",
            type = "text",
            text = "Edited dinner time",
            timestamp = 1734000000000L,
            editedAt = 1734000050000L,
            reactions = mapOf("child" to "❤️", "parent" to "👍")
        )
        val json = msg.toJson()
        assertEquals(1734000050000L, json.getLong("editedAt"))
        val reactionsJson = json.getJSONObject("reactions")
        assertEquals("❤️", reactionsJson.getString("child"))
        assertEquals("👍", reactionsJson.getString("parent"))

        val roundTrip = FamilyChatMessage.fromJson(json)
        assertEquals(1734000050000L, roundTrip.editedAt)
        assertEquals(mapOf("child" to "❤️", "parent" to "👍"), roundTrip.reactions)
        assertEquals(emptyMap<String, String>(), FamilyChatMessage.parseReactionsJson("not_json"))
    }

    @Test
    fun testEditFamilyMessageEnforcesSenderAndTextOnly() {
        val pText = FamilyChatMessage(
            id = "p_text",
            sender = "parent",
            type = "text",
            text = "Original parent msg",
            timestamp = 1000L
        )
        val cText = FamilyChatMessage(
            id = "c_text",
            sender = "child",
            type = "text",
            text = "Original child msg",
            timestamp = 2000L
        )
        val cVoice = FamilyChatMessage(
            id = "c_voice",
            sender = "child",
            type = "voice",
            audioFileName = "c_voice.m4a",
            durationMs = 2000L,
            timestamp = 3000L
        )
        dbHelper.insertFamilyMessage(pText)
        dbHelper.insertFamilyMessage(cText)
        dbHelper.insertFamilyMessage(cVoice)

        // Forbidden cross-sender edit
        assertEquals(
            FamilyMessageEditOutcome.Forbidden,
            dbHelper.editFamilyMessageWithOutcome("p_text", "child", "Hacked", 5000L)
        )
        assertNull(dbHelper.editFamilyMessage("p_text", "child", "Hacked", 5000L))

        // Voice message cannot be edited
        assertEquals(
            FamilyMessageEditOutcome.NotTextMessage,
            dbHelper.editFamilyMessageWithOutcome("c_voice", "child", "Transcript", 5000L)
        )

        // Missing ID & blank input
        assertEquals(
            FamilyMessageEditOutcome.NotFound,
            dbHelper.editFamilyMessageWithOutcome("missing", "child", "Hello", 5000L)
        )
        assertEquals(
            FamilyMessageEditOutcome.InvalidInput,
            dbHelper.editFamilyMessageWithOutcome("c_text", "child", "   ", 5000L)
        )

        // Valid same-sender text edit
        val edited = dbHelper.editFamilyMessage("c_text", "child", "Updated child msg", 5555L)
        assertNotNull(edited)
        assertEquals("Updated child msg", edited?.text)
        assertEquals(5555L, edited?.editedAt)
        assertEquals("Updated child msg", dbHelper.getFamilyMessageById("c_text")?.text)
    }

    @Test
    fun testToggleReactionsUnreadCursorsAndLatestSender() {
        val p1 = FamilyChatMessage(id = "p1", sender = "parent", type = "text", text = "Hi", timestamp = 1000L)
        val c1 = FamilyChatMessage(id = "c1", sender = "child", type = "text", text = "Hey", timestamp = 2000L)
        val p2 = FamilyChatMessage(id = "p2", sender = "parent", type = "text", text = "Ready?", timestamp = 3000L)
        val c2 = FamilyChatMessage(id = "c2", sender = "child", type = "voice", audioFileName = "c2.m4a", durationMs = 3100L, timestamp = 4000L)
        dbHelper.insertFamilyMessage(p1)
        dbHelper.insertFamilyMessage(c1)
        dbHelper.insertFamilyMessage(p2)
        dbHelper.insertFamilyMessage(c2)

        // Reactions: add, replace, toggle-off same, clear with blank
        val r1 = dbHelper.toggleFamilyMessageReaction("p1", "child", "❤️")
        assertEquals(mapOf("child" to "❤️"), r1?.reactions)
        val r2 = dbHelper.toggleFamilyMessageReaction("p1", "parent", "👍")
        assertEquals(mapOf("child" to "❤️", "parent" to "👍"), r2?.reactions)
        val r3 = dbHelper.toggleFamilyMessageReaction("p1", "child", "😂")
        assertEquals(mapOf("child" to "😂", "parent" to "👍"), r3?.reactions)
        val r4 = dbHelper.toggleFamilyMessageReaction("p1", "child", "😂")
        assertEquals(mapOf("parent" to "👍"), r4?.reactions)
        val r5 = dbHelper.toggleFamilyMessageReaction("p1", "parent", "")
        assertTrue(r5?.reactions?.isEmpty() == true)

        // Unread counts start with all opposite-sender messages unread
        assertEquals(2, dbHelper.getUnreadCountForViewer("child"))
        assertEquals(2, dbHelper.getUnreadCountForViewer("parent"))

        dbHelper.markFamilyMessagesRead("child", 1500L)
        assertEquals(1500L, dbHelper.getLastReadTimestamp("child"))
        assertEquals(1, dbHelper.getUnreadCountForViewer("child"))

        dbHelper.markFamilyMessagesRead("child", 3000L)
        assertEquals(0, dbHelper.getUnreadCountForViewer("child"))

        dbHelper.markFamilyMessagesRead("parent", 4000L)
        assertEquals(0, dbHelper.getUnreadCountForViewer("parent"))

        // Latest message from sender
        val latestChild = dbHelper.getLatestMessageFromSender("child")
        assertEquals("c2", latestChild?.id)
        val latestParent = dbHelper.getLatestMessageFromSender("parent")
        assertEquals("p2", latestParent?.id)
    }

    @Test
    fun testEditReactReadAndStatusSummaryEndpointValidators() {
        val pMsg = FamilyChatMessage(id = "p_10", sender = "parent", type = "text", text = "Hello", timestamp = 1000L)
        val cMsg = FamilyChatMessage(id = "c_10", sender = "child", type = "text", text = "Hi!", timestamp = 2000L)
        val cVoice = FamilyChatMessage(id = "c_11", sender = "child", type = "voice", audioFileName = "c_11.m4a", durationMs = 1500L, timestamp = 3000L)
        dbHelper.insertFamilyMessage(pMsg)
        dbHelper.insertFamilyMessage(cMsg)
        dbHelper.insertFamilyMessage(cVoice)

        // Edit endpoint validation
        assertEquals(
            403,
            LocalHttpServer.validateAndEditFamilyMessage(
                dbHelper,
                JSONObject().put("id", "c_10").put("requester", "parent").put("text", "Nope")
            ).httpStatus
        )
        assertEquals(
            400,
            LocalHttpServer.validateAndEditFamilyMessage(
                dbHelper,
                JSONObject().put("id", "c_11").put("requester", "child").put("text", "Cannot edit voice")
            ).httpStatus
        )
        assertEquals(
            404,
            LocalHttpServer.validateAndEditFamilyMessage(
                dbHelper,
                JSONObject().put("id", "missing").put("requester", "parent").put("text", "Hi")
            ).httpStatus
        )
        val editOk = LocalHttpServer.validateAndEditFamilyMessage(
            dbHelper,
            JSONObject().put("id", "p_10").put("requester", "parent").put("text", "Hello there!"),
            editedAt = 9999L
        )
        assertEquals(200, editOk.httpStatus)
        assertEquals("Hello there!", editOk.updatedMessage?.text)
        assertEquals(9999L, editOk.updatedMessage?.editedAt)

        // React endpoint validation
        assertEquals(
            400,
            LocalHttpServer.validateAndToggleFamilyReaction(
                dbHelper,
                JSONObject().put("id", "c_10").put("reactor", "stranger").put("emoji", "❤️")
            ).httpStatus
        )
        val reactOk = LocalHttpServer.validateAndToggleFamilyReaction(
            dbHelper,
            JSONObject().put("id", "c_10").put("reactor", "parent").put("emoji", "❤️")
        )
        assertEquals(200, reactOk.httpStatus)
        assertEquals(mapOf("parent" to "❤️"), reactOk.updatedMessage?.reactions)

        // Status / volume_report summary helper before read
        val statusJson = JSONObject()
        LocalHttpServer.appendChatSummaryToStatusJson(statusJson, dbHelper)
        assertEquals(2, statusJson.getInt("unreadChatCount"))
        assertEquals("c_11", statusJson.getString("latestChildChatId"))
        assertEquals("voice", statusJson.getString("latestChildChatType"))
        assertEquals(1500L, statusJson.getLong("latestChildChatDurationMs"))
        assertEquals(3000L, statusJson.getLong("latestChildChatTimestamp"))

        // GET /comms/messages includes unreadCount
        val listBeforeRead = LocalHttpServer.buildFamilyMessagesListResponse(dbHelper, 200, "parent")
        assertEquals(2, listBeforeRead.getInt("unreadCount"))

        // POST /comms/messages/read
        assertEquals(
            400,
            LocalHttpServer.validateAndMarkFamilyMessagesRead(
                dbHelper,
                JSONObject().put("viewer", "invalid")
            ).httpStatus
        )
        val readOk = LocalHttpServer.validateAndMarkFamilyMessagesRead(
            dbHelper,
            JSONObject().put("viewer", "parent").put("timestamp", 3000L)
        )
        assertEquals(200, readOk.httpStatus)
        assertEquals(0, readOk.unreadCount)

        val statusAfterRead = JSONObject()
        LocalHttpServer.appendChatSummaryToStatusJson(statusAfterRead, dbHelper)
        assertEquals(0, statusAfterRead.getInt("unreadChatCount"))
    }

    @Test
    fun testClockSkewSafeMonotonicInsertAndReadAnchoring() {
        // 1. Child sends at serverNow=10_000L; parent sends with skewed behind clock (1_000L)
        val c1 = dbHelper.insertFamilyMessageMonotonic(
            FamilyChatMessage(id = "c_skew_1", sender = "child", type = "text", text = "Hi Mom", timestamp = 10_000L),
            serverNowMs = 10_000L
        )
        assertEquals(10_000L, c1.timestamp)

        // Parent's behind-clock message is normalized monotonically above 10_000L
        val p1 = dbHelper.insertFamilyMessageMonotonic(
            FamilyChatMessage(id = "p_skew_1", sender = "parent", type = "text", text = "Hi Kid", timestamp = 1_000L),
            serverNowMs = 9_500L
        )
        assertEquals(10_001L, p1.timestamp)
        assertEquals(1, dbHelper.getUnreadCountForViewer("child"))

        // Idempotent retry keeps existing timestamp
        val p1Retry = dbHelper.insertFamilyMessageMonotonic(
            FamilyChatMessage(id = "p_skew_1", sender = "parent", type = "text", text = "Hi Kid", timestamp = 1_000L),
            serverNowMs = 20_000L
        )
        assertEquals(10_001L, p1Retry.timestamp)

        // 2. Parent marks read with a wildly future-skewed clock (99_999_999L)
        val readResult = LocalHttpServer.validateAndMarkFamilyMessagesRead(
            dbHelper,
            JSONObject().put("viewer", "parent").put("timestamp", 99_999_999L)
        )
        assertEquals(200, readResult.httpStatus)
        // Clamped strictly to latest child message timestamp (10_000L)
        assertEquals(10_000L, readResult.timestamp)
        assertEquals(0, readResult.unreadCount)

        // Subsequent child message at 10_002L is NOT swallowed by future read cursor
        val c2 = dbHelper.insertFamilyMessageMonotonic(
            FamilyChatMessage(id = "c_skew_2", sender = "child", type = "text", text = "Are you there?", timestamp = 10_002L),
            serverNowMs = 10_002L
        )
        assertEquals(10_002L, c2.timestamp)
        assertEquals(1, dbHelper.getUnreadCountForViewer("parent"))

        // 3. Child read anchoring clamps to max stored parent message timestamp (10_001L)
        assertEquals(
            10_001L,
            CommsActivity.computeAnchoredChildReadTimestamp(dbHelper, latestTimestamp = 99_999_999L)
        )
        dbHelper.clearFamilyMessages()
        assertEquals(
            0L,
            CommsActivity.computeAnchoredChildReadTimestamp(dbHelper, latestTimestamp = 99_999_999L)
        )
    }

    @Test
    fun testComputeReceiptStatusAndMonotonicDeliveryCursors() {
        assertEquals(
            MessageReceiptStatus.SENT,
            CommunicationDatabaseHelper.computeReceiptStatus(1000L, lastDeliveredTs = 0L, lastReadTs = 0L)
        )
        assertEquals(
            MessageReceiptStatus.SENT,
            CommunicationDatabaseHelper.computeReceiptStatus(1000L, lastDeliveredTs = 999L, lastReadTs = 500L)
        )
        assertEquals(
            MessageReceiptStatus.DELIVERED,
            CommunicationDatabaseHelper.computeReceiptStatus(1000L, lastDeliveredTs = 1000L, lastReadTs = 999L)
        )
        assertEquals(
            MessageReceiptStatus.READ,
            CommunicationDatabaseHelper.computeReceiptStatus(1000L, lastDeliveredTs = 1000L, lastReadTs = 1000L)
        )
        assertEquals(
            MessageReceiptStatus.READ,
            CommunicationDatabaseHelper.computeReceiptStatus(900L, lastDeliveredTs = 0L, lastReadTs = 1000L)
        )

        // Monotonic delivery cursor never moves backward
        assertEquals(5000L, dbHelper.markFamilyMessagesDelivered("parent", 5000L))
        assertEquals(5000L, dbHelper.markFamilyMessagesDelivered("parent", 3000L))
        assertEquals(5000L, dbHelper.getLastDeliveredTimestamp("parent"))
        assertEquals(7500L, dbHelper.markFamilyMessagesDelivered("parent", 7500L))
        assertEquals(7500L, dbHelper.getLastDeliveredTimestamp("parent"))

        // Invalid viewer is ignored safely
        assertEquals(0L, dbHelper.markFamilyMessagesDelivered("stranger", 9000L))
        assertEquals(0L, dbHelper.getLastDeliveredTimestamp("stranger"))

        // markFamilyMessagesRead advances delivered cursor to at least readTs
        dbHelper.markFamilyMessagesRead("child", 8200L)
        assertEquals(8200L, dbHelper.getLastReadTimestamp("child"))
        assertEquals(8200L, dbHelper.getLastDeliveredTimestamp("child"))

        // clearFamilyMessages resets both read & delivered cursors
        dbHelper.clearFamilyMessages()
        assertEquals(0L, dbHelper.getLastDeliveredTimestamp("parent"))
        assertEquals(0L, dbHelper.getLastDeliveredTimestamp("child"))
        assertEquals(0L, dbHelper.getLastReadTimestamp("child"))

        // clearAll also resets cursors
        dbHelper.markFamilyMessagesDelivered("parent", 4200L)
        dbHelper.markFamilyMessagesRead("parent", 4100L)
        dbHelper.clearAll()
        assertEquals(0L, dbHelper.getLastDeliveredTimestamp("parent"))
        assertEquals(0L, dbHelper.getLastReadTimestamp("parent"))
    }

    @Test
    fun testGetRecentUnreadMessagesForViewerOrderingAndLimit() {
        for (i in 1..8) {
            dbHelper.insertFamilyMessage(
                FamilyChatMessage(
                    id = "p_$i",
                    sender = "parent",
                    type = "text",
                    text = "Msg $i",
                    timestamp = i * 1000L
                )
            )
        }
        // Child message should never appear in child's unread incoming list
        dbHelper.insertFamilyMessage(
            FamilyChatMessage(id = "c_1", sender = "child", type = "text", text = "Self", timestamp = 9000L)
        )
        // Mark first message read
        dbHelper.markFamilyMessagesRead("child", 1000L)

        val recent = dbHelper.getRecentUnreadMessagesForViewer("child", limit = 6)
        assertEquals(6, recent.size)
        // Oldest -> newest among the 6 most recent unread (p_3 .. p_8)
        assertEquals(listOf("p_3", "p_4", "p_5", "p_6", "p_7", "p_8"), recent.map { it.id })
        assertTrue(dbHelper.getRecentUnreadMessagesForViewer("invalid", limit = 6).isEmpty())
    }

    @Test
    fun testDeliveryValidationAndMessagesListExposeAllFourCursors() {
        dbHelper.insertFamilyMessage(
            FamilyChatMessage(id = "c_d1", sender = "child", type = "text", text = "Hi", timestamp = 10_000L)
        )
        dbHelper.insertFamilyMessage(
            FamilyChatMessage(id = "p_d1", sender = "parent", type = "text", text = "Hey", timestamp = 11_000L)
        )

        // Invalid viewer rejected with 400
        assertEquals(
            400,
            LocalHttpServer.validateAndMarkFamilyMessagesDelivered(
                dbHelper,
                JSONObject().put("viewer", "invalid")
            ).httpStatus
        )

        // Delivered timestamp clamped to maxOppositeTs (10_000L for parent viewer)
        val deliveredOk = LocalHttpServer.validateAndMarkFamilyMessagesDelivered(
            dbHelper,
            JSONObject().put("viewer", "parent").put("timestamp", 99_999_999L)
        )
        assertEquals(200, deliveredOk.httpStatus)
        assertEquals(10_000L, deliveredOk.lastDeliveredTs)
        assertEquals(0L, deliveredOk.lastReadTs)

        // Child marks read at 11_000L -> child delivered also becomes 11_000L
        val readChild = LocalHttpServer.validateAndMarkFamilyMessagesRead(
            dbHelper,
            JSONObject().put("viewer", "child").put("timestamp", 11_000L)
        )
        assertEquals(200, readChild.httpStatus)
        assertEquals(11_000L, readChild.lastDeliveredTs)

        // GET /comms/messages?viewer=parent auto-advances parent delivered & includes all 4 cursors
        dbHelper.insertFamilyMessage(
            FamilyChatMessage(id = "c_d2", sender = "child", type = "text", text = "Ping", timestamp = 12_000L)
        )
        val listJson = LocalHttpServer.buildFamilyMessagesListResponse(dbHelper, 50, "parent")
        assertEquals("success", listJson.getString("status"))
        assertEquals(12_000L, listJson.getLong("parentLastDeliveredTs"))
        assertEquals(0L, listJson.getLong("parentLastReadTs"))
        assertEquals(11_000L, listJson.getLong("childLastDeliveredTs"))
        assertEquals(11_000L, listJson.getLong("childLastReadTs"))
    }
}
