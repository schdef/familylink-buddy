/// Policy configuration for Always-On Wi-Fi Lock & Tamper Alerts (#10).
class ConnectivityTamperPolicy {
  final bool wifiLockEnabled;
  final bool autoRecoverWifi;

  const ConnectivityTamperPolicy({
    this.wifiLockEnabled = false,
    this.autoRecoverWifi = true,
  });

  ConnectivityTamperPolicy copyWith({
    bool? wifiLockEnabled,
    bool? autoRecoverWifi,
  }) {
    return ConnectivityTamperPolicy(
      wifiLockEnabled: wifiLockEnabled ?? this.wifiLockEnabled,
      autoRecoverWifi: autoRecoverWifi ?? this.autoRecoverWifi,
    );
  }

  factory ConnectivityTamperPolicy.fromJson(Map<String, dynamic> json) {
    final source = json['policy'] is Map
        ? Map<String, dynamic>.from(json['policy'] as Map)
        : json;
    return ConnectivityTamperPolicy(
      wifiLockEnabled: _parseBool(source['wifiLockEnabled'], fallback: false),
      autoRecoverWifi: _parseBool(source['autoRecoverWifi'], fallback: true),
    );
  }

  Map<String, dynamic> toJson() => {
        'wifiLockEnabled': wifiLockEnabled,
        'autoRecoverWifi': autoRecoverWifi,
      };

  static bool _parseBool(dynamic value, {required bool fallback}) {
    if (value is bool) return value;
    if (value is num) return value != 0;
    if (value is String) {
      final lower = value.trim().toLowerCase();
      if (lower == 'true' || lower == '1') return true;
      if (lower == 'false' || lower == '0') return false;
    }
    return fallback;
  }

  @override
  bool operator ==(Object other) {
    return identical(this, other) ||
        (other is ConnectivityTamperPolicy &&
            other.wifiLockEnabled == wifiLockEnabled &&
            other.autoRecoverWifi == autoRecoverWifi);
  }

  @override
  int get hashCode => Object.hash(wifiLockEnabled, autoRecoverWifi);
}

/// Persistent tamper event record reported by the child device.
class ConnectivityTamperEvent {
  static const String typeWifiDisabled = 'wifi_disabled';
  static const String typeAirplaneModeOn = 'airplane_mode_on';

  final String id;
  final String type;
  final int timestampMillis;
  final int restoredAtMillis;
  final int offlineDurationSec;
  final bool autoRecovered;
  final bool acknowledged;

  const ConnectivityTamperEvent({
    required this.id,
    required this.type,
    required this.timestampMillis,
    this.restoredAtMillis = 0,
    this.offlineDurationSec = 0,
    this.autoRecovered = false,
    this.acknowledged = false,
  });

  bool get isAirplaneMode => type == typeAirplaneModeOn;

  ConnectivityTamperEvent copyWith({
    String? id,
    String? type,
    int? timestampMillis,
    int? restoredAtMillis,
    int? offlineDurationSec,
    bool? autoRecovered,
    bool? acknowledged,
  }) {
    return ConnectivityTamperEvent(
      id: id ?? this.id,
      type: type ?? this.type,
      timestampMillis: timestampMillis ?? this.timestampMillis,
      restoredAtMillis: restoredAtMillis ?? this.restoredAtMillis,
      offlineDurationSec: offlineDurationSec ?? this.offlineDurationSec,
      autoRecovered: autoRecovered ?? this.autoRecovered,
      acknowledged: acknowledged ?? this.acknowledged,
    );
  }

  factory ConnectivityTamperEvent.fromJson(Map<String, dynamic> json) {
    final rawType = json['type']?.toString().trim() ?? typeWifiDisabled;
    final normalizedType =
        rawType == typeAirplaneModeOn ? typeAirplaneModeOn : typeWifiDisabled;
    return ConnectivityTamperEvent(
      id: json['id']?.toString() ?? '',
      type: normalizedType,
      timestampMillis: _parseInt(json['timestampMillis']).clamp(0, 1 << 62),
      restoredAtMillis: _parseInt(json['restoredAtMillis']).clamp(0, 1 << 62),
      offlineDurationSec: _parseInt(json['offlineDurationSec']).clamp(0, 1 << 31),
      autoRecovered: json['autoRecovered'] == true,
      acknowledged: json['acknowledged'] == true,
    );
  }

  Map<String, dynamic> toJson() => {
        'id': id,
        'type': type,
        'timestampMillis': timestampMillis,
        'restoredAtMillis': restoredAtMillis,
        'offlineDurationSec': offlineDurationSec,
        'autoRecovered': autoRecovered,
        'acknowledged': acknowledged,
      };

  static int _parseInt(dynamic value) {
    if (value is num) return value.toInt();
    return int.tryParse(value?.toString() ?? '') ?? 0;
  }

  @override
  bool operator ==(Object other) {
    return identical(this, other) ||
        (other is ConnectivityTamperEvent &&
            other.id == id &&
            other.type == type &&
            other.timestampMillis == timestampMillis &&
            other.restoredAtMillis == restoredAtMillis &&
            other.offlineDurationSec == offlineDurationSec &&
            other.autoRecovered == autoRecovered &&
            other.acknowledged == acknowledged);
  }

  @override
  int get hashCode => Object.hash(
        id,
        type,
        timestampMillis,
        restoredAtMillis,
        offlineDurationSec,
        autoRecovered,
        acknowledged,
      );
}

/// Compact summary snapshot included in `/status`, `/volume_report`, and SSE payloads.
class TamperStatusSnapshot {
  final bool wifiLockEnabled;
  final bool autoRecoverWifi;
  final int unacknowledgedTamperCount;
  final String latestTamperEventId;
  final String latestTamperEventType;
  final int latestTamperEventTs;
  final int latestTamperOfflineSec;
  final bool latestTamperAutoRecovered;

  const TamperStatusSnapshot({
    this.wifiLockEnabled = false,
    this.autoRecoverWifi = true,
    this.unacknowledgedTamperCount = 0,
    this.latestTamperEventId = '',
    this.latestTamperEventType = '',
    this.latestTamperEventTs = 0,
    this.latestTamperOfflineSec = 0,
    this.latestTamperAutoRecovered = false,
  });

  static bool hasSummaryFields(Map<String, dynamic> json) {
    return json.containsKey('wifiLockEnabled') ||
        json.containsKey('unacknowledgedTamperCount') ||
        json.containsKey('latestTamperEventTs');
  }

  factory TamperStatusSnapshot.fromJson(Map<String, dynamic> json) {
    return TamperStatusSnapshot(
      wifiLockEnabled: json['wifiLockEnabled'] == true,
      autoRecoverWifi:
          json.containsKey('autoRecoverWifi') ? json['autoRecoverWifi'] == true : true,
      unacknowledgedTamperCount:
          _parseInt(json['unacknowledgedTamperCount']).clamp(0, 9999),
      latestTamperEventId: json['latestTamperEventId']?.toString().trim() ?? '',
      latestTamperEventType:
          json['latestTamperEventType']?.toString().trim() ?? '',
      latestTamperEventTs: _parseInt(json['latestTamperEventTs']).clamp(0, 1 << 62),
      latestTamperOfflineSec:
          _parseInt(json['latestTamperOfflineSec']).clamp(0, 1 << 31),
      latestTamperAutoRecovered: json['latestTamperAutoRecovered'] == true,
    );
  }

  static int _parseInt(dynamic value) {
    if (value is num) return value.toInt();
    return int.tryParse(value?.toString() ?? '') ?? 0;
  }
}
