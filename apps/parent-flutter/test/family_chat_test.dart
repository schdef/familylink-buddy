import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:provider/provider.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:parent_app/comms/comms_models.dart';
import 'package:parent_app/comms/comms_repository.dart';
import 'package:parent_app/comms/comms_screen.dart';
import 'package:parent_app/comms/walkie_talkie_audio_service.dart';
import 'package:parent_app/l10n/app_strings.dart';
import 'package:parent_app/pairing/device_list_screen.dart';
import 'package:parent_app/pairing/pairing_repository.dart';
import 'package:parent_app/volume/volume_control_screen.dart';
import 'package:parent_app/volume/volume_repository.dart';

class FakeWalkieTalkieAudioService extends WalkieTalkieAudioService {
  bool permissionGranted;
  bool requestPermissionResult;
  bool startRecordingResult;
  RecordedAudioResult? stopRecordingResult;
  List<int> amplitudes = [30, 65, 90, 45];
  int _ampIdx = 0;

  bool isRecordingActive = false;
  bool isPlaying = false;
  String? playingMessageId;
  int positionMs = 0;
  int durationMs = 0;

  final List<String> calls = [];

  FakeWalkieTalkieAudioService({
    this.permissionGranted = true,
    this.requestPermissionResult = true,
    this.startRecordingResult = true,
    this.stopRecordingResult = const RecordedAudioResult(
      path: '/tmp/wt_rec_1.m4a',
      durationMs: 2400,
      audioBase64: 'ZmFrZV9tNGE=',
    ),
  });

  @override
  Future<bool> hasRecordPermission() async {
    calls.add('hasRecordPermission');
    return permissionGranted;
  }

  @override
  Future<bool> requestRecordPermission() async {
    calls.add('requestRecordPermission');
    permissionGranted = requestPermissionResult;
    return requestPermissionResult;
  }

  @override
  Future<bool> startRecording() async {
    calls.add('startRecording');
    if (startRecordingResult) {
      isRecordingActive = true;
    }
    return startRecordingResult;
  }

  @override
  Future<int> getRecordingAmplitude() async {
    final val = amplitudes[_ampIdx % amplitudes.length];
    _ampIdx++;
    return val;
  }

  @override
  Future<RecordedAudioResult?> stopRecording() async {
    calls.add('stopRecording');
    isRecordingActive = false;
    return stopRecordingResult;
  }

  @override
  Future<void> cancelRecording() async {
    calls.add('cancelRecording');
    isRecordingActive = false;
  }

  @override
  Future<bool> playAudio({
    required String messageId,
    String? audioBase64,
    String? filePath,
  }) async {
    calls.add('playAudio:$messageId');
    isPlaying = true;
    playingMessageId = messageId;
    durationMs = 3000;
    positionMs = 1000;
    return true;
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
    playingMessageId = null;
    positionMs = 0;
    durationMs = 0;
  }

  @override
  Future<PlaybackStatus> getPlaybackStatus() async {
    return PlaybackStatus(
      isPlaying: isPlaying,
      positionMs: positionMs,
      durationMs: durationMs,
      currentMessageId: playingMessageId,
    );
  }
}

