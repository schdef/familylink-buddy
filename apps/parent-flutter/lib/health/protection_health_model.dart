/// Overall severity level reported by the child tablet's `/health_status` endpoint.
enum ProtectionHealthLevel {
  healthy,
  warning,
  critical,
}

/// All 15 individual protection and permission signals reported by the child tablet.
class ProtectionHealthChecks {
  final bool accessibilityConnected;
  final bool accessibilityConfigured;
  final bool accessibilityMalfunctioning;
  final bool overlayGranted;
  final bool usageAccessGranted;
  final bool batteryOptimizationIgnored;
  final bool exactAlarmsGranted;
  final bool fullScreenIntentGranted;
  final bool postNotificationsGranted;
  final bool notificationListenerGranted;
  final bool dndAccessGranted;
  final bool cameraGranted;
  final bool callLogGranted;
  final bool hasParentPin;
  final bool widgetServiceRunning;

  const ProtectionHealthChecks({
    this.accessibilityConnected = false,
    this.accessibilityConfigured = false,
    this.accessibilityMalfunctioning = false,
    this.overlayGranted = false,
    this.usageAccessGranted = false,
    this.batteryOptimizationIgnored = false,
    this.exactAlarmsGranted = false,
    this.fullScreenIntentGranted = false,
    this.postNotificationsGranted = false,
    this.notificationListenerGranted = false,
    this.dndAccessGranted = false,
    this.cameraGranted = false,
    this.callLogGranted = false,
    this.hasParentPin = false,
    this.widgetServiceRunning = false,
  });

  /// True when the accessibility service is enabled in Android settings but not bound/alive.
  bool get isAccessibilityZombie =>
      accessibilityMalfunctioning ||
      (accessibilityConfigured && !accessibilityConnected);

  factory ProtectionHealthChecks.fromJson(Map<String, dynamic> json) {
    bool parseBool(String key) => json[key] == true;
    return ProtectionHealthChecks(
      accessibilityConnected: parseBool('accessibilityConnected'),
      accessibilityConfigured: parseBool('accessibilityConfigured'),
      accessibilityMalfunctioning: parseBool('accessibilityMalfunctioning'),
      overlayGranted: parseBool('overlayGranted'),
      usageAccessGranted: parseBool('usageAccessGranted'),
      batteryOptimizationIgnored: parseBool('batteryOptimizationIgnored'),
      exactAlarmsGranted: parseBool('exactAlarmsGranted'),
      fullScreenIntentGranted: parseBool('fullScreenIntentGranted'),
      postNotificationsGranted: parseBool('postNotificationsGranted'),
      notificationListenerGranted: parseBool('notificationListenerGranted'),
      dndAccessGranted: parseBool('dndAccessGranted'),
      cameraGranted: parseBool('cameraGranted'),
      callLogGranted: parseBool('callLogGranted'),
      hasParentPin: parseBool('hasParentPin'),
      widgetServiceRunning: parseBool('widgetServiceRunning'),
    );
  }

  Map<String, dynamic> toJson() => {
        'accessibilityConnected': accessibilityConnected,
        'accessibilityConfigured': accessibilityConfigured,
        'accessibilityMalfunctioning': accessibilityMalfunctioning,
        'overlayGranted': overlayGranted,
        'usageAccessGranted': usageAccessGranted,
        'batteryOptimizationIgnored': batteryOptimizationIgnored,
        'exactAlarmsGranted': exactAlarmsGranted,
        'fullScreenIntentGranted': fullScreenIntentGranted,
        'postNotificationsGranted': postNotificationsGranted,
        'notificationListenerGranted': notificationListenerGranted,
        'dndAccessGranted': dndAccessGranted,
        'cameraGranted': cameraGranted,
        'callLogGranted': callLogGranted,
        'hasParentPin': hasParentPin,
        'widgetServiceRunning': widgetServiceRunning,
      };

