import 'dart:async';
import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:provider/provider.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:parent_app/app_limits/app_limits_repository.dart';
import 'package:parent_app/l10n/app_strings.dart';
import 'package:parent_app/pairing/device_rediscovery_coordinator.dart';
import 'package:parent_app/pairing/pairing_repository.dart';
import 'package:parent_app/time_bank/time_bank_activity_screen.dart';
import 'package:parent_app/time_bank/time_bank_repository.dart';
import 'package:parent_app/time_bank/time_bank_screen.dart';
import 'package:parent_app/time_bank/time_bank_settings_screen.dart';
import 'package:parent_app/time_bank/time_bank_tasks_screen.dart';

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

  final testDevice = PairedDevice(
    id: 'tb-dev-1',
    name: 'Kids Tablet',
    token: 'tb-token-1',
    localIpAddress: '192.168.1.80',
    lastSeen: DateTime(2026, 12, 1, 10, 0),
  );

  group('TimeBankRepository Unit Coverage', () {
    test('createTask, deleteTask, createReward, deleteReward, fulfillClaim, and awardCoins mutate state',
        () async {
      final capturedRequests = <http.Request>[];
      final mockClient = MockClient((req) async {
        capturedRequests.add(req);
        if (req.url.path == '/time_bank/adjust') {
          return http.Response(
            jsonEncode({
              'state': {
                'balance': 35,
                'todayDeltaMinutes': 20,
                'isEnabled': true,
                'isChildVisible': true,
                'transactions': [
                  {
                    'id': 'srv-tx-1',
                    'timestamp': DateTime(2026, 12, 1, 12, 0).millisecondsSinceEpoch,
                    'type': 'MANUAL_AWARD',
                    'amount': 20,
                    'description': 'Reading book',
                    'emoji': '📚',
                    'date': '2026-12-01',
                  },
                ],
                'tasks': [
                  {
                    'id': 'srv-task-1',
                    'title': 'Clean desk',
                    'emoji': '🧹',
                    'reward': 15,
                    'hasDuration': true,
                    'durationMinutes': 10,
                    'sortOrder': 0,
                    'createdBy': 'parent',
                  },
                ],
                'rewards': [
                  {
                    'id': 'srv-rew-1',
                    'title': 'Movie night',
                    'emoji': '🍿',
                    'cost': 30,
                    'sortOrder': 0,
                    'createdBy': 'parent',
                  },
                ],
                'claims': [
                  {
                    'id': 'claim-1',
                    'rewardId': 'srv-rew-1',
                    'title': 'Movie night',
                    'emoji': '🍿',
                    'cost': 30,
                    'status': 'PENDING',
                    'claimedAt': DateTime(2026, 12, 1, 11, 0).millisecondsSinceEpoch,
                  },
                ],
              },
            }),
            200,
            headers: {'content-type': 'application/json; charset=utf-8'},
          );
        }
        return http.Response('OK', 200);
      });

      final repo = TimeBankRepository(httpClient: mockClient);

      // awardCoins delegates to adjustTimeCoins and applies server 'state' payload
      final ok = await repo.awardCoins(
        testDevice.fcmToken,
        20,
        'Reading book',
        '📚',
        categoryId: 'cat-edu',
        localIpAddress: testDevice.localIpAddress,
      );
      expect(ok, isTrue);
      expect(repo.balance, 35);
      expect(repo.todayDeltaMinutes, 20);
      expect(repo.transactions.length, 1);
      expect(repo.transactions.first.id, 'srv-tx-1');
      expect(repo.tasks.length, 1);
      expect(repo.tasks.first.title, 'Clean desk');
      expect(repo.rewards.length, 1);
      expect(repo.rewards.first.title, 'Movie night');
      expect(repo.claims.length, 1);
      expect(repo.claims.first.status, 'PENDING');

      // adjustTimeCoins with amount == 0 returns false without HTTP call
      final initialReqCount = capturedRequests.length;
      expect(
        await repo.adjustTimeCoins(testDevice.fcmToken, 0, 'Zero', '⏳'),
        isFalse,
      );
      expect(capturedRequests.length, initialReqCount);

      // createTask & deleteTask
      await repo.createTask(testDevice.fcmToken, 'Practice piano', '🎹', 25, true, 20);
      expect(repo.tasks.length, 2);
      final createdTask = repo.tasks.last;
      expect(createdTask.title, 'Practice piano');
      expect(createdTask.durationMinutes, 20);
      expect(createdTask.createdBy, 'parent');

      await repo.deleteTask(testDevice.fcmToken, createdTask.id);
      expect(repo.tasks.length, 1);

      // createReward & deleteReward
      await repo.createReward(testDevice.fcmToken, 'Ice cream', '🍨', 40);
      expect(repo.rewards.length, 2);
      final createdReward = repo.rewards.last;
      expect(createdReward.title, 'Ice cream');
      expect(createdReward.cost, 40);

      await repo.deleteReward(testDevice.fcmToken, createdReward.id);
      expect(repo.rewards.length, 1);

      // fulfillClaim updates PENDING claim to FULFILLED with timestamp
      await repo.fulfillClaim(testDevice.fcmToken, 'claim-1');
      expect(repo.claims.first.status, 'FULFILLED');
      expect(repo.claims.first.fulfilledAt, isNotNull);

      repo.dispose();
    });

    test('subscribeToDevice, stopPolling, unsubscribe, and dispose lifecycle', () async {
      var fetchCount = 0;
      final mockClient = MockClient((req) async {
        if (req.url.path == '/time_bank/state') {
          fetchCount++;
          return http.Response(
            jsonEncode({
              'balance': 50,
              'todayDeltaMinutes': 15,
              'tasks': [
                {'id': 't1', 'title': 'Read', 'reward': 10},
              ],
              'rewards': [
                {'id': 'r1', 'title': 'Game', 'cost': 20},
              ],
              'claims': [
                {'id': 'c1', 'title': 'Game', 'cost': 20, 'status': 'PENDING'},
              ],
              'transactions': [
                {'id': 'tx1', 'amount': 10, 'description': 'Read'},
              ],
            }),
            200,
            headers: {'content-type': 'application/json; charset=utf-8'},
          );
        }
        return http.Response('Not Found', 404);
      });

      final repo = TimeBankRepository(httpClient: mockClient);
      await repo.subscribeToDevice(
        testDevice.fcmToken,
        localIpAddress: testDevice.localIpAddress,
        deviceId: testDevice.deviceId,
      );
      await Future<void>.delayed(const Duration(milliseconds: 30));

      expect(fetchCount, greaterThanOrEqualTo(1));
      expect(repo.pollingTimer, isNotNull);
      expect(repo.pollingTimer!.isActive, isTrue);
      expect(repo.balance, 50);
      expect(repo.tasks.length, 1);
      expect(repo.rewards.length, 1);
      expect(repo.claims.length, 1);
      expect(repo.transactions.length, 1);

      repo.stopPolling();
      expect(repo.pollingTimer, isNull);

      repo.unsubscribe();
      expect(repo.balance, 0);
      expect(repo.todayDeltaMinutes, 0);
      expect(repo.transactions, isEmpty);
      expect(repo.tasks, isEmpty);
      expect(repo.rewards, isEmpty);
      expect(repo.claims, isEmpty);

      // Switching activeChildToken clears _discoveredIpAddress
      repo.localIpAddress = '192.168.1.99';
      await repo.subscribeToDevice('other-token', localIpAddress: '192.168.1.88');
      expect(repo.localIpAddress, '192.168.1.88');

      repo.dispose();
      // Calling notifyListeners after dispose must not throw
      repo.notifyListeners();
    });

    test('fetchState, setTimeBankEnabled, and setChildVisible handle 401, 500, timeout, and malformed JSON',
        () async {
      var mode = '401';
      final mockClient = MockClient((req) async {
        switch (mode) {
          case '401':
            return http.Response('Unauthorized', 401);
          case '500':
            return http.Response('Server Error', 500);
          case 'malformed':
            return http.Response('{not-valid-json', 200);
          case 'timeout':
            throw TimeoutException('Timed out');
          default:
            return http.Response('{}', 200);
        }
      });

      final repo = TimeBankRepository(httpClient: mockClient);

      for (final nextMode in ['401', '500', 'malformed', 'timeout']) {
        mode = nextMode;
        expect(
          await repo.fetchState(
            testDevice.fcmToken,
            localIpAddress: testDevice.localIpAddress,
          ),
          isFalse,
          reason: 'fetchState should return false on $nextMode',
        );
        if (nextMode != 'malformed') {
          expect(
            await repo.setTimeBankEnabled(
              testDevice.fcmToken,
              false,
              localIpAddress: testDevice.localIpAddress,
            ),
            isFalse,
            reason: 'setTimeBankEnabled should return false on $nextMode',
          );
          expect(repo.isEnabled, isTrue);
          expect(
            await repo.setChildVisible(
              testDevice.fcmToken,
              false,
              localIpAddress: testDevice.localIpAddress,
            ),
            isFalse,
            reason: 'setChildVisible should return false on $nextMode',
          );
          expect(repo.isChildVisible, isTrue);
        }
      }
      repo.dispose();
    });

    test('adjustTimeCoins handles server-returned state wrapper and malformed response gracefully',
        () async {
      var returnMalformed = false;
      final mockClient = MockClient((req) async {
        if (returnMalformed) {
          return http.Response('not-json', 200);
        }
        return http.Response(
          jsonEncode({
            'balance': 90,
            'todayDeltaMinutes': 40,
            'transactions': [],
          }),
          200,
        );
      });

      final repo = TimeBankRepository(httpClient: mockClient);
      final ok = await repo.adjustTimeCoins(
        testDevice.fcmToken,
        15,
        'Bonus',
        '🌟',
        localIpAddress: testDevice.localIpAddress,
      );
      expect(ok, isTrue);
      expect(repo.balance, 90);
      expect(repo.todayDeltaMinutes, 40);
      expect(repo.transactions, isEmpty);

      returnMalformed = true;
      final ok2 = await repo.adjustTimeCoins(
        testDevice.fcmToken,
        10,
        'Extra',
        '🌟',
        localIpAddress: testDevice.localIpAddress,
      );
      expect(ok2, isTrue);
      expect(repo.balance, 100);
      repo.dispose();
    });
  });

  group('TimeBankSettingsScreen Widget Coverage', () {
    testWidgets('toggling switch_time_bank_enabled and switch_time_bank_child_visible updates repo and posts settings',
        (tester) async {
      final posted = <Map<String, dynamic>>[];
      final mockClient = MockClient((req) async {
        if (req.url.path == '/time_bank/settings') {
          posted.add(jsonDecode(req.body) as Map<String, dynamic>);
          return http.Response('OK', 200);
        }
        return http.Response('Not Found', 404);
      });
      final repo = TimeBankRepository(httpClient: mockClient);

      await tester.pumpWidget(
        ChangeNotifierProvider<TimeBankRepository>.value(
          value: repo,
          child: MaterialApp(
            home: TimeBankSettingsScreen(device: testDevice),
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(repo.isEnabled, isTrue);
      expect(repo.isChildVisible, isTrue);

      await tester.tap(find.byKey(const ValueKey('switch_time_bank_enabled')));
      await tester.pumpAndSettle();
      expect(repo.isEnabled, isFalse);

      await tester.tap(find.byKey(const ValueKey('switch_time_bank_child_visible')));
      await tester.pumpAndSettle();
      expect(repo.isChildVisible, isFalse);

      expect(posted.length, 2);
      expect(posted[0]['isEnabled'], isFalse);
      expect(posted[1]['isChildVisible'], isFalse);

      repo.dispose();
    });

    testWidgets('toggling switches on 500 error rolls back switches and shows timeBankSyncFailed snackbar',
        (tester) async {
      SharedPreferences.setMockInitialValues({});
      final mockClient = MockClient((req) async {
        if (req.url.path == '/time_bank/settings') {
          return http.Response('Server Error', 500);
        }
        return http.Response('Not Found', 404);
      });
      final repo = TimeBankRepository(httpClient: mockClient);

      await tester.pumpWidget(
        ChangeNotifierProvider<TimeBankRepository>.value(
          value: repo,
          child: MaterialApp(
            home: TimeBankSettingsScreen(device: testDevice),
          ),
        ),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('switch_time_bank_enabled')));
      await tester.pumpAndSettle();
      expect(repo.isEnabled, isTrue);
      expect(
        tester
            .widget<Switch>(find.byKey(const ValueKey('switch_time_bank_enabled')))
            .value,
        isTrue,
      );
      expect(
        find.text('Device unreachable. Changes were not saved.'),
        findsOneWidget,
      );

      ScaffoldMessenger.of(tester.element(find.byType(Scaffold))).clearSnackBars();
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('switch_time_bank_child_visible')));
      await tester.pumpAndSettle();
      expect(repo.isChildVisible, isTrue);
      expect(
        tester
            .widget<Switch>(
                find.byKey(const ValueKey('switch_time_bank_child_visible')))
            .value,
        isTrue,
      );
      expect(
        find.text('Device unreachable. Changes were not saved.'),
        findsOneWidget,
      );

      final prefs = await SharedPreferences.getInstance();
      final cached = jsonDecode(
        prefs.getString(TimeBankRepository.stateKey(testDevice.fcmToken))!,
      ) as Map<String, dynamic>;
      expect(cached['isEnabled'], isTrue);
      expect(cached['isChildVisible'], isTrue);

      repo.dispose();
    });
  });

  group('TimeBankTasksScreen Widget Coverage', () {
    testWidgets('Add Task dialog validates inputs, selects emoji, creates task, renders timer/instant subtitles, and deletes task',
        (tester) async {
      final repo = TimeBankRepository(
        httpClient: MockClient((_) async => http.Response('{}', 200)),
      );
      await repo.createTask(testDevice.fcmToken, 'Instant chore', '🧹', 10, false, 0);

      await tester.pumpWidget(
        ChangeNotifierProvider<TimeBankRepository>.value(
          value: repo,
          child: MaterialApp(
            home: TimeBankTasksScreen(device: testDevice),
          ),
        ),
      );
      await tester.pumpAndSettle();

      // Instant task subtitle rendered
      expect(find.text('Instant chore'), findsOneWidget);
      expect(find.text('Instant | +10 Coins'), findsOneWidget);

      // Open Add Task dialog via FAB
      await tester.tap(find.byType(FloatingActionButton));
      await tester.pumpAndSettle();

      // Empty title & empty reward fail validation
      await tester.tap(find.text('Add'));
      await tester.pumpAndSettle();
      expect(find.text('Please enter a title'), findsOneWidget);
      expect(find.text('Please enter a valid number of minutes'), findsNothing);
      expect(find.text('Please enter a valid number'), findsOneWidget);

      // Enter title and invalid reward (0)
      final dialogFields = find.descendant(
        of: find.byType(AlertDialog),
        matching: find.byType(TextFormField),
      );
      await tester.enterText(dialogFields.at(0), 'Read chapter');
      await tester.enterText(dialogFields.at(1), '0');
      await tester.tap(find.text('Add'));
      await tester.pumpAndSettle();
      expect(find.text('Please enter a valid number'), findsOneWidget);

      // Enter valid reward and toggle timer switch on
      await tester.enterText(dialogFields.at(1), '25');
      await tester.tap(find.descendant(
        of: find.byType(AlertDialog),
        matching: find.byType(Switch),
      ));
      await tester.pumpAndSettle();

      // Invalid timer duration <= 0
      final fieldsWithTimer = find.descendant(
        of: find.byType(AlertDialog),
        matching: find.byType(TextFormField),
      );
      await tester.enterText(fieldsWithTimer.at(2), '0');
      await tester.tap(find.text('Add'));
      await tester.pumpAndSettle();
      expect(find.text('Please enter a valid number of minutes'), findsOneWidget);

      // Fix timer duration and select emoji
      await tester.enterText(fieldsWithTimer.at(2), '30');
      await tester.tap(find.descendant(
        of: find.byType(AlertDialog),
        matching: find.text('📚'),
      ));
      await tester.pumpAndSettle();

      await tester.tap(find.text('Add'));
      await tester.pumpAndSettle();

      expect(repo.tasks.length, 2);
      expect(find.text('Read chapter'), findsOneWidget);
      expect(find.text('Timer: 30 min | +25 Coins'), findsOneWidget);

      // Delete first task
      await tester.tap(find.byIcon(Icons.delete_outline).first);
      await tester.pumpAndSettle();
      expect(repo.tasks.length, 1);
      expect(find.text('Instant chore'), findsNothing);

      repo.dispose();
    });

    testWidgets('Rewards tab Add Reward validation, creation, and deletion',
        (tester) async {
      final repo = TimeBankRepository(
        httpClient: MockClient((_) async => http.Response('{}', 200)),
      );

      await tester.pumpWidget(
        ChangeNotifierProvider<TimeBankRepository>.value(
          value: repo,
          child: MaterialApp(
            home: TimeBankTasksScreen(device: testDevice),
          ),
        ),
      );
      await tester.pumpAndSettle();

      // Switch to Rewards tab
      await tester.tap(find.text('Rewards 🎁'));
      await tester.pumpAndSettle();
      expect(find.text('Add reward'), findsOneWidget);

      // Open Add Reward dialog via empty-state button
      await tester.tap(find.text('Add reward'));
      await tester.pumpAndSettle();

      // Validation for empty title and invalid cost
      await tester.tap(find.text('Add'));
      await tester.pumpAndSettle();
      expect(find.text('Please enter a title'), findsOneWidget);
      expect(find.text('Please enter a valid number'), findsOneWidget);

      final fields = find.descendant(
        of: find.byType(AlertDialog),
        matching: find.byType(TextFormField),
      );
      await tester.enterText(fields.at(0), 'Ice Cream');
      await tester.enterText(fields.at(1), '-5');
      await tester.tap(find.text('Add'));
      await tester.pumpAndSettle();
      expect(find.text('Please enter a valid number'), findsOneWidget);

      // Valid input + emoji selection
      await tester.enterText(fields.at(1), '45');
      await tester.tap(find.descendant(
        of: find.byType(AlertDialog),
        matching: find.text('🎮'),
      ));
      await tester.pumpAndSettle();

      await tester.tap(find.text('Add'));
      await tester.pumpAndSettle();

      expect(repo.rewards.length, 1);
      expect(repo.rewards.first.emoji, '🎮');
      expect(find.text('Ice Cream'), findsOneWidget);
      expect(find.text('Cost: 45 Coins ⏳'), findsOneWidget);

      // Delete reward
      await tester.tap(find.byIcon(Icons.delete_outline));
      await tester.pumpAndSettle();
      expect(repo.rewards, isEmpty);
      expect(find.text('Add reward'), findsOneWidget);

      repo.dispose();
    });
  });

  group('TimeBankActivityScreen Widget Coverage', () {
    testWidgets('segmented filter chips filter today, week, month, and older transactions and show empty state',
        (tester) async {
      final now = DateTime.now();
      final todayTx = TransactionModel(
        id: 'tx-today',
        timestamp: now.subtract(const Duration(minutes: 5)),
        type: 'MANUAL_AWARD',
        amount: 15,
        description: 'Today Reading',
        emoji: '📚',
        date: 'today',
      );
      final todayActivationTx = TransactionModel(
        id: 'tx-today-act',
        timestamp: now.subtract(const Duration(minutes: 2)),
        type: 'COIN_ACTIVATION',
        amount: -5,
        description: 'Activated 5 coins',
        emoji: '⚡',
        date: 'today',
      );
      final weekTx = TransactionModel(
        id: 'tx-week',
        timestamp: now.subtract(const Duration(days: 3)),
        type: 'MANUAL_DEDUCT',
        amount: -10,
        description: 'Week Chore Missed',
        emoji: '⚠️',
        date: 'week',
      );
      final olderTx = TransactionModel(
        id: 'tx-old',
        timestamp: now.subtract(const Duration(days: 45)),
        type: 'MANUAL_AWARD',
        amount: 20,
        description: 'Ancient Bonus',
        emoji: '🌟',
        date: 'old',
      );
      final sameMonthOldTx = now.day > 10
          ? TransactionModel(
              id: 'tx-month',
              timestamp: DateTime(now.year, now.month, 1, 12, 0),
              type: 'MANUAL_AWARD',
              amount: 25,
              description: 'Month Start Bonus',
              emoji: '💡',
              date: 'month',
            )
          : null;

      final mockClient = MockClient((_) async => http.Response(
            jsonEncode({
              'balance': 30,
              'todayDeltaMinutes': 5,
              'transactions': [
                todayActivationTx.toJson(),
                todayTx.toJson(),
                weekTx.toJson(),
                if (sameMonthOldTx != null) sameMonthOldTx.toJson(),
                olderTx.toJson(),
              ],
            }),
            200,
            headers: {'content-type': 'application/json; charset=utf-8'},
          ));
      final repo = TimeBankRepository(httpClient: mockClient);
      await repo.fetchState(testDevice.fcmToken, localIpAddress: testDevice.localIpAddress);

      await tester.pumpWidget(
        ChangeNotifierProvider<TimeBankRepository>.value(
          value: repo,
          child: MaterialApp(
            home: TimeBankActivityScreen(device: testDevice),
          ),
        ),
      );
      await tester.pumpAndSettle();

      // Default: Today filter
      expect(find.text('Today Reading'), findsOneWidget);
      expect(find.text('Activated 5 coins'), findsOneWidget);
      expect(find.text('Activated for today'), findsOneWidget);
      expect(find.text('Week Chore Missed'), findsNothing);
      expect(find.text('Ancient Bonus'), findsNothing);
      expect(find.text('+15m ⏳'), findsOneWidget);
      expect(find.text('-5m ⏳'), findsOneWidget);

      // Tap Week filter
      await tester.tap(find.text('Week'));
      await tester.pumpAndSettle();
      expect(find.text('Today Reading'), findsOneWidget);
      expect(find.text('Week Chore Missed'), findsOneWidget);
      expect(find.text('Ancient Bonus'), findsNothing);
      expect(find.text('-15m ⏳'), findsOneWidget);

      // Tap Month filter
      await tester.tap(find.text('Month'));
      await tester.pumpAndSettle();
      expect(find.text('Today Reading'), findsOneWidget);
      if (sameMonthOldTx != null) {
        await tester.scrollUntilVisible(
          find.text('Month Start Bonus'),
          200,
          scrollable: find.byType(Scrollable).last,
        );
        expect(find.text('Month Start Bonus'), findsOneWidget);
      }
      expect(find.text('Ancient Bonus'), findsNothing);

      // Empty state when no transactions match
      repo.unsubscribe();
      await tester.pump();
      await tester.tap(find.text('Today'));
      await tester.pumpAndSettle();
      expect(find.text('No activities in this period.'), findsOneWidget);

      repo.dispose();
    });
  });

  group('TimeBankScreen Widget Coverage', () {
    testWidgets('AppBar refresh, navigation to Settings/Tasks/Activity, pending claims fulfillment, disabled/hidden badges, and empty transactions',
        (tester) async {
      var fetchCount = 0;
      final mockClient = MockClient((req) async {
        if (req.url.path == '/time_bank/state') {
          fetchCount++;
          return http.Response(
            jsonEncode({
              'isEnabled': false,
              'isChildVisible': false,
              'balance': 60,
              'todayDeltaMinutes': 0,
              'transactions': [],
              'claims': [
                {
                  'id': 'claim-pending-1',
                  'rewardId': 'rew-1',
                  'title': 'Extra Movie',
                  'emoji': '🍿',
                  'cost': 30,
                  'status': 'PENDING',
                  'claimedAt': DateTime.now().millisecondsSinceEpoch,
                },
              ],
            }),
            200,
            headers: {'content-type': 'application/json; charset=utf-8'},
          );
        }
        return http.Response('OK', 200);
      });

      final repo = TimeBankRepository(httpClient: mockClient);

      await tester.pumpWidget(
        MultiProvider(
          providers: [
            ChangeNotifierProvider<TimeBankRepository>.value(value: repo),
            ChangeNotifierProvider<AppLimitsRepository>.value(
              value: AppLimitsRepository(httpClient: mockClient),
            ),
          ],
          child: MaterialApp(
            home: TimeBankScreen(device: testDevice),
          ),
        ),
      );
      await tester.pumpAndSettle();

      // Disabled / hidden badges and empty transactions shown
      expect(find.text('Deactivated'), findsOneWidget);
      expect(find.text('Hidden from child'), findsOneWidget);
      expect(find.text('No transactions today yet.'), findsOneWidget);
      expect(find.text('Extra Movie'), findsOneWidget);

      // AppBar refresh calls fetchState
      final beforeRefresh = fetchCount;
      await tester.tap(find.byIcon(Icons.refresh));
      await tester.pumpAndSettle();
      expect(fetchCount, greaterThan(beforeRefresh));

      // Fulfill pending claim
      await tester.ensureVisible(find.text('Done ✓'));
      await tester.tap(find.text('Done ✓'));
      await tester.pumpAndSettle();
      expect(find.text('Reward "Extra Movie" approved.'), findsOneWidget);
      expect(find.text('Extra Movie'), findsNothing);

      // Navigate to Settings screen
      await tester.tap(find.byIcon(Icons.settings));
      await tester.pumpAndSettle();
      expect(find.byType(TimeBankSettingsScreen), findsOneWidget);
      await tester.pageBack();
      await tester.pumpAndSettle();

      // Navigate to Tasks & Rewards screen
      await tester.tap(find.byKey(const ValueKey('btn_tasks_rewards')));
      await tester.pumpAndSettle();
      expect(find.byType(TimeBankTasksScreen), findsOneWidget);
      await tester.pageBack();
      await tester.pumpAndSettle();

      // Navigate to Activity History screen
      await tester.tap(find.text('History 📊'));
      await tester.pumpAndSettle();
      expect(find.byType(TimeBankActivityScreen), findsOneWidget);
      await tester.pageBack();
      await tester.pumpAndSettle();

      repo.dispose();
    });

    testWidgets('_AdjustTimeDialog validates 0, 1441, empty reason, supports emoji tap, cancel, and shows timeBankSyncFailed snackbar',
        (tester) async {
      final mockClient = MockClient((req) async {
        if (req.url.path == '/time_bank/state') {
          return http.Response(
            jsonEncode({
              'isEnabled': true,
              'isChildVisible': true,
              'balance': 20,
              'todayDeltaMinutes': 0,
              'transactions': [],
            }),
            200,
            headers: {'content-type': 'application/json; charset=utf-8'},
          );
        }
        if (req.url.path == '/time_bank/adjust') {
          return http.Response('Error', 500);
        }
        return http.Response('Not Found', 404);
      });

      final repo = TimeBankRepository(httpClient: mockClient);

      await tester.pumpWidget(
        MultiProvider(
          providers: [
            ChangeNotifierProvider<TimeBankRepository>.value(value: repo),
            ChangeNotifierProvider<AppLimitsRepository>.value(
              value: AppLimitsRepository(httpClient: mockClient),
            ),
          ],
          child: MaterialApp(
            home: TimeBankScreen(device: testDevice),
          ),
        ),
      );
      await tester.pumpAndSettle();

      // Open Add Time dialog and test Cancel
      await tester.tap(find.byKey(const ValueKey('btn_add_time_bonus')));
      await tester.pumpAndSettle();
      expect(find.byKey(const ValueKey('input_custom_minutes')), findsOneWidget);
      await tester.tap(find.text('Cancel'));
      await tester.pumpAndSettle();
      expect(find.byKey(const ValueKey('input_custom_minutes')), findsNothing);

      // Re-open Add Time dialog
      await tester.tap(find.byKey(const ValueKey('btn_add_time_bonus')));
      await tester.pumpAndSettle();

      // Validate 0 minutes & empty reason
      await tester.enterText(
        find.byKey(const ValueKey('input_custom_minutes')),
        '0',
      );
      await tester.tap(find.byKey(const ValueKey('btn_submit_time_adjust')));
      await tester.pumpAndSettle();
      expect(find.text('Enter 1 to 1440 minutes'), findsOneWidget);
      expect(find.text('Please enter a reason'), findsOneWidget);

      // Validate 1441 minutes
      await tester.enterText(
        find.byKey(const ValueKey('input_custom_minutes')),
        '1441',
      );
      await tester.tap(find.byKey(const ValueKey('btn_submit_time_adjust')));
      await tester.pumpAndSettle();
      expect(find.text('Enter 1 to 1440 minutes'), findsOneWidget);

      // Enter valid minutes, reason, and tap emoji
      await tester.enterText(
        find.byKey(const ValueKey('input_custom_minutes')),
        '25',
      );
      await tester.enterText(
        find.byKey(const ValueKey('input_adjust_reason')),
        'Extra reading',
      );
      final emojiFinder = find.descendant(
        of: find.byType(AlertDialog),
        matching: find.text('🏃'),
      );
      await tester.ensureVisible(emojiFinder);
      await tester.tap(emojiFinder);
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('btn_submit_time_adjust')));
      await tester.pumpAndSettle();

      expect(repo.transactions, isEmpty);
      expect(repo.balance, 20);
      expect(
        find.text('Device unreachable. Changes were not saved.'),
        findsOneWidget,
      );

      repo.dispose();
    });
  });
}
