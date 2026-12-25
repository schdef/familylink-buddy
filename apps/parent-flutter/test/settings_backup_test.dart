import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'package:parent_app/alarm_clock/alarm_clock_repository.dart';
import 'package:parent_app/app_limits/app_limits_repository.dart';
import 'package:parent_app/backup/backup_settings_screen.dart';
import 'package:parent_app/backup/settings_backup_service.dart';
import 'package:parent_app/bedtime/bedtime_repository.dart';
import 'package:parent_app/comms/chat_notification_service.dart';
import 'package:parent_app/l10n/app_strings.dart';
import 'package:parent_app/pairing/pairing_repository.dart';
import 'package:parent_app/time_bank/time_bank_repository.dart';
import 'package:parent_app/updater/updater_service.dart';

class _FakeBackupPlatformAdapter implements BackupPlatformAdapter {
  final List<Map<String, dynamic>> writtenFiles = [];
  Map<String, String>? nextPickedFolder;
  Map<String, dynamic>? nextExportResult = const {
    'success': true,
    'uri': 'content://exports/backup.json',
  };
  Map<String, String>? nextPickedBackupFile;
  Object? writeError;
  int writeCallCount = 0;

  @override
  Future<Map<String, String>?> pickBackupFolder() async => nextPickedFolder;

  @override
  Future<Map<String, dynamic>> writeBackupFile({
    required String fileName,
    required String content,
    String? treeUri,
    int maxKeep = 7,
  }) async {
    writeCallCount++;
    if (writeError != null) {
      throw writeError!;
    }
    writtenFiles.add({
      'fileName': fileName,
      'content': content,
      'treeUri': treeUri,
      'maxKeep': maxKeep,
    });
    return {
      'success': true,
      'path': treeUri != null ? '$treeUri/$fileName' : '/backups/$fileName',
      'rotatedDeleted': 0,
    };
  }

  @override
  Future<List<Map<String, dynamic>>> listBackupFiles({String? treeUri}) async =>
      writtenFiles
          .map(
            (e) => {
              'name': e['fileName'],
              'uri': '/backups/${e['fileName']}',
              'lastModifiedMs': 1700000000000,
            },
          )
          .toList();

  @override
  Future<String> readBackupFile(String uriOrPath) async =>
      writtenFiles.isNotEmpty ? writtenFiles.last['content'] as String : '';

  @override
  Future<Map<String, dynamic>?> exportBackupFile({
    required String fileName,
    required String content,
  }) async =>
      nextExportResult;

  @override
  Future<Map<String, String>?> pickAndReadBackupFile() async =>
      nextPickedBackupFile;
}

