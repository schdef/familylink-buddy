import 'package:flutter/foundation.dart';

/// Per-child configuration for optional Bedtime Activity Alert Notifications (#22).
///
/// Matches Child Android `BedtimeAlertModels.kt` JSON schema verbatim.
class BedtimeAlertConfig {
  final bool enabled;

  // School days (Mon–Fri)
  final int schoolStartHour;
  final int schoolStartMinute;
  final int schoolEndHour;
  final int schoolEndMinute;

  // Weekend (Sat–Sun)
  final int weekendStartHour;
  final int weekendStartMinute;
  final int weekendEndHour;
  final int weekendEndMinute;

  // Tonight-only override (auto-resets next day)
  final bool tonightOverrideActive;
  final String tonightOverrideDate; // yyyy-MM-dd
  final int tonightStartHour;
  final int tonightStartMinute;
  final int tonightEndHour;
  final int tonightEndMinute;

  // Holiday multi-day date range (auto-reverts after holidayEndDate)
  final bool holidayEnabled;
  final String holidayStartDate; // yyyy-MM-dd
  final String holidayEndDate; // yyyy-MM-dd
  final int holidayStartHour;
  final int holidayStartMinute;
  final int holidayEndHour;
  final int holidayEndMinute;

  // Allowed bedtime apps (audio/clock)
  final List<String> allowedPackages;

  // Detection timing
  final int gracePeriodSeconds;
  final int repeatIntervalSeconds;

  const BedtimeAlertConfig({
    this.enabled = false,
    this.schoolStartHour = 20,
    this.schoolStartMinute = 30,
    this.schoolEndHour = 7,
    this.schoolEndMinute = 0,
    this.weekendStartHour = 21,
    this.weekendStartMinute = 30,
    this.weekendEndHour = 8,
    this.weekendEndMinute = 30,
    this.tonightOverrideActive = false,
    this.tonightOverrideDate = '',
    this.tonightStartHour = 21,
    this.tonightStartMinute = 30,
    this.tonightEndHour = 8,
    this.tonightEndMinute = 0,
    this.holidayEnabled = false,
    this.holidayStartDate = '',
    this.holidayEndDate = '',
    this.holidayStartHour = 22,
    this.holidayStartMinute = 0,
    this.holidayEndHour = 9,
    this.holidayEndMinute = 0,
    this.allowedPackages = const [],
    this.gracePeriodSeconds = 120,
    this.repeatIntervalSeconds = 300,
  });

  static String formatTime(int hour, int minute) {
    final h = hour.clamp(0, 23).toString().padLeft(2, '0');
    final m = minute.clamp(0, 59).toString().padLeft(2, '0');
    return '$h:$m';
  }

  static String formatIsoDate(DateTime date) {
    final y = date.year.toString().padLeft(4, '0');
    final m = date.month.toString().padLeft(2, '0');
    final d = date.day.toString().padLeft(2, '0');
    return '$y-$m-$d';
  }

  static DateTime? tryParseIsoDate(String raw) {
    final trimmed = raw.trim();
    if (trimmed.isEmpty) return null;
    final parts = trimmed.split('-');
    if (parts.length != 3) return null;
    final y = int.tryParse(parts[0]);
    final m = int.tryParse(parts[1]);
    final d = int.tryParse(parts[2]);
    if (y == null || m == null || d == null) return null;
    if (m < 1 || m > 12 || d < 1 || d > 31) return null;
    return DateTime(y, m, d);
  }

  String get schoolStartFormatted =>
      formatTime(schoolStartHour, schoolStartMinute);
  String get schoolEndFormatted => formatTime(schoolEndHour, schoolEndMinute);
  String get weekendStartFormatted =>
      formatTime(weekendStartHour, weekendStartMinute);
  String get weekendEndFormatted =>
      formatTime(weekendEndHour, weekendEndMinute);
  String get tonightStartFormatted =>
      formatTime(tonightStartHour, tonightStartMinute);
  String get tonightEndFormatted =>
      formatTime(tonightEndHour, tonightEndMinute);
  String get holidayStartFormatted =>
      formatTime(holidayStartHour, holidayStartMinute);
  String get holidayEndFormatted =>
      formatTime(holidayEndHour, holidayEndMinute);

  bool isTonightOverrideForDate(DateTime now) {
    return tonightOverrideActive &&
        tonightOverrideDate.trim() == formatIsoDate(now);
  }

