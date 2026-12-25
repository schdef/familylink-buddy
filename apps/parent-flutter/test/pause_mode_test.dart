import 'dart:convert';
import 'dart:io';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:provider/provider.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'package:parent_app/backup/settings_backup_service.dart';
import 'package:parent_app/l10n/app_strings.dart';
import 'package:parent_app/pairing/device_list_screen.dart';
import 'package:parent_app/pairing/pairing_repository.dart';
import 'package:parent_app/pause_mode/pause_mode_model.dart';
import 'package:parent_app/pause_mode/pause_mode_repository.dart';
import 'package:parent_app/pause_mode/pause_mode_sheet.dart';
import 'package:parent_app/volume/volume_control_screen.dart';
import 'package:parent_app/volume/volume_repository.dart';

class _PauseMockPairingRepository extends PairingRepository {
  final List<PairedDevice> devices;

  _PauseMockPairingRepository(this.devices, {super.httpClient});

  @override
  Future<List<PairedDevice>> loadPairedDevices() async => List.of(devices);

  @override
  Future<List<PairedDevice>> loadAllPairedDevices() async => List.of(devices);

  @override
  Future<PairedDevice?> loadPairedDevice() async =>
      devices.isNotEmpty ? devices.first : null;
}

void main() {
  final deviceA = PairedDevice(
    id: 'tablet-mia',
    name: 'Mia Tablet',
    token: 'sec_mia_token',
    localIpAddress: '192.168.1.41',
    port: 8085,
    lastSeen: DateTime(2026, 12, 25, 12, 0),
  );

  final deviceB = PairedDevice(
    id: 'tablet-leo',
    name: 'Leo Tablet',
    token: 'sec_leo_token',
    localIpAddress: '192.168.1.42',
    port: 8085,
    lastSeen: DateTime(2026, 12, 25, 12, 0),
  );

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    AppStrings.manualLocale = const Locale('en');
  });

  tearDown(() {
    AppStrings.manualLocale = null;
  });

  group('PauseModeState, VolumeState & PairingRepository Unit Tests', () {
    test('PauseModeState.fromJson parses nested GET /pause_mode payload', () {
      final now = DateTime(2026, 12, 25, 18, 0);
      final endsAt = now.add(const Duration(minutes: 30)).millisecondsSinceEpoch;

      final state = PauseModeState.fromJson({
        'status': 'success',
        'pauseMode': {
          'isActive': true,
          'label': 'Dinner',
          'preset': 'dinner',
          'startsAtMillis': now.millisecondsSinceEpoch,
          'endsAtMillis': endsAt,
          'remainingSeconds': 1800,
          'allowLearningApps': false,
        },
      });

      expect(state.isActive, isTrue);
      expect(state.label, 'Dinner');
      expect(state.preset, 'dinner');
      expect(state.endsAtMillis, endsAt);
      expect(state.remainingSeconds, 1800);
      expect(state.allowLearningApps, isFalse);
      expect(state.isCurrentlyActive(now: now), isTrue);
      expect(state.computedRemainingMinutes(now: now), 30);

      // Expired after endsAt
      final expired = now.add(const Duration(minutes: 31));
      expect(state.isCurrentlyActive(now: expired), isFalse);
      expect(state.computedRemainingMinutes(now: expired), 0);
    });

    test('PauseModeState.fromJson parses flat /status & /volume_report fields', () {
      final now = DateTime(2026, 12, 25, 16, 0);
      final endsAt = now.add(const Duration(minutes: 45, seconds: 10)).millisecondsSinceEpoch;

      final state = PauseModeState.fromJson({
        'status': 'online',
        'pauseActive': true,
        'pauseLabel': 'Homework',
        'pausePreset': 'homework',
        'pauseEndsAtMillis': endsAt,
        'pauseRemainingSeconds': 2710,
        'pauseAllowLearning': true,
      });

      expect(state.isActive, isTrue);
      expect(state.label, 'Homework');
      expect(state.preset, 'homework');
      expect(state.allowLearningApps, isTrue);
      expect(state.isCurrentlyActive(now: now), isTrue);
      expect(state.computedRemainingMinutes(now: now), 46);
    });

    test('VolumeState.fromJson defaults pause fields and parses active pause', () {
      final legacy = VolumeState.fromJson({'mediaVolume': 7});
      expect(legacy.pauseActive, isFalse);
      expect(legacy.pauseLabel, '');
      expect(legacy.pausePreset, 'custom');
      expect(legacy.pauseEndsAtMillis, 0);
      expect(legacy.pauseRemainingSeconds, 0);
      expect(legacy.pauseAllowLearning, isFalse);

      final endsAt = DateTime.now()
          .add(const Duration(minutes: 25))
          .millisecondsSinceEpoch;
      final active = VolumeState.fromJson({
        'mediaVolume': 7,
        'pauseActive': true,
        'pauseLabel': 'Dinner',
        'pausePreset': 'dinner',
        'pauseEndsAtMillis': endsAt,
        'pauseRemainingSeconds': 1500,
        'pauseAllowLearning': false,
      });
      expect(active.pauseActive, isTrue);
      expect(active.pauseLabel, 'Dinner');
      expect(active.pausePreset, 'dinner');
      expect(active.pauseEndsAtMillis, endsAt);
      expect(active.pauseRemainingSeconds, 1500);
      expect(active.pauseAllowLearning, isFalse);
      expect(active.pauseModeState.isCurrentlyActive(), isTrue);
    });

    test('PairingRepository.getCachedPauseSummary parses cached /status payload', () async {
      final endsAt = DateTime.now()
          .add(const Duration(minutes: 20))
          .millisecondsSinceEpoch;
      final repo = PairingRepository(
        httpClient: MockClient((_) async {
          return http.Response(
            jsonEncode({
              'status': 'online',
              'pauseActive': true,
              'pauseLabel': 'Homework',
              'pausePreset': 'homework',
              'pauseEndsAtMillis': endsAt,
              'pauseRemainingSeconds': 1200,
              'pauseAllowLearning': true,
            }),
            200,
          );
        }),
      );

      expect(repo.getCachedPauseSummary('192.168.1.41', 8085).isActive, isFalse);

      final ok = await repo.verifyDeviceConnectivity(
        '192.168.1.41',
        8085,
        deviceA.token,
      );
      expect(ok, isTrue);

      final summary = repo.getCachedPauseSummary('192.168.1.41', 8085);
      expect(summary.isActive, isTrue);
      expect(summary.preset, 'homework');
      expect(summary.allowLearningApps, isTrue);
      expect(summary.isCurrentlyActive(), isTrue);
    });
  });

  group('PauseModeRepository HTTP & Fan-Out Tests', () {
    test('single-device activatePause and resumeDevices send X-Buddy-Token and contract JSON', () async {
      final capturedRequests = <http.Request>[];
      final endsAt = DateTime.now()
          .add(const Duration(minutes: 30))
          .millisecondsSinceEpoch;

      final client = MockClient((request) async {
        capturedRequests.add(request);
        if (request.url.path == '/pause_mode') {
          return http.Response(
            jsonEncode({
              'status': 'success',
              'pauseMode': {
                'isActive': true,
                'label': 'Dinner',
                'preset': 'dinner',
                'startsAtMillis': endsAt - 1800000,
                'endsAtMillis': endsAt,
                'remainingSeconds': 1800,
                'allowLearningApps': false,
              },
            }),
            200,
          );
        }
        if (request.url.path == '/resume_mode') {
          return http.Response(jsonEncode({'status': 'success'}), 200);
        }
        return http.Response('Not Found', 404);
      });

      final repo = PauseModeRepository(client: client);
      final pauseResult = await repo.activatePause(
        devices: [deviceA],
        durationMinutes: 30,
        preset: 'dinner',
        label: 'Dinner',
        allowLearningApps: false,
        stopAudio: true,
      );

      expect(pauseResult.allSucceeded, isTrue);
      expect(pauseResult.successCount, 1);
      expect(pauseResult.failureCount, 0);
      expect(repo.stateForDevice(deviceA.token)?.isCurrentlyActive(), isTrue);

      expect(capturedRequests, hasLength(1));
      final req = capturedRequests.first;
      expect(req.method, 'POST');
      expect(req.url.toString(), 'http://192.168.1.41:8085/pause_mode');
      expect(req.headers['X-Buddy-Token'], deviceA.token);
      expect(jsonDecode(req.body), {
        'durationMinutes': 30,
        'label': 'Dinner',
        'preset': 'dinner',
        'allowLearningApps': false,
        'stopAudio': true,
      });

      final resumeResult = await repo.resumeDevices(devices: [deviceA]);
      expect(resumeResult.allSucceeded, isTrue);
      expect(repo.stateForDevice(deviceA.token)?.isCurrentlyActive(), isFalse);
      expect(capturedRequests.last.url.path, '/resume_mode');
      expect(capturedRequests.last.headers['X-Buddy-Token'], deviceA.token);
      expect(capturedRequests.last.body, '{}');
    });

    test('multi-device household fan-out succeeds 2/2 concurrently', () async {
      final hitHosts = <String>[];
      final endsAt = DateTime.now()
          .add(const Duration(minutes: 60))
          .millisecondsSinceEpoch;

      final client = MockClient((request) async {
        hitHosts.add(request.url.host);
        return http.Response(
          jsonEncode({
            'status': 'success',
            'pauseMode': {
              'isActive': true,
              'label': 'Homework',
              'preset': 'homework',
              'startsAtMillis': endsAt - 3600000,
              'endsAtMillis': endsAt,
              'remainingSeconds': 3600,
              'allowLearningApps': true,
            },
          }),
          200,
        );
      });

      final repo = PauseModeRepository(client: client);
      final result = await repo.activatePause(
        devices: [deviceA, deviceB],
        durationMinutes: 60,
        preset: 'homework',
        label: 'Homework',
        allowLearningApps: true,
        stopAudio: true,
      );

      expect(hitHosts, containsAll(['192.168.1.41', '192.168.1.42']));
      expect(result.allSucceeded, isTrue);
      expect(result.anySucceeded, isTrue);
      expect(result.successCount, 2);
      expect(result.failureCount, 0);
      expect(repo.isDevicePaused(deviceA.token), isTrue);
      expect(repo.isDevicePaused(deviceB.token), isTrue);
    });

    test('partial failure returns clean HouseholdPauseResult without throwing', () async {
      final endsAt = DateTime.now()
          .add(const Duration(minutes: 30))
          .millisecondsSinceEpoch;

      final client = MockClient((request) async {
        if (request.url.host == '192.168.1.41') {
          return http.Response(
            jsonEncode({
              'status': 'success',
              'pauseMode': {
                'isActive': true,
                'label': 'Dinner',
                'preset': 'dinner',
                'startsAtMillis': endsAt - 1800000,
                'endsAtMillis': endsAt,
                'remainingSeconds': 1800,
                'allowLearningApps': false,
              },
            }),
            200,
          );
        }
        throw const SocketException('Host unreachable');
      });

      final repo = PauseModeRepository(client: client);
      final result = await repo.activatePause(
        devices: [deviceA, deviceB],
        durationMinutes: 30,
        preset: 'dinner',
        label: 'Dinner',
      );

      expect(result.allSucceeded, isFalse);
      expect(result.anySucceeded, isTrue);
      expect(result.successCount, 1);
      expect(result.failureCount, 1);
      expect(repo.isDevicePaused(deviceA.token), isTrue);
      expect(repo.isDevicePaused(deviceB.token), isFalse);
    });
  });

  group('Widget Integration Tests (DeviceListScreen, VolumeControlScreen, PauseModeSheet)', () {
    testWidgets(
      'DeviceListScreen Household Pause triggers fan-out Dinner/Homework, shows badges & Resume All',
      (tester) async {
        final pausePosts = <Map<String, dynamic>>[];
        final resumeHosts = <String>[];
        final endsAt = DateTime.now()
            .add(const Duration(minutes: 30))
            .millisecondsSinceEpoch;

        final pauseClient = MockClient((request) async {
          if (request.url.path == '/pause_mode') {
            final body = Map<String, dynamic>.from(jsonDecode(request.body) as Map);
            pausePosts.add({'host': request.url.host, 'body': body});
            return http.Response(
              jsonEncode({
                'status': 'success',
                'pauseMode': {
                  'isActive': true,
                  'label': body['label'],
                  'preset': body['preset'],
                  'startsAtMillis': endsAt - 1800000,
                  'endsAtMillis': endsAt,
                  'remainingSeconds': (body['durationMinutes'] as int) * 60,
                  'allowLearningApps': body['allowLearningApps'],
                },
              }),
              200,
            );
          }
          if (request.url.path == '/resume_mode') {
            resumeHosts.add(request.url.host);
            return http.Response(jsonEncode({'status': 'success'}), 200);
          }
          return http.Response(jsonEncode({'status': 'online'}), 200);
        });

        final statusClient = MockClient(
          (_) async => http.Response(jsonEncode({'status': 'online'}), 200),
        );
        final pairingRepo = _PauseMockPairingRepository(
          [deviceA, deviceB],
          httpClient: statusClient,
        );
        final pauseRepo = PauseModeRepository(client: pauseClient);
        final backupService = SettingsBackupService(useNativeStorage: false);

        await tester.pumpWidget(
          MultiProvider(
            providers: [
              ChangeNotifierProvider<PauseModeRepository>.value(value: pauseRepo),
              ChangeNotifierProvider<SettingsBackupService>.value(
                value: backupService,
              ),
            ],
            child: MaterialApp(
              theme: ThemeData.dark(useMaterial3: true),
              home: DeviceListScreen(
                repository: pairingRepo,
                autoRediscover: false,
              ),
            ),
          ),
        );
        await tester.pumpAndSettle();

        expect(find.byKey(const ValueKey('card_household_pause')), findsOneWidget);
        expect(find.byKey(const ValueKey('btn_household_resume_all')), findsNothing);

        // 1. Tap Dinner 30m -> fan-out allowLearningApps: false
        await tester.tap(find.byKey(const ValueKey('btn_household_pause_dinner')));
        await tester.pumpAndSettle();

        expect(pausePosts, hasLength(2));
        expect(
          pausePosts.every((p) => p['body']['preset'] == 'dinner' && p['body']['allowLearningApps'] == false),
          isTrue,
        );
        expect(find.byKey(ValueKey('badge_device_paused_${deviceA.id}')), findsOneWidget);
        expect(find.byKey(ValueKey('badge_device_paused_${deviceB.id}')), findsOneWidget);
        expect(find.byKey(const ValueKey('btn_household_resume_all')), findsOneWidget);
        expect(find.text('Paused 2 of 2 devices'), findsOneWidget);

        // 2. Tap Homework 60m -> fan-out allowLearningApps: true
        pausePosts.clear();
        await tester.tap(find.byKey(const ValueKey('btn_household_pause_homework')));
        await tester.pumpAndSettle();

        expect(pausePosts, hasLength(2));
        expect(
          pausePosts.every((p) => p['body']['preset'] == 'homework' && p['body']['allowLearningApps'] == true),
          isTrue,
        );

        // 3. Tap Resume All -> fan-out POST /resume_mode & badges disappear
        await tester.tap(find.byKey(const ValueKey('btn_household_resume_all')));
        await tester.pumpAndSettle();

        expect(resumeHosts, containsAll(['192.168.1.41', '192.168.1.42']));
        expect(find.byKey(ValueKey('badge_device_paused_${deviceA.id}')), findsNothing);
        expect(find.byKey(ValueKey('badge_device_paused_${deviceB.id}')), findsNothing);
        expect(find.byKey(const ValueKey('btn_household_resume_all')), findsNothing);
      },
    );

    testWidgets(
      'VolumeControlScreen shows Active Pause Banner, Resume Now, Quick Pause card & Overview action',
      (tester) async {
        final endsAt = DateTime.now()
            .add(const Duration(minutes: 45))
            .millisecondsSinceEpoch;
        var resumeCalled = false;

        final volumeRepo = VolumeRepository(
          httpClient: MockClient(
            (_) async => http.Response(
              jsonEncode({
                'mediaVolume': 6,
                'ringtoneVolume': 5,
                'alarmVolume': 8,
                'pauseActive': !resumeCalled,
                'pauseLabel': 'Homework',
                'pausePreset': 'homework',
                'pauseEndsAtMillis': endsAt,
                'pauseRemainingSeconds': 2700,
                'pauseAllowLearning': true,
              }),
              200,
            ),
          ),
        );

        final pauseRepo = PauseModeRepository(
          client: MockClient((request) async {
            if (request.url.path == '/resume_mode') {
              resumeCalled = true;
              return http.Response(jsonEncode({'status': 'success'}), 200);
            }
            return http.Response(jsonEncode({'status': 'success'}), 200);
          }),
        );

        await tester.pumpWidget(
          MultiProvider(
            providers: [
              ChangeNotifierProvider<VolumeRepository>.value(value: volumeRepo),
              ChangeNotifierProvider<PauseModeRepository>.value(value: pauseRepo),
            ],
            child: MaterialApp(
              theme: ThemeData.dark(useMaterial3: true),
              home: VolumeControlScreen(device: deviceA),
            ),
          ),
        );
        await tester.pumpAndSettle();

        // Focus tab shows active pause banner + learning badge + quick pause card
        expect(find.byKey(const ValueKey('banner_pause_mode_active')), findsOneWidget);
        expect(find.byKey(const ValueKey('badge_pause_learning_allowed')), findsOneWidget);
        expect(find.byKey(const ValueKey('btn_resume_pause_mode')), findsOneWidget);
        expect(find.byKey(const ValueKey('card_quick_pause_mode')), findsOneWidget);
        expect(find.byKey(const ValueKey('btn_quick_pause_dinner')), findsOneWidget);
        expect(find.byKey(const ValueKey('btn_quick_pause_homework')), findsOneWidget);
        expect(find.byKey(const ValueKey('btn_quick_pause_custom')), findsOneWidget);

        // Tap Resume Now -> POST /resume_mode and banner clears
        await tester.tap(find.byKey(const ValueKey('btn_resume_pause_mode')));
        await tester.pumpAndSettle();

        expect(resumeCalled, isTrue);
        expect(find.byKey(const ValueKey('banner_pause_mode_active')), findsNothing);

        // Switch to Overview tab -> Pause / Focus card present
        await tester.tap(find.byKey(const ValueKey('dashboard_tab_overview')));
        await tester.pumpAndSettle();
        expect(find.byKey(const ValueKey('action_pause_mode_button')), findsOneWidget);

        volumeRepo.stopPolling();
      },
    );

    testWidgets(
      'showPauseModeSheet respects 412x800 viewport with 48dp nav bar (keyboard closed & open) and preset switching',
      (tester) async {
        const double viewportWidth = 412.0;
        const double viewportHeight = 800.0;
        const double statusBarHeight = 24.0;
        const double navBarHeight = 48.0;
        const double keyboardHeight = 280.0;

        tester.view.physicalSize = const Size(viewportWidth, viewportHeight);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(() {
          tester.view.resetPhysicalSize();
          tester.view.resetDevicePixelRatio();
        });

        PauseModeSheetResult? capturedResult;

        Widget buildSheetHost(MediaQueryData mq) {
          return MaterialApp(
            theme: ThemeData(
              brightness: Brightness.dark,
              colorScheme: const ColorScheme.dark(
                primary: Color(0xFF6366F1),
                secondary: Color(0xFF8B5CF6),
                surface: Color(0xFF1E293B),
              ),
              useMaterial3: true,
            ),
            builder: (context, child) => MediaQuery(data: mq, child: child!),
            home: Builder(
              builder: (ctx) => Scaffold(
                body: Center(
                  child: ElevatedButton(
                    key: const ValueKey('btn_open_sheet'),
                    onPressed: () async {
                      capturedResult = await showPauseModeSheet(
                        context: ctx,
                        allDevices: [deviceA, deviceB],
                        currentDevice: deviceA,
                        initialScopeAll: false,
                      );
                    },
                    child: const Text('Open'),
                  ),
                ),
              ),
            ),
          );
        }

        // 1. Keyboard closed with 48dp virtual navigation bar
        await tester.pumpWidget(
          buildSheetHost(
            const MediaQueryData(
              size: Size(viewportWidth, viewportHeight),
              padding: EdgeInsets.only(top: statusBarHeight, bottom: navBarHeight),
              viewPadding: EdgeInsets.only(top: statusBarHeight, bottom: navBarHeight),
            ),
          ),
        );
        await tester.pumpAndSettle();

        await tester.tap(find.byKey(const ValueKey('btn_open_sheet')));
        await tester.pumpAndSettle();

        expect(tester.takeException(), isNull);
        final confirmBtn = find.byKey(const ValueKey('btn_confirm_pause_mode'));
        expect(confirmBtn, findsOneWidget);

        final confirmBottomClosed = tester.getBottomRight(confirmBtn).dy;
        expect(
          confirmBottomClosed,
          lessThanOrEqualTo(viewportHeight - navBarHeight),
          reason: 'Start Pause button must sit strictly above the 48dp virtual nav bar',
        );

        // Preset switching: tap Homework -> duration becomes 60 & allowLearningApps becomes true
        await tester.tap(find.byKey(const ValueKey('chip_pause_preset_homework')));
        await tester.pumpAndSettle();

        final durationField = tester.widget<TextField>(
          find.byKey(const ValueKey('input_pause_duration_minutes')),
        );
        expect(durationField.controller?.text, '60');

        final learningSwitch = tester.widget<SwitchListTile>(
          find.byKey(const ValueKey('switch_pause_allow_learning')),
        );
        expect(learningSwitch.value, isTrue);

        // Select All children scope & submit
        await tester.ensureVisible(find.byKey(const ValueKey('chip_pause_scope_all')));
        await tester.tap(find.byKey(const ValueKey('chip_pause_scope_all')));
        await tester.pumpAndSettle();

        await tester.tap(confirmBtn);
        await tester.pumpAndSettle();

        expect(capturedResult, isNotNull);
        expect(capturedResult!.preset, 'homework');
        expect(capturedResult!.durationMinutes, 60);
        expect(capturedResult!.allowLearningApps, isTrue);
        expect(capturedResult!.stopAudio, isTrue);
        expect(capturedResult!.applyToAll, isTrue);
        expect(capturedResult!.targetDevices, hasLength(2));

        // 2. Keyboard open (280dp) -> confirm button strictly above keyboard with zero overflow
        await tester.pumpWidget(
          buildSheetHost(
            const MediaQueryData(
              size: Size(viewportWidth, viewportHeight),
              padding: EdgeInsets.only(top: statusBarHeight, bottom: 0),
              viewPadding: EdgeInsets.only(top: statusBarHeight, bottom: navBarHeight),
              viewInsets: EdgeInsets.only(bottom: keyboardHeight),
            ),
          ),
        );
        await tester.pumpAndSettle();

        await tester.tap(find.byKey(const ValueKey('btn_open_sheet')));
        await tester.pumpAndSettle();

        expect(tester.takeException(), isNull);
        final confirmBottomOpen = tester.getBottomRight(
          find.byKey(const ValueKey('btn_confirm_pause_mode')),
        ).dy;
        expect(
          confirmBottomOpen,
          lessThanOrEqualTo(viewportHeight - keyboardHeight),
          reason: 'Start Pause button must sit strictly above the 280dp keyboard',
        );
        expect(
          confirmBottomOpen,
          greaterThan(viewportHeight - keyboardHeight - 40),
          reason: 'Start Pause button must not be double-padded when keyboard is open',
        );
      },
    );

    testWidgets(
      'VolumeControlScreen trusts fresher /volume_report pauseActive=false over stale cached PauseModeRepository state',
      (tester) async {
        final endsAt = DateTime.now()
            .add(const Duration(minutes: 30))
            .millisecondsSinceEpoch;
        final futureReportTimestamp = DateTime.now()
            .add(const Duration(seconds: 10))
            .millisecondsSinceEpoch;

        final pauseRepo = PauseModeRepository(
          client: MockClient(
            (_) async => http.Response(
              jsonEncode({
                'status': 'success',
                'pauseMode': {
                  'isActive': true,
                  'label': 'Dinner',
                  'preset': 'dinner',
                  'startsAtMillis': endsAt - 1800000,
                  'endsAtMillis': endsAt,
                  'remainingSeconds': 1800,
                  'allowLearningApps': false,
                },
              }),
              200,
            ),
          ),
        );

        // Seed PauseModeRepository with an active pause recorded "now"
        await pauseRepo.activatePause(
          devices: [deviceA],
          durationMinutes: 30,
          preset: 'dinner',
          label: 'Dinner',
        );
        expect(pauseRepo.isDevicePaused(deviceA.token), isTrue);

        // VolumeRepository returns a fresher report showing pauseActive: false
        final volumeRepo = VolumeRepository(
          httpClient: MockClient(
            (_) async => http.Response(
              jsonEncode({
                'mediaVolume': 5,
                'ringtoneVolume': 5,
                'alarmVolume': 5,
                'pauseActive': false,
                'timestamp': futureReportTimestamp,
              }),
              200,
            ),
          ),
        );

        await tester.pumpWidget(
          MultiProvider(
            providers: [
              ChangeNotifierProvider<VolumeRepository>.value(value: volumeRepo),
              ChangeNotifierProvider<PauseModeRepository>.value(value: pauseRepo),
            ],
            child: MaterialApp(
              theme: ThemeData.dark(useMaterial3: true),
              home: VolumeControlScreen(device: deviceA),
            ),
          ),
        );
        await tester.pumpAndSettle();

        expect(find.byKey(const ValueKey('banner_pause_mode_active')), findsNothing);
        volumeRepo.stopPolling();
      },
    );
  });
}
