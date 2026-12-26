import 'dart:async';
import 'package:flutter/material.dart';
import 'package:provider/provider.dart';
import '../app_limits/app_limits_model.dart';
import '../app_limits/app_limits_repository.dart';
import '../l10n/app_strings.dart';
import '../pairing/pairing_repository.dart';
import 'bedtime_alert_models.dart';
import 'bedtime_alerts_repository.dart';

/// Material 3 card embedded in [BedtimeScheduleScreen] for optional
/// Bedtime Activity Alert Notifications (#22).
///
/// Strictly uses [Theme.of(context).colorScheme] and [Theme.of(context).textTheme]
/// so it renders crisply in both dark and light themes.
class BedtimeAlertsCard extends StatefulWidget {
  final PairedDevice device;
  final String? localIpAddress;
  final bool isBedtimeWifiEnabled;
  final BedtimeAlertsRepository? repository;
  final List<InstalledAppInfo>? installedAppsOverride;

  const BedtimeAlertsCard({
    super.key,
    required this.device,
    this.localIpAddress,
    this.isBedtimeWifiEnabled = false,
    this.repository,
    this.installedAppsOverride,
  });

  @override
  State<BedtimeAlertsCard> createState() => _BedtimeAlertsCardState();
}

class _BedtimeAlertsCardState extends State<BedtimeAlertsCard> {
  BedtimeAlertsRepository? _fallbackRepo;
  BedtimeAlertsRepository? _resolvedRepo;
  String? _fetchedForKey;

  BedtimeAlertsRepository _getRepo(BuildContext context) {
    if (widget.repository != null) return widget.repository!;
    try {
      return Provider.of<BedtimeAlertsRepository>(context, listen: false);
    } catch (_) {
      _fallbackRepo ??= BedtimeAlertsRepository();
      return _fallbackRepo!;
    }
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final repo = _getRepo(context);
    _resolvedRepo = repo;
    _maybeFetch(repo);
  }

