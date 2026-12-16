import 'dart:async';
import 'dart:convert';
import 'package:flutter/foundation.dart';
import 'package:http/http.dart' as http;
import 'package:shared_preferences/shared_preferences.dart';
import '../pairing/device_rediscovery_coordinator.dart';
import '../pairing/pairing_repository.dart';
import 'bedtime_schedule.dart';

class BedtimeRepository extends ChangeNotifier {
  final http.Client? _httpClient;
  final SharedPreferences? _prefs;
  DeviceRediscoveryCoordinator? _rediscoveryCoordinator;
  DeviceRediscoveryCoordinator? _attachedCoordinator;
  DeviceIpUpdatedCallback? _ipUpdatedListener;
  PairingRepository? _pairingRepository;

  BedtimeSchedule _schedule = const BedtimeSchedule();
  Timer? _pollingTimer;
  bool _isDisposed = false;
  bool _isRediscovering = false;
  String? _localIpAddress;
  String? _discoveredIpAddress;
  String? _activeChildToken;
  String? _deviceId;

  BedtimeRepository({
    http.Client? httpClient,
    SharedPreferences? prefs,
    dynamic firestore,
    DeviceRediscoveryCoordinator? rediscoveryCoordinator,
    PairingRepository? pairingRepository,
  })  : _httpClient = httpClient,
        _prefs = prefs,
        _rediscoveryCoordinator = rediscoveryCoordinator,
        _pairingRepository = pairingRepository;

  BedtimeSchedule get schedule => _schedule;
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
  set schedule(BedtimeSchedule value) {
    _schedule = value;
    notifyListeners();
  }

  static String cacheKey(String childToken) => 'cached_bedtime_schedule_$childToken';

