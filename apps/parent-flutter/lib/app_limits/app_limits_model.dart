import 'package:flutter/foundation.dart';
import '../l10n/app_strings.dart';

@immutable
class InstalledAppInfo {
  final String packageName;
  final String appName;
  final String? iconBase64;

  const InstalledAppInfo({
    required this.packageName,
    required this.appName,
    this.iconBase64,
  });

  Map<String, dynamic> toJson() => {
        'packageName': packageName,
        'appName': appName,
        if (iconBase64 != null) 'iconBase64': iconBase64,
      };

  factory InstalledAppInfo.fromJson(Map<String, dynamic> json) {
    return InstalledAppInfo(
      packageName: (json['packageName'] ?? json['pkg'] ?? '').toString(),
      appName: (json['appName'] ?? json['name'] ?? '').toString(),
      iconBase64: json['iconBase64'] as String?,
    );
  }

  InstalledAppInfo copyWith({
    String? packageName,
    String? appName,
    String? iconBase64,
  }) {
    return InstalledAppInfo(
      packageName: packageName ?? this.packageName,
      appName: appName ?? this.appName,
      iconBase64: iconBase64 ?? this.iconBase64,
    );
  }

  @override
  bool operator ==(Object other) =>
      identical(this, other) ||
      other is InstalledAppInfo &&
          runtimeType == other.runtimeType &&
          packageName == other.packageName &&
          appName == other.appName &&
          iconBase64 == other.iconBase64;

  @override
  int get hashCode =>
      packageName.hashCode ^ appName.hashCode ^ (iconBase64?.hashCode ?? 0);

  @override
  String toString() => 'InstalledAppInfo(name: $appName, pkg: $packageName)';
}

@immutable
class AppOpeningRecord {
  final String packageName;
  final String label;
  final DateTime timestamp;

  const AppOpeningRecord({
    required this.packageName,
    required this.label,
    required this.timestamp,
  });

  factory AppOpeningRecord.fromJson(Map<String, dynamic> json) {
    DateTime ts;
    final rawTs = json['timestamp'];
    if (rawTs is int) {
      ts = DateTime.fromMillisecondsSinceEpoch(rawTs);
    } else if (rawTs is String) {
      ts = DateTime.tryParse(rawTs) ?? DateTime.now();
    } else {
      ts = DateTime.now();
    }

    return AppOpeningRecord(
      packageName: (json['packageName'] ?? json['pkg'] ?? '').toString(),
      label: (json['label'] ?? json['name'] ?? json['appName'] ?? '').toString(),
      timestamp: ts,
    );
  }

  Map<String, dynamic> toJson() => {
        'packageName': packageName,
        'label': label,
        'timestamp': timestamp.millisecondsSinceEpoch,
      };

  @override
  bool operator ==(Object other) =>
      identical(this, other) ||
      other is AppOpeningRecord &&
          runtimeType == other.runtimeType &&
          packageName == other.packageName &&
          label == other.label &&
          timestamp == other.timestamp;

  @override
  int get hashCode =>
      packageName.hashCode ^ label.hashCode ^ timestamp.hashCode;

  @override
  String toString() =>
      'AppOpeningRecord(pkg: $packageName, label: $label, timestamp: $timestamp)';
}

@immutable
class AppCategoryRule {
  final String id;
  final String name;
  final List<String> packageNames;
  final int dailyLimitMinutes;
  final int bonusMinutes;
  final int usedMinutes;
  final Map<String, int> perAppLimitsMinutes;
  final String? iconName;
  final int? colorHex;
  final bool timeWindowEnabled;
  final int allowedStartHour;
  final int allowedStartMinute;
  final int allowedEndHour;
  final int allowedEndMinute;

  const AppCategoryRule({
    required this.id,
    required this.name,
    this.packageNames = const [],
    this.dailyLimitMinutes = 60,
    this.bonusMinutes = 0,
    this.usedMinutes = 0,
    this.perAppLimitsMinutes = const {},
    this.iconName,
    this.colorHex,
    this.timeWindowEnabled = false,
    this.allowedStartHour = 15,
    this.allowedStartMinute = 0,
    this.allowedEndHour = 19,
    this.allowedEndMinute = 0,
  });

