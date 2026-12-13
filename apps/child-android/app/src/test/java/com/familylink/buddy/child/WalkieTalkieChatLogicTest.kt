package com.familylink.buddy.child

import com.familylink.buddy.child.data.CommunicationDatabaseHelper
import com.familylink.buddy.child.data.FamilyChatMessage
import com.familylink.buddy.child.data.WalkieTalkieAudioManager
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
        assertEquals(3, CommunicationDatabaseHelper.DATABASE_VERSION)
        assertEquals("family_messages", CommunicationDatabaseHelper.TABLE_FAMILY_MESSAGES)
        assertTrue(CommunicationDatabaseHelper.SQL_CREATE_FAMILY_MESSAGES_TABLE.contains("family_messages"))
        assertTrue(CommunicationDatabaseHelper.SQL_CREATE_FAMILY_MESSAGES_TABLE.contains("audio_file TEXT NOT NULL"))
        assertTrue(CommunicationDatabaseHelper.SQL_CREATE_FAMILY_MESSAGES_TABLE.contains("duration_ms INTEGER NOT NULL"))
        assertTrue(CommunicationDatabaseHelper.SQL_CREATE_FAMILY_MESSAGES_TABLE.contains("waveform TEXT NOT NULL"))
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
}
