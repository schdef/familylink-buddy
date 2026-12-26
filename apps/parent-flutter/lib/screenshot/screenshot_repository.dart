import 'dart:async';
import 'dart:convert';
import 'package:flutter/foundation.dart';
import 'package:http/http.dart' as http;
import 'package:uuid/uuid.dart';
import '../l10n/app_strings.dart';
import '../pairing/device_rediscovery_coordinator.dart';
import '../pairing/pairing_repository.dart';
import '../widget/parent_widget_service.dart';
import 'screenshot_model.dart';

enum CaptureErrorSource { screenshot, camera }

class ScreenshotRepository extends ChangeNotifier {
  final http.Client? _httpClient;
  DeviceRediscoveryCoordinator? _rediscoveryCoordinator;
  DeviceRediscoveryCoordinator? _attachedCoordinator;
  DeviceIpUpdatedCallback? _ipUpdatedListener;
  PairingRepository? _pairingRepository;

  List<ScreenshotItem> _history = [];
  bool _isCapturing = false;
  String? _lastError;
  CaptureErrorSource? _lastErrorSource;
  String? _activeChildToken;
  String? _localIpAddress;
  String? _discoveredIpAddress;
  String? _deviceId;
  bool _isRediscovering = false;
  bool _isDisposed = false;

  ScreenshotRepository({
    http.Client? httpClient,
    dynamic firestore,
    DeviceRediscoveryCoordinator? rediscoveryCoordinator,
    PairingRepository? pairingRepository,
  })  : _httpClient = httpClient,
        _rediscoveryCoordinator = rediscoveryCoordinator,
        _pairingRepository = pairingRepository;

  List<ScreenshotItem> get history => List.unmodifiable(_history);
  List<ScreenshotItem> get screenshots => List.unmodifiable(_history);
  bool get isCapturing => _isCapturing;
  ScreenshotItem? get latestScreenshot => _history.isNotEmpty ? _history.first : null;
  String? get lastError => _lastError;
  CaptureErrorSource? get lastErrorSource => _lastErrorSource;
  bool get hasPermissionError => isPermissionDenied(_lastError);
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

  /// Helper to check if an error represents a permission-denied error.
  static bool isPermissionDenied(dynamic e) {
    if (e == null) return false;
    final str = e.toString().toLowerCase();
    return str.contains('permission-denied') ||
        str.contains('permission_denied');
  }

  /// Returns true when the error specifically indicates the child device's
  /// Accessibility Service is disabled or disconnected (excludes timeouts).
  static bool isAccessibilityError(String? error) {
    if (error == null) return false;
    final lower = error.toLowerCase();
    return lower.contains('accessibility') ||
        lower.contains('is not connected');
  }

  /// Returns true when the error indicates a network/request timeout.
  static bool isTimeoutError(String? error) {
    if (error == null) return false;
    final lower = error.toLowerCase();
    return lower.contains('timeout') || lower.contains('timed out');
  }

  /// Translates exceptions into friendly, actionable error messages.
  static String formatError(dynamic e, {AppStrings? strings}) {
    if (e == null) return '';
    if (isPermissionDenied(e)) {
      return (strings ?? AppStrings.current).screenshotPermissionDeniedError;
    }
    return e.toString();
  }

  @visibleForTesting
  set lastErrorForTesting(String? value) {
    _lastError = value;
    if (value == null) _lastErrorSource = null;
    notifyListeners();
  }

  @visibleForTesting
  set lastErrorSourceForTesting(CaptureErrorSource? value) {
    _lastErrorSource = value;
    notifyListeners();
  }

  @visibleForTesting
  set isCapturingForTesting(bool value) {
    _isCapturing = value;
    notifyListeners();
  }

  @visibleForTesting
  void setHistoryForTesting(List<ScreenshotItem> items) {
    _history = List.from(items);
    notifyListeners();
  }

