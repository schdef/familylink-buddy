import 'dart:async';
import 'dart:convert';
import 'package:flutter/foundation.dart';
import 'package:http/http.dart' as http;
import 'package:shared_preferences/shared_preferences.dart';
import '../pairing/device_rediscovery_coordinator.dart';
import '../pairing/pairing_repository.dart';
import 'bedtime_alert_models.dart';

/// Repository managing optional Bedtime Activity Alert settings (#22) over LAN.
///
/// Follows AGENTS.md §2.6: mutating operations perform **strict rollback** on
/// both in-memory state and local `SharedPreferences` cache if the child tablet
/// is unreachable or returns a non-2xx HTTP status.
class BedtimeAlertsRepository extends ChangeNotifier {
  final http.Client? _httpClient;
  final SharedPreferences? _prefs;
  DeviceRediscoveryCoordinator? _rediscoveryCoordinator;
  DeviceRediscoveryCoordinator? _attachedCoordinator;
  DeviceIpUpdatedCallback? _ipUpdatedListener;
  PairingRepository? _pairingRepository;

  BedtimeAlertConfig _config = const BedtimeAlertConfig();
  List<SuggestedAudioApp> _suggestedAudioApps = const [];
  bool _isCurrentlyInAlertWindow = false;
  int _snoozedUntilMillis = 0;
  bool _isLoading = false;
  bool _isSaving = false;
  bool _hasLoaded = false;
  bool _isDisposed = false;
  bool _isRediscovering = false;
  String? _localIpAddress;
  String? _discoveredIpAddress;
  String? _activeChildToken;
  String? _deviceId;
  int _port = 8085;

  BedtimeAlertsRepository({
    http.Client? httpClient,
    SharedPreferences? prefs,
    DeviceRediscoveryCoordinator? rediscoveryCoordinator,
    PairingRepository? pairingRepository,
  })  : _httpClient = httpClient,
        _prefs = prefs,
        _rediscoveryCoordinator = rediscoveryCoordinator,
        _pairingRepository = pairingRepository;

  BedtimeAlertConfig get config => _config;
  List<SuggestedAudioApp> get suggestedAudioApps => _suggestedAudioApps;
  bool get isCurrentlyInAlertWindow => _isCurrentlyInAlertWindow;
  int get snoozedUntilMillis => _snoozedUntilMillis;
  bool get isLoading => _isLoading;
  bool get isSaving => _isSaving;
  bool get hasLoaded => _hasLoaded;
  String? get localIpAddress => _discoveredIpAddress ?? _localIpAddress;

  bool isSnoozed({int? nowMillis}) {
    final now = nowMillis ?? DateTime.now().millisecondsSinceEpoch;
    return _snoozedUntilMillis > now;
  }

  static String cacheKey(String childToken) =>
      'cached_bedtime_alert_config_$childToken';

  static String suggestedAppsCacheKey(String childToken) =>
      'cached_bedtime_alert_suggested_apps_$childToken';

  set localIpAddress(String? ip) {
    _localIpAddress = ip;
    _discoveredIpAddress = ip;
    notifyListeners();
  }

  void setDiscoveryDependencies({
    DeviceRediscoveryCoordinator? rediscoveryCoordinator,
    PairingRepository? pairingRepository,
    String? deviceId,
    int? port,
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
    if (port != null && port > 0 && port <= 65535) {
      _port = port;
    }
    _attachCoordinatorListener();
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
      final matches = (_deviceId != null && _deviceId == devId) ||
          (_activeChildToken != null && _activeChildToken == devId);
      if (matches && newIp.isNotEmpty && _discoveredIpAddress != newIp) {
        _discoveredIpAddress = newIp;
        _localIpAddress = newIp;
        if (port > 0 && port <= 65535) _port = port;
        notifyListeners();
      }
    };
    target.addOnIpUpdatedListener(_ipUpdatedListener!);
    _attachedCoordinator = target;
  }

