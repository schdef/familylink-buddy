import 'dart:convert';
import 'dart:io';
import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:provider/provider.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'package:parent_app/alarm_clock/alarm_clock_config.dart';
import 'package:parent_app/alarm_clock/alarm_clock_repository.dart';
import 'package:parent_app/alarm_clock/alarm_clock_screen.dart';
import 'package:parent_app/app_limits/app_limits_model.dart';
import 'package:parent_app/app_limits/app_limits_repository.dart';
import 'package:parent_app/app_limits/app_limits_screen.dart';
import 'package:parent_app/backup/backup_settings_screen.dart';
import 'package:parent_app/backup/settings_backup_service.dart';
import 'package:parent_app/bedtime/bedtime_repository.dart';
import 'package:parent_app/bedtime/bedtime_schedule.dart';
import 'package:parent_app/bedtime/bedtime_schedule_screen.dart';
import 'package:parent_app/comms/calls_screen.dart';
import 'package:parent_app/comms/chats_screen.dart';
import 'package:parent_app/comms/comms_models.dart';
import 'package:parent_app/comms/comms_repository.dart';
import 'package:parent_app/comms/comms_screen.dart';
import 'package:parent_app/comms/walkie_talkie_audio_service.dart';
import 'package:parent_app/health/protection_health_model.dart';
import 'package:parent_app/health/protection_health_repository.dart';
import 'package:parent_app/health/protection_health_screen.dart';
import 'package:parent_app/l10n/app_strings.dart';
import 'package:parent_app/pairing/device_list_screen.dart';
import 'package:parent_app/pairing/lan_discovery_service.dart';
import 'package:parent_app/pairing/pairing_repository.dart';
import 'package:parent_app/pairing/pairing_screen.dart';
import 'package:parent_app/pause_mode/pause_mode_model.dart';
import 'package:parent_app/pause_mode/pause_mode_repository.dart';
import 'package:parent_app/screenshot/screenshot_model.dart';
import 'package:parent_app/screenshot/screenshot_repository.dart';
import 'package:parent_app/screenshot/screenshot_screen.dart';
import 'package:parent_app/time_bank/time_bank_repository.dart';
import 'package:parent_app/time_bank/time_bank_screen.dart';
import 'package:parent_app/updater/updater_service.dart';
import 'package:parent_app/volume/volume_control_screen.dart';
import 'package:parent_app/volume/volume_repository.dart';

String _resolveMaterialFontsDir() {
  final candidates = <String>[
    if ((Platform.environment['FLUTTER_ROOT'] ?? '').isNotEmpty)
      '${Platform.environment['FLUTTER_ROOT']}/bin/cache/artifacts/material_fonts',
    '${Platform.environment['HOME'] ?? ''}/flutter/bin/cache/artifacts/material_fonts',
    '/home/stefanheintz/flutter/bin/cache/artifacts/material_fonts',
  ];
  var dir = File(Platform.resolvedExecutable).parent;
  for (var i = 0; i < 6; i++) {
    candidates.add('${dir.path}/bin/cache/artifacts/material_fonts');
    if (dir.parent.path == dir.path) break;
    dir = dir.parent;
  }
  for (final path in candidates) {
    if (Directory(path).existsSync()) return path;
  }
  return candidates[1];
}

Future<void> loadRealFonts() async {
  final fontDir = _resolveMaterialFontsDir();

  final robotoLoader = FontLoader('Roboto');
  robotoLoader.addFont(File('$fontDir/Roboto-Regular.ttf').readAsBytes().then((b) => ByteData.view(b.buffer)));
  robotoLoader.addFont(File('$fontDir/Roboto-Bold.ttf').readAsBytes().then((b) => ByteData.view(b.buffer)));
  robotoLoader.addFont(File('$fontDir/Roboto-Medium.ttf').readAsBytes().then((b) => ByteData.view(b.buffer)));
  await robotoLoader.load();

  final iconLoader = FontLoader('MaterialIcons');
  iconLoader.addFont(File('$fontDir/MaterialIcons-Regular.otf').readAsBytes().then((b) => ByteData.view(b.buffer)));
  await iconLoader.load();
}

class TolerantGoldenComparator extends LocalFileComparator {
  final double tolerance;

  TolerantGoldenComparator(super.testFile, {this.tolerance = 0.01});

  @override
  Future<bool> compare(Uint8List imageBytes, Uri golden) async {
    final ComparisonResult result = await GoldenFileComparator.compareLists(
      imageBytes,
      await getGoldenBytes(golden),
    );
    if (!result.passed && result.diffPercent <= tolerance) {
      debugPrint(
        'A difference of ${(result.diffPercent * 100).toStringAsFixed(2)}% was found, acceptable within tolerance.',
      );
      return true;
    }
    if (!result.passed) {
      final String error = await generateFailureOutput(result, golden, basedir);
      throw FlutterError(error);
    }
    return result.passed;
  }
}

ThemeData get appDarkTheme => ThemeData(
  fontFamily: 'Roboto',
  brightness: Brightness.dark,
  primaryColor: const Color(0xFF6366F1),
  scaffoldBackgroundColor: const Color(0xFF0F172A),
  colorScheme: const ColorScheme.dark(
    primary: Color(0xFF6366F1),
    secondary: Color(0xFF10B981),
    surface: Color(0xFF1E293B),
  ),
  cardTheme: CardThemeData(
    color: const Color(0xFF1E293B),
    shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(16)),
    elevation: 0,
  ),
  useMaterial3: true,
);

final testDevice = PairedDevice(
  id: 'tablet_emma',
  name: "Emma's Tablet",
  token: 'sec_emma_token_123',
  localIpAddress: '192.168.1.150',
  port: 8085,
  lastSeen: DateTime(2026, 11, 21, 12, 0),
);

class TestCommsRepository extends CommsRepository {
  TestCommsRepository({super.httpClient});

  final DateTime _fixedLastSynced = DateTime(2026, 11, 15, 12, 0);

  @override
  DateTime? get lastSyncedAt => _fixedLastSynced;
}

class TestAudioService extends WalkieTalkieAudioService {
  @override
  Future<void> stopAudio() async {}

  @override
  Future<void> cancelRecording() async {}
}

class TestPairingRepository extends PairingRepository {
  @override
  Future<bool> verifyDeviceConnectivity(
    String ip,
    int port,
    String token, {
    http.Client? client,
    Duration timeout = const Duration(seconds: 7),
  }) async {
    return true;
  }
}

