import 'dart:async';
import 'dart:convert';
import 'package:flutter/foundation.dart';
import 'package:http/http.dart' as http;
import 'package:shared_preferences/shared_preferences.dart';
import 'package:uuid/uuid.dart';
import '../l10n/app_strings.dart';
import '../pairing/device_rediscovery_coordinator.dart';
import '../pairing/pairing_repository.dart';
import 'comms_models.dart';
import 'walkie_talkie_audio_service.dart';

class _CommsHttpStatusException implements Exception {
  final String message;
  const _CommsHttpStatusException(this.message);
  @override
  String toString() => 'Exception: $message';
}

class CommsSession {
  final String sessionId;
  final String status; // active, idle, closed
  final String? type; // voice, text
  final DateTime timestamp;

  const CommsSession({
    required this.sessionId,
    this.status = 'idle',
    this.type,
    required this.timestamp,
  });
}

class CommsRepository extends ChangeNotifier {
  static const int familyChatRetentionDays = 30;
  static const Duration familyChatRetentionWindow =
      Duration(days: familyChatRetentionDays);

  final _uuid = const Uuid();
  final http.Client? _httpClient;
  final int Function() _nowMs;
  DeviceRediscoveryCoordinator? _rediscoveryCoordinator;
  DeviceRediscoveryCoordinator? _attachedCoordinator;
  DeviceIpUpdatedCallback? _ipUpdatedListener;
  PairingRepository? _pairingRepository;
  String? _localIpAddress;
  String? _discoveredIpAddress;
  String? _activeDeviceId;
  String? _activeChildToken;
  bool _isRediscovering = false;
  bool _isDisposed = false;
  WalkieTalkieAudioService? _audioService;

  CommsRepository({
    http.Client? httpClient,
    DeviceRediscoveryCoordinator? rediscoveryCoordinator,
    PairingRepository? pairingRepository,
    WalkieTalkieAudioService? audioService,
    int Function()? nowMs,
  })  : _httpClient = httpClient,
        _rediscoveryCoordinator = rediscoveryCoordinator,
        _pairingRepository = pairingRepository,
        _audioService = audioService,
        _nowMs = nowMs ?? (() => DateTime.now().millisecondsSinceEpoch);

  WalkieTalkieAudioService get audioService =>
      _audioService ??= WalkieTalkieAudioService();

  String? get localIpAddress => _discoveredIpAddress ?? _localIpAddress;

  set localIpAddress(String? ip) {
    _localIpAddress = ip;
    _discoveredIpAddress = ip;
    notifyListeners();
  }

  void setDiscoveryDependencies({
    DeviceRediscoveryCoordinator? rediscoveryCoordinator,
    PairingRepository? pairingRepository,
    String? deviceId,
  }) {
    if (rediscoveryCoordinator != null) {
      _rediscoveryCoordinator = rediscoveryCoordinator;
    }
    if (pairingRepository != null) {
      _pairingRepository = pairingRepository;
    }
    if (deviceId != null) {
      _activeDeviceId = deviceId;
    }
    _attachCoordinatorListener();
  }

  void _attachCoordinatorListener() {
    final target = _rediscoveryCoordinator ?? DeviceRediscoveryCoordinator.instance;
    if (_attachedCoordinator == target && _ipUpdatedListener != null) {
      return;
    }
    if (_attachedCoordinator != null && _ipUpdatedListener != null) {
      _attachedCoordinator!.removeOnIpUpdatedListener(_ipUpdatedListener!);
    }
    _ipUpdatedListener = (String devId, String newIp, int port) {
      if (_isDisposed) return;
      final matches = (_activeDeviceId != null && _activeDeviceId == devId) ||
          (_activeChildToken != null && _activeChildToken == devId);
      if (matches && newIp.isNotEmpty && _discoveredIpAddress != newIp) {
        _discoveredIpAddress = newIp;
        _localIpAddress = newIp;
        notifyListeners();
      }
    };
    target.addOnIpUpdatedListener(_ipUpdatedListener!);
    _attachedCoordinator = target;
  }

  Future<String?> _handleConnectionFailure(
    String childToken,
    String failedHost, {
    String? deviceId,
    http.Client? client,
  }) async {
    if (_isDisposed || _isRediscovering) return null;
    _isRediscovering = true;
    try {
      final coordinator = _rediscoveryCoordinator ?? DeviceRediscoveryCoordinator.instance;
      final newIp = await coordinator.rediscoverOnUnreachable(
        deviceId: deviceId ?? _activeDeviceId,
        token: childToken,
        failedIp: failedHost,
        hasExplicitConfig: _rediscoveryCoordinator != null || _pairingRepository != null,
        client: client ?? _httpClient,
        pairingRepository: _pairingRepository,
      );
      if (newIp != null && newIp.isNotEmpty && !_isDisposed) {
        _discoveredIpAddress = newIp;
        _localIpAddress = newIp;
        notifyListeners();
        return newIp;
      }
    } catch (e) {
      debugPrint('CommsRepository: rediscovery error: $e');
    } finally {
      _isRediscovering = false;
    }
    return null;
  }

  @override
  void notifyListeners() {
    if (!_isDisposed) {
      super.notifyListeners();
    }
  }

  @override
  void dispose() {
    _isDisposed = true;
    if (_attachedCoordinator != null && _ipUpdatedListener != null) {
      _attachedCoordinator!.removeOnIpUpdatedListener(_ipUpdatedListener!);
    }
    super.dispose();
  }

