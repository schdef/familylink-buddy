import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:provider/provider.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:parent_app/l10n/app_strings.dart';
import 'package:parent_app/pairing/device_list_screen.dart';
import 'package:parent_app/pairing/pairing_repository.dart';
import 'package:parent_app/pause_mode/pause_mode_repository.dart';
import 'package:parent_app/screenshot/screenshot_repository.dart';
import 'package:parent_app/usage_summary/usage_telemetry_repository.dart';
import 'package:parent_app/volume/battery_badge.dart';
import 'package:parent_app/volume/volume_control_screen.dart';
import 'package:parent_app/volume/volume_repository.dart';
import 'package:parent_app/widget/parent_widget_service.dart';

// Valid 1x1 transparent PNG.
const String _samplePngBase64 =
    'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==';

Widget _wrapWithSafeArea(
  Widget child, {
  Brightness brightness = Brightness.dark,
}) {
  return MaterialApp(
    theme: ThemeData(
      useMaterial3: true,
      brightness: brightness,
      colorScheme: ColorScheme.fromSeed(
        seedColor: const Color(0xFF6366F1),
        brightness: brightness,
      ),
    ),
    home: MediaQuery(
      data: const MediaQueryData(
        size: Size(412, 800),
        padding: EdgeInsets.only(bottom: 48),
        viewPadding: EdgeInsets.only(bottom: 48),
      ),
      child: child,
    ),
  );
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    AppStrings.manualLocale = const Locale('en');
    ParentWidgetService.instance.configureForTesting(
      isAndroidPlatformOverride: () => false,
    );
  });

  tearDown(() {
    AppStrings.manualLocale = null;
    ParentWidgetService.instance.configureForTesting(
      isAndroidPlatformOverride: () => false,
    );
  });

  group('VolumeState Battery Parsing (#1)', () {
    test('parses int, double, numeric string, clamping, negative & null', () {
      expect(VolumeState.fromJson({'batteryLevel': 0}).batteryLevel, 0);
      expect(VolumeState.fromJson({'batteryLevel': 100}).batteryLevel, 100);
      expect(VolumeState.fromJson({'batteryLevel': -1}).batteryLevel, isNull);
      expect(VolumeState.fromJson({'batteryLevel': 150}).batteryLevel, 100);
      expect(VolumeState.fromJson({'batteryLevel': null}).batteryLevel, isNull);
      expect(VolumeState.fromJson({}).batteryLevel, isNull);
      expect(VolumeState.fromJson({'batteryLevel': '72'}).batteryLevel, 72);
      expect(VolumeState.fromJson({'batteryLevel': 55.6}).batteryLevel, 55);
      expect(VolumeState.fromJson({'isCharging': true}).isCharging, isTrue);
      expect(VolumeState.fromJson({'isCharging': false}).isCharging, isFalse);
      expect(VolumeState.fromJson({'isCharging': 'true'}).isCharging, isTrue);
      expect(VolumeState.fromJson({}).isCharging, isFalse);
    });

    test('VolumeRepository exposes batteryLevel and isCharging getters',
        () async {
      final mockClient = MockClient((req) async {
        return http.Response(
          jsonEncode({
            'mediaVolume': 7,
            'maxMediaVolume': 15,
            'batteryLevel': 68,
            'isCharging': true,
            'timestamp': DateTime.now().millisecondsSinceEpoch,
          }),
          200,
        );
      });
      final repo = VolumeRepository(httpClient: mockClient);
      repo.localIpAddress = '192.168.1.50';
      await repo.requestVolumeReport('tok-1');

      expect(repo.batteryLevel, 68);
      expect(repo.isCharging, isTrue);
      repo.dispose();
    });

    test('requestVolumeReport forwards isBedtimeBlocked/isBedtime/bedtimeActive to ParentWidgetService',
        () async {
      final recorded = <MethodCall>[];
      const testChannel = MethodChannel('com.familylink.buddy.parent/widget');
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(testChannel, (call) async {
        recorded.add(call);
        return null;
      });
      addTearDown(() {
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .setMockMethodCallHandler(testChannel, null);
      });

      ParentWidgetService.instance.configureForTesting(
        channel: testChannel,
        isAndroidPlatformOverride: () => true,
      );

      final mockClient = MockClient((req) async {
        return http.Response(
          jsonEncode({
            'mediaVolume': 4,
            'maxMediaVolume': 15,
            'batteryLevel': 51,
            'isCharging': false,
            'isBedtimeBlocked': true,
            'sharedPoolTotalMinutes': 120,
            'sharedPoolRemainingMinutes': 35,
            'timestamp': DateTime.now().millisecondsSinceEpoch,
          }),
          200,
        );
      });

      final repo = VolumeRepository(httpClient: mockClient);
      repo.localIpAddress = '192.168.1.50';
      await repo.requestVolumeReport('tok-bed');
      await Future<void>.delayed(Duration.zero);

      expect(recorded.length, 1);
      expect(recorded.first.method, 'updateStatus');
      final args = Map<String, dynamic>.from(recorded.first.arguments as Map);
      expect(args['isBedtime'], isTrue);
      expect(args['port'], 8085);
      expect(args['batteryLevel'], 51);
      expect(args['sharedPoolTotalMinutes'], 120);
      expect(args['sharedPoolRemainingMinutes'], 35);
      repo.dispose();
    });
  });

  group('BatteryBadge Widget', () {
    for (final brightness in [Brightness.dark, Brightness.light]) {
      testWidgets('renders semantic colors & charging bolt (${brightness.name})',
          (tester) async {
        await tester.pumpWidget(
          _wrapWithSafeArea(
            const Scaffold(
              body: Column(
                children: [
                  BatteryBadge(batteryLevel: 85, isCharging: false),
                  BatteryBadge(batteryLevel: 32, isCharging: true, compact: true),
                  BatteryBadge(batteryLevel: 12, isCharging: false),
                  BatteryBadge(batteryLevel: null),
                ],
              ),
            ),
            brightness: brightness,
          ),
        );

        expect(find.text('85%'), findsOneWidget);
        expect(find.text('32%'), findsOneWidget);
        expect(find.text('12%'), findsOneWidget);
        expect(find.text('Battery --'), findsOneWidget);
        expect(find.byIcon(Icons.bolt_rounded), findsOneWidget);

        // Verify exact semantic colors
        final highIcon = tester.widget<Icon>(
          find.byIcon(Icons.battery_5_bar_rounded),
        );
        expect(highIcon.color, BatteryBadge.positiveGreen);

        final midIcon = tester.widget<Icon>(
          find.byIcon(Icons.battery_charging_full_rounded),
        );
        expect(midIcon.color, BatteryBadge.warningAmber);

        final lowIcon = tester.widget<Icon>(
          find.byIcon(Icons.battery_alert_rounded),
        );
        final ctx = tester.element(find.byIcon(Icons.battery_alert_rounded));
        expect(lowIcon.color, Theme.of(ctx).colorScheme.error);
      });
    }
  });

  group('ParentWidgetService MethodChannel bridge', () {
    test('sends updateStatus, updateScreenshot & refreshWidgets on Android',
        () async {
      final recorded = <MethodCall>[];
      const testChannel = MethodChannel('com.familylink.buddy.parent/widget');
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(testChannel, (call) async {
        recorded.add(call);
        return null;
      });
      addTearDown(() {
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .setMockMethodCallHandler(testChannel, null);
      });

      final service = ParentWidgetService(
        channel: testChannel,
        isAndroidPlatformOverride: () => true,
      );

      await service.syncStatus(
        deviceId: 'tab-1',
        deviceName: 'Mia Tab',
        ip: '192.168.1.10',
        port: 8085,
        token: 'tok-1',
        isOnline: true,
        isBedtime: false,
        batteryLevel: 74,
        isCharging: true,
        isMusicActive: true,
        mediaTitle: 'Song A',
        sharedPoolTotalMinutes: 90,
        sharedPoolRemainingMinutes: 25,
        updatedAtMillis: 1234567890,
      );

      await service.syncPairedDevices(
        [
          PairedDevice(
            id: 'tab-1',
            name: 'Mia Tab',
            token: 'tok-1',
            localIpAddress: '192.168.1.10',
            port: 8085,
            lastSeen: DateTime.fromMillisecondsSinceEpoch(1234567890),
          ),
          PairedDevice(
            id: 'tab-2',
            name: 'Leo Tab',
            token: 'tok-2',
            localIpAddress: '192.168.1.20',
            port: 8085,
            lastSeen: DateTime.fromMillisecondsSinceEpoch(1234567890),
          ),
        ],
        extraStatus: {
          'tab-1': {
            'batteryLevel': 74,
            'isCharging': true,
            'isOnline': true,
            'sharedPoolTotalMinutes': 90,
            'sharedPoolRemainingMinutes': 25,
          },
        },
      );

      await service.syncScreenshot(
        deviceId: 'tab-1',
        deviceName: 'Mia Tab',
        imageBase64: _samplePngBase64,
        capturedAtMillis: 1234567999,
      );

      await service.refreshWidgets();

      expect(recorded.length, 4);
      expect(recorded[0].method, 'updateStatus');
      final statusArgs = Map<String, dynamic>.from(recorded[0].arguments as Map);
      expect(statusArgs['deviceId'], 'tab-1');
      expect(statusArgs['batteryLevel'], 74);
      expect(statusArgs['isCharging'], isTrue);
      expect(statusArgs['isMusicActive'], isTrue);
      expect(statusArgs['mediaTitle'], 'Song A');
      expect(statusArgs['sharedPoolTotalMinutes'], 90);
      expect(statusArgs['sharedPoolRemainingMinutes'], 25);

      expect(recorded[1].method, 'syncPairedDevices');
      final syncArgs = Map<String, dynamic>.from(recorded[1].arguments as Map);
      final devicesList = syncArgs['devices'] as List;
      expect(devicesList.length, 2);
      final firstDev = Map<String, dynamic>.from(devicesList[0] as Map);
      expect(firstDev['deviceId'], 'tab-1');
      expect(firstDev['deviceName'], 'Mia Tab');
      expect(firstDev['ip'], '192.168.1.10');
      expect(firstDev['port'], 8085);
      expect(firstDev['token'], 'tok-1');
      expect(firstDev['batteryLevel'], 74);
      expect(firstDev['isCharging'], isTrue);
      expect(firstDev['isOnline'], isTrue);
      expect(firstDev['sharedPoolTotalMinutes'], 90);
      expect(firstDev['sharedPoolRemainingMinutes'], 25);
      final secondDev = Map<String, dynamic>.from(devicesList[1] as Map);
      expect(secondDev['deviceId'], 'tab-2');
      expect(secondDev['batteryLevel'], -1);

      expect(recorded[2].method, 'updateScreenshot');
      final shotArgs = Map<String, dynamic>.from(recorded[2].arguments as Map);
      expect(shotArgs['deviceId'], 'tab-1');
      expect(shotArgs['imageBase64'], _samplePngBase64);

      expect(recorded[3].method, 'refreshWidgets');

      // Screenshot is cached locally for Glance card preview
      final loaded = await service.loadCachedScreenshot('tab-1');
      expect(loaded, isNotNull);
      expect(loaded!.imageBase64, _samplePngBase64);
    });

    test('gracefully ignores MissingPluginException', () async {
      const testChannel = MethodChannel('com.familylink.buddy.parent/widget');
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(testChannel, (call) async {
        throw MissingPluginException('not registered');
      });
      addTearDown(() {
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .setMockMethodCallHandler(testChannel, null);
      });

      final service = ParentWidgetService(
        channel: testChannel,
        isAndroidPlatformOverride: () => true,
      );

      await expectLater(
        service.syncStatus(
          deviceId: 'd1',
          deviceName: 'Kid',
          ip: '192.168.1.2',
          port: 8085,
          token: 't1',
          isOnline: true,
          batteryLevel: -1,
        ),
        completes,
      );
      await expectLater(service.refreshWidgets(), completes);
    });

    test('PairingRepository save/remove/clear trigger syncPairedDevices',
        () async {
      final recorded = <MethodCall>[];
      const testChannel = MethodChannel('com.familylink.buddy.parent/widget');
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(testChannel, (call) async {
        recorded.add(call);
        return null;
      });
      addTearDown(() {
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .setMockMethodCallHandler(testChannel, null);
      });

      ParentWidgetService.instance.configureForTesting(
        channel: testChannel,
        isAndroidPlatformOverride: () => true,
      );

      final repo = PairingRepository();
      final d1 = PairedDevice(
        id: 'd1',
        name: 'Emma',
        token: 't1',
        localIpAddress: '192.168.1.5',
        port: 8085,
        lastSeen: DateTime.now(),
      );
      await repo.savePairedDevice(d1);
      await Future<void>.delayed(Duration.zero);

      expect(
        recorded.where((c) => c.method == 'syncPairedDevices').length,
        1,
      );
      final firstArgs = Map<String, dynamic>.from(
        recorded.firstWhere((c) => c.method == 'syncPairedDevices').arguments
            as Map,
      );
      expect((firstArgs['devices'] as List).length, 1);

      await repo.clearPairedDevice();
      await Future<void>.delayed(Duration.zero);
      final lastSync =
          recorded.lastWhere((c) => c.method == 'syncPairedDevices');
      final lastArgs = Map<String, dynamic>.from(lastSync.arguments as Map);
      expect((lastArgs['devices'] as List), isEmpty);
    });
  });

  group('DeviceListScreen & VolumeControlScreen Glance integration', () {
    testWidgets('DeviceListScreen shows compact BatteryBadge from /status',
        (tester) async {
      final device = PairedDevice(
        id: 'dev-bat-1',
        name: 'Leo Tablet',
        token: 'tok-bat-1',
        lastSeen: DateTime.now(),
        localIpAddress: '192.168.1.88',
        port: 8085,
      );

      final mockClient = MockClient((req) async {
        if (req.url.path == '/status') {
          return http.Response(
            jsonEncode({
              'deviceId': device.id,
              'deviceName': device.name,
              'batteryLevel': 42,
              'isCharging': true,
            }),
            200,
          );
        }
        return http.Response('{}', 200);
      });

      final pairingRepo = PairingRepository(httpClient: mockClient);
      await pairingRepo.savePairedDevice(device);

      await tester.pumpWidget(
        _wrapWithSafeArea(
          MultiProvider(
            providers: [
              ChangeNotifierProvider(create: (_) => PauseModeRepository()),
            ],
            child: DeviceListScreen(
              repository: pairingRepo,
              autoRediscover: false,
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(
        find.byKey(const ValueKey('device_battery_badge_dev-bat-1')),
        findsOneWidget,
      );
      expect(find.text('42%'), findsOneWidget);
      expect(find.byIcon(Icons.bolt_rounded), findsOneWidget);
    });

    testWidgets(
        'VolumeControlScreen Glance Card displays battery, thumbnail, quick capture at 412x800',
        (tester) async {
      await tester.binding.setSurfaceSize(const Size(412, 800));
      addTearDown(() => tester.binding.setSurfaceSize(null));

      final device = PairedDevice(
        id: 'dev-glance',
        name: 'Mia Tablet',
        token: 'tok-glance',
        lastSeen: DateTime.now(),
        localIpAddress: '192.168.1.44',
        port: 8085,
      );

      final volumeClient = MockClient((req) async {
        return http.Response(
          jsonEncode({
            'mediaVolume': 5,
            'maxMediaVolume': 15,
            'batteryLevel': 79,
            'isCharging': false,
            'timestamp': DateTime.now().millisecondsSinceEpoch,
          }),
          200,
        );
      });

      final screenClient = MockClient((req) async {
        if (req.url.path == '/take_screenshot') {
          return http.Response(
            jsonEncode({
              'id': 'shot-1',
              'base64Image': _samplePngBase64,
              'timestamp': DateTime.now().millisecondsSinceEpoch,
            }),
            200,
          );
        }
        return http.Response('{}', 200);
      });

      final usageClient = MockClient((req) async {
        return http.Response(jsonEncode({'days': []}), 200);
      });

      final volRepo = VolumeRepository(httpClient: volumeClient);
      final screenRepo = ScreenshotRepository(httpClient: screenClient);
      final usageRepo = UsageTelemetryRepository(httpClient: usageClient);

      await tester.pumpWidget(
        _wrapWithSafeArea(
          MultiProvider(
            providers: [
              ChangeNotifierProvider.value(value: volRepo),
              ChangeNotifierProvider.value(value: screenRepo),
              ChangeNotifierProvider.value(value: usageRepo),
              ChangeNotifierProvider(create: (_) => PauseModeRepository()),
            ],
            child: VolumeControlScreen(device: device),
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.byKey(const ValueKey('focus_screenshot_card')), findsOneWidget);
      expect(find.byKey(const ValueKey('header_battery_badge')), findsOneWidget);
      expect(find.byKey(const ValueKey('glance_battery_badge')), findsOneWidget);
      expect(
        find.descendant(
          of: find.byKey(const ValueKey('glance_battery_badge')),
          matching: find.text('79%'),
        ),
        findsOneWidget,
      );
      expect(find.text('No screenshot yet'), findsOneWidget);
      expect(find.byKey(const ValueKey('usage_summary_card')), findsOneWidget);

      // Tap quick capture button
      await tester.tap(find.byKey(const ValueKey('glance_quick_capture_btn')));
      await tester.pumpAndSettle();

      expect(find.text('Latest screenshot'), findsOneWidget);
      expect(find.byType(Image), findsOneWidget);
      expect(tester.takeException(), isNull);
    });
  });
}
