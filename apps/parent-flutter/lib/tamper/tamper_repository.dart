import 'dart:async';
import 'dart:convert';
import 'package:flutter/foundation.dart';
import 'package:http/http.dart' as http;
import 'package:shared_preferences/shared_preferences.dart';
import '../pairing/pairing_repository.dart';
import 'tamper_models.dart';

/// Repository managing Always-On Wi-Fi Lock & Tamper Alerts (#10) over local LAN HTTP
/// (`GET /get_tamper_policy`, `POST /set_tamper_policy`, `GET /tamper_events`,
/// `POST /tamper_events/ack`) with `X-Buddy-Token` authentication and strict rollback
/// on sync failure.
class TamperRepository extends ChangeNotifier {
  static const String _policyCachePrefix = 'tamper_policy_cache_';
  static const String _eventsCachePrefix = 'tamper_events_cache_';

  final http.Client? _httpClient;
  final Duration _requestTimeout;

  final Map<String, ConnectivityTamperPolicy> _policyByToken = {};
  final Map<String, List<ConnectivityTamperEvent>> _eventsByToken = {};
  final Map<String, int> _unackCountByToken = {};
  final Map<String, String> _latestTypeByToken = {};
  final Map<String, int> _latestOfflineSecByToken = {};
  final Map<String, bool> _latestAutoRecoveredByToken = {};
  final Map<String, int> _latestTsByToken = {};
  final Map<String, bool> _loadingByToken = {};
  final Map<String, bool> _savingByToken = {};
  final Map<String, String?> _lastErrorByToken = {};
  final Map<String, DateTime> _updatedAtByToken = {};
  bool _isDisposed = false;

  TamperRepository({
    http.Client? client,
    Duration requestTimeout = const Duration(seconds: 6),
  })  : _httpClient = client,
        _requestTimeout = requestTimeout;

  @override
  void dispose() {
    _isDisposed = true;
    super.dispose();
  }

  void _safeNotify() {
    if (!_isDisposed) notifyListeners();
  }

  ConnectivityTamperPolicy policyFor(String token) =>
      _policyByToken[token] ?? const ConnectivityTamperPolicy();

  List<ConnectivityTamperEvent> eventsFor(String token) =>
      List.unmodifiable(_eventsByToken[token] ?? const []);

  int unacknowledgedCountFor(String token) => _unackCountByToken[token] ?? 0;

  DateTime? lastUpdatedAtFor(String token) => _updatedAtByToken[token];

  String latestEventTypeFor(String token) => _latestTypeByToken[token] ?? '';

  int latestOfflineSecFor(String token) => _latestOfflineSecByToken[token] ?? 0;

  bool latestAutoRecoveredFor(String token) =>
      _latestAutoRecoveredByToken[token] ?? false;

  int latestEventTsFor(String token) => _latestTsByToken[token] ?? 0;

  bool isLoadingFor(String token) => _loadingByToken[token] ?? false;

  bool isSavingFor(String token) => _savingByToken[token] ?? false;

  String? lastErrorFor(String token) => _lastErrorByToken[token];

  String _resolveHost(PairedDevice device) {
    final ip = device.localIpAddress?.trim();
    if (ip != null && ip.isNotEmpty) return ip;
    if (device.token == 'emulator') return '10.0.2.2';
    if (device.token.contains('.')) return device.token;
    return '10.0.2.2';
  }

  Uri _buildUri(PairedDevice device, String path) {
    return Uri.parse('http://${_resolveHost(device)}:${device.port}$path');
  }

  Map<String, String> _headers(PairedDevice device) => {
        'X-Buddy-Token': device.token,
        'Content-Type': 'application/json',
      };

  Future<void> _savePolicyCache(
      String token, ConnectivityTamperPolicy policy) async {
    try {
      final prefs = await SharedPreferences.getInstance();
      await prefs.setString(
          '$_policyCachePrefix$token', jsonEncode(policy.toJson()));
    } catch (_) {
      // Ignore cache write errors in restricted test environments.
    }
  }

  Future<ConnectivityTamperPolicy?> _readPolicyCache(String token) async {
    try {
      final prefs = await SharedPreferences.getInstance();
      final raw = prefs.getString('$_policyCachePrefix$token');
      if (raw == null || raw.isEmpty) return null;
      return ConnectivityTamperPolicy.fromJson(
        Map<String, dynamic>.from(jsonDecode(raw) as Map),
      );
    } catch (_) {
      return null;
    }
  }

  Future<void> _saveEventsCache(
      String token, List<ConnectivityTamperEvent> events) async {
    try {
      final prefs = await SharedPreferences.getInstance();
      await prefs.setString(
        '$_eventsCachePrefix$token',
        jsonEncode(events.map((e) => e.toJson()).toList()),
      );
    } catch (_) {
      // Ignore cache write errors in restricted test environments.
    }
  }

