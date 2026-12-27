package com.familylink.buddy.child.service

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.glance.appwidget.updateAll
import androidx.lifecycle.lifecycleScope
import com.familylink.buddy.child.R
import com.familylink.buddy.child.data.CommunicationDatabaseHelper
import com.familylink.buddy.child.data.FamilyChatMessage
import com.familylink.buddy.child.data.MessageReceiptStatus
import com.familylink.buddy.child.data.WalkieTalkieAudioManager
import com.familylink.buddy.child.widget.FamilyBuddyWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.UUID

sealed class ChatTimelineItem(val stableKey: String) {
    data class DateHeader(val dayKey: String, val label: String) : ChatTimelineItem("date_$dayKey")
    data class Message(val message: FamilyChatMessage) : ChatTimelineItem("msg_${message.id}")
}

/**
 * Full-screen WhatsApp-style Parent <-> Child text & `.m4a` voice chat activity.
 */
class CommsActivity : ComponentActivity() {

    companion object {
        private const val TAG = "CommsActivity"

        val QUICK_CHAT_REACTIONS = listOf("❤️", "😂", "👍", "😮", "😢", "🙏")

        @Volatile
        var isForegroundActive: Boolean = false
            private set

        /**
         * Formats an epoch millisecond timestamp into a local `HH:mm` clock string.
         */
        fun formatMessageTime(timestampMs: Long): String {
            return try {
                SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestampMs))
            } catch (_: Throwable) {
                ""
            }
        }

        /**
         * Resolves a safe local `.m4a` file inside [audioDir] for a voice [message], returning
         * `null` for non-voice messages or path-traversal attempts escaping [audioDir].
         */
        internal fun resolveAudioFileForMessage(audioDir: File, message: FamilyChatMessage): File? {
            if (message.type != "voice") return null
            val fileName = message.audioFileName.ifBlank {
                "${FamilyChatMessage.sanitizeMessageId(message.id)}.m4a"
            }
            val candidate = File(audioDir, fileName)
            val dirCanonical = audioDir.canonicalPath
            return if (candidate.canonicalPath.startsWith(dirCanonical + File.separator)) candidate else null
        }

        /**
         * Computes normalized `0f..1f` playback progress for a voice message bubble.
         */
        internal fun computePlaybackProgress(
            isActivePlayback: Boolean,
            playbackPositionMs: Long,
            playbackDurationMs: Long,
            messageDurationMs: Long
        ): Float {
            val effectiveTotalMs = playbackDurationMs.takeIf { it > 0L } ?: messageDurationMs
            return if (isActivePlayback && effectiveTotalMs > 0L) {
                (playbackPositionMs.toFloat() / effectiveTotalMs.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
        }

        /**
         * Returns [messages] ordered newest-first for a `reverseLayout = true` chat `LazyColumn`
         * so index `0` is always anchored at the exact bottom regardless of variable item heights.
         */
        internal fun orderMessagesForReverseChat(messages: List<FamilyChatMessage>): List<FamilyChatMessage> {
            return messages.asReversed()
        }

        /**
         * Returns the ISO-8601 local calendar day key (`YYYY-MM-DD`) for [timestampMs] in [zoneId].
         */
        fun localDayKey(
            timestampMs: Long,
            zoneId: ZoneId = ZoneId.systemDefault()
        ): String {
            return Instant.ofEpochMilli(timestampMs).atZone(zoneId).toLocalDate().toString()
        }

        /**
         * Formats a WhatsApp-style relative date separator label using local calendar-day comparison:
         * today -> [todayLabel], yesterday -> [yesterdayLabel], older -> `dd.MM.yyyy` (DE) or `MMM d, yyyy` (EN).
         */
        fun formatDateSeparatorLabel(
            timestampMs: Long,
            nowMs: Long = System.currentTimeMillis(),
            todayLabel: String = "Today",
            yesterdayLabel: String = "Yesterday",
            locale: Locale = Locale.getDefault(),
            zoneId: ZoneId = ZoneId.systemDefault()
        ): String {
            val msgDate = Instant.ofEpochMilli(timestampMs).atZone(zoneId).toLocalDate()
            val todayDate = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
            return when (msgDate) {
                todayDate -> todayLabel
                todayDate.minusDays(1) -> yesterdayLabel
                else -> {
                    val pattern = if (locale.language.equals("de", ignoreCase = true)) {
                        "dd.MM.yyyy"
                    } else {
                        "MMM d, yyyy"
                    }
                    val formatLocale = if (locale.language.equals("de", ignoreCase = true)) {
                        Locale.GERMAN
                    } else {
                        Locale.ENGLISH
                    }
                    msgDate.format(DateTimeFormatter.ofPattern(pattern, formatLocale))
                }
            }
        }

        /**
         * Builds a reversed chat timeline (`reverseLayout = true`) where index `0` is the newest
         * message and each [ChatTimelineItem.DateHeader] sits immediately after (visually above)
         * the earliest message of that local calendar day.
         */
        fun buildReversedChatTimeline(
            messages: List<FamilyChatMessage>,
            nowMs: Long = System.currentTimeMillis(),
            todayLabel: String = "Today",
            yesterdayLabel: String = "Yesterday",
            locale: Locale = Locale.getDefault(),
            zoneId: ZoneId = ZoneId.systemDefault()
        ): List<ChatTimelineItem> {
            if (messages.isEmpty()) return emptyList()
            val chronological = ArrayList<ChatTimelineItem>(messages.size + 8)
            var lastDayKey: String? = null
            for (msg in messages) {
                val dayKey = localDayKey(msg.timestamp, zoneId)
                if (dayKey != lastDayKey) {
                    val label = formatDateSeparatorLabel(
                        timestampMs = msg.timestamp,
                        nowMs = nowMs,
                        todayLabel = todayLabel,
                        yesterdayLabel = yesterdayLabel,
                        locale = locale,
                        zoneId = zoneId
                    )
                    chronological.add(ChatTimelineItem.DateHeader(dayKey = dayKey, label = label))
                    lastDayKey = dayKey
                }
                chronological.add(ChatTimelineItem.Message(msg))
            }
            return chronological.asReversed()
        }

        /**
         * Determines whether the chat list should animate back to index `0` (newest message) after
         * an update. Returns `false` for empty lists and initial load (`previousNewestId == null`)
         * since `reverseLayout = true` already starts anchored at the newest message.
         */
        internal fun shouldScrollToNewestOnUpdate(
            previousNewestId: String?,
            previousCount: Int,
            currentMessages: List<FamilyChatMessage>
        ): Boolean {
            if (currentMessages.isEmpty() || previousNewestId == null) return false
            return currentMessages.size > previousCount || currentMessages.last().id != previousNewestId
        }

        /**
         * Anchors child read cursor strictly to the latest stored parent message timestamp
         * so device clock skew can never skip future messages.
         */
        internal fun computeAnchoredChildReadTimestamp(
            dbHelper: CommunicationDatabaseHelper,
            latestTimestamp: Long = 0L
        ): Long {
            val maxParentTs = dbHelper.getLatestMessageFromSender("parent")?.timestamp ?: 0L
            if (maxParentTs <= 0L) return 0L
            return if (latestTimestamp > 0L) minOf(latestTimestamp, maxParentTs) else maxParentTs
        }

        /**
         * Marks all parent messages as read for the child viewer, cancels the chat notification,
         * and refreshes the home-screen widget badge.
         */
        fun markChildChatRead(
            context: Context,
            dbHelper: CommunicationDatabaseHelper,
            latestTimestamp: Long = 0L
        ) {
            val targetTs = computeAnchoredChildReadTimestamp(dbHelper, latestTimestamp)
            dbHelper.markFamilyMessagesRead("child", targetTs)
            try {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                manager?.cancel(LocalHttpServer.FAMILY_CHAT_NOTIFICATION_ID)
            } catch (_: Throwable) {}
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    FamilyBuddyWidget().updateAll(context.applicationContext)
                } catch (t: Throwable) {
                    Log.w(TAG, "Failed updating widget after marking child chat read", t)
                }
            }
        }
    }

    private lateinit var audioManager: WalkieTalkieAudioManager
    private lateinit var dbHelper: CommunicationDatabaseHelper
    private val resumeEpochMs = mutableStateOf(System.currentTimeMillis())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }

        dbHelper = CommunicationDatabaseHelper.getInstance(applicationContext)
        audioManager = WalkieTalkieAudioManager(applicationContext, lifecycleScope)

        val action = intent.getStringExtra("action") ?: ""
        if (action == "SIMULATE_RECEIVE") {
            triggerSimulatedReceiveAlert()
        }

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Color(0xFF0B0C10),
                    surface = Color(0xFF161F28),
                    primary = Color(0xFF6366F1),
                    secondary = Color(0xFF45A29E)
                )
            ) {
                FamilyChatScreen(
                    dbHelper = dbHelper,
                    audioManager = audioManager,
                    resumeEpochMs = resumeEpochMs.value,
                    onBack = { finish() }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        isForegroundActive = true
        resumeEpochMs.value = System.currentTimeMillis()
        val latestParentTs = dbHelper.getLatestMessageFromSender("parent")?.timestamp ?: 0L
        markChildChatRead(applicationContext, dbHelper, latestParentTs)
    }

    override fun onPause() {
        isForegroundActive = false
        super.onPause()
    }

    override fun onDestroy() {
        isForegroundActive = false
        audioManager.release()
        super.onDestroy()
    }

    private fun triggerSimulatedReceiveAlert() {
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            RingtoneManager.getRingtone(applicationContext, uri)?.play()
        } catch (t: Throwable) {
            Log.w(TAG, "Could not play simulated chime", t)
        }
        try {
            val pattern = longArrayOf(0, 100, 50, 150)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator?.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                @Suppress("DEPRECATION")
                val v = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                @Suppress("DEPRECATION")
                v?.vibrate(pattern, -1)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Could not vibrate on simulated alert", t)
        }
    }
}

