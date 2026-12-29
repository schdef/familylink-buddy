import 'dart:convert';
import 'dart:async';
import 'package:flutter/foundation.dart';
import 'package:http/http.dart' as http;
import '../comms/chat_notification_service.dart';
import '../l10n/app_strings.dart';
import '../pairing/device_rediscovery_coordinator.dart';
import '../pairing/lan_discovery_service.dart';
import '../pairing/pairing_repository.dart';
import '../pause_mode/pause_mode_model.dart';
import '../tamper/tamper_models.dart';
import '../widget/parent_widget_service.dart';

class VolumeState {
  final int mediaVolume;
  final int ringtoneVolume;
  final int alarmVolume;
  final int maxMediaVolume;
  final int maxRingtoneVolume;
  final int maxAlarmVolume;
  final bool isMuted;
  final bool isMusicActive;
  final String? mediaTitle;
  final String? mediaArtist;
  final String? mediaPackage;
  final int unreadChatCount;
  final String? latestChildChatId;
  final String? latestChildChatType;
  final String? latestChildChatText;
  final int latestChildChatTimestamp;
  final int latestChildChatDurationMs;
  final bool alarmEnabled;
  final int? alarmHour;
  final int? alarmMinute;
  final List<int> alarmDays;
  final String? sharedPoolCategoryName;
  final int? sharedPoolRemainingMinutes;
  final int? sharedPoolTotalMinutes;
  final String? sharedPoolTimeWindow;
  final bool sharedPoolOutsideWindow;
  final String healthStatus;
  final int healthIssueCount;
  final int healthCriticalCount;
  final bool pauseActive;
  final String pauseLabel;
  final String pausePreset;
  final int pauseEndsAtMillis;
  final int pauseRemainingSeconds;
  final bool pauseAllowLearning;
  final bool wifiLockEnabled;
  final bool autoRecoverWifi;
  final int unacknowledgedTamperCount;
  final String latestTamperEventId;
  final String latestTamperEventType;
  final int latestTamperEventTs;
  final int latestTamperOfflineSec;
  final bool latestTamperAutoRecovered;
  final int? batteryLevel;
  final bool isCharging;
  final DateTime? timestamp;

  const VolumeState({
    this.mediaVolume = -1,
    this.ringtoneVolume = -1,
    this.alarmVolume = -1,
    this.maxMediaVolume = 15,
    this.maxRingtoneVolume = 15,
    this.maxAlarmVolume = 15,
    this.isMuted = false,
    this.isMusicActive = false,
    this.mediaTitle,
    this.mediaArtist,
    this.mediaPackage,
    this.unreadChatCount = 0,
    this.latestChildChatId,
    this.latestChildChatType,
    this.latestChildChatText,
    this.latestChildChatTimestamp = 0,
    this.latestChildChatDurationMs = 0,
    this.alarmEnabled = false,
    this.alarmHour,
    this.alarmMinute,
    this.alarmDays = const [],
    this.sharedPoolCategoryName,
    this.sharedPoolRemainingMinutes,
    this.sharedPoolTotalMinutes,
    this.sharedPoolTimeWindow,
    this.sharedPoolOutsideWindow = false,
    this.healthStatus = 'healthy',
    this.healthIssueCount = 0,
    this.healthCriticalCount = 0,
    this.pauseActive = false,
    this.pauseLabel = '',
    this.pausePreset = PauseModeState.presetCustom,
    this.pauseEndsAtMillis = 0,
    this.pauseRemainingSeconds = 0,
    this.pauseAllowLearning = false,
    this.wifiLockEnabled = false,
    this.autoRecoverWifi = true,
    this.unacknowledgedTamperCount = 0,
    this.latestTamperEventId = '',
    this.latestTamperEventType = '',
    this.latestTamperEventTs = 0,
    this.latestTamperOfflineSec = 0,
    this.latestTamperAutoRecovered = false,
    this.batteryLevel,
    this.isCharging = false,
    this.timestamp,
  });

  PauseModeState get pauseModeState => PauseModeState(
        isActive: pauseActive,
        label: pauseLabel,
        preset: pausePreset,
        endsAtMillis: pauseEndsAtMillis,
        remainingSeconds: pauseRemainingSeconds,
        allowLearningApps: pauseAllowLearning,
      );

