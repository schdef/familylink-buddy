import 'dart:async';
import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:mobile_scanner/mobile_scanner.dart';
import 'package:provider/provider.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'package:parent_app/alarm_clock/alarm_clock_repository.dart';
import 'package:parent_app/app_limits/app_limits_repository.dart';
import 'package:parent_app/auth/google_family_link_service.dart';
import 'package:parent_app/bedtime/bedtime_repository.dart';
import 'package:parent_app/comms/comms_repository.dart';
import 'package:parent_app/comms/comms_screen.dart';
import 'package:parent_app/l10n/app_strings.dart';
import 'package:parent_app/main.dart';
import 'package:parent_app/pairing/device_list_screen.dart';
import 'package:parent_app/pairing/device_rediscovery_coordinator.dart';
import 'package:parent_app/pairing/lan_discovery_service.dart';
import 'package:parent_app/pairing/pairing_repository.dart';
import 'package:parent_app/pairing/pairing_screen.dart';
import 'package:parent_app/screenshot/screenshot_repository.dart';
import 'package:parent_app/time_bank/time_bank_repository.dart';
import 'package:parent_app/time_bank/time_bank_screen.dart';
import 'package:parent_app/updater/update_dialog.dart';
import 'package:parent_app/volume/volume_control_screen.dart';
import 'package:parent_app/volume/volume_repository.dart';

class _TestLanDiscoveryService extends LanDiscoveryService {
  final List<String> activePrefixes;

  _TestLanDiscoveryService({
    super.client,
    required this.activePrefixes,
  });

  @override
  Future<List<String>> getLocalSubnetPrefixes() async => activePrefixes;
}

class _CountingLanDiscoveryService extends LanDiscoveryService {
  int discoverCalls = 0;
  final Future<String?> Function({
    required String deviceId,
    int port,
    String? token,
    String? preferredIp,
  }) onDiscover;

  _CountingLanDiscoveryService({required this.onDiscover});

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

class _ThrowingPairingRepository extends PairingRepository {
  @override
  Future<List<PairedDevice>> loadAllPairedDevices() async {
    throw StateError('storage failure');
  }

  @override
  Future<PairedDevice?> loadPairedDevice() async {
    throw StateError('storage failure');
  }
}

class _LegacyFallbackPairingRepository extends PairingRepository {
  final PairedDevice? singleDevice;

  _LegacyFallbackPairingRepository(this.singleDevice);

  @override
  Future<List<PairedDevice>> loadAllPairedDevices() async => [];

  @override
  Future<PairedDevice?> loadPairedDevice() async => singleDevice;
}

class _MockDeviceListRepo extends PairingRepository {
  List<PairedDevice> devices;
  final bool online;
  int loadCount = 0;
  bool clearCalled = false;

  _MockDeviceListRepo({
    required this.devices,
    this.online = true,
  });

  @override
  Future<List<PairedDevice>> loadPairedDevices() async {
    loadCount++;
    return List.of(devices);
  }

  @override
  Future<List<PairedDevice>> loadAllPairedDevices() async => List.of(devices);

  @override
  Future<void> clearPairedDevice() async {
    clearCalled = true;
    devices = [];
  }

