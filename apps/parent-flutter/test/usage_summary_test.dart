import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:parent_app/l10n/app_strings.dart';
import 'package:parent_app/usage_summary/usage_summary_card.dart';
import 'package:parent_app/usage_summary/usage_summary_engine.dart';
import 'package:parent_app/usage_summary/usage_telemetry_models.dart';
import 'package:parent_app/usage_summary/usage_telemetry_repository.dart';

UsageTelemetryPayload _buildSample14DayPayload() {
  // 2026-04-01 (Wed) .. 2026-04-14 (Tue)
  final days = <DailyUsageRecord>[];
  for (int i = 1; i <= 14; i++) {
    final dayStr = '2026-04-${i.toString().padLeft(2, '0')}';
    final dt = DateTime.parse(dayStr);
    final isWeekend =
        dt.weekday == DateTime.saturday || dt.weekday == DateTime.sunday;
    final isCurrentWeek = i >= 8;
    final gamesMins = isCurrentWeek ? (isWeekend ? 80 : 60) : (isWeekend ? 50 : 35);
    final videoMins = isCurrentWeek ? 25 : 40;
    final capHits = (isCurrentWeek && (i == 9 || i == 11 || i == 14)) ? 1 : 0;
    final blocked = (isCurrentWeek && i == 14) ? 2 : (isCurrentWeek && i == 12 ? 1 : 0);

    days.add(
      DailyUsageRecord(
        date: dayStr,
        totalMinutes: gamesMins + videoMins,
        categories: [
          CategoryDailyRecord(
            categoryId: 'cat-games',
            categoryName: 'Games',
            usedMinutes: gamesMins,
            baseLimitMinutes: 60,
            capHitCount: capHits,
          ),
          CategoryDailyRecord(
            categoryId: 'cat-video',
            categoryName: 'Video',
            usedMinutes: videoMins,
            baseLimitMinutes: 45,
          ),
        ],
        packages: [
          PackageDailyRecord(
            packageName: 'com.mojang.minecraft',
            appName: 'Minecraft',
            categoryId: 'cat-games',
            usedMinutes: gamesMins,
            blockedCategoryCapCount: blocked,
          ),
          PackageDailyRecord(
            packageName: 'com.google.android.youtube',
            appName: 'YouTube',
            categoryId: 'cat-video',
            usedMinutes: videoMins,
          ),
        ],
        timeOfDayBucketSeconds: {
          UsageTimeBuckets.morning: 600,
          UsageTimeBuckets.afternoon: 3600,
          UsageTimeBuckets.evening: 1200,
          UsageTimeBuckets.night: 0,
        },
        globalTimeBankDeltaMinutes: isCurrentWeek ? -10 : 5,
      ),
    );
  }
  return UsageTelemetryPayload(
    days: days,
    generatedAt: DateTime.parse('2026-04-14T18:00:00Z'),
    timezone: 'Europe/Berlin',
  );
}

