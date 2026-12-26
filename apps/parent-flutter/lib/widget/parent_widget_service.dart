import 'dart:convert';
import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:shared_preferences/shared_preferences.dart';
import '../pairing/pairing_repository.dart';

/// Cached latest screenshot snapshot persisted locally per device.
class CachedWidgetScreenshot {
  final String deviceId;
  final String imageBase64;
  final Uint8List bytes;
  final DateTime capturedAt;

  const CachedWidgetScreenshot({
    required this.deviceId,
    required this.imageBase64,
    required this.bytes,
    required this.capturedAt,
  });
}

/// Bridges live tablet status & latest screenshots from Flutter to the
/// native Android 4×2 home-screen Glance widget (`MethodChannel`).
///
/// Safe no-op on Web PWA and non-Android platforms, and resilient to missing
/// plugin handlers during widget/unit tests.
class ParentWidgetService {
  static const String channelName = 'com.familylink.buddy.parent/widget';
  static const String _screenshotPrefPrefix = 'latest_widget_screenshot_';
  static const String _screenshotMetaPrefPrefix =
      'latest_widget_screenshot_meta_';
  // Keep SharedPreferences lean (~1.5 MB base64 cap per device).
  static const int maxCachedBase64Length = 1500000;

  static ParentWidgetService instance = ParentWidgetService();

  MethodChannel _channel;
  bool Function()? _platformSupportedOverride;
  final Map<String, CachedWidgetScreenshot> _memoryCache = {};

  ParentWidgetService({
    MethodChannel? channel,
    bool Function()? isAndroidPlatformOverride,
  })  : _channel = channel ?? const MethodChannel(channelName),
        _platformSupportedOverride = isAndroidPlatformOverride;

  bool get _isSupportedPlatform {
    final override = _platformSupportedOverride;
    if (override != null) return override();
    return !kIsWeb && defaultTargetPlatform == TargetPlatform.android;
  }

  @visibleForTesting
  void configureForTesting({
    MethodChannel? channel,
    bool Function()? isAndroidPlatformOverride,
  }) {
    if (channel != null) _channel = channel;
    _platformSupportedOverride = isAndroidPlatformOverride;
    _memoryCache.clear();
  }

  @visibleForTesting
  void resetMemoryCache() {
    _memoryCache.clear();
  }

  /// Syncs live tablet status & battery info to the Android home-screen widget.
  Future<void> syncStatus({
    required String deviceId,
    required String deviceName,
    required String ip,
    required int port,
    required String token,
    required bool isOnline,
    bool isBedtime = false,
    int? batteryLevel,
    bool isCharging = false,
    bool isMusicActive = false,
    String? mediaTitle,
    int? sharedPoolTotalMinutes,
    int? sharedPoolRemainingMinutes,
    int? updatedAtMillis,
  }) async {
    if (!_isSupportedPlatform) return;
    try {
      final normalizedBattery = (batteryLevel != null && batteryLevel >= 0)
          ? batteryLevel.clamp(0, 100)
          : -1;
      final payload = <String, dynamic>{
        'deviceId': deviceId,
        'deviceName': deviceName,
        'ip': ip,
        'port': port,
        'token': token,
        'isOnline': isOnline,
        'isBedtime': isBedtime,
        'batteryLevel': normalizedBattery,
        'isCharging': isCharging,
        'isMusicActive': isMusicActive,
        'mediaTitle': mediaTitle ?? '',
        'updatedAtMillis':
            updatedAtMillis ?? DateTime.now().millisecondsSinceEpoch,
      };
      if (sharedPoolTotalMinutes != null) {
        payload['sharedPoolTotalMinutes'] = sharedPoolTotalMinutes;
      }
      if (sharedPoolRemainingMinutes != null) {
        payload['sharedPoolRemainingMinutes'] = sharedPoolRemainingMinutes;
      }
      await _channel.invokeMethod<void>('updateStatus', payload);
    } on MissingPluginException {
      // Expected in tests or when native channel is not registered.
    } on PlatformException catch (e) {
      debugPrint('ParentWidgetService.syncStatus failed: $e');
    } catch (e) {
      debugPrint('ParentWidgetService.syncStatus unexpected error: $e');
    }
  }

