import 'dart:async';
import 'package:flutter/foundation.dart';
import 'package:http/http.dart' as http;
import 'lan_discovery_service.dart';
import 'pairing_repository.dart';

typedef DeviceIpUpdatedCallback = void Function(String deviceId, String newIp, int port);

/// Shared coordinator that deduplicates concurrent LAN rediscovery calls per device,
/// applies a cooldown to avoid scan storms, updates [PairingRepository] by `deviceId`,
/// and notifies listeners / registered `onIpUpdated` callbacks.
class DeviceRediscoveryCoordinator extends ChangeNotifier {
  static final DeviceRediscoveryCoordinator instance = DeviceRediscoveryCoordinator();

  final LanDiscoveryService _discoveryService;
  final PairingRepository _pairingRepository;
  final Duration _cooldown;
  final DateTime Function() _clock;

  final Map<String, Future<String?>> _inFlight = {};
  final Map<String, DateTime> _lastAttempt = {};
  final Map<String, String> _lastDiscoveredIp = {};
  final Set<String> _rediscoveringIds = {};
  final List<DeviceIpUpdatedCallback> _onIpUpdatedCallbacks = [];

  DeviceRediscoveryCoordinator({
    LanDiscoveryService? discoveryService,
    PairingRepository? pairingRepository,
    Duration cooldown = const Duration(seconds: 15),
    DateTime Function()? clock,
  })  : _discoveryService = discoveryService ?? LanDiscoveryService(),
        _pairingRepository = pairingRepository ?? PairingRepository(),
        _cooldown = cooldown,
        _clock = clock ?? DateTime.now;

  bool isRediscovering(String deviceId) => _rediscoveringIds.contains(deviceId.trim());

  String? latestIpFor(String deviceId) => _lastDiscoveredIp[deviceId.trim()];

  void addOnIpUpdatedListener(DeviceIpUpdatedCallback callback) {
    if (!_onIpUpdatedCallbacks.contains(callback)) {
      _onIpUpdatedCallbacks.add(callback);
    }
  }

  void removeOnIpUpdatedListener(DeviceIpUpdatedCallback callback) {
    _onIpUpdatedCallbacks.remove(callback);
  }

  /// Checks whether [deviceId] or [token] corresponds to a persisted paired device.
  Future<PairedDevice?> findPairedDevice({
    String? deviceId,
    String? token,
    PairingRepository? pairingRepository,
  }) async {
    final repo = pairingRepository ?? _pairingRepository;
    try {
      final allDevices = await repo.loadAllPairedDevices();
      for (final d in allDevices) {
        if ((deviceId != null && deviceId.isNotEmpty && (d.id == deviceId || d.token == deviceId)) ||
            (token != null && token.isNotEmpty && (d.token == token || d.id == token))) {
          return d;
        }
      }
      final single = await repo.loadPairedDevice();
      if (single != null &&
          ((deviceId != null && deviceId.isNotEmpty && (single.id == deviceId || single.token == deviceId)) ||
              (token != null && token.isNotEmpty && (single.token == token || single.id == token)))) {
        return single;
      }
    } catch (_) {
      // Ignore storage errors
    }
    return null;
  }

  /// Convenience helper for repositories on connection failure:
  /// When [hasExplicitConfig] is false, checks whether a matching paired device
  /// exists in [PairingRepository] before triggering a scan so isolated unit
  /// tests without paired devices do not start background LAN probes.
  Future<String?> rediscoverOnUnreachable({
    String? deviceId,
    required String token,
    String? failedIp,
    bool hasExplicitConfig = false,
    http.Client? client,
    PairingRepository? pairingRepository,
    LanDiscoveryService? discoveryService,
  }) async {
    final repo = pairingRepository ?? _pairingRepository;
    PairedDevice? matched;
    if (!hasExplicitConfig) {
      matched = await findPairedDevice(
        deviceId: deviceId,
        token: token,
        pairingRepository: repo,
      );
      if (matched == null) {
        return null;
      }
    }

    final targetId = (deviceId != null && deviceId.isNotEmpty)
        ? deviceId
        : (matched != null && matched.id.isNotEmpty ? matched.id : token);
    if (targetId.isEmpty) return null;

    return rediscoverDevice(
      deviceId: targetId,
      port: matched?.port ?? 8085,
      token: token,
      preferredIp: failedIp ?? matched?.localIpAddress,
      client: client,
      pairingRepository: repo,
      discoveryService: discoveryService,
    );
  }

