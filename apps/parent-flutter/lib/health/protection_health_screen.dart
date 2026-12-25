import 'dart:async';
import 'package:flutter/material.dart';
import 'package:provider/provider.dart';
import '../l10n/app_strings.dart';
import '../pairing/pairing_repository.dart';
import 'protection_health_model.dart';
import 'protection_health_repository.dart';

class ProtectionHealthScreen extends StatefulWidget {
  final PairedDevice device;
  final String? localIpAddress;
  final ProtectionHealthRepository? repository;

  const ProtectionHealthScreen({
    super.key,
    required this.device,
    this.localIpAddress,
    this.repository,
  });

  @override
  State<ProtectionHealthScreen> createState() => _ProtectionHealthScreenState();
}

enum _CheckSeverity { ok, warning, critical, zombie }

class _HealthCheckItem {
  final Key key;
  final String title;
  final String? fixHint;
  final _CheckSeverity severity;

  const _HealthCheckItem({
    required this.key,
    required this.title,
    required this.severity,
    this.fixHint,
  });
}

class _ProtectionHealthScreenState extends State<ProtectionHealthScreen> {
  ProtectionHealthRepository? _ownedRepo;
  ProtectionHealthRepository? _activeRepo;

  ProtectionHealthRepository _resolveRepo(BuildContext context) {
    if (widget.repository != null) return widget.repository!;
    try {
      return Provider.of<ProtectionHealthRepository>(context, listen: false);
    } catch (_) {
      _ownedRepo ??= ProtectionHealthRepository();
      return _ownedRepo!;
    }
  }

