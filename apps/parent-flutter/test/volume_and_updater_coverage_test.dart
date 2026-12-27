import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:provider/provider.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'package:parent_app/alarm_clock/alarm_clock_repository.dart';
import 'package:parent_app/app_limits/app_limits_repository.dart';
import 'package:parent_app/bedtime/bedtime_repository.dart';
import 'package:parent_app/bedtime/bedtime_schedule_screen.dart';
import 'package:parent_app/comms/calls_screen.dart';
import 'package:parent_app/comms/chats_screen.dart';
import 'package:parent_app/comms/comms_repository.dart';
import 'package:parent_app/l10n/app_strings.dart';
import 'package:parent_app/pairing/device_list_screen.dart';
import 'package:parent_app/pairing/device_rediscovery_coordinator.dart';
import 'package:parent_app/pairing/lan_discovery_service.dart';
import 'package:parent_app/pairing/pairing_repository.dart';
import 'package:parent_app/screenshot/screenshot_repository.dart';
import 'package:parent_app/screenshot/screenshot_screen.dart';
import 'package:parent_app/time_bank/time_bank_repository.dart';
import 'package:parent_app/updater/p2p_updater_service.dart';
import 'package:parent_app/updater/update_dialog.dart';
import 'package:parent_app/updater/updater_service.dart';
import 'package:parent_app/volume/volume_control_screen.dart';
import 'package:parent_app/volume/volume_repository.dart';

class _FixedDiscoveryService extends LanDiscoveryService {
  final String? fixedIp;
  _FixedDiscoveryService(this.fixedIp);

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
    return fixedIp;
  }
}