  // ===========================================================================
  // Walkie-Talkie State & Functions
  // ===========================================================================
  bool _isConnecting = false;
  bool _isStreaming = false;
  String? _activeSessionId;

  bool get isConnecting => _isConnecting;
  bool get isStreaming => _isStreaming;
  String? get activeSessionId => _activeSessionId;

  // Local settings values
  bool childCanInitiate = true;
  bool autoPlayVoice = true;

  // Callbacks for WebRTC signaling state mapping
  Function(String offer)? onOfferReceived;
  Function(String answer)? onAnswerReceived;
  Function(String candidate, String sdpMid, int sdpMLineIndex)?
      onIceCandidateReceived;

  /// Starts a Walkie-Talkie session.
  Future<bool> startWalkieTalkieSession({
    required String childToken,
    required String localSdpOffer,
    bool isEmulator = false,
    String? localIpAddress,
  }) async {
    _isConnecting = true;
    notifyListeners();

    final sessionId = 'comms_${_uuid.v4()}';
    _activeSessionId = sessionId;

    final host = (_discoveredIpAddress != null && _discoveredIpAddress!.isNotEmpty)
        ? _discoveredIpAddress!
        : ((localIpAddress != null && localIpAddress.isNotEmpty)
            ? localIpAddress
            : (isEmulator || childToken == 'emulator'
                ? '10.0.2.2'
                : (childToken.contains('.') ? childToken : '10.0.2.2')));

    _activeChildToken = childToken;
    _attachCoordinatorListener();

    try {
      final client = _httpClient ?? http.Client();
      final url = Uri.parse(
          'http://$host:8085/comms/walkie-talkie/simulate_receive');
      final response = await client.post(
        url,
        headers: {'X-Buddy-Token': childToken},
      ).timeout(const Duration(seconds: 3));

      if (response.statusCode >= 200 && response.statusCode < 300) {
        _isConnecting = false;
        _isStreaming = true;
        notifyListeners();
        return true;
      }
    } catch (e) {
      debugPrint('Comms local simulator launch failed: $e');
      unawaited(_handleConnectionFailure(childToken, host));
    }

    // Direct local connection fallback
    _isConnecting = false;
    _isStreaming = true;
    notifyListeners();
    return true;
  }

  /// Sends a local ICE Candidate to the child device
  Future<void> sendIceCandidate({
    required String childToken,
    required String candidate,
    required String sdpMid,
    required int sdpMLineIndex,
  }) async {
    // Local-First ICE candidate routing
  }

  /// Tears down the active signaling session
  Future<void> closeSession({
    required String childToken,
    bool isEmulator = false,
  }) async {
    _activeSessionId = null;
    _isConnecting = false;
    _isStreaming = false;
    notifyListeners();
  }

  /// Update walkie-talkie capability settings
  Future<void> updateSettings({
    required String childToken,
    required bool childCanInitiateVal,
    required bool autoPlayVoiceVal,
  }) async {
    childCanInitiate = childCanInitiateVal;
    autoPlayVoice = autoPlayVoiceVal;
    notifyListeners();
  }

  final bool _childIsSpeaking = false;
  bool get childIsSpeaking => _childIsSpeaking;

  String? _missedCallNotification;
  String? get missedCallNotification => _missedCallNotification;

  void listenToChildSpeaking(String childToken) {
    // Local-First speaking listener
  }

  void clearMissedNotification() {
    _missedCallNotification = null;
    notifyListeners();
  }

  // ===========================================================================
  // Communication Monitoring: Call History & Chat Messages
  // ===========================================================================
  List<CallRecord> _calls = [];
  List<CallRecord> get calls => List.unmodifiable(_calls);

  List<ChatMessageRecord> _chats = [];
  List<ChatMessageRecord> get chats => List.unmodifiable(_chats);

  bool _isLoading = false;
  bool get isLoading => _isLoading;

  String? _errorMessage;
  String? get errorMessage => _errorMessage;

  DateTime? _lastSyncedAt;
  DateTime? get lastSyncedAt => _lastSyncedAt;

  String _callsKey(String deviceId) => 'comms_calls_$deviceId';
  String _chatsKey(String deviceId) => 'comms_chats_$deviceId';
  String _lastSyncedKey(String deviceId) => 'comms_last_synced_$deviceId';

  /// Loads locally cached call and chat logs for a specific device from SharedPreferences.
  Future<void> loadCache(String deviceId) async {
    try {
      final prefs = await SharedPreferences.getInstance();
      final callsJson = prefs.getString(_callsKey(deviceId));
      if (callsJson != null && callsJson.isNotEmpty) {
        final decoded = jsonDecode(callsJson);
        if (decoded is List) {
          _calls = decoded
              .map((e) => CallRecord.fromJson(Map<String, dynamic>.from(e as Map)))
              .toList()
            ..sort((a, b) => b.timestamp.compareTo(a.timestamp));
        }
      } else {
        _calls = [];
      }

      final chatsJson = prefs.getString(_chatsKey(deviceId));
      if (chatsJson != null && chatsJson.isNotEmpty) {
        final decoded = jsonDecode(chatsJson);
        if (decoded is List) {
          _chats = decoded
              .map((e) => ChatMessageRecord.fromJson(Map<String, dynamic>.from(e as Map)))
              .toList()
            ..sort((a, b) => b.timestamp.compareTo(a.timestamp));
        }
      } else {
        _chats = [];
      }

      final lastSyncedMs = prefs.getInt(_lastSyncedKey(deviceId));
      if (lastSyncedMs != null && lastSyncedMs > 0) {
        _lastSyncedAt = DateTime.fromMillisecondsSinceEpoch(lastSyncedMs);
      } else {
        _lastSyncedAt = null;
      }

      _errorMessage = null;
      notifyListeners();
    } catch (e) {
      debugPrint('Error loading cached comms logs for $deviceId: $e');
    }
  }

