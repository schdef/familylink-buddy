import 'dart:async';
import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:provider/provider.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:parent_app/alarm_clock/alarm_clock_repository.dart';
import 'package:parent_app/app_limits/app_limits_repository.dart';
import 'package:parent_app/bedtime/bedtime_repository.dart';
import 'package:parent_app/comms/comms_repository.dart';
import 'package:parent_app/l10n/app_strings.dart';
import 'package:parent_app/pairing/device_list_screen.dart';
import 'package:parent_app/pairing/device_rediscovery_coordinator.dart';
import 'package:parent_app/pairing/lan_discovery_service.dart';
import 'package:parent_app/pairing/pairing_repository.dart';
import 'package:parent_app/screenshot/screenshot_repository.dart';
import 'package:parent_app/time_bank/time_bank_repository.dart';
import 'package:parent_app/volume/volume_control_screen.dart';
import 'package:parent_app/volume/volume_repository.dart';

class _MockHttpClient extends http.BaseClient {
  final Future<http.Response> Function(http.Request request) handler;
  _MockHttpClient(this.handler);

  @override
  Future<http.StreamedResponse> send(http.BaseRequest request) async {
    final httpRequest = request as http.Request;
    final response = await handler(httpRequest);
    return http.StreamedResponse(
      Stream.value(response.bodyBytes),
      response.statusCode,
      headers: response.headers,
    );
  }
}

class _CountingLanDiscoveryService extends LanDiscoveryService {
  int discoverCalls = 0;
  final Future<String?> Function({
    required String deviceId,
    int port,
    String? token,
    String? preferredIp,
  }) onDiscover;

  _CountingLanDiscoveryService({
    required this.onDiscover,
  });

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
    discoverCalls++;
    return onDiscover(
      deviceId: deviceId,
      port: port,
      token: token,
      preferredIp: preferredIp,
    );
  }
}

class _FakePairingRepository extends PairingRepository {
  List<PairedDevice> devices;
  final bool Function(String ip)? connectivityChecker;
  String? updatedIp;
  String? updatedDeviceId;

  _FakePairingRepository({
    required this.devices,
    this.connectivityChecker,
  });

  @override
  Future<List<PairedDevice>> loadAllPairedDevices() async => List.of(devices);

  @override
  Future<List<PairedDevice>> loadPairedDevices() async => List.of(devices);

  @override
  Future<PairedDevice?> loadPairedDevice() async =>
      devices.isNotEmpty ? devices.first : null;

  @override
  Future<void> updateDeviceIp(String newIp, {String? deviceId, int? port}) async {
    updatedIp = newIp;
    updatedDeviceId = deviceId;
    devices = devices
        .map((d) => (deviceId == null || d.id == deviceId || d.token == deviceId)
            ? d.copyWith(localIpAddress: newIp, port: port ?? d.port)
            : d)
        .toList();
  }

  @override
  Future<bool> verifyDeviceConnectivity(
    String ip,
    int port,
    String token, {
    http.Client? client,
    Duration timeout = const Duration(seconds: 7),
  }) async {
    return connectivityChecker?.call(ip) ?? false;
  }
}

