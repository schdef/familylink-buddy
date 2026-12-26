import '../l10n/app_strings.dart';
import 'usage_telemetry_models.dart';

/// Pure deterministic, 100% local/offline usage summary engine (Phase 1).
///
/// Zero LLM calls, zero network access, zero fabricated numbers: every output
/// metric is computed directly from the supplied [UsageTelemetryPayload].
class UsageSummaryEngine {
  const UsageSummaryEngine._();

  static const int minBaselineDays = 2;
  static const int limitPressureAlertThreshold = 3;

  static UsageSummaryResult summarize(
    UsageTelemetryPayload payload,
    UsageSummaryPeriod period,
    AppStrings strings, {
    String? referenceDate,
    bool isFromCache = false,
  }) {
    final sorted = payload.sortedDays;
    final filtered = referenceDate == null || referenceDate.isEmpty
        ? sorted
        : sorted.where((d) => d.date.compareTo(referenceDate) <= 0).toList();

    final daysWithUsageOrData = filtered.length;
    if (daysWithUsageOrData < minBaselineDays) {
      final singleTotal = filtered.isEmpty ? 0 : filtered.last.totalMinutes;
      final singleBlocked =
          filtered.isEmpty ? 0 : filtered.last.totalBlockedAttempts;
      return UsageSummaryResult(
        period: period,
        isCollectingBaseline: true,
        daysAvailable: daysWithUsageOrData,
        totalMinutes: singleTotal,
        dailyAvgMinutes: singleTotal.toDouble(),
        totalBlockedAttempts: singleBlocked,
        bullets: const [],
        isFromCache: isFromCache,
      );
    }

    final anchorRecord = filtered.last;
    final anchorDate = anchorRecord.parsedDate ?? DateTime.now();

    final List<DailyUsageRecord> currentWindow;
    final List<DailyUsageRecord> previousWindow;
    final String comparisonLabel;

    switch (period) {
      case UsageSummaryPeriod.today:
        currentWindow = [anchorRecord];
        final prior7Start = anchorDate.subtract(const Duration(days: 7));
        previousWindow = filtered.where((d) {
          if (d.date == anchorRecord.date) return false;
          final dt = d.parsedDate;
          if (dt == null) return false;
          return !dt.isBefore(prior7Start) && dt.isBefore(anchorDate);
        }).toList();
        comparisonLabel = strings.usagePeriod7Days;
        break;
      case UsageSummaryPeriod.week:
        final currentStart = anchorDate.subtract(const Duration(days: 6));
        final prevStart = anchorDate.subtract(const Duration(days: 13));
        currentWindow = filtered.where((d) {
          final dt = d.parsedDate;
          if (dt == null) return false;
          return !dt.isBefore(currentStart) && !dt.isAfter(anchorDate);
        }).toList();
        previousWindow = filtered.where((d) {
          final dt = d.parsedDate;
          if (dt == null) return false;
          return !dt.isBefore(prevStart) && dt.isBefore(currentStart);
        }).toList();
        comparisonLabel = strings.usagePeriod7Days;
        break;
      case UsageSummaryPeriod.month:
        final currentStart = anchorDate.subtract(const Duration(days: 29));
        final inMonth = filtered.where((d) {
          final dt = d.parsedDate;
          if (dt == null) return false;
          return !dt.isBefore(currentStart) && !dt.isAfter(anchorDate);
        }).toList();
        if (inMonth.length >= 14) {
          final split = inMonth.length ~/ 2;
          previousWindow = inMonth.sublist(0, split);
          currentWindow = inMonth;
        } else {
          currentWindow = inMonth;
          previousWindow = const [];
        }
        comparisonLabel = strings.usagePeriod7Days;
        break;
    }

    final totalMinutes =
        currentWindow.fold<int>(0, (sum, d) => sum + d.totalMinutes);
    final dailyAvgMinutes =
        currentWindow.isEmpty ? 0.0 : totalMinutes / currentWindow.length;
    final totalBlocked =
        currentWindow.fold<int>(0, (sum, d) => sum + d.totalBlockedAttempts);

    // Compute exact delta vs comparison period.
    int? deltaMinutes;
    double? deltaPercent;
    if (previousWindow.isNotEmpty) {
      if (period == UsageSummaryPeriod.today) {
        final prevAvg =
            previousWindow.fold<int>(0, (s, d) => s + d.totalMinutes) /
                previousWindow.length;
        deltaMinutes = (totalMinutes - prevAvg).round();
        if (prevAvg > 0) {
          deltaPercent = ((totalMinutes - prevAvg) / prevAvg) * 100.0;
        }
      } else if (period == UsageSummaryPeriod.week) {
        final prevTotal =
            previousWindow.fold<int>(0, (s, d) => s + d.totalMinutes);
        final prevAvg = prevTotal / previousWindow.length;
        if (previousWindow.length == currentWindow.length) {
          deltaMinutes = totalMinutes - prevTotal;
          if (prevTotal > 0) {
            deltaPercent = ((totalMinutes - prevTotal) / prevTotal) * 100.0;
          }
        } else {
          final curAvg = dailyAvgMinutes;
          deltaMinutes = ((curAvg - prevAvg) * currentWindow.length).round();
          if (prevAvg > 0) {
            deltaPercent = ((curAvg - prevAvg) / prevAvg) * 100.0;
          }
        }
      } else {
        // Month: compare recent half daily average against earlier half daily average.
        final half = currentWindow.length ~/ 2;
        if (half >= 3) {
          final earlier = currentWindow.sublist(0, half);
          final recent = currentWindow.sublist(half);
          final earlierAvg =
              earlier.fold<int>(0, (s, d) => s + d.totalMinutes) /
                  earlier.length;
          final recentAvg =
              recent.fold<int>(0, (s, d) => s + d.totalMinutes) /
                  recent.length;
          deltaMinutes = (recentAvg - earlierAvg).round();
          if (earlierAvg > 0) {
            deltaPercent = ((recentAvg - earlierAvg) / earlierAvg) * 100.0;
          }
        }
      }
    }

    // Weekday vs weekend averages.
    final weekdayDays = currentWindow.where((d) => !d.isWeekend).toList();
    final weekendDays = currentWindow.where((d) => d.isWeekend).toList();
    final double? weekdayAvg = weekdayDays.isEmpty
        ? null
        : weekdayDays.fold<int>(0, (s, d) => s + d.totalMinutes) /
            weekdayDays.length;
    final double? weekendAvg = weekendDays.isEmpty
        ? null
        : weekendDays.fold<int>(0, (s, d) => s + d.totalMinutes) /
            weekendDays.length;

    // Peak time-of-day bucket.
    final Map<String, int> bucketTotals = {};
    for (final day in currentWindow) {
      day.timeOfDayBucketSeconds.forEach((key, value) {
        if (value > 0) {
          bucketTotals[key] = (bucketTotals[key] ?? 0) + value;
        }
      });
    }
    String? peakBucket;
    double? peakBucketPercent;
    final totalBucketSecs =
        bucketTotals.values.fold<int>(0, (sum, v) => sum + v);
    if (totalBucketSecs > 0) {
      final sortedBuckets = bucketTotals.entries.toList()
        ..sort((a, b) => b.value.compareTo(a.value));
      peakBucket = sortedBuckets.first.key;
      peakBucketPercent = (sortedBuckets.first.value / totalBucketSecs) * 100.0;
    }

    // Aggregate categories & apps in current window.
    final Map<String, _AggCategory> curCats = {};
    for (final day in currentWindow) {
      for (final c in day.categories) {
        final key = c.categoryId.isNotEmpty ? c.categoryId : c.categoryName;
        final existing = curCats[key];
        if (existing == null) {
          curCats[key] = _AggCategory(
            id: c.categoryId,
            name: c.categoryName,
            minutes: c.usedMinutes,
            capHits: c.capHitCount,
          );
        } else {
          existing.minutes += c.usedMinutes;
          existing.capHits += c.capHitCount;
        }
      }
    }

    final Map<String, _AggCategory> prevCats = {};
    for (final day in previousWindow) {
      for (final c in day.categories) {
        final key = c.categoryId.isNotEmpty ? c.categoryId : c.categoryName;
        final existing = prevCats[key];
        if (existing == null) {
          prevCats[key] = _AggCategory(
            id: c.categoryId,
            name: c.categoryName,
            minutes: c.usedMinutes,
            capHits: c.capHitCount,
          );
        } else {
          existing.minutes += c.usedMinutes;
          existing.capHits += c.capHitCount;
        }
      }
    }

    final Map<String, _AggApp> curApps = {};
    for (final day in currentWindow) {
      for (final p in day.packages) {
        final key = p.packageName.isNotEmpty ? p.packageName : p.appName;
        final existing = curApps[key];
        if (existing == null) {
          curApps[key] = _AggApp(
            packageName: p.packageName,
            appName: p.appName.isNotEmpty ? p.appName : p.packageName,
            minutes: p.usedMinutes,
            blocked: p.totalBlockedCount,
          );
        } else {
          existing.minutes += p.usedMinutes;
          existing.blocked += p.totalBlockedCount;
        }
      }
    }

    // Build 2–4 concise, strictly grounded insight bullets.
    final List<UsageInsightBullet> bullets = [];

    // 1. Limit pressure alert (>= 3 cap hits in 7d/30d, or >= 1 today).
    final hitThreshold = period == UsageSummaryPeriod.today
        ? 1
        : limitPressureAlertThreshold;
    final pressuredCats = curCats.values
        .where((c) => c.capHits >= hitThreshold)
        .toList()
      ..sort((a, b) => b.capHits.compareTo(a.capHits));
    if (pressuredCats.isNotEmpty) {
      final topHit = pressuredCats.first;
      bullets.add(
        UsageInsightBullet(
          id: 'limit_pressure_${topHit.id}',
          text: strings.usageSummaryLimitPressure(topHit.name, topHit.capHits),
          icon: 'warning',
          severity: UsageInsightSeverity.warning,
          target: UsageInsightTarget.categories,
          categoryId: topHit.id,
        ),
      );
    }

    // 2. Top rising/falling category delta (when previous window exists for week/today).
    if (previousWindow.isNotEmpty && period != UsageSummaryPeriod.month) {
      final curScale =
          period == UsageSummaryPeriod.today ? 1.0 : currentWindow.length.toDouble();
      final prevScale =
          period == UsageSummaryPeriod.today ? previousWindow.length.toDouble() : previousWindow.length.toDouble();

      _CategoryDelta? topRise;
      _CategoryDelta? topFall;
      final allKeys = <String>{...curCats.keys, ...prevCats.keys};
      for (final key in allKeys) {
        final cur = curCats[key];
        final prev = prevCats[key];
        final name = cur?.name ?? prev!.name;
        final id = cur?.id ?? prev!.id;
        final curAvg = (cur?.minutes ?? 0) / curScale;
        final prevAvg = (prev?.minutes ?? 0) / prevScale;
        final useRawTotal = period == UsageSummaryPeriod.week &&
            previousWindow.length == currentWindow.length;
        final diff = useRawTotal
            ? ((cur?.minutes ?? 0) - (prev?.minutes ?? 0))
            : (curAvg - prevAvg).round();
        if (diff > 0 && (topRise == null || diff > topRise.diffMinutes)) {
          topRise = _CategoryDelta(id: id, name: name, diffMinutes: diff);
        } else if (diff < 0 &&
            (topFall == null || diff < topFall.diffMinutes)) {
          topFall = _CategoryDelta(id: id, name: name, diffMinutes: diff);
        }
      }

      if (topRise != null && topRise.diffMinutes >= 5) {
        bullets.add(
          UsageInsightBullet(
            id: 'cat_rise_${topRise.id}',
            text: strings.usageSummaryTopRisingCategory(
              topRise.name,
              formatDuration(topRise.diffMinutes, strings),
            ),
            icon: 'trending_up',
            severity: UsageInsightSeverity.warning,
            target: UsageInsightTarget.categories,
            categoryId: topRise.id,
          ),
        );
      } else if (topFall != null && topFall.diffMinutes.abs() >= 5) {
        bullets.add(
          UsageInsightBullet(
            id: 'cat_fall_${topFall.id}',
            text: strings.usageSummaryTopFallingCategory(
              topFall.name,
              formatDuration(topFall.diffMinutes.abs(), strings),
            ),
            icon: 'trending_down',
            severity: UsageInsightSeverity.positive,
            target: UsageInsightTarget.categories,
            categoryId: topFall.id,
          ),
        );
      }
    }

    // 3. Top app in period.
    final sortedApps = curApps.values.where((a) => a.minutes > 0).toList()
      ..sort((a, b) => b.minutes.compareTo(a.minutes));
    if (sortedApps.isNotEmpty) {
      final topApp = sortedApps.first;
      bullets.add(
        UsageInsightBullet(
          id: 'top_app_${topApp.packageName}',
          text: strings.usageSummaryTopApp(
            topApp.appName,
            formatDuration(topApp.minutes, strings),
          ),
          icon: 'apps',
          severity: UsageInsightSeverity.info,
          target: UsageInsightTarget.history,
          packageName: topApp.packageName,
        ),
      );
    }

    // 4. Blocked attempts count.
    if (totalBlocked > 0 && bullets.length < 4) {
      bullets.add(
        UsageInsightBullet(
          id: 'blocked_attempts',
          text: strings.usageSummaryBlockedAttempts(totalBlocked),
          icon: 'block',
          severity: UsageInsightSeverity.warning,
          target: UsageInsightTarget.history,
        ),
      );
    }

    // 5. Weekday vs weekend comparison when both exist.
    if (weekdayAvg != null &&
        weekendAvg != null &&
        period != UsageSummaryPeriod.today &&
        bullets.length < 4) {
      bullets.add(
        UsageInsightBullet(
          id: 'weekday_weekend',
          text: strings.usageSummaryWeekdayWeekend(
            formatDuration(weekdayAvg.round(), strings),
            formatDuration(weekendAvg.round(), strings),
          ),
          icon: 'calendar',
          severity: UsageInsightSeverity.info,
          target: UsageInsightTarget.history,
        ),
      );
    }

    // 6. Peak time-of-day bucket.
    if (peakBucket != null && peakBucketPercent != null && bullets.length < 4) {
      bullets.add(
        UsageInsightBullet(
          id: 'peak_time_$peakBucket',
          text: strings.usageSummaryPeakTime(
            bucketLabel(peakBucket, strings),
            peakBucketPercent.round().toString(),
          ),
          icon: 'schedule',
          severity: UsageInsightSeverity.info,
          target: UsageInsightTarget.history,
        ),
      );
    }

    // Guarantee clean comparison string awareness for delta summary usage.
    assert(comparisonLabel.isNotEmpty);

    final finalBullets = bullets.take(4).toList(growable: false);

    return UsageSummaryResult(
      period: period,
      isCollectingBaseline: false,
      daysAvailable: filtered.length,
      totalMinutes: totalMinutes,
      dailyAvgMinutes: dailyAvgMinutes,
      deltaMinutes: deltaMinutes,
      deltaPercent: deltaPercent,
      totalBlockedAttempts: totalBlocked,
      weekdayAvgMinutes: weekdayAvg,
      weekendAvgMinutes: weekendAvg,
      peakBucket: peakBucket,
      peakBucketPercent: peakBucketPercent,
      bullets: finalBullets,
      isFromCache: isFromCache,
    );
  }