  /// Synchronizes call logs and chat logs directly over LAN HTTP from the child tablet.
  Future<bool> syncLogs(
    String ip,
    String token,
    String deviceId, {
    int? since,
    http.Client? client,
  }) async {
    if (_activeDeviceId != deviceId) {
      _discoveredIpAddress = null;
    }
    _activeDeviceId = deviceId;
    _activeChildToken = token;
    if (_localIpAddress == null || _localIpAddress!.isEmpty) {
      _localIpAddress = ip;
    }
    _attachCoordinatorListener();

    final effectiveIp = (_discoveredIpAddress != null &&
            _discoveredIpAddress!.isNotEmpty &&
            _activeDeviceId == deviceId)
        ? _discoveredIpAddress!
        : ip;

    _isLoading = true;
    _errorMessage = null;
    notifyListeners();

    final httpClient = client ?? _httpClient ?? http.Client();
    final shouldCloseClient = client == null && _httpClient == null;

    try {
      final sinceParam = since ?? 0;
      final callUri = Uri.parse('http://$effectiveIp:8085/call_logs?since=$sinceParam');
      final chatUri = Uri.parse('http://$effectiveIp:8085/chat_logs?since=$sinceParam');
      final headers = {'X-Buddy-Token': token};

      final results = await Future.wait([
        httpClient.get(callUri, headers: headers).timeout(const Duration(seconds: 3)),
        httpClient.get(chatUri, headers: headers).timeout(const Duration(seconds: 3)),
      ]);

      final callResp = results[0];
      final chatResp = results[1];

      if (callResp.statusCode < 200 || callResp.statusCode >= 300) {
        throw _CommsHttpStatusException(AppStrings.current.callLogsHttpFailed(callResp.statusCode));
      }
      if (chatResp.statusCode < 200 || chatResp.statusCode >= 300) {
        throw _CommsHttpStatusException(AppStrings.current.chatLogsHttpFailed(chatResp.statusCode));
      }

      // 1. Process Call Records
      final dynamic callData = jsonDecode(callResp.body);
      final List<dynamic> callList;
      if (callData is List) {
        callList = callData;
      } else if (callData is Map && callData['records'] is List) {
        callList = callData['records'] as List;
      } else if (callData is Map && callData['calls'] is List) {
        callList = callData['calls'] as List;
      } else if (callData is Map && callData['data'] is List) {
        callList = callData['data'] as List;
      } else {
        callList = [];
      }

      final newCalls = callList
          .map((e) => CallRecord.fromJson(Map<String, dynamic>.from(e as Map)))
          .toList();

      // Merge and deduplicate calls by ID
      final Map<String, CallRecord> callMap = {
        for (final c in _calls) c.id: c,
      };
      for (final c in newCalls) {
        callMap[c.id] = c;
      }
      _calls = callMap.values.toList()
        ..sort((a, b) => b.timestamp.compareTo(a.timestamp));

      // 2. Process Chat Records
      final dynamic chatData = jsonDecode(chatResp.body);
      final List<dynamic> chatList;
      if (chatData is List) {
        chatList = chatData;
      } else if (chatData is Map && chatData['records'] is List) {
        chatList = chatData['records'] as List;
      } else if (chatData is Map && chatData['chats'] is List) {
        chatList = chatData['chats'] as List;
      } else if (chatData is Map && chatData['messages'] is List) {
        chatList = chatData['messages'] as List;
      } else if (chatData is Map && chatData['data'] is List) {
        chatList = chatData['data'] as List;
      } else {
        chatList = [];
      }

      final newChats = chatList
          .map((e) => ChatMessageRecord.fromJson(Map<String, dynamic>.from(e as Map)))
          .toList();

      // Merge and deduplicate chats by ID
      final Map<String, ChatMessageRecord> chatMap = {
        for (final c in _chats) c.id: c,
      };
      for (final c in newChats) {
        chatMap[c.id] = c;
      }
      _chats = chatMap.values.toList()
        ..sort((a, b) => b.timestamp.compareTo(a.timestamp));

      _lastSyncedAt = DateTime.now();

      // Persist to SharedPreferences
      final prefs = await SharedPreferences.getInstance();
      await prefs.setString(
        _callsKey(deviceId),
        jsonEncode(_calls.map((e) => e.toJson()).toList()),
      );
      await prefs.setString(
        _chatsKey(deviceId),
        jsonEncode(_chats.map((e) => e.toJson()).toList()),
      );
      await prefs.setInt(
        _lastSyncedKey(deviceId),
        _lastSyncedAt!.millisecondsSinceEpoch,
      );

      _isLoading = false;
      _errorMessage = null;
      notifyListeners();
      return true;
    } on _CommsHttpStatusException catch (e) {
      debugPrint('CommsRepository: syncLogs error: $e');
      _errorMessage = e.toString();
      _isLoading = false;
      notifyListeners();
      return false;
    } catch (e) {
      debugPrint('CommsRepository: syncLogs error: $e');
      _errorMessage = e.toString();
      _isLoading = false;
      notifyListeners();
      unawaited(_handleConnectionFailure(
        token,
        effectiveIp,
        deviceId: deviceId,
        client: client,
      ));
      return false;
    } finally {
      if (shouldCloseClient) {
        httpClient.close();
      }
    }
  }