@Composable
fun FamilyChatScreen(
    dbHelper: CommunicationDatabaseHelper,
    audioManager: WalkieTalkieAudioManager,
    resumeEpochMs: Long = System.currentTimeMillis(),
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var messages by remember { mutableStateOf(dbHelper.getFamilyMessages(200)) }
    var parentLastDeliveredTs by remember { mutableStateOf(dbHelper.getLastDeliveredTimestamp("parent")) }
    var parentLastReadTs by remember { mutableStateOf(dbHelper.getLastReadTimestamp("parent")) }
    var currentNowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    var currentDayKey by remember { mutableStateOf(CommsActivity.localDayKey(currentNowMs)) }
    var composerText by remember { mutableStateOf("") }
    var activeRecordingId by remember { mutableStateOf<String?>(null) }
    var pendingRecordAfterPermission by remember { mutableStateOf(false) }
    var messagePendingAction by remember { mutableStateOf<FamilyChatMessage?>(null) }
    var messagePendingEdit by remember { mutableStateOf<FamilyChatMessage?>(null) }
    var editDraftText by remember { mutableStateOf("") }
    var messagePendingDelete by remember { mutableStateOf<FamilyChatMessage?>(null) }

    val isRecording by audioManager.isRecording.collectAsState()
    val recordingDurationMs by audioManager.recordingDurationMs.collectAsState()
    val liveWaveform by audioManager.liveWaveform.collectAsState()
    val liveAmplitude by audioManager.liveAmplitude.collectAsState()

    val playingMessageId by audioManager.playingMessageId.collectAsState()
    val isPlaybackPlaying by audioManager.isPlaybackPlaying.collectAsState()
    val playbackPositionMs by audioManager.playbackPositionMs.collectAsState()
    val playbackDurationMs by audioManager.playbackDurationMs.collectAsState()

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val todayLabel = stringResource(R.string.comms_date_today)
    val yesterdayLabel = stringResource(R.string.comms_date_yesterday)
    val currentLocale = remember(context) {
        context.resources.configuration.locales.let { locales ->
            if (!locales.isEmpty) locales[0] else Locale.getDefault()
        }
    }
    val reversedTimeline = remember(messages, currentDayKey, todayLabel, yesterdayLabel, currentLocale) {
        CommsActivity.buildReversedChatTimeline(
            messages = messages,
            nowMs = currentNowMs,
            todayLabel = todayLabel,
            yesterdayLabel = yesterdayLabel,
            locale = currentLocale
        )
    }
    var previousNewestId by remember { mutableStateOf<String?>(null) }
    var previousCount by remember { mutableStateOf(0) }

    LaunchedEffect(resumeEpochMs) {
        val dayKey = CommsActivity.localDayKey(resumeEpochMs)
        if (dayKey != currentDayKey) {
            currentNowMs = resumeEpochMs
            currentDayKey = dayKey
        }
    }

    val startVoiceRecording: () -> Unit = {
        val newId = FamilyChatMessage.sanitizeMessageId(
            "child_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
        )
        val started = audioManager.startRecording(newId)
        if (started) {
            activeRecordingId = newId
        } else {
            activeRecordingId = null
            Toast.makeText(context, R.string.comms_recording_failed, Toast.LENGTH_SHORT).show()
        }
    }

    val recordAudioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            if (pendingRecordAfterPermission) {
                pendingRecordAfterPermission = false
                startVoiceRecording()
            }
        } else {
            pendingRecordAfterPermission = false
            Toast.makeText(context, R.string.comms_mic_permission_denied, Toast.LENGTH_LONG).show()
        }
    }

    // Immediate refresh on local DB push events (after pruning messages older than 30 days)
    LaunchedEffect(dbHelper) {
        withContext(Dispatchers.IO) {
            dbHelper.pruneOldFamilyMessages()
        }
        messages = dbHelper.getFamilyMessages(200)
        parentLastDeliveredTs = dbHelper.getLastDeliveredTimestamp("parent")
        parentLastReadTs = dbHelper.getLastReadTimestamp("parent")
        dbHelper.familyMessagesUpdatedFlow.collect {
            val latest = dbHelper.getFamilyMessages(200)
            messages = latest
            parentLastDeliveredTs = dbHelper.getLastDeliveredTimestamp("parent")
            parentLastReadTs = dbHelper.getLastReadTimestamp("parent")
            if (CommsActivity.isForegroundActive && dbHelper.getUnreadCountForViewer("child") > 0) {
                val latestParentTs = latest.lastOrNull { it.sender == "parent" }?.timestamp ?: 0L
                CommsActivity.markChildChatRead(context, dbHelper, latestParentTs)
            }
        }
    }

    // Fallback polling loop (~2.5s) to guarantee UI stays synced
    LaunchedEffect(dbHelper) {
        while (isActive) {
            delay(2500L)
            messages = dbHelper.getFamilyMessages(200)
            parentLastDeliveredTs = dbHelper.getLastDeliveredTimestamp("parent")
            parentLastReadTs = dbHelper.getLastReadTimestamp("parent")
            val now = System.currentTimeMillis()
            val dayKey = CommsActivity.localDayKey(now)
            if (dayKey != currentDayKey) {
                currentNowMs = now
                currentDayKey = dayKey
            }
        }
    }

    // Scroll back to index 0 (newest message) when new messages arrive or are sent;
    // initial load is already anchored at index 0 by reverseLayout = true.
    LaunchedEffect(messages) {
        if (messages.isEmpty()) {
            previousNewestId = null
            previousCount = 0
            return@LaunchedEffect
        }
        val shouldScroll = CommsActivity.shouldScrollToNewestOnUpdate(
            previousNewestId = previousNewestId,
            previousCount = previousCount,
            currentMessages = messages
        )
        previousNewestId = messages.last().id
        previousCount = messages.size
        if (shouldScroll) {
            listState.animateScrollToItem(0)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            audioManager.release()
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF0B0C10)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            FamilyChatHeader(
                isRecording = isRecording,
                isPlaybackPlaying = isPlaybackPlaying,
                onBack = {
                    audioManager.release()
                    onBack()
                }
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (messages.isEmpty()) {
                    FamilyChatEmptyState(modifier = Modifier.align(Alignment.Center))
                } else {
                    LazyColumn(
                        state = listState,
                        reverseLayout = true,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(items = reversedTimeline, key = { it.stableKey }) { item ->
                            when (item) {
                                is ChatTimelineItem.DateHeader -> {
                                    FamilyChatDateSeparator(label = item.label)
                                }
                                is ChatTimelineItem.Message -> {
                                    val msg = item.message
                                    val receiptStatus = if (msg.sender == "child") {
                                        dbHelper.computeReceiptStatus(
                                            msg.timestamp,
                                            parentLastDeliveredTs,
                                            parentLastReadTs
                                        )
                                    } else {
                                        null
                                    }
                                    FamilyChatBubbleItem(
                                        message = msg,
                                        receiptStatus = receiptStatus,
                                        isPlayingThis = playingMessageId == msg.id && isPlaybackPlaying,
                                        isActivePlayback = playingMessageId == msg.id,
                                        playbackPositionMs = if (playingMessageId == msg.id) playbackPositionMs else 0L,
                                        playbackDurationMs = if (playingMessageId == msg.id) playbackDurationMs else msg.durationMs,
                                        onTogglePlay = {
                                            val audioFile = resolveAudioFileForMessage(context, msg)
                                            if (audioFile == null || !audioFile.exists()) {
                                                Toast.makeText(context, R.string.comms_audio_missing, Toast.LENGTH_SHORT).show()
                                            } else {
                                                audioManager.playOrPause(msg.id, audioFile, msg.durationMs)
                                            }
                                        },
                                        onOpenActions = {
                                            messagePendingAction = msg
                                        },
                                        onRequestEdit = {
                                            if (msg.sender == "child" && msg.type == "text") {
                                                editDraftText = msg.text
                                                messagePendingEdit = msg
                                            }
                                        },
                                        onToggleReaction = { emoji ->
                                            dbHelper.toggleFamilyMessageReaction(msg.id, "child", emoji)
                                            messages = dbHelper.getFamilyMessages(200)
                                        },
                                        onRequestDelete = {
                                            if (msg.sender == "child") {
                                                messagePendingDelete = msg
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            FamilyChatComposerBar(
                isRecording = isRecording,
                recordingDurationMs = recordingDurationMs,
                liveWaveform = liveWaveform,
                liveAmplitude = liveAmplitude,
                composerText = composerText,
                onTextChange = { composerText = it },
                onSendText = {
                    val trimmed = composerText.trim()
                    if (trimmed.isNotEmpty()) {
                        val newMsg = FamilyChatMessage(
                            id = FamilyChatMessage.sanitizeMessageId(
                                "child_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
                            ),
                            sender = "child",
                            type = "text",
                            text = trimmed,
                            timestamp = System.currentTimeMillis()
                        )
                        dbHelper.insertFamilyMessageMonotonic(newMsg)
                        messages = dbHelper.getFamilyMessages(200)
                        composerText = ""
                        scope.launch(Dispatchers.IO) {
                            dbHelper.pruneOldFamilyMessages()
                        }
                    }
                },
                onStartRecord = {
                    val hasPermission = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                    if (hasPermission) {
                        startVoiceRecording()
                    } else {
                        pendingRecordAfterPermission = true
                        recordAudioLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                onCancelRecord = {
                    audioManager.cancelRecording()
                    activeRecordingId = null
                },
                onSendVoice = {
                    val recId = activeRecordingId
                    val result = audioManager.stopRecording()
                    activeRecordingId = null
                    if (recId != null && result != null) {
                        val newMsg = FamilyChatMessage(
                            id = recId,
                            sender = "child",
                            type = "voice",
                            text = "",
                            audioFileName = result.file.name,
                            durationMs = result.durationMs,
                            waveform = result.waveform,
                            timestamp = System.currentTimeMillis()
                        )
                        dbHelper.insertFamilyMessageMonotonic(newMsg)
                        messages = dbHelper.getFamilyMessages(200)
                        scope.launch(Dispatchers.IO) {
                            dbHelper.pruneOldFamilyMessages()
                        }
                    } else {
                        Toast.makeText(context, R.string.comms_recording_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }
    }

    val pendingAction = messagePendingAction
    if (pendingAction != null) {
        MessageActionsDialog(
            message = pendingAction,
            onDismiss = { messagePendingAction = null },
            onSelectReaction = { emoji ->
                dbHelper.toggleFamilyMessageReaction(pendingAction.id, "child", emoji)
                messages = dbHelper.getFamilyMessages(200)
                messagePendingAction = null
            },
            onRequestEdit = {
                editDraftText = pendingAction.text
                messagePendingEdit = pendingAction
                messagePendingAction = null
            },
            onRequestDelete = {
                messagePendingDelete = pendingAction
                messagePendingAction = null
            }
        )
    }

    val pendingEdit = messagePendingEdit
    if (pendingEdit != null) {
        AlertDialog(
            onDismissRequest = { messagePendingEdit = null },
            containerColor = Color(0xFF161F28),
            titleContentColor = Color.White,
            textContentColor = Color(0xFFC5C6C7),
            title = { Text(stringResource(R.string.comms_edit_dialog_title), fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = editDraftText,
                    onValueChange = { editDraftText = it },
                    singleLine = false,
                    maxLines = 4,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Color(0xFF1F2833),
                        unfocusedContainerColor = Color(0xFF1F2833),
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = Color(0xFF6366F1),
                        unfocusedBorderColor = Color(0xFF334155),
                        cursorColor = Color(0xFF66FCF1)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = editDraftText.trim()
                        if (trimmed.isNotEmpty()) {
                            dbHelper.editFamilyMessage(pendingEdit.id, "child", trimmed)
                            messages = dbHelper.getFamilyMessages(200)
                            messagePendingEdit = null
                        }
                    },
                    enabled = editDraftText.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF6366F1))
                ) {
                    Text(stringResource(R.string.comms_edit_dialog_save), color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { messagePendingEdit = null }) {
                    Text(stringResource(R.string.comms_recording_cancel), color = Color(0xFF94A3B8))
                }
            }
        )
    }

    val pendingDelete = messagePendingDelete
    if (pendingDelete != null) {
        AlertDialog(
            onDismissRequest = { messagePendingDelete = null },
            containerColor = Color(0xFF161F28),
            titleContentColor = Color.White,
            textContentColor = Color(0xFFC5C6C7),
            title = { Text(stringResource(R.string.comms_delete_dialog_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.comms_delete_dialog_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        if (playingMessageId == pendingDelete.id) {
                            audioManager.stopPlayback()
                        }
                        if (pendingDelete.audioFileName.isNotBlank()) {
                            resolveAudioFileForMessage(context, pendingDelete)?.let { file ->
                                try {
                                    if (file.exists()) file.delete()
                                } catch (_: Throwable) {}
                            }
                        }
                        dbHelper.deleteFamilyMessage(pendingDelete.id)
                        messages = dbHelper.getFamilyMessages(200)
                        messagePendingDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444))
                ) {
                    Text(stringResource(R.string.comms_delete_dialog_confirm), color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { messagePendingDelete = null }) {
                    Text(stringResource(R.string.comms_recording_cancel), color = Color(0xFF94A3B8))
                }
            }
        )
    }
}

private fun resolveAudioFileForMessage(context: Context, message: FamilyChatMessage): File? {
    if (message.type != "voice") return null
    return CommsActivity.resolveAudioFileForMessage(WalkieTalkieAudioManager.getAudioDir(context), message)
}

@Composable
private fun FamilyChatHeader(
    isRecording: Boolean,
    isPlaybackPlaying: Boolean,
    onBack: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF161F28))
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.comms_btn_back_desc),
                tint = Color.White
            )
        }
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(Color(0xFF6366F1).copy(alpha = 0.25f))
                .border(1.dp, Color(0xFF6366F1), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(text = "🎙️", fontSize = 18.sp)
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.comms_chat_title),
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                isRecording -> Color(0xFFEF4444)
                                isPlaybackPlaying -> Color(0xFF66FCF1)
                                else -> Color(0xFF45A29E)
                            }
                        )
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = when {
                        isRecording -> stringResource(R.string.comms_chat_subtitle_recording)
                        isPlaybackPlaying -> stringResource(R.string.comms_chat_subtitle_playing)
                        else -> stringResource(R.string.comms_chat_subtitle_online)
                    },
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
private fun FamilyChatEmptyState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(Color(0xFF161F28))
                .border(1.dp, Color(0xFF6366F1).copy(alpha = 0.4f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(text = "💬", fontSize = 32.sp)
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.comms_chat_empty_title),
            color = Color.White,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.comms_chat_empty_desc),
            color = Color(0xFF94A3B8),
            fontSize = 14.sp,
            textAlign = TextAlign.Center
        )
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun FamilyChatBubbleItem(
    message: FamilyChatMessage,
    receiptStatus: MessageReceiptStatus? = null,
    isPlayingThis: Boolean,
    isActivePlayback: Boolean,
    playbackPositionMs: Long,
    playbackDurationMs: Long,
    onTogglePlay: () -> Unit,
    onOpenActions: () -> Unit,
    onRequestEdit: () -> Unit,
    onToggleReaction: (String) -> Unit,
    onRequestDelete: () -> Unit
) {
    val isChild = message.sender == "child"
    val bubbleColor = if (isChild) Color(0xFF4F46E5) else Color(0xFF161F28)
    val bubbleShape = if (isChild) {
        RoundedCornerShape(topStart = 18.dp, topEnd = 4.dp, bottomStart = 18.dp, bottomEnd = 18.dp)
    } else {
        RoundedCornerShape(topStart = 4.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 18.dp)
    }
    val borderColor = if (isChild) {
        Color(0xFF818CF8).copy(alpha = 0.4f)
    } else {
        Color(0xFF45A29E).copy(alpha = 0.35f)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isChild) Alignment.End else Alignment.Start
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 120.dp, max = 310.dp)
                .clip(bubbleShape)
                .background(bubbleColor)
                .border(1.dp, borderColor, bubbleShape)
                .combinedClickable(
                    onClick = {
                        if (message.type == "voice") {
                            onTogglePlay()
                        } else {
                            onOpenActions()
                        }
                    },
                    onLongClick = { onOpenActions() }
                )
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (isChild) {
                        stringResource(R.string.comms_sender_you)
                    } else {
                        stringResource(R.string.comms_sender_parent)
                    },
                    color = if (isChild) Color(0xFFE0E7FF) else Color(0xFF66FCF1),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.width(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (message.editedAt != null) {
                        Text(
                            text = stringResource(R.string.comms_edited_label),
                            color = if (isChild) Color(0xFFC7D2FE) else Color(0xFF94A3B8),
                            fontSize = 10.sp,
                            fontStyle = FontStyle.Italic
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                    }
                    Text(
                        text = CommsActivity.formatMessageTime(message.timestamp),
                        color = if (isChild) Color(0xFFC7D2FE) else Color(0xFF94A3B8),
                        fontSize = 11.sp
                    )
                    if (isChild && receiptStatus != null) {
                        Spacer(modifier = Modifier.width(4.dp))
                        MessageReceiptCheckmark(status = receiptStatus)
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = stringResource(R.string.comms_btn_react_desc),
                        tint = (if (isChild) Color(0xFFE0E7FF) else Color(0xFF94A3B8)).copy(alpha = 0.85f),
                        modifier = Modifier
                            .size(16.dp)
                            .clickable { onOpenActions() }
                    )
                    if (isChild && message.type == "text") {
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = stringResource(R.string.comms_btn_edit_desc),
                            tint = Color(0xFFE0E7FF).copy(alpha = 0.78f),
                            modifier = Modifier
                                .size(15.dp)
                                .clickable { onRequestEdit() }
                        )
                    }
                    if (isChild) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = stringResource(R.string.comms_btn_delete_desc),
                            tint = Color(0xFFE0E7FF).copy(alpha = 0.75f),
                            modifier = Modifier
                                .size(15.dp)
                                .clickable { onRequestDelete() }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            if (message.type == "voice") {
                VoiceBubbleBody(
                    waveform = message.waveform,
                    durationMs = message.durationMs,
                    isPlaying = isPlayingThis,
                    isActivePlayback = isActivePlayback,
                    playbackPositionMs = playbackPositionMs,
                    playbackDurationMs = playbackDurationMs,
                    isChild = isChild,
                    onTogglePlay = onTogglePlay
                )
            } else {
                Text(
                    text = message.text,
                    color = Color.White,
                    fontSize = 15.sp,
                    lineHeight = 20.sp
                )
            }
        }

        if (message.reactions.isNotEmpty()) {
            val groupedReactions = message.reactions.entries.groupBy { it.value }
            Spacer(modifier = Modifier.height(4.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                groupedReactions.forEach { (emoji, entries) ->
                    val reactedByChild = message.reactions["child"] == emoji
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (reactedByChild) Color(0xFF4F46E5).copy(alpha = 0.45f) else Color(0xFF1F2833)
                            )
                            .border(
                                width = 1.dp,
                                color = if (reactedByChild) Color(0xFF818CF8) else Color(0xFF334155),
                                shape = RoundedCornerShape(12.dp)
                            )
                            .clickable { onToggleReaction(emoji) }
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(text = emoji, fontSize = 13.sp)
                        if (entries.size > 1) {
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = entries.size.toString(),
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageReceiptCheckmark(
    status: MessageReceiptStatus,
    modifier: Modifier = Modifier
) {
    val isDouble = status == MessageReceiptStatus.DELIVERED || status == MessageReceiptStatus.READ
    val tint = if (status == MessageReceiptStatus.READ) Color(0xFF53BDEB) else Color(0xFF94A3B8)
    val desc = stringResource(
        when (status) {
            MessageReceiptStatus.READ -> R.string.chat_receipt_read
            MessageReceiptStatus.DELIVERED -> R.string.chat_receipt_delivered
            MessageReceiptStatus.SENT -> R.string.chat_receipt_sent
        }
    )

    Canvas(
        modifier = modifier
            .size(width = if (isDouble) 16.dp else 14.dp, height = 14.dp)
            .semantics { contentDescription = desc }
    ) {
        val stroke = Stroke(
            width = 1.6.dp.toPx(),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
        val w = size.width
        val h = size.height
        val path = Path()
        if (isDouble) {
            path.moveTo(w * 0.06f, h * 0.55f)
            path.lineTo(w * 0.27f, h * 0.76f)
            path.lineTo(w * 0.65f, h * 0.27f)
            path.moveTo(w * 0.36f, h * 0.55f)
            path.lineTo(w * 0.56f, h * 0.76f)
            path.lineTo(w * 0.94f, h * 0.27f)
        } else {
            path.moveTo(w * 0.16f, h * 0.55f)
            path.lineTo(w * 0.40f, h * 0.76f)
            path.lineTo(w * 0.84f, h * 0.27f)
        }
        drawPath(path = path, color = tint, style = stroke)
    }
}

@Composable
private fun MessageActionsDialog(
    message: FamilyChatMessage,
    onDismiss: () -> Unit,
    onSelectReaction: (String) -> Unit,
    onRequestEdit: () -> Unit,
    onRequestDelete: () -> Unit
) {
    val isChild = message.sender == "child"
    val myReaction = message.reactions["child"]

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF161F28),
        titleContentColor = Color.White,
        textContentColor = Color(0xFFC5C6C7),
        title = {
            Text(
                text = stringResource(R.string.comms_action_react),
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    CommsActivity.QUICK_CHAT_REACTIONS.forEach { emoji ->
                        val selected = myReaction == emoji
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(
                                    if (selected) Color(0xFF6366F1).copy(alpha = 0.45f) else Color(0xFF1F2833)
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (selected) Color(0xFF818CF8) else Color(0xFF334155),
                                    shape = CircleShape
                                )
                                .clickable { onSelectReaction(emoji) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(text = emoji, fontSize = 20.sp)
                        }
                    }
                }

                if (isChild && message.type == "text") {
                    TextButton(
                        onClick = onRequestEdit,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = null,
                            tint = Color(0xFF818CF8),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.comms_action_edit),
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                if (isChild) {
                    TextButton(
                        onClick = onRequestDelete,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = null,
                            tint = Color(0xFFEF4444),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.comms_action_delete),
                            color = Color(0xFFEF4444),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.comms_recording_cancel), color = Color(0xFF94A3B8))
            }
        }
    )
}

@Composable
private fun VoiceBubbleBody(
    waveform: List<Int>,
    durationMs: Long,
    isPlaying: Boolean,
    isActivePlayback: Boolean,
    playbackPositionMs: Long,
    playbackDurationMs: Long,
    isChild: Boolean,
    onTogglePlay: () -> Unit
) {
    val normalizedBars = remember(waveform) {
        if (waveform.isEmpty()) {
            List(WalkieTalkieAudioManager.DEFAULT_WAVEFORM_BARS) { idx ->
                20 + ((idx * 17) % 45)
            }
        } else {
            WalkieTalkieAudioManager.resampleWaveform(waveform, WalkieTalkieAudioManager.DEFAULT_WAVEFORM_BARS)
        }
    }
    val effectiveTotalMs = playbackDurationMs.takeIf { it > 0L } ?: durationMs
    val progress = CommsActivity.computePlaybackProgress(
        isActivePlayback = isActivePlayback,
        playbackPositionMs = playbackPositionMs,
        playbackDurationMs = playbackDurationMs,
        messageDurationMs = durationMs
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(if (isChild) Color(0xFF312E81) else Color(0xFF45A29E).copy(alpha = 0.25f))
                .clickable { onTogglePlay() },
            contentAlignment = Alignment.Center
        ) {
            if (isPlaying) {
                PauseIconCanvas(color = Color.White, modifier = Modifier.size(18.dp))
            } else {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = stringResource(R.string.comms_btn_play_desc),
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }
        }

        Spacer(modifier = Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {
            WaveformBarsCanvas(
                bars = normalizedBars,
                progress = progress,
                activeColor = if (isChild) Color.White else Color(0xFF66FCF1),
                inactiveColor = Color.White.copy(alpha = 0.32f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
            )
            Spacer(modifier = Modifier.height(4.dp))
            val timeLabel = if (isActivePlayback && playbackPositionMs > 0L) {
                "${WalkieTalkieAudioManager.formatDurationMs(playbackPositionMs)} / ${WalkieTalkieAudioManager.formatDurationMs(effectiveTotalMs)}"
            } else {
                WalkieTalkieAudioManager.formatDurationMs(durationMs)
            }
            Text(
                text = timeLabel,
                color = if (isChild) Color(0xFFE0E7FF) else Color(0xFFCBD5E1),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun WaveformBarsCanvas(
    bars: List<Int>,
    progress: Float,
    activeColor: Color,
    inactiveColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        if (bars.isEmpty()) return@Canvas
        val barCount = bars.size
        val step = size.width / barCount
        val barWidth = (step * 0.58f).coerceAtLeast(2.dp.toPx())
        val maxHeight = size.height
        val minHeight = (maxHeight * 0.18f).coerceAtLeast(3.dp.toPx())

        for (i in 0 until barCount) {
            val amp = bars[i].coerceIn(0, 100) / 100f
            val h = minHeight + (maxHeight - minHeight) * amp
            val x = i * step + (step - barWidth) / 2f
            val y = (maxHeight - h) / 2f
            val barRatio = (i + 0.5f) / barCount.toFloat()
            val color = if (progress > 0f && barRatio <= progress) activeColor else inactiveColor
            drawRoundRect(
                color = color,
                topLeft = Offset(x, y),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}

@Composable
private fun FamilyChatComposerBar(
    isRecording: Boolean,
    recordingDurationMs: Long,
    liveWaveform: List<Int>,
    liveAmplitude: Int,
    composerText: String,
    onTextChange: (String) -> Unit,
    onSendText: () -> Unit,
    onStartRecord: () -> Unit,
    onCancelRecord: () -> Unit,
    onSendVoice: () -> Unit
) {
    Surface(
        color = Color(0xFF161F28),
        tonalElevation = 4.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        if (isRecording) {
            ActiveRecordingBar(
                recordingDurationMs = recordingDurationMs,
                liveWaveform = liveWaveform,
                liveAmplitude = liveAmplitude,
                onCancel = onCancelRecord,
                onSend = onSendVoice
            )
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = composerText,
                    onValueChange = onTextChange,
                    placeholder = {
                        Text(
                            text = stringResource(R.string.comms_input_hint),
                            color = Color(0xFF94A3B8)
                        )
                    },
                    singleLine = false,
                    maxLines = 4,
                    shape = RoundedCornerShape(24.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Color(0xFF1F2833),
                        unfocusedContainerColor = Color(0xFF1F2833),
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = Color(0xFF6366F1),
                        unfocusedBorderColor = Color(0xFF334155),
                        cursorColor = Color(0xFF66FCF1)
                    ),
                    modifier = Modifier.weight(1f)
                )

                Spacer(modifier = Modifier.width(8.dp))

                if (composerText.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF6366F1))
                            .clickable { onSendText() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = stringResource(R.string.comms_btn_send_desc),
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF45A29E))
                            .clickable { onStartRecord() },
                        contentAlignment = Alignment.Center
                    ) {
                        MicIconCanvas(color = Color.White, modifier = Modifier.size(24.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveRecordingBar(
    recordingDurationMs: Long,
    liveWaveform: List<Int>,
    liveAmplitude: Int,
    onCancel: () -> Unit,
    onSend: () -> Unit
) {
    val infiniteTransition = rememberInfiniteTransition(label = "rec_pulse")
    val dotAlpha by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(550, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "rec_dot_alpha"
    )

    val displayBars = remember(liveWaveform, liveAmplitude) {
        val raw = if (liveWaveform.isEmpty()) listOf(liveAmplitude) else liveWaveform
        WalkieTalkieAudioManager.resampleWaveform(raw, 16)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(12.dp)
                .alpha(dotAlpha)
                .clip(CircleShape)
                .background(Color(0xFFEF4444))
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = WalkieTalkieAudioManager.formatDurationMs(recordingDurationMs),
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.width(10.dp))

        WaveformBarsCanvas(
            bars = displayBars,
            progress = 1f,
            activeColor = Color(0xFF66FCF1),
            inactiveColor = Color(0xFF45A29E).copy(alpha = 0.4f),
            modifier = Modifier
                .weight(1f)
                .height(28.dp)
        )

        Spacer(modifier = Modifier.width(8.dp))

        TextButton(onClick = onCancel) {
            Text(
                text = stringResource(R.string.comms_recording_cancel),
                color = Color(0xFFEF4444),
                fontWeight = FontWeight.SemiBold
            )
        }

        Button(
            onClick = onSend,
            shape = RoundedCornerShape(20.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF6366F1)),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.Send,
                contentDescription = stringResource(R.string.comms_recording_send),
                tint = Color.White,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = stringResource(R.string.comms_recording_send),
                color = Color.White,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun PauseIconCanvas(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val barW = size.width * 0.26f
        val barH = size.height * 0.78f
        val topY = (size.height - barH) / 2f
        val leftX = size.width * 0.20f
        val rightX = size.width * 0.54f
        val radius = CornerRadius(barW / 2f, barW / 2f)
        drawRoundRect(color = color, topLeft = Offset(leftX, topY), size = Size(barW, barH), cornerRadius = radius)
        drawRoundRect(color = color, topLeft = Offset(rightX, topY), size = Size(barW, barH), cornerRadius = radius)
    }
}

@Composable
private fun MicIconCanvas(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = 2.dp.toPx()
        val capsuleW = size.width * 0.36f
        val capsuleH = size.height * 0.50f
        val capsuleX = (size.width - capsuleW) / 2f
        val capsuleY = size.height * 0.12f
        drawRoundRect(
            color = color,
            topLeft = Offset(capsuleX, capsuleY),
            size = Size(capsuleW, capsuleH),
            cornerRadius = CornerRadius(capsuleW / 2f, capsuleW / 2f)
        )
        val arcPadding = size.width * 0.20f
        drawArc(
            color = color,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(arcPadding, size.height * 0.28f),
            size = Size(size.width - arcPadding * 2f, size.height * 0.44f),
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
        val centerX = size.width / 2f
        drawLine(
            color = color,
            start = Offset(centerX, size.height * 0.72f),
            end = Offset(centerX, size.height * 0.88f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
        drawLine(
            color = color,
            start = Offset(size.width * 0.34f, size.height * 0.88f),
            end = Offset(size.width * 0.66f, size.height * 0.88f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
    }
}

@Composable
private fun FamilyChatDateSeparator(label: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = Color(0xFF1F2833),
            border = BorderStroke(1.dp, Color(0xFF334155))
        ) {
            Text(
                text = label,
                color = Color(0xFFCBD5E1),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }
    }
}
