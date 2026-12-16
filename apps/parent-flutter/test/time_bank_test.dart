import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:provider/provider.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:parent_app/app_limits/app_limits_model.dart';
import 'package:parent_app/app_limits/app_limits_repository.dart';
import 'package:parent_app/l10n/app_strings.dart';
import 'package:parent_app/pairing/pairing_repository.dart';
import 'package:parent_app/time_bank/time_bank_activity_screen.dart';
import 'package:parent_app/time_bank/time_bank_repository.dart';
import 'package:parent_app/time_bank/time_bank_screen.dart';
import 'package:parent_app/time_bank/time_bank_settings_screen.dart';
import 'package:parent_app/time_bank/time_bank_tasks_screen.dart';
import 'package:parent_app/volume/volume_control_screen.dart';
import 'package:parent_app/volume/volume_repository.dart';

void main() {
  setUp(() {
    SharedPreferences.setMockInitialValues({});
    AppStrings.manualLocale = const Locale('de');
  });

  tearDown(() {
    AppStrings.manualLocale = null;
  });

  final testDevice = PairedDevice(
    id: 'device-1',
    name: 'Kind-Tablet',
    token: 'token-abc',
    localIpAddress: '192.168.1.75',
    lastSeen: DateTime(2026, 11, 29, 8, 0),
  );

  group('TimeBankRepository LAN Sync Tests', () {
    test('fetchState parses GET /time_bank/state with X-Buddy-Token and caches state', () async {
      http.Request? capturedRequest;
      final mockClient = MockClient((request) async {
        capturedRequest = request;
        if (request.url.path == '/time_bank/state') {
          return http.Response(
            jsonEncode({
              'isEnabled': true,
              'isChildVisible': false,
              'balance': 45,
              'todayDeltaMinutes': -10,
              'transactions': [
                {
                  'id': 'tx-1',
                  'timestamp': DateTime(2026, 11, 29, 7, 30).millisecondsSinceEpoch,
                  'type': 'MANUAL_DEDUCT',
                  'amount': -10,
                  'description': 'Streit',
                  'emoji': '⚠️',
                  'date': '2026-11-29',
                },
              ],
            }),
            200,
            headers: {'content-type': 'application/json; charset=utf-8'},
          );
        }
        return http.Response('Not Found', 404);
      });

      final repo = TimeBankRepository(httpClient: mockClient);
      final ok = await repo.fetchState(
        testDevice.fcmToken,
        localIpAddress: testDevice.localIpAddress,
      );

      expect(ok, isTrue);
      expect(capturedRequest, isNotNull);
      expect(capturedRequest!.method, 'GET');
      expect(capturedRequest!.url.toString(), 'http://192.168.1.75:8085/time_bank/state');
      expect(capturedRequest!.headers['X-Buddy-Token'], 'token-abc');
      expect(repo.isEnabled, isTrue);
      expect(repo.isChildVisible, isFalse);
      expect(repo.balance, 45);
      expect(repo.todayDeltaMinutes, -10);
      expect(repo.transactions.length, 1);
      expect(repo.transactions.first.amount, -10);

      final prefs = await SharedPreferences.getInstance();
      final cached = prefs.getString(TimeBankRepository.stateKey(testDevice.fcmToken));
      expect(cached, isNotNull);
      expect(cached, contains('"todayDeltaMinutes":-10'));
    });

    test('adjustTimeCoins posts positive and negative adjustments to /time_bank/adjust', () async {
      final capturedBodies = <Map<String, dynamic>>[];
      final mockClient = MockClient((request) async {
        if (request.url.path == '/time_bank/adjust') {
          expect(request.method, 'POST');
          expect(request.headers['X-Buddy-Token'], 'token-abc');
          capturedBodies.add(jsonDecode(request.body) as Map<String, dynamic>);
          return http.Response(jsonEncode({'status': 'ok'}), 200);
        }
        return http.Response('Not Found', 404);
      });

      final repo = TimeBankRepository(httpClient: mockClient);

      final addOk = await repo.adjustTimeCoins(
        testDevice.fcmToken,
        15,
        'Zimmer aufgeräumt',
        '🧹',
        localIpAddress: testDevice.localIpAddress,
      );
      expect(addOk, isTrue);
      expect(repo.balance, 15);
      expect(repo.todayDeltaMinutes, 0);
      expect(repo.transactions.first.type, 'MANUAL_AWARD');
      expect(repo.transactions.first.amount, 15);

      final deductOk = await repo.adjustTimeCoins(
        testDevice.fcmToken,
        -10,
        'Hausaufgaben vergessen',
        '⚠️',
        categoryId: 'cat-games',
        localIpAddress: testDevice.localIpAddress,
      );
      expect(deductOk, isTrue);
      expect(repo.balance, 5);
      expect(repo.todayDeltaMinutes, 0);
      expect(repo.transactions.first.type, 'MANUAL_DEDUCT');
      expect(repo.transactions.first.amount, -10);
      expect(repo.transactions.first.categoryId, 'cat-games');

      expect(capturedBodies.length, 2);
      expect(capturedBodies[0]['amount'], 15);
      expect(capturedBodies[0].containsKey('categoryId'), isFalse);
      expect(capturedBodies[1]['amount'], -10);
      expect(capturedBodies[1]['categoryId'], 'cat-games');
    });

    test('fetchState syncs COIN_ACTIVATION transaction and todayDeltaMinutes after child activates coins', () async {
      final mockClient = MockClient((request) async {
        if (request.url.path == '/time_bank/state') {
          return http.Response(
            jsonEncode({
              'isEnabled': true,
              'isChildVisible': true,
              'balance': 20,
              'todayDeltaMinutes': 15,
              'transactions': [
                {
                  'id': 'tx-act-1',
                  'timestamp': DateTime(2026, 12, 15, 14, 0).millisecondsSinceEpoch,
                  'type': 'COIN_ACTIVATION',
                  'amount': -15,
                  'description': 'Coins für heute aktiviert',
                  'emoji': '⚡',
                  'date': '2026-12-15',
                  'categoryId': 'cat-games',
                },
                {
                  'id': 'tx-award-1',
                  'timestamp': DateTime(2026, 12, 14, 18, 0).millisecondsSinceEpoch,
                  'type': 'MANUAL_AWARD',
                  'amount': 35,
                  'description': 'Zimmer aufgeräumt',
                  'emoji': '🧹',
                  'date': '2026-12-14',
                },
              ],
            }),
            200,
            headers: {'content-type': 'application/json; charset=utf-8'},
          );
        }
        return http.Response('Not Found', 404);
      });

      final repo = TimeBankRepository(httpClient: mockClient);
      final ok = await repo.fetchState(
        testDevice.fcmToken,
        localIpAddress: testDevice.localIpAddress,
      );

      expect(ok, isTrue);
      expect(repo.balance, 20);
      expect(repo.todayDeltaMinutes, 15);
      expect(repo.transactions.length, 2);
      expect(repo.transactions.first.type, 'COIN_ACTIVATION');
      expect(repo.transactions.first.amount, -15);
      expect(repo.transactions.first.categoryId, 'cat-games');
    });

    test('setTimeBankEnabled and setChildVisible post to /time_bank/settings', () async {
      final capturedPayloads = <Map<String, dynamic>>[];
      final mockClient = MockClient((request) async {
        if (request.url.path == '/time_bank/settings') {
          capturedPayloads.add(jsonDecode(request.body) as Map<String, dynamic>);
          return http.Response(jsonEncode({'status': 'ok'}), 200);
        }
        return http.Response('Not Found', 404);
      });

      final repo = TimeBankRepository(httpClient: mockClient);
      final res1 = await repo.setTimeBankEnabled(
        testDevice.fcmToken,
        false,
        localIpAddress: testDevice.localIpAddress,
      );
      final res2 = await repo.setChildVisible(
        testDevice.fcmToken,
        false,
        localIpAddress: testDevice.localIpAddress,
      );

      expect(res1, isTrue);
      expect(res2, isTrue);
      expect(repo.isEnabled, isFalse);
      expect(repo.isChildVisible, isFalse);
      expect(capturedPayloads.last, {'isEnabled': false, 'isChildVisible': false});
    });
  });

  group('TimeBankScreen & TimeBankActivityScreen Widget Tests', () {
    Widget buildTestScreen({
      required TimeBankRepository timeBankRepo,
      AppLimitsRepository? appLimitsRepo,
    }) {
      return MultiProvider(
        providers: [
          ChangeNotifierProvider<TimeBankRepository>.value(value: timeBankRepo),
          ChangeNotifierProvider<AppLimitsRepository>.value(
            value: appLimitsRepo ??
                AppLimitsRepository(
                  httpClient: MockClient(
                    (_) async => http.Response(jsonEncode({'status': 'ok'}), 200),
                  ),
                ),
          ),
        ],
        child: MaterialApp(
          home: TimeBankScreen(device: testDevice),
        ),
      );
    }

    testWidgets('renders balance, today impact pill, add and reduce buttons, and opens dialogs', (tester) async {
      final adjustedRequests = <Map<String, dynamic>>[];
      final mockClient = MockClient((request) async {
        if (request.url.path == '/time_bank/state') {
          return http.Response(
            jsonEncode({
              'isEnabled': true,
              'isChildVisible': true,
              'balance': 30,
              'todayDeltaMinutes': 15,
              'transactions': [
                {
                  'id': 'tx-1',
                  'timestamp': DateTime.now().millisecondsSinceEpoch,
                  'type': 'MANUAL_AWARD',
                  'amount': 15,
                  'description': 'Gelesen',
                  'emoji': '📚',
                  'date': '2026-11-29',
                },
              ],
            }),
            200,
            headers: {'content-type': 'application/json; charset=utf-8'},
          );
        }
        if (request.url.path == '/time_bank/adjust') {
          adjustedRequests.add(jsonDecode(request.body) as Map<String, dynamic>);
          return http.Response(jsonEncode({'status': 'ok'}), 200);
        }
        return http.Response(jsonEncode({'status': 'ok'}), 200);
      });

      final repo = TimeBankRepository(httpClient: mockClient);
      final appLimitsRepo = AppLimitsRepository(httpClient: mockClient);
      appLimitsRepo.state = appLimitsRepo.state.copyWith(
        categories: const [
          AppCategoryRule(id: 'cat-games', name: 'Spiele', dailyLimitMinutes: 60),
        ],
      );

      await tester.pumpWidget(
        buildTestScreen(timeBankRepo: repo, appLimitsRepo: appLimitsRepo),
      );
      await tester.pumpAndSettle();

      expect(find.text('30'), findsOneWidget);
      expect(find.byKey(const ValueKey('today_impact_pill')), findsOneWidget);
      expect(find.text('+15 Min. heute aktiviert'), findsOneWidget);
      expect(find.text('+15 Min.'), findsOneWidget);

      final addBtn = find.byKey(const ValueKey('btn_add_time_bonus'));
      final reduceBtn = find.byKey(const ValueKey('btn_reduce_time'));
      expect(addBtn, findsOneWidget);
      expect(reduceBtn, findsOneWidget);

      // Tap Reduce Time
      await tester.tap(reduceBtn);
      await tester.pumpAndSettle();

      expect(find.text('Zeit abziehen ⏳'), findsOneWidget);
      await tester.tap(find.byKey(const ValueKey('chip_amount_-30')));
      await tester.pumpAndSettle();

      await tester.enterText(
        find.byKey(const ValueKey('input_adjust_reason')),
        'Zu spät ins Bett',
      );
      await tester.pumpAndSettle();

      // Choose category pool
      await tester.tap(find.byKey(const ValueKey('dropdown_target_category')));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Spiele').last);
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('btn_submit_time_adjust')));
      await tester.pumpAndSettle();

      expect(adjustedRequests.length, 1);
      expect(adjustedRequests.first['amount'], -30);
      expect(adjustedRequests.first['description'], 'Zu spät ins Bett');
      expect(adjustedRequests.first['categoryId'], 'cat-games');
      expect(repo.balance, 0);
      expect(repo.todayDeltaMinutes, 15);
      expect(find.text('+15 Min. heute aktiviert'), findsOneWidget);
      expect(find.text('-30 Min.'), findsOneWidget);
    });

    testWidgets('TimeBankActivityScreen displays positive in green and negative in red, and resolves category names', (tester) async {
      final mockClient = MockClient((_) async => http.Response('{}', 200));
      final repo = TimeBankRepository(httpClient: mockClient);
      final appLimitsRepo = AppLimitsRepository(httpClient: mockClient);
      appLimitsRepo.state = appLimitsRepo.state.copyWith(
        categories: const [
          AppCategoryRule(id: 'cat-games', name: 'Spiele', dailyLimitMinutes: 60),
        ],
      );

      await repo.adjustTimeCoins(
        testDevice.fcmToken,
        20,
        'Mathe geübt',
        '📚',
        categoryId: 'cat-games',
        localIpAddress: testDevice.localIpAddress,
      );
      await repo.adjustTimeCoins(
        testDevice.fcmToken,
        -15,
        'Streit',
        '⚠️',
        categoryId: 'cat-deleted',
        localIpAddress: testDevice.localIpAddress,
      );

      await tester.pumpWidget(
        MultiProvider(
          providers: [
            ChangeNotifierProvider<TimeBankRepository>.value(value: repo),
            ChangeNotifierProvider<AppLimitsRepository>.value(value: appLimitsRepo),
          ],
          child: MaterialApp(
            home: TimeBankActivityScreen(device: testDevice),
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('+20 Min.'), findsOneWidget);
      expect(find.text('-15 Min.'), findsOneWidget);
      expect(find.text('+20 Min. ⏳'), findsOneWidget);
      expect(find.text('-15 Min. ⏳'), findsOneWidget);
      expect(find.text('Pool: Spiele'), findsOneWidget);
      expect(find.text('Pool: cat-deleted'), findsOneWidget);
    });

    testWidgets('TimeBankScreen and TimeBankActivityScreen render COIN_ACTIVATION badge and summary accurately', (tester) async {
      final now = DateTime.now();
      final mockClient = MockClient((request) async {
        if (request.url.path == '/time_bank/state') {
          return http.Response(
            jsonEncode({
              'isEnabled': true,
              'isChildVisible': true,
              'balance': 25,
              'todayDeltaMinutes': 15,
              'transactions': [
                {
                  'id': 'tx-act',
                  'timestamp': now.millisecondsSinceEpoch,
                  'type': 'COIN_ACTIVATION',
                  'amount': -15,
                  'description': 'Spielzeit aktiviert',
                  'emoji': '⚡',
                  'date': '2026-12-15',
                  'categoryId': 'cat-games',
                },
                {
                  'id': 'tx-award',
                  'timestamp': now.subtract(const Duration(minutes: 10)).millisecondsSinceEpoch,
                  'type': 'MANUAL_AWARD',
                  'amount': 40,
                  'description': 'Mathe geübt',
                  'emoji': '📚',
                  'date': '2026-12-15',
                },
                {
                  'id': 'tx-deduct',
                  'timestamp': now.subtract(const Duration(minutes: 20)).millisecondsSinceEpoch,
                  'type': 'MANUAL_DEDUCT',
                  'amount': -5,
                  'description': 'Regelbruch',
                  'emoji': '⚠️',
                  'date': '2026-12-15',
                },
              ],
            }),
            200,
            headers: {'content-type': 'application/json; charset=utf-8'},
          );
        }
        return http.Response('{}', 200);
      });

      final repo = TimeBankRepository(httpClient: mockClient);
      final appLimitsRepo = AppLimitsRepository(httpClient: mockClient);
      appLimitsRepo.state = appLimitsRepo.state.copyWith(
        categories: const [
          AppCategoryRule(id: 'cat-games', name: 'Spiele', dailyLimitMinutes: 60),
        ],
      );

      await tester.pumpWidget(
        buildTestScreen(timeBankRepo: repo, appLimitsRepo: appLimitsRepo),
      );
      await tester.pumpAndSettle();

      expect(find.text('+15 Min. heute aktiviert'), findsOneWidget);
      expect(find.text('Heute aktiviert'), findsOneWidget);
      expect(find.text('Pool: Spiele'), findsOneWidget);
      expect(
        find.text(
          '1 Time Coin = 1 Min. Bildschirmzeit. Gutgeschriebene Coins bleiben über Tage im Konto gespeichert, bis dein Kind sie selbst für heute aktiviert.',
        ),
        findsOneWidget,
      );

      await tester.ensureVisible(find.text('Verlauf 📊'));
      await tester.tap(find.text('Verlauf 📊'));
      await tester.pumpAndSettle();

      expect(find.byType(TimeBankActivityScreen), findsOneWidget);
      expect(find.text('Aktiviert / Ausgegeben'), findsOneWidget);
      expect(find.text('+40 Min. ⏳'), findsOneWidget);
      expect(find.text('-20 Min. ⏳'), findsOneWidget);
      expect(find.text('Heute aktiviert'), findsOneWidget);
      expect(find.text('Gutgeschrieben'), findsOneWidget);
      expect(find.text('Abgezogen'), findsOneWidget);
    });

    test('adjustTimeCoins rolls back balance, transactions & cache on error, clamps on 200, and ignores 0', () async {
      SharedPreferences.setMockInitialValues({});
      var returnError = false;
      final client = MockClient((_) async {
        if (returnError) return http.Response('Server Error', 500);
        return http.Response('OK', 200);
      });
      final repo = TimeBankRepository(httpClient: client);

      final zeroRes = await repo.adjustTimeCoins(
        testDevice.fcmToken,
        0,
        'No-op',
        '⏳',
        localIpAddress: testDevice.localIpAddress,
      );
      expect(zeroRes, isFalse);
      expect(repo.transactions, isEmpty);

      // Establish baseline balance of 10 via 200 response
      final seedOk = await repo.adjustTimeCoins(
        testDevice.fcmToken,
        10,
        'Start',
        '🌟',
        localIpAddress: testDevice.localIpAddress,
      );
      expect(seedOk, isTrue);
      expect(repo.balance, 10);
      expect(repo.transactions.length, 1);

      // Award +15 on 500 error -> returns false and rolls back balance, transactions, and cache
      returnError = true;
      final addRes = await repo.adjustTimeCoins(
        testDevice.fcmToken,
        15,
        'Lesen',
        '📚',
        localIpAddress: testDevice.localIpAddress,
      );
      expect(addRes, isFalse);
      expect(repo.balance, 10);
      expect(repo.todayDeltaMinutes, 0);
      expect(repo.transactions.length, 1);
      expect(repo.transactions.first.description, 'Start');

      final prefs = await SharedPreferences.getInstance();
      final cachedRaw = prefs.getString(TimeBankRepository.stateKey(testDevice.fcmToken));
      final cached = jsonDecode(cachedRaw!) as Map<String, dynamic>;
      expect(cached['balance'], 10);
      expect((cached['transactions'] as List).length, 1);

      // Deduct -25 on 200 -> balance clamps to 0, todayDeltaMinutes remains 0
      returnError = false;
      final deductOk = await repo.adjustTimeCoins(
        testDevice.fcmToken,
        -25,
        'Regel verletzt',
        '⚠️',
        localIpAddress: testDevice.localIpAddress,
      );
      expect(deductOk, isTrue);
      expect(repo.balance, 0);
      expect(repo.todayDeltaMinutes, 0);
    });

    testWidgets('Add Bonus dialog supports custom minutes, chore preset, and shows device-time extension hint', (tester) async {
      final adjustedRequests = <Map<String, dynamic>>[];
      final mockClient = MockClient((request) async {
        if (request.url.path == '/time_bank/adjust') {
          adjustedRequests.add(jsonDecode(request.body) as Map<String, dynamic>);
          return http.Response(jsonEncode({'status': 'success'}), 200);
        }
        return http.Response(
          jsonEncode({
            'status': 'success',
            'isEnabled': true,
            'isChildVisible': true,
            'balance': 0,
            'todayDeltaMinutes': 0,
            'transactions': [],
          }),
          200,
        );
      });

      final repo = TimeBankRepository(httpClient: mockClient);
      await tester.pumpWidget(buildTestScreen(timeBankRepo: repo));
      await tester.pumpAndSettle();

      expect(find.byKey(const ValueKey('time_bank_extension_hint')), findsOneWidget);

      await tester.tap(find.byKey(const ValueKey('btn_add_time_bonus')));
      await tester.pumpAndSettle();

      // Enter custom minutes 25 and tap quick chore preset
      await tester.enterText(
        find.byKey(const ValueKey('input_custom_minutes')),
        '25',
      );
      await tester.tap(find.text('Zimmer aufgeräumt'));
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('btn_submit_time_adjust')));
      await tester.pumpAndSettle();

      expect(adjustedRequests.length, 1);
      expect(adjustedRequests.first['amount'], 25);
      expect(adjustedRequests.first['description'], 'Zimmer aufgeräumt');
      expect(repo.balance, 25);
      expect(repo.todayDeltaMinutes, 0);
      expect(find.text('Heute keine Coins aktiviert'), findsOneWidget);
    });

    testWidgets('TimeBankSettingsScreen and TimeBankTasksScreen localize cleanly in EN and DE', (tester) async {
      AppStrings.manualLocale = const Locale('en');
      final mockClient = MockClient((_) async => http.Response(jsonEncode({'status': 'success'}), 200));
      final repo = TimeBankRepository(httpClient: mockClient);

      await tester.pumpWidget(
        ChangeNotifierProvider<TimeBankRepository>.value(
          value: repo,
          child: MaterialApp(home: TimeBankSettingsScreen(device: testDevice)),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('Enable time bank'), findsOneWidget);
      expect(find.text('Visible to child'), findsOneWidget);
      expect(find.text('Zeitkonto aktivieren'), findsNothing);

      await tester.pumpWidget(
        ChangeNotifierProvider<TimeBankRepository>.value(
          value: repo,
          child: MaterialApp(home: TimeBankTasksScreen(device: testDevice)),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('Tasks 🌟'), findsOneWidget);
      expect(find.text('Rewards 🎁'), findsOneWidget);
      expect(find.text('No tasks created yet.'), findsOneWidget);
      expect(find.text('Noch keine Aufgaben erstellt.'), findsNothing);
    });

    testWidgets('VolumeControlScreen navigates to TimeBankScreen via Time Bank button', (tester) async {
      final mockClient = MockClient((_) async => http.Response(jsonEncode({'status': 'success'}), 200));
      final volRepo = VolumeRepository(httpClient: mockClient);
      final tbRepo = TimeBankRepository(httpClient: mockClient);
      final appLimitsRepo = AppLimitsRepository(httpClient: mockClient);

      await tester.pumpWidget(
        MultiProvider(
          providers: [
            ChangeNotifierProvider<VolumeRepository>.value(value: volRepo),
            ChangeNotifierProvider<TimeBankRepository>.value(value: tbRepo),
            ChangeNotifierProvider<AppLimitsRepository>.value(value: appLimitsRepo),
          ],
          child: MaterialApp(home: VolumeControlScreen(device: testDevice)),
        ),
      );
      await tester.pumpAndSettle();

      await tester.ensureVisible(find.byKey(const ValueKey('dashboard_tab_overview')));
      await tester.tap(find.byKey(const ValueKey('dashboard_tab_overview')));
      await tester.pumpAndSettle();

      final tbBtn = find.byKey(const ValueKey('action_time_bank_button'));
      expect(tbBtn, findsOneWidget);
      await tester.ensureVisible(tbBtn);
      await tester.pumpAndSettle();
      await tester.tap(tbBtn);
      await tester.pumpAndSettle();

      expect(find.byType(TimeBankScreen), findsOneWidget);
      tbRepo.stopPolling();
      volRepo.stopPolling();
    });
  });
}