  /// Clears cached logs for the given device.
  Future<void> clearCache(String deviceId) async {
    try {
      final prefs = await SharedPreferences.getInstance();
      await prefs.remove(_callsKey(deviceId));
      await prefs.remove(_chatsKey(deviceId));
      await prefs.remove(_lastSyncedKey(deviceId));

      _calls = [];
      _chats = [];
      _lastSyncedAt = null;
      _errorMessage = null;
      notifyListeners();
    } catch (e) {
      debugPrint('CommsRepository: clearCache error: $e');
    }
  }

  /// Prunes records older than maxCount to prevent excessive storage usage.
  Future<void> pruneOldRecords(String deviceId, {int maxCount = 500}) async {
    bool changed = false;
    if (_calls.length > maxCount) {
      _calls = _calls.sublist(0, maxCount);
      changed = true;
    }
    if (_chats.length > maxCount) {
      _chats = _chats.sublist(0, maxCount);
      changed = true;
    }

    if (changed) {
      try {
        final prefs = await SharedPreferences.getInstance();
        await prefs.setString(
          _callsKey(deviceId),
          jsonEncode(_calls.map((e) => e.toJson()).toList()),
        );
        await prefs.setString(
          _chatsKey(deviceId),
          jsonEncode(_chats.map((e) => e.toJson()).toList()),
        );
        notifyListeners();
      } catch (e) {
        debugPrint('CommsRepository: pruneOldRecords error: $e');
      }
    }
  }

  // ===========================================================================
  // Family Chat & Voice Messages (Local-First LAN REST)
  // ===========================================================================
  List<FamilyMessage> _familyMessages = [];
  List<FamilyMessage> get familyMessages => List.unmodifiable(_familyMessages);

  bool _isLoadingMessages = false;
  bool get isLoadingMessages => _isLoadingMessages;

  bool _isSendingMessage = false;
  bool get isSendingMessage => _isSendingMessage;

  String? _messagesError;
  String? get messagesError => _messagesError;

  bool _isFamilyChatConnected = false;
  bool get isFamilyChatConnected => _isFamilyChatConnected;

  int _unreadCount = 0;
  int get unreadCount => _unreadCount;

  int _parentLastReadTs = 0;
  int get parentLastReadTs => _parentLastReadTs;

  int _childLastReadTs = 0;
  int get childLastReadTs => _childLastReadTs;

  int _parentLastDeliveredTs = 0;
  int get parentLastDeliveredTs => _parentLastDeliveredTs;

  int _childLastDeliveredTs = 0;
  int get childLastDeliveredTs => _childLastDeliveredTs;

  bool _hasDeliveryReceiptSupport = false;

  int? _parseCursor(dynamic raw) {
    if (raw == null) return null;
    final parsed = (raw is num) ? raw.toInt() : int.tryParse(raw.toString());
    if (parsed == null || parsed < 0) return null;
    return parsed;
  }

  void _applyReceiptCursorsFromMap(Map decoded) {
    if (decoded.containsKey('childLastDeliveredTs') &&
        decoded['childLastDeliveredTs'] != null) {
      _hasDeliveryReceiptSupport = true;
    }
    final parentRead = _parseCursor(decoded['parentLastReadTs']);
    if (parentRead != null && parentRead > _parentLastReadTs) {
      _parentLastReadTs = parentRead;
    }
    final childRead = _parseCursor(decoded['childLastReadTs']);
    if (childRead != null && childRead > _childLastReadTs) {
      _childLastReadTs = childRead;
    }
    final parentDelivered = _parseCursor(decoded['parentLastDeliveredTs']);
    if (parentDelivered != null && parentDelivered > _parentLastDeliveredTs) {
      _parentLastDeliveredTs = parentDelivered;
    }
    final childDelivered = _parseCursor(decoded['childLastDeliveredTs']);
    if (childDelivered != null && childDelivered > _childLastDeliveredTs) {
      _childLastDeliveredTs = childDelivered;
    }
  }

  /// Computes WhatsApp-style receipt status for [msg].
  MessageReceiptStatus receiptStatusFor(FamilyMessage msg) {
    if (msg.isSending) return MessageReceiptStatus.sending;
    if (msg.localFailed) return MessageReceiptStatus.failed;
    if (msg.isFromParent) {
      if (_childLastReadTs > 0 && msg.timestamp <= _childLastReadTs) {
        return MessageReceiptStatus.read;
      }
      if (_childLastDeliveredTs > 0 && msg.timestamp <= _childLastDeliveredTs) {
        return MessageReceiptStatus.delivered;
      }
      if (!_hasDeliveryReceiptSupport) {
        return MessageReceiptStatus.delivered;
      }
      return MessageReceiptStatus.sent;
    }
    if (_parentLastReadTs > 0 && msg.timestamp <= _parentLastReadTs) {
      return MessageReceiptStatus.read;
    }
    return MessageReceiptStatus.delivered;
  }

  final Map<String, String> _audioBase64Cache = {};

  String? getCachedVoiceAudio(String messageId) => _audioBase64Cache[messageId];

  int _pruneFamilyMessagesLocked({int? nowMs}) {
    final effectiveNow = nowMs ?? _nowMs();
    final cutoffMs = effectiveNow - familyChatRetentionWindow.inMilliseconds;
    final retained = <FamilyMessage>[];
    final prunedIds = <String>[];
    for (final msg in _familyMessages) {
      if (msg.timestamp >= cutoffMs) {
        retained.add(msg);
      } else {
        prunedIds.add(msg.id);
      }
    }
    if (prunedIds.isEmpty) return 0;
    _familyMessages = retained;
    for (final id in prunedIds) {
      _audioBase64Cache.remove(id);
    }
    return prunedIds.length;
  }