  /// Deduplicated rediscovery for [deviceId].
  /// Concurrent calls for the same [deviceId] share the active in-flight [Future].
  /// Unless [force] is true, repeated calls within [_cooldown] return the cached result.
  Future<String?> rediscoverDevice({
    required String deviceId,
    int port = 8085,
    String? token,
    String? preferredIp,
    bool force = false,
    List<String>? candidateIps,
    String? subnetPrefix,
    http.Client? client,
    PairingRepository? pairingRepository,
    LanDiscoveryService? discoveryService,
  }) {
    final key = deviceId.trim().isNotEmpty ? deviceId.trim() : (token?.trim() ?? '');
    if (key.isEmpty) {
      return Future.value(null);
    }

    final existing = _inFlight[key];
    if (existing != null) {
      return existing;
    }

    final last = _lastAttempt[key];
    if (!force && last != null && _clock().difference(last) < _cooldown) {
      return Future.value(_lastDiscoveredIp[key]);
    }

    late final Future<String?> wrappedFuture;
    wrappedFuture = _performRediscovery(
      key: key,
      deviceId: deviceId.trim().isNotEmpty ? deviceId.trim() : key,
      port: port,
      token: token,
      preferredIp: preferredIp,
      force: force,
      candidateIps: candidateIps,
      subnetPrefix: subnetPrefix,
      client: client,
      pairingRepository: pairingRepository ?? _pairingRepository,
      discoveryService: discoveryService ?? _discoveryService,
    ).whenComplete(() {
      if (identical(_inFlight[key], wrappedFuture)) {
        _inFlight.remove(key);
      }
      _rediscoveringIds.remove(key);
      notifyListeners();
    });

    _inFlight[key] = wrappedFuture;
    _rediscoveringIds.add(key);
    notifyListeners();

    return wrappedFuture;
  }

  Future<String?> _performRediscovery({
    required String key,
    required String deviceId,
    required int port,
    String? token,
    String? preferredIp,
    required bool force,
    List<String>? candidateIps,
    String? subnetPrefix,
    http.Client? client,
    required PairingRepository pairingRepository,
    required LanDiscoveryService discoveryService,
  }) async {
    _lastAttempt[key] = _clock();
    try {
      String? effectivePreferredIp = preferredIp;
      if (effectivePreferredIp == null || effectivePreferredIp.isEmpty) {
        final matched = await findPairedDevice(
          deviceId: deviceId,
          token: token,
          pairingRepository: pairingRepository,
        );
        effectivePreferredIp = matched?.localIpAddress;
      }

      final newIp = await discoveryService.rediscoverDevice(
        deviceId: deviceId,
        port: port,
        token: token,
        preferredIp: effectivePreferredIp,
        pairingRepository: pairingRepository,
        candidateIps: candidateIps,
        subnetPrefix: subnetPrefix,
        client: client,
      );

      if (newIp != null && newIp.isNotEmpty) {
        _lastDiscoveredIp[key] = newIp;
        for (final cb in List<DeviceIpUpdatedCallback>.of(_onIpUpdatedCallbacks)) {
          cb(deviceId, newIp, port);
        }
        notifyListeners();
        return newIp;
      } else if (force) {
        _lastDiscoveredIp.remove(key);
      }
    } catch (e) {
      debugPrint('DeviceRediscoveryCoordinator: error rediscovering $deviceId: $e');
    }
    return null;
  }

  @visibleForTesting
  void resetForTesting() {
    _inFlight.clear();
    _lastAttempt.clear();
    _lastDiscoveredIp.clear();
    _rediscoveringIds.clear();
    _onIpUpdatedCallbacks.clear();
  }
}
