import 'dart:convert';
import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:shared_preferences/shared_preferences.dart';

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
    int? updatedAtMillis,
  }) async {
    if (!_isSupportedPlatform) return;
    try {
      final normalizedBattery = (batteryLevel != null && batteryLevel >= 0)
          ? batteryLevel.clamp(0, 100)
          : -1;
      await _channel.invokeMethod<void>('updateStatus', <String, dynamic>{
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
      });
    } on MissingPluginException {
      // Expected in tests or when native channel is not registered.
    } on PlatformException catch (e) {
      debugPrint('ParentWidgetService.syncStatus failed: $e');
    } catch (e) {
      debugPrint('ParentWidgetService.syncStatus unexpected error: $e');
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