  Future<void> loadCached(String token) async {
    if (token.isEmpty) return;
    var changed = false;
    final cachedPolicy = await _readPolicyCache(token);
    if (cachedPolicy != null && !_policyByToken.containsKey(token)) {
      _policyByToken[token] = cachedPolicy;
      changed = true;
    }
    try {
      final prefs = await SharedPreferences.getInstance();
      final rawEvents = prefs.getString('$_eventsCachePrefix$token');
      if (rawEvents != null &&
          rawEvents.isNotEmpty &&
          !_eventsByToken.containsKey(token)) {
        final decoded = jsonDecode(rawEvents);
        if (decoded is List) {
          final parsed = decoded
              .whereType<Map>()
              .map((m) => ConnectivityTamperEvent.fromJson(
                  Map<String, dynamic>.from(m)))
              .toList();
          _eventsByToken[token] = parsed;
          _unackCountByToken[token] =
              parsed.where((e) => !e.acknowledged).length;
          changed = true;
        }
      }
    } catch (_) {
      // Ignore cache read errors.
    }
    if (changed) _safeNotify();
  }

  /// Ingests compact tamper summary fields received from `/status`, `/volume_report`,
  /// or SSE payloads without clobbering richer state unnecessarily.
  void ingestSummary(String token, TamperStatusSnapshot snapshot) {
    if (token.isEmpty) return;
    var changed = false;
    final newPolicy = ConnectivityTamperPolicy(
      wifiLockEnabled: snapshot.wifiLockEnabled,
      autoRecoverWifi: snapshot.autoRecoverWifi,
    );
    if (_policyByToken[token] != newPolicy) {
      _policyByToken[token] = newPolicy;
      changed = true;
    }
    if (_unackCountByToken[token] != snapshot.unacknowledgedTamperCount) {
      _unackCountByToken[token] = snapshot.unacknowledgedTamperCount;
      changed = true;
    }
    if (_latestTypeByToken[token] != snapshot.latestTamperEventType) {
      _latestTypeByToken[token] = snapshot.latestTamperEventType;
      changed = true;
    }
    if (_latestOfflineSecByToken[token] != snapshot.latestTamperOfflineSec) {
      _latestOfflineSecByToken[token] = snapshot.latestTamperOfflineSec;
      changed = true;
    }
    if (_latestAutoRecoveredByToken[token] !=
        snapshot.latestTamperAutoRecovered) {
      _latestAutoRecoveredByToken[token] = snapshot.latestTamperAutoRecovered;
      changed = true;
    }
    if (_latestTsByToken[token] != snapshot.latestTamperEventTs) {
      _latestTsByToken[token] = snapshot.latestTamperEventTs;
      changed = true;
    }
    if (changed) {
      _updatedAtByToken[token] = DateTime.now();
      _safeNotify();
    }
  }

  Future<bool> fetchPolicy(PairedDevice device) async {
    final token = device.token;
    if (token.isEmpty) return false;
    final client = _httpClient ?? http.Client();
    final ownsClient = _httpClient == null;
    try {
      final resp = await client
          .get(_buildUri(device, '/get_tamper_policy'), headers: _headers(device))
          .timeout(_requestTimeout);
      if (resp.statusCode >= 200 && resp.statusCode < 300) {
        final decoded =
            Map<String, dynamic>.from(jsonDecode(resp.body) as Map);
        final policy = ConnectivityTamperPolicy.fromJson(decoded);
        _policyByToken[token] = policy;
        if (decoded.containsKey('unacknowledgedTamperCount')) {
          _unackCountByToken[token] =
              (decoded['unacknowledgedTamperCount'] as num?)?.toInt() ?? 0;
        }
        _updatedAtByToken[token] = DateTime.now();
        _lastErrorByToken[token] = null;
        await _savePolicyCache(token, policy);
        _safeNotify();
        return true;
      }
      _lastErrorByToken[token] = 'HTTP ${resp.statusCode}';
      _safeNotify();
      return false;
    } catch (e) {
      _lastErrorByToken[token] = e.toString();
      _safeNotify();
      return false;
    } finally {
      if (ownsClient) client.close();
    }
  }