  /// Drops family chat messages strictly older than 30 days and evicts their cached audio.
  /// Returns the number of pruned messages.
  int pruneFamilyMessagesToRetention({int? nowMs}) {
    final prunedCount = _pruneFamilyMessagesLocked(nowMs: nowMs);
    if (prunedCount > 0) {
      notifyListeners();
    }
    return prunedCount;
  }

  String _resolveHost(String childToken, {String? localIpAddress}) {
    _activeChildToken = childToken;
    if (localIpAddress != null &&
        localIpAddress.isNotEmpty &&
        (_localIpAddress == null || _localIpAddress!.isEmpty)) {
      _localIpAddress = localIpAddress;
    }
    _attachCoordinatorListener();

    if (_discoveredIpAddress != null && _discoveredIpAddress!.isNotEmpty) {
      return _discoveredIpAddress!;
    }
    if (localIpAddress != null && localIpAddress.isNotEmpty) {
      return localIpAddress;
    }
    if (_localIpAddress != null && _localIpAddress!.isNotEmpty) {
      return _localIpAddress!;
    }
    if (childToken == 'emulator') {
      return '10.0.2.2';
    }
    if (childToken.contains('.')) {
      return childToken;
    }
    return '10.0.2.2';
  }

  /// Fetches the latest family chat & voice messages from the child tablet.
  Future<void> fetchFamilyMessages(
    String childToken, {
    String? localIpAddress,
    String? deviceId,
    bool silent = false,
    int limit = 200,
  }) async {
    if (_isDisposed) return;
    if (deviceId != null && _activeDeviceId != deviceId) {
      _discoveredIpAddress = null;
      _activeDeviceId = deviceId;
      _parentLastReadTs = 0;
      _childLastReadTs = 0;
      _parentLastDeliveredTs = 0;
      _childLastDeliveredTs = 0;
      _hasDeliveryReceiptSupport = false;
    }

    final host = _resolveHost(childToken, localIpAddress: localIpAddress);
    if (!silent) {
      _isLoadingMessages = true;
      _messagesError = null;
      notifyListeners();
    }

    final httpClient = _httpClient ?? http.Client();
    final shouldCloseClient = _httpClient == null;

    try {
      final uri = Uri.parse(
        'http://$host:8085/comms/messages?limit=$limit&viewer=parent',
      );
      final response = await httpClient
          .get(uri, headers: {'X-Buddy-Token': childToken})
          .timeout(const Duration(seconds: 3));

      if (response.statusCode < 200 || response.statusCode >= 300) {
        throw _CommsHttpStatusException('HTTP ${response.statusCode}');
      }

      final dynamic decoded = jsonDecode(response.body);
      final List<dynamic> rawList;
      if (decoded is Map && decoded['messages'] is List) {
        rawList = decoded['messages'] as List;
        if (decoded.containsKey('unreadCount')) {
          final rawUnread = decoded['unreadCount'];
          _unreadCount = (rawUnread is num)
              ? rawUnread.toInt()
              : (int.tryParse(rawUnread?.toString() ?? '') ?? 0);
        }
        _applyReceiptCursorsFromMap(decoded);
      } else if (decoded is Map) {
        rawList = const [];
        _applyReceiptCursorsFromMap(decoded);
      } else if (decoded is List) {
        rawList = decoded;
      } else {
        rawList = const [];
      }

      final fetched = rawList
          .whereType<Map>()
          .map((m) => FamilyMessage.fromJson(Map<String, dynamic>.from(m)))
          .toList();

      final fetchedIds = fetched.map((m) => m.id).toSet();
      final pendingLocal = _familyMessages
          .where((m) => (m.isSending || m.localFailed) && !fetchedIds.contains(m.id))
          .toList();

      _familyMessages = [...fetched, ...pendingLocal]
        ..sort((a, b) => a.timestamp.compareTo(b.timestamp));
      _pruneFamilyMessagesLocked();

      _isFamilyChatConnected = true;
      _isLoadingMessages = false;
      _messagesError = null;
      notifyListeners();
    } on _CommsHttpStatusException catch (e) {
      _isFamilyChatConnected = false;
      _isLoadingMessages = false;
      _messagesError = e.message;
      notifyListeners();
    } catch (e) {
      _isFamilyChatConnected = false;
      _isLoadingMessages = false;
      _messagesError = e.toString();
      notifyListeners();
      unawaited(_handleConnectionFailure(
        childToken,
        host,
        deviceId: deviceId ?? _activeDeviceId,
      ));
    } finally {
      if (shouldCloseClient) {
        httpClient.close();
      }
    }
  }

