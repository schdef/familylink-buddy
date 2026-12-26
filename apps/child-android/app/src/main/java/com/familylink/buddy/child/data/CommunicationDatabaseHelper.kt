package com.familylink.buddy.child.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import androidx.annotation.VisibleForTesting
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Data model for local-first WhatsApp-style parent <-> child chat and voice messages.
 */
data class FamilyChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val sender: String,
    val type: String,
    val text: String = "",
    val audioFileName: String = "",
    val durationMs: Long = 0L,
    val waveform: List<Int> = emptyList(),
    val timestamp: Long = System.currentTimeMillis(),
    val editedAt: Long? = null,
    val reactions: Map<String, String> = emptyMap()
) {
    /**
     * Serializes this message into the port 8085 LAN JSON wire representation.
     */
    fun toJson(): JSONObject {
        val waveArray = JSONArray()
        waveform.forEach { waveArray.put(it.coerceIn(0, 100)) }
        return JSONObject().apply {
            put("id", id)
            put("sender", sender)
            put("type", type)
            put("text", text)
            put("durationMs", durationMs)
            put("waveform", waveArray)
            put("timestamp", timestamp)
            if (editedAt != null) {
                put("editedAt", editedAt)
            }
            put("reactions", reactionsToJsonObject())
        }
    }

    /**
     * Serializes the waveform amplitude list to a compact JSON array string for SQLite storage.
     */
    fun waveformJsonString(): String {
        val array = JSONArray()
        waveform.forEach { array.put(it.coerceIn(0, 100)) }
        return array.toString()
    }

    /**
     * Builds a JSONObject mapping reactor role (`parent` / `child`) to emoji string.
     */
    fun reactionsToJsonObject(): JSONObject {
        val obj = JSONObject()
        reactions.forEach { (reactor, emoji) ->
            val key = reactor.trim().lowercase()
            val value = emoji.trim()
            if (key.isNotEmpty() && value.isNotEmpty()) {
                obj.put(key, value)
            }
        }
        return obj
    }

    /**
     * Serializes [reactions] to a compact JSON object string for SQLite storage.
     */
    fun reactionsJsonString(): String = reactionsToJsonObject().toString()

    companion object {
        private val INVALID_ID_REGEX = Regex("[^a-zA-Z0-9_-]")

        /**
         * Sanitizes an incoming message ID to `[a-zA-Z0-9_-]` to prevent path traversal.
         */
        fun sanitizeMessageId(rawId: String): String {
            val cleaned = rawId.replace(INVALID_ID_REGEX, "").take(64)
            return cleaned.ifEmpty {
                "msg_${UUID.randomUUID().toString().replace("-", "").take(12)}"
            }
        }

        /**
         * Parses a stored JSON array string into a bounded list of waveform bars (0..100).
         */
        fun parseWaveformJson(raw: String?): List<Int> {
            if (raw.isNullOrBlank()) return emptyList()
            return try {
                val arr = JSONArray(raw)
                (0 until arr.length()).map { idx ->
                    arr.optInt(idx, 0).coerceIn(0, 100)
                }
            } catch (_: Exception) {
                emptyList()
            }
        }

        /**
         * Parses a stored JSON object string into a reactor -> emoji map.
         */
        fun parseReactionsJson(raw: String?): Map<String, String> {
            if (raw.isNullOrBlank()) return emptyMap()
            return try {
                val obj = JSONObject(raw)
                val result = LinkedHashMap<String, String>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val rawKey = keys.next()
                    val key = rawKey.trim().lowercase()
                    val emoji = obj.optString(rawKey, "").trim()
                    if (key.isNotEmpty() && emoji.isNotEmpty()) {
                        result[key] = emoji
                    }
                }
                result
            } catch (_: Exception) {
                emptyMap()
            }
        }

        fun fromJson(json: JSONObject): FamilyChatMessage {
            val rawId = json.optString("id", "").trim()
            val safeId = if (rawId.isNotEmpty()) sanitizeMessageId(rawId) else UUID.randomUUID().toString()
            val waveArr = json.optJSONArray("waveform")
            val waveformList = if (waveArr != null) {
                (0 until waveArr.length()).map { waveArr.optInt(it, 0).coerceIn(0, 100) }
            } else {
                emptyList()
            }
            val editedAt = if (json.has("editedAt") && !json.isNull("editedAt")) {
                json.optLong("editedAt", 0L).takeIf { it > 0L }
            } else {
                null
            }
            val reactionsObj = json.optJSONObject("reactions")
            val reactions = if (reactionsObj != null) {
                parseReactionsJson(reactionsObj.toString())
            } else {
                parseReactionsJson(json.optString("reactionsJson", ""))
            }
            return FamilyChatMessage(
                id = safeId,
                sender = json.optString("sender", "").trim().lowercase(),
                type = json.optString("type", "").trim().lowercase(),
                text = json.optString("text", ""),
                audioFileName = json.optString("audioFileName", ""),
                durationMs = json.optLong("durationMs", 0L).coerceAtLeast(0L),
                waveform = waveformList,
                timestamp = json.optLong("timestamp", System.currentTimeMillis()),
                editedAt = editedAt,
                reactions = reactions
            )
        }
    }
}

/**
 * Result of attempting to edit a [FamilyChatMessage], allowing callers to distinguish
 * validation, authorization, and missing-record cases.
 */
sealed class FamilyMessageEditOutcome {
    data class Success(val message: FamilyChatMessage) : FamilyMessageEditOutcome()
    object InvalidInput : FamilyMessageEditOutcome()
    object NotFound : FamilyMessageEditOutcome()
    object Forbidden : FamilyMessageEditOutcome()
    object NotTextMessage : FamilyMessageEditOutcome()
}

/**
 * Delivery/read receipt state for an outgoing family chat message.
 */
enum class MessageReceiptStatus {
    SENT,
    DELIVERED,
    READ
}

/**
 * Thread-safe SQLite helper managing call and chat communication history in comms_history.db.
 */