void main() {
  setUp(() {
    SharedPreferences.setMockInitialValues({});
    DeviceRediscoveryCoordinator.instance.resetForTesting();
    AppStrings.manualLocale = const Locale('en');
  });

  tearDown(() {
    DeviceRediscoveryCoordinator.instance.resetForTesting();
    AppStrings.manualLocale = null;
  });

  group('DeviceRediscoveryCoordinator Unit Tests', () {
    test('deduplicates concurrent rediscoverDevice calls per deviceId and updates repository', () async {
      final repo = _FakePairingRepository(
        devices: [
          PairedDevice(
            id: 'kid-1',
            name: 'Kid 1',
            token: 'tok-1',
            localIpAddress: '192.168.1.20',
            lastSeen: DateTime.now(),
          ),
        ],
      );

      final completer = Completer<String?>();
      final discovery = _CountingLanDiscoveryService(
        onDiscover: ({
          required String deviceId,
          int port = 8085,
          String? token,
          String? preferredIp,
        }) =>
            completer.future,
      );

      final coordinator = DeviceRediscoveryCoordinator(
        discoveryService: discovery,
        pairingRepository: repo,
        cooldown: const Duration(seconds: 30),
      );

      final callbackUpdates = <(String, String, int)>[];
      coordinator.addOnIpUpdatedListener((id, ip, port) {
        callbackUpdates.add((id, ip, port));
      });

      final f1 = coordinator.rediscoverDevice(deviceId: 'kid-1', token: 'tok-1');
      final f2 = coordinator.rediscoverDevice(deviceId: 'kid-1', token: 'tok-1');

      expect(identical(f1, f2), isTrue);
      expect(coordinator.isRediscovering('kid-1'), isTrue);
      await Future<void>.delayed(Duration.zero);
      expect(discovery.discoverCalls, 1);

      completer.complete('192.168.178.44');
      final results = await Future.wait([f1, f2]);

      expect(results, ['192.168.178.44', '192.168.178.44']);
      expect(discovery.discoverCalls, 1);
      expect(coordinator.isRediscovering('kid-1'), isFalse);
      expect(repo.updatedDeviceId, 'kid-1');
      expect(repo.updatedIp, '192.168.178.44');
      expect(callbackUpdates, [('kid-1', '192.168.178.44', 8085)]);
    });

    test('enforces cooldown unless force: true is passed', () async {
      DateTime now = DateTime(2026, 11, 28, 12, 0, 0);
      final repo = _FakePairingRepository(
        devices: [
          PairedDevice(
            id: 'kid-2',
            name: 'Kid 2',
            token: 'tok-2',
            localIpAddress: '192.168.1.30',
            lastSeen: now,
          ),
        ],
      );

      String? nextIp = '192.168.178.50';
      final discovery = _CountingLanDiscoveryService(
        onDiscover: ({
          required String deviceId,
          int port = 8085,
          String? token,
          String? preferredIp,
        }) async =>
            nextIp,
      );

      final coordinator = DeviceRediscoveryCoordinator(
        discoveryService: discovery,
        pairingRepository: repo,
        cooldown: const Duration(seconds: 15),
        clock: () => now,
      );

      expect(await coordinator.rediscoverDevice(deviceId: 'kid-2'), '192.168.178.50');
      expect(discovery.discoverCalls, 1);

      // Within cooldown: returns cached IP without re-scanning
      now = now.add(const Duration(seconds: 5));
      nextIp = '192.168.178.60';
      expect(await coordinator.rediscoverDevice(deviceId: 'kid-2'), '192.168.178.50');
      expect(discovery.discoverCalls, 1);

      // Forced rediscovery bypasses cooldown
      expect(
        await coordinator.rediscoverDevice(deviceId: 'kid-2', force: true),
        '192.168.178.60',
      );
      expect(discovery.discoverCalls, 2);

      // After cooldown expires, normal rediscovery runs again
      now = now.add(const Duration(seconds: 20));
      nextIp = '192.168.178.70';
      expect(await coordinator.rediscoverDevice(deviceId: 'kid-2'), '192.168.178.70');
      expect(discovery.discoverCalls, 3);
    });
  });

  group('DeviceListScreen Auto-Rediscovery & Reconnect UI Tests', () {
    testWidgets('shows searching state then transitions to Online with new IP when old IP fails',
        (tester) async {
      final repo = _FakePairingRepository(
        devices: [
          PairedDevice(
            id: 'tab-auto-1',
            name: 'Felix Tab',
            token: 'tok-auto-1',
            localIpAddress: '192.168.1.50',
            lastSeen: DateTime.now(),
          ),
        ],
        connectivityChecker: (ip) => ip == '192.168.178.55',
      );

      final completer = Completer<String?>();
      final discovery = _CountingLanDiscoveryService(
        onDiscover: ({
          required String deviceId,
          int port = 8085,
          String? token,
          String? preferredIp,
        }) {
          expect(preferredIp, '192.168.1.50');
          return completer.future;
        },
      );
      final coordinator = DeviceRediscoveryCoordinator(
        discoveryService: discovery,
        pairingRepository: repo,
      );

      await tester.pumpWidget(
        MaterialApp(
          home: DeviceListScreen(
            repository: repo,
            rediscoveryCoordinator: coordinator,
          ),
        ),
      );

      await tester.pump();
      await tester.pump();

      // Should display localized searching state while rediscovery is in flight
      expect(find.text('Searching Wi-Fi...'), findsOneWidget);

      completer.complete('192.168.178.55');
      await tester.pumpAndSettle();

      expect(find.text('Online • LAN (192.168.178.55)'), findsOneWidget);
      expect(repo.updatedIp, '192.168.178.55');
      expect(repo.updatedDeviceId, 'tab-auto-1');
    });

    testWidgets('offline card shows manual Reconnect button and reconnects when tapped',
        (tester) async {
      AppStrings.manualLocale = const Locale('de');
      final repo = _FakePairingRepository(
        devices: [
          PairedDevice(
            id: 'tab-off-1',
            name: 'Emma Tab',
            token: 'tok-off-1',
            localIpAddress: '192.168.1.60',
            lastSeen: DateTime.now(),
          ),
        ],
        connectivityChecker: (_) => false,
      );

      String? discoveredIp;
      final discovery = _CountingLanDiscoveryService(
        onDiscover: ({
          required String deviceId,
          int port = 8085,
          String? token,
          String? preferredIp,
        }) async =>
            discoveredIp,
      );
      final coordinator = DeviceRediscoveryCoordinator(
        discoveryService: discovery,
        pairingRepository: repo,
      );

      await tester.pumpWidget(
        MaterialApp(
          home: DeviceListScreen(
            repository: repo,
            rediscoveryCoordinator: coordinator,
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('Offline • LAN (192.168.1.60)'), findsOneWidget);
      final reconnectBtn = find.byKey(const ValueKey('btn_reconnect_tab-off-1'));
      expect(reconnectBtn, findsOneWidget);
      expect(find.text('Neu verbinden'), findsOneWidget);

      // Device comes back online on a new Wi-Fi subnet; tap manual Reconnect
      discoveredIp = '192.168.178.99';
      await tester.tap(reconnectBtn);
      await tester.pumpAndSettle();

      expect(find.text('Online • LAN (192.168.178.99)'), findsOneWidget);
      expect(find.text('Wieder verbunden unter 192.168.178.99'), findsOneWidget);
      expect(find.byKey(const ValueKey('btn_reconnect_tab-off-1')), findsNothing);
    });

    testWidgets('auto-triggers rediscovery when device has no cached IP', (tester) async {
      final repo = _FakePairingRepository(
        devices: [
          PairedDevice(
            id: 'tab-noip-1',
            name: 'NoIP Tab',
            token: 'tok-noip-1',
            localIpAddress: null,
            lastSeen: DateTime.now(),
          ),
        ],
      );

      final discovery = _CountingLanDiscoveryService(
        onDiscover: ({
          required String deviceId,
          int port = 8085,
          String? token,
          String? preferredIp,
        }) async =>
            '192.168.178.66',
      );
      final coordinator = DeviceRediscoveryCoordinator(
        discoveryService: discovery,
        pairingRepository: repo,
      );

      await tester.pumpWidget(
        MaterialApp(
          home: DeviceListScreen(
            repository: repo,
            rediscoveryCoordinator: coordinator,
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(discovery.discoverCalls, 1);
      expect(find.text('Online • LAN (192.168.178.66)'), findsOneWidget);
      expect(repo.updatedIp, '192.168.178.66');
    });
  });

  group('VolumeControlScreen & Repository Auto-Reconnect Tests', () {
    testWidgets('VolumeControlScreen updates current device IP when coordinator discovers new IP',
        (tester) async {
      final client = _MockHttpClient((req) async {
        return http.Response(
          jsonEncode({
            'mediaVolume': 6,
            'ringtoneVolume': 6,
            'alarmVolume': 6,
            'isMusicActive': false,
          }),
          200,
        );
      });
      final volumeRepo = VolumeRepository(httpClient: client);
      final device = PairedDevice(
        id: 'dev-vol-1',
        name: 'Felix Tab',
        token: 'tok-vol-1',
        localIpAddress: '192.168.1.10',
        lastSeen: DateTime.now(),
      );

      final repo = _FakePairingRepository(devices: [device]);
      final discovery = _CountingLanDiscoveryService(
        onDiscover: ({
          required String deviceId,
          int port = 8085,
          String? token,
          String? preferredIp,
        }) async =>
            '192.168.178.77',
      );

      await tester.pumpWidget(
        ChangeNotifierProvider<VolumeRepository>.value(
          value: volumeRepo,
          child: MaterialApp(
            home: VolumeControlScreen(device: device),
          ),
        ),
      );
      await tester.pump();

      await DeviceRediscoveryCoordinator.instance.rediscoverDevice(
        deviceId: 'dev-vol-1',
        token: 'tok-vol-1',
        pairingRepository: repo,
        discoveryService: discovery,
      );
      await tester.pump();

      expect(volumeRepo.localIpAddress, '192.168.178.77');
    });

    test('AppLimitsRepository, BedtimeRepository, ScreenshotRepository, and CommsRepository rediscover on failure',
        () async {
      final paired = PairedDevice(
        id: 'kid-shared-1',
        name: 'Shared Tab',
        token: 'tok-shared-1',
        localIpAddress: '192.168.1.10',
        lastSeen: DateTime.now(),
      );
      final pairingRepo = _FakePairingRepository(devices: [paired]);
      final discovery = _CountingLanDiscoveryService(
        onDiscover: ({
          required String deviceId,
          int port = 8085,
          String? token,
          String? preferredIp,
        }) async =>
            '192.168.178.123',
      );
      final coordinator = DeviceRediscoveryCoordinator(
        discoveryService: discovery,
        pairingRepository: pairingRepo,
      );

      final requestedHosts = <String>[];
      final client = _MockHttpClient((req) async {
        requestedHosts.add(req.url.host);
        if (req.url.host == '192.168.1.10') {
          throw Exception('Connection refused');
        }
        if (req.url.path == '/get_app_rules') {
          return http.Response(
            jsonEncode({
              'rules': {'blacklistedPackages': [], 'categories': []},
            }),
            200,
          );
        }
        if (req.url.path == '/get_schedule') {
          return http.Response(jsonEncode({'isEnabled': false}), 200);
        }
        if (req.url.path == '/take_screenshot') {
          return http.Response(jsonEncode({'base64Image': 'ZmFrZQ=='}), 200);
        }
        if (req.url.path == '/call_logs' || req.url.path == '/chat_logs') {
          return http.Response(jsonEncode({'records': []}), 200);
        }
        return http.Response('OK', 200);
      });

      final appLimitsRepo = AppLimitsRepository(
        httpClient: client,
        rediscoveryCoordinator: coordinator,
        pairingRepository: pairingRepo,
      )..setDiscoveryDependencies(deviceId: 'kid-shared-1');

      final bedtimeRepo = BedtimeRepository(
        httpClient: client,
        rediscoveryCoordinator: coordinator,
        pairingRepository: pairingRepo,
      )..setDiscoveryDependencies(deviceId: 'kid-shared-1');

      final screenshotRepo = ScreenshotRepository(
        httpClient: client,
        rediscoveryCoordinator: coordinator,
        pairingRepository: pairingRepo,
      )..setDiscoveryDependencies(deviceId: 'kid-shared-1');

      final commsRepo = CommsRepository(
        httpClient: client,
        rediscoveryCoordinator: coordinator,
        pairingRepository: pairingRepo,
      )..setDiscoveryDependencies(deviceId: 'kid-shared-1');

      // Initial calls fail on old IP -> triggers deduplicated rediscovery
      expect(await appLimitsRepo.fetchRules('tok-shared-1', localIpAddress: '192.168.1.10'), isFalse);
      await Future.delayed(const Duration(milliseconds: 30));

      // All 4 repositories should now automatically hold the newly discovered IP
      expect(appLimitsRepo.localIpAddress, '192.168.178.123');
      expect(bedtimeRepo.localIpAddress, '192.168.178.123');
      expect(screenshotRepo.localIpAddress, '192.168.178.123');
      expect(commsRepo.localIpAddress, '192.168.178.123');
      expect(discovery.discoverCalls, 1);

      // Subsequent calls route to the new IP even if caller passes old IP
      expect(await appLimitsRepo.fetchRules('tok-shared-1', localIpAddress: '192.168.1.10'), isTrue);
      expect(await bedtimeRepo.fetchSchedule('tok-shared-1', localIpAddress: '192.168.1.10'), isTrue);
      expect(await screenshotRepo.captureScreenshot('tok-shared-1', localIpAddress: '192.168.1.10'), isNotNull);
      expect(await commsRepo.syncLogs('192.168.1.10', 'tok-shared-1', 'kid-shared-1'), isTrue);

      expect(requestedHosts.where((h) => h == '192.168.178.123').length, greaterThanOrEqualTo(4));

      appLimitsRepo.dispose();
      bedtimeRepo.dispose();
      screenshotRepo.dispose();
      commsRepo.dispose();
    });

    test('TimeBankRepository and AlarmClockRepository rediscover on failure and update localIpAddress',
        () async {
      final paired = PairedDevice(
        id: 'kid-tb-alarm-1',
        name: 'Shared Tab 2',
        token: 'tok-tb-alarm-1',
        localIpAddress: '192.168.1.12',
        lastSeen: DateTime.now(),
      );
      final pairingRepo = _FakePairingRepository(devices: [paired]);
      final discovery = _CountingLanDiscoveryService(
        onDiscover: ({
          required String deviceId,
          int port = 8085,
          String? token,
          String? preferredIp,
        }) async =>
            '192.168.178.124',
      );
      final coordinator = DeviceRediscoveryCoordinator(
        discoveryService: discovery,
        pairingRepository: pairingRepo,
      );

      final requestedHosts = <String>[];
      final client = _MockHttpClient((req) async {
        requestedHosts.add(req.url.host);
        if (req.url.host == '192.168.1.12') {
          throw Exception('Connection refused');
        }
        if (req.url.path == '/time_bank/state') {
          return http.Response(
            jsonEncode({'balance': 42, 'todayDeltaMinutes': 10}),
            200,
          );
        }
        if (req.url.path == '/get_alarm') {
          return http.Response(
            jsonEncode({'isEnabled': true, 'hour': 7, 'minute': 15}),
            200,
          );
        }
        return http.Response('OK', 200);
      });

      final timeBankRepo = TimeBankRepository(
        httpClient: client,
        rediscoveryCoordinator: coordinator,
        pairingRepository: pairingRepo,
      )..setDiscoveryDependencies(deviceId: 'kid-tb-alarm-1');

      final alarmRepo = AlarmClockRepository(
        httpClient: client,
        rediscoveryCoordinator: coordinator,
        pairingRepository: pairingRepo,
      )..setDiscoveryDependencies(deviceId: 'kid-tb-alarm-1');

      // Initial call fails on old IP -> triggers deduplicated rediscovery
      expect(
        await timeBankRepo.fetchState('tok-tb-alarm-1', localIpAddress: '192.168.1.12'),
        isFalse,
      );
      await Future.delayed(const Duration(milliseconds: 30));

      expect(timeBankRepo.localIpAddress, '192.168.178.124');
      expect(alarmRepo.localIpAddress, '192.168.178.124');
      expect(discovery.discoverCalls, 1);

      // Subsequent calls route to the newly discovered IP even if caller passes old IP
      expect(
        await timeBankRepo.fetchState('tok-tb-alarm-1', localIpAddress: '192.168.1.12'),
        isTrue,
      );
      expect(
        await alarmRepo.fetchAlarm('tok-tb-alarm-1', localIpAddress: '192.168.1.12'),
        isTrue,
      );
      expect(timeBankRepo.balance, 42);
      expect(alarmRepo.config.isEnabled, isTrue);
      expect(alarmRepo.config.minute, 15);
      expect(requestedHosts.where((h) => h == '192.168.178.124').length, 2);

      // Also verify AlarmClockRepository independently triggers rediscovery on failure
      final alarmOnlyDiscovery = _CountingLanDiscoveryService(
        onDiscover: ({
          required String deviceId,
          int port = 8085,
          String? token,
          String? preferredIp,
        }) async =>
            '192.168.178.125',
      );
      final alarmOnlyCoordinator = DeviceRediscoveryCoordinator(
        discoveryService: alarmOnlyDiscovery,
        pairingRepository: pairingRepo,
      );
      final alarmOnlyRepo = AlarmClockRepository(
        httpClient: client,
        rediscoveryCoordinator: alarmOnlyCoordinator,
        pairingRepository: pairingRepo,
      )..setDiscoveryDependencies(deviceId: 'kid-tb-alarm-1');

      expect(
        await alarmOnlyRepo.fetchAlarm('tok-tb-alarm-1', localIpAddress: '192.168.1.12'),
        isFalse,
      );
      await Future.delayed(const Duration(milliseconds: 30));
      expect(alarmOnlyRepo.localIpAddress, '192.168.178.125');
      expect(alarmOnlyDiscovery.discoverCalls, 1);
      expect(
        await alarmOnlyRepo.fetchAlarm('tok-tb-alarm-1', localIpAddress: '192.168.1.12'),
        isTrue,
      );

      timeBankRepo.dispose();
      alarmRepo.dispose();
      alarmOnlyRepo.dispose();
    });

    test('VolumeRepository triggers coordinator rediscovery on failure and updates localIpAddress', () async {
      final paired = PairedDevice(
        id: 'kid-vol-auto',
        name: 'Vol Tab',
        token: 'tok-vol-auto',
        localIpAddress: '192.168.1.11',
        lastSeen: DateTime.now(),
      );
      final pairingRepo = _FakePairingRepository(devices: [paired]);
      final discovery = _CountingLanDiscoveryService(
        onDiscover: ({
          required String deviceId,
          int port = 8085,
          String? token,
          String? preferredIp,
        }) async =>
            '192.168.178.111',
      );
      final coordinator = DeviceRediscoveryCoordinator(
        discoveryService: discovery,
        pairingRepository: pairingRepo,
      );

      final client = _MockHttpClient((req) async {
        if (req.url.host == '192.168.1.11') {
          throw Exception('Host unreachable');
        }
        return http.Response(
          jsonEncode({
            'mediaVolume': 9,
            'ringtoneVolume': 4,
            'alarmVolume': 7,
            'isMusicActive': false,
          }),
          200,
        );
      });

      final volumeRepo = VolumeRepository(
        httpClient: client,
        rediscoveryCoordinator: coordinator,
      );
      volumeRepo.setDiscoveryDependencies(
        pairingRepository: pairingRepo,
        deviceId: 'kid-vol-auto',
        rediscoveryCoordinator: coordinator,
      );
      volumeRepo.localIpAddress = '192.168.1.11';

      await volumeRepo.requestVolumeReport('tok-vol-auto');
      await Future.delayed(const Duration(milliseconds: 30));

      expect(volumeRepo.localIpAddress, '192.168.178.111');
      expect(volumeRepo.isConnected, isTrue);
      expect(volumeRepo.volumeState.mediaVolume, 9);
      expect(pairingRepo.updatedIp, '192.168.178.111');

      volumeRepo.dispose();
    });

    test('EN and DE localizations include searchingWifi, reconnectDevice, reconnectedAtIp, deviceNotFoundWifi', () {
      final en = AppStrings.getStrings('en');
      expect(en.searchingWifi, 'Searching Wi-Fi...');
      expect(en.reconnectDevice, 'Reconnect');
      expect(en.reconnectedAtIp('192.168.178.42'), 'Reconnected at 192.168.178.42');
      expect(en.deviceNotFoundWifi, 'Device not found on current Wi-Fi');

      final de = AppStrings.getStrings('de');
      expect(de.searchingWifi, 'Suche im WLAN...');
      expect(de.reconnectDevice, 'Neu verbinden');
      expect(de.reconnectedAtIp('192.168.178.42'), 'Wieder verbunden unter 192.168.178.42');
      expect(de.deviceNotFoundWifi, 'Gerät im aktuellen WLAN nicht gefunden');
    });
  });
}
