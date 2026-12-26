import 'dart:async';
import 'dart:convert';
import 'package:flutter/foundation.dart';
import 'package:http/http.dart' as http;
import 'package:shared_preferences/shared_preferences.dart';
import '../pairing/device_rediscovery_coordinator.dart';
import '../pairing/pairing_repository.dart';
import 'usage_telemetry_models.dart';

/// Repository fetching authenticated 30-day local usage telemetry
/// (`GET /usage_telemetry?days=30`) with per-device offline `SharedPreferences`
/// caching and [DeviceRediscoveryCoordinator] IP updates.
class UsageTelemetryRepository extends ChangeNotifier {
  static const String cacheKeyPrefix = 'usage_telemetry_cache_';
  static const String cacheTimeKeyPrefix = 'usage_telemetry_cached_at_';

  final http.Client? _httpClient;
  final DeviceRediscoveryCoordinator? _rediscoveryCoordinator;
  DeviceRediscoveryCoordinator? _attachedCoordinator;
  DeviceIpUpdatedCallback? _ipUpdatedListener;
  final PairingRepository? _pairingRepository;

  final Map<String, UsageTelemetryPayload> _payloadsByDevice = {};
  final Map<String, DateTime> _lastUpdatedByDevice = {};
  final Map<String, bool> _fromCacheByDevice = {};
  final Map<String, bool> _loadingByDevice = {};
  final Map<String, String?> _errorByDevice = {};

  String? _activeDeviceId;
  String? _activeToken;
  String? _localIpAddress;
  bool _isRediscovering = false;
  bool _isDisposed = false;

  UsageTelemetryRepository({
    http.Client? httpClient,
    DeviceRediscoveryCoordinator? rediscoveryCoordinator,
    PairingRepository? pairingRepository,
  })  : _httpClient = httpClient,
        _rediscoveryCoordinator = rediscoveryCoordinator,
        _pairingRepository = pairingRepository;

  UsageTelemetryPayload? payloadFor(String deviceId) =>
      _payloadsByDevice[deviceId];

  DateTime? lastUpdatedFor(String deviceId) => _lastUpdatedByDevice[deviceId];

  bool isFromCacheFor(String deviceId) => _fromCacheByDevice[deviceId] ?? false;

  bool isLoadingFor(String deviceId) => _loadingByDevice[deviceId] ?? false;

  String? errorFor(String deviceId) => _errorByDevice[deviceId];

  @visibleForTesting
  void setPayloadForTesting(
    String deviceId,
    UsageTelemetryPayload payload, {
    bool isFromCache = false,
    DateTime? updatedAt,
  }) {
    _payloadsByDevice[deviceId] = payload;
    _fromCacheByDevice[deviceId] = isFromCache;
    _lastUpdatedByDevice[deviceId] = updatedAt ?? DateTime.now();
    _loadingByDevice[deviceId] = false;
    _errorByDevice[deviceId] = null;
    notifyListeners();
  }

  void _attachCoordinatorListener() {
    final target =
        _rediscoveryCoordinator ?? DeviceRediscoveryCoordinator.instance;
    if (_attachedCoordinator == target && _ipUpdatedListener != null) {
      return;
    }
    if (_attachedCoordinator != null && _ipUpdatedListener != null) {
      _attachedCoordinator!.removeOnIpUpdatedListener(_ipUpdatedListener!);
    }
    _ipUpdatedListener = (String devId, String newIp, int port) {
      if (_isDisposed) return;
      final matches = (_activeDeviceId != null && _activeDeviceId == devId) ||
          (_activeToken != null && _activeToken == devId);
      if (matches && newIp.isNotEmpty && _localIpAddress != newIp) {
        _localIpAddress = newIp;
        notifyListeners();
      }
    };
    target.addOnIpUpdatedListener(_ipUpdatedListener!);
    _attachedCoordinator = target;
  }

