import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:provider/provider.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:parent_app/l10n/app_strings.dart';
import 'package:parent_app/pairing/pairing_repository.dart';
import 'package:parent_app/pause_mode/pause_mode_repository.dart';
import 'package:parent_app/tamper/tamper_lock_sheet.dart';
import 'package:parent_app/tamper/tamper_models.dart';
import 'package:parent_app/tamper/tamper_repository.dart';
import 'package:parent_app/volume/volume_control_screen.dart';
import 'package:parent_app/volume/volume_repository.dart';

void main() {
  final device = PairedDevice(
    id: 'kid-1',
    name: 'Mias Tablet',
    token: 'tok-kid-1',
    localIpAddress: '192.168.1.50',
    port: 8085,
    lastSeen: DateTime(2026, 12, 29),
  );

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    AppStrings.manualLocale = null;
  });

  tearDown(() {
    AppStrings.manualLocale = null;
  });

  group('Tamper models & VolumeState parsing', () {
    test('ConnectivityTamperPolicy defaults & JSON round-trip', () {
      const def = ConnectivityTamperPolicy();
      expect(def.wifiLockEnabled, isFalse);
      expect(def.autoRecoverWifi, isTrue);

      final parsed = ConnectivityTamperPolicy.fromJson({
        'status': 'success',
        'policy': {'wifiLockEnabled': true, 'autoRecoverWifi': false},
      });
      expect(parsed.wifiLockEnabled, isTrue);
      expect(parsed.autoRecoverWifi, isFalse);
      expect(parsed.toJson(), {
        'wifiLockEnabled': true,
        'autoRecoverWifi': false,
      });
    });

    test('ConnectivityTamperEvent normalizes unknown type to wifi_disabled', () {
      final ev = ConnectivityTamperEvent.fromJson({
        'id': 'tmp_1',
        'type': 'airplane_mode_on',
        'timestampMillis': 1700000000000,
        'restoredAtMillis': 1700000015000,
        'offlineDurationSec': 15,
        'autoRecovered': true,
        'acknowledged': false,
      });
      expect(ev.isAirplaneMode, isTrue);
      expect(ev.offlineDurationSec, 15);
      expect(ev.autoRecovered, isTrue);
      expect(ev.toJson()['type'], 'airplane_mode_on');

      final fallback = ConnectivityTamperEvent.fromJson({
        'id': 'tmp_2',
        'type': 'something_else',
        'timestampMillis': 123,
      });
      expect(fallback.type, ConnectivityTamperEvent.typeWifiDisabled);
      expect(fallback.isAirplaneMode, isFalse);
    });

    test('VolumeState.fromJson parses tamper summary fields', () {
      final state = VolumeState.fromJson({
        'mediaVolume': 5,
        'wifiLockEnabled': true,
        'autoRecoverWifi': false,
        'unacknowledgedTamperCount': 2,
        'latestTamperEventId': 'tmp_99',
        'latestTamperEventType': 'airplane_mode_on',
        'latestTamperEventTs': 1700000123000,
        'latestTamperOfflineSec': 42,
        'latestTamperAutoRecovered': true,
      });
      expect(state.wifiLockEnabled, isTrue);
      expect(state.autoRecoverWifi, isFalse);
      expect(state.unacknowledgedTamperCount, 2);
      expect(state.latestTamperEventId, 'tmp_99');
      expect(state.latestTamperEventType, 'airplane_mode_on');
      expect(state.latestTamperEventTs, 1700000123000);
      expect(state.latestTamperOfflineSec, 42);
      expect(state.latestTamperAutoRecovered, isTrue);
    });
  });

  group('TamperRepository LAN sync & strict rollback', () {
    test('fetchPolicy, fetchEvents, savePolicy send X-Buddy-Token and persist', () async {
      final seenTokens = <String?>[];
      final client = MockClient((req) async {
        seenTokens.add(req.headers['X-Buddy-Token']);
        if (req.url.path == '/get_tamper_policy') {
          return http.Response(
            jsonEncode({
              'status': 'success',
              'policy': {'wifiLockEnabled': true, 'autoRecoverWifi': true},
              'unacknowledgedTamperCount': 1,
            }),
            200,
          );
        }
        if (req.url.path == '/tamper_events') {
          return http.Response(
            jsonEncode({
              'status': 'success',
              'events': [
                {
                  'id': 'tmp_1',
                  'type': 'wifi_disabled',
                  'timestampMillis': 1700000000000,
                  'offlineDurationSec': 18,
                  'autoRecovered': true,
                  'acknowledged': false,
                }
              ],
              'unacknowledgedTamperCount': 1,
              'latestTamperEventTs': 1700000000000,
            }),
            200,
          );
        }
        if (req.url.path == '/set_tamper_policy') {
          final body = jsonDecode(req.body) as Map<String, dynamic>;
          return http.Response(
            jsonEncode({
              'status': 'success',
              'policy': body,
              'unacknowledgedTamperCount': 1,
            }),
            200,
          );
        }
        return http.Response('{}', 404);
      });

      final repo = TamperRepository(client: client);
      expect(await repo.fetchPolicy(device), isTrue);
      expect(repo.policyFor(device.token).wifiLockEnabled, isTrue);
      expect(repo.unacknowledgedCountFor(device.token), 1);

      expect(await repo.fetchEvents(device), isTrue);
      expect(repo.eventsFor(device.token).length, 1);
      expect(repo.eventsFor(device.token).first.id, 'tmp_1');

      expect(
        await repo.savePolicy(
          device,
          const ConnectivityTamperPolicy(
            wifiLockEnabled: false,
            autoRecoverWifi: false,
          ),
        ),
        isTrue,
      );
      expect(repo.policyFor(device.token).wifiLockEnabled, isFalse);
      expect(repo.policyFor(device.token).autoRecoverWifi, isFalse);
      expect(seenTokens.every((t) => t == device.token), isTrue);
      repo.dispose();
    });

    test('savePolicy strictly rolls back memory & SharedPreferences on HTTP 500 and exception', () async {
      var failWithException = false;
      final client = MockClient((req) async {
        if (failWithException) {
          throw Exception('Network unreachable');
        }
        return http.Response('{"status":"error"}', 500);
      });

      final repo = TamperRepository(client: client);
      const initial = ConnectivityTamperPolicy(
        wifiLockEnabled: true,
        autoRecoverWifi: true,
      );
      final prefs = await SharedPreferences.getInstance();
      await prefs.setString(
        'tamper_policy_cache_${device.token}',
        jsonEncode(initial.toJson()),
      );
      repo.seedForTesting(token: device.token, policy: initial);

      // HTTP 500 rollback
      final ok500 = await repo.savePolicy(
        device,
        const ConnectivityTamperPolicy(
          wifiLockEnabled: false,
          autoRecoverWifi: false,
        ),
      );
      expect(ok500, isFalse);
      expect(repo.policyFor(device.token), initial);
      expect(
        jsonDecode(prefs.getString('tamper_policy_cache_${device.token}')!),
        initial.toJson(),
      );

      // Network exception rollback
      failWithException = true;
      final okErr = await repo.savePolicy(
        device,
        const ConnectivityTamperPolicy(
          wifiLockEnabled: false,
          autoRecoverWifi: true,
        ),
      );
      expect(okErr, isFalse);
      expect(repo.policyFor(device.token), initial);
      expect(
        jsonDecode(prefs.getString('tamper_policy_cache_${device.token}')!),
        initial.toJson(),
      );
      repo.dispose();
    });

    test('acknowledgeEvents succeeds and strictly rolls back on failure', () async {
      var shouldFail = true;
      final client = MockClient((req) async {
        if (req.url.path == '/tamper_events/ack') {
          if (shouldFail) {
            return http.Response('{"status":"error"}', 500);
          }
          return http.Response(
            jsonEncode({'status': 'success', 'unacknowledgedTamperCount': 0}),
            200,
          );
        }
        return http.Response('{}', 404);
      });

      final repo = TamperRepository(client: client);
      repo.seedForTesting(
        token: device.token,
        events: [
          const ConnectivityTamperEvent(
            id: 'e1',
            type: ConnectivityTamperEvent.typeWifiDisabled,
            timestampMillis: 1700000000000,
          ),
        ],
      );
      expect(repo.unacknowledgedCountFor(device.token), 1);

      // Failure -> rollback
      expect(await repo.acknowledgeEvents(device), isFalse);
      expect(repo.unacknowledgedCountFor(device.token), 1);
      expect(repo.eventsFor(device.token).first.acknowledged, isFalse);

      // Success -> cleared
      shouldFail = false;
      expect(await repo.acknowledgeEvents(device), isTrue);
      expect(repo.unacknowledgedCountFor(device.token), 0);
      expect(repo.eventsFor(device.token).first.acknowledged, isTrue);
      repo.dispose();
    });
  });

  group('Tamper UI safe-area (412x800 + 48dp), dark/light & EN/DE tests', () {
    for (final brightness in [Brightness.dark, Brightness.light]) {
      for (final lang in ['de', 'en']) {
        testWidgets(
          'showTamperLockSheet fits cleanly in ${brightness.name} / $lang above 48dp nav bar',
          (tester) async {
            AppStrings.manualLocale = Locale(lang);
            tester.view.physicalSize = const Size(412, 800);
            tester.view.devicePixelRatio = 1.0;
            tester.view.padding = const FakeViewPadding(bottom: 48);
            tester.view.viewPadding = const FakeViewPadding(bottom: 48);
            addTearDown(() {
              tester.view.resetPhysicalSize();
              tester.view.resetDevicePixelRatio();
              tester.view.resetPadding();
              tester.view.resetViewPadding();
            });

            final client = MockClient((req) async {
              if (req.url.path == '/get_tamper_policy') {
                return http.Response(
                  jsonEncode({
                    'status': 'success',
                    'policy': {'wifiLockEnabled': true, 'autoRecoverWifi': true},
                    'unacknowledgedTamperCount': 1,
                  }),
                  200,
                );
              }
              if (req.url.path == '/tamper_events') {
                return http.Response(
                  jsonEncode({
                    'status': 'success',
                    'events': [
                      {
                        'id': 'e1',
                        'type': 'wifi_disabled',
                        'timestampMillis': 1700000000000,
                        'offlineDurationSec': 22,
                        'autoRecovered': true,
                        'acknowledged': false,
                      }
                    ],
                    'unacknowledgedTamperCount': 1,
                    'latestTamperEventTs': 1700000000000,
                  }),
                  200,
                );
              }
              return http.Response('{}', 200);
            });

            final tamperRepo = TamperRepository(client: client);
            tamperRepo.seedForTesting(
              token: device.token,
              policy: const ConnectivityTamperPolicy(
                wifiLockEnabled: true,
                autoRecoverWifi: true,
              ),
              events: const [
                ConnectivityTamperEvent(
                  id: 'e1',
                  type: ConnectivityTamperEvent.typeWifiDisabled,
                  timestampMillis: 1700000000000,
                  offlineDurationSec: 22,
                  autoRecovered: true,
                ),
              ],
            );

            await tester.pumpWidget(
              MaterialApp(
                theme: ThemeData(
                  useMaterial3: true,
                  colorScheme: ColorScheme.fromSeed(
                    seedColor: Colors.indigo,
                    brightness: brightness,
                  ),
                ),
                home: Scaffold(
                  body: Builder(
                    builder: (ctx) => Center(
                      child: ElevatedButton(
                        onPressed: () => showTamperLockSheet(
                          context: ctx,
                          device: device,
                          repository: tamperRepo,
                        ),
                        child: const Text('Open'),
                      ),
                    ),
                  ),
                ),
              ),
            );

            await tester.tap(find.text('Open'));
            await tester.pumpAndSettle();

            expect(find.byKey(const ValueKey('tamper_wifi_lock_switch')), findsOneWidget);
            expect(find.byKey(const ValueKey('tamper_auto_recover_switch')), findsOneWidget);
            final ackBtn = find.byKey(const ValueKey('tamper_ack_all_btn'));
            expect(ackBtn, findsOneWidget);
            final rect = tester.getRect(ackBtn);
            expect(rect.bottom, lessThanOrEqualTo(800.0 - 48.0 + 0.5));
            expect(tester.takeException(), isNull);
            tamperRepo.dispose();
          },
        );
      }
    }

    testWidgets(
      'VolumeControlScreen shows tamper banner, dismisses it, and renders Wi-Fi Lock card in Overview',
      (tester) async {
        AppStrings.manualLocale = const Locale('en');
        tester.view.physicalSize = const Size(412, 800);
        tester.view.devicePixelRatio = 1.0;
        tester.view.padding = const FakeViewPadding(bottom: 48);
        tester.view.viewPadding = const FakeViewPadding(bottom: 48);
        addTearDown(() {
          tester.view.resetPhysicalSize();
          tester.view.resetDevicePixelRatio();
          tester.view.resetPadding();
          tester.view.resetViewPadding();
        });

        var ackCalled = false;
        final client = MockClient((req) async {
          if (req.url.path == '/tamper_events/ack') {
            ackCalled = true;
            return http.Response(
              jsonEncode({'status': 'success', 'unacknowledgedTamperCount': 0}),
              200,
            );
          }
          return http.Response('{}', 200);
        });

        final volumeRepo = VolumeRepository();
        final pauseRepo = PauseModeRepository();
        final tamperRepo = TamperRepository(client: client);
        tamperRepo.seedForTesting(
          token: device.token,
          policy: const ConnectivityTamperPolicy(
            wifiLockEnabled: true,
            autoRecoverWifi: true,
          ),
          events: const [
            ConnectivityTamperEvent(
              id: 'tmp_1',
              type: ConnectivityTamperEvent.typeWifiDisabled,
              timestampMillis: 1700000000000,
            ),
          ],
          unackCount: 1,
        );

        await tester.pumpWidget(
          MultiProvider(
            providers: [
              ChangeNotifierProvider<VolumeRepository>.value(value: volumeRepo),
              ChangeNotifierProvider<PauseModeRepository>.value(value: pauseRepo),
              ChangeNotifierProvider<TamperRepository>.value(value: tamperRepo),
            ],
            child: MaterialApp(
              theme: ThemeData.dark(useMaterial3: true),
              home: VolumeControlScreen(device: device),
            ),
          ),
        );
        await tester.pumpAndSettle();

        expect(find.byKey(const ValueKey('tamper_alert_banner')), findsOneWidget);
        expect(find.byKey(const ValueKey('tamper_alert_dismiss_btn')), findsOneWidget);

        await tester.tap(find.byKey(const ValueKey('tamper_alert_dismiss_btn')));
        await tester.pumpAndSettle();

        expect(ackCalled, isTrue);
        expect(find.byKey(const ValueKey('tamper_alert_banner')), findsNothing);

        await tester.tap(find.byKey(const ValueKey('dashboard_tab_overview')));
        await tester.pumpAndSettle();
        expect(find.byKey(const ValueKey('action_wifi_lock_button')), findsOneWidget);

        volumeRepo.stopPolling();
        tamperRepo.dispose();
        pauseRepo.dispose();
        volumeRepo.dispose();
      },
    );
  });
}
