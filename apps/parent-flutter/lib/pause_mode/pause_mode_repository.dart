import 'dart:async';
import 'dart:convert';
import 'package:flutter/foundation.dart';
import 'package:http/http.dart' as http;
import '../pairing/device_rediscovery_coordinator.dart';
import '../pairing/pairing_repository.dart';
import 'pause_mode_model.dart';

/// Repository managing single-device and multi-device household pause / focus
/// mode over direct LAN HTTP (`POST /pause_mode`, `POST /resume_mode`,
/// `GET /pause_mode`) with `X-Buddy-Token` authentication.
class PauseModeRepository extends ChangeNotifier {
  final http.Client? _httpClient;
  final DeviceRediscoveryCoordinator? _rediscoveryCoordinator;
  final PairingRepository? _pairingRepository;
  final Duration _requestTimeout;

  final Map<String, PauseModeState> _statesByToken = {};
  final Map<String, DateTime> _updatedAtByToken = {};
  bool _isBusy = false;
  bool _isDisposed = false;

  PauseModeRepository({
    http.Client? client,
    DeviceRediscoveryCoordinator? rediscoveryCoordinator,
    PairingRepository? pairingRepository,
    Duration requestTimeout = const Duration(seconds: 6),
  })  : _httpClient = client,
        _rediscoveryCoordinator = rediscoveryCoordinator,
        _pairingRepository = pairingRepository,
        _requestTimeout = requestTimeout;

  bool get isBusy => _isBusy;

  Map<String, PauseModeState> get states => Map.unmodifiable(_statesByToken);

  PauseModeState? stateForDevice(String token) => _statesByToken[token];

  DateTime? lastUpdatedAtFor(String token) => _updatedAtByToken[token];

  bool isDevicePaused(String token, {DateTime? now}) {
    return _statesByToken[token]?.isCurrentlyActive(now: now) ?? false;
  }

  int activePausedCount(Iterable<PairedDevice> devices, {DateTime? now}) {
    var count = 0;
    for (final d in devices) {
      if (isDevicePaused(d.token, now: now)) {
        count++;
      }
    }
    return count;
  }

  /// Syncs cached pause state from a `/status` or `/volume_report` payload.
  void syncFromStatusMap(String token, Map<String, dynamic> statusJson) {
    if (token.isEmpty || !PauseModeState.hasPauseFields(statusJson)) return;
    final parsed = PauseModeState.fromJson(statusJson);
    if (_statesByToken[token] != parsed) {
      _statesByToken[token] = parsed;
      _updatedAtByToken[token] = DateTime.now();
      notifyListeners();
    }
  }

  @visibleForTesting
  void setStateForTesting(String token, PauseModeState state) {
    _statesByToken[token] = state;
    _updatedAtByToken[token] = DateTime.now();
    notifyListeners();
  }

  String _resolveHost(PairedDevice device) {
    final ip = device.localIpAddress?.trim();
    if (ip != null && ip.isNotEmpty) return ip;
    if (device.token == 'emulator') return '10.0.2.2';
    if (device.token.contains('.')) return device.token;
    return '10.0.2.2';
  }

  /// Activates pause mode concurrently across all [devices].
  /// Never throws; per-device successes and failures are reported in
  /// [HouseholdPauseResult].
  Future<HouseholdPauseResult> activatePause({
    required List<PairedDevice> devices,
    required int durationMinutes,
    String preset = PauseModeState.presetCustom,
    String label = '',
    bool allowLearningApps = false,
    bool stopAudio = true,
  }) async {
    if (devices.isEmpty) {
      return HouseholdPauseResult(const []);
    }

    final clampedMinutes = durationMinutes.clamp(1, 720);
    final normalizedPreset = PauseModeState.normalizePreset(preset);
    final trimmedLabel = label.trim();

    _isBusy = true;
    notifyListeners();

    try {
      final outcomes = await Future.wait(
        devices.map(
          (device) => _activateOnSingleDevice(
            device: device,
            durationMinutes: clampedMinutes,
            preset: normalizedPreset,
            label: trimmedLabel,
            allowLearningApps: allowLearningApps,
            stopAudio: stopAudio,
          ),
        ),
      );
      return HouseholdPauseResult(outcomes);
    } finally {
      _isBusy = false;
      notifyListeners();
    }
  }

  /// Resumes (ends pause mode) concurrently across all [devices].
  /// Never throws; per-device successes and failures are reported in
  /// [HouseholdPauseResult].
  Future<HouseholdPauseResult> resumeDevices({
    required List<PairedDevice> devices,
  }) async {
    if (devices.isEmpty) {
      return HouseholdPauseResult(const []);
    }

    _isBusy = true;
    notifyListeners();

    try {
      final outcomes = await Future.wait(
        devices.map(_resumeSingleDevice),
      );
      return HouseholdPauseResult(outcomes);
    } finally {
      _isBusy = false;
      notifyListeners();
    }
  }

  /// Fetches live pause mode state from `GET /pause_mode` for a single device.
  Future<PauseModeState?> fetchPauseMode(PairedDevice device) async {
    final host = _resolveHost(device);
    final client = _httpClient ?? http.Client();
    final shouldClose = _httpClient == null;
    try {
      final url = Uri.parse('http://$host:${device.port}/pause_mode');
      final response = await client
          .get(url, headers: {'X-Buddy-Token': device.token})
          .timeout(_requestTimeout);
      if (response.statusCode >= 200 && response.statusCode < 300) {
        final decoded = jsonDecode(utf8.decode(response.bodyBytes));
        if (decoded is Map) {
          final state =
              PauseModeState.fromJson(Map<String, dynamic>.from(decoded));
          _statesByToken[device.token] = state;
          _updatedAtByToken[device.token] = DateTime.now();
          notifyListeners();
          return state;
        }
      }
    } catch (e) {
      debugPrint('PauseModeRepository.fetchPauseMode error: $e');
    } finally {
      if (shouldClose) client.close();
    }
    return null;
  }