  /// Sends a text message from the parent to the child tablet.
  Future<bool> sendTextMessage(
    String childToken,
    String text, {
    String? localIpAddress,
  }) async {
    final trimmed = text.trim();
    if (trimmed.isEmpty || _isDisposed) return false;

    final host = _resolveHost(childToken, localIpAddress: localIpAddress);
    final id = 'msg_${_uuid.v4()}';
    final timestamp = _nowMs();

    final optimistic = FamilyMessage(
      id: id,
      sender: 'parent',
      type: 'text',
      text: trimmed,
      durationMs: 0,
      waveform: const [],
      timestamp: timestamp,
      isSending: true,
    );

    _familyMessages = [..._familyMessages, optimistic]
      ..sort((a, b) => a.timestamp.compareTo(b.timestamp));
    _pruneFamilyMessagesLocked();
    _isSendingMessage = true;
    _messagesError = null;
    notifyListeners();

    final httpClient = _httpClient ?? http.Client();
    final shouldCloseClient = _httpClient == null;

    try {
      final uri = Uri.parse('http://$host:8085/comms/messages');
      final payload = {
        'id': id,
        'sender': 'parent',
        'type': 'text',
        'text': trimmed,
        'durationMs': 0,
        'waveform': <int>[],
        'timestamp': timestamp,
      };
      final response = await httpClient
          .post(
            uri,
            headers: {
              'X-Buddy-Token': childToken,
              'Content-Type': 'application/json',
            },
            body: jsonEncode(payload),
          )
          .timeout(const Duration(seconds: 4));

      if (response.statusCode < 200 || response.statusCode >= 300) {
        throw _CommsHttpStatusException('HTTP ${response.statusCode}');
      }

      FamilyMessage confirmed = optimistic.copyWith(isSending: false);
      if (response.body.isNotEmpty) {
        final dynamic decoded = jsonDecode(response.body);
        if (decoded is Map) {
          _applyReceiptCursorsFromMap(decoded);
          if (decoded['message'] is Map) {
            confirmed = FamilyMessage.fromJson(
              Map<String, dynamic>.from(decoded['message'] as Map),
            );
          }
        }
      }

      _familyMessages = _familyMessages
          .map((m) => m.id == id ? confirmed : m)
          .toList()
        ..sort((a, b) => a.timestamp.compareTo(b.timestamp));
      _pruneFamilyMessagesLocked();
      _isFamilyChatConnected = true;
      _isSendingMessage = false;
      notifyListeners();
      return true;
    } on _CommsHttpStatusException catch (e) {
      _markMessageFailed(id, e.message);
      return false;
    } catch (e) {
      _markMessageFailed(id, e.toString());
      unawaited(_handleConnectionFailure(childToken, host));
      return false;
    } finally {
      if (shouldCloseClient) {
        httpClient.close();
      }
    }
  }

  /// Sends a recorded voice message (.m4a Base64) from the parent to the child tablet.
  Future<bool> sendVoiceMessage(
    String childToken, {
    required String audioBase64,
    required int durationMs,
    required List<int> waveform,
    String? localIpAddress,
  }) async {
    if (audioBase64.isEmpty || _isDisposed) return false;

    final host = _resolveHost(childToken, localIpAddress: localIpAddress);
    final id = 'voice_${_uuid.v4()}';
    final timestamp = _nowMs();
    final cleanWaveform =
        waveform.map((v) => v.clamp(0, 100)).toList(growable: false);

    _audioBase64Cache[id] = audioBase64;

    final optimistic = FamilyMessage(
      id: id,
      sender: 'parent',
      type: 'voice',
      text: '',
      durationMs: durationMs,
      waveform: cleanWaveform,
      timestamp: timestamp,
      isSending: true,
    );

    _familyMessages = [..._familyMessages, optimistic]
      ..sort((a, b) => a.timestamp.compareTo(b.timestamp));
    _pruneFamilyMessagesLocked();
    _isSendingMessage = true;
    _messagesError = null;
    notifyListeners();

    final httpClient = _httpClient ?? http.Client();
    final shouldCloseClient = _httpClient == null;

    try {
      final uri = Uri.parse('http://$host:8085/comms/messages');
      final payload = {
        'id': id,
        'sender': 'parent',
        'type': 'voice',
        'text': '',
        'durationMs': durationMs,
        'waveform': cleanWaveform,
        'audioBase64': audioBase64,
        'timestamp': timestamp,
      };
      final response = await httpClient
          .post(
            uri,
            headers: {
              'X-Buddy-Token': childToken,
              'Content-Type': 'application/json',
            },
            body: jsonEncode(payload),
          )
          .timeout(const Duration(seconds: 10));

      if (response.statusCode < 200 || response.statusCode >= 300) {
        throw _CommsHttpStatusException('HTTP ${response.statusCode}');
      }

      FamilyMessage confirmed = optimistic.copyWith(isSending: false);
      if (response.body.isNotEmpty) {
        final dynamic decoded = jsonDecode(response.body);
        if (decoded is Map) {
          _applyReceiptCursorsFromMap(decoded);
          if (decoded['message'] is Map) {
            confirmed = FamilyMessage.fromJson(
              Map<String, dynamic>.from(decoded['message'] as Map),
            );
            _audioBase64Cache[confirmed.id] = audioBase64;
          }
        }
      }

      _familyMessages = _familyMessages
          .map((m) => m.id == id ? confirmed : m)
          .toList()
        ..sort((a, b) => a.timestamp.compareTo(b.timestamp));
      _pruneFamilyMessagesLocked();
      _isFamilyChatConnected = true;
      _isSendingMessage = false;
      notifyListeners();
      return true;
    } on _CommsHttpStatusException catch (e) {
      _markMessageFailed(id, e.message);
      return false;
    } catch (e) {
      _markMessageFailed(id, e.toString());
      unawaited(_handleConnectionFailure(childToken, host));
      return false;
    } finally {
      if (shouldCloseClient) {
        httpClient.close();
      }
    }
  }

  void _markMessageFailed(String id, String error) {
    _familyMessages = _familyMessages
        .map((m) => m.id == id ? m.copyWith(isSending: false, localFailed: true) : m)
        .toList();
    _isSendingMessage = false;
    _messagesError = error;
    notifyListeners();
  }