  @override
  void didUpdateWidget(covariant BedtimeAlertsCard oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.device.token != widget.device.token ||
        oldWidget.localIpAddress != widget.localIpAddress ||
        oldWidget.repository != widget.repository) {
      final repo = _getRepo(context);
      _resolvedRepo = repo;
      _maybeFetch(repo);
    }
  }

  @override
  void dispose() {
    _fallbackRepo?.dispose();
    super.dispose();
  }

  void _maybeFetch(BedtimeAlertsRepository repo) {
    final ip = _effectiveIp();
    final key = '${widget.device.token}|$ip|${widget.device.port}';
    if (_fetchedForKey == key) return;
    _fetchedForKey = key;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted) return;
      unawaited(
        repo.fetchConfig(
          widget.device.token,
          localIpAddress: ip,
          deviceId: widget.device.id,
          port: widget.device.port,
        ),
      );
    });
  }

  String? _effectiveIp() {
    if (widget.localIpAddress != null && widget.localIpAddress!.isNotEmpty) {
      return widget.localIpAddress;
    }
    if (widget.device.localIpAddress != null &&
        widget.device.localIpAddress!.isNotEmpty) {
      return widget.device.localIpAddress;
    }
    return null;
  }

  Future<void> _saveConfig(
    BedtimeAlertsRepository repo,
    BedtimeAlertConfig updated,
  ) async {
    final ok = await repo.saveConfig(
      widget.device.token,
      updated,
      localIpAddress: _effectiveIp(),
      port: widget.device.port,
    );
    if (!mounted) return;
    final strings = context.strings;
    final cs = Theme.of(context).colorScheme;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(
          ok ? strings.bedtimeAlertsSaved : strings.bedtimeAlertsSaveFailed,
          style: TextStyle(
            color: ok ? cs.onPrimaryContainer : cs.onErrorContainer,
          ),
        ),
        backgroundColor: ok ? cs.primaryContainer : cs.errorContainer,
        duration: const Duration(seconds: 2),
      ),
    );
  }

  Future<void> _snooze(BedtimeAlertsRepository repo) async {
    final ok = await repo.snooze(
      widget.device.token,
      minutes: 5,
      localIpAddress: _effectiveIp(),
      port: widget.device.port,
    );
    if (!mounted) return;
    final strings = context.strings;
    final cs = Theme.of(context).colorScheme;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(
          ok ? strings.bedtimeAlertsSnoozedSuccess : strings.bedtimeAlertsSnoozeFailed,
          style: TextStyle(
            color: ok ? cs.onPrimaryContainer : cs.onErrorContainer,
          ),
        ),
        backgroundColor: ok ? cs.primaryContainer : cs.errorContainer,
        duration: const Duration(seconds: 2),
      ),
    );
  }

  Future<void> _pickTime({
    required BuildContext context,
    required String helpText,
    required int initialHour,
    required int initialMinute,
    required ValueChanged<TimeOfDay> onSelected,
  }) async {
    final strings = context.strings;
    final picked = await showTimePicker(
      context: context,
      initialTime: TimeOfDay(hour: initialHour, minute: initialMinute),
      helpText: helpText,
      cancelText: strings.cancel,
      confirmText: strings.apply,
    );
    if (picked != null && mounted) {
      onSelected(picked);
    }
  }

  Future<void> _pickDate({
    required BuildContext context,
    required String initialIso,
    required DateTime firstDate,
    required ValueChanged<String> onSelected,
  }) async {
    final now = DateTime.now();
    final initial = BedtimeAlertConfig.tryParseIsoDate(initialIso) ??
        (now.isBefore(firstDate) ? firstDate : now);
    final safeInitial = initial.isBefore(firstDate) ? firstDate : initial;
    final picked = await showDatePicker(
      context: context,
      initialDate: safeInitial,
      firstDate: firstDate,
      lastDate: DateTime(now.year + 2, 12, 31),
      cancelText: context.strings.cancel,
      confirmText: context.strings.apply,
    );
    if (picked != null && mounted) {
      onSelected(BedtimeAlertConfig.formatIsoDate(picked));
    }
  }

  List<InstalledAppInfo> _resolveInstalledApps(BuildContext context) {
    if (widget.installedAppsOverride != null) {
      return widget.installedAppsOverride!;
    }
    try {
      final appLimits = Provider.of<AppLimitsRepository>(context, listen: false);
      if (appLimits.state.installedApps.isNotEmpty) {
        return appLimits.state.installedApps;
      }
    } catch (_) {}
    return const [];
  }

  Future<void> _openAllowedAppsSheet(
    BuildContext context,
    BedtimeAlertsRepository repo,
  ) async {
    final installed = _resolveInstalledApps(context);
    final result = await showAllowedBedtimeAppsSheet(
      context: context,
      initialSelected: repo.config.allowedPackages,
      suggestedAudioApps: repo.suggestedAudioApps,
      installedApps: installed,
    );
    if (!mounted || result == null) return;
    await _saveConfig(repo, repo.config.copyWith(allowedPackages: result));
  }

  @override
  Widget build(BuildContext context) {
    final repo = _resolvedRepo ?? _getRepo(context);
    return AnimatedBuilder(
      animation: repo,
      builder: (context, _) {
        final config = repo.config;
        final strings = context.strings;
        final cs = Theme.of(context).colorScheme;
        final tt = Theme.of(context).textTheme;
        final nowMs = DateTime.now().millisecondsSinceEpoch;
        final isSnoozed = repo.isSnoozed(nowMillis: nowMs);
        final snoozedUntilStr = isSnoozed
            ? _formatClockFromMillis(repo.snoozedUntilMillis)
            : '';

        return Card(
          key: const ValueKey('bedtime_alerts_card'),
          elevation: 0,
          margin: EdgeInsets.zero,
          color: cs.surfaceContainerLow,
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(18),
            side: BorderSide(
              color: config.enabled
                  ? cs.primary.withOpacity(0.4)
                  : cs.outlineVariant,
            ),
          ),
          child: Padding(
            padding: const EdgeInsets.all(18),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                // Header + Opt-in toggle
                Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Container(
                      padding: const EdgeInsets.all(10),
                      decoration: BoxDecoration(
                        color: config.enabled
                            ? cs.primaryContainer
                            : cs.surfaceContainerHighest,
                        borderRadius: BorderRadius.circular(12),
                      ),
                      child: Icon(
                        config.enabled
                            ? Icons.notifications_active_rounded
                            : Icons.notifications_off_outlined,
                        color: config.enabled
                            ? cs.onPrimaryContainer
                            : cs.onSurfaceVariant,
                        size: 22,
                      ),
                    ),
                    const SizedBox(width: 14),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            strings.bedtimeAlertsTitle,
                            style: tt.titleMedium?.copyWith(
                              color: cs.onSurface,
                              fontWeight: FontWeight.w700,
                            ),
                          ),
                          const SizedBox(height: 3),
                          Text(
                            strings.bedtimeAlertsSubtitle,
                            style: tt.bodySmall?.copyWith(
                              color: cs.onSurfaceVariant,
                            ),
                          ),
                        ],
                      ),
                    ),
                    const SizedBox(width: 8),
                    Semantics(
                      label: strings.bedtimeAlertsEnableToggle,
                      child: Switch(
                        key: const ValueKey('bedtime_alerts_enable_switch'),
                        value: config.enabled,
                        onChanged: repo.isSaving
                            ? null
                            : (val) => _saveConfig(
                                  repo,
                                  config.copyWith(enabled: val),
                                ),
                      ),
                    ),
                  ],
                ),

                // Status chips (active window / snoozed)
                if (config.enabled && (repo.isCurrentlyInAlertWindow || isSnoozed))
                  Padding(
                    padding: const EdgeInsets.only(top: 12),
                    child: Wrap(
                      spacing: 8,
                      runSpacing: 8,
                      crossAxisAlignment: WrapCrossAlignment.center,
                      children: [
                        if (isSnoozed)
                          _StatusChip(
                            key: const ValueKey('bedtime_alerts_snoozed_chip'),
                            icon: Icons.snooze_rounded,
                            label: strings.bedtimeAlertsStatusSnoozed(
                              snoozedUntilStr,
                            ),
                            backgroundColor: cs.tertiaryContainer,
                            foregroundColor: cs.onTertiaryContainer,
                          )
                        else if (repo.isCurrentlyInAlertWindow)
                          _StatusChip(
                            key: const ValueKey('bedtime_alerts_active_chip'),
                            icon: Icons.schedule_rounded,
                            label: strings.bedtimeAlertsStatusActiveWindow,
                            backgroundColor: cs.secondaryContainer,
                            foregroundColor: cs.onSecondaryContainer,
                          ),
                        if (repo.isCurrentlyInAlertWindow && !isSnoozed)
                          ActionChip(
                            key: const ValueKey('bedtime_alerts_snooze_btn'),
                            avatar: Icon(
                              Icons.snooze_rounded,
                              size: 16,
                              color: cs.onSurfaceVariant,
                            ),
                            label: Text(
                              strings.bedtimeAlertsSnooze5Min,
                              style: tt.labelMedium?.copyWith(
                                color: cs.onSurface,
                              ),
                            ),
                            onPressed: repo.isSaving ? null : () => _snooze(repo),
                          ),
                      ],
                    ),
                  ),

                // Wi-Fi Shutdown interaction notice
                if (widget.isBedtimeWifiEnabled) ...[
                  const SizedBox(height: 14),
                  Container(
                    key: const ValueKey('bedtime_alerts_wifi_warning_banner'),
                    padding: const EdgeInsets.all(12),
                    decoration: BoxDecoration(
                      color: cs.tertiaryContainer.withOpacity(0.65),
                      borderRadius: BorderRadius.circular(12),
                      border: Border.all(color: cs.tertiary.withOpacity(0.35)),
                    ),
                    child: Row(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Icon(
                          Icons.wifi_off_rounded,
                          size: 18,
                          color: cs.onTertiaryContainer,
                        ),
                        const SizedBox(width: 10),
                        Expanded(
                          child: Text(
                            strings.bedtimeAlertsWifiWarningBanner,
                            style: tt.bodySmall?.copyWith(
                              color: cs.onTertiaryContainer,
                              height: 1.35,
                            ),
                          ),
                        ),
                      ],
                    ),
                  ),
                ],

                // Expandable body when enabled
                AnimatedSize(
                  duration: const Duration(milliseconds: 220),
                  curve: Curves.easeInOut,
                  alignment: Alignment.topCenter,
                  child: config.enabled
                      ? Padding(
                          padding: const EdgeInsets.only(top: 16),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.stretch,
                            children: [
                              Divider(color: cs.outlineVariant.withOpacity(0.6)),
                              const SizedBox(height: 12),

                              // School Days (Mon–Fri)
                              _ScheduleWindowSection(
                                sectionKey: const ValueKey(
                                  'bedtime_alerts_school_section',
                                ),
                                icon: Icons.school_outlined,
                                title: strings.bedtimeAlertsSchoolDaysTitle,
                                badge: strings.bedtimeAlertsSchoolDaysRange,
                                startLabel: strings.bedtimeAlertsStartTime,
                                endLabel: strings.bedtimeAlertsEndTime,
                                startTimeText: config.schoolStartFormatted,
                                endTimeText: config.schoolEndFormatted,
                                onTapStart: () => _pickTime(
                                  context: context,
                                  helpText:
                                      '${strings.bedtimeAlertsSchoolDaysTitle} (${strings.bedtimeAlertsStartTime})',
                                  initialHour: config.schoolStartHour,
                                  initialMinute: config.schoolStartMinute,
                                  onSelected: (t) => _saveConfig(
                                    repo,
                                    config.copyWith(
                                      schoolStartHour: t.hour,
                                      schoolStartMinute: t.minute,
                                    ),
                                  ),
                                ),
                                onTapEnd: () => _pickTime(
                                  context: context,
                                  helpText:
                                      '${strings.bedtimeAlertsSchoolDaysTitle} (${strings.bedtimeAlertsEndTime})',
                                  initialHour: config.schoolEndHour,
                                  initialMinute: config.schoolEndMinute,
                                  onSelected: (t) => _saveConfig(
                                    repo,
                                    config.copyWith(
                                      schoolEndHour: t.hour,
                                      schoolEndMinute: t.minute,
                                    ),
                                  ),
                                ),
                              ),
                              const SizedBox(height: 14),

                              // Weekend (Sat–Sun)
                              _ScheduleWindowSection(
                                sectionKey: const ValueKey(
                                  'bedtime_alerts_weekend_section',
                                ),
                                icon: Icons.weekend_outlined,
                                title: strings.bedtimeAlertsWeekendTitle,
                                badge: strings.bedtimeAlertsWeekendRange,
                                startLabel: strings.bedtimeAlertsStartTime,
                                endLabel: strings.bedtimeAlertsEndTime,
                                startTimeText: config.weekendStartFormatted,
                                endTimeText: config.weekendEndFormatted,
                                onTapStart: () => _pickTime(
                                  context: context,
                                  helpText:
                                      '${strings.bedtimeAlertsWeekendTitle} (${strings.bedtimeAlertsStartTime})',
                                  initialHour: config.weekendStartHour,
                                  initialMinute: config.weekendStartMinute,
                                  onSelected: (t) => _saveConfig(
                                    repo,
                                    config.copyWith(
                                      weekendStartHour: t.hour,
                                      weekendStartMinute: t.minute,
                                    ),
                                  ),
                                ),
                                onTapEnd: () => _pickTime(
                                  context: context,
                                  helpText:
                                      '${strings.bedtimeAlertsWeekendTitle} (${strings.bedtimeAlertsEndTime})',
                                  initialHour: config.weekendEndHour,
                                  initialMinute: config.weekendEndMinute,
                                  onSelected: (t) => _saveConfig(
                                    repo,
                                    config.copyWith(
                                      weekendEndHour: t.hour,
                                      weekendEndMinute: t.minute,
                                    ),
                                  ),
                                ),
                              ),
                              const SizedBox(height: 16),

                              // Tonight-Only Override
                              _buildTonightOverrideSection(
                                context,
                                repo,
                                config,
                              ),
                              const SizedBox(height: 14),

                              // Holiday Range Mode
                              _buildHolidaySection(context, repo, config),
                              const SizedBox(height: 16),

                              // Allowed Bedtime Apps
                              _buildAllowedAppsSection(context, repo, config),
                            ],
                          ),
                        )
                      : const SizedBox.shrink(),
                ),
              ],
            ),
          ),
        );
      },
    );
  }

  Widget _buildTonightOverrideSection(
    BuildContext context,
    BedtimeAlertsRepository repo,
    BedtimeAlertConfig config,
  ) {
    final strings = context.strings;
    final cs = Theme.of(context).colorScheme;
    final tt = Theme.of(context).textTheme;
    final now = DateTime.now();
    final todayIso = BedtimeAlertConfig.formatIsoDate(now);
    final activeToday = config.isTonightOverrideForDate(now);

    return Container(
      key: const ValueKey('bedtime_alerts_tonight_section'),
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: cs.surfaceContainer,
        borderRadius: BorderRadius.circular(14),
        border: Border.all(
          color: activeToday
              ? cs.primary.withOpacity(0.45)
              : cs.outlineVariant.withOpacity(0.7),
        ),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              Icon(Icons.nights_stay_outlined, size: 18, color: cs.primary),
              const SizedBox(width: 8),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      strings.bedtimeAlertsTonightOverrideTitle,
                      style: tt.titleSmall?.copyWith(
                        color: cs.onSurface,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                    Text(
                      strings.bedtimeAlertsTonightOverrideHint,
                      style: tt.bodySmall?.copyWith(
                        color: cs.onSurfaceVariant,
                      ),
                    ),
                  ],
                ),
              ),
              Semantics(
                label: strings.bedtimeAlertsTonightOverrideToggle,
                child: Switch(
                  key: const ValueKey('bedtime_alerts_tonight_switch'),
                  value: activeToday,
                  onChanged: repo.isSaving
                      ? null
                      : (val) => _saveConfig(
                            repo,
                            config.copyWith(
                              tonightOverrideActive: val,
                              tonightOverrideDate: val ? todayIso : '',
                            ),
                          ),
                ),
              ),
            ],
          ),
          if (activeToday) ...[
            const SizedBox(height: 12),
            Row(
              children: [
                Expanded(
                  child: _TimeButtonTile(
                    label: strings.bedtimeAlertsStartTime,
                    value: config.tonightStartFormatted,
                    icon: Icons.bedtime_outlined,
                    onTap: () => _pickTime(
                      context: context,
                      helpText:
                          '${strings.bedtimeAlertsTonightOverrideTitle} (${strings.bedtimeAlertsStartTime})',
                      initialHour: config.tonightStartHour,
                      initialMinute: config.tonightStartMinute,
                      onSelected: (t) => _saveConfig(
                        repo,
                        config.copyWith(
                          tonightOverrideActive: true,
                          tonightOverrideDate: todayIso,
                          tonightStartHour: t.hour,
                          tonightStartMinute: t.minute,
                        ),
                      ),
                    ),
                  ),
                ),
                const SizedBox(width: 10),
                Expanded(
                  child: _TimeButtonTile(
                    label: strings.bedtimeAlertsEndTime,
                    value: config.tonightEndFormatted,
                    icon: Icons.wb_sunny_outlined,
                    onTap: () => _pickTime(
                      context: context,
                      helpText:
                          '${strings.bedtimeAlertsTonightOverrideTitle} (${strings.bedtimeAlertsEndTime})',
                      initialHour: config.tonightEndHour,
                      initialMinute: config.tonightEndMinute,
                      onSelected: (t) => _saveConfig(
                        repo,
                        config.copyWith(
                          tonightOverrideActive: true,
                          tonightOverrideDate: todayIso,
                          tonightEndHour: t.hour,
                          tonightEndMinute: t.minute,
                        ),
                      ),
                    ),
                  ),
                ),
              ],
            ),
          ],
        ],
      ),
    );
  }

  Widget _buildHolidaySection(
    BuildContext context,
    BedtimeAlertsRepository repo,
    BedtimeAlertConfig config,
  ) {
    final strings = context.strings;
    final cs = Theme.of(context).colorScheme;
    final tt = Theme.of(context).textTheme;
    final now = DateTime.now();
    final today = DateTime(now.year, now.month, now.day);
    final defaultStart = BedtimeAlertConfig.formatIsoDate(today);
    final defaultEnd = BedtimeAlertConfig.formatIsoDate(
      today.add(const Duration(days: 7)),
    );
    final startDateDisplay = config.holidayStartDate.isNotEmpty
        ? config.holidayStartDate
        : defaultStart;
    final endDateDisplay =
        config.holidayEndDate.isNotEmpty ? config.holidayEndDate : defaultEnd;

    return Container(
      key: const ValueKey('bedtime_alerts_holiday_section'),
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: cs.surfaceContainer,
        borderRadius: BorderRadius.circular(14),
        border: Border.all(
          color: config.holidayEnabled
              ? cs.secondary.withOpacity(0.5)
              : cs.outlineVariant.withOpacity(0.7),
        ),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              Icon(Icons.beach_access_outlined, size: 18, color: cs.secondary),
              const SizedBox(width: 8),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      strings.bedtimeAlertsHolidayTitle,
                      style: tt.titleSmall?.copyWith(
                        color: cs.onSurface,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                    Text(
                      strings.bedtimeAlertsHolidayHint,
                      style: tt.bodySmall?.copyWith(
                        color: cs.onSurfaceVariant,
                      ),
                    ),
                  ],
                ),
              ),
              Semantics(
                label: strings.bedtimeAlertsHolidayToggle,
                child: Switch(
                  key: const ValueKey('bedtime_alerts_holiday_switch'),
                  value: config.holidayEnabled,
                  onChanged: repo.isSaving
                      ? null
                      : (val) => _saveConfig(
                            repo,
                            config.copyWith(
                              holidayEnabled: val,
                              holidayStartDate:
                                  config.holidayStartDate.isNotEmpty
                                      ? config.holidayStartDate
                                      : defaultStart,
                              holidayEndDate: config.holidayEndDate.isNotEmpty
                                  ? config.holidayEndDate
                                  : defaultEnd,
                            ),
                          ),
                ),
              ),
            ],
          ),
          if (config.holidayEnabled) ...[
            const SizedBox(height: 12),
            Row(
              children: [
                Expanded(
                  child: _TimeButtonTile(
                    label: strings.bedtimeAlertsHolidayStartDate,
                    value: startDateDisplay,
                    icon: Icons.event_outlined,
                    onTap: () => _pickDate(
                      context: context,
                      initialIso: startDateDisplay,
                      firstDate: today,
                      onSelected: (iso) {
                        final endParsed =
                            BedtimeAlertConfig.tryParseIsoDate(endDateDisplay);
                        final startParsed =
                            BedtimeAlertConfig.tryParseIsoDate(iso);
                        final nextEnd = (endParsed != null &&
                                startParsed != null &&
                                endParsed.isBefore(startParsed))
                            ? iso
                            : endDateDisplay;
                        _saveConfig(
                          repo,
                          config.copyWith(
                            holidayEnabled: true,
                            holidayStartDate: iso,
                            holidayEndDate: nextEnd,
                          ),
                        );
                      },
                    ),
                  ),
                ),
                const SizedBox(width: 10),
                Expanded(
                  child: _TimeButtonTile(
                    label: strings.bedtimeAlertsHolidayEndDate,
                    value: endDateDisplay,
                    icon: Icons.event_available_outlined,
                    onTap: () {
                      final startParsed =
                          BedtimeAlertConfig.tryParseIsoDate(startDateDisplay) ??
                              today;
                      _pickDate(
                        context: context,
                        initialIso: endDateDisplay,
                        firstDate: startParsed,
                        onSelected: (iso) => _saveConfig(
                          repo,
                          config.copyWith(
                            holidayEnabled: true,
                            holidayStartDate: startDateDisplay,
                            holidayEndDate: iso,
                          ),
                        ),
                      );
                    },
                  ),
                ),
              ],
            ),
            const SizedBox(height: 10),
            Row(
              children: [
                Expanded(
                  child: _TimeButtonTile(
                    label: strings.bedtimeAlertsStartTime,
                    value: config.holidayStartFormatted,
                    icon: Icons.bedtime_outlined,
                    onTap: () => _pickTime(
                      context: context,
                      helpText:
                          '${strings.bedtimeAlertsHolidayTitle} (${strings.bedtimeAlertsStartTime})',
                      initialHour: config.holidayStartHour,
                      initialMinute: config.holidayStartMinute,
                      onSelected: (t) => _saveConfig(
                        repo,
                        config.copyWith(
                          holidayEnabled: true,
                          holidayStartHour: t.hour,
                          holidayStartMinute: t.minute,
                        ),
                      ),
                    ),
                  ),
                ),
                const SizedBox(width: 10),
                Expanded(
                  child: _TimeButtonTile(
                    label: strings.bedtimeAlertsEndTime,
                    value: config.holidayEndFormatted,
                    icon: Icons.wb_sunny_outlined,
                    onTap: () => _pickTime(
                      context: context,
                      helpText:
                          '${strings.bedtimeAlertsHolidayTitle} (${strings.bedtimeAlertsEndTime})',
                      initialHour: config.holidayEndHour,
                      initialMinute: config.holidayEndMinute,
                      onSelected: (t) => _saveConfig(
                        repo,
                        config.copyWith(
                          holidayEnabled: true,
                          holidayEndHour: t.hour,
                          holidayEndMinute: t.minute,
                        ),
                      ),
                    ),
                  ),
                ),
              ],
            ),
          ],
        ],
      ),
    );
  }

  Widget _buildAllowedAppsSection(
    BuildContext context,
    BedtimeAlertsRepository repo,
    BedtimeAlertConfig config,
  ) {
    final strings = context.strings;
    final cs = Theme.of(context).colorScheme;
    final tt = Theme.of(context).textTheme;
    final labelByPkg = <String, String>{
      for (final a in repo.suggestedAudioApps) a.packageName: a.label,
      for (final a in _resolveInstalledApps(context)) a.packageName: a.appName,
    };

    return Container(
      key: const ValueKey('bedtime_alerts_allowed_apps_section'),
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: cs.surfaceContainer,
        borderRadius: BorderRadius.circular(14),
        border: Border.all(color: cs.outlineVariant.withOpacity(0.7)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              Icon(Icons.headphones_rounded, size: 18, color: cs.primary),
              const SizedBox(width: 8),
              Expanded(
                child: Text(
                  strings.bedtimeAlertsAllowedAppsTitle,
                  style: tt.titleSmall?.copyWith(
                    color: cs.onSurface,
                    fontWeight: FontWeight.w600,
                  ),
                ),
              ),
              Text(
                strings.bedtimeAlertsAllowedAppsCount(
                  config.allowedPackages.length,
                ),
                style: tt.labelMedium?.copyWith(
                  color: cs.primary,
                  fontWeight: FontWeight.w600,
                ),
              ),
            ],
          ),
          const SizedBox(height: 6),
          Text(
            strings.bedtimeAlertsAllowedAppsSubtitle,
            style: tt.bodySmall?.copyWith(color: cs.onSurfaceVariant),
          ),
          if (config.allowedPackages.isNotEmpty) ...[
            const SizedBox(height: 10),
            Wrap(
              spacing: 6,
              runSpacing: 6,
              children: config.allowedPackages.take(6).map((pkg) {
                final label = labelByPkg[pkg] ?? pkg.split('.').last;
                return Chip(
                  visualDensity: VisualDensity.compact,
                  materialTapTargetSize: MaterialTapTargetSize.shrinkWrap,
                  label: Text(
                    label,
                    style: tt.labelSmall?.copyWith(color: cs.onSurface),
                  ),
                  backgroundColor: cs.surfaceContainerHighest,
                  side: BorderSide(color: cs.outlineVariant),
                );
              }).toList(),
            ),
          ],
          const SizedBox(height: 10),
          Row(
            children: [
              Icon(Icons.alarm_rounded, size: 14, color: cs.onSurfaceVariant),
              const SizedBox(width: 6),
              Expanded(
                child: Text(
                  strings.bedtimeAlertsAllowedAppsClockNote,
                  style: tt.labelSmall?.copyWith(color: cs.onSurfaceVariant),
                ),
              ),
            ],
          ),
          const SizedBox(height: 12),
          OutlinedButton.icon(
            key: const ValueKey('bedtime_alerts_edit_apps_btn'),
            onPressed: repo.isSaving
                ? null
                : () => _openAllowedAppsSheet(context, repo),
            icon: const Icon(Icons.edit_outlined, size: 18),
            label: Text(strings.bedtimeAlertsAllowedAppsEdit),
          ),
        ],
      ),
    );
  }

  String _formatClockFromMillis(int millis) {
    final dt = DateTime.fromMillisecondsSinceEpoch(millis);
    return BedtimeAlertConfig.formatTime(dt.hour, dt.minute);
  }
}