  int get totalAllowedMinutes =>
      (dailyLimitMinutes + bonusMinutes).clamp(0, 1440 * 7);

  int effectiveTotalAllowedMinutes(int globalTimeBankDeltaMinutes) =>
      (dailyLimitMinutes + bonusMinutes + globalTimeBankDeltaMinutes)
          .clamp(0, 1440 * 7);

  int get remainingMinutes {
    final remaining = totalAllowedMinutes - usedMinutes;
    return remaining < 0 ? 0 : remaining;
  }

  int effectiveRemainingMinutes(int globalTimeBankDeltaMinutes) {
    final remaining =
        effectiveTotalAllowedMinutes(globalTimeBankDeltaMinutes) - usedMinutes;
    return remaining < 0 ? 0 : remaining;
  }

  bool get isLimitReached =>
      totalAllowedMinutes > 0 && usedMinutes >= totalAllowedMinutes;

  bool effectiveIsLimitReached(int globalTimeBankDeltaMinutes) {
    final allowed = effectiveTotalAllowedMinutes(globalTimeBankDeltaMinutes);
    return usedMinutes >= allowed && (allowed > 0 || globalTimeBankDeltaMinutes < 0 || bonusMinutes < 0);
  }

  double get usageProgress {
    if (totalAllowedMinutes <= 0) return 0.0;
    final progress = usedMinutes / totalAllowedMinutes;
    if (progress < 0.0) return 0.0;
    if (progress > 1.0) return 1.0;
    return progress;
  }

  double effectiveUsageProgress(int globalTimeBankDeltaMinutes) {
    final allowed = effectiveTotalAllowedMinutes(globalTimeBankDeltaMinutes);
    if (allowed <= 0) return usedMinutes > 0 ? 1.0 : 0.0;
    final progress = usedMinutes / allowed;
    if (progress < 0.0) return 0.0;
    if (progress > 1.0) return 1.0;
    return progress;
  }

  String get dailyLimitFormatted => formatMinutes(dailyLimitMinutes);
  String get remainingFormatted => formatMinutes(remainingMinutes);
  String get usedFormatted => formatMinutes(usedMinutes);
  String get totalAllowedFormatted => formatMinutes(totalAllowedMinutes);

  String localizedDailyLimitFormatted(AppStrings strings) =>
      formatMinutes(dailyLimitMinutes, strings: strings);
  String localizedRemainingFormatted(AppStrings strings) =>
      formatMinutes(remainingMinutes, strings: strings);
  String localizedUsedFormatted(AppStrings strings) =>
      formatMinutes(usedMinutes, strings: strings);
  String localizedTotalAllowedFormatted(AppStrings strings) =>
      formatMinutes(totalAllowedMinutes, strings: strings);

  static String formatMinutes(int minutes, {AppStrings? strings}) {
    return (strings ?? AppStrings.current).formatMinutes(minutes);
  }

  /// Formatted daily time window string, e.g. `15:00 – 19:00`.
  String get allowedTimeWindowFormatted {
    final sH = allowedStartHour.clamp(0, 23).toString().padLeft(2, '0');
    final sM = allowedStartMinute.clamp(0, 59).toString().padLeft(2, '0');
    final eH = allowedEndHour.clamp(0, 23).toString().padLeft(2, '0');
    final eM = allowedEndMinute.clamp(0, 59).toString().padLeft(2, '0');
    return '$sH:$sM – $eH:$eM';
  }

  /// Half-open `[start, end)` check supporting both same-day and overnight windows.
  /// Returns `true` when [timeWindowEnabled] is `false` or `start == end`.
  bool isWithinAllowedTimeWindow([DateTime? now]) {
    if (!timeWindowEnabled) return true;
    final startMin =
        allowedStartHour.clamp(0, 23) * 60 + allowedStartMinute.clamp(0, 59);
    final endMin =
        allowedEndHour.clamp(0, 23) * 60 + allowedEndMinute.clamp(0, 59);
    if (startMin == endMin) return true;

    final current = now ?? DateTime.now();
    final nowMin = current.hour * 60 + current.minute;
    if (startMin < endMin) {
      return nowMin >= startMin && nowMin < endMin;
    }
    return nowMin >= startMin || nowMin < endMin;
  }