  static int _parseInt(dynamic raw, int fallback, {int? min, int? max}) {
    int? value;
    if (raw is num) {
      value = raw.toInt();
    } else if (raw is String) {
      value = int.tryParse(raw.trim());
    }
    var result = value ?? fallback;
    if (min != null && result < min) result = min;
    if (max != null && result > max) result = max;
    return result;
  }

  static bool _parseBool(dynamic raw, bool fallback) {
    if (raw is bool) return raw;
    if (raw is num) return raw != 0;
    if (raw is String) {
      final lower = raw.trim().toLowerCase();
      if (lower == 'true' || lower == '1') return true;
      if (lower == 'false' || lower == '0') return false;
    }
    return fallback;
  }

  static List<String> _parseStringList(dynamic raw) {
    if (raw is! List) return const [];
    final seen = <String>{};
    final result = <String>[];
    for (final entry in raw) {
      final str = entry?.toString().trim() ?? '';
      if (str.isNotEmpty && seen.add(str)) {
        result.add(str);
      }
    }
    return List.unmodifiable(result);
  }

  factory BedtimeAlertConfig.fromJson(Map<String, dynamic> json) {
    return BedtimeAlertConfig(
      enabled: _parseBool(json['enabled'], false),
      schoolStartHour: _parseInt(json['schoolStartHour'], 20, min: 0, max: 23),
      schoolStartMinute:
          _parseInt(json['schoolStartMinute'], 30, min: 0, max: 59),
      schoolEndHour: _parseInt(json['schoolEndHour'], 7, min: 0, max: 23),
      schoolEndMinute: _parseInt(json['schoolEndMinute'], 0, min: 0, max: 59),
      weekendStartHour:
          _parseInt(json['weekendStartHour'], 21, min: 0, max: 23),
      weekendStartMinute:
          _parseInt(json['weekendStartMinute'], 30, min: 0, max: 59),
      weekendEndHour: _parseInt(json['weekendEndHour'], 8, min: 0, max: 23),
      weekendEndMinute:
          _parseInt(json['weekendEndMinute'], 30, min: 0, max: 59),
      tonightOverrideActive: _parseBool(json['tonightOverrideActive'], false),
      tonightOverrideDate:
          (json['tonightOverrideDate']?.toString() ?? '').trim(),
      tonightStartHour:
          _parseInt(json['tonightStartHour'], 21, min: 0, max: 23),
      tonightStartMinute:
          _parseInt(json['tonightStartMinute'], 30, min: 0, max: 59),
      tonightEndHour: _parseInt(json['tonightEndHour'], 8, min: 0, max: 23),
      tonightEndMinute:
          _parseInt(json['tonightEndMinute'], 0, min: 0, max: 59),
      holidayEnabled: _parseBool(json['holidayEnabled'], false),
      holidayStartDate: (json['holidayStartDate']?.toString() ?? '').trim(),
      holidayEndDate: (json['holidayEndDate']?.toString() ?? '').trim(),
      holidayStartHour:
          _parseInt(json['holidayStartHour'], 22, min: 0, max: 23),
      holidayStartMinute:
          _parseInt(json['holidayStartMinute'], 0, min: 0, max: 59),
      holidayEndHour: _parseInt(json['holidayEndHour'], 9, min: 0, max: 23),
      holidayEndMinute:
          _parseInt(json['holidayEndMinute'], 0, min: 0, max: 59),
      allowedPackages: _parseStringList(json['allowedPackages']),
      gracePeriodSeconds:
          _parseInt(json['gracePeriodSeconds'], 120, min: 30, max: 600),
      repeatIntervalSeconds:
          _parseInt(json['repeatIntervalSeconds'], 300, min: 60, max: 1800),
    );
  }

  Map<String, dynamic> toJson() => <String, dynamic>{
        'enabled': enabled,
        'schoolStartHour': schoolStartHour,
        'schoolStartMinute': schoolStartMinute,
        'schoolEndHour': schoolEndHour,
        'schoolEndMinute': schoolEndMinute,
        'weekendStartHour': weekendStartHour,
        'weekendStartMinute': weekendStartMinute,
        'weekendEndHour': weekendEndHour,
        'weekendEndMinute': weekendEndMinute,
        'tonightOverrideActive': tonightOverrideActive,
        'tonightOverrideDate': tonightOverrideDate,
        'tonightStartHour': tonightStartHour,
        'tonightStartMinute': tonightStartMinute,
        'tonightEndHour': tonightEndHour,
        'tonightEndMinute': tonightEndMinute,
        'holidayEnabled': holidayEnabled,
        'holidayStartDate': holidayStartDate,
        'holidayEndDate': holidayEndDate,
        'holidayStartHour': holidayStartHour,
        'holidayStartMinute': holidayStartMinute,
        'holidayEndHour': holidayEndHour,
        'holidayEndMinute': holidayEndMinute,
        'allowedPackages': allowedPackages,
        'gracePeriodSeconds': gracePeriodSeconds,
        'repeatIntervalSeconds': repeatIntervalSeconds,
      };

