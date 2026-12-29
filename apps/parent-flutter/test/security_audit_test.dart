import 'dart:convert';
import 'dart:io';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:parent_app/pairing/lan_discovery_service.dart';
import 'package:parent_app/pairing/pairing_repository.dart';
import 'package:parent_app/updater/p2p_updater_service.dart';

void main() {
  group('Security audit #27 Parent regressions', () {
    test('backup_rules.xml and data_extraction_rules.xml exclude sensitive SharedPreferences', () {
      final backupRules = File('android/app/src/main/res/xml/backup_rules.xml').readAsStringSync();
      final dataRules = File('android/app/src/main/res/xml/data_extraction_rules.xml').readAsStringSync();

      expect(backupRules, contains('<exclude domain="sharedpref" path="FlutterSharedPreferences.xml"'));
      expect(backupRules, contains('<exclude domain="sharedpref" path="familylink_chat_monitor_prefs.xml"'));
      expect(backupRules, isNot(contains('<include')));

      expect(dataRules, contains('<cloud-backup>'));
      expect(dataRules, contains('<device-transfer>'));
      expect(
        RegExp(r'<exclude domain="sharedpref" path="FlutterSharedPreferences\.xml"')
            .allMatches(dataRules)
            .length,
        2,
      );
      expect(
        RegExp(r'<exclude domain="sharedpref" path="familylink_chat_monitor_prefs\.xml"')
            .allMatches(dataRules)
            .length,
        2,
      );
      expect(dataRules, isNot(contains('<include')));
    });

    test('LanDiscoveryService sends pairingCode on 6-digit /pair probe', () async {
      Map<String, dynamic>? capturedBody;
      final client = MockClient((req) async {
        if (req.url.path == '/status') {
          return http.Response(
            jsonEncode({'deviceId': 'dev-abc', 'deviceName': 'Tablet'}),
            200,
          );
        }
        if (req.url.path == '/pair') {
          capturedBody = jsonDecode(req.body) as Map<String, dynamic>;
          return http.Response(
            jsonEncode({
              'status': 'paired',
              'deviceId': 'dev-abc',
              'deviceName': 'Tablet',
              'token': 'tok-12345',
            }),
            200,
          );
        }
        return http.Response('{}', 404);
      });

      final service = LanDiscoveryService(client: client);
      final result = await service.probeDevice(
        ip: '192.168.1.42',
        port: 8085,
        expectedDeviceId: '482910',
        client: client,
      );

      expect(result, isNotNull);
      expect(capturedBody, {'pairingCode': '482910'});
      expect(result!['token'], 'tok-12345');
    });

    test('PairingRepository.pairWithDevice forwards pairingCode and currentToken header', () async {
      String? capturedAuthHeader;
      Map<String, dynamic>? capturedBody;
      final client = MockClient((req) async {
        capturedAuthHeader = req.headers['X-Buddy-Token'];
        capturedBody = jsonDecode(req.body) as Map<String, dynamic>;
        return http.Response(jsonEncode({'status': 'paired', 'token': 'new-tok'}), 200);
      });

      final repo = PairingRepository();
      final res = await repo.pairWithDevice(
        '192.168.1.50',
        8085,
        pairingCode: '123456',
        customToken: 'new-tok',
        currentToken: 'old-tok',
        client: client,
      );

      expect(res, isNotNull);
      expect(capturedAuthHeader, 'old-tok');
      expect(capturedBody, {'token': 'new-tok', 'pairingCode': '123456'});
    });

    test('P2PUpdaterService.triggerChildDirectUpdate never sends untrusted downloadUrl', () async {
      String? capturedBody;
      final client = MockClient((req) async {
        expect(req.url.path, '/trigger_update');
        capturedBody = req.body;
        return http.Response('{"status":"success"}', 200);
      });

      final service = P2PUpdaterService(client: client);
      final ok = await service.triggerChildDirectUpdate(
        childLocalIp: '192.168.1.50',
        authToken: 'tok-1',
        downloadUrl: 'https://evil.example/payload.apk',
      );

      expect(ok, isTrue);
      expect(capturedBody, '{}');
      expect(capturedBody, isNot(contains('evil.example')));
    });
  });
}
