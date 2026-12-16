import 'dart:async';
import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:provider/provider.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:parent_app/alarm_clock/alarm_clock_config.dart';
import 'package:parent_app/alarm_clock/alarm_clock_repository.dart';
import 'package:parent_app/alarm_clock/alarm_clock_screen.dart';
import 'package:parent_app/app_limits/app_limits_model.dart';
import 'package:parent_app/app_limits/app_limits_repository.dart';
import 'package:parent_app/app_limits/app_limits_screen.dart';
import 'package:parent_app/bedtime/bedtime_repository.dart';
import 'package:parent_app/bedtime/bedtime_schedule.dart';
import 'package:parent_app/bedtime/bedtime_schedule_screen.dart';
import 'package:parent_app/l10n/app_strings.dart';
import 'package:parent_app/pairing/device_rediscovery_coordinator.dart';
import 'package:parent_app/pairing/lan_discovery_service.dart';
import 'package:parent_app/pairing/pairing_repository.dart';

class _FakeDiscovery extends LanDiscoveryService {
  final String? resultIp;
  int calls = 0;

  _FakeDiscovery(this.resultIp);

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
    calls++;
    return resultIp;
  }
}

class _FakePairingRepo extends PairingRepository {
  List<PairedDevice> devices;
  _FakePairingRepo(this.devices);

  @override
  Future<List<PairedDevice>> loadAllPairedDevices() async => List.of(devices);

  @override
  Future<List<PairedDevice>> loadPairedDevices() async => List.of(devices);

