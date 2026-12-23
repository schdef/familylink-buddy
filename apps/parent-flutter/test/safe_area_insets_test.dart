import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:provider/provider.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:parent_app/alarm_clock/alarm_clock_repository.dart';
import 'package:parent_app/alarm_clock/alarm_clock_screen.dart';
import 'package:parent_app/app_limits/app_limits_model.dart';
import 'package:parent_app/app_limits/app_limits_repository.dart';
import 'package:parent_app/app_limits/app_limits_screen.dart';
import 'package:parent_app/bedtime/bedtime_repository.dart';
import 'package:parent_app/bedtime/bedtime_schedule_screen.dart';
import 'package:parent_app/l10n/app_strings.dart';
import 'package:parent_app/pairing/device_list_screen.dart';
import 'package:parent_app/pairing/pairing_repository.dart';
import 'package:parent_app/time_bank/time_bank_activity_screen.dart';
import 'package:parent_app/time_bank/time_bank_repository.dart';
import 'package:parent_app/time_bank/time_bank_tasks_screen.dart';
import 'package:parent_app/volume/volume_repository.dart';

class _FakePairingRepository extends PairingRepository {
  final List<PairedDevice> devices;

  _FakePairingRepository(this.devices);

  @override
  Future<List<PairedDevice>> loadPairedDevices() async => List.of(devices);

  @override
  Future<List<PairedDevice>> loadAllPairedDevices() async => List.of(devices);

  @override
  Future<PairedDevice?> loadPairedDevice() async =>
      devices.isNotEmpty ? devices.first : null;

  @override
  Future<bool> verifyDeviceConnectivity(
    String ip,
    int port,
    String token, {
    http.Client? client,
    Duration timeout = const Duration(seconds: 7),
  }) async =>
      true;
}