  TamperStatusSnapshot get tamperSnapshot => TamperStatusSnapshot(
        wifiLockEnabled: wifiLockEnabled,
        autoRecoverWifi: autoRecoverWifi,
        unacknowledgedTamperCount: unacknowledgedTamperCount,
        latestTamperEventId: latestTamperEventId,
        latestTamperEventType: latestTamperEventType,
        latestTamperEventTs: latestTamperEventTs,
        latestTamperOfflineSec: latestTamperOfflineSec,
        latestTamperAutoRecovered: latestTamperAutoRecovered,
      );

  static String? _normalizeString(dynamic value) {
    if (value == null) return null;
    final str = value.toString().trim();
    return str.isEmpty ? null : str;
  }

  static int _parseInt(dynamic value, {int fallback = 0}) {
    if (value is num) return value.toInt();
    return int.tryParse(value?.toString() ?? '') ?? fallback;
  }

  static int? _parseNullableInt(dynamic value) {
    if (value == null) return null;
    if (value is num) return value.toInt();
    final str = value.toString().trim();
    if (str.isEmpty) return null;
    return int.tryParse(str) ?? double.tryParse(str)?.round();
  }

  static int? parseBatteryLevel(dynamic value) {
    final parsed = _parseNullableInt(value);
    if (parsed == null || parsed < 0) return null;
    return parsed > 100 ? 100 : parsed;
  }

  static bool parseBool(dynamic value) {
    if (value is bool) return value;
    if (value is num) return value != 0;
    if (value is String) {
      final lower = value.trim().toLowerCase();
      return lower == 'true' || lower == '1';
    }
    return false;
  }

  static List<int> _parseIntList(dynamic value) {
    if (value is! List) return const [];
    return value.map(_parseNullableInt).whereType<int>().toList(growable: false);
  }

  factory VolumeState.fromJson(Map<String, dynamic> json) {
    final pauseParsed = PauseModeState.hasPauseFields(json)
        ? PauseModeState.fromJson(json)
        : PauseModeState.inactive;
    final tamperParsed = TamperStatusSnapshot.hasSummaryFields(json)
        ? TamperStatusSnapshot.fromJson(json)
        : const TamperStatusSnapshot();
    return VolumeState(
      mediaVolume: json['mediaVolume'] as int? ?? -1,
      ringtoneVolume: json['ringtoneVolume'] as int? ?? -1,
      alarmVolume: json['alarmVolume'] as int? ?? -1,
      maxMediaVolume: json['maxMediaVolume'] as int? ?? 15,
      maxRingtoneVolume: json['maxRingtoneVolume'] as int? ?? 15,
      maxAlarmVolume: json['maxAlarmVolume'] as int? ?? 15,
      isMuted: json['isMuted'] as bool? ?? false,
      isMusicActive: json['isMusicActive'] as bool? ?? false,
      mediaTitle: _normalizeString(json['mediaTitle'] ?? json['trackTitle']),
      mediaArtist: _normalizeString(json['mediaArtist'] ?? json['artist']),
      mediaPackage: _normalizeString(json['mediaPackage'] ?? json['packageName']),
      unreadChatCount: _parseInt(json['unreadChatCount']).clamp(0, 9999),
      latestChildChatId: _normalizeString(json['latestChildChatId']),
      latestChildChatType: _normalizeString(json['latestChildChatType']),
      latestChildChatText: _normalizeString(json['latestChildChatText']),
      latestChildChatTimestamp: _parseInt(json['latestChildChatTimestamp']),
      latestChildChatDurationMs: _parseInt(json['latestChildChatDurationMs']),
      alarmEnabled: json['alarmEnabled'] as bool? ?? false,
      alarmHour: _parseNullableInt(json['alarmHour']),
      alarmMinute: _parseNullableInt(json['alarmMinute']),
      alarmDays: _parseIntList(json['alarmDays']),
      sharedPoolCategoryName: _normalizeString(json['sharedPoolCategoryName']),
      sharedPoolRemainingMinutes:
          _parseNullableInt(json['sharedPoolRemainingMinutes']),
      sharedPoolTotalMinutes: _parseNullableInt(json['sharedPoolTotalMinutes']),
      sharedPoolTimeWindow: _normalizeString(json['sharedPoolTimeWindow']),
      sharedPoolOutsideWindow: json['sharedPoolOutsideWindow'] == true,
      healthStatus: _normalizeString(json['healthStatus']) ?? 'healthy',
      healthIssueCount: _parseInt(json['healthIssueCount']).clamp(0, 999),
      healthCriticalCount: _parseInt(json['healthCriticalCount']).clamp(0, 999),
      pauseActive: pauseParsed.isActive,
      pauseLabel: pauseParsed.label,
      pausePreset: pauseParsed.preset,
      pauseEndsAtMillis: pauseParsed.endsAtMillis,
      pauseRemainingSeconds: pauseParsed.remainingSeconds,
      pauseAllowLearning: pauseParsed.allowLearningApps,
      wifiLockEnabled: tamperParsed.wifiLockEnabled,
      autoRecoverWifi: tamperParsed.autoRecoverWifi,
      unacknowledgedTamperCount: tamperParsed.unacknowledgedTamperCount,
      latestTamperEventId: tamperParsed.latestTamperEventId,
      latestTamperEventType: tamperParsed.latestTamperEventType,
      latestTamperEventTs: tamperParsed.latestTamperEventTs,
      latestTamperOfflineSec: tamperParsed.latestTamperOfflineSec,
      latestTamperAutoRecovered: tamperParsed.latestTamperAutoRecovered,
      batteryLevel: parseBatteryLevel(json['batteryLevel']),
      isCharging: parseBool(json['isCharging']),
      timestamp: json['timestamp'] != null
          ? DateTime.fromMillisecondsSinceEpoch(_parseInt(json['timestamp']))
          : null,
    );
  }

