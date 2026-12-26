import 'dart:async';
import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:provider/provider.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:parent_app/comms/calls_screen.dart';
import 'package:parent_app/comms/chats_screen.dart';
import 'package:parent_app/comms/comms_models.dart';
import 'package:parent_app/comms/comms_repository.dart';
import 'package:parent_app/comms/comms_screen.dart';
import 'package:parent_app/comms/walkie_talkie_audio_service.dart';
import 'package:parent_app/l10n/app_strings.dart';
import 'package:parent_app/pairing/device_rediscovery_coordinator.dart';
import 'package:parent_app/pairing/lan_discovery_service.dart';
import 'package:parent_app/pairing/pairing_repository.dart';
import 'package:parent_app/screenshot/screenshot_model.dart';
import 'package:parent_app/screenshot/screenshot_repository.dart';
import 'package:parent_app/screenshot/screenshot_screen.dart';

// 1x1 transparent PNG
const _validPngBase64 =
    'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==';

class _FakeDiscovery extends LanDiscoveryService {
  final String? resultIp;
  int calls = 0;

  _FakeDiscovery(this.resultIp);

  @override
  Future<String?> discoverDevice({
    required String deviceId,
    int port = 8085,
    String? token,
    String? preferredIp,
    List<String>? candidateIps,
    String? subnetPrefix,
    http.Client? client,
    Duration probeTimeout = const Duration(milliseconds: 450),
    int concurrency = 40,
  }) async {
    calls++;
    return resultIp;
  }
}

class _FakePairingRepo extends PairingRepository {
  List<PairedDevice> devices;
  _FakePairingRepo(this.devices);

  @override
  Future<List<PairedDevice>> loadAllPairedDevices() async => List.of(devices);

  @override
  Future<List<PairedDevice>> loadPairedDevices() async => List.of(devices);

  @override
  Future<void> updateDeviceIp(String newIp, {String? deviceId, int? port}) async {
    devices = devices
        .map((d) => (deviceId == null || d.id == deviceId || d.token == deviceId)
            ? d.copyWith(localIpAddress: newIp, port: port ?? d.port)
            : d)
        .toList();
  }
}

class _FakeAudioService extends WalkieTalkieAudioService {
  bool permissionGranted = true;
  bool startRecordingResult = true;
  RecordedAudioResult? stopRecordingResult = const RecordedAudioResult(
    path: '/tmp/rec.m4a',
    durationMs: 1200,
    audioBase64: 'ZmFrZQ==',
  );
  bool playResult = true;
  bool isPlaying = false;
  String? playingId;
  final List<String> calls = [];

  @override
  Future<bool> hasRecordPermission() async {
    calls.add('hasRecordPermission');
    return permissionGranted;
  }

  @override
  Future<bool> requestRecordPermission() async {
    calls.add('requestRecordPermission');
    return permissionGranted;
  }

  @override
  Future<bool> startRecording() async {
    calls.add('startRecording');
    return startRecordingResult;
  }

  @override
  Future<int> getRecordingAmplitude() async => 42;

  @override
  Future<RecordedAudioResult?> stopRecording() async {
    calls.add('stopRecording');
    return stopRecordingResult;
  }

  @override
  Future<void> cancelRecording() async {
    calls.add('cancelRecording');
  }

  @override
  Future<bool> playAudio({
    required String messageId,
    String? audioBase64,
    String? filePath,
  }) async {
    calls.add('playAudio:$messageId');
    if (playResult) {
      isPlaying = true;
      playingId = messageId;
    }
    return playResult;
  }

  @override
  Future<void> pauseAudio() async {
    calls.add('pauseAudio');
    isPlaying = false;
  }

  @override
  Future<void> stopAudio() async {
    calls.add('stopAudio');
    isPlaying = false;
    playingId = null;
  }