  /// Listens to updates of screenshots (in Local-First mode, managed in memory/device)
  void subscribeToHistory(
    String childFcmToken, {
    String? localIpAddress,
    String? deviceId,
    DeviceRediscoveryCoordinator? rediscoveryCoordinator,
    PairingRepository? pairingRepository,
  }) {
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
    if (childToken == 'emulator') {
      return '10.0.2.2';
    }
    if (childToken.contains('.')) {
      return childToken;
    }
    return childToken;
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
      debugPrint('ScreenshotRepository: rediscovery error: $e');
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

  /// Captures a screenshot from the child device purely via LAN HTTP http://$localIpAddress:8085/take_screenshot
  Future<ScreenshotItem?> captureScreenshot(
    String childFcmToken, {
    String? localIpAddress,
  }) async {
    if (_isCapturing) return null;

    _isCapturing = true;
    _lastError = null;
    _lastErrorSource = null;
    notifyListeners();

    final host = _resolveHost(localIpAddress, childFcmToken);
    try {
      final url = Uri.parse('http://$host:8085/take_screenshot');
      debugPrint('ScreenshotRepository: Attempting direct LAN screenshot request to: $url');

      final client = _httpClient;
      final http.Response response = client != null
          ? await client.post(url, headers: {'X-Buddy-Token': childFcmToken}).timeout(const Duration(seconds: 12))
          : await http.post(url, headers: {'X-Buddy-Token': childFcmToken}).timeout(const Duration(seconds: 12));

      if (response.statusCode >= 200 && response.statusCode < 300) {
        final dynamic decoded = jsonDecode(response.body);
        final Map<String, dynamic> json;
        if (decoded is Map<String, dynamic>) {
          json = decoded;
        } else if (decoded is String) {
          json = {'base64Image': decoded};
        } else {
          json = {};
        }

        final id = (json['id'] as String?)?.isNotEmpty == true
            ? json['id'] as String
            : const Uuid().v4();

        final base64Image =
            (json['base64Image'] ?? json['image'] ?? json['screenshot'] ?? '') as String;
        final deviceModel = json['deviceModel'] as String?;
        final foregroundApp = json['foregroundApp'] as String?;
        final foregroundPackage = json['foregroundPackage'] as String?;

        DateTime timestamp;
        if (json['timestamp'] is int) {
          timestamp = DateTime.fromMillisecondsSinceEpoch(json['timestamp'] as int);
        } else if (json['timestamp'] is String) {
          timestamp = DateTime.tryParse(json['timestamp'] as String) ?? DateTime.now();
        } else {
          timestamp = DateTime.now();
        }

        final item = ScreenshotItem(
          id: id,
          timestamp: timestamp,
          base64Image: base64Image,
          deviceModel: deviceModel,
          foregroundApp: foregroundApp,
          foregroundPackage: foregroundPackage,
        );

        if (!_history.any((h) => h.id == item.id)) {
          _history.insert(0, item);
          notifyListeners();
        }

        if (base64Image.isNotEmpty) {
          final resolvedId = (_deviceId != null && _deviceId!.isNotEmpty)
              ? _deviceId!
              : childFcmToken;
          unawaited(
            ParentWidgetService.instance.syncScreenshot(
              deviceId: resolvedId,
              deviceName: item.deviceModel ?? AppStrings.current.defaultChildDeviceName,
              imageBase64: base64Image,
              capturedAtMillis: item.timestamp.millisecondsSinceEpoch,
            ),
          );
        }

        return item;
      } else {
        debugPrint('Direct LAN screenshot failed with status: ${response.statusCode}');
        _lastErrorSource = CaptureErrorSource.screenshot;
        try {
          final dynamic decoded = jsonDecode(response.body);
          if (decoded is Map<String, dynamic>) {
            if (decoded['source'] == 'camera') {
              _lastErrorSource = CaptureErrorSource.camera;
            }
            if (decoded['message'] != null) {
              _lastError = decoded['message'].toString();
            } else {
              _lastError = 'HTTP ${response.statusCode}: ${response.body}';
            }
          } else {
            _lastError = 'HTTP ${response.statusCode}: ${response.body}';
          }
        } catch (_) {
          _lastError = 'HTTP ${response.statusCode}';
        }
      }
    } catch (e) {
      debugPrint('Direct LAN screenshot error: $e');
      _lastErrorSource = CaptureErrorSource.screenshot;
      _lastError = formatError(e);
      unawaited(_handleConnectionFailure(childFcmToken, host));
    } finally {
      _isCapturing = false;
      notifyListeners();
    }
    return null;
  }

  /// Takes a silent camera photo on the child device purely via LAN HTTP http://$localIpAddress:8085/take_camera_photo
  Future<ScreenshotItem?> takeCameraPhoto({
    String? childFcmToken,
    String? localIpAddress,
    String facing = 'front',
    bool flash = false,
  }) async {
    if (_isCapturing) return null;

    _isCapturing = true;
    _lastError = null;
    _lastErrorSource = null;
    notifyListeners();

    final token = (childFcmToken != null && childFcmToken.isNotEmpty)
        ? childFcmToken
        : (_activeChildToken ?? '');
    final host = _resolveHost(localIpAddress, token);
    try {
      final url = Uri.parse('http://$host:8085/take_camera_photo?facing=$facing&flash=$flash');
      debugPrint('ScreenshotRepository: Attempting direct LAN camera photo request to: $url');

      final client = _httpClient;
      final http.Response response = client != null
          ? await client.post(url, headers: {'X-Buddy-Token': token}).timeout(const Duration(seconds: 12))
          : await http.post(url, headers: {'X-Buddy-Token': token}).timeout(const Duration(seconds: 12));

      if (response.statusCode >= 200 && response.statusCode < 300) {
        final dynamic decoded = jsonDecode(response.body);
        final Map<String, dynamic> json;
        if (decoded is Map<String, dynamic>) {
          json = decoded;
        } else if (decoded is String) {
          json = {'base64Image': decoded};
        } else {
          json = {};
        }

        final id = (json['id'] as String?)?.isNotEmpty == true
            ? json['id'] as String
            : const Uuid().v4();

        final base64Image =
            (json['base64Image'] ?? json['image'] ?? json['screenshot'] ?? '') as String;
        final deviceModel = json['deviceModel'] as String?;
        final foregroundApp = json['foregroundApp'] as String?;
        final foregroundPackage = json['foregroundPackage'] as String?;

        DateTime timestamp;
        if (json['timestamp'] is int) {
          timestamp = DateTime.fromMillisecondsSinceEpoch(json['timestamp'] as int);
        } else if (json['timestamp'] is String) {
          timestamp = DateTime.tryParse(json['timestamp'] as String) ?? DateTime.now();
        } else {
          timestamp = DateTime.now();
        }

        final item = ScreenshotItem(
          id: id,
          timestamp: timestamp,
          base64Image: base64Image,
          deviceModel: deviceModel,
          foregroundApp: foregroundApp,
          foregroundPackage: foregroundPackage,
          captureType: 'camera',
          facing: facing,
          flash: flash,
        );

        if (!_history.any((h) => h.id == item.id)) {
          _history.insert(0, item);
          notifyListeners();
        }

        return item;
      } else {
        debugPrint('Direct LAN camera photo failed with status: ${response.statusCode}');
        _lastErrorSource = CaptureErrorSource.camera;
        try {
          final dynamic decoded = jsonDecode(response.body);
          if (decoded is Map<String, dynamic> && decoded['message'] != null) {
            _lastError = decoded['message'].toString();
          } else {
            _lastError = 'HTTP ${response.statusCode}: ${response.body}';
          }
        } catch (_) {
          _lastError = 'HTTP ${response.statusCode}';
        }
      }
    } catch (e) {
      debugPrint('Direct LAN camera photo error: $e');
      _lastErrorSource = CaptureErrorSource.camera;
      _lastError = formatError(e);
      unawaited(_handleConnectionFailure(token, host));
    } finally {
      _isCapturing = false;
      notifyListeners();
    }
    return null;
  }

  /// Closes the currently active application on the child device via pure LAN HTTP
  Future<bool> closeCurrentApp(
    String childFcmToken, {
    String? localIpAddress,
  }) async {
    final host = _resolveHost(localIpAddress, childFcmToken);
    try {
      final url = Uri.parse('http://$host:8085/close_app');
      debugPrint('ScreenshotRepository: Attempting direct LAN close_app to: $url');

      final client = _httpClient;
      final http.Response response = client != null
          ? await client.post(url, headers: {'X-Buddy-Token': childFcmToken}).timeout(const Duration(seconds: 3))
          : await http.post(url, headers: {'X-Buddy-Token': childFcmToken}).timeout(const Duration(seconds: 3));

      if (response.statusCode >= 200 && response.statusCode < 300) {
        debugPrint('Direct LAN close_app succeeded ($host)');
        return true;
      } else {
        debugPrint('Direct LAN close_app failed with status: ${response.statusCode}');
        return false;
      }
    } catch (e) {
      debugPrint('Direct LAN close_app error: $e');
      unawaited(_handleConnectionFailure(childFcmToken, host));
      return false;
    }
  }

  /// Locks the tablet screen of the child device via pure LAN HTTP
  Future<bool> lockScreen(
    String childFcmToken, {
    String? localIpAddress,
  }) async {
    final host = _resolveHost(localIpAddress, childFcmToken);
    try {
      final url = Uri.parse('http://$host:8085/lock_screen');
      debugPrint('ScreenshotRepository: Attempting direct LAN lock_screen to: $url');

      final client = _httpClient;
      final http.Response response = client != null
          ? await client.post(url, headers: {'X-Buddy-Token': childFcmToken}).timeout(const Duration(seconds: 3))
          : await http.post(url, headers: {'X-Buddy-Token': childFcmToken}).timeout(const Duration(seconds: 3));

      if (response.statusCode >= 200 && response.statusCode < 300) {
        debugPrint('Direct LAN lock_screen succeeded ($host)');
        return true;
      } else {
        debugPrint('Direct LAN lock_screen failed with status: ${response.statusCode}');
        return false;
      }
    } catch (e) {
      debugPrint('Direct LAN lock_screen error: $e');
      _lastError = formatError(e);
      _lastErrorSource = null;
      notifyListeners();
      unawaited(_handleConnectionFailure(childFcmToken, host));
      return false;
    }
  }

  /// Deletes a single screenshot and removes it from local history.
  Future<bool> deleteScreenshot(String childFcmToken, String screenshotId) async {
    _lastError = null;
    _lastErrorSource = null;
    _history.removeWhere((item) => item.id == screenshotId);
    notifyListeners();
    return true;
  }

  /// Deletes all screenshots and clears local history.
  Future<bool> deleteAllScreenshots(String childFcmToken) async {
    _lastError = null;
    _lastErrorSource = null;
    _history.clear();
    notifyListeners();
    return true;
  }
}
