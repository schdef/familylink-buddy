import 'dart:async';
import 'dart:convert';
import 'package:flutter/foundation.dart';
import 'package:http/http.dart' as http;
import 'package:shared_preferences/shared_preferences.dart';
import '../pairing/device_rediscovery_coordinator.dart';
import '../pairing/pairing_repository.dart';
import 'alarm_clock_config.dart';

/// Repository managing Kid Alarm Clock state, LAN REST sync, polling, and local caching.
class AlarmClockRepository extends ChangeNotifier {
  final http.Client? _httpClient;
  final SharedPreferences? _prefs;
  DeviceRediscoveryCoordinator? _rediscoveryCoordinator;
  DeviceRediscoveryCoordinator? _attachedCoordinator;
  DeviceIpUpdatedCallback? _ipUpdatedListener;
  PairingRepository? _pairingRepository;

  AlarmClockConfig _config = const AlarmClockConfig();
  Timer? _pollingTimer;
  bool _isDisposed = false;
  bool _isRediscovering = false;
  String? _localIpAddress;
  String? _discoveredIpAddress;
  String? _activeChildToken;
  String? _deviceId;

  AlarmClockRepository({
    http.Client? httpClient,
    SharedPreferences? prefs,
    DeviceRediscoveryCoordinator? rediscoveryCoordinator,
    PairingRepository? pairingRepository,
  })  : _httpClient = httpClient,
        _prefs = prefs,
        _rediscoveryCoordinator = rediscoveryCoordinator,
        _pairingRepository = pairingRepository;

  AlarmClockConfig get config => _config;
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
      _deviceId = deviceId;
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
      final matches = (_deviceId != null && _deviceId == devId) ||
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

  @visibleForTesting
  set config(AlarmClockConfig value) {
    _config = value;
    notifyListeners();
  }

  static String cacheKey(String childToken) => 'cached_alarm_clock_$childToken';

  Future<SharedPreferences?> _getPrefs() async {
    if (_prefs != null) return _prefs;
    try {
      return await SharedPreferences.getInstance();
    } catch (e) {
      debugPrint('AlarmClockRepository: error getting SharedPreferences: $e');
      return null;
    }
  }

  Future<void> _loadCache(String childToken) async {
    try {
      final prefs = await _getPrefs();
      if (prefs == null) return;
      final raw = prefs.getString(cacheKey(childToken));
      if (raw != null && raw.isNotEmpty) {
        final decoded = jsonDecode(raw);
        if (decoded is Map<String, dynamic>) {
          _config = AlarmClockConfig.fromJson(decoded);
          notifyListeners();
        } else if (decoded is Map) {
          _config = AlarmClockConfig.fromJson(Map<String, dynamic>.from(decoded));
          notifyListeners();
        }
      }
    } catch (e) {
      debugPrint('AlarmClockRepository: _loadCache error: $e');
    }
  }

  Future<void> _saveCache(String childToken) async {
    try {
      final prefs = await _getPrefs();
      if (prefs == null) return;
      final jsonStr = jsonEncode(_config.toJson());
      await prefs.setString(cacheKey(childToken), jsonStr);
    } catch (e) {
      debugPrint('AlarmClockRepository: _saveCache error: $e');
    }
  }

  @visibleForTesting
  Future<void> loadCache(String childToken) => _loadCache(childToken);

  @visibleForTesting
  Future<void> saveCache(String childToken) => _saveCache(childToken);

  @visibleForTesting
  Timer? get pollingTimer => _pollingTimer;

