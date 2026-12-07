import 'package:flutter/foundation.dart';
import 'package:parent_app/l10n/app_strings.dart';

/// Configuration and live state for the Kid Alarm Clock on the child tablet.
@immutable
class AlarmClockConfig {
  final bool isEnabled;
  final int hour;
  final int minute;
  final List<int> activeDays;
  final String label;
  final bool vibrate;
  final int snoozeMinutes;
  final bool isRinging;
  final int nextTriggerMillis;
  final bool canScheduleExactAlarms;
  final bool canUseFullScreenIntent;

  const AlarmClockConfig({
    this.isEnabled = false,
    this.hour = 7,
    this.minute = 0,
    this.activeDays = const [1, 2, 3, 4, 5],
    this.label = '',
    this.vibrate = true,
    this.snoozeMinutes = 5,
    this.isRinging = false,
    this.nextTriggerMillis = -1,
    this.canScheduleExactAlarms = true,
    this.canUseFullScreenIntent = true,
  });

  /// Formatted wake-up time representation, e.g. "07:00".
  String get timeFormatted =>
      '${hour.toString().padLeft(2, '0')}:${minute.toString().padLeft(2, '0')}';

  /// Whether the alarm repeats on specific weekdays (empty list = one-time alarm).
  bool get isRepeating => activeDays.isNotEmpty;

  /// Checks whether a given ISO weekday (1 = Mon ... 7 = Sun) is active.
  bool isDayActive(int weekday) => activeDays.contains(weekday);

  /// Localized summary of repeat weekdays, or "Once" when [activeDays] is empty.
  String localizedRepeatSummary(AppStrings strings) {
    if (activeDays.isEmpty) return strings.alarmOnce;
    return strings.formatDaysSummary(activeDays);
  }

  /// Localized repeat summary using the current active locale.
  String get repeatSummary => localizedRepeatSummary(AppStrings.current);

  Map<String, dynamic> toJson() {
    return {
      'isEnabled': isEnabled,
      'hour': hour,
      'minute': minute,
      'activeDays': activeDays,
      'label': label,
      'vibrate': vibrate,
      'snoozeMinutes': snoozeMinutes,
      'isRinging': isRinging,
      'nextTriggerMillis': nextTriggerMillis,
      'canScheduleExactAlarms': canScheduleExactAlarms,
      'canUseFullScreenIntent': canUseFullScreenIntent,
    };
  }

  factory AlarmClockConfig.fromJson(Map<String, dynamic> json) {
    final rawDays = json['activeDays'] as List<dynamic>?;
    final List<int> days = rawDays != null
        ? rawDays
            .whereType<num>()
            .map((e) => e.toInt())
            .where((d) => d >= 1 && d <= 7)
            .toList()
        : const [1, 2, 3, 4, 5];

    final parsedHour = ((json['hour'] as num?)?.toInt() ?? 7).clamp(0, 23);
    final parsedMinute = ((json['minute'] as num?)?.toInt() ?? 0).clamp(0, 59);
    final parsedSnooze = ((json['snoozeMinutes'] as num?)?.toInt() ?? 5).clamp(1, 60);

    return AlarmClockConfig(
      isEnabled: json['isEnabled'] as bool? ?? false,
      hour: parsedHour,
      minute: parsedMinute,
      activeDays: days,
      label: json['label'] as String? ?? '',
      vibrate: json['vibrate'] as bool? ?? true,
      snoozeMinutes: parsedSnooze,
      isRinging: json['isRinging'] as bool? ?? false,
      nextTriggerMillis: (json['nextTriggerMillis'] as num?)?.toInt() ?? -1,
      canScheduleExactAlarms: json['canScheduleExactAlarms'] as bool? ?? true,
      canUseFullScreenIntent: json['canUseFullScreenIntent'] as bool? ?? true,
    );
  }

  AlarmClockConfig copyWith({
    bool? isEnabled,
    int? hour,
    int? minute,
    List<int>? activeDays,
    String? label,
    bool? vibrate,
    int? snoozeMinutes,
    bool? isRinging,
    int? nextTriggerMillis,
    bool? canScheduleExactAlarms,
    bool? canUseFullScreenIntent,
  }) {
    return AlarmClockConfig(
      isEnabled: isEnabled ?? this.isEnabled,
      hour: hour ?? this.hour,
      minute: minute ?? this.minute,
      activeDays: activeDays != null ? List<int>.from(activeDays) : this.activeDays,
      label: label ?? this.label,
      vibrate: vibrate ?? this.vibrate,
      snoozeMinutes: snoozeMinutes ?? this.snoozeMinutes,
      isRinging: isRinging ?? this.isRinging,
      nextTriggerMillis: nextTriggerMillis ?? this.nextTriggerMillis,
      canScheduleExactAlarms: canScheduleExactAlarms ?? this.canScheduleExactAlarms,
      canUseFullScreenIntent: canUseFullScreenIntent ?? this.canUseFullScreenIntent,
    );
  }

  @override
  bool operator ==(Object other) =>
      identical(this, other) ||
      other is AlarmClockConfig &&
          runtimeType == other.runtimeType &&
          isEnabled == other.isEnabled &&
          hour == other.hour &&
          minute == other.minute &&
          listEquals(activeDays, other.activeDays) &&
          label == other.label &&
          vibrate == other.vibrate &&
          snoozeMinutes == other.snoozeMinutes &&
          isRinging == other.isRinging &&
          nextTriggerMillis == other.nextTriggerMillis &&
          canScheduleExactAlarms == other.canScheduleExactAlarms &&
          canUseFullScreenIntent == other.canUseFullScreenIntent;

  @override
  int get hashCode =>
      isEnabled.hashCode ^
      hour.hashCode ^
      minute.hashCode ^
      Object.hashAll(activeDays) ^
      label.hashCode ^
      vibrate.hashCode ^
      snoozeMinutes.hashCode ^
      isRinging.hashCode ^
      nextTriggerMillis.hashCode ^
      canScheduleExactAlarms.hashCode ^
      canUseFullScreenIntent.hashCode;

  @override
  String toString() {
    return 'AlarmClockConfig(enabled: $isEnabled, time: $timeFormatted, days: $activeDays, label: "$label", vibrate: $vibrate, snooze: $snoozeMinutes, ringing: $isRinging, exact: $canScheduleExactAlarms, fullScreen: $canUseFullScreenIntent)';
  }
}