class _StatusChip extends StatelessWidget {
  final IconData icon;
  final String label;
  final Color backgroundColor;
  final Color foregroundColor;

  const _StatusChip({
    super.key,
    required this.icon,
    required this.label,
    required this.backgroundColor,
    required this.foregroundColor,
  });

  @override
  Widget build(BuildContext context) {
    final tt = Theme.of(context).textTheme;
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
      decoration: BoxDecoration(
        color: backgroundColor,
        borderRadius: BorderRadius.circular(20),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(icon, size: 14, color: foregroundColor),
          const SizedBox(width: 6),
          Text(
            label,
            style: tt.labelSmall?.copyWith(
              color: foregroundColor,
              fontWeight: FontWeight.w600,
            ),
          ),
        ],
      ),
    );
  }
}

class _ScheduleWindowSection extends StatelessWidget {
  final Key? sectionKey;
  final IconData icon;
  final String title;
  final String badge;
  final String startLabel;
  final String endLabel;
  final String startTimeText;
  final String endTimeText;
  final VoidCallback onTapStart;
  final VoidCallback onTapEnd;

  const _ScheduleWindowSection({
    this.sectionKey,
    required this.icon,
    required this.title,
    required this.badge,
    required this.startLabel,
    required this.endLabel,
    required this.startTimeText,
    required this.endTimeText,
    required this.onTapStart,
    required this.onTapEnd,
  });

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final tt = Theme.of(context).textTheme;
    return Column(
      key: sectionKey,
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            Icon(icon, size: 18, color: cs.primary),
            const SizedBox(width: 8),
            Expanded(
              child: Text(
                title,
                style: tt.titleSmall?.copyWith(
                  color: cs.onSurface,
                  fontWeight: FontWeight.w600,
                ),
              ),
            ),
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
              decoration: BoxDecoration(
                color: cs.surfaceContainerHighest,
                borderRadius: BorderRadius.circular(10),
              ),
              child: Text(
                badge,
                style: tt.labelSmall?.copyWith(color: cs.onSurfaceVariant),
              ),
            ),
          ],
        ),
        const SizedBox(height: 8),
        Row(
          children: [
            Expanded(
              child: _TimeButtonTile(
                label: startLabel,
                value: startTimeText,
                icon: Icons.bedtime_outlined,
                onTap: onTapStart,
              ),
            ),
            const SizedBox(width: 10),
            Expanded(
              child: _TimeButtonTile(
                label: endLabel,
                value: endTimeText,
                icon: Icons.wb_sunny_outlined,
                onTap: onTapEnd,
              ),
            ),
          ],
        ),
      ],
    );
  }
}

