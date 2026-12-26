import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:parent_app/app_limits/app_limits_model.dart';
import 'package:parent_app/bedtime_alerts/bedtime_alert_models.dart';
import 'package:parent_app/bedtime_alerts/bedtime_alerts_card.dart';
import 'package:parent_app/bedtime_alerts/bedtime_alerts_repository.dart';
import 'package:parent_app/comms/chat_notification_service.dart';
import 'package:parent_app/l10n/app_strings.dart';
import 'package:parent_app/pairing/pairing_repository.dart';

Widget _wrapWithSafeArea(
  Widget child, {
  Brightness brightness = Brightness.dark,
  double bottomInset = 48.0,
}) {
  return MaterialApp(
    theme: ThemeData(
      useMaterial3: true,
      brightness: brightness,
      colorScheme: ColorScheme.fromSeed(
        seedColor: const Color(0xFF6366F1),
        brightness: brightness,
      ),
    ),
    builder: (context, appChild) => MediaQuery(
      data: MediaQueryData(
        size: const Size(412, 800),
        padding: EdgeInsets.only(bottom: bottomInset),
        viewPadding: EdgeInsets.only(bottom: bottomInset),
      ),
      child: appChild ?? const SizedBox.shrink(),
    ),
    home: Scaffold(
      body: SingleChildScrollView(
        padding: EdgeInsets.fromLTRB(16, 16, 16, 16 + bottomInset),
        child: child,
      ),
    ),
  );
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  final testDevice = PairedDevice(
    id: 'kid-tab-1',
    name: 'Emma Tablet',
    token: 'tok-kid-1',
    localIpAddress: '192.168.1.77',
    port: 8085,
    lastSeen: DateTime.now(),
  );

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    AppStrings.manualLocale = const Locale('en');
  });

  tearDown(() {
    AppStrings.manualLocale = null;
  });

  group('BedtimeAlertModels JSON Contract', () {
    test('BedtimeAlertConfig verbatim round-trip and defaults', () {
      const defaults = BedtimeAlertConfig();
      expect(defaults.enabled, isFalse);
      expect(defaults.schoolStartHour, 20);
      expect(defaults.schoolStartMinute, 30);
      expect(defaults.schoolEndHour, 7);
      expect(defaults.schoolEndMinute, 0);
      expect(defaults.weekendStartHour, 21);
      expect(defaults.weekendStartMinute, 30);
      expect(defaults.weekendEndHour, 8);
      expect(defaults.weekendEndMinute, 30);
      expect(defaults.tonightStartHour, 21);
      expect(defaults.tonightStartMinute, 30);
      expect(defaults.tonightEndHour, 8);
      expect(defaults.tonightEndMinute, 0);
      expect(defaults.holidayStartHour, 22);
      expect(defaults.holidayStartMinute, 0);
      expect(defaults.holidayEndHour, 9);
      expect(defaults.holidayEndMinute, 0);
      expect(defaults.gracePeriodSeconds, 120);
      expect(defaults.repeatIntervalSeconds, 300);

      // Verify bounds clamping aligns with Child Android BedtimeAlertModels.kt
      final clamped = BedtimeAlertConfig.fromJson({
        'gracePeriodSeconds': 5,
        'repeatIntervalSeconds': 9999,
      });
      expect(clamped.gracePeriodSeconds, 30);
      expect(clamped.repeatIntervalSeconds, 1800);
      final clampedOther = BedtimeAlertConfig.fromJson({
        'gracePeriodSeconds': 9999,
        'repeatIntervalSeconds': 10,
      });
      expect(clampedOther.gracePeriodSeconds, 600);
      expect(clampedOther.repeatIntervalSeconds, 60);

      const full = BedtimeAlertConfig(
        enabled: true,
        schoolStartHour: 20,
        schoolStartMinute: 15,
        schoolEndHour: 6,
        schoolEndMinute: 45,
        weekendStartHour: 22,
        weekendStartMinute: 0,
        weekendEndHour: 9,
        weekendEndMinute: 0,
        tonightOverrideActive: true,
        tonightOverrideDate: '2026-12-26',
        tonightStartHour: 22,
        tonightStartMinute: 30,
        tonightEndHour: 8,
        tonightEndMinute: 0,
        holidayEnabled: true,
        holidayStartDate: '2026-12-23',
        holidayEndDate: '2027-01-06',
        holidayStartHour: 21,
        holidayStartMinute: 45,
        holidayEndHour: 9,
        holidayEndMinute: 15,
        allowedPackages: ['com.spotify.music', 'com.audible.application'],
        gracePeriodSeconds: 180,
        repeatIntervalSeconds: 300,
      );

      final roundTripped = BedtimeAlertConfig.fromJson(full.toJson());
      expect(roundTripped, equals(full));
      expect(roundTripped.hashCode, full.hashCode);
      expect(roundTripped.isTonightOverrideForDate(DateTime(2026, 12, 26)), isTrue);
      expect(roundTripped.isTonightOverrideForDate(DateTime(2026, 12, 27)), isFalse);
    });

    test('BedtimeAlertEvent and SuggestedAudioApp round-trip', () {
      const event = BedtimeAlertEvent(
        id: 'evt-42',
        packageName: 'com.roblox.client',
        appName: 'Roblox',
        reason: BedtimeAlertEvent.reasonNonAllowedApp,
        activeDurationSeconds: 145,
        timestampMs: 1766784000000,
        delivered: true,
      );
      final eventBack = BedtimeAlertEvent.fromJson(event.toJson());
      expect(eventBack, equals(event));

      const app = SuggestedAudioApp(
        packageName: 'com.spotify.music',
        label: 'Spotify',
      );
      expect(SuggestedAudioApp.fromJson(app.toJson()), equals(app));
    });
  });

  group('BedtimeAlertsRepository', () {
    test('fetchConfig parses config, suggestedAudioApps, window & snooze state',
        () async {
      final prefs = await SharedPreferences.getInstance();
      final mockClient = MockClient((req) async {
        expect(req.url.path, '/bedtime_alerts/config');
        expect(req.headers['X-Buddy-Token'], 'tok-kid-1');
        return http.Response(
          jsonEncode({
            'status': 'success',
            'isCurrentlyInAlertWindow': true,
            'snoozedUntilMillis': 9999999999999,
            'config': {
              'enabled': true,
              'schoolStartHour': 20,
              'schoolStartMinute': 0,
              'schoolEndHour': 7,
              'schoolEndMinute': 0,
              'allowedPackages': ['com.spotify.music'],
            },
            'suggestedAudioApps': [
              {'packageName': 'com.spotify.music', 'label': 'Spotify'},
              {'packageName': 'com.audible.application', 'label': 'Audible'},
            ],
          }),
          200,
        );
      });

      final repo = BedtimeAlertsRepository(httpClient: mockClient, prefs: prefs);
      final ok = await repo.fetchConfig(
        'tok-kid-1',
        localIpAddress: '192.168.1.77',
      );

      expect(ok, isTrue);
      expect(repo.config.enabled, isTrue);
      expect(repo.config.schoolStartFormatted, '20:00');
      expect(repo.isCurrentlyInAlertWindow, isTrue);
      expect(repo.snoozedUntilMillis, 9999999999999);
      expect(repo.suggestedAudioApps.length, 2);
      expect(
        prefs.getString(BedtimeAlertsRepository.cacheKey('tok-kid-1')),
        isNotNull,
      );
      repo.dispose();
    });

    test('saveConfig persists on 200 and strictly rolls back on HTTP 500',
        () async {
      final prefs = await SharedPreferences.getInstance();
      int statusCode = 200;
      final mockClient = MockClient((req) async {
        expect(req.method, 'POST');
        expect(req.url.path, '/bedtime_alerts/config');
        expect(req.headers['X-Buddy-Token'], 'tok-kid-1');
        if (statusCode >= 400) {
          return http.Response('{"error":"boom"}', statusCode);
        }
        final decoded = jsonDecode(req.body) as Map<String, dynamic>;
        return http.Response(
          jsonEncode({
            'status': 'success',
            'isCurrentlyInAlertWindow': true,
            'config': decoded,
          }),
          200,
        );
      });

      final repo = BedtimeAlertsRepository(httpClient: mockClient, prefs: prefs);
      const initial = BedtimeAlertConfig(
        enabled: true,
        schoolStartHour: 20,
        schoolStartMinute: 30,
      );
      expect(
        await repo.saveConfig('tok-kid-1', initial, localIpAddress: '192.168.1.77'),
        isTrue,
      );
      expect(repo.config.enabled, isTrue);
      expect(repo.isCurrentlyInAlertWindow, isTrue);

      // Now fail with HTTP 500 -> strict rollback in memory AND SharedPreferences
      statusCode = 500;
      final attempted = initial.copyWith(
        enabled: false,
        schoolStartHour: 23,
        schoolStartMinute: 0,
      );
      expect(
        await repo.saveConfig('tok-kid-1', attempted, localIpAddress: '192.168.1.77'),
        isFalse,
      );
      expect(repo.config.enabled, isTrue);
      expect(repo.config.schoolStartHour, 20);
      expect(repo.config.schoolStartMinute, 30);

      final cachedRaw =
          prefs.getString(BedtimeAlertsRepository.cacheKey('tok-kid-1'));
      expect(cachedRaw, isNotNull);
      final cachedConfig = BedtimeAlertConfig.fromJson(
        jsonDecode(cachedRaw!) as Map<String, dynamic>,
      );
      expect(cachedConfig.enabled, isTrue);
      expect(cachedConfig.schoolStartHour, 20);
      repo.dispose();
    });

    test('saveConfig strictly rolls back on network error', () async {
      final prefs = await SharedPreferences.getInstance();
      final mockClient = MockClient((req) async {
        throw Exception('unreachable');
      });

      final repo = BedtimeAlertsRepository(httpClient: mockClient, prefs: prefs);
      final ok = await repo.saveConfig(
        'tok-kid-1',
        const BedtimeAlertConfig(enabled: true),
        localIpAddress: '192.168.1.77',
      );
      expect(ok, isFalse);
      expect(repo.config.enabled, isFalse);
      expect(
        prefs.getString(BedtimeAlertsRepository.cacheKey('tok-kid-1')),
        isNull,
      );
      repo.dispose();
    });

    test('snooze posts minutes and updates snoozedUntilMillis', () async {
      final prefs = await SharedPreferences.getInstance();
      const targetUntil = 1900000000000;
      final mockClient = MockClient((req) async {
        expect(req.method, 'POST');
        expect(req.url.path, '/bedtime_alerts/snooze');
        expect(req.headers['X-Buddy-Token'], 'tok-kid-1');
        final body = jsonDecode(req.body) as Map<String, dynamic>;
        expect(body['minutes'], 5);
        return http.Response(
          jsonEncode({'status': 'success', 'snoozedUntilMillis': targetUntil}),
          200,
        );
      });

      final repo = BedtimeAlertsRepository(httpClient: mockClient, prefs: prefs);
      final ok = await repo.snooze(
        'tok-kid-1',
        minutes: 5,
        localIpAddress: '192.168.1.77',
      );
      expect(ok, isTrue);
      expect(repo.snoozedUntilMillis, targetUntil);
      repo.dispose();
    });
  });

  group('BedtimeAlertsCard Widget Tests (412x800 + 48dp safe area)', () {
    for (final brightness in [Brightness.dark, Brightness.light]) {
      testWidgets(
        'renders toggle, Wi-Fi banner, schedules, overrides & safe-area app picker (${brightness.name})',
        (tester) async {
          await tester.binding.setSurfaceSize(const Size(412, 800));
          addTearDown(() => tester.binding.setSurfaceSize(null));

          final prefs = await SharedPreferences.getInstance();
          BedtimeAlertConfig serverConfig = const BedtimeAlertConfig(
            enabled: false,
            allowedPackages: ['com.spotify.music'],
          );

          final mockClient = MockClient((req) async {
            if (req.method == 'GET' && req.url.path == '/bedtime_alerts/config') {
              return http.Response(
                jsonEncode({
                  'status': 'success',
                  'isCurrentlyInAlertWindow': true,
                  'config': serverConfig.toJson(),
                  'suggestedAudioApps': [
                    {'packageName': 'com.spotify.music', 'label': 'Spotify'},
                    {'packageName': 'com.audible.application', 'label': 'Audible'},
                  ],
                }),
                200,
              );
            }
            if (req.method == 'POST' && req.url.path == '/bedtime_alerts/config') {
              serverConfig = BedtimeAlertConfig.fromJson(
                jsonDecode(req.body) as Map<String, dynamic>,
              );
              return http.Response(
                jsonEncode({
                  'status': 'success',
                  'isCurrentlyInAlertWindow': serverConfig.enabled,
                  'config': serverConfig.toJson(),
                }),
                200,
              );
            }
            return http.Response('{}', 200);
          });

          final repo = BedtimeAlertsRepository(httpClient: mockClient, prefs: prefs);
          addTearDown(repo.dispose);

          await tester.pumpWidget(
            _wrapWithSafeArea(
              BedtimeAlertsCard(
                device: testDevice,
                localIpAddress: '192.168.1.77',
                isBedtimeWifiEnabled: true,
                repository: repo,
                installedAppsOverride: const [
                  InstalledAppInfo(
                    packageName: 'com.spotify.music',
                    appName: 'Spotify',
                  ),
                  InstalledAppInfo(
                    packageName: 'com.roblox.client',
                    appName: 'Roblox',
                  ),
                ],
              ),
              brightness: brightness,
              bottomInset: 48,
            ),
          );
          await tester.pumpAndSettle();

          // Wi-Fi shutdown warning banner is visible when bedtime Wi-Fi is ON
          expect(
            find.byKey(const ValueKey('bedtime_alerts_wifi_warning_banner')),
            findsOneWidget,
          );

          // Initially OFF -> toggle ON to reveal schedule sections
          final switchFinder =
              find.byKey(const ValueKey('bedtime_alerts_enable_switch'));
          await tester.tap(switchFinder);
          await tester.pumpAndSettle();

          expect(repo.config.enabled, isTrue);
          expect(
            find.byKey(const ValueKey('bedtime_alerts_school_section')),
            findsOneWidget,
          );
          expect(
            find.byKey(const ValueKey('bedtime_alerts_weekend_section')),
            findsOneWidget,
          );
          expect(
            find.byKey(const ValueKey('bedtime_alerts_tonight_section')),
            findsOneWidget,
          );
          expect(
            find.byKey(const ValueKey('bedtime_alerts_holiday_section')),
            findsOneWidget,
          );
          expect(
            find.byKey(const ValueKey('bedtime_alerts_allowed_apps_section')),
            findsOneWidget,
          );

          // Toggle tonight override ON
          final tonightSwitch =
              find.byKey(const ValueKey('bedtime_alerts_tonight_switch'));
          await tester.ensureVisible(tonightSwitch);
          await tester.tap(tonightSwitch);
          await tester.pumpAndSettle();
          expect(repo.config.tonightOverrideActive, isTrue);
          expect(repo.config.tonightOverrideDate, isNotEmpty);

          // Toggle holiday mode ON
          final holidaySwitch =
              find.byKey(const ValueKey('bedtime_alerts_holiday_switch'));
          await tester.ensureVisible(holidaySwitch);
          await tester.tap(holidaySwitch);
          await tester.pumpAndSettle();
          expect(repo.config.holidayEnabled, isTrue);

          // Open Allowed Bedtime Apps modal bottom sheet
          final editBtn =
              find.byKey(const ValueKey('bedtime_alerts_edit_apps_btn'));
          await tester.ensureVisible(editBtn);
          await tester.tap(editBtn);
          await tester.pumpAndSettle();

          expect(
            find.byKey(const ValueKey('bedtime_alerts_apps_search_input')),
            findsOneWidget,
          );
          expect(find.text('Audio'), findsWidgets);

          // Verify Save button sits strictly above the 48dp virtual nav bar
          final saveBtnFinder =
              find.byKey(const ValueKey('bedtime_alerts_apps_save_btn'));
          final saveRect = tester.getRect(saveBtnFinder);
          expect(saveRect.bottom, lessThanOrEqualTo(800 - 48));

          // Filter & select Audible, then save
          await tester.enterText(
            find.byKey(const ValueKey('bedtime_alerts_apps_search_input')),
            'Audible',
          );
          await tester.pumpAndSettle();
          await tester.tap(
            find.byKey(
              const ValueKey('bedtime_alerts_app_tile_com.audible.application'),
            ),
          );
          await tester.pumpAndSettle();

          await tester.tap(saveBtnFinder);
          await tester.pumpAndSettle();

          expect(
            repo.config.allowedPackages,
            containsAll(['com.spotify.music', 'com.audible.application']),
          );
          expect(tester.takeException(), isNull);
        },
      );
    }

    testWidgets('hides Wi-Fi warning banner when bedtime Wi-Fi is OFF',
        (tester) async {
      final prefs = await SharedPreferences.getInstance();
      final mockClient = MockClient((req) async {
        return http.Response(
          jsonEncode({
            'status': 'success',
            'config': const BedtimeAlertConfig(enabled: false).toJson(),
          }),
          200,
        );
      });
      final repo = BedtimeAlertsRepository(httpClient: mockClient, prefs: prefs);
      addTearDown(repo.dispose);

      await tester.pumpWidget(
        _wrapWithSafeArea(
          BedtimeAlertsCard(
            device: testDevice,
            localIpAddress: '192.168.1.77',
            isBedtimeWifiEnabled: false,
            repository: repo,
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(
        find.byKey(const ValueKey('bedtime_alerts_wifi_warning_banner')),
        findsNothing,
      );
    });

    testWidgets('hides expired tonight override from previous day',
        (tester) async {
      final prefs = await SharedPreferences.getInstance();
      final mockClient = MockClient((req) async {
        return http.Response(
          jsonEncode({
            'status': 'success',
            'config': const BedtimeAlertConfig(
              enabled: true,
              tonightOverrideActive: true,
              tonightOverrideDate: '2020-01-01',
            ).toJson(),
          }),
          200,
        );
      });
      final repo = BedtimeAlertsRepository(httpClient: mockClient, prefs: prefs);
      addTearDown(repo.dispose);

      await tester.pumpWidget(
        _wrapWithSafeArea(
          BedtimeAlertsCard(
            device: testDevice,
            localIpAddress: '192.168.1.77',
            repository: repo,
          ),
        ),
      );
      await tester.pumpAndSettle();

      final tonightSwitch = tester.widget<Switch>(
        find.byKey(const ValueKey('bedtime_alerts_tonight_switch')),
      );
      expect(tonightSwitch.value, isFalse);
    });
  });

  group('ChatNotificationService open_screen deep-link contract', () {
    test('handles cold-start consumePendingOpenScreen and warm-start onOpenScreen',
        () async {
      const channel = MethodChannel(ChatNotificationService.channelName);
      final service = ChatNotificationService(channel: channel);
      final messenger =
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;

      // Cold start: consumePendingOpenScreen returns Map payload
      messenger.setMockMethodCallHandler(channel, (call) async {
        if (call.method == 'consumePendingOpenScreen') {
          return {'deviceId': 'kid-tab-1', 'screen': 'screenshot'};
        }
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));

      final cold = await service.consumePendingOpenScreen();
      expect(cold, isNotNull);
      expect(cold!.deviceId, 'kid-tab-1');
      expect(cold.screen, 'screenshot');

      // Warm start: native invokes onOpenScreen with Map and String payloads
      final events = <({String deviceId, String screen})>[];
      final sub = service.onOpenScreenStream.listen(events.add);
      addTearDown(sub.cancel);

      final codec = const StandardMethodCodec();
      await messenger.handlePlatformMessage(
        channel.name,
        codec.encodeMethodCall(
          const MethodCall('onOpenScreen', {
            'deviceId': 'kid-tab-1',
            'screen': 'screenshot',
          }),
        ),
        (_) {},
      );
      await messenger.handlePlatformMessage(
        channel.name,
        codec.encodeMethodCall(
          const MethodCall('onOpenScreen', 'kid-tab-2|screenshot'),
        ),
        (_) {},
      );
      await Future<void>.delayed(Duration.zero);

      expect(events, hasLength(2));
      expect(events[0], (deviceId: 'kid-tab-1', screen: 'screenshot'));
      expect(events[1], (deviceId: 'kid-tab-2', screen: 'screenshot'));
    });
  });
}