  @visibleForTesting
  set configForTesting(BedtimeAlertConfig value) {
    _config = value;
    notifyListeners();
  }

  @visibleForTesting
  set suggestedAudioAppsForTesting(List<SuggestedAudioApp> apps) {
    _suggestedAudioApps = List.unmodifiable(apps);
    notifyListeners();
  }

  @visibleForTesting
  void setWindowStateForTesting({bool? isInWindow, int? snoozedUntilMillis}) {
    if (isInWindow != null) _isCurrentlyInAlertWindow = isInWindow;
    if (snoozedUntilMillis != null) _snoozedUntilMillis = snoozedUntilMillis;
    notifyListeners();
  }

  Future<SharedPreferences?> _getPrefs() async {
    if (_prefs != null) return _prefs;
    try {
      return await SharedPreferences.getInstance();
    } catch (e) {
      debugPrint('BedtimeAlertsRepository: prefs error: $e');
      return null;
    }
  }

  Future<void> loadCache(String childToken) async {
    try {
      final prefs = await _getPrefs();
      if (prefs == null) return;
      final rawConfig = prefs.getString(cacheKey(childToken));
      if (rawConfig != null && rawConfig.isNotEmpty) {
        final decoded = jsonDecode(rawConfig);
        if (decoded is Map) {
          _config = BedtimeAlertConfig.fromJson(
            Map<String, dynamic>.from(decoded),
          );
          _hasLoaded = true;
        }
      }
      final rawSuggested = prefs.getString(suggestedAppsCacheKey(childToken));
      if (rawSuggested != null && rawSuggested.isNotEmpty) {
        final decoded = jsonDecode(rawSuggested);
        if (decoded is List) {
          _suggestedAudioApps = List.unmodifiable(
            decoded
                .whereType<Map>()
                .map((e) => SuggestedAudioApp.fromJson(
                      Map<String, dynamic>.from(e),
                    ))
                .where((a) => a.packageName.isNotEmpty),
          );
        }
      }
      notifyListeners();
    } catch (e) {
      debugPrint('BedtimeAlertsRepository: loadCache error: $e');
    }
  }