class CommunicationDatabaseHelper @VisibleForTesting internal constructor(
    context: Context?,
    private val useInMemory: Boolean = false
) {
    companion object {
        private const val TAG = "CommsDbHelper"
        const val DATABASE_NAME = "comms_history.db"
        const val DATABASE_VERSION = 4
        const val FAMILY_CHAT_RETENTION_DAYS = 30
        const val FAMILY_CHAT_RETENTION_MS = FAMILY_CHAT_RETENTION_DAYS.toLong() * 24L * 60L * 60L * 1000L

        const val PREFS_CHAT_READ = "comms_chat_read_prefs"
        const val KEY_PARENT_LAST_READ_TS = "parent_last_read_ts"
        const val KEY_CHILD_LAST_READ_TS = "child_last_read_ts"
        const val KEY_PARENT_LAST_DELIVERED_TS = "parent_last_delivered_ts"
        const val KEY_CHILD_LAST_DELIVERED_TS = "child_last_delivered_ts"

        /**
         * Pure helper computing WhatsApp-style receipt status from monotonic peer cursors.
         */
        fun computeReceiptStatus(
            messageTimestamp: Long,
            lastDeliveredTs: Long,
            lastReadTs: Long
        ): MessageReceiptStatus {
            return when {
                lastReadTs > 0L && messageTimestamp <= lastReadTs -> MessageReceiptStatus.READ
                lastDeliveredTs > 0L && messageTimestamp <= lastDeliveredTs -> MessageReceiptStatus.DELIVERED
                else -> MessageReceiptStatus.SENT
            }
        }

        const val TABLE_CALL_RECORDS = "call_records"
        const val COLUMN_CALL_ID = "id"
        const val COLUMN_CALL_PHONE_NUMBER = "phone_number"
        const val COLUMN_CALL_CONTACT_NAME = "contact_name"
        const val COLUMN_CALL_TYPE = "call_type"
        const val COLUMN_CALL_TIMESTAMP = "timestamp"
        const val COLUMN_CALL_DURATION = "duration_seconds"

        const val TABLE_CHAT_RECORDS = "chat_records"
        const val COLUMN_CHAT_ID = "id"
        const val COLUMN_CHAT_PACKAGE = "app_package"
        const val COLUMN_CHAT_APP_NAME = "app_name"
        const val COLUMN_CHAT_SENDER_OR_CHAT = "sender_or_chat"
        const val COLUMN_CHAT_TEXT = "text"
        const val COLUMN_CHAT_IS_OUTGOING = "is_outgoing"
        const val COLUMN_CHAT_TIMESTAMP = "timestamp"

        const val TABLE_APP_HISTORY = "app_history"
        const val COLUMN_APP_ID = "id"
        const val COLUMN_APP_PACKAGE = "package_name"
        const val COLUMN_APP_LABEL = "app_label"
        const val COLUMN_APP_TIMESTAMP = "timestamp"

        const val TABLE_FAMILY_MESSAGES = "family_messages"
        const val COLUMN_FAMILY_ID = "id"
        const val COLUMN_FAMILY_SENDER = "sender"
        const val COLUMN_FAMILY_TYPE = "type"
        const val COLUMN_FAMILY_TEXT = "text"
        const val COLUMN_FAMILY_AUDIO_FILE = "audio_file"
        const val COLUMN_FAMILY_DURATION_MS = "duration_ms"
        const val COLUMN_FAMILY_WAVEFORM = "waveform"
        const val COLUMN_FAMILY_TIMESTAMP = "timestamp"
        const val COLUMN_CHAT_MSG_EDITED_AT = "edited_at"
        const val COLUMN_CHAT_MSG_REACTIONS = "reactions_json"

        val SQL_CREATE_CALL_TABLE = """
            CREATE TABLE IF NOT EXISTS $TABLE_CALL_RECORDS (
                $COLUMN_CALL_ID TEXT PRIMARY KEY,
                $COLUMN_CALL_PHONE_NUMBER TEXT NOT NULL,
                $COLUMN_CALL_CONTACT_NAME TEXT,
                $COLUMN_CALL_TYPE TEXT NOT NULL,
                $COLUMN_CALL_TIMESTAMP INTEGER NOT NULL,
                $COLUMN_CALL_DURATION INTEGER NOT NULL
            );
        """.trimIndent()

        val SQL_CREATE_CHAT_TABLE = """
            CREATE TABLE IF NOT EXISTS $TABLE_CHAT_RECORDS (
                $COLUMN_CHAT_ID TEXT PRIMARY KEY,
                $COLUMN_CHAT_PACKAGE TEXT NOT NULL,
                $COLUMN_CHAT_APP_NAME TEXT NOT NULL,
                $COLUMN_CHAT_SENDER_OR_CHAT TEXT NOT NULL,
                $COLUMN_CHAT_TEXT TEXT NOT NULL,
                $COLUMN_CHAT_IS_OUTGOING INTEGER NOT NULL,
                $COLUMN_CHAT_TIMESTAMP INTEGER NOT NULL
            );
        """.trimIndent()

        val SQL_CREATE_APP_HISTORY_TABLE = """
            CREATE TABLE IF NOT EXISTS $TABLE_APP_HISTORY (
                $COLUMN_APP_ID TEXT PRIMARY KEY,
                $COLUMN_APP_PACKAGE TEXT NOT NULL,
                $COLUMN_APP_LABEL TEXT NOT NULL,
                $COLUMN_APP_TIMESTAMP INTEGER NOT NULL
            );
        """.trimIndent()

        val SQL_CREATE_FAMILY_MESSAGES_TABLE = """
            CREATE TABLE IF NOT EXISTS $TABLE_FAMILY_MESSAGES (
                $COLUMN_FAMILY_ID TEXT PRIMARY KEY,
                $COLUMN_FAMILY_SENDER TEXT NOT NULL,
                $COLUMN_FAMILY_TYPE TEXT NOT NULL,
                $COLUMN_FAMILY_TEXT TEXT NOT NULL,
                $COLUMN_FAMILY_AUDIO_FILE TEXT NOT NULL,
                $COLUMN_FAMILY_DURATION_MS INTEGER NOT NULL,
                $COLUMN_FAMILY_WAVEFORM TEXT NOT NULL,
                $COLUMN_FAMILY_TIMESTAMP INTEGER NOT NULL,
                $COLUMN_CHAT_MSG_EDITED_AT INTEGER,
                $COLUMN_CHAT_MSG_REACTIONS TEXT NOT NULL DEFAULT '{}'
            );
        """.trimIndent()

        val SQL_INDEX_CALL_TIMESTAMP = """
            CREATE INDEX IF NOT EXISTS idx_call_records_timestamp 
            ON $TABLE_CALL_RECORDS ($COLUMN_CALL_TIMESTAMP DESC);
        """.trimIndent()

        val SQL_INDEX_CHAT_TIMESTAMP = """
            CREATE INDEX IF NOT EXISTS idx_chat_records_timestamp 
            ON $TABLE_CHAT_RECORDS ($COLUMN_CHAT_TIMESTAMP DESC);
        """.trimIndent()

        val SQL_INDEX_CHAT_PACKAGE_TIMESTAMP = """
            CREATE INDEX IF NOT EXISTS idx_chat_records_pkg_timestamp 
            ON $TABLE_CHAT_RECORDS ($COLUMN_CHAT_PACKAGE, $COLUMN_CHAT_TIMESTAMP DESC);
        """.trimIndent()

        val SQL_INDEX_APP_HISTORY_TIMESTAMP = """
            CREATE INDEX IF NOT EXISTS idx_app_history_timestamp 
            ON $TABLE_APP_HISTORY ($COLUMN_APP_TIMESTAMP DESC);
        """.trimIndent()

        val SQL_INDEX_FAMILY_MESSAGES_TIMESTAMP = """
            CREATE INDEX IF NOT EXISTS idx_family_messages_timestamp
            ON $TABLE_FAMILY_MESSAGES ($COLUMN_FAMILY_TIMESTAMP ASC);
        """.trimIndent()

        fun sanitizeMessageId(rawId: String): String = FamilyChatMessage.sanitizeMessageId(rawId)

        @Volatile
        private var instance: CommunicationDatabaseHelper? = null

        fun getInstance(context: Context): CommunicationDatabaseHelper {
            return instance ?: synchronized(this) {
                instance ?: CommunicationDatabaseHelper(context.applicationContext, useInMemory = false).also {
                    instance = it
                }
            }
        }

        @VisibleForTesting
        fun createInMemoryForTesting(): CommunicationDatabaseHelper {
            return CommunicationDatabaseHelper(null, useInMemory = true)
        }

        @VisibleForTesting
        fun setInstanceForTesting(helper: CommunicationDatabaseHelper?) {
            synchronized(this) {
                instance = helper
            }
        }
    }

    private class InternalOpenHelper(context: Context) : SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(SQL_CREATE_CALL_TABLE)
            db.execSQL(SQL_CREATE_CHAT_TABLE)
            db.execSQL(SQL_CREATE_APP_HISTORY_TABLE)
            db.execSQL(SQL_CREATE_FAMILY_MESSAGES_TABLE)
            db.execSQL(SQL_INDEX_CALL_TIMESTAMP)
            db.execSQL(SQL_INDEX_CHAT_TIMESTAMP)
            db.execSQL(SQL_INDEX_CHAT_PACKAGE_TIMESTAMP)
            db.execSQL(SQL_INDEX_APP_HISTORY_TIMESTAMP)
            db.execSQL(SQL_INDEX_FAMILY_MESSAGES_TIMESTAMP)
            Log.i(TAG, "Communication database created with tables and indexes.")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) {
                db.execSQL(SQL_CREATE_APP_HISTORY_TABLE)
                db.execSQL(SQL_INDEX_APP_HISTORY_TIMESTAMP)
            }
            if (oldVersion < 3) {
                db.execSQL(SQL_CREATE_FAMILY_MESSAGES_TABLE)
                db.execSQL(SQL_INDEX_FAMILY_MESSAGES_TIMESTAMP)
            }
            if (oldVersion < 4) {
                db.execSQL("ALTER TABLE $TABLE_FAMILY_MESSAGES ADD COLUMN $COLUMN_CHAT_MSG_EDITED_AT INTEGER")
                db.execSQL("ALTER TABLE $TABLE_FAMILY_MESSAGES ADD COLUMN $COLUMN_CHAT_MSG_REACTIONS TEXT NOT NULL DEFAULT '{}'")
            }
        }
    }

    private val appContext: Context? = if (!useInMemory) context?.applicationContext else null

    private val audioDir: File? by lazy {
        val ctx = appContext ?: return@lazy null
        try {
            WalkieTalkieAudioManager.getAudioDir(ctx)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to resolve walkie-talkie audio directory: ${e.message}")
            null
        }
    }

    private val openHelper: InternalOpenHelper? = if (!useInMemory && context != null) {
        InternalOpenHelper(context)
    } else {
        null
    }

    private val readPrefs = if (!useInMemory && context != null) {
        context.applicationContext.getSharedPreferences(PREFS_CHAT_READ, Context.MODE_PRIVATE)
    } else {
        null
    }

    // In-memory collections for fast caching / JVM unit test execution
    private val memoryCalls = ConcurrentHashMap<String, CallRecord>()
    private val memoryChats = ConcurrentHashMap<String, ChatMessageRecord>()
    private val memoryAppHistory = ConcurrentHashMap<String, AppOpeningRecord>()
    private val memoryFamilyMessages = ConcurrentHashMap<String, FamilyChatMessage>()
    private val lastReadTimestamps = ConcurrentHashMap<String, Long>().apply {
        readPrefs?.let { prefs ->
            put("parent", prefs.getLong(KEY_PARENT_LAST_READ_TS, 0L))
            put("child", prefs.getLong(KEY_CHILD_LAST_READ_TS, 0L))
        }
    }
    private val lastDeliveredTimestamps = ConcurrentHashMap<String, Long>().apply {
        readPrefs?.let { prefs ->
            put("parent", prefs.getLong(KEY_PARENT_LAST_DELIVERED_TS, 0L))
            put("child", prefs.getLong(KEY_CHILD_LAST_DELIVERED_TS, 0L))
        }
    }
    private val lock = Any()

    private val _familyMessagesUpdatedFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    val familyMessagesUpdatedFlow: SharedFlow<Unit> = _familyMessagesUpdatedFlow.asSharedFlow()

    /**
     * Inserts or replaces a CallRecord.
     */
    fun insertCall(record: CallRecord): Long {
        synchronized(lock) {
            memoryCalls[record.id] = record

            val helper = openHelper ?: return 1L
            return try {
                val db = helper.writableDatabase
                val cv = ContentValues().apply {
                    put(COLUMN_CALL_ID, record.id)
                    put(COLUMN_CALL_PHONE_NUMBER, record.phoneNumber)
                    put(COLUMN_CALL_CONTACT_NAME, record.contactName)
                    put(COLUMN_CALL_TYPE, record.callType.name)
                    put(COLUMN_CALL_TIMESTAMP, record.timestamp)
                    put(COLUMN_CALL_DURATION, record.durationSeconds)
                }
                db.insertWithOnConflict(TABLE_CALL_RECORDS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            } catch (e: Exception) {
                Log.e(TAG, "Error inserting call record: ${e.message}", e)
                -1L
            }
        }
    }

    /**
     * Inserts or replaces a ChatMessageRecord.
     */
    fun insertChatMessage(record: ChatMessageRecord): Long {
        synchronized(lock) {
            memoryChats[record.id] = record

            val helper = openHelper ?: return 1L
            return try {
                val db = helper.writableDatabase
                val cv = ContentValues().apply {
                    put(COLUMN_CHAT_ID, record.id)
                    put(COLUMN_CHAT_PACKAGE, record.appPackage)
                    put(COLUMN_CHAT_APP_NAME, record.appName)
                    put(COLUMN_CHAT_SENDER_OR_CHAT, record.senderOrChat)
                    put(COLUMN_CHAT_TEXT, record.text)
                    put(COLUMN_CHAT_IS_OUTGOING, if (record.isOutgoing) 1 else 0)
                    put(COLUMN_CHAT_TIMESTAMP, record.timestamp)
                }
                db.insertWithOnConflict(TABLE_CHAT_RECORDS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            } catch (e: Exception) {
                Log.e(TAG, "Error inserting chat record: ${e.message}", e)
                -1L
            }
        }
    }

    /**
     * Retrieves calls logged since a specific timestamp, ordered by timestamp descending.
     */
    fun getCallsSince(sinceTimestamp: Long, limit: Int = 100): List<CallRecord> {
        val safeLimit = limit.coerceIn(1, 500)
        synchronized(lock) {
            val helper = openHelper
            if (helper == null) {
                return memoryCalls.values
                    .filter { it.timestamp > sinceTimestamp }
                    .sortedByDescending { it.timestamp }
                    .take(safeLimit)
            }

            val result = mutableListOf<CallRecord>()
            var cursor: Cursor? = null
            try {
                val db = helper.readableDatabase
                cursor = db.query(
                    TABLE_CALL_RECORDS,
                    arrayOf(
                        COLUMN_CALL_ID,
                        COLUMN_CALL_PHONE_NUMBER,
                        COLUMN_CALL_CONTACT_NAME,
                        COLUMN_CALL_TYPE,
                        COLUMN_CALL_TIMESTAMP,
                        COLUMN_CALL_DURATION
                    ),
                    "$COLUMN_CALL_TIMESTAMP > ?",
                    arrayOf(sinceTimestamp.toString()),
                    null,
                    null,
                    "$COLUMN_CALL_TIMESTAMP DESC",
                    safeLimit.toString()
                )

                if (cursor != null && cursor.moveToFirst()) {
                    do {
                        val id = cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_CALL_ID))
                        val phone = cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_CALL_PHONE_NUMBER))
                        val contact = cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_CALL_CONTACT_NAME))
                        val typeStr = cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_CALL_TYPE))
                        val ts = cursor.getLong(cursor.getColumnIndexOrThrow(COLUMN_CALL_TIMESTAMP))
                        val dur = cursor.getLong(cursor.getColumnIndexOrThrow(COLUMN_CALL_DURATION))

                        result.add(
                            CallRecord(
                                id = id,
                                phoneNumber = phone,
                                contactName = contact,
                                callType = CallType.fromString(typeStr),
                                timestamp = ts,
                                durationSeconds = dur
                            )
                        )
                    } while (cursor.moveToNext())
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error querying calls since $sinceTimestamp: ${e.message}", e)
                return memoryCalls.values
                    .filter { it.timestamp > sinceTimestamp }
                    .sortedByDescending { it.timestamp }
                    .take(safeLimit)
            } finally {
                cursor?.close()
            }
            return result
        }
    }

    /**
     * Retrieves chat messages logged since a specific timestamp, optionally filtered by package name.
     */
    fun getChatsSince(sinceTimestamp: Long, packageFilter: String? = null, limit: Int = 200): List<ChatMessageRecord> {
        val safeLimit = limit.coerceIn(1, 500)
        synchronized(lock) {
            val helper = openHelper
            if (helper == null) {
                return memoryChats.values
                    .filter {
                        it.timestamp > sinceTimestamp &&
                                (packageFilter.isNullOrBlank() || it.appPackage == packageFilter)
                    }
                    .sortedByDescending { it.timestamp }
                    .take(safeLimit)
            }

            val result = mutableListOf<ChatMessageRecord>()
            var cursor: Cursor? = null
            try {
                val db = helper.readableDatabase
                val hasFilter = !packageFilter.isNullOrBlank()
                val selection = if (hasFilter) {
                    "$COLUMN_CHAT_TIMESTAMP > ? AND $COLUMN_CHAT_PACKAGE = ?"
                } else {
                    "$COLUMN_CHAT_TIMESTAMP > ?"
                }
                val selectionArgs = if (hasFilter) {
                    arrayOf(sinceTimestamp.toString(), packageFilter)
                } else {
                    arrayOf(sinceTimestamp.toString())
                }

                cursor = db.query(
                    TABLE_CHAT_RECORDS,
                    arrayOf(
                        COLUMN_CHAT_ID,
                        COLUMN_CHAT_PACKAGE,
                        COLUMN_CHAT_APP_NAME,
                        COLUMN_CHAT_SENDER_OR_CHAT,
                        COLUMN_CHAT_TEXT,
                        COLUMN_CHAT_IS_OUTGOING,
                        COLUMN_CHAT_TIMESTAMP
                    ),
                    selection,
                    selectionArgs,
                    null,
                    null,
                    "$COLUMN_CHAT_TIMESTAMP DESC",
                    safeLimit.toString()
                )

                if (cursor != null && cursor.moveToFirst()) {
                    do {
                        val id = cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_CHAT_ID))
                        val pkg = cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_CHAT_PACKAGE))
                        val appName = cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_CHAT_APP_NAME))
                        val sender = cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_CHAT_SENDER_OR_CHAT))
                        val text = cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_CHAT_TEXT))
                        val isOutgoing = cursor.getInt(cursor.getColumnIndexOrThrow(COLUMN_CHAT_IS_OUTGOING)) == 1
                        val ts = cursor.getLong(cursor.getColumnIndexOrThrow(COLUMN_CHAT_TIMESTAMP))

                        result.add(
                            ChatMessageRecord(
                                id = id,
                                appPackage = pkg,
                                appName = appName,
                                senderOrChat = sender,
                                text = text,
                                isOutgoing = isOutgoing,
                                timestamp = ts
                            )
                        )
                    } while (cursor.moveToNext())
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error querying chats: ${e.message}", e)
                return memoryChats.values
                    .filter {
                        it.timestamp > sinceTimestamp &&
                                (packageFilter.isNullOrBlank() || it.appPackage == packageFilter)
                    }
                    .sortedByDescending { it.timestamp }
                    .take(safeLimit)
            } finally {
                cursor?.close()
            }
            return result
        }
    }

    /**
     * Inserts an AppOpeningRecord into app_history.
     */
    fun insertAppOpening(record: AppOpeningRecord): Long {
        synchronized(lock) {
            memoryAppHistory[record.id] = record

            val helper = openHelper ?: return 1L
            return try {
                val db = helper.writableDatabase
                val cv = ContentValues().apply {
                    put(COLUMN_APP_ID, record.id)
                    put(COLUMN_APP_PACKAGE, record.packageName)
                    put(COLUMN_APP_LABEL, record.appLabel)
                    put(COLUMN_APP_TIMESTAMP, record.timestamp)
                }
                db.insertWithOnConflict(TABLE_APP_HISTORY, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            } catch (e: Exception) {
                Log.e(TAG, "Error inserting app opening record: ${e.message}", e)
                -1L
            }
        }
    }

    /**
     * Convenience method to insert an app opening by package, label, and timestamp.
     */
    fun insertAppOpening(packageName: String, appLabel: String, timestamp: Long): Long {
        val record = AppOpeningRecord(
            id = "app_${timestamp}_${(packageName.hashCode() and 0x7FFFFFFF)}_${java.util.UUID.randomUUID().toString().take(8)}",
            packageName = packageName,
            appLabel = appLabel,
            timestamp = timestamp
        )
        return insertAppOpening(record)
    }

    /**
     * Retrieves app opening records logged since a specific timestamp, ordered by timestamp descending.
     */
    fun getAppHistorySince(sinceTimestamp: Long, limit: Int = 300): List<AppOpeningRecord> {
        val safeLimit = limit.coerceIn(1, 1000)
        synchronized(lock) {
            val helper = openHelper
            if (helper == null) {
                return memoryAppHistory.values
                    .filter { it.timestamp > sinceTimestamp }
                    .sortedByDescending { it.timestamp }
                    .take(safeLimit)
            }

            val result = mutableListOf<AppOpeningRecord>()
            var cursor: Cursor? = null
            try {
                val db = helper.readableDatabase
                cursor = db.query(
                    TABLE_APP_HISTORY,
                    arrayOf(
                        COLUMN_APP_ID,
                        COLUMN_APP_PACKAGE,
                        COLUMN_APP_LABEL,
                        COLUMN_APP_TIMESTAMP
                    ),
                    "$COLUMN_APP_TIMESTAMP > ?",
                    arrayOf(sinceTimestamp.toString()),
                    null,
                    null,
                    "$COLUMN_APP_TIMESTAMP DESC",
                    safeLimit.toString()
                )

                if (cursor != null && cursor.moveToFirst()) {
                    do {
                        val id = cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_APP_ID))
                        val pkg = cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_APP_PACKAGE))
                        val label = cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_APP_LABEL))
                        val ts = cursor.getLong(cursor.getColumnIndexOrThrow(COLUMN_APP_TIMESTAMP))

                        result.add(
                            AppOpeningRecord(
                                id = id,
                                packageName = pkg,
                                appLabel = label,
                                timestamp = ts
                            )
                        )
                    } while (cursor.moveToNext())
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error querying app history since $sinceTimestamp: ${e.message}", e)
                return memoryAppHistory.values
                    .filter { it.timestamp > sinceTimestamp }
                    .sortedByDescending { it.timestamp }
                    .take(safeLimit)
            } finally {
                cursor?.close()
            }
            return result
        }
    }

    /**
     * Prunes records older than [days] days from calls, chats, and app history.
     * Returns total number of pruned records.
     */
    fun pruneOlderThan(days: Int = 14): Int {
        val safeDays = days.coerceAtLeast(1)
        val cutoffTimestamp = System.currentTimeMillis() - (safeDays.toLong() * 24L * 60L * 60L * 1000L)
        var totalDeleted = 0

        synchronized(lock) {
            val callsToRemove = memoryCalls.filterValues { it.timestamp < cutoffTimestamp }.keys
            callsToRemove.forEach { memoryCalls.remove(it) }
            totalDeleted += callsToRemove.size

            val chatsToRemove = memoryChats.filterValues { it.timestamp < cutoffTimestamp }.keys
            chatsToRemove.forEach { memoryChats.remove(it) }
            totalDeleted += chatsToRemove.size

            val appHistoryToRemove = memoryAppHistory.filterValues { it.timestamp < cutoffTimestamp }.keys
            appHistoryToRemove.forEach { memoryAppHistory.remove(it) }
            totalDeleted += appHistoryToRemove.size

            val helper = openHelper ?: return totalDeleted
            try {
                val db = helper.writableDatabase
                val deletedCalls = db.delete(
                    TABLE_CALL_RECORDS,
                    "$COLUMN_CALL_TIMESTAMP < ?",
                    arrayOf(cutoffTimestamp.toString())
                )
                val deletedChats = db.delete(
                    TABLE_CHAT_RECORDS,
                    "$COLUMN_CHAT_TIMESTAMP < ?",
                    arrayOf(cutoffTimestamp.toString())
                )
                val deletedAppHistory = db.delete(
                    TABLE_APP_HISTORY,
                    "$COLUMN_APP_TIMESTAMP < ?",
                    arrayOf(cutoffTimestamp.toString())
                )
                return deletedCalls + deletedChats + deletedAppHistory
            } catch (e: Exception) {
                Log.e(TAG, "Error pruning records older than $days days: ${e.message}", e)
                return totalDeleted
            }
        }
    }

    private fun familyMessageColumns(): Array<String> = arrayOf(
        COLUMN_FAMILY_ID,
        COLUMN_FAMILY_SENDER,
        COLUMN_FAMILY_TYPE,
        COLUMN_FAMILY_TEXT,
        COLUMN_FAMILY_AUDIO_FILE,
        COLUMN_FAMILY_DURATION_MS,
        COLUMN_FAMILY_WAVEFORM,
        COLUMN_FAMILY_TIMESTAMP,
        COLUMN_CHAT_MSG_EDITED_AT,
        COLUMN_CHAT_MSG_REACTIONS
    )

    private fun persistFamilyMessageLocked(message: FamilyChatMessage): Long {
        memoryFamilyMessages[message.id] = message
        val helper = openHelper ?: return 1L
        return try {
            val db = helper.writableDatabase
            val cv = ContentValues().apply {
                put(COLUMN_FAMILY_ID, message.id)
                put(COLUMN_FAMILY_SENDER, message.sender)
                put(COLUMN_FAMILY_TYPE, message.type)
                put(COLUMN_FAMILY_TEXT, message.text)
                put(COLUMN_FAMILY_AUDIO_FILE, message.audioFileName)
                put(COLUMN_FAMILY_DURATION_MS, message.durationMs)
                put(COLUMN_FAMILY_WAVEFORM, message.waveformJsonString())
                put(COLUMN_FAMILY_TIMESTAMP, message.timestamp)
                if (message.editedAt != null) {
                    put(COLUMN_CHAT_MSG_EDITED_AT, message.editedAt)
                } else {
                    putNull(COLUMN_CHAT_MSG_EDITED_AT)
                }
                put(COLUMN_CHAT_MSG_REACTIONS, message.reactionsJsonString())
            }
            db.insertWithOnConflict(TABLE_FAMILY_MESSAGES, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (e: Exception) {
            Log.e(TAG, "Error persisting family message: ${e.message}", e)
            -1L
        }
    }

    private fun getFamilyMessageByIdLocked(id: String): FamilyChatMessage? {
        if (id.isBlank()) return null
        val helper = openHelper ?: return memoryFamilyMessages[id]
        var cursor: Cursor? = null
        return try {
            val db = helper.readableDatabase
            cursor = db.query(
                TABLE_FAMILY_MESSAGES,
                familyMessageColumns(),
                "$COLUMN_FAMILY_ID = ?",
                arrayOf(id),
                null,
                null,
                null,
                "1"
            )
            if (cursor != null && cursor.moveToFirst()) {
                readFamilyMessageFromCursor(cursor)
            } else {
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error looking up family message $id: ${e.message}", e)
            memoryFamilyMessages[id]
        } finally {
            cursor?.close()
        }
    }

    /**
     * Inserts or replaces a [FamilyChatMessage] in the local family_messages table and notifies listeners.
     */
    fun insertFamilyMessage(message: FamilyChatMessage): Long {
        val result = synchronized(lock) {
            persistFamilyMessageLocked(message)
        }
        _familyMessagesUpdatedFlow.tryEmit(Unit)
        return result
    }

    /**
     * Inserts a [FamilyChatMessage] using the child's authoritative monotonic DB clock so
     * cross-device clock skew never suppresses unread counts or notifications.
     * Existing message IDs preserve their original timestamp for idempotent retries.
     */
    fun insertFamilyMessageMonotonic(
        message: FamilyChatMessage,
        serverNowMs: Long = System.currentTimeMillis()
    ): FamilyChatMessage {
        val stored = synchronized(lock) {
            val existing = getFamilyMessageByIdLocked(message.id)
            val effectiveTs = existing?.timestamp ?: maxOf(
                serverNowMs.coerceAtLeast(1L),
                getLatestFamilyMessageTimestampLocked() + 1L
            )
            val normalized = message.copy(timestamp = effectiveTs)
            persistFamilyMessageLocked(normalized)
            normalized
        }
        _familyMessagesUpdatedFlow.tryEmit(Unit)
        return stored
    }

    /**
     * Returns the maximum timestamp across all stored family chat messages, or 0L if empty.
     */
    fun getLatestFamilyMessageTimestamp(): Long {
        return synchronized(lock) {
            getLatestFamilyMessageTimestampLocked()
        }
    }

    private fun getLatestFamilyMessageTimestampLocked(): Long {
        val helper = openHelper
        if (helper == null) {
            return memoryFamilyMessages.values.maxOfOrNull { it.timestamp } ?: 0L
        }
        var cursor: Cursor? = null
        return try {
            val db = helper.readableDatabase
            cursor = db.rawQuery(
                "SELECT COALESCE(MAX($COLUMN_FAMILY_TIMESTAMP), 0) FROM $TABLE_FAMILY_MESSAGES",
                null
            )
            if (cursor != null && cursor.moveToFirst()) cursor.getLong(0) else 0L
        } catch (e: Exception) {
            Log.e(TAG, "Error querying max family message timestamp: ${e.message}", e)
            memoryFamilyMessages.values.maxOfOrNull { it.timestamp } ?: 0L
        } finally {
            cursor?.close()
        }
    }

    /**
     * Edits an existing text [FamilyChatMessage] when [requester] matches its original sender,
     * returning a typed [FamilyMessageEditOutcome] so callers can distinguish error causes.
     */
    fun editFamilyMessageWithOutcome(
        id: String,
        requester: String,
        newText: String,
        editedAt: Long = System.currentTimeMillis()
    ): FamilyMessageEditOutcome {
        val trimmedId = id.trim()
        val normalizedRequester = requester.trim().lowercase()
        val trimmedText = newText.trim()
        if (trimmedId.isBlank() || trimmedText.isBlank() ||
            (normalizedRequester != "parent" && normalizedRequester != "child")
        ) {
            return FamilyMessageEditOutcome.InvalidInput
        }

        val outcome = synchronized(lock) {
            val existing = getFamilyMessageByIdLocked(trimmedId)
                ?: return@synchronized FamilyMessageEditOutcome.NotFound
            if (existing.sender != normalizedRequester) {
                return@synchronized FamilyMessageEditOutcome.Forbidden
            }
            if (existing.type != "text") {
                return@synchronized FamilyMessageEditOutcome.NotTextMessage
            }
            val updated = existing.copy(text = trimmedText, editedAt = editedAt)
            persistFamilyMessageLocked(updated)
            FamilyMessageEditOutcome.Success(updated)
        }

        if (outcome is FamilyMessageEditOutcome.Success) {
            _familyMessagesUpdatedFlow.tryEmit(Unit)
        }
        return outcome
    }

    /**
     * Edits an existing text [FamilyChatMessage] when [requester] matches its sender,
     * returning the updated message or `null` if invalid/forbidden/not found.
     */
    fun editFamilyMessage(
        id: String,
        requester: String,
        newText: String,
        editedAt: Long = System.currentTimeMillis()
    ): FamilyChatMessage? {
        return (editFamilyMessageWithOutcome(id, requester, newText, editedAt) as? FamilyMessageEditOutcome.Success)?.message
    }

    /**
     * Sets or removes [reactor]'s emoji reaction on message [id]. If [reactions][reactor] already
     * equals [emoji] or [emoji] is blank, the reaction for [reactor] is removed.
     */
    fun toggleFamilyMessageReaction(id: String, reactor: String, emoji: String): FamilyChatMessage? {
        val trimmedId = id.trim()
        val normalizedReactor = reactor.trim().lowercase()
        val trimmedEmoji = emoji.trim()
        if (trimmedId.isBlank() || (normalizedReactor != "parent" && normalizedReactor != "child")) {
            return null
        }

        val updated = synchronized(lock) {
            val existing = getFamilyMessageByIdLocked(trimmedId) ?: return@synchronized null
            val nextReactions = LinkedHashMap(existing.reactions)
            if (trimmedEmoji.isBlank() || nextReactions[normalizedReactor] == trimmedEmoji) {
                nextReactions.remove(normalizedReactor)
            } else {
                nextReactions[normalizedReactor] = trimmedEmoji
            }
            val updatedMessage = existing.copy(reactions = nextReactions)
            persistFamilyMessageLocked(updatedMessage)
            updatedMessage
        }

        if (updated != null) {
            _familyMessagesUpdatedFlow.tryEmit(Unit)
        }
        return updated
    }

    /**
     * Computes WhatsApp-style receipt status for an outgoing message against peer cursors.
     */
    fun computeReceiptStatus(
        messageTimestamp: Long,
        lastDeliveredTs: Long,
        lastReadTs: Long
    ): MessageReceiptStatus = Companion.computeReceiptStatus(messageTimestamp, lastDeliveredTs, lastReadTs)

    /**
     * Monotonically advances the delivery cursor timestamp for [viewer] (`parent` or `child`).
     * Emits on [familyMessagesUpdatedFlow] when the stored cursor advances.
     */
    fun markFamilyMessagesDelivered(viewer: String, timestamp: Long = System.currentTimeMillis()): Long {
        val normalizedViewer = viewer.trim().lowercase()
        if (normalizedViewer != "parent" && normalizedViewer != "child") return 0L
        val safeTs = timestamp.coerceAtLeast(0L)
        var advanced = false
        val storedTs = synchronized(lock) {
            val current = lastDeliveredTimestamps[normalizedViewer] ?: 0L
            val next = maxOf(current, safeTs)
            if (next > current) {
                lastDeliveredTimestamps[normalizedViewer] = next
                readPrefs?.edit()?.putLong(deliveredPrefKeyForViewer(normalizedViewer), next)?.apply()
                advanced = true
            } else if (!lastDeliveredTimestamps.containsKey(normalizedViewer)) {
                lastDeliveredTimestamps[normalizedViewer] = next
            }
            next
        }
        if (advanced) {
            _familyMessagesUpdatedFlow.tryEmit(Unit)
        }
        return storedTs
    }

    /**
     * Returns the persisted last-delivered timestamp for [viewer] (`parent` or `child`).
     */
    fun getLastDeliveredTimestamp(viewer: String): Long {
        val normalizedViewer = viewer.trim().lowercase()
        if (normalizedViewer != "parent" && normalizedViewer != "child") return 0L
        return synchronized(lock) {
            lastDeliveredTimestamps[normalizedViewer] ?: 0L
        }
    }

    /**
     * Updates the read cursor timestamp for [viewer] (`parent` or `child`), ensures the delivery
     * cursor is at least as high (since reading implies receipt), and notifies observers.
     */
    fun markFamilyMessagesRead(viewer: String, timestamp: Long = System.currentTimeMillis()) {
        val normalizedViewer = viewer.trim().lowercase()
        if (normalizedViewer != "parent" && normalizedViewer != "child") return
        val safeTs = timestamp.coerceAtLeast(0L)
        synchronized(lock) {
            lastReadTimestamps[normalizedViewer] = safeTs
            val nextDelivered = maxOf(lastDeliveredTimestamps[normalizedViewer] ?: 0L, safeTs)
            lastDeliveredTimestamps[normalizedViewer] = nextDelivered
            readPrefs?.edit()
                ?.putLong(readPrefKeyForViewer(normalizedViewer), safeTs)
                ?.putLong(deliveredPrefKeyForViewer(normalizedViewer), nextDelivered)
                ?.apply()
        }
        _familyMessagesUpdatedFlow.tryEmit(Unit)
    }

    /**
     * Returns the persisted last-read timestamp for [viewer] (`parent` or `child`).
     */
    fun getLastReadTimestamp(viewer: String): Long {
        val normalizedViewer = viewer.trim().lowercase()
        if (normalizedViewer != "parent" && normalizedViewer != "child") return 0L
        return synchronized(lock) {
            lastReadTimestamps[normalizedViewer] ?: 0L
        }
    }

    /**
     * Counts unread messages sent by the opposite party after [viewer]'s last-read timestamp.
     */
    fun getUnreadCountForViewer(viewer: String): Int {
        val normalizedViewer = viewer.trim().lowercase()
        if (normalizedViewer != "parent" && normalizedViewer != "child") return 0
        val otherSender = if (normalizedViewer == "parent") "child" else "parent"
        synchronized(lock) {
            val lastReadTs = lastReadTimestamps[normalizedViewer] ?: 0L
            val helper = openHelper
            if (helper == null) {
                return memoryFamilyMessages.values.count {
                    it.sender == otherSender && it.timestamp > lastReadTs
                }
            }
            var cursor: Cursor? = null
            return try {
                val db = helper.readableDatabase
                cursor = db.rawQuery(
                    "SELECT COUNT(*) FROM $TABLE_FAMILY_MESSAGES WHERE $COLUMN_FAMILY_SENDER = ? AND $COLUMN_FAMILY_TIMESTAMP > ?",
                    arrayOf(otherSender, lastReadTs.toString())
                )
                if (cursor != null && cursor.moveToFirst()) cursor.getInt(0) else 0
            } catch (e: Exception) {
                Log.e(TAG, "Error counting unread messages for $normalizedViewer: ${e.message}", e)
                memoryFamilyMessages.values.count {
                    it.sender == otherSender && it.timestamp > lastReadTs
                }
            } finally {
                cursor?.close()
            }
        }
    }

    /**
     * Returns the most recent [FamilyChatMessage] authored by [sender] (`parent` or `child`).
     */
    fun getLatestMessageFromSender(sender: String): FamilyChatMessage? {
        val normalizedSender = sender.trim().lowercase()
        if (normalizedSender != "parent" && normalizedSender != "child") return null
        synchronized(lock) {
            val helper = openHelper
            if (helper == null) {
                return memoryFamilyMessages.values
                    .filter { it.sender == normalizedSender }
                    .maxWithOrNull(compareBy<FamilyChatMessage> { it.timestamp }.thenBy { it.id })
            }
            var cursor: Cursor? = null
            return try {
                val db = helper.readableDatabase
                cursor = db.query(
                    TABLE_FAMILY_MESSAGES,
                    familyMessageColumns(),
                    "$COLUMN_FAMILY_SENDER = ?",
                    arrayOf(normalizedSender),
                    null,
                    null,
                    "$COLUMN_FAMILY_TIMESTAMP DESC, $COLUMN_FAMILY_ID DESC",
                    "1"
                )
                if (cursor != null && cursor.moveToFirst()) {
                    readFamilyMessageFromCursor(cursor)
                } else {
                    null
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error fetching latest message from $normalizedSender: ${e.message}", e)
                memoryFamilyMessages.values
                    .filter { it.sender == normalizedSender }
                    .maxWithOrNull(compareBy<FamilyChatMessage> { it.timestamp }.thenBy { it.id })
            } finally {
                cursor?.close()
            }
        }
    }

    /**
     * Returns up to [limit] most recent unread messages from the opposite party for [viewer]
     * in chronological order (oldest -> newest) for `NotificationCompat.MessagingStyle`.
     */
    fun getRecentUnreadMessagesForViewer(viewer: String, limit: Int = 6): List<FamilyChatMessage> {
        val normalizedViewer = viewer.trim().lowercase()
        if (normalizedViewer != "parent" && normalizedViewer != "child") return emptyList()
        val safeLimit = limit.coerceIn(1, 50)
        val otherSender = if (normalizedViewer == "parent") "child" else "parent"
        synchronized(lock) {
            val lastReadTs = lastReadTimestamps[normalizedViewer] ?: 0L
            val helper = openHelper
            if (helper == null) {
                return memoryFamilyMessages.values
                    .filter { it.sender == otherSender && it.timestamp > lastReadTs }
                    .sortedWith(compareByDescending<FamilyChatMessage> { it.timestamp }.thenByDescending { it.id })
                    .take(safeLimit)
                    .reversed()
            }
            val result = mutableListOf<FamilyChatMessage>()
            var cursor: Cursor? = null
            return try {
                val db = helper.readableDatabase
                cursor = db.query(
                    TABLE_FAMILY_MESSAGES,
                    familyMessageColumns(),
                    "$COLUMN_FAMILY_SENDER = ? AND $COLUMN_FAMILY_TIMESTAMP > ?",
                    arrayOf(otherSender, lastReadTs.toString()),
                    null,
                    null,
                    "$COLUMN_FAMILY_TIMESTAMP DESC, $COLUMN_FAMILY_ID DESC",
                    safeLimit.toString()
                )
                if (cursor != null && cursor.moveToFirst()) {
                    do {
                        result.add(readFamilyMessageFromCursor(cursor))
                    } while (cursor.moveToNext())
                }
                result.reversed()
            } catch (e: Exception) {
                Log.e(TAG, "Error querying recent unread messages for $normalizedViewer: ${e.message}", e)
                memoryFamilyMessages.values
                    .filter { it.sender == otherSender && it.timestamp > lastReadTs }
                    .sortedWith(compareByDescending<FamilyChatMessage> { it.timestamp }.thenByDescending { it.id })
                    .take(safeLimit)
                    .reversed()
            } finally {
                cursor?.close()
            }
        }
    }

    private fun readPrefKeyForViewer(viewer: String): String {
        return if (viewer == "parent") KEY_PARENT_LAST_READ_TS else KEY_CHILD_LAST_READ_TS
    }

    private fun deliveredPrefKeyForViewer(viewer: String): String {
        return if (viewer == "parent") KEY_PARENT_LAST_DELIVERED_TS else KEY_CHILD_LAST_DELIVERED_TS
    }

    /**
     * Retrieves the latest [limit] family chat messages sorted ascending by timestamp.
     */
    fun getFamilyMessages(limit: Int = 200): List<FamilyChatMessage> {
        val safeLimit = limit.coerceIn(1, 500)
        synchronized(lock) {
            val helper = openHelper
            if (helper == null) {
                return memoryFamilyMessages.values
                    .sortedWith(compareByDescending<FamilyChatMessage> { it.timestamp }.thenByDescending { it.id })
                    .take(safeLimit)
                    .reversed()
            }

            val result = mutableListOf<FamilyChatMessage>()
            var cursor: Cursor? = null
            try {
                val db = helper.readableDatabase
                cursor = db.query(
                    TABLE_FAMILY_MESSAGES,
                    familyMessageColumns(),
                    null,
                    null,
                    null,
                    null,
                    "$COLUMN_FAMILY_TIMESTAMP DESC, $COLUMN_FAMILY_ID DESC",
                    safeLimit.toString()
                )
                if (cursor != null && cursor.moveToFirst()) {
                    do {
                        result.add(readFamilyMessageFromCursor(cursor))
                    } while (cursor.moveToNext())
                }
                return result.reversed()
            } catch (e: Exception) {
                Log.e(TAG, "Error querying family messages: ${e.message}", e)
                return memoryFamilyMessages.values
                    .sortedWith(compareByDescending<FamilyChatMessage> { it.timestamp }.thenByDescending { it.id })
                    .take(safeLimit)
                    .reversed()
            } finally {
                cursor?.close()
            }
        }
    }

    /**
     * Looks up a single family message by [id], returning null if absent.
     */
    fun getFamilyMessageById(id: String): FamilyChatMessage? {
        if (id.isBlank()) return null
        synchronized(lock) {
            return getFamilyMessageByIdLocked(id)
        }
    }

    /**
     * Prunes family chat messages strictly older than [days] days (`timestamp < cutoffTimestamp`;
     * messages `<= days` old are preserved) along with their `.m4a` voice files and aged
     * unreferenced orphaned `.m4a` files inside [audioDirectory].
     *
     * Returns the number of pruned database/in-memory message rows (orphan file deletion is not
     * counted toward the returned row count).
     */
    fun pruneOldFamilyMessages(
        days: Int = FAMILY_CHAT_RETENTION_DAYS,
        nowMs: Long = System.currentTimeMillis(),
        audioDirectory: File? = this.audioDir
    ): Int {
        val safeDays = days.coerceAtLeast(1)
        val cutoffTimestamp = nowMs - (safeDays.toLong() * 24L * 60L * 60L * 1000L)
        val expiredAudioFileNames = LinkedHashSet<String>()
        val remainingAudioFileNames = LinkedHashSet<String>()
        var deletedDbRows = 0

        fun collectAudioNames(target: MutableSet<String>, id: String, type: String, audioFileName: String) {
            val trimmedAudio = audioFileName.trim()
            if (trimmedAudio.isNotEmpty()) {
                target.add(trimmedAudio)
            }
            if (type == "voice") {
                target.add("${FamilyChatMessage.sanitizeMessageId(id)}.m4a")
            }
        }

        synchronized(lock) {
            val expiredMemKeys = mutableListOf<String>()
            memoryFamilyMessages.forEach { (id, msg) ->
                if (msg.timestamp < cutoffTimestamp) {
                    expiredMemKeys.add(id)
                    collectAudioNames(expiredAudioFileNames, msg.id, msg.type, msg.audioFileName)
                } else {
                    collectAudioNames(remainingAudioFileNames, msg.id, msg.type, msg.audioFileName)
                }
            }
            expiredMemKeys.forEach { memoryFamilyMessages.remove(it) }

            val helper = openHelper
            if (helper == null) {
                deletedDbRows = expiredMemKeys.size
            } else {
                try {
                    val db = helper.writableDatabase
                    var expiredCursor: Cursor? = null
                    try {
                        expiredCursor = db.query(
                            TABLE_FAMILY_MESSAGES,
                            arrayOf(COLUMN_FAMILY_ID, COLUMN_FAMILY_TYPE, COLUMN_FAMILY_AUDIO_FILE),
                            "$COLUMN_FAMILY_TIMESTAMP < ?",
                            arrayOf(cutoffTimestamp.toString()),
                            null,
                            null,
                            null
                        )
                        if (expiredCursor != null && expiredCursor.moveToFirst()) {
                            do {
                                collectAudioNames(
                                    expiredAudioFileNames,
                                    expiredCursor.getString(0),
                                    expiredCursor.getString(1),
                                    expiredCursor.getString(2)
                                )
                            } while (expiredCursor.moveToNext())
                        }
                    } finally {
                        expiredCursor?.close()
                    }

                    deletedDbRows = db.delete(
                        TABLE_FAMILY_MESSAGES,
                        "$COLUMN_FAMILY_TIMESTAMP < ?",
                        arrayOf(cutoffTimestamp.toString())
                    )

                    var remainingCursor: Cursor? = null
                    try {
                        remainingCursor = db.query(
                            TABLE_FAMILY_MESSAGES,
                            arrayOf(COLUMN_FAMILY_ID, COLUMN_FAMILY_TYPE, COLUMN_FAMILY_AUDIO_FILE),
                            null,
                            null,
                            null,
                            null,
                            null
                        )
                        if (remainingCursor != null && remainingCursor.moveToFirst()) {
                            do {
                                collectAudioNames(
                                    remainingAudioFileNames,
                                    remainingCursor.getString(0),
                                    remainingCursor.getString(1),
                                    remainingCursor.getString(2)
                                )
                            } while (remainingCursor.moveToNext())
                        }
                    } finally {
                        remainingCursor?.close()
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error pruning family messages older than $safeDays days: ${e.message}", e)
                    deletedDbRows = expiredMemKeys.size
                }
            }
        }

        if (audioDirectory != null && audioDirectory.exists() && audioDirectory.isDirectory) {
            try {
                val dirPrefix = audioDirectory.canonicalPath + File.separator
                expiredAudioFileNames.forEach { fileName ->
                    if (!remainingAudioFileNames.contains(fileName)) {
                        try {
                            val candidate = File(audioDirectory, fileName)
                            if (candidate.canonicalPath.startsWith(dirPrefix) && candidate.isFile) {
                                candidate.delete()
                            }
                        } catch (e: Exception) {
                            Log.w(TAG, "Failed deleting expired audio file '$fileName': ${e.message}")
                        }
                    }
                }
                audioDirectory.listFiles()?.forEach { file ->
                    try {
                        if (file.isFile &&
                            file.name.endsWith(".m4a", ignoreCase = true) &&
                            !remainingAudioFileNames.contains(file.name) &&
                            file.lastModified() < cutoffTimestamp &&
                            file.canonicalPath.startsWith(dirPrefix)
                        ) {
                            file.delete()
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed deleting orphan audio file '${file.name}': ${e.message}")
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed cleaning walkie-talkie audio directory: ${e.message}")
            }
        }

        if (deletedDbRows > 0) {
            _familyMessagesUpdatedFlow.tryEmit(Unit)
        }
        return deletedDbRows
    }

    /**
     * Deletes a family message by [id] from memory and SQLite, notifying listeners if removed.
     */
    fun deleteFamilyMessage(id: String): Boolean {
        if (id.isBlank()) return false
        var deleted = false
        synchronized(lock) {
            val removedMem = memoryFamilyMessages.remove(id) != null
            val helper = openHelper
            if (helper == null) {
                deleted = removedMem
            } else {
                try {
                    val db = helper.writableDatabase
                    val rows = db.delete(TABLE_FAMILY_MESSAGES, "$COLUMN_FAMILY_ID = ?", arrayOf(id))
                    deleted = removedMem || rows > 0
                } catch (e: Exception) {
                    Log.e(TAG, "Error deleting family message $id: ${e.message}", e)
                    deleted = removedMem
                }
            }
        }
        if (deleted) {
            _familyMessagesUpdatedFlow.tryEmit(Unit)
        }
        return deleted
    }

    /**
     * Clears all family chat messages from memory and SQLite.
     */
    fun clearFamilyMessages() {
        synchronized(lock) {
            memoryFamilyMessages.clear()
            lastReadTimestamps.clear()
            lastDeliveredTimestamps.clear()
            readPrefs?.edit()?.clear()?.apply()
            val helper = openHelper
            if (helper != null) {
                try {
                    helper.writableDatabase.delete(TABLE_FAMILY_MESSAGES, null, null)
                } catch (e: Exception) {
                    Log.e(TAG, "Error clearing family messages: ${e.message}", e)
                }
            }
        }
        _familyMessagesUpdatedFlow.tryEmit(Unit)
    }

    private fun readFamilyMessageFromCursor(cursor: Cursor): FamilyChatMessage {
        val editedAtIdx = cursor.getColumnIndex(COLUMN_CHAT_MSG_EDITED_AT)
        val editedAt = if (editedAtIdx >= 0 && !cursor.isNull(editedAtIdx)) {
            cursor.getLong(editedAtIdx).takeIf { it > 0L }
        } else {
            null
        }
        val reactionsIdx = cursor.getColumnIndex(COLUMN_CHAT_MSG_REACTIONS)
        val reactions = if (reactionsIdx >= 0 && !cursor.isNull(reactionsIdx)) {
            FamilyChatMessage.parseReactionsJson(cursor.getString(reactionsIdx))
        } else {
            emptyMap()
        }
        return FamilyChatMessage(
            id = cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_FAMILY_ID)),
            sender = cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_FAMILY_SENDER)),
            type = cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_FAMILY_TYPE)),
            text = cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_FAMILY_TEXT)),
            audioFileName = cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_FAMILY_AUDIO_FILE)),
            durationMs = cursor.getLong(cursor.getColumnIndexOrThrow(COLUMN_FAMILY_DURATION_MS)),
            waveform = FamilyChatMessage.parseWaveformJson(
                cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_FAMILY_WAVEFORM))
            ),
            timestamp = cursor.getLong(cursor.getColumnIndexOrThrow(COLUMN_FAMILY_TIMESTAMP)),
            editedAt = editedAt,
            reactions = reactions
        )
    }

    /**
     * Clears all communication and app history records from both memory and SQLite storage.
     */
    fun clearAll() {
        synchronized(lock) {
            memoryCalls.clear()
            memoryChats.clear()
            memoryAppHistory.clear()
            memoryFamilyMessages.clear()
            lastReadTimestamps.clear()
            lastDeliveredTimestamps.clear()
            readPrefs?.edit()?.clear()?.apply()

            val helper = openHelper
            if (helper != null) {
                try {
                    val db = helper.writableDatabase
                    db.delete(TABLE_CALL_RECORDS, null, null)
                    db.delete(TABLE_CHAT_RECORDS, null, null)
                    db.delete(TABLE_APP_HISTORY, null, null)
                    db.delete(TABLE_FAMILY_MESSAGES, null, null)
                    Log.i(TAG, "All communication records cleared successfully.")
                } catch (e: Exception) {
                    Log.e(TAG, "Error clearing communication database: ${e.message}", e)
                }
            }
        }
        _familyMessagesUpdatedFlow.tryEmit(Unit)
    }
}
