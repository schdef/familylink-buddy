import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:parent_app/l10n/app_strings.dart';

void main() {
  group('Localization Architecture (AppStrings) Tests', () {
    setUp(() {
      SharedPreferences.setMockInitialValues({});
      AppStrings.manualLocale = null;
    });

    tearDown(() {
      AppStrings.manualLocale = null;
    });

    test('getStrings resolves correct language instance', () {
      final en = AppStrings.getStrings('en');
      expect(en, isA<AppStringsEn>());
      expect(en.languageCode, 'en');
      expect(en.myChildren, 'My Children');
      expect(en.liveScreenTitle, 'Live Screen');
      expect(en.appLimitsTitle, 'App Limits & Blocking');
      expect(en.bedtimeTitle, 'Bedtime & Wi-Fi');
      expect(en.timeBankTitle, 'Time Bank');
      expect(en.walkieTalkieTitle, 'Walkie-Talkie Comms');
      expect(en.quickActionAlarmClock, 'Kid Alarm');
      expect(en.alarmClockTitle, 'Kid Alarm Clock');
      expect(en.alarmSaved, 'Alarm settings saved!');
      expect(en.alarmSaveFailed, 'Failed to save alarm settings.');
      expect(en.alarmEnabledStatus, 'Alarm Active');
      expect(en.alarmDisabledStatus, 'Alarm Disabled');
      expect(en.alarmRingingStatus, 'Alarm Ringing Now!');
      expect(en.alarmEnabledDesc, 'The child tablet will ring at the scheduled time.');
      expect(en.alarmDisabledDesc, 'No alarm is currently scheduled on the tablet.');
      expect(en.alarmRingingDesc, 'The alarm is currently ringing on the child tablet.');
      expect(en.stopAlarmNow, 'Stop Alarm Now');
      expect(en.alarmStopped, 'Alarm stopped.');
      expect(en.alarmStopFailed, 'Failed to stop alarm.');
      expect(en.enableAlarmClock, 'Enable Alarm Clock');
      expect(en.enableAlarmClockDesc, 'Automatically wake up your child at the chosen time');
      expect(en.alarmTimeSection, 'Wake-up Time');
      expect(en.tapToChangeTime, 'Tap to change');
      expect(en.setAlarmTime, 'Set alarm time');
      expect(en.alarmRepeatSection, 'Repeat');
      expect(en.alarmOnce, 'Once');
      expect(en.alarmLabelSection, 'Alarm Label');
      expect(en.alarmLabelHint, 'e.g. Wake up for school!');
      expect(en.alarmVibrate, 'Vibrate');
      expect(en.alarmVibrateDesc, 'Vibrate tablet while alarm rings');
      expect(en.alarmSnoozeSection, 'Snooze Duration');
      expect(en.snoozeMinutesLabel(10), '10 min');
      expect(en.nextAlarmAt('07:00'), 'Next alarm: 07:00');
      expect(en.connectionFailedHint('192.168.1.1', 8085), contains('Not Guest Wi-Fi'));
      expect(en.deviceNotFoundOnLan('123456'), contains('was not found on the local Wi-Fi'));

      final de = AppStrings.getStrings('de');
      expect(de, isA<AppStringsDe>());
      expect(de.languageCode, 'de');
      expect(de.myChildren, 'Meine Kinder');
      expect(de.liveScreenTitle, 'Live-Bildschirm');
      expect(de.appLimitsTitle, 'App-Limits & Sperren');
      expect(de.bedtimeTitle, 'WLAN-Nachtruhe');
      expect(de.timeBankTitle, 'Zeitkonto');
      expect(de.walkieTalkieTitle, 'Walkie-Talkie Comms');
      expect(de.quickActionAlarmClock, 'Kinder-Wecker');
      expect(de.alarmClockTitle, 'Kinder-Wecker');
      expect(de.alarmSaved, 'Wecker-Einstellungen gespeichert!');
      expect(de.alarmSaveFailed, 'Speichern der Wecker-Einstellungen fehlgeschlagen.');
      expect(de.alarmEnabledStatus, 'Wecker aktiv');
      expect(de.alarmDisabledStatus, 'Wecker deaktiviert');
      expect(de.alarmRingingStatus, 'Wecker klingelt gerade!');
      expect(de.alarmEnabledDesc, 'Das Kinder-Tablet klingelt zur eingestellten Zeit.');
      expect(de.alarmDisabledDesc, 'Auf dem Tablet ist derzeit kein Wecker aktiv.');
      expect(de.alarmRingingDesc, 'Der Wecker klingelt gerade auf dem Kinder-Tablet.');
      expect(de.stopAlarmNow, 'Wecker jetzt stoppen');
      expect(de.alarmStopped, 'Wecker gestoppt.');
      expect(de.alarmStopFailed, 'Wecker konnte nicht gestoppt werden.');
      expect(de.enableAlarmClock, 'Wecker aktivieren');
      expect(de.enableAlarmClockDesc, 'Kind automatisch zur gewählten Uhrzeit wecken');
      expect(de.alarmTimeSection, 'Weckzeit');
      expect(de.tapToChangeTime, 'Tippen zum Ändern');
      expect(de.setAlarmTime, 'Weckzeit festlegen');
      expect(de.alarmRepeatSection, 'Wiederholung');
      expect(de.alarmOnce, 'Einmalig');
      expect(de.alarmLabelSection, 'Wecker-Bezeichnung');
      expect(de.alarmLabelHint, 'z. B. Aufstehen für die Schule!');
      expect(de.alarmVibrate, 'Vibrieren');
      expect(de.alarmVibrateDesc, 'Tablet während des Klingelns vibrieren lassen');
      expect(de.alarmSnoozeSection, 'Schlummerdauer');
      expect(de.snoozeMinutesLabel(10), '10 Min.');
      expect(de.nextAlarmAt('07:00'), 'Nächster Wecker: 07:00');
      expect(de.connectionFailedHint('192.168.1.1', 8085), contains('Kein Gast-WLAN'));
      expect(de.deviceNotFoundOnLan('123456'), contains('im lokalen WLAN nicht gefunden'));
    });

    test('Unknown language codes fall back to English by default', () {
      final fr = AppStrings.getStrings('fr');
      expect(fr, isA<AppStringsEn>());
      expect(fr.languageCode, 'en');

      final es = AppStrings.getStrings('es');
      expect(es, isA<AppStringsEn>());

      final empty = AppStrings.getStrings('');
      expect(empty, isA<AppStringsEn>());
    });

    test('Manual locale override sets current strings and notifies listeners', () {
      int notifyCount = 0;
      void listener() => notifyCount++;

      AppStrings.addListener(listener);

      try {
        AppStrings.manualLocale = const Locale('de');
        expect(AppStrings.manualLocale, const Locale('de'));
        expect(AppStrings.currentLocale, const Locale('de'));
        expect(AppStrings.current.languageCode, 'de');
        expect(AppStrings.current.myChildren, 'Meine Kinder');
        expect(notifyCount, 1);

        AppStrings.manualLocale = const Locale('en');
        expect(AppStrings.manualLocale, const Locale('en'));
        expect(AppStrings.currentLocale, const Locale('en'));
        expect(AppStrings.current.languageCode, 'en');
        expect(AppStrings.current.myChildren, 'My Children');
        expect(notifyCount, 2);

        AppStrings.manualLocale = null;
        expect(AppStrings.manualLocale, isNull);
        expect(notifyCount, 3);
      } finally {
        AppStrings.removeListener(listener);
      }
    });

    test('Persistence with SharedPreferences works correctly', () async {
      SharedPreferences.setMockInitialValues({});

      await AppStrings.setSavedLocale('de');
      expect(AppStrings.manualLocale, const Locale('de'));
      expect(AppStrings.current.languageCode, 'de');

      // Clear memory override to simulate fresh app restart
      AppStrings.manualLocale = null;
      expect(AppStrings.manualLocale, isNull);

      // Load saved locale
      await AppStrings.loadSavedLocale();
      expect(AppStrings.manualLocale, const Locale('de'));
      expect(AppStrings.current.languageCode, 'de');

      // Revert to system default (null)
      await AppStrings.setSavedLocale(null);
      expect(AppStrings.manualLocale, isNull);

      final prefs = await SharedPreferences.getInstance();
      expect(prefs.containsKey('app_language_override'), isFalse);
    });

    testWidgets('context.strings resolves correctly in widget tree', (tester) async {
      await tester.pumpWidget(
        MaterialApp(
          home: Builder(
            builder: (context) {
              final strings = context.strings;
              return Scaffold(
                appBar: AppBar(title: Text(strings.myChildren)),
                body: Column(
                  children: [
                    Text(strings.liveScreenTitle),
                    Text(strings.appLimitsTitle),
                    Text(strings.bedtimeTitle),
                    Text(strings.timeBankTitle),
                  ],
                ),
              );
            },
          ),
        ),
      );
      await tester.pumpAndSettle();

      // Test German mode
      AppStrings.manualLocale = const Locale('de');
      await tester.pumpWidget(
        MaterialApp(
          locale: AppStrings.currentLocale,
          home: Builder(
            builder: (context) {
              final strings = context.strings;
              return Scaffold(
                appBar: AppBar(title: Text(strings.myChildren)),
                body: Column(
                  children: [
                    Text(strings.liveScreenTitle),
                    Text(strings.appLimitsTitle),
                    Text(strings.bedtimeTitle),
                    Text(strings.timeBankTitle),
                  ],
                ),
              );
            },
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('Meine Kinder'), findsOneWidget);
      expect(find.text('Live-Bildschirm'), findsOneWidget);
      expect(find.text('App-Limits & Sperren'), findsOneWidget);
      expect(find.text('WLAN-Nachtruhe'), findsOneWidget);
      expect(find.text('Zeitkonto'), findsOneWidget);

      // Test English mode
      AppStrings.manualLocale = const Locale('en');
      await tester.pumpWidget(
        MaterialApp(
          locale: AppStrings.currentLocale,
          home: Builder(
            builder: (context) {
              final strings = context.strings;
              return Scaffold(
                appBar: AppBar(title: Text(strings.myChildren)),
                body: Column(
                  children: [
                    Text(strings.liveScreenTitle),
                    Text(strings.appLimitsTitle),
                    Text(strings.bedtimeTitle),
                    Text(strings.timeBankTitle),
                  ],
                ),
              );
            },
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('My Children'), findsOneWidget);
      expect(find.text('Live Screen'), findsOneWidget);
      expect(find.text('App Limits & Blocking'), findsOneWidget);
      expect(find.text('Bedtime & Wi-Fi'), findsOneWidget);
      expect(find.text('Time Bank'), findsOneWidget);
    });

    test('Kid Alarm permission warning strings are localized in EN and DE', () {
      final en = AppStrings.getStrings('en');
      final de = AppStrings.getStrings('de');

      expect(en.alarmPermissionWarningTitle, isNotEmpty);
      expect(en.alarmExactPermissionMissingDesc, contains('Exact alarms'));
      expect(en.alarmFullScreenPermissionMissingDesc, contains('Full-screen'));

      expect(de.alarmPermissionWarningTitle, isNotEmpty);
      expect(de.alarmExactPermissionMissingDesc, contains('Exakte Wecker'));
      expect(de.alarmFullScreenPermissionMissingDesc, contains('Vollbild'));
      expect(de.alarmPermissionWarningTitle, isNot(equals(en.alarmPermissionWarningTitle)));
    });

    test('Screenshot timeout error string is localized in EN and DE', () {
      final en = AppStrings.getStrings('en');
      final de = AppStrings.getStrings('de');

      expect(
        en.screenshotTimeoutError,
        'Screenshot request timed out. Make sure the child tablet is awake, unlocked, and on the same Wi-Fi, then try again.',
      );
      expect(
        de.screenshotTimeoutError,
        'Zeitüberschreitung beim Screenshot. Stelle sicher, dass das Kinder-Tablet wach, entsperrt und im selben WLAN ist, und versuche es erneut.',
      );
      expect(de.screenshotTimeoutError, isNot(equals(en.screenshotTimeoutError)));
    });
  });
}