  @override
  Future<void> updateDeviceIp(String newIp, {String? deviceId, int? port}) async {
    devices = devices
        .map((d) => (deviceId == null || d.id == deviceId || d.token == deviceId)
            ? d.copyWith(localIpAddress: newIp, port: port ?? d.port)
            : d)
        .toList();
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

  final testDevice = PairedDevice(
    id: 'dev-lba-1',
    name: 'Test Tablet',
    token: 'tok-lba-1',
    localIpAddress: '192.168.1.90',
    lastSeen: DateTime(2026, 12, 1, 9, 0),
  );

  group('AppLimitsRepository Coverage', () {
    test('fetchInstalledApps handles label vs appName, 401/500/timeout, and rediscovery',
        () async {
      var mode = 'happy';
      final client = MockClient((req) async {
        if (req.url.path == '/installed_apps') {
          if (req.url.host == '192.168.1.90' && mode == 'rediscover') {
            throw Exception('Host unreachable');
          }
          if (mode == '401') return http.Response('Unauthorized', 401);
          if (mode == '500') return http.Response('Error', 500);
          if (mode == 'timeout') throw TimeoutException('timeout');
          return http.Response(
            jsonEncode({
              'installedApps': [
                {'packageName': 'com.example.one', 'label': 'App One'},
                {'packageName': 'com.example.two', 'appName': 'App Two'},
              ],
            }),
            200,
          );
        }
        return http.Response('OK', 200);
      });

      final pairingRepo = _FakePairingRepo([testDevice]);
      final discovery = _FakeDiscovery('192.168.178.55');
      final coordinator = DeviceRediscoveryCoordinator(
        discoveryService: discovery,
        pairingRepository: pairingRepo,
      );

      final repo = AppLimitsRepository(
        httpClient: client,
        rediscoveryCoordinator: coordinator,
        pairingRepository: pairingRepo,
      )..setDiscoveryDependencies(deviceId: testDevice.id);

      // Happy path (label vs appName)
      expect(
        await repo.fetchInstalledApps(testDevice.fcmToken, localIpAddress: testDevice.localIpAddress),
        isTrue,
      );
      expect(repo.state.installedApps.length, 2);
      expect(repo.state.installedApps[0].appName, 'App One');
      expect(repo.state.installedApps[1].appName, 'App Two');

      for (final errMode in ['401', '500', 'timeout']) {
        mode = errMode;
        expect(
          await repo.fetchInstalledApps(testDevice.fcmToken, localIpAddress: testDevice.localIpAddress),
          isFalse,
        );
      }

      // Rediscovery on connection failure
      mode = 'rediscover';
      expect(
        await repo.fetchInstalledApps(testDevice.fcmToken, localIpAddress: testDevice.localIpAddress),
        isFalse,
      );
      await Future<void>.delayed(const Duration(milliseconds: 30));
      expect(discovery.calls, 1);
      expect(repo.localIpAddress, '192.168.178.55');

      // Retry succeeds against discovered IP
      expect(
        await repo.fetchInstalledApps(testDevice.fcmToken, localIpAddress: testDevice.localIpAddress),
        isTrue,
      );

      repo.dispose();
    });

    test('fetchRules handles appUsages map, missing rules key, 401/500, and malformed JSON',
        () async {
      var mode = 'appUsages';
      final client = MockClient((req) async {
        if (req.url.path == '/get_app_rules') {
          if (mode == '401') return http.Response('Unauthorized', 401);
          if (mode == '500') return http.Response('Server Error', 500);
          if (mode == 'malformed') return http.Response('{bad', 200);
          if (mode == 'missing_rules') {
            return http.Response(
              jsonEncode({
                'appUsages': {'com.roblox.client': '12'},
                'globalTimeBankDeltaMinutes': 15,
              }),
              200,
            );
          }
          return http.Response(
            jsonEncode({
              'rules': {
                'blacklistedPackages': ['com.tiktok.app'],
                'categories': [
                  {
                    'id': 'cat-1',
                    'name': 'Games',
                    'packageNames': ['com.roblox.client'],
                    'dailyLimitMinutes': 60,
                  },
                ],
              },
              'bonusMinutes': {'cat-1': 10},
              'categoryUsageSeconds': {'cat-1': 180},
              'appUsages': {'com.roblox.client': 7},
            }),
            200,
          );
        }
        return http.Response('OK', 200);
      });

      final repo = AppLimitsRepository(httpClient: client);
      expect(
        await repo.fetchRules(testDevice.fcmToken, localIpAddress: testDevice.localIpAddress),
        isTrue,
      );
      expect(repo.state.blacklistedPackages, ['com.tiktok.app']);
      expect(repo.state.appUsages['com.roblox.client'], 7);
      expect(repo.state.categories.first.bonusMinutes, 10);
      expect(repo.state.categories.first.usedMinutes, 3);

      mode = 'missing_rules';
      expect(
        await repo.fetchRules(testDevice.fcmToken, localIpAddress: testDevice.localIpAddress),
        isTrue,
      );
      expect(repo.state.appUsages['com.roblox.client'], 12);
      expect(repo.globalTimeBankDeltaMinutes, 15);
      // Preserves existing blacklist & categories when rules key missing
      expect(repo.state.blacklistedPackages, ['com.tiktok.app']);

      for (final errMode in ['401', '500', 'malformed']) {
        mode = errMode;
        expect(
          await repo.fetchRules(testDevice.fcmToken, localIpAddress: testDevice.localIpAddress),
          isFalse,
        );
      }
      repo.dispose();
    });

    test('saveRules, adjustBonusMinutes, toggleBlacklist, saveCategory, and deleteCategory roll back state and cache on 401/500/timeout',
        () async {
      SharedPreferences.setMockInitialValues({});
      var bonusStatus = 500;
      var toggleStatus = 500;
      var setRulesStatus = 200;
      var throwTimeout = false;
      final pathsCalled = <String>[];

      final client = MockClient((req) async {
        pathsCalled.add(req.url.path);
        if (throwTimeout) throw TimeoutException('timeout');
        if (req.url.path == '/add_bonus_minutes') {
          return http.Response('err', bonusStatus);
        }
        if (req.url.path == '/toggle_block_app') {
          return http.Response('err', toggleStatus);
        }
        if (req.url.path == '/set_app_rules') {
          return http.Response('resp', setRulesStatus);
        }
        return http.Response('OK', 200);
      });

      final repo = AppLimitsRepository(httpClient: client);

      // delta == 0 short-circuits
      expect(await repo.adjustBonusMinutes(testDevice.fcmToken, 'cat-games', 0), isFalse);

      // /add_bonus_minutes fails (500) -> falls back to saveRules (/set_app_rules returns 200)
      final fallbackOk = await repo.adjustBonusMinutes(
        testDevice.fcmToken,
        'cat-games',
        15,
        localIpAddress: testDevice.localIpAddress,
      );
      expect(fallbackOk, isTrue);
      expect(pathsCalled, ['/add_bonus_minutes', '/set_app_rules']);
      expect(
        repo.state.categories.firstWhere((c) => c.id == 'cat-games').bonusMinutes,
        15,
      );

      // 401 and 500 on saveRules
      setRulesStatus = 401;
      expect(
        await repo.saveRules(testDevice.fcmToken, localIpAddress: testDevice.localIpAddress),
        isFalse,
      );
      setRulesStatus = 500;
      expect(
        await repo.saveRules(testDevice.fcmToken, localIpAddress: testDevice.localIpAddress),
        isFalse,
      );

      // Failing adjustBonusMinutes (500 on both endpoints) rolls back bonusMinutes and cache
      expect(
        await repo.adjustBonusMinutes(
          testDevice.fcmToken,
          'cat-games',
          20,
          localIpAddress: testDevice.localIpAddress,
        ),
        isFalse,
      );
      expect(
        repo.state.categories.firstWhere((c) => c.id == 'cat-games').bonusMinutes,
        15,
      );

      // Failing toggleBlacklist (500 on both endpoints) rolls back blacklist and cache
      expect(
        await repo.toggleBlacklist(
          testDevice.fcmToken,
          'com.roblox.client',
          true,
          localIpAddress: testDevice.localIpAddress,
        ),
        isFalse,
      );
      expect(repo.state.isBlacklisted('com.roblox.client'), isFalse);

      // Failing saveCategory and deleteCategory roll back categories and cache
      const failedCat = AppCategoryRule(
        id: 'cat-failed',
        name: 'Failed Cat',
        packageNames: ['com.example.fail'],
        dailyLimitMinutes: 30,
      );
      expect(
        await repo.saveCategory(
          testDevice.fcmToken,
          failedCat,
          localIpAddress: testDevice.localIpAddress,
        ),
        isFalse,
      );
      expect(repo.state.categories.any((c) => c.id == 'cat-failed'), isFalse);

      expect(
        await repo.deleteCategory(
          testDevice.fcmToken,
          'cat-games',
          localIpAddress: testDevice.localIpAddress,
        ),
        isFalse,
      );
      expect(repo.state.categories.any((c) => c.id == 'cat-games'), isTrue);

      // Timeout on both adjustBonusMinutes & saveRules fallback rolls back
      throwTimeout = true;
      expect(
        await repo.adjustBonusMinutes(
          testDevice.fcmToken,
          'cat-games',
          15,
          localIpAddress: testDevice.localIpAddress,
        ),
        isFalse,
      );
      expect(
        repo.state.categories.firstWhere((c) => c.id == 'cat-games').bonusMinutes,
        15,
      );

      final prefs = await SharedPreferences.getInstance();
      final cachedBlacklist =
          prefs.getStringList(AppLimitsRepository.blacklistKey(testDevice.fcmToken));
      expect(cachedBlacklist, isNot(contains('com.roblox.client')));
      final cachedCatsRaw =
          prefs.getString(AppLimitsRepository.categoriesKey(testDevice.fcmToken));
      final cachedCats = (jsonDecode(cachedCatsRaw!) as List).cast<Map<String, dynamic>>();
      final cachedGames = cachedCats.firstWhere((c) => c['id'] == 'cat-games');
      expect(cachedGames['bonusMinutes'], 15);

      repo.dispose();
      repo.notifyListeners();
    });
  });

  group('AppLimitsScreen Widget Coverage', () {
    testWidgets(
        'Tab 1 empty state addAppToBlacklist, _SearchableAppChecklistModal search & toggle, available apps search + clear, and Cloud Sync badge when IP is null',
        (tester) async {
      final client = MockClient((req) async {
        if (req.url.path == '/get_app_rules') {
          return http.Response(
            jsonEncode({
              'rules': {'blacklistedPackages': [], 'categories': []},
            }),
            200,
          );
        }
        if (req.url.path == '/installed_apps') {
          return http.Response(
            jsonEncode({
              'installedApps': [
                {'packageName': 'com.roblox.client', 'label': 'Roblox'},
                {'packageName': 'com.netflix.ninja', 'label': 'Netflix'},
              ],
            }),
            200,
          );
        }
        if (req.url.path == '/app_history') {
          return http.Response(jsonEncode({'history': []}), 200);
        }
        if (req.url.path == '/toggle_block_app') {
          return http.Response(
            jsonEncode({
              'blacklistedPackages': ['com.roblox.client'],
            }),
            200,
          );
        }
        return http.Response('OK', 200);
      });

      final repo = AppLimitsRepository(httpClient: client);
      repo.state = const AppLimitsState(
        installedApps: [
          InstalledAppInfo(packageName: 'com.roblox.client', appName: 'Roblox'),
          InstalledAppInfo(packageName: 'com.netflix.ninja', appName: 'Netflix'),
        ],
        blacklistedPackages: [],
        categories: [],
      );

      final noIpDevice = PairedDevice(
        id: 'dev-no-ip',
        name: 'No IP Tab',
        token: 'tok-no-ip',
        localIpAddress: null,
        lastSeen: DateTime(2026, 12, 1),
      );

      await tester.pumpWidget(
        ChangeNotifierProvider<AppLimitsRepository>.value(
          value: repo,
          child: MaterialApp(
            home: AppLimitsScreen(device: noIpDevice),
          ),
        ),
      );
      await tester.pumpAndSettle();

      // Cloud Sync badge shown when IP is null
      expect(find.text('Cloud Sync'), findsOneWidget);

      // Tab 1 available apps search & clear
      final searchField = find.byKey(const ValueKey('input_search_available_apps'));
      await tester.ensureVisible(searchField);
      await tester.enterText(searchField, 'Netflix');
      await tester.pumpAndSettle();
      expect(
        find.descendant(
          of: find.byType(ListView),
          matching: find.text('Netflix'),
        ),
        findsOneWidget,
      );
      expect(find.text('Roblox'), findsNothing);

      // Clear search via suffix icon
      await tester.tap(find.byIcon(Icons.clear));
      await tester.pumpAndSettle();
      expect(find.text('Roblox'), findsOneWidget);

      // Tap Tab 1 empty-state 'Add app to block list' button -> opens _SearchableAppChecklistModal
      final addBtn = find.text('Add app to block list');
      await tester.ensureVisible(addBtn);
      await tester.tap(addBtn);
      await tester.pumpAndSettle();

      // Search inside _SearchableAppChecklistModal
      final modalSearch = find.descendant(
        of: find.byType(BottomSheet),
        matching: find.byType(TextField),
      );
      await tester.enterText(modalSearch, 'Roblox');
      await tester.pumpAndSettle();
      expect(
        find.byKey(const ValueKey('checklist_item_com.roblox.client')),
        findsOneWidget,
      );
      expect(
        find.byKey(const ValueKey('checklist_item_com.netflix.ninja')),
        findsNothing,
      );

      // Toggle checkbox in modal
      await tester.tap(find.byKey(const ValueKey('checklist_item_com.roblox.client')));
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const ValueKey('btn_modal_done')));
      await tester.pumpAndSettle();

      expect(repo.state.blacklistedPackages, contains('com.roblox.client'));
      repo.dispose();
    });

    testWidgets(
        'Tab 1 blacklist toggle failure reverts _SearchableAppChecklistModal checkbox and shows blacklistSyncFailed snackbar',
        (tester) async {
      SharedPreferences.setMockInitialValues({});
      final client = MockClient((req) async {
        if (req.url.path == '/get_app_rules') {
          return http.Response(
            jsonEncode({
              'rules': {'blacklistedPackages': [], 'categories': []},
            }),
            200,
          );
        }
        if (req.url.path == '/installed_apps') {
          return http.Response(
            jsonEncode({
              'installedApps': [
                {'packageName': 'com.roblox.client', 'label': 'Roblox'},
              ],
            }),
            200,
          );
        }
        if (req.url.path == '/app_history') {
          return http.Response(jsonEncode({'history': []}), 200);
        }
        if (req.url.path == '/toggle_block_app' ||
            req.url.path == '/set_app_rules') {
          return http.Response('Server Error', 500);
        }
        return http.Response('OK', 200);
      });

      final repo = AppLimitsRepository(httpClient: client);
      repo.state = const AppLimitsState(
        installedApps: [
          InstalledAppInfo(packageName: 'com.roblox.client', appName: 'Roblox'),
        ],
        blacklistedPackages: [],
        categories: [],
      );

      await tester.pumpWidget(
        ChangeNotifierProvider<AppLimitsRepository>.value(
          value: repo,
          child: MaterialApp(
            home: AppLimitsScreen(device: testDevice),
          ),
        ),
      );
      await tester.pumpAndSettle();

      final addBtn = find.text('Add app to block list');
      await tester.ensureVisible(addBtn);
      await tester.tap(addBtn);
      await tester.pumpAndSettle();

      final checkboxFinder =
          find.byKey(const ValueKey('checklist_item_com.roblox.client'));
      expect(tester.widget<CheckboxListTile>(checkboxFinder).value, isFalse);

      await tester.tap(checkboxFinder);
      await tester.pumpAndSettle();

      // Checkbox reverted and repository rolled back
      expect(tester.widget<CheckboxListTile>(checkboxFinder).value, isFalse);
      expect(repo.state.blacklistedPackages, isEmpty);
      expect(
        find.text('Device unreachable. App lock setting was not changed.'),
        findsOneWidget,
      );

      await tester.tap(find.byKey(const ValueKey('btn_modal_done')));
      await tester.pumpAndSettle();
      repo.dispose();
    });

    testWidgets(
        'Tab 2 edit existing category preserving bonus/used minutes, modal search/validation/cancel, btn_bonus_30, and failure snackbars',
        (tester) async {
      var shouldFailWrites = false;
      final client = MockClient((req) async {
        if (req.url.path == '/get_app_rules') {
          return http.Response(
            jsonEncode({
              'rules': {
                'blacklistedPackages': ['com.netflix.ninja'],
                'categories': [
                  {
                    'id': 'cat-g',
                    'name': 'Games',
                    'packageNames': ['com.roblox.client'],
                    'dailyLimitMinutes': 60,
                    'usedMinutes': 20,
                    'bonusMinutes': 15,
                  },
                ],
              },
              'bonusMinutes': {'cat-g': 15},
              'categoryUsageSeconds': {'cat-g': 1200},
            }),
            200,
          );
        }
        if (req.url.path == '/installed_apps') {
          return http.Response(
            jsonEncode({
              'installedApps': [
                {'packageName': 'com.roblox.client', 'label': 'Roblox'},
                {'packageName': 'com.mojang.minecraftpe', 'label': 'Minecraft'},
              ],
            }),
            200,
          );
        }
        if (req.url.path == '/app_history') {
          return http.Response(jsonEncode({'history': []}), 200);
        }
        if (shouldFailWrites) {
          return http.Response('Error', 500);
        }
        return http.Response(jsonEncode({'status': 'ok'}), 200);
      });

      final repo = AppLimitsRepository(httpClient: client);

      await tester.pumpWidget(
        ChangeNotifierProvider<AppLimitsRepository>.value(
          value: repo,
          child: MaterialApp(
            home: AppLimitsScreen(device: testDevice),
          ),
        ),
      );
      await tester.pumpAndSettle();

      // Test failed blacklist toggle snackbar on Tab 1
      shouldFailWrites = true;
      await tester.tap(find.byKey(const ValueKey('btn_unblock_com.netflix.ninja')));
      await tester.pumpAndSettle();
      expect(find.byType(SnackBar), findsOneWidget);
      ScaffoldMessenger.of(tester.element(find.byType(Scaffold))).clearSnackBars();
      await tester.pumpAndSettle();

      // Switch to Tab 2 (Categories)
      await tester.tap(find.byKey(const ValueKey('tab_categories')));
      await tester.pumpAndSettle();

      // Tap btn_bonus_30_cat-g while writes fail -> bonusSyncFailed snackbar
      await tester.tap(find.byKey(const ValueKey('btn_bonus_30_cat-g')));
      await tester.pumpAndSettle();
      expect(find.text('Bonus could not be synchronized.'), findsOneWidget);
      ScaffoldMessenger.of(tester.element(find.byType(Scaffold))).clearSnackBars();
      await tester.pumpAndSettle();

      // Tap btn_new_category -> test empty name validation & cancel
      await tester.tap(find.byKey(const ValueKey('btn_new_category')));
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const ValueKey('btn_save_category')));
      await tester.pumpAndSettle();
      expect(find.text('Please enter a name'), findsOneWidget);
      await tester.tap(find.text('Cancel'));
      await tester.pumpAndSettle();

      // Edit existing category (cat-g has bonusMinutes=15+30=45, usedMinutes=20)
      shouldFailWrites = false;
      final beforeBonus = repo.state.categories.first.bonusMinutes;
      final beforeUsed = repo.state.categories.first.usedMinutes;
      await tester.tap(find.byKey(const ValueKey('btn_edit_category_cat-g')));
      await tester.pumpAndSettle();

      // Search inside _CategoryEditorModal
      final modalSearch = find.descendant(
        of: find.byType(BottomSheet),
        matching: find.byType(TextField),
      ).last;
      await tester.enterText(modalSearch, 'Minecraft');
      await tester.pumpAndSettle();
      expect(
        find.byKey(const ValueKey('cat_app_check_com.mojang.minecraftpe')),
        findsOneWidget,
      );
      expect(
        find.byKey(const ValueKey('cat_app_check_com.roblox.client')),
        findsNothing,
      );

      await tester.tap(find.byKey(const ValueKey('btn_save_category')));
      await tester.pumpAndSettle();

      expect(repo.state.categories.first.bonusMinutes, beforeBonus);
      expect(repo.state.categories.first.usedMinutes, beforeUsed);
      ScaffoldMessenger.of(tester.element(find.byType(Scaffold))).clearSnackBars();
      await tester.pumpAndSettle();

      // Failed category save snackbar
      shouldFailWrites = true;
      await tester.tap(find.byKey(const ValueKey('btn_edit_category_cat-g')));
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const ValueKey('btn_save_category')));
      await tester.pumpAndSettle();
      expect(find.text('Category could not be saved.'), findsOneWidget);
      ScaffoldMessenger.of(tester.element(find.byType(Scaffold))).clearSnackBars();
      await tester.pumpAndSettle();

      // Failed category delete snackbar
      await tester.tap(find.byKey(const ValueKey('btn_delete_category_cat-g')));
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const ValueKey('confirm_delete_category_button')));
      await tester.pumpAndSettle();
      expect(find.text('Category could not be deleted.'), findsOneWidget);

      repo.dispose();
    });

    testWidgets('Tab 3 btn_refresh_history and _formatTimestamp for today, yesterday, and older',
        (tester) async {
      final now = DateTime.now();
      final todayDt = DateTime(now.year, now.month, now.day, 10, 5);
      final yesterdayDt = todayDt.subtract(const Duration(days: 1));
      final olderDt = DateTime(2026, 1, 5, 14, 30);

      var historyFetchCount = 0;
      final client = MockClient((req) async {
        if (req.url.path == '/app_history') {
          historyFetchCount++;
          return http.Response(
            jsonEncode({
              'history': [
                {
                  'packageName': 'com.app.today',
                  'label': 'Today App',
                  'timestamp': todayDt.millisecondsSinceEpoch,
                },
                {
                  'packageName': 'com.app.yesterday',
                  'label': 'Yesterday App',
                  'timestamp': yesterdayDt.millisecondsSinceEpoch,
                },
                {
                  'packageName': 'com.app.older',
                  'label': 'Older App',
                  'timestamp': olderDt.millisecondsSinceEpoch,
                },
              ],
            }),
            200,
          );
        }
        return http.Response(
          jsonEncode({
            'rules': {'blacklistedPackages': [], 'categories': []},
            'installedApps': [],
          }),
          200,
        );
      });

      final repo = AppLimitsRepository(httpClient: client);

      await tester.pumpWidget(
        ChangeNotifierProvider<AppLimitsRepository>.value(
          value: repo,
          child: MaterialApp(
            home: AppLimitsScreen(device: testDevice),
          ),
        ),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('tab_app_history')));
      await tester.pumpAndSettle();

      expect(find.text('Today, 10:05'), findsOneWidget);
      expect(find.text('Yesterday, 10:05'), findsOneWidget);
      expect(find.text('05.01. 14:30'), findsOneWidget);

      final before = historyFetchCount;
      await tester.tap(find.byKey(const ValueKey('btn_refresh_history')));
      await tester.pumpAndSettle();
      expect(historyFetchCount, greaterThan(before));

      repo.dispose();
    });
  });

  group('BedtimeRepository & BedtimeScheduleScreen Coverage', () {
    test('BedtimeRepository rolls back saveSchedule state & cache on 401/500/timeout, handles fetchSchedule errors, toggleManualBlock server override, and corrupted cache',
        () async {
      SharedPreferences.setMockInitialValues({
        BedtimeRepository.cacheKey(testDevice.fcmToken): '{corrupted-json',
      });

      var mode = 'happy';
      final client = MockClient((req) async {
        if (req.url.path == '/get_schedule') {
          if (mode == '401') return http.Response('Unauthorized', 401);
          if (mode == 'malformed') return http.Response('{bad-json', 200);
          if (mode == 'timeout') throw TimeoutException('timeout');
          return http.Response(jsonEncode({'isEnabled': true}), 200);
        }
        if (req.url.path == '/set_schedule') {
          if (mode == '401') return http.Response('Unauthorized', 401);
          if (mode == '500') return http.Response('Server Error', 500);
          if (mode == 'timeout') throw TimeoutException('timeout');
          return http.Response('OK', 200);
        }
        if (req.url.path == '/toggle_wifi') {
          return http.Response(jsonEncode({'isCurrentlyBlocked': false}), 200);
        }
        return http.Response('OK', 200);
      });

      final repo = BedtimeRepository(httpClient: client);
      // Corrupted cache should not throw
      await repo.loadCache(testDevice.fcmToken);
      expect(repo.schedule.isEnabled, isFalse);

      // fetchSchedule error paths
      for (final errMode in ['401', 'malformed', 'timeout']) {
        mode = errMode;
        expect(
          await repo.fetchSchedule(testDevice.fcmToken, localIpAddress: testDevice.localIpAddress),
          isFalse,
        );
      }

      // Establish a saved baseline schedule
      mode = 'happy';
      const baseline = BedtimeSchedule(isEnabled: true, bedtimeHour: 20, bedtimeMinute: 30);
      expect(
        await repo.saveSchedule(
          testDevice.fcmToken,
          baseline,
          localIpAddress: testDevice.localIpAddress,
        ),
        isTrue,
      );

      // saveSchedule 401/500/timeout rolls back state and SharedPreferences cache
      for (final errMode in ['401', '500', 'timeout']) {
        mode = errMode;
        const target = BedtimeSchedule(isEnabled: false, bedtimeHour: 22, bedtimeMinute: 15);
        expect(
          await repo.saveSchedule(
            testDevice.fcmToken,
            target,
            localIpAddress: testDevice.localIpAddress,
          ),
          isFalse,
        );
        expect(repo.schedule.isEnabled, isTrue);
        expect(repo.schedule.bedtimeHour, 20);
        expect(repo.schedule.bedtimeMinute, 30);

        final prefs = await SharedPreferences.getInstance();
        final cached = jsonDecode(
          prefs.getString(BedtimeRepository.cacheKey(testDevice.fcmToken))!,
        ) as Map<String, dynamic>;
        expect(cached['isEnabled'], isTrue);
        expect(cached['bedtimeHour'], 20);
        expect(cached['bedtimeMinute'], 30);
      }

      // toggleManualBlock server override (requested true, server returns false)
      final toggled = await repo.toggleManualBlock(
        testDevice.fcmToken,
        true,
        localIpAddress: testDevice.localIpAddress,
      );
      expect(toggled, isTrue);
      expect(repo.schedule.isCurrentlyBlocked, isFalse);

      repo.dispose();
    });

    testWidgets(
        'BedtimeScheduleScreen weekday chips Mon-Sun, time picker apply/cancel, and scheduleSaveFailed & wifiUnblockedInstant snackbars',
        (tester) async {
      var failSetSchedule = false;
      final client = MockClient((req) async {
        if (req.url.path == '/get_schedule') {
          return http.Response(
            jsonEncode({
              'isEnabled': true,
              'isCurrentlyBlocked': true,
              'bedtimeHour': 21,
              'bedtimeMinute': 0,
              'wakeupHour': 7,
              'wakeupMinute': 0,
              'activeDays': [1, 2, 3, 4, 5],
            }),
            200,
          );
        }
        if (req.url.path == '/set_schedule') {
          if (failSetSchedule) return http.Response('Error', 500);
          return http.Response('OK', 200);
        }
        if (req.url.path == '/toggle_wifi') {
          return http.Response(jsonEncode({'isCurrentlyBlocked': false}), 200);
        }
        return http.Response('OK', 200);
      });

      final repo = BedtimeRepository(httpClient: client);

      await tester.pumpWidget(
        ChangeNotifierProvider<BedtimeRepository>.value(
          value: repo,
          child: MaterialApp(
            home: BedtimeScheduleScreen(device: testDevice),
          ),
        ),
      );
      await tester.pumpAndSettle();

      // Tap weekday chip 'Sa' (adds day 6) and 'Mo' (removes day 1)
      await tester.ensureVisible(find.text('Sa'));
      await tester.tap(find.text('Sa'));
      await tester.pumpAndSettle();
      expect(repo.schedule.activeDays, contains(6));

      await tester.ensureVisible(find.text('Mo'));
      await tester.tap(find.text('Mo'));
      await tester.pumpAndSettle();
      expect(repo.schedule.activeDays, isNot(contains(1)));

      // Clear snackbars
      ScaffoldMessenger.of(tester.element(find.byType(Scaffold))).clearSnackBars();
      await tester.pumpAndSettle();

      // Time picker on bedtimeOff -> cancel
      await tester.tap(find.text('Bedtime (Wi-Fi Off)'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Cancel'));
      await tester.pumpAndSettle();
      expect(repo.schedule.bedtimeHour, 21);

      // Time picker on wakeupOn -> apply with scheduleSaveFailed
      failSetSchedule = true;
      await tester.tap(find.text('Wake-up time (Wi-Fi On)'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Apply'));
      await tester.pumpAndSettle();
      expect(find.text('Schedule could not be saved'), findsOneWidget);

      ScaffoldMessenger.of(tester.element(find.byType(Scaffold))).clearSnackBars();
      await tester.pumpAndSettle();

      // Weekday toggle when failSetSchedule == true rolls back activeDays and shows snackbar
      await tester.ensureVisible(find.text('Fr'));
      await tester.tap(find.text('Fr'));
      await tester.pumpAndSettle();
      expect(repo.schedule.activeDays, contains(5));
      expect(find.text('Schedule could not be saved'), findsOneWidget);

      ScaffoldMessenger.of(tester.element(find.byType(Scaffold))).clearSnackBars();
      await tester.pumpAndSettle();

      // Manual unblock triggers wifiUnblockedInstant snackbar
      await tester.ensureVisible(find.text('Turn Wi-Fi ON now'));
      await tester.tap(find.text('Turn Wi-Fi ON now'));
      await tester.pumpAndSettle();
      expect(find.text('Wi-Fi unblocked'), findsOneWidget);

      repo.dispose();
    });
  });

  group('AlarmClockConfig, AlarmClockRepository & AlarmClockScreen Coverage', () {
    test('AlarmClockConfig.fromJson clamps out-of-range fields and filters invalid activeDays',
        () {
      final cfg = AlarmClockConfig.fromJson({
        'hour': 99,
        'minute': -5,
        'snoozeMinutes': 120,
        'activeDays': [0, 8, 'Mon', 1, 7, 2.5],
      });
      expect(cfg.hour, 23);
      expect(cfg.minute, 0);
      expect(cfg.snoozeMinutes, 60);
      expect(cfg.activeDays, [1, 7, 2]);

      final lowSnooze = AlarmClockConfig.fromJson({
        'hour': -10,
        'minute': 99,
        'snoozeMinutes': 0,
      });
      expect(lowSnooze.hour, 0);
      expect(lowSnooze.minute, 59);
      expect(lowSnooze.snoozeMinutes, 1);
      expect(lowSnooze.activeDays, [1, 2, 3, 4, 5]);
    });

    test('AlarmClockRepository handles _resolveHost emulator, setDiscoveryDependencies, 401/500/timeout/malformed JSON, and dispose',
        () async {
      final requestedHosts = <String>[];
      var mode = '401';

      final client = MockClient((req) async {
        requestedHosts.add(req.url.host);
        if (mode == '401') return http.Response('Unauthorized', 401);
        if (mode == '500') return http.Response('Server Error', 500);
        if (mode == 'malformed') return http.Response('{not-json', 200);
        if (mode == 'timeout') throw TimeoutException('timeout');
        return http.Response(jsonEncode({'isEnabled': true}), 200);
      });

      final coordinator = DeviceRediscoveryCoordinator(
        discoveryService: _FakeDiscovery('192.168.178.99'),
        pairingRepository: _FakePairingRepo([testDevice]),
      );
      final repo = AlarmClockRepository(httpClient: client);
      repo.setDiscoveryDependencies(
        rediscoveryCoordinator: coordinator,
        deviceId: 'emu-dev',
      );

      // _resolveHost('emulator') uses 10.0.2.2
      expect(await repo.fetchAlarm('emulator'), isFalse);
      expect(requestedHosts.last, '10.0.2.2');

      for (final errMode in ['401', '500', 'malformed', 'timeout']) {
        mode = errMode;
        expect(
          await repo.fetchAlarm(testDevice.fcmToken, localIpAddress: testDevice.localIpAddress),
          isFalse,
        );
        // Write endpoints treat 200+malformed JSON as best-effort success fallback
        final expectedWrite = errMode == 'malformed';
        expect(
          await repo.stopAlarm(testDevice.fcmToken, localIpAddress: testDevice.localIpAddress),
          expectedWrite,
        );
        expect(
          await repo.saveAlarm(
            testDevice.fcmToken,
            const AlarmClockConfig(isEnabled: true),
            localIpAddress: testDevice.localIpAddress,
          ),
          expectedWrite,
        );
        expect(
          await repo.toggleAlarm(
            testDevice.fcmToken,
            true,
            localIpAddress: testDevice.localIpAddress,
          ),
          expectedWrite,
        );
      }

      repo.dispose();
      repo.notifyListeners();
    });

    testWidgets(
        'AlarmClockScreen shows alarmSaveFailed, alarmStopFailed, supports pull-to-refresh, label focus/submit, and single-permission banners',
        (tester) async {
      var fetchCount = 0;
      var serverConfig = const AlarmClockConfig(
        isEnabled: true,
        isRinging: true,
        label: 'Initial',
        canScheduleExactAlarms: false,
        canUseFullScreenIntent: true,
      );

      final client = MockClient((req) async {
        if (req.url.path == '/get_alarm') {
          fetchCount++;
          return http.Response(jsonEncode(serverConfig.toJson()), 200);
        }
        return http.Response('Error', 500);
      });

      final repo = AlarmClockRepository(httpClient: client);

      await tester.pumpWidget(
        ChangeNotifierProvider<AlarmClockRepository>.value(
          value: repo,
          child: MaterialApp(
            home: AlarmClockScreen(device: testDevice),
          ),
        ),
      );
      await tester.pumpAndSettle();

      // Only canScheduleExactAlarms == false
      expect(find.byKey(const Key('alarm_permission_warning_card')), findsOneWidget);
      expect(
        find.text(AppStrings.getStrings('en').alarmExactPermissionMissingDesc),
        findsOneWidget,
      );
      expect(
        find.text(AppStrings.getStrings('en').alarmFullScreenPermissionMissingDesc),
        findsNothing,
      );

      // Failed stopAlarm -> alarmStopFailed snackbar
      await tester.tap(find.byKey(const ValueKey('stop_alarm_button')));
      await tester.pumpAndSettle();
      expect(find.text('Failed to stop alarm.'), findsOneWidget);
      ScaffoldMessenger.of(tester.element(find.byType(Scaffold))).clearSnackBars();
      await tester.pumpAndSettle();

      // Failed saveAlarm via label submit -> alarmSaveFailed snackbar
      final labelField = find.byKey(const ValueKey('alarm_label_field'));
      await tester.ensureVisible(labelField);
      await tester.tap(labelField);
      await tester.enterText(labelField, 'School Time');
      await tester.testTextInput.receiveAction(TextInputAction.done);
      await tester.pumpAndSettle();
      expect(find.text('Failed to save alarm settings.'), findsOneWidget);
      ScaffoldMessenger.of(tester.element(find.byType(Scaffold))).clearSnackBars();
      await tester.pumpAndSettle();

      // Scroll back to top card without overscrolling RefreshIndicator
      await tester.ensureVisible(find.byIcon(Icons.alarm_on_rounded));
      await tester.pumpAndSettle();

      // Pull-to-refresh calls fetchAlarm and switches to single full-screen missing banner
      serverConfig = const AlarmClockConfig(
        isEnabled: true,
        isRinging: false,
        label: 'Updated From Server',
        canScheduleExactAlarms: true,
        canUseFullScreenIntent: false,
      );
      final beforeFetch = fetchCount;
      await tester.fling(
        find.byType(SingleChildScrollView),
        const Offset(0, 300),
        1000,
      );
      await tester.pump();
      await tester.pump(const Duration(seconds: 1));
      await tester.pumpAndSettle();
      expect(fetchCount, greaterThan(beforeFetch));
      expect(find.byKey(const Key('alarm_permission_warning_card')), findsOneWidget);
      expect(
        find.text(AppStrings.getStrings('en').alarmExactPermissionMissingDesc),
        findsNothing,
      );
      expect(
        find.text(AppStrings.getStrings('en').alarmFullScreenPermissionMissingDesc),
        findsOneWidget,
      );

      repo.dispose();
    });
  });
}