class _TimeButtonTile extends StatelessWidget {
  final String label;
  final String value;
  final IconData icon;
  final VoidCallback onTap;

  const _TimeButtonTile({
    required this.label,
    required this.value,
    required this.icon,
    required this.onTap,
  });

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final tt = Theme.of(context).textTheme;
    return InkWell(
      onTap: onTap,
      borderRadius: BorderRadius.circular(12),
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
        decoration: BoxDecoration(
          color: cs.surface,
          borderRadius: BorderRadius.circular(12),
          border: Border.all(color: cs.outlineVariant),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Icon(icon, size: 14, color: cs.onSurfaceVariant),
                const SizedBox(width: 6),
                Expanded(
                  child: Text(
                    label,
                    style: tt.labelSmall?.copyWith(color: cs.onSurfaceVariant),
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                  ),
                ),
              ],
            ),
            const SizedBox(height: 6),
            Text(
              value,
              style: tt.titleMedium?.copyWith(
                color: cs.onSurface,
                fontWeight: FontWeight.w700,
              ),
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
            ),
          ],
        ),
      ),
    );
  }
}

/// Opens the safe-area-compliant modal bottom sheet for editing allowed bedtime apps.
Future<List<String>?> showAllowedBedtimeAppsSheet({
  required BuildContext context,
  required List<String> initialSelected,
  required List<SuggestedAudioApp> suggestedAudioApps,
  required List<InstalledAppInfo> installedApps,
}) {
  return showModalBottomSheet<List<String>>(
    context: context,
    useSafeArea: true,
    isScrollControlled: true,
    showDragHandle: true,
    backgroundColor: Theme.of(context).colorScheme.surface,
    shape: const RoundedRectangleBorder(
      borderRadius: BorderRadius.vertical(top: Radius.circular(24)),
    ),
    builder: (sheetCtx) => _AllowedBedtimeAppsSheet(
      initialSelected: initialSelected,
      suggestedAudioApps: suggestedAudioApps,
      installedApps: installedApps,
    ),
  );
}