  Map<String, dynamic> toJson() => {
        'id': id,
        'name': name,
        'packageNames': packageNames,
        'packages': packageNames,
        'dailyLimitMinutes': dailyLimitMinutes,
        'dailyMinutes': dailyLimitMinutes,
        'bonusMinutes': bonusMinutes,
        'usedMinutes': usedMinutes,
        'perAppLimitsMinutes': perAppLimitsMinutes,
        if (iconName != null) 'iconName': iconName,
        if (iconName != null) 'icon': iconName,
        if (colorHex != null) 'colorHex': colorHex,
        'timeWindowEnabled': timeWindowEnabled,
        'allowedStartHour': allowedStartHour,
        'allowedStartMinute': allowedStartMinute,
        'allowedEndHour': allowedEndHour,
        'allowedEndMinute': allowedEndMinute,
      };

  static bool _parseBool(dynamic value, bool fallback) {
    if (value is bool) return value;
    if (value is num) return value != 0;
    if (value is String) {
      final lower = value.toLowerCase().trim();
      if (lower == 'true' || lower == '1') return true;
      if (lower == 'false' || lower == '0') return false;
    }
    return fallback;
  }

  static int _parseClampedInt(dynamic value, int fallback, int min, int max) {
    int? parsed;
    if (value is num) {
      parsed = value.toInt();
    } else if (value != null) {
      parsed = int.tryParse(value.toString());
    }
    return (parsed ?? fallback).clamp(min, max);
  }

  factory AppCategoryRule.fromJson(Map<String, dynamic> json) {
    final rawPerApp = json['perAppLimitsMinutes'];
    final perAppLimits = <String, int>{};
    if (rawPerApp is Map) {
      rawPerApp.forEach((key, value) {
        final pkg = key.toString();
        final mins = value is num
            ? value.toInt()
            : int.tryParse(value?.toString() ?? '');
        if (pkg.isNotEmpty && mins != null && mins > 0) {
          perAppLimits[pkg] = mins;
        }
      });
    }

    final rawPackages =
        (json['packageNames'] ?? json['packages']) as List<dynamic>?;
    final rawDailyLimit =
        (json['dailyLimitMinutes'] ?? json['dailyMinutes']) as num?;

    return AppCategoryRule(
      id: (json['id'] ?? '').toString(),
      name: (json['name'] ?? '').toString(),
      packageNames: rawPackages?.map((e) => e.toString()).toList() ?? const [],
      dailyLimitMinutes: rawDailyLimit?.toInt() ?? 60,
      bonusMinutes: (json['bonusMinutes'] as num?)?.toInt() ?? 0,
      usedMinutes: (json['usedMinutes'] as num?)?.toInt() ?? 0,
      perAppLimitsMinutes: perAppLimits,
      iconName: (json['iconName'] ?? json['icon']) as String?,
      colorHex: (json['colorHex'] as num?)?.toInt(),
      timeWindowEnabled: _parseBool(json['timeWindowEnabled'], false),
      allowedStartHour: _parseClampedInt(json['allowedStartHour'], 15, 0, 23),
      allowedStartMinute: _parseClampedInt(json['allowedStartMinute'], 0, 0, 59),
      allowedEndHour: _parseClampedInt(json['allowedEndHour'], 19, 0, 23),
      allowedEndMinute: _parseClampedInt(json['allowedEndMinute'], 0, 0, 59),
    );
  }

