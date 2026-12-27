import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:parent_app/comms/chat_date_formatter.dart';
import 'package:parent_app/comms/chat_notification_service.dart';
import 'package:parent_app/comms/comms_models.dart';
import 'package:parent_app/comms/comms_repository.dart';
import 'package:parent_app/comms/comms_screen.dart';
import 'package:parent_app/comms/walkie_talkie_audio_service.dart';
import 'package:parent_app/l10n/app_strings.dart';
import 'package:parent_app/pairing/pairing_repository.dart';

class _NoOpAudioService extends WalkieTalkieAudioService {
  @override
  Future<void> stopAudio() async {}

  @override
  Future<void> cancelRecording() async {}
}

List<Map<String, dynamic>> _buildMixedHistory({
  required int count,
  required int endMs,
  int startIndex = 0,
}) {
  return List<Map<String, dynamic>>.generate(count, (i) {
    final idx = startIndex + i;
    final ts = endMs - ((count - 1 - i) * 60000);
    final isParent = idx.isEven;
    final isVoice = idx % 5 == 2;
    if (isVoice) {
      return {
        'id': 'msg_$idx',
        'sender': isParent ? 'parent' : 'child',
        'type': 'voice',
        'text': '',
        'durationMs': 3500 + (idx % 4) * 1000,
        'waveform': const [15, 38, 74, 92, 60, 28, 48, 82, 54, 24],
        'timestamp': ts,
        'reactions': idx % 10 == 2
            ? const {'parent': '❤️'}
            : const <String, String>{},
      };
    }
    final text = idx % 3 == 0
        ? 'Message #$idx\nMulti-line family note with extra height so layout varies naturally.\nLine 3 for $idx.'
        : 'Message #$idx short ping!';
    return {
      'id': 'msg_$idx',
      'sender': isParent ? 'parent' : 'child',
      'type': 'text',
      'text': text,
      'durationMs': 0,
      'waveform': const <int>[],
      'timestamp': ts,
      'reactions': idx % 4 == 1
          ? const {'child': '👍', 'parent': '❤️'}
          : const <String, String>{},
    };
  });
}

