import '../pairing/pairing_repository.dart';

/// Immutable pause mode state representing active or inactive household pause
/// on a child tablet.
class PauseModeState {
  static const String presetDinner = 'dinner';
  static const String presetHomework = 'homework';
  static const String presetCustom = 'custom';

  static const PauseModeState inactive = PauseModeState();

  final bool isActive;
  final String label;
  final String preset;
  final int startsAtMillis;
  final int endsAtMillis;
  final int remainingSeconds;
  final bool allowLearningApps;

  const PauseModeState({
    this.isActive = false,
    this.label = '',
    this.preset = presetCustom,
    this.startsAtMillis = 0,
    this.endsAtMillis = 0,
    this.remainingSeconds = 0,
    this.allowLearningApps = false,
  });

  static String normalizePreset(dynamic raw) {
    final normalized = raw?.toString().trim().toLowerCase() ?? '';
    if (normalized == presetDinner || normalized == presetHomework) {
      return normalized;
    }
    return presetCustom;
  }

  static bool _parseBool(dynamic raw, {bool fallback = false}) {
    if (raw is bool) return raw;
    if (raw is num) return raw != 0;
    if (raw is String) {
      final lower = raw.trim().toLowerCase();
      if (lower == 'true' || lower == '1') return true;
      if (lower == 'false' || lower == '0') return false;
    }
    return fallback;
  }

  static int _parseInt(dynamic raw, {int fallback = 0}) {
    if (raw is num) return raw.toInt();
    return int.tryParse(raw?.toString().trim() ?? '') ?? fallback;
  }

  /// Parses either:
  /// - Nested `{ "status": "success", "pauseMode": { ... } }`
  /// - Direct pause object `{ "isActive": true, "label": ..., ... }`
  /// - Compact summary fields from `/status` or `/volume_report`
  ///   (`pauseActive`, `pauseLabel`, `pausePreset`, `pauseEndsAtMillis`,
  ///    `pauseRemainingSeconds`, `pauseAllowLearning`).
  factory PauseModeState.fromJson(Map<String, dynamic> json) {
    final nested = json['pauseMode'];
    if (nested is Map) {
      return PauseModeState.fromJson(Map<String, dynamic>.from(nested));
    }

    final hasCompact = json.containsKey('pauseActive') ||
        json.containsKey('pauseLabel') ||
        json.containsKey('pausePreset') ||
        json.containsKey('pauseEndsAtMillis') ||
        json.containsKey('pauseRemainingSeconds') ||
        json.containsKey('pauseAllowLearning');

    if (hasCompact && !json.containsKey('isActive')) {
      final active = _parseBool(json['pauseActive']);
      return PauseModeState(
        isActive: active,
        label: (json['pauseLabel'] ?? '').toString().trim(),
        preset: normalizePreset(json['pausePreset']),
        startsAtMillis: _parseInt(json['pauseStartsAtMillis']).clamp(0, 1 << 62),
        endsAtMillis: _parseInt(json['pauseEndsAtMillis']).clamp(0, 1 << 62),
        remainingSeconds:
            _parseInt(json['pauseRemainingSeconds']).clamp(0, 1 << 30),
        allowLearningApps: _parseBool(json['pauseAllowLearning']),
      );
    }

    return PauseModeState(
      isActive: _parseBool(json['isActive']),
      label: (json['label'] ?? '').toString().trim(),
      preset: normalizePreset(json['preset']),
      startsAtMillis: _parseInt(json['startsAtMillis']).clamp(0, 1 << 62),
      endsAtMillis: _parseInt(json['endsAtMillis']).clamp(0, 1 << 62),
      remainingSeconds: _parseInt(json['remainingSeconds']).clamp(0, 1 << 30),
      allowLearningApps: _parseBool(json['allowLearningApps']),
    );
  }

  static bool hasPauseFields(Map<String, dynamic> json) {
    return json.containsKey('pauseMode') ||
        json.containsKey('isActive') ||
        json.containsKey('pauseActive') ||
        json.containsKey('pauseEndsAtMillis') ||
        json.containsKey('pauseRemainingSeconds');
  }

  /// Returns true if pause mode is active and has not expired at [now].
  bool isCurrentlyActive({DateTime? now}) {
    if (!isActive) return false;
    if (endsAtMillis > 0) {
      final nowMillis = (now ?? DateTime.now()).millisecondsSinceEpoch;
      return nowMillis < endsAtMillis;
    }
    return remainingSeconds > 0;
  }

  /// Returns remaining seconds at [now], computing dynamically from
  /// [endsAtMillis] when available.
  int computedRemainingSeconds({DateTime? now}) {
    if (!isActive) return 0;
    if (endsAtMillis > 0) {
      final nowMillis = (now ?? DateTime.now()).millisecondsSinceEpoch;
      final diffMillis = endsAtMillis - nowMillis;
      if (diffMillis <= 0) return 0;
      return (diffMillis + 999) ~/ 1000;
    }
    return remainingSeconds > 0 ? remainingSeconds : 0;
  }

  /// Returns remaining minutes rounded up (at least 1 while > 0 seconds remain).
  int computedRemainingMinutes({DateTime? now}) {
    final secs = computedRemainingSeconds(now: now);
    if (secs <= 0) return 0;
    return (secs + 59) ~/ 60;
  }

  PauseModeState copyWith({
    bool? isActive,
    String? label,
    String? preset,
    int? startsAtMillis,
    int? endsAtMillis,
    int? remainingSeconds,
    bool? allowLearningApps,
  }) {
    return PauseModeState(
      isActive: isActive ?? this.isActive,
      label: label ?? this.label,
      preset: preset ?? this.preset,
      startsAtMillis: startsAtMillis ?? this.startsAtMillis,
      endsAtMillis: endsAtMillis ?? this.endsAtMillis,
      remainingSeconds: remainingSeconds ?? this.remainingSeconds,
      allowLearningApps: allowLearningApps ?? this.allowLearningApps,
    );
  }

  @override
  bool operator ==(Object other) {
    if (identical(this, other)) return true;
    return other is PauseModeState &&
        other.isActive == isActive &&
        other.label == label &&
        other.preset == preset &&
        other.startsAtMillis == startsAtMillis &&
        other.endsAtMillis == endsAtMillis &&
        other.remainingSeconds == remainingSeconds &&
        other.allowLearningApps == allowLearningApps;
  }

  @override
  int get hashCode => Object.hash(
        isActive,
        label,
        preset,
        startsAtMillis,
        endsAtMillis,
        remainingSeconds,
        allowLearningApps,
      );
}

/// Outcome of a pause or resume command sent to a single paired device.
class DevicePauseOutcome {
  final PairedDevice device;
  final bool success;
  final PauseModeState? state;
  final String? error;

  const DevicePauseOutcome({
    required this.device,
    required this.success,
    this.state,
    this.error,
  });
}

/// Aggregated result of a single-device or household fan-out pause/resume call.
class HouseholdPauseResult {
  final List<DevicePauseOutcome> outcomes;

  HouseholdPauseResult(List<DevicePauseOutcome> outcomes)
      : outcomes = List<DevicePauseOutcome>.unmodifiable(outcomes);

  int get totalCount => outcomes.length;
  int get successCount => outcomes.where((o) => o.success).length;
  int get failureCount => outcomes.where((o) => !o.success).length;
  bool get allSucceeded => outcomes.isNotEmpty && failureCount == 0;
  bool get anySucceeded => successCount > 0;
}