  Future<void> _saveCache(String childToken) async {
    try {
      final prefs = await _getPrefs();
      if (prefs == null) return;
      await prefs.setString(cacheKey(childToken), jsonEncode(_config.toJson()));
      await prefs.setString(
        suggestedAppsCacheKey(childToken),
        jsonEncode(_suggestedAudioApps.map((a) => a.toJson()).toList()),
      );
    } catch (e) {
      debugPrint('BedtimeAlertsRepository: saveCache error: $e');
    }
  }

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
    if (childToken == 'emulator') return '10.0.2.2';
    if (childToken.contains('.')) return childToken;
    return '10.0.2.2';
  }

  Future<void> _handleConnectionFailure(
    String childToken,
    String failedHost,
  ) async {
    if (_isDisposed || _isRediscovering) return;
    _isRediscovering = true;
    try {
      final coordinator =
          _rediscoveryCoordinator ?? DeviceRediscoveryCoordinator.instance;
      final newIp = await coordinator.rediscoverOnUnreachable(
        deviceId: _deviceId,
        token: childToken,
        failedIp: failedHost,
        hasExplicitConfig:
            _rediscoveryCoordinator != null || _pairingRepository != null,
        client: _httpClient,
        pairingRepository: _pairingRepository,
      );
      if (newIp != null && newIp.isNotEmpty && !_isDisposed) {
        _discoveredIpAddress = newIp;
        _localIpAddress = newIp;
        notifyListeners();
      }
    } catch (e) {
      debugPrint('BedtimeAlertsRepository: rediscovery error: $e');
    } finally {
      _isRediscovering = false;
    }
  }

  int _parseLong(dynamic raw, int fallback) {
    if (raw is num) return raw.toInt();
    if (raw is String) return int.tryParse(raw.trim()) ?? fallback;
    return fallback;
  }

  /// Fetches config, suggested audio apps, and window state from `GET /bedtime_alerts/config`.
  Future<bool> fetchConfig(
    String childToken, {
    String? localIpAddress,
    String? deviceId,
    int? port,
    bool loadCachedFirst = true,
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
    if (port != null && port > 0 && port <= 65535) {
      _port = port;
    }
    _attachCoordinatorListener();

    if (loadCachedFirst) {
      await loadCache(childToken);
    }

    _isLoading = true;
    notifyListeners();

    final host = _resolveHost(localIpAddress, childToken);
    try {
      final url = Uri.parse('http://$host:$_port/bedtime_alerts/config');
      final client = _httpClient;
      final response = client != null
          ? await client
              .get(url, headers: {'X-Buddy-Token': childToken})
              .timeout(const Duration(seconds: 3))
          : await http
              .get(url, headers: {'X-Buddy-Token': childToken})
              .timeout(const Duration(seconds: 3));

      if (response.statusCode >= 200 && response.statusCode < 300) {
        final decoded = jsonDecode(response.body);
        if (decoded is Map) {
          final map = Map<String, dynamic>.from(decoded);
          final configMap = map['config'] is Map
              ? Map<String, dynamic>.from(map['config'] as Map)
              : map;
          _config = BedtimeAlertConfig.fromJson(configMap);

          if (map['suggestedAudioApps'] is List) {
            _suggestedAudioApps = List.unmodifiable(
              (map['suggestedAudioApps'] as List)
                  .whereType<Map>()
                  .map((e) => SuggestedAudioApp.fromJson(
                        Map<String, dynamic>.from(e),
                      ))
                  .where((a) => a.packageName.isNotEmpty),
            );
          }

          if (map.containsKey('isCurrentlyInAlertWindow')) {
            _isCurrentlyInAlertWindow =
                map['isCurrentlyInAlertWindow'] == true;
          } else if (map.containsKey('isInWindow')) {
            _isCurrentlyInAlertWindow = map['isInWindow'] == true;
          }

          if (map.containsKey('snoozedUntilMillis')) {
            _snoozedUntilMillis = _parseLong(map['snoozedUntilMillis'], 0);
          }

          _hasLoaded = true;
          await _saveCache(childToken);
          _isLoading = false;
          notifyListeners();
          return true;
        }
      }
    } catch (e) {
      debugPrint('BedtimeAlertsRepository: fetchConfig error: $e');
      unawaited(_handleConnectionFailure(childToken, host));
    }

    _isLoading = false;
    notifyListeners();
    return false;
  }

  /// Persists config to `POST /bedtime_alerts/config` with strict rollback on failure.
  ///
  /// Both in-memory state and `SharedPreferences` cache are rolled back to the
  /// previous snapshot if the child tablet returns non-2xx or cannot be reached.
  Future<bool> saveConfig(
    String childToken,
    BedtimeAlertConfig newConfig, {
    String? localIpAddress,
    int? port,
  }) async {
    _activeChildToken = childToken;
    if (port != null && port > 0 && port <= 65535) {
      _port = port;
    }

    final previousConfig = _config;
    final previousInWindow = _isCurrentlyInAlertWindow;
    final prefs = await _getPrefs();
    final previousRawCache = prefs?.getString(cacheKey(childToken));

    // Optimistic update (memory + cache)
    _config = newConfig;
    _isSaving = true;
    notifyListeners();
    if (prefs != null) {
      try {
        await prefs.setString(
          cacheKey(childToken),
          jsonEncode(newConfig.toJson()),
        );
      } catch (_) {}
    }

    final host = _resolveHost(localIpAddress, childToken);
    try {
      final url = Uri.parse('http://$host:$_port/bedtime_alerts/config');
      final headers = <String, String>{
        'Content-Type': 'application/json',
        'X-Buddy-Token': childToken,
      };
      final body = jsonEncode(newConfig.toJson());
      final client = _httpClient;
      final response = client != null
          ? await client
              .post(url, headers: headers, body: body)
              .timeout(const Duration(seconds: 3))
          : await http
              .post(url, headers: headers, body: body)
              .timeout(const Duration(seconds: 3));

      if (response.statusCode >= 200 && response.statusCode < 300) {
        try {
          if (response.body.isNotEmpty) {
            final decoded = jsonDecode(response.body);
            if (decoded is Map) {
              final map = Map<String, dynamic>.from(decoded);
              if (map['config'] is Map) {
                _config = BedtimeAlertConfig.fromJson(
                  Map<String, dynamic>.from(map['config'] as Map),
                );
              }
              if (map.containsKey('isCurrentlyInAlertWindow')) {
                _isCurrentlyInAlertWindow =
                    map['isCurrentlyInAlertWindow'] == true;
              } else if (map.containsKey('isInWindow')) {
                _isCurrentlyInAlertWindow = map['isInWindow'] == true;
              }
            }
          }
        } catch (e) {
          debugPrint('BedtimeAlertsRepository: saveConfig parse warning: $e');
        }
        _hasLoaded = true;
        await _saveCache(childToken);
        _isSaving = false;
        notifyListeners();
        return true;
      }
    } catch (e) {
      debugPrint('BedtimeAlertsRepository: saveConfig error: $e');
      unawaited(_handleConnectionFailure(childToken, host));
    }

    // Strict rollback on sync failure (in-memory + SharedPreferences cache)
    _config = previousConfig;
    _isCurrentlyInAlertWindow = previousInWindow;
    if (prefs != null) {
      try {
        if (previousRawCache != null) {
          await prefs.setString(cacheKey(childToken), previousRawCache);
        } else {
          await prefs.remove(cacheKey(childToken));
        }
      } catch (_) {}
    }
    _isSaving = false;
    notifyListeners();
    return false;
  }

  /// Snoozes bedtime alerts on the child tablet via `POST /bedtime_alerts/snooze`.
  Future<bool> snooze(
    String childToken, {
    int minutes = 5,
    String? localIpAddress,
    int? port,
  }) async {
    _activeChildToken = childToken;
    if (port != null && port > 0 && port <= 65535) {
      _port = port;
    }

    final host = _resolveHost(localIpAddress, childToken);
    try {
      final url = Uri.parse('http://$host:$_port/bedtime_alerts/snooze');
      final headers = <String, String>{
        'Content-Type': 'application/json',
        'X-Buddy-Token': childToken,
      };
      final body = jsonEncode({'minutes': minutes});
      final client = _httpClient;
      final response = client != null
          ? await client
              .post(url, headers: headers, body: body)
              .timeout(const Duration(seconds: 3))
          : await http
              .post(url, headers: headers, body: body)
              .timeout(const Duration(seconds: 3));

      if (response.statusCode >= 200 && response.statusCode < 300) {
        final fallbackUntil =
            DateTime.now().millisecondsSinceEpoch + (minutes * 60000);
        try {
          if (response.body.isNotEmpty) {
            final decoded = jsonDecode(response.body);
            if (decoded is Map && decoded.containsKey('snoozedUntilMillis')) {
              _snoozedUntilMillis =
                  _parseLong(decoded['snoozedUntilMillis'], fallbackUntil);
            } else {
              _snoozedUntilMillis = fallbackUntil;
            }
          } else {
            _snoozedUntilMillis = fallbackUntil;
          }
        } catch (_) {
          _snoozedUntilMillis = fallbackUntil;
        }
        notifyListeners();
        return true;
      }
    } catch (e) {
      debugPrint('BedtimeAlertsRepository: snooze error: $e');
      unawaited(_handleConnectionFailure(childToken, host));
    }
    return false;
  }

  @override
  void dispose() {
    _isDisposed = true;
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
}