  @override
  Future<bool> verifyDeviceConnectivity(
    String ip,
    int port,
    String token, {
    http.Client? client,
    Duration timeout = const Duration(seconds: 7),
  }) async {
    return online;
  }
}

Widget _wrapWithAllProviders(Widget child) {
  return MultiProvider(
    providers: [
      ChangeNotifierProvider(create: (_) => VolumeRepository()),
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

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    DeviceRediscoveryCoordinator.instance.resetForTesting();
    AppStrings.manualLocale = const Locale('en');
  });

  tearDown(() {
    DeviceRediscoveryCoordinator.instance.resetForTesting();
    AppStrings.manualLocale = null;
  });

  // =========================================================================
  // 1. main.dart (InitialRouter & FamilyLinkBuddyParentApp)
  // =========================================================================
  group('main.dart Startup & App Locale Tests', () {
    testWidgets('InitialRouter routes to DeviceListScreen when no paired device exists', (tester) async {
      SharedPreferences.setMockInitialValues({});

      await tester.pumpWidget(
        _wrapWithAllProviders(
          const MaterialApp(home: InitialRouter()),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.byType(DeviceListScreen), findsOneWidget);
      expect(find.byType(VolumeControlScreen), findsNothing);
    });

    testWidgets('InitialRouter routes to VolumeControlScreen when paired device exists', (tester) async {
      SharedPreferences.setMockInitialValues({
        'paired_device_id': 'tab-1',
        'paired_device_name': 'Alex Tablet',
        'paired_device_token': 'tok-123',
        'paired_device_ip': '192.168.1.50',
        'paired_device_port': 8085,
        'paired_device_last_seen': DateTime.now().millisecondsSinceEpoch,
      });

      await http.runWithClient(() async {
        await tester.pumpWidget(
          _wrapWithAllProviders(
            const MaterialApp(home: InitialRouter()),
          ),
        );
        await tester.pumpAndSettle();

        expect(find.byType(VolumeControlScreen), findsOneWidget);
        expect(find.text('Alex Tablet'), findsOneWidget);

        // Dispose VolumeControlScreen cleanly to cancel polling timer
        await tester.pumpWidget(const SizedBox.shrink());
        await tester.pump();
      }, () => MockClient((_) async => http.Response(jsonEncode({
            'mediaVolume': 5,
            'ringtoneVolume': 5,
            'alarmVolume': 5,
            'isMuted': false,
            'isMusicActive': false,
          }), 200)));
    });

    testWidgets('InitialRouter falls back to DeviceListScreen when loadPairedDevice throws', (tester) async {
      // Corrupt type for paired_device_last_seen throws TypeError inside loadPairedDevice(),
      // while paired_devices_list allows DeviceListScreen to load cleanly after fallback.
      SharedPreferences.setMockInitialValues({
        'paired_device_token': 'tok-1',
        'paired_device_last_seen': 'not-an-int',
        'paired_devices_list': jsonEncode([
          {
            'id': 'tab-1',
            'name': 'Alex Tablet',
            'token': 'tok-1',
            'localIpAddress': '192.168.1.50',
            'port': 8085,
            'lastSeen': 0,
          },
        ]),
      });

      await http.runWithClient(() async {
        await tester.pumpWidget(
          _wrapWithAllProviders(
            const MaterialApp(home: InitialRouter()),
          ),
        );
        await tester.pumpAndSettle();

        expect(find.byType(DeviceListScreen), findsOneWidget);
      }, () => MockClient((_) async => http.Response('{"status":"online"}', 200)));
    });

    testWidgets('FamilyLinkBuddyParentApp reacts to AppStrings.manualLocale and removes listener on dispose',
        (tester) async {
      SharedPreferences.setMockInitialValues({});
      AppStrings.manualLocale = const Locale('en');

      await tester.pumpWidget(
        _wrapWithAllProviders(const FamilyLinkBuddyParentApp()),
      );
      await tester.pumpAndSettle();

      expect(find.text('My Children'), findsOneWidget);
      var app = tester.widget<MaterialApp>(find.byType(MaterialApp));
      expect(app.locale, const Locale('en'));

      // Switch to German dynamically and verify MaterialApp locale updates
      AppStrings.manualLocale = const Locale('de');
      await tester.pumpAndSettle();

      app = tester.widget<MaterialApp>(find.byType(MaterialApp));
      expect(app.locale, const Locale('de'));

      // Dispose app and ensure listener was removed (subsequent locale changes do not throw)
      await tester.pumpWidget(const SizedBox.shrink());
      await tester.pump();
      AppStrings.manualLocale = const Locale('en');
      AppStrings.manualLocale = const Locale('de');
    });
  });

  // =========================================================================
  // 2. GoogleFamilyLinkService & FamilyMember
  // =========================================================================
  group('GoogleFamilyLinkService Tests', () {
    test('FamilyMember stores name, email, and optional profilePhotoUrl', () {
      const m1 = FamilyMember(name: 'Alex', email: 'alex@example.com');
      expect(m1.name, 'Alex');
      expect(m1.email, 'alex@example.com');
      expect(m1.profilePhotoUrl, isNull);

      const m2 = FamilyMember(
        name: 'Emma',
        email: 'emma@example.com',
        profilePhotoUrl: 'https://example.com/emma.png',
      );
      expect(m2.profilePhotoUrl, 'https://example.com/emma.png');
    });

    test('fetchChildren returns Alex for parent@example.com (case-insensitive) and 2 children otherwise', () async {
      final list1 = await GoogleFamilyLinkService.fetchChildren('parent@example.com');
      expect(list1, hasLength(1));
      expect(list1.first.name, 'Alex');
      expect(list1.first.email, 'alex@example.com');

      final list2 = await GoogleFamilyLinkService.fetchChildren('PARENT@EXAMPLE.COM');
      expect(list2, hasLength(1));

      final list3 = await GoogleFamilyLinkService.fetchChildren('mom@family.org');
      expect(list3, hasLength(2));
      expect(list3[0].name, 'Alex');
      expect(list3[1].name, 'Emma');
      expect(list3[1].email, 'emma@example.com');
    });
  });

  // =========================================================================
  // 3. PairingRepository & PairingQrPayload edge cases
  // =========================================================================
  group('PairingQrPayload & PairingRepository Edge Cases', () {
    test('extractHostAndPort handles invalid ports, query strings, paths, and custom defaultPort', () {
      expect(PairingQrPayload.extractHostAndPort('192.168.1.10:0'), ('192.168.1.10', 8085));
      expect(PairingQrPayload.extractHostAndPort('192.168.1.10:65536'), ('192.168.1.10', 8085));
      expect(PairingQrPayload.extractHostAndPort('192.168.1.10:abc'), ('192.168.1.10', 8085));
      expect(PairingQrPayload.extractHostAndPort('192.168.1.10:-5', defaultPort: 9000), ('192.168.1.10', 9000));
      expect(PairingQrPayload.extractHostAndPort('http://192.168.1.10:9090/status?token=abc'), ('192.168.1.10', 9090));
      expect(PairingQrPayload.extractHostAndPort('https://192.168.1.10?foo=bar'), ('192.168.1.10', 8085));
      expect(PairingQrPayload.extractHostAndPort('192.168.1.10/api/v1'), ('192.168.1.10', 8085));
    });

    test('isIpAddress recognizes emulator, localhost, valid IPv4, and rejects invalid octets', () {
      expect(PairingQrPayload.isIpAddress('emulator'), isTrue);
      expect(PairingQrPayload.isIpAddress(' EMULATOR '), isTrue);
      expect(PairingQrPayload.isIpAddress('localhost'), isTrue);
      expect(PairingQrPayload.isIpAddress('LocalHost'), isTrue);
      expect(PairingQrPayload.isIpAddress('0.0.0.0'), isTrue);
      expect(PairingQrPayload.isIpAddress('255.255.255.255'), isTrue);

      expect(PairingQrPayload.isIpAddress('256.1.1.1'), isFalse);
      expect(PairingQrPayload.isIpAddress('-1.0.0.1'), isFalse);
      expect(PairingQrPayload.isIpAddress('192.168.1'), isFalse);
      expect(PairingQrPayload.isIpAddress('192.168.1.1.1'), isFalse);
      expect(PairingQrPayload.isIpAddress('192.168.abc.1'), isFalse);
      expect(PairingQrPayload.isIpAddress(''), isFalse);
    });

    test('tryParse handles malformed JSON, port inside JSON ip field, and missing deviceId', () {
      // Malformed JSON falls back to text parsing
      final malformed = PairingQrPayload.tryParse('{not valid json}');
      expect(malformed, isNotNull);
      expect(malformed!.token, '{not valid json}');

      // Port embedded in JSON ip field overrides/extracts host and port
      final withPortInIp = PairingQrPayload.tryParse(
        jsonEncode({
          'ip': 'http://192.168.1.42:9091/status?x=1',
          'token': 'tok-xyz',
          'deviceName': '',
        }),
      );
      expect(withPortInIp, isNotNull);
      expect(withPortInIp!.ip, '192.168.1.42');
      expect(withPortInIp.port, 9091);
      expect(withPortInIp.deviceId, 'tok-xyz'); // fallback when deviceId missing
      expect(withPortInIp.deviceName, 'Child'); // fallback when deviceName empty

      // Invalid port type in JSON defaults to 8085
      final invalidPortType = PairingQrPayload.tryParse(
        jsonEncode({'id': 'alt-id', 'ip': '192.168.1.5', 'port': 'not-a-num', 'token': 'tok-2'}),
      );
      expect(invalidPortType!.deviceId, 'alt-id');
      expect(invalidPortType.port, 8085);
    });

    test('removePairedDevice clears everything on last device and promotes next primary when active removed', () async {
      final repo = PairingRepository();
      final dev1 = PairedDevice(
        id: 'dev-1',
        name: 'Kid 1',
        token: 'tok-1',
        localIpAddress: '192.168.1.10',
        lastSeen: DateTime(2026, 1, 1),
      );
      final dev2 = PairedDevice(
        id: 'dev-2',
        name: 'Kid 2',
        token: 'tok-2',
        localIpAddress: '192.168.1.20',
        lastSeen: DateTime(2026, 1, 2),
      );

      await repo.savePairedDevice(dev1);
      await repo.savePairedDevice(dev2); // dev2 is now active single-device

      // Remove active primary (dev2) -> dev1 promoted as active single-device
      await repo.removePairedDevice('dev-2');
      final active = await repo.loadPairedDevice();
      expect(active, isNotNull);
      expect(active!.id, 'dev-1');
      expect(await repo.loadAllPairedDevices(), hasLength(1));

      // Remove last device (dev1) -> everything cleared
      await repo.removePairedDevice('dev-1');
      expect(await repo.loadAllPairedDevices(), isEmpty);
      expect(await repo.loadPairedDevice(), isNull);
    });

    test('updateDeviceIp legacy fallback updates single-device prefs with or without deviceId', () async {
      final repo = PairingRepository();

      // Legacy single-device prefs without paired_devices_list
      SharedPreferences.setMockInitialValues({
        'paired_device_id': 'legacy-id',
        'paired_device_name': 'Legacy Tablet',
        'paired_device_token': 'legacy-tok',
        'paired_device_ip': '192.168.1.5',
        'paired_device_port': 8085,
        'paired_device_last_seen': 1000,
      });

      await repo.updateDeviceIp('192.168.1.99', deviceId: 'legacy-id', port: 9001);
      var loaded = await repo.loadPairedDevice();
      expect(loaded!.localIpAddress, '192.168.1.99');
      expect(loaded.port, 9001);

      // Update with null deviceId uses loadPairedDevice()
      await repo.updateDeviceIp('192.168.1.120');
      loaded = await repo.loadPairedDevice();
      expect(loaded!.localIpAddress, '192.168.1.120');
    });

    test('loadAllPairedDevices falls back cleanly on corrupt JSON or non-list JSON', () async {
      final repo = PairingRepository();

      SharedPreferences.setMockInitialValues({
        'paired_devices_list': '{corrupt-json',
        'paired_device_token': 'single-tok',
        'paired_device_name': 'Fallback Kid',
      });
      var list = await repo.loadAllPairedDevices();
      expect(list, hasLength(1));
      expect(list.first.name, 'Fallback Kid');

      SharedPreferences.setMockInitialValues({
        'paired_devices_list': '{"not":"a_list"}',
      });
      list = await repo.loadAllPairedDevices();
      expect(list, isEmpty);
    });

    test('pairWithDevice and verifyDeviceConnectivity handle 401, 403, malformed JSON, customToken, and timeout',
        () async {
      final repo = PairingRepository();

      // customToken sent on 200
      final okClient = MockClient((req) async {
        expect(jsonDecode(req.body), {'token': 'my-custom-tok'});
        return http.Response(jsonEncode({'token': 'issued-1', 'deviceId': 'd1'}), 200);
      });
      final ok = await repo.pairWithDevice('192.168.1.10', 8085, customToken: 'my-custom-tok', client: okClient);
      expect(ok?['token'], 'issued-1');

      // 401 / 403 / malformed JSON
      for (final status in [401, 403]) {
        final errClient = MockClient((_) async => http.Response('Denied', status));
        expect(await repo.pairWithDevice('192.168.1.10', 8085, client: errClient), isNull);
        expect(await repo.verifyDeviceConnectivity('192.168.1.10', 8085, 'tok', client: errClient), isFalse);
      }

      final badJsonClient = MockClient((_) async => http.Response('not-json', 200));
      expect(await repo.pairWithDevice('192.168.1.10', 8085, client: badJsonClient), isNull);

      // Timeout
      final slowClient = MockClient((_) async {
        await Future.delayed(const Duration(milliseconds: 200));
        return http.Response('{}', 200);
      });
      expect(
        await repo.pairWithDevice('192.168.1.10', 8085, client: slowClient, timeout: const Duration(milliseconds: 20)),
        isNull,
      );
      expect(
        await repo.verifyDeviceConnectivity(
          '192.168.1.10',
          8085,
          'tok',
          client: slowClient,
          timeout: const Duration(milliseconds: 20),
        ),
        isFalse,
      );
    });
  });

  // =========================================================================
  // 4. LanDiscoveryService
  // =========================================================================
  group('LanDiscoveryService Coverage Tests', () {
    test('probeDevice supports 6-digit /pair fallback, X-Buddy-Token, deviceName match, empty expectedId, malformed JSON & timeout',
        () async {
      // 6-digit /pair fallback
      final pairFallbackClient = MockClient((req) async {
        if (req.url.path == '/status') {
          expect(req.headers['X-Buddy-Token'], 'auth-tok');
          return http.Response(jsonEncode({'deviceId': 'unrelated', 'deviceName': 'Other'}), 200);
        }
        if (req.url.path == '/pair') {
          return http.Response(jsonEncode({'token': '9F83A0BC99', 'deviceId': 'kid-tab'}), 200);
        }
        return http.Response('', 404);
      });
      final service1 = LanDiscoveryService(client: pairFallbackClient);
      final pairRes = await service1.probeDevice(
        ip: '192.168.1.50',
        expectedDeviceId: '9f83a0',
        token: 'auth-tok',
      );
      expect(pairRes?['token'], '9F83A0BC99');

      // deviceName match + empty expectedDeviceId
      final nameClient = MockClient((req) async {
        expect(req.headers.containsKey('X-Buddy-Token'), isFalse);
        return http.Response(jsonEncode({'deviceId': 'id-99', 'deviceName': 'Emma Galaxy Tab'}), 200);
      });
      final service2 = LanDiscoveryService(client: nameClient);
      expect(
        await service2.probeDevice(ip: '192.168.1.50', expectedDeviceId: 'galaxy tab'),
        isNotNull,
      );
      expect(
        await service2.probeDevice(ip: '192.168.1.50', expectedDeviceId: ''),
        isNotNull,
      );

      // Malformed JSON
      final badJsonService = LanDiscoveryService(
        client: MockClient((_) async => http.Response('{invalid', 200)),
      );
      expect(await badJsonService.probeDevice(ip: '192.168.1.50', expectedDeviceId: 'id-1'), isNull);

      // Timeout
      final slowService = LanDiscoveryService(
        client: MockClient((_) async {
          await Future.delayed(const Duration(milliseconds: 200));
          return http.Response('{"deviceId":"id-1"}', 200);
        }),
      );
      expect(
        await slowService.probeDevice(
          ip: '192.168.1.50',
          expectedDeviceId: 'id-1',
          timeout: const Duration(milliseconds: 20),
        ),
        isNull,
      );
    });

    test('discoverDevice scans explicit subnetPrefix and empty prefixes fallback (10.0.2.2/127.0.0.1/localhost)',
        () async {
      final probedExplicit = <String>[];
      final explicitClient = MockClient((req) async {
        probedExplicit.add(req.url.host);
        if (req.url.host == '10.20.30.77') {
          return http.Response(jsonEncode({'deviceId': 'dev-sub'}), 200);
        }
        return http.Response('404', 404);
      });
      final serviceExplicit = _TestLanDiscoveryService(client: explicitClient, activePrefixes: []);
      final found = await serviceExplicit.discoverDevice(
        deviceId: 'dev-sub',
        subnetPrefix: '10.20.30',
        preferredIp: '192.168.1.77',
      );
      expect(found, '10.20.30.77');
      expect(probedExplicit.first, '10.20.30.77');

      // Empty prefixes fallback
      final probedFallback = <String>[];
      final fallbackClient = MockClient((req) async {
        probedFallback.add(req.url.host);
        if (req.url.host == '127.0.0.1') {
          return http.Response(jsonEncode({'deviceId': 'local-dev'}), 200);
        }
        return http.Response('404', 404);
      });
      final serviceFallback = _TestLanDiscoveryService(client: fallbackClient, activePrefixes: []);
      final foundLocal = await serviceFallback.discoverDevice(deviceId: 'local-dev');
      expect(foundLocal, '127.0.0.1');
      expect(probedFallback, containsAll(['10.0.2.2', '127.0.0.1']));
    });

    test('discoverDevice ignores NSD IP if probe fails and returns null when none match', () async {
      const channel = MethodChannel('com.familylink.buddy.parent/nsd');
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async => '192.168.99.99');

      try {
        final mockClient = MockClient((_) async => http.Response('Offline', 500));
        final service = _TestLanDiscoveryService(client: mockClient, activePrefixes: []);
        final found = await service.discoverDevice(deviceId: 'missing-dev');
        expect(found, isNull);
      } finally {
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .setMockMethodCallHandler(channel, null);
      }
    });

    test('discoverViaWebEndpoint handles negative cases (malformed JSON, found=false, blank ip, non-string ip, timeout)',
        () async {
      final cases = <http.Response Function()>[
        () => http.Response('not-json', 200),
        () => http.Response(jsonEncode({'found': false, 'ip': '192.168.1.5'}), 200),
        () => http.Response(jsonEncode({'found': true, 'ip': '   '}), 200),
        () => http.Response(jsonEncode({'found': true, 'ip': 123}), 200),
        () => http.Response('Server Error', 500),
      ];

      for (final resBuilder in cases) {
        final service = LanDiscoveryService(client: MockClient((_) async => resBuilder()));
        expect(await service.discoverViaWebEndpoint(deviceId: 'dev-1'), isNull);
      }

      final throwingService = LanDiscoveryService(
        client: MockClient((_) async => throw TimeoutException('timeout')),
      );
      expect(await throwingService.discoverViaWebEndpoint(deviceId: 'dev-1'), isNull);
    });

    test('rediscoverDevice returns null without mutating PairingRepository or VolumeRepository', () async {
      final pairingRepo = PairingRepository();
      await pairingRepo.savePairedDevice(
        PairedDevice(
          id: 'dev-unchanged',
          name: 'Tab',
          token: 'tok-unchanged',
          localIpAddress: '192.168.1.10',
          lastSeen: DateTime(2026, 1, 1),
        ),
      );
      final volumeRepo = VolumeRepository()..localIpAddress = '192.168.1.10';

      final service = _TestLanDiscoveryService(
        client: MockClient((_) async => http.Response('404', 404)),
        activePrefixes: [],
      );

      final result = await service.rediscoverDevice(
        deviceId: 'dev-unchanged',
        token: 'tok-unchanged',
        pairingRepository: pairingRepo,
        volumeRepository: volumeRepo,
        candidateIps: ['192.168.1.10', '192.168.1.11'],
      );

      expect(result, isNull);
      expect(volumeRepo.localIpAddress, '192.168.1.10');
      expect((await pairingRepo.loadPairedDevice())?.localIpAddress, '192.168.1.10');
    });
  });

  // =========================================================================
  // 5. DeviceRediscoveryCoordinator
  // =========================================================================
  group('DeviceRediscoveryCoordinator Coverage Tests', () {
    test('rediscoverOnUnreachable skips scan when hasExplicitConfig is false and device is not paired', () async {
      final discovery = _CountingLanDiscoveryService(
        onDiscover: ({required String deviceId, int port = 8085, String? token, String? preferredIp}) async =>
            '192.168.1.99',
      );
      final coordinator = DeviceRediscoveryCoordinator(
        discoveryService: discovery,
        pairingRepository: PairingRepository(),
      );

      final result = await coordinator.rediscoverOnUnreachable(
        deviceId: 'unknown-id',
        token: 'unknown-tok',
        hasExplicitConfig: false,
      );
      expect(result, isNull);
      expect(discovery.discoverCalls, 0);
    });

    test('findPairedDevice matches by token, falls back to loadPairedDevice, and handles exceptions', () async {
      final repoWithList = PairingRepository();
      await repoWithList.savePairedDevice(
        PairedDevice(
          id: 'kid-a',
          name: 'Kid A',
          token: 'secret-tok-a',
          lastSeen: DateTime(2026, 1, 1),
        ),
      );
      final coordinator = DeviceRediscoveryCoordinator(pairingRepository: repoWithList);
      final byToken = await coordinator.findPairedDevice(token: 'secret-tok-a');
      expect(byToken?.id, 'kid-a');

      final fallbackRepo = _LegacyFallbackPairingRepository(
        PairedDevice(id: 'legacy-kid', name: 'Legacy', token: 'legacy-tok', lastSeen: DateTime(2026, 1, 1)),
      );
      final byFallback = await coordinator.findPairedDevice(
        deviceId: 'legacy-kid',
        pairingRepository: fallbackRepo,
      );
      expect(byFallback?.token, 'legacy-tok');

      final throwingCoordinator = DeviceRediscoveryCoordinator(
        pairingRepository: _ThrowingPairingRepository(),
      );
      expect(await throwingCoordinator.findPairedDevice(deviceId: 'x', token: 'y'), isNull);
    });

    test('latestIpFor, removeOnIpUpdatedListener, empty key guard, and force=true clearing cache on null', () async {
      final repo = PairingRepository();
      await repo.savePairedDevice(
        PairedDevice(
          id: 'kid-c',
          name: 'Kid C',
          token: 'tok-c',
          localIpAddress: '192.168.1.10',
          lastSeen: DateTime(2026, 1, 1),
        ),
      );

      String? discovered = '192.168.1.88';
      final discovery = _CountingLanDiscoveryService(
        onDiscover: ({required String deviceId, int port = 8085, String? token, String? preferredIp}) async =>
            discovered,
      );
      final coordinator = DeviceRediscoveryCoordinator(
        discoveryService: discovery,
        pairingRepository: repo,
        cooldown: const Duration(seconds: 30),
      );

      // Empty deviceId + token guard
      expect(await coordinator.rediscoverDevice(deviceId: '  ', token: ''), isNull);
      expect(discovery.discoverCalls, 0);

      final events = <String>[];
      void listener(String id, String ip, int port) => events.add('$id:$ip:$port');
      coordinator.addOnIpUpdatedListener(listener);

      final firstIp = await coordinator.rediscoverDevice(deviceId: 'kid-c', token: 'tok-c');
      expect(firstIp, '192.168.1.88');
      expect(coordinator.latestIpFor(' kid-c '), '192.168.1.88');
      expect(events, ['kid-c:192.168.1.88:8085']);

      // Remove listener and force rediscovery returning null clears cached IP
      coordinator.removeOnIpUpdatedListener(listener);
      discovered = null;
      final secondIp = await coordinator.rediscoverDevice(
        deviceId: 'kid-c',
        token: 'tok-c',
        force: true,
      );
      expect(secondIp, isNull);
      expect(coordinator.latestIpFor('kid-c'), isNull);
      expect(events, hasLength(1));
    });
  });

  // =========================================================================
  // 6. PairingScreen Widget Tests
  // =========================================================================
  group('PairingScreen Additional Widget Tests', () {
    testWidgets('Direct emulator pairing saves device and navigates to VolumeControlScreen', (tester) async {
      await http.runWithClient(() async {
        await tester.pumpWidget(
          _wrapWithAllProviders(
            const MaterialApp(home: PairingScreen()),
          ),
        );
        await tester.pumpAndSettle();

        final emulatorBtn = find.text('Local emulator pairing (Auto-Pair)');
        await tester.ensureVisible(emulatorBtn);
        await tester.tap(emulatorBtn);
        await tester.pumpAndSettle();

        expect(find.byType(VolumeControlScreen), findsOneWidget);
        final saved = await PairingRepository().loadPairedDevice();
        expect(saved, isNotNull);
        expect(saved!.name, 'Child (Emulator)');
        expect(saved.token, 'emulator');
        expect(saved.localIpAddress, 'emulator');

        await tester.pumpWidget(const SizedBox.shrink());
        await tester.pump();
      }, () => MockClient((_) async => http.Response(jsonEncode({'mediaVolume': 5}), 200)));
    });

    testWidgets('Tapping Connect with empty code/IP shows enterCodeOrIp validation error', (tester) async {
      await tester.pumpWidget(const MaterialApp(home: PairingScreen()));
      await tester.pumpAndSettle();

      await tester.tap(find.widgetWithText(ElevatedButton, 'Connect'));
      await tester.pump();

      expect(find.text('Please enter the code or IP address.'), findsOneWidget);
    });

    testWidgets('_handlePairingWithCode handles reachable and unreachable full JSON QR payload', (tester) async {
      // Unreachable JSON payload
      final failClient = MockClient((_) async => http.Response('Offline', 500));
      await tester.pumpWidget(
        MaterialApp(home: PairingScreen(httpClient: failClient)),
      );
      await tester.pumpAndSettle();

      final jsonPayload = jsonEncode({
        'v': 1,
        'deviceId': 'json-tab-1',
        'deviceName': 'JSON Kid',
        'ip': '192.168.1.70',
        'port': 8085,
        'token': 'json-secret-tok',
      });

      await tester.enterText(find.byType(TextField).at(1), jsonPayload);
      await tester.tap(find.widgetWithText(ElevatedButton, 'Connect'));
      await tester.pumpAndSettle();

      expect(find.textContaining('Connection to 192.168.1.70:8085 failed'), findsOneWidget);

      // Reachable JSON payload
      final okClient = MockClient((req) async {
        if (req.url.path == '/status') {
          return http.Response(jsonEncode({'status': 'online'}), 200);
        }
        return http.Response(jsonEncode({'mediaVolume': 4}), 200);
      });

      await http.runWithClient(() async {
        await tester.pumpWidget(
          _wrapWithAllProviders(
            MaterialApp(home: PairingScreen(httpClient: okClient)),
          ),
        );
        await tester.pumpAndSettle();

        await tester.enterText(find.byType(TextField).at(1), jsonPayload);
        await tester.tap(find.widgetWithText(ElevatedButton, 'Connect'));
        await tester.pumpAndSettle();

        expect(find.byType(VolumeControlScreen), findsOneWidget);
        final saved = await PairingRepository().loadPairedDevice();
        expect(saved?.id, 'json-tab-1');
        expect(saved?.token, 'json-secret-tok');

        await tester.pumpWidget(const SizedBox.shrink());
        await tester.pump();
      }, () => okClient);
    });

    testWidgets('_handlePairingWithCode rejects raw IP returned as token from /pair', (tester) async {
      final rawIpTokenClient = MockClient((req) async {
        if (req.url.path == '/pair') {
          return http.Response(jsonEncode({'token': '192.168.1.88'}), 200);
        }
        return http.Response('404', 404);
      });

      await tester.pumpWidget(
        MaterialApp(home: PairingScreen(httpClient: rawIpTokenClient)),
      );
      await tester.pumpAndSettle();

      await tester.enterText(find.byType(TextField).at(1), '192.168.1.88');
      await tester.tap(find.widgetWithText(ElevatedButton, 'Connect'));
      await tester.pumpAndSettle();

      expect(find.textContaining('Connection to 192.168.1.88:8085 failed'), findsOneWidget);
      expect(await PairingRepository().loadPairedDevice(), isNull);
    });

    testWidgets('Scanner errorBuilder fallback button and manual bottom bar button return to manual form',
        (tester) async {
      await tester.pumpWidget(const MaterialApp(home: PairingScreen()));
      await tester.pumpAndSettle();

      // Open scanner
      await tester.tap(find.byIcon(Icons.qr_code_scanner));
      await tester.pump();
      expect(find.byType(MobileScanner), findsOneWidget);

      // Tap bottom bar "Enter Code / IP Manually" button
      await tester.tap(find.text('Enter Code / IP Manually'));
      await tester.pumpAndSettle();
      expect(find.byType(MobileScanner), findsNothing);
      expect(find.text('Pair child device locally'), findsOneWidget);

      // Open scanner again and trigger MobileScanner errorBuilder via controller state
      await tester.tap(find.byIcon(Icons.qr_code_scanner));
      await tester.pump();
      final scanner = tester.widget<MobileScanner>(find.byType(MobileScanner));
      scanner.controller!.value = scanner.controller!.value.copyWith(
        isInitialized: true,
        error: const MobileScannerException(errorCode: MobileScannerErrorCode.permissionDenied),
      );
      await tester.pumpAndSettle();

      expect(find.text('Camera Not Available'), findsOneWidget);
      // Two buttons exist with "Enter Code / IP Manually" (errorBuilder ElevatedButton + bottomBar OutlinedButton)
      await tester.tap(find.widgetWithText(ElevatedButton, 'Enter Code / IP Manually'));
      await tester.pumpAndSettle();

      expect(find.byType(MobileScanner), findsNothing);
      expect(find.text('Pair child device locally'), findsOneWidget);
    });
  });

  // =========================================================================
  // 7. DeviceListScreen Widget Tests
  // =========================================================================
  group('DeviceListScreen Coverage Widget Tests', () {
    testWidgets('Unpair dialog cancel keeps device and confirm unpairs device', (tester) async {
      final device = PairedDevice(
        id: 'dev-1',
        name: 'Emma Tablet',
        token: 'tok-1',
        localIpAddress: '192.168.1.50',
        lastSeen: DateTime.now(),
      );
      final repo = _MockDeviceListRepo(devices: [device], online: true);

      await tester.pumpWidget(
        MaterialApp(home: DeviceListScreen(repository: repo, autoRediscover: false)),
      );
      await tester.pumpAndSettle();

      // Cancel unpair
      await tester.tap(find.byIcon(Icons.delete_outline));
      await tester.pumpAndSettle();
      expect(find.text('Unpair device?'), findsOneWidget);

      await tester.tap(find.text('Cancel'));
      await tester.pumpAndSettle();
      expect(repo.clearCalled, isFalse);
      expect(find.text('Emma Tablet'), findsOneWidget);

      // Confirm unpair
      await tester.tap(find.byIcon(Icons.delete_outline));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Unpair'));
      await tester.pumpAndSettle();

      expect(repo.clearCalled, isTrue);
      expect(find.text('Emma Tablet was unpaired.'), findsOneWidget);
      expect(find.text('No children paired yet'), findsOneWidget);
    });

    testWidgets('Force rediscovery failure on offline device shows snackbar', (tester) async {
      final device = PairedDevice(
        id: 'dev-offline',
        name: 'Offline Tab',
        token: 'tok-off',
        localIpAddress: '192.168.1.99',
        lastSeen: DateTime.now(),
      );
      final repo = _MockDeviceListRepo(devices: [device], online: false);
      final discovery = _CountingLanDiscoveryService(
        onDiscover: ({required String deviceId, int port = 8085, String? token, String? preferredIp}) async => null,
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
            discoveryService: discovery,
            autoRediscover: false,
          ),
        ),
      );
      await tester.pumpAndSettle();

      final reconnectBtn = find.byKey(const ValueKey('btn_reconnect_dev-offline'));
      expect(reconnectBtn, findsOneWidget);

      await tester.tap(reconnectBtn);
      await tester.pumpAndSettle();

      expect(find.text('Device not found on current Wi-Fi'), findsOneWidget);
    });

    testWidgets('App settings dialog switches language (en/de/system) and opens update check dialog', (tester) async {
      final repo = _MockDeviceListRepo(devices: [], online: true);

      await http.runWithClient(() async {
        await tester.pumpWidget(
          MaterialApp(home: DeviceListScreen(repository: repo, autoRediscover: false)),
        );
        await tester.pumpAndSettle();

        await tester.tap(find.byKey(const ValueKey('btn_app_settings')));
        await tester.pumpAndSettle();

        // Switch language to German
        await tester.tap(find.byType(DropdownButton<String?>));
        await tester.pumpAndSettle();
        await tester.tap(find.text('German').last);
        await tester.pumpAndSettle();
        expect(AppStrings.manualLocale, const Locale('de'));

        // Switch language to System Default
        await tester.tap(find.byType(DropdownButton<String?>));
        await tester.pumpAndSettle();
        await tester.tap(find.text('Systemstandard').last);
        await tester.pumpAndSettle();
        expect(AppStrings.manualLocale, isNull);

        // Switch back to English
        await tester.tap(find.byType(DropdownButton<String?>));
        await tester.pumpAndSettle();
        await tester.tap(find.text('English').last);
        await tester.pumpAndSettle();
        expect(AppStrings.manualLocale, const Locale('en'));

        // Tap Check for Updates inside settings dialog -> opens UpdateDialog
        await tester.tap(find.byKey(const ValueKey('btn_dialog_check_updates')));
        await tester.pumpAndSettle();
        expect(find.byType(UpdateDialog), findsOneWidget);

        await tester.tap(find.text('Cancel'));
        await tester.pumpAndSettle();
      }, () => MockClient((_) async => http.Response(jsonEncode({'tag_name': 'v1.2.0', 'assets': []}), 200)));
    });

    testWidgets('DeviceListScreen navigation taps: pairDevice, addChild, card, timeBankButton, commsButton, refresh',
        (tester) async {
      // 1. Empty state -> pairDevice navigates to PairingScreen
      final emptyRepo = _MockDeviceListRepo(devices: [], online: true);
      await tester.pumpWidget(
        MaterialApp(home: DeviceListScreen(repository: emptyRepo, autoRediscover: false)),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.text('Pair device'));
      await tester.pumpAndSettle();
      expect(find.byType(PairingScreen), findsOneWidget);

      await tester.pageBack();
      await tester.pumpAndSettle();

      // 2. Non-empty state -> refresh, addChild, timeBankButton, commsButton, card -> VolumeControlScreen
      final device = PairedDevice(
        id: 'dev-nav',
        name: 'Nav Kid',
        token: 'tok-nav',
        localIpAddress: '192.168.1.55',
        lastSeen: DateTime.now(),
      );
      final repo = _MockDeviceListRepo(devices: [device], online: true);

      await http.runWithClient(() async {
        await tester.pumpWidget(
          _wrapWithAllProviders(
            MaterialApp(home: DeviceListScreen(repository: repo, autoRediscover: false)),
          ),
        );
        await tester.pumpAndSettle();

        final initialLoads = repo.loadCount;
        await tester.tap(find.byIcon(Icons.refresh));
        await tester.pumpAndSettle();
        expect(repo.loadCount, greaterThan(initialLoads));

        // FAB addChild -> PairingScreen
        await tester.tap(find.text('Add child'));
        await tester.pumpAndSettle();
        expect(find.byType(PairingScreen), findsOneWidget);
        await tester.pageBack();
        await tester.pumpAndSettle();

        // timeBankButton -> TimeBankScreen
        await tester.tap(find.text('Time Bank ⏳'));
        await tester.pumpAndSettle();
        expect(find.byType(TimeBankScreen), findsOneWidget);
        await tester.pageBack();
        await tester.pumpAndSettle();

        // commsButton -> CommsScreen
        await tester.tap(find.text('Chat 💬'));
        await tester.pumpAndSettle();
        expect(find.byType(CommsScreen), findsOneWidget);
        await tester.pageBack();
        await tester.pumpAndSettle();

        // Card tap -> VolumeControlScreen
        await tester.tap(find.text('Nav Kid'));
        await tester.pumpAndSettle();
        expect(find.byType(VolumeControlScreen), findsOneWidget);

        await tester.pumpWidget(const SizedBox.shrink());
        await tester.pump();
      }, () => MockClient((_) async => http.Response(jsonEncode({
            'mediaVolume': 5,
            'ringtoneVolume': 5,
            'alarmVolume': 5,
            'isMuted': false,
            'isMusicActive': false,
          }), 200)));
    });
  });
}
