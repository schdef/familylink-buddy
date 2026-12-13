import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

class RecordedAudioResult {
  final String path;
  final int durationMs;
  final String audioBase64;

  const RecordedAudioResult({
    required this.path,
    required this.durationMs,
    required this.audioBase64,
  });

  factory RecordedAudioResult.fromMap(Map<dynamic, dynamic> map) {
    final rawDuration = map['durationMs'];
    return RecordedAudioResult(
      path: map['path']?.toString() ?? '',
      durationMs: (rawDuration is num)
          ? rawDuration.toInt()
          : (int.tryParse(rawDuration?.toString() ?? '') ?? 0),
      audioBase64: map['audioBase64']?.toString() ?? '',
    );
  }
}

class PlaybackStatus {
  final bool isPlaying;
  final int positionMs;
  final int durationMs;
  final String? currentMessageId;

  const PlaybackStatus({
    required this.isPlaying,
    required this.positionMs,
    required this.durationMs,
    this.currentMessageId,
  });

  static const PlaybackStatus idle = PlaybackStatus(
    isPlaying: false,
    positionMs: 0,
    durationMs: 0,
    currentMessageId: null,
  );

  factory PlaybackStatus.fromMap(Map<dynamic, dynamic> map) {
    final rawPos = map['positionMs'];
    final rawDur = map['durationMs'];
    final rawMsgId = map['currentMessageId']?.toString();
    return PlaybackStatus(
      isPlaying: map['isPlaying'] == true,
      positionMs: (rawPos is num)
          ? rawPos.toInt()
          : (int.tryParse(rawPos?.toString() ?? '') ?? 0),
      durationMs: (rawDur is num)
          ? rawDur.toInt()
          : (int.tryParse(rawDur?.toString() ?? '') ?? 0),
      currentMessageId: (rawMsgId != null && rawMsgId.isNotEmpty) ? rawMsgId : null,
    );
  }
}

/// Thin wrapper around the native Android Walkie-Talkie audio MethodChannel.
/// Can be mocked/subclassed in widget & unit tests, and handles missing platform
/// plugins (e.g. Web, Desktop, or unit tests) gracefully.
class WalkieTalkieAudioService {
  static const String channelName = 'com.familylink.buddy.parent/audio';

  final MethodChannel _channel;

  WalkieTalkieAudioService({MethodChannel? channel})
      : _channel = channel ?? const MethodChannel(channelName);

  Future<bool> hasRecordPermission() async {
    try {
      final result = await _channel.invokeMethod<bool>('hasRecordPermission');
      return result ?? false;
    } on MissingPluginException {
      return false;
    } on PlatformException catch (e) {
      debugPrint('WalkieTalkieAudioService.hasRecordPermission error: $e');
      return false;
    }
  }

  Future<bool> requestRecordPermission() async {
    try {
      final result = await _channel.invokeMethod<bool>('requestRecordPermission');
      return result ?? false;
    } on MissingPluginException {
      return false;
    } on PlatformException catch (e) {
      debugPrint('WalkieTalkieAudioService.requestRecordPermission error: $e');
      return false;
    }
  }

  Future<bool> startRecording() async {
    try {
      final result = await _channel.invokeMethod<bool>('startRecording');
      return result ?? true;
    } on MissingPluginException {
      return false;
    } on PlatformException catch (e) {
      debugPrint('WalkieTalkieAudioService.startRecording error: $e');
      return false;
    }
  }

  Future<int> getRecordingAmplitude() async {
    try {
      final result = await _channel.invokeMethod<dynamic>('getRecordingAmplitude');
      if (result is num) return result.toInt().clamp(0, 100);
      return 0;
    } on MissingPluginException {
      return 0;
    } on PlatformException {
      return 0;
    }
  }

  Future<RecordedAudioResult?> stopRecording() async {
    try {
      final result = await _channel.invokeMethod<dynamic>('stopRecording');
      if (result is Map) {
        final parsed = RecordedAudioResult.fromMap(result);
        if (parsed.audioBase64.isEmpty) return null;
        return parsed;
      }
      return null;
    } on MissingPluginException {
      return null;
    } on PlatformException catch (e) {
      debugPrint('WalkieTalkieAudioService.stopRecording error: $e');
      return null;
    }
  }

  Future<void> cancelRecording() async {
    try {
      await _channel.invokeMethod<void>('cancelRecording');
    } on MissingPluginException {
      // Ignore on unsupported platforms
    } on PlatformException catch (e) {
      debugPrint('WalkieTalkieAudioService.cancelRecording error: $e');
    }
  }

  Future<bool> playAudio({
    required String messageId,
    String? audioBase64,
    String? filePath,
  }) async {
    try {
      final result = await _channel.invokeMethod<bool>('playAudio', {
        'messageId': messageId,
        'audioBase64': audioBase64,
        'filePath': filePath,
      });
      return result ?? true;
    } on MissingPluginException {
      return false;
    } on PlatformException catch (e) {
      debugPrint('WalkieTalkieAudioService.playAudio error: $e');
      return false;
    }
  }

  Future<void> pauseAudio() async {
    try {
      await _channel.invokeMethod<void>('pauseAudio');
    } on MissingPluginException {
      // Ignore on unsupported platforms
    } on PlatformException catch (e) {
      debugPrint('WalkieTalkieAudioService.pauseAudio error: $e');
    }
  }

  Future<void> stopAudio() async {
    try {
      await _channel.invokeMethod<void>('stopAudio');
    } on MissingPluginException {
      // Ignore on unsupported platforms
    } on PlatformException catch (e) {
      debugPrint('WalkieTalkieAudioService.stopAudio error: $e');
    }
  }

  Future<PlaybackStatus> getPlaybackStatus() async {
    try {
      final result = await _channel.invokeMethod<dynamic>('getPlaybackStatus');
      if (result is Map) {
        return PlaybackStatus.fromMap(result);
      }
      return PlaybackStatus.idle;
    } on MissingPluginException {
      return PlaybackStatus.idle;
    } on PlatformException {
      return PlaybackStatus.idle;
    }
  }
}