  VolumeState copyWith({
    int? mediaVolume,
    int? ringtoneVolume,
    int? alarmVolume,
    int? maxMediaVolume,
    int? maxRingtoneVolume,
    int? maxAlarmVolume,
    bool? isMuted,
    bool? isMusicActive,
    String? mediaTitle,
    String? mediaArtist,
    String? mediaPackage,
    int? unreadChatCount,
    String? latestChildChatId,
    String? latestChildChatType,
    String? latestChildChatText,
    int? latestChildChatTimestamp,
    int? latestChildChatDurationMs,
    bool? alarmEnabled,
    int? alarmHour,
    int? alarmMinute,
    List<int>? alarmDays,
    String? sharedPoolCategoryName,
    int? sharedPoolRemainingMinutes,
    int? sharedPoolTotalMinutes,
    String? sharedPoolTimeWindow,
    bool? sharedPoolOutsideWindow,
    String? healthStatus,
    int? healthIssueCount,
    int? healthCriticalCount,
    bool? pauseActive,
    String? pauseLabel,
    String? pausePreset,
    int? pauseEndsAtMillis,
    int? pauseRemainingSeconds,
    bool? pauseAllowLearning,
    int? batteryLevel,
    bool? isCharging,
    DateTime? timestamp,
  }) {
    return VolumeState(
      mediaVolume: mediaVolume ?? this.mediaVolume,
      ringtoneVolume: ringtoneVolume ?? this.ringtoneVolume,
      alarmVolume: alarmVolume ?? this.alarmVolume,
      maxMediaVolume: maxMediaVolume ?? this.maxMediaVolume,
      maxRingtoneVolume: maxRingtoneVolume ?? this.maxRingtoneVolume,
      maxAlarmVolume: maxAlarmVolume ?? this.maxAlarmVolume,
      isMuted: isMuted ?? this.isMuted,
      isMusicActive: isMusicActive ?? this.isMusicActive,
      mediaTitle: mediaTitle ?? this.mediaTitle,
      mediaArtist: mediaArtist ?? this.mediaArtist,
      mediaPackage: mediaPackage ?? this.mediaPackage,
      unreadChatCount: unreadChatCount ?? this.unreadChatCount,
      latestChildChatId: latestChildChatId ?? this.latestChildChatId,
      latestChildChatType: latestChildChatType ?? this.latestChildChatType,
      latestChildChatText: latestChildChatText ?? this.latestChildChatText,
      latestChildChatTimestamp:
          latestChildChatTimestamp ?? this.latestChildChatTimestamp,
      latestChildChatDurationMs:
          latestChildChatDurationMs ?? this.latestChildChatDurationMs,
      alarmEnabled: alarmEnabled ?? this.alarmEnabled,
      alarmHour: alarmHour ?? this.alarmHour,
      alarmMinute: alarmMinute ?? this.alarmMinute,
      alarmDays: alarmDays ?? this.alarmDays,
      sharedPoolCategoryName:
          sharedPoolCategoryName ?? this.sharedPoolCategoryName,
      sharedPoolRemainingMinutes:
          sharedPoolRemainingMinutes ?? this.sharedPoolRemainingMinutes,
      sharedPoolTotalMinutes:
          sharedPoolTotalMinutes ?? this.sharedPoolTotalMinutes,
      sharedPoolTimeWindow:
          sharedPoolTimeWindow ?? this.sharedPoolTimeWindow,
      sharedPoolOutsideWindow:
          sharedPoolOutsideWindow ?? this.sharedPoolOutsideWindow,
      healthStatus: healthStatus ?? this.healthStatus,
      healthIssueCount: healthIssueCount ?? this.healthIssueCount,
      healthCriticalCount: healthCriticalCount ?? this.healthCriticalCount,
      pauseActive: pauseActive ?? this.pauseActive,
      pauseLabel: pauseLabel ?? this.pauseLabel,
      pausePreset: pausePreset ?? this.pausePreset,
      pauseEndsAtMillis: pauseEndsAtMillis ?? this.pauseEndsAtMillis,
      pauseRemainingSeconds:
          pauseRemainingSeconds ?? this.pauseRemainingSeconds,
      pauseAllowLearning: pauseAllowLearning ?? this.pauseAllowLearning,
      batteryLevel: batteryLevel ?? this.batteryLevel,
      isCharging: isCharging ?? this.isCharging,
      timestamp: timestamp ?? this.timestamp,
    );
  }