class NoOpBackupPlatformAdapter implements BackupPlatformAdapter {
  @override
  Future<Map<String, String>?> pickBackupFolder() async => null;

  @override
  Future<Map<String, dynamic>> writeBackupFile({
    required String fileName,
    required String content,
    String? treeUri,
    int maxKeep = 7,
  }) async =>
      const {'success': true, 'path': 'noop', 'rotatedDeleted': 0};

  @override
  Future<List<Map<String, dynamic>>> listBackupFiles({String? treeUri}) async =>
      const [];

  @override
  Future<String> readBackupFile(String uriOrPath) async => '';

  @override
  Future<Map<String, dynamic>?> exportBackupFile({
    required String fileName,
    required String content,
  }) async =>
      const {'success': true};

  @override
  Future<Map<String, String>?> pickAndReadBackupFile() async => null;
}

void main() {
  setUpAll(() async {
    TestWidgetsFlutterBinding.ensureInitialized();
    final currentComparator = goldenFileComparator as LocalFileComparator;
    goldenFileComparator = TolerantGoldenComparator(
      currentComparator.basedir.resolve('generate_readme_screenshots_test.dart'),
      tolerance: 0.01,
    );
  });

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    AppStrings.manualLocale = const Locale('en');
  });

  tearDown(() {
    AppStrings.manualLocale = null;
  });

  group('Generate README Screenshots', () {
    // 1. Parent Dashboard (VolumeControlScreen)
    testWidgets('parent_dashboard', (tester) async {
      await tester.runAsync(() async => await loadRealFonts());
      await tester.binding.setSurfaceSize(const Size(412, 892));
      addTearDown(() => tester.binding.setSurfaceSize(null));

      final volMockClient = MockClient((request) async {
        if (request.url.path == '/volume_report') {
          return http.Response(
            jsonEncode({
              'mediaVolume': 10,
              'ringtoneVolume': 7,
              'alarmVolume': 12,
              'maxMediaVolume': 15,
              'maxRingtoneVolume': 15,
              'maxAlarmVolume': 15,
              'isMuted': false,
              'isMusicActive': true,
              'mediaTitle': 'The Fox (What Does The Fox Say?)',
              'mediaArtist': 'Ylvis',
              'mediaPackage': 'com.spotify.music',
              'alarmEnabled': true,
              'alarmHour': 6,
              'alarmMinute': 45,
              'alarmDays': [1, 2, 3, 4, 5],
              'sharedPoolCategoryName': 'Games',
              'sharedPoolRemainingMinutes': 26,
              'sharedPoolTotalMinutes': 60,
              'sharedPoolTimeWindow': '15:00 – 19:00',
              'timestamp': DateTime(2026, 11, 21, 12, 0).millisecondsSinceEpoch,
            }),
            200,
            headers: {'content-type': 'application/json'},
          );
        }
        return http.Response('{"status":"ok"}', 200);
      });

      final volRepo = VolumeRepository(httpClient: volMockClient);
      volRepo.localIpAddress = testDevice.localIpAddress;
      volRepo.volumeStateForTesting = VolumeState(
        mediaVolume: 10,
        ringtoneVolume: 7,
        alarmVolume: 12,
        maxMediaVolume: 15,
        maxRingtoneVolume: 15,
        maxAlarmVolume: 15,
        isMuted: false,
        isMusicActive: true,
        mediaTitle: 'The Fox (What Does The Fox Say?)',
        mediaArtist: 'Ylvis',
        mediaPackage: 'com.spotify.music',
        alarmEnabled: true,
        alarmHour: 6,
        alarmMinute: 45,
        alarmDays: const [1, 2, 3, 4, 5],
        sharedPoolCategoryName: 'Games',
        sharedPoolRemainingMinutes: 26,
        sharedPoolTotalMinutes: 60,
        sharedPoolTimeWindow: '15:00 – 19:00',
        timestamp: DateTime(2026, 11, 21, 12, 0),
      );

      final pairingRepo = PairingRepository();
      await pairingRepo.savePairedDevice(testDevice);

      final lanDiscoveryService = LanDiscoveryService(client: volMockClient);
      final appLimitsRepo = AppLimitsRepository(httpClient: volMockClient);
      final bedtimeRepo = BedtimeRepository(httpClient: volMockClient);
      final screenshotRepo = ScreenshotRepository(httpClient: volMockClient);
      final commsRepo = CommsRepository(httpClient: volMockClient);
      final pauseRepo = PauseModeRepository(client: volMockClient);
      final healthRepo = ProtectionHealthRepository(httpClient: volMockClient);
      final backupService = SettingsBackupService(
        platformAdapter: NoOpBackupPlatformAdapter(),
        useNativeStorage: true,
        clock: () => DateTime(2026, 12, 25, 8, 30),
      );

      await tester.pumpWidget(
        MultiProvider(
          providers: [
            ChangeNotifierProvider<VolumeRepository>.value(value: volRepo),
            Provider<PairingRepository>.value(value: pairingRepo),
            Provider<LanDiscoveryService>.value(value: lanDiscoveryService),
            ChangeNotifierProvider<AppLimitsRepository>.value(value: appLimitsRepo),
            ChangeNotifierProvider<BedtimeRepository>.value(value: bedtimeRepo),
            ChangeNotifierProvider<ScreenshotRepository>.value(value: screenshotRepo),
            ChangeNotifierProvider<CommsRepository>.value(value: commsRepo),
            ChangeNotifierProvider<PauseModeRepository>.value(value: pauseRepo),
            ChangeNotifierProvider<ProtectionHealthRepository>.value(value: healthRepo),
            ChangeNotifierProvider<SettingsBackupService>.value(value: backupService),
          ],
          child: MaterialApp(
            debugShowCheckedModeBanner: false,
            locale: const Locale('en'),
            theme: appDarkTheme,
            home: VolumeControlScreen(device: testDevice),
          ),
        ),
      );

      await tester.pumpAndSettle();

      await expectLater(
        find.byType(MaterialApp),
        matchesGoldenFile('../../../docs/screenshots/parent_dashboard.png'),
      );

      volRepo.stopPolling();
      pauseRepo.dispose();
      healthRepo.dispose();
      backupService.dispose();
    });

    // 2. Communication & Calls Monitoring Screen (CallsScreen)
    testWidgets('parent_calls_monitoring', (tester) async {
      await tester.runAsync(() async => await loadRealFonts());
      await tester.binding.setSurfaceSize(const Size(412, 892));
      addTearDown(() => tester.binding.setSurfaceSize(null));

      final fixedDate = DateTime(2026, 11, 15);
      final sampleCalls = [
        CallRecord(
          id: 'call_1',
          phoneNumber: '+1 (555) 234-5678',
          contactName: 'Mom',
          callType: CallType.incoming,
          timestamp: DateTime(fixedDate.year, fixedDate.month, fixedDate.day, 11, 45).millisecondsSinceEpoch,
          durationSeconds: 252, // 4m 12s
        ),
        CallRecord(
          id: 'call_2',
          phoneNumber: '+1 (555) 876-5432',
          contactName: 'Dad',
          callType: CallType.outgoing,
          timestamp: DateTime(fixedDate.year, fixedDate.month, fixedDate.day, 10, 15).millisecondsSinceEpoch,
          durationSeconds: 165, // 2m 45s
        ),
        CallRecord(
          id: 'call_3',
          phoneNumber: '+1 (555) 345-6789',
          contactName: 'Grandma Helen',
          callType: CallType.incoming,
          timestamp: DateTime(fixedDate.year, fixedDate.month, fixedDate.day, 9, 0).millisecondsSinceEpoch,
          durationSeconds: 490, // 8m 10s
        ),
        CallRecord(
          id: 'call_4',
          phoneNumber: '+1 (555) 999-0000',
          contactName: null,
          callType: CallType.missed,
          timestamp: DateTime(fixedDate.year, fixedDate.month, fixedDate.day - 1, 16, 20).millisecondsSinceEpoch,
          durationSeconds: 0,
        ),
      ];

      final prefs = await SharedPreferences.getInstance();
      await prefs.setString(
        'comms_calls_${testDevice.id}',
        jsonEncode(sampleCalls.map((c) => c.toJson()).toList()),
      );
      await prefs.setInt(
        'comms_last_synced_${testDevice.id}',
        DateTime(fixedDate.year, fixedDate.month, fixedDate.day, 12, 0).millisecondsSinceEpoch,
      );

      final mockClient = MockClient((request) async {
        if (request.url.path == '/call_logs') {
          return http.Response(
            jsonEncode({'calls': sampleCalls.map((c) => c.toJson()).toList()}),
            200,
            headers: {'content-type': 'application/json'},
          );
        }
        if (request.url.path == '/chat_logs') {
          return http.Response(
            jsonEncode({'chats': []}),
            200,
            headers: {'content-type': 'application/json'},
          );
        }
        return http.Response('{"status":"ok"}', 200);
      });

      final commsRepo = TestCommsRepository(httpClient: mockClient);
      await commsRepo.loadCache(testDevice.id);

      await tester.pumpWidget(
        ChangeNotifierProvider<CommsRepository>.value(
          value: commsRepo,
          child: MaterialApp(
            debugShowCheckedModeBanner: false,
            locale: const Locale('en'),
            theme: appDarkTheme,
            home: CallsScreen(device: testDevice),
          ),
        ),
      );

      await tester.pumpAndSettle();

      await expectLater(
        find.byType(MaterialApp),
        matchesGoldenFile('../../../docs/screenshots/parent_calls_monitoring.png'),
      );
    });

    // 3. WhatsApp & SMS Messages Monitoring Screen (ChatsScreen)
    testWidgets('parent_chats_monitoring', (tester) async {
      await tester.runAsync(() async => await loadRealFonts());
      await tester.binding.setSurfaceSize(const Size(412, 892));
      addTearDown(() => tester.binding.setSurfaceSize(null));

      final fixedDate = DateTime(2026, 11, 15);
      final sampleChats = [
        ChatMessageRecord(
          id: 'chat_1',
          appPackage: 'com.whatsapp',
          appName: 'WhatsApp',
          senderOrChat: 'School Class 4B',
          text: "Don't forget to bring your art project tomorrow! 🎨",
          isOutgoing: false,
          timestamp: DateTime(fixedDate.year, fixedDate.month, fixedDate.day, 11, 30).millisecondsSinceEpoch,
        ),
        ChatMessageRecord(
          id: 'chat_2',
          appPackage: 'com.whatsapp',
          appName: 'WhatsApp',
          senderOrChat: 'Grandma Helen',
          text: 'Have fun at school today, my dear! ❤️',
          isOutgoing: false,
          timestamp: DateTime(fixedDate.year, fixedDate.month, fixedDate.day, 10, 15).millisecondsSinceEpoch,
        ),
        ChatMessageRecord(
          id: 'chat_3',
          appPackage: 'com.google.android.apps.messaging',
          appName: 'Messages',
          senderOrChat: 'Soccer Club',
          text: 'Training starts at 16:30 at field 2 today.',
          isOutgoing: false,
          timestamp: DateTime(fixedDate.year, fixedDate.month, fixedDate.day, 8, 45).millisecondsSinceEpoch,
        ),
      ];

      final prefs = await SharedPreferences.getInstance();
      await prefs.setString(
        'comms_chats_${testDevice.id}',
        jsonEncode(sampleChats.map((c) => c.toJson()).toList()),
      );
      await prefs.setInt(
        'comms_last_synced_${testDevice.id}',
        DateTime(fixedDate.year, fixedDate.month, fixedDate.day, 12, 0).millisecondsSinceEpoch,
      );

      final mockClient = MockClient((request) async {
        if (request.url.path == '/call_logs') {
          return http.Response(jsonEncode({'calls': []}), 200, headers: {'content-type': 'application/json'});
        }
        if (request.url.path == '/chat_logs') {
          return http.Response(
            jsonEncode({'chats': sampleChats.map((c) => c.toJson()).toList()}),
            200,
            headers: {'content-type': 'application/json'},
          );
        }
        return http.Response('{"status":"ok"}', 200);
      });

      final commsRepo = TestCommsRepository(httpClient: mockClient);
      await commsRepo.loadCache(testDevice.id);

      await tester.pumpWidget(
        ChangeNotifierProvider<CommsRepository>.value(
          value: commsRepo,
          child: MaterialApp(
            debugShowCheckedModeBanner: false,
            locale: const Locale('en'),
            theme: appDarkTheme,
            home: ChatsScreen(device: testDevice),
          ),
        ),
      );

      await tester.pumpAndSettle();

      await expectLater(
        find.byType(MaterialApp),
        matchesGoldenFile('../../../docs/screenshots/parent_chats_monitoring.png'),
      );
    });

    // 4. App Limits & Categories Screen (AppLimitsScreen)
    testWidgets('parent_app_limits', (tester) async {
      await tester.runAsync(() async => await loadRealFonts());
      await tester.binding.setSurfaceSize(const Size(412, 892));
      addTearDown(() => tester.binding.setSurfaceSize(null));

      final categories = [
        const AppCategoryRule(
          id: 'cat-games',
          name: 'Games & Entertainment',
          packageNames: [
            'com.roblox.client',
            'com.mojang.minecraftpe',
            'com.supercell.brawlstars',
          ],
          dailyLimitMinutes: 30,
          dailyLimitsByDay: {
            1: 30,
            2: 30,
            3: 30,
            4: 30,
            5: 30,
            6: 60,
            7: 60,
          },
          bonusMinutes: 15,
          usedMinutes: 15,
          timeWindowEnabled: true,
          allowedStartHour: 15,
          allowedStartMinute: 0,
          allowedEndHour: 19,
          allowedEndMinute: 0,
        ),
        const AppCategoryRule(
          id: 'cat-video',
          name: 'Video & Streaming',
          packageNames: [
            'com.google.android.apps.youtube.kids',
            'com.netflix.ninja',
            'com.disney.disneyplus',
          ],
          dailyLimitMinutes: 45,
          bonusMinutes: 0,
          usedMinutes: 30,
        ),
        const AppCategoryRule(
          id: 'cat-social',
          name: 'Social Media',
          packageNames: [
            'com.zhiliaoapp.musically',
          ],
          dailyLimitMinutes: 30,
          bonusMinutes: 0,
          usedMinutes: 15,
        ),
      ];

      final mockClient = MockClient((request) async {
        if (request.url.path == '/app_limits') {
          return http.Response(
            jsonEncode({
              'status': 'ok',
              'categories': categories.map((c) => c.toJson()).toList(),
              'blacklist': [],
            }),
            200,
            headers: {'content-type': 'application/json'},
          );
        }
        return http.Response('{"status":"ok"}', 200);
      });

      final appLimitsRepo = AppLimitsRepository(httpClient: mockClient);
      appLimitsRepo.state = AppLimitsState(
        categories: categories,
        installedApps: AppLimitsRepository.defaultInstalledApps,
        blacklistedPackages: const [],
      );

      final volRepo = VolumeRepository();
      volRepo.localIpAddress = testDevice.localIpAddress;

      await tester.pumpWidget(
        MultiProvider(
          providers: [
            ChangeNotifierProvider<AppLimitsRepository>.value(value: appLimitsRepo),
            ChangeNotifierProvider<VolumeRepository>.value(value: volRepo),
          ],
          child: MaterialApp(
            debugShowCheckedModeBanner: false,
            locale: const Locale('en'),
            theme: appDarkTheme,
            home: AppLimitsScreen(device: testDevice),
          ),
        ),
      );

      await tester.pumpAndSettle();

      // Switch to Categories tab to display the 3 active categories with limits and bonus buttons
      await tester.tap(find.byKey(const ValueKey('tab_categories')));
      await tester.pumpAndSettle();

      await expectLater(
        find.byType(MaterialApp),
        matchesGoldenFile('../../../docs/screenshots/parent_app_limits.png'),
      );

      appLimitsRepo.stopPolling();
    });

    // 5. Bedtime Schedule & Wi-Fi Automation Screen (BedtimeScheduleScreen)
    testWidgets('parent_bedtime', (tester) async {
      await tester.runAsync(() async => await loadRealFonts());
      await tester.binding.setSurfaceSize(const Size(412, 892));
      addTearDown(() => tester.binding.setSurfaceSize(null));

      const schedule = BedtimeSchedule(
        isEnabled: true,
        bedtimeHour: 20,
        bedtimeMinute: 30,
        wakeupHour: 7,
        wakeupMinute: 0,
        activeDays: [1, 2, 3, 4, 5],
        isCurrentlyBlocked: false,
      );

      final mockClient = MockClient((request) async {
        if (request.url.path == '/bedtime_schedule') {
          return http.Response(
            jsonEncode({'schedule': schedule.toJson()}),
            200,
            headers: {'content-type': 'application/json'},
          );
        }
        return http.Response('{"status":"ok"}', 200);
      });

      final bedtimeRepo = BedtimeRepository(httpClient: mockClient);
      bedtimeRepo.schedule = schedule;

      final volRepo = VolumeRepository();
      volRepo.localIpAddress = testDevice.localIpAddress;

      await tester.pumpWidget(
        MultiProvider(
          providers: [
            ChangeNotifierProvider<BedtimeRepository>.value(value: bedtimeRepo),
            ChangeNotifierProvider<VolumeRepository>.value(value: volRepo),
          ],
          child: MaterialApp(
            debugShowCheckedModeBanner: false,
            locale: const Locale('en'),
            theme: appDarkTheme,
            home: BedtimeScheduleScreen(device: testDevice),
          ),
        ),
      );

      await tester.pumpAndSettle();

      await expectLater(
        find.byType(MaterialApp),
        matchesGoldenFile('../../../docs/screenshots/parent_bedtime.png'),
      );

      bedtimeRepo.stopPolling();
    });

    // 6. Silent Camera & Remote Screenshots (ScreenshotScreen)
    testWidgets('parent_camera_screenshots', (tester) async {
      await tester.runAsync(() async => await loadRealFonts());
      await tester.binding.setSurfaceSize(const Size(412, 892));
      addTearDown(() => tester.binding.setSurfaceSize(null));

      const samplePngBase64 =
          'iVBORw0KGgoAAAANSUhEUgAAAAIAAAACCAYAAABytg0kAAAAFElEQVR42mNk+M9QzwAEjAwMDAwAFAkCA/s3LpYAAAAASUVORK5CYII=';

      final fixedDate = DateTime(2026, 11, 15);
      final sampleScreenshots = [
        ScreenshotItem(
          id: 'shot_1',
          timestamp: DateTime(fixedDate.year, fixedDate.month, fixedDate.day, 15, 30),
          base64Image: samplePngBase64,
          deviceModel: 'Samsung Galaxy Tab A9',
          foregroundApp: 'YouTube Kids',
          foregroundPackage: 'com.google.android.apps.youtube.kids',
        ),
        ScreenshotItem(
          id: 'shot_2',
          timestamp: DateTime(fixedDate.year, fixedDate.month, fixedDate.day, 14, 15),
          base64Image: samplePngBase64,
          deviceModel: 'Samsung Galaxy Tab A9',
          foregroundApp: 'Roblox',
          foregroundPackage: 'com.roblox.client',
        ),
        ScreenshotItem(
          id: 'shot_3',
          timestamp: DateTime(fixedDate.year, fixedDate.month, fixedDate.day, 11, 0),
          base64Image: samplePngBase64,
          deviceModel: 'Samsung Galaxy Tab A9',
          foregroundApp: 'Minecraft',
          foregroundPackage: 'com.mojang.minecraftpe',
        ),
      ];

      final mockClient = MockClient((request) async {
        return http.Response('{"status":"ok"}', 200);
      });

      final screenshotRepo = ScreenshotRepository(httpClient: mockClient);
      screenshotRepo.setHistoryForTesting(sampleScreenshots);

      final volRepo = VolumeRepository();
      volRepo.localIpAddress = testDevice.localIpAddress;

      await tester.pumpWidget(
        MultiProvider(
          providers: [
            ChangeNotifierProvider<ScreenshotRepository>.value(value: screenshotRepo),
            ChangeNotifierProvider<VolumeRepository>.value(value: volRepo),
          ],
          child: MaterialApp(
            debugShowCheckedModeBanner: false,
            locale: const Locale('en'),
            theme: appDarkTheme,
            home: ScreenshotScreen(device: testDevice),
          ),
        ),
      );

      await tester.pumpAndSettle();

      await expectLater(
        find.byType(MaterialApp),
        matchesGoldenFile('../../../docs/screenshots/parent_camera_screenshots.png'),
      );
    });

    // 7. QR Code Pairing Screen (PairingScreen)
    testWidgets('parent_pairing', (tester) async {
      await tester.runAsync(() async => await loadRealFonts());
      await tester.binding.setSurfaceSize(const Size(412, 892));
      addTearDown(() => tester.binding.setSurfaceSize(null));

      final mockClient = MockClient((request) async {
        return http.Response('{"status":"ok"}', 200);
      });

      final volRepo = VolumeRepository();

      await tester.pumpWidget(
        MultiProvider(
          providers: [
            ChangeNotifierProvider<VolumeRepository>.value(value: volRepo),
          ],
          child: MaterialApp(
            debugShowCheckedModeBanner: false,
            locale: const Locale('en'),
            theme: appDarkTheme,
            home: PairingScreen(httpClient: mockClient),
          ),
        ),
      );

      await tester.pumpAndSettle();

      await expectLater(
        find.byType(MaterialApp),
        matchesGoldenFile('../../../docs/screenshots/parent_pairing.png'),
      );
    });

    // 8. Walkie-Talkie & Family Chat Screen (CommsScreen)
    testWidgets('parent_walkie_talkie_chat', (tester) async {
      await tester.runAsync(() async => await loadRealFonts());
      await tester.binding.setSurfaceSize(const Size(412, 892));
      addTearDown(() => tester.binding.setSurfaceSize(null));

      final baseDate = DateTime(2026, 11, 21);
      final sampleMessages = <Map<String, dynamic>>[
        {
          'id': 'wt_1',
          'sender': 'parent',
          'type': 'voice',
          'text': '',
          'durationMs': 6000,
          'waveform': const [
            18, 35, 62, 84, 72, 45, 30, 55,
            88, 95, 76, 52, 34, 60, 78, 66,
            42, 28, 50, 70, 58, 38, 24, 16,
          ],
          'timestamp': DateTime(baseDate.year, baseDate.month, baseDate.day, 17, 42).millisecondsSinceEpoch,
        },
        {
          'id': 'wt_2',
          'sender': 'child',
          'type': 'text',
          'text': 'Almost done with homework!',
          'durationMs': 0,
          'waveform': const <int>[],
          'timestamp': DateTime(baseDate.year, baseDate.month, baseDate.day, 17, 44).millisecondsSinceEpoch,
          'reactions': const {'parent': '❤️', 'child': '👍'},
        },
        {
          'id': 'wt_3',
          'sender': 'child',
          'type': 'voice',
          'text': '',
          'durationMs': 4000,
          'waveform': const [
            14, 26, 48, 70, 92, 80, 58, 40,
            64, 86, 74, 46, 28, 52, 68, 54,
            36, 44, 62, 50, 32, 22, 18, 12,
          ],
          'timestamp': DateTime(baseDate.year, baseDate.month, baseDate.day, 17, 46).millisecondsSinceEpoch,
        },
        {
          'id': 'wt_4',
          'sender': 'parent',
          'type': 'text',
          'text': 'Dinner is ready in 5 mins 🍝',
          'durationMs': 0,
          'waveform': const <int>[],
          'timestamp': DateTime(baseDate.year, baseDate.month, baseDate.day, 17, 48).millisecondsSinceEpoch,
          'editedAt': DateTime(baseDate.year, baseDate.month, baseDate.day, 17, 49).millisecondsSinceEpoch,
        },
      ];

      final mockClient = MockClient((request) async {
        if (request.method == 'GET' && request.url.path == '/comms/messages') {
          return http.Response(
            jsonEncode({'status': 'success', 'messages': sampleMessages}),
            200,
            headers: {'content-type': 'application/json; charset=utf-8'},
          );
        }
        return http.Response('{"status":"ok"}', 200);
      });

      final audioService = TestAudioService();
      final commsRepo = CommsRepository(
        httpClient: mockClient,
        audioService: audioService,
        nowMs: () => DateTime(2026, 11, 21, 18, 0).millisecondsSinceEpoch,
      );

      await tester.pumpWidget(
        MaterialApp(
          debugShowCheckedModeBanner: false,
          locale: const Locale('en'),
          theme: appDarkTheme,
          home: CommsScreen(
            device: testDevice,
            localIpAddress: testDevice.localIpAddress,
            repository: commsRepo,
            audioService: audioService,
          ),
        ),
      );

      await tester.pumpAndSettle();
      await tester.pump(const Duration(milliseconds: 300));

      await expectLater(
        find.byType(MaterialApp),
        matchesGoldenFile('../../../docs/screenshots/parent_walkie_talkie_chat.png'),
      );
    });

    // 9. Time Bank Screen (TimeBankScreen)
    testWidgets('parent_time_bank', (tester) async {
      await tester.runAsync(() async => await loadRealFonts());
      await tester.binding.setSurfaceSize(const Size(412, 892));
      addTearDown(() => tester.binding.setSurfaceSize(null));

      final fixedDate = DateTime(2026, 11, 21);
      final mockClient = MockClient((request) async {
        if (request.url.path == '/time_bank/state') {
          return http.Response(
            jsonEncode({
              'isEnabled': true,
              'isChildVisible': true,
              'balance': 45,
              'todayDeltaMinutes': 30,
              'tasks': [
                {
                  'id': 'task-1',
                  'title': 'Clean bedroom',
                  'emoji': '🧹',
                  'reward': 15,
                  'hasDuration': false,
                  'durationMinutes': 0,
                  'sortOrder': 1,
                  'createdBy': 'parent',
                },
                {
                  'id': 'task-2',
                  'title': 'Finish math homework',
                  'emoji': '📚',
                  'reward': 20,
                  'hasDuration': true,
                  'durationMinutes': 25,
                  'sortOrder': 2,
                  'createdBy': 'parent',
                },
              ],
              'transactions': [
                {
                  'id': 'tx-1',
                  'timestamp': DateTime(fixedDate.year, fixedDate.month, fixedDate.day, 16, 45).millisecondsSinceEpoch,
                  'type': 'TASK_COMPLETED',
                  'amount': 25,
                  'description': 'Finished math homework',
                  'emoji': '📚',
                  'date': '2026-11-21',
                  'categoryId': 'cat-games',
                },
                {
                  'id': 'tx-2',
                  'timestamp': DateTime(fixedDate.year, fixedDate.month, fixedDate.day, 15, 20).millisecondsSinceEpoch,
                  'type': 'TASK_COMPLETED',
                  'amount': 15,
                  'description': 'Cleaned bedroom',
                  'emoji': '🧹',
                  'date': '2026-11-21',
                },
                {
                  'id': 'tx-3',
                  'timestamp': DateTime(fixedDate.year, fixedDate.month, fixedDate.day, 12, 30).millisecondsSinceEpoch,
                  'type': 'MANUAL_DEDUCT',
                  'amount': -10,
                  'description': 'Extra streaming time',
                  'emoji': '📺',
                  'date': '2026-11-21',
                  'categoryId': 'cat-video',
                },
              ],
              'rewards': [],
              'claims': [],
            }),
            200,
            headers: {'content-type': 'application/json; charset=utf-8'},
          );
        }
        return http.Response('{"status":"ok"}', 200);
      });

      final timeBankRepo = TimeBankRepository(httpClient: mockClient);
      timeBankRepo.localIpAddress = testDevice.localIpAddress;

      final appLimitsRepo = AppLimitsRepository(httpClient: mockClient);
      appLimitsRepo.state = AppLimitsState(
        categories: const [
          AppCategoryRule(
            id: 'cat-games',
            name: 'Games',
            packageNames: ['com.roblox.client'],
            dailyLimitMinutes: 60,
          ),
          AppCategoryRule(
            id: 'cat-video',
            name: 'Video',
            packageNames: ['com.google.android.apps.youtube.kids'],
            dailyLimitMinutes: 45,
          ),
        ],
        installedApps: AppLimitsRepository.defaultInstalledApps,
        blacklistedPackages: const [],
      );

      final volRepo = VolumeRepository(httpClient: mockClient);
      volRepo.localIpAddress = testDevice.localIpAddress;

      await tester.pumpWidget(
        MultiProvider(
          providers: [
            ChangeNotifierProvider<TimeBankRepository>.value(value: timeBankRepo),
            ChangeNotifierProvider<AppLimitsRepository>.value(value: appLimitsRepo),
            ChangeNotifierProvider<VolumeRepository>.value(value: volRepo),
          ],
          child: MaterialApp(
            debugShowCheckedModeBanner: false,
            locale: const Locale('en'),
            theme: appDarkTheme,
            home: TimeBankScreen(device: testDevice),
          ),
        ),
      );

      await tester.pumpAndSettle();

      await expectLater(
        find.byType(MaterialApp),
        matchesGoldenFile('../../../docs/screenshots/parent_time_bank.png'),
      );

      timeBankRepo.stopPolling();
      appLimitsRepo.stopPolling();
      volRepo.stopPolling();
    });

    // 10. Kid Alarm Clock Screen (AlarmClockScreen)
    testWidgets('parent_alarm_clock', (tester) async {
      await tester.runAsync(() async => await loadRealFonts());
      await tester.binding.setSurfaceSize(const Size(412, 892));
      addTearDown(() => tester.binding.setSurfaceSize(null));

      const alarmConfig = AlarmClockConfig(
        isEnabled: true,
        hour: 6,
        minute: 45,
        activeDays: [1, 2, 3, 4, 5],
        label: 'School Wake-Up ⏰',
        vibrate: true,
        snoozeMinutes: 5,
        isRinging: false,
        canScheduleExactAlarms: true,
        canUseFullScreenIntent: true,
      );

      final mockClient = MockClient((request) async {
        if (request.url.path == '/get_alarm') {
          return http.Response(
            jsonEncode({'status': 'success', 'alarm': alarmConfig.toJson()}),
            200,
            headers: {'content-type': 'application/json; charset=utf-8'},
          );
        }
        return http.Response('{"status":"ok"}', 200);
      });

      final alarmRepo = AlarmClockRepository(httpClient: mockClient);
      alarmRepo.config = alarmConfig;
      alarmRepo.localIpAddress = testDevice.localIpAddress;

      final volRepo = VolumeRepository(httpClient: mockClient);
      volRepo.localIpAddress = testDevice.localIpAddress;

      await tester.pumpWidget(
        MultiProvider(
          providers: [
            ChangeNotifierProvider<AlarmClockRepository>.value(value: alarmRepo),
            ChangeNotifierProvider<VolumeRepository>.value(value: volRepo),
          ],
          child: MaterialApp(
            debugShowCheckedModeBanner: false,
            locale: const Locale('en'),
            theme: appDarkTheme,
            home: AlarmClockScreen(
              device: testDevice,
              localIpAddress: testDevice.localIpAddress,
            ),
          ),
        ),
      );

      await tester.pumpAndSettle();

      await expectLater(
        find.byType(MaterialApp),
        matchesGoldenFile('../../../docs/screenshots/parent_alarm_clock.png'),
      );

      alarmRepo.stopPolling();
      volRepo.stopPolling();
    });

    // 11. Multi-Kid Device List Screen (DeviceListScreen)
    testWidgets('parent_device_list', (tester) async {
      await tester.runAsync(() async => await loadRealFonts());
      await tester.binding.setSurfaceSize(const Size(412, 892));
      addTearDown(() => tester.binding.setSurfaceSize(null));

      final pairingRepo = TestPairingRepository();
      await pairingRepo.savePairedDevice(
        PairedDevice(
          id: 'tablet_mia',
          name: "Mia's Galaxy Tab A9",
          token: 'sec_mia_token_001',
          localIpAddress: '192.168.1.150',
          port: 8085,
          lastSeen: DateTime(2026, 11, 21, 17, 50),
        ),
      );
      await pairingRepo.savePairedDevice(
        PairedDevice(
          id: 'tablet_leo',
          name: "Leo's Tablet",
          token: 'sec_leo_token_002',
          localIpAddress: '192.168.1.151',
          port: 8085,
          lastSeen: DateTime(2026, 11, 21, 17, 45),
        ),
      );

      final mockClient = MockClient((request) async {
        return http.Response('{"status":"ok"}', 200);
      });

      final pauseRepo = PauseModeRepository(client: mockClient);
      pauseRepo.setStateForTesting(
        'sec_mia_token_001',
        const PauseModeState(
          isActive: true,
          label: 'Dinner',
          preset: PauseModeState.presetDinner,
          endsAtMillis: 0,
          remainingSeconds: 24 * 60,
          allowLearningApps: false,
        ),
      );

      final healthRepo = ProtectionHealthRepository(httpClient: mockClient);
      final backupService = SettingsBackupService(
        platformAdapter: NoOpBackupPlatformAdapter(),
        useNativeStorage: true,
        clock: () => DateTime(2026, 12, 25, 8, 30),
      );

      await tester.pumpWidget(
        MultiProvider(
          providers: [
            ChangeNotifierProvider<PauseModeRepository>.value(value: pauseRepo),
            ChangeNotifierProvider<ProtectionHealthRepository>.value(
              value: healthRepo,
            ),
            ChangeNotifierProvider<SettingsBackupService>.value(
              value: backupService,
            ),
          ],
          child: MaterialApp(
            debugShowCheckedModeBanner: false,
            locale: const Locale('en'),
            theme: appDarkTheme,
            home: DeviceListScreen(
              repository: pairingRepo,
              autoRediscover: false,
            ),
          ),
        ),
      );

      await tester.pumpAndSettle();

      await expectLater(
        find.byType(MaterialApp),
        matchesGoldenFile('../../../docs/screenshots/parent_device_list.png'),
      );

      pauseRepo.dispose();
      healthRepo.dispose();
      backupService.dispose();
    });

    // 12. Pause / Focus Mode Sheet (showPauseModeSheet over VolumeControlScreen)
    testWidgets('parent_pause_mode', (tester) async {
      await tester.runAsync(() async => await loadRealFonts());
      tester.view.physicalSize = const Size(412 * 3, 892 * 3);
      tester.view.devicePixelRatio = 3.0;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      await tester.binding.setSurfaceSize(const Size(412, 892));
      addTearDown(() => tester.binding.setSurfaceSize(null));

      final volMockClient = MockClient((request) async {
        if (request.url.path == '/volume_report') {
          return http.Response(
            jsonEncode({
              'mediaVolume': 10,
              'ringtoneVolume': 7,
              'alarmVolume': 12,
              'maxMediaVolume': 15,
              'maxRingtoneVolume': 15,
              'maxAlarmVolume': 15,
              'isMuted': false,
              'isMusicActive': false,
              'alarmEnabled': true,
              'alarmHour': 6,
              'alarmMinute': 45,
              'alarmDays': [1, 2, 3, 4, 5],
              'sharedPoolCategoryName': 'Games',
              'sharedPoolRemainingMinutes': 26,
              'sharedPoolTotalMinutes': 60,
              'pauseActive': true,
              'pauseLabel': 'Dinner',
              'pausePreset': 'dinner',
              'pauseEndsAtMillis': 0,
              'pauseRemainingSeconds': 24 * 60,
              'pauseAllowLearning': false,
              'timestamp': DateTime(2026, 11, 21, 12, 0).millisecondsSinceEpoch,
            }),
            200,
            headers: {'content-type': 'application/json'},
          );
        }
        return http.Response('{"status":"ok"}', 200);
      });

      final volRepo = VolumeRepository(httpClient: volMockClient);
      volRepo.localIpAddress = testDevice.localIpAddress;
      volRepo.volumeStateForTesting = VolumeState(
        mediaVolume: 10,
        ringtoneVolume: 7,
        alarmVolume: 12,
        maxMediaVolume: 15,
        maxRingtoneVolume: 15,
        maxAlarmVolume: 15,
        isMuted: false,
        isMusicActive: false,
        alarmEnabled: true,
        alarmHour: 6,
        alarmMinute: 45,
        alarmDays: const [1, 2, 3, 4, 5],
        sharedPoolCategoryName: 'Games',
        sharedPoolRemainingMinutes: 26,
        sharedPoolTotalMinutes: 60,
        pauseActive: true,
        pauseLabel: 'Dinner',
        pausePreset: PauseModeState.presetDinner,
        pauseEndsAtMillis: 0,
        pauseRemainingSeconds: 24 * 60,
        pauseAllowLearning: false,
        timestamp: DateTime(2026, 11, 21, 12, 0),
      );

      final pairingRepo = PairingRepository();
      await pairingRepo.savePairedDevice(testDevice);
      await pairingRepo.savePairedDevice(
        PairedDevice(
          id: 'tablet_leo',
          name: "Leo's Tablet",
          token: 'sec_leo_token_002',
          localIpAddress: '192.168.1.151',
          port: 8085,
          lastSeen: DateTime(2026, 11, 21, 17, 45),
        ),
      );

      final lanDiscoveryService = LanDiscoveryService(client: volMockClient);
      final appLimitsRepo = AppLimitsRepository(httpClient: volMockClient);
      final bedtimeRepo = BedtimeRepository(httpClient: volMockClient);
      final screenshotRepo = ScreenshotRepository(httpClient: volMockClient);
      final commsRepo = CommsRepository(httpClient: volMockClient);
      final pauseRepo = PauseModeRepository(client: volMockClient);
      pauseRepo.setStateForTesting(
        testDevice.token,
        const PauseModeState(
          isActive: true,
          label: 'Dinner',
          preset: PauseModeState.presetDinner,
          endsAtMillis: 0,
          remainingSeconds: 24 * 60,
          allowLearningApps: false,
        ),
      );
      final healthRepo = ProtectionHealthRepository(httpClient: volMockClient);
      final backupService = SettingsBackupService(
        platformAdapter: NoOpBackupPlatformAdapter(),
        useNativeStorage: true,
        clock: () => DateTime(2026, 12, 25, 8, 30),
      );

      await tester.pumpWidget(
        MultiProvider(
          providers: [
            ChangeNotifierProvider<VolumeRepository>.value(value: volRepo),
            Provider<PairingRepository>.value(value: pairingRepo),
            Provider<LanDiscoveryService>.value(value: lanDiscoveryService),
            ChangeNotifierProvider<AppLimitsRepository>.value(value: appLimitsRepo),
            ChangeNotifierProvider<BedtimeRepository>.value(value: bedtimeRepo),
            ChangeNotifierProvider<ScreenshotRepository>.value(value: screenshotRepo),
            ChangeNotifierProvider<CommsRepository>.value(value: commsRepo),
            ChangeNotifierProvider<PauseModeRepository>.value(value: pauseRepo),
            ChangeNotifierProvider<ProtectionHealthRepository>.value(value: healthRepo),
            ChangeNotifierProvider<SettingsBackupService>.value(value: backupService),
          ],
          child: MaterialApp(
            debugShowCheckedModeBanner: false,
            locale: const Locale('en'),
            theme: appDarkTheme,
            home: VolumeControlScreen(device: testDevice),
          ),
        ),
      );

      await tester.pumpAndSettle();

      // Open the Material 3 Pause / Focus Mode modal bottom sheet
      final customPauseBtn = find.byKey(const ValueKey('btn_quick_pause_custom'));
      await tester.ensureVisible(customPauseBtn);
      await tester.pumpAndSettle();
      await tester.tap(customPauseBtn);
      await tester.pumpAndSettle();

      // Select Homework preset (60m + Allow Learning Apps ON + Stop Audio ON)
      await tester.tap(find.byKey(const ValueKey('chip_pause_preset_homework')));
      await tester.pumpAndSettle();

      await expectLater(
        find.byType(MaterialApp),
        matchesGoldenFile('../../../docs/screenshots/parent_pause_mode.png'),
      );

      volRepo.stopPolling();
      pauseRepo.dispose();
      healthRepo.dispose();
      backupService.dispose();
    });

    // 13. Protection Health Diagnostics Screen (ProtectionHealthScreen)
    testWidgets('parent_protection_health', (tester) async {
      await tester.runAsync(() async => await loadRealFonts());
      await tester.binding.setSurfaceSize(const Size(412, 892));
      addTearDown(() => tester.binding.setSurfaceSize(null));

      final mockClient = MockClient((request) async {
        return http.Response('{"status":"ok"}', 200);
      });

      final healthRepo = ProtectionHealthRepository(httpClient: mockClient);
      healthRepo.setReportForTesting(
        testDevice.token,
        ProtectionHealthReport(
          overallStatus: 'warning',
          criticalIssuesCount: 0,
          warningIssuesCount: 1,
          totalIssuesCount: 1,
          androidSdkInt: 34,
          appVersion: UpdaterService.currentVersion,
          checks: const ProtectionHealthChecks(
            accessibilityConnected: true,
            accessibilityConfigured: true,
            accessibilityMalfunctioning: false,
            overlayGranted: true,
            usageAccessGranted: true,
            batteryOptimizationIgnored: true,
            exactAlarmsGranted: false,
            fullScreenIntentGranted: true,
            postNotificationsGranted: true,
            notificationListenerGranted: true,
            dndAccessGranted: true,
            cameraGranted: true,
            callLogGranted: true,
            hasParentPin: true,
            widgetServiceRunning: true,
          ),
          fetchedAt: DateTime(2026, 12, 25, 10, 15),
        ),
      );

      await tester.pumpWidget(
        ChangeNotifierProvider<ProtectionHealthRepository>.value(
          value: healthRepo,
          child: MaterialApp(
            debugShowCheckedModeBanner: false,
            locale: const Locale('en'),
            theme: appDarkTheme,
            home: ProtectionHealthScreen(
              device: testDevice,
              localIpAddress: testDevice.localIpAddress,
              repository: healthRepo,
            ),
          ),
        ),
      );

      await tester.pumpAndSettle();

      await expectLater(
        find.byType(MaterialApp),
        matchesGoldenFile(
          '../../../docs/screenshots/parent_protection_health.png',
        ),
      );

      healthRepo.dispose();
    });

    // 14. Settings Backup & Restore Screen (BackupSettingsScreen)
    testWidgets('parent_backup_settings', (tester) async {
      await tester.runAsync(() async => await loadRealFonts());
      await tester.binding.setSurfaceSize(const Size(412, 892));
      addTearDown(() => tester.binding.setSurfaceSize(null));

      final lastBackupTime = DateTime(2026, 12, 25, 8, 30);
      SharedPreferences.setMockInitialValues({
        SettingsBackupService.keyAutoDailyEnabled: true,
        SettingsBackupService.keyFolderUri:
            'content://com.android.externalstorage.documents/tree/primary%3ADocuments%2FFamilyLinkBuddy',
        SettingsBackupService.keyFolderLabel: 'Documents/FamilyLinkBuddy',
        SettingsBackupService.keyLastDate: '2026-12-25',
        SettingsBackupService.keyLastTimestampMs:
            lastBackupTime.millisecondsSinceEpoch,
        SettingsBackupService.keyLastFileName:
            'familylink-backup-2026-12-25.json',
      });

      final backupService = SettingsBackupService(
        platformAdapter: NoOpBackupPlatformAdapter(),
        useNativeStorage: true,
        clock: () => lastBackupTime,
      );
      await backupService.loadPreferences();

      await tester.pumpWidget(
        ChangeNotifierProvider<SettingsBackupService>.value(
          value: backupService,
          child: MaterialApp(
            debugShowCheckedModeBanner: false,
            locale: const Locale('en'),
            theme: appDarkTheme,
            home: BackupSettingsScreen(service: backupService),
          ),
        ),
      );

      await tester.pumpAndSettle();

      await expectLater(
        find.byType(MaterialApp),
        matchesGoldenFile(
          '../../../docs/screenshots/parent_backup_settings.png',
        ),
      );

      backupService.dispose();
    });
  });
}