  BedtimeAlertConfig copyWith({
    bool? enabled,
    int? schoolStartHour,
    int? schoolStartMinute,
    int? schoolEndHour,
    int? schoolEndMinute,
    int? weekendStartHour,
    int? weekendStartMinute,
    int? weekendEndHour,
    int? weekendEndMinute,
    bool? tonightOverrideActive,
    String? tonightOverrideDate,
    int? tonightStartHour,
    int? tonightStartMinute,
    int? tonightEndHour,
    int? tonightEndMinute,
    bool? holidayEnabled,
    String? holidayStartDate,
    String? holidayEndDate,
    int? holidayStartHour,
    int? holidayStartMinute,
    int? holidayEndHour,
    int? holidayEndMinute,
    List<String>? allowedPackages,
    int? gracePeriodSeconds,
    int? repeatIntervalSeconds,
  }) {
    return BedtimeAlertConfig(
      enabled: enabled ?? this.enabled,
      schoolStartHour: schoolStartHour ?? this.schoolStartHour,
      schoolStartMinute: schoolStartMinute ?? this.schoolStartMinute,
      schoolEndHour: schoolEndHour ?? this.schoolEndHour,
      schoolEndMinute: schoolEndMinute ?? this.schoolEndMinute,
      weekendStartHour: weekendStartHour ?? this.weekendStartHour,
      weekendStartMinute: weekendStartMinute ?? this.weekendStartMinute,
      weekendEndHour: weekendEndHour ?? this.weekendEndHour,
      weekendEndMinute: weekendEndMinute ?? this.weekendEndMinute,
      tonightOverrideActive:
          tonightOverrideActive ?? this.tonightOverrideActive,
      tonightOverrideDate: tonightOverrideDate ?? this.tonightOverrideDate,
      tonightStartHour: tonightStartHour ?? this.tonightStartHour,
      tonightStartMinute: tonightStartMinute ?? this.tonightStartMinute,
      tonightEndHour: tonightEndHour ?? this.tonightEndHour,
      tonightEndMinute: tonightEndMinute ?? this.tonightEndMinute,
      holidayEnabled: holidayEnabled ?? this.holidayEnabled,
      holidayStartDate: holidayStartDate ?? this.holidayStartDate,
      holidayEndDate: holidayEndDate ?? this.holidayEndDate,
      holidayStartHour: holidayStartHour ?? this.holidayStartHour,
      holidayStartMinute: holidayStartMinute ?? this.holidayStartMinute,
      holidayEndHour: holidayEndHour ?? this.holidayEndHour,
      holidayEndMinute: holidayEndMinute ?? this.holidayEndMinute,
      allowedPackages: allowedPackages != null
          ? List.unmodifiable(allowedPackages)
          : this.allowedPackages,
      gracePeriodSeconds: gracePeriodSeconds ?? this.gracePeriodSeconds,
      repeatIntervalSeconds:
          repeatIntervalSeconds ?? this.repeatIntervalSeconds,
    );
  }

  @override
  bool operator ==(Object other) {
    if (identical(this, other)) return true;
    return other is BedtimeAlertConfig &&
        other.enabled == enabled &&
        other.schoolStartHour == schoolStartHour &&
        other.schoolStartMinute == schoolStartMinute &&
        other.schoolEndHour == schoolEndHour &&
        other.schoolEndMinute == schoolEndMinute &&
        other.weekendStartHour == weekendStartHour &&
        other.weekendStartMinute == weekendStartMinute &&
        other.weekendEndHour == weekendEndHour &&
        other.weekendEndMinute == weekendEndMinute &&
        other.tonightOverrideActive == tonightOverrideActive &&
        other.tonightOverrideDate == tonightOverrideDate &&
        other.tonightStartHour == tonightStartHour &&
        other.tonightStartMinute == tonightStartMinute &&
        other.tonightEndHour == tonightEndHour &&
        other.tonightEndMinute == tonightEndMinute &&
        other.holidayEnabled == holidayEnabled &&
        other.holidayStartDate == holidayStartDate &&
        other.holidayEndDate == holidayEndDate &&
        other.holidayStartHour == holidayStartHour &&
        other.holidayStartMinute == holidayStartMinute &&
        other.holidayEndHour == holidayEndHour &&
        other.holidayEndMinute == holidayEndMinute &&
        listEquals(other.allowedPackages, allowedPackages) &&
        other.gracePeriodSeconds == gracePeriodSeconds &&
        other.repeatIntervalSeconds == repeatIntervalSeconds;
  }