  /// Formats minutes concisely into localized duration string (e.g. `1h 25m` / `1 Std. 25 Min.`).
  static String formatDuration(int totalMinutes, AppStrings strings) {
    final safe = totalMinutes < 0 ? 0 : totalMinutes;
    final hours = safe ~/ 60;
    final mins = safe % 60;
    final isDe = strings.languageCode == 'de';
    if (hours == 0) {
      return isDe ? '$mins Min.' : '${mins}m';
    }
    if (mins == 0) {
      return isDe ? '$hours Std.' : '${hours}h';
    }
    return isDe ? '$hours Std. $mins Min.' : '${hours}h ${mins}m';
  }

  /// Returns localized label for a canonical time-of-day bucket key.
  static String bucketLabel(String bucketKey, AppStrings strings) {
    switch (bucketKey.toLowerCase()) {
      case UsageTimeBuckets.morning:
        return strings.usageBucketMorning;
      case UsageTimeBuckets.afternoon:
        return strings.usageBucketAfternoon;
      case UsageTimeBuckets.evening:
        return strings.usageBucketEvening;
      case UsageTimeBuckets.night:
        return strings.usageBucketNight;
      default:
        return bucketKey;
    }
  }
}

class _AggCategory {
  final String id;
  final String name;
  int minutes;
  int capHits;

  _AggCategory({
    required this.id,
    required this.name,
    required this.minutes,
    required this.capHits,
  });
}

class _AggApp {
  final String packageName;
  final String appName;
  int minutes;
  int blocked;

  _AggApp({
    required this.packageName,
    required this.appName,
    required this.minutes,
    required this.blocked,
  });
}

class _CategoryDelta {
  final String id;
  final String name;
  final int diffMinutes;

  const _CategoryDelta({
    required this.id,
    required this.name,
    required this.diffMinutes,
  });
}