  bool get isKnown => mediaVolume >= 0;

  @override
  bool operator ==(Object other) {
    if (identical(this, other)) return true;
    return other is VolumeState &&
        other.mediaVolume == mediaVolume &&
        other.ringtoneVolume == ringtoneVolume &&
        other.alarmVolume == alarmVolume &&
        other.maxMediaVolume == maxMediaVolume &&
        other.maxRingtoneVolume == maxRingtoneVolume &&
        other.maxAlarmVolume == maxAlarmVolume &&
        other.isMuted == isMuted &&
        other.isMusicActive == isMusicActive &&
        other.mediaTitle == mediaTitle &&
        other.mediaArtist == mediaArtist &&
        other.mediaPackage == mediaPackage &&
        other.unreadChatCount == unreadChatCount &&
        other.latestChildChatId == latestChildChatId &&
        other.latestChildChatType == latestChildChatType &&
        other.latestChildChatText == latestChildChatText &&
        other.latestChildChatTimestamp == latestChildChatTimestamp &&
        other.latestChildChatDurationMs == latestChildChatDurationMs &&
        other.alarmEnabled == alarmEnabled &&
        other.alarmHour == alarmHour &&
        other.alarmMinute == alarmMinute &&
        listEquals(other.alarmDays, alarmDays) &&
        other.sharedPoolCategoryName == sharedPoolCategoryName &&
        other.sharedPoolRemainingMinutes == sharedPoolRemainingMinutes &&
        other.sharedPoolTotalMinutes == sharedPoolTotalMinutes &&
        other.sharedPoolTimeWindow == sharedPoolTimeWindow &&
        other.sharedPoolOutsideWindow == sharedPoolOutsideWindow &&
        other.healthStatus == healthStatus &&
        other.healthIssueCount == healthIssueCount &&
        other.healthCriticalCount == healthCriticalCount &&
        other.pauseActive == pauseActive &&
        other.pauseLabel == pauseLabel &&
        other.pausePreset == pausePreset &&
        other.pauseEndsAtMillis == pauseEndsAtMillis &&
        other.pauseRemainingSeconds == pauseRemainingSeconds &&
        other.pauseAllowLearning == pauseAllowLearning &&
        other.batteryLevel == batteryLevel &&
        other.isCharging == isCharging;
  }

  @override
  int get hashCode => Object.hashAll([
        mediaVolume,
        ringtoneVolume,
        alarmVolume,
        maxMediaVolume,
        maxRingtoneVolume,
        maxAlarmVolume,
        isMuted,
        isMusicActive,
        mediaTitle,
        mediaArtist,
        mediaPackage,
        unreadChatCount,
        latestChildChatId,
        latestChildChatType,
        latestChildChatText,
        latestChildChatTimestamp,
        latestChildChatDurationMs,
        alarmEnabled,
        alarmHour,
        alarmMinute,
        Object.hashAll(alarmDays),
        sharedPoolCategoryName,
        sharedPoolRemainingMinutes,
        sharedPoolTotalMinutes,
        sharedPoolTimeWindow,
        sharedPoolOutsideWindow,
        healthStatus,
        healthIssueCount,
        healthCriticalCount,
        pauseActive,
        pauseLabel,
        pausePreset,
        pauseEndsAtMillis,
        pauseRemainingSeconds,
        pauseAllowLearning,
        batteryLevel,
        isCharging,
      ]);
}

