package com.familylink.buddy.child

import com.familylink.buddy.child.data.CommunicationDatabaseHelper
import com.familylink.buddy.child.data.FamilyChatMessage
import com.familylink.buddy.child.service.CommsActivity
import com.familylink.buddy.child.service.LocalHttpServer
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ChatRetentionAndScrollTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var dbHelper: CommunicationDatabaseHelper
    private val oneDayMs = 24L * 60L * 60L * 1000L
    private val nowMs = 1_800_000_000_000L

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
    fun testRetentionConstants() {
        assertEquals(30, CommunicationDatabaseHelper.FAMILY_CHAT_RETENTION_DAYS)
        assertEquals(30L * oneDayMs, CommunicationDatabaseHelper.FAMILY_CHAT_RETENTION_MS)
    }

    @Test
    fun testPruneOldFamilyMessagesKeepsBoundaryAndRemovesStrictlyOlder() {
        val cutoff = nowMs - CommunicationDatabaseHelper.FAMILY_CHAT_RETENTION_MS

        val expiredTextWithReactions = FamilyChatMessage(
            id = "expired_text",
            sender = "parent",
            type = "text",
            text = "Old message",
            timestamp = cutoff - 1L,
            reactions = mapOf("child" to "❤️")
        )
        val expiredVoice = FamilyChatMessage(
            id = "expired_voice",
            sender = "child",
            type = "voice",
            audioFileName = "expired_voice.m4a",
            durationMs = 2500L,
            timestamp = cutoff - oneDayMs
        )
        val boundaryMsg = FamilyChatMessage(
            id = "boundary_30d",
            sender = "parent",
            type = "text",
            text = "Exactly 30 days old",
            timestamp = cutoff
        )
        val recentMsg = FamilyChatMessage(
            id = "recent_1d",
            sender = "child",
            type = "text",
            text = "Yesterday",
            timestamp = nowMs - oneDayMs
        )

        dbHelper.insertFamilyMessage(expiredTextWithReactions)
        dbHelper.insertFamilyMessage(expiredVoice)
        dbHelper.insertFamilyMessage(boundaryMsg)
        dbHelper.insertFamilyMessage(recentMsg)

        val prunedCount = dbHelper.pruneOldFamilyMessages(nowMs = nowMs, audioDirectory = null)
        assertEquals(2, prunedCount)

        val remainingIds = dbHelper.getFamilyMessages(limit = 50).map { it.id }
        assertEquals(listOf("boundary_30d", "recent_1d"), remainingIds)
        assertNull(dbHelper.getFamilyMessageById("expired_text"))
        assertNull(dbHelper.getFamilyMessageById("expired_voice"))
        assertNotNull(dbHelper.getFamilyMessageById("boundary_30d"))
        assertNotNull(dbHelper.getFamilyMessageById("recent_1d"))
    }

    @Test
    fun testPruneOldFamilyMessagesAudioCleanupOrphansAndTraversalSafety() {
        val rootDir = tempFolder.newFolder("chat_root")
        val audioDir = File(rootDir, "walkie_talkie_audio").apply { mkdirs() }
        val outsideFile = File(rootDir, "outside.m4a").apply { writeBytes(byteArrayOf(1, 2, 3)) }

        val cutoff = nowMs - CommunicationDatabaseHelper.FAMILY_CHAT_RETENTION_MS

        // Expired voice with explicit audioFileName
        val expiredVoiceFile = File(audioDir, "old_explicit.m4a").apply {
            writeBytes(byteArrayOf(10, 20))
            setLastModified(nowMs) // recent mtime must still be deleted because DB row expired
        }
        // Expired voice with blank audioFileName -> fallback "<sanitizedId>.m4a"
        val expiredFallbackFile = File(audioDir, "old_fallback.m4a").apply {
            writeBytes(byteArrayOf(30, 40))
            setLastModified(nowMs)
        }
        // Active voice file must survive
        val activeVoiceFile = File(audioDir, "active_clip.m4a").apply {
            writeBytes(byteArrayOf(50, 60))
            setLastModified(cutoff - 10 * oneDayMs) // old mtime must survive because row is active
        }
        // Shared file referenced by both expired and active rows must survive
        val sharedFile = File(audioDir, "shared_clip.m4a").apply {
            writeBytes(byteArrayOf(70, 80))
            setLastModified(cutoff - 10 * oneDayMs)
        }
        // Unreferenced orphan older than cutoff -> deleted
        val agedOrphan = File(audioDir, "orphan_old.m4a").apply {
            writeBytes(byteArrayOf(1))
            setLastModified(cutoff - 1000L)
        }
        // Unreferenced orphan newer than or equal to cutoff -> preserved
        val recentOrphan = File(audioDir, "orphan_recent.m4a").apply {
            writeBytes(byteArrayOf(2))
            setLastModified(cutoff)
        }
        // Non-.m4a file older than cutoff -> preserved
        val nonAudioOld = File(audioDir, "notes.txt").apply {
            writeText("keep me")
            setLastModified(cutoff - 10 * oneDayMs)
        }

        dbHelper.insertFamilyMessage(
            FamilyChatMessage(
                id = "m_old_explicit",
                sender = "parent",
                type = "voice",
                audioFileName = "old_explicit.m4a",
                timestamp = cutoff - 5000L
            )
        )
        dbHelper.insertFamilyMessage(
            FamilyChatMessage(
                id = "m_old_fallback",
                sender = "child",
                type = "voice",
                audioFileName = "",
                timestamp = cutoff - 4000L
            )
        )
        // Update fallback file name to match sanitized id "m_old_fallback.m4a"
        val realFallbackFile = File(audioDir, "m_old_fallback.m4a").apply {
            writeBytes(byteArrayOf(9, 9))
            setLastModified(nowMs)
        }
        dbHelper.insertFamilyMessage(
            FamilyChatMessage(
                id = "m_old_traversal",
                sender = "parent",
                type = "voice",
                audioFileName = "../outside.m4a",
                timestamp = cutoff - 3000L
            )
        )
        dbHelper.insertFamilyMessage(
            FamilyChatMessage(
                id = "m_old_shared",
                sender = "parent",
                type = "voice",
                audioFileName = "shared_clip.m4a",
                timestamp = cutoff - 2000L
            )
        )
        dbHelper.insertFamilyMessage(
            FamilyChatMessage(
                id = "m_active",
                sender = "child",
                type = "voice",
                audioFileName = "active_clip.m4a",
                timestamp = nowMs - 1000L
            )
        )
        dbHelper.insertFamilyMessage(
            FamilyChatMessage(
                id = "m_active_shared",
                sender = "child",
                type = "voice",
                audioFileName = "shared_clip.m4a",
                timestamp = nowMs - 500L
            )
        )

        val prunedRows = dbHelper.pruneOldFamilyMessages(nowMs = nowMs, audioDirectory = audioDir)
        // Only DB/in-memory rows are counted, not orphan file deletions
        assertEquals(4, prunedRows)

        assertFalse("Expired explicit audio must be deleted", expiredVoiceFile.exists())
        assertFalse("Expired fallback audio must be deleted", realFallbackFile.exists())
        assertTrue("Unreferenced recent file unrelated to fallback must stay", expiredFallbackFile.exists())
        assertTrue("Active voice file must survive", activeVoiceFile.exists())
        assertTrue("File still referenced by active row must survive", sharedFile.exists())
        assertFalse("Aged orphan .m4a must be deleted", agedOrphan.exists())
        assertTrue("Recent/boundary orphan .m4a must survive", recentOrphan.exists())
        assertTrue("Non-.m4a file must survive", nonAudioOld.exists())
        assertTrue("Path traversal target outside audioDir must never be deleted", outsideFile.exists())
    }

    @Test
    fun testPruneOldFamilyMessagesDaysClampsToMinimumOneDay() {
        val expiredOver1Day = FamilyChatMessage(
            id = "old_25h",
            sender = "parent",
            type = "text",
            text = "25 hours ago",
            timestamp = nowMs - (25L * 60L * 60L * 1000L)
        )
        val within1Day = FamilyChatMessage(
            id = "recent_2h",
            sender = "child",
            type = "text",
            text = "2 hours ago",
            timestamp = nowMs - (2L * 60L * 60L * 1000L)
        )
        dbHelper.insertFamilyMessage(expiredOver1Day)
        dbHelper.insertFamilyMessage(within1Day)

        val pruned = dbHelper.pruneOldFamilyMessages(days = 0, nowMs = nowMs, audioDirectory = null)
        assertEquals(1, pruned)
        assertEquals(listOf("recent_2h"), dbHelper.getFamilyMessages().map { it.id })
    }

    @Test
    fun testPruneEmitsFlowOnlyWhenRowsAreDeleted() = runBlocking {
        dbHelper.insertFamilyMessage(
            FamilyChatMessage(id = "fresh", sender = "parent", type = "text", text = "Hi", timestamp = nowMs)
        )

        val emissions = mutableListOf<Unit>()
        val collectJob = launch(start = CoroutineStart.UNDISPATCHED) {
            dbHelper.familyMessagesUpdatedFlow.collect { emissions.add(Unit) }
        }
        try {
            // Nothing to prune -> no emission
            assertEquals(0, dbHelper.pruneOldFamilyMessages(nowMs = nowMs, audioDirectory = null))
            yield()
            assertEquals(0, emissions.size)

            // Insert expired message & prune -> emits once for the prune
            val expiredTs = nowMs - CommunicationDatabaseHelper.FAMILY_CHAT_RETENTION_MS - 10L
            dbHelper.insertFamilyMessage(
                FamilyChatMessage(id = "stale", sender = "child", type = "text", text = "Old", timestamp = expiredTs)
            )
            yield()
            val countAfterInsert = emissions.size
            assertEquals(1, dbHelper.pruneOldFamilyMessages(nowMs = nowMs, audioDirectory = null))
            yield()
            assertEquals(countAfterInsert + 1, emissions.size)
        } finally {
            collectJob.cancel()
        }
    }

    @Test
    fun testBuildFamilyMessagesListResponsePrunesBeforeQueryAndUpdatesUnreadCount() {
        val expiredTs = nowMs - CommunicationDatabaseHelper.FAMILY_CHAT_RETENTION_MS - 1000L
        val recentTs = nowMs - 1000L

        dbHelper.insertFamilyMessage(
            FamilyChatMessage(id = "old_child", sender = "child", type = "text", text = "Old", timestamp = expiredTs)
        )
        dbHelper.insertFamilyMessage(
            FamilyChatMessage(id = "new_child", sender = "child", type = "text", text = "New", timestamp = recentTs)
        )

        // Without pruning (legacy unit test compatibility), both remain
        val unpruned = LocalHttpServer.buildFamilyMessagesListResponse(
            dbHelper = dbHelper,
            limit = 50,
            viewerParam = "parent",
            pruneBeforeQuery = false,
            nowMs = nowMs
        )
        assertEquals(2, unpruned.getJSONArray("messages").length())
        assertEquals(2, unpruned.getInt("unreadCount"))

        // With pruning enabled, expired message is removed and unreadCount is accurate
        val pruned = LocalHttpServer.buildFamilyMessagesListResponse(
            dbHelper = dbHelper,
            limit = 50,
            viewerParam = "parent",
            pruneBeforeQuery = true,
            nowMs = nowMs
        )
        val messages = pruned.getJSONArray("messages")
        assertEquals(1, messages.length())
        assertEquals("new_child", messages.getJSONObject(0).getString("id"))
        assertEquals(1, pruned.getInt("unreadCount"))
    }

    @Test
    fun testReverseChatOrderAndScrollTriggerHelpers() {
        val m1 = FamilyChatMessage(id = "m1", sender = "parent", type = "text", text = "1", timestamp = 1000L)
        val m2 = FamilyChatMessage(id = "m2", sender = "child", type = "text", text = "2", timestamp = 2000L)
        val m3 = FamilyChatMessage(id = "m3", sender = "parent", type = "text", text = "3", timestamp = 3000L)

        assertTrue(CommsActivity.orderMessagesForReverseChat(emptyList()).isEmpty())
        assertEquals(listOf("m3", "m2", "m1"), CommsActivity.orderMessagesForReverseChat(listOf(m1, m2, m3)).map { it.id })

        // Empty list never scrolls
        assertFalse(CommsActivity.shouldScrollToNewestOnUpdate(previousNewestId = null, previousCount = 0, currentMessages = emptyList()))
        assertFalse(CommsActivity.shouldScrollToNewestOnUpdate(previousNewestId = "m1", previousCount = 1, currentMessages = emptyList()))

        // Initial load never animates (already anchored at index 0)
        assertFalse(CommsActivity.shouldScrollToNewestOnUpdate(previousNewestId = null, previousCount = 0, currentMessages = listOf(m1, m2)))

        // Growth scrolls
        assertTrue(CommsActivity.shouldScrollToNewestOnUpdate(previousNewestId = "m1", previousCount = 1, currentMessages = listOf(m1, m2)))

        // Simultaneous prune + new message (equal count, different newest ID) scrolls
        assertTrue(CommsActivity.shouldScrollToNewestOnUpdate(previousNewestId = "m2", previousCount = 2, currentMessages = listOf(m2, m3)))

        // No-op refresh or pruning older message while newest stays the same does not scroll
        assertFalse(CommsActivity.shouldScrollToNewestOnUpdate(previousNewestId = "m2", previousCount = 2, currentMessages = listOf(m1, m2)))
        assertFalse(CommsActivity.shouldScrollToNewestOnUpdate(previousNewestId = "m2", previousCount = 2, currentMessages = listOf(m2)))
    }

    @Test
    fun testFormatDateSeparatorLabelAndBoundaries() {
        val zone = java.time.ZoneId.of("Europe/Berlin")
        fun epochAt(y: Int, m: Int, d: Int, h: Int, min: Int): Long =
            java.time.LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()

        val dec24 = epochAt(2026, 12, 24, 18, 0)
        val dec25 = epochAt(2026, 12, 25, 10, 30)
        val dec26 = epochAt(2026, 12, 26, 9, 15)
        val nowDec26 = epochAt(2026, 12, 26, 22, 0)

        // EN
        assertEquals(
            "Today",
            CommsActivity.formatDateSeparatorLabel(dec26, nowDec26, "Today", "Yesterday", java.util.Locale.ENGLISH, zone)
        )
        assertEquals(
            "Yesterday",
            CommsActivity.formatDateSeparatorLabel(dec25, nowDec26, "Today", "Yesterday", java.util.Locale.ENGLISH, zone)
        )
        assertEquals(
            "Dec 24, 2026",
            CommsActivity.formatDateSeparatorLabel(dec24, nowDec26, "Today", "Yesterday", java.util.Locale.ENGLISH, zone)
        )

        // DE
        assertEquals(
            "Heute",
            CommsActivity.formatDateSeparatorLabel(dec26, nowDec26, "Heute", "Gestern", java.util.Locale.GERMAN, zone)
        )
        assertEquals(
            "Gestern",
            CommsActivity.formatDateSeparatorLabel(dec25, nowDec26, "Heute", "Gestern", java.util.Locale.GERMAN, zone)
        )
        assertEquals(
            "24.12.2026",
            CommsActivity.formatDateSeparatorLabel(dec24, nowDec26, "Heute", "Gestern", java.util.Locale.GERMAN, zone)
        )

        // Year boundary: 2026-12-31 23:55 vs 2027-01-01 00:05 (10 min apart across midnight -> Yesterday)
        val dec31Late = epochAt(2026, 12, 31, 23, 55)
        val jan1Early = epochAt(2027, 1, 1, 0, 5)
        assertEquals(
            "Yesterday",
            CommsActivity.formatDateSeparatorLabel(dec31Late, jan1Early, "Today", "Yesterday", java.util.Locale.ENGLISH, zone)
        )
        assertEquals(
            "Gestern",
            CommsActivity.formatDateSeparatorLabel(dec31Late, jan1Early, "Heute", "Gestern", java.util.Locale.GERMAN, zone)
        )

        // Dynamic progression across days
        val jan2 = epochAt(2027, 1, 2, 12, 0)
        assertEquals(
            "Today",
            CommsActivity.formatDateSeparatorLabel(dec31Late, dec31Late, "Today", "Yesterday", java.util.Locale.ENGLISH, zone)
        )
        assertEquals(
            "Yesterday",
            CommsActivity.formatDateSeparatorLabel(dec31Late, jan1Early, "Today", "Yesterday", java.util.Locale.ENGLISH, zone)
        )
        assertEquals(
            "Dec 31, 2026",
            CommsActivity.formatDateSeparatorLabel(dec31Late, jan2, "Today", "Yesterday", java.util.Locale.ENGLISH, zone)
        )
    }

    @Test
    fun testBuildReversedChatTimelineOrderAndKeys() {
        val zone = java.time.ZoneId.of("Europe/Berlin")
        fun epochAt(y: Int, m: Int, d: Int, h: Int, min: Int): Long =
            java.time.LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()

        val now = epochAt(2026, 12, 26, 20, 0)

        assertTrue(
            CommsActivity.buildReversedChatTimeline(emptyList(), now, "Today", "Yesterday", java.util.Locale.ENGLISH, zone).isEmpty()
        )

        val m1 = FamilyChatMessage(id = "m1", sender = "parent", type = "text", text = "1", timestamp = epochAt(2026, 12, 24, 10, 0))
        val m2 = FamilyChatMessage(id = "m2", sender = "child", type = "text", text = "2", timestamp = epochAt(2026, 12, 24, 14, 0))
        val m3 = FamilyChatMessage(id = "m3", sender = "parent", type = "text", text = "3", timestamp = epochAt(2026, 12, 25, 11, 0))
        val m4 = FamilyChatMessage(id = "m4", sender = "child", type = "text", text = "4", timestamp = epochAt(2026, 12, 26, 9, 0))

        val single = CommsActivity.buildReversedChatTimeline(listOf(m4), now, "Today", "Yesterday", java.util.Locale.ENGLISH, zone)
        assertEquals(listOf("msg_m4", "date_2026-12-26"), single.map { it.stableKey })

        val multi = CommsActivity.buildReversedChatTimeline(listOf(m1, m2, m3, m4), now, "Today", "Yesterday", java.util.Locale.ENGLISH, zone)
        assertEquals(
            listOf(
                "msg_m4",
                "date_2026-12-26",
                "msg_m3",
                "date_2026-12-25",
                "msg_m2",
                "msg_m1",
                "date_2026-12-24"
            ),
            multi.map { it.stableKey }
        )
        assertEquals("Today", (multi[1] as com.familylink.buddy.child.service.ChatTimelineItem.DateHeader).label)
        assertEquals("Yesterday", (multi[3] as com.familylink.buddy.child.service.ChatTimelineItem.DateHeader).label)
        assertEquals("Dec 24, 2026", (multi[6] as com.familylink.buddy.child.service.ChatTimelineItem.DateHeader).label)
        // All stable keys must be unique
        assertEquals(multi.size, multi.map { it.stableKey }.toSet().size)
    }
}