void main() {
  setUp(() {
    SharedPreferences.setMockInitialValues({});
    AppStrings.manualLocale = const Locale('en');
  });

  tearDown(() {
    AppStrings.manualLocale = null;
  });

  group('FamilyMessage Model Tests', () {
    test('fromJson and toJson handle text and voice messages', () {
      final json = {
        'id': 'm1',
        'sender': 'parent',
        'type': 'voice',
        'text': '',
        'durationMs': 4200,
        'waveform': [10, 40, 80, 120],
        'timestamp': 1731664000000,
      };

      final msg = FamilyMessage.fromJson(json);
      expect(msg.id, 'm1');
      expect(msg.isFromParent, isTrue);
      expect(msg.isVoice, isTrue);
      expect(msg.durationMs, 4200);
      expect(msg.formattedDuration, '0:04');
      expect(msg.waveform, [10, 40, 80, 100]); // Clamped to 100
      expect(msg.timestamp, 1731664000000);

      final roundTrip = FamilyMessage.fromJson(msg.toJson());
      expect(roundTrip, equals(msg));
    });

    test('fromJson parses JSON-string waveform and formats long duration', () {
      final msg = FamilyMessage.fromJson({
        'id': 'm2',
        'sender': 'child',
        'type': 'voice',
        'durationMs': 65000,
        'waveform': '[15, 50, 95]',
        'timestamp': 1731664100000,
      });

      expect(msg.isFromParent, isFalse);
      expect(msg.isVoice, isTrue);
      expect(msg.waveform, [15, 50, 95]);
      expect(msg.formattedDuration, '1:05');
    });
  });

  group('WalkieTalkieAudioService Tests', () {
    test('handles MissingPluginException gracefully', () async {
      final service = WalkieTalkieAudioService(
        channel: const MethodChannel('com.familylink.buddy.parent/audio_missing_test'),
      );

      expect(await service.hasRecordPermission(), isFalse);
      expect(await service.requestRecordPermission(), isFalse);
      expect(await service.startRecording(), isFalse);
      expect(await service.getRecordingAmplitude(), 0);
      expect(await service.stopRecording(), isNull);
      await service.cancelRecording();
      expect(await service.playAudio(messageId: 'x', audioBase64: 'YWJj'), isFalse);
      await service.pauseAudio();
      await service.stopAudio();
      final status = await service.getPlaybackStatus();
      expect(status.isPlaying, isFalse);
      expect(status.currentMessageId, isNull);
    });

    test('invokes MethodChannel methods with expected payloads', () async {
      const channel = MethodChannel('com.familylink.buddy.parent/audio_unit_test');
      final recordedCalls = <MethodCall>[];

      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        recordedCalls.add(call);
        switch (call.method) {
          case 'hasRecordPermission':
            return true;
          case 'startRecording':
            return true;
          case 'getRecordingAmplitude':
            return 72;
          case 'stopRecording':
            return {
              'path': '/tmp/rec.m4a',
              'durationMs': 1850,
              'audioBase64': 'AAAA',
            };
          case 'getPlaybackStatus':
            return {
              'isPlaying': true,
              'positionMs': 500,
              'durationMs': 1850,
              'currentMessageId': 'm_1',
            };
          default:
            return true;
        }
      });
      addTearDown(() {
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .setMockMethodCallHandler(channel, null);
      });

      final service = WalkieTalkieAudioService(channel: channel);
      expect(await service.hasRecordPermission(), isTrue);
      expect(await service.startRecording(), isTrue);
      expect(await service.getRecordingAmplitude(), 72);
      final rec = await service.stopRecording();
      expect(rec, isNotNull);
      expect(rec!.durationMs, 1850);
      expect(rec.audioBase64, 'AAAA');

      final status = await service.getPlaybackStatus();
      expect(status.isPlaying, isTrue);
      expect(status.positionMs, 500);
      expect(status.currentMessageId, 'm_1');
      expect(recordedCalls.map((c) => c.method), containsAll([
        'hasRecordPermission',
        'startRecording',
        'getRecordingAmplitude',
        'stopRecording',
        'getPlaybackStatus',
      ]));
    });
  });

  group('CommsRepository Family Chat Tests', () {
    test('fetchFamilyMessages fetches and sorts ascending by timestamp', () async {
      final mockClient = MockClient((request) async {
        expect(request.headers['X-Buddy-Token'], 'tok_123');
        expect(request.url.path, '/comms/messages');
        expect(request.url.queryParameters['limit'], '200');
        return http.Response(
          jsonEncode({
            'status': 'success',
            'messages': [
              {
                'id': 'm2',
                'sender': 'child',
                'type': 'text',
                'text': 'Coming!',
                'durationMs': 0,
                'waveform': [],
                'timestamp': 2000,
              },
              {
                'id': 'm1',
                'sender': 'parent',
                'type': 'text',
                'text': 'Dinner is ready',
                'durationMs': 0,
                'waveform': [],
                'timestamp': 1000,
              },
            ],
          }),
          200,
        );
      });

      final repo = CommsRepository(httpClient: mockClient);
      await repo.fetchFamilyMessages('tok_123', localIpAddress: '192.168.1.50');

      expect(repo.isFamilyChatConnected, isTrue);
      expect(repo.familyMessages.length, 2);
      expect(repo.familyMessages[0].id, 'm1');
      expect(repo.familyMessages[1].id, 'm2');
    });

    test('sendTextMessage posts message and confirms state', () async {
      final mockClient = MockClient((request) async {
        expect(request.method, 'POST');
        expect(request.url.path, '/comms/messages');
        expect(request.headers['X-Buddy-Token'], 'tok_123');
        final body = jsonDecode(request.body) as Map<String, dynamic>;
        expect(body['sender'], 'parent');
        expect(body['type'], 'text');
        expect(body['text'], 'Brush teeth!');
        return http.Response(
          jsonEncode({
            'status': 'success',
            'message': {
              'id': body['id'],
              'sender': 'parent',
              'type': 'text',
              'text': 'Brush teeth!',
              'durationMs': 0,
              'waveform': [],
              'timestamp': body['timestamp'],
            },
          }),
          200,
        );
      });

      final repo = CommsRepository(httpClient: mockClient);
      final ok = await repo.sendTextMessage(
        'tok_123',
        'Brush teeth!',
        localIpAddress: '192.168.1.50',
      );

      expect(ok, isTrue);
      expect(repo.familyMessages.length, 1);
      expect(repo.familyMessages.first.text, 'Brush teeth!');
      expect(repo.familyMessages.first.isSending, isFalse);
      expect(repo.familyMessages.first.localFailed, isFalse);
    });

    test('sendVoiceMessage posts audioBase64 and caches audio for playback', () async {
      final mockClient = MockClient((request) async {
        expect(request.method, 'POST');
        expect(request.url.path, '/comms/messages');
        final body = jsonDecode(request.body) as Map<String, dynamic>;
        expect(body['type'], 'voice');
        expect(body['audioBase64'], 'ZmFrZV9hdWRpbw==');
        expect(body['durationMs'], 3200);
        expect(body['waveform'], [20, 60, 90]);
        return http.Response(
          jsonEncode({
            'status': 'success',
            'message': {
              'id': body['id'],
              'sender': 'parent',
              'type': 'voice',
              'text': '',
              'durationMs': 3200,
              'waveform': [20, 60, 90],
              'timestamp': body['timestamp'],
            },
          }),
          200,
        );
      });

      final repo = CommsRepository(httpClient: mockClient);
      final ok = await repo.sendVoiceMessage(
        'tok_123',
        audioBase64: 'ZmFrZV9hdWRpbw==',
        durationMs: 3200,
        waveform: [20, 60, 90],
        localIpAddress: '192.168.1.50',
      );

      expect(ok, isTrue);
      expect(repo.familyMessages.length, 1);
      final sent = repo.familyMessages.first;
      expect(sent.isVoice, isTrue);
      expect(repo.getCachedVoiceAudio(sent.id), 'ZmFrZV9hdWRpbw==');
    });

    test('fetchVoiceAudioBase64 fetches once and serves subsequent calls from cache', () async {
      int fetchCount = 0;
      final mockClient = MockClient((request) async {
        fetchCount++;
        expect(request.url.path, '/comms/messages/audio');
        expect(request.url.queryParameters['id'], 'v_99');
        return http.Response(
          jsonEncode({
            'status': 'success',
            'id': 'v_99',
            'mimeType': 'audio/mp4',
            'audioBase64': 'Y2FjaGVkX2F1ZGlv',
          }),
          200,
        );
      });

      final repo = CommsRepository(httpClient: mockClient);
      final first = await repo.fetchVoiceAudioBase64(
        'tok_123',
        'v_99',
        localIpAddress: '192.168.1.50',
      );
      final second = await repo.fetchVoiceAudioBase64(
        'tok_123',
        'v_99',
        localIpAddress: '192.168.1.50',
      );

      expect(first, 'Y2FjaGVkX2F1ZGlv');
      expect(second, 'Y2FjaGVkX2F1ZGlv');
      expect(fetchCount, 1);
    });

    test('deleteFamilyMessage removes on 200 and returns false on 403', () async {
      final mockClient = MockClient((request) async {
        if (request.method == 'GET' && request.url.path == '/comms/messages') {
          return http.Response(
            jsonEncode({
              'status': 'success',
              'messages': [
                {
                  'id': 'p_1',
                  'sender': 'parent',
                  'type': 'text',
                  'text': 'Mine',
                  'durationMs': 0,
                  'waveform': [],
                  'timestamp': 1000,
                },
                {
                  'id': 'c_1',
                  'sender': 'child',
                  'type': 'text',
                  'text': 'Theirs',
                  'durationMs': 0,
                  'waveform': [],
                  'timestamp': 2000,
                },
              ],
            }),
            200,
          );
        }
        if (request.method == 'DELETE' && request.url.path == '/comms/messages') {
          expect(request.url.queryParameters['requester'], 'parent');
          if (request.url.queryParameters['id'] == 'p_1') {
            return http.Response(
              jsonEncode({'status': 'success', 'deletedId': 'p_1'}),
              200,
            );
          }
          return http.Response('Forbidden', 403);
        }
        return http.Response('Not Found', 404);
      });

      final repo = CommsRepository(httpClient: mockClient);
      await repo.fetchFamilyMessages('tok_123', localIpAddress: '192.168.1.50');
      expect(repo.familyMessages.length, 2);

      final deletedOwn = await repo.deleteFamilyMessage(
        'tok_123',
        'p_1',
        localIpAddress: '192.168.1.50',
      );
      expect(deletedOwn, isTrue);
      expect(repo.familyMessages.map((m) => m.id), ['c_1']);

      final deletedChild = await repo.deleteFamilyMessage(
        'tok_123',
        'c_1',
        localIpAddress: '192.168.1.50',
      );
      expect(deletedChild, isFalse);
      expect(repo.familyMessages.map((m) => m.id), ['c_1']);
    });
  });

  group('CommsScreen WhatsApp-Like Chat & Voice UI Tests', () {
    final device = PairedDevice(
      id: 'tab-1',
      name: 'Emma Tablet',
      token: 'tok_emma',
      localIpAddress: '192.168.1.120',
      port: 8085,
      lastSeen: DateTime.now(),
    );

    testWidgets('renders empty state when no messages exist', (tester) async {
      final mockClient = MockClient((request) async {
        return http.Response(
          jsonEncode({'status': 'success', 'messages': []}),
          200,
        );
      });
      final repo = CommsRepository(httpClient: mockClient);
      final fakeAudio = FakeWalkieTalkieAudioService();

      await tester.pumpWidget(
        MaterialApp(
          home: CommsScreen(
            device: device,
            localIpAddress: device.localIpAddress,
            repository: repo,
            audioService: fakeAudio,
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('Emma Tablet'), findsOneWidget);
      expect(find.text('No messages yet'), findsOneWidget);
      expect(find.byKey(const ValueKey('chat_text_input')), findsOneWidget);
      expect(find.byKey(const ValueKey('btn_record_voice')), findsOneWidget);
    });

    testWidgets('renders child & parent bubbles, sends text, and deletes own message only',
        (tester) async {
      final serverMessages = <Map<String, dynamic>>[
        {
          'id': 'c_1',
          'sender': 'child',
          'type': 'text',
          'text': 'Can I play 10 more mins?',
          'durationMs': 0,
          'waveform': <int>[],
          'timestamp': 1731664000000,
        },
        {
          'id': 'p_1',
          'sender': 'parent',
          'type': 'text',
          'text': 'After homework!',
          'durationMs': 0,
          'waveform': <int>[],
          'timestamp': 1731664060000,
        },
      ];

      final mockClient = MockClient((request) async {
        if (request.method == 'GET' && request.url.path == '/comms/messages') {
          return http.Response(
            jsonEncode({'status': 'success', 'messages': serverMessages}),
            200,
          );
        }
        if (request.method == 'POST' && request.url.path == '/comms/messages') {
          final body = jsonDecode(request.body) as Map<String, dynamic>;
          final created = {
            'id': body['id'],
            'sender': 'parent',
            'type': body['type'],
            'text': body['text'],
            'durationMs': body['durationMs'] ?? 0,
            'waveform': body['waveform'] ?? <int>[],
            'timestamp': body['timestamp'],
          };
          serverMessages.add(created);
          return http.Response(
            jsonEncode({'status': 'success', 'message': created}),
            200,
          );
        }
        if (request.method == 'DELETE' && request.url.path == '/comms/messages') {
          final id = request.url.queryParameters['id'];
          serverMessages.removeWhere((m) => m['id'] == id);
          return http.Response(
            jsonEncode({'status': 'success', 'deletedId': id}),
            200,
          );
        }
        return http.Response('Not Found', 404);
      });

      final repo = CommsRepository(httpClient: mockClient);
      final fakeAudio = FakeWalkieTalkieAudioService();

      await tester.pumpWidget(
        MaterialApp(
          home: CommsScreen(
            device: device,
            localIpAddress: device.localIpAddress,
            repository: repo,
            audioService: fakeAudio,
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('Can I play 10 more mins?'), findsOneWidget);
      expect(find.text('After homework!'), findsOneWidget);

      // Delete icon appears for parent message, not for child message
      expect(find.byKey(const ValueKey('delete_msg_p_1')), findsOneWidget);
      expect(find.byKey(const ValueKey('delete_msg_c_1')), findsNothing);

      // Type and send a text message
      await tester.enterText(
        find.byKey(const ValueKey('chat_text_input')),
        'Dinner at 6!',
      );
      await tester.pump();
      expect(find.byKey(const ValueKey('btn_send_text')), findsOneWidget);

      await tester.tap(find.byKey(const ValueKey('btn_send_text')));
      await tester.pumpAndSettle();

      expect(find.text('Dinner at 6!'), findsOneWidget);

      // Delete parent message p_1 via confirmation dialog
      await tester.tap(find.byKey(const ValueKey('delete_msg_p_1')));
      await tester.pumpAndSettle();
      expect(find.text('Delete message?'), findsOneWidget);

      await tester.tap(find.byKey(const ValueKey('btn_confirm_delete_message')));
      await tester.pumpAndSettle();

      expect(find.text('After homework!'), findsNothing);
      expect(find.text('Can I play 10 more mins?'), findsOneWidget);
    });

    testWidgets('records, sends, and plays/pauses a voice message', (tester) async {
      final serverMessages = <Map<String, dynamic>>[
        {
          'id': 'v_child',
          'sender': 'child',
          'type': 'voice',
          'text': '',
          'durationMs': 3100,
          'waveform': [15, 45, 80, 60, 30],
          'timestamp': 1731664000000,
        },
      ];

      final mockClient = MockClient((request) async {
        if (request.method == 'GET' && request.url.path == '/comms/messages') {
          return http.Response(
            jsonEncode({'status': 'success', 'messages': serverMessages}),
            200,
          );
        }
        if (request.method == 'GET' && request.url.path == '/comms/messages/audio') {
          return http.Response(
            jsonEncode({
              'status': 'success',
              'id': 'v_child',
              'mimeType': 'audio/mp4',
              'audioBase64': 'Y2hpbGRfYXVkaW8=',
            }),
            200,
          );
        }
        if (request.method == 'POST' && request.url.path == '/comms/messages') {
          final body = jsonDecode(request.body) as Map<String, dynamic>;
          final created = {
            'id': body['id'],
            'sender': 'parent',
            'type': 'voice',
            'text': '',
            'durationMs': body['durationMs'],
            'waveform': body['waveform'],
            'timestamp': body['timestamp'],
          };
          serverMessages.add(created);
          return http.Response(
            jsonEncode({'status': 'success', 'message': created}),
            200,
          );
        }
        return http.Response('Not Found', 404);
      });

      final repo = CommsRepository(httpClient: mockClient);
      final fakeAudio = FakeWalkieTalkieAudioService();

      await tester.pumpWidget(
        MaterialApp(
          home: CommsScreen(
            device: device,
            localIpAddress: device.localIpAddress,
            repository: repo,
            audioService: fakeAudio,
          ),
        ),
      );
      await tester.pumpAndSettle();

      // Play child voice message
      await tester.tap(find.byKey(const ValueKey('voice_play_v_child')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(fakeAudio.calls, contains('playAudio:v_child'));

      // Pause child voice message
      await tester.tap(find.byKey(const ValueKey('voice_play_v_child')));
      await tester.pump();
      expect(fakeAudio.calls, contains('pauseAudio'));

      // Start recording voice message
      await tester.tap(find.byKey(const ValueKey('btn_record_voice')));
      await tester.pump();
      expect(find.byKey(const ValueKey('recording_bar')), findsOneWidget);
      expect(fakeAudio.calls, contains('startRecording'));

      // Allow amplitude timer to tick once
      await tester.pump(const Duration(milliseconds: 150));

      // Send voice message
      await tester.tap(find.byKey(const ValueKey('btn_send_voice')));
      await tester.pump();
      await tester.pumpAndSettle();

      expect(fakeAudio.calls, contains('stopRecording'));
      expect(repo.familyMessages.length, 2);
      expect(repo.familyMessages.last.isVoice, isTrue);
      expect(repo.familyMessages.last.isFromParent, isTrue);
    });

    testWidgets('shows snackbar when microphone permission is denied', (tester) async {
      final mockClient = MockClient((request) async {
        return http.Response(
          jsonEncode({'status': 'success', 'messages': []}),
          200,
        );
      });
      final repo = CommsRepository(httpClient: mockClient);
      final fakeAudio = FakeWalkieTalkieAudioService(
        permissionGranted: false,
        requestPermissionResult: false,
      );

      await tester.pumpWidget(
        MaterialApp(
          home: CommsScreen(
            device: device,
            localIpAddress: device.localIpAddress,
            repository: repo,
            audioService: fakeAudio,
          ),
        ),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('btn_record_voice')));
      await tester.pumpAndSettle();

      expect(
        find.text('Microphone permission is required to record voice messages.'),
        findsOneWidget,
      );
      expect(find.byKey(const ValueKey('recording_bar')), findsNothing);
    });
  });

  group('VolumeControlScreen Navigation Tests', () {
    testWidgets('AppBar Devices button navigates to DeviceListScreen and Walkie-Talkie quick action navigates to CommsScreen',
        (tester) async {
      final device = PairedDevice(
        id: 'tab-nav',
        name: 'Leo Tablet',
        token: 'tok_leo',
        localIpAddress: '192.168.1.99',
        port: 8085,
        lastSeen: DateTime.now(),
      );

      final volMockClient = MockClient((request) async {
        return http.Response(
          jsonEncode({
            'mediaVolume': 5,
            'ringtoneVolume': 5,
            'alarmVolume': 5,
            'maxMediaVolume': 15,
            'maxRingtoneVolume': 15,
            'maxAlarmVolume': 15,
            'isMuted': false,
            'isMusicActive': false,
          }),
          200,
        );
      });

      final volRepo = VolumeRepository(httpClient: volMockClient);
      volRepo.localIpAddress = device.localIpAddress;

      await tester.pumpWidget(
        ChangeNotifierProvider<VolumeRepository>.value(
          value: volRepo,
          child: MaterialApp(
            home: VolumeControlScreen(device: device),
          ),
        ),
      );
      await tester.pumpAndSettle();

      // Verify Devices AppBar button exists and opens DeviceListScreen
      final devicesBtn = find.byKey(const ValueKey('btn_devices_list'));
      expect(devicesBtn, findsOneWidget);
      await tester.tap(devicesBtn);
      await tester.pumpAndSettle();
      expect(find.byType(DeviceListScreen), findsOneWidget);

      // Navigate back to VolumeControlScreen
      await tester.pageBack();
      await tester.pumpAndSettle();
      expect(find.byType(VolumeControlScreen), findsOneWidget);

      // Scroll down to Walkie-Talkie quick action card and tap it
      final walkieCard = find.byKey(const ValueKey('action_walkie_talkie_button'));
      await tester.ensureVisible(walkieCard);
      await tester.pumpAndSettle();
      expect(walkieCard, findsOneWidget);

      await tester.tap(walkieCard);
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      expect(find.byType(CommsScreen), findsOneWidget);

      volRepo.stopPolling();
    });
  });

  group('EN & DE Localization Parity for Family Chat & Navigation', () {
    test('all new chat and navigation strings are distinct and non-empty in EN and DE', () {
      final en = AppStrings.getStrings('en');
      final de = AppStrings.getStrings('de');

      expect(en.devicesTitle, 'Devices');
      expect(de.devicesTitle, 'Geräte');
      expect(en.quickActionWalkieTalkie, 'Walkie-Talkie');
      expect(de.quickActionWalkieTalkie, 'Walkie-Talkie');
      expect(en.chatInputHint, isNotEmpty);
      expect(de.chatInputHint, isNot(equals(en.chatInputHint)));
      expect(en.recordingLabel, isNotEmpty);
      expect(de.recordingLabel, isNot(equals(en.recordingLabel)));
      expect(en.tapMicToRecord, isNotEmpty);
      expect(de.tapMicToRecord, isNot(equals(en.tapMicToRecord)));
      expect(en.deleteMessageTitle, isNotEmpty);
      expect(de.deleteMessageTitle, isNot(equals(en.deleteMessageTitle)));
      expect(en.deleteMessageConfirm, isNotEmpty);
      expect(de.deleteMessageConfirm, isNot(equals(en.deleteMessageConfirm)));
      expect(en.messageDeleted, isNotEmpty);
      expect(de.messageDeleted, isNot(equals(en.messageDeleted)));
      expect(en.voiceMessageLabel, isNotEmpty);
      expect(de.voiceMessageLabel, isNot(equals(en.voiceMessageLabel)));
      expect(en.noFamilyMessagesTitle, isNotEmpty);
      expect(de.noFamilyMessagesTitle, isNot(equals(en.noFamilyMessagesTitle)));
      expect(en.noFamilyMessagesSubtitle, isNotEmpty);
      expect(de.noFamilyMessagesSubtitle, isNot(equals(en.noFamilyMessagesSubtitle)));
      expect(en.micPermissionRequired, isNotEmpty);
      expect(de.micPermissionRequired, isNot(equals(en.micPermissionRequired)));
      expect(en.recordingTooShort, isNotEmpty);
      expect(de.recordingTooShort, isNot(equals(en.recordingTooShort)));
      expect(en.sendFailed, isNotEmpty);
      expect(de.sendFailed, isNot(equals(en.sendFailed)));
      expect(en.deleteFailed, isNotEmpty);
      expect(de.deleteFailed, isNot(equals(en.deleteFailed)));
    });
  });
}