  Future<SharedPreferences?> _getPrefs() async {
    if (_prefs != null) return _prefs;
    try {
      return await SharedPreferences.getInstance();
    } catch (e) {
      debugPrint('BedtimeRepository: error getting SharedPreferences: $e');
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
          _schedule = BedtimeSchedule.fromJson(decoded);
          notifyListeners();
        } else if (decoded is Map) {
          _schedule = BedtimeSchedule.fromJson(Map<String, dynamic>.from(decoded));
          notifyListeners();
        }
      }
    } catch (e) {
      debugPrint('BedtimeRepository: _loadCache error: $e');
    }
  }

  Future<void> _saveCache(String childToken) async {
    try {
      final prefs = await _getPrefs();
      if (prefs == null) return;
      final jsonStr = jsonEncode(_schedule.toJson());
      await prefs.setString(cacheKey(childToken), jsonStr);
    } catch (e) {
      debugPrint('BedtimeRepository: _saveCache error: $e');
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
      debugPrint('BedtimeRepository: rediscovery error: $e');
    } finally {
      _isRediscovering = false;
    }
  }

  /// Starts listening to device schedule over LAN with initial cache load and periodic polling
  Future<void> subscribeToDevice(
    String childFcmToken, {
    String? localIpAddress,
    String? deviceId,
    DeviceRediscoveryCoordinator? rediscoveryCoordinator,
    PairingRepository? pairingRepository,
  }) async {
    if (_activeChildToken != childFcmToken) {
      _discoveredIpAddress = null;
    }
    _activeChildToken = childFcmToken;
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

    await _loadCache(childFcmToken);
    fetchSchedule(childFcmToken, localIpAddress: localIpAddress);

    _pollingTimer?.cancel();
    _pollingTimer = Timer.periodic(
      const Duration(seconds: 4),
      (_) => fetchSchedule(
        childFcmToken,
        localIpAddress: _discoveredIpAddress ?? localIpAddress,
      ),
    );
  }

  /// Stops background polling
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

  /// Fetches bedtime schedule from child device via GET /get_schedule over LAN
  Future<bool> fetchSchedule(
    String childFcmToken, {
    String? localIpAddress,
  }) async {
    final host = _resolveHost(localIpAddress, childFcmToken);
    try {
      final url = Uri.parse('http://$host:8085/get_schedule');
      final client = _httpClient;
      final response = client != null
          ? await client.get(
              url,
              headers: {'X-Buddy-Token': childFcmToken},
            ).timeout(const Duration(seconds: 3))
          : await http.get(
              url,
              headers: {'X-Buddy-Token': childFcmToken},
            ).timeout(const Duration(seconds: 3));

      if (response.statusCode >= 200 && response.statusCode < 300) {
        final data = jsonDecode(response.body);
        if (data is Map) {
          final Map<String, dynamic> scheduleMap;
          if (data.containsKey('schedule') && data['schedule'] is Map) {
            scheduleMap = Map<String, dynamic>.from(data['schedule'] as Map);
          } else {
            scheduleMap = Map<String, dynamic>.from(data);
          }
          _schedule = BedtimeSchedule.fromJson(scheduleMap);
          notifyListeners();
          await _saveCache(childFcmToken);
          return true;
        }
      }
    } catch (e) {
      debugPrint('BedtimeRepository: fetchSchedule error: $e');
      unawaited(_handleConnectionFailure(childFcmToken, host));
    }
    return false;
  }

  /// Saves the schedule directly via REST endpoint http://$localIpAddress:8085/set_schedule
  Future<bool> saveSchedule(
    String childFcmToken,
    BedtimeSchedule newSchedule, {
    String? localIpAddress,
  }) async {
    final previousSchedule = _schedule;
    _schedule = newSchedule;
    notifyListeners();

    final host = _resolveHost(localIpAddress, childFcmToken);
    try {
      final url = Uri.parse('http://$host:8085/set_schedule');
      final client = _httpClient;
      final response = client != null
          ? await client.post(
              url,
              headers: {
                'Content-Type': 'application/json',
                'X-Buddy-Token': childFcmToken,
              },
              body: jsonEncode(newSchedule.toJson()),
            ).timeout(const Duration(seconds: 3))
          : await http.post(
              url,
              headers: {
                'Content-Type': 'application/json',
                'X-Buddy-Token': childFcmToken,
              },
              body: jsonEncode(newSchedule.toJson()),
            ).timeout(const Duration(seconds: 3));

      if (response.statusCode >= 200 && response.statusCode < 300) {
        debugPrint('Direct HTTP set_schedule succeeded ($host)');
        try {
          if (response.body.isNotEmpty) {
            final decoded = jsonDecode(response.body);
            if (decoded is Map && decoded['schedule'] is Map) {
              _schedule = BedtimeSchedule.fromJson(
                Map<String, dynamic>.from(decoded['schedule'] as Map),
              );
              notifyListeners();
            }
          }
        } catch (e) {
          debugPrint('BedtimeRepository: could not parse set_schedule response schedule: $e');
        }
        await _saveCache(childFcmToken);
        return true;
      }
    } catch (e) {
      debugPrint('Direct HTTP set_schedule error: $e');
      unawaited(_handleConnectionFailure(childFcmToken, host));
    }

    _schedule = previousSchedule;
    notifyListeners();
    await _saveCache(childFcmToken);
    return false;
  }

  /// Toggles manual Wi-Fi block status via http://$localIpAddress:8085/toggle_wifi?block=$block
  Future<bool> toggleManualBlock(
    String childFcmToken,
    bool block, {
    String? localIpAddress,
  }) async {
    final previousSchedule = _schedule;
    _schedule = _schedule.copyWith(isCurrentlyBlocked: block);
    notifyListeners();

    final host = _resolveHost(localIpAddress, childFcmToken);
    try {
      final url = Uri.parse('http://$host:8085/toggle_wifi?block=$block');
      final client = _httpClient;
      final response = client != null
          ? await client.post(
              url,
              headers: {'X-Buddy-Token': childFcmToken},
            ).timeout(const Duration(seconds: 3))
          : await http.post(
              url,
              headers: {'X-Buddy-Token': childFcmToken},
            ).timeout(const Duration(seconds: 3));

      if (response.statusCode >= 200 && response.statusCode < 300) {
        debugPrint('Direct HTTP toggle_wifi succeeded ($host): block=$block');
        try {
          if (response.body.isNotEmpty) {
            final decoded = jsonDecode(response.body);
            if (decoded is Map && decoded['isCurrentlyBlocked'] is bool) {
              final serverBlocked = decoded['isCurrentlyBlocked'] as bool;
              if (_schedule.isCurrentlyBlocked != serverBlocked) {
                _schedule = _schedule.copyWith(isCurrentlyBlocked: serverBlocked);
                notifyListeners();
              }
            }
          }
        } catch (e) {
          debugPrint('BedtimeRepository: could not parse toggle_wifi response: $e');
        }
        await _saveCache(childFcmToken);
        return true;
      }
    } catch (e) {
      debugPrint('Direct HTTP toggle_wifi error: $e');
      unawaited(_handleConnectionFailure(childFcmToken, host));
    }

    _schedule = previousSchedule;
    notifyListeners();
    await _saveCache(childFcmToken);
    return false;
  }
}