Widget _wrapWithProviders(Widget child, {VolumeRepository? volumeRepo}) {
  return MultiProvider(
    providers: [
      volumeRepo != null
          ? ChangeNotifierProvider<VolumeRepository>.value(value: volumeRepo)
          : ChangeNotifierProvider<VolumeRepository>(create: (_) => VolumeRepository()),
      ChangeNotifierProvider(create: (_) => TimeBankRepository()),
      ChangeNotifierProvider(create: (_) => BedtimeRepository()),
      ChangeNotifierProvider(create: (_) => ScreenshotRepository()),
      ChangeNotifierProvider(create: (_) => AppLimitsRepository()),
      ChangeNotifierProvider(create: (_) => CommsRepository()),
      ChangeNotifierProvider(create: (_) => AlarmClockRepository()),
    ],
    child: child,
  );
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const updaterChannel = MethodChannel('com.familylink.buddy.parent/updater');

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    DeviceRediscoveryCoordinator.instance.resetForTesting();
    AppStrings.manualLocale = const Locale('en');
  });

  tearDown(() {
    DeviceRediscoveryCoordinator.instance.resetForTesting();
    AppStrings.manualLocale = null;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(updaterChannel, null);
  });

  // =========================================================================
  // 1. VolumeRepository Unit & Timer Tests
  // =========================================================================
  group('VolumeRepository Coverage Tests', () {
    testWidgets('subscribeToDevice polls periodically, stopPolling stops it, and dispose cleans up',
        (tester) async {
      int pollCount = 0;
      final client = MockClient((req) async {
        if (req.url.path == '/volume_report') {
          pollCount++;
          return http.Response(
            jsonEncode({
              'mediaVolume': 4,
              'ringtoneVolume': 6,
              'alarmVolume': 8,
              'isMuted': false,
              'isMusicActive': false,
            }),
            200,
          );
        }
        return http.Response('404', 404);
      });

      final coordinator = DeviceRediscoveryCoordinator(cooldown: Duration.zero);
      final repo = VolumeRepository(httpClient: client, rediscoveryCoordinator: coordinator);

      repo.subscribeToDevice(
        'tok-poll',
        ipAddress: '192.168.1.50',
        deviceId: 'dev-poll',
        rediscoveryCoordinator: coordinator,
      );
      await tester.pump();
      expect(pollCount, 1);

      // Periodic 5s timer fires
      await tester.pump(const Duration(seconds: 5));
      expect(pollCount, 2);

      // stopPolling cancels further polls
      repo.stopPolling();
      await tester.pump(const Duration(seconds: 12));
      expect(pollCount, 2);

      // Restart and verify dispose removes coordinator listener & cancels timer
      repo.subscribeToDevice(
        'tok-poll',
        ipAddress: '192.168.1.50',
        deviceId: 'dev-poll',
        rediscoveryCoordinator: coordinator,
      );
      await tester.pump();
      expect(pollCount, 3);

      repo.dispose();
      await tester.pump(const Duration(seconds: 10));
      expect(pollCount, 3);
    });

    test('setVolume supports MEDIA, RINGTONE, ALARM, ALL, level/stream JSON, 401/403, and timeout', () async {
      for (final stream in ['MEDIA', 'RINGTONE', 'ALARM', 'ALL']) {
        final client = MockClient((req) async {
          expect(req.url.queryParameters['stream'], stream);
          expect(req.url.queryParameters['level'], '7');
          return http.Response(jsonEncode({'status': 'ok'}), 200);
        });
        final repo = VolumeRepository(httpClient: client)..localIpAddress = '192.168.1.10';
        expect(await repo.setVolume(childFcmToken: 'tok', stream: stream, level: 7), isTrue);
        if (stream == 'MEDIA' || stream == 'ALL') expect(repo.volumeState.mediaVolume, 7);
        if (stream == 'RINGTONE' || stream == 'ALL') expect(repo.volumeState.ringtoneVolume, 7);
        if (stream == 'ALARM' || stream == 'ALL') expect(repo.volumeState.alarmVolume, 7);
        repo.dispose();
      }

      // {'level': ..., 'stream': ...} response format
      final levelRespRepo = VolumeRepository(
        httpClient: MockClient(
          (_) async => http.Response(jsonEncode({'level': 3, 'stream': 'ALARM'}), 200),
        ),
      )..localIpAddress = '192.168.1.10';
      expect(await levelRespRepo.setVolume(childFcmToken: 'tok', stream: 'ALARM', level: 3), isTrue);
      expect(levelRespRepo.volumeState.alarmVolume, 3);
      levelRespRepo.dispose();

      // 401 & 403
      for (final code in [401, 403]) {
        final errRepo = VolumeRepository(
          httpClient: MockClient((_) async => http.Response('Denied', code)),
        )..localIpAddress = '192.168.1.10';
        expect(await errRepo.setVolume(childFcmToken: 'tok', stream: 'MEDIA', level: 5), isFalse);
        expect(errRepo.isConnected, isFalse);
        errRepo.dispose();
      }

      // Timeout exception
      final timeoutRepo = VolumeRepository(
        httpClient: MockClient((_) async => throw TimeoutException('timed out')),
      )..localIpAddress = '192.168.1.10';
      expect(await timeoutRepo.setVolume(childFcmToken: 'tok', stream: 'MEDIA', level: 5), isFalse);
      expect(timeoutRepo.isConnected, isFalse);
      timeoutRepo.dispose();
    });

    test('requestVolumeReport and stopAudioPlayback handle timeout, errors, and state updates', () async {
      final timeoutRepo = VolumeRepository(
        httpClient: MockClient((_) async => throw TimeoutException('timed out')),
      )..localIpAddress = '192.168.1.10';
      timeoutRepo.volumeStateForTesting = const VolumeState(mediaVolume: 8, isMusicActive: true);

      await timeoutRepo.requestVolumeReport('tok');
      expect(timeoutRepo.isConnected, isFalse);

      expect(await timeoutRepo.stopAudioPlayback(childToken: 'tok'), isFalse);
      expect(timeoutRepo.volumeState.isMusicActive, isTrue);
      timeoutRepo.dispose();

      // Success stopAudioPlayback resets isMusicActive & polling interval
      final okRepo = VolumeRepository(
        httpClient: MockClient((_) async => http.Response(jsonEncode({'status': 'ok'}), 200)),
      )..localIpAddress = '192.168.1.10';
      okRepo.volumeStateForTesting = const VolumeState(mediaVolume: 8, isMusicActive: true);
      expect(okRepo.currentPollingInterval, VolumeRepository.activePollingInterval);

      expect(await okRepo.stopAudioPlayback(childToken: 'tok'), isTrue);
      expect(okRepo.volumeState.isMusicActive, isFalse);
      expect(okRepo.currentPollingInterval, VolumeRepository.defaultPollingInterval);
      okRepo.dispose();
    });

    test('getLastSeenText formats with AppStrings in EN and DE', () {
      final now = DateTime(2026, 12, 13, 12, 0, 0);
      const en = AppStringsEn();
      const de = AppStringsDe();

      expect(VolumeRepository.getLastSeenText(null, now: now, strings: en), 'No connection history');
      expect(VolumeRepository.getLastSeenText(null, now: now, strings: de), 'Keine Verbindungshistorie');

      expect(
        VolumeRepository.getLastSeenText(now.subtract(const Duration(seconds: 4)), now: now, strings: en),
        'Active just now',
      );
      expect(
        VolumeRepository.getLastSeenText(now.subtract(const Duration(seconds: 4)), now: now, strings: de),
        'Gerade eben aktiv',
      );

      expect(
        VolumeRepository.getLastSeenText(now.subtract(const Duration(seconds: 30)), now: now, strings: en),
        'Active 30s ago',
      );
      expect(
        VolumeRepository.getLastSeenText(now.subtract(const Duration(seconds: 30)), now: now, strings: de),
        'Vor 30 Sek. aktiv',
      );

      expect(
        VolumeRepository.getLastSeenText(now.subtract(const Duration(minutes: 12)), now: now, strings: en),
        'Active 12m ago',
      );
      expect(
        VolumeRepository.getLastSeenText(now.subtract(const Duration(minutes: 12)), now: now, strings: de),
        'Vor 12 Min. aktiv',
      );

      expect(
        VolumeRepository.getLastSeenText(now.subtract(const Duration(hours: 5)), now: now, strings: en),
        'Active 5h ago',
      );
      expect(
        VolumeRepository.getLastSeenText(now.subtract(const Duration(hours: 5)), now: now, strings: de),
        'Vor 5 Std. aktiv',
      );

      expect(
        VolumeRepository.getLastSeenText(now.subtract(const Duration(days: 3)), now: now, strings: en),
        'Active 3d ago',
      );
      expect(
        VolumeRepository.getLastSeenText(now.subtract(const Duration(days: 3)), now: now, strings: de),
        'Vor 3 Tagen aktiv',
      );
    });

    test('_handleUnreachable rediscovers IP and automatically re-fetches volume report on new IP', () async {
      final pairingRepo = PairingRepository();
      await pairingRepo.savePairedDevice(
        PairedDevice(
          id: 'kid-redisc',
          name: 'Rediscover Kid',
          token: 'tok-redisc',
          localIpAddress: '192.168.1.20',
          lastSeen: DateTime(2026, 1, 1),
        ),
      );

      final discovery = _FixedDiscoveryService('192.168.1.99');
      final coordinator = DeviceRediscoveryCoordinator(
        discoveryService: discovery,
        pairingRepository: pairingRepo,
        cooldown: Duration.zero,
      );

      final requestedHosts = <String>[];
      final client = MockClient((req) async {
        requestedHosts.add(req.url.host);
        if (req.url.host == '192.168.1.20') {
          return http.Response('Offline', 500);
        }
        if (req.url.host == '192.168.1.99' && req.url.path == '/volume_report') {
          return http.Response(
            jsonEncode({
              'mediaVolume': 11,
              'ringtoneVolume': 9,
              'alarmVolume': 7,
              'isMuted': false,
              'isMusicActive': false,
            }),
            200,
          );
        }
        return http.Response('404', 404);
      });

      final repo = VolumeRepository(httpClient: client, rediscoveryCoordinator: coordinator)
        ..localIpAddress = '192.168.1.20';
      repo.setDiscoveryDependencies(
        lanDiscoveryService: discovery,
        pairingRepository: pairingRepo,
        deviceId: 'kid-redisc',
        rediscoveryCoordinator: coordinator,
      );

      await repo.requestVolumeReport('tok-redisc');
      // Allow unawaited rediscovery & follow-up requestVolumeReport to complete
      await Future.delayed(const Duration(milliseconds: 50));

      expect(repo.localIpAddress, '192.168.1.99');
      expect(repo.volumeState.mediaVolume, 11);
      expect(repo.isConnected, isTrue);
      expect(requestedHosts, containsAll(['192.168.1.20', '192.168.1.99']));
      repo.dispose();
    });
  });

  // =========================================================================
  // 2. VolumeControlScreen Widget Tests
  // =========================================================================
  group('VolumeControlScreen Coverage Widget Tests', () {
    testWidgets('Sliders roll back on setVolume failure and btn_mute_all mutes all streams', (tester) async {
      bool failSetVolume = true;
      String? lastStream;
      int? lastLevel;

      final client = MockClient((req) async {
        if (req.url.path == '/volume_report') {
          return http.Response(
            jsonEncode({
              'mediaVolume': 8,
              'ringtoneVolume': 6,
              'alarmVolume': 4,
              'maxMediaVolume': 15,
              'maxRingtoneVolume': 15,
              'maxAlarmVolume': 15,
              'isMuted': false,
              'isMusicActive': false,
              'timestamp': DateTime.now().millisecondsSinceEpoch,
            }),
            200,
          );
        }
        if (req.url.path == '/set_volume') {
          lastStream = req.url.queryParameters['stream'];
          lastLevel = int.tryParse(req.url.queryParameters['level'] ?? '');
          if (failSetVolume) {
            return http.Response('Failed', 500);
          }
          return http.Response(jsonEncode({'status': 'ok'}), 200);
        }
        return http.Response('404', 404);
      });

      final repo = VolumeRepository(httpClient: client);
      final device = PairedDevice(
        id: 'dev-1',
        name: 'Alex Tab',
        token: 'tok-1',
        localIpAddress: '192.168.1.50',
        lastSeen: DateTime.now(),
      );

      await http.runWithClient(() async {
        await tester.pumpWidget(
          _wrapWithProviders(
            MaterialApp(home: VolumeControlScreen(device: device)),
            volumeRepo: repo,
          ),
        );
        await tester.pumpAndSettle();

        expect(find.text('8/15'), findsOneWidget);

        // Trigger slider change & end while failing -> rolls back to 8/15
        final mediaSlider = tester.widget<Slider>(find.byType(Slider).first);
        mediaSlider.onChanged!(12.0);
        await tester.pump();
        expect(find.text('12/15'), findsOneWidget);

        mediaSlider.onChangeEnd!(12.0);
        await tester.pumpAndSettle();
        expect(lastStream, 'MEDIA');
        expect(lastLevel, 12);
        expect(find.text('8/15'), findsOneWidget);

        // Expand Other Volumes to access Mute All
        final expandBtn = find.byKey(const ValueKey('expand_other_volumes_button'));
        await tester.ensureVisible(expandBtn);
        await tester.tap(expandBtn);
        await tester.pumpAndSettle();

        // Tap Mute All on failure -> rolls back
        final muteBtn = find.byKey(const ValueKey('btn_mute_all'));
        await tester.ensureVisible(muteBtn);
        await tester.tap(muteBtn);
        await tester.pumpAndSettle();
        expect(lastStream, 'ALL');
        expect(lastLevel, 0);
        expect(find.text('8/15'), findsOneWidget);

        // Tap Mute All on success -> sets all to 0/15
        failSetVolume = false;
        await tester.tap(muteBtn);
        await tester.pumpAndSettle();
        expect(find.text('0/15'), findsNWidgets(3));

        await tester.pumpWidget(const SizedBox.shrink());
        await tester.pump();
      }, () => client);
    });

    testWidgets('Multi-kid switcher switches active kid and unpair dialog handles multi-kid and last-kid',
        (tester) async {
      final kid1 = PairedDevice(
        id: 'kid-1',
        name: 'Alex Tab',
        token: 'tok-1',
        localIpAddress: '192.168.1.10',
        lastSeen: DateTime.now(),
      );
      final kid2 = PairedDevice(
        id: 'kid-2',
        name: 'Emma Tab',
        token: 'tok-2',
        localIpAddress: '192.168.1.20',
        lastSeen: DateTime.now(),
      );

      final pairingRepo = PairingRepository();
      await pairingRepo.savePairedDevice(kid1);
      await pairingRepo.savePairedDevice(kid2);

      final client = MockClient((req) async {
        if (req.url.path == '/volume_report') {
          return http.Response(
            jsonEncode({
              'mediaVolume': 5,
              'ringtoneVolume': 5,
              'alarmVolume': 5,
              'isMuted': false,
              'isMusicActive': false,
            }),
            200,
          );
        }
        return http.Response('404', 404);
      });

      final repo = VolumeRepository(httpClient: client);

      await http.runWithClient(() async {
        await tester.pumpWidget(
          _wrapWithProviders(
            MaterialApp(home: VolumeControlScreen(device: kid1)),
            volumeRepo: repo,
          ),
        );
        await tester.pumpAndSettle();

        expect(find.text('Alex Tab'), findsOneWidget);
        expect(find.byKey(const ValueKey('btn_switch_kid')), findsOneWidget);

        // Switch from kid1 to kid2 via AppBar popup menu
        await tester.tap(find.byKey(const ValueKey('btn_switch_kid')));
        await tester.pumpAndSettle();
        await tester.tap(find.text('Emma Tab').last);
        await tester.pumpAndSettle();

        expect(find.text('Emma Tab'), findsOneWidget);

        // Open unpair dialog and Cancel
        await tester.tap(find.byIcon(Icons.delete_outline));
        await tester.pumpAndSettle();
        await tester.tap(find.text('Cancel'));
        await tester.pumpAndSettle();
        expect(find.text('Emma Tab'), findsOneWidget);

        // Confirm unpair -> switches back to remaining kid1
        await tester.tap(find.byIcon(Icons.delete_outline));
        await tester.pumpAndSettle();
        await tester.tap(find.text('Unpair'));
        await tester.pumpAndSettle();
        expect(find.text('Emma Tab was unpaired.'), findsOneWidget);
        expect(find.text('Alex Tab'), findsOneWidget);

        // Confirm unpair on last kid -> navigates to DeviceListScreen
        await tester.tap(find.byIcon(Icons.delete_outline));
        await tester.pumpAndSettle();
        await tester.tap(find.text('Unpair'));
        await tester.pumpAndSettle();
        expect(find.byType(DeviceListScreen), findsOneWidget);

        await tester.pumpWidget(const SizedBox.shrink());
        await tester.pump();
      }, () => client);
    });

    testWidgets('_triggerRefresh timeout and success snackbars and stop_audio_button failure snackbar', (tester) async {
      bool failAll = true;
      final client = MockClient((req) async {
        if (failAll) {
          return http.Response('Error', 500);
        }
        return http.Response(
          jsonEncode({
            'mediaVolume': 7,
            'ringtoneVolume': 5,
            'alarmVolume': 5,
            'isMuted': false,
            'isMusicActive': false,
            'timestamp': DateTime.now().millisecondsSinceEpoch,
          }),
          200,
        );
      });

      final repo = VolumeRepository(httpClient: client)
        ..volumeStateForTesting = VolumeState(
          mediaVolume: 5,
          ringtoneVolume: 5,
          alarmVolume: 5,
          isMusicActive: true,
          timestamp: DateTime.now().subtract(const Duration(minutes: 1)),
        );
      final device = PairedDevice(
        id: 'dev-1',
        name: 'Alex Tab',
        token: 'tok-1',
        localIpAddress: '192.168.1.50',
        lastSeen: DateTime.now(),
      );

      await http.runWithClient(() async {
        await tester.pumpWidget(
          _wrapWithProviders(
            MaterialApp(home: VolumeControlScreen(device: device)),
            volumeRepo: repo,
          ),
        );
        await tester.pump();

        // Tap stop_audio_button while failing -> errorStoppingPlayback snackbar
        final stopBtn = find.byKey(const ValueKey('stop_audio_button'));
        await tester.ensureVisible(stopBtn);
        await tester.tap(stopBtn);
        await tester.pumpAndSettle();
        expect(find.text('Error stopping playback.'), findsOneWidget);

        // Dismiss snackbar and trigger refresh timeout (8s)
        ScaffoldMessenger.of(tester.element(find.byType(VolumeControlScreen))).clearSnackBars();
        await tester.pump();

        final refreshBtn = find.byIcon(Icons.refresh);
        await tester.ensureVisible(refreshBtn);
        await tester.tap(refreshBtn);
        await tester.pump();
        await tester.pump(const Duration(seconds: 8));
        await tester.pump(const Duration(milliseconds: 200));
        expect(find.text('Update error: No response from device. Is the child online?'), findsOneWidget);

        // Now succeed on refresh -> statusUpdated snackbar
        ScaffoldMessenger.of(tester.element(find.byType(VolumeControlScreen))).clearSnackBars();
        await tester.pump();
        await tester.pump(const Duration(milliseconds: 500));
        failAll = false;
        await tester.tap(refreshBtn);
        await tester.pump();
        await tester.pump(const Duration(milliseconds: 500));
        expect(find.text('Status updated successfully!'), findsOneWidget);

        await tester.pumpWidget(const SizedBox.shrink());
        await tester.pump();
      }, () => client);
    });

    testWidgets('_P2PUpdateDialog validates IP and APK path and uploads APK over P2P', (tester) async {
      final tempApk = File('${Directory.systemTemp.path}/vol_p2p_test.apk');
      tempApk.writeAsBytesSync(utf8.encode('FAKE_APK_BYTES'));

      final client = MockClient((req) async {
        if (req.url.path.endsWith('/releases/latest')) {
          return http.Response(jsonEncode({'tag_name': 'v1.2.0', 'assets': []}), 200);
        }
        if (req.url.path == '/upload_update') {
          return http.Response('{"status":"ok"}', 200);
        }
        if (req.url.path == '/volume_report') {
          return http.Response(
            jsonEncode({'mediaVolume': 5, 'ringtoneVolume': 5, 'alarmVolume': 5}),
            200,
          );
        }
        return http.Response('404', 404);
      });

      final repo = VolumeRepository(httpClient: client);
      final device = PairedDevice(
        id: 'dev-1',
        name: 'Alex Tab',
        token: 'tok-1',
        localIpAddress: '192.168.1.50',
        lastSeen: DateTime.now(),
      );

      try {
        await http.runWithClient(() async {
          await tester.pumpWidget(
            _wrapWithProviders(
              MaterialApp(home: VolumeControlScreen(device: device)),
              volumeRepo: repo,
            ),
          );
          await tester.pumpAndSettle();

          // Open UpdateDialog from AppBar, then switch to manual P2P dialog
          await tester.tap(find.byKey(const ValueKey('btn_app_updates')));
          await tester.pump();
          await tester.pump(const Duration(milliseconds: 300));
          await tester.tap(find.byKey(const ValueKey('btn_manual_p2p_transfer')));
          await tester.pump();
          await tester.pump(const Duration(milliseconds: 300));

          expect(find.text('P2P Wi-Fi Update'), findsOneWidget);

          // 1. Empty IP validation
          final ipField = find.byType(TextField).first;
          await tester.enterText(ipField, '');
          await tester.tap(find.text('Transfer update'));
          await tester.pump();
          expect(find.text('Please enter the child device IP address.'), findsOneWidget);

          // 2. Missing APK validation
          await tester.enterText(ipField, '192.168.1.50');
          final pathField = find.byType(TextField).at(1);
          await tester.enterText(pathField, '/nonexistent/missing.apk');
          await tester.tap(find.text('Transfer update'));
          await tester.pump();
          expect(find.textContaining('No valid APK found'), findsOneWidget);

          // 3. Valid APK upload via P2P
          await tester.enterText(pathField, tempApk.path);
          await tester.pump();
          await tester.tap(find.text('Transfer update'));
          await tester.pump();
          for (int i = 0; i < 20; i++) {
            await tester.runAsync(() => Future.delayed(const Duration(milliseconds: 50)));
            await tester.pump();
            if (find.text('Update transferred successfully! Installation started.').evaluate().isNotEmpty) {
              break;
            }
          }
          expect(find.text('Update transferred successfully! Installation started.'), findsOneWidget);

          await tester.tap(find.text('Close'));
          await tester.pump();
          await tester.pump(const Duration(milliseconds: 300));

          await tester.pumpWidget(const SizedBox.shrink());
          await tester.pump();
        }, () => client);
      } finally {
        if (tempApk.existsSync()) {
          tempApk.deleteSync();
        }
      }
    });

    testWidgets('Quick Actions navigate to BedtimeScheduleScreen, ScreenshotScreen, CallsScreen, and ChatsScreen',
        (tester) async {
      final client = MockClient((req) async {
        if (req.url.path == '/volume_report') {
          return http.Response(
            jsonEncode({'mediaVolume': 5, 'ringtoneVolume': 5, 'alarmVolume': 5}),
            200,
          );
        }
        return http.Response('{}', 200);
      });

      final repo = VolumeRepository(httpClient: client);
      final device = PairedDevice(
        id: 'dev-qa',
        name: 'Quick Action Kid',
        token: 'tok-qa',
        localIpAddress: '192.168.1.60',
        lastSeen: DateTime.now(),
      );

      await http.runWithClient(() async {
        await tester.pumpWidget(
          _wrapWithProviders(
            MaterialApp(home: VolumeControlScreen(device: device)),
            volumeRepo: repo,
          ),
        );
        await tester.pumpAndSettle();

        // ScreenshotScreen (on Focus tab)
        await tester.tap(find.text('Screenshot & Camera'));
        await tester.pumpAndSettle();
        expect(find.byType(ScreenshotScreen), findsOneWidget);
        Navigator.of(tester.element(find.byType(ScreenshotScreen))).pop();
        await tester.pumpAndSettle();

        // Switch to Overview tab for Bedtime, Calls, and Chats
        await tester.tap(find.byKey(const ValueKey('dashboard_tab_overview')));
        await tester.pumpAndSettle();

        // BedtimeScheduleScreen
        await tester.ensureVisible(find.text('Bedtime & Wi-Fi'));
        await tester.tap(find.text('Bedtime & Wi-Fi'));
        await tester.pumpAndSettle();
        expect(find.byType(BedtimeScheduleScreen), findsOneWidget);
        Navigator.of(tester.element(find.byType(BedtimeScheduleScreen))).pop();
        await tester.pumpAndSettle();

        // CallsScreen
        await tester.ensureVisible(find.byKey(const ValueKey('action_calls_button')));
        await tester.tap(find.byKey(const ValueKey('action_calls_button')));
        await tester.pumpAndSettle();
        expect(find.byType(CallsScreen), findsOneWidget);
        Navigator.of(tester.element(find.byType(CallsScreen))).pop();
        await tester.pumpAndSettle();

        // ChatsScreen
        await tester.ensureVisible(find.byKey(const ValueKey('action_chats_button')));
        await tester.tap(find.byKey(const ValueKey('action_chats_button')));
        await tester.pumpAndSettle();
        expect(find.byType(ChatsScreen), findsOneWidget);
        Navigator.of(tester.element(find.byType(ChatsScreen))).pop();
        await tester.pumpAndSettle();

        await tester.pumpWidget(const SizedBox.shrink());
        await tester.pump();
      }, () => client);
    });
  });

  // =========================================================================
  // 3. UpdaterService, P2PUpdaterService, UpdateDialog
  // =========================================================================
  group('UpdaterService & P2PUpdaterService Coverage Tests', () {
    test('getLocalVersionCode returns channel int and falls back to 1 on error', () async {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(updaterChannel, (call) async {
        if (call.method == 'getAppVersionCode') return 77;
        return null;
      });
      expect(await UpdaterService.getLocalVersionCode(), 77);

      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(updaterChannel, (call) async {
        throw PlatformException(code: 'ERR');
      });
      expect(await UpdaterService.getLocalVersionCode(), 1);
    });

    test('isNewerVersion handles +build suffix, 2-part versions, and malformed versions', () {
      expect(UpdaterService.isNewerVersion('v1.2.0+5', '1.1.9+10'), isTrue);
      expect(UpdaterService.isNewerVersion('1.1.9+20', '1.1.9+1'), isFalse);
      expect(UpdaterService.isNewerVersion('1.2', '1.1.9'), isTrue);
      expect(UpdaterService.isNewerVersion('1.1', '1.1.9'), isFalse);
      expect(UpdaterService.isNewerVersion('malformed', '1.1.9'), isFalse);
      expect(UpdaterService.isNewerVersion('1.2.0', 'bad'), isTrue);
    });

    test('fetchLatestRelease falls back on timeout, exception, and malformed JSON', () async {
      final timeoutRes = await UpdaterService.fetchLatestRelease(
        client: MockClient((_) async => throw TimeoutException('timeout')),
      );
      expect(timeoutRes?.tagName, UpdaterService.fallbackTagName);

      final malformedRes = await UpdaterService.fetchLatestRelease(
        client: MockClient((_) async => http.Response('not-json', 200)),
      );
      expect(malformedRes?.tagName, UpdaterService.fallbackTagName);

      final errRes = await UpdaterService.fetchLatestRelease(
        client: MockClient((_) async => throw const SocketException('offline')),
      );
      expect(errRes?.tagName, UpdaterService.fallbackTagName);
    });

    test('downloadAndInstallParentApk returns installFailed when native installer returns false or throws', () async {
      final apkBytes = utf8.encode('APK');
      final okDownloadClient = MockClient(
        (_) async => http.Response.bytes(apkBytes, 200, headers: {'content-length': '${apkBytes.length}'}),
      );

      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(updaterChannel, (call) async {
        if (call.method == 'installApk') return false;
        return null;
      });
      final falseRes = await UpdaterService.downloadAndInstallParentApk(
        apkUrl: 'https://example.com/p.apk',
        onProgress: (_) {},
        client: okDownloadClient,
      );
      expect(falseRes.status, InstallStatus.installFailed);

      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(updaterChannel, (call) async {
        if (call.method == 'installApk') throw StateError('unexpected');
        return null;
      });
      final throwRes = await UpdaterService.downloadAndInstallParentApk(
        apkUrl: 'https://example.com/p.apk',
        onProgress: (_) {},
        client: okDownloadClient,
      );
      expect(throwRes.status, InstallStatus.installFailed);
    });

    test('P2PUpdaterService.pushUpdateToChild handles missing/empty APK, fallback token, 401/500/timeout, X-File-Name',
        () async {
      final serviceNoFile = P2PUpdaterService(client: MockClient((_) async => http.Response('ok', 200)));
      expect(
        () => serviceNoFile.pushUpdateToChild(
          childLocalIp: '192.168.1.50',
          apkFilePath: '/nonexistent/missing_file.apk',
          onProgress: (_) {},
        ),
        throwsA(isA<FileSystemException>()),
      );

      final emptyFile = File('${Directory.systemTemp.path}/empty_p2p_test.apk');
      await emptyFile.writeAsBytes(const []);
      final validFile = File('${Directory.systemTemp.path}/my_child_app.apk');
      await validFile.writeAsBytes(utf8.encode('VALID_APK_CONTENT'));

      try {
        // Empty APK throws
        expect(
          () => serviceNoFile.pushUpdateToChild(
            childLocalIp: '192.168.1.50',
            apkFilePath: emptyFile.path,
            onProgress: (_) {},
          ),
          throwsA(isA<Exception>()),
        );

        // Fallback token from PairingRepository + X-File-Name check
        await PairingRepository().savePairedDevice(
          PairedDevice(
            id: 'dev-p2p',
            name: 'Kid Tab',
            token: 'repo-fallback-tok',
            localIpAddress: '192.168.1.50',
            lastSeen: DateTime.now(),
          ),
        );

        String? seenToken;
        String? seenFileName;
        final okService = P2PUpdaterService(
          client: MockClient((req) async {
            seenToken = req.headers['X-Buddy-Token'];
            seenFileName = req.headers['X-File-Name'];
            return http.Response('{"status":"ok"}', 200);
          }),
        );
        final ok = await okService.pushUpdateToChild(
          childLocalIp: '192.168.1.50',
          apkFilePath: validFile.path,
          onProgress: (_) {},
        );
        expect(ok, isTrue);
        expect(seenToken, 'repo-fallback-tok');
        expect(seenFileName, 'my_child_app.apk');

        // 401 & 500 throw HttpException
        for (final code in [401, 500]) {
          final errService = P2PUpdaterService(
            client: MockClient((_) async => http.Response('Fail', code)),
          );
          await expectLater(
            errService.pushUpdateToChild(
              childLocalIp: '192.168.1.50',
              apkFilePath: validFile.path,
              authToken: 'tok',
              onProgress: (_) {},
            ),
            throwsA(isA<HttpException>()),
          );
        }

        // Timeout throws
        final timeoutService = P2PUpdaterService(
          client: MockClient((_) async => throw TimeoutException('timeout')),
        );
        await expectLater(
          timeoutService.pushUpdateToChild(
            childLocalIp: '192.168.1.50',
            apkFilePath: validFile.path,
            authToken: 'tok',
            onProgress: (_) {},
          ),
          throwsA(isA<TimeoutException>()),
        );
      } finally {
        if (await emptyFile.exists()) await emptyFile.delete();
        if (await validFile.exists()) await validFile.delete();
      }
    });

    test('P2PUpdaterService.triggerChildDirectUpdate handles null URL, fallback token, 401/500/exception & pickApkFile PlatformException',
        () async {
      await PairingRepository().savePairedDevice(
        PairedDevice(
          id: 'dev-direct',
          name: 'Kid Tab',
          token: 'direct-fallback-tok',
          localIpAddress: '192.168.1.77',
          lastSeen: DateTime.now(),
        ),
      );

      String? capturedToken;
      String? capturedBody;
      final okService = P2PUpdaterService(
        client: MockClient((req) async {
          capturedToken = req.headers['X-Buddy-Token'];
          capturedBody = req.body;
          return http.Response('{"status":"ok"}', 200);
        }),
      );
      expect(await okService.triggerChildDirectUpdate(childLocalIp: '192.168.1.77'), isTrue);
      expect(capturedToken, 'direct-fallback-tok');
      expect(capturedBody, isEmpty);

      for (final code in [401, 500]) {
        final errService = P2PUpdaterService(client: MockClient((_) async => http.Response('Err', code)));
        expect(await errService.triggerChildDirectUpdate(childLocalIp: '192.168.1.77', authToken: 't'), isFalse);
      }

      final excService = P2PUpdaterService(client: MockClient((_) async => throw Exception('net')));
      expect(await excService.triggerChildDirectUpdate(childLocalIp: '192.168.1.77', authToken: 't'), isFalse);

      // pickApkFile PlatformException
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(updaterChannel, (call) async {
        throw PlatformException(code: 'PICK_ERR', message: 'Denied');
      });
      await expectLater(P2PUpdaterService().pickApkFile(), throwsA(isA<PlatformException>()));
    });

    testWidgets('UpdaterService.showUpdateDialog opens UpdateDialog and UpdateDialog covers auto-IP, upToDate, errors, and buttons',
        (tester) async {
      await PairingRepository().savePairedDevice(
        PairedDevice(
          id: 'dev-upd',
          name: 'Kid Tab',
          token: 'tok-upd',
          localIpAddress: '192.168.1.88',
          lastSeen: DateTime.now(),
        ),
      );

      bool manualP2pCalled = false;
      bool failDownloads = false;

      final client = MockClient((req) async {
        if (req.url.path.endsWith('/releases/latest')) {
          return http.Response(
            jsonEncode({
              'tag_name': UpdaterService.fallbackTagName,
              'body': '',
              'html_url': 'https://github.com/schdef/familylink-buddy/releases',
              'assets': [
                {'name': 'parent-app-release.apk', 'browser_download_url': 'https://example.com/p.apk'},
                {'name': 'child-app-release.apk', 'browser_download_url': 'https://example.com/c.apk'},
              ],
            }),
            200,
          );
        }
        if (failDownloads) {
          return http.Response('Server Error', 500);
        }
        if (req.url.path.contains('c.apk')) {
          return http.Response.bytes(utf8.encode('CHILD_APK'), 200, headers: {'content-length': '9'});
        }
        if (req.url.path == '/upload_update') {
          return http.Response('{"status":"ok"}', 200);
        }
        if (req.url.path == '/trigger_update') {
          return http.Response('Err', 500);
        }
        return http.Response('404', 404);
      });

      await tester.pumpWidget(
        MaterialApp(
          home: Builder(
            builder: (ctx) => Scaffold(
              body: ElevatedButton(
                onPressed: () => UpdaterService.showUpdateDialog(
                  ctx,
                  client: client,
                  onOpenManualP2p: () => manualP2pCalled = true,
                ),
                child: const Text('Open Updates'),
              ),
            ),
          ),
        ),
      );

      await tester.tap(find.text('Open Updates'));
      await tester.pumpAndSettle();

      // Auto-populated IP from PairingRepository & upToDate banner
      expect(find.byType(UpdateDialog), findsOneWidget);
      expect(find.text('You are using the latest version'), findsOneWidget);
      final ipField = tester.widget<TextField>(find.byType(TextField));
      expect(ipField.controller?.text, '192.168.1.88');

      // Child P2P validation when IP cleared
      await tester.enterText(find.byType(TextField), '');
      await tester.tap(find.byKey(const ValueKey('btn_update_child_app')));
      await tester.pumpAndSettle();
      expect(find.text('Please enter the child device IP address.'), findsOneWidget);

      // Child P2P success
      await tester.enterText(find.byType(TextField), '192.168.1.88');
      await tester.runAsync(() async {
        await tester.tap(find.byKey(const ValueKey('btn_update_child_app')));
        int waited = 0;
        while (find.text('Update pushed to Child Tablet! Installing...').evaluate().isEmpty && waited < 40) {
          await Future.delayed(const Duration(milliseconds: 50));
          waited++;
        }
      });
      await tester.pumpAndSettle();
      expect(find.text('Update pushed to Child Tablet! Installing...'), findsOneWidget);

      // Download failure -> shows downloadFailed & direct update button, then test direct update failure & validation
      failDownloads = true;
      await tester.runAsync(() async {
        await tester.tap(find.byKey(const ValueKey('btn_update_child_app')));
        int waited = 0;
        while (find.byKey(const ValueKey('btn_trigger_direct_tablet_download')).evaluate().isEmpty && waited < 40) {
          await Future.delayed(const Duration(milliseconds: 50));
          waited++;
        }
      });
      await tester.pumpAndSettle();
      expect(find.text('Failed to download update file'), findsOneWidget);

      // Direct tablet update fails (HTTP 500) -> shows updateError
      await tester.runAsync(() async {
        await tester.tap(find.byKey(const ValueKey('btn_trigger_direct_tablet_download')));
        int waited = 0;
        while (find.text('Failed to download update').evaluate().isEmpty && waited < 40) {
          await Future.delayed(const Duration(milliseconds: 50));
          waited++;
        }
      });
      await tester.pumpAndSettle();
      expect(find.text('Failed to download update'), findsOneWidget);

      // Direct tablet update validation when IP cleared
      await tester.enterText(find.byType(TextField), '');
      await tester.tap(find.byKey(const ValueKey('btn_trigger_direct_tablet_download')));
      await tester.pumpAndSettle();
      expect(find.text('Please enter the child device IP address.'), findsOneWidget);

      // Parent update failure (HTTP 500)
      await tester.runAsync(() async {
        await tester.tap(find.byKey(const ValueKey('btn_update_parent_app')));
        int waited = 0;
        while (find.text('Failed to download update').evaluate().isEmpty && waited < 40) {
          await Future.delayed(const Duration(milliseconds: 50));
          waited++;
        }
      });
      await tester.pumpAndSettle();
      expect(find.text('Failed to download update'), findsOneWidget);

      // Manual P2P button invokes callback and pops dialog
      await tester.tap(find.byKey(const ValueKey('btn_manual_p2p_transfer')));
      await tester.pumpAndSettle();
      expect(manualP2pCalled, isTrue);
      expect(find.byType(UpdateDialog), findsNothing);

      // Reopen and verify Cancel closes dialog
      await tester.tap(find.text('Open Updates'));
      await tester.pumpAndSettle();
      expect(find.byType(UpdateDialog), findsOneWidget);
      await tester.tap(find.text('Cancel'));
      await tester.pumpAndSettle();
      expect(find.byType(UpdateDialog), findsNothing);
    });
  });
}
