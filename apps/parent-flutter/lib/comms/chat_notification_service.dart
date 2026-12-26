import 'dart:async';
import 'dart:convert';
import 'dart:io' show Platform;
import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import '../l10n/app_strings.dart';
import '../pairing/pairing_repository.dart';

/// Manages local Android chat notifications and deep-link navigation into [CommsScreen].
class ChatNotificationService {
  static const String channelName = 'com.familylink.buddy.parent/notifications';

  static final ChatNotificationService instance = ChatNotificationService();

  final MethodChannel _channel;
  final StreamController<String> _openChatController =
      StreamController<String>.broadcast();
  final StreamController<({String deviceId, String screen})>
      _openScreenController =
      StreamController<({String deviceId, String screen})>.broadcast();

  bool _allowChannelForTesting;
  bool _handlerRegistered = false;
  bool _permissionRequested = false;
  bool _backgroundMonitoringEnabled = true;
  String? _activeChatDeviceId;
  final Map<String, String> _lastNotifiedMessageIdByDevice = {};
  final Map<String, int> _lastNotifiedTimestampByDevice = {};

  ChatNotificationService({MethodChannel? channel})
      : _channel = channel ?? const MethodChannel(channelName),
        _allowChannelForTesting = channel != null;

  bool get _canUseMethodChannel =>
      _allowChannelForTesting || (!kIsWeb && Platform.isAndroid);

  @visibleForTesting
  set enableChannelForTesting(bool value) => _allowChannelForTesting = value;

  /// Emits a deviceId when the parent taps an incoming chat notification while the app is running.
  Stream<String> get onOpenChatDeviceStream => _openChatController.stream;

  /// Emits a deep-link target when the parent taps a notification specifying `open_screen` (e.g. `screenshot`).
  Stream<({String deviceId, String screen})> get onOpenScreenStream =>
      _openScreenController.stream;

  /// Currently open chat deviceId, used to suppress duplicate notifications while viewing a chat.
  String? get activeChatDeviceId => _activeChatDeviceId;

  @visibleForTesting
  Map<String, String> get lastNotifiedMessageIdByDevice =>
      Map.unmodifiable(_lastNotifiedMessageIdByDevice);

  @visibleForTesting
  Map<String, int> get lastNotifiedTimestampByDevice =>
      Map.unmodifiable(_lastNotifiedTimestampByDevice);

  /// Sets or clears the deviceId currently open in [CommsScreen].
  void setActiveChatDevice(String? deviceId) {
    final trimmed = deviceId?.trim();
    _activeChatDeviceId = (trimmed == null || trimmed.isEmpty) ? null : trimmed;
  }

  /// Registers the MethodChannel handler for native-to-Dart callbacks (e.g. `onOpenChat`).
  Future<void> initialize() async {
    if (_handlerRegistered || !_canUseMethodChannel) return;
    try {
      _channel.setMethodCallHandler(_handleMethodCall);
      _handlerRegistered = true;
    } catch (_) {
      // Safe fallback when ServicesBinding is unavailable.
    }
  }

  Future<dynamic> _handleMethodCall(MethodCall call) async {
    if (call.method == 'onOpenChat') {
      final raw = call.arguments;
      final deviceId = raw?.toString().trim() ?? '';
      if (deviceId.isNotEmpty && !_openChatController.isClosed) {
        _openChatController.add(deviceId);
      }
      return true;
    }
    if (call.method == 'onOpenScreen') {
      final raw = call.arguments;
      String deviceId = '';
      String screen = '';
      if (raw is Map) {
        deviceId = raw['deviceId']?.toString().trim() ??
            raw['open_device_id']?.toString().trim() ??
            '';
        screen = raw['screen']?.toString().trim() ??
            raw['open_screen']?.toString().trim() ??
            '';
      } else if (raw is String && raw.contains('|')) {
        final parts = raw.split('|');
        deviceId = parts.first.trim();
        screen = parts.sublist(1).join('|').trim();
      }
      if (screen.isNotEmpty && !_openScreenController.isClosed) {
        _openScreenController.add((deviceId: deviceId, screen: screen));
      }
      return true;
    }
    return null;
  }

  /// Requests Android 13+ notification permission once per app session unless [force] is true.
  Future<bool> requestNotificationPermission({bool force = false}) async {
    if (!_canUseMethodChannel) return false;
    await initialize();
    if (_permissionRequested && !force) {
      return true;
    }
    _permissionRequested = true;
    try {
      final granted =
          await _channel.invokeMethod<bool>('requestNotificationPermission');
      return granted ?? false;
    } on MissingPluginException {
      return false;
    } on PlatformException {
      return false;
    } catch (_) {
      return false;
    }
  }