  String _resolveHost(String? localIpAddress, String childToken) {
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

  /// Loads cached telemetry for [deviceId] from local `SharedPreferences`.
  Future<UsageTelemetryPayload?> loadCachedTelemetry(String deviceId) async {
    try {
      final prefs = await SharedPreferences.getInstance();
      final raw = prefs.getString('$cacheKeyPrefix$deviceId');
      if (raw == null || raw.isEmpty) return null;
      final decoded = jsonDecode(raw);
      if (decoded is! Map) return null;
      final payload = UsageTelemetryPayload.fromJson(
        Map<String, dynamic>.from(decoded),
      );
      final cachedAtMs = prefs.getInt('$cacheTimeKeyPrefix$deviceId');
      _payloadsByDevice[deviceId] = payload;
      _fromCacheByDevice[deviceId] = true;
      if (cachedAtMs != null) {
        _lastUpdatedByDevice[deviceId] =
            DateTime.fromMillisecondsSinceEpoch(cachedAtMs);
      }
      notifyListeners();
      return payload;
    } catch (e) {
      debugPrint('UsageTelemetryRepository.loadCachedTelemetry error: $e');
      return null;
    }
  }

  Future<void> _saveCachedTelemetry(
    String deviceId,
    UsageTelemetryPayload payload,
    DateTime updatedAt,
  ) async {
    try {
      final prefs = await SharedPreferences.getInstance();
      await prefs.setString(
        '$cacheKeyPrefix$deviceId',
        jsonEncode(payload.toJson()),
      );
      await prefs.setInt(
        '$cacheTimeKeyPrefix$deviceId',
        updatedAt.millisecondsSinceEpoch,
      );
    } catch (e) {
      debugPrint('UsageTelemetryRepository._saveCachedTelemetry error: $e');
    }
  }

  /// Fetches authenticated `GET http://<ip>:<port>/usage_telemetry?days=30`.
  ///
  /// Preserves any existing cached telemetry if the child tablet is offline or
  /// returns an error.
  Future<UsageTelemetryPayload?> fetchTelemetry({
    required String deviceId,
    required String childToken,
    String? localIpAddress,
    int port = 8085,
    int days = 30,
    bool loadCacheFirst = true,
  }) async {
    _activeDeviceId = deviceId;
    _activeToken = childToken;
    if (localIpAddress != null && localIpAddress.isNotEmpty) {
      _localIpAddress = localIpAddress;
    }
    _attachCoordinatorListener();

    if (loadCacheFirst && !_payloadsByDevice.containsKey(deviceId)) {
      await loadCachedTelemetry(deviceId);
    }

    _loadingByDevice[deviceId] = true;
    _errorByDevice[deviceId] = null;
    notifyListeners();

    final host = _resolveHost(localIpAddress, childToken);
    final clampedDays = days.clamp(1, 30);
    final url = Uri.parse(
      'http://$host:$port/usage_telemetry?days=$clampedDays',
    );
    final client = _httpClient;

    try {
      final response = client != null
          ? await client
              .get(url, headers: {'X-Buddy-Token': childToken})
              .timeout(const Duration(seconds: 4))
          : await http
              .get(url, headers: {'X-Buddy-Token': childToken})
              .timeout(const Duration(seconds: 4));

      if (response.statusCode >= 200 && response.statusCode < 300) {
        final decoded = jsonDecode(utf8.decode(response.bodyBytes));
        if (decoded is Map) {
          final payload = UsageTelemetryPayload.fromJson(
            Map<String, dynamic>.from(decoded),
          );
          final now = DateTime.now();
          _payloadsByDevice[deviceId] = payload;
          _fromCacheByDevice[deviceId] = false;
          _lastUpdatedByDevice[deviceId] = now;
          _errorByDevice[deviceId] = null;
          _loadingByDevice[deviceId] = false;
          await _saveCachedTelemetry(deviceId, payload, now);
          notifyListeners();
          return payload;
        }
      }
      _errorByDevice[deviceId] = 'HTTP ${response.statusCode}';
      if (_payloadsByDevice.containsKey(deviceId)) {
        _fromCacheByDevice[deviceId] = true;
      }
    } catch (e) {
      debugPrint('UsageTelemetryRepository.fetchTelemetry error: $e');
      _errorByDevice[deviceId] = e.toString();
      if (_payloadsByDevice.containsKey(deviceId)) {
        _fromCacheByDevice[deviceId] = true;
      }
      unawaited(_handleConnectionFailure(deviceId, childToken, host));
    }

    _loadingByDevice[deviceId] = false;
    notifyListeners();
    return _payloadsByDevice[deviceId];
  }

  Future<void> _handleConnectionFailure(
    String deviceId,
    String childToken,
    String failedHost,
  ) async {
    if (_isDisposed || _isRediscovering) return;
    if (_rediscoveryCoordinator == null && _pairingRepository == null) return;
    _isRediscovering = true;
    try {
      final coordinator =
          _rediscoveryCoordinator ?? DeviceRediscoveryCoordinator.instance;
      final newIp = await coordinator.rediscoverOnUnreachable(
        deviceId: deviceId,
        token: childToken,
        failedIp: failedHost,
        hasExplicitConfig: true,
        client: _httpClient,
        pairingRepository: _pairingRepository,
      );
      if (newIp != null && newIp.isNotEmpty && !_isDisposed) {
        _localIpAddress = newIp;
        notifyListeners();
      }
    } catch (e) {
      debugPrint('UsageTelemetryRepository rediscovery error: $e');
    } finally {
      _isRediscovering = false;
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
    if (_attachedCoordinator != null && _ipUpdatedListener != null) {
      _attachedCoordinator!.removeOnIpUpdatedListener(_ipUpdatedListener!);
    }
    super.dispose();
  }
}
