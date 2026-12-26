import 'package:flutter/foundation.dart';

/// Supported period windows for local grounded usage summaries.
enum UsageSummaryPeriod { today, week, month }

/// Deep-link targets for insight bullets inside `AppLimitsScreen`.
enum UsageInsightTarget { categories, history }

/// Semantic visual severity for summary insight bullets.
enum UsageInsightSeverity { info, positive, warning }

/// Canonical time-of-day bucket names aligned with child Android telemetry.
class UsageTimeBuckets {
  static const String morning = 'morning'; // 06:00–12:00
  static const String afternoon = 'afternoon'; // 12:00–18:00
  static const String evening = 'evening'; // 18:00–22:00
  static const String night = 'night'; // 22:00–06:00

  static const List<String> all = [morning, afternoon, evening, night];
}

int _asInt(dynamic value, {int fallback = 0}) {
  if (value is num) return value.round();
  if (value is String) {
    final parsed = num.tryParse(value.trim());
    if (parsed != null) return parsed.round();
  }
  return fallback;
}

String _asString(dynamic value, {String fallback = ''}) {
  if (value == null) return fallback;
  final trimmed = value.toString().trim();
  return trimmed.isEmpty ? fallback : trimmed;
}

/// Daily rollup for a single shared app category.
@immutable
class CategoryDailyRecord {
  final String categoryId;
  final String categoryName;
  final int usedMinutes;
  final int baseLimitMinutes;
  final int bonusMinutes;
  final int capHitCount;
  final int outsideWindowCount;

  const CategoryDailyRecord({
    required this.categoryId,
    required this.categoryName,
    this.usedMinutes = 0,
    this.baseLimitMinutes = 0,
    this.bonusMinutes = 0,
    this.capHitCount = 0,
    this.outsideWindowCount = 0,
  });

  factory CategoryDailyRecord.fromJson(Map<String, dynamic> json) {
    final id = _asString(json['categoryId'] ?? json['id']);
    final name = _asString(json['categoryName'] ?? json['name'], fallback: id);
    final rawUsageSeconds = json['usageSeconds'] ?? json['usedSeconds'];
    final usedMinutes = json.containsKey('usedMinutes')
        ? _asInt(json['usedMinutes']).clamp(0, 100000)
        : (rawUsageSeconds != null
            ? (_asInt(rawUsageSeconds) / 60).round().clamp(0, 100000)
            : 0);
    return CategoryDailyRecord(
      categoryId: id,
      categoryName: name,
      usedMinutes: usedMinutes,
      baseLimitMinutes: _asInt(
        json['baseLimitMinutes'] ??
            json['configuredLimitMinutes'] ??
            json['limitMinutes'],
      ).clamp(0, 100000),
      bonusMinutes: _asInt(json['bonusMinutes']).clamp(0, 100000),
      capHitCount: _asInt(json['capHitCount'] ?? json['limitHitCount'])
          .clamp(0, 100000),
      outsideWindowCount:
          _asInt(json['outsideWindowCount']).clamp(0, 100000),
    );
  }

  Map<String, dynamic> toJson() => {
        'categoryId': categoryId,
        'categoryName': categoryName,
        'usedMinutes': usedMinutes,
        'baseLimitMinutes': baseLimitMinutes,
        'bonusMinutes': bonusMinutes,
        'capHitCount': capHitCount,
        'outsideWindowCount': outsideWindowCount,
      };
}

/// Daily rollup for a single Android app package.
@immutable
class PackageDailyRecord {
  final String packageName;
  final String appName;
  final String? categoryId;
  final int usedMinutes;
  final int blockedBlacklistCount;
  final int blockedAppCapCount;
  final int blockedCategoryCapCount;
  final int blockedOutsideWindowCount;
  final int _explicitBlockedCount;

  const PackageDailyRecord({
    required this.packageName,
    required this.appName,
    this.categoryId,
    this.usedMinutes = 0,
    this.blockedBlacklistCount = 0,
    this.blockedAppCapCount = 0,
    this.blockedCategoryCapCount = 0,
    this.blockedOutsideWindowCount = 0,
    int explicitBlockedCount = 0,
  }) : _explicitBlockedCount = explicitBlockedCount;