  /// Returns whether Android WLAN background chat monitoring is enabled (default `true`).
  Future<bool> isBackgroundMonitoringEnabled() async {
    if (!_canUseMethodChannel) return _backgroundMonitoringEnabled;
    await initialize();
    try {
      final enabled =
          await _channel.invokeMethod<bool>('isBackgroundMonitoringEnabled');
      if (enabled != null) {
        _backgroundMonitoringEnabled = enabled;
      }
      return _backgroundMonitoringEnabled;
    } on MissingPluginException {
      return _backgroundMonitoringEnabled;
    } on PlatformException {
      return _backgroundMonitoringEnabled;
    } catch (_) {
      return _backgroundMonitoringEnabled;
    }
  }

  /// Enables or disables the Android WLAN background chat monitor service.
  Future<bool> setBackgroundMonitoringEnabled(bool enabled) async {
    _backgroundMonitoringEnabled = enabled;
    if (!_canUseMethodChannel) return false;
    await initialize();
    try {
      final ok = await _channel.invokeMethod<bool>(
        'setBackgroundMonitoringEnabled',
        {'enabled': enabled},
      );
      return ok ?? false;
    } on MissingPluginException {
      return false;
    } on PlatformException {
      return false;
    } catch (_) {
      return false;
    }
  }

  /// Syncs the list of paired child devices with the native WLAN background monitor service.
  Future<void> syncMonitoredDevices(List<PairedDevice> devices) async {
    if (!_canUseMethodChannel) return;
    await initialize();
    final payload = devices
        .map((d) {
          final ip = (d.localIpAddress != null && d.localIpAddress!.isNotEmpty)
              ? d.localIpAddress!
              : (d.token == 'emulator' ? '10.0.2.2' : '');
          return {
            'id': d.id,
            'name': d.name,
            'ip': ip,
            'port': d.port,
            'token': d.token,
          };
        })
        .where((m) =>
            (m['id'] as String).isNotEmpty &&
            (m['token'] as String).isNotEmpty &&
            (m['ip'] as String).isNotEmpty)
        .toList();
    try {
      await _channel.invokeMethod<bool>(
        'syncMonitoredDevices',
        {'devicesJson': jsonEncode(payload)},
      );
    } on MissingPluginException {
      // Ignore in unit tests or unsupported platforms.
    } on PlatformException {
      // Ignore.
    } catch (_) {}
  }

  /// Records a message as already notified/seen in both Dart and native persistent prefs.
  Future<void> markMessageNotified({
    required String deviceId,
    required String messageId,
    int timestamp = 0,
  }) async {
    final normalizedDeviceId = deviceId.trim();
    if (normalizedDeviceId.isEmpty) return;
    final trimmedMsgId = messageId.trim();
    if (trimmedMsgId.isNotEmpty) {
      _lastNotifiedMessageIdByDevice[normalizedDeviceId] = trimmedMsgId;
    }
    if (timestamp > 0) {
      final existingTs = _lastNotifiedTimestampByDevice[normalizedDeviceId] ?? 0;
      if (timestamp > existingTs) {
        _lastNotifiedTimestampByDevice[normalizedDeviceId] = timestamp;
      }
    }
    if (!_canUseMethodChannel) return;
    await initialize();
    try {
      await _channel.invokeMethod<bool>(
        'markMessageNotified',
        {
          'deviceId': normalizedDeviceId,
          'messageId': trimmedMsgId,
          'timestamp': timestamp,
        },
      );
    } on MissingPluginException {
      // Ignore.
    } on PlatformException {
      // Ignore.
    } catch (_) {}
  }

  /// Posts a local notification if the chat is not actively open and the message was not already notified.
  Future<bool> showIncomingChatNotification({
    required String deviceId,
    required String deviceName,
    required String messageId,
    required String senderLabel,
    required String bodyText,
    int timestamp = 0,
  }) async {
    if (!_canUseMethodChannel) return false;
    await initialize();
    final normalizedDeviceId = deviceId.trim();
    if (normalizedDeviceId.isEmpty) return false;
    if (_activeChatDeviceId == normalizedDeviceId) {
      return false;
    }

    final trimmedMsgId = messageId.trim();
    if (trimmedMsgId.isNotEmpty &&
        _lastNotifiedMessageIdByDevice[normalizedDeviceId] == trimmedMsgId) {
      return false;
    }
    if (timestamp > 0 &&
        (_lastNotifiedTimestampByDevice[normalizedDeviceId] ?? 0) >=
            timestamp) {
      return false;
    }

    try {
      final posted = await _channel.invokeMethod<bool>(
        'showIncomingChatNotification',
        {
          'deviceId': normalizedDeviceId,
          'deviceName': deviceName,
          'messageId': trimmedMsgId,
          'senderLabel': senderLabel,
          'bodyText': bodyText,
          'timestamp': timestamp,
        },
      );
      if (posted == true) {
        if (trimmedMsgId.isNotEmpty) {
          _lastNotifiedMessageIdByDevice[normalizedDeviceId] = trimmedMsgId;
        }
        if (timestamp > 0) {
          _lastNotifiedTimestampByDevice[normalizedDeviceId] = timestamp;
        }
        return true;
      }
      return false;
    } on MissingPluginException {
      return false;
    } on PlatformException {
      return false;
    } catch (_) {
      return false;
    }
  }