class _AllowedBedtimeAppsSheet extends StatefulWidget {
  final List<String> initialSelected;
  final List<SuggestedAudioApp> suggestedAudioApps;
  final List<InstalledAppInfo> installedApps;

  const _AllowedBedtimeAppsSheet({
    required this.initialSelected,
    required this.suggestedAudioApps,
    required this.installedApps,
  });

  @override
  State<_AllowedBedtimeAppsSheet> createState() =>
      _AllowedBedtimeAppsSheetState();
}

class _CandidateApp {
  final String packageName;
  final String label;
  final bool isSuggestedAudio;

  const _CandidateApp({
    required this.packageName,
    required this.label,
    required this.isSuggestedAudio,
  });
}

class _AllowedBedtimeAppsSheetState extends State<_AllowedBedtimeAppsSheet> {
  final TextEditingController _searchController = TextEditingController();
  late final Set<String> _selected;
  late final List<_CandidateApp> _allCandidates;
  String _query = '';

  @override
  void initState() {
    super.initState();
    _selected = widget.initialSelected.toSet();
    final suggestedSet =
        widget.suggestedAudioApps.map((a) => a.packageName).toSet();
    final map = <String, _CandidateApp>{};

    for (final a in widget.suggestedAudioApps) {
      if (a.packageName.isEmpty) continue;
      map[a.packageName] = _CandidateApp(
        packageName: a.packageName,
        label: a.label,
        isSuggestedAudio: true,
      );
    }
    for (final a in widget.installedApps) {
      if (a.packageName.isEmpty || map.containsKey(a.packageName)) continue;
      map[a.packageName] = _CandidateApp(
        packageName: a.packageName,
        label: a.appName,
        isSuggestedAudio: suggestedSet.contains(a.packageName),
      );
    }
    for (final pkg in widget.initialSelected) {
      if (pkg.isEmpty || map.containsKey(pkg)) continue;
      map[pkg] = _CandidateApp(
        packageName: pkg,
        label: pkg.split('.').last,
        isSuggestedAudio: suggestedSet.contains(pkg),
      );
    }

    _allCandidates = map.values.toList()
      ..sort((a, b) {
        if (a.isSuggestedAudio != b.isSuggestedAudio) {
          return a.isSuggestedAudio ? -1 : 1;
        }
        return a.label.toLowerCase().compareTo(b.label.toLowerCase());
      });
  }

