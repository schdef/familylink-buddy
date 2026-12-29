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
      expect(en.walkieTalkieTitle, 'Chat');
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
      expect(en.scheduleModeLabel, 'Daily schedule');
      expect(en.scheduleModeEveryDay, 'Every day');
      expect(en.scheduleModeWeekdayWeekend, 'Weekdays & Weekend');
      expect(en.scheduleModeCustom, 'Custom per day');
      expect(en.weekdaysRangeLabel, 'Mon–Fri (Weekdays)');
      expect(en.weekendRangeLabel, 'Sat–Sun (Weekend)');
      expect(en.enterMinutesRangeZeroValidator, 'Enter 0 to 1440 minutes');
      expect(en.blockedDayZeroHint, contains('0 min'));
      expect(en.dayOffBadge, 'Off');
      expect(en.blockedTodayBadge, 'Blocked today');
      expect(
        en.categoryScheduleWeekdayWeekendSummary(30, 60),
        'Mon–Fri: 30 min · Sat–Sun: 60 min',
      );
      expect(en.dayFullName(1), 'Monday');
      expect(en.dayFullName(7), 'Sunday');
      expect(en.dayShortName(1), 'Mo');
      expect(en.categoryScheduleCustomDayChip(1, 0), 'Mo Off');
      expect(en.categoryScheduleCustomDayChip(6, 60), 'Sa 60m');

      final de = AppStrings.getStrings('de');
      expect(de, isA<AppStringsDe>());
      expect(de.languageCode, 'de');
      expect(de.myChildren, 'Meine Kinder');
      expect(de.liveScreenTitle, 'Live-Bildschirm');
      expect(de.appLimitsTitle, 'App-Limits & Sperren');
      expect(de.bedtimeTitle, 'WLAN-Nachtruhe');
      expect(de.timeBankTitle, 'Zeitkonto');
      expect(de.walkieTalkieTitle, 'Chat');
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
      expect(de.scheduleModeLabel, 'Tagesplan');
      expect(de.scheduleModeEveryDay, 'Jeden Tag');
      expect(de.scheduleModeWeekdayWeekend, 'Mo–Fr & Sa–So');
      expect(de.scheduleModeCustom, 'Individuell');
      expect(de.weekdaysRangeLabel, 'Mo–Fr (Wochentage)');
      expect(de.weekendRangeLabel, 'Sa–So (Wochenende)');
      expect(de.enterMinutesRangeZeroValidator, '0 bis 1440 Min. eingeben');
      expect(de.blockedDayZeroHint, contains('0 Min.'));
      expect(de.dayOffBadge, 'Aus');
      expect(de.blockedTodayBadge, 'Heute gesperrt');
      expect(
        de.categoryScheduleWeekdayWeekendSummary(30, 60),
        'Mo–Fr: 30 Min. · Sa–So: 60 Min.',
      );
      expect(de.dayFullName(1), 'Montag');
      expect(de.dayFullName(7), 'Sonntag');
      expect(de.dayShortName(1), 'Mo');
      expect(de.categoryScheduleCustomDayChip(1, 0), 'Mo Aus');
      expect(de.categoryScheduleCustomDayChip(6, 60), 'Sa 60m');
    });

    test('Unknown language codes fall back to German by default; English codes resolve to English', () {
      final fr = AppStrings.getStrings('fr');
      expect(fr, isA<AppStringsDe>());
      expect(fr.languageCode, 'de');

      final es = AppStrings.getStrings('es');
      expect(es, isA<AppStringsDe>());

      final empty = AppStrings.getStrings('');
      expect(empty, isA<AppStringsDe>());

      final en = AppStrings.getStrings('en');
      expect(en, isA<AppStringsEn>());
      expect(en.languageCode, 'en');

      final enUs = AppStrings.getStrings('en_US');
      expect(enUs, isA<AppStringsEn>());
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

    test('loadSavedLocale handles empty preferences and corrupt type without throwing', () async {
      SharedPreferences.setMockInitialValues({});
      await AppStrings.loadSavedLocale();
      expect(AppStrings.manualLocale, isNull);

      SharedPreferences.setMockInitialValues({'app_language_override': 42});
      await AppStrings.loadSavedLocale();
      expect(AppStrings.manualLocale, isNull);
    });

    test('AppStrings.of(null) falls back to AppStrings.current', () {
      AppStrings.manualLocale = null;
      expect(AppStrings.of(null).languageCode, AppStrings.current.languageCode);

      AppStrings.manualLocale = const Locale('de');
      expect(AppStrings.of(null), isA<AppStringsDe>());
    });

    testWidgets('AppStrings.of(context) uses Localizations locale when manualLocale is null', (tester) async {
      AppStrings.manualLocale = null;
      late AppStrings resolvedDe;
      late AppStrings resolvedFrFallback;

      await tester.pumpWidget(
        MaterialApp(
          home: Localizations(
            locale: const Locale('de'),
            delegates: const [
              DefaultWidgetsLocalizations.delegate,
              DefaultMaterialLocalizations.delegate,
            ],
            child: Builder(
              builder: (ctx) {
                resolvedDe = AppStrings.of(ctx);
                return const SizedBox.shrink();
              },
            ),
          ),
        ),
      );
      expect(resolvedDe, isA<AppStringsDe>());

      await tester.pumpWidget(
        MaterialApp(
          home: Localizations(
            locale: const Locale('fr'),
            delegates: const [
              DefaultWidgetsLocalizations.delegate,
              DefaultMaterialLocalizations.delegate,
            ],
            child: Builder(
              builder: (ctx) {
                resolvedFrFallback = AppStrings.of(ctx);
                return const SizedBox.shrink();
              },
            ),
          ),
        ),
      );
      expect(resolvedFrFallback, isA<AppStringsDe>());
    });

    testWidgets('System locale defaults to German when non-English and resolves English for en_*', (tester) async {
      AppStrings.manualLocale = null;

      tester.platformDispatcher.localeTestValue = const Locale('fr', 'FR');
      addTearDown(tester.platformDispatcher.clearLocaleTestValue);
      expect(AppStrings.currentLocale, const Locale('de'));
      expect(AppStrings.current, isA<AppStringsDe>());

      tester.platformDispatcher.localeTestValue = const Locale('en', 'US');
      expect(AppStrings.currentLocale, const Locale('en'));
      expect(AppStrings.current, isA<AppStringsEn>());
    });

    test('formatMinutes formats edge cases in EN and DE', () {
      const en = AppStringsEn();
      const de = AppStringsDe();

      expect(en.formatMinutes(0), '0 min');
      expect(en.formatMinutes(-10), '0 min');
      expect(en.formatMinutes(45), '45 min');
      expect(en.formatMinutes(60), '1 hr');
      expect(en.formatMinutes(120), '2 hrs');
      expect(en.formatMinutes(95), '1 hr 35 min');

      expect(de.formatMinutes(0), '0 Min.');
      expect(de.formatMinutes(-10), '0 Min.');
      expect(de.formatMinutes(45), '45 Min.');
      expect(de.formatMinutes(60), '1 Std.');
      expect(de.formatMinutes(120), '2 Std.');
      expect(de.formatMinutes(95), '1 Std. 35 Min.');
    });

    test('formatDaysSummary handles unsorted, presets, Sat-Sun, Sun-Thu, and invalid days', () {
      const en = AppStringsEn();
      const de = AppStringsDe();

      expect(en.formatDaysSummary([]), en.daysSummaryNoDays);
      expect(de.formatDaysSummary([]), de.daysSummaryNoDays);

      expect(en.formatDaysSummary([7, 1, 6, 2, 5, 3, 4]), en.daysSummaryEveryDay);
      expect(de.formatDaysSummary([7, 1, 6, 2, 5, 3, 4]), de.daysSummaryEveryDay);

      expect(en.formatDaysSummary([5, 1, 3, 2, 4]), en.schoolDaysPreset);
      expect(de.formatDaysSummary([5, 1, 3, 2, 4]), de.schoolDaysPreset);

      expect(en.formatDaysSummary([7, 1, 2, 3, 4]), 'School days (Sun–Thu)');
      expect(de.formatDaysSummary([7, 1, 2, 3, 4]), 'Schultage (So–Do)');

      expect(en.formatDaysSummary([7, 6]), 'Weekend (Sat–Sun)');
      expect(de.formatDaysSummary([7, 6]), 'Wochenende (Sa–So)');

      expect(en.formatDaysSummary([6, 5]), en.daysSummaryWeekend);
      expect(de.formatDaysSummary([6, 5]), de.daysSummaryWeekend);

      expect(en.formatDaysSummary([3, 1]), 'Mo, We');
      expect(de.formatDaysSummary([3, 1]), 'Mo, Mi');

      expect(en.formatDaysSummary([9, 0]), '0, 9');
      expect(de.formatDaysSummary([9, 0]), '0, 9');
    });

    test('lastSeen*, callDurationFormat, and reason presets work in EN and DE', () {
      const en = AppStringsEn();
      const de = AppStringsDe();

      expect(en.lastSeenNever, 'No connection history');
      expect(de.lastSeenNever, 'Keine Verbindungshistorie');
      expect(en.lastSeenJustNow, 'Active just now');
      expect(de.lastSeenJustNow, 'Gerade eben aktiv');
      expect(en.lastSeenSecondsAgo(12), 'Active 12s ago');
      expect(de.lastSeenSecondsAgo(12), 'Vor 12 Sek. aktiv');
      expect(en.lastSeenMinutesAgo(4), 'Active 4m ago');
      expect(de.lastSeenMinutesAgo(4), 'Vor 4 Min. aktiv');
      expect(en.lastSeenHoursAgo(2), 'Active 2h ago');
      expect(de.lastSeenHoursAgo(2), 'Vor 2 Std. aktiv');
      expect(en.lastSeenDaysAgo(3), 'Active 3d ago');
      expect(de.lastSeenDaysAgo(3), 'Vor 3 Tagen aktiv');

      expect(en.callDurationFormat(0), '0s');
      expect(en.callDurationFormat(-5), '0s');
      expect(en.callDurationFormat(42), '42s');
      expect(en.callDurationFormat(120), '2m');
      expect(en.callDurationFormat(125), '2m 5s');

      expect(de.callDurationFormat(0), '0 Sek.');
      expect(de.callDurationFormat(-5), '0 Sek.');
      expect(de.callDurationFormat(42), '42 Sek.');
      expect(de.callDurationFormat(120), '2 Min.');
      expect(de.callDurationFormat(125), '2 Min. 5 Sek.');

      expect(en.bonusReasonPresets, hasLength(4));
      expect(de.bonusReasonPresets, hasLength(4));
      expect(en.bonusReasonPresets, isNot(equals(de.bonusReasonPresets)));
      expect(en.deductReasonPresets, hasLength(4));
      expect(de.deductReasonPresets, hasLength(4));
      expect(en.deductReasonPresets, isNot(equals(de.deductReasonPresets)));
    });

    test('Comprehensive EN/DE parity across all AppStrings getters and methods', () {
      const en = AppStringsEn();
      const de = AppStringsDe();

      List<String> collectAll(AppStrings s) => [
        s.languageCode,
        s.appName,
        s.appEdition,
        s.appVersion('1.1.9'),
        s.appArchitecture,
        s.appCloudNotice,
        s.language,
        s.systemDefault,
        s.english,
        s.german,
        s.cancel,
        s.delete,
        s.confirm,
        s.save,
        s.close,
        s.refresh,
        s.settings,
        s.lanLocal,
        s.lanDirect,
        s.cloudSync,
        s.connected,
        s.online,
        s.offline,
        s.checking,
        s.errorPrefix,
        s.unknown,
        s.myChildren,
        s.refreshTooltip,
        s.settingsTooltip,
        s.unpairDeviceTitle,
        s.unpairDeviceConfirm('Alex'),
        s.unpair,
        s.deviceUnpaired('Alex'),
        s.appSettingsTitle,
        s.noChildrenPaired,
        s.noChildrenPairedDesc,
        s.pairDevice,
        s.localLan,
        s.timeBankButton,
        s.commsButton,
        s.unpairTooltip,
        s.addChild,
        s.searchingWifi,
        s.reconnectDevice,
        s.reconnectedAtIp('192.168.1.50'),
        s.deviceNotFoundWifi,
        s.pairDeviceTitle,
        s.scanQrCodeTitle,
        s.pairChildLocally,
        s.pairChildLocallyDesc,
        s.invalidQrCode,
        s.connectionFailed('192.168.1.1', 8085),
        s.connectionFailedHint('192.168.1.1', 8085),
        s.deviceNotFoundOnLan('123456'),
        s.successfullyPaired,
        s.fillAllFields,
        s.pairingFailed('err'),
        s.enterCodeOrIp,
        s.deviceNameLabel,
        s.defaultChildName,
        s.methodA,
        s.codeOrIpHint,
        s.connect,
        s.methodB,
        s.cameraUnavailableTitle,
        s.cameraUnavailableDesc,
        s.enterManually,
        s.webManualPairingHint,
        s.localEmulatorPairing,
        s.volumeControlTitle,
        s.statusUpdated,
        s.updateErrorNoResponse,
        s.audioPlayingSpotify,
        s.activeMediaPlayback,
        s.stopPlayback,
        s.playbackStopped,
        s.errorStoppingPlayback,
        s.quickAccess,
        s.quickActionAppLimits,
        s.quickActionBedtime,
        s.quickActionScreenshot,
        s.quickActionUpdate,
        s.quickActionCalls,
        s.quickActionChats,
        s.quickActionAlarmClock,
        s.mediaVolume,
        s.ringtoneVolume,
        s.alarmVolume,
        s.muteAll,
        s.maxVolume,
        s.lastSeenNever,
        s.lastSeenJustNow,
        s.lastSeenSecondsAgo(10),
        s.lastSeenMinutesAgo(5),
        s.lastSeenHoursAgo(2),
        s.lastSeenDaysAgo(1),
        s.p2pUpdateTitle,
        s.p2pUpdateDesc,
        s.childIpLabel,
        s.childIpHint,
        s.apkFileLabel,
        s.apkFileHint,
        s.selectApkTooltip,
        s.selectingFile,
        s.selectApkButton,
        s.unknownSize,
        s.apkSelected('app.apk', '10 MB'),
        s.filePickError('err'),
        s.enterChildIp,
        s.preparingTransfer,
        s.noValidApk,
        s.sendingApkWifi('192.168.1.50'),
        s.wifiTransferProgress(50),
        s.updateSuccess,
        s.transferring,
        s.transferUpdate,
        s.updatesTitle,
        s.checkForUpdates,
        s.updateAvailable('1.2.0'),
        s.upToDate,
        s.downloadAndInstall,
        s.downloadingUpdate(40),
        s.updateParentApp,
        s.updateChildApp,
        s.updateError,
        s.checkingForUpdates,
        s.releaseNotes,
        s.currentVersionLabel('1.1.9'),
        s.latestVersionLabel('1.2.0'),
        s.pushedToChildSuccess,
        s.parentAppUpdated,
        s.installPermissionRequired,
        s.installFailed,
        s.webManualDownloadNotice,
        s.downloadFailed,
        s.p2pTransferFailed,
        s.triggerTabletDownload,
        s.tabletDownloadTriggered,
        s.liveScreenTitle,
        s.screenshotNotReceived('timeout'),
        s.screenshotDeleted,
        s.errorDeletingScreenshot('err'),
        s.errorDeletingScreenshot(null),
        s.screenshotNotDeleted,
        s.invalidImageFormat,
        s.imageLoadError,
        s.closeAppTitle,
        s.closeAppConfirm('YouTube'),
        s.closeAppButton,
        s.appClosed('YouTube'),
        s.appCloseFailed,
        s.lockTabletTitle,
        s.lockTabletConfirm,
        s.lockNow,
        s.tabletLocked,
        s.tabletLockFailed,
        s.deleteScreenshotTitle,
        s.deleteScreenshotConfirm('12:00'),
        s.deleteAllScreenshotsTitle,
        s.deleteAllScreenshotsConfirm(3),
        s.deleteAll,
        s.allScreenshotsDeleted,
        s.errorDeletingAllScreenshots('err'),
        s.errorDeletingAllScreenshots(null),
        s.cameraLabel,
        s.frontCamera,
        s.backCamera,
        s.frontCameraShort,
        s.backCameraShort,
        s.flashOff,
        s.screenshotSuccess,
        s.cameraSuccess,
        s.running,
        s.captureScreenshot,
        s.takeCameraPhoto,
        s.locking,
        s.lockScreen,
        s.firestorePermissionDenied,
        s.securityRulesUpdateRequired,
        s.firestorePermissionHelp,
        s.localFirstDiagnosisTitle,
        s.localFirstDiagnosisHelp,
        s.localFirstDiagnosisSteps,
        s.accessibilityServiceRequired,
        s.screenshotTimeoutError,
        s.noScreenshotYet,
        s.noScreenshotDesc,
        s.cameraBackLabel,
        s.cameraFrontLabel,
        s.screenLabel,
        s.zoom,
        s.activeApp('YouTube'),
        s.closingApp,
        s.closeAppImmediate,
        s.lockingTablet,
        s.lockTablet,
        s.historyCount(4),
        s.deletingAll,
        s.newBadge,
        s.appLimitsTitle,
        s.appBlockedInstant('Games'),
        s.appUnblocked('Games'),
        s.blacklistSyncFailed,
        s.bonusAdded(15, 'Games'),
        s.bonusSyncFailed,
        s.categorySaved('Games'),
        s.categorySaveFailed,
        s.deleteCategoryTitle,
        s.deleteCategoryConfirm('Games'),
        s.categoryDeleted('Games'),
        s.categoryDeleteFailed,
        s.tabBlacklist(2),
        s.tabCategories(3),
        s.blacklistBanner,
        s.blockedApps(2),
        s.blockApp,
        s.noAppsBlocked,
        s.noAppsBlockedDesc,
        s.addAppToBlacklist,
        s.statusBlocked,
        s.unblock,
        s.timeCategoriesHeader(3),
        s.newCategory,
        s.noCategoriesYet,
        s.noCategoriesDesc,
        s.createFirstCategory,
        s.dailyLimit,
        s.bonusToday,
        s.assignedApps,
        s.noAppsInGroup,
        s.add15MinBonus,
        s.add30MinBonus,
        s.reduce15Min,
        s.timeAdjusted(15, 'Games'),
        s.timeAdjusted(-15, 'Games'),
        s.sharedDailyPool,
        s.sharedPoolHint,
        s.perAppCapLabel,
        s.noPerAppCap,
        s.perAppMaxMinutes(20),
        s.perAppUsageCap(5, 20),
        s.perAppUsageOnly(5),
        s.limitReached,
        s.minutesRemaining(10),
        s.usedOfAllowedToday(20, 60),
        s.moreAppsCount(2),
        s.selectedAppsCount(3),
        s.categoriesBannerText,
        s.bonusPositiveBadge(15),
        s.bonusNegativeBadge(-15),
        s.editCategory,
        s.newTimeCategory,
        s.categoryNameLabel,
        s.categoryNameValidator,
        s.dailyLimitMinutesLabel,
        s.validNumberValidator,
        s.selectAppsForCategory,
        s.noInstalledAppsFound,
        s.searchApps,
        s.saveCategoryButton,
        s.appUnblockConfirm('YouTube'),
        s.tabAppHistory,
        s.appHistoryTitle,
        s.appHistorySubtitle,
        s.noAppHistory,
        s.availableApps,
        s.availableAppsDesc,
        s.searchAvailableApps,
        s.switchKid,
        s.addKid,
        s.globalTimeBankDeltaBanner(10),
        s.globalTimeBankDeltaBanner(-10),
        s.globalTimeBankBadge(10),
        s.globalTimeBankBadge(-10),
        s.customPoolLimitLabel,
        s.customPerAppCapLabel,
        s.customOption,
        s.enterMinutesRangeValidator,
        s.perAppCapExceedsPoolWarning(60, 30),
        s.showAllApps,
        s.showFewerApps,
        s.minuteChipLabel(30),
        s.scheduleModeLabel,
        s.scheduleModeEveryDay,
        s.scheduleModeWeekdayWeekend,
        s.scheduleModeCustom,
        s.weekdaysRangeLabel,
        s.weekendRangeLabel,
        s.enterMinutesRangeZeroValidator,
        s.blockedDayZeroHint,
        s.dayOffBadge,
        s.blockedTodayBadge,
        s.categoryScheduleWeekdayWeekendSummary(30, 60),
        s.dayFullName(1),
        s.dayFullName(7),
        s.dayShortName(1),
        s.categoryScheduleCustomDayChip(1, 0),
        s.categoryScheduleCustomDayChip(6, 60),
        s.bedtimeTitle,
        s.scheduleSaved,
        s.scheduleSaveFailed,
        s.wifiBlockedInstant,
        s.wifiUnblockedInstant,
        s.wifiToggleFailed,
        s.setBedtime,
        s.setWakeupTime,
        s.apply,
        s.wifiBlockedStatus,
        s.wifiActiveStatus,
        s.wifiBlockedDesc,
        s.wifiActiveDesc,
        s.turnWifiOnNow,
        s.turnWifiOffNow,
        s.autoControlBedtime,
        s.autoControlBedtimeDesc,
        s.scheduleTimes,
        s.bedtimeOff,
        s.wakeupOn,
        s.activeWeekdays,
        s.schoolDaysPreset,
        s.everyDayPreset,
        s.dayMo,
        s.dayDi,
        s.dayMi,
        s.dayDo,
        s.dayFr,
        s.daySa,
        s.daySo,
        s.daysSummaryNoDays,
        s.daysSummaryEveryDay,
        s.daysSummarySchoolDays,
        s.daysSummaryMonToFri,
        s.daysSummaryWeekend,
        s.timeBankTitle,
        s.awardCoinsTitle,
        s.quickSelect,
        s.reasonLabel,
        s.enterReasonValidator,
        s.selectIcon,
        s.awardButton,
        s.coinsAwarded(5),
        s.activated,
        s.deactivated,
        s.visibleForChild,
        s.hiddenForChild,
        s.timeCoins,
        s.awardCoins,
        s.addTimeBonus,
        s.reduceTime,
        s.reduceTimeTitle,
        s.applyDeductionButton,
        s.timeReduced(10),
        s.timeBankSyncFailed,
        s.todayImpactTitle,
        s.todayImpactPositive(15),
        s.todayImpactNegative(15),
        s.todayImpactNeutral,
        s.targetCategoryLabel,
        s.allOverallTimeOption,
        s.reduceReasonLabel,
        s.tasksAndRewards,
        s.pendingClaims,
        s.costCoins(10),
        s.doneButton,
        s.rewardFulfilled('Ice cream'),
        s.todayActivity,
        s.historyButton,
        s.noTransactionsToday,
        s.timeBankSettingsTitle,
        s.timeBankSettingsInfo,
        s.enableTimeBank,
        s.enableTimeBankDesc,
        s.visibleToChildTitle,
        s.visibleToChildDesc,
        s.activityHistoryTitle,
        s.todayFilter,
        s.weekFilter,
        s.monthFilter,
        s.earned,
        s.spent,
        s.noActivitiesPeriod,
        s.tasksAndRewardsTitle,
        s.createTaskTitle,
        s.taskTitleLabel,
        s.enterTitleValidator,
        s.rewardCoinsLabel,
        s.withTimerMinutes,
        s.durationMinutesLabel,
        s.enterMinutesValidator,
        s.addButton,
        s.createRewardTitle,
        s.rewardTitleLabel,
        s.costCoinsLabel,
        s.tasksTab,
        s.rewardsTab,
        s.noTasksYet,
        s.addTaskButton,
        s.timerTaskSubtitle(30, 10),
        s.instantTaskSubtitle(5),
        s.noRewardsYet,
        s.addRewardButton,
        s.customMinutesLabel,
        s.quickReasonsLabel,
        s.timeBankExtensionHint,
        s.targetCategoryTag('Games'),
        s.overallTimeTag,
        s.coinActivationBadge,
        s.manualAwardBadge,
        s.manualDeductBadge,
        s.walkieTalkieTitle,
        s.missedCallTitle,
        s.channelSimulatedActive,
        s.channelReady,
        s.holdToTalk,
        s.talking,
        s.audioStreaming,
        s.walkieTalkieRules,
        s.autoPlayVoiceTitle,
        s.autoPlayVoiceSubtitle,
        s.childCanInitiateTitle,
        s.childCanInitiateSubtitle,
        s.devicesTitle,
        s.quickActionWalkieTalkie,
        s.chatInputHint,
        s.recordingLabel,
        s.tapMicToRecord,
        s.deleteMessageTitle,
        s.deleteMessageConfirm,
        s.messageDeleted,
        s.voiceMessageLabel,
        s.noFamilyMessagesTitle,
        s.noFamilyMessagesSubtitle,
        s.micPermissionRequired,
        s.recordingTooShort,
        s.sendFailed,
        s.deleteFailed,
        s.editMessage,
        s.editMessageHint,
        s.editedLabel,
        s.reactToMessage,
        s.editFailed,
        s.reactFailed,
        s.unreadMessagesBadge(2),
        s.newChatMessageFrom('Emma'),
        s.newVoiceMessageNotification,
        s.chatReceiptSent,
        s.chatReceiptDelivered,
        s.chatReceiptRead,
        s.callHistoryTitle,
        s.chatMessagesTitle,
        s.allCalls,
        s.incomingCalls,
        s.outgoingCalls,
        s.missedCalls,
        s.allApps,
        s.appWhatsApp,
        s.appSms,
        s.appTelegram,
        s.appSignal,
        s.syncNow,
        s.syncing,
        s.syncSuccess,
        s.syncFailed,
        s.noCallsFound,
        s.noChatsFound,
        s.searchCallsPlaceholder,
        s.searchChatsPlaceholder,
        s.incomingLabel,
        s.outgoingLabel,
        s.missedLabel,
        s.rejectedLabel,
        s.offlineNotice,
        s.lastSyncedLabel('12:00'),
        s.neverSynced,
        s.conversationsTitle,
        s.chatDetailTitle('Alex'),
        s.noMessagesInChat,
        s.today,
        s.yesterday,
        s.alarmClockTitle,
        s.alarmSaved,
        s.alarmSaveFailed,
        s.alarmEnabledStatus,
        s.alarmDisabledStatus,
        s.alarmRingingStatus,
        s.alarmEnabledDesc,
        s.alarmDisabledDesc,
        s.alarmRingingDesc,
        s.stopAlarmNow,
        s.alarmStopped,
        s.alarmStopFailed,
        s.enableAlarmClock,
        s.enableAlarmClockDesc,
        s.alarmTimeSection,
        s.tapToChangeTime,
        s.setAlarmTime,
        s.alarmRepeatSection,
        s.alarmOnce,
        s.alarmLabelSection,
        s.alarmLabelHint,
        s.alarmVibrate,
        s.alarmVibrateDesc,
        s.alarmSnoozeSection,
        s.snoozeMinutesLabel(10),
        s.nextAlarmAt('07:00'),
        s.alarmPermissionWarningTitle,
        s.alarmExactPermissionMissingDesc,
        s.alarmFullScreenPermissionMissingDesc,
        s.defaultChildDeviceName,
        s.childEmulatorName,
        s.defaultCategoryGames,
        s.defaultCategoryVideos,
        s.defaultCategoryLearning,
        s.chatOutgoingPreview('Hi'),
        s.chatMessagesCount(2),
        s.callLogsHttpFailed(500),
        s.chatLogsHttpFailed(502),
        s.screenshotPermissionDeniedError,
        s.shortMinuteUnit,
        s.p2pUpdateWebUnsupported,
        s.apkFileNotFound,
        s.apkFileEmpty,
        s.apkUploadFailed(500, 'err'),
        s.webApkInstallUnsupported,
        s.downloadedFileNotFound,
        s.nativeInstallerFailed,
        s.downloadUpdateHttpFailed(404),
        s.allDownloadCandidatesFailed,
        s.p2pApkOnlyAndroidDesktop,
        s.dashboardTabFocus,
        s.dashboardTabOverview,
        s.otherVolumesSection,
        s.sectionCommunication,
        s.sectionTimeAndRules,
        s.sectionAudioAndSystem,
        s.alarmStatusActive('06:45'),
        s.alarmStatusOff,
        s.alarmStatusUnknown,
        s.sharedPoolRemainingBadge('Games', 26),
        s.sharedPoolRemainingMinutesOnly(26),
        s.sharedPoolLimitReached('Games'),
        s.backgroundNotificationsTitle,
        s.backgroundNotificationsSubtitle,
        s.takeScreenshotNow,
        s.headerChatTooltip,
        s.audioControlsShortcut,
        s.backupSettingsTitle,
        s.backupSettingsButton,
        s.quickActionBackup,
        s.backupStatusTitle,
        s.backupLastRunLabel('2026-12-25 12:00'),
        s.backupNeverRun,
        s.backupLastFileLabel('familylink-backup-2026-12-25.json'),
        s.backupFolderLocationLabel('Backups'),
        s.backupDefaultFolderName,
        s.backupAutoDailyTitle,
        s.backupAutoDailySubtitle,
        s.backupFolderSectionTitle,
        s.backupPickFolderButton,
        s.backupResetFolderButton,
        s.backupFolderUpdated('Backups'),
        s.backupFolderReset,
        s.backupNowButton,
        s.backupExportButton,
        s.backupRestoreButton,
        s.backupInProgress,
        s.backupSuccessToast('backup.json'),
        s.backupFailedToast('err'),
        s.backupExportSuccess,
        s.backupExportCancelled,
        s.backupExportFailed('err'),
        s.backupRestoreDialogTitle,
        s.backupRestoreDialogDesc,
        s.backupPreviewFile('backup.json'),
        s.backupPreviewCreatedAt('2026-12-25 12:00'),
        s.backupPreviewAppVersion('1.2.7'),
        s.backupPreviewDevices(1),
        s.backupPreviewDevices(2),
        s.backupPreviewCategories(1),
        s.backupPreviewCategories(3),
        s.backupRestoreConfirmButton,
        s.backupRestoreSuccess(2, 1),
        s.backupRestoreInvalidFile,
        s.backupRestoreFailed('err'),
        s.backupOsAutoBackupTitle,
        s.backupOsAutoBackupDesc,
        s.backupWebFallbackHint,
        s.backupLastErrorLabel('err'),
        s.protectionHealthTitle,
        s.quickActionProtectionHealth,
        s.healthStatusHealthy,
        s.healthStatusWarning,
        s.healthStatusCritical,
        s.healthIssuesSummary(1),
        s.healthIssuesSummary(3),
        s.healthCriticalBadge(1),
        s.healthWarningBadge(1),
        s.healthWarningBadge(2),
        s.healthAllGoodSubtitle,
        s.healthBannerCriticalTitle(1),
        s.healthBannerCriticalTitle(2),
        s.healthBannerWarningTitle(1),
        s.healthBannerWarningTitle(2),
        s.healthBannerTapToInspect,
        s.healthSectionCritical,
        s.healthSectionFeatures,
        s.healthStatusOkBadge,
        s.healthStatusMissingBadge,
        s.healthStatusCriticalBadge,
        s.healthStatusZombieBadge,
        s.healthLoadFailed,
        s.healthMetaSummary(34, '1.2.7'),
        s.healthCheckAccessibilityTitle,
        s.healthCheckAccessibilityZombieHint,
        s.healthCheckAccessibilityOffHint,
        s.healthCheckUsageAccessTitle,
        s.healthCheckUsageAccessHint,
        s.healthCheckBatteryOptTitle,
        s.healthCheckBatteryOptHint,
        s.healthCheckBgServiceTitle,
        s.healthCheckBgServiceHint,
        s.healthCheckOverlayTitle,
        s.healthCheckOverlayHint,
        s.healthCheckExactAlarmsTitle,
        s.healthCheckExactAlarmsHint,
        s.healthCheckFullScreenIntentTitle,
        s.healthCheckFullScreenIntentHint,
        s.healthCheckNotificationsTitle,
        s.healthCheckNotificationsHint,
        s.healthCheckChatListenerTitle,
        s.healthCheckChatListenerHint,
        s.healthCheckDndTitle,
        s.healthCheckDndHint,
        s.healthCheckCameraTitle,
        s.healthCheckCameraHint,
        s.healthCheckCallLogTitle,
        s.healthCheckCallLogHint,
        s.healthCheckParentPinTitle,
        s.healthCheckParentPinHint,
        s.householdPauseTitle,
        s.householdPauseSubtitle,
        s.householdPauseActiveSummary(1, 2),
        s.pauseModeTitle,
        s.pauseModeSheetTitle,
        s.pauseModeSheetSubtitle,
        s.pausePresetLabel,
        s.pausePresetDinner,
        s.pausePresetDinnerChip,
        s.pausePresetHomework,
        s.pausePresetHomeworkChip,
        s.pausePresetCustom,
        s.pauseDurationLabel,
        s.pauseDurationHint,
        s.pauseDurationRangeError,
        s.pauseCustomLabelField,
        s.pauseCustomLabelHint,
        s.pauseAllowLearningTitle,
        s.pauseAllowLearningSubtitle,
        s.pauseStopAudioTitle,
        s.pauseStopAudioSubtitle,
        s.pauseTargetScopeLabel,
        s.pauseScopeThisChild,
        s.pauseScopeAllChildren(2),
        s.pauseStartButton,
        s.pauseResumeNowButton,
        s.pauseResumeAllButton,
        s.pauseQuickCardTitle,
        s.pauseQuickCardSubtitle,
        s.quickActionPauseMode,
        s.pauseBannerTitle('Dinner'),
        s.pauseBannerTitle(''),
        s.pauseRemainingMinutes(30),
        s.pauseLearningAllowedBadge,
        s.pauseBadgeLabel('Dinner', 30),
        s.pauseBadgeLabel('', 15),
        s.pauseResultAllSuccess(1, 1),
        s.pauseResultAllSuccess(2, 2),
        s.pauseResultPartial(1, 2, 1),
        s.pauseResultAllFailed(1),
        s.pauseResultAllFailed(2),
        s.resumeResultAllSuccess(1, 1),
        s.resumeResultAllSuccess(2, 2),
        s.resumeResultPartial(1, 2, 1),
        s.resumeResultAllFailed,
        // Battery telemetry (#1)
        s.batteryLabel,
        s.batteryCharging,
        s.batteryLow,
        s.batteryUnknown,
        s.batteryPercentLabel(75),
        s.batteryChargingPercentLabel(80),
        // Usage summary (#12)
        s.usageSummaryTitle,
        s.usageSummaryPrivacyBadge,
        s.usagePeriodToday,
        s.usagePeriod7Days,
        s.usagePeriod30Days,
        s.usageBaselineTitle,
        s.usageBaselineBody,
        s.usageNoData,
        s.usageSummaryTotalScreenTime('1h 20m'),
        s.usageSummaryDeltaUp('15', '7 Days'),
        s.usageSummaryDeltaDown('10', '7 Days'),
        s.usageSummaryDeltaFlat,
        s.usageSummaryTopRisingCategory('Games', '30m'),
        s.usageSummaryTopFallingCategory('Video', '15m'),
        s.usageSummaryTopApp('YouTube', '45m'),
        s.usageSummaryLimitPressure('Games', 3),
        s.usageSummaryBlockedAttempts(1),
        s.usageSummaryBlockedAttempts(4),
        s.usageSummaryWeekdayWeekend('1h', '2h'),
        s.usageSummaryPeakTime('Afternoon', '48'),
        s.usageBucketMorning,
        s.usageBucketAfternoon,
        s.usageBucketEvening,
        s.usageBucketNight,
        s.usageSummaryRefresh,
        s.usageSummaryViewCategories,
        s.usageSummaryViewHistory,
        s.usageSummaryLastUpdated('14:30'),
        s.usageSummaryOfflineCache,
        // Glance widget card
        s.glanceCardTitle,
        s.glanceLastScreenshot,
        s.glanceNoScreenshot,
        s.glanceCaptureNow,
        s.glanceCapturing,
        s.glanceOpenGallery,
        s.glanceAudioPlaying,
        s.glanceBedtimeActive,
        s.glanceOffline,
        s.glanceOnline,
        // Bedtime Activity Alerts (#22)
        s.bedtimeAlertsTitle,
        s.bedtimeAlertsSubtitle,
        s.bedtimeAlertsEnableToggle,
        s.bedtimeAlertsEnableDesc,
        s.bedtimeAlertsWifiWarningBanner,
        s.bedtimeAlertsStatusActiveWindow,
        s.bedtimeAlertsStatusSnoozed('21:05'),
        s.bedtimeAlertsSchoolDaysTitle,
        s.bedtimeAlertsSchoolDaysRange,
        s.bedtimeAlertsWeekendTitle,
        s.bedtimeAlertsWeekendRange,
        s.bedtimeAlertsStartTime,
        s.bedtimeAlertsEndTime,
        s.bedtimeAlertsTonightOverrideTitle,
        s.bedtimeAlertsTonightOverrideToggle,
        s.bedtimeAlertsTonightOverrideHint,
        s.bedtimeAlertsHolidayTitle,
        s.bedtimeAlertsHolidayToggle,
        s.bedtimeAlertsHolidayStartDate,
        s.bedtimeAlertsHolidayEndDate,
        s.bedtimeAlertsHolidayHint,
        s.bedtimeAlertsAllowedAppsTitle,
        s.bedtimeAlertsAllowedAppsSubtitle,
        s.bedtimeAlertsAllowedAppsCount(1),
        s.bedtimeAlertsAllowedAppsCount(3),
        s.bedtimeAlertsAllowedAppsEdit,
        s.bedtimeAlertsAllowedAppsModalTitle,
        s.bedtimeAlertsAllowedAppsSearchHint,
        s.bedtimeAlertsAllowedAppsEmpty,
        s.bedtimeAlertsAllowedAppsAudioBadge,
        s.bedtimeAlertsAllowedAppsClockNote,
        s.bedtimeAlertsSaved,
        s.bedtimeAlertsSaveFailed,
        s.bedtimeAlertsSnooze5Min,
        s.bedtimeAlertsSnoozedSuccess,
        s.bedtimeAlertsSnoozeFailed,
        s.bedtimeAlertsLoadFailed,
        s.quickActionWifiLock,
        s.tamperSheetTitle,
        s.tamperWifiLockTitle,
        s.tamperWifiLockSubtitle,
        s.tamperAutoRecoverTitle,
        s.tamperAutoRecoverSubtitle,
        s.tamperExemptionHint,
        s.tamperEventsTitle,
        s.tamperNoEvents,
        s.tamperAckAllButton,
        s.tamperEventWifiDisabled,
        s.tamperEventAirplaneMode,
        s.tamperAutoRecoveredBadge,
        s.tamperDurationSeconds(42),
        s.tamperSyncError,
        s.tamperBannerTitle(1),
        s.tamperBannerTitle(3),
        s.tamperBannerTapToInspect,
        s.tamperBannerDismiss,
      ];

      final enValues = collectAll(en);
      final deValues = collectAll(de);
      expect(enValues.length, deValues.length);

      for (int i = 0; i < enValues.length; i++) {
        expect(enValues[i], isNotEmpty, reason: 'EN entry $i should not be empty');
        expect(deValues[i], isNotEmpty, reason: 'DE entry $i should not be empty');
      }

      expect(en.timeUnit, '');
      expect(de.timeUnit, ' Uhr');
    });
  });
}