  int get totalBlockedCount {
    final summed = blockedBlacklistCount +
        blockedAppCapCount +
        blockedCategoryCapCount +
        blockedOutsideWindowCount;
    return summed >= _explicitBlockedCount ? summed : _explicitBlockedCount;
  }

  factory PackageDailyRecord.fromJson(Map<String, dynamic> json) {
    final pkg = _asString(json['packageName'] ?? json['package']);
    final appName =
        _asString(json['appName'] ?? json['label'], fallback: pkg);
    final rawCat = _asString(json['categoryId']);
    final rawUsageSeconds = json['usageSeconds'] ?? json['usedSeconds'];
    final usedMinutes = json.containsKey('usedMinutes')
        ? _asInt(json['usedMinutes']).clamp(0, 100000)
        : (rawUsageSeconds != null
            ? (_asInt(rawUsageSeconds) / 60).round().clamp(0, 100000)
            : 0);
    return PackageDailyRecord(
      packageName: pkg,
      appName: appName,
      categoryId: rawCat.isEmpty ? null : rawCat,
      usedMinutes: usedMinutes,
      blockedBlacklistCount: _asInt(
        json['blockedBlacklistCount'] ?? json['blockedBlacklist'],
      ).clamp(0, 100000),
      blockedAppCapCount: _asInt(
        json['blockedAppCapCount'] ?? json['blockedAppCap'],
      ).clamp(0, 100000),
      blockedCategoryCapCount: _asInt(
        json['blockedCategoryCapCount'] ?? json['blockedCategoryCap'],
      ).clamp(0, 100000),
      blockedOutsideWindowCount: _asInt(
        json['blockedOutsideWindowCount'] ?? json['blockedOutsideWindow'],
      ).clamp(0, 100000),
      explicitBlockedCount: _asInt(
        json['totalBlockedAttempts'] ??
            json['blockedCount'] ??
            json['totalBlockedCount'],
      ).clamp(0, 100000),
    );
  }

  Map<String, dynamic> toJson() => {
        'packageName': packageName,
        'appName': appName,
        if (categoryId != null) 'categoryId': categoryId,
        'usedMinutes': usedMinutes,
        'blockedBlacklistCount': blockedBlacklistCount,
        'blockedAppCapCount': blockedAppCapCount,
        'blockedCategoryCapCount': blockedCategoryCapCount,
        'blockedOutsideWindowCount': blockedOutsideWindowCount,
        'blockedCount': totalBlockedCount,
      };
}

/// Complete telemetry record for one calendar day (`yyyy-MM-dd`).
@immutable
class DailyUsageRecord {
  final String date;
  final int totalMinutes;
  final List<CategoryDailyRecord> categories;
  final List<PackageDailyRecord> packages;
  final Map<String, int> timeOfDayBucketSeconds;
  final int globalTimeBankDeltaMinutes;
  final int _explicitTotalBlockedAttempts;

  const DailyUsageRecord({
    required this.date,
    required this.totalMinutes,
    this.categories = const [],
    this.packages = const [],
    this.timeOfDayBucketSeconds = const {},
    this.globalTimeBankDeltaMinutes = 0,
    int explicitTotalBlockedAttempts = 0,
  }) : _explicitTotalBlockedAttempts = explicitTotalBlockedAttempts;

  DateTime? get parsedDate => DateTime.tryParse(date);

  bool get isWeekend {
    final dt = parsedDate;
    if (dt == null) return false;
    return dt.weekday == DateTime.saturday || dt.weekday == DateTime.sunday;
  }

  int get totalBlockedAttempts {
    int sum = 0;
    for (final p in packages) {
      sum += p.totalBlockedCount;
    }
    return sum >= _explicitTotalBlockedAttempts
        ? sum
        : _explicitTotalBlockedAttempts;
  }

