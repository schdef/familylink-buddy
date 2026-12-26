import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:provider/provider.dart';
import 'package:parent_app/comms/chat_notification_service.dart';
import 'package:parent_app/pairing/pairing_repository.dart';
import 'package:parent_app/volume/volume_control_screen.dart';
import 'package:parent_app/volume/volume_repository.dart';
import 'package:parent_app/updater/updater_service.dart';
import 'package:parent_app/l10n/app_strings.dart';

void main() {
  setUp(() {
    AppStrings.manualLocale = const Locale('de');
  });

  tearDown(() {
    AppStrings.manualLocale = null;
  });

  group('VolumeState Tests', () {
    test('Default values', () {
      const state = VolumeState();
      expect(state.mediaVolume, -1);
      expect(state.ringtoneVolume, -1);
      expect(state.alarmVolume, -1);
      expect(state.maxMediaVolume, 15);
      expect(state.maxRingtoneVolume, 15);
      expect(state.maxAlarmVolume, 15);
      expect(state.isMuted, false);
      expect(state.isMusicActive, false);
      expect(state.timestamp, null);
      expect(state.isKnown, false);
    });

    test('fromJson parsing', () {
      final json = {
        'mediaVolume': 5,
        'ringtoneVolume': 7,
        'alarmVolume': 10,
        'maxMediaVolume': 15,
        'maxRingtoneVolume': 15,
        'maxAlarmVolume': 15,
        'isMuted': false,
        'isMusicActive': true,
        'timestamp': 1680000000000,
      };

      final state = VolumeState.fromJson(json);
      expect(state.mediaVolume, 5);
      expect(state.ringtoneVolume, 7);
      expect(state.alarmVolume, 10);
      expect(state.isMuted, false);
      expect(state.isMusicActive, true);
      expect(state.timestamp, DateTime.fromMillisecondsSinceEpoch(1680000000000));
      expect(state.isKnown, true);
    });

    test('fromJson parses mediaTitle, mediaArtist, and mediaPackage', () {
      final json = {
        'mediaVolume': 8,
        'ringtoneVolume': 5,
        'alarmVolume': 5,
        'isMusicActive': true,
        'mediaTitle': 'Die Drei ??? Kids',
        'mediaArtist': 'Europa',
        'mediaPackage': 'com.spotify.music',
      };
      final state = VolumeState.fromJson(json);
      expect(state.mediaTitle, 'Die Drei ??? Kids');
      expect(state.mediaArtist, 'Europa');
      expect(state.mediaPackage, 'com.spotify.music');
    });

    test('fromJson handles empty strings and whitespace by normalizing to null', () {
      final json = {
        'mediaVolume': 5,
        'isMusicActive': true,
        'mediaTitle': '',
        'mediaArtist': '   ',
        'mediaPackage': '',
      };
      final state = VolumeState.fromJson(json);
      expect(state.mediaTitle, isNull);
      expect(state.mediaArtist, isNull);
      expect(state.mediaPackage, isNull);
    });

    test('VolumeState equality and hashCode distinguish media track and artist changes', () {
      const state1 = VolumeState(
        mediaVolume: 5,
        isMusicActive: true,
        mediaTitle: 'Song A',
        mediaArtist: 'Artist A',
        mediaPackage: 'com.spotify.music',
      );
      const state2 = VolumeState(
        mediaVolume: 5,
        isMusicActive: true,
        mediaTitle: 'Song A',
        mediaArtist: 'Artist A',
        mediaPackage: 'com.spotify.music',
      );
      const state3 = VolumeState(
        mediaVolume: 5,
        isMusicActive: true,
        mediaTitle: 'Song B',
        mediaArtist: 'Artist A',
        mediaPackage: 'com.spotify.music',
      );
      const state4 = VolumeState(
        mediaVolume: 5,
        isMusicActive: true,
        mediaTitle: 'Song A',
        mediaArtist: 'Artist B',
        mediaPackage: 'com.spotify.music',
      );
      const state5 = VolumeState(
        mediaVolume: 5,
        isMusicActive: false,
        mediaTitle: 'Song A',
        mediaArtist: 'Artist A',
        mediaPackage: 'com.spotify.music',
      );

      expect(state1, equals(state2));
      expect(state1.hashCode, equals(state2.hashCode));

      expect(state1, isNot(equals(state3)));
      expect(state1, isNot(equals(state4)));
      expect(state1, isNot(equals(state5)));
    });

    test('fromJson parsing with nulls / missing values', () {
      final json = <String, dynamic>{};
      final state = VolumeState.fromJson(json);
      expect(state.mediaVolume, -1);
      expect(state.maxMediaVolume, 15);
      expect(state.isMuted, false);
      expect(state.isMusicActive, false);
      expect(state.timestamp, null);
    });

    test('copyWith updates isMusicActive and other properties', () {
      const original = VolumeState(
        mediaVolume: 3,
        ringtoneVolume: 4,
        alarmVolume: 5,
        isMusicActive: false,
      );

      final modified = original.copyWith(
        mediaVolume: 6,
        isMusicActive: true,
      );

      expect(modified.mediaVolume, 6);
      expect(modified.ringtoneVolume, 4);
      expect(modified.alarmVolume, 5);
      expect(modified.isMusicActive, true);
    });
  });

  group('VolumeRepository Direct Wi-Fi REST API Tests', () {
    test('setVolume attempts direct REST API and succeeds', () async {
      final repo = VolumeRepository();
      repo.localIpAddress = '192.168.1.100';

      await http.runWithClient(() async {
        final result = await repo.setVolume(
          childFcmToken: 'some_token',
          stream: 'MEDIA',
          level: 8,
        );

        expect(result, isTrue);
        expect(repo.volumeState.mediaVolume, 8);
        expect(repo.isConnected, isTrue);
      }, () => MockClient((request) async {
        expect(request.url.toString(), 'http://192.168.1.100:8085/set_volume?stream=MEDIA&level=8');
        expect(request.headers['X-Buddy-Token'], 'some_token');
        expect(request.headers['Content-Type'], 'application/json');
        expect(jsonDecode(request.body), {'stream': 'MEDIA', 'level': 8});
        expect(request.method, 'POST');
        return http.Response(jsonEncode({'status': 'success'}), 200);
      }));
    });

    test('setVolume updates volumeState from response body when full state is returned', () async {
      final repo = VolumeRepository();
      repo.localIpAddress = '192.168.1.100';

      await http.runWithClient(() async {
        final result = await repo.setVolume(
          childFcmToken: 'some_token',
          stream: 'MEDIA',
          level: 10,
        );

        expect(result, isTrue);
        expect(repo.volumeState.mediaVolume, 10);
        expect(repo.volumeState.maxMediaVolume, 15);
        expect(repo.volumeState.ringtoneVolume, 7);
        expect(repo.volumeState.isMusicActive, false);
        expect(repo.isConnected, isTrue);
      }, () => MockClient((request) async {
        expect(request.url.toString(), 'http://192.168.1.100:8085/set_volume?stream=MEDIA&level=10');
        expect(request.headers['X-Buddy-Token'], 'some_token');
        expect(request.headers['Content-Type'], 'application/json');
        return http.Response(
          jsonEncode({
            'status': 'success',
            'mediaVolume': 10,
            'maxMediaVolume': 15,
            'ringtoneVolume': 7,
            'maxRingtoneVolume': 15,
            'alarmVolume': 5,
            'maxAlarmVolume': 15,
            'isMuted': false,
            'isMusicActive': false,
          }),
          200,
        );
      }));
    });

    test('requestVolumeReport attempts direct REST API and succeeds with isMusicActive', () async {
      final repo = VolumeRepository();
      repo.localIpAddress = '192.168.1.100';

      await http.runWithClient(() async {
        await repo.requestVolumeReport('some_token');

        expect(repo.volumeState.mediaVolume, 5);
        expect(repo.volumeState.ringtoneVolume, 7);
        expect(repo.volumeState.isMusicActive, true);
        expect(repo.isConnected, isTrue);
      }, () => MockClient((request) async {
        expect(request.url.toString(), 'http://192.168.1.100:8085/volume_report');
        expect(request.headers['X-Buddy-Token'], 'some_token');
        expect(request.method, 'GET');
        return http.Response(jsonEncode({
          'mediaVolume': 5,
          'ringtoneVolume': 7,
          'alarmVolume': 10,
          'maxMediaVolume': 15,
          'maxRingtoneVolume': 15,
          'maxAlarmVolume': 15,
          'isMuted': false,
          'isMusicActive': true,
        }), 200);
      }));
    });

    test('stopAudioPlayback sends stop_audio POST and clears isMusicActive on 200', () async {
      final repo = VolumeRepository();
      repo.localIpAddress = '192.168.1.100';
      repo.volumeStateForTesting = const VolumeState(
        mediaVolume: 8,
        isMusicActive: true,
      );

      await http.runWithClient(() async {
        final result = await repo.stopAudioPlayback(childToken: 'child_token_123');

        expect(result, isTrue);
        expect(repo.volumeState.isMusicActive, isFalse);
        expect(repo.isConnected, isTrue);
      }, () => MockClient((request) async {
        expect(request.url.toString(), 'http://192.168.1.100:8085/stop_audio');
        expect(request.headers['X-Buddy-Token'], 'child_token_123');
        expect(request.method, 'POST');
        return http.Response(jsonEncode({'status': 'success', 'message': 'Audio stopped'}), 200);
      }));
    });

    test('stopAudioPlayback returns false when direct REST API fails', () async {
      final repo = VolumeRepository();
      repo.localIpAddress = '192.168.1.100';
      repo.volumeStateForTesting = const VolumeState(
        mediaVolume: 8,
        isMusicActive: true,
      );

      await http.runWithClient(() async {
        final result = await repo.stopAudioPlayback(childToken: 'child_token_123');

        expect(result, isFalse);
        expect(repo.volumeState.isMusicActive, isTrue);
      }, () => MockClient((request) async {
        return http.Response('Internal Error', 500);
      }));
    });

    test('setVolume returns false when direct REST API fails', () async {
      final repo = VolumeRepository();
      repo.localIpAddress = '192.168.1.100';

      await http.runWithClient(() async {
        final result = await repo.setVolume(
          childFcmToken: 'some_token',
          stream: 'MEDIA',
          level: 8,
        );

        expect(result, isFalse);
      }, () => MockClient((request) async {
        return http.Response('Error', 500);
      }));
    });

    test('requestVolumeReport handles error gracefully when direct REST API fails', () async {
      final repo = VolumeRepository();
      repo.localIpAddress = '192.168.1.100';

      await http.runWithClient(() async {
        await repo.requestVolumeReport('some_token');
        expect(repo.isConnected, isFalse);
      }, () => MockClient((request) async {
        return http.Response('Error', 500);
      }));
    });

    test('getLastSeenText formats correctly', () {
      final now = DateTime(2026, 7, 12, 12, 0, 0);

      // Null case
      expect(VolumeRepository.getLastSeenText(null, now: now), 'Keine Verbindungshistorie');

      // Seconds cases
      expect(VolumeRepository.getLastSeenText(now.subtract(const Duration(seconds: 5)), now: now), 'Gerade eben aktiv');
      expect(VolumeRepository.getLastSeenText(now.subtract(const Duration(seconds: 45)), now: now), 'Vor 45 Sek. aktiv');

      // Minutes cases
      expect(VolumeRepository.getLastSeenText(now.subtract(const Duration(minutes: 5)), now: now), 'Vor 5 Min. aktiv');

      // Hours cases
      expect(VolumeRepository.getLastSeenText(now.subtract(const Duration(hours: 3)), now: now), 'Vor 3 Std. aktiv');

      // Days cases
      expect(VolumeRepository.getLastSeenText(now.subtract(const Duration(days: 2)), now: now), 'Vor 2 Tagen aktiv');
    });

    test('adaptive polling adjusts from 5s to 3s when music is active and back to 5s when stopped', () async {
      final repo = VolumeRepository();
      repo.localIpAddress = '192.168.1.100';

      // Default polling interval is 5 seconds
      expect(repo.currentPollingInterval, equals(VolumeRepository.defaultPollingInterval));
      expect(repo.currentPollingInterval, equals(const Duration(seconds: 5)));

      // Music starts: report indicates isMusicActive = true
      await http.runWithClient(() async {
        await repo.requestVolumeReport('test_token');
        expect(repo.volumeState.isMusicActive, isTrue);
        expect(repo.volumeState.mediaTitle, equals('Track 1'));
        expect(repo.currentPollingInterval, equals(VolumeRepository.activePollingInterval));
        expect(repo.currentPollingInterval, equals(const Duration(seconds: 3)));
      }, () => MockClient((request) async {
        return http.Response(jsonEncode({
          'mediaVolume': 8,
          'ringtoneVolume': 5,
          'alarmVolume': 5,
          'isMusicActive': true,
          'mediaTitle': 'Track 1',
          'mediaArtist': 'Artist 1',
        }), 200);
      }));

      // Next song plays: report updates with new track title and artist
      int notifyCount = 0;
      repo.addListener(() => notifyCount++);

      await http.runWithClient(() async {
        await repo.requestVolumeReport('test_token');
        expect(repo.volumeState.mediaTitle, equals('Track 2'));
        expect(repo.volumeState.mediaArtist, equals('Artist 2'));
        expect(repo.currentPollingInterval, equals(VolumeRepository.activePollingInterval));
        expect(notifyCount, greaterThan(0));
      }, () => MockClient((request) async {
        return http.Response(jsonEncode({
          'mediaVolume': 8,
          'ringtoneVolume': 5,
          'alarmVolume': 5,
          'isMusicActive': true,
          'mediaTitle': 'Track 2',
          'mediaArtist': 'Artist 2',
        }), 200);
      }));

      // Stop playback restores polling interval to 5s
      await http.runWithClient(() async {
        final stopped = await repo.stopAudioPlayback(childToken: 'test_token');
        expect(stopped, isTrue);
        expect(repo.volumeState.isMusicActive, isFalse);
        expect(repo.currentPollingInterval, equals(VolumeRepository.defaultPollingInterval));
        expect(repo.currentPollingInterval, equals(const Duration(seconds: 5)));
      }, () => MockClient((request) async {
        return http.Response(jsonEncode({'status': 'success'}), 200);
      }));
    });
  });

  group('VolumeControlScreen Active Audio UI Tests', () {
    testWidgets('renders active audio card when isMusicActive is true and tapping stops playback', (tester) async {
      final client = MockClient((request) async {
        if (request.url.path.contains('stop_audio')) {
          return http.Response(jsonEncode({'status': 'ok'}), 200);
        }
        return http.Response(jsonEncode({
          'mediaVolume': 10,
          'ringtoneVolume': 8,
          'alarmVolume': 12,
          'isMusicActive': true,
        }), 200);
      });

      final repo = VolumeRepository(httpClient: client);
      repo.localIpAddress = '192.168.1.100';
      repo.volumeStateForTesting = VolumeState(
        mediaVolume: 10,
        ringtoneVolume: 8,
        alarmVolume: 12,
        isMusicActive: true,
        timestamp: DateTime.now(),
      );

      final device = PairedDevice(
        id: 'dev-1',
        name: 'Kind-Tablet',
        token: 'token-abc',
        localIpAddress: '192.168.1.100',
        lastSeen: DateTime.now(),
      );

      await tester.pumpWidget(
        ChangeNotifierProvider<VolumeRepository>.value(
          value: repo,
          child: MaterialApp(
            home: VolumeControlScreen(device: device),
          ),
        ),
      );
      await tester.pump(const Duration(seconds: 1));

      // Verify Active Audio Card is visible
      expect(find.byKey(const ValueKey('active_audio_card')), findsOneWidget);
      expect(find.byIcon(Icons.graphic_eq), findsOneWidget);
      expect(find.text('Audio wird wiedergegeben (z. B. Spotify)'), findsOneWidget);
      expect(find.text('Aktive Medienwiedergabe auf dem Tablet'), findsOneWidget);

      final stopButton = find.byKey(const ValueKey('stop_audio_button'));
      expect(stopButton, findsOneWidget);
      expect(find.text('Wiedergabe stoppen'), findsOneWidget);

      await tester.ensureVisible(stopButton);
      await tester.pumpAndSettle();

      // Tap "Wiedergabe stoppen"
      await tester.tap(stopButton);
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 500));

      // Verify SnackBar shown and isMusicActive updated
      expect(find.text('Medienwiedergabe gestoppt.'), findsOneWidget);
      expect(repo.volumeState.isMusicActive, isFalse);
      expect(find.byKey(const ValueKey('active_audio_card')), findsNothing);
    });

    testWidgets('does not render active audio card when isMusicActive is false', (tester) async {
      final repo = VolumeRepository();
      repo.localIpAddress = '192.168.1.100';
      repo.volumeStateForTesting = VolumeState(
        mediaVolume: 5,
        ringtoneVolume: 5,
        alarmVolume: 5,
        isMusicActive: false,
        timestamp: DateTime.now(),
      );

      final device = PairedDevice(
        id: 'dev-1',
        name: 'Kind-Tablet',
        token: 'token-abc',
        localIpAddress: '192.168.1.100',
        lastSeen: DateTime.now(),
      );

      await http.runWithClient(() async {
        await tester.pumpWidget(
          ChangeNotifierProvider<VolumeRepository>.value(
            value: repo,
            child: MaterialApp(
              home: VolumeControlScreen(device: device),
            ),
          ),
        );
        await tester.pumpAndSettle();

        expect(find.byKey(const ValueKey('active_audio_card')), findsNothing);
        expect(find.text('Audio wird wiedergegeben (z. B. Spotify)'), findsNothing);
      }, () => MockClient((request) async {
        return http.Response(jsonEncode({
          'mediaVolume': 5,
          'ringtoneVolume': 5,
          'alarmVolume': 5,
          'isMusicActive': false,
        }), 200);
      }));
    });

    testWidgets('renders track title and artist when mediaTitle/mediaArtist available', (tester) async {
      final repo = VolumeRepository();
      repo.localIpAddress = '192.168.1.100';
      repo.volumeStateForTesting = VolumeState(
        mediaVolume: 8,
        ringtoneVolume: 5,
        alarmVolume: 5,
        isMusicActive: true,
        mediaTitle: 'Song Title 123',
        mediaArtist: 'Great Artist',
        timestamp: DateTime.now(),
      );

      final device = PairedDevice(
        id: 'dev-1',
        name: 'Kind-Tablet',
        token: 'token-abc',
        localIpAddress: '192.168.1.100',
        lastSeen: DateTime.now(),
      );

      await http.runWithClient(() async {
        await tester.pumpWidget(
          ChangeNotifierProvider<VolumeRepository>.value(
            value: repo,
            child: MaterialApp(
              home: VolumeControlScreen(device: device),
            ),
          ),
        );
        await tester.pumpAndSettle();

        expect(find.byKey(const ValueKey('active_audio_card')), findsOneWidget);
        expect(find.text('Song Title 123'), findsOneWidget);
        expect(find.textContaining('Great Artist'), findsOneWidget);

        // Expand Other Volumes and verify Mute All exists and Max Volume does not exist
        final expandOtherBtn = find.byKey(const ValueKey('expand_other_volumes_button'));
        await tester.ensureVisible(expandOtherBtn);
        await tester.tap(expandOtherBtn);
        await tester.pumpAndSettle();

        expect(find.byKey(const ValueKey('btn_mute_all')), findsOneWidget);
        expect(find.text('Lautstärke 100%'), findsNothing);
        expect(find.text('Max Volume'), findsNothing);

        // Verify Add Kid button exists in AppBar
        expect(find.byKey(const ValueKey('btn_add_kid')), findsOneWidget);
      }, () => MockClient((request) async {
        return http.Response(jsonEncode({
          'mediaVolume': 8,
          'ringtoneVolume': 5,
          'alarmVolume': 5,
          'isMusicActive': true,
          'mediaTitle': 'Song Title 123',
          'mediaArtist': 'Great Artist',
        }), 200);
      }));
    });

    testWidgets('VolumeControlScreen displays dynamic version badge matching UpdaterService.currentVersion', (tester) async {
      final repo = VolumeRepository();
      repo.localIpAddress = '192.168.1.100';

      final device = PairedDevice(
        id: 'dev-1',
        name: 'Kind-Tablet',
        token: 'token-abc',
        localIpAddress: '192.168.1.100',
        lastSeen: DateTime.now(),
      );

      await tester.pumpWidget(
        ChangeNotifierProvider<VolumeRepository>.value(
          value: repo,
          child: MaterialApp(
            home: VolumeControlScreen(device: device),
          ),
        ),
      );
      await tester.pump();

      expect(find.byKey(const ValueKey('app_version_badge')), findsOneWidget);
      expect(find.text('v${UpdaterService.currentVersion}'), findsOneWidget);
      expect(find.text('v1.2.10'), findsOneWidget);
    });

    testWidgets('VolumeControlScreen updates active audio card immediately when next song plays', (tester) async {
      final repo = VolumeRepository();
      repo.localIpAddress = '192.168.1.100';
      repo.volumeStateForTesting = VolumeState(
        mediaVolume: 8,
        ringtoneVolume: 5,
        alarmVolume: 5,
        isMusicActive: true,
        mediaTitle: 'First Song',
        mediaArtist: 'First Artist',
        mediaPackage: 'com.spotify.music',
        timestamp: DateTime.now(),
      );

      final device = PairedDevice(
        id: 'dev-1',
        name: 'Kind-Tablet',
        token: 'token-abc',
        localIpAddress: '192.168.1.100',
        lastSeen: DateTime.now(),
      );

      await tester.pumpWidget(
        ChangeNotifierProvider<VolumeRepository>.value(
          value: repo,
          child: MaterialApp(
            home: VolumeControlScreen(device: device),
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('First Song'), findsOneWidget);
      expect(find.textContaining('First Artist'), findsOneWidget);

      // Next song starts playing on child device
      repo.volumeStateForTesting = VolumeState(
        mediaVolume: 8,
        ringtoneVolume: 5,
        alarmVolume: 5,
        isMusicActive: true,
        mediaTitle: 'Second Song (Next Track)',
        mediaArtist: 'Second Artist',
        mediaPackage: 'com.spotify.music',
        timestamp: DateTime.now(),
      );
      await tester.pump();

      expect(find.text('Second Song (Next Track)'), findsOneWidget);
      expect(find.textContaining('Second Artist'), findsOneWidget);
      expect(find.text('First Song'), findsNothing);
    });
  });

  group('Focus & Overview Dashboard Redesign Tests', () {
    test('VolumeState parses optional alarm and shared pool Focus summary fields with safe defaults', () {
      const defaults = VolumeState();
      expect(defaults.alarmEnabled, isFalse);
      expect(defaults.alarmHour, isNull);
      expect(defaults.alarmMinute, isNull);
      expect(defaults.alarmDays, isEmpty);
      expect(defaults.sharedPoolCategoryName, isNull);
      expect(defaults.sharedPoolRemainingMinutes, isNull);
      expect(defaults.sharedPoolTotalMinutes, isNull);
      expect(defaults.sharedPoolTimeWindow, isNull);
      expect(defaults.sharedPoolOutsideWindow, isFalse);

      final parsed = VolumeState.fromJson({
        'mediaVolume': 7,
        'ringtoneVolume': 4,
        'alarmVolume': 9,
        'alarmEnabled': true,
        'alarmHour': 6,
        'alarmMinute': 45,
        'alarmDays': [1, 2, 3, 4, 5],
        'sharedPoolCategoryName': 'Spiele',
        'sharedPoolRemainingMinutes': 26,
        'sharedPoolTotalMinutes': 60,
        'sharedPoolTimeWindow': '15:00 – 19:00',
        'sharedPoolOutsideWindow': true,
      });

      expect(parsed.alarmEnabled, isTrue);
      expect(parsed.alarmHour, 6);
      expect(parsed.alarmMinute, 45);
      expect(parsed.alarmDays, [1, 2, 3, 4, 5]);
      expect(parsed.sharedPoolCategoryName, 'Spiele');
      expect(parsed.sharedPoolRemainingMinutes, 26);
      expect(parsed.sharedPoolTotalMinutes, 60);
      expect(parsed.sharedPoolTimeWindow, '15:00 – 19:00');
      expect(parsed.sharedPoolOutsideWindow, isTrue);

      final copied = parsed.copyWith(
        alarmEnabled: false,
        sharedPoolRemainingMinutes: 0,
        sharedPoolOutsideWindow: false,
      );
      expect(copied.alarmEnabled, isFalse);
      expect(copied.sharedPoolRemainingMinutes, 0);
      expect(copied.sharedPoolOutsideWindow, isFalse);
      expect(copied == parsed, isFalse);
      expect(parsed.copyWith() == parsed, isTrue);
      expect(parsed.copyWith().hashCode, parsed.hashCode);
    });

    testWidgets('Focus tab shows live Alarm & Shared Pool status and Overview tab toggles Background Notifications',
        (tester) async {
      const notifChannel = MethodChannel(ChatNotificationService.channelName);
      ChatNotificationService.instance.resetForTesting();
      ChatNotificationService.instance.enableChannelForTesting = true;
      bool? lastBgToggle;
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(notifChannel, (call) async {
        if (call.method == 'isBackgroundMonitoringEnabled') {
          return true;
        }
        if (call.method == 'setBackgroundMonitoringEnabled') {
          final args = Map<String, dynamic>.from(call.arguments as Map);
          lastBgToggle = args['enabled'] as bool?;
          return true;
        }
        return true;
      });
      addTearDown(() {
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .setMockMethodCallHandler(notifChannel, null);
        ChatNotificationService.instance.resetForTesting();
      });

      final repo = VolumeRepository();
      repo.localIpAddress = '192.168.1.100';
      repo.volumeStateForTesting = VolumeState(
        mediaVolume: 8,
        ringtoneVolume: 5,
        alarmVolume: 6,
        alarmEnabled: true,
        alarmHour: 6,
        alarmMinute: 45,
        sharedPoolCategoryName: 'Spiele',
        sharedPoolRemainingMinutes: 26,
        sharedPoolTotalMinutes: 60,
        timestamp: DateTime.now(),
      );

      final device = PairedDevice(
        id: 'dev-focus',
        name: 'Emma Tablet',
        token: 'tok-focus',
        localIpAddress: '192.168.1.100',
        lastSeen: DateTime.now(),
      );

      await tester.pumpWidget(
        ChangeNotifierProvider<VolumeRepository>.value(
          value: repo,
          child: MaterialApp(home: VolumeControlScreen(device: device)),
        ),
      );
      await tester.pumpAndSettle();

      // Default tab is Focus
      expect(find.byKey(const ValueKey('dashboard_tab_focus')), findsOneWidget);
      expect(find.byKey(const ValueKey('dashboard_tab_overview')), findsOneWidget);
      expect(find.byKey(const ValueKey('focus_screenshot_card')), findsOneWidget);
      expect(find.byKey(const ValueKey('action_alarm_clock_button')), findsOneWidget);
      expect(find.byKey(const ValueKey('action_app_limits_button')), findsOneWidget);
      expect(find.text('06:45 • Aktiv'), findsOneWidget);
      expect(find.text('Spiele: 26 Min. übrig'), findsOneWidget);

      // Other volumes collapsed by default
      expect(find.byKey(const ValueKey('btn_mute_all')), findsNothing);
      await tester.ensureVisible(find.byKey(const ValueKey('expand_other_volumes_button')));
      await tester.tap(find.byKey(const ValueKey('expand_other_volumes_button')));
      await tester.pumpAndSettle();
      expect(find.byKey(const ValueKey('btn_mute_all')), findsOneWidget);

      // Switch to Overview tab
      await tester.ensureVisible(find.byKey(const ValueKey('dashboard_tab_overview')));
      await tester.tap(find.byKey(const ValueKey('dashboard_tab_overview')));
      await tester.pumpAndSettle();

      expect(find.byKey(const ValueKey('action_walkie_talkie_button')), findsOneWidget);
      expect(find.byKey(const ValueKey('action_bedtime_button')), findsOneWidget);
      expect(find.byKey(const ValueKey('action_time_bank_button')), findsOneWidget);
      expect(find.byKey(const ValueKey('bg_notifications_switch')), findsOneWidget);

      // Toggle Background Notifications switch
      await tester.ensureVisible(find.byKey(const ValueKey('bg_notifications_switch')));
      await tester.tap(find.byKey(const ValueKey('bg_notifications_switch')));
      await tester.pumpAndSettle();
      expect(lastBgToggle, isFalse);

      // Shortcut jumps back to Focus with Other Volumes expanded
      await tester.ensureVisible(find.byKey(const ValueKey('overview_audio_shortcut_button')));
      await tester.tap(find.byKey(const ValueKey('overview_audio_shortcut_button')));
      await tester.pumpAndSettle();
      expect(find.byKey(const ValueKey('focus_screenshot_card')), findsOneWidget);
      expect(find.byKey(const ValueKey('btn_mute_all')), findsOneWidget);
    });

    testWidgets('Focus Shared Apps card renders sharedPoolTimeWindow and outside-window badge',
        (tester) async {
      final repo = VolumeRepository();
      repo.localIpAddress = '192.168.1.100';
      repo.volumeStateForTesting = VolumeState(
        mediaVolume: 8,
        ringtoneVolume: 5,
        alarmVolume: 6,
        sharedPoolCategoryName: 'Spiele',
        sharedPoolRemainingMinutes: 20,
        sharedPoolTotalMinutes: 60,
        sharedPoolTimeWindow: '15:00 – 19:00',
        sharedPoolOutsideWindow: false,
        timestamp: DateTime.now(),
      );

      final device = PairedDevice(
        id: 'dev-window',
        name: 'Emma Tablet',
        token: 'tok-window',
        localIpAddress: '192.168.1.100',
        lastSeen: DateTime.now(),
      );

      await tester.pumpWidget(
        ChangeNotifierProvider<VolumeRepository>.value(
          value: repo,
          child: MaterialApp(home: VolumeControlScreen(device: device)),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.byKey(const ValueKey('focus_shared_pool_window')), findsOneWidget);
      expect(find.text('🕒 15:00 – 19:00'), findsOneWidget);

      repo.volumeStateForTesting = repo.volumeState.copyWith(
        sharedPoolOutsideWindow: true,
      );
      await tester.pump();

      expect(
        find.text('🕒 15:00 – 19:00 • Außerhalb der Spielzeit'),
        findsOneWidget,
      );
    });
  });
}
