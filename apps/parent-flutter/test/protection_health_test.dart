import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:provider/provider.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'package:parent_app/backup/settings_backup_service.dart';
import 'package:parent_app/health/protection_health_model.dart';
import 'package:parent_app/health/protection_health_repository.dart';
import 'package:parent_app/health/protection_health_screen.dart';
import 'package:parent_app/l10n/app_strings.dart';
import 'package:parent_app/pairing/device_list_screen.dart';
import 'package:parent_app/pairing/pairing_repository.dart';
import 'package:parent_app/volume/volume_control_screen.dart';
import 'package:parent_app/volume/volume_repository.dart';

class _HealthStatusMockPairingRepository extends PairingRepository {
  final List<PairedDevice> devices;

  _HealthStatusMockPairingRepository(
    this.devices, {
    super.httpClient,
  });

  @override
  Future<List<PairedDevice>> loadPairedDevices() async => List.of(devices);

  @override
  Future<List<PairedDevice>> loadAllPairedDevices() async => List.of(devices);
}

void main() {
  final testDevice = PairedDevice(
    id: 'tablet-health-1',
    name: 'Mia Tablet',
    token: 'sec_health_token',
    localIpAddress: '192.168.1.77',
    port: 8085,
    lastSeen: DateTime(2026, 12, 25, 10, 0),
  );

  Map<String, dynamic> buildHealthJson({
    String overallStatus = 'healthy',
    int criticalIssuesCount = 0,
    int warningIssuesCount = 0,
    bool accessibilityConnected = true,
    bool accessibilityConfigured = true,
    bool accessibilityMalfunctioning = false,
    bool overlayGranted = true,
    bool usageAccessGranted = true,
    bool batteryOptimizationIgnored = true,
    bool exactAlarmsGranted = true,
    bool fullScreenIntentGranted = true,
    bool postNotificationsGranted = true,
    bool notificationListenerGranted = true,
    bool dndAccessGranted = true,
    bool cameraGranted = true,
    bool callLogGranted = true,
    bool hasParentPin = true,
    bool widgetServiceRunning = true,
  }) =>
      {
        'status': 'success',
        'overallStatus': overallStatus,
        'criticalIssuesCount': criticalIssuesCount,
        'warningIssuesCount': warningIssuesCount,
        'androidSdkInt': 34,
        'appVersion': '1.2.7',
        'checks': {
          'accessibilityConnected': accessibilityConnected,
          'accessibilityConfigured': accessibilityConfigured,
          'accessibilityMalfunctioning': accessibilityMalfunctioning,
          'overlayGranted': overlayGranted,
          'usageAccessGranted': usageAccessGranted,
          'batteryOptimizationIgnored': batteryOptimizationIgnored,
          'exactAlarmsGranted': exactAlarmsGranted,
          'fullScreenIntentGranted': fullScreenIntentGranted,
          'postNotificationsGranted': postNotificationsGranted,
          'notificationListenerGranted': notificationListenerGranted,
          'dndAccessGranted': dndAccessGranted,
          'cameraGranted': cameraGranted,
          'callLogGranted': callLogGranted,
          'hasParentPin': hasParentPin,
          'widgetServiceRunning': widgetServiceRunning,
        },
      };

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    AppStrings.manualLocale = const Locale('en');
  });

  tearDown(() {
    AppStrings.manualLocale = null;
  });

  group('ProtectionHealthReport & VolumeState Health Parsing Tests', () {
    test('ProtectionHealthReport.fromJson parses all 15 checks and totals', () {
      final report = ProtectionHealthReport.fromJson(
        buildHealthJson(
          overallStatus: 'critical',
          criticalIssuesCount: 2,
          warningIssuesCount: 1,
          accessibilityConnected: false,
          accessibilityConfigured: true,
          accessibilityMalfunctioning: true,
          usageAccessGranted: false,
          hasParentPin: false,
        ),
      );

      expect(report.level, ProtectionHealthLevel.critical);
      expect(report.isCritical, isTrue);
      expect(report.criticalIssuesCount, 2);
      expect(report.warningIssuesCount, 1);
      expect(report.totalIssuesCount, 3);
      expect(report.androidSdkInt, 34);
      expect(report.appVersion, '1.2.7');
      expect(report.checks.isAccessibilityZombie, isTrue);
      expect(report.checks.usageAccessGranted, isFalse);
      expect(report.checks.hasParentPin, isFalse);
      expect(report.checks.cameraGranted, isTrue);
    });

    test('VolumeState.fromJson defaults health fields and parses optional health summary', () {
      final legacy = VolumeState.fromJson({'mediaVolume': 5});
      expect(legacy.healthStatus, 'healthy');
      expect(legacy.healthIssueCount, 0);
      expect(legacy.healthCriticalCount, 0);

      final withHealth = VolumeState.fromJson({
        'mediaVolume': 5,
        'healthStatus': 'critical',
        'healthIssueCount': 3,
        'healthCriticalCount': 1,
      });
      expect(withHealth.healthStatus, 'critical');
      expect(withHealth.healthIssueCount, 3);
      expect(withHealth.healthCriticalCount, 1);
    });
  });

  group('ProtectionHealthRepository HTTP Tests', () {
    test('sends X-Buddy-Token header to GET /health_status and caches report', () async {
      String? capturedHeader;
      Uri? capturedUri;

      final client = MockClient((request) async {
        capturedHeader = request.headers['X-Buddy-Token'];
        capturedUri = request.url;
        return http.Response(
          jsonEncode(
            buildHealthJson(
              overallStatus: 'warning',
              warningIssuesCount: 2,
              cameraGranted: false,
              hasParentPin: false,
            ),
          ),
          200,
        );
      });

      final repo = ProtectionHealthRepository(httpClient: client);
      final report = await repo.fetchHealthStatus(
        childToken: testDevice.token,
        localIpAddress: testDevice.localIpAddress,
      );

      expect(capturedUri.toString(), 'http://192.168.1.77:8085/health_status');
      expect(capturedHeader, testDevice.token);
      expect(report, isNotNull);
      expect(report!.isWarning, isTrue);
      expect(repo.reportFor(testDevice.token)?.warningIssuesCount, 2);
      expect(repo.errorFor(testDevice.token), isNull);
    });

    test('sets error on HTTP 401 unauthorized', () async {
      final client = MockClient((_) async => http.Response('Unauthorized', 401));
      final repo = ProtectionHealthRepository(httpClient: client);

      final report = await repo.fetchHealthStatus(
        childToken: testDevice.token,
        localIpAddress: testDevice.localIpAddress,
      );

      expect(report, isNull);
      expect(repo.errorFor(testDevice.token), isNotNull);
    });
  });

  group('ProtectionHealthScreen Widget Tests', () {
    const double viewportWidth = 412.0;
    const double viewportHeight = 800.0;
    const double statusBarHeight = 24.0;
    const double navBarHeight = 48.0;

    Widget buildScreen(
      ProtectionHealthRepository repo, {
      bool withInsets = true,
    }) {
      return MaterialApp(
        theme: ThemeData.dark(useMaterial3: true),
        builder: (context, child) => withInsets
            ? MediaQuery(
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
              )
            : child!,
        home: ProtectionHealthScreen(
          device: testDevice,
          localIpAddress: testDevice.localIpAddress,
          repository: repo,
        ),
      );
    }

    testWidgets('renders healthy state and respects 48dp bottom safe area', (tester) async {
      tester.view.physicalSize = const Size(viewportWidth, viewportHeight);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(() {
        tester.view.resetPhysicalSize();
        tester.view.resetDevicePixelRatio();
      });

      final repo = ProtectionHealthRepository(
        httpClient: MockClient(
          (_) async => http.Response(jsonEncode(buildHealthJson()), 200),
        ),
      );

      await tester.pumpWidget(buildScreen(repo));
      await tester.pumpAndSettle();

      expect(find.byKey(const ValueKey('health_status_banner')), findsOneWidget);
      expect(find.text('All Protections Active'), findsOneWidget);
      expect(find.byKey(const ValueKey('btn_refresh_health')), findsOneWidget);
      expect(find.text('Android API 34 • Child app v1.2.7'), findsOneWidget);

      final scrollView = tester.widget<SingleChildScrollView>(
        find.byType(SingleChildScrollView).first,
      );
      expect(
        (scrollView.padding! as EdgeInsets).bottom,
        equals(20.0 + navBarHeight),
      );
    });

    testWidgets('renders critical zombie accessibility state with fix hint', (tester) async {
      int fetchCalls = 0;
      final repo = ProtectionHealthRepository(
        httpClient: MockClient((_) async {
          fetchCalls++;
          return http.Response(
            jsonEncode(
              buildHealthJson(
                overallStatus: 'critical',
                criticalIssuesCount: 1,
                warningIssuesCount: 0,
                accessibilityConnected: false,
                accessibilityConfigured: true,
                accessibilityMalfunctioning: true,
              ),
            ),
            200,
          );
        }),
      );

      await tester.pumpWidget(buildScreen(repo, withInsets: false));
      await tester.pumpAndSettle();

      expect(find.text('Critical Protection Issues'), findsOneWidget);
      expect(find.text('Malfunction'), findsOneWidget);
      expect(find.textContaining('zombie state'), findsOneWidget);
      expect(fetchCalls, 1);

      // Tap refresh button triggers fresh fetch
      await tester.tap(find.byKey(const ValueKey('btn_refresh_health')));
      await tester.pumpAndSettle();
      expect(fetchCalls, 2);
    });

    testWidgets('renders warning state for missing recommended permissions', (tester) async {
      final repo = ProtectionHealthRepository(
        httpClient: MockClient(
          (_) async => http.Response(
            jsonEncode(
              buildHealthJson(
                overallStatus: 'warning',
                criticalIssuesCount: 0,
                warningIssuesCount: 2,
                overlayGranted: false,
                hasParentPin: false,
              ),
            ),
            200,
          ),
        ),
      );

      await tester.pumpWidget(buildScreen(repo, withInsets: false));
      await tester.pumpAndSettle();

      expect(find.text('Recommended Permissions Missing'), findsOneWidget);
      expect(find.text('2 warnings'), findsOneWidget);
      expect(find.text('Missing'), findsNWidgets(2));
    });
  });

  group('Dashboard & Device List Health/Backup Integration Tests', () {
    testWidgets(
      'VolumeControlScreen shows Focus health banner and Overview health + backup cards',
      (tester) async {
        final volumeRepo = VolumeRepository(
          httpClient: MockClient(
            (_) async => http.Response(
              jsonEncode({
                'mediaVolume': 8,
                'ringtoneVolume': 6,
                'alarmVolume': 10,
                'healthStatus': 'critical',
                'healthIssueCount': 2,
                'healthCriticalCount': 1,
              }),
              200,
            ),
          ),
        );
        final healthRepo = ProtectionHealthRepository(
          httpClient: MockClient(
            (_) async => http.Response(jsonEncode(buildHealthJson()), 200),
          ),
        );
        final backupService = SettingsBackupService(useNativeStorage: false);

        await tester.pumpWidget(
          MultiProvider(
            providers: [
              ChangeNotifierProvider<VolumeRepository>.value(value: volumeRepo),
              ChangeNotifierProvider<ProtectionHealthRepository>.value(
                value: healthRepo,
              ),
              ChangeNotifierProvider<SettingsBackupService>.value(
                value: backupService,
              ),
            ],
            child: MaterialApp(
              theme: ThemeData.dark(useMaterial3: true),
              home: VolumeControlScreen(device: testDevice),
            ),
          ),
        );
        await tester.pumpAndSettle();

        // Focus tab shows health warning banner
        expect(find.byKey(const ValueKey('banner_protection_health')), findsOneWidget);
        expect(find.text('Protection Alert: 1 critical issue'), findsOneWidget);

        // Switch to Overview tab -> verify Health & Backup cards
        await tester.tap(find.byKey(const ValueKey('dashboard_tab_overview')));
        await tester.pumpAndSettle();

        expect(
          find.byKey(const ValueKey('action_protection_health_button')),
          findsOneWidget,
        );
        expect(
          find.byKey(const ValueKey('action_backup_settings_button')),
          findsOneWidget,
        );

        volumeRepo.stopPolling();
      },
    );

    testWidgets(
      'DeviceListScreen shows health warning chip and Backup button in Settings dialog',
      (tester) async {
        final pairingRepo = _HealthStatusMockPairingRepository(
          [testDevice],
          httpClient: MockClient(
            (_) async => http.Response(
              jsonEncode({
                'status': 'online',
                'healthStatus': 'warning',
                'healthIssueCount': 2,
                'healthCriticalCount': 0,
              }),
              200,
            ),
          ),
        );
        final backupService = SettingsBackupService(useNativeStorage: false);

        await tester.pumpWidget(
          MultiProvider(
            providers: [
              ChangeNotifierProvider<SettingsBackupService>.value(
                value: backupService,
              ),
              ChangeNotifierProvider<ProtectionHealthRepository>(
                create: (_) => ProtectionHealthRepository(),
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

        // Compact protection health chip visible on device card
        expect(
          find.byKey(ValueKey('badge_device_health_${testDevice.id}')),
          findsOneWidget,
        );

        // Open Settings dialog -> Backup button present
        await tester.tap(find.byKey(const ValueKey('btn_app_settings')));
        await tester.pumpAndSettle();
        expect(
          find.byKey(const ValueKey('btn_open_backup_settings')),
          findsOneWidget,
        );
      },
    );
  });
}