  factory DailyUsageRecord.fromJson(Map<String, dynamic> json) {
    final date = _asString(json['date'] ?? json['day']);

    final rawCategories = json['categories'];
    final List<CategoryDailyRecord> categories = [];
    if (rawCategories is List) {
      for (final item in rawCategories) {
        if (item is Map) {
          categories.add(
            CategoryDailyRecord.fromJson(Map<String, dynamic>.from(item)),
          );
        }
      }
    } else if (rawCategories is Map) {
      rawCategories.forEach((key, value) {
        if (value is Map) {
          final map = Map<String, dynamic>.from(value);
          map.putIfAbsent('categoryId', () => key.toString());
          categories.add(CategoryDailyRecord.fromJson(map));
        }
      });
    }

    final rawPackages =
        json['packages'] ?? json['topPackages'] ?? json['apps'];
    final List<PackageDailyRecord> packages = [];
    if (rawPackages is List) {
      for (final item in rawPackages) {
        if (item is Map) {
          packages.add(
            PackageDailyRecord.fromJson(Map<String, dynamic>.from(item)),
          );
        }
      }
    } else if (rawPackages is Map) {
      rawPackages.forEach((key, value) {
        if (value is Map) {
          final map = Map<String, dynamic>.from(value);
          map.putIfAbsent('packageName', () => key.toString());
          packages.add(PackageDailyRecord.fromJson(map));
        }
      });
    }

    final Map<String, int> bucketSeconds = {};
    final rawSecBuckets = json['timeOfDayBucketSeconds'] ??
        json['timeOfDayBucketsSeconds'] ??
        json['timeOfDayBuckets'] ??
        json['timeBuckets'];
    final rawMinBuckets = json['timeOfDayBucketMinutes'];
    if (rawSecBuckets is Map) {
      rawSecBuckets.forEach((key, value) {
        bucketSeconds[key.toString().toLowerCase()] =
            _asInt(value).clamp(0, 86400 * 7);
      });
    } else if (rawMinBuckets is Map) {
      rawMinBuckets.forEach((key, value) {
        bucketSeconds[key.toString().toLowerCase()] =
            (_asInt(value) * 60).clamp(0, 86400 * 7);
      });
    }

    int totalMinutes;
    if (json.containsKey('totalMinutes')) {
      totalMinutes = _asInt(json['totalMinutes']).clamp(0, 100000);
    } else if (json.containsKey('totalUsageMinutes')) {
      totalMinutes = _asInt(json['totalUsageMinutes']).clamp(0, 100000);
    } else if (json.containsKey('totalUsageSeconds') ||
        json.containsKey('totalSeconds')) {
      final secs =
          _asInt(json['totalUsageSeconds'] ?? json['totalSeconds']);
      totalMinutes = (secs / 60).round().clamp(0, 100000);
    } else {
      totalMinutes = categories.fold<int>(0, (s, c) => s + c.usedMinutes);
      if (totalMinutes == 0 && packages.isNotEmpty) {
        totalMinutes = packages.fold<int>(0, (s, p) => s + p.usedMinutes);
      }
    }

    return DailyUsageRecord(
      date: date,
      totalMinutes: totalMinutes,
      categories: List.unmodifiable(categories),
      packages: List.unmodifiable(packages),
      timeOfDayBucketSeconds: Map.unmodifiable(bucketSeconds),
      globalTimeBankDeltaMinutes:
          _asInt(json['globalTimeBankDeltaMinutes']),
      explicitTotalBlockedAttempts:
          _asInt(json['totalBlockedAttempts']).clamp(0, 100000),
    );
  }

  Map<String, dynamic> toJson() => {
        'date': date,
        'totalMinutes': totalMinutes,
        'categories': categories.map((c) => c.toJson()).toList(),
        'packages': packages.map((p) => p.toJson()).toList(),
        'timeOfDayBucketSeconds': timeOfDayBucketSeconds,
        'globalTimeBankDeltaMinutes': globalTimeBankDeltaMinutes,
      };
}

/// Top-level payload returned by `GET /usage_telemetry?days=30`.
@immutable
class UsageTelemetryPayload {
  final List<DailyUsageRecord> days;
  final DateTime? generatedAt;
  final String? timezone;
  final String? status;
  final int? daysRequested;
  final int? retentionDays;
  final String? todayDate;

  const UsageTelemetryPayload({
    this.days = const [],
    this.generatedAt,
    this.timezone,
    this.status,
    this.daysRequested,
    this.retentionDays,
    this.todayDate,
  });