void main() {
  const double viewportWidth = 412.0;
  const double viewportHeight = 800.0;
  const double statusBarHeight = 24.0;
  const double navBarHeight = 48.0;

  const phoneMediaQuery = MediaQueryData(
    size: Size(viewportWidth, viewportHeight),
    padding: EdgeInsets.only(top: statusBarHeight, bottom: navBarHeight),
    viewPadding: EdgeInsets.only(top: statusBarHeight, bottom: navBarHeight),
  );

  final fixedNowMs = DateTime.utc(2026, 12, 26, 12, 0).millisecondsSinceEpoch;
  final thirtyDaysMs = const Duration(days: 30).inMilliseconds;
  final cutoffMs = fixedNowMs - thirtyDaysMs;

  final testDevice = PairedDevice(
    id: 'tab-scroll-1',
    name: 'Mia Tablet',
    token: 'tok_scroll_1',
    localIpAddress: '192.168.1.140',
    port: 8085,
    lastSeen: DateTime.utc(2026, 12, 26, 12, 0),
  );

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    AppStrings.manualLocale = const Locale('en');
    ChatNotificationService.instance.resetForTesting();
  });

  tearDown(() {
    AppStrings.manualLocale = null;
    ChatNotificationService.instance.resetForTesting();
  });

  group('CommsRepository 30-Day Rolling Retention Tests', () {
    test('exposes 30-day retention constants', () {
      expect(CommsRepository.familyChatRetentionDays, 30);
      expect(
        CommsRepository.familyChatRetentionWindow,
        const Duration(days: 30),
      );
    });

    test(
        'fetchFamilyMessages prunes strictly older than 30 days and keeps exact 30-day boundary',
        () async {
      final mockClient = MockClient((req) async {
        if (req.url.path == '/comms/messages') {
          return http.Response(
            jsonEncode({
              'status': 'success',
              'messages': [
                {
                  'id': 'expired_text',
                  'sender': 'child',
                  'type': 'text',
                  'text': 'Too old',
                  'timestamp': cutoffMs - 1,
                },
                {
                  'id': 'expired_voice',
                  'sender': 'parent',
                  'type': 'voice',
                  'durationMs': 2000,
                  'waveform': [20, 50],
                  'timestamp': cutoffMs - 86400000,
                },
                {
                  'id': 'boundary_text',
                  'sender': 'child',
                  'type': 'text',
                  'text': 'Exact 30d boundary',
                  'timestamp': cutoffMs,
                },
                {
                  'id': 'recent_voice',
                  'sender': 'parent',
                  'type': 'voice',
                  'durationMs': 3000,
                  'waveform': [30, 70],
                  'timestamp': cutoffMs + 60000,
                },
                {
                  'id': 'today_text',
                  'sender': 'child',
                  'type': 'text',
                  'text': 'Today',
                  'timestamp': fixedNowMs - 1000,
                },
              ],
            }),
            200,
          );
        }
        return http.Response('Not Found', 404);
      });

      final repo = CommsRepository(
        httpClient: mockClient,
        nowMs: () => fixedNowMs,
      );
      await repo.fetchFamilyMessages(
        testDevice.token,
        localIpAddress: testDevice.localIpAddress,
      );

      expect(
        repo.familyMessages.map((m) => m.id).toList(),
        ['boundary_text', 'recent_voice', 'today_text'],
      );
    });

    test(
        'pruneFamilyMessagesToRetention evicts expired cached voice audio and keeps active entries',
        () async {
      int currentNowMs = fixedNowMs;
      final mockClient = MockClient((req) async {
        if (req.url.path == '/comms/messages') {
          return http.Response(
            jsonEncode({
              'status': 'success',
              'messages': [
                {
                  'id': 'voice_old',
                  'sender': 'child',
                  'type': 'voice',
                  'durationMs': 2000,
                  'waveform': [20, 40],
                  'timestamp': fixedNowMs - const Duration(days: 29).inMilliseconds,
                },
                {
                  'id': 'voice_new',
                  'sender': 'parent',
                  'type': 'voice',
                  'durationMs': 2500,
                  'waveform': [30, 60],
                  'timestamp': fixedNowMs - const Duration(days: 10).inMilliseconds,
                },
              ],
            }),
            200,
          );
        }
        if (req.url.path == '/comms/messages/audio') {
          final id = req.url.queryParameters['id'];
          return http.Response(
            jsonEncode({
              'status': 'success',
              'id': id,
              'audioBase64': 'audio_$id',
            }),
            200,
          );
        }
        return http.Response('Not Found', 404);
      });

      final repo = CommsRepository(
        httpClient: mockClient,
        nowMs: () => currentNowMs,
      );
      await repo.fetchFamilyMessages(
        testDevice.token,
        localIpAddress: testDevice.localIpAddress,
      );
      expect(
        await repo.fetchVoiceAudioBase64(
          testDevice.token,
          'voice_old',
          localIpAddress: testDevice.localIpAddress,
        ),
        'audio_voice_old',
      );
      expect(
        await repo.fetchVoiceAudioBase64(
          testDevice.token,
          'voice_new',
          localIpAddress: testDevice.localIpAddress,
        ),
        'audio_voice_new',
      );

      int notifyCount = 0;
      repo.addListener(() => notifyCount++);

      // Nothing expired yet -> returns 0 and does not notify
      expect(repo.pruneFamilyMessagesToRetention(), 0);
      expect(notifyCount, 0);
      expect(repo.getCachedVoiceAudio('voice_old'), 'audio_voice_old');
      expect(repo.getCachedVoiceAudio('voice_new'), 'audio_voice_new');

      // Advance clock by 2 days -> voice_old is now 31 days old, voice_new is 12 days old
      currentNowMs = fixedNowMs + const Duration(days: 2).inMilliseconds;
      expect(repo.pruneFamilyMessagesToRetention(), 1);
      expect(notifyCount, 1);
      expect(repo.familyMessages.map((m) => m.id).toList(), ['voice_new']);
      expect(repo.getCachedVoiceAudio('voice_old'), isNull);
      expect(repo.getCachedVoiceAudio('voice_new'), 'audio_voice_new');
    });

    test(
        'fetchFamilyMessages prunes expired pendingLocal failed messages and keeps recent ones',
        () async {
      int currentNowMs = fixedNowMs - const Duration(days: 31).inMilliseconds;
      bool failPost = true;

      final mockClient = MockClient((req) async {
        if (req.method == 'POST' && req.url.path == '/comms/messages') {
          if (failPost) return http.Response('Offline', 503);
          return http.Response('OK', 200);
        }
        if (req.method == 'GET' && req.url.path == '/comms/messages') {
          return http.Response(
            jsonEncode({
              'status': 'success',
              'messages': [
                {
                  'id': 'srv_recent',
                  'sender': 'child',
                  'type': 'text',
                  'text': 'Hello',
                  'timestamp': fixedNowMs - 1000,
                },
              ],
            }),
            200,
          );
        }
        return http.Response('Not Found', 404);
      });

      final repo = CommsRepository(
        httpClient: mockClient,
        nowMs: () => currentNowMs,
      );

      // Failed voice message recorded 31 days ago
      expect(
        await repo.sendVoiceMessage(
          testDevice.token,
          audioBase64: 'b2xkX3ZvaWNl',
          durationMs: 1500,
          waveform: [20, 50],
          localIpAddress: testDevice.localIpAddress,
        ),
        isFalse,
      );
      final expiredFailedId = repo.familyMessages.single.id;
      expect(repo.getCachedVoiceAudio(expiredFailedId), 'b2xkX3ZvaWNl');

      // Failed text message recorded today
      currentNowMs = fixedNowMs;
      expect(
        await repo.sendTextMessage(
          testDevice.token,
          'Recent retry',
          localIpAddress: testDevice.localIpAddress,
        ),
        isFalse,
      );
      final recentFailedId =
          repo.familyMessages.firstWhere((m) => m.text == 'Recent retry').id;

      // Next fetch merges pendingLocal and prunes expiredFailedId (+ evicts audio cache)
      failPost = false;
      await repo.fetchFamilyMessages(
        testDevice.token,
        localIpAddress: testDevice.localIpAddress,
      );

      expect(repo.familyMessages.any((m) => m.id == expiredFailedId), isFalse);
      expect(repo.getCachedVoiceAudio(expiredFailedId), isNull);
      expect(repo.familyMessages.any((m) => m.id == recentFailedId), isTrue);
      expect(repo.familyMessages.any((m) => m.id == 'srv_recent'), isTrue);
    });

    test(
        'sendTextMessage and sendVoiceMessage automatically prune expired messages',
        () async {
      int currentNowMs = fixedNowMs;
      final mockClient = MockClient((req) async {
        if (req.method == 'GET' && req.url.path == '/comms/messages') {
          return http.Response(
            jsonEncode({
              'status': 'success',
              'messages': [
                {
                  'id': 'aging_1',
                  'sender': 'child',
                  'type': 'text',
                  'text': 'Aging 1',
                  'timestamp':
                      fixedNowMs - const Duration(days: 29).inMilliseconds,
                },
                {
                  'id': 'aging_2',
                  'sender': 'child',
                  'type': 'voice',
                  'durationMs': 1800,
                  'waveform': [10, 40],
                  'timestamp':
                      fixedNowMs - const Duration(days: 28).inMilliseconds,
                },
              ],
            }),
            200,
          );
        }
        if (req.method == 'GET' && req.url.path == '/comms/messages/audio') {
          return http.Response(
            jsonEncode({'status': 'success', 'audioBase64': 'YWdpbmdfMg=='}),
            200,
          );
        }
        if (req.method == 'POST' && req.url.path == '/comms/messages') {
          final body = jsonDecode(req.body) as Map<String, dynamic>;
          return http.Response(
            jsonEncode({
              'status': 'success',
              'message': {
                'id': body['id'],
                'sender': body['sender'],
                'type': body['type'],
                'text': body['text'] ?? '',
                'durationMs': body['durationMs'] ?? 0,
                'waveform': body['waveform'] ?? <int>[],
                'timestamp': body['timestamp'],
              },
            }),
            200,
          );
        }
        return http.Response('Not Found', 404);
      });

      final repo = CommsRepository(
        httpClient: mockClient,
        nowMs: () => currentNowMs,
      );
      await repo.fetchFamilyMessages(
        testDevice.token,
        localIpAddress: testDevice.localIpAddress,
      );
      await repo.fetchVoiceAudioBase64(
        testDevice.token,
        'aging_2',
        localIpAddress: testDevice.localIpAddress,
      );
      expect(repo.familyMessages.length, 2);

      // Move forward 2 days -> aging_1 is 31d old (expired), aging_2 is 30d old (boundary kept)
      currentNowMs = currentNowMs + const Duration(days: 2).inMilliseconds;
      expect(
        await repo.sendTextMessage(
          testDevice.token,
          'Fresh text',
          localIpAddress: testDevice.localIpAddress,
        ),
        isTrue,
      );
      expect(repo.familyMessages.any((m) => m.id == 'aging_1'), isFalse);
      expect(repo.familyMessages.any((m) => m.id == 'aging_2'), isTrue);
      expect(repo.getCachedVoiceAudio('aging_2'), 'YWdpbmdfMg==');

      // Move forward 1 more day -> aging_2 is now 31d old (expired & evicted)
      currentNowMs = currentNowMs + const Duration(days: 1).inMilliseconds;
      expect(
        await repo.sendVoiceMessage(
          testDevice.token,
          audioBase64: 'ZnJlc2hfdm9pY2U=',
          durationMs: 2200,
          waveform: [25, 75],
          localIpAddress: testDevice.localIpAddress,
        ),
        isTrue,
      );
      expect(repo.familyMessages.any((m) => m.id == 'aging_2'), isFalse);
      expect(repo.getCachedVoiceAudio('aging_2'), isNull);
      expect(repo.familyMessages.any((m) => m.text == 'Fresh text'), isTrue);
    });
  });

  group('CommsScreen Bottom-Anchored Scroll Tests (412x800 + 48dp nav bar)', () {
    Future<void> pumpChat(
      WidgetTester tester, {
      required CommsRepository repo,
    }) async {
      await tester.binding.setSurfaceSize(
        const Size(viewportWidth, viewportHeight),
      );
      addTearDown(() => tester.binding.setSurfaceSize(null));

      await tester.pumpWidget(
        MaterialApp(
          home: MediaQuery(
            data: phoneMediaQuery,
            child: CommsScreen(
              device: testDevice,
              localIpAddress: testDevice.localIpAddress,
              repository: repo,
              audioService: _NoOpAudioService(),
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();
    }

    testWidgets(
        'opens long mixed text/voice/reaction history with reverse:true at offset 0.0 showing newest message above nav bar',
        (tester) async {
      final serverMessages = _buildMixedHistory(count: 45, endMs: fixedNowMs);
      final mockClient = MockClient((req) async {
        if (req.method == 'GET' && req.url.path == '/comms/messages') {
          return http.Response(
            jsonEncode({'status': 'success', 'messages': serverMessages}),
            200,
            headers: {'content-type': 'application/json; charset=utf-8'},
          );
        }
        return http.Response(jsonEncode({'status': 'success'}), 200);
      });

      final repo = CommsRepository(
        httpClient: mockClient,
        nowMs: () => fixedNowMs,
      );
      await pumpChat(tester, repo: repo);

      final listFinder = find.byKey(const ValueKey('family_chat_list'));
      expect(listFinder, findsOneWidget);

      final listView = tester.widget<ListView>(listFinder);
      expect(listView.reverse, isTrue);
      expect(listView.controller, isNotNull);
      expect(listView.controller!.offset, 0.0);

      // Newest message visible at the bottom above composer & 48dp nav bar
      final newestBubble = find.byKey(const ValueKey('msg_bubble_msg_44'));
      expect(newestBubble, findsOneWidget);
      final newestBottom = tester.getBottomRight(newestBubble).dy;
      final composerTop =
          tester.getTopLeft(find.byKey(const ValueKey('chat_text_input'))).dy;
      expect(newestBottom, lessThanOrEqualTo(composerTop));
      expect(
        composerTop,
        lessThanOrEqualTo(viewportHeight - navBarHeight),
      );

      // Oldest message is offscreen
      expect(find.byKey(const ValueKey('msg_bubble_msg_0')), findsNothing);
    });

    testWidgets(
        'scrolls back to offset 0.0 when a new message arrives while scrolled up',
        (tester) async {
      final serverMessages = _buildMixedHistory(count: 45, endMs: fixedNowMs);
      final mockClient = MockClient((req) async {
        if (req.method == 'GET' && req.url.path == '/comms/messages') {
          return http.Response(
            jsonEncode({'status': 'success', 'messages': serverMessages}),
            200,
            headers: {'content-type': 'application/json; charset=utf-8'},
          );
        }
        return http.Response(jsonEncode({'status': 'success'}), 200);
      });

      final repo = CommsRepository(
        httpClient: mockClient,
        nowMs: () => fixedNowMs,
      );
      await pumpChat(tester, repo: repo);

      final listView =
          tester.widget<ListView>(find.byKey(const ValueKey('family_chat_list')));
      final controller = listView.controller!;

      // Scroll up into older history
      controller.jumpTo(900.0);
      await tester.pumpAndSettle();
      expect(controller.offset, 900.0);
      expect(find.byKey(const ValueKey('msg_bubble_msg_44')), findsNothing);

      // Receive new incoming child message
      serverMessages.add({
        'id': 'msg_45',
        'sender': 'child',
        'type': 'text',
        'text': 'Just arrived from school!',
        'durationMs': 0,
        'waveform': const <int>[],
        'timestamp': fixedNowMs + 60000,
      });
      await repo.fetchFamilyMessages(
        testDevice.token,
        localIpAddress: testDevice.localIpAddress,
        deviceId: testDevice.id,
        silent: true,
      );
      await tester.pumpAndSettle();

      expect(controller.offset, 0.0);
      expect(find.byKey(const ValueKey('msg_bubble_msg_45')), findsOneWidget);
    });

    testWidgets(
        'scrolls back to offset 0.0 when message count stays equal due to simultaneous pruning',
        (tester) async {
      final serverMessages = _buildMixedHistory(count: 45, endMs: fixedNowMs);
      final mockClient = MockClient((req) async {
        if (req.method == 'GET' && req.url.path == '/comms/messages') {
          return http.Response(
            jsonEncode({'status': 'success', 'messages': serverMessages}),
            200,
            headers: {'content-type': 'application/json; charset=utf-8'},
          );
        }
        return http.Response(jsonEncode({'status': 'success'}), 200);
      });

      final repo = CommsRepository(
        httpClient: mockClient,
        nowMs: () => fixedNowMs,
      );
      await pumpChat(tester, repo: repo);

      final controller = tester
          .widget<ListView>(find.byKey(const ValueKey('family_chat_list')))
          .controller!;

      controller.jumpTo(750.0);
      await tester.pumpAndSettle();
      expect(controller.offset, 750.0);

      // Drop oldest (msg_0) while adding newest (msg_45) -> count stays 45
      serverMessages.removeAt(0);
      serverMessages.add({
        'id': 'msg_45',
        'sender': 'child',
        'type': 'text',
        'text': 'Equal count replacement newest!',
        'durationMs': 0,
        'waveform': const <int>[],
        'timestamp': fixedNowMs + 60000,
      });
      await repo.fetchFamilyMessages(
        testDevice.token,
        localIpAddress: testDevice.localIpAddress,
        deviceId: testDevice.id,
        silent: true,
      );
      await tester.pumpAndSettle();

      expect(repo.familyMessages.length, 45);
      expect(controller.offset, 0.0);
      expect(find.byKey(const ValueKey('msg_bubble_msg_45')), findsOneWidget);
    });

    testWidgets(
        'sending a text message while scrolled up returns to offset 0.0 and shows sent message at bottom',
        (tester) async {
      final serverMessages = _buildMixedHistory(count: 45, endMs: fixedNowMs);
      final mockClient = MockClient((req) async {
        if (req.method == 'GET' && req.url.path == '/comms/messages') {
          return http.Response(
            jsonEncode({'status': 'success', 'messages': serverMessages}),
            200,
            headers: {'content-type': 'application/json; charset=utf-8'},
          );
        }
        if (req.method == 'POST' && req.url.path == '/comms/messages') {
          final body = jsonDecode(req.body) as Map<String, dynamic>;
          final created = {
            'id': body['id'],
            'sender': 'parent',
            'type': 'text',
            'text': body['text'],
            'durationMs': 0,
            'waveform': const <int>[],
            'timestamp': body['timestamp'],
          };
          serverMessages.add(created);
          return http.Response(
            jsonEncode({'status': 'success', 'message': created}),
            200,
            headers: {'content-type': 'application/json; charset=utf-8'},
          );
        }
        return http.Response(jsonEncode({'status': 'success'}), 200);
      });

      final repo = CommsRepository(
        httpClient: mockClient,
        nowMs: () => fixedNowMs + 120000,
      );
      await pumpChat(tester, repo: repo);

      final controller = tester
          .widget<ListView>(find.byKey(const ValueKey('family_chat_list')))
          .controller!;

      controller.jumpTo(850.0);
      await tester.pumpAndSettle();
      expect(controller.offset, 850.0);

      await tester.enterText(
        find.byKey(const ValueKey('chat_text_input')),
        'Dinner in 10 minutes!',
      );
      await tester.pump();
      await tester.tap(find.byKey(const ValueKey('btn_send_text')));
      await tester.pumpAndSettle();

      expect(controller.offset, 0.0);
      expect(find.text('Dinner in 10 minutes!'), findsOneWidget);
    });
  });

  group('ChatDateFormatter Unit Tests', () {
    test('formats Today, Yesterday, and older dates in EN and DE including year and leap boundaries', () {
      final en = AppStrings.getStrings('en');
      final de = AppStrings.getStrings('de');

      final now = DateTime(2026, 12, 26, 22, 0);
      final dec26 = DateTime(2026, 12, 26, 9, 15).millisecondsSinceEpoch;
      final dec25 = DateTime(2026, 12, 25, 10, 30).millisecondsSinceEpoch;
      final dec24 = DateTime(2026, 12, 24, 18, 0).millisecondsSinceEpoch;

      expect(ChatDateFormatter.formatDayLabel(dec26, strings: en, now: now), 'Today');
      expect(ChatDateFormatter.formatDayLabel(dec25, strings: en, now: now), 'Yesterday');
      expect(ChatDateFormatter.formatDayLabel(dec24, strings: en, now: now), 'Dec 24, 2026');

      expect(ChatDateFormatter.formatDayLabel(dec26, strings: de, now: now), 'Heute');
      expect(ChatDateFormatter.formatDayLabel(dec25, strings: de, now: now), 'Gestern');
      expect(ChatDateFormatter.formatDayLabel(dec24, strings: de, now: now), '24.12.2026');

      // Year boundary: 10 minutes apart across midnight -> Yesterday
      final dec31Late = DateTime(2026, 12, 31, 23, 55).millisecondsSinceEpoch;
      final jan1Early = DateTime(2027, 1, 1, 0, 5);
      expect(ChatDateFormatter.formatDayLabel(dec31Late, strings: en, now: jan1Early), 'Yesterday');
      expect(ChatDateFormatter.formatDayLabel(dec31Late, strings: de, now: jan1Early), 'Gestern');

      // Leap-year boundary: Feb 29 -> Mar 1
      final feb29 = DateTime(2028, 2, 29, 23, 0).millisecondsSinceEpoch;
      final mar1 = DateTime(2028, 3, 1, 8, 0);
      expect(ChatDateFormatter.formatDayLabel(feb29, strings: en, now: mar1), 'Yesterday');

      // Dynamic day progression for the same message timestamp
      final jan2 = DateTime(2027, 1, 2, 12, 0);
      expect(ChatDateFormatter.formatDayLabel(dec31Late, strings: en, now: DateTime(2026, 12, 31, 23, 59)), 'Today');
      expect(ChatDateFormatter.formatDayLabel(dec31Late, strings: en, now: jan1Early), 'Yesterday');
      expect(ChatDateFormatter.formatDayLabel(dec31Late, strings: en, now: jan2), 'Dec 31, 2026');
    });

    test('buildReversedTimeline groups by calendar day with headers after earliest message of each day', () {
      final en = AppStrings.getStrings('en');
      final now = DateTime(2026, 12, 26, 20, 0);

      expect(ChatDateFormatter.buildReversedTimeline(const [], strings: en, now: now), isEmpty);

      final m1 = FamilyMessage(id: 'm1', sender: 'parent', type: 'text', text: '1', timestamp: DateTime(2026, 12, 24, 10, 0).millisecondsSinceEpoch);
      final m2 = FamilyMessage(id: 'm2', sender: 'child', type: 'text', text: '2', timestamp: DateTime(2026, 12, 24, 14, 0).millisecondsSinceEpoch);
      final m3 = FamilyMessage(id: 'm3', sender: 'parent', type: 'text', text: '3', timestamp: DateTime(2026, 12, 25, 11, 0).millisecondsSinceEpoch);
      final m4 = FamilyMessage(id: 'm4', sender: 'child', type: 'text', text: '4', timestamp: DateTime(2026, 12, 26, 9, 0).millisecondsSinceEpoch);

      final single = ChatDateFormatter.buildReversedTimeline([m4], strings: en, now: now);
      expect(single.length, 2);
      expect((single[0] as ChatMessageItem).message.id, 'm4');
      expect((single[1] as ChatDateSeparatorItem).label, 'Today');

      final multi = ChatDateFormatter.buildReversedTimeline([m1, m2, m3, m4], strings: en, now: now);
      expect(multi.length, 7);
      expect((multi[0] as ChatMessageItem).message.id, 'm4');
      expect((multi[1] as ChatDateSeparatorItem).label, 'Today');
      expect((multi[2] as ChatMessageItem).message.id, 'm3');
      expect((multi[3] as ChatDateSeparatorItem).label, 'Yesterday');
      expect((multi[4] as ChatMessageItem).message.id, 'm2');
      expect((multi[5] as ChatMessageItem).message.id, 'm1');
      expect((multi[6] as ChatDateSeparatorItem).label, 'Dec 24, 2026');
    });
  });

  group('CommsScreen Date Separator Widget Tests (412x800 + 48dp nav bar)', () {
    testWidgets('renders date pills visually above each day in EN/DE, dark/light themes, and flips Today to Yesterday on resume', (tester) async {
      DateTime fakeNow = DateTime(2026, 12, 26, 20, 0);
      final serverMessages = [
        {
          'id': 'day_old',
          'sender': 'parent',
          'type': 'text',
          'text': 'Merry Christmas Eve!',
          'timestamp': DateTime(2026, 12, 24, 18, 0).millisecondsSinceEpoch,
        },
        {
          'id': 'day_yest',
          'sender': 'child',
          'type': 'text',
          'text': 'Thanks!',
          'timestamp': DateTime(2026, 12, 25, 11, 0).millisecondsSinceEpoch,
        },
        {
          'id': 'day_today',
          'sender': 'parent',
          'type': 'text',
          'text': 'Lunch ready!',
          'timestamp': DateTime(2026, 12, 26, 12, 0).millisecondsSinceEpoch,
        },
      ];

      final mockClient = MockClient((req) async {
        if (req.method == 'GET' && req.url.path == '/comms/messages') {
          return http.Response(
            jsonEncode({'status': 'success', 'messages': serverMessages}),
            200,
            headers: {'content-type': 'application/json; charset=utf-8'},
          );
        }
        return http.Response(jsonEncode({'status': 'success'}), 200);
      });

      final repo = CommsRepository(
        httpClient: mockClient,
        nowMs: () => fakeNow.millisecondsSinceEpoch,
      );

      await tester.binding.setSurfaceSize(const Size(viewportWidth, viewportHeight));
      addTearDown(() => tester.binding.setSurfaceSize(null));

      await tester.pumpWidget(
        MaterialApp(
          theme: ThemeData.dark(useMaterial3: true),
          home: MediaQuery(
            data: phoneMediaQuery,
            child: CommsScreen(
              device: testDevice,
              localIpAddress: testDevice.localIpAddress,
              repository: repo,
              audioService: _NoOpAudioService(),
              nowProvider: () => fakeNow,
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      // EN pills rendered and positioned visually above each day's first message
      expect(find.text('Today'), findsOneWidget);
      expect(find.text('Yesterday'), findsOneWidget);
      expect(find.text('Dec 24, 2026'), findsOneWidget);

      expect(
        tester.getBottomLeft(find.byKey(const ValueKey('chat_date_separator_2026-12-26'))).dy,
        lessThanOrEqualTo(tester.getTopLeft(find.byKey(const ValueKey('msg_bubble_day_today'))).dy),
      );
      expect(
        tester.getBottomLeft(find.byKey(const ValueKey('chat_date_separator_2026-12-25'))).dy,
        lessThanOrEqualTo(tester.getTopLeft(find.byKey(const ValueKey('msg_bubble_day_yest'))).dy),
      );
      expect(
        tester.getBottomLeft(find.byKey(const ValueKey('chat_date_separator_2026-12-24'))).dy,
        lessThanOrEqualTo(tester.getTopLeft(find.byKey(const ValueKey('msg_bubble_day_old'))).dy),
      );

      // Advance clock by 1 day and simulate app resume -> Today becomes Yesterday, Yesterday becomes Dec 25, 2026
      fakeNow = DateTime(2026, 12, 27, 8, 30);
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
      await tester.pumpAndSettle();

      expect(find.text('Today'), findsNothing);
      expect(find.text('Yesterday'), findsOneWidget);
      expect(find.text('Dec 25, 2026'), findsOneWidget);
      expect(find.text('Dec 24, 2026'), findsOneWidget);

      // Render cleanly in DE + light theme
      AppStrings.manualLocale = const Locale('de');
      await tester.pumpWidget(
        MaterialApp(
          theme: ThemeData.light(useMaterial3: true),
          home: MediaQuery(
            data: phoneMediaQuery,
            child: CommsScreen(
              key: const ValueKey('de_light_comms'),
              device: testDevice,
              localIpAddress: testDevice.localIpAddress,
              repository: repo,
              audioService: _NoOpAudioService(),
              nowProvider: () => fakeNow,
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('Gestern'), findsOneWidget);
      expect(find.text('25.12.2026'), findsOneWidget);
      expect(find.text('24.12.2026'), findsOneWidget);
      expect(tester.takeException(), isNull);
    });
  });
}