void main() {
  const double viewportWidth = 412.0;
  const double viewportHeight = 800.0;
  const double statusBarHeight = 24.0;
  const double navBarHeight = 48.0;
  const double keyboardHeight = 280.0;

  const phoneClosedKeyboardMediaQuery = MediaQueryData(
    size: Size(viewportWidth, viewportHeight),
    padding: EdgeInsets.only(top: statusBarHeight, bottom: navBarHeight),
    viewPadding: EdgeInsets.only(top: statusBarHeight, bottom: navBarHeight),
  );

  const phoneOpenKeyboardMediaQuery = MediaQueryData(
    size: Size(viewportWidth, viewportHeight),
    padding: EdgeInsets.only(top: statusBarHeight, bottom: 0),
    viewPadding: EdgeInsets.only(top: statusBarHeight, bottom: navBarHeight),
    viewInsets: EdgeInsets.only(bottom: keyboardHeight),
  );

  final testDevice = PairedDevice(
    id: 'tablet-safearea-1',
    name: 'Kids Tablet',
    token: 'sec_safearea_token',
    localIpAddress: '192.168.1.99',
    lastSeen: DateTime(2026, 12, 23, 12, 0),
  );

  MockClient createNoOpMockClient() {
    return MockClient((request) async {
      return http.Response(jsonEncode({'status': 'ok'}), 200);
    });
  }

  Widget wrapWithViewport({
    required Widget child,
    MediaQueryData mediaQuery = phoneClosedKeyboardMediaQuery,
    List<ChangeNotifierProvider>? providers,
  }) {
    final app = MaterialApp(
      theme: ThemeData(
        brightness: Brightness.dark,
        primaryColor: const Color(0xFF6366F1),
        scaffoldBackgroundColor: const Color(0xFF0F172A),
        colorScheme: const ColorScheme.dark(
          primary: Color(0xFF6366F1),
          secondary: Color(0xFF8B5CF6),
          surface: Color(0xFF1E293B),
        ),
        useMaterial3: true,
      ),
      builder: (context, widget) => MediaQuery(
        data: mediaQuery,
        child: widget!,
      ),
      home: child,
    );

    if (providers != null && providers.isNotEmpty) {
      return MultiProvider(providers: providers, child: app);
    }
    return app;
  }

  void configurePhoneViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(viewportWidth, viewportHeight);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(() {
      tester.view.resetPhysicalSize();
      tester.view.resetDevicePixelRatio();
    });
  }

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    AppStrings.manualLocale = const Locale('en');
  });

  tearDown(() {
    AppStrings.manualLocale = null;
  });

  group('Modal Bottom Sheets SafeArea & Virtual Navigation Bar Tests', () {
    testWidgets(
      'CategoryEditorModal keeps Save button strictly above 48dp nav bar and input below status bar (keyboard closed)',
      (tester) async {
        configurePhoneViewport(tester);

        final appLimitsRepo = AppLimitsRepository(
          httpClient: createNoOpMockClient(),
        );
        appLimitsRepo.state = const AppLimitsState(
          installedApps: [
            InstalledAppInfo(packageName: 'com.roblox.client', appName: 'Roblox'),
            InstalledAppInfo(packageName: 'com.mojang.minecraftpe', appName: 'Minecraft'),
            InstalledAppInfo(packageName: 'com.google.android.youtube', appName: 'YouTube'),
            InstalledAppInfo(packageName: 'com.netflix.mediaclient', appName: 'Netflix'),
            InstalledAppInfo(packageName: 'com.disney.disneyplus', appName: 'Disney+'),
            InstalledAppInfo(packageName: 'com.supercell.brawlstars', appName: 'Brawl Stars'),
          ],
          categories: [],
        );

        await tester.pumpWidget(
          wrapWithViewport(
            mediaQuery: phoneClosedKeyboardMediaQuery,
            providers: [
              ChangeNotifierProvider<AppLimitsRepository>.value(value: appLimitsRepo),
              ChangeNotifierProvider<VolumeRepository>(create: (_) => VolumeRepository()),
            ],
            child: AppLimitsScreen(
              device: testDevice,
              localIpAddress: testDevice.localIpAddress,
            ),
          ),
        );
        await tester.pumpAndSettle();

        // Switch to Categories tab and open Category Editor modal
        await tester.tap(find.byKey(const ValueKey('tab_categories')));
        await tester.pumpAndSettle();

        await tester.tap(find.byKey(const ValueKey('btn_new_category')));
        await tester.pumpAndSettle();

        final saveFinder = find.byKey(const Key('btn_save_category'));
        final nameInputFinder = find.byKey(const Key('input_category_name'));

        expect(saveFinder, findsOneWidget);
        expect(nameInputFinder, findsOneWidget);

        final saveBottom = tester.getBottomRight(saveFinder).dy;
        final inputTop = tester.getTopLeft(nameInputFinder).dy;

        expect(
          saveBottom,
          lessThanOrEqualTo(viewportHeight - navBarHeight),
          reason: 'Save button must sit strictly above the 48dp virtual navigation bar',
        );
        expect(
          inputTop,
          greaterThanOrEqualTo(statusBarHeight),
          reason: 'Category name input must sit below the 24dp status bar',
        );

        appLimitsRepo.stopPolling();
      },
    );

    testWidgets(
      'CategoryEditorModal keeps Save button strictly above keyboard with zero overflow or double padding (keyboard open)',
      (tester) async {
        configurePhoneViewport(tester);

        final appLimitsRepo = AppLimitsRepository(
          httpClient: createNoOpMockClient(),
        );
        appLimitsRepo.state = const AppLimitsState(
          installedApps: [
            InstalledAppInfo(packageName: 'com.roblox.client', appName: 'Roblox'),
            InstalledAppInfo(packageName: 'com.mojang.minecraftpe', appName: 'Minecraft'),
            InstalledAppInfo(packageName: 'com.google.android.youtube', appName: 'YouTube'),
          ],
          categories: [],
        );

        await tester.pumpWidget(
          wrapWithViewport(
            mediaQuery: phoneOpenKeyboardMediaQuery,
            providers: [
              ChangeNotifierProvider<AppLimitsRepository>.value(value: appLimitsRepo),
              ChangeNotifierProvider<VolumeRepository>(create: (_) => VolumeRepository()),
            ],
            child: AppLimitsScreen(
              device: testDevice,
              localIpAddress: testDevice.localIpAddress,
            ),
          ),
        );
        await tester.pumpAndSettle();

        await tester.tap(find.byKey(const ValueKey('tab_categories')));
        await tester.pumpAndSettle();

        await tester.tap(find.byKey(const ValueKey('btn_new_category')));
        await tester.pumpAndSettle();

        expect(tester.takeException(), isNull);

        final saveFinder = find.byKey(const Key('btn_save_category'));
        final nameInputFinder = find.byKey(const Key('input_category_name'));
        expect(saveFinder, findsOneWidget);
        expect(nameInputFinder, findsOneWidget);

        final saveBottom = tester.getBottomRight(saveFinder).dy;
        final inputTop = tester.getTopLeft(nameInputFinder).dy;

        expect(
          saveBottom,
          lessThanOrEqualTo(viewportHeight - keyboardHeight),
          reason: 'Save button must sit strictly above the 280dp keyboard',
        );
        // Verify no double padding (should sit ~12px above keyboard, not 12+48=60px)
        expect(
          saveBottom,
          greaterThan(viewportHeight - keyboardHeight - 40),
          reason: 'Save button should not be double-padded by nav bar when keyboard is open',
        );
        expect(
          inputTop,
          greaterThanOrEqualTo(statusBarHeight),
          reason: 'Category name input must stay below status bar when keyboard is open',
        );

        appLimitsRepo.stopPolling();
      },
    );

    testWidgets(
      'SearchableAppChecklistModal keeps Done button strictly above 48dp nav bar (keyboard closed)',
      (tester) async {
        configurePhoneViewport(tester);

        final appLimitsRepo = AppLimitsRepository(
          httpClient: createNoOpMockClient(),
        );
        appLimitsRepo.state = const AppLimitsState(
          installedApps: [
            InstalledAppInfo(packageName: 'com.roblox.client', appName: 'Roblox'),
            InstalledAppInfo(packageName: 'com.mojang.minecraftpe', appName: 'Minecraft'),
            InstalledAppInfo(packageName: 'com.google.android.youtube', appName: 'YouTube'),
            InstalledAppInfo(packageName: 'com.netflix.mediaclient', appName: 'Netflix'),
            InstalledAppInfo(packageName: 'com.disney.disneyplus', appName: 'Disney+'),
            InstalledAppInfo(packageName: 'com.supercell.brawlstars', appName: 'Brawl Stars'),
            InstalledAppInfo(packageName: 'com.zhiliaoapp.musically', appName: 'TikTok'),
          ],
        );

        await tester.pumpWidget(
          wrapWithViewport(
            mediaQuery: phoneClosedKeyboardMediaQuery,
            providers: [
              ChangeNotifierProvider<AppLimitsRepository>.value(value: appLimitsRepo),
              ChangeNotifierProvider<VolumeRepository>(create: (_) => VolumeRepository()),
            ],
            child: AppLimitsScreen(
              device: testDevice,
              localIpAddress: testDevice.localIpAddress,
            ),
          ),
        );
        await tester.pumpAndSettle();

        await tester.tap(find.byKey(const ValueKey('btn_add_blacklist')));
        await tester.pumpAndSettle();

        final doneFinder = find.byKey(const Key('btn_modal_done'));
        expect(doneFinder, findsOneWidget);

        final doneBottom = tester.getBottomRight(doneFinder).dy;
        expect(
          doneBottom,
          lessThanOrEqualTo(viewportHeight - navBarHeight),
          reason: 'Done button must sit strictly above the 48dp virtual navigation bar',
        );

        appLimitsRepo.stopPolling();
      },
    );
  });

  group('Scrollable Screens Dynamic Bottom Inset Padding Tests', () {
    testWidgets(
      'AppLimitsScreen tabs include 48dp bottom inset in SingleChildScrollView padding',
      (tester) async {
        configurePhoneViewport(tester);
        final appLimitsRepo = AppLimitsRepository(
          httpClient: createNoOpMockClient(),
        );

        await tester.pumpWidget(
          wrapWithViewport(
            mediaQuery: phoneClosedKeyboardMediaQuery,
            providers: [
              ChangeNotifierProvider<AppLimitsRepository>.value(value: appLimitsRepo),
              ChangeNotifierProvider<VolumeRepository>(create: (_) => VolumeRepository()),
            ],
            child: AppLimitsScreen(
              device: testDevice,
              localIpAddress: testDevice.localIpAddress,
            ),
          ),
        );
        await tester.pumpAndSettle();

        // Tab 1: Blacklist
        final blacklistScroll = tester.widget<SingleChildScrollView>(
          find.byType(SingleChildScrollView).first,
        );
        expect(
          (blacklistScroll.padding! as EdgeInsets).bottom,
          equals(16.0 + navBarHeight),
        );

        // Tab 2: Categories
        await tester.tap(find.byKey(const ValueKey('tab_categories')));
        await tester.pumpAndSettle();
        final categoriesScroll = tester.widget<SingleChildScrollView>(
          find.byType(SingleChildScrollView).first,
        );
        expect(
          (categoriesScroll.padding! as EdgeInsets).bottom,
          equals(16.0 + navBarHeight),
        );

        // Tab 3: App History
        await tester.tap(find.byKey(const ValueKey('tab_app_history')));
        await tester.pumpAndSettle();
        final historyScroll = tester.widget<SingleChildScrollView>(
          find.byType(SingleChildScrollView).first,
        );
        expect(
          (historyScroll.padding! as EdgeInsets).bottom,
          equals(16.0 + navBarHeight),
        );

        appLimitsRepo.stopPolling();
      },
    );

    testWidgets(
      'DeviceListScreen ListView includes FAB clearance + 48dp bottom inset',
      (tester) async {
        configurePhoneViewport(tester);
        final fakePairingRepo = _FakePairingRepository([testDevice]);

        await tester.pumpWidget(
          wrapWithViewport(
            mediaQuery: phoneClosedKeyboardMediaQuery,
            child: DeviceListScreen(
              repository: fakePairingRepo,
              autoRediscover: false,
            ),
          ),
        );
        await tester.pumpAndSettle();

        final listView = tester.widget<ListView>(find.byType(ListView).first);
        expect(
          (listView.padding! as EdgeInsets).bottom,
          equals(88.0 + navBarHeight),
        );
      },
    );

    testWidgets(
      'TimeBankTasksScreen Tasks and Rewards ListViews include FAB clearance + 48dp bottom inset',
      (tester) async {
        configurePhoneViewport(tester);
        final timeBankRepo = TimeBankRepository(
          httpClient: createNoOpMockClient(),
        );
        await timeBankRepo.createTask(
          testDevice.fcmToken,
          'Read 15 min',
          '📚',
          15,
          true,
          15,
        );
        await timeBankRepo.createReward(
          testDevice.fcmToken,
          'Movie night',
          '🍿',
          30,
        );

        await tester.pumpWidget(
          wrapWithViewport(
            mediaQuery: phoneClosedKeyboardMediaQuery,
            providers: [
              ChangeNotifierProvider<TimeBankRepository>.value(value: timeBankRepo),
            ],
            child: TimeBankTasksScreen(device: testDevice),
          ),
        );
        await tester.pumpAndSettle();

        // Tasks tab
        final tasksListView = tester.widget<ListView>(find.byType(ListView).first);
        expect(
          (tasksListView.padding! as EdgeInsets).bottom,
          equals(88.0 + navBarHeight),
        );

        // Rewards tab
        await tester.tap(find.byIcon(Icons.card_giftcard));
        await tester.pumpAndSettle();
        final rewardsListView = tester.widget<ListView>(find.byType(ListView).first);
        expect(
          (rewardsListView.padding! as EdgeInsets).bottom,
          equals(88.0 + navBarHeight),
        );
      },
    );

    testWidgets(
      'TimeBankActivityScreen ListView includes 48dp bottom inset',
      (tester) async {
        configurePhoneViewport(tester);
        final timeBankRepo = TimeBankRepository(
          httpClient: createNoOpMockClient(),
        );
        await timeBankRepo.adjustTimeCoins(
          testDevice.fcmToken,
          15,
          'Cleaned room',
          '🧹',
          localIpAddress: testDevice.localIpAddress,
        );

        await tester.pumpWidget(
          wrapWithViewport(
            mediaQuery: phoneClosedKeyboardMediaQuery,
            providers: [
              ChangeNotifierProvider<TimeBankRepository>.value(value: timeBankRepo),
              ChangeNotifierProvider<AppLimitsRepository>(
                create: (_) => AppLimitsRepository(httpClient: createNoOpMockClient()),
              ),
            ],
            child: TimeBankActivityScreen(device: testDevice),
          ),
        );
        await tester.pumpAndSettle();

        final listView = tester.widget<ListView>(find.byType(ListView).first);
        expect(
          (listView.padding! as EdgeInsets).bottom,
          equals(16.0 + navBarHeight),
        );
      },
    );

    testWidgets(
      'BedtimeScheduleScreen SingleChildScrollView includes 48dp bottom inset',
      (tester) async {
        configurePhoneViewport(tester);
        final bedtimeRepo = BedtimeRepository(
          httpClient: createNoOpMockClient(),
        );

        await tester.pumpWidget(
          wrapWithViewport(
            mediaQuery: phoneClosedKeyboardMediaQuery,
            providers: [
              ChangeNotifierProvider<BedtimeRepository>.value(value: bedtimeRepo),
              ChangeNotifierProvider<VolumeRepository>(create: (_) => VolumeRepository()),
            ],
            child: BedtimeScheduleScreen(
              device: testDevice,
              localIpAddress: testDevice.localIpAddress,
            ),
          ),
        );
        await tester.pumpAndSettle();

        final scrollView = tester.widget<SingleChildScrollView>(
          find.byType(SingleChildScrollView).first,
        );
        expect(
          (scrollView.padding! as EdgeInsets).bottom,
          equals(20.0 + navBarHeight),
        );

        bedtimeRepo.stopPolling();
      },
    );

    testWidgets(
      'AlarmClockScreen SingleChildScrollView includes 48dp bottom inset',
      (tester) async {
        configurePhoneViewport(tester);
        final alarmRepo = AlarmClockRepository(
          httpClient: createNoOpMockClient(),
        );

        await tester.pumpWidget(
          wrapWithViewport(
            mediaQuery: phoneClosedKeyboardMediaQuery,
            providers: [
              ChangeNotifierProvider<AlarmClockRepository>.value(value: alarmRepo),
              ChangeNotifierProvider<VolumeRepository>(create: (_) => VolumeRepository()),
            ],
            child: AlarmClockScreen(
              device: testDevice,
              localIpAddress: testDevice.localIpAddress,
            ),
          ),
        );
        await tester.pumpAndSettle();

        final scrollView = tester.widget<SingleChildScrollView>(
          find.byType(SingleChildScrollView).first,
        );
        expect(
          (scrollView.padding! as EdgeInsets).bottom,
          equals(20.0 + navBarHeight),
        );

        alarmRepo.stopPolling();
      },
    );
  });
}