  @override
  void dispose() {
    _searchController.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final strings = context.strings;
    final cs = Theme.of(context).colorScheme;
    final tt = Theme.of(context).textTheme;
    final mq = MediaQuery.of(context);
    final bottomInset = MediaQuery.viewInsetsOf(context).bottom;
    final safeTop = mq.viewPadding.top;
    final safeBottom = mq.viewPadding.bottom;
    final usableHeight =
        (mq.size.height - safeTop - safeBottom - bottomInset - 32)
            .clamp(240.0, mq.size.height * 0.85);

    final trimmed = _query.trim().toLowerCase();
    final filtered = trimmed.isEmpty
        ? _allCandidates
        : _allCandidates
            .where((a) =>
                a.label.toLowerCase().contains(trimmed) ||
                a.packageName.toLowerCase().contains(trimmed))
            .toList();

    return Padding(
      padding: EdgeInsets.only(bottom: bottomInset),
      child: SafeArea(
        top: false,
        child: ConstrainedBox(
          constraints: BoxConstraints(maxHeight: usableHeight),
          child: Padding(
            padding: const EdgeInsets.fromLTRB(20, 4, 20, 16),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Text(
                  strings.bedtimeAlertsAllowedAppsModalTitle,
                  style: tt.titleLarge?.copyWith(
                    color: cs.onSurface,
                    fontWeight: FontWeight.w700,
                  ),
                ),
                const SizedBox(height: 4),
                Text(
                  strings.bedtimeAlertsAllowedAppsClockNote,
                  style: tt.bodySmall?.copyWith(color: cs.onSurfaceVariant),
                ),
                const SizedBox(height: 12),
                TextField(
                  key: const ValueKey('bedtime_alerts_apps_search_input'),
                  controller: _searchController,
                  onChanged: (val) => setState(() => _query = val),
                  decoration: InputDecoration(
                    hintText: strings.bedtimeAlertsAllowedAppsSearchHint,
                    prefixIcon: const Icon(Icons.search_rounded),
                    isDense: true,
                    border: OutlineInputBorder(
                      borderRadius: BorderRadius.circular(12),
                    ),
                  ),
                ),
                const SizedBox(height: 10),
                Flexible(
                  child: filtered.isEmpty
                      ? Padding(
                          padding: const EdgeInsets.symmetric(vertical: 24),
                          child: Center(
                            child: Text(
                              strings.bedtimeAlertsAllowedAppsEmpty,
                              style: tt.bodyMedium?.copyWith(
                                color: cs.onSurfaceVariant,
                              ),
                            ),
                          ),
                        )
                      : ListView.builder(
                          shrinkWrap: true,
                          itemCount: filtered.length,
                          itemBuilder: (context, index) {
                            final item = filtered[index];
                            final checked =
                                _selected.contains(item.packageName);
                            return CheckboxListTile(
                              key: ValueKey(
                                'bedtime_alerts_app_tile_${item.packageName}',
                              ),
                              value: checked,
                              dense: true,
                              contentPadding: const EdgeInsets.symmetric(
                                horizontal: 4,
                              ),
                              onChanged: (val) {
                                setState(() {
                                  if (val == true) {
                                    _selected.add(item.packageName);
                                  } else {
                                    _selected.remove(item.packageName);
                                  }
                                });
                              },
                              title: Row(
                                children: [
                                  Expanded(
                                    child: Text(
                                      item.label,
                                      style: tt.bodyMedium?.copyWith(
                                        color: cs.onSurface,
                                        fontWeight: FontWeight.w500,
                                      ),
                                      overflow: TextOverflow.ellipsis,
                                    ),
                                  ),
                                  if (item.isSuggestedAudio)
                                    Container(
                                      margin: const EdgeInsets.only(left: 8),
                                      padding: const EdgeInsets.symmetric(
                                        horizontal: 8,
                                        vertical: 2,
                                      ),
                                      decoration: BoxDecoration(
                                        color: cs.secondaryContainer,
                                        borderRadius: BorderRadius.circular(10),
                                      ),
                                      child: Text(
                                        strings.bedtimeAlertsAllowedAppsAudioBadge,
                                        style: tt.labelSmall?.copyWith(
                                          color: cs.onSecondaryContainer,
                                          fontWeight: FontWeight.w600,
                                        ),
                                      ),
                                    ),
                                ],
                              ),
                              subtitle: Text(
                                item.packageName,
                                style: tt.labelSmall?.copyWith(
                                  color: cs.onSurfaceVariant,
                                ),
                                overflow: TextOverflow.ellipsis,
                              ),
                            );
                          },
                        ),
                ),
                const SizedBox(height: 12),
                Row(
                  children: [
                    Expanded(
                      child: OutlinedButton(
                        key: const ValueKey('bedtime_alerts_apps_cancel_btn'),
                        onPressed: () => Navigator.of(context).pop(),
                        child: Text(strings.cancel),
                      ),
                    ),
                    const SizedBox(width: 12),
                    Expanded(
                      child: FilledButton(
                        key: const ValueKey('bedtime_alerts_apps_save_btn'),
                        onPressed: () => Navigator.of(context)
                            .pop(_selected.toList()..sort()),
                        child: Text(strings.save),
                      ),
                    ),
                  ],
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