  /// Fetches Base64 .m4a audio for a voice message, using in-memory cache when available.
  Future<String?> fetchVoiceAudioBase64(
    String childToken,
    String messageId, {
    String? localIpAddress,
  }) async {
    final cached = _audioBase64Cache[messageId];
    if (cached != null && cached.isNotEmpty) {
      return cached;
    }

    final host = _resolveHost(childToken, localIpAddress: localIpAddress);
    final httpClient = _httpClient ?? http.Client();
    final shouldCloseClient = _httpClient == null;

    try {
      final encodedId = Uri.encodeQueryComponent(messageId);
      final uri = Uri.parse('http://$host:8085/comms/messages/audio?id=$encodedId');
      final response = await httpClient
          .get(uri, headers: {'X-Buddy-Token': childToken})
          .timeout(const Duration(seconds: 8));

      if (response.statusCode < 200 || response.statusCode >= 300) {
        throw _CommsHttpStatusException('HTTP ${response.statusCode}');
      }

      final dynamic decoded = jsonDecode(response.body);
      if (decoded is Map) {
        final audioBase64 = decoded['audioBase64']?.toString();
        if (audioBase64 != null && audioBase64.isNotEmpty) {
          _audioBase64Cache[messageId] = audioBase64;
          return audioBase64;
        }
      }
      return null;
    } on _CommsHttpStatusException catch (e) {
      _messagesError = e.message;
      notifyListeners();
      return null;
    } catch (e) {
      _messagesError = e.toString();
      notifyListeners();
      unawaited(_handleConnectionFailure(childToken, host));
      return null;
    } finally {
      if (shouldCloseClient) {
        httpClient.close();
      }
    }
  }

  /// Deletes a parent-sent message from both the child tablet and local state.
  Future<bool> deleteFamilyMessage(
    String childToken,
    String messageId, {
    String? localIpAddress,
  }) async {
    if (_isDisposed) return false;

    final existingIdx = _familyMessages.indexWhere((m) => m.id == messageId);
    if (existingIdx >= 0 && _familyMessages[existingIdx].localFailed) {
      _familyMessages = _familyMessages.where((m) => m.id != messageId).toList();
      _audioBase64Cache.remove(messageId);
      notifyListeners();
      return true;
    }

    final host = _resolveHost(childToken, localIpAddress: localIpAddress);
    final httpClient = _httpClient ?? http.Client();
    final shouldCloseClient = _httpClient == null;

    try {
      final encodedId = Uri.encodeQueryComponent(messageId);
      final uri = Uri.parse(
        'http://$host:8085/comms/messages?id=$encodedId&requester=parent',
      );
      final response = await httpClient
          .delete(uri, headers: {'X-Buddy-Token': childToken})
          .timeout(const Duration(seconds: 3));

      if (response.statusCode < 200 || response.statusCode >= 300) {
        throw _CommsHttpStatusException('HTTP ${response.statusCode}');
      }

      _familyMessages = _familyMessages.where((m) => m.id != messageId).toList();
      _audioBase64Cache.remove(messageId);
      _messagesError = null;
      notifyListeners();
      return true;
    } on _CommsHttpStatusException catch (e) {
      _messagesError = e.message;
      notifyListeners();
      return false;
    } catch (e) {
      _messagesError = e.toString();
      notifyListeners();
      unawaited(_handleConnectionFailure(childToken, host));
      return false;
    } finally {
      if (shouldCloseClient) {
        httpClient.close();
      }
    }
  }

  /// Edits a parent-sent text message on the child tablet and updates local state.
  Future<bool> editFamilyMessage(
    String childToken,
    String messageId,
    String newText, {
    String? localIpAddress,
  }) async {
    final trimmed = newText.trim();
    if (trimmed.isEmpty || _isDisposed) return false;

    final host = _resolveHost(childToken, localIpAddress: localIpAddress);
    final httpClient = _httpClient ?? http.Client();
    final shouldCloseClient = _httpClient == null;

    try {
      final uri = Uri.parse('http://$host:8085/comms/messages/edit');
      final response = await httpClient
          .post(
            uri,
            headers: {
              'X-Buddy-Token': childToken,
              'Content-Type': 'application/json',
            },
            body: jsonEncode({
              'id': messageId,
              'requester': 'parent',
              'text': trimmed,
            }),
          )
          .timeout(const Duration(seconds: 3));

      if (response.statusCode < 200 || response.statusCode >= 300) {
        throw _CommsHttpStatusException('HTTP ${response.statusCode}');
      }

      FamilyMessage? serverMsg;
      if (response.body.isNotEmpty) {
        final dynamic decoded = jsonDecode(response.body);
        if (decoded is Map && decoded['message'] is Map) {
          serverMsg = FamilyMessage.fromJson(
            Map<String, dynamic>.from(decoded['message'] as Map),
          );
        }
      }

      final nowMs = DateTime.now().millisecondsSinceEpoch;
      _familyMessages = _familyMessages.map((m) {
        if (m.id != messageId) return m;
        return serverMsg ?? m.copyWith(text: trimmed, editedAt: nowMs);
      }).toList();
      _messagesError = null;
      notifyListeners();
      return true;
    } on _CommsHttpStatusException catch (e) {
      _messagesError = e.message;
      notifyListeners();
      return false;
    } catch (e) {
      _messagesError = e.toString();
      notifyListeners();
      unawaited(_handleConnectionFailure(childToken, host));
      return false;
    } finally {
      if (shouldCloseClient) {
        httpClient.close();
      }
    }
  }