  String? get _effectiveIp =>
      (widget.localIpAddress != null && widget.localIpAddress!.isNotEmpty)
          ? widget.localIpAddress
          : widget.device.localIpAddress;

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    if (_activeRepo == null) {
      _activeRepo = _resolveRepo(context);
      final existing = _activeRepo!.reportFor(widget.device.token);
      if (existing == null) {
        WidgetsBinding.instance.addPostFrameCallback((_) {
          if (mounted) {
            unawaited(_refresh());
          }
        });
      }
    }
  }

  @override
  void dispose() {
    _ownedRepo?.dispose();
    super.dispose();
  }

  Future<void> _refresh() async {
    final repo = _activeRepo;
    if (repo == null) return;
    await repo.fetchHealthStatus(
      childToken: widget.device.token,
      localIpAddress: _effectiveIp,
      port: widget.device.port,
    );
  }

  @override
  Widget build(BuildContext context) {
    final strings = context.strings;
    final theme = Theme.of(context);
    final colorScheme = theme.colorScheme;
    final repo = _activeRepo ?? _resolveRepo(context);

    return Scaffold(
      appBar: AppBar(
        title: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(strings.protectionHealthTitle),
            Text(
              widget.device.name,
              style: theme.textTheme.bodySmall?.copyWith(
                color: colorScheme.onSurfaceVariant,
              ),
            ),
          ],
        ),
        actions: [
          AnimatedBuilder(
            animation: repo,
            builder: (context, _) {
              final loading = repo.isLoadingFor(widget.device.token);
              return IconButton(
                key: const ValueKey('btn_refresh_health'),
                tooltip: strings.refresh,
                onPressed: loading ? null : _refresh,
                icon: loading
                    ? SizedBox(
                        width: 20,
                        height: 20,
                        child: CircularProgressIndicator(
                          strokeWidth: 2,
                          color: colorScheme.primary,
                        ),
                      )
                    : const Icon(Icons.refresh_rounded),
              );
            },
          ),
        ],
      ),
      body: AnimatedBuilder(
        animation: repo,
        builder: (context, _) {
          final loading = repo.isLoadingFor(widget.device.token);
          final report = repo.reportFor(widget.device.token);
          final error = repo.errorFor(widget.device.token);
          final bottomInset = MediaQuery.paddingOf(context).bottom;

          if (loading && report == null) {
            return Center(
              child: CircularProgressIndicator(color: colorScheme.primary),
            );
          }

          return SingleChildScrollView(
            padding: EdgeInsets.fromLTRB(16, 16, 16, 20 + bottomInset),
            child: Center(
              child: ConstrainedBox(
                constraints: const BoxConstraints(maxWidth: 720),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    if (error != null && report == null)
                      _buildErrorCard(context, strings, error)
                    else if (report != null) ...[
                      if (error != null) ...[
                        _buildErrorCard(context, strings, error),
                        const SizedBox(height: 12),
                      ],
                      _buildStatusBanner(context, strings, report),
                      const SizedBox(height: 20),
                      _buildSectionHeader(context, strings.healthSectionCritical),
                      const SizedBox(height: 8),
                      ..._buildCriticalChecks(report.checks, strings).map(
                        (item) => _buildCheckCard(context, strings, item),
                      ),
                      const SizedBox(height: 20),
                      _buildSectionHeader(context, strings.healthSectionFeatures),
                      const SizedBox(height: 8),
                      ..._buildFeatureChecks(report.checks, strings).map(
                        (item) => _buildCheckCard(context, strings, item),
                      ),
                    ] else
                      _buildErrorCard(
                        context,
                        strings,
                        strings.healthLoadFailed,
                      ),
                  ],
                ),
              ),
            ),
          );
        },
      ),
    );
  }

  Widget _buildErrorCard(
    BuildContext context,
    AppStrings strings,
    String error,
  ) {
    final colorScheme = Theme.of(context).colorScheme;
    return Card(
      color: colorScheme.errorContainer.withValues(alpha: 0.35),
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(16),
        side: BorderSide(color: colorScheme.error.withValues(alpha: 0.5)),
      ),
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Icon(Icons.wifi_off_rounded, color: colorScheme.error),
                const SizedBox(width: 10),
                Expanded(
                  child: Text(
                    error,
                    style: Theme.of(context).textTheme.bodyMedium?.copyWith(
                          color: colorScheme.onSurface,
                        ),
                  ),
                ),
              ],
            ),
            const SizedBox(height: 12),
            FilledButton.tonalIcon(
              onPressed: _refresh,
              icon: const Icon(Icons.refresh_rounded, size: 18),
              label: Text(strings.refresh),
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildStatusBanner(
    BuildContext context,
    AppStrings strings,
    ProtectionHealthReport report,
  ) {
    final theme = Theme.of(context);
    final colorScheme = theme.colorScheme;

    final Color accent;
    final IconData icon;
    final String title;
    final String subtitle;

    switch (report.level) {
      case ProtectionHealthLevel.critical:
        accent = const Color(0xFFEF4444);
        icon = Icons.gpp_bad_rounded;
        title = strings.healthStatusCritical;
        subtitle = strings.healthIssuesSummary(
          report.totalIssuesCount > 0
              ? report.totalIssuesCount
              : report.criticalIssuesCount,
        );
        break;
      case ProtectionHealthLevel.warning:
        accent = const Color(0xFFF59E0B);
        icon = Icons.gpp_maybe_rounded;
        title = strings.healthStatusWarning;
        subtitle = strings.healthIssuesSummary(
          report.totalIssuesCount > 0
              ? report.totalIssuesCount
              : report.warningIssuesCount,
        );
        break;
      case ProtectionHealthLevel.healthy:
        accent = const Color(0xFF10B981);
        icon = Icons.verified_user_rounded;
        title = strings.healthStatusHealthy;
        subtitle = strings.healthAllGoodSubtitle;
        break;
    }

    return Container(
      key: const ValueKey('health_status_banner'),
      padding: const EdgeInsets.all(18),
      decoration: BoxDecoration(
        color: accent.withValues(alpha: 0.14),
        borderRadius: BorderRadius.circular(18),
        border: Border.all(color: accent.withValues(alpha: 0.5), width: 1.3),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Container(
                padding: const EdgeInsets.all(10),
                decoration: BoxDecoration(
                  color: accent.withValues(alpha: 0.2),
                  shape: BoxShape.circle,
                ),
                child: Icon(icon, color: accent, size: 28),
              ),
              const SizedBox(width: 14),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      title,
                      style: theme.textTheme.titleMedium?.copyWith(
                        color: colorScheme.onSurface,
                        fontWeight: FontWeight.bold,
                      ),
                    ),
                    const SizedBox(height: 4),
                    Text(
                      subtitle,
                      style: theme.textTheme.bodySmall?.copyWith(
                        color: colorScheme.onSurfaceVariant,
                      ),
                    ),
                  ],
                ),
              ),
            ],
          ),
          if (report.criticalIssuesCount > 0 ||
              report.warningIssuesCount > 0) ...[
            const SizedBox(height: 12),
            Wrap(
              spacing: 8,
              runSpacing: 6,
              children: [
                if (report.criticalIssuesCount > 0)
                  _buildCountChip(
                    context,
                    strings.healthCriticalBadge(report.criticalIssuesCount),
                    const Color(0xFFEF4444),
                  ),
                if (report.warningIssuesCount > 0)
                  _buildCountChip(
                    context,
                    strings.healthWarningBadge(report.warningIssuesCount),
                    const Color(0xFFF59E0B),
                  ),
              ],
            ),
          ],
          if (report.androidSdkInt > 0 || report.appVersion.isNotEmpty) ...[
            const SizedBox(height: 10),
            Text(
              strings.healthMetaSummary(
                report.androidSdkInt,
                report.appVersion.isNotEmpty ? report.appVersion : '—',
              ),
              style: theme.textTheme.labelSmall?.copyWith(
                color: colorScheme.onSurfaceVariant,
              ),
            ),
          ],
        ],
      ),
    );
  }

  Widget _buildCountChip(BuildContext context, String label, Color accent) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
      decoration: BoxDecoration(
        color: accent.withValues(alpha: 0.18),
        borderRadius: BorderRadius.circular(20),
        border: Border.all(color: accent.withValues(alpha: 0.5)),
      ),
      child: Text(
        label,
        style: Theme.of(context).textTheme.labelSmall?.copyWith(
              color: accent,
              fontWeight: FontWeight.bold,
            ),
      ),
    );
  }

  Widget _buildSectionHeader(BuildContext context, String title) {
    final theme = Theme.of(context);
    final colorScheme = theme.colorScheme;
    return Padding(
      padding: const EdgeInsets.only(left: 4),
      child: Text(
        title.toUpperCase(),
        style: theme.textTheme.labelMedium?.copyWith(
          color: colorScheme.onSurfaceVariant,
          fontWeight: FontWeight.w700,
          letterSpacing: 0.8,
        ),
      ),
    );
  }

  List<_HealthCheckItem> _buildCriticalChecks(
    ProtectionHealthChecks checks,
    AppStrings strings,
  ) {
    final _CheckSeverity accSeverity;
    final String? accHint;
    if (checks.isAccessibilityZombie) {
      accSeverity = _CheckSeverity.zombie;
      accHint = strings.healthCheckAccessibilityZombieHint;
    } else if (!checks.accessibilityConnected) {
      accSeverity = _CheckSeverity.critical;
      accHint = strings.healthCheckAccessibilityOffHint;
    } else {
      accSeverity = _CheckSeverity.ok;
      accHint = null;
    }

    return [
      _HealthCheckItem(
        key: const ValueKey('health_check_accessibility'),
        title: strings.healthCheckAccessibilityTitle,
        severity: accSeverity,
        fixHint: accHint,
      ),
      _HealthCheckItem(
        key: const ValueKey('health_check_usage_access'),
        title: strings.healthCheckUsageAccessTitle,
        severity: checks.usageAccessGranted
            ? _CheckSeverity.ok
            : _CheckSeverity.critical,
        fixHint:
            checks.usageAccessGranted ? null : strings.healthCheckUsageAccessHint,
      ),
      _HealthCheckItem(
        key: const ValueKey('health_check_battery_opt'),
        title: strings.healthCheckBatteryOptTitle,
        severity: checks.batteryOptimizationIgnored
            ? _CheckSeverity.ok
            : _CheckSeverity.critical,
        fixHint: checks.batteryOptimizationIgnored
            ? null
            : strings.healthCheckBatteryOptHint,
      ),
      _HealthCheckItem(
        key: const ValueKey('health_check_bg_service'),
        title: strings.healthCheckBgServiceTitle,
        severity: checks.widgetServiceRunning
            ? _CheckSeverity.ok
            : _CheckSeverity.critical,
        fixHint:
            checks.widgetServiceRunning ? null : strings.healthCheckBgServiceHint,
      ),
    ];
  }

  List<_HealthCheckItem> _buildFeatureChecks(
    ProtectionHealthChecks checks,
    AppStrings strings,
  ) {
    _HealthCheckItem featureItem(
      String keyName,
      String title,
      bool ok,
      String hint,
    ) {
      return _HealthCheckItem(
        key: ValueKey(keyName),
        title: title,
        severity: ok ? _CheckSeverity.ok : _CheckSeverity.warning,
        fixHint: ok ? null : hint,
      );
    }

    return [
      featureItem(
        'health_check_overlay',
        strings.healthCheckOverlayTitle,
        checks.overlayGranted,
        strings.healthCheckOverlayHint,
      ),
      featureItem(
        'health_check_exact_alarms',
        strings.healthCheckExactAlarmsTitle,
        checks.exactAlarmsGranted,
        strings.healthCheckExactAlarmsHint,
      ),
      featureItem(
        'health_check_fullscreen_intent',
        strings.healthCheckFullScreenIntentTitle,
        checks.fullScreenIntentGranted,
        strings.healthCheckFullScreenIntentHint,
      ),
      featureItem(
        'health_check_notifications',
        strings.healthCheckNotificationsTitle,
        checks.postNotificationsGranted,
        strings.healthCheckNotificationsHint,
      ),
      featureItem(
        'health_check_chat_listener',
        strings.healthCheckChatListenerTitle,
        checks.notificationListenerGranted,
        strings.healthCheckChatListenerHint,
      ),
      featureItem(
        'health_check_dnd',
        strings.healthCheckDndTitle,
        checks.dndAccessGranted,
        strings.healthCheckDndHint,
      ),
      featureItem(
        'health_check_camera',
        strings.healthCheckCameraTitle,
        checks.cameraGranted,
        strings.healthCheckCameraHint,
      ),
      featureItem(
        'health_check_call_log',
        strings.healthCheckCallLogTitle,
        checks.callLogGranted,
        strings.healthCheckCallLogHint,
      ),
      featureItem(
        'health_check_parent_pin',
        strings.healthCheckParentPinTitle,
        checks.hasParentPin,
        strings.healthCheckParentPinHint,
      ),
    ];
  }

  Widget _buildCheckCard(
    BuildContext context,
    AppStrings strings,
    _HealthCheckItem item,
  ) {
    final theme = Theme.of(context);
    final colorScheme = theme.colorScheme;

    final Color statusColor;
    final IconData statusIcon;
    final String badgeText;

    switch (item.severity) {
      case _CheckSeverity.ok:
        statusColor = const Color(0xFF10B981);
        statusIcon = Icons.check_circle_rounded;
        badgeText = strings.healthStatusOkBadge;
        break;
      case _CheckSeverity.warning:
        statusColor = const Color(0xFFF59E0B);
        statusIcon = Icons.warning_amber_rounded;
        badgeText = strings.healthStatusMissingBadge;
        break;
      case _CheckSeverity.critical:
        statusColor = const Color(0xFFEF4444);
        statusIcon = Icons.error_rounded;
        badgeText = strings.healthStatusCriticalBadge;
        break;
      case _CheckSeverity.zombie:
        statusColor = const Color(0xFFEF4444);
        statusIcon = Icons.report_problem_rounded;
        badgeText = strings.healthStatusZombieBadge;
        break;
    }

    return Card(
      key: item.key,
      margin: const EdgeInsets.only(bottom: 10),
      color: colorScheme.surface,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(14),
        side: BorderSide(
          color: item.severity == _CheckSeverity.ok
              ? colorScheme.outlineVariant.withValues(alpha: 0.45)
              : statusColor.withValues(alpha: 0.45),
        ),
      ),
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Icon(statusIcon, color: statusColor, size: 22),
                const SizedBox(width: 12),
                Expanded(
                  child: Text(
                    item.title,
                    style: theme.textTheme.bodyMedium?.copyWith(
                      color: colorScheme.onSurface,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                ),
                const SizedBox(width: 8),
                Container(
                  padding:
                      const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
                  decoration: BoxDecoration(
                    color: statusColor.withValues(alpha: 0.16),
                    borderRadius: BorderRadius.circular(8),
                    border: Border.all(
                      color: statusColor.withValues(alpha: 0.45),
                    ),
                  ),
                  child: Text(
                    badgeText,
                    style: theme.textTheme.labelSmall?.copyWith(
                      color: statusColor,
                      fontWeight: FontWeight.bold,
                    ),
                  ),
                ),
              ],
            ),
            if (item.fixHint != null && item.fixHint!.isNotEmpty) ...[
              const SizedBox(height: 8),
              Padding(
                padding: const EdgeInsets.only(left: 34),
                child: Text(
                  item.fixHint!,
                  style: theme.textTheme.bodySmall?.copyWith(
                    color: colorScheme.onSurfaceVariant,
                    height: 1.35,
                  ),
                ),
              ),
            ],
          ],
        ),
      ),
    );
  }
}