  Future<bool> fetchEvents(PairedDevice device) async {
    final token = device.token;
    if (token.isEmpty) return false;
    _loadingByToken[token] = true;
    _safeNotify();

    final client = _httpClient ?? http.Client();
    final ownsClient = _httpClient == null;
    try {
      final resp = await client
          .get(_buildUri(device, '/tamper_events'), headers: _headers(device))
          .timeout(_requestTimeout);
      if (resp.statusCode >= 200 && resp.statusCode < 300) {
        final decoded =
            Map<String, dynamic>.from(jsonDecode(resp.body) as Map);
        final rawList = decoded['events'];
        final parsed = rawList is List
            ? rawList
                .whereType<Map>()
                .map((m) => ConnectivityTamperEvent.fromJson(
                    Map<String, dynamic>.from(m)))
                .toList()
            : <ConnectivityTamperEvent>[];
        _eventsByToken[token] = parsed;
        final unack = (decoded['unacknowledgedTamperCount'] as num?)?.toInt() ??
            parsed.where((e) => !e.acknowledged).length;
        _unackCountByToken[token] = unack;
        final latestUnack = parsed.where((e) => !e.acknowledged).isNotEmpty
            ? parsed.firstWhere((e) => !e.acknowledged)
            : null;
        _latestTypeByToken[token] = latestUnack?.type ?? '';
        _latestOfflineSecByToken[token] = latestUnack?.offlineDurationSec ?? 0;
        _latestAutoRecoveredByToken[token] =
            latestUnack?.autoRecovered ?? false;
        _latestTsByToken[token] =
            (decoded['latestTamperEventTs'] as num?)?.toInt() ?? 0;
        _updatedAtByToken[token] = DateTime.now();
        _lastErrorByToken[token] = null;
        await _saveEventsCache(token, parsed);
        return true;
      }
      _lastErrorByToken[token] = 'HTTP ${resp.statusCode}';
      return false;
    } catch (e) {
      _lastErrorByToken[token] = e.toString();
      return false;
    } finally {
      if (ownsClient) client.close();
      _loadingByToken[token] = false;
      _safeNotify();
    }
  }

  /// Updates the tamper policy on the child device with optimistic UI state and
  /// **strict rollback** of both memory state and SharedPreferences cache on failure.
  Future<bool> savePolicy(
    PairedDevice device,
    ConnectivityTamperPolicy newPolicy,
  ) async {
    final token = device.token;
    if (token.isEmpty) return false;

    final previousPolicy = _policyByToken[token];
    final previousCached = await _readPolicyCache(token);

    // Optimistic update
    _policyByToken[token] = newPolicy;
    _savingByToken[token] = true;
    _lastErrorByToken[token] = null;
    await _savePolicyCache(token, newPolicy);
    _safeNotify();

    final client = _httpClient ?? http.Client();
    final ownsClient = _httpClient == null;
    try {
      final resp = await client
          .post(
            _buildUri(device, '/set_tamper_policy'),
            headers: _headers(device),
            body: jsonEncode(newPolicy.toJson()),
          )
          .timeout(_requestTimeout);
      if (resp.statusCode >= 200 && resp.statusCode < 300) {
        final decoded =
            Map<String, dynamic>.from(jsonDecode(resp.body) as Map);
        final confirmed = ConnectivityTamperPolicy.fromJson(decoded);
        _policyByToken[token] = confirmed;
        if (decoded.containsKey('unacknowledgedTamperCount')) {
          _unackCountByToken[token] =
              (decoded['unacknowledgedTamperCount'] as num?)?.toInt() ?? 0;
        }
        _updatedAtByToken[token] = DateTime.now();
        await _savePolicyCache(token, confirmed);
        return true;
      }
      await _rollbackPolicy(token, previousPolicy, previousCached);
      _lastErrorByToken[token] = 'HTTP ${resp.statusCode}';
      return false;
    } catch (e) {
      await _rollbackPolicy(token, previousPolicy, previousCached);
      _lastErrorByToken[token] = e.toString();
      return false;
    } finally {
      if (ownsClient) client.close();
      _savingByToken[token] = false;
      _safeNotify();
    }
  }

  Future<void> _rollbackPolicy(
    String token,
    ConnectivityTamperPolicy? previousMemory,
    ConnectivityTamperPolicy? previousCache,
  ) async {
    if (previousMemory != null) {
      _policyByToken[token] = previousMemory;
    } else {
      _policyByToken.remove(token);
    }
    try {
      final prefs = await SharedPreferences.getInstance();
      if (previousCache != null) {
        await prefs.setString(
            '$_policyCachePrefix$token', jsonEncode(previousCache.toJson()));
      } else {
        await prefs.remove('$_policyCachePrefix$token');
      }
    } catch (_) {
      // Ignore cache rollback errors.
    }
  }