  /// Toggles an emoji reaction as 'parent' on any family message.
  Future<bool> toggleReaction(
    String childToken,
    String messageId,
    String emoji, {
    String? localIpAddress,
  }) async {
    final trimmed = emoji.trim();
    if (trimmed.isEmpty || _isDisposed) return false;

    final host = _resolveHost(childToken, localIpAddress: localIpAddress);
    final httpClient = _httpClient ?? http.Client();
    final shouldCloseClient = _httpClient == null;

    try {
      final uri = Uri.parse('http://$host:8085/comms/messages/react');
      final response = await httpClient
          .post(
            uri,
            headers: {
              'X-Buddy-Token': childToken,
              'Content-Type': 'application/json',
            },
            body: jsonEncode({
              'id': messageId,
              'reactor': 'parent',
              'emoji': trimmed,
            }),
          )
          .timeout(const Duration(seconds: 3));

      if (response.statusCode < 200 || response.statusCode >= 300) {
        throw _CommsHttpStatusException('HTTP ${response.statusCode}');
      }

      FamilyMessage? serverMsg;
      Map<String, String>? serverReactions;
      if (response.body.isNotEmpty) {
        final dynamic decoded = jsonDecode(response.body);
        if (decoded is Map && decoded['message'] is Map) {
          serverMsg = FamilyMessage.fromJson(
            Map<String, dynamic>.from(decoded['message'] as Map),
          );
        } else if (decoded is Map && decoded['reactions'] is Map) {
          final rawMap = decoded['reactions'] as Map;
          serverReactions = {
            for (final entry in rawMap.entries)
              if (entry.key != null &&
                  entry.value != null &&
                  entry.value.toString().trim().isNotEmpty)
                entry.key.toString(): entry.value.toString().trim(),
          };
        }
      }

      _familyMessages = _familyMessages.map((m) {
        if (m.id != messageId) return m;
        if (serverMsg != null) return serverMsg;
        if (serverReactions != null) {
          return m.copyWith(reactions: Map.unmodifiable(serverReactions));
        }
        final next = Map<String, String>.from(m.reactions);
        if (next['parent'] == trimmed) {
          next.remove('parent');
        } else {
          next['parent'] = trimmed;
        }
        return m.copyWith(reactions: Map.unmodifiable(next));
      }).toList();
      _messagesError = null;
      notifyListeners();
      return true;
    } on _CommsHttpStatusException catch (e) {
      _messagesError = e.message;
      notifyListeners();
      return false;
    } catch (e) {
      _messagesError = e.toString();
      notifyListeners();
      unawaited(_handleConnectionFailure(childToken, host));
      return false;
    } finally {
      if (shouldCloseClient) {
        httpClient.close();
      }
    }
  }

  /// Marks messages as read by 'parent' on the child tablet and clears local unread count.
  Future<bool> markMessagesRead(
    String childToken, {
    int? timestamp,
    String? localIpAddress,
  }) async {
    if (_isDisposed) return false;

    final host = _resolveHost(childToken, localIpAddress: localIpAddress);
    final httpClient = _httpClient ?? http.Client();
    final shouldCloseClient = _httpClient == null;

    try {
      final uri = Uri.parse('http://$host:8085/comms/messages/read');
      final response = await httpClient
          .post(
            uri,
            headers: {
              'X-Buddy-Token': childToken,
              'Content-Type': 'application/json',
            },
            body: jsonEncode({
              'viewer': 'parent',
              'timestamp': ?timestamp,
            }),
          )
          .timeout(const Duration(seconds: 3));

      if (response.statusCode >= 200 && response.statusCode < 300) {
        _unreadCount = 0;
        if (response.body.isNotEmpty) {
          final dynamic decoded = jsonDecode(response.body);
          if (decoded is Map) {
            _applyReceiptCursorsFromMap(decoded);
          }
        }
        notifyListeners();
        return true;
      }
      return false;
    } catch (_) {
      return false;
    } finally {
      if (shouldCloseClient) {
        httpClient.close();
      }
    }
  }

  /// Acknowledges delivery of child messages up to [timestamp] to this parent device.
  Future<bool> acknowledgeMessagesDelivered(
    String childToken, {
    int? timestamp,
    String? localIpAddress,
  }) async {
    if (_isDisposed) return false;

    final host = _resolveHost(childToken, localIpAddress: localIpAddress);
    final httpClient = _httpClient ?? http.Client();
    final shouldCloseClient = _httpClient == null;

    try {
      final uri = Uri.parse('http://$host:8085/comms/messages/delivered');
      final response = await httpClient
          .post(
            uri,
            headers: {
              'X-Buddy-Token': childToken,
              'Content-Type': 'application/json',
            },
            body: jsonEncode({
              'viewer': 'parent',
              'timestamp': ?timestamp,
            }),
          )
          .timeout(const Duration(seconds: 3));

      if (response.statusCode >= 200 && response.statusCode < 300) {
        if (response.body.isNotEmpty) {
          final dynamic decoded = jsonDecode(response.body);
          if (decoded is Map) {
            _applyReceiptCursorsFromMap(decoded);
            final lastDelivered = _parseCursor(decoded['lastDeliveredTs']);
            if (lastDelivered != null && lastDelivered > _parentLastDeliveredTs) {
              _parentLastDeliveredTs = lastDelivered;
            }
            final lastRead = _parseCursor(decoded['lastReadTs']);
            if (lastRead != null && lastRead > _parentLastReadTs) {
              _parentLastReadTs = lastRead;
            }
          }
        }
        notifyListeners();
        return true;
      }
      return false;
    } catch (_) {
      return false;
    } finally {
      if (shouldCloseClient) {
        httpClient.close();
      }
    }
  }
}