  /// Evaluates an incoming status/volume report and posts a chat notification when appropriate.
  Future<bool> maybeNotifyFromReport({
    required String deviceId,
    required String deviceName,
    required int unreadCount,
    String? latestMessageId,
    String? latestMessageType,
    String? latestMessageText,
    int latestTimestamp = 0,
    int latestDurationMs = 0,
    AppStrings? strings,
  }) async {
    if (unreadCount <= 0) return false;
    final msgId = latestMessageId?.trim() ?? '';
    if (msgId.isEmpty) return false;

    final loc = strings ?? AppStrings.current;
    final isVoice = latestMessageType?.toLowerCase().trim() == 'voice';
    final trimmedText = latestMessageText?.trim() ?? '';
    final bodyText = isVoice
        ? loc.newVoiceMessageNotification
        : (trimmedText.isNotEmpty
            ? trimmedText
            : loc.newChatMessageFrom(deviceName));

    return showIncomingChatNotification(
      deviceId: deviceId,
      deviceName: deviceName,
      messageId: msgId,
      senderLabel: loc.newChatMessageFrom(deviceName),
      bodyText: bodyText,
      timestamp: latestTimestamp,
    );
  }

  /// Cancels active chat notification(s) for [deviceId], or all if [deviceId] is null.
  Future<void> cancelChatNotifications({String? deviceId}) async {
    if (!_canUseMethodChannel) return;
    await initialize();
    try {
      await _channel.invokeMethod<bool>(
        'cancelChatNotifications',
        {'deviceId': deviceId},
      );
    } on MissingPluginException {
      // Ignore on unsupported platforms / unit tests.
    } on PlatformException {
      // Ignore.
    } catch (_) {}
  }

  /// Plays an incoming chat chime (with subtle vibration/tone fallback) while chat is open.
  Future<void> playIncomingChatChime() async {
    if (!_canUseMethodChannel) return;
    await initialize();
    try {
      await _channel.invokeMethod<bool>('playIncomingChatChime');
    } on MissingPluginException {
      // Ignore on unsupported platforms / unit tests.
    } on PlatformException {
      // Ignore.
    } catch (_) {}
  }

  /// Returns and clears any pending deep-link deviceId from a cold-start notification tap.
  Future<String?> consumePendingOpenChatDeviceId() async {
    if (!_canUseMethodChannel) return null;
    await initialize();
    try {
      final result = await _channel.invokeMethod<String>(
        'consumePendingOpenChatDeviceId',
      );
      final trimmed = result?.trim();
      return (trimmed == null || trimmed.isEmpty) ? null : trimmed;
    } on MissingPluginException {
      return null;
    } on PlatformException {
      return null;
    } catch (_) {
      return null;
    }
  }

  /// Returns and clears any pending deep-link screen target (e.g. `open_screen == "screenshot"`).
  Future<({String deviceId, String screen})?> consumePendingOpenScreen() async {
    if (!_canUseMethodChannel) return null;
    await initialize();
    try {
      final result = await _channel.invokeMethod<dynamic>(
        'consumePendingOpenScreen',
      );
      if (result is Map) {
        final deviceId = result['deviceId']?.toString().trim() ??
            result['open_device_id']?.toString().trim() ??
            '';
        final screen = result['screen']?.toString().trim() ??
            result['open_screen']?.toString().trim() ??
            '';
        if (screen.isNotEmpty) {
          return (deviceId: deviceId, screen: screen);
        }
      }
      return null;
    } on MissingPluginException {
      return null;
    } on PlatformException {
      return null;
    } catch (_) {
      return null;
    }
  }

  /// Resets internal state for unit tests.
  @visibleForTesting
  void resetForTesting() {
    _allowChannelForTesting = false;
    _activeChatDeviceId = null;
    _permissionRequested = false;
    _handlerRegistered = false;
    _backgroundMonitoringEnabled = true;
    _lastNotifiedMessageIdByDevice.clear();
    _lastNotifiedTimestampByDevice.clear();
  }
}