  /// Acknowledges tamper events on the child device with **strict rollback** on failure.
  Future<bool> acknowledgeEvents(
    PairedDevice device, {
    int upToTimestamp = 0,
    List<String>? eventIds,
  }) async {
    final token = device.token;
    if (token.isEmpty) return false;

    final prevEvents = _eventsByToken[token] != null
        ? List<ConnectivityTamperEvent>.from(_eventsByToken[token]!)
        : null;
    final prevUnack = _unackCountByToken[token] ?? 0;
    final prevType = _latestTypeByToken[token] ?? '';
    final prevOfflineSec = _latestOfflineSecByToken[token] ?? 0;
    final prevAutoRecovered = _latestAutoRecoveredByToken[token] ?? false;
    final prevUpdatedAt = _updatedAtByToken[token];

    // Optimistic local acknowledgement
    final idSet = eventIds?.toSet();
    final ackAll = (idSet == null || idSet.isEmpty) && upToTimestamp <= 0;
    if (prevEvents != null) {
      final updated = prevEvents.map((e) {
        if (e.acknowledged) return e;
        final matches = ackAll ||
            (idSet != null && idSet.contains(e.id)) ||
            (upToTimestamp > 0 && e.timestampMillis <= upToTimestamp);
        return matches ? e.copyWith(acknowledged: true) : e;
      }).toList();
      _eventsByToken[token] = updated;
      _unackCountByToken[token] = updated.where((e) => !e.acknowledged).length;
      await _saveEventsCache(token, updated);
    } else if (ackAll) {
      _unackCountByToken[token] = 0;
    }
    if ((_unackCountByToken[token] ?? 0) == 0) {
      _latestTypeByToken[token] = '';
      _latestOfflineSecByToken[token] = 0;
      _latestAutoRecoveredByToken[token] = false;
    }
    _updatedAtByToken[token] = DateTime.now();
    _lastErrorByToken[token] = null;
    _safeNotify();

    final client = _httpClient ?? http.Client();
    final ownsClient = _httpClient == null;
    try {
      final body = <String, dynamic>{};
      if (upToTimestamp > 0) body['upToTimestamp'] = upToTimestamp;
      if (eventIds != null && eventIds.isNotEmpty) body['eventIds'] = eventIds;

      final resp = await client
          .post(
            _buildUri(device, '/tamper_events/ack'),
            headers: _headers(device),
            body: jsonEncode(body),
          )
          .timeout(_requestTimeout);
      if (resp.statusCode >= 200 && resp.statusCode < 300) {
        final decoded =
            Map<String, dynamic>.from(jsonDecode(resp.body) as Map);
        if (decoded.containsKey('unacknowledgedTamperCount')) {
          _unackCountByToken[token] =
              (decoded['unacknowledgedTamperCount'] as num?)?.toInt() ?? 0;
        }
        _updatedAtByToken[token] = DateTime.now();
        _safeNotify();
        return true;
      }
      await _rollbackAck(token, prevEvents, prevUnack, prevType,
          prevOfflineSec, prevAutoRecovered, prevUpdatedAt);
      _lastErrorByToken[token] = 'HTTP ${resp.statusCode}';
      _safeNotify();
      return false;
    } catch (e) {
      await _rollbackAck(token, prevEvents, prevUnack, prevType,
          prevOfflineSec, prevAutoRecovered, prevUpdatedAt);
      _lastErrorByToken[token] = e.toString();
      _safeNotify();
      return false;
    } finally {
      if (ownsClient) client.close();
    }
  }

  Future<void> _rollbackAck(
    String token,
    List<ConnectivityTamperEvent>? prevEvents,
    int prevUnack,
    String prevType,
    int prevOfflineSec,
    bool prevAutoRecovered,
    DateTime? prevUpdatedAt,
  ) async {
    if (prevEvents != null) {
      _eventsByToken[token] = prevEvents;
      await _saveEventsCache(token, prevEvents);
    } else {
      _eventsByToken.remove(token);
    }
    _unackCountByToken[token] = prevUnack;
    _latestTypeByToken[token] = prevType;
    _latestOfflineSecByToken[token] = prevOfflineSec;
    _latestAutoRecoveredByToken[token] = prevAutoRecovered;
    if (prevUpdatedAt != null) {
      _updatedAtByToken[token] = prevUpdatedAt;
    } else {
      _updatedAtByToken.remove(token);
    }
  }

  @visibleForTesting
  void seedForTesting({
    required String token,
    ConnectivityTamperPolicy? policy,
    List<ConnectivityTamperEvent>? events,
    int? unackCount,
  }) {
    if (policy != null) _policyByToken[token] = policy;
    if (events != null) _eventsByToken[token] = List.of(events);
    if (unackCount != null) {
      _unackCountByToken[token] = unackCount;
    } else if (events != null) {
      _unackCountByToken[token] = events.where((e) => !e.acknowledged).length;
    }
    _updatedAtByToken[token] = DateTime.now();
    _safeNotify();
  }
}