void main() {
  const token1 = 'sec_token_emma';
  const token2 = 'sec_token_leo';

  final device1 = PairedDevice(
    id: 'tablet-emma',
    name: 'Emma Tablet',
    token: token1,
    localIpAddress: '192.168.1.40',
    port: 8085,
    lastSeen: DateTime(2026, 12, 24, 18, 0),
  );

  final device2 = PairedDevice(
    id: 'tablet-leo',
    name: 'Leo Tablet',
    token: token2,
    localIpAddress: '192.168.1.41',
    port: 8085,
    lastSeen: DateTime(2026, 12, 24, 18, 5),
  );

  Map<String, Object> buildFullInitialPrefs() => {
        'app_language_override': 'de',
        'paired_device_id': device1.id,
        'paired_device_name': device1.name,
        'paired_device_token': device1.token,
        'paired_device_ip': device1.localIpAddress!,
        'paired_device_port': device1.port,
        'paired_device_last_seen': device1.lastSeen.millisecondsSinceEpoch,
        'paired_devices_list': jsonEncode([device1.toJson(), device2.toJson()]),
        AppLimitsRepository.blacklistKey(token1): ['com.zhiliaoapp.musically'],
        AppLimitsRepository.categoriesKey(token1): jsonEncode([
          {
            'id': 'cat-games',
            'name': 'Spiele',
            'packageNames': ['com.roblox.client'],
            'dailyLimitMinutes': 45,
          },
          {
            'id': 'cat-videos',
            'name': 'Videos',
            'packageNames': ['com.netflix.ninja'],
            'dailyLimitMinutes': 30,
          },
        ]),
        BedtimeRepository.cacheKey(token1): jsonEncode({
          'isEnabled': true,
          'bedtimeHour': 20,
          'bedtimeMinute': 0,
          'wakeupHour': 7,
          'wakeupMinute': 0,
          'activeDays': [1, 2, 3, 4, 5],
        }),
        AlarmClockRepository.cacheKey(token1): jsonEncode({
          'isEnabled': true,
          'hour': 6,
          'minute': 45,
          'repeatDays': [1, 2, 3, 4, 5],
          'label': 'Schule',
          'vibrate': true,
          'snoozeMinutes': 5,
        }),
        TimeBankRepository.stateKey(token1): jsonEncode({
          'balance': 35,
          'todayDeltaMinutes': 15,
          'isEnabled': true,
          'isChildVisible': true,
          'transactions': [],
        }),
        // Transient logs that MUST be excluded from backup bundles:
        AppLimitsRepository.appHistoryKey(token1): jsonEncode([
          {'packageName': 'com.roblox.client', 'timestamp': 1700000000000},
        ]),
        'comms_cached_messages_$token1': '[{"id":"msg-1","text":"hi"}]',
      };

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    ChatNotificationService.instance.resetForTesting();
    AppStrings.manualLocale = const Locale('en');
  });

  tearDown(() {
    AppStrings.manualLocale = null;
    ChatNotificationService.instance.resetForTesting();
  });

  group('SettingsBackupService Unit Tests', () {
    test(
      'createBackupBundle captures all settings and excludes transient app history and chat logs',
      () async {
        SharedPreferences.setMockInitialValues(buildFullInitialPrefs());
        final now = DateTime.utc(2026, 12, 25, 10, 30);
        final service = SettingsBackupService(
          platformAdapter: _FakeBackupPlatformAdapter(),
          clock: () => now,
        );

        final bundle = await service.createBackupBundle();
        final decoded = jsonDecode(bundle.json) as Map<String, dynamic>;

        expect(decoded['schemaVersion'], 1);
        expect(decoded['createdAt'], now.toIso8601String());
        expect(decoded['appVersion'], UpdaterService.currentVersion);
        expect(decoded['languageOverride'], 'de');
        expect(decoded['backgroundNotificationsEnabled'], isTrue);
        expect(decoded['activeDeviceId'], device1.id);
        expect((decoded['pairedDevices'] as List).length, 2);

        final devSettings = decoded['deviceSettings'] as Map<String, dynamic>;
        final emma = devSettings[token1] as Map<String, dynamic>;
        expect(emma['blacklist'], ['com.zhiliaoapp.musically']);
        expect((emma['categories'] as List).length, 2);
        expect((emma['bedtimeSchedule'] as Map)['bedtimeHour'], 20);
        expect((emma['alarmClock'] as Map)['hour'], 6);
        expect((emma['timeBank'] as Map)['balance'], 35);

        // Transient logs must not be included
        expect(bundle.json, isNot(contains('key_app_history_')));
        expect(bundle.json, isNot(contains('comms_cached_messages_')));
        expect(bundle.json, isNot(contains('msg-1')));

        expect(bundle.preview.schemaVersion, 1);
        expect(bundle.preview.deviceCount, 2);
        expect(bundle.preview.deviceNames, ['Emma Tablet', 'Leo Tablet']);
        expect(bundle.preview.categoryCount, 2);
      },
    );

    test('parseAndValidateBackup rejects malformed JSON and invalid schemas', () {
      expect(
        () => SettingsBackupService.parseAndValidateBackup(''),
        throwsFormatException,
      );
      expect(
        () => SettingsBackupService.parseAndValidateBackup('{not valid json'),
        throwsFormatException,
      );
      expect(
        () => SettingsBackupService.parseAndValidateBackup('[]'),
        throwsFormatException,
      );
      expect(
        () => SettingsBackupService.parseAndValidateBackup(
          jsonEncode({
            'schemaVersion': 99,
            'createdAt': '2026-12-25T10:00:00Z',
            'pairedDevices': [],
          }),
        ),
        throwsFormatException,
      );
      expect(
        () => SettingsBackupService.parseAndValidateBackup(
          jsonEncode({
            'schemaVersion': 1,
            'createdAt': 'not-a-date',
            'pairedDevices': [],
          }),
        ),
        throwsFormatException,
      );
      expect(
        () => SettingsBackupService.parseAndValidateBackup(
          jsonEncode({
            'schemaVersion': 1,
            'createdAt': '2026-12-25T10:00:00Z',
            'pairedDevices': 'not-a-list',
          }),
        ),
        throwsFormatException,
      );
      expect(
        () => SettingsBackupService.parseAndValidateBackup(
          jsonEncode({
            'schemaVersion': 1,
            'createdAt': '2026-12-25T10:00:00Z',
            'pairedDevices': [
              {'id': 'x', 'name': 'Missing token'},
            ],
          }),
        ),
        throwsFormatException,
      );
    });

    test(
      'round-trip restore restores all SharedPreferences keys and syncs online devices with X-Buddy-Token',
      () async {
        SharedPreferences.setMockInitialValues(buildFullInitialPrefs());
        final adapter = _FakeBackupPlatformAdapter();
        final service = SettingsBackupService(
          platformAdapter: adapter,
          clock: () => DateTime(2026, 12, 25, 9, 0),
        );

        final backupJson = await service.createBackupJson();

        // Wipe preferences completely to simulate fresh phone install
        SharedPreferences.setMockInitialValues({});
        AppStrings.manualLocale = const Locale('en');

        final pushedEndpoints = <String>[];
        final pushedTokens = <String>[];

        final mockClient = MockClient((request) async {
          pushedEndpoints.add('${request.url.host}:${request.url.path}');
          pushedTokens.add(request.headers['X-Buddy-Token'] ?? '');
          if (request.url.host == '192.168.1.40') {
            return http.Response(jsonEncode({'status': 'ok'}), 200);
          }
          return http.Response('offline', 503);
        });

        final restoreResult = await service.restoreFromBackupJson(
          backupJson,
          syncOnlineDevices: true,
          client: mockClient,
        );

        expect(restoreResult.restoredDeviceCount, 2);
        expect(restoreResult.syncedOnlineCount, 1);

        expect(
          pushedEndpoints,
          containsAll([
            '192.168.1.40:/set_app_rules',
            '192.168.1.40:/set_schedule',
            '192.168.1.40:/set_alarm',
          ]),
        );
        expect(pushedTokens.every((t) => t == token1), isTrue);

        // Verify persisted SharedPreferences match original values
        final prefs = await SharedPreferences.getInstance();
        expect(prefs.getString('app_language_override'), 'de');
        expect(AppStrings.manualLocale, const Locale('de'));
        expect(prefs.getString('paired_device_id'), device1.id);
        expect(prefs.getString('paired_device_token'), token1);
        expect(
          prefs.getStringList(AppLimitsRepository.blacklistKey(token1)),
          ['com.zhiliaoapp.musically'],
        );
        final cats = jsonDecode(
          prefs.getString(AppLimitsRepository.categoriesKey(token1))!,
        ) as List;
        expect(cats.length, 2);
        final bedtime = jsonDecode(
          prefs.getString(BedtimeRepository.cacheKey(token1))!,
        ) as Map;
        expect(bedtime['bedtimeHour'], 20);
        final alarm = jsonDecode(
          prefs.getString(AlarmClockRepository.cacheKey(token1))!,
        ) as Map;
        expect(alarm['hour'], 6);
        final tb = jsonDecode(
          prefs.getString(TimeBankRepository.stateKey(token1))!,
        ) as Map;
        expect(tb['balance'], 35);
      },
    );

    test(
      'maybeRunDailyBackup deduplicates same day, runs on next day, and respects toggle',
      () async {
        SharedPreferences.setMockInitialValues(buildFullInitialPrefs());
        var currentTime = DateTime(2026, 12, 25, 8, 0);
        final adapter = _FakeBackupPlatformAdapter();
        final service = SettingsBackupService(
          platformAdapter: adapter,
          clock: () => currentTime,
        );

        // Day 1, first run -> writes backup
        final firstRun = await service.maybeRunDailyBackup();
        expect(firstRun, isTrue);
        expect(adapter.writeCallCount, 1);
        expect(service.lastBackupDate, '2026-12-25');
        expect(service.lastBackupFileName, 'familylink-backup-2026-12-25.json');

        // Day 1, second run later the same day -> skipped
        currentTime = DateTime(2026, 12, 25, 19, 30);
        final secondRun = await service.maybeRunDailyBackup();
        expect(secondRun, isFalse);
        expect(adapter.writeCallCount, 1);

        // Day 2 -> runs again!
        currentTime = DateTime(2026, 12, 26, 7, 15);
        final thirdRun = await service.maybeRunDailyBackup();
        expect(thirdRun, isTrue);
        expect(adapter.writeCallCount, 2);
        expect(service.lastBackupDate, '2026-12-26');
        expect(service.lastBackupFileName, 'familylink-backup-2026-12-26.json');

        // Disable auto daily backup -> Day 3 skipped
        await service.setAutoDailyEnabled(false);
        currentTime = DateTime(2026, 12, 27, 9, 0);
        final fourthRun = await service.maybeRunDailyBackup();
        expect(fourthRun, isFalse);
        expect(adapter.writeCallCount, 2);
      },
    );

    test(
      'runBackupNow records error on storage failure and clears error on retry success',
      () async {
        SharedPreferences.setMockInitialValues(buildFullInitialPrefs());
        final adapter = _FakeBackupPlatformAdapter()
          ..writeError = PlatformException(
            code: 'WRITE_BACKUP_ERROR',
            message: 'Permission revoked',
          );
        final service = SettingsBackupService(
          platformAdapter: adapter,
          clock: () => DateTime(2026, 12, 25, 11, 0),
        );

        final failed = await service.runBackupNow();
        expect(failed.success, isFalse);
        expect(failed.error, 'Permission revoked');
        expect(service.lastError, 'Permission revoked');

        // Clear error and retry
        adapter.writeError = null;
        final ok = await service.runBackupNow();
        expect(ok.success, isTrue);
        expect(service.lastError, isEmpty);
      },
    );

    test('pickBackupFolder and clearBackupFolder persist custom SAF folder', () async {
      SharedPreferences.setMockInitialValues({});
      final adapter = _FakeBackupPlatformAdapter()
        ..nextPickedFolder = {
          'uri': 'content://com.android.externalstorage.documents/tree/primary%3ABackups',
          'displayName': 'Backups',
        };
      final service = SettingsBackupService(platformAdapter: adapter);

      final picked = await service.pickBackupFolder();
      expect(picked, 'Backups');
      expect(service.hasCustomFolder, isTrue);
      expect(service.folderLabel, 'Backups');

      await service.runBackupNow();
      expect(
        adapter.writtenFiles.last['treeUri'],
        'content://com.android.externalstorage.documents/tree/primary%3ABackups',
      );

      await service.clearBackupFolder();
      expect(service.hasCustomFolder, isFalse);
      expect(service.folderLabel, isEmpty);
    });

    test('non-Android/web fallback stores snapshot in SharedPreferences safely', () async {
      SharedPreferences.setMockInitialValues(buildFullInitialPrefs());
      final service = SettingsBackupService(
        useNativeStorage: false,
        clock: () => DateTime(2026, 12, 25, 14, 0),
      );

      final result = await service.runBackupNow();
      expect(result.success, isTrue);

      final prefs = await SharedPreferences.getInstance();
      final snapshot = prefs.getString(SettingsBackupService.keyLocalLatestSnapshot);
      expect(snapshot, isNotNull);
      final preview = SettingsBackupService.parseAndValidateBackup(snapshot!);
      expect(preview.deviceCount, 2);
    });
  });

  group('BackupSettingsScreen Widget Tests', () {
    const double viewportWidth = 412.0;
    const double viewportHeight = 800.0;
    const double statusBarHeight = 24.0;
    const double navBarHeight = 48.0;

    testWidgets(
      'renders controls, runs backup, opens restore preview dialog, and respects 48dp bottom safe area',
      (tester) async {
        tester.view.physicalSize = const Size(viewportWidth, viewportHeight);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(() {
          tester.view.resetPhysicalSize();
          tester.view.resetDevicePixelRatio();
        });

        SharedPreferences.setMockInitialValues(buildFullInitialPrefs());
        final adapter = _FakeBackupPlatformAdapter();
        final service = SettingsBackupService(
          platformAdapter: adapter,
          clock: () => DateTime(2026, 12, 25, 12, 30),
        );
        final validBackupJson = await service.createBackupJson();
        adapter.nextPickedBackupFile = {
          'fileName': 'familylink-backup-2026-12-25.json',
          'content': validBackupJson,
        };

        await tester.pumpWidget(
          MaterialApp(
            theme: ThemeData.dark(useMaterial3: true),
            builder: (context, child) => MediaQuery(
              data: const MediaQueryData(
                size: Size(viewportWidth, viewportHeight),
                padding: EdgeInsets.only(
                  top: statusBarHeight,
                  bottom: navBarHeight,
                ),
                viewPadding: EdgeInsets.only(
                  top: statusBarHeight,
                  bottom: navBarHeight,
                ),
              ),
              child: child!,
            ),
            home: BackupSettingsScreen(service: service),
          ),
        );
        await tester.pumpAndSettle();

        // Verify 48dp bottom safe-area inset padding
        final scrollView = tester.widget<SingleChildScrollView>(
          find.byType(SingleChildScrollView).first,
        );
        expect(
          (scrollView.padding! as EdgeInsets).bottom,
          equals(20.0 + navBarHeight),
        );

        // Verify key controls exist
        expect(find.byKey(const ValueKey('switch_auto_daily_backup')), findsOneWidget);
        expect(find.byKey(const ValueKey('btn_pick_backup_folder')), findsOneWidget);
        expect(find.byKey(const ValueKey('btn_backup_now')), findsOneWidget);
        expect(find.byKey(const ValueKey('btn_export_backup')), findsOneWidget);
        expect(find.byKey(const ValueKey('btn_restore_backup')), findsOneWidget);
        expect(find.text('Android OS Auto Backup Enabled'), findsOneWidget);

        // Toggle auto daily backup
        await tester.tap(find.byKey(const ValueKey('switch_auto_daily_backup')));
        await tester.pumpAndSettle();
        expect(service.autoDailyEnabled, isFalse);

        // Tap Back Up Now
        await tester.ensureVisible(find.byKey(const ValueKey('btn_backup_now')));
        await tester.tap(find.byKey(const ValueKey('btn_backup_now')));
        await tester.pumpAndSettle();
        expect(adapter.writeCallCount, 1);
        expect(find.textContaining('familylink-backup-2026-12-25.json'), findsWidgets);

        // Dismiss the SnackBar before tapping the button at the bottom
        ScaffoldMessenger.of(
          tester.element(find.byType(BackupSettingsScreen)),
        ).hideCurrentSnackBar();
        await tester.pumpAndSettle();

        // Tap Restore from Backup -> opens preview confirmation dialog
        await tester.ensureVisible(find.byKey(const ValueKey('btn_restore_backup')));
        await tester.pumpAndSettle();
        await tester.tap(find.byKey(const ValueKey('btn_restore_backup')));
        await tester.pumpAndSettle();

        expect(find.text('Restore Settings?'), findsOneWidget);
        expect(find.text('2 child devices'), findsOneWidget);
        expect(find.text('Emma Tablet, Leo Tablet'), findsOneWidget);
        expect(find.byKey(const ValueKey('btn_confirm_restore')), findsOneWidget);

        // Cancel dialog cleanly
        await tester.tap(find.text('Cancel'));
        await tester.pumpAndSettle();
        expect(find.text('Restore Settings?'), findsNothing);
      },
    );
  });
}