  AppCategoryRule copyWith({
    String? id,
    String? name,
    List<String>? packageNames,
    int? dailyLimitMinutes,
    int? bonusMinutes,
    int? usedMinutes,
    Map<String, int>? perAppLimitsMinutes,
    String? iconName,
    int? colorHex,
    bool? timeWindowEnabled,
    int? allowedStartHour,
    int? allowedStartMinute,
    int? allowedEndHour,
    int? allowedEndMinute,
  }) {
    return AppCategoryRule(
      id: id ?? this.id,
      name: name ?? this.name,
      packageNames: packageNames ?? this.packageNames,
      dailyLimitMinutes: dailyLimitMinutes ?? this.dailyLimitMinutes,
      bonusMinutes: bonusMinutes ?? this.bonusMinutes,
      usedMinutes: usedMinutes ?? this.usedMinutes,
      perAppLimitsMinutes: perAppLimitsMinutes ?? this.perAppLimitsMinutes,
      iconName: iconName ?? this.iconName,
      colorHex: colorHex ?? this.colorHex,
      timeWindowEnabled: timeWindowEnabled ?? this.timeWindowEnabled,
      allowedStartHour: allowedStartHour ?? this.allowedStartHour,
      allowedStartMinute: allowedStartMinute ?? this.allowedStartMinute,
      allowedEndHour: allowedEndHour ?? this.allowedEndHour,
      allowedEndMinute: allowedEndMinute ?? this.allowedEndMinute,
    );
  }

  @override
  bool operator ==(Object other) =>
      identical(this, other) ||
      other is AppCategoryRule &&
          runtimeType == other.runtimeType &&
          id == other.id &&
          name == other.name &&
          listEquals(packageNames, other.packageNames) &&
          dailyLimitMinutes == other.dailyLimitMinutes &&
          bonusMinutes == other.bonusMinutes &&
          usedMinutes == other.usedMinutes &&
          mapEquals(perAppLimitsMinutes, other.perAppLimitsMinutes) &&
          iconName == other.iconName &&
          colorHex == other.colorHex &&
          timeWindowEnabled == other.timeWindowEnabled &&
          allowedStartHour == other.allowedStartHour &&
          allowedStartMinute == other.allowedStartMinute &&
          allowedEndHour == other.allowedEndHour &&
          allowedEndMinute == other.allowedEndMinute;

  @override
  int get hashCode =>
      id.hashCode ^
      name.hashCode ^
      Object.hashAll(packageNames) ^
      dailyLimitMinutes.hashCode ^
      bonusMinutes.hashCode ^
      usedMinutes.hashCode ^
      Object.hashAll(
        perAppLimitsMinutes.entries.map((e) => Object.hash(e.key, e.value)),
      ) ^
      (iconName?.hashCode ?? 0) ^
      (colorHex?.hashCode ?? 0) ^
      timeWindowEnabled.hashCode ^
      allowedStartHour.hashCode ^
      allowedStartMinute.hashCode ^
      allowedEndHour.hashCode ^
      allowedEndMinute.hashCode;

  @override
  String toString() =>
      'AppCategoryRule(id: $id, name: $name, limit: $dailyLimitMinutes, used: $usedMinutes, bonus: $bonusMinutes, apps: ${packageNames.length}, perAppLimits: ${perAppLimitsMinutes.length}, timeWindowEnabled: $timeWindowEnabled, window: $allowedTimeWindowFormatted)';
}

@immutable
class AppLimitsState {
  final List<String> blacklistedPackages;
  final List<AppCategoryRule> categories;
  final List<InstalledAppInfo> installedApps;
  final Map<String, int> appUsages;
  final int globalTimeBankDeltaMinutes;
  final DateTime? lastUpdated;

  const AppLimitsState({
    this.blacklistedPackages = const [],
    this.categories = const [],
    this.installedApps = const [],
    this.appUsages = const {},
    this.globalTimeBankDeltaMinutes = 0,
    this.lastUpdated,
  });

  bool isBlacklisted(String packageName) =>
      blacklistedPackages.contains(packageName);

  AppCategoryRule? getCategoryForPackage(String packageName) {
    for (final cat in categories) {
      if (cat.packageNames.contains(packageName)) {
        return cat;
      }
    }
    return null;
  }

  /// Resolves a human-readable category name for [categoryId], falling back to [categoryId].
  String resolveCategoryName(String categoryId) {
    for (final cat in categories) {
      if (cat.id == categoryId && cat.name.isNotEmpty) {
        return cat.name;
      }
    }
    return categoryId;
  }

