// ignore_for_file: subtype_of_sealed_class
import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:provider/provider.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:parent_app/app_limits/app_limits_model.dart';
import 'package:parent_app/app_limits/app_limits_repository.dart';
import 'package:parent_app/app_limits/app_limits_screen.dart';
import 'package:parent_app/pairing/pairing_repository.dart';
import 'package:parent_app/volume/volume_control_screen.dart';
import 'package:parent_app/volume/volume_repository.dart';
import 'package:parent_app/l10n/app_strings.dart';

void main() {
  setUp(() {
    SharedPreferences.setMockInitialValues({});
    AppStrings.manualLocale = const Locale('de');
  });

  tearDown(() {
    AppStrings.manualLocale = null;
  });

  final testDevice = PairedDevice(
    name: 'Kind-Tablet',
    fcmToken: 'test-token-123',
    lastSeen: DateTime(2026, 11, 4, 12, 0),
  );

  group('InstalledAppInfo Model Tests', () {
    test('Constructs, serializes and deserializes', () {
      const app = InstalledAppInfo(
        packageName: 'com.google.android.apps.chromecast.app',
        appName: 'Google Home',
        iconBase64: 'base64icon',
      );

      final json = app.toJson();
      expect(json['packageName'], 'com.google.android.apps.chromecast.app');
      expect(json['appName'], 'Google Home');
      expect(json['iconBase64'], 'base64icon');

      final reconstructed = InstalledAppInfo.fromJson(json);
      expect(reconstructed, equals(app));
      expect(reconstructed.toString(), contains('Google Home'));
    });

    test('copyWith works correctly', () {
      const app = InstalledAppInfo(
        packageName: 'com.roblox.client',
        appName: 'Roblox',
      );

      final updated = app.copyWith(appName: 'Roblox Kids');
      expect(updated.packageName, 'com.roblox.client');
      expect(updated.appName, 'Roblox Kids');
    });

    test('fromJson handles alternate key names (pkg, name)', () {
      final json = {
        'pkg': 'com.supercell.brawlstars',
        'name': 'Brawl Stars',
      };
      final app = InstalledAppInfo.fromJson(json);
      expect(app.packageName, 'com.supercell.brawlstars');
      expect(app.appName, 'Brawl Stars');
    });
  });

  group('AppCategoryRule Model Tests', () {
    test('Calculates remaining minutes, progress, and limit reached', () {
      const rule = AppCategoryRule(
        id: 'cat-1',
        name: 'Spiele',
        packageNames: ['com.roblox.client'],
        dailyLimitMinutes: 60,
        bonusMinutes: 15, // Total allowed: 75
        usedMinutes: 30, // Remaining: 45
      );

      expect(rule.totalAllowedMinutes, 75);
      expect(rule.remainingMinutes, 45);
      expect(rule.isLimitReached, isFalse);
      expect(rule.usageProgress, closeTo(30 / 75, 0.001));
      expect(rule.dailyLimitFormatted, '1 Std.');
      expect(rule.remainingFormatted, '45 Min.');
      expect(rule.totalAllowedFormatted, '1 Std. 15 Min.');
    });

    test('Handles limit reached and overconsumption clamp', () {
      const rule = AppCategoryRule(
        id: 'cat-2',
        name: 'Videos',
        dailyLimitMinutes: 45,
        bonusMinutes: 0,
        usedMinutes: 60,
      );

      expect(rule.totalAllowedMinutes, 45);
      expect(rule.remainingMinutes, 0);
      expect(rule.isLimitReached, isTrue);
      expect(rule.usageProgress, 1.0);
    });

    test('formatMinutes produces expected human-readable strings in DE and EN', () {
      expect(AppCategoryRule.formatMinutes(0), '0 Min.');
      expect(AppCategoryRule.formatMinutes(15), '15 Min.');
      expect(AppCategoryRule.formatMinutes(60), '1 Std.');
      expect(AppCategoryRule.formatMinutes(90), '1 Std. 30 Min.');
      expect(AppCategoryRule.formatMinutes(120), '2 Std.');

      const en = AppStringsEn();
      expect(AppCategoryRule.formatMinutes(0, strings: en), '0 min');
      expect(AppCategoryRule.formatMinutes(15, strings: en), '15 min');
      expect(AppCategoryRule.formatMinutes(60, strings: en), '1 hr');
      expect(AppCategoryRule.formatMinutes(95, strings: en), '1 hr 35 min');
    });

    test('toJson and fromJson round-trip', () {
      const rule = AppCategoryRule(
        id: 'cat-social',
        name: 'Social',
        packageNames: ['com.zhiliaoapp.musically'],
        dailyLimitMinutes: 30,
        bonusMinutes: 10,
        usedMinutes: 5,
        iconName: 'chat',
        colorHex: 0xFFEC4899,
      );

      final json = rule.toJson();
      final restored = AppCategoryRule.fromJson(json);
      expect(restored, equals(rule));
    });

    test('copyWith updates fields properly', () {
      const rule = AppCategoryRule(id: 'cat-1', name: 'Test', dailyLimitMinutes: 60);
      final updated = rule.copyWith(
        name: 'Updated',
        bonusMinutes: 15,
        perAppLimitsMinutes: const {'com.roblox.client': 20},
      );
      expect(updated.id, 'cat-1');
      expect(updated.name, 'Updated');
      expect(updated.bonusMinutes, 15);
      expect(updated.dailyLimitMinutes, 60);
      expect(updated.perAppLimitsMinutes, {'com.roblox.client': 20});
    });

    test('toJson and fromJson round-trip with perAppLimitsMinutes and negative bonusMinutes', () {
      const rule = AppCategoryRule(
        id: 'cat-games',
        name: 'Spiele',
        packageNames: ['com.roblox.client', 'com.mojang.minecraftpe'],
        dailyLimitMinutes: 60,
        bonusMinutes: -15,
        usedMinutes: 20,
        perAppLimitsMinutes: {'com.roblox.client': 15},
      );

      expect(rule.totalAllowedMinutes, 45);
      expect(rule.remainingMinutes, 25);

      final json = rule.toJson();
      expect(json['perAppLimitsMinutes'], {'com.roblox.client': 15});
      expect(json['bonusMinutes'], -15);

      final restored = AppCategoryRule.fromJson(json);
      expect(restored, equals(rule));
      expect(restored.perAppLimitsMinutes, {'com.roblox.client': 15});
      expect(restored.bonusMinutes, -15);
    });

    test('totalAllowedMinutes clamps at 0 when negative bonus exceeds dailyLimitMinutes', () {
      const rule = AppCategoryRule(
        id: 'cat-clamped',
        name: 'Games',
        dailyLimitMinutes: 30,
        bonusMinutes: -45,
        usedMinutes: 10,
      );

      expect(rule.totalAllowedMinutes, 0);
      expect(rule.remainingMinutes, 0);
    });

    test('Time window defaults, legacy JSON fallback, clamping, equality, and copyWith', () {
      const defaults = AppCategoryRule(id: 'cat-def', name: 'Default');
      expect(defaults.timeWindowEnabled, isFalse);
      expect(defaults.allowedStartHour, 15);
      expect(defaults.allowedStartMinute, 0);
      expect(defaults.allowedEndHour, 19);
      expect(defaults.allowedEndMinute, 0);
      expect(defaults.allowedTimeWindowFormatted, '15:00 – 19:00');

      // Legacy JSON without time window fields
      final legacy = AppCategoryRule.fromJson({
        'id': 'cat-leg',
        'name': 'Legacy',
        'dailyLimitMinutes': 45,
      });
      expect(legacy.timeWindowEnabled, isFalse);
      expect(legacy.allowedStartHour, 15);
      expect(legacy.allowedStartMinute, 0);
      expect(legacy.allowedEndHour, 19);
      expect(legacy.allowedEndMinute, 0);

      // Out-of-bounds clamping
      final clamped = AppCategoryRule.fromJson({
        'id': 'cat-clamp',
        'name': 'Clamped',
        'timeWindowEnabled': true,
        'allowedStartHour': -3,
        'allowedStartMinute': 75,
        'allowedEndHour': 30,
        'allowedEndMinute': -1,
      });
      expect(clamped.timeWindowEnabled, isTrue);
      expect(clamped.allowedStartHour, 0);
      expect(clamped.allowedStartMinute, 59);
      expect(clamped.allowedEndHour, 23);
      expect(clamped.allowedEndMinute, 0);
      expect(clamped.allowedTimeWindowFormatted, '00:59 – 23:00');

      // Round-trip & equality
      const configured = AppCategoryRule(
        id: 'cat-win',
        name: 'Spiele',
        timeWindowEnabled: true,
        allowedStartHour: 15,
        allowedStartMinute: 30,
        allowedEndHour: 19,
        allowedEndMinute: 45,
      );
      final json = configured.toJson();
      expect(json['timeWindowEnabled'], isTrue);
      expect(json['allowedStartHour'], 15);
      expect(json['allowedStartMinute'], 30);
      expect(json['allowedEndHour'], 19);
      expect(json['allowedEndMinute'], 45);

      final restored = AppCategoryRule.fromJson(json);
      expect(restored, equals(configured));
      expect(restored.hashCode, equals(configured.hashCode));

      final modified = configured.copyWith(allowedEndHour: 20);
      expect(modified == configured, isFalse);
      expect(modified.allowedTimeWindowFormatted, '15:30 – 20:45');
    });

    test('isWithinAllowedTimeWindow evaluates disabled, equal, same-day, and overnight half-open windows', () {
      const disabled = AppCategoryRule(
        id: 'c1',
        name: 'Disabled',
        timeWindowEnabled: false,
        allowedStartHour: 15,
        allowedEndHour: 19,
      );
      expect(disabled.isWithinAllowedTimeWindow(DateTime(2026, 5, 1, 3, 0)), isTrue);

      const equalBounds = AppCategoryRule(
        id: 'c2',
        name: 'Equal',
        timeWindowEnabled: true,
        allowedStartHour: 15,
        allowedStartMinute: 0,
        allowedEndHour: 15,
        allowedEndMinute: 0,
      );
      expect(equalBounds.isWithinAllowedTimeWindow(DateTime(2026, 5, 1, 10, 0)), isTrue);

      const sameDay = AppCategoryRule(
        id: 'c3',
        name: 'SameDay',
        timeWindowEnabled: true,
        allowedStartHour: 15,
        allowedStartMinute: 0,
        allowedEndHour: 19,
        allowedEndMinute: 0,
      );
      expect(sameDay.isWithinAllowedTimeWindow(DateTime(2026, 5, 1, 14, 59)), isFalse);
      expect(sameDay.isWithinAllowedTimeWindow(DateTime(2026, 5, 1, 15, 0)), isTrue);
      expect(sameDay.isWithinAllowedTimeWindow(DateTime(2026, 5, 1, 18, 59)), isTrue);
      expect(sameDay.isWithinAllowedTimeWindow(DateTime(2026, 5, 1, 19, 0)), isFalse);

      const overnight = AppCategoryRule(
        id: 'c4',
        name: 'Overnight',
        timeWindowEnabled: true,
        allowedStartHour: 18,
        allowedStartMinute: 0,
        allowedEndHour: 8,
        allowedEndMinute: 0,
      );
      expect(overnight.isWithinAllowedTimeWindow(DateTime(2026, 5, 1, 17, 59)), isFalse);
      expect(overnight.isWithinAllowedTimeWindow(DateTime(2026, 5, 1, 18, 0)), isTrue);
      expect(overnight.isWithinAllowedTimeWindow(DateTime(2026, 5, 1, 23, 30)), isTrue);
      expect(overnight.isWithinAllowedTimeWindow(DateTime(2026, 5, 2, 0, 0)), isTrue);
      expect(overnight.isWithinAllowedTimeWindow(DateTime(2026, 5, 2, 7, 59)), isTrue);
      expect(overnight.isWithinAllowedTimeWindow(DateTime(2026, 5, 2, 8, 0)), isFalse);
    });
  });

  group('AppLimitsState Model Tests', () {
    test('isBlacklisted, getCategoryForPackage, getAppName helpers', () {
      final state = AppLimitsState(
        blacklistedPackages: ['com.google.android.apps.chromecast.app'],
        categories: [
          const AppCategoryRule(
            id: 'c1',
            name: 'Spiele',
            packageNames: ['com.roblox.client'],
          ),
        ],
        installedApps: [
          const InstalledAppInfo(
            packageName: 'com.google.android.apps.chromecast.app',
            appName: 'Google Home',
          ),
          const InstalledAppInfo(
            packageName: 'com.roblox.client',
            appName: 'Roblox',
          ),
        ],
      );

      expect(state.isBlacklisted('com.google.android.apps.chromecast.app'), isTrue);
      expect(state.isBlacklisted('com.roblox.client'), isFalse);

      expect(state.getCategoryForPackage('com.roblox.client')?.name, 'Spiele');
      expect(state.getCategoryForPackage('com.unknown'), isNull);

      expect(state.getAppName('com.google.android.apps.chromecast.app'), 'Google Home');
      expect(state.getAppName('com.example.foobar'), 'Foobar');
    });

    test('toJson and fromJson round-trip', () {
      final now = DateTime(2026, 11, 4, 15, 0);
      final state = AppLimitsState(
        blacklistedPackages: ['com.test.app'],
        categories: [
          const AppCategoryRule(id: 'c1', name: 'Cat 1', packageNames: ['com.test.app']),
        ],
        installedApps: [
          const InstalledAppInfo(packageName: 'com.test.app', appName: 'Test App'),
        ],
        appUsages: {'com.test.app': 25},
        lastUpdated: now,
      );

      final json = state.toJson();
      final reconstructed = AppLimitsState.fromJson(json);
      expect(reconstructed.blacklistedPackages, equals(state.blacklistedPackages));
      expect(reconstructed.categories, equals(state.categories));
      expect(reconstructed.installedApps, equals(state.installedApps));
      expect(reconstructed.appUsages, equals(state.appUsages));
    });
  });

  group('AppLimitsRepository Direct LAN & Rule Tests', () {
    test('saveRules posts to http://localIpAddress:8085/set_app_rules with valid JSON', () async {
      bool endpointCalled = false;
      final mockClient = MockClient((request) async {
        if (request.url.toString() == 'http://192.168.1.150:8085/set_app_rules' &&
            request.method == 'POST') {
          endpointCalled = true;
          expect(request.headers['Content-Type'], 'application/json');
          final decoded = jsonDecode(request.body) as Map<String, dynamic>;
          expect(decoded['blacklistedPackages'], contains('com.google.android.apps.chromecast.app'));
          expect(decoded['categories'], isA<List>());
          return http.Response(jsonEncode({'status': 'success'}), 200);
        }
        return http.Response('Not Found', 404);
      });

      final repo = AppLimitsRepository(httpClient: mockClient);
      repo.state = repo.state.copyWith(
        blacklistedPackages: ['com.google.android.apps.chromecast.app'],
      );

      final success = await repo.saveRules(
        testDevice.fcmToken,
        localIpAddress: '192.168.1.150',
      );

      expect(success, isTrue);
      expect(endpointCalled, isTrue);
    });

    test('toggleBlacklist updates state and triggers saveRules', () async {
      int postCount = 0;
      final mockClient = MockClient((request) async {
        postCount++;
        return http.Response(jsonEncode({'status': 'ok'}), 200);
      });

      final repo = AppLimitsRepository(httpClient: mockClient);
      expect(repo.state.isBlacklisted('com.roblox.client'), isFalse);

      // Block Roblox
      await repo.toggleBlacklist(
        testDevice.fcmToken,
        'com.roblox.client',
        true,
        localIpAddress: '192.168.1.120',
      );
      expect(repo.state.isBlacklisted('com.roblox.client'), isTrue);
      expect(postCount, 1);

      // Unblock Roblox
      await repo.toggleBlacklist(
        testDevice.fcmToken,
        'com.roblox.client',
        false,
        localIpAddress: '192.168.1.120',
      );
      expect(repo.state.isBlacklisted('com.roblox.client'), isFalse);
      expect(postCount, 2);
    });

    test('toggleBlacklist uses atomic /toggle_block_app endpoint with query params, body and token, updating state from response', () async {
      http.Request? capturedRequest;
      final mockClient = MockClient((request) async {
        if (request.url.path == '/toggle_block_app') {
          capturedRequest = request;
          expect(request.method, 'POST');
          expect(request.headers['X-Buddy-Token'], testDevice.fcmToken);
          expect(request.headers['Content-Type'], contains('application/json'));
          expect(request.url.queryParameters['package'], 'com.roblox.client');
          expect(request.url.queryParameters['blocked'], 'true');
          final bodyJson = jsonDecode(request.body) as Map<String, dynamic>;
          expect(bodyJson['package'], 'com.roblox.client');
          expect(bodyJson['blocked'], true);

          return http.Response(
            jsonEncode({
              'status': 'success',
              'blacklistedPackages': [
                'com.google.android.apps.chromecast.app',
                'com.roblox.client',
              ],
            }),
            200,
          );
        }
        return http.Response('Not found', 404);
      });

      final repo = AppLimitsRepository(httpClient: mockClient);
      final result = await repo.toggleBlacklist(
        testDevice.fcmToken,
        'com.roblox.client',
        true,
        localIpAddress: '192.168.1.120',
      );

      expect(result, isTrue);
      expect(capturedRequest, isNotNull);
      expect(repo.state.blacklistedPackages, contains('com.roblox.client'));
      expect(repo.state.blacklistedPackages, contains('com.google.android.apps.chromecast.app'));
    });

    test('toggleBlacklist falls back to saveRules (/set_app_rules) if atomic endpoint returns 404', () async {
      final calledUrls = <String>[];
      final mockClient = MockClient((request) async {
        calledUrls.add(request.url.path);
        if (request.url.path == '/toggle_block_app') {
          return http.Response('Not Found', 404);
        }
        if (request.url.path == '/set_app_rules') {
          return http.Response(jsonEncode({'status': 'ok'}), 200);
        }
        return http.Response('Error', 500);
      });

      final repo = AppLimitsRepository(httpClient: mockClient);
      final result = await repo.toggleBlacklist(
        testDevice.fcmToken,
        'com.roblox.client',
        true,
        localIpAddress: '192.168.1.120',
      );

      expect(result, isTrue);
      expect(calledUrls, ['/toggle_block_app', '/set_app_rules']);
      expect(repo.state.isBlacklisted('com.roblox.client'), isTrue);
    });

    test('subscribeToDevice starts 4-second periodic timer and stopPolling cancels it', () async {
      final mockClient = MockClient((request) async {
        return http.Response(
          jsonEncode({
            'status': 'success',
            'rules': {'blacklistedPackages': [], 'categories': []},
          }),
          200,
        );
      });

      final repo = AppLimitsRepository(httpClient: mockClient);
      await repo.subscribeToDevice(testDevice.fcmToken, localIpAddress: '192.168.1.120');

      expect(repo.pollingTimer, isNotNull);
      expect(repo.pollingTimer!.isActive, isTrue);

      repo.stopPolling();
      expect(repo.pollingTimer, isNull);
    });

    test('grantBonusMinutes adds bonus and posts update', () async {
      final mockClient = MockClient((request) async {
        final decoded = jsonDecode(request.body) as Map<String, dynamic>;
        final categories = decoded['categories'] as List;
        final games = categories.firstWhere((c) => c['id'] == 'cat-games');
        expect(games['bonusMinutes'], 15);
        return http.Response(jsonEncode({'status': 'ok'}), 200);
      });

      final repo = AppLimitsRepository(httpClient: mockClient);
      final initialBonus = repo.state.categories
          .firstWhere((c) => c.id == 'cat-games')
          .bonusMinutes;
      expect(initialBonus, 0);

      final success = await repo.grantBonusMinutes(
        testDevice.fcmToken,
        'cat-games',
        15,
        localIpAddress: '192.168.1.120',
      );

      expect(success, isTrue);
      final updatedBonus = repo.state.categories
          .firstWhere((c) => c.id == 'cat-games')
          .bonusMinutes;
      expect(updatedBonus, 15);
    });

    test('saveCategory creates new or modifies existing category', () async {
      final mockClient = MockClient((request) async {
        return http.Response(jsonEncode({'status': 'ok'}), 200);
      });

      final repo = AppLimitsRepository(httpClient: mockClient);
      const newCat = AppCategoryRule(
        id: 'cat-learning',
        name: 'Lernen',
        packageNames: ['com.duolingo'],
        dailyLimitMinutes: 40,
      );

      await repo.saveCategory(
        testDevice.fcmToken,
        newCat,
        localIpAddress: '192.168.1.120',
      );

      expect(repo.state.categories.any((c) => c.id == 'cat-learning'), isTrue);
      expect(
        repo.state.categories.firstWhere((c) => c.id == 'cat-learning').name,
        'Lernen',
      );
    });

    test('deleteCategory removes category by id', () async {
      final mockClient = MockClient((request) async {
        return http.Response(jsonEncode({'status': 'ok'}), 200);
      });

      final repo = AppLimitsRepository(httpClient: mockClient);
      expect(repo.state.categories.any((c) => c.id == 'cat-games'), isTrue);

      await repo.deleteCategory(
        testDevice.fcmToken,
        'cat-games',
        localIpAddress: '192.168.1.120',
      );

      expect(repo.state.categories.any((c) => c.id == 'cat-games'), isFalse);
    });

    test('handleSnapshotData parses Firestore payload and aggregates usage into categories', () {
      final repo = AppLimitsRepository();

      final firestoreDoc = {
        'blacklistedPackages': ['com.google.android.apps.chromecast.app'],
        'appCategories': [
          {
            'id': 'cat-gaming',
            'name': 'Gaming',
            'packageNames': ['com.roblox.client', 'com.mojang.minecraftpe'],
            'dailyLimitMinutes': 60,
            'bonusMinutes': 10,
          },
        ],
        'installedApps': [
          {'packageName': 'com.roblox.client', 'appName': 'Roblox'},
          {'packageName': 'com.mojang.minecraftpe', 'appName': 'Minecraft'},
        ],
        'appUsages': [
          {'pkg': 'com.roblox.client', 'used': 20},
          {'pkg': 'com.mojang.minecraftpe', 'used': 15},
        ],
      };

      repo.handleSnapshotData(firestoreDoc);

      expect(repo.state.blacklistedPackages, contains('com.google.android.apps.chromecast.app'));
      expect(repo.state.categories.length, 1);
      final gaming = repo.state.categories.first;
      expect(gaming.name, 'Gaming');
      expect(gaming.usedMinutes, 35); // 20 + 15
      expect(gaming.totalAllowedMinutes, 70); // 60 + 10
      expect(gaming.remainingMinutes, 35);
    });
  });

  Widget buildTestScreen({
    required AppLimitsRepository appLimitsRepo,
    VolumeRepository? volumeRepo,
    String? localIpAddress,
  }) {
    return MultiProvider(
      providers: [
        ChangeNotifierProvider<AppLimitsRepository>.value(value: appLimitsRepo),
        ChangeNotifierProvider<VolumeRepository>.value(
          value: volumeRepo ?? VolumeRepository(),
        ),
      ],
      child: MaterialApp(
        builder: (context, child) => MediaQuery(
          data: MediaQuery.of(context).copyWith(alwaysUse24HourFormat: true),
          child: child!,
        ),
        home: AppLimitsScreen(
          device: testDevice,
          localIpAddress: localIpAddress,
        ),
      ),
    );
  }

  group('AppLimitsScreen Widget Tests', () {
    final testMockClient = MockClient((request) async {
      return http.Response(jsonEncode({'status': 'ok'}), 200);
    });

    testWidgets('Renders AppBar, tabs, and connection badge', (tester) async {
      final repo = AppLimitsRepository(httpClient: testMockClient);

      await tester.pumpWidget(
        buildTestScreen(
          appLimitsRepo: repo,
          localIpAddress: '192.168.1.100',
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('App-Limits & Sperren'), findsOneWidget);
      expect(find.text('Kind-Tablet'), findsOneWidget);
      expect(find.text('LAN Direkt'), findsOneWidget);
      expect(find.byKey(const ValueKey('tab_blacklist')), findsOneWidget);
      expect(find.byKey(const ValueKey('tab_categories')), findsOneWidget);
    });

    testWidgets('Tab 1: displays empty state and opens block app modal', (tester) async {
      final repo = AppLimitsRepository(httpClient: testMockClient);
      repo.state = repo.state.copyWith(blacklistedPackages: []);

      await tester.pumpWidget(
        buildTestScreen(appLimitsRepo: repo),
      );
      await tester.pumpAndSettle();

      expect(find.text('Keine Apps gesperrt'), findsOneWidget);
      expect(find.byKey(const ValueKey('btn_add_blacklist')), findsOneWidget);

      // Tap "App sperren"
      await tester.tap(find.byKey(const ValueKey('btn_add_blacklist')));
      await tester.pumpAndSettle();

      // Bottom sheet is visible
      expect(find.text('App sperren'), findsWidgets);
      expect(find.text('Apps durchsuchen...'), findsOneWidget);
      expect(find.byKey(const ValueKey('btn_modal_done')), findsOneWidget);

      // Tap Done to close modal
      await tester.tap(find.byKey(const ValueKey('btn_modal_done')));
      await tester.pumpAndSettle();

      expect(find.byKey(const ValueKey('btn_modal_done')), findsNothing);
    });

    testWidgets('Tab 1: unblocks app when unblock button is pressed', (tester) async {
      final repo = AppLimitsRepository(httpClient: testMockClient);
      repo.state = repo.state.copyWith(
        blacklistedPackages: ['com.google.android.apps.chromecast.app'],
      );

      await tester.pumpWidget(
        buildTestScreen(
          appLimitsRepo: repo,
          localIpAddress: '192.168.1.100',
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('Google Home'), findsOneWidget);
      expect(find.text('Gesperrt'), findsOneWidget);

      final unblockBtn = find.byKey(
        const ValueKey('btn_unblock_com.google.android.apps.chromecast.app'),
      );
      expect(unblockBtn, findsOneWidget);

      await tester.tap(unblockBtn);
      await tester.pumpAndSettle();

      expect(repo.state.blacklistedPackages, isEmpty);
      expect(find.text('„Google Home“ wurde entsperrt.'), findsOneWidget);
    });

    testWidgets('Tab 2: renders category cards with bonus buttons and grants bonus', (tester) async {
      final repo = AppLimitsRepository(httpClient: testMockClient);

      await tester.pumpWidget(
        buildTestScreen(
          appLimitsRepo: repo,
          localIpAddress: '192.168.1.100',
        ),
      );
      await tester.pumpAndSettle();

      // Switch to Tab 2
      await tester.tap(find.byKey(const ValueKey('tab_categories')));
      await tester.pumpAndSettle();

      expect(find.text('Spiele'), findsOneWidget);
      expect(find.text('Videos'), findsOneWidget);

      final bonus15Btn = find.byKey(const ValueKey('btn_bonus_15_cat-games'));
      expect(bonus15Btn, findsOneWidget);

      await tester.tap(bonus15Btn);
      await tester.pumpAndSettle();

      final gamesCat = repo.state.categories.firstWhere((c) => c.id == 'cat-games');
      expect(gamesCat.bonusMinutes, 15);
      expect(find.text('+15 Min. Bonus für „Spiele“ hinzugefügt!'), findsOneWidget);
    });

    testWidgets('Tab 2: opens new category dialog, fills name, and saves category', (tester) async {
      final repo = AppLimitsRepository(httpClient: testMockClient);

      await tester.pumpWidget(
        buildTestScreen(
          appLimitsRepo: repo,
          localIpAddress: '192.168.1.100',
        ),
      );
      await tester.pumpAndSettle();

      // Switch to Tab 2
      await tester.tap(find.byKey(const ValueKey('tab_categories')));
      await tester.pumpAndSettle();

      final newCatBtn = find.byKey(const ValueKey('btn_new_category'));
      expect(newCatBtn, findsOneWidget);

      await tester.tap(newCatBtn);
      await tester.pumpAndSettle();

      expect(find.text('Neue Zeit-Kategorie'), findsOneWidget);
      expect(find.byKey(const ValueKey('input_category_name')), findsOneWidget);

      // Enter name
      await tester.enterText(
        find.byKey(const ValueKey('input_category_name')),
        'Lern-Apps',
      );
      await tester.pumpAndSettle();

      // Select limit chip 45m
      await tester.tap(find.byKey(const ValueKey('chip_limit_45')));
      await tester.pumpAndSettle();

      // Save category
      await tester.tap(find.byKey(const ValueKey('btn_save_category')));
      await tester.pumpAndSettle();

      expect(repo.state.categories.any((c) => c.name == 'Lern-Apps'), isTrue);
      expect(find.text('Kategorie „Lern-Apps“ erfolgreich gespeichert.'), findsOneWidget);
    });

    testWidgets('Tab 2: deletes category on confirmation', (tester) async {
      final repo = AppLimitsRepository(httpClient: testMockClient);

      await tester.pumpWidget(
        buildTestScreen(
          appLimitsRepo: repo,
          localIpAddress: '192.168.1.100',
        ),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('tab_categories')));
      await tester.pumpAndSettle();

      final deleteBtn = find.byKey(const ValueKey('btn_delete_category_cat-games'));
      expect(deleteBtn, findsOneWidget);

      await tester.tap(deleteBtn);
      await tester.pumpAndSettle();

      // Confirmation dialog
      expect(find.text('Kategorie löschen?'), findsOneWidget);
      await tester.tap(find.byKey(const ValueKey('confirm_delete_category_button')));
      await tester.pumpAndSettle();

      expect(repo.state.categories.any((c) => c.id == 'cat-games'), isFalse);
      expect(find.text('Kategorie „Spiele“ gelöscht.'), findsOneWidget);
    });
  });

  group('VolumeControlScreen Quick Action Card Integration Tests', () {
    testWidgets('VolumeControlScreen renders App-Limits & Sperren quick action card and navigates to AppLimitsScreen', (tester) async {
      final volRepo = VolumeRepository();
      final appLimitsRepo = AppLimitsRepository(httpClient: MockClient((request) async {
        return http.Response(jsonEncode({'status': 'ok'}), 200);
      }));

      await tester.pumpWidget(
        MultiProvider(
          providers: [
            ChangeNotifierProvider<VolumeRepository>.value(value: volRepo),
            ChangeNotifierProvider<AppLimitsRepository>.value(value: appLimitsRepo),
          ],
          child: MaterialApp(
            home: VolumeControlScreen(
              device: testDevice,
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      final appLimitsCard = find.byKey(const ValueKey('action_app_limits_button'));
      expect(appLimitsCard, findsOneWidget);
      expect(find.text('App-Limits & Sperren'), findsOneWidget);

      await tester.tap(appLimitsCard);
      await tester.pumpAndSettle();

      // Should have navigated to AppLimitsScreen
      expect(find.byType(AppLimitsScreen), findsOneWidget);
      expect(find.byKey(const ValueKey('tab_blacklist')), findsOneWidget);
      expect(find.byKey(const ValueKey('tab_categories')), findsOneWidget);
      expect(find.byKey(const ValueKey('tab_app_history')), findsOneWidget);
    });
  });

  group('AppOpeningRecord Model Tests', () {
    test('Constructs and converts to/from JSON correctly', () {
      final now = DateTime.now();
      final record = AppOpeningRecord(
        packageName: 'com.roblox.client',
        label: 'Roblox',
        timestamp: now,
      );

      expect(record.packageName, 'com.roblox.client');
      expect(record.label, 'Roblox');
      expect(record.timestamp, now);

      final json = record.toJson();
      expect(json['packageName'], 'com.roblox.client');
      expect(json['label'], 'Roblox');
      expect(json['timestamp'], now.millisecondsSinceEpoch);

      final restored = AppOpeningRecord.fromJson(json);
      expect(restored.packageName, 'com.roblox.client');
      expect(restored.label, 'Roblox');
      expect(restored.timestamp.millisecondsSinceEpoch, now.millisecondsSinceEpoch);
    });
  });

  group('fetchAppHistory Tests', () {
    test('fetches history from LAN endpoint with days parameter and X-Buddy-Token', () async {
      final client = MockClient((request) async {
        expect(request.url.path, '/app_history');
        expect(request.url.queryParameters['days'], '5');
        expect(request.headers['X-Buddy-Token'], 'token-123');

        return http.Response(
          jsonEncode({
            'status': 'success',
            'history': [
              {
                'packageName': 'com.roblox.client',
                'label': 'Roblox',
                'timestamp': 1700000000000,
              },
              {
                'packageName': 'com.mojang.minecraftpe',
                'label': 'Minecraft',
                'timestamp': 1700000100000,
              },
            ],
          }),
          200,
        );
      });

      final repo = AppLimitsRepository(httpClient: client);
      final history = await repo.fetchAppHistory(
        'token-123',
        localIpAddress: '192.168.1.50',
        days: 5,
      );

      expect(history.length, 2);
      // Sorted reverse chronologically: newer first
      expect(history[0].packageName, 'com.mojang.minecraftpe');
      expect(history[1].packageName, 'com.roblox.client');
      expect(repo.appHistory.length, 2);
    });
  });

  group('Available Apps to Block & History UI Tests', () {
    testWidgets('Tab 1: Available Apps excludes Spotify and allows direct blocking', (tester) async {
      final repo = AppLimitsRepository(httpClient: MockClient((request) async {
        return http.Response(jsonEncode({'status': 'ok'}), 200);
      }));

      // Set installed apps including Spotify and YouTube Kids
      repo.state = repo.state.copyWith(
        blacklistedPackages: [],
        installedApps: const [
          InstalledAppInfo(packageName: 'com.spotify.music', appName: 'Spotify'),
          InstalledAppInfo(packageName: 'com.google.android.apps.youtube.kids', appName: 'YouTube Kids'),
          InstalledAppInfo(packageName: 'com.roblox.client', appName: 'Roblox'),
        ],
      );

      await tester.pumpWidget(
        buildTestScreen(
          appLimitsRepo: repo,
          localIpAddress: '192.168.1.100',
        ),
      );
      await tester.pumpAndSettle();

      // Spotify should NOT be in the available blockable apps list
      expect(find.text('Spotify'), findsNothing);

      // YouTube Kids and Roblox should be present
      expect(find.text('YouTube Kids'), findsOneWidget);
      expect(find.text('Roblox'), findsOneWidget);

      // Tap direct block button for Roblox
      final blockRobloxBtn = find.byKey(const ValueKey('btn_toggle_block_com.roblox.client'));
      expect(blockRobloxBtn, findsOneWidget);

      await tester.ensureVisible(blockRobloxBtn);
      await tester.pumpAndSettle();
      await tester.tap(blockRobloxBtn);
      await tester.pumpAndSettle();

      // Roblox is now blacklisted
      expect(repo.state.isBlacklisted('com.roblox.client'), isTrue);
    });

    testWidgets('Tab 3: App-Historie displays empty state when no records and history when present', (tester) async {
      final repo = AppLimitsRepository(httpClient: MockClient((request) async {
        return http.Response(jsonEncode({'status': 'ok'}), 200);
      }));

      repo.appHistory = [];

      await tester.pumpWidget(
        buildTestScreen(
          appLimitsRepo: repo,
          localIpAddress: '192.168.1.100',
        ),
      );
      await tester.pumpAndSettle();

      // Switch to Tab 3
      final tabHistory = find.byKey(const ValueKey('tab_app_history'));
      expect(tabHistory, findsOneWidget);
      await tester.tap(tabHistory);
      await tester.pumpAndSettle();

      // Empty state visible
      expect(find.byKey(const ValueKey('empty_app_history')), findsOneWidget);
      expect(find.text('Keine App-Aktivitäten in den letzten 5 Tagen aufgezeichnet.'), findsOneWidget);

      // Add history entries
      repo.appHistory = [
        AppOpeningRecord(
          packageName: 'com.roblox.client',
          label: 'Roblox',
          timestamp: DateTime.now(),
        ),
      ];
      await tester.pumpAndSettle();

      expect(find.byKey(const ValueKey('empty_app_history')), findsNothing);
      expect(find.text('Roblox'), findsOneWidget);
      expect(find.text('com.roblox.client'), findsOneWidget);

      final blockBtn = find.byKey(const ValueKey('btn_block_history_com.roblox.client'));
      expect(blockBtn, findsOneWidget);

      await tester.ensureVisible(blockBtn);
      await tester.pumpAndSettle();
      await tester.tap(blockBtn);
      await tester.pumpAndSettle();

      expect(repo.state.isBlacklisted('com.roblox.client'), isTrue);
    });
  });

  group('SharedPreferences Caching & IP Resolution Tests', () {
    test('loads cached rules, categories, and history from SharedPreferences on subscribeToDevice', () async {
      const childToken = 'child-token-xyz';
      SharedPreferences.setMockInitialValues({
        'key_app_limits_blacklist_$childToken': ['com.example.blocked1', 'com.example.blocked2'],
        'key_app_limits_categories_$childToken': jsonEncode([
          {
            'id': 'cat-custom',
            'name': 'Custom Category',
            'packageNames': ['com.example.blocked1'],
            'dailyLimitMinutes': 30,
            'usedMinutes': 10,
            'bonusMinutes': 5,
          }
        ]),
        'key_app_history_$childToken': jsonEncode([
          {
            'packageName': 'com.example.app',
            'appName': 'Example App',
            'timestamp': DateTime.now().millisecondsSinceEpoch,
          }
        ]),
      });

      final mockClient = MockClient((request) async {
        // Return 500 so network fails, proving cache is used
        return http.Response('Server error', 500);
      });

      final repo = AppLimitsRepository(httpClient: mockClient);
      await repo.loadCache(childToken);

      expect(repo.state.blacklistedPackages, contains('com.example.blocked1'));
      expect(repo.state.blacklistedPackages, contains('com.example.blocked2'));
      expect(repo.state.categories.any((c) => c.id == 'cat-custom'), isTrue);
      expect(repo.appHistory.length, 1);
      expect(repo.appHistory.first.packageName, 'com.example.app');
    });

    test('saves blacklistedPackages and categories to SharedPreferences on saveRules', () async {
      SharedPreferences.setMockInitialValues({});
      const childToken = 'child-token-abc';
      final mockClient = MockClient((request) async {
        return http.Response(jsonEncode({'status': 'ok'}), 200);
      });

      final repo = AppLimitsRepository(httpClient: mockClient);
      repo.state = repo.state.copyWith(
        blacklistedPackages: ['com.roblox.client'],
      );

      final result = await repo.saveRules(childToken, localIpAddress: '192.168.1.50');
      expect(result, isTrue);

      final prefs = await SharedPreferences.getInstance();
      final savedBlacklist = prefs.getStringList('key_app_limits_blacklist_$childToken');
      expect(savedBlacklist, contains('com.roblox.client'));

      final savedCategoriesRaw = prefs.getString('key_app_limits_categories_$childToken');
      expect(savedCategoriesRaw, isNotNull);
      expect(savedCategoriesRaw, contains('Spiele'));
    });

    test('saves appHistory to SharedPreferences on fetchAppHistory', () async {
      SharedPreferences.setMockInitialValues({});
      const childToken = 'child-token-abc';
      final mockClient = MockClient((request) async {
        return http.Response(jsonEncode({
          'history': [
            {
              'packageName': 'com.mojang.minecraftpe',
              'appName': 'Minecraft',
              'timestamp': 1700000000000,
            }
          ]
        }), 200);
      });

      final repo = AppLimitsRepository(httpClient: mockClient);
      final history = await repo.fetchAppHistory(childToken, localIpAddress: '192.168.1.50');
      expect(history.length, 1);

      final prefs = await SharedPreferences.getInstance();
      final savedHistoryRaw = prefs.getString('key_app_history_$childToken');
      expect(savedHistoryRaw, isNotNull);
      expect(savedHistoryRaw, contains('com.mojang.minecraftpe'));
    });

    testWidgets('AppLimitsScreen resolves effective IP from device.localIpAddress when widget.localIpAddress is null', (tester) async {
      String? requestedHost;
      final mockClient = MockClient((request) async {
        requestedHost = request.url.host;
        return http.Response(jsonEncode({'status': 'ok'}), 200);
      });

      final repo = AppLimitsRepository(httpClient: mockClient);
      final deviceWithIp = PairedDevice(
        name: 'Kind-Device',
        fcmToken: 'token-with-device-ip',
        localIpAddress: '192.168.1.88',
        lastSeen: DateTime.now(),
      );

      await tester.pumpWidget(
        MultiProvider(
          providers: [
            ChangeNotifierProvider<AppLimitsRepository>.value(value: repo),
            ChangeNotifierProvider<VolumeRepository>.value(value: VolumeRepository()),
          ],
          child: MaterialApp(
            home: AppLimitsScreen(
              device: deviceWithIp,
              localIpAddress: null,
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(requestedHost, '192.168.1.88');
    });

    testWidgets('AppLimitsScreen dispose calls repo.stopPolling() and cancels periodic timer', (tester) async {
      final mockClient = MockClient((request) async {
        return http.Response(jsonEncode({'status': 'ok'}), 200);
      });
      final repo = AppLimitsRepository(httpClient: mockClient);

      await tester.pumpWidget(
        buildTestScreen(
          appLimitsRepo: repo,
          localIpAddress: '192.168.1.100',
        ),
      );
      await tester.pump();

      expect(repo.pollingTimer, isNotNull);
      expect(repo.pollingTimer!.isActive, isTrue);

      // Unmount AppLimitsScreen by pumping another widget
      await tester.pumpWidget(const MaterialApp(home: Scaffold(body: Text('Done'))));
      await tester.pump();

      expect(repo.pollingTimer, isNull);
    });
  });

  group('Per-App Max Caps & Signed Category Adjustments Tests', () {
    test('fetchRules parses perAppUsageSeconds, globalTimeBankDeltaMinutes, perAppLimitsMinutes, and negative bonusMinutes', () async {
      final mockClient = MockClient((request) async {
        if (request.url.path == '/get_app_rules') {
          return http.Response(
            jsonEncode({
              'status': 'success',
              'rules': {
                'blacklistedPackages': [],
                'categories': [
                  {
                    'id': 'cat-games',
                    'name': 'Spiele',
                    'packageNames': ['com.roblox.client', 'com.mojang.minecraftpe'],
                    'dailyLimitMinutes': 60,
                    'perAppLimitsMinutes': {'com.roblox.client': 15},
                  },
                ],
              },
              'bonusMinutes': {'cat-games': -15},
              'categoryUsageSeconds': {'cat-games': 1200},
              'perAppUsageSeconds': {
                'com.roblox.client': 480, // 8 min
                'com.mojang.minecraftpe': 720, // 12 min
              },
              'globalTimeBankDeltaMinutes': -10,
            }),
            200,
          );
        }
        return http.Response(jsonEncode({'status': 'ok'}), 200);
      });

      final repo = AppLimitsRepository(httpClient: mockClient);
      final ok = await repo.fetchRules(
        testDevice.fcmToken,
        localIpAddress: '192.168.1.120',
      );

      expect(ok, isTrue);
      expect(repo.state.appUsages['com.roblox.client'], 8);
      expect(repo.state.appUsages['com.mojang.minecraftpe'], 12);
      expect(repo.globalTimeBankDeltaMinutes, -10);

      final games = repo.state.categories.firstWhere((c) => c.id == 'cat-games');
      expect(games.bonusMinutes, -15);
      expect(games.usedMinutes, 20);
      expect(games.totalAllowedMinutes, 45);
      expect(games.perAppLimitsMinutes, {'com.roblox.client': 15});
    });

    test('adjustBonusMinutes sends negative delta to /add_bonus_minutes and updates state', () async {
      Map<String, dynamic>? capturedBody;
      final mockClient = MockClient((request) async {
        if (request.url.path == '/add_bonus_minutes') {
          capturedBody = jsonDecode(request.body) as Map<String, dynamic>;
          return http.Response(jsonEncode({'status': 'ok'}), 200);
        }
        return http.Response(jsonEncode({'status': 'ok'}), 200);
      });

      final repo = AppLimitsRepository(httpClient: mockClient);
      final ok = await repo.adjustBonusMinutes(
        testDevice.fcmToken,
        'cat-games',
        -15,
        localIpAddress: '192.168.1.120',
      );

      expect(ok, isTrue);
      expect(capturedBody, {'categoryId': 'cat-games', 'minutes': -15});
      final games = repo.state.categories.firstWhere((c) => c.id == 'cat-games');
      expect(games.bonusMinutes, -15);
      expect(games.totalAllowedMinutes, 45);
    });

    testWidgets('Tab 2: displays per-app cap badge, negative bonus badge, and -15 Min reduce button', (tester) async {
      final mockClient = MockClient((request) async {
        return http.Response(jsonEncode({'status': 'ok'}), 200);
      });

      final repo = AppLimitsRepository(httpClient: mockClient);
      repo.state = repo.state.copyWith(
        appUsages: const {
          'com.roblox.client': 8,
          'com.mojang.minecraftpe': 12,
        },
        categories: const [
          AppCategoryRule(
            id: 'cat-games',
            name: 'Spiele',
            packageNames: ['com.roblox.client', 'com.mojang.minecraftpe'],
            dailyLimitMinutes: 60,
            usedMinutes: 20,
            bonusMinutes: 0,
            perAppLimitsMinutes: {'com.roblox.client': 15},
          ),
        ],
      );

      await tester.pumpWidget(
        buildTestScreen(
          appLimitsRepo: repo,
          localIpAddress: '192.168.1.100',
        ),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('tab_categories')));
      await tester.pumpAndSettle();

      expect(find.text('Roblox • 8 / 15 Min. max'), findsOneWidget);
      expect(find.text('Minecraft • 12 Min.'), findsOneWidget);

      final reduceBtn = find.byKey(const ValueKey('btn_reduce_15_cat-games'));
      expect(reduceBtn, findsOneWidget);

      await tester.tap(reduceBtn);
      await tester.pumpAndSettle();

      final games = repo.state.categories.firstWhere((c) => c.id == 'cat-games');
      expect(games.bonusMinutes, -15);
      expect(find.byKey(const ValueKey('badge_bonus_cat-games')), findsOneWidget);
      expect(find.text('-15m'), findsOneWidget);
      expect(find.text('15 Min. bei „Spiele“ abgezogen.'), findsOneWidget);
    });

    testWidgets('Category editor modal sets per-app max cap on checked app', (tester) async {
      final mockClient = MockClient((request) async {
        return http.Response(jsonEncode({'status': 'ok'}), 200);
      });

      final repo = AppLimitsRepository(httpClient: mockClient);
      repo.state = repo.state.copyWith(
        categories: const [],
        installedApps: const [
          InstalledAppInfo(packageName: 'com.roblox.client', appName: 'Roblox'),
          InstalledAppInfo(packageName: 'com.mojang.minecraftpe', appName: 'Minecraft'),
        ],
      );

      await tester.pumpWidget(
        buildTestScreen(
          appLimitsRepo: repo,
          localIpAddress: '192.168.1.100',
        ),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('tab_categories')));
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('btn_new_category')));
      await tester.pumpAndSettle();

      expect(find.text('Gesamt-Zeitpool:'), findsOneWidget);

      await tester.enterText(
        find.byKey(const ValueKey('input_category_name')),
        'Games Pool',
      );
      await tester.pumpAndSettle();

      // Check Roblox
      await tester.tap(find.byKey(const ValueKey('cat_app_check_com.roblox.client')));
      await tester.pumpAndSettle();

      // Select 15 Min. max cap for Roblox
      final capDropdown = find.byKey(const ValueKey('dropdown_per_app_cap_com.roblox.client'));
      expect(capDropdown, findsOneWidget);
      await tester.ensureVisible(capDropdown);
      await tester.pumpAndSettle();
      await tester.tap(capDropdown);
      await tester.pumpAndSettle();

      await tester.tap(find.text('15 Min. max').last);
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('btn_save_category')));
      await tester.pumpAndSettle();

      final saved = repo.state.categories.firstWhere((c) => c.name == 'Games Pool');
      expect(saved.packageNames, contains('com.roblox.client'));
      expect(saved.perAppLimitsMinutes['com.roblox.client'], 15);
    });

    test('AppCategoryRule parses Android packages/dailyMinutes/icon keys and emits dual keys in toJson', () {
      final androidRule = AppCategoryRule.fromJson({
        'id': 'cat-games',
        'name': 'Games',
        'packages': ['com.cuttherope', 'com.billiard'],
        'dailyMinutes': 30,
        'perAppLimitsMinutes': {'com.cuttherope': 15},
        'icon': 'gamepad',
      });

      expect(androidRule.packageNames, ['com.cuttherope', 'com.billiard']);
      expect(androidRule.dailyLimitMinutes, 30);
      expect(androidRule.iconName, 'gamepad');
      expect(androidRule.perAppLimitsMinutes, {'com.cuttherope': 15});

      final json = androidRule.toJson();
      expect(json['packages'], ['com.cuttherope', 'com.billiard']);
      expect(json['packageNames'], ['com.cuttherope', 'com.billiard']);
      expect(json['dailyMinutes'], 30);
      expect(json['dailyLimitMinutes'], 30);
      expect(json['icon'], 'gamepad');
      expect(json['iconName'], 'gamepad');
    });

    test('AppCategoryRule effective limit helpers factor in globalTimeBankDeltaMinutes and clamp >= 0', () {
      const rule = AppCategoryRule(
        id: 'cat-1',
        name: 'Games',
        dailyLimitMinutes: 30,
        bonusMinutes: 10,
        usedMinutes: 25,
      );

      expect(rule.effectiveTotalAllowedMinutes(15), 55);
      expect(rule.effectiveRemainingMinutes(15), 30);
      expect(rule.effectiveIsLimitReached(15), isFalse);

      expect(rule.effectiveTotalAllowedMinutes(-20), 20);
      expect(rule.effectiveRemainingMinutes(-20), 0);
      expect(rule.effectiveIsLimitReached(-20), isTrue);

      expect(rule.effectiveTotalAllowedMinutes(-60), 0);
      expect(rule.effectiveRemainingMinutes(-60), 0);
    });

    test('adjustBonusMinutes ignores 0 delta and saveRules includes bonusMinutes map', () async {
      Map<String, dynamic>? savedPayload;
      final mockClient = MockClient((request) async {
        if (request.url.path == '/set_app_rules') {
          savedPayload = jsonDecode(request.body) as Map<String, dynamic>;
          return http.Response(jsonEncode({'status': 'success'}), 200);
        }
        return http.Response(jsonEncode({'status': 'success'}), 200);
      });

      final repo = AppLimitsRepository(httpClient: mockClient);
      final zeroResult = await repo.adjustBonusMinutes(
        testDevice.fcmToken,
        'cat-games',
        0,
        localIpAddress: '192.168.1.120',
      );
      expect(zeroResult, isFalse);

      repo.state = repo.state.copyWith(
        categories: const [
          AppCategoryRule(
            id: 'cat-games',
            name: 'Games',
            packageNames: ['com.roblox.client'],
            dailyLimitMinutes: 30,
            bonusMinutes: 15,
          ),
        ],
      );
      final saveOk = await repo.saveRules(
        testDevice.fcmToken,
        localIpAddress: '192.168.1.120',
      );
      expect(saveOk, isTrue);
      expect(savedPayload?['bonusMinutes'], {'cat-games': 15});
    });

    testWidgets('Tab 2: displays globalTimeBankDeltaMinutes banner, badge, and expandable >6 apps', (tester) async {
      final mockClient = MockClient((_) async => http.Response('{}', 200));
      final repo = AppLimitsRepository(httpClient: mockClient);
      final apps = List.generate(
        8,
        (i) => InstalledAppInfo(packageName: 'com.app.$i', appName: 'App $i'),
      );
      repo.state = AppLimitsState(
        installedApps: apps,
        globalTimeBankDeltaMinutes: 15,
        categories: [
          AppCategoryRule(
            id: 'cat-pool',
            name: 'Shared Pool',
            packageNames: apps.map((a) => a.packageName).toList(),
            dailyLimitMinutes: 30,
            usedMinutes: 20,
          ),
        ],
      );

      await tester.pumpWidget(
        buildTestScreen(appLimitsRepo: repo, localIpAddress: '192.168.1.100'),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('tab_categories')));
      await tester.pumpAndSettle();

      expect(find.byKey(const ValueKey('banner_global_time_bank_delta')), findsOneWidget);
      expect(find.byKey(const ValueKey('badge_global_tb_cat-pool')), findsOneWidget);
      expect(find.text('+15m Zeitkonto'), findsOneWidget);
      // 30 base + 15 global Time Bank = 45 total, 20 used => 25 remaining
      expect(find.text('25 Min. verbleibend'), findsOneWidget);
      expect(find.text('20 von 45 Min. heute genutzt'), findsOneWidget);

      // Initially only 6 apps shown, App 6 hidden behind expand chip
      expect(find.text('App 6'), findsNothing);
      final expandBtn = find.byKey(const ValueKey('btn_toggle_expand_cat-pool'));
      expect(expandBtn, findsOneWidget);
      await tester.ensureVisible(expandBtn);
      await tester.pumpAndSettle();
      await tester.tap(expandBtn);
      await tester.pumpAndSettle();

      expect(find.text('App 6'), findsOneWidget);
      expect(find.text('App 7'), findsOneWidget);
    });

    testWidgets('Category editor validates custom pool limit, supports custom per-app cap, and warns if cap > pool', (tester) async {
      final mockClient = MockClient((_) async => http.Response('{}', 200));
      final repo = AppLimitsRepository(httpClient: mockClient);
      repo.state = repo.state.copyWith(
        categories: const [],
        installedApps: const [
          InstalledAppInfo(packageName: 'com.roblox.client', appName: 'Roblox'),
        ],
      );

      await tester.pumpWidget(
        buildTestScreen(appLimitsRepo: repo, localIpAddress: '192.168.1.100'),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('tab_categories')));
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('btn_new_category')));
      await tester.pumpAndSettle();

      await tester.enterText(
        find.byKey(const ValueKey('input_category_name')),
        'Custom Pool',
      );

      // Invalid pool limit (0) shows inline validation error and blocks save
      await tester.enterText(
        find.byKey(const ValueKey('input_pool_limit_minutes')),
        '0',
      );
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const ValueKey('btn_save_category')));
      await tester.pumpAndSettle();
      expect(find.text('1 bis 1440 Min. eingeben'), findsOneWidget);
      expect(repo.state.categories.any((c) => c.name == 'Custom Pool'), isFalse);

      // Enter valid custom pool limit 25 min
      await tester.enterText(
        find.byKey(const ValueKey('input_pool_limit_minutes')),
        '25',
      );
      await tester.pumpAndSettle();

      // Check Roblox and pick Custom... per-app cap = 35 (> 25 triggers warning)
      await tester.tap(find.byKey(const ValueKey('cat_app_check_com.roblox.client')));
      await tester.pumpAndSettle();

      final capDropdown = find.byKey(const ValueKey('dropdown_per_app_cap_com.roblox.client'));
      await tester.ensureVisible(capDropdown);
      await tester.pumpAndSettle();
      await tester.tap(capDropdown);
      await tester.pumpAndSettle();

      await tester.tap(find.text('Eigene Zeit...').last);
      await tester.pumpAndSettle();

      await tester.enterText(
        find.byKey(const ValueKey('input_custom_per_app_cap')),
        '35',
      );
      await tester.tap(find.byKey(const ValueKey('btn_confirm_custom_per_app_cap')));
      await tester.pumpAndSettle();

      expect(
        find.text('Hinweis: App-Limit (35 Min.) liegt über dem Pool (25 Min.); effektiv max. 25 Min.'),
        findsOneWidget,
      );

      await tester.tap(find.byKey(const ValueKey('btn_save_category')));
      await tester.pumpAndSettle();

      final saved = repo.state.categories.firstWhere((c) => c.name == 'Custom Pool');
      expect(saved.dailyLimitMinutes, 25);
      expect(saved.perAppLimitsMinutes['com.roblox.client'], 35);
    });

    testWidgets('Category editor configures allowed time window, blocks equal start/end, saves payload, and renders card badges', (tester) async {
      tester.view.physicalSize = const Size(412, 892);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.reset);

      Map<String, dynamic>? savedPayload;
      final mockClient = MockClient((req) async {
        if (req.url.path == '/set_app_rules') {
          savedPayload = jsonDecode(req.body) as Map<String, dynamic>;
          return http.Response('{"status":"ok"}', 200);
        }
        return http.Response('{}', 200);
      });

      final now = DateTime.now();
      final outsideStartHour = (now.hour + 2) % 24;
      final outsideEndHour = (now.hour + 3) % 24;

      final repo = AppLimitsRepository(httpClient: mockClient);
      repo.state = AppLimitsState(
        installedApps: const [
          InstalledAppInfo(packageName: 'com.roblox.client', appName: 'Roblox'),
        ],
        categories: [
          AppCategoryRule(
            id: 'cat-existing-outside',
            name: 'Bestehende Gruppe',
            packageNames: const ['com.roblox.client'],
            dailyLimitMinutes: 60,
            timeWindowEnabled: true,
            allowedStartHour: outsideStartHour,
            allowedStartMinute: 0,
            allowedEndHour: outsideEndHour,
            allowedEndMinute: 0,
          ),
        ],
      );

      await tester.pumpWidget(
        buildTestScreen(appLimitsRepo: repo, localIpAddress: '192.168.1.100'),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('tab_categories')));
      await tester.pumpAndSettle();

      // Existing category outside current window shows both time window & outside-window badges
      final expectedWindow =
          '${outsideStartHour.toString().padLeft(2, '0')}:00 – ${outsideEndHour.toString().padLeft(2, '0')}:00';
      expect(find.byKey(const ValueKey('badge_time_window_cat-existing-outside')), findsOneWidget);
      expect(find.text('🕒 $expectedWindow'), findsOneWidget);
      expect(find.byKey(const ValueKey('badge_outside_window_cat-existing-outside')), findsOneWidget);
      expect(find.text('Außerhalb der Spielzeit'), findsOneWidget);

      // Edit existing category and set start == end via time picker to test equal validation
      await tester.tap(find.byKey(const ValueKey('btn_edit_category_cat-existing-outside')));
      await tester.pumpAndSettle();

      await tester.ensureVisible(find.byKey(const ValueKey('btn_category_start_time')));
      await tester.tap(find.byKey(const ValueKey('btn_category_start_time')));
      await tester.pumpAndSettle();

      // Switch to keyboard input mode in TimePicker to enter matching end time
      final keyboardModeBtn = find.byIcon(Icons.keyboard_outlined);
      expect(keyboardModeBtn, findsOneWidget);
      await tester.tap(keyboardModeBtn);
      await tester.pumpAndSettle();
      final timeFields = find.descendant(
        of: find.byType(Dialog),
        matching: find.byType(TextFormField),
      );
      expect(timeFields, findsNWidgets(2));
      await tester.enterText(
        timeFields.at(0),
        outsideEndHour.toString().padLeft(2, '0'),
      );
      await tester.enterText(timeFields.at(1), '00');
      await tester.pumpAndSettle();
      await tester.tap(find.text('Übernehmen'));
      await tester.pumpAndSettle();

      // Saving with start == end must show validation error and keep modal open
      await tester.tap(find.byKey(const ValueKey('btn_save_category')));
      await tester.pumpAndSettle();
      expect(
        find.byKey(const ValueKey('error_category_time_window')),
        findsOneWidget,
      );
      expect(
        find.text('Start- und Endzeit dürfen nicht gleich sein.'),
        findsOneWidget,
      );
      expect(find.byKey(const ValueKey('btn_save_category')), findsOneWidget);

      // Now create a fresh category with switch_category_time_window (defaults 15:00 - 19:00)
      await tester.tap(find.text('Abbrechen'));
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('btn_new_category')));
      await tester.pumpAndSettle();

      await tester.enterText(
        find.byKey(const ValueKey('input_category_name')),
        'Abendspiele',
      );
      await tester.pumpAndSettle();

      final toggleSwitch = find.byKey(const ValueKey('switch_category_time_window'));
      await tester.ensureVisible(toggleSwitch);
      await tester.tap(toggleSwitch);
      await tester.pumpAndSettle();

      expect(find.byKey(const ValueKey('btn_category_start_time')), findsOneWidget);
      expect(find.byKey(const ValueKey('btn_category_end_time')), findsOneWidget);
      expect(find.text('15:00 Uhr'), findsOneWidget);
      expect(find.text('19:00 Uhr'), findsOneWidget);

      await tester.tap(find.byKey(const ValueKey('btn_save_category')));
      await tester.pumpAndSettle();

      final saved = repo.state.categories.firstWhere((c) => c.name == 'Abendspiele');
      expect(saved.timeWindowEnabled, isTrue);
      expect(saved.allowedStartHour, 15);
      expect(saved.allowedStartMinute, 0);
      expect(saved.allowedEndHour, 19);
      expect(saved.allowedEndMinute, 0);
      expect(saved.allowedTimeWindowFormatted, '15:00 – 19:00');
      expect(find.byKey(ValueKey('badge_time_window_${saved.id}')), findsOneWidget);
      expect(find.text('🕒 15:00 – 19:00'), findsOneWidget);

      final catsPayload = savedPayload?['categories'] as List<dynamic>;
      final savedJson = catsPayload
          .map((e) => Map<String, dynamic>.from(e as Map))
          .firstWhere((c) => c['name'] == 'Abendspiele');
      expect(savedJson['timeWindowEnabled'], isTrue);
      expect(savedJson['allowedStartHour'], 15);
      expect(savedJson['allowedEndHour'], 19);
    });
  });

  group('Per-Day Category Limits Model & Repository Tests', () {
    test('dailyLimitsByDay JSON round-trip, backward compatibility, and validation', () {
      const rule = AppCategoryRule(
        id: 'cat-games',
        name: 'Games',
        packageNames: ['com.example.game'],
        dailyLimitMinutes: 30,
        dailyLimitsByDay: {
          1: 30,
          2: 30,
          3: 30,
          4: 30,
          5: 30,
          6: 60,
          7: 60,
        },
        timeWindowEnabled: true,
        allowedStartHour: 14,
        allowedStartMinute: 30,
        allowedEndHour: 19,
        allowedEndMinute: 0,
      );

      final json = rule.toJson();
      expect(json['dailyLimitsByDay'], {
        '1': 30,
        '2': 30,
        '3': 30,
        '4': 30,
        '5': 30,
        '6': 60,
        '7': 60,
      });
      expect(json['timeWindowEnabled'], isTrue);
      expect(json['allowedStartHour'], 14);
      expect(json['allowedStartMinute'], 30);

      final restored = AppCategoryRule.fromJson(json);
      expect(restored, equals(rule));
      expect(restored.hashCode, equals(rule.hashCode));
      expect(restored.dailyLimitsByDay, rule.dailyLimitsByDay);
      expect(restored.timeWindowEnabled, isTrue);
      expect(restored.allowedTimeWindowFormatted, '14:30 – 19:00');

      // Backward compatibility when dailyLimitsByDay is omitted
      final legacy = AppCategoryRule.fromJson({
        'id': 'cat-legacy',
        'name': 'Legacy',
        'dailyLimitMinutes': 45,
      });
      expect(legacy.dailyLimitsByDay, isEmpty);
      expect(legacy.hasPerDaySchedule, isFalse);
      expect(legacy.limitForDay(1), 45);
      expect(legacy.limitForDay(7), 45);

      // Validation: accepts string & int keys 1..7, allows 0, clamps >1440, drops invalid/negative/non-finite
      final sanitized = AppCategoryRule.fromJson({
        'id': 'cat-sanitized',
        'name': 'Sanitized',
        'dailyLimitMinutes': 30,
        'dailyLimitsByDay': {
          '0': 20, // invalid day
          '1': 0, // valid: 0 = blocked
          2: 45, // int key valid
          '3': -10, // negative ignored
          '4': 2000, // clamped to 1440
          '5': double.nan, // non-finite ignored
          '6': double.infinity, // non-finite ignored
          '8': 60, // invalid day
          'mon': 30, // non-numeric key ignored
          '7': '90', // numeric string value accepted
        },
      });
      expect(sanitized.dailyLimitsByDay, {
        1: 0,
        2: 45,
        4: 1440,
        7: 90,
      });

      // fromJson also guards non-finite dailyLimitMinutes & perAppLimitsMinutes
      final nonFiniteDaily = AppCategoryRule.fromJson({
        'id': 'cat-nan',
        'name': 'NaN Daily',
        'dailyLimitMinutes': double.nan,
        'perAppLimitsMinutes': {'com.example.a': double.infinity},
      });
      expect(nonFiniteDaily.dailyLimitMinutes, 60);
      expect(nonFiniteDaily.perAppLimitsMinutes, isEmpty);

      // toJson sanitizes dailyLimitsByDay: keeps keys 1..7, drops negative, clamps 0..1440, sorts keys
      const dirty = AppCategoryRule(
        id: 'cat-dirty',
        name: 'Dirty',
        dailyLimitMinutes: 30,
        dailyLimitsByDay: {
          7: 2000,
          0: 45,
          3: -5,
          1: 0,
          8: 60,
          2: 30,
        },
      );
      final dirtyJson = dirty.toJson()['dailyLimitsByDay'] as Map<String, int>;
      expect(dirtyJson, {'1': 0, '2': 30, '7': 1440});
      expect(dirtyJson.keys.toList(), ['1', '2', '7']);
    });

    test('limitForDay, todayDailyLimitMinutes, hasPerDaySchedule, isWeekdayWeekendSplit, maxDailyLimitMinutes', () {
      const splitRule = AppCategoryRule(
        id: 'cat-split',
        name: 'Spiele',
        dailyLimitMinutes: 30,
        dailyLimitsByDay: {1: 30, 2: 30, 3: 30, 4: 30, 5: 30, 6: 60, 7: 60},
      );
      expect(splitRule.hasPerDaySchedule, isTrue);
      expect(splitRule.isWeekdayWeekendSplit, isTrue);
      expect(splitRule.maxDailyLimitMinutes, 60);
      expect(splitRule.todayDailyLimitMinutes(weekday: 3), 30);
      expect(splitRule.todayDailyLimitMinutes(weekday: 6), 60);

      // Uniform map resolves to single limit -> hasPerDaySchedule is false
      const uniformMapRule = AppCategoryRule(
        id: 'cat-uniform',
        name: 'Uniform',
        dailyLimitMinutes: 60,
        dailyLimitsByDay: {1: 30, 2: 30, 3: 30, 4: 30, 5: 30, 6: 30, 7: 30},
      );
      expect(uniformMapRule.hasPerDaySchedule, isFalse);
      expect(uniformMapRule.isWeekdayWeekendSplit, isFalse);
      expect(uniformMapRule.limitForDay(2), 30);

      // Partial map differing from fallback dailyLimitMinutes -> hasPerDaySchedule is true
      const partialRule = AppCategoryRule(
        id: 'cat-partial',
        name: 'Partial',
        dailyLimitMinutes: 30,
        dailyLimitsByDay: {6: 60},
      );
      expect(partialRule.hasPerDaySchedule, isTrue);
      expect(partialRule.isWeekdayWeekendSplit, isFalse);
      expect(partialRule.limitForDay(1), 30);
      expect(partialRule.limitForDay(6), 60);
      expect(partialRule.limitForDay(7), 30);
      expect(partialRule.maxDailyLimitMinutes, 60);
    });

    test('0-minute day reports isLimitReached=true, usageProgress=1.0, and allows bonus/Time Bank override', () {
      final today = DateTime.now().weekday;
      final blockedToday = AppCategoryRule(
        id: 'cat-zero',
        name: 'Zero Today',
        dailyLimitMinutes: 30,
        dailyLimitsByDay: {today: 0},
        usedMinutes: 0,
      );

      expect(blockedToday.todayDailyLimitMinutes(), 0);
      expect(blockedToday.totalAllowedMinutes, 0);
      expect(blockedToday.isLimitReached, isTrue);
      expect(blockedToday.usageProgress, 1.0);
      expect(blockedToday.dailyLimitFormatted, '0 Min.');
      expect(blockedToday.localizedDailyLimitFormatted(const AppStringsEn()), '0 min');
      expect(blockedToday.effectiveTotalAllowedMinutes(0), 0);
      expect(blockedToday.effectiveIsLimitReached(0), isTrue);
      expect(blockedToday.effectiveUsageProgress(0), 1.0);

      // Global Time Bank bonus unlocks time even on a 0-minute day
      expect(blockedToday.effectiveTotalAllowedMinutes(15), 15);
      expect(blockedToday.effectiveIsLimitReached(15), isFalse);
      expect(blockedToday.effectiveUsageProgress(15), 0.0);

      // Category bonus unlocks time too
      final withBonus = blockedToday.copyWith(bonusMinutes: 15);
      expect(withBonus.totalAllowedMinutes, 15);
      expect(withBonus.isLimitReached, isFalse);
      expect(withBonus.usageProgress, 0.0);
    });

    test('copyWith and equality compare dailyLimitsByDay by value regardless of key order', () {
      const a = AppCategoryRule(
        id: 'cat-eq',
        name: 'Eq',
        dailyLimitMinutes: 30,
        dailyLimitsByDay: {1: 30, 6: 60},
      );
      const b = AppCategoryRule(
        id: 'cat-eq',
        name: 'Eq',
        dailyLimitMinutes: 30,
        dailyLimitsByDay: {6: 60, 1: 30},
      );
      expect(a, equals(b));
      expect(a.hashCode, equals(b.hashCode));

      final modified = a.copyWith(dailyLimitsByDay: const {1: 30, 6: 90});
      expect(modified, isNot(equals(a)));
      expect(modified.dailyLimitsByDay, {1: 30, 6: 90});
      expect(modified.toString(), contains('dailyLimitsByDay'));
    });

    test('AppLimitsRepository fetchRules, saveRules, saveCategory rollback, and SharedPreferences cache preserve dailyLimitsByDay', () async {
      SharedPreferences.setMockInitialValues({});
      const token = 'token-per-day';
      Map<String, dynamic>? savedPayload;
      var failSetRules = false;

      final mockClient = MockClient((request) async {
        if (request.url.path == '/get_app_rules') {
          return http.Response(
            jsonEncode({
              'status': 'success',
              'rules': {
                'blacklistedPackages': [],
                'categories': [
                  {
                    'id': 'cat-games',
                    'name': 'Spiele',
                    'packages': ['com.roblox.client'],
                    'dailyMinutes': 30,
                    'dailyLimitsByDay': {
                      '1': 30,
                      '2': 30,
                      '3': 30,
                      '4': 30,
                      '5': 30,
                      '6': 60,
                      '7': 60,
                    },
                    'timeWindowEnabled': true,
                    'allowedStartHour': 15,
                    'allowedStartMinute': 0,
                    'allowedEndHour': 19,
                    'allowedEndMinute': 0,
                  },
                ],
              },
              'bonusMinutes': {'cat-games': 10},
              'categoryUsageSeconds': {'cat-games': 600},
            }),
            200,
          );
        }
        if (request.url.path == '/set_app_rules') {
          if (failSetRules) {
            return http.Response('Server error', 500);
          }
          savedPayload = jsonDecode(request.body) as Map<String, dynamic>;
          return http.Response(jsonEncode({'status': 'success'}), 200);
        }
        return http.Response('{}', 200);
      });

      final repo = AppLimitsRepository(httpClient: mockClient);
      final fetched = await repo.fetchRules(token, localIpAddress: '192.168.1.50');
      expect(fetched, isTrue);

      final cat = repo.state.categories.firstWhere((c) => c.id == 'cat-games');
      expect(cat.dailyLimitsByDay, {1: 30, 2: 30, 3: 30, 4: 30, 5: 30, 6: 60, 7: 60});
      expect(cat.timeWindowEnabled, isTrue);
      expect(cat.bonusMinutes, 10);
      expect(cat.usedMinutes, 10);

      // Save rules back to LAN and cache
      final saved = await repo.saveRules(token, localIpAddress: '192.168.1.50');
      expect(saved, isTrue);
      final sentCats = savedPayload!['categories'] as List;
      expect(sentCats.first['dailyLimitsByDay'], {
        '1': 30,
        '2': 30,
        '3': 30,
        '4': 30,
        '5': 30,
        '6': 60,
        '7': 60,
      });

      // Failing saveCategory rolls back state and cache to previous dailyLimitsByDay
      failSetRules = true;
      final attemptedUpdate = cat.copyWith(
        dailyLimitsByDay: const {1: 0, 2: 0, 3: 0, 4: 0, 5: 0, 6: 120, 7: 120},
      );
      final saveCategoryOk = await repo.saveCategory(
        token,
        attemptedUpdate,
        localIpAddress: '192.168.1.50',
      );
      expect(saveCategoryOk, isFalse);
      final rolledBack = repo.state.categories.firstWhere((c) => c.id == 'cat-games');
      expect(rolledBack.dailyLimitsByDay, {1: 30, 2: 30, 3: 30, 4: 30, 5: 30, 6: 60, 7: 60});

      // Fresh repository loads dailyLimitsByDay from SharedPreferences cache
      final freshRepo = AppLimitsRepository(httpClient: mockClient);
      await freshRepo.loadCache(token);
      final cachedCat = freshRepo.state.categories.firstWhere((c) => c.id == 'cat-games');
      expect(cachedCat.dailyLimitsByDay, {1: 30, 2: 30, 3: 30, 4: 30, 5: 30, 6: 60, 7: 60});
      expect(cachedCat.timeWindowEnabled, isTrue);
    });
  });

  group('Per-Day Category Limits Widget Tests', () {
    testWidgets('Creating a category with Weekdays & Weekend mode saves Mon-Fri 30m / Sat-Sun 60m', (tester) async {
      final mockClient = MockClient((_) async => http.Response('{}', 200));
      final repo = AppLimitsRepository(httpClient: mockClient);
      repo.state = repo.state.copyWith(categories: const []);

      await tester.pumpWidget(
        buildTestScreen(appLimitsRepo: repo, localIpAddress: '192.168.1.100'),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('tab_categories')));
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('btn_new_category')));
      await tester.pumpAndSettle();

      await tester.enterText(
        find.byKey(const ValueKey('input_category_name')),
        'Wochen-Spiele',
      );
      await tester.pumpAndSettle();

      // Switch to Weekdays & Weekend mode
      await tester.tap(find.byKey(const ValueKey('schedule_mode_weekday_weekend')));
      await tester.pumpAndSettle();

      // Tap 30m for weekdays and 60m for weekend
      final wdChip30 = find.byKey(const ValueKey('chip_weekday_limit_30'));
      await tester.ensureVisible(wdChip30);
      await tester.tap(wdChip30);
      await tester.pumpAndSettle();

      final weChip60 = find.byKey(const ValueKey('chip_weekend_limit_60'));
      await tester.ensureVisible(weChip60);
      await tester.tap(weChip60);
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('btn_save_category')));
      await tester.pumpAndSettle();

      final saved = repo.state.categories.firstWhere((c) => c.name == 'Wochen-Spiele');
      expect(saved.dailyLimitMinutes, 30);
      expect(saved.dailyLimitsByDay, {
        1: 30,
        2: 30,
        3: 30,
        4: 30,
        5: 30,
        6: 60,
        7: 60,
      });

      // Category card shows Mon-Fri / Sat-Sun summary badge
      expect(find.byKey(ValueKey('schedule_summary_${saved.id}')), findsOneWidget);
      expect(find.text('Mo–Fr: 30 Min. · Sa–So: 60 Min.'), findsOneWidget);
    });

    testWidgets('Editing an existing Weekdays & Weekend category pre-fills mode and preserves allowed time window', (tester) async {
      final mockClient = MockClient((_) async => http.Response('{}', 200));
      final repo = AppLimitsRepository(httpClient: mockClient);
      repo.state = repo.state.copyWith(
        categories: const [
          AppCategoryRule(
            id: 'cat-ww',
            name: 'Spiele',
            dailyLimitMinutes: 30,
            dailyLimitsByDay: {1: 30, 2: 30, 3: 30, 4: 30, 5: 30, 6: 60, 7: 60},
            timeWindowEnabled: true,
            allowedStartHour: 15,
            allowedStartMinute: 0,
            allowedEndHour: 19,
            allowedEndMinute: 0,
          ),
        ],
      );

      await tester.pumpWidget(
        buildTestScreen(appLimitsRepo: repo, localIpAddress: '192.168.1.100'),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('tab_categories')));
      await tester.pumpAndSettle();

      // Both time window badge and weekday/weekend summary render together harmoniously
      expect(find.byKey(const ValueKey('badge_time_window_cat-ww')), findsOneWidget);
      expect(find.byKey(const ValueKey('schedule_summary_cat-ww')), findsOneWidget);

      await tester.tap(find.byKey(const ValueKey('btn_edit_category_cat-ww')));
      await tester.pumpAndSettle();

      // Should open directly in Weekdays & Weekend mode with 30 and 60 prefilled
      final wdField = tester.widget<TextField>(
        find.byKey(const ValueKey('input_weekday_limit_minutes')),
      );
      final weField = tester.widget<TextField>(
        find.byKey(const ValueKey('input_weekend_limit_minutes')),
      );
      expect(wdField.controller?.text, '30');
      expect(weField.controller?.text, '60');

      // Update weekend to 90 via text input and save
      await tester.enterText(
        find.byKey(const ValueKey('input_weekend_limit_minutes')),
        '90',
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('btn_save_category')));
      await tester.pumpAndSettle();

      final updated = repo.state.categories.firstWhere((c) => c.id == 'cat-ww');
      expect(updated.dailyLimitsByDay, {
        1: 30,
        2: 30,
        3: 30,
        4: 30,
        5: 30,
        6: 90,
        7: 90,
      });
      expect(updated.timeWindowEnabled, isTrue);
      expect(updated.allowedTimeWindowFormatted, '15:00 – 19:00');
    });

    testWidgets('Creating a category in Custom per day mode supports steppers and 0-minute days', (tester) async {
      final mockClient = MockClient((_) async => http.Response('{}', 200));
      final repo = AppLimitsRepository(httpClient: mockClient);
      repo.state = repo.state.copyWith(categories: const []);

      await tester.pumpWidget(
        buildTestScreen(appLimitsRepo: repo, localIpAddress: '192.168.1.100'),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('tab_categories')));
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('btn_new_category')));
      await tester.pumpAndSettle();

      await tester.enterText(
        find.byKey(const ValueKey('input_category_name')),
        'Individuell-Plan',
      );
      await tester.pumpAndSettle();

      // Switch to Custom per day mode
      await tester.tap(find.byKey(const ValueKey('schedule_mode_custom')));
      await tester.pumpAndSettle();

      // Set Monday (day 1) to 0 min
      final day1Input = find.byKey(const ValueKey('input_day_limit_1'));
      await tester.ensureVisible(day1Input);
      await tester.enterText(day1Input, '0');
      await tester.pumpAndSettle();

      // Shows "Aus" badge for day 1
      expect(find.byKey(const ValueKey('badge_day_off_1')), findsOneWidget);

      // Tap +15 on Sunday (day 7): default 60 -> 75
      final day7Plus = find.byKey(const ValueKey('btn_day_plus_7'));
      await tester.ensureVisible(day7Plus);
      await tester.tap(day7Plus);
      await tester.pumpAndSettle();

      // Tap -15 on Tuesday (day 2): default 60 -> 45
      final day2Minus = find.byKey(const ValueKey('btn_day_minus_2'));
      await tester.ensureVisible(day2Minus);
      await tester.tap(day2Minus);
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('btn_save_category')));
      await tester.pumpAndSettle();

      final saved = repo.state.categories.firstWhere((c) => c.name == 'Individuell-Plan');
      expect(saved.dailyLimitsByDay, {
        1: 0,
        2: 45,
        3: 60,
        4: 60,
        5: 60,
        6: 60,
        7: 75,
      });
    });

    testWidgets('Category card displays blocked-today badge when today limit is 0 and custom day chips', (tester) async {
      final mockClient = MockClient((_) async => http.Response('{}', 200));
      final repo = AppLimitsRepository(httpClient: mockClient);
      final today = DateTime.now().weekday;
      final otherDay = today == 7 ? 1 : today + 1;
      final map = {
        for (var d = 1; d <= 7; d++) d: d == today ? 0 : (d == otherDay ? 45 : 30),
      };

      repo.state = repo.state.copyWith(
        categories: [
          AppCategoryRule(
            id: 'cat-blocked-today',
            name: 'Nur Wochenende',
            dailyLimitMinutes: 30,
            dailyLimitsByDay: map,
            usedMinutes: 0,
          ),
        ],
      );

      await tester.pumpWidget(
        buildTestScreen(appLimitsRepo: repo, localIpAddress: '192.168.1.100'),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('tab_categories')));
      await tester.pumpAndSettle();

      expect(
        find.byKey(const ValueKey('badge_blocked_today_cat-blocked-today')),
        findsOneWidget,
      );
      expect(find.text('Heute gesperrt'), findsOneWidget);
      expect(
        find.byKey(const ValueKey('schedule_summary_cat-blocked-today')),
        findsOneWidget,
      );
    });

    testWidgets('Per-app cap warning compares against max daily pool across per-day schedule', (tester) async {
      final mockClient = MockClient((_) async => http.Response('{}', 200));
      final repo = AppLimitsRepository(httpClient: mockClient);
      repo.state = repo.state.copyWith(
        installedApps: const [
          InstalledAppInfo(packageName: 'com.roblox.client', appName: 'Roblox'),
        ],
        categories: const [
          AppCategoryRule(
            id: 'cat-ww-cap',
            name: 'Spiele',
            packageNames: ['com.roblox.client'],
            dailyLimitMinutes: 30,
            dailyLimitsByDay: {1: 30, 2: 30, 3: 30, 4: 30, 5: 30, 6: 60, 7: 60},
            perAppLimitsMinutes: {'com.roblox.client': 45},
          ),
        ],
      );

      await tester.pumpWidget(
        buildTestScreen(appLimitsRepo: repo, localIpAddress: '192.168.1.100'),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('tab_categories')));
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('btn_edit_category_cat-ww-cap')));
      await tester.pumpAndSettle();

      // 45 <= max(30, 60) -> should NOT show warning
      expect(find.textContaining('liegt über dem Pool'), findsNothing);

      // Lower weekend limit to 40 -> now max(30, 40) = 40 < 45 -> warning appears against 40
      await tester.enterText(
        find.byKey(const ValueKey('input_weekend_limit_minutes')),
        '40',
      );
      await tester.pumpAndSettle();

      expect(
        find.text('Hinweis: App-Limit (45 Min.) liegt über dem Pool (40 Min.); effektiv max. 40 Min.'),
        findsOneWidget,
      );
    });

    testWidgets('Editing a rule with uniform dailyLimitsByDay preserves resolved limit instead of dailyLimitMinutes fallback', (tester) async {
      final mockClient = MockClient((_) async => http.Response('{}', 200));
      final repo = AppLimitsRepository(httpClient: mockClient);
      repo.state = repo.state.copyWith(
        categories: const [
          AppCategoryRule(
            id: 'cat-uniform-30',
            name: 'Uniform 30',
            dailyLimitMinutes: 60,
            dailyLimitsByDay: {1: 30, 2: 30, 3: 30, 4: 30, 5: 30, 6: 30, 7: 30},
          ),
          AppCategoryRule(
            id: 'cat-uniform-0',
            name: 'Uniform 0',
            dailyLimitMinutes: 60,
            dailyLimitsByDay: {1: 0, 2: 0, 3: 0, 4: 0, 5: 0, 6: 0, 7: 0},
          ),
        ],
      );

      await tester.pumpWidget(
        buildTestScreen(appLimitsRepo: repo, localIpAddress: '192.168.1.100'),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('tab_categories')));
      await tester.pumpAndSettle();

      // 1. Edit uniform 30 rule -> should open in Every day mode with 30 (not 60)
      await tester.tap(find.byKey(const ValueKey('btn_edit_category_cat-uniform-30')));
      await tester.pumpAndSettle();

      final poolField = tester.widget<TextField>(
        find.byKey(const ValueKey('input_pool_limit_minutes')),
      );
      expect(poolField.controller?.text, '30');

      await tester.tap(find.byKey(const ValueKey('btn_save_category')));
      await tester.pumpAndSettle();

      final saved30 = repo.state.categories.firstWhere((c) => c.id == 'cat-uniform-30');
      expect(saved30.dailyLimitMinutes, 30);
      expect(saved30.dailyLimitsByDay, isEmpty);

      // 2. Edit uniform 0 rule -> should open in Custom mode with all 7 days prefilled to 0
      final editZeroBtn = find.byKey(const ValueKey('btn_edit_category_cat-uniform-0'));
      await tester.ensureVisible(editZeroBtn);
      await tester.tap(editZeroBtn);
      await tester.pumpAndSettle();

      for (var d = 1; d <= 7; d++) {
        final dayField = tester.widget<TextFormField>(
          find.byKey(ValueKey('input_day_limit_$d')),
        );
        expect(dayField.controller?.text, '0');
      }

      await tester.tap(find.byKey(const ValueKey('btn_save_category')));
      await tester.pumpAndSettle();

      final saved0 = repo.state.categories.firstWhere((c) => c.id == 'cat-uniform-0');
      expect(saved0.dailyLimitMinutes, 0);
      expect(saved0.dailyLimitsByDay, isEmpty);
    });

    testWidgets('Category editor modal renders cleanly in both light and dark themes', (tester) async {
      final mockClient = MockClient((_) async => http.Response('{}', 200));

      for (final theme in [
        ThemeData(useMaterial3: true, brightness: Brightness.light),
        ThemeData(useMaterial3: true, brightness: Brightness.dark),
      ]) {
        final repo = AppLimitsRepository(httpClient: mockClient);
        repo.state = repo.state.copyWith(
          categories: const [
            AppCategoryRule(
              id: 'cat-theme',
              name: 'Theme Check',
              dailyLimitMinutes: 30,
              dailyLimitsByDay: {1: 30, 2: 30, 3: 30, 4: 30, 5: 30, 6: 60, 7: 60},
              timeWindowEnabled: true,
              allowedStartHour: 15,
              allowedEndHour: 19,
            ),
          ],
        );

        await tester.pumpWidget(
          MultiProvider(
            providers: [
              ChangeNotifierProvider<AppLimitsRepository>.value(value: repo),
              ChangeNotifierProvider<VolumeRepository>.value(value: VolumeRepository()),
            ],
            child: MaterialApp(
              theme: theme,
              home: AppLimitsScreen(
                device: testDevice,
                localIpAddress: '192.168.1.100',
              ),
            ),
          ),
        );
        await tester.pumpAndSettle();

        await tester.tap(find.byKey(const ValueKey('tab_categories')));
        await tester.pumpAndSettle();

        await tester.tap(find.byKey(const ValueKey('btn_edit_category_cat-theme')));
        await tester.pumpAndSettle();

        // Switch through all 3 modes cleanly without overflow or exception
        expect(find.byKey(const ValueKey('input_weekday_limit_minutes')), findsOneWidget);
        await tester.tap(find.byKey(const ValueKey('schedule_mode_custom')));
        await tester.pumpAndSettle();
        expect(find.byKey(const ValueKey('input_day_limit_1')), findsOneWidget);

        await tester.tap(find.byKey(const ValueKey('schedule_mode_every_day')));
        await tester.pumpAndSettle();
        expect(find.byKey(const ValueKey('input_pool_limit_minutes')), findsOneWidget);

        await tester.tap(find.byKey(const ValueKey('btn_save_category')));
        await tester.pumpAndSettle();
        expect(tester.takeException(), isNull);
      }
    });
  });
}