  /// Syncs the full list of paired devices to native Android widgets for
  /// per-widget multi-device binding (#3, #4).
  Future<void> syncPairedDevices(
    List<PairedDevice> devices, {
    Map<String, dynamic>? extraStatus,
  }) async {
    if (!_isSupportedPlatform) return;
    try {
      final serialized = devices.map((device) {
        final rawExtra = extraStatus?[device.id] ?? extraStatus?[device.token];
        final extra = rawExtra is Map
            ? Map<String, dynamic>.from(rawExtra)
            : const <String, dynamic>{};
        final resolvedIp = (device.localIpAddress != null &&
                device.localIpAddress!.isNotEmpty)
            ? device.localIpAddress!
            : (device.token == 'emulator' ? '10.0.2.2' : '');
        final rawBattery = extra['batteryLevel'];
        final batteryLevel = rawBattery is num
            ? (rawBattery.toInt() >= 0 ? rawBattery.toInt().clamp(0, 100) : -1)
            : -1;
        final entry = <String, dynamic>{
          'deviceId': device.id,
          'deviceName': device.name,
          'ip': resolvedIp,
          'port': device.port,
          'token': device.token,
          'batteryLevel': batteryLevel,
          'isCharging': extra['isCharging'] == true,
          'isOnline': extra['isOnline'] == true,
          'isBedtime': extra['isBedtime'] == true,
          'isMusicActive': extra['isMusicActive'] == true,
          'mediaTitle': extra['mediaTitle']?.toString() ?? '',
        };
        if (extra['sharedPoolTotalMinutes'] is num) {
          entry['sharedPoolTotalMinutes'] =
              (extra['sharedPoolTotalMinutes'] as num).toInt();
        }
        if (extra['sharedPoolRemainingMinutes'] is num) {
          entry['sharedPoolRemainingMinutes'] =
              (extra['sharedPoolRemainingMinutes'] as num).toInt();
        }
        return entry;
      }).toList(growable: false);

      await _channel.invokeMethod<void>(
        'syncPairedDevices',
        <String, dynamic>{'devices': serialized},
      );
    } on MissingPluginException {
      // Expected in tests or when native channel is not registered.
    } on PlatformException catch (e) {
      debugPrint('ParentWidgetService.syncPairedDevices failed: $e');
    } catch (e) {
      debugPrint('ParentWidgetService.syncPairedDevices unexpected error: $e');
    }
  }

  /// Saves latest screenshot to local cache and syncs it to the native widget.
  Future<void> syncScreenshot({
    required String deviceId,
    required String deviceName,
    required String imageBase64,
    int? capturedAtMillis,
  }) async {
    final cleaned = _stripDataUriPrefix(imageBase64);
    if (cleaned.isEmpty) return;

    final timestampMs =
        capturedAtMillis ?? DateTime.now().millisecondsSinceEpoch;
    Uint8List? decodedBytes;
    try {
      decodedBytes = base64Decode(cleaned);
    } catch (_) {
      return;
    }

    final snapshot = CachedWidgetScreenshot(
      deviceId: deviceId,
      imageBase64: cleaned,
      bytes: decodedBytes,
      capturedAt: DateTime.fromMillisecondsSinceEpoch(timestampMs),
    );
    _memoryCache[deviceId] = snapshot;

    // Persist locally (single latest slot per device) for instant Glance preview.
    if (cleaned.length <= maxCachedBase64Length) {
      try {
        final prefs = await SharedPreferences.getInstance();
        await prefs.setString('$_screenshotPrefPrefix$deviceId', cleaned);
        await prefs.setInt('$_screenshotMetaPrefPrefix$deviceId', timestampMs);
      } catch (e) {
        debugPrint('ParentWidgetService cache save error: $e');
      }
    }

    if (!_isSupportedPlatform) return;
    try {
      await _channel.invokeMethod<void>('updateScreenshot', <String, dynamic>{
        'deviceId': deviceId,
        'deviceName': deviceName,
        'imageBase64': cleaned,
        'capturedAtMillis': timestampMs,
      });
    } on MissingPluginException {
      // Expected in tests or when native channel is not registered.
    } on PlatformException catch (e) {
      debugPrint('ParentWidgetService.syncScreenshot failed: $e');
    } catch (e) {
      debugPrint('ParentWidgetService.syncScreenshot unexpected error: $e');
    }
  }

  /// Requests native Android home-screen widgets to redraw/refresh.
  Future<void> refreshWidgets() async {
    if (!_isSupportedPlatform) return;
    try {
      await _channel.invokeMethod<void>('refreshWidgets');
    } on MissingPluginException {
      // Expected in tests or when native channel is not registered.
    } on PlatformException catch (e) {
      debugPrint('ParentWidgetService.refreshWidgets failed: $e');
    } catch (e) {
      debugPrint('ParentWidgetService.refreshWidgets unexpected error: $e');
    }
  }

  /// Reads the cached latest screenshot from memory synchronously, if available.
  CachedWidgetScreenshot? getMemoryCachedScreenshot(String deviceId) {
    return _memoryCache[deviceId];
  }

  /// Loads the cached latest screenshot for [deviceId] from memory or prefs.
  Future<CachedWidgetScreenshot?> loadCachedScreenshot(String deviceId) async {
    final cached = _memoryCache[deviceId];
    if (cached != null) return cached;
    try {
      final prefs = await SharedPreferences.getInstance();
      final b64 = prefs.getString('$_screenshotPrefPrefix$deviceId');
      if (b64 == null || b64.isEmpty) return null;
      final bytes = base64Decode(b64);
      final ts = prefs.getInt('$_screenshotMetaPrefPrefix$deviceId') ??
          DateTime.now().millisecondsSinceEpoch;
      final snapshot = CachedWidgetScreenshot(
        deviceId: deviceId,
        imageBase64: b64,
        bytes: bytes,
        capturedAt: DateTime.fromMillisecondsSinceEpoch(ts),
      );
      _memoryCache[deviceId] = snapshot;
      return snapshot;
    } catch (e) {
      debugPrint('ParentWidgetService loadCachedScreenshot error: $e');
      return null;
    }
  }

  static String _stripDataUriPrefix(String raw) {
    final trimmed = raw.trim();
    final idx = trimmed.indexOf(',');
    if (trimmed.startsWith('data:') && idx >= 0) {
      return trimmed.substring(idx + 1).trim();
    }
    return trimmed;
  }
}