  String _resolveHost(String? localIpAddress, String childToken) {
    if (_discoveredIpAddress != null &&
        _discoveredIpAddress!.isNotEmpty &&
        (_activeChildToken == null || _activeChildToken == childToken)) {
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

  Future<void> _handleConnectionFailure(String childToken, String failedHost) async {
    if (_isDisposed || _isRediscovering) return;
    _isRediscovering = true;
    try {
      final coordinator = _rediscoveryCoordinator ?? DeviceRediscoveryCoordinator.instance;
      final newIp = await coordinator.rediscoverOnUnreachable(
        deviceId: _deviceId,
        token: childToken,
        failedIp: failedHost,
        hasExplicitConfig: _rediscoveryCoordinator != null || _pairingRepository != null,
        client: _httpClient,
        pairingRepository: _pairingRepository,
      );
      if (newIp != null && newIp.isNotEmpty && !_isDisposed) {
        _discoveredIpAddress = newIp;
        _localIpAddress = newIp;
        notifyListeners();
      }
    } catch (e) {
      debugPrint('AlarmClockRepository: rediscovery error: $e');
    } finally {
      _isRediscovering = false;
    }
  }

  /// Starts polling the child tablet's alarm configuration with initial cache load.
  Future<void> subscribeToDevice(
    String childToken, {
    String? localIpAddress,
    String? deviceId,
    DeviceRediscoveryCoordinator? rediscoveryCoordinator,
    PairingRepository? pairingRepository,
  }) async {
    if (_activeChildToken != childToken) {
      _discoveredIpAddress = null;
    }
    _activeChildToken = childToken;
    if (localIpAddress != null && localIpAddress.isNotEmpty) {
      _localIpAddress = localIpAddress;
    }
    if (deviceId != null) {
      _deviceId = deviceId;
    }
    if (rediscoveryCoordinator != null) {
      _rediscoveryCoordinator = rediscoveryCoordinator;
    }
    if (pairingRepository != null) {
      _pairingRepository = pairingRepository;
    }
    _attachCoordinatorListener();

    await _loadCache(childToken);
    fetchAlarm(childToken, localIpAddress: localIpAddress);

    _pollingTimer?.cancel();
    _pollingTimer = Timer.periodic(
      const Duration(seconds: 4),
      (_) => fetchAlarm(
        childToken,
        localIpAddress: _discoveredIpAddress ?? localIpAddress,
      ),
    );
  }

  /// Stops periodic background polling.
  void stopPolling() {
    _pollingTimer?.cancel();
    _pollingTimer = null;
  }

  @override
  void dispose() {
    _isDisposed = true;
    stopPolling();
    if (_attachedCoordinator != null && _ipUpdatedListener != null) {
      _attachedCoordinator!.removeOnIpUpdatedListener(_ipUpdatedListener!);
    }
    super.dispose();
  }

  @override
  void notifyListeners() {
    if (!_isDisposed) {
      super.notifyListeners();
    }
  }

  AlarmClockConfig? _parseAlarmResponse(String body) {
    if (body.isEmpty) return null;
    final decoded = jsonDecode(body);
    if (decoded is Map) {
      final Map<String, dynamic> alarmMap;
      if (decoded.containsKey('alarm') && decoded['alarm'] is Map) {
        alarmMap = Map<String, dynamic>.from(decoded['alarm'] as Map);
      } else {
        alarmMap = Map<String, dynamic>.from(decoded);
      }
      return AlarmClockConfig.fromJson(alarmMap);
    }
    return null;
  }

  Future<http.Response> _performGet(Uri url, Map<String, String> headers) {
    final client = _httpClient;
    if (client != null) {
      return client.get(url, headers: headers).timeout(const Duration(seconds: 3));
    }
    return http.get(url, headers: headers).timeout(const Duration(seconds: 3));
  }

  Future<http.Response> _performPost(
    Uri url, {
    required Map<String, String> headers,
    String? body,
  }) {
    final client = _httpClient;
    if (client != null) {
      return client.post(url, headers: headers, body: body).timeout(const Duration(seconds: 3));
    }
    return http.post(url, headers: headers, body: body).timeout(const Duration(seconds: 3));
  }

  /// Fetches the current Kid Alarm Clock config via GET /get_alarm.
  Future<bool> fetchAlarm(
    String childToken, {
    String? localIpAddress,
  }) async {
    final host = _resolveHost(localIpAddress, childToken);
    try {
      final url = Uri.parse('http://$host:8085/get_alarm');
      final response = await _performGet(url, {'X-Buddy-Token': childToken});

      if (response.statusCode >= 200 && response.statusCode < 300) {
        final parsed = _parseAlarmResponse(response.body);
        if (parsed != null) {
          _config = parsed;
          notifyListeners();
          await _saveCache(childToken);
          return true;
        }
      }
    } catch (e) {
      debugPrint('AlarmClockRepository: fetchAlarm error: $e');
      unawaited(_handleConnectionFailure(childToken, host));
    }
    return false;
  }

  /// Optimistically updates and persists alarm configuration via POST /set_alarm.
  Future<bool> saveAlarm(
    String childToken,
    AlarmClockConfig newConfig, {
    String? localIpAddress,
  }) async {
    final previousConfig = _config;
    _config = newConfig;
    notifyListeners();
    await _saveCache(childToken);

    final host = _resolveHost(localIpAddress, childToken);
    try {
      final url = Uri.parse('http://$host:8085/set_alarm');
      final response = await _performPost(
        url,
        headers: {
          'Content-Type': 'application/json',
          'X-Buddy-Token': childToken,
        },
        body: jsonEncode(newConfig.toJson()),
      );

      if (response.statusCode >= 200 && response.statusCode < 300) {
        try {
          final parsed = _parseAlarmResponse(response.body);
          if (parsed != null) {
            _config = parsed;
            notifyListeners();
            await _saveCache(childToken);
          }
        } catch (e) {
          debugPrint('AlarmClockRepository: could not parse set_alarm response: $e');
        }
        return true;
      }
    } catch (e) {
      debugPrint('AlarmClockRepository: saveAlarm error: $e');
      unawaited(_handleConnectionFailure(childToken, host));
    }

    _config = previousConfig;
    notifyListeners();
    await _saveCache(childToken);
    return false;
  }

  /// Optimistically toggles alarm enabled state via POST /toggle_alarm.
  Future<bool> toggleAlarm(
    String childToken,
    bool enabled, {
    String? localIpAddress,
  }) async {
    final previousConfig = _config;
    _config = _config.copyWith(
      isEnabled: enabled,
      isRinging: enabled ? _config.isRinging : false,
    );
    notifyListeners();
    await _saveCache(childToken);

    final host = _resolveHost(localIpAddress, childToken);
    try {
      final url = Uri.parse('http://$host:8085/toggle_alarm');
      final response = await _performPost(
        url,
        headers: {
          'Content-Type': 'application/json',
          'X-Buddy-Token': childToken,
        },
        body: jsonEncode({'enabled': enabled}),
      );

      if (response.statusCode >= 200 && response.statusCode < 300) {
        try {
          final parsed = _parseAlarmResponse(response.body);
          if (parsed != null) {
            _config = parsed;
            notifyListeners();
            await _saveCache(childToken);
          }
        } catch (e) {
          debugPrint('AlarmClockRepository: could not parse toggle_alarm response: $e');
        }
        return true;
      }
    } catch (e) {
      debugPrint('AlarmClockRepository: toggleAlarm error: $e');
      unawaited(_handleConnectionFailure(childToken, host));
    }

    _config = previousConfig;
    notifyListeners();
    await _saveCache(childToken);
    return false;
  }

  /// Stops an active ringing alarm and cancels pending snooze via POST /stop_alarm.
  Future<bool> stopAlarm(
    String childToken, {
    String? localIpAddress,
  }) async {
    final host = _resolveHost(localIpAddress, childToken);
    try {
      final url = Uri.parse('http://$host:8085/stop_alarm');
      final response = await _performPost(
        url,
        headers: {'X-Buddy-Token': childToken},
      );

      if (response.statusCode >= 200 && response.statusCode < 300) {
        AlarmClockConfig? parsed;
        try {
          parsed = _parseAlarmResponse(response.body);
        } catch (e) {
          debugPrint('AlarmClockRepository: could not parse stop_alarm response: $e');
        }
        _config = parsed ?? _config.copyWith(isRinging: false);
        notifyListeners();
        await _saveCache(childToken);
        return true;
      }
    } catch (e) {
      debugPrint('AlarmClockRepository: stopAlarm error: $e');
      unawaited(_handleConnectionFailure(childToken, host));
    }
    return false;
  }
}
