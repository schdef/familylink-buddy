import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:provider/provider.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:parent_app/comms/chat_notification_service.dart';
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
    ChatNotificationService.instance.resetForTesting();
  });

  tearDown(() {
    AppStrings.manualLocale = null;
    ChatNotificationService.instance.resetForTesting();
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
      expect(msg.isEdited, isFalse);
      expect(msg.reactions, isEmpty);
    });

    test('parses editedAt, isEdited, reactions map & JSON string, copyWith, equality', () {
      final msg = FamilyMessage.fromJson({
        'id': 'm3',
        'sender': 'parent',
        'type': 'text',
        'text': 'Edited hello',
        'timestamp': 1731664200000,
        'editedAt': 1731664250000,
        'reactions': {'child': '❤️', 'parent': '👍'},
      });

      expect(msg.isEdited, isTrue);
      expect(msg.editedAt, 1731664250000);
      expect(msg.reactions, {'child': '❤️', 'parent': '👍'});

      final roundTrip = FamilyMessage.fromJson(msg.toJson());
      expect(roundTrip, equals(msg));
      expect(roundTrip.hashCode, equals(msg.hashCode));

      final fromReactionsJson = FamilyMessage.fromJson({
        'id': 'm4',
        'sender': 'child',
        'type': 'text',
        'text': 'Hi',
        'timestamp': 1731664300000,
        'reactionsJson': '{"child":"😂"}',
      });
      expect(fromReactionsJson.reactions, {'child': '😂'});
      expect(fromReactionsJson.isEdited, isFalse);

      final cleared = msg.copyWith(clearEditedAt: true, reactions: const {});
      expect(cleared.isEdited, isFalse);
      expect(cleared.reactions, isEmpty);
      expect(cleared, isNot(equals(msg)));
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

      final repo = CommsRepository(httpClient: mockClient, nowMs: () => 5000);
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

      final repo = CommsRepository(httpClient: mockClient, nowMs: () => 5000);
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

    test('fetchFamilyMessages parses unreadCount, editFamilyMessage, toggleReaction, and markMessagesRead', () async {
      final serverMessages = <Map<String, dynamic>>[
        {
          'id': 'p_1',
          'sender': 'parent',
          'type': 'text',
          'text': 'Original text',
          'durationMs': 0,
          'waveform': <int>[],
          'timestamp': 1000,
          'editedAt': null,
          'reactions': <String, String>{},
        },
        {
          'id': 'c_1',
          'sender': 'child',
          'type': 'text',
          'text': 'Child msg',
          'durationMs': 0,
          'waveform': <int>[],
          'timestamp': 2000,
          'reactions': <String, String>{},
        },
      ];
      int serverUnread = 3;

      final mockClient = MockClient((request) async {
        if (request.method == 'GET' && request.url.path == '/comms/messages') {
          expect(request.url.queryParameters['viewer'], 'parent');
          return http.Response(
            jsonEncode({
              'status': 'success',
              'unreadCount': serverUnread,
              'messages': serverMessages,
            }),
            200,
          );
        }
        if (request.method == 'POST' && request.url.path == '/comms/messages/edit') {
          final body = jsonDecode(request.body) as Map<String, dynamic>;
          expect(body['requester'], 'parent');
          if (body['id'] != 'p_1') {
            return http.Response('Forbidden', 403);
          }
          serverMessages[0]['text'] = body['text'];
          serverMessages[0]['editedAt'] = 3000;
          return http.Response(
            jsonEncode({'status': 'success', 'message': serverMessages[0]}),
            200,
          );
        }
        if (request.method == 'POST' && request.url.path == '/comms/messages/react') {
          final body = jsonDecode(request.body) as Map<String, dynamic>;
          expect(body['reactor'], 'parent');
          final target = serverMessages.firstWhere((m) => m['id'] == body['id']);
          final reactions = Map<String, String>.from(target['reactions'] as Map);
          final emoji = body['emoji'] as String;
          if (reactions['parent'] == emoji) {
            reactions.remove('parent');
          } else {
            reactions['parent'] = emoji;
          }
          target['reactions'] = reactions;
          return http.Response(
            jsonEncode({'status': 'success', 'message': target}),
            200,
            headers: {'content-type': 'application/json; charset=utf-8'},
          );
        }
        if (request.method == 'POST' && request.url.path == '/comms/messages/read') {
          final body = jsonDecode(request.body) as Map<String, dynamic>;
          expect(body['viewer'], 'parent');
          serverUnread = 0;
          return http.Response(jsonEncode({'status': 'success'}), 200);
        }
        return http.Response('Not Found', 404);
      });

      final repo = CommsRepository(httpClient: mockClient, nowMs: () => 5000);
      await repo.fetchFamilyMessages('tok_123', localIpAddress: '192.168.1.50');
      expect(repo.unreadCount, 3);

      final editOk = await repo.editFamilyMessage(
        'tok_123',
        'p_1',
        'Updated text',
        localIpAddress: '192.168.1.50',
      );
      expect(editOk, isTrue);
      expect(repo.familyMessages.first.text, 'Updated text');
      expect(repo.familyMessages.first.isEdited, isTrue);

      final editForbidden = await repo.editFamilyMessage(
        'tok_123',
        'c_1',
        'Hack',
        localIpAddress: '192.168.1.50',
      );
      expect(editForbidden, isFalse);

      final reactAdd = await repo.toggleReaction(
        'tok_123',
        'c_1',
        '❤️',
        localIpAddress: '192.168.1.50',
      );
      expect(reactAdd, isTrue);
      expect(repo.familyMessages.last.reactions['parent'], '❤️');

      final reactToggleOff = await repo.toggleReaction(
        'tok_123',
        'c_1',
        '❤️',
        localIpAddress: '192.168.1.50',
      );
      expect(reactToggleOff, isTrue);
      expect(repo.familyMessages.last.reactions, isEmpty);

      final readOk = await repo.markMessagesRead(
        'tok_123',
        timestamp: 2000,
        localIpAddress: '192.168.1.50',
      );
      expect(readOk, isTrue);
      expect(repo.unreadCount, 0);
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

      final repo = CommsRepository(
        httpClient: mockClient,
        nowMs: () => 1731664100000,
      );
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

      final repo = CommsRepository(
        httpClient: mockClient,
        nowMs: () => 1731664100000,
      );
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

    testWidgets('edits own text message, toggles emoji reactions, and tracks active chat', (tester) async {
      bool markedRead = false;
      final serverMessages = <Map<String, dynamic>>[
        {
          'id': 'c_1',
          'sender': 'child',
          'type': 'text',
          'text': 'Can I have dessert?',
          'durationMs': 0,
          'waveform': <int>[],
          'timestamp': 1731664000000,
          'reactions': <String, String>{},
        },
        {
          'id': 'p_1',
          'sender': 'parent',
          'type': 'text',
          'text': 'Clean room first',
          'durationMs': 0,
          'waveform': <int>[],
          'timestamp': 1731664060000,
          'reactions': <String, String>{},
        },
      ];

      final mockClient = MockClient((request) async {
        if (request.method == 'GET' && request.url.path == '/comms/messages') {
          return http.Response(
            jsonEncode({
              'status': 'success',
              'unreadCount': markedRead ? 0 : 1,
              'messages': serverMessages,
            }),
            200,
          );
        }
        if (request.method == 'POST' && request.url.path == '/comms/messages/read') {
          markedRead = true;
          return http.Response(jsonEncode({'status': 'success'}), 200);
        }
        if (request.method == 'POST' && request.url.path == '/comms/messages/edit') {
          final body = jsonDecode(request.body) as Map<String, dynamic>;
          serverMessages[1]['text'] = body['text'];
          serverMessages[1]['editedAt'] = 1731664120000;
          return http.Response(
            jsonEncode({'status': 'success', 'message': serverMessages[1]}),
            200,
          );
        }
        if (request.method == 'POST' && request.url.path == '/comms/messages/react') {
          final body = jsonDecode(request.body) as Map<String, dynamic>;
          final target = serverMessages.firstWhere((m) => m['id'] == body['id']);
          final reactions = Map<String, String>.from(target['reactions'] as Map);
          final emoji = body['emoji'] as String;
          if (reactions['parent'] == emoji) {
            reactions.remove('parent');
          } else {
            reactions['parent'] = emoji;
          }
          target['reactions'] = reactions;
          return http.Response(
            jsonEncode({'status': 'success', 'message': target}),
            200,
            headers: {'content-type': 'application/json; charset=utf-8'},
          );
        }
        return http.Response('Not Found', 404);
      });

      final repo = CommsRepository(
        httpClient: mockClient,
        nowMs: () => 1731664200000,
      );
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

      expect(ChatNotificationService.instance.activeChatDeviceId, device.id);
      expect(markedRead, isTrue);

      // Tap child message -> action sheet has emoji reactions, no edit/delete
      await tester.tap(find.byKey(const ValueKey('msg_bubble_c_1')));
      await tester.pumpAndSettle();
      expect(find.byKey(const ValueKey('react_emoji_c_1_❤️')), findsOneWidget);
      expect(find.byKey(const ValueKey('action_edit_msg_c_1')), findsNothing);
      expect(find.byKey(const ValueKey('action_delete_msg_c_1')), findsNothing);

      // Add ❤️ reaction on child message
      await tester.tap(find.byKey(const ValueKey('react_emoji_c_1_❤️')));
      await tester.pumpAndSettle();
      expect(find.byKey(const ValueKey('reaction_pill_c_1_❤️')), findsOneWidget);

      // Tap reaction pill to toggle it off
      await tester.tap(find.byKey(const ValueKey('reaction_pill_c_1_❤️')));
      await tester.pumpAndSettle();
      expect(find.byKey(const ValueKey('reaction_pill_c_1_❤️')), findsNothing);

      // Tap own parent message -> action sheet has Edit & Delete
      await tester.tap(find.byKey(const ValueKey('msg_bubble_p_1')));
      await tester.pumpAndSettle();
      expect(find.byKey(const ValueKey('action_edit_msg_p_1')), findsOneWidget);
      expect(find.byKey(const ValueKey('action_delete_msg_p_1')), findsOneWidget);

      await tester.tap(find.byKey(const ValueKey('action_edit_msg_p_1')));
      await tester.pumpAndSettle();
      expect(find.byKey(const ValueKey('editing_banner')), findsOneWidget);

      await tester.enterText(
        find.byKey(const ValueKey('chat_text_input')),
        'Clean room & brush teeth!',
      );
      await tester.pump();
      await tester.tap(find.byKey(const ValueKey('btn_send_text')));
      await tester.pumpAndSettle();

      expect(find.byKey(const ValueKey('editing_banner')), findsNothing);
      expect(find.text('Clean room & brush teeth!'), findsOneWidget);
      expect(find.byKey(const ValueKey('edited_label_p_1')), findsOneWidget);

      // Unmount CommsScreen -> clears activeChatDeviceId
      await tester.pumpWidget(const SizedBox.shrink());
      await tester.pump();
      expect(ChatNotificationService.instance.activeChatDeviceId, isNull);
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

      // Switch to Overview tab, scroll down to Walkie-Talkie quick action card and tap it
      await tester.ensureVisible(find.byKey(const ValueKey('dashboard_tab_overview')));
      await tester.tap(find.byKey(const ValueKey('dashboard_tab_overview')));
      await tester.pumpAndSettle();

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

    testWidgets('displays unread chat badge from volume_report and opens CommsScreen on deep-link',
        (tester) async {
      const notifChannel = MethodChannel(ChatNotificationService.channelName);
      ChatNotificationService.instance.enableChannelForTesting = true;
      String? pendingDeviceId = 'tab-badge';
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(notifChannel, (call) async {
        if (call.method == 'consumePendingOpenChatDeviceId') {
          final out = pendingDeviceId;
          pendingDeviceId = null;
          return out;
        }
        if (call.method == 'requestNotificationPermission') {
          return true;
        }
        return true;
      });
      addTearDown(() {
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .setMockMethodCallHandler(notifChannel, null);
      });

      final device = PairedDevice(
        id: 'tab-badge',
        name: 'Maya Tablet',
        token: 'tok_maya',
        localIpAddress: '192.168.1.77',
        port: 8085,
        lastSeen: DateTime.now(),
      );

      final mockClient = MockClient((request) async {
        if (request.url.path == '/volume_report') {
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
              'unreadChatCount': 4,
              'latestChildChatId': 'c_99',
              'latestChildChatType': 'text',
              'latestChildChatText': 'Mom!',
              'latestChildChatTimestamp': 1731665000000,
              'latestChildChatDurationMs': 0,
            }),
            200,
          );
        }
        if (request.url.path == '/comms/messages') {
          return http.Response(
            jsonEncode({'status': 'success', 'unreadCount': 0, 'messages': []}),
            200,
          );
        }
        return http.Response(jsonEncode({'status': 'success'}), 200);
      });

      final volRepo = VolumeRepository(httpClient: mockClient);
      volRepo.localIpAddress = device.localIpAddress;

      await http.runWithClient(() async {
        await tester.pumpWidget(
          ChangeNotifierProvider<VolumeRepository>.value(
            value: volRepo,
            child: MaterialApp(
              home: VolumeControlScreen(device: device),
            ),
          ),
        );
        await tester.pumpAndSettle();

        // Pending deep-link opened CommsScreen directly
        expect(find.byType(CommsScreen), findsOneWidget);

        // Navigate back to VolumeControlScreen
        await tester.pageBack();
        await tester.pumpAndSettle();
        expect(find.byType(VolumeControlScreen), findsOneWidget);

        // Badge shows 4 from volume_report
        expect(find.byKey(const ValueKey('chat_unread_badge')), findsOneWidget);
        expect(find.text('4'), findsOneWidget);

        volRepo.stopPolling();
        await tester.pumpWidget(const SizedBox.shrink());
        await tester.pump();
      }, () => mockClient);
    });

    testWidgets('DeviceListScreen parses unreadChatCount from /status and renders unread badge on Chat button',
        (tester) async {
      final device = PairedDevice(
        id: 'tab-list-1',
        name: 'Noah Tablet',
        token: 'tok_noah',
        localIpAddress: '192.168.1.88',
        port: 8085,
        lastSeen: DateTime.now(),
      );
      SharedPreferences.setMockInitialValues({
        'paired_devices_list': jsonEncode([device.toJson()]),
      });

      final mockClient = MockClient((request) async {
        if (request.url.path == '/status') {
          return http.Response(
            jsonEncode({
              'status': 'online',
              'deviceName': 'Noah Tablet',
              'unreadChatCount': 2,
            }),
            200,
          );
        }
        return http.Response(jsonEncode({'status': 'success'}), 200);
      });

      final repo = PairingRepository(httpClient: mockClient);

      await tester.pumpWidget(
        MaterialApp(
          home: DeviceListScreen(
            repository: repo,
            autoRediscover: false,
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('Chat 💬'), findsOneWidget);
      expect(
        find.byKey(const ValueKey('device_chat_unread_badge_tab-list-1')),
        findsOneWidget,
      );
      expect(find.text('2'), findsOneWidget);
    });
  });

  group('ChatNotificationService Unit Tests', () {
    test('handles MissingPluginException gracefully', () async {
      final service = ChatNotificationService(
        channel: const MethodChannel('com.familylink.buddy.parent/notif_missing'),
      );
      expect(await service.requestNotificationPermission(), isFalse);
      expect(
        await service.showIncomingChatNotification(
          deviceId: 'd1',
          deviceName: 'Tab',
          messageId: 'm1',
          senderLabel: 'New message',
          bodyText: 'Hi',
        ),
        isFalse,
      );
      await service.cancelChatNotifications(deviceId: 'd1');
      expect(await service.consumePendingOpenChatDeviceId(), isNull);
    });

    test('suppresses when activeChatDeviceId matches, deduplicates by messageId/timestamp, and emits onOpenChat',
        () async {
      const channel = MethodChannel('com.familylink.buddy.parent/notif_unit');
      final calls = <MethodCall>[];

      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        calls.add(call);
        if (call.method == 'requestNotificationPermission') return true;
        if (call.method == 'showIncomingChatNotification') return true;
        if (call.method == 'consumePendingOpenChatDeviceId') return 'tab-42';
        return true;
      });
      addTearDown(() {
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .setMockMethodCallHandler(channel, null);
      });

      final service = ChatNotificationService(channel: channel);
      await service.initialize();

      expect(await service.requestNotificationPermission(), isTrue);

      // Suppressed when chat is open
      service.setActiveChatDevice('tab-1');
      expect(
        await service.maybeNotifyFromReport(
          deviceId: 'tab-1',
          deviceName: 'Emma',
          unreadCount: 1,
          latestMessageId: 'msg-1',
          latestMessageType: 'text',
          latestMessageText: 'Hello!',
          latestTimestamp: 1000,
        ),
        isFalse,
      );

      // Allowed when chat is not open
      service.setActiveChatDevice(null);
      expect(
        await service.maybeNotifyFromReport(
          deviceId: 'tab-1',
          deviceName: 'Emma',
          unreadCount: 1,
          latestMessageId: 'msg-1',
          latestMessageType: 'text',
          latestMessageText: 'Hello!',
          latestTimestamp: 1000,
        ),
        isTrue,
      );

      // Deduplicated for same messageId
      expect(
        await service.maybeNotifyFromReport(
          deviceId: 'tab-1',
          deviceName: 'Emma',
          unreadCount: 2,
          latestMessageId: 'msg-1',
          latestMessageType: 'text',
          latestMessageText: 'Hello!',
          latestTimestamp: 1000,
        ),
        isFalse,
      );

      // Emits onOpenChat callback from native
      final openedIds = <String>[];
      final sub = service.onOpenChatDeviceStream.listen(openedIds.add);
      final codec = const StandardMethodCodec();
      await TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .handlePlatformMessage(
        channel.name,
        codec.encodeMethodCall(const MethodCall('onOpenChat', 'tab-1')),
        (_) {},
      );
      await Future<void>.delayed(Duration.zero);
      expect(openedIds, ['tab-1']);
      await sub.cancel();

      expect(await service.consumePendingOpenChatDeviceId(), 'tab-42');
      expect(
        calls.where((c) => c.method == 'showIncomingChatNotification').length,
        1,
      );

      // Background monitoring sync, toggle, and persistent dedup markMessageNotified
      await service.syncMonitoredDevices([
        PairedDevice(
          id: 'tab-1',
          name: 'Emma',
          token: 'tok-1',
          localIpAddress: '192.168.1.55',
          lastSeen: DateTime.now(),
        ),
      ]);
      expect(calls.where((c) => c.method == 'syncMonitoredDevices').length, 1);

      await service.setBackgroundMonitoringEnabled(false);
      expect(await service.isBackgroundMonitoringEnabled(), isTrue);
      expect(
        calls.where((c) => c.method == 'setBackgroundMonitoringEnabled').length,
        1,
      );

      await service.markMessageNotified(
        deviceId: 'tab-2',
        messageId: 'msg-99',
        timestamp: 5000,
      );
      expect(calls.where((c) => c.method == 'markMessageNotified').length, 1);
      expect(service.lastNotifiedMessageIdByDevice['tab-2'], 'msg-99');
      expect(service.lastNotifiedTimestampByDevice['tab-2'], 5000);
    });

    testWidgets('notification tap pushes CommsScreen once when DeviceListScreen and VolumeControlScreen are stacked',
        (tester) async {
      const notifChannel = MethodChannel(ChatNotificationService.channelName);
      ChatNotificationService.instance.resetForTesting();
      ChatNotificationService.instance.enableChannelForTesting = true;
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(notifChannel, (call) async {
        if (call.method == 'consumePendingOpenChatDeviceId') return null;
        return true;
      });
      addTearDown(() {
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .setMockMethodCallHandler(notifChannel, null);
        ChatNotificationService.instance.resetForTesting();
      });

      final device = PairedDevice(
        id: 'tab-dup',
        name: 'Emma Tab',
        token: 'tok-dup',
        localIpAddress: '192.168.1.88',
        lastSeen: DateTime.now(),
      );
      SharedPreferences.setMockInitialValues({
        'paired_devices_list': jsonEncode([device.toJson()]),
      });

      final mockClient = MockClient((req) async {
        if (req.url.path == '/comms/messages') {
          return http.Response(
            jsonEncode({'status': 'success', 'unreadCount': 0, 'messages': []}),
            200,
          );
        }
        return http.Response(jsonEncode({'status': 'success'}), 200);
      });

      final volRepo = VolumeRepository(httpClient: mockClient);
      volRepo.localIpAddress = device.localIpAddress;

      await http.runWithClient(() async {
        await tester.pumpWidget(
          ChangeNotifierProvider<VolumeRepository>.value(
            value: volRepo,
            child: MaterialApp(
              home: const DeviceListScreen(autoRediscover: false),
            ),
          ),
        );
        await tester.pumpAndSettle();

        // Push VolumeControlScreen on top of DeviceListScreen (so both listen to stream)
        await tester.tap(find.text('Emma Tab'));
        await tester.pumpAndSettle();
        expect(find.byType(VolumeControlScreen), findsOneWidget);

        // Simulate native notification tap -> onOpenChat
        const codec = StandardMethodCodec();
        await TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .handlePlatformMessage(
          notifChannel.name,
          codec.encodeMethodCall(const MethodCall('onOpenChat', 'tab-dup')),
          (_) {},
        );
        await tester.pumpAndSettle();

        // CommsScreen opened once, and popping once returns directly to VolumeControlScreen!
        expect(find.byType(CommsScreen), findsOneWidget);
        await tester.pageBack();
        await tester.pumpAndSettle();
        expect(find.byType(CommsScreen), findsNothing);
        expect(find.byType(VolumeControlScreen), findsOneWidget);

        volRepo.stopPolling();
        await tester.pumpWidget(const SizedBox.shrink());
        await tester.pump();
      }, () => mockClient);
    });
  });

  group('EN & DE Localization Parity for Family Chat & Navigation', () {
    test('all new chat and navigation strings are distinct and non-empty in EN and DE', () {
      final en = AppStrings.getStrings('en');
      final de = AppStrings.getStrings('de');

      expect(en.devicesTitle, 'Devices');
      expect(de.devicesTitle, 'Geräte');
      expect(en.quickActionWalkieTalkie, 'Chat');
      expect(de.quickActionWalkieTalkie, 'Chat');
      expect(en.commsButton, 'Chat 💬');
      expect(de.commsButton, 'Chat 💬');
      expect(en.walkieTalkieTitle, 'Chat');
      expect(de.walkieTalkieTitle, 'Chat');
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
      expect(en.editMessage, isNotEmpty);
      expect(de.editMessage, isNot(equals(en.editMessage)));
      expect(en.editedLabel, 'edited');
      expect(de.editedLabel, 'bearbeitet');
      expect(en.reactToMessage, isNotEmpty);
      expect(de.reactToMessage, isNot(equals(en.reactToMessage)));
      expect(en.editFailed, isNotEmpty);
      expect(de.editFailed, isNot(equals(en.editFailed)));
      expect(en.reactFailed, isNotEmpty);
      expect(de.reactFailed, isNot(equals(en.reactFailed)));
      expect(en.unreadMessagesBadge(2), isNotEmpty);
      expect(de.unreadMessagesBadge(2), isNot(equals(en.unreadMessagesBadge(2))));
      expect(en.newChatMessageFrom('Emma'), isNotEmpty);
      expect(de.newChatMessageFrom('Emma'), isNot(equals(en.newChatMessageFrom('Emma'))));
      expect(en.newVoiceMessageNotification, isNotEmpty);
      expect(de.newVoiceMessageNotification, isNot(equals(en.newVoiceMessageNotification)));
      expect(en.chatReceiptSent, 'Sent');
      expect(de.chatReceiptSent, 'Gesendet');
      expect(en.chatReceiptDelivered, 'Delivered');
      expect(de.chatReceiptDelivered, 'Zugestellt');
      expect(en.chatReceiptRead, 'Read');
      expect(de.chatReceiptRead, 'Gelesen');
    });
  });

  group('WhatsApp-Style Receipts & Foreground Chime Tests', () {
    final device = PairedDevice(
      id: 'tab-rcpt',
      name: 'Emma Tablet',
      token: 'tok_rcpt',
      localIpAddress: '192.168.1.121',
      port: 8085,
      lastSeen: DateTime.now(),
    );

    test('CommsRepository receiptStatusFor covers sending, failed, sent, delivered, read, and legacy fallback', () async {
      Map<String, dynamic> getPayload = {
        'status': 'success',
        'messages': [
          {'id': 'p_old', 'sender': 'parent', 'type': 'text', 'text': 'Old', 'timestamp': 1000},
          {'id': 'p_mid', 'sender': 'parent', 'type': 'text', 'text': 'Mid', 'timestamp': 2000},
          {'id': 'p_new', 'sender': 'parent', 'type': 'text', 'text': 'New', 'timestamp': 3000},
        ],
        'parentLastReadTs': 500,
        'parentLastDeliveredTs': 1500,
        'childLastReadTs': 1000,
        'childLastDeliveredTs': 2000,
      };

      final mockClient = MockClient((req) async {
        if (req.method == 'GET' && req.url.path == '/comms/messages') {
          return http.Response(jsonEncode(getPayload), 200);
        }
        if (req.method == 'POST' && req.url.path == '/comms/messages') {
          final body = jsonDecode(req.body) as Map<String, dynamic>;
          final ts = body['timestamp'] as int;
          return http.Response(
            jsonEncode({
              'status': 'success',
              'childLastDeliveredTs': ts,
              'childLastReadTs': 1000,
              'message': {
                'id': body['id'],
                'sender': 'parent',
                'type': body['type'],
                'text': body['text'],
                'durationMs': body['durationMs'] ?? 0,
                'waveform': body['waveform'] ?? <int>[],
                'timestamp': ts,
              },
            }),
            200,
          );
        }
        if (req.method == 'POST' && req.url.path == '/comms/messages/delivered') {
          final body = jsonDecode(req.body) as Map<String, dynamic>;
          expect(body['viewer'], 'parent');
          return http.Response(
            jsonEncode({
              'status': 'success',
              'viewer': 'parent',
              'lastDeliveredTs': 4000,
              'lastReadTs': 500,
            }),
            200,
          );
        }
        return http.Response('Not Found', 404);
      });

      final repo = CommsRepository(httpClient: mockClient, nowMs: () => 5000);
      await repo.fetchFamilyMessages('tok_rcpt', localIpAddress: '192.168.1.121', deviceId: 'tab-rcpt');

      expect(repo.parentLastReadTs, 500);
      expect(repo.parentLastDeliveredTs, 1500);
      expect(repo.childLastReadTs, 1000);
      expect(repo.childLastDeliveredTs, 2000);

      expect(repo.receiptStatusFor(repo.familyMessages[0]), MessageReceiptStatus.read);
      expect(repo.receiptStatusFor(repo.familyMessages[1]), MessageReceiptStatus.delivered);
      expect(repo.receiptStatusFor(repo.familyMessages[2]), MessageReceiptStatus.sent);

      expect(
        repo.receiptStatusFor(const FamilyMessage(
          id: 's',
          sender: 'parent',
          type: 'text',
          timestamp: 4000,
          isSending: true,
        )),
        MessageReceiptStatus.sending,
      );
      expect(
        repo.receiptStatusFor(const FamilyMessage(
          id: 'f',
          sender: 'parent',
          type: 'text',
          timestamp: 4000,
          localFailed: true,
        )),
        MessageReceiptStatus.failed,
      );

      final sentOk = await repo.sendTextMessage(
        'tok_rcpt',
        'Bedtime soon',
        localIpAddress: '192.168.1.121',
      );
      expect(sentOk, isTrue);
      final latestSent = repo.familyMessages.last;
      expect(repo.childLastDeliveredTs, latestSent.timestamp);
      expect(repo.receiptStatusFor(latestSent), MessageReceiptStatus.delivered);

      final ackOk = await repo.acknowledgeMessagesDelivered(
        'tok_rcpt',
        timestamp: 4000,
        localIpAddress: '192.168.1.121',
      );
      expect(ackOk, isTrue);
      expect(repo.parentLastDeliveredTs, 4000);

      // Legacy APK without childLastDeliveredTs field falls back to delivered after HTTP 200
      final legacyClient = MockClient((req) async => http.Response(
            jsonEncode({
              'status': 'success',
              'messages': [
                {'id': 'legacy_p', 'sender': 'parent', 'type': 'text', 'text': 'Hi', 'timestamp': 9999},
              ],
            }),
            200,
          ));
      final legacyRepo = CommsRepository(httpClient: legacyClient, nowMs: () => 10000);
      await legacyRepo.fetchFamilyMessages('tok_legacy', localIpAddress: '192.168.1.122');
      expect(legacyRepo.receiptStatusFor(legacyRepo.familyMessages.first), MessageReceiptStatus.delivered);
    });

    test('CommsRepository sendVoiceMessage parses childLastDeliveredTs and childLastReadTs', () async {
      final mockClient = MockClient((req) async {
        final body = jsonDecode(req.body) as Map<String, dynamic>;
        final ts = body['timestamp'] as int;
        return http.Response(
          jsonEncode({
            'status': 'success',
            'childLastDeliveredTs': ts,
            'childLastReadTs': ts,
            'message': {
              'id': body['id'],
              'sender': 'parent',
              'type': 'voice',
              'text': '',
              'durationMs': 1500,
              'waveform': [20, 40, 60],
              'timestamp': ts,
            },
          }),
          200,
        );
      });

      final repo = CommsRepository(httpClient: mockClient);
      final ok = await repo.sendVoiceMessage(
        'tok_rcpt',
        audioBase64: 'YWJj',
        durationMs: 1500,
        waveform: [20, 40, 60],
        localIpAddress: '192.168.1.121',
      );
      expect(ok, isTrue);
      final voice = repo.familyMessages.first;
      expect(repo.childLastDeliveredTs, voice.timestamp);
      expect(repo.childLastReadTs, voice.timestamp);
      expect(repo.receiptStatusFor(voice), MessageReceiptStatus.read);
    });

    testWidgets('CommsScreen renders sent, delivered, and read checkmarks with correct icons and colors', (tester) async {
      final mockClient = MockClient((req) async {
        if (req.method == 'GET' && req.url.path == '/comms/messages') {
          return http.Response(
            jsonEncode({
              'status': 'success',
              'childLastReadTs': 1000,
              'childLastDeliveredTs': 2000,
              'messages': [
                {'id': 'p_read', 'sender': 'parent', 'type': 'text', 'text': 'Read msg', 'timestamp': 1000},
                {'id': 'p_deliv', 'sender': 'parent', 'type': 'text', 'text': 'Delivered msg', 'timestamp': 2000},
                {'id': 'p_sent', 'sender': 'parent', 'type': 'text', 'text': 'Sent msg', 'timestamp': 3000},
                {'id': 'c_in', 'sender': 'child', 'type': 'text', 'text': 'Child msg', 'timestamp': 3500},
              ],
            }),
            200,
          );
        }
        return http.Response(jsonEncode({'status': 'success'}), 200);
      });

      final repo = CommsRepository(httpClient: mockClient, nowMs: () => 5000);
      await tester.pumpWidget(
        MaterialApp(
          home: CommsScreen(
            device: device,
            localIpAddress: device.localIpAddress,
            repository: repo,
            audioService: FakeWalkieTalkieAudioService(),
          ),
        ),
      );
      await tester.pumpAndSettle();

      final readIcon = tester.widget<Icon>(find.byKey(const ValueKey('msg_receipt_p_read')));
      expect(readIcon.icon, Icons.done_all_rounded);
      expect(readIcon.color, const Color(0xFF53BDEB));

      final delivIcon = tester.widget<Icon>(find.byKey(const ValueKey('msg_receipt_p_deliv')));
      expect(delivIcon.icon, Icons.done_all_rounded);
      expect(delivIcon.color, const Color(0xFF94A3B8));

      final sentIcon = tester.widget<Icon>(find.byKey(const ValueKey('msg_receipt_p_sent')));
      expect(sentIcon.icon, Icons.done_rounded);
      expect(sentIcon.color, const Color(0xFF94A3B8));

      // No receipt checkmark on incoming child bubble
      expect(find.byKey(const ValueKey('msg_receipt_c_in')), findsNothing);
    });

    testWidgets('CommsScreen plays incoming chime only for new child messages after initial load', (tester) async {
      const notifChannel = MethodChannel(ChatNotificationService.channelName);
      int chimeCalls = 0;
      ChatNotificationService.instance.resetForTesting();
      ChatNotificationService.instance.enableChannelForTesting = true;
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(notifChannel, (call) async {
        if (call.method == 'playIncomingChatChime') {
          chimeCalls++;
        }
        return true;
      });
      addTearDown(() {
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .setMockMethodCallHandler(notifChannel, null);
        ChatNotificationService.instance.resetForTesting();
      });

      final serverMessages = <Map<String, dynamic>>[
        {'id': 'c_init', 'sender': 'child', 'type': 'text', 'text': 'Initial', 'timestamp': 1000},
      ];

      final mockClient = MockClient((req) async {
        if (req.method == 'GET' && req.url.path == '/comms/messages') {
          return http.Response(
            jsonEncode({'status': 'success', 'messages': serverMessages}),
            200,
          );
        }
        if (req.method == 'POST' && req.url.path == '/comms/messages') {
          final body = jsonDecode(req.body) as Map<String, dynamic>;
          final created = {
            'id': body['id'],
            'sender': 'parent',
            'type': 'text',
            'text': body['text'],
            'timestamp': body['timestamp'],
          };
          serverMessages.add(created);
          return http.Response(jsonEncode({'status': 'success', 'message': created}), 200);
        }
        return http.Response(jsonEncode({'status': 'success'}), 200);
      });

      final repo = CommsRepository(httpClient: mockClient, nowMs: () => 6000);
      await tester.pumpWidget(
        MaterialApp(
          home: CommsScreen(
            device: device,
            localIpAddress: device.localIpAddress,
            repository: repo,
            audioService: FakeWalkieTalkieAudioService(),
          ),
        ),
      );
      await tester.pumpAndSettle();

      // Initial load must NOT trigger chime
      expect(chimeCalls, 0);

      // Outgoing parent message must NOT trigger chime
      await repo.sendTextMessage(device.token, 'Hi kiddo!', localIpAddress: device.localIpAddress);
      await tester.pumpAndSettle();
      expect(chimeCalls, 0);

      // New incoming child message MUST trigger chime once
      serverMessages.add({
        'id': 'c_new',
        'sender': 'child',
        'type': 'text',
        'text': 'Coming down!',
        'timestamp': 5000,
      });
      await repo.fetchFamilyMessages(
        device.token,
        localIpAddress: device.localIpAddress,
        deviceId: device.id,
        silent: true,
      );
      await tester.pumpAndSettle();
      expect(chimeCalls, 1);

      // Repeated poll with same latest child message must NOT chime again
      await repo.fetchFamilyMessages(
        device.token,
        localIpAddress: device.localIpAddress,
        deviceId: device.id,
        silent: true,
      );
      await tester.pumpAndSettle();
      expect(chimeCalls, 1);
    });
  });
}