  /// Returns days sorted ascending by ISO date (`yyyy-MM-dd`).
  List<DailyUsageRecord> get sortedDays {
    final copy = List<DailyUsageRecord>.from(days);
    copy.sort((a, b) => a.date.compareTo(b.date));
    return copy;
  }

  factory UsageTelemetryPayload.fromJson(Map<String, dynamic> json) {
    final rawDays = json['days'];
    final List<DailyUsageRecord> parsedDays = [];
    if (rawDays is List) {
      for (final item in rawDays) {
        if (item is Map) {
          final rec = DailyUsageRecord.fromJson(
            Map<String, dynamic>.from(item),
          );
          if (rec.date.isNotEmpty) {
            parsedDays.add(rec);
          }
        }
      }
    } else if (rawDays is Map) {
      rawDays.forEach((key, value) {
        if (value is Map) {
          final map = Map<String, dynamic>.from(value);
          map.putIfAbsent('date', () => key.toString());
          final rec = DailyUsageRecord.fromJson(map);
          if (rec.date.isNotEmpty) {
            parsedDays.add(rec);
          }
        }
      });
    }

    DateTime? generatedAt;
    final rawGenMs = json['generatedAtMs'] ?? json['generatedAtMillis'];
    if (rawGenMs != null) {
      generatedAt = DateTime.fromMillisecondsSinceEpoch(_asInt(rawGenMs));
    } else if (json['generatedAt'] is String) {
      generatedAt = DateTime.tryParse(json['generatedAt'] as String);
    }

    final tz = _asString(json['timezone']);
    final statusStr = _asString(json['status']);
    final todayDateStr = _asString(json['todayDate']);
    return UsageTelemetryPayload(
      days: List.unmodifiable(parsedDays),
      generatedAt: generatedAt,
      timezone: tz.isEmpty ? null : tz,
      status: statusStr.isEmpty ? null : statusStr,
      daysRequested:
          json['daysRequested'] != null ? _asInt(json['daysRequested']) : null,
      retentionDays:
          json['retentionDays'] != null ? _asInt(json['retentionDays']) : null,
      todayDate: todayDateStr.isEmpty ? null : todayDateStr,
    );
  }

  Map<String, dynamic> toJson() => {
        if (status != null) 'status': status,
        if (daysRequested != null) 'daysRequested': daysRequested,
        if (retentionDays != null) 'retentionDays': retentionDays,
        if (todayDate != null) 'todayDate': todayDate,
        'days': days.map((d) => d.toJson()).toList(),
        if (generatedAt != null)
          'generatedAtMs': generatedAt!.millisecondsSinceEpoch,
        if (timezone != null) 'timezone': timezone,
      };
}

/// Single grounded insight bullet shown in `UsageSummaryCard`.
@immutable
class UsageInsightBullet {
  final String id;
  final String text;
  final String icon;
  final UsageInsightSeverity severity;
  final UsageInsightTarget target;
  final String? categoryId;
  final String? packageName;

  const UsageInsightBullet({
    required this.id,
    required this.text,
    required this.icon,
    required this.severity,
    required this.target,
    this.categoryId,
    this.packageName,
  });
}

/// Deterministic, strictly grounded output of [UsageSummaryEngine].
@immutable
class UsageSummaryResult {
  final UsageSummaryPeriod period;
  final bool isCollectingBaseline;
  final int daysAvailable;
  final int totalMinutes;
  final double dailyAvgMinutes;
  final int? deltaMinutes;
  final double? deltaPercent;
  final int totalBlockedAttempts;
  final double? weekdayAvgMinutes;
  final double? weekendAvgMinutes;
  final String? peakBucket;
  final double? peakBucketPercent;
  final List<UsageInsightBullet> bullets;
  final bool isFromCache;

  const UsageSummaryResult({
    required this.period,
    required this.isCollectingBaseline,
    required this.daysAvailable,
    required this.totalMinutes,
    required this.dailyAvgMinutes,
    this.deltaMinutes,
    this.deltaPercent,
    this.totalBlockedAttempts = 0,
    this.weekdayAvgMinutes,
    this.weekendAvgMinutes,
    this.peakBucket,
    this.peakBucketPercent,
    this.bullets = const [],
    this.isFromCache = false,
  });
}
