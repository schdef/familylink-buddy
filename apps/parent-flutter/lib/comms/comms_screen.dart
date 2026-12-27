import 'dart:async';
import 'dart:math' as math;
import 'package:flutter/material.dart';
import 'package:provider/provider.dart';
import '../l10n/app_strings.dart';
import '../pairing/pairing_repository.dart';
import '../volume/volume_repository.dart';
import 'chat_date_formatter.dart';
import 'chat_notification_service.dart';
import 'comms_models.dart';
import 'comms_repository.dart';
import 'walkie_talkie_audio_service.dart';

class CommsScreen extends StatefulWidget {
  final PairedDevice device;
  final String? localIpAddress;
  final WalkieTalkieAudioService? audioService;
  final CommsRepository? repository;
  final DateTime Function()? nowProvider;

  const CommsScreen({
    super.key,
    required this.device,
    this.localIpAddress,
    this.audioService,
    this.repository,
    this.nowProvider,
  });

  @override
  State<CommsScreen> createState() => _CommsScreenState();
}

class _CommsScreenState extends State<CommsScreen>
    with SingleTickerProviderStateMixin, WidgetsBindingObserver {
  static const List<String> _quickEmojis = ['❤️', '😂', '👍', '😮', '😢', '🙏'];

  late final CommsRepository _commsRepository;
  late final WalkieTalkieAudioService _audioService;
  late final bool _ownsRepository;

  final TextEditingController _textController = TextEditingController();
  final FocusNode _textFocusNode = FocusNode();
  final ScrollController _scrollController = ScrollController();

  late final AnimationController _pulseController;
  late final Animation<double> _pulseAnimation;

  Timer? _pollTimer;
  Timer? _recordingTimer;
  Timer? _playbackTimer;

  bool _isRecording = false;
  int _recordingElapsedMs = 0;
  final List<int> _recordingAmplitudes = [];

  String? _loadingAudioMessageId;
  String? _playingMessageId;
  bool _isAudioPlaying = false;
  int _playbackPositionMs = 0;
  int _playbackDurationMs = 0;

  int _lastMessageCount = 0;
  String? _lastNewestMessageId;
  int _lastMarkedReadTs = 0;
  bool _hasLoadedInitialMessages = false;
  String? _lastChimedChildMessageId;
  FamilyMessage? _editingMessage;
  late String _currentDayKey;

  DateTime _now() => widget.nowProvider?.call() ?? DateTime.now();

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _currentDayKey = ChatDateFormatter.dayKey(_now());
    _audioService = widget.audioService ??
        widget.repository?.audioService ??
        WalkieTalkieAudioService();
    _ownsRepository = widget.repository == null;
    _commsRepository = widget.repository ??
        CommsRepository(audioService: _audioService);

    ChatNotificationService.instance.setActiveChatDevice(widget.device.id);
    unawaited(
      ChatNotificationService.instance
          .cancelChatNotifications(deviceId: widget.device.id),
    );

    _commsRepository.setDiscoveryDependencies(deviceId: widget.device.id);
    final initialIp = _resolveEffectiveIp();
    if (initialIp != null && initialIp.isNotEmpty) {
      _commsRepository.localIpAddress = initialIp;
    }
    _commsRepository.addListener(_onRepositoryChanged);

    _pulseController = AnimationController(
      vsync: this,
      duration: const Duration(milliseconds: 700),
    );
    _pulseAnimation = Tween<double>(begin: 0.92, end: 1.12).animate(
      CurvedAnimation(parent: _pulseController, curve: Curves.easeInOut),
    );

    _textController.addListener(_onTextChanged);

    _fetchMessages(silent: false);
    _pollTimer = Timer.periodic(
      const Duration(milliseconds: 2500),
      (_) => _fetchMessages(silent: true),
    );
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) {
      _refreshCurrentDayIfNeeded();
    }
  }

  void _refreshCurrentDayIfNeeded() {
    if (!mounted) return;
    final nextKey = ChatDateFormatter.dayKey(_now());
    if (nextKey != _currentDayKey) {
      setState(() {
        _currentDayKey = nextKey;
      });
    }
  }

  String? _resolveEffectiveIp() {
    final repoIp = _commsRepository.localIpAddress;
    if (repoIp != null && repoIp.isNotEmpty) return repoIp;
    if (widget.localIpAddress != null && widget.localIpAddress!.isNotEmpty) {
      return widget.localIpAddress;
    }
    return widget.device.localIpAddress;
  }

  void _onTextChanged() {
    if (mounted) setState(() {});
  }

  void _onRepositoryChanged() {
    if (!mounted) return;
    final messages = _commsRepository.familyMessages;
    final count = messages.length;
    final newestId = messages.isNotEmpty ? messages.last.id : null;
    final isInitialPopulation =
        _lastMessageCount == 0 && _lastNewestMessageId == null;
    final hasNewNewestMessage =
        newestId != null && newestId != _lastNewestMessageId;
    if (!isInitialPopulation &&
        (count > _lastMessageCount || hasNewNewestMessage)) {
      WidgetsBinding.instance.addPostFrameCallback((_) => _scrollToBottom());
    }
    _lastMessageCount = count;
    _lastNewestMessageId = newestId;

    if (_commsRepository.isLoadingMessages) {
      return;
    }

    FamilyMessage? latestChildMsg;
    for (final m in messages) {
      if (!m.isFromParent) {
        if (latestChildMsg == null || m.timestamp >= latestChildMsg.timestamp) {
          latestChildMsg = m;
        }
      }
    }

    if (!_hasLoadedInitialMessages) {
      if (_commsRepository.isFamilyChatConnected ||
          _commsRepository.messagesError != null ||
          messages.isNotEmpty) {
        _lastChimedChildMessageId = latestChildMsg?.id;
        _hasLoadedInitialMessages = true;
      }
      return;
    }

    if (latestChildMsg != null &&
        latestChildMsg.id.isNotEmpty &&
        latestChildMsg.id != _lastChimedChildMessageId) {
      _lastChimedChildMessageId = latestChildMsg.id;
      unawaited(ChatNotificationService.instance.playIncomingChatChime());
    }
  }

  void _scrollToBottom() {
    if (!_scrollController.hasClients) return;
    if (_scrollController.offset > 0) {
      _scrollController.animateTo(
        0.0,
        duration: const Duration(milliseconds: 220),
        curve: Curves.easeOut,
      );
    }
  }

  Future<void> _fetchMessages({bool silent = false}) async {
    await _commsRepository.fetchFamilyMessages(
      widget.device.fcmToken,
      localIpAddress: _resolveEffectiveIp(),
      deviceId: widget.device.id,
      silent: silent,
    );
    if (!mounted) return;
    _refreshCurrentDayIfNeeded();
    _markMessagesReadIfNeeded();
  }

  void _markMessagesReadIfNeeded() {
    final messages = _commsRepository.familyMessages;
    if (messages.isEmpty && _commsRepository.unreadCount <= 0) return;

    int latestTs = 0;
    String latestChildId = '';
    int latestChildTs = 0;
    for (final m in messages) {
      if (m.timestamp > latestTs) {
        latestTs = m.timestamp;
      }
      if (!m.isFromParent && m.timestamp >= latestChildTs) {
        latestChildTs = m.timestamp;
        latestChildId = m.id;
      }
    }
    if (_commsRepository.unreadCount > 0 || latestTs > _lastMarkedReadTs) {
      if (latestTs > _lastMarkedReadTs) {
        _lastMarkedReadTs = latestTs;
      }
      unawaited(
        _commsRepository.markMessagesRead(
          widget.device.fcmToken,
          timestamp: latestTs > 0 ? latestTs : null,
          localIpAddress: _resolveEffectiveIp(),
        ),
      );
      unawaited(
        ChatNotificationService.instance.markMessageNotified(
          deviceId: widget.device.id,
          messageId: latestChildId,
          timestamp: latestChildTs > 0 ? latestChildTs : latestTs,
        ),
      );
      unawaited(
        ChatNotificationService.instance
            .cancelChatNotifications(deviceId: widget.device.id),
      );
      try {
        Provider.of<VolumeRepository>(context, listen: false)
            .clearUnreadChatCount();
      } catch (_) {}
    }
  }

  Future<void> _sendTextMessage() async {
    final text = _textController.text.trim();
    if (text.isEmpty) return;

    final strings = context.strings;
    final editing = _editingMessage;
    if (editing != null) {
      final ok = await _commsRepository.editFamilyMessage(
        widget.device.fcmToken,
        editing.id,
        text,
        localIpAddress: _resolveEffectiveIp(),
      );
      if (!mounted) return;
      if (ok) {
        setState(() {
          _editingMessage = null;
          _textController.clear();
        });
      } else {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(strings.editFailed),
            backgroundColor: const Color(0xFFEF4444),
          ),
        );
      }
      return;
    }

    _textController.clear();
    final ok = await _commsRepository.sendTextMessage(
      widget.device.fcmToken,
      text,
      localIpAddress: _resolveEffectiveIp(),
    );
    if (!mounted) return;
    if (!ok) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(strings.sendFailed),
          backgroundColor: const Color(0xFFEF4444),
        ),
      );
    }
    _scrollToBottom();
  }

  void _startEditingMessage(FamilyMessage msg) {
    setState(() {
      _editingMessage = msg;
      _textController.text = msg.text;
      _textController.selection = TextSelection.fromPosition(
        TextPosition(offset: _textController.text.length),
      );
    });
    _textFocusNode.requestFocus();
  }

  void _cancelEditing() {
    setState(() {
      _editingMessage = null;
      _textController.clear();
    });
  }

  Future<void> _toggleReaction(FamilyMessage msg, String emoji) async {
    final strings = context.strings;
    final ok = await _commsRepository.toggleReaction(
      widget.device.fcmToken,
      msg.id,
      emoji,
      localIpAddress: _resolveEffectiveIp(),
    );
    if (!mounted || ok) return;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(strings.reactFailed),
        backgroundColor: const Color(0xFFEF4444),
      ),
    );
  }

  void _showMessageActions(FamilyMessage msg) {
    if (msg.isSending) return;
    final strings = context.strings;
    final canReact = !msg.localFailed;
    final canEdit = msg.isFromParent && !msg.isVoice && !msg.localFailed;
    final canDelete = msg.isFromParent;

    if (!canReact && !canDelete) return;

    showModalBottomSheet<void>(
      context: context,
      useSafeArea: true,
      backgroundColor: const Color(0xFF1E293B),
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(20)),
      ),
      builder: (sheetCtx) {
        final parentReaction = msg.reactions['parent'];
        return SafeArea(
          top: false,
          child: Padding(
            padding: const EdgeInsets.fromLTRB(16, 14, 16, 16),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                if (canReact) ...[
                  Text(
                    strings.reactToMessage,
                    style: const TextStyle(
                      color: Color(0xFF94A3B8),
                      fontSize: 12,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                  const SizedBox(height: 10),
                  Row(
                    mainAxisAlignment: MainAxisAlignment.spaceAround,
                    children: _quickEmojis.map((emoji) {
                      final isSelected = parentReaction == emoji;
                      return InkWell(
                        key: ValueKey('react_emoji_${msg.id}_$emoji'),
                        borderRadius: BorderRadius.circular(22),
                        onTap: () {
                          Navigator.of(sheetCtx).pop();
                          unawaited(_toggleReaction(msg, emoji));
                        },
                        child: Container(
                          padding: const EdgeInsets.all(10),
                          decoration: BoxDecoration(
                            color: isSelected
                                ? const Color(0xFF6366F1).withValues(alpha: 0.28)
                                : const Color(0xFF0F172A),
                            shape: BoxShape.circle,
                            border: isSelected
                                ? Border.all(
                                    color: const Color(0xFF818CF8),
                                    width: 1.5,
                                  )
                                : null,
                          ),
                          child: Text(
                            emoji,
                            style: const TextStyle(fontSize: 22),
                          ),
                        ),
                      );
                    }).toList(),
                  ),
                  if (canEdit || canDelete) ...[
                    const SizedBox(height: 12),
                    const Divider(color: Color(0xFF334155)),
                  ],
                ],
                if (canEdit)
                  ListTile(
                    key: ValueKey('action_edit_msg_${msg.id}'),
                    leading: const Icon(
                      Icons.edit_rounded,
                      color: Color(0xFF818CF8),
                    ),
                    title: Text(
                      strings.editMessage,
                      style: const TextStyle(color: Colors.white),
                    ),
                    onTap: () {
                      Navigator.of(sheetCtx).pop();
                      _startEditingMessage(msg);
                    },
                  ),
                if (canDelete)
                  ListTile(
                    key: ValueKey('action_delete_msg_${msg.id}'),
                    leading: const Icon(
                      Icons.delete_outline_rounded,
                      color: Color(0xFFEF4444),
                    ),
                    title: Text(
                      strings.delete,
                      style: const TextStyle(color: Color(0xFFEF4444)),
                    ),
                    onTap: () {
                      Navigator.of(sheetCtx).pop();
                      unawaited(_confirmDeleteMessage(msg));
                    },
                  ),
              ],
            ),
          ),
        );
      },
    );
  }

  Future<void> _startRecording() async {
    final strings = context.strings;
    var hasPerm = await _audioService.hasRecordPermission();
    if (!hasPerm) {
      hasPerm = await _audioService.requestRecordPermission();
    }
    if (!mounted) return;

    if (!hasPerm) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(strings.micPermissionRequired),
          backgroundColor: const Color(0xFFEF4444),
        ),
      );
      return;
    }

    await _stopAudioPlayback();

    final started = await _audioService.startRecording();
    if (!mounted) return;
    if (!started) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(strings.micPermissionRequired),
          backgroundColor: const Color(0xFFEF4444),
        ),
      );
      return;
    }

    setState(() {
      _isRecording = true;
      _recordingElapsedMs = 0;
      _recordingAmplitudes.clear();
    });
    _pulseController.repeat(reverse: true);

    _recordingTimer?.cancel();
    _recordingTimer = Timer.periodic(
      const Duration(milliseconds: 100),
      (_) async {
        if (!mounted || !_isRecording) return;
        final amp = await _audioService.getRecordingAmplitude();
        if (!mounted || !_isRecording) return;
        setState(() {
          _recordingElapsedMs += 100;
          _recordingAmplitudes.add(amp.clamp(0, 100));
        });
      },
    );
  }

  Future<void> _cancelRecording() async {
    _recordingTimer?.cancel();
    _recordingTimer = null;
    _pulseController.stop();
    _pulseController.reset();

    await _audioService.cancelRecording();
    if (!mounted) return;
    setState(() {
      _isRecording = false;
      _recordingElapsedMs = 0;
      _recordingAmplitudes.clear();
    });
  }

  Future<void> _stopAndSendRecording() async {
    final strings = context.strings;
    _recordingTimer?.cancel();
    _recordingTimer = null;
    _pulseController.stop();
    _pulseController.reset();

    final capturedSamples = List<int>.from(_recordingAmplitudes);
    final result = await _audioService.stopRecording();

    if (!mounted) return;
    setState(() {
      _isRecording = false;
      _recordingElapsedMs = 0;
      _recordingAmplitudes.clear();
    });

    if (result == null || result.durationMs < 400 || result.audioBase64.isEmpty) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(strings.recordingTooShort),
          backgroundColor: const Color(0xFFF59E0B),
        ),
      );
      return;
    }

    final waveform = _resampleWaveform(capturedSamples, targetCount: 24);
    final ok = await _commsRepository.sendVoiceMessage(
      widget.device.fcmToken,
      audioBase64: result.audioBase64,
      durationMs: result.durationMs,
      waveform: waveform,
      localIpAddress: _resolveEffectiveIp(),
    );

    if (!mounted) return;
    if (!ok) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(strings.sendFailed),
          backgroundColor: const Color(0xFFEF4444),
        ),
      );
    }
    _scrollToBottom();
  }

  List<int> _resampleWaveform(List<int> samples, {int targetCount = 24}) {
    if (samples.isEmpty) {
      return List<int>.generate(
        targetCount,
        (i) => 22 + ((i * 19) % 55),
      );
    }
    if (samples.length == targetCount) {
      return samples.map((v) => v.clamp(8, 100)).toList();
    }
    final result = <int>[];
    for (int i = 0; i < targetCount; i++) {
      final start = (i * samples.length) ~/ targetCount;
      final end = math.max(start + 1, ((i + 1) * samples.length) ~/ targetCount);
      int maxVal = 0;
      for (int j = start; j < end && j < samples.length; j++) {
        if (samples[j] > maxVal) maxVal = samples[j];
      }
      result.add(maxVal.clamp(8, 100));
    }
    return result;
  }

  Future<void> _toggleVoicePlayback(FamilyMessage msg) async {
    if (_loadingAudioMessageId == msg.id) return;

    if (_playingMessageId == msg.id && _isAudioPlaying) {
      await _audioService.pauseAudio();
      _playbackTimer?.cancel();
      if (!mounted) return;
      setState(() {
        _isAudioPlaying = false;
      });
      return;
    }

    if (_playingMessageId == msg.id && !_isAudioPlaying) {
      final resumed = await _audioService.playAudio(messageId: msg.id);
      if (!mounted) return;
      if (resumed) {
        setState(() {
          _isAudioPlaying = true;
        });
        _startPlaybackPolling();
      }
      return;
    }

    setState(() {
      _loadingAudioMessageId = msg.id;
    });

    final base64Audio = await _commsRepository.fetchVoiceAudioBase64(
      widget.device.fcmToken,
      msg.id,
      localIpAddress: _resolveEffectiveIp(),
    );

    if (!mounted) return;
    if (base64Audio == null || base64Audio.isEmpty) {
      setState(() {
        _loadingAudioMessageId = null;
      });
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(context.strings.sendFailed),
          backgroundColor: const Color(0xFFEF4444),
        ),
      );
      return;
    }

    final started = await _audioService.playAudio(
      messageId: msg.id,
      audioBase64: base64Audio,
    );

    if (!mounted) return;
    setState(() {
      _loadingAudioMessageId = null;
      if (started) {
        _playingMessageId = msg.id;
        _isAudioPlaying = true;
        _playbackPositionMs = 0;
        _playbackDurationMs = msg.durationMs > 0 ? msg.durationMs : 1000;
      }
    });

    if (started) {
      _startPlaybackPolling();
    }
  }

  void _startPlaybackPolling() {
    _playbackTimer?.cancel();
    _playbackTimer = Timer.periodic(
      const Duration(milliseconds: 200),
      (_) async {
        if (!mounted) {
          _playbackTimer?.cancel();
          return;
        }
        final status = await _audioService.getPlaybackStatus();
        if (!mounted) return;
        if (!status.isPlaying && status.currentMessageId == null) {
          _playbackTimer?.cancel();
          setState(() {
            _playingMessageId = null;
            _isAudioPlaying = false;
            _playbackPositionMs = 0;
            _playbackDurationMs = 0;
          });
        } else {
          setState(() {
            _isAudioPlaying = status.isPlaying;
            _playbackPositionMs = status.positionMs;
            if (status.durationMs > 0) {
              _playbackDurationMs = status.durationMs;
            }
          });
          if (!status.isPlaying) {
            _playbackTimer?.cancel();
          }
        }
      },
    );
  }

  Future<void> _stopAudioPlayback() async {
    _playbackTimer?.cancel();
    _playbackTimer = null;
    if (_playingMessageId != null || _isAudioPlaying) {
      await _audioService.stopAudio();
      if (mounted) {
        setState(() {
          _playingMessageId = null;
          _isAudioPlaying = false;
          _playbackPositionMs = 0;
          _playbackDurationMs = 0;
        });
      }
    }
  }

  Future<void> _confirmDeleteMessage(FamilyMessage msg) async {
    if (!msg.isFromParent) return;
    final strings = context.strings;

    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: const Color(0xFF1E293B),
        title: Text(
          strings.deleteMessageTitle,
          style: const TextStyle(color: Colors.white),
        ),
        content: Text(
          strings.deleteMessageConfirm,
          style: const TextStyle(color: Color(0xFF94A3B8)),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(ctx).pop(false),
            child: Text(strings.cancel),
          ),
          TextButton(
            key: const ValueKey('btn_confirm_delete_message'),
            onPressed: () => Navigator.of(ctx).pop(true),
            child: Text(
              strings.delete,
              style: const TextStyle(color: Color(0xFFEF4444)),
            ),
          ),
        ],
      ),
    );

    if (confirmed != true || !mounted) return;

    if (_playingMessageId == msg.id) {
      await _stopAudioPlayback();
    }

    final deleted = await _commsRepository.deleteFamilyMessage(
      widget.device.fcmToken,
      msg.id,
      localIpAddress: _resolveEffectiveIp(),
    );

    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(deleted ? strings.messageDeleted : strings.deleteFailed),
        backgroundColor:
            deleted ? const Color(0xFF10B981) : const Color(0xFFEF4444),
      ),
    );
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    if (ChatNotificationService.instance.activeChatDeviceId ==
        widget.device.id) {
      ChatNotificationService.instance.setActiveChatDevice(null);
    }
    _pollTimer?.cancel();
    _recordingTimer?.cancel();
    _playbackTimer?.cancel();
    if (_isRecording) {
      unawaited(_audioService.cancelRecording());
    }
    unawaited(_audioService.stopAudio());
    _pulseController.dispose();
    _textController.removeListener(_onTextChanged);
    _textController.dispose();
    _textFocusNode.dispose();
    _scrollController.dispose();
    _commsRepository.removeListener(_onRepositoryChanged);
    if (_ownsRepository) {
      _commsRepository.dispose();
    }
    super.dispose();
  }

  String _formatClockTime(int timestampMs) {
    final dt = DateTime.fromMillisecondsSinceEpoch(timestampMs);
    final hh = dt.hour.toString().padLeft(2, '0');
    final mm = dt.minute.toString().padLeft(2, '0');
    return '$hh:$mm';
  }

  @override
  Widget build(BuildContext context) {
    final strings = context.strings;
    final theme = Theme.of(context);

    return ChangeNotifierProvider<CommsRepository>.value(
      value: _commsRepository,
      child: Consumer<CommsRepository>(
        builder: (context, repo, _) {
          final messages = repo.familyMessages;
          final effectiveIp = _resolveEffectiveIp();
          final isOnline = repo.isFamilyChatConnected;

          return Scaffold(
            backgroundColor: theme.scaffoldBackgroundColor,
            appBar: AppBar(
              backgroundColor: const Color(0xFF1E293B),
              elevation: 0,
              title: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    widget.device.name,
                    style: const TextStyle(
                      fontSize: 17,
                      fontWeight: FontWeight.bold,
                    ),
                    overflow: TextOverflow.ellipsis,
                  ),
                  const SizedBox(height: 2),
                  Row(
                    children: [
                      Container(
                        width: 8,
                        height: 8,
                        decoration: BoxDecoration(
                          color: isOnline
                              ? const Color(0xFF10B981)
                              : const Color(0xFFF59E0B),
                          shape: BoxShape.circle,
                        ),
                      ),
                      const SizedBox(width: 6),
                      Expanded(
                        child: Text(
                          isOnline
                              ? '${strings.walkieTalkieTitle} • ${strings.online}'
                              : '${strings.walkieTalkieTitle}${effectiveIp != null && effectiveIp.isNotEmpty ? ' • $effectiveIp' : ''}',
                          style: const TextStyle(
                            color: Color(0xFF94A3B8),
                            fontSize: 12,
                            fontWeight: FontWeight.normal,
                          ),
                          overflow: TextOverflow.ellipsis,
                        ),
                      ),
                    ],
                  ),
                ],
              ),
              actions: [
                IconButton(
                  key: const ValueKey('btn_refresh_messages'),
                  icon: const Icon(Icons.refresh_rounded),
                  tooltip: strings.refresh,
                  onPressed: () => _fetchMessages(silent: false),
                ),
              ],
            ),
            body: Column(
              children: [
                Expanded(
                  child: _buildChatBody(context, repo, messages, strings),
                ),
                _buildComposer(context, strings),
              ],
            ),
          );
        },
      ),
    );
  }

  Widget _buildChatBody(
    BuildContext context,
    CommsRepository repo,
    List<FamilyMessage> messages,
    AppStrings strings,
  ) {
    if (messages.isEmpty && repo.isLoadingMessages) {
      return const Center(
        child: CircularProgressIndicator(color: Color(0xFF6366F1)),
      );
    }

    if (messages.isEmpty) {
      return Center(
        child: Padding(
          padding: const EdgeInsets.all(32),
          child: Column(
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              Container(
                padding: const EdgeInsets.all(20),
                decoration: BoxDecoration(
                  color: const Color(0xFF6366F1).withValues(alpha: 0.14),
                  shape: BoxShape.circle,
                ),
                child: const Icon(
                  Icons.forum_rounded,
                  color: Color(0xFF818CF8),
                  size: 44,
                ),
              ),
              const SizedBox(height: 18),
              Text(
                strings.noFamilyMessagesTitle,
                textAlign: TextAlign.center,
                style: const TextStyle(
                  color: Colors.white,
                  fontSize: 18,
                  fontWeight: FontWeight.bold,
                ),
              ),
              const SizedBox(height: 8),
              Text(
                strings.noFamilyMessagesSubtitle,
                textAlign: TextAlign.center,
                style: const TextStyle(
                  color: Color(0xFF94A3B8),
                  fontSize: 14,
                ),
              ),
            ],
          ),
        ),
      );
    }

    final timelineItems = ChatDateFormatter.buildReversedTimeline(
      messages,
      strings: strings,
      now: _now(),
    );

    return ListView.builder(
      key: const ValueKey('family_chat_list'),
      controller: _scrollController,
      reverse: true,
      padding: const EdgeInsets.fromLTRB(14, 16, 14, 6),
      itemCount: timelineItems.length,
      itemBuilder: (context, index) {
        final item = timelineItems[index];
        return switch (item) {
          ChatDateSeparatorItem() => _buildDateSeparator(context, item),
          ChatMessageItem() =>
            _buildMessageBubble(context, repo, item.message, strings),
        };
      },
    );
  }

  Widget _buildDateSeparator(
    BuildContext context,
    ChatDateSeparatorItem item,
  ) {
    final colorScheme = Theme.of(context).colorScheme;
    final textTheme = Theme.of(context).textTheme;
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 10),
      child: Center(
        child: Container(
          key: ValueKey('chat_date_separator_${item.dayKey}'),
          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 4),
          decoration: BoxDecoration(
            color: colorScheme.surfaceContainerHighest.withValues(alpha: 0.92),
            borderRadius: BorderRadius.circular(999),
            border: Border.all(
              color: colorScheme.outlineVariant.withValues(alpha: 0.5),
            ),
          ),
          child: Text(
            item.label,
            style: textTheme.labelSmall?.copyWith(
              color: colorScheme.onSurfaceVariant,
              fontWeight: FontWeight.w600,
              letterSpacing: 0.2,
            ),
          ),
        ),
      ),
    );
  }

  Widget _buildMessageBubble(
    BuildContext context,
    CommsRepository repo,
    FamilyMessage msg,
    AppStrings strings,
  ) {
    final isParent = msg.isFromParent;
    final maxBubbleWidth = MediaQuery.of(context).size.width * 0.78;

    final bubbleDecoration = BoxDecoration(
      gradient: isParent
          ? const LinearGradient(
              colors: [Color(0xFF4F46E5), Color(0xFF6366F1)],
              begin: Alignment.topLeft,
              end: Alignment.bottomRight,
            )
          : null,
      color: isParent ? null : const Color(0xFF1E293B),
      border: isParent
          ? null
          : Border.all(color: const Color(0xFF334155), width: 1),
      borderRadius: BorderRadius.only(
        topLeft: const Radius.circular(18),
        topRight: const Radius.circular(18),
        bottomLeft: Radius.circular(isParent ? 18 : 4),
        bottomRight: Radius.circular(isParent ? 4 : 18),
      ),
    );

    final Map<String, List<String>> groupedReactions = {};
    msg.reactions.forEach((role, emoji) {
      if (emoji.trim().isEmpty) return;
      groupedReactions.putIfAbsent(emoji, () => []).add(role);
    });

    return Align(
      alignment: isParent ? Alignment.centerRight : Alignment.centerLeft,
      child: Padding(
        padding: const EdgeInsets.only(bottom: 10),
        child: Column(
          crossAxisAlignment:
              isParent ? CrossAxisAlignment.end : CrossAxisAlignment.start,
          mainAxisSize: MainAxisSize.min,
          children: [
            GestureDetector(
              onTap: () => _showMessageActions(msg),
              onLongPress: () => _showMessageActions(msg),
              child: Container(
                key: ValueKey('msg_bubble_${msg.id}'),
                constraints: BoxConstraints(maxWidth: maxBubbleWidth),
                padding:
                    const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
                decoration: bubbleDecoration,
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    if (msg.isVoice)
                      _buildVoiceContent(msg, isParent, strings)
                    else
                      Text(
                        msg.text,
                        style: const TextStyle(
                          color: Colors.white,
                          fontSize: 15,
                          height: 1.35,
                        ),
                      ),
                    const SizedBox(height: 5),
                    Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        Text(
                          _formatClockTime(msg.timestamp),
                          style: TextStyle(
                            color: isParent
                                ? Colors.white.withValues(alpha: 0.75)
                                : const Color(0xFF94A3B8),
                            fontSize: 11,
                          ),
                        ),
                        if (msg.isEdited) ...[
                          Text(
                            ' • ${strings.editedLabel}',
                            key: ValueKey('edited_label_${msg.id}'),
                            style: TextStyle(
                              color: isParent
                                  ? Colors.white.withValues(alpha: 0.75)
                                  : const Color(0xFF94A3B8),
                              fontSize: 11,
                              fontStyle: FontStyle.italic,
                            ),
                          ),
                        ],
                        if (msg.isSending) ...[
                          const SizedBox(width: 6),
                          SizedBox(
                            width: 11,
                            height: 11,
                            child: CircularProgressIndicator(
                              strokeWidth: 1.6,
                              color: Colors.white.withValues(alpha: 0.85),
                            ),
                          ),
                        ] else if (msg.localFailed) ...[
                          const SizedBox(width: 6),
                          const Icon(
                            Icons.error_outline_rounded,
                            color: Color(0xFFFCA5A5),
                            size: 14,
                          ),
                        ] else if (isParent) ...[
                          const SizedBox(width: 4),
                          Builder(
                            builder: (_) {
                              final receiptStatus = repo.receiptStatusFor(msg);
                              final (
                                IconData iconData,
                                Color iconColor,
                                String tooltip,
                              ) = switch (receiptStatus) {
                                MessageReceiptStatus.read => (
                                  Icons.done_all_rounded,
                                  const Color(0xFF53BDEB),
                                  strings.chatReceiptRead,
                                ),
                                MessageReceiptStatus.delivered => (
                                  Icons.done_all_rounded,
                                  const Color(0xFF94A3B8),
                                  strings.chatReceiptDelivered,
                                ),
                                _ => (
                                  Icons.done_rounded,
                                  const Color(0xFF94A3B8),
                                  strings.chatReceiptSent,
                                ),
                              };
                              return Tooltip(
                                message: tooltip,
                                child: Icon(
                                  iconData,
                                  key: ValueKey('msg_receipt_${msg.id}'),
                                  size: 15,
                                  color: iconColor,
                                ),
                              );
                            },
                          ),
                        ],
                        if (isParent) ...[
                          const SizedBox(width: 8),
                          InkWell(
                            key: ValueKey('delete_msg_${msg.id}'),
                            borderRadius: BorderRadius.circular(10),
                            onTap: () => _confirmDeleteMessage(msg),
                            child: Padding(
                              padding: const EdgeInsets.all(2),
                              child: Icon(
                                Icons.delete_outline_rounded,
                                size: 15,
                                color: Colors.white.withValues(alpha: 0.75),
                              ),
                            ),
                          ),
                        ],
                      ],
                    ),
                  ],
                ),
              ),
            ),
            if (groupedReactions.isNotEmpty)
              Padding(
                key: ValueKey('reaction_pills_${msg.id}'),
                padding: const EdgeInsets.only(top: 4),
                child: Wrap(
                  spacing: 6,
                  runSpacing: 4,
                  children: groupedReactions.entries.map((entry) {
                    final emoji = entry.key;
                    final reactors = entry.value;
                    final reactedByParent = reactors.contains('parent');
                    return InkWell(
                      key: ValueKey('reaction_pill_${msg.id}_$emoji'),
                      borderRadius: BorderRadius.circular(12),
                      onTap: () => _toggleReaction(msg, emoji),
                      child: Container(
                        padding: const EdgeInsets.symmetric(
                          horizontal: 8,
                          vertical: 3,
                        ),
                        decoration: BoxDecoration(
                          color: reactedByParent
                              ? const Color(0xFF6366F1).withValues(alpha: 0.25)
                              : const Color(0xFF1E293B),
                          borderRadius: BorderRadius.circular(12),
                          border: Border.all(
                            color: reactedByParent
                                ? const Color(0xFF818CF8)
                                : const Color(0xFF334155),
                            width: 1,
                          ),
                        ),
                        child: Text(
                          reactors.length > 1
                              ? '$emoji ${reactors.length}'
                              : emoji,
                          style: const TextStyle(
                            color: Colors.white,
                            fontSize: 12,
                          ),
                        ),
                      ),
                    );
                  }).toList(),
                ),
              ),
          ],
        ),
      ),
    );
  }

  Widget _buildVoiceContent(
    FamilyMessage msg,
    bool isParent,
    AppStrings strings,
  ) {
    final isLoading = _loadingAudioMessageId == msg.id;
    final isThisPlaying = _playingMessageId == msg.id && _isAudioPlaying;
    final isThisPaused = _playingMessageId == msg.id && !_isAudioPlaying;

    final double progress;
    if ((isThisPlaying || isThisPaused) && _playbackDurationMs > 0) {
      progress = (_playbackPositionMs / _playbackDurationMs).clamp(0.0, 1.0);
    } else {
      progress = 0.0;
    }

    final bars = _resampleWaveform(msg.waveform, targetCount: 24);
    final playedCount = (progress * bars.length).floor();

    final durationLabel = (isThisPlaying || isThisPaused) && _playbackPositionMs > 0
        ? FamilyMessage.formatDurationMs(_playbackPositionMs)
        : msg.formattedDuration;

    return Row(
      mainAxisSize: MainAxisSize.min,
      children: [
        InkWell(
          key: ValueKey('voice_play_${msg.id}'),
          borderRadius: BorderRadius.circular(22),
          onTap: () => _toggleVoicePlayback(msg),
          child: Container(
            width: 38,
            height: 38,
            decoration: BoxDecoration(
              color: isParent
                  ? Colors.white.withValues(alpha: 0.22)
                  : const Color(0xFF6366F1).withValues(alpha: 0.22),
              shape: BoxShape.circle,
            ),
            child: isLoading
                ? const Padding(
                    padding: EdgeInsets.all(9),
                    child: CircularProgressIndicator(
                      strokeWidth: 2,
                      color: Colors.white,
                    ),
                  )
                : Icon(
                    isThisPlaying ? Icons.pause_rounded : Icons.play_arrow_rounded,
                    color: Colors.white,
                    size: 24,
                  ),
          ),
        ),
        const SizedBox(width: 10),
        Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          mainAxisSize: MainAxisSize.min,
          children: [
            SizedBox(
              height: 26,
              child: Row(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.center,
                children: List.generate(bars.length, (i) {
                  final val = bars[i].clamp(10, 100);
                  final height = 4.0 + (val / 100.0) * 20.0;
                  final isPlayed = i < playedCount;
                  final Color barColor;
                  if (isPlayed) {
                    barColor = isParent
                        ? Colors.white
                        : const Color(0xFF818CF8);
                  } else {
                    barColor = isParent
                        ? Colors.white.withValues(alpha: 0.42)
                        : const Color(0xFF475569);
                  }
                  return Container(
                    width: 2.5,
                    height: height,
                    margin: const EdgeInsets.symmetric(horizontal: 1.2),
                    decoration: BoxDecoration(
                      color: barColor,
                      borderRadius: BorderRadius.circular(2),
                    ),
                  );
                }),
              ),
            ),
            const SizedBox(height: 4),
            Text(
              '$durationLabel • ${strings.voiceMessageLabel}',
              style: TextStyle(
                color: isParent
                    ? Colors.white.withValues(alpha: 0.85)
                    : const Color(0xFF94A3B8),
                fontSize: 11,
                fontWeight: FontWeight.w500,
              ),
            ),
          ],
        ),
      ],
    );
  }

  Widget _buildComposer(BuildContext context, AppStrings strings) {
    return Container(
      decoration: const BoxDecoration(
        color: Color(0xFF1E293B),
        border: Border(
          top: BorderSide(color: Color(0xFF334155), width: 1),
        ),
      ),
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
      child: SafeArea(
        top: false,
        child: _isRecording
            ? _buildRecordingBar(strings)
            : _buildIdleInputBar(strings),
      ),
    );
  }

  Widget _buildIdleInputBar(AppStrings strings) {
    final hasText = _textController.text.trim().isNotEmpty;
    final editing = _editingMessage;

    return Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        if (editing != null)
          Container(
            key: const ValueKey('editing_banner'),
            margin: const EdgeInsets.only(bottom: 8),
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
            decoration: BoxDecoration(
              color: const Color(0xFF0F172A),
              borderRadius: BorderRadius.circular(12),
              border: Border.all(
                color: const Color(0xFF6366F1).withValues(alpha: 0.5),
              ),
            ),
            child: Row(
              children: [
                const Icon(
                  Icons.edit_rounded,
                  color: Color(0xFF818CF8),
                  size: 16,
                ),
                const SizedBox(width: 8),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Text(
                        strings.editMessage,
                        style: const TextStyle(
                          color: Color(0xFF818CF8),
                          fontSize: 11,
                          fontWeight: FontWeight.bold,
                        ),
                      ),
                      Text(
                        editing.text,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: const TextStyle(
                          color: Color(0xFF94A3B8),
                          fontSize: 12,
                        ),
                      ),
                    ],
                  ),
                ),
                IconButton(
                  key: const ValueKey('btn_cancel_edit'),
                  constraints: const BoxConstraints(),
                  padding: EdgeInsets.zero,
                  icon: const Icon(
                    Icons.close_rounded,
                    color: Color(0xFF94A3B8),
                    size: 18,
                  ),
                  onPressed: _cancelEditing,
                ),
              ],
            ),
          ),
        Row(
          children: [
            Expanded(
              child: TextField(
                key: const ValueKey('chat_text_input'),
                controller: _textController,
                focusNode: _textFocusNode,
                textInputAction: TextInputAction.send,
                onSubmitted: (_) => _sendTextMessage(),
                maxLines: 4,
                minLines: 1,
                style: const TextStyle(color: Colors.white, fontSize: 15),
                decoration: InputDecoration(
                  hintText: editing != null
                      ? strings.editMessageHint
                      : strings.chatInputHint,
                  hintStyle: const TextStyle(color: Color(0xFF64748B)),
                  filled: true,
                  fillColor: const Color(0xFF0F172A),
                  contentPadding: const EdgeInsets.symmetric(
                    horizontal: 16,
                    vertical: 10,
                  ),
                  border: OutlineInputBorder(
                    borderRadius: BorderRadius.circular(24),
                    borderSide: const BorderSide(color: Color(0xFF334155)),
                  ),
                  enabledBorder: OutlineInputBorder(
                    borderRadius: BorderRadius.circular(24),
                    borderSide: const BorderSide(color: Color(0xFF334155)),
                  ),
                  focusedBorder: OutlineInputBorder(
                    borderRadius: BorderRadius.circular(24),
                    borderSide: const BorderSide(color: Color(0xFF6366F1)),
                  ),
                ),
              ),
            ),
            const SizedBox(width: 10),
            if (hasText || editing != null)
              Material(
                color: const Color(0xFF6366F1),
                shape: const CircleBorder(),
                child: IconButton(
                  key: const ValueKey('btn_send_text'),
                  icon: Icon(
                    editing != null ? Icons.check_rounded : Icons.send_rounded,
                    color: Colors.white,
                  ),
                  onPressed: _sendTextMessage,
                ),
              )
            else
              Material(
                color: const Color(0xFF6366F1),
                shape: const CircleBorder(),
                child: IconButton(
                  key: const ValueKey('btn_record_voice'),
                  tooltip: strings.tapMicToRecord,
                  icon: const Icon(Icons.mic_rounded, color: Colors.white),
                  onPressed: _startRecording,
                ),
              ),
          ],
        ),
      ],
    );
  }

  Widget _buildRecordingBar(AppStrings strings) {
    final elapsedText = FamilyMessage.formatDurationMs(_recordingElapsedMs);
    final recentSamples = _recordingAmplitudes.length > 14
        ? _recordingAmplitudes.sublist(_recordingAmplitudes.length - 14)
        : _recordingAmplitudes;

    return Row(
      key: const ValueKey('recording_bar'),
      children: [
        IconButton(
          key: const ValueKey('btn_cancel_recording'),
          icon: const Icon(Icons.delete_outline_rounded, color: Color(0xFFEF4444)),
          tooltip: strings.cancel,
          onPressed: _cancelRecording,
        ),
        ScaleTransition(
          scale: _pulseAnimation,
          child: Container(
            width: 12,
            height: 12,
            decoration: const BoxDecoration(
              color: Color(0xFFEF4444),
              shape: BoxShape.circle,
            ),
          ),
        ),
        const SizedBox(width: 10),
        Text(
          elapsedText,
          style: const TextStyle(
            color: Colors.white,
            fontSize: 15,
            fontWeight: FontWeight.bold,
          ),
        ),
        const SizedBox(width: 10),
        Expanded(
          child: SizedBox(
            height: 24,
            child: Row(
              mainAxisAlignment: MainAxisAlignment.center,
              children: recentSamples.isEmpty
                  ? [
                      Flexible(
                        child: Text(
                          strings.recordingLabel,
                          style: const TextStyle(
                            color: Color(0xFFFCA5A5),
                            fontSize: 13,
                          ),
                          overflow: TextOverflow.ellipsis,
                        ),
                      ),
                    ]
                  : recentSamples.map((amp) {
                      final h = 4.0 + (amp.clamp(5, 100) / 100.0) * 18.0;
                      return Container(
                        width: 3,
                        height: h,
                        margin: const EdgeInsets.symmetric(horizontal: 1.5),
                        decoration: BoxDecoration(
                          color: const Color(0xFFEF4444),
                          borderRadius: BorderRadius.circular(2),
                        ),
                      );
                    }).toList(),
            ),
          ),
        ),
        const SizedBox(width: 8),
        Material(
          color: const Color(0xFF10B981),
          shape: const CircleBorder(),
          child: IconButton(
            key: const ValueKey('btn_send_voice'),
            icon: const Icon(Icons.send_rounded, color: Colors.white),
            onPressed: _stopAndSendRecording,
          ),
        ),
      ],
    );
  }
}