  @override
  bool operator ==(Object other) {
    if (identical(this, other)) return true;
    return other is ProtectionHealthChecks &&
        other.accessibilityConnected == accessibilityConnected &&
        other.accessibilityConfigured == accessibilityConfigured &&
        other.accessibilityMalfunctioning == accessibilityMalfunctioning &&
        other.overlayGranted == overlayGranted &&
        other.usageAccessGranted == usageAccessGranted &&
        other.batteryOptimizationIgnored == batteryOptimizationIgnored &&
        other.exactAlarmsGranted == exactAlarmsGranted &&
        other.fullScreenIntentGranted == fullScreenIntentGranted &&
        other.postNotificationsGranted == postNotificationsGranted &&
        other.notificationListenerGranted == notificationListenerGranted &&
        other.dndAccessGranted == dndAccessGranted &&
        other.cameraGranted == cameraGranted &&
        other.callLogGranted == callLogGranted &&
        other.hasParentPin == hasParentPin &&
        other.widgetServiceRunning == widgetServiceRunning;
  }

  @override
  int get hashCode => Object.hashAll([
        accessibilityConnected,
        accessibilityConfigured,
        accessibilityMalfunctioning,
        overlayGranted,
        usageAccessGranted,
        batteryOptimizationIgnored,
        exactAlarmsGranted,
        fullScreenIntentGranted,
        postNotificationsGranted,
        notificationListenerGranted,
        dndAccessGranted,
        cameraGranted,
        callLogGranted,
        hasParentPin,
        widgetServiceRunning,
      ]);
}

/// Full protection health report parsed from `GET /health_status`.
class ProtectionHealthReport {
  final String overallStatus;
  final int criticalIssuesCount;
  final int warningIssuesCount;
  final int totalIssuesCount;
  final int androidSdkInt;
  final String appVersion;
  final ProtectionHealthChecks checks;
  final DateTime? fetchedAt;

  const ProtectionHealthReport({
    required this.overallStatus,
    required this.criticalIssuesCount,
    required this.warningIssuesCount,
    required this.totalIssuesCount,
    required this.androidSdkInt,
    required this.appVersion,
    required this.checks,
    this.fetchedAt,
  });

  ProtectionHealthLevel get level {
    switch (overallStatus.toLowerCase().trim()) {
      case 'critical':
        return ProtectionHealthLevel.critical;
      case 'warning':
        return ProtectionHealthLevel.warning;
      default:
        return ProtectionHealthLevel.healthy;
    }
  }

  bool get isHealthy => level == ProtectionHealthLevel.healthy;
  bool get isWarning => level == ProtectionHealthLevel.warning;
  bool get isCritical => level == ProtectionHealthLevel.critical;

  static int _parseInt(dynamic value, {int fallback = 0}) {
    if (value is num) return value.toInt();
    return int.tryParse(value?.toString() ?? '') ?? fallback;
  }

  factory ProtectionHealthReport.fromJson(
    Map<String, dynamic> json, {
    DateTime? fetchedAt,
  }) {
    final checksMap = json['checks'] is Map
        ? Map<String, dynamic>.from(json['checks'] as Map)
        : const <String, dynamic>{};
    final criticalCount = _parseInt(json['criticalIssuesCount']).clamp(0, 999);
    final warningCount = _parseInt(json['warningIssuesCount']).clamp(0, 999);
    final totalCount = json.containsKey('totalIssuesCount')
        ? _parseInt(json['totalIssuesCount']).clamp(0, 999)
        : (criticalCount + warningCount);

    final rawStatus = (json['overallStatus']?.toString().trim() ?? '').toLowerCase();
    final normalizedStatus = (rawStatus == 'healthy' ||
            rawStatus == 'warning' ||
            rawStatus == 'critical')
        ? rawStatus
        : (criticalCount > 0
            ? 'critical'
            : (warningCount > 0 ? 'warning' : 'healthy'));

    return ProtectionHealthReport(
      overallStatus: normalizedStatus,
      criticalIssuesCount: criticalCount,
      warningIssuesCount: warningCount,
      totalIssuesCount: totalCount,
      androidSdkInt: _parseInt(json['androidSdkInt']),
      appVersion: json['appVersion']?.toString().trim() ?? '',
      checks: ProtectionHealthChecks.fromJson(checksMap),
      fetchedAt: fetchedAt,
    );
  }

  Map<String, dynamic> toJson() => {
        'overallStatus': overallStatus,
        'criticalIssuesCount': criticalIssuesCount,
        'warningIssuesCount': warningIssuesCount,
        'totalIssuesCount': totalIssuesCount,
        'androidSdkInt': androidSdkInt,
        'appVersion': appVersion,
        'checks': checks.toJson(),
      };
}
