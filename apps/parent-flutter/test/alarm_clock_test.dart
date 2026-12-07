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
import 'package:parent_app/l10n/app_strings.dart';
import 'package:parent_app/pairing/pairing_repository.dart';
import 'package:parent_app/volume/volume_control_screen.dart';
import 'package:parent_app/volume/volume_repository.dart';

void main() {
  final testDevice = PairedDevice(
    id: 'tablet-alarm-1',
    name: 'Kids Tablet',
    token: 'sec_alarm_token',
    localIpAddress: '192.168.1.150',
    lastSeen: DateTime(2026, 1, 1, 8, 0),
  );

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    AppStrings.manualLocale = const Locale('en');
  });

  tearDown(() {
    AppStrings.manualLocale = null;
  });

  group('AlarmClockConfig Model Tests', () {
    test('Default values are correct', () {
      const config = AlarmClockConfig();
      expect(config.isEnabled, isFalse);
      expect(config.hour, 7);
      expect(config.minute, 0);
      expect(config.activeDays, [1, 2, 3, 4, 5]);
      expect(config.label, '');
      expect(config.vibrate, isTrue);
      expect(config.snoozeMinutes, 5);
      expect(config.isRinging, isFalse);
      expect(config.nextTriggerMillis, -1);
      expect(config.canScheduleExactAlarms, isTrue);
      expect(config.canUseFullScreenIntent, isTrue);
      expect(config.timeFormatted, '07:00');
      expect(config.isRepeating, isTrue);
      expect(config.isDayActive(1), isTrue);
      expect(config.isDayActive(6), isFalse);
    });

    test('toJson and fromJson round-trip preserves all fields including empty activeDays', () {
      const oneTime = AlarmClockConfig(
        isEnabled: true,
        hour: 6,
        minute: 45,
        activeDays: [],
        label: 'Swim practice',
        vibrate: false,
        snoozeMinutes: 10,
        isRinging: true,
        nextTriggerMillis: 1735689600000,
      );

      final json = oneTime.toJson();
      expect(json['isEnabled'], isTrue);
      expect(json['hour'], 6);
      expect(json['minute'], 45);
      expect(json['activeDays'], isEmpty);
      expect(json['label'], 'Swim practice');
      expect(json['vibrate'], isFalse);
      expect(json['snoozeMinutes'], 10);
      expect(json['isRinging'], isTrue);
      expect(json['nextTriggerMillis'], 1735689600000);

      final restored = AlarmClockConfig.fromJson(json);
      expect(restored, equals(oneTime));
      expect(restored.hashCode, equals(oneTime.hashCode));
      expect(restored.timeFormatted, '06:45');
      expect(restored.isRepeating, isFalse);
    });

    test('fromJson uses defaults when fields are missing', () {
      final restored = AlarmClockConfig.fromJson(const {});
      expect(restored, equals(const AlarmClockConfig()));
    });

    test('localizedRepeatSummary formats one-time and repeating alarms in EN and DE', () {
      const once = AlarmClockConfig(activeDays: []);
      const schoolDays = AlarmClockConfig(activeDays: [1, 2, 3, 4, 5]);
      const everyDay = AlarmClockConfig(activeDays: [1, 2, 3, 4, 5, 6, 7]);
      const custom = AlarmClockConfig(activeDays: [1, 3, 5]);

      final en = AppStrings.getStrings('en');
      final de = AppStrings.getStrings('de');

      expect(once.localizedRepeatSummary(en), 'Once');
      expect(schoolDays.localizedRepeatSummary(en), 'School days (Mon–Fri)');
      expect(everyDay.localizedRepeatSummary(en), 'Every day');
      expect(custom.localizedRepeatSummary(en), 'Mo, We, Fr');

      expect(once.localizedRepeatSummary(de), 'Einmalig');
      expect(schoolDays.localizedRepeatSummary(de), 'Schultage (Mo–Fr)');
      expect(everyDay.localizedRepeatSummary(de), 'Jeden Tag');
      expect(custom.localizedRepeatSummary(de), 'Mo, Mi, Fr');
    });

    test('copyWith and equality work properly', () {
      const base = AlarmClockConfig();
      final updated = base.copyWith(
        isEnabled: true,
        hour: 8,
        minute: 15,
        label: 'School',
        snoozeMinutes: 15,
      );

      expect(updated.isEnabled, isTrue);
      expect(updated.hour, 8);
      expect(updated.minute, 15);
      expect(updated.label, 'School');
      expect(updated.snoozeMinutes, 15);
      expect(updated.vibrate, isTrue);
      expect(updated, isNot(equals(base)));
      expect(updated.toString(), contains('08:15'));
    });
  });

  group('AlarmClockRepository Tests', () {
    test('fetchAlarm sends X-Buddy-Token and updates config & cache', () async {
      final mockClient = MockClient((request) async {
        expect(request.method, 'GET');
        expect(request.url.toString(), 'http://192.168.1.150:8085/get_alarm');
        expect(request.headers['X-Buddy-Token'], 'sec_alarm_token');
        return http.Response(
          jsonEncode({
            'status': 'success',
            'alarm': {
              'isEnabled': true,
              'hour': 6,
              'minute': 30,
              'activeDays': [1, 2, 3, 4, 5],
              'label': 'School',
              'vibrate': true,
              'snoozeMinutes': 10,
              'isRinging': false,
              'nextTriggerMillis': 1700000000000,
            },
          }),
          200,
        );
      });

      final repo = AlarmClockRepository(httpClient: mockClient);
      final success = await repo.fetchAlarm(
        'sec_alarm_token',
        localIpAddress: '192.168.1.150',
      );

      expect(success, isTrue);
      expect(repo.config.isEnabled, isTrue);
      expect(repo.config.timeFormatted, '06:30');
      expect(repo.config.label, 'School');
      expect(repo.config.snoozeMinutes, 10);

      // Verify SharedPreferences cache round-trip
      final repo2 = AlarmClockRepository();
      await repo2.loadCache('sec_alarm_token');
      expect(repo2.config, equals(repo.config));
    });

    test('saveAlarm performs optimistic update, parses response, and rolls back on failure', () async {
      int callCount = 0;
      final mockClient = MockClient((request) async {
        callCount++;
        expect(request.method, 'POST');
        expect(request.url.toString(), 'http://192.168.1.150:8085/set_alarm');
        expect(request.headers['X-Buddy-Token'], 'sec_alarm_token');
        expect(request.headers['Content-Type'], 'application/json');

        if (callCount == 1) {
          return http.Response(
            jsonEncode({
              'status': 'success',
              'alarm': {
                'isEnabled': true,
                'hour': 7,
                'minute': 15,
                'activeDays': [1, 2, 3, 4, 5],
                'label': 'Morning',
                'vibrate': false,
                'snoozeMinutes': 15,
                'isRinging': false,
                'nextTriggerMillis': 1700001111000,
              },
            }),
            200,
          );
        }
        return http.Response('Internal Server Error', 500);
      });

      final repo = AlarmClockRepository(httpClient: mockClient);
      const firstConfig = AlarmClockConfig(
        isEnabled: true,
        hour: 7,
        minute: 15,
        label: 'Morning',
        vibrate: false,
        snoozeMinutes: 15,
      );

      final saved = await repo.saveAlarm(
        'sec_alarm_token',
        firstConfig,
        localIpAddress: '192.168.1.150',
      );
      expect(saved, isTrue);
      expect(repo.config.nextTriggerMillis, 1700001111000);

      // Now attempt another save that fails -> should roll back to previous config
      final failed = await repo.saveAlarm(
        'sec_alarm_token',
        firstConfig.copyWith(hour: 9, minute: 45),
        localIpAddress: '192.168.1.150',
      );
      expect(failed, isFalse);
      expect(repo.config.hour, 7);
      expect(repo.config.minute, 15);
    });

    test('toggleAlarm sends POST /toggle_alarm and rolls back on failure', () async {
      bool shouldFail = false;
      final mockClient = MockClient((request) async {
        expect(request.method, 'POST');
        expect(request.url.toString(), 'http://192.168.1.150:8085/toggle_alarm');
        expect(request.headers['X-Buddy-Token'], 'sec_alarm_token');
        final body = jsonDecode(request.body) as Map<String, dynamic>;
        expect(body['enabled'], isNotNull);

        if (shouldFail) {
          return http.Response('Unauthorized', 401);
        }
        return http.Response(
          jsonEncode({
            'status': 'success',
            'alarm': {
              'isEnabled': body['enabled'] as bool,
              'hour': 7,
              'minute': 0,
              'activeDays': [1, 2, 3, 4, 5],
              'label': '',
              'vibrate': true,
              'snoozeMinutes': 5,
              'isRinging': false,
              'nextTriggerMillis': 1700002222000,
            },
          }),
          200,
        );
      });

      final repo = AlarmClockRepository(httpClient: mockClient);
      final ok = await repo.toggleAlarm(
        'sec_alarm_token',
        true,
        localIpAddress: '192.168.1.150',
      );
      expect(ok, isTrue);
      expect(repo.config.isEnabled, isTrue);

      shouldFail = true;
      final rolledBack = await repo.toggleAlarm(
        'sec_alarm_token',
        false,
        localIpAddress: '192.168.1.150',
      );
      expect(rolledBack, isFalse);
      expect(repo.config.isEnabled, isTrue);
    });

    test('stopAlarm sends POST /stop_alarm and clears isRinging', () async {
      final mockClient = MockClient((request) async {
        expect(request.method, 'POST');
        expect(request.url.toString(), 'http://192.168.1.150:8085/stop_alarm');
        expect(request.headers['X-Buddy-Token'], 'sec_alarm_token');
        return http.Response(
          jsonEncode({
            'status': 'success',
            'alarm': {
              'isEnabled': false,
              'hour': 7,
              'minute': 0,
              'activeDays': [],
              'label': '',
              'vibrate': true,
              'snoozeMinutes': 5,
              'isRinging': false,
              'nextTriggerMillis': -1,
            },
          }),
          200,
        );
      });

      final repo = AlarmClockRepository(httpClient: mockClient);
      repo.config = const AlarmClockConfig(isEnabled: true, isRinging: true, activeDays: []);

      final stopped = await repo.stopAlarm(
        'sec_alarm_token',
        localIpAddress: '192.168.1.150',
      );
      expect(stopped, isTrue);
      expect(repo.config.isRinging, isFalse);
      expect(repo.config.isEnabled, isFalse);
    });

    test('subscribeToDevice loads cache, starts 4s polling, and stopPolling cancels timer', () async {
      final prefs = await SharedPreferences.getInstance();
      await prefs.setString(
        AlarmClockRepository.cacheKey('sec_alarm_token'),
        jsonEncode(const AlarmClockConfig(isEnabled: true, hour: 8, minute: 20).toJson()),
      );

      final mockClient = MockClient((request) async {
        return http.Response(
          jsonEncode({
            'status': 'success',
            'alarm': const AlarmClockConfig(isEnabled: true, hour: 8, minute: 20).toJson(),
          }),
          200,
        );
      });

      final repo = AlarmClockRepository(httpClient: mockClient, prefs: prefs);
      await repo.subscribeToDevice('sec_alarm_token', localIpAddress: '192.168.1.150');

      expect(repo.config.timeFormatted, '08:20');
      expect(repo.pollingTimer, isNotNull);
      expect(repo.pollingTimer!.isActive, isTrue);

      repo.stopPolling();
      expect(repo.pollingTimer, isNull);
    });
  });

  group('AlarmClockScreen Widget Tests', () {
    MockClient createEchoMockClient({
      required AlarmClockConfig initial,
      List<String>? requestLog,
    }) {
      var current = initial;
      return MockClient((request) async {
        requestLog?.add('${request.method} ${request.url.path}');
        if (request.url.path == '/get_alarm') {
          return http.Response(
            jsonEncode({'status': 'success', 'alarm': current.toJson()}),
            200,
          );
        }
        if (request.url.path == '/set_alarm') {
          final body = jsonDecode(request.body) as Map<String, dynamic>;
          current = AlarmClockConfig.fromJson(body);
          return http.Response(
            jsonEncode({'status': 'success', 'alarm': current.toJson()}),
            200,
          );
        }
        if (request.url.path == '/toggle_alarm') {
          final body = jsonDecode(request.body) as Map<String, dynamic>;
          final enabled = body['enabled'] as bool? ?? !current.isEnabled;
          current = current.copyWith(
            isEnabled: enabled,
            isRinging: enabled ? current.isRinging : false,
          );
          return http.Response(
            jsonEncode({'status': 'success', 'alarm': current.toJson()}),
            200,
          );
        }
        if (request.url.path == '/stop_alarm') {
          current = current.copyWith(isRinging: false);
          return http.Response(
            jsonEncode({'status': 'success', 'alarm': current.toJson()}),
            200,
          );
        }
        return http.Response('Not Found', 404);
      });
    }

    Widget buildScreen(AlarmClockRepository repo) {
      return ChangeNotifierProvider<AlarmClockRepository>.value(
        value: repo,
        child: MaterialApp(
          home: AlarmClockScreen(device: testDevice),
        ),
      );
    }

    testWidgets('renders disabled state and toggles alarm enabled switch', (tester) async {
      final log = <String>[];
      final repo = AlarmClockRepository(
        httpClient: createEchoMockClient(
          initial: const AlarmClockConfig(isEnabled: false, hour: 7, minute: 0),
          requestLog: log,
        ),
      );

      await tester.pumpWidget(buildScreen(repo));
      await tester.pumpAndSettle();

      expect(find.text('Kid Alarm Clock'), findsOneWidget);
      expect(find.text('Alarm Disabled'), findsOneWidget);
      expect(find.text('07:00'), findsOneWidget);
      expect(find.byKey(const ValueKey('stop_alarm_button')), findsNothing);

      await tester.tap(find.byKey(const ValueKey('alarm_enabled_switch')));
      await tester.pumpAndSettle();

      expect(log, contains('POST /toggle_alarm'));
      expect(repo.config.isEnabled, isTrue);
      expect(find.text('Alarm Active'), findsOneWidget);
      expect(find.text('Next alarm: 07:00'), findsOneWidget);
    });

    testWidgets('renders ringing state and tapping stop_alarm_button stops alarm', (tester) async {
      final log = <String>[];
      final repo = AlarmClockRepository(
        httpClient: createEchoMockClient(
          initial: const AlarmClockConfig(isEnabled: true, isRinging: true, hour: 7, minute: 30),
          requestLog: log,
        ),
      );

      await tester.pumpWidget(buildScreen(repo));
      await tester.pumpAndSettle();

      expect(find.text('Alarm Ringing Now!'), findsOneWidget);
      final stopBtn = find.byKey(const ValueKey('stop_alarm_button'));
      expect(stopBtn, findsOneWidget);

      await tester.tap(stopBtn);
      await tester.pumpAndSettle();

      expect(log, contains('POST /stop_alarm'));
      expect(repo.config.isRinging, isFalse);
      expect(find.byKey(const ValueKey('stop_alarm_button')), findsNothing);
      expect(find.text('Alarm stopped.'), findsOneWidget);
    });

    testWidgets('updates repeat presets, weekday chips, label, vibrate, and snooze', (tester) async {
      final repo = AlarmClockRepository(
        httpClient: createEchoMockClient(
          initial: const AlarmClockConfig(
            isEnabled: true,
            hour: 7,
            minute: 0,
            activeDays: [1, 2, 3, 4, 5],
          ),
        ),
      );

      await tester.pumpWidget(buildScreen(repo));
      await tester.pumpAndSettle();

      // Tap Once preset
      await tester.ensureVisible(find.byKey(const ValueKey('preset_once')));
      await tester.tap(find.byKey(const ValueKey('preset_once')));
      await tester.pumpAndSettle();
      expect(repo.config.activeDays, isEmpty);
      expect(find.text('Once'), findsWidgets);

      // Tap Every day preset
      await tester.tap(find.byKey(const ValueKey('preset_every_day')));
      await tester.pumpAndSettle();
      expect(repo.config.activeDays, [1, 2, 3, 4, 5, 6, 7]);

      // Tap School days preset
      await tester.tap(find.byKey(const ValueKey('preset_school_days')));
      await tester.pumpAndSettle();
      expect(repo.config.activeDays, [1, 2, 3, 4, 5]);

      // Toggle Saturday chip (day 6)
      await tester.tap(find.byKey(const ValueKey('alarm_day_6')));
      await tester.pumpAndSettle();
      expect(repo.config.activeDays, [1, 2, 3, 4, 5, 6]);

      // Enter label & save
      final labelField = find.byKey(const ValueKey('alarm_label_field'));
      await tester.ensureVisible(labelField);
      await tester.enterText(labelField, 'Wake up for school');
      await tester.tap(find.byKey(const ValueKey('save_alarm_label_button')));
      await tester.pumpAndSettle();
      expect(repo.config.label, 'Wake up for school');

      // Toggle vibrate switch
      final vibrateSwitch = find.byKey(const ValueKey('alarm_vibrate_switch'));
      await tester.ensureVisible(vibrateSwitch);
      await tester.tap(vibrateSwitch);
      await tester.pumpAndSettle();
      expect(repo.config.vibrate, isFalse);

      // Select snooze 10 min
      final snooze10 = find.byKey(const ValueKey('snooze_10'));
      await tester.ensureVisible(snooze10);
      await tester.tap(snooze10);
      await tester.pumpAndSettle();
      expect(repo.config.snoozeMinutes, 10);
    });

    testWidgets('tapping alarm_time_picker_card opens time picker and saves picked time', (tester) async {
      final repo = AlarmClockRepository(
        httpClient: createEchoMockClient(
          initial: const AlarmClockConfig(isEnabled: true, hour: 7, minute: 0),
        ),
      );

      await tester.pumpWidget(buildScreen(repo));
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const ValueKey('alarm_time_picker_card')));
      await tester.pumpAndSettle();

      expect(find.text('Set alarm time'), findsOneWidget);
      expect(find.text('Apply'), findsOneWidget);

      await tester.tap(find.text('Apply'));
      await tester.pumpAndSettle();

      expect(find.text('Alarm settings saved!'), findsOneWidget);
    });
  });

  group('VolumeControlScreen Kid Alarm Integration Tests', () {
    testWidgets('VolumeControlScreen renders Kid Alarm quick action card and navigates to AlarmClockScreen', (tester) async {
      final volRepo = VolumeRepository();
      final alarmRepo = AlarmClockRepository(
        httpClient: MockClient((request) async {
          return http.Response(
            jsonEncode({
              'status': 'success',
              'alarm': const AlarmClockConfig(isEnabled: true, hour: 7, minute: 0).toJson(),
            }),
            200,
          );
        }),
      );

      await tester.pumpWidget(
        MultiProvider(
          providers: [
            ChangeNotifierProvider<VolumeRepository>.value(value: volRepo),
            ChangeNotifierProvider<AlarmClockRepository>.value(value: alarmRepo),
          ],
          child: MaterialApp(
            home: VolumeControlScreen(device: testDevice),
          ),
        ),
      );
      await tester.pumpAndSettle();

      final alarmCard = find.byKey(const ValueKey('action_alarm_clock_button'));
      expect(alarmCard, findsOneWidget);
      expect(find.text('Kid Alarm'), findsOneWidget);

      await tester.ensureVisible(alarmCard);
      await tester.tap(alarmCard);
      await tester.pumpAndSettle();

      expect(find.byType(AlarmClockScreen), findsOneWidget);
      expect(find.text('Kid Alarm Clock'), findsOneWidget);
    });
  });

  group('Alarm Permission Warning Tests', () {
    test('fromJson defaults permission flags to true and preserves false values', () {
      final legacy = AlarmClockConfig.fromJson(const {'isEnabled': true, 'hour': 6, 'minute': 40});
      expect(legacy.canScheduleExactAlarms, isTrue);
      expect(legacy.canUseFullScreenIntent, isTrue);

      final restricted = AlarmClockConfig.fromJson(const {
        'isEnabled': true,
        'hour': 6,
        'minute': 40,
        'canScheduleExactAlarms': false,
        'canUseFullScreenIntent': false,
      });
      expect(restricted.canScheduleExactAlarms, isFalse);
      expect(restricted.canUseFullScreenIntent, isFalse);
      expect(restricted.toJson()['canScheduleExactAlarms'], isFalse);
      expect(restricted.toJson()['canUseFullScreenIntent'], isFalse);

      final restored = restricted.copyWith(canScheduleExactAlarms: true);
      expect(restored.canScheduleExactAlarms, isTrue);
      expect(restored.canUseFullScreenIntent, isFalse);
      expect(restored, isNot(equals(restricted)));
    });

    testWidgets('hides permission warning card when both permissions are granted', (tester) async {
      final repo = AlarmClockRepository(
        httpClient: MockClient((request) async {
          return http.Response(
            jsonEncode({
              'status': 'success',
              'alarm': const AlarmClockConfig(
                isEnabled: true,
                hour: 6,
                minute: 40,
                canScheduleExactAlarms: true,
                canUseFullScreenIntent: true,
              ).toJson(),
            }),
            200,
          );
        }),
      );

      await tester.pumpWidget(
        ChangeNotifierProvider<AlarmClockRepository>.value(
          value: repo,
          child: MaterialApp(
            home: AlarmClockScreen(device: testDevice),
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.byKey(const Key('alarm_permission_warning_card')), findsNothing);
    });

    testWidgets('shows localized permission warning card when permissions are missing (EN & DE)', (tester) async {
      final repo = AlarmClockRepository(
        httpClient: MockClient((request) async {
          return http.Response(
            jsonEncode({
              'status': 'success',
              'alarm': const AlarmClockConfig(
                isEnabled: true,
                hour: 6,
                minute: 40,
                canScheduleExactAlarms: false,
                canUseFullScreenIntent: false,
              ).toJson(),
            }),
            200,
          );
        }),
      );

      AppStrings.manualLocale = const Locale('en');
      await tester.pumpWidget(
        ChangeNotifierProvider<AlarmClockRepository>.value(
          value: repo,
          child: MaterialApp(
            home: AlarmClockScreen(device: testDevice),
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.byKey(const Key('alarm_permission_warning_card')), findsOneWidget);
      expect(find.text('Alarm permission missing on tablet'), findsOneWidget);
      expect(find.textContaining('Exact alarms are not allowed'), findsOneWidget);
      expect(find.textContaining('Full-screen alarm display is disabled'), findsOneWidget);

      AppStrings.manualLocale = const Locale('de');
      await tester.pumpWidget(
        ChangeNotifierProvider<AlarmClockRepository>.value(
          value: repo,
          child: MaterialApp(
            home: AlarmClockScreen(device: testDevice),
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.byKey(const Key('alarm_permission_warning_card')), findsOneWidget);
      expect(find.text('Wecker-Berechtigung auf dem Tablet fehlt'), findsOneWidget);
      expect(find.textContaining('Exakte Wecker sind auf dem Kinder-Tablet nicht erlaubt'), findsOneWidget);
      expect(find.textContaining('Die Vollbild-Weckeranzeige ist auf dem Kinder-Tablet deaktiviert'), findsOneWidget);
    });
  });
}
