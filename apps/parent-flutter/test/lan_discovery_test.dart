import 'dart:convert';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:parent_app/pairing/lan_discovery_service.dart';
import 'package:parent_app/pairing/pairing_repository.dart';
import 'package:parent_app/volume/volume_repository.dart';
import 'package:shared_preferences/shared_preferences.dart';

class _TestLanDiscoveryService extends LanDiscoveryService {
  final List<String> activePrefixes;

  _TestLanDiscoveryService({
    super.client,
    required this.activePrefixes,
  });

  @override
  Future<List<String>> getLocalSubnetPrefixes() async => activePrefixes;
}

class MockHttpClient extends http.BaseClient {
  final Future<http.Response> Function(http.Request request) handler;

  MockHttpClient(this.handler);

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

void main() {
  group('LanDiscoveryService Unit Tests', () {
    test('probeDevice returns payload when deviceId matches', () async {
      final mockClient = MockHttpClient((req) async {
        expect(req.url.path, '/status');
        return http.Response(
          jsonEncode({
            'status': 'online',
            'deviceId': 'target-tab-123',
            'deviceName': 'Felix Galaxy Tab',
          }),
          200,
        );
      });

      final service = LanDiscoveryService(client: mockClient);
      final result = await service.probeDevice(
        ip: '192.168.1.44',
        port: 8085,
        expectedDeviceId: 'target-tab-123',
      );

      expect(result, isNotNull);
      expect(result!['deviceId'], 'target-tab-123');
      expect(result['deviceName'], 'Felix Galaxy Tab');
    });

    test('probeDevice returns null when deviceId does not match', () async {
      final mockClient = MockHttpClient((req) async {
        return http.Response(
          jsonEncode({
            'status': 'online',
            'deviceId': 'other-device-999',
          }),
          200,
        );
      });

      final service = LanDiscoveryService(client: mockClient);
      final result = await service.probeDevice(
        ip: '192.168.1.44',
        port: 8085,
        expectedDeviceId: 'target-tab-123',
      );

      expect(result, isNull);
    });

    test('probeDevice returns null on server error or connection failure', () async {
      final mockClient = MockHttpClient((req) async {
        return http.Response('Error', 500);
      });

      final service = LanDiscoveryService(client: mockClient);
      final result = await service.probeDevice(
        ip: '192.168.1.44',
        port: 8085,
        expectedDeviceId: 'target-tab-123',
      );

      expect(result, isNull);
    });

    test('discoverDevice finds matching device across candidate IPs', () async {
      final mockClient = MockHttpClient((req) async {
        if (req.url.host == '192.168.1.88') {
          return http.Response(
            jsonEncode({
              'status': 'online',
              'deviceId': 'felix-tab-id',
              'deviceName': 'Felix Pixel',
            }),
            200,
          );
        }
        return http.Response('Connection refused', 404);
      });

      final service = LanDiscoveryService(client: mockClient);
      final foundIp = await service.discoverDevice(
        deviceId: 'felix-tab-id',
        port: 8085,
        candidateIps: ['192.168.1.10', '192.168.1.50', '192.168.1.88', '192.168.1.100'],
      );

      expect(foundIp, '192.168.1.88');
    });

    test('discoverDevice returns null if no IP matches deviceId', () async {
      final mockClient = MockHttpClient((req) async {
        return http.Response(
          jsonEncode({'deviceId': 'someone-else'}),
          200,
        );
      });

      final service = LanDiscoveryService(client: mockClient);
      final foundIp = await service.discoverDevice(
        deviceId: 'felix-tab-id',
        candidateIps: ['192.168.1.10', '192.168.1.20'],
      );

      expect(foundIp, isNull);
    });

    test('rediscoverDevice updates PairingRepository and notifies VolumeRepository', () async {
      SharedPreferences.setMockInitialValues({});
      final pairingRepo = PairingRepository();

      // Initial paired state with old IP
      await pairingRepo.savePairedDevice(
        PairedDevice(
          id: 'felix-target-device',
          name: 'Felix Phone',
          token: 'token-abc',
          localIpAddress: '192.168.1.20', // Outdated IP (e.g. DHCP reassigned)
          lastSeen: DateTime.now(),
        ),
      );

      final volumeRepo = VolumeRepository();
      volumeRepo.localIpAddress = '192.168.1.20';

      final mockClient = MockHttpClient((req) async {
        // Old IP is down / unreachable
        if (req.url.host == '192.168.1.20') {
          throw Exception('Host unreachable');
        }
        // New DHCP IP responds
        if (req.url.host == '192.168.1.75') {
          return http.Response(
            jsonEncode({
              'status': 'online',
              'deviceId': 'felix-target-device',
              'deviceName': 'Felix Phone',
            }),
            200,
          );
        }
        throw Exception('Offline');
      });

      final service = LanDiscoveryService(client: mockClient);

      // Re-discover device
      final newIp = await service.rediscoverDevice(
        deviceId: 'felix-target-device',
        token: 'token-abc',
        pairingRepository: pairingRepo,
        volumeRepository: volumeRepo,
        candidateIps: ['192.168.1.20', '192.168.1.50', '192.168.1.75'],
      );

      expect(newIp, '192.168.1.75');

      // Verify PairingRepository was updated
      final updatedDevice = await pairingRepo.loadPairedDevice();
      expect(updatedDevice, isNotNull);
      expect(updatedDevice!.localIpAddress, '192.168.1.75');
      expect(updatedDevice.id, 'felix-target-device');

      // Verify VolumeRepository localIpAddress was updated
      expect(volumeRepo.localIpAddress, '192.168.1.75');
    });

    test('rediscoverDevice scans active Wi-Fi subnet instead of locking to old cached subnet and prioritizes old last-octet', () async {
      TestWidgetsFlutterBinding.ensureInitialized();
      SharedPreferences.setMockInitialValues({});
      final pairingRepo = PairingRepository();

      // Device was paired on old Wi-Fi 192.168.1.44
      await pairingRepo.savePairedDevice(
        PairedDevice(
          id: 'child-tab-cross',
          name: 'Child Tablet',
          token: 'tok-cross',
          localIpAddress: '192.168.1.44',
          lastSeen: DateTime.now(),
        ),
      );
      final volumeRepo = VolumeRepository()..localIpAddress = '192.168.1.44';

      final probedHosts = <String>[];
      final mockClient = MockHttpClient((req) async {
        probedHosts.add(req.url.host);
        if (req.url.host == '192.168.178.44') {
          return http.Response(
            jsonEncode({
              'status': 'online',
              'deviceId': 'child-tab-cross',
              'deviceName': 'Child Tablet',
            }),
            200,
          );
        }
        return http.Response('Not found', 404);
      });

      final service = _TestLanDiscoveryService(
        client: mockClient,
        activePrefixes: ['192.168.178.'],
      );

      final newIp = await service.rediscoverDevice(
        deviceId: 'child-tab-cross',
        token: 'tok-cross',
        pairingRepository: pairingRepo,
        volumeRepository: volumeRepo,
      );

      expect(newIp, '192.168.178.44');
      // First IP probed in active subnet should be 192.168.178.44 (prioritized last-octet)
      expect(probedHosts.first, '192.168.178.44');
      expect(volumeRepo.localIpAddress, '192.168.178.44');

      final updated = await pairingRepo.loadPairedDevice();
      expect(updated?.localIpAddress, '192.168.178.44');
    });

    test('discoverDevice falls back to preferredIp subnet if active subnet has no match', () async {
      TestWidgetsFlutterBinding.ensureInitialized();
      final probedHosts = <String>[];
      final mockClient = MockHttpClient((req) async {
        probedHosts.add(req.url.host);
        if (req.url.host == '192.168.2.55') {
          return http.Response(
            jsonEncode({'status': 'online', 'deviceId': 'dev-fallback'}),
            200,
          );
        }
        return http.Response('Not found', 404);
      });

      final service = _TestLanDiscoveryService(
        client: mockClient,
        activePrefixes: ['10.0.5.'],
      );

      final foundIp = await service.discoverDevice(
        deviceId: 'dev-fallback',
        preferredIp: '192.168.2.55',
      );

      expect(foundIp, '192.168.2.55');
      expect(probedHosts.any((h) => h.startsWith('10.0.5.')), isTrue);
      expect(probedHosts, contains('192.168.2.55'));
    });

    test('discoverViaWebEndpoint queries same-origin /api/buddy/discover and handles 404', () async {
      final okClient = MockHttpClient((req) async {
        expect(req.url.path, '/api/buddy/discover');
        expect(req.url.queryParameters['deviceId'], 'child-1');
        expect(req.url.queryParameters['port'], '8085');
        return http.Response(
          jsonEncode({'found': true, 'ip': '192.168.178.88'}),
          200,
        );
      });

      final serviceOk = LanDiscoveryService(client: okClient);
      final ip = await serviceOk.discoverViaWebEndpoint(deviceId: 'child-1', port: 8085);
      expect(ip, '192.168.178.88');

      final failClient = MockHttpClient((req) async => http.Response('Not Found', 404));
      final serviceFail = LanDiscoveryService(client: failClient);
      expect(await serviceFail.discoverViaWebEndpoint(deviceId: 'child-1'), isNull);
    });

    test('discoverDevice uses Android NSD MethodChannel and verifies via probeDevice', () async {
      TestWidgetsFlutterBinding.ensureInitialized();
      const channel = MethodChannel('com.familylink.buddy.parent/nsd');
      String? invokedMethod;
      Map<dynamic, dynamic>? invokedArgs;

      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        invokedMethod = call.method;
        invokedArgs = call.arguments as Map<dynamic, dynamic>?;
        return '192.168.178.91';
      });

      try {
        final mockClient = MockHttpClient((req) async {
          if (req.url.host == '192.168.178.91' && req.url.path == '/status') {
            return http.Response(
              jsonEncode({'status': 'online', 'deviceId': 'nsd-device-1'}),
              200,
            );
          }
          return http.Response('Not found', 404);
        });

        final service = _TestLanDiscoveryService(
          client: mockClient,
          activePrefixes: const [],
        );

        final foundIp = await service.discoverDevice(deviceId: 'nsd-device-1');
        expect(foundIp, '192.168.178.91');
        expect(invokedMethod, 'discoverDevice');
        expect(invokedArgs?['deviceId'], 'nsd-device-1');
        expect(invokedArgs?['timeoutMs'], 1500);
      } finally {
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .setMockMethodCallHandler(channel, null);
      }
    });
  });
}