class VolumeRepository extends ChangeNotifier {
  static const Duration defaultPollingInterval = Duration(seconds: 5);
  static const Duration activePollingInterval = Duration(seconds: 3);

  final http.Client? _httpClient;
  VolumeState _volumeState = const VolumeState();
  bool _isConnected = false;
  DateTime? _lastSeen;
  String? _localIpAddress;
  int _port = 8085;
  Timer? _pollingTimer;
  Duration _currentPollingInterval = defaultPollingInterval;
  String? _activeChildToken;
  LanDiscoveryService? _lanDiscoveryService;
  PairingRepository? _pairingRepository;
  DeviceRediscoveryCoordinator? _rediscoveryCoordinator;
  DeviceRediscoveryCoordinator? _attachedCoordinator;
  DeviceIpUpdatedCallback? _ipUpdatedListener;
  String? _deviceId;
  String? _deviceName;
  ChatNotificationService? _notificationService;
  bool _isRediscovering = false;
  bool _isDisposed = false;

  VolumeRepository({
    http.Client? httpClient,
    DeviceRediscoveryCoordinator? rediscoveryCoordinator,
    ChatNotificationService? notificationService,
  })  : _httpClient = httpClient,
        _rediscoveryCoordinator = rediscoveryCoordinator,
        _notificationService = notificationService;

  VolumeState get volumeState => _volumeState;
  bool get isConnected => _isConnected;
  DateTime? get lastSeen => _lastSeen;
  String? get localIpAddress => _localIpAddress;
  Duration get currentPollingInterval => _currentPollingInterval;
  bool get isRediscovering => _isRediscovering;
  int? get batteryLevel => _volumeState.batteryLevel;
  bool get isCharging => _volumeState.isCharging;
  int get unreadChatCount => _volumeState.unreadChatCount;
  String? get latestChildChatId => _volumeState.latestChildChatId;
  String? get latestChildChatType => _volumeState.latestChildChatType;
  String? get latestChildChatText => _volumeState.latestChildChatText;
  int get latestChildChatTimestamp => _volumeState.latestChildChatTimestamp;
  int get latestChildChatDurationMs => _volumeState.latestChildChatDurationMs;

  void clearUnreadChatCount() {
    if (_volumeState.unreadChatCount != 0) {
      _volumeState = _volumeState.copyWith(unreadChatCount: 0);
      notifyListeners();
    }
  }