  Future<DevicePauseOutcome> _activateOnSingleDevice({
    required PairedDevice device,
    required int durationMinutes,
    required String preset,
    required String label,
    required bool allowLearningApps,
    required bool stopAudio,
  }) async {
    final payload = jsonEncode({
      'durationMinutes': durationMinutes,
      'label': label,
      'preset': preset,
      'allowLearningApps': allowLearningApps,
      'stopAudio': stopAudio,
    });
    final headers = {
      'Content-Type': 'application/json',
      'X-Buddy-Token': device.token,
    };

    Future<DevicePauseOutcome> sendToHost(String host) async {
      final client = _httpClient ?? http.Client();
      final shouldClose = _httpClient == null;
      try {
        final url = Uri.parse('http://$host:${device.port}/pause_mode');
        final response = await client
            .post(url, headers: headers, body: payload)
            .timeout(_requestTimeout);

        if (response.statusCode >= 200 && response.statusCode < 300) {
          PauseModeState parsedState;
          final nowMillis = DateTime.now().millisecondsSinceEpoch;
          final fallbackState = PauseModeState(
            isActive: true,
            label: label,
            preset: preset,
            startsAtMillis: nowMillis,
            endsAtMillis: nowMillis + durationMinutes * 60 * 1000,
            remainingSeconds: durationMinutes * 60,
            allowLearningApps: allowLearningApps,
          );
          try {
            if (response.bodyBytes.isNotEmpty) {
              final decoded = jsonDecode(utf8.decode(response.bodyBytes));
              if (decoded is Map &&
                  PauseModeState.hasPauseFields(
                    Map<String, dynamic>.from(decoded),
                  )) {
                parsedState = PauseModeState.fromJson(
                  Map<String, dynamic>.from(decoded),
                );
              } else {
                parsedState = fallbackState;
              }
            } else {
              parsedState = fallbackState;
            }
          } catch (_) {
            parsedState = fallbackState;
          }

          _statesByToken[device.token] = parsedState;
          _updatedAtByToken[device.token] = DateTime.now();
          return DevicePauseOutcome(
            device: device,
            success: true,
            state: parsedState,
          );
        }

        return DevicePauseOutcome(
          device: device,
          success: false,
          error: 'HTTP ${response.statusCode}',
        );
      } catch (e) {
        return DevicePauseOutcome(
          device: device,
          success: false,
          error: e.toString(),
        );
      } finally {
        if (shouldClose) client.close();
      }
    }

    final initialHost = _resolveHost(device);
    final firstResult = await sendToHost(initialHost);
    if (firstResult.success) return firstResult;

    // Only attempt LAN rediscovery on network/timeout errors (not explicit HTTP 4xx/5xx)
    if (firstResult.error != null && !firstResult.error!.startsWith('HTTP ')) {
      final rediscoveredIp = await _tryRediscoverHost(device, initialHost);
      if (rediscoveredIp != null &&
          rediscoveredIp.isNotEmpty &&
          rediscoveredIp != initialHost) {
        return sendToHost(rediscoveredIp);
      }
    }

    return firstResult;
  }

  Future<DevicePauseOutcome> _resumeSingleDevice(PairedDevice device) async {
    final headers = {
      'Content-Type': 'application/json',
      'X-Buddy-Token': device.token,
    };

    Future<DevicePauseOutcome> sendToHost(String host) async {
      final client = _httpClient ?? http.Client();
      final shouldClose = _httpClient == null;
      try {
        final url = Uri.parse('http://$host:${device.port}/resume_mode');
        final response = await client
            .post(url, headers: headers, body: '{}')
            .timeout(_requestTimeout);

        if (response.statusCode >= 200 && response.statusCode < 300) {
          _statesByToken[device.token] = PauseModeState.inactive;
          _updatedAtByToken[device.token] = DateTime.now();
          return DevicePauseOutcome(
            device: device,
            success: true,
            state: PauseModeState.inactive,
          );
        }

        return DevicePauseOutcome(
          device: device,
          success: false,
          error: 'HTTP ${response.statusCode}',
        );
      } catch (e) {
        return DevicePauseOutcome(
          device: device,
          success: false,
          error: e.toString(),
        );
      } finally {
        if (shouldClose) client.close();
      }
    }

    final initialHost = _resolveHost(device);
    final firstResult = await sendToHost(initialHost);
    if (firstResult.success) return firstResult;

    if (firstResult.error != null && !firstResult.error!.startsWith('HTTP ')) {
      final rediscoveredIp = await _tryRediscoverHost(device, initialHost);
      if (rediscoveredIp != null &&
          rediscoveredIp.isNotEmpty &&
          rediscoveredIp != initialHost) {
        return sendToHost(rediscoveredIp);
      }
    }

    return firstResult;
  }

  Future<String?> _tryRediscoverHost(
    PairedDevice device,
    String failedIp,
  ) async {
    final coordinator = _rediscoveryCoordinator;
    if (coordinator == null && _pairingRepository == null) {
      return null;
    }
    try {
      final activeCoordinator =
          coordinator ?? DeviceRediscoveryCoordinator.instance;
      return await activeCoordinator.rediscoverOnUnreachable(
        deviceId: device.id,
        token: device.token,
        failedIp: failedIp,
        hasExplicitConfig: coordinator != null &&
            !identical(coordinator, DeviceRediscoveryCoordinator.instance),
        client: _httpClient,
        pairingRepository: _pairingRepository,
      );
    } catch (e) {
      debugPrint('PauseModeRepository rediscovery error: $e');
      return null;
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
    super.dispose();
  }
}