  InstalledAppInfo? getAppInfo(String packageName) {
    for (final app in installedApps) {
      if (app.packageName == packageName) {
        return app;
      }
    }
    return null;
  }

  String getAppName(String packageName) {
    final info = getAppInfo(packageName);
    if (info != null && info.appName.isNotEmpty) {
      return info.appName;
    }
    if (packageName.contains('.')) {
      final parts = packageName.split('.');
      final last = parts.last;
      if (last.isNotEmpty) {
        return last[0].toUpperCase() + last.substring(1);
      }
    }
    return packageName;
  }

  Map<String, dynamic> toJson() => {
        'blacklistedPackages': blacklistedPackages,
        'categories': categories.map((c) => c.toJson()).toList(),
        'installedApps': installedApps.map((a) => a.toJson()).toList(),
        'appUsages': appUsages,
        'globalTimeBankDeltaMinutes': globalTimeBankDeltaMinutes,
        if (lastUpdated != null) 'lastUpdated': lastUpdated!.toIso8601String(),
      };

  factory AppLimitsState.fromJson(Map<String, dynamic> json) {
    final blacklisted = (json['blacklistedPackages'] as List<dynamic>?)
            ?.map((e) => e.toString())
            .toList() ??
        const [];

    final categoriesList = (json['categories'] as List<dynamic>?)
            ?.map((e) =>
                AppCategoryRule.fromJson(Map<String, dynamic>.from(e as Map)))
            .toList() ??
        const [];

    final installedList = (json['installedApps'] as List<dynamic>?)
            ?.map((e) =>
                InstalledAppInfo.fromJson(Map<String, dynamic>.from(e as Map)))
            .toList() ??
        const [];

    final usages = (json['appUsages'] as Map<dynamic, dynamic>?)?.map(
          (k, v) => MapEntry(k.toString(), (v as num).toInt()),
        ) ??
        const {};

    final globalDelta =
        (json['globalTimeBankDeltaMinutes'] as num?)?.toInt() ?? 0;

    DateTime? updated;
    if (json['lastUpdated'] != null) {
      if (json['lastUpdated'] is int) {
        updated =
            DateTime.fromMillisecondsSinceEpoch(json['lastUpdated'] as int);
      } else {
        updated = DateTime.tryParse(json['lastUpdated'].toString());
      }
    }

    return AppLimitsState(
      blacklistedPackages: blacklisted,
      categories: categoriesList,
      installedApps: installedList,
      appUsages: usages,
      globalTimeBankDeltaMinutes: globalDelta,
      lastUpdated: updated,
    );
  }

  AppLimitsState copyWith({
    List<String>? blacklistedPackages,
    List<AppCategoryRule>? categories,
    List<InstalledAppInfo>? installedApps,
    Map<String, int>? appUsages,
    int? globalTimeBankDeltaMinutes,
    DateTime? lastUpdated,
  }) {
    return AppLimitsState(
      blacklistedPackages: blacklistedPackages ?? this.blacklistedPackages,
      categories: categories ?? this.categories,
      installedApps: installedApps ?? this.installedApps,
      appUsages: appUsages ?? this.appUsages,
      globalTimeBankDeltaMinutes:
          globalTimeBankDeltaMinutes ?? this.globalTimeBankDeltaMinutes,
      lastUpdated: lastUpdated ?? this.lastUpdated,
    );
  }

  @override
  bool operator ==(Object other) =>
      identical(this, other) ||
      other is AppLimitsState &&
          runtimeType == other.runtimeType &&
          listEquals(blacklistedPackages, other.blacklistedPackages) &&
          listEquals(categories, other.categories) &&
          listEquals(installedApps, other.installedApps) &&
          mapEquals(appUsages, other.appUsages) &&
          globalTimeBankDeltaMinutes == other.globalTimeBankDeltaMinutes;

  @override
  int get hashCode =>
      Object.hashAll(blacklistedPackages) ^
      Object.hashAll(categories) ^
      Object.hashAll(installedApps) ^
      Object.hashAll(
        appUsages.entries.map((e) => Object.hash(e.key, e.value)),
      ) ^
      globalTimeBankDeltaMinutes.hashCode;
}