  set localIpAddress(String? ip) {
    _localIpAddress = ip;
    notifyListeners();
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
      final matchesDevice = (_deviceId != null && _deviceId == devId) ||
          (_activeChildToken != null && _activeChildToken == devId);
      if (matchesDevice && newIp.isNotEmpty && _localIpAddress != newIp) {
        _localIpAddress = newIp;
        if (port > 0) _port = port;
        notifyListeners();
      }
    };
    target.addOnIpUpdatedListener(_ipUpdatedListener!);
    _attachedCoordinator = target;
  }

  void setDiscoveryDependencies({
    LanDiscoveryService? lanDiscoveryService,
    PairingRepository? pairingRepository,
    String? deviceId,
    String? deviceName,
    DeviceRediscoveryCoordinator? rediscoveryCoordinator,
    ChatNotificationService? notificationService,
  }) {
    _lanDiscoveryService = lanDiscoveryService;
    _pairingRepository = pairingRepository;
    _deviceId = deviceId;
    if (deviceName != null && deviceName.isNotEmpty) {
      _deviceName = deviceName;
    }
    if (rediscoveryCoordinator != null) {
      _rediscoveryCoordinator = rediscoveryCoordinator;
    }
    if (notificationService != null) {
      _notificationService = notificationService;
    }
    _attachCoordinatorListener();
  }

  /// Initialize the repository (no cloud/Firebase required)
  Future<void> initialize() async {
    // Local-First LAN initialization
  }

  /// Starts monitoring and polling the child device over LAN
  void subscribeToDevice(
    String childFcmToken, {
    String? ipAddress,
    String? deviceId,
    String? deviceName,
    PairingRepository? pairingRepo,
    LanDiscoveryService? discoveryService,
    DeviceRediscoveryCoordinator? rediscoveryCoordinator,
    ChatNotificationService? notificationService,
  }) {
    _activeChildToken = childFcmToken;
    if (deviceId != null) _deviceId = deviceId;
    if (deviceName != null && deviceName.isNotEmpty) _deviceName = deviceName;
    if (pairingRepo != null) _pairingRepository = pairingRepo;
    if (discoveryService != null) _lanDiscoveryService = discoveryService;
    if (rediscoveryCoordinator != null) {
      _rediscoveryCoordinator = rediscoveryCoordinator;
    }
    if (notificationService != null) {
      _notificationService = notificationService;
    }
    if (ipAddress != null && ipAddress.isNotEmpty) {
      _localIpAddress = ipAddress;
    } else if ((_localIpAddress == null || _localIpAddress!.isEmpty) && childFcmToken.contains('.')) {
      _localIpAddress = childFcmToken;
    }
    _attachCoordinatorListener();

    _pollingTimer?.cancel();
    _currentPollingInterval = _volumeState.isMusicActive ? activePollingInterval : defaultPollingInterval;
    _startPolling();

    // Initial fetch
    _pollVolumeReport(childFcmToken);
  }

  void _startPolling() {
    _pollingTimer?.cancel();
    _pollingTimer = Timer.periodic(_currentPollingInterval, (_) {
      if (_activeChildToken != null && _activeChildToken!.isNotEmpty) {
        _pollVolumeReport(_activeChildToken!);
      }
    });
  }

  void _updatePollingInterval(bool isMusicActive) {
    final targetInterval = isMusicActive ? activePollingInterval : defaultPollingInterval;
    if (_currentPollingInterval != targetInterval) {
      _currentPollingInterval = targetInterval;
      if (_pollingTimer != null) {
        _startPolling();
      }
    }
  }

  /// Stop background polling
  void stopPolling() {
    _pollingTimer?.cancel();
    _pollingTimer = null;
  }

  String _resolveHost(String childToken) {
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

  @visibleForTesting
  set volumeStateForTesting(VolumeState state) {
    _volumeState = state;
    _updatePollingInterval(state.isMusicActive);
    notifyListeners();
  }

  void _updateVolumeStateLocally(String stream, int level) {
    _volumeState = _volumeState.copyWith(
      mediaVolume: stream == 'MEDIA' || stream == 'ALL' ? level : _volumeState.mediaVolume,
      ringtoneVolume: stream == 'RINGTONE' || stream == 'ALL' ? level : _volumeState.ringtoneVolume,
      alarmVolume: stream == 'ALARM' || stream == 'ALL' ? level : _volumeState.alarmVolume,
      maxMediaVolume: _volumeState.maxMediaVolume,
      maxRingtoneVolume: _volumeState.maxRingtoneVolume,
      maxAlarmVolume: _volumeState.maxAlarmVolume,
      isMuted: level == 0 && (stream == 'ALL' || (stream == 'MEDIA' && _volumeState.ringtoneVolume == 0)),
      timestamp: DateTime.now(),
    );
    _isConnected = true;
    _lastSeen = DateTime.now();
    _updatePollingInterval(_volumeState.isMusicActive);
    notifyListeners();
  }

  /// Send a SET_VOLUME command to the child device via pure LAN HTTP
  Future<bool> setVolume({
    required String childFcmToken,
    required String stream, // MEDIA | RINGTONE | ALARM | ALL
    required int level,
  }) async {
    final host = _resolveHost(childFcmToken);
    try {
      final url = Uri.parse('http://$host:8085/set_volume?stream=$stream&level=$level');
      debugPrint('VolumeRepository: Sending LAN set_volume to $url');
      final body = jsonEncode({'stream': stream, 'level': level});
      final headers = {
        'Content-Type': 'application/json',
        'X-Buddy-Token': childFcmToken,
      };
      final client = _httpClient;
      final response = client != null
          ? await client.post(url, headers: headers, body: body).timeout(const Duration(seconds: 3))
          : await http.post(url, headers: headers, body: body).timeout(const Duration(seconds: 3));

      if (response.statusCode >= 200 && response.statusCode < 300) {
        bool stateUpdated = false;
        try {
          if (response.body.isNotEmpty) {
            final data = jsonDecode(response.body);
            if (data is Map<String, dynamic>) {
              if (data.containsKey('mediaVolume')) {
                final parsed = VolumeState.fromJson(data);
                _volumeState = parsed.timestamp == null
                    ? parsed.copyWith(timestamp: DateTime.now())
                    : parsed;
                _isConnected = true;
                _lastSeen = DateTime.now();
                stateUpdated = true;
                _updatePollingInterval(_volumeState.isMusicActive);
                notifyListeners();
              } else if (data.containsKey('level')) {
                final respLevel = (data['level'] as num).toInt();
                final respStream = (data['stream'] as String?) ?? stream;
                _updateVolumeStateLocally(respStream, respLevel);
                stateUpdated = true;
              }
            }
          }
        } catch (_) {
          // Fall back to local update
        }
        if (!stateUpdated) {
          _updateVolumeStateLocally(stream, level);
        }
        return true;
      } else {
        debugPrint('VolumeRepository: LAN set_volume failed with HTTP ${response.statusCode}');
        _handleUnreachable(childFcmToken);
        return false;
      }
    } catch (e) {
      debugPrint('VolumeRepository: LAN set_volume error: $e');
      _handleUnreachable(childFcmToken);
      return false;
    }
  }

  /// Request a volume report from the child device via pure LAN HTTP
  Future<void> requestVolumeReport(String childFcmToken) async {
    final host = _resolveHost(childFcmToken);
    try {
      final url = Uri.parse('http://$host:$_port/volume_report');
      final client = _httpClient;
      final response = client != null
          ? await client.get(url, headers: {'X-Buddy-Token': childFcmToken}).timeout(const Duration(seconds: 3))
          : await http.get(url, headers: {'X-Buddy-Token': childFcmToken}).timeout(const Duration(seconds: 3));

      if (response.statusCode >= 200 && response.statusCode < 300) {
        final data = jsonDecode(response.body) as Map<String, dynamic>;
        _volumeState = VolumeState.fromJson(data);
        _isConnected = true;
        _lastSeen = DateTime.now();
        _updatePollingInterval(_volumeState.isMusicActive);
        notifyListeners();
        final resolvedDeviceId = (_deviceId != null && _deviceId!.isNotEmpty)
            ? _deviceId!
            : childFcmToken;
        final isBedtime = VolumeState.parseBool(
          data['isBedtimeBlocked'] ?? data['isBedtime'] ?? data['bedtimeActive'],
        );
        unawaited(
          ParentWidgetService.instance.syncStatus(
            deviceId: resolvedDeviceId,
            deviceName: (_deviceName != null && _deviceName!.isNotEmpty)
                ? _deviceName!
                : AppStrings.current.defaultChildDeviceName,
            ip: host,
            port: _port,
            token: childFcmToken,
            isOnline: true,
            isBedtime: isBedtime,
            batteryLevel: _volumeState.batteryLevel,
            isCharging: _volumeState.isCharging,
            isMusicActive: _volumeState.isMusicActive,
            mediaTitle: _volumeState.mediaTitle,
            sharedPoolTotalMinutes: _volumeState.sharedPoolTotalMinutes,
            sharedPoolRemainingMinutes: _volumeState.sharedPoolRemainingMinutes,
            updatedAtMillis: _lastSeen!.millisecondsSinceEpoch,
          ),
        );
        if (_volumeState.unreadChatCount > 0 &&
            _volumeState.latestChildChatId != null &&
            _volumeState.latestChildChatId!.isNotEmpty) {
          unawaited(_triggerChatNotificationIfNeeded());
        }
      } else {
        debugPrint('VolumeRepository: LAN volume_report failed with HTTP ${response.statusCode}');
        _handleUnreachable(childFcmToken);
      }
    } catch (e) {
      debugPrint('VolumeRepository: LAN volume_report error: $e');
      _handleUnreachable(childFcmToken);
    }
  }

  Future<void> _triggerChatNotificationIfNeeded() async {
    final devId = (_deviceId != null && _deviceId!.isNotEmpty)
        ? _deviceId!
        : (_activeChildToken ?? '');
    if (devId.isEmpty) return;
    final devName = (_deviceName != null && _deviceName!.isNotEmpty)
        ? _deviceName!
        : AppStrings.current.defaultChildDeviceName;
    final service = _notificationService ?? ChatNotificationService.instance;
    await service.maybeNotifyFromReport(
      deviceId: devId,
      deviceName: devName,
      unreadCount: _volumeState.unreadChatCount,
      latestMessageId: _volumeState.latestChildChatId,
      latestMessageType: _volumeState.latestChildChatType,
      latestMessageText: _volumeState.latestChildChatText,
      latestTimestamp: _volumeState.latestChildChatTimestamp,
      latestDurationMs: _volumeState.latestChildChatDurationMs,
    );
  }

  /// Polls the volume and music status from the child device (alias for requestVolumeReport)
  Future<void> _pollVolumeReport(String childFcmToken) => requestVolumeReport(childFcmToken);

  /// Stop active media/audio playback (e.g. Spotify) on child device via LAN HTTP
  Future<bool> stopAudioPlayback({String? childToken}) async {
    final token = (childToken != null && childToken.isNotEmpty)
        ? childToken
        : (_activeChildToken ?? '');
    final host = _resolveHost(token);
    try {
      final url = Uri.parse('http://$host:8085/stop_audio');
      debugPrint('VolumeRepository: Sending LAN stop_audio to $url');
      final client = _httpClient;
      final response = client != null
          ? await client.post(url, headers: {'X-Buddy-Token': token}).timeout(const Duration(seconds: 3))
          : await http.post(url, headers: {'X-Buddy-Token': token}).timeout(const Duration(seconds: 3));

      if (response.statusCode >= 200 && response.statusCode < 300) {
        _volumeState = _volumeState.copyWith(
          isMusicActive: false,
          mediaTitle: null,
          mediaArtist: null,
          mediaPackage: null,
          timestamp: DateTime.now(),
        );
        _isConnected = true;
        _lastSeen = DateTime.now();
        _updatePollingInterval(false);
        notifyListeners();
        return true;
      } else {
        debugPrint('VolumeRepository: LAN stop_audio failed with HTTP ${response.statusCode}');
        _handleUnreachable(token);
        return false;
      }
    } catch (e) {
      debugPrint('VolumeRepository: LAN stop_audio error: $e');
      _handleUnreachable(token);
      return false;
    }
  }

  Future<void> _handleUnreachable(String childToken) async {
    _isConnected = false;
    notifyListeners();

    if (_isRediscovering || _isDisposed) return;
    final devId = _deviceId;
    final repo = _pairingRepository;
    final coordinator = _rediscoveryCoordinator;
    if (devId == null || devId.isEmpty || (repo == null && coordinator == null)) {
      return;
    }

    _isRediscovering = true;
    final previousIp = _localIpAddress;
    try {
      final activeCoordinator = coordinator ?? DeviceRediscoveryCoordinator.instance;
      final newIp = await activeCoordinator.rediscoverOnUnreachable(
        deviceId: devId,
        token: childToken,
        failedIp: _localIpAddress,
        hasExplicitConfig: coordinator != null && !identical(coordinator, DeviceRediscoveryCoordinator.instance),
        client: _httpClient,
        pairingRepository: repo,
        discoveryService: _lanDiscoveryService,
      );
      if (newIp != null && newIp.isNotEmpty && !_isDisposed) {
        _localIpAddress = newIp;
        notifyListeners();
        debugPrint('VolumeRepository: Re-discovered device at $newIp');
        if (newIp != previousIp) {
          unawaited(requestVolumeReport(childToken));
        }
      }
    } catch (e) {
      debugPrint('VolumeRepository: Error during re-discovery: $e');
    } finally {
      _isRediscovering = false;
    }
  }

  static String getLastSeenText(DateTime? lastSeen, {DateTime? now, dynamic strings}) {
    final effectiveStrings = strings ?? AppStrings.current;
    if (lastSeen == null) return effectiveStrings.lastSeenNever as String;
    final referenceTime = now ?? DateTime.now();
    final diff = referenceTime.difference(lastSeen);
    if (diff.inSeconds < 10) {
      return effectiveStrings.lastSeenJustNow as String;
    } else if (diff.inSeconds < 60) {
      return effectiveStrings.lastSeenSecondsAgo(diff.inSeconds) as String;
    } else if (diff.inMinutes < 60) {
      return effectiveStrings.lastSeenMinutesAgo(diff.inMinutes) as String;
    } else {
      final hours = diff.inHours;
      if (hours < 24) {
        return effectiveStrings.lastSeenHoursAgo(hours) as String;
      } else {
        return effectiveStrings.lastSeenDaysAgo(diff.inDays) as String;
      }
    }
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
    _pollingTimer?.cancel();
    if (_attachedCoordinator != null && _ipUpdatedListener != null) {
      _attachedCoordinator!.removeOnIpUpdatedListener(_ipUpdatedListener!);
    }
    super.dispose();
  }
}