  @override
  int get hashCode => Object.hashAll([
        enabled,
        schoolStartHour,
        schoolStartMinute,
        schoolEndHour,
        schoolEndMinute,
        weekendStartHour,
        weekendStartMinute,
        weekendEndHour,
        weekendEndMinute,
        tonightOverrideActive,
        tonightOverrideDate,
        tonightStartHour,
        tonightStartMinute,
        tonightEndHour,
        tonightEndMinute,
        holidayEnabled,
        holidayStartDate,
        holidayEndDate,
        holidayStartHour,
        holidayStartMinute,
        holidayEndHour,
        holidayEndMinute,
        Object.hashAll(allowedPackages),
        gracePeriodSeconds,
        repeatIntervalSeconds,
      ]);
}

/// Detected audio/music app suggested by the child tablet for bedtime allowance.
class SuggestedAudioApp {
  final String packageName;
  final String label;

  const SuggestedAudioApp({
    required this.packageName,
    required this.label,
  });

  factory SuggestedAudioApp.fromJson(Map<String, dynamic> json) {
    final pkg = (json['packageName']?.toString() ?? '').trim();
    final lbl = (json['label']?.toString() ?? '').trim();
    return SuggestedAudioApp(
      packageName: pkg,
      label: lbl.isNotEmpty ? lbl : pkg,
    );
  }

  Map<String, dynamic> toJson() => <String, dynamic>{
        'packageName': packageName,
        'label': label,
      };

  @override
  bool operator ==(Object other) {
    if (identical(this, other)) return true;
    return other is SuggestedAudioApp &&
        other.packageName == packageName &&
        other.label == label;
  }

  @override
  int get hashCode => Object.hash(packageName, label);
}

/// A bedtime activity alert event emitted by the child tablet.
class BedtimeAlertEvent {
  static const String reasonNonAllowedApp = 'non_allowed_app';
  static const String reasonAllowedAppBrowsing = 'allowed_app_browsing';

  final String id;
  final String packageName;
  final String appName;
  final String reason;
  final int activeDurationSeconds;
  final int timestampMs;
  final bool delivered;

  const BedtimeAlertEvent({
    required this.id,
    required this.packageName,
    required this.appName,
    required this.reason,
    this.activeDurationSeconds = 0,
    this.timestampMs = 0,
    this.delivered = false,
  });

  static int _parseInt(dynamic raw, int fallback) {
    if (raw is num) return raw.toInt();
    if (raw is String) return int.tryParse(raw.trim()) ?? fallback;
    return fallback;
  }

  factory BedtimeAlertEvent.fromJson(Map<String, dynamic> json) {
    final pkg = (json['packageName']?.toString() ?? '').trim();
    final name = (json['appName']?.toString() ?? '').trim();
    return BedtimeAlertEvent(
      id: (json['id']?.toString() ?? '').trim(),
      packageName: pkg,
      appName: name.isNotEmpty ? name : pkg,
      reason: (json['reason']?.toString() ?? reasonNonAllowedApp).trim(),
      activeDurationSeconds: _parseInt(json['activeDurationSeconds'], 0),
      timestampMs: _parseInt(json['timestampMs'], 0),
      delivered: json['delivered'] == true,
    );
  }

  Map<String, dynamic> toJson() => <String, dynamic>{
        'id': id,
        'packageName': packageName,
        'appName': appName,
        'reason': reason,
        'activeDurationSeconds': activeDurationSeconds,
        'timestampMs': timestampMs,
        'delivered': delivered,
      };

  @override
  bool operator ==(Object other) {
    if (identical(this, other)) return true;
    return other is BedtimeAlertEvent &&
        other.id == id &&
        other.packageName == packageName &&
        other.appName == appName &&
        other.reason == reason &&
        other.activeDurationSeconds == activeDurationSeconds &&
        other.timestampMs == timestampMs &&
        other.delivered == delivered;
  }

  @override
  int get hashCode => Object.hash(
        id,
        packageName,
        appName,
        reason,
        activeDurationSeconds,
        timestampMs,
        delivered,
      );
}