  @override
  Future<PlaybackStatus> getPlaybackStatus() async {
    return PlaybackStatus(
      isPlaying: isPlaying,
      positionMs: isPlaying ? 500 : 0,
      durationMs: isPlaying ? 2000 : 0,
      currentMessageId: playingId,
    );
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    DeviceRediscoveryCoordinator.instance.resetForTesting();
    AppStrings.manualLocale = const Locale('en');
  });

  tearDown(() {
    DeviceRediscoveryCoordinator.instance.resetForTesting();
    AppStrings.manualLocale = null;
  });

  final testDevice = PairedDevice(
    id: 'sc-dev-1',
    name: 'Test Tab',
    token: 'sc-tok-1',
    localIpAddress: '192.168.1.95',
    lastSeen: DateTime(2026, 12, 1, 10, 0),
  );

  group('ScreenshotItem & ScreenshotRepository Coverage', () {
    test('ScreenshotItem.fromJson parses ISO-8601 string, invalid timestamp fallback, and id override',
        () {
      final before = DateTime.now();
      final isoItem = ScreenshotItem.fromJson({
        'id': 'orig-id',
        'timestamp': '2026-11-15T14:30:00.000Z',
        'base64Image': _validPngBase64,
      }, id: 'override-id');
      expect(isoItem.id, 'override-id');
      expect(isoItem.timestamp.year, 2026);
      expect(isoItem.timestamp.month, 11);

      final fallbackItem = ScreenshotItem.fromJson({
        'id': 'bad-ts',
        'timestamp': 'not-a-timestamp',
        'base64Image': _validPngBase64,
      });
      expect(fallbackItem.timestamp.isAfter(before.subtract(const Duration(seconds: 2))), isTrue);
    });

    test('ScreenshotRepository handles 401/403/timeout/malformed JSON, duplicate id guard, token switch, and dispose',
        () async {
      var mode = '401';
      final client = MockClient((req) async {
        if (mode == '401') return http.Response('Unauthorized', 401);
        if (mode == '403') {
          return http.Response(jsonEncode({'message': 'Forbidden access'}), 403);
        }
        if (mode == 'timeout') throw TimeoutException('Request timed out');
        if (mode == 'malformed') return http.Response('{invalid', 200);
        return http.Response(
          jsonEncode({
            'id': 'dup-1',
            'base64Image': _validPngBase64,
            'timestamp': DateTime(2026, 12, 1, 10, 0).toIso8601String(),
          }),
          200,
        );
      });

      final repo = ScreenshotRepository(httpClient: client);

      for (final err in ['401', '403', 'timeout', 'malformed']) {
        mode = err;
        expect(
          await repo.captureScreenshot(
            testDevice.fcmToken,
            localIpAddress: testDevice.localIpAddress,
          ),
          isNull,
        );
        expect(repo.lastError, isNotNull);
        expect(
          await repo.takeCameraPhoto(
            childFcmToken: testDevice.fcmToken,
            localIpAddress: testDevice.localIpAddress,
          ),
          isNull,
        );
        expect(repo.lastError, isNotNull);
      }

      // Duplicate id guard in _history
      mode = 'ok';
      final first = await repo.captureScreenshot(
        testDevice.fcmToken,
        localIpAddress: testDevice.localIpAddress,
      );
      final second = await repo.captureScreenshot(
        testDevice.fcmToken,
        localIpAddress: testDevice.localIpAddress,
      );
      expect(first, isNotNull);
      expect(second, isNotNull);
      expect(repo.history.length, 1);

      // subscribeToHistory token switch clears _discoveredIpAddress
      repo.subscribeToHistory(testDevice.fcmToken, localIpAddress: '192.168.1.95');
      repo.localIpAddress = '192.168.1.200';
      expect(repo.localIpAddress, '192.168.1.200');
      repo.subscribeToHistory('new-token', localIpAddress: '192.168.1.50');
      expect(repo.localIpAddress, '192.168.1.50');

      repo.dispose();
      repo.notifyListeners();
    });
  });

  group('ScreenshotScreen Widget Coverage', () {
    testWidgets(
        'capture_screenshot_button happy path, camera_facing_selector back + failure, invalid base64, and _confirmCloseApp flows',
        (tester) async {
      var failCamera = false;
      var failCloseApp = false;
      var closeAppCount = 0;
      var captureCount = 0;
      String? lastCameraPath;

      final client = MockClient((req) async {
        if (req.url.path == '/take_screenshot') {
          captureCount++;
          return http.Response(
            jsonEncode({
              'id': 'ss-$captureCount',
              'base64Image': _validPngBase64,
              'foregroundApp': 'YouTube Kids',
              'foregroundPackage': 'com.google.android.apps.youtube.kids',
              'timestamp': DateTime.now().millisecondsSinceEpoch,
            }),
            200,
          );
        }
        if (req.url.path == '/take_camera_photo') {
          lastCameraPath = req.url.toString();
          if (failCamera) {
            return http.Response(jsonEncode({'message': 'Camera busy'}), 500);
          }
          return http.Response(
            jsonEncode({
              'id': 'cam-1',
              'base64Image': _validPngBase64,
            }),
            200,
          );
        }
        if (req.url.path == '/close_app') {
          closeAppCount++;
          if (failCloseApp) return http.Response('Error', 500);
          return http.Response('OK', 200);
        }
        return http.Response('OK', 200);
      });

      final repo = ScreenshotRepository(httpClient: client);
      // Pre-populate invalid base64 screenshot to verify _safeDecodeBase64 fallback
      repo.setHistoryForTesting([
        ScreenshotItem(
          id: 'bad-b64',
          timestamp: DateTime.now(),
          base64Image: '!!!not-valid-base64!!!',
          foregroundApp: 'YouTube Kids',
        ),
      ]);

      await tester.pumpWidget(
        ChangeNotifierProvider<ScreenshotRepository>.value(
          value: repo,
          child: MaterialApp(
            home: ScreenshotScreen(device: testDevice),
          ),
        ),
      );
      await tester.pumpAndSettle();

      // Invalid base64 renders fallback icon
      expect(find.byIcon(Icons.image_not_supported_rounded), findsAtLeastNWidgets(1));

      // Capture screenshot happy path -> snackbar + Image.memory
      await tester.tap(find.byKey(const ValueKey('capture_screenshot_button')));
      await tester.pumpAndSettle();
      expect(find.text('Screenshot received successfully!'), findsOneWidget);
      expect(find.byType(Image), findsAtLeastNWidgets(1));
      ScaffoldMessenger.of(tester.element(find.byType(Scaffold))).clearSnackBars();
      await tester.pumpAndSettle();

      // Change camera facing selector to 'back' and trigger camera photo failure
      await tester.tap(find.byKey(const ValueKey('camera_facing_selector')));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Back camera').last);
      await tester.pumpAndSettle();

      failCamera = true;
      await tester.tap(find.byKey(const ValueKey('take_camera_photo_button')));
      await tester.pumpAndSettle();
      expect(lastCameraPath, contains('facing=back'));
      expect(find.text('Could not capture camera photo: Camera busy'), findsNWidgets(2));
      ScaffoldMessenger.of(tester.element(find.byType(Scaffold))).clearSnackBars();
      await tester.pumpAndSettle();

      // _confirmCloseApp -> Cancel
      final closeBtn = find.byKey(const ValueKey('close_app_button'));
      await tester.ensureVisible(closeBtn);
      await tester.tap(closeBtn);
      await tester.pumpAndSettle();
      await tester.tap(find.text('Cancel'));
      await tester.pumpAndSettle();
      expect(closeAppCount, 0);

      // _confirmCloseApp -> Confirm failure -> appCloseFailed
      failCloseApp = true;
      await tester.tap(closeBtn);
      await tester.pumpAndSettle();
      await tester.tap(find.text('Close app'));
      await tester.pumpAndSettle();
      expect(find.text('App could not be closed. Is the device reachable?'), findsOneWidget);
      ScaffoldMessenger.of(tester.element(find.byType(Scaffold))).clearSnackBars();
      await tester.pumpAndSettle();

      // _confirmCloseApp -> Confirm success -> appClosed + delayed captureScreenshot
      failCloseApp = false;
      final beforeCap = captureCount;
      await tester.tap(closeBtn);
      await tester.pumpAndSettle();
      await tester.tap(find.text('Close app'));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 100));
      expect(find.text("App 'YouTube Kids' was closed."), findsOneWidget);
      await tester.pump(const Duration(milliseconds: 1600));
      await tester.pumpAndSettle();
      expect(captureCount, greaterThan(beforeCap));

      repo.dispose();
    });
  });

  group('CommsRepository Unit Coverage', () {
    test('startWalkieTalkieSession & closeSession cover success, failure fallback, and host resolution',
        () async {
      final requestedUrls = <String>[];
      var failSimulate = false;

      final client = MockClient((req) async {
        requestedUrls.add(req.url.toString());
        if (failSimulate) throw Exception('Connection refused');
        return http.Response('OK', 200);
      });

      final repo = CommsRepository(httpClient: client);
      final ok = await repo.startWalkieTalkieSession(
        childToken: 'emulator',
        localSdpOffer: 'sdp-offer',
        isEmulator: true,
      );
      expect(ok, isTrue);
      expect(repo.isStreaming, isTrue);
      expect(repo.activeSessionId, startsWith('comms_'));
      expect(requestedUrls.last, 'http://10.0.2.2:8085/comms/walkie-talkie/simulate_receive');

      await repo.closeSession(childToken: 'emulator');
      expect(repo.activeSessionId, isNull);
      expect(repo.isStreaming, isFalse);

      // Failure fallback still resolves local streaming
      failSimulate = true;
      final fallbackOk = await repo.startWalkieTalkieSession(
        childToken: '192.168.1.44',
        localSdpOffer: 'sdp-2',
      );
      expect(fallbackOk, isTrue);
      expect(repo.isStreaming, isTrue);
      expect(requestedUrls.last, 'http://192.168.1.44:8085/comms/walkie-talkie/simulate_receive');

      repo.dispose();
    });

    test('family chat error/rediscovery paths, pendingLocal merge, silent fetch, and delete localFailed without HTTP',
        () async {
      var mode = 'ok';
      final httpPaths = <String>[];

      final client = MockClient((req) async {
        httpPaths.add('${req.method} ${req.url.host}${req.url.path}');
        if (req.url.host == '192.168.1.95' && mode == 'network_error') {
          throw Exception('Network unreachable');
        }
        if (mode == '401') return http.Response('Unauthorized', 401);
        if (mode == '404') return http.Response('Not Found', 404);
        if (mode == '500') return http.Response('Server Error', 500);
        if (mode == 'timeout') throw TimeoutException('timeout');
        if (mode == 'missing_audio_key') return http.Response(jsonEncode({'ok': true}), 200);

        if (req.url.path == '/comms/messages' && req.method == 'GET') {
          return http.Response(
            jsonEncode({
              'messages': [
                {
                  'id': 'srv-1',
                  'sender': 'child',
                  'type': 'text',
                  'text': 'Hi mom',
                  'timestamp': 1000,
                },
              ],
              'unreadCount': 1,
            }),
            200,
          );
        }
        if (req.url.path == '/comms/messages/audio') {
          return http.Response(jsonEncode({'audioBase64': 'YXVkaW8='}), 200);
        }
        return http.Response('OK', 200);
      });

      final pairingRepo = _FakePairingRepo([testDevice]);
      final discovery = _FakeDiscovery('192.168.178.77');
      final coordinator = DeviceRediscoveryCoordinator(
        discoveryService: discovery,
        pairingRepository: pairingRepo,
        cooldown: Duration.zero,
      );

      final repo = CommsRepository(
        httpClient: client,
        rediscoveryCoordinator: coordinator,
        pairingRepository: pairingRepo,
        nowMs: () => 5000,
      )..setDiscoveryDependencies(deviceId: testDevice.id);

      // Empty text & empty voice short-circuit
      expect(await repo.sendTextMessage(testDevice.fcmToken, '   '), isFalse);
      expect(
        await repo.sendVoiceMessage(
          testDevice.fcmToken,
          audioBase64: '',
          durationMs: 1000,
          waveform: [10],
        ),
        isFalse,
      );

      // sendTextMessage 401 & 500 -> localFailed
      mode = '401';
      expect(
        await repo.sendTextMessage(
          testDevice.fcmToken,
          'Failed text',
          localIpAddress: testDevice.localIpAddress,
        ),
        isFalse,
      );
      expect(repo.familyMessages.last.localFailed, isTrue);

      // sendVoiceMessage timeout -> localFailed
      mode = 'timeout';
      expect(
        await repo.sendVoiceMessage(
          testDevice.fcmToken,
          audioBase64: 'ZmFrZQ==',
          durationMs: 1200,
          waveform: [20, 40],
          localIpAddress: testDevice.localIpAddress,
        ),
        isFalse,
      );
      final failedVoiceId = repo.familyMessages.last.id;
      expect(repo.familyMessages.last.localFailed, isTrue);

      // fetchFamilyMessages silent: true keeps pendingLocal (localFailed) messages merged
      mode = 'ok';
      await repo.fetchFamilyMessages(
        testDevice.fcmToken,
        localIpAddress: testDevice.localIpAddress,
        silent: true,
      );
      expect(repo.familyMessages.any((m) => m.id == 'srv-1'), isTrue);
      expect(repo.familyMessages.any((m) => m.id == failedVoiceId), isTrue);

      // Deleting localFailed message removes locally without HTTP DELETE call
      final countBefore = httpPaths.length;
      expect(
        await repo.deleteFamilyMessage(
          testDevice.fcmToken,
          failedVoiceId,
          localIpAddress: testDevice.localIpAddress,
        ),
        isTrue,
      );
      expect(httpPaths.length, countBefore);

      // fetchFamilyMessages 401 & 500
      for (final err in ['401', '500']) {
        mode = err;
        await repo.fetchFamilyMessages(
          testDevice.fcmToken,
          localIpAddress: testDevice.localIpAddress,
        );
        expect(repo.isFamilyChatConnected, isFalse);
        expect(repo.messagesError, contains('HTTP $err'));
      }

      // fetchVoiceAudioBase64 404, 500, missing key, and network rediscovery
      for (final err in ['404', '500', 'missing_audio_key']) {
        mode = err;
        expect(
          await repo.fetchVoiceAudioBase64(
            testDevice.fcmToken,
            'voice-remote-1',
            localIpAddress: testDevice.localIpAddress,
          ),
          isNull,
        );
      }

      repo.localIpAddress = '192.168.1.95';
      mode = 'network_error';
      expect(
        await repo.fetchVoiceAudioBase64(
          testDevice.fcmToken,
          'voice-remote-2',
          localIpAddress: '192.168.1.95',
        ),
        isNull,
      );
      await Future<void>.delayed(const Duration(milliseconds: 30));
      expect(repo.localIpAddress, '192.168.178.77');

      // Now fetchVoiceAudioBase64 hits newly discovered IP and succeeds
      mode = 'ok';
      expect(
        await repo.fetchVoiceAudioBase64(
          testDevice.fcmToken,
          'voice-remote-2',
          localIpAddress: testDevice.localIpAddress,
        ),
        'YXVkaW8=',
      );

      // deleteFamilyMessage network rediscovery
      repo.localIpAddress = '192.168.1.95';
      mode = 'network_error';
      expect(
        await repo.deleteFamilyMessage(
          testDevice.fcmToken,
          'srv-1',
          localIpAddress: '192.168.1.95',
        ),
        isFalse,
      );

      repo.dispose();
      repo.notifyListeners();
    });

    test('syncLogs handles chatResp HTTP error when callResp 200, since param, timeout, and malformed JSON',
        () async {
      var mode = 'chat_500';
      Uri? capturedCallUri;

      final client = MockClient((req) async {
        if (req.url.path == '/call_logs') {
          capturedCallUri = req.url;
          if (mode == 'timeout') throw TimeoutException('timeout');
          if (mode == 'malformed') return http.Response('{bad', 200);
          return http.Response(jsonEncode({'records': []}), 200);
        }
        if (req.url.path == '/chat_logs') {
          if (mode == 'chat_500') return http.Response('Chat Error', 500);
          return http.Response(jsonEncode({'records': []}), 200);
        }
        return http.Response('OK', 200);
      });

      final repo = CommsRepository(httpClient: client);

      expect(
        await repo.syncLogs(
          testDevice.localIpAddress!,
          testDevice.token,
          testDevice.id,
          since: 12345,
        ),
        isFalse,
      );
      expect(capturedCallUri?.queryParameters['since'], '12345');
      expect(repo.errorMessage, contains('HTTP 500'));

      for (final err in ['timeout', 'malformed']) {
        mode = err;
        expect(
          await repo.syncLogs(
            testDevice.localIpAddress!,
            testDevice.token,
            testDevice.id,
          ),
          isFalse,
        );
        expect(repo.errorMessage, isNotNull);
      }

      repo.dispose();
    });
  });

  group('WalkieTalkieAudioService MethodChannel & Model Coverage', () {
    const channel = MethodChannel(WalkieTalkieAudioService.channelName);

    tearDown(() {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, null);
    });

    test('all 10 MethodChannel methods happy-path, amplitude clamping, empty audioBase64 -> null, and PlatformException',
        () async {
      final invoked = <MethodCall>[];
      var throwPlatform = false;
      var amplitudeVal = 150;
      var stopBase64 = 'ZmFrZQ==';

      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        invoked.add(call);
        if (throwPlatform) {
          throw PlatformException(code: 'ERR', message: 'Boom');
        }
        switch (call.method) {
          case 'hasRecordPermission':
          case 'requestRecordPermission':
          case 'startRecording':
          case 'playAudio':
            return true;
          case 'getRecordingAmplitude':
            return amplitudeVal;
          case 'stopRecording':
            return {
              'path': '/tmp/a.m4a',
              'durationMs': 1500,
              'audioBase64': stopBase64,
            };
          case 'getPlaybackStatus':
            return {
              'isPlaying': true,
              'positionMs': 400,
              'durationMs': 1500,
              'currentMessageId': 'm-1',
            };
          default:
            return null;
        }
      });

      final service = WalkieTalkieAudioService();

      expect(await service.hasRecordPermission(), isTrue);
      expect(await service.requestRecordPermission(), isTrue);
      expect(await service.startRecording(), isTrue);

      amplitudeVal = 150;
      expect(await service.getRecordingAmplitude(), 100);
      amplitudeVal = -20;
      expect(await service.getRecordingAmplitude(), 0);

      final rec = await service.stopRecording();
      expect(rec, isNotNull);
      expect(rec!.audioBase64, 'ZmFrZQ==');
      expect(rec.durationMs, 1500);

      stopBase64 = '';
      expect(await service.stopRecording(), isNull);

      await service.cancelRecording();
      expect(
        await service.playAudio(
          messageId: 'm-1',
          audioBase64: 'YWJj',
          filePath: '/tmp/a.m4a',
        ),
        isTrue,
      );
      final playCall = invoked.lastWhere((c) => c.method == 'playAudio');
      expect(playCall.arguments, {
        'messageId': 'm-1',
        'audioBase64': 'YWJj',
        'filePath': '/tmp/a.m4a',
      });

      await service.pauseAudio();
      await service.stopAudio();
      final status = await service.getPlaybackStatus();
      expect(status.isPlaying, isTrue);
      expect(status.positionMs, 400);
      expect(status.durationMs, 1500);
      expect(status.currentMessageId, 'm-1');

      // PlatformException handling across all methods
      throwPlatform = true;
      expect(await service.hasRecordPermission(), isFalse);
      expect(await service.requestRecordPermission(), isFalse);
      expect(await service.startRecording(), isFalse);
      expect(await service.getRecordingAmplitude(), 0);
      expect(await service.stopRecording(), isNull);
      await service.cancelRecording();
      expect(await service.playAudio(messageId: 'm-1'), isFalse);
      await service.pauseAudio();
      await service.stopAudio();
      final idle = await service.getPlaybackStatus();
      expect(idle.isPlaying, isFalse);
      expect(idle.currentMessageId, isNull);
    });

    test('RecordedAudioResult.fromMap and PlaybackStatus.fromMap parse string/null numbers',
        () {
      final rec = RecordedAudioResult.fromMap({
        'path': null,
        'durationMs': '2500',
        'audioBase64': 'YWJj',
      });
      expect(rec.path, '');
      expect(rec.durationMs, 2500);
      expect(rec.audioBase64, 'YWJj');

      final recNull = RecordedAudioResult.fromMap({'durationMs': null});
      expect(recNull.durationMs, 0);

      final st = PlaybackStatus.fromMap({
        'isPlaying': true,
        'positionMs': '350',
        'durationMs': null,
        'currentMessageId': '',
      });
      expect(st.isPlaying, isTrue);
      expect(st.positionMs, 350);
      expect(st.durationMs, 0);
      expect(st.currentMessageId, isNull);
    });
  });

  group('CommsScreen, CallsScreen & ChatsScreen Widget Coverage', () {
    testWidgets(
        'CommsScreen covers btn_cancel_recording, recordingTooShort, startRecording false, sendFailed/deleteFailed snackbars, btn_refresh_messages, deleting playing voice stops audio, and localFailed icon',
        (tester) async {
      var failPosts = false;
      var failDeletes = false;
      var fetchCount = 0;

      final client = MockClient((req) async {
        if (req.url.path == '/comms/messages' && req.method == 'GET') {
          fetchCount++;
          return http.Response(
            jsonEncode({
              'messages': [
                {
                  'id': 'voice-1',
                  'sender': 'parent',
                  'type': 'voice',
                  'durationMs': 1200,
                  'waveform': [20, 40, 60],
                  'timestamp': 1000,
                },
              ],
            }),
            200,
          );
        }
        if (req.url.path == '/comms/messages/audio') {
          return http.Response(jsonEncode({'audioBase64': 'ZmFrZQ=='}), 200);
        }
        if (req.url.path == '/comms/messages' && req.method == 'POST') {
          if (failPosts) return http.Response('Error', 500);
          return http.Response('OK', 200);
        }
        if (req.url.path == '/comms/messages' && req.method == 'DELETE') {
          if (failDeletes) return http.Response('Error', 500);
          return http.Response('OK', 200);
        }
        return http.Response('OK', 200);
      });

      final audio = _FakeAudioService();
      final repo = CommsRepository(
        httpClient: client,
        audioService: audio,
        nowMs: () => 5000,
      );

      await tester.pumpWidget(
        ChangeNotifierProvider<CommsRepository>.value(
          value: repo,
          child: MaterialApp(
            home: CommsScreen(
              device: testDevice,
              repository: repo,
              audioService: audio,
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      // btn_refresh_messages triggers fetchFamilyMessages
      final beforeRefresh = fetchCount;
      await tester.tap(find.byKey(const ValueKey('btn_refresh_messages')));
      await tester.pumpAndSettle();
      expect(fetchCount, greaterThan(beforeRefresh));

      // Recording -> btn_cancel_recording
      await tester.tap(find.byKey(const ValueKey('btn_record_voice')));
      await tester.pump();
      expect(find.byKey(const ValueKey('btn_cancel_recording')), findsOneWidget);
      await tester.tap(find.byKey(const ValueKey('btn_cancel_recording')));
      await tester.pumpAndSettle();
      expect(audio.calls, contains('cancelRecording'));
      expect(find.byKey(const ValueKey('btn_record_voice')), findsOneWidget);

      // Recording too short (< 400ms)
      audio.stopRecordingResult = const RecordedAudioResult(
        path: '/tmp/short.m4a',
        durationMs: 200,
        audioBase64: 'ZmFrZQ==',
      );
      await tester.tap(find.byKey(const ValueKey('btn_record_voice')));
      await tester.pump();
      await tester.tap(find.byKey(const ValueKey('btn_send_voice')));
      await tester.pumpAndSettle();
      expect(find.text('Recording too short. Please record a bit longer.'), findsOneWidget);
      ScaffoldMessenger.of(tester.element(find.byType(Scaffold))).clearSnackBars();
      await tester.pumpAndSettle();

      // startRecording() == false shows micPermissionRequired snackbar
      audio.startRecordingResult = false;
      await tester.tap(find.byKey(const ValueKey('btn_record_voice')));
      await tester.pumpAndSettle();
      expect(
        find.text('Microphone permission is required to record voice messages.'),
        findsOneWidget,
      );
      ScaffoldMessenger.of(tester.element(find.byType(Scaffold))).clearSnackBars();
      await tester.pumpAndSettle();

      // sendFailed snackbar + localFailed error icon on text message failure
      failPosts = true;
      await tester.enterText(find.byKey(const ValueKey('chat_text_input')), 'Hello fail');
      await tester.pump();
      await tester.tap(find.byKey(const ValueKey('btn_send_text')));
      await tester.pumpAndSettle();
      expect(find.text('Message could not be sent. Is the tablet online?'), findsOneWidget);
      expect(find.byIcon(Icons.error_outline_rounded), findsOneWidget);
      ScaffoldMessenger.of(tester.element(find.byType(Scaffold))).clearSnackBars();
      await tester.pumpAndSettle();

      // Play voice-1 then delete it: deleteFailed first, then success stops audio
      await tester.tap(find.byKey(const ValueKey('voice_play_voice-1')));
      await tester.pump();
      expect(audio.isPlaying, isTrue);

      failDeletes = true;
      await tester.tap(find.byKey(const ValueKey('delete_msg_voice-1')));
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const ValueKey('btn_confirm_delete_message')));
      await tester.pumpAndSettle();
      expect(audio.calls, contains('stopAudio'));
      expect(find.text('Message could not be deleted.'), findsOneWidget);

      repo.dispose();
    });

    testWidgets(
        'CallsScreen covers CallType.rejected + missed filter, empty IP / HTTP error sync snackbars, pull-to-refresh, and search clear',
        (tester) async {
      var syncCalls = 0;
      final client = MockClient((req) async {
        syncCalls++;
        return http.Response('Server Error', 500);
      });

      final repo = CommsRepository(httpClient: client);
      // Seed calls via SharedPreferences loadCache
      SharedPreferences.setMockInitialValues({
        'comms_calls_${testDevice.id}': jsonEncode([
          CallRecord(
            id: 'call-rej-1',
            phoneNumber: '+49170111222',
            contactName: 'Spam Caller',
            callType: CallType.rejected,
            timestamp: DateTime.now().millisecondsSinceEpoch,
            durationSeconds: 0,
          ).toJson(),
          CallRecord(
            id: 'call-in-1',
            phoneNumber: '+49170333444',
            contactName: 'Mom',
            callType: CallType.incoming,
            timestamp: DateTime.now().millisecondsSinceEpoch - 60000,
            durationSeconds: 30,
          ).toJson(),
        ]),
      });
      await repo.loadCache(testDevice.id);

      // 1. Empty IP device shows syncFailed snackbar on manual sync
      final noIpDevice = PairedDevice(
        id: testDevice.id,
        name: 'No IP',
        token: testDevice.token,
        localIpAddress: null,
        lastSeen: DateTime(2026, 12, 1),
      );

      await tester.pumpWidget(
        ChangeNotifierProvider<CommsRepository>.value(
          value: repo,
          child: MaterialApp(
            home: CallsScreen(device: noIpDevice),
          ),
        ),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('calls_sync_button')));
      await tester.pumpAndSettle();
      expect(find.text('Failed to sync logs'), findsOneWidget);
      ScaffoldMessenger.of(tester.element(find.byType(Scaffold))).clearSnackBars();
      await tester.pumpAndSettle();

      // 2. With IP: HTTP 500 error snackbar + pull-to-refresh + rejected in missed filter + search clear
      await tester.pumpWidget(
        ChangeNotifierProvider<CommsRepository>.value(
          value: repo,
          child: MaterialApp(
            home: CallsScreen(device: testDevice),
          ),
        ),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('calls_sync_button')));
      await tester.pumpAndSettle();
      expect(find.textContaining('HTTP 500'), findsOneWidget);
      ScaffoldMessenger.of(tester.element(find.byType(Scaffold))).clearSnackBars();
      await tester.pumpAndSettle();

      // Filter by Missed -> includes CallType.rejected and excludes incoming
      await tester.tap(find.byKey(const ValueKey('filter_chip_missed')));
      await tester.pumpAndSettle();
      expect(find.text('Spam Caller'), findsOneWidget);
      expect(find.text('Rejected'), findsAtLeastNWidgets(1));
      expect(find.text('Mom'), findsNothing);

      // Pull-to-refresh triggers syncLogs
      final beforeSync = syncCalls;
      await tester.fling(find.byType(ListView), const Offset(0, 300), 1000);
      await tester.pumpAndSettle();
      expect(syncCalls, greaterThan(beforeSync));

      // Search & clear
      await tester.enterText(find.byKey(const ValueKey('calls_search_input')), 'NoMatch');
      await tester.pumpAndSettle();
      expect(find.text('Spam Caller'), findsNothing);
      await tester.tap(find.byIcon(Icons.clear_rounded));
      await tester.pumpAndSettle();
      expect(find.text('Spam Caller'), findsOneWidget);

      repo.dispose();
    });

    testWidgets(
        'ChatsScreen covers app_filter_signal, empty IP / HTTP error sync snackbars, search clear, and ChatConversationDetailScreen empty state & unknown app fallback',
        (tester) async {
      final client = MockClient((req) async => http.Response('Error', 502));
      final repo = CommsRepository(httpClient: client);
      final nowMs = DateTime.now().millisecondsSinceEpoch;

      SharedPreferences.setMockInitialValues({
        'comms_chats_${testDevice.id}': jsonEncode([
          ChatMessageRecord(
            id: 'ch-sig-1',
            appPackage: 'org.thoughtcrime.securesms',
            appName: 'Signal',
            senderOrChat: 'Alice',
            text: 'Signal secret',
            isOutgoing: false,
            timestamp: nowMs,
          ).toJson(),
          ChatMessageRecord(
            id: 'ch-wa-1',
            appPackage: 'com.whatsapp',
            appName: 'WhatsApp',
            senderOrChat: 'Bob',
            text: 'WA msg',
            isOutgoing: true,
            timestamp: nowMs - 10000,
          ).toJson(),
        ]),
      });
      await repo.loadCache(testDevice.id);

      // Empty IP -> syncFailed snackbar
      final noIpDevice = PairedDevice(
        id: testDevice.id,
        name: 'No IP',
        token: testDevice.token,
        localIpAddress: null,
        lastSeen: DateTime(2026, 12, 1),
      );
      await tester.pumpWidget(
        ChangeNotifierProvider<CommsRepository>.value(
          value: repo,
          child: MaterialApp(home: ChatsScreen(device: noIpDevice)),
        ),
      );
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const ValueKey('chats_sync_button')));
      await tester.pumpAndSettle();
      expect(find.text('Failed to sync logs'), findsOneWidget);
      ScaffoldMessenger.of(tester.element(find.byType(Scaffold))).clearSnackBars();
      await tester.pumpAndSettle();

      // With IP -> HTTP 502 snackbar + app_filter_signal + search clear
      await tester.pumpWidget(
        ChangeNotifierProvider<CommsRepository>.value(
          value: repo,
          child: MaterialApp(home: ChatsScreen(device: testDevice)),
        ),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('chats_sync_button')));
      await tester.pumpAndSettle();
      expect(find.textContaining('HTTP 502'), findsOneWidget);
      ScaffoldMessenger.of(tester.element(find.byType(Scaffold))).clearSnackBars();
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('app_filter_signal')));
      await tester.pumpAndSettle();
      expect(find.text('Alice'), findsOneWidget);
      expect(find.text('Bob'), findsNothing);

      await tester.enterText(find.byKey(const ValueKey('chats_search_input')), 'Zzz');
      await tester.pumpAndSettle();
      expect(find.text('Alice'), findsNothing);
      await tester.tap(find.byIcon(Icons.clear_rounded));
      await tester.pumpAndSettle();
      expect(find.text('Alice'), findsOneWidget);

      // ChatConversationDetailScreen empty state & unknown app fallback
      await tester.pumpWidget(
        MaterialApp(
          home: ChatConversationDetailScreen(
            device: testDevice,
            thread: const ChatThread(
              conversationKey: 'unknown_key',
              senderOrChat: '',
              appPackage: 'com.custom.messenger',
              appName: '',
              messages: [],
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();
      expect(find.text('No messages in this chat'), findsOneWidget);
      // Unknown empty appName falls back to strings.appSms ('SMS / Messages')
      expect(find.text('SMS / Messages • 0 messages'), findsOneWidget);

      repo.dispose();
    });
  });
}