Widget _wrapCard(
  Widget child, {
  Brightness brightness = Brightness.dark,
  Locale locale = const Locale('en'),
}) {
  AppStrings.manualLocale = locale;
  return MaterialApp(
    locale: locale,
    theme: ThemeData(
      useMaterial3: true,
      brightness: brightness,
      colorScheme: ColorScheme.fromSeed(
        seedColor: const Color(0xFF6366F1),
        brightness: brightness,
      ),
    ),
    home: MediaQuery(
      data: const MediaQueryData(
        size: Size(412, 800),
        padding: EdgeInsets.only(bottom: 48),
        viewPadding: EdgeInsets.only(bottom: 48),
      ),
      child: Scaffold(
        body: SingleChildScrollView(
          padding: const EdgeInsets.fromLTRB(16, 16, 16, 64),
          child: child,
        ),
      ),
    ),
  );
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    AppStrings.manualLocale = const Locale('en');
  });

  tearDown(() {
    AppStrings.manualLocale = null;
  });

  group('UsageTelemetryPayload JSON round-trip', () {
    test('serializes and parses all fields faithfully', () {
      final original = _buildSample14DayPayload();
      final jsonStr = jsonEncode(original.toJson());
      final parsed = UsageTelemetryPayload.fromJson(
        Map<String, dynamic>.from(jsonDecode(jsonStr) as Map),
      );

      expect(parsed.days.length, 14);
      expect(parsed.timezone, 'Europe/Berlin');
      expect(parsed.sortedDays.last.date, '2026-04-14');
      expect(parsed.sortedDays.last.totalMinutes, 85);
      expect(parsed.sortedDays.last.totalBlockedAttempts, 2);
      expect(parsed.sortedDays.last.timeOfDayBucketSeconds['afternoon'], 3600);
      expect(parsed.sortedDays.last.globalTimeBankDeltaMinutes, -10);
    });

    test('parses exact verbatim Child Android UsageTelemetryManager JSON', () {
      const childJson = '''
{
  "status": "success",
  "daysRequested": 30,
  "retentionDays": 30,
  "todayDate": "2026-04-14",
  "generatedAtMs": 1776189600000,
  "days": [
    {
      "date": "2026-04-13",
      "totalUsageSeconds": 2400,
      "totalBlockedAttempts": 1,
      "globalTimeBankDeltaMinutes": 10,
      "timeOfDayBucketsSeconds": {
        "morning": 300,
        "afternoon": 1800,
        "evening": 300,
        "night": 0
      },
      "categories": [
        {
          "id": "cat-games",
          "name": "Games",
          "usageSeconds": 2400,
          "limitMinutes": 60,
          "bonusMinutes": 5,
          "capHitCount": 1,
          "outsideWindowCount": 0
        }
      ],
      "packages": [
        {
          "packageName": "com.mojang.minecraft",
          "appName": "Minecraft",
          "usageSeconds": 2400,
          "limitMinutes": 40,
          "blockedBlacklistCount": 0,
          "blockedAppCapCount": 1,
          "blockedCategoryCapCount": 0,
          "blockedOutsideWindowCount": 0,
          "totalBlockedAttempts": 1
        }
      ]
    },
    {
      "date": "2026-04-14",
      "totalUsageSeconds": 5400,
      "totalBlockedAttempts": 4,
      "globalTimeBankDeltaMinutes": -15,
      "timeOfDayBucketsSeconds": {
        "morning": 600,
        "afternoon": 3600,
        "evening": 1200,
        "night": 0
      },
      "categories": [
        {
          "id": "cat-games",
          "name": "Games",
          "usageSeconds": 3600,
          "limitMinutes": 60,
          "bonusMinutes": 0,
          "capHitCount": 2,
          "outsideWindowCount": 1
        },
        {
          "id": "cat-video",
          "name": "Video",
          "usageSeconds": 1800,
          "limitMinutes": 45,
          "bonusMinutes": 0,
          "capHitCount": 0,
          "outsideWindowCount": 0
        }
      ],
      "packages": [
        {
          "packageName": "com.mojang.minecraft",
          "appName": "Minecraft",
          "usageSeconds": 3600,
          "limitMinutes": 60,
          "blockedBlacklistCount": 0,
          "blockedAppCapCount": 0,
          "blockedCategoryCapCount": 2,
          "blockedOutsideWindowCount": 1,
          "totalBlockedAttempts": 3
        },
        {
          "packageName": "com.example.blocked",
          "appName": "Blocked App",
          "usageSeconds": 0,
          "limitMinutes": 0,
          "blockedBlacklistCount": 0,
          "blockedAppCapCount": 0,
          "blockedCategoryCapCount": 0,
          "blockedOutsideWindowCount": 0,
          "totalBlockedAttempts": 1
        }
      ]
    }
  ]
}
''';

      final payload = UsageTelemetryPayload.fromJson(
        Map<String, dynamic>.from(jsonDecode(childJson) as Map),
      );
      expect(payload.status, 'success');
      expect(payload.daysRequested, 30);
      expect(payload.retentionDays, 30);
      expect(payload.todayDate, '2026-04-14');
      expect(payload.generatedAt?.millisecondsSinceEpoch, 1776189600000);
      expect(payload.days.length, 2);

      final day1 = payload.days[0];
      expect(day1.totalMinutes, 40);
      expect(day1.totalBlockedAttempts, 1);
      expect(day1.categories.first.usedMinutes, 40);
      expect(day1.categories.first.baseLimitMinutes, 60);
      expect(day1.categories.first.bonusMinutes, 5);
      expect(day1.categories.first.capHitCount, 1);
      expect(day1.packages.first.usedMinutes, 40);
      expect(day1.packages.first.totalBlockedCount, 1);

      final day2 = payload.days[1];
      expect(day2.totalMinutes, 90);
      expect(day2.totalBlockedAttempts, 4);
      expect(day2.categories[0].usedMinutes, 60);
      expect(day2.categories[1].usedMinutes, 30);
      expect(day2.packages[0].usedMinutes, 60);
      expect(day2.packages[0].totalBlockedCount, 3);
      expect(day2.packages[1].totalBlockedCount, 1);
      expect(day2.timeOfDayBucketSeconds['afternoon'], 3600);
      expect(day2.globalTimeBankDeltaMinutes, -15);

      // Feed directly into UsageSummaryEngine to confirm end-to-end grounding
      final summary = UsageSummaryEngine.summarize(
        payload,
        UsageSummaryPeriod.today,
        const AppStringsEn(),
      );
      expect(summary.isCollectingBaseline, isFalse);
      expect(summary.totalMinutes, 90);
      expect(summary.totalBlockedAttempts, 4);
      expect(summary.peakBucket, UsageTimeBuckets.afternoon);
      expect(
        summary.bullets.any((b) => b.text.contains('Minecraft (1h)')),
        isTrue,
      );
      expect(
        summary.bullets.any((b) => b.text.contains('Games hit its limit 2×')),
        isTrue,
      );
    });
  });

  group('UsageSummaryEngine deterministic calculations', () {
    test('returns collecting-baseline state when fewer than 2 days exist', () {
      final single = UsageTelemetryPayload(
        days: [
          const DailyUsageRecord(date: '2026-04-14', totalMinutes: 45),
        ],
      );
      final enResult = UsageSummaryEngine.summarize(
        single,
        UsageSummaryPeriod.week,
        const AppStringsEn(),
      );
      expect(enResult.isCollectingBaseline, isTrue);
      expect(enResult.daysAvailable, 1);
      expect(enResult.bullets, isEmpty);

      final emptyResult = UsageSummaryEngine.summarize(
        const UsageTelemetryPayload(),
        UsageSummaryPeriod.today,
        const AppStringsDe(),
      );
      expect(emptyResult.isCollectingBaseline, isTrue);
      expect(emptyResult.daysAvailable, 0);
    });

    test('computes grounded today, week & month summaries in EN and DE', () {
      final payload = _buildSample14DayPayload();

      final weekEn = UsageSummaryEngine.summarize(
        payload,
        UsageSummaryPeriod.week,
        const AppStringsEn(),
      );
      expect(weekEn.isCollectingBaseline, isFalse);
      // Current week (Apr 8..14): 5 weekdays * (60+25) + 2 weekend * (80+25) = 425 + 210 = 635
      expect(weekEn.totalMinutes, 635);
      // Prior week (Apr 1..7): 5 weekdays * (35+40) + 2 weekend * (50+40) = 375 + 180 = 555
      expect(weekEn.deltaMinutes, 80);
      expect(weekEn.totalBlockedAttempts, 3);
      expect(weekEn.weekdayAvgMinutes, 85.0);
      expect(weekEn.weekendAvgMinutes, 105.0);
      expect(weekEn.peakBucket, UsageTimeBuckets.afternoon);
      expect(weekEn.peakBucketPercent, closeTo(66.67, 0.1));
      expect(weekEn.bullets.length, inInclusiveRange(2, 4));
      expect(
        weekEn.bullets.any((b) => b.text.contains('Games hit its limit 3×')),
        isTrue,
      );
      expect(
        weekEn.bullets.any((b) => b.text.contains('Games is up by')),
        isTrue,
      );
      expect(
        weekEn.bullets.any((b) => b.text.contains('Minecraft')),
        isTrue,
      );

      final todayDe = UsageSummaryEngine.summarize(
        payload,
        UsageSummaryPeriod.today,
        const AppStringsDe(),
      );
      expect(todayDe.totalMinutes, 85);
      expect(todayDe.totalBlockedAttempts, 2);
      expect(todayDe.bullets.isNotEmpty, isTrue);
      expect(
        todayDe.bullets.any((b) => b.text.contains('Games erreichte Limit 1×')),
        isTrue,
      );

      final monthEn = UsageSummaryEngine.summarize(
        payload,
        UsageSummaryPeriod.month,
        const AppStringsEn(),
      );
      expect(monthEn.totalMinutes, 635 + 555);
      expect(monthEn.deltaPercent, isNotNull);
      expect(monthEn.weekdayAvgMinutes, isNotNull);
      expect(monthEn.weekendAvgMinutes, isNotNull);
    });

    test('normalizes uneven prior week window by daily average to avoid overstated growth', () {
      // 7 current days @ 60 min/day vs 2 prior days @ 60 min/day -> 0 delta!
      final days = <DailyUsageRecord>[];
      for (int i = 6; i <= 14; i++) {
        days.add(
          DailyUsageRecord(
            date: '2026-04-${i.toString().padLeft(2, '0')}',
            totalMinutes: 60,
            categories: const [
              CategoryDailyRecord(
                categoryId: 'cat-games',
                categoryName: 'Games',
                usedMinutes: 60,
              ),
            ],
          ),
        );
      }
      final result = UsageSummaryEngine.summarize(
        UsageTelemetryPayload(days: days),
        UsageSummaryPeriod.week,
        const AppStringsEn(),
      );
      expect(result.deltaMinutes, 0);
      expect(
        result.bullets.any((b) => b.id.startsWith('cat_rise_')),
        isFalse,
      );
      expect(
        result.bullets.any((b) => b.id.startsWith('cat_fall_')),
        isFalse,
      );
    });
  });

  group('UsageTelemetryRepository network + offline cache', () {
    test('fetches with X-Buddy-Token, caches locally, preserves cache on error',
        () async {
      final sample = _buildSample14DayPayload();
      String? capturedToken;
      bool shouldFail = false;

      final mockClient = MockClient((req) async {
        capturedToken = req.headers['X-Buddy-Token'];
        if (shouldFail) return http.Response('Offline', 503);
        return http.Response(jsonEncode(sample.toJson()), 200);
      });

      final repo = UsageTelemetryRepository(httpClient: mockClient);
      final fetched = await repo.fetchTelemetry(
        deviceId: 'dev-1',
        childToken: 'secret-tok',
        localIpAddress: '192.168.1.99',
      );
      expect(capturedToken, 'secret-tok');
      expect(fetched, isNotNull);
      expect(fetched!.days.length, 14);
      expect(repo.isFromCacheFor('dev-1'), isFalse);

      // Now simulate device unreachable -> keeps cached data and marks fromCache
      shouldFail = true;
      final afterFail = await repo.fetchTelemetry(
        deviceId: 'dev-1',
        childToken: 'secret-tok',
        localIpAddress: '192.168.1.99',
      );
      expect(afterFail, isNotNull);
      expect(afterFail!.days.length, 14);
      expect(repo.isFromCacheFor('dev-1'), isTrue);

      // Fresh repository instance loads offline cache from SharedPreferences
      final freshRepo = UsageTelemetryRepository(httpClient: mockClient);
      final loadedCache = await freshRepo.loadCachedTelemetry('dev-1');
      expect(loadedCache, isNotNull);
      expect(loadedCache!.days.length, 14);
      expect(freshRepo.isFromCacheFor('dev-1'), isTrue);

      repo.dispose();
      freshRepo.dispose();
    });
  });

  group('UsageSummaryCard widget tests', () {
    for (final brightness in [Brightness.dark, Brightness.light]) {
      testWidgets(
          'renders periods, 100% Local badge, collapse & deep links (${brightness.name})',
          (tester) async {
        await tester.binding.setSurfaceSize(const Size(412, 800));
        addTearDown(() => tester.binding.setSurfaceSize(null));

        int categoriesTapped = 0;
        int historyTapped = 0;

        await tester.pumpWidget(
          _wrapCard(
            UsageSummaryCard(
              payload: _buildSample14DayPayload(),
              onNavigateToCategories: () => categoriesTapped++,
              onNavigateToHistory: () => historyTapped++,
            ),
            brightness: brightness,
            locale: const Locale('en'),
          ),
        );
        await tester.pumpAndSettle();

        expect(find.text('100% Local'), findsOneWidget);
        expect(find.byKey(const ValueKey('usage_summary_total_label')), findsOneWidget);

        // Switch period to Today
        await tester.tap(find.text('Today'));
        await tester.pumpAndSettle();
        expect(find.textContaining('1h 25m'), findsOneWidget);

        // Switch period to 30 Days
        await tester.tap(find.text('30 Days'));
        await tester.pumpAndSettle();
        expect(find.textContaining('19h 50m'), findsOneWidget);

        // Tap deep-link buttons
        await tester.tap(find.byKey(const ValueKey('usage_summary_link_categories')));
        await tester.tap(find.byKey(const ValueKey('usage_summary_link_history')));
        expect(categoriesTapped, 1);
        expect(historyTapped, 1);

        // Collapse and expand
        await tester.tap(find.byKey(const ValueKey('usage_summary_collapse_btn')));
        await tester.pumpAndSettle();
        expect(
          find.byKey(const ValueKey('usage_summary_period_selector')),
          findsNothing,
        );

        await tester.tap(find.byKey(const ValueKey('usage_summary_collapse_btn')));
        await tester.pumpAndSettle();
        expect(
          find.byKey(const ValueKey('usage_summary_period_selector')),
          findsOneWidget,
        );
        expect(tester.takeException(), isNull);
      });
    }

    testWidgets('shows collecting baseline notice in German when < 2 days',
        (tester) async {
      await tester.pumpWidget(
        _wrapCard(
          const UsageSummaryCard(
            payload: UsageTelemetryPayload(
              days: [DailyUsageRecord(date: '2026-04-14', totalMinutes: 30)],
            ),
          ),
          locale: const Locale('de'),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('100 % Lokal'), findsOneWidget);
      expect(
        find.byKey(const ValueKey('usage_summary_baseline_notice')),
        findsOneWidget,
      );
      expect(find.text('Basis wird gesammelt'), findsOneWidget);
    });
  });
}
