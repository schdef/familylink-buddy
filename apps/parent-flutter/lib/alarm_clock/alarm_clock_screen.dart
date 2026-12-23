import 'package:flutter/material.dart';
import 'package:provider/provider.dart';
import '../l10n/app_strings.dart';
import '../pairing/pairing_repository.dart';
import '../volume/volume_repository.dart';
import 'alarm_clock_config.dart';
import 'alarm_clock_repository.dart';

/// Screen for remotely configuring, enabling/disabling, and stopping the Kid Alarm Clock.
class AlarmClockScreen extends StatefulWidget {
  final PairedDevice device;
  final String? localIpAddress;

  const AlarmClockScreen({
    super.key,
    required this.device,
    this.localIpAddress,
  });

  @override
  State<AlarmClockScreen> createState() => _AlarmClockScreenState();
}

class _AlarmClockScreenState extends State<AlarmClockScreen> {
  static const List<int> _snoozeOptions = [5, 10, 15];

  bool _isSaving = false;
  AlarmClockRepository? _repo;
  late final TextEditingController _labelController;
  late final FocusNode _labelFocusNode;
  String _lastSyncedLabel = '';

  @override
  void initState() {
    super.initState();
    _labelController = TextEditingController();
    _labelFocusNode = FocusNode();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) {
        final effectiveIp = _resolveEffectiveIp(context);
        final repo = Provider.of<AlarmClockRepository>(context, listen: false);
        _attachRepo(repo);
        repo.subscribeToDevice(
          widget.device.fcmToken,
          localIpAddress: effectiveIp,
          deviceId: widget.device.id,
        );
      }
    });
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final repo = Provider.of<AlarmClockRepository>(context, listen: false);
    _attachRepo(repo);
  }

  void _attachRepo(AlarmClockRepository repo) {
    if (_repo == repo) return;
    _repo?.removeListener(_onRepoChanged);
    _repo = repo;
    _lastSyncedLabel = repo.config.label;
    if (_labelController.text.isEmpty && repo.config.label.isNotEmpty) {
      _labelController.text = repo.config.label;
    }
    repo.addListener(_onRepoChanged);
  }

  void _onRepoChanged() {
    final label = _repo?.config.label ?? '';
    if (_lastSyncedLabel != label) {
      _lastSyncedLabel = label;
      if (!_labelFocusNode.hasFocus && _labelController.text != label) {
        _labelController.text = label;
      }
    }
  }

  @override
  void dispose() {
    _repo?.removeListener(_onRepoChanged);
    _repo?.stopPolling();
    _labelController.dispose();
    _labelFocusNode.dispose();
    super.dispose();
  }

  String? _resolveEffectiveIp(BuildContext context) {
    if (widget.localIpAddress != null && widget.localIpAddress!.isNotEmpty) {
      return widget.localIpAddress;
    }
    if (widget.device.localIpAddress != null && widget.device.localIpAddress!.isNotEmpty) {
      return widget.device.localIpAddress;
    }
    try {
      final volRepo = Provider.of<VolumeRepository>(context, listen: false);
      if (volRepo.localIpAddress != null && volRepo.localIpAddress!.isNotEmpty) {
        return volRepo.localIpAddress;
      }
    } catch (_) {}
    return null;
  }

  void _showSnackBar(String message, Color backgroundColor, Color textColor) {
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(message, style: TextStyle(color: textColor)),
        backgroundColor: backgroundColor,
        duration: const Duration(seconds: 2),
      ),
    );
  }

  Future<void> _saveConfig(AlarmClockConfig newConfig) async {
    setState(() => _isSaving = true);
    final repo = Provider.of<AlarmClockRepository>(context, listen: false);
    final effectiveIp = _resolveEffectiveIp(context);
    final success = await repo.saveAlarm(
      widget.device.fcmToken,
      newConfig,
      localIpAddress: effectiveIp,
    );

    if (mounted) {
      setState(() => _isSaving = false);
      final colorScheme = Theme.of(context).colorScheme;
      final strings = context.strings;
      _showSnackBar(
        success ? strings.alarmSaved : strings.alarmSaveFailed,
        success ? const Color(0xFF10B981) : colorScheme.error,
        success ? colorScheme.onPrimary : colorScheme.onError,
      );
    }
  }

  Future<void> _toggleAlarm(bool enabled) async {
    setState(() => _isSaving = true);
    final repo = Provider.of<AlarmClockRepository>(context, listen: false);
    final effectiveIp = _resolveEffectiveIp(context);
    final success = await repo.toggleAlarm(
      widget.device.fcmToken,
      enabled,
      localIpAddress: effectiveIp,
    );

    if (mounted) {
      setState(() => _isSaving = false);
      final colorScheme = Theme.of(context).colorScheme;
      final strings = context.strings;
      _showSnackBar(
        success ? strings.alarmSaved : strings.alarmSaveFailed,
        success ? const Color(0xFF10B981) : colorScheme.error,
        success ? colorScheme.onPrimary : colorScheme.onError,
      );
    }
  }

  Future<void> _stopAlarm() async {
    setState(() => _isSaving = true);
    final repo = Provider.of<AlarmClockRepository>(context, listen: false);
    final effectiveIp = _resolveEffectiveIp(context);
    final success = await repo.stopAlarm(
      widget.device.fcmToken,
      localIpAddress: effectiveIp,
    );

    if (mounted) {
      setState(() => _isSaving = false);
      final colorScheme = Theme.of(context).colorScheme;
      final strings = context.strings;
      _showSnackBar(
        success ? strings.alarmStopped : strings.alarmStopFailed,
        success ? const Color(0xFF10B981) : colorScheme.error,
        success ? colorScheme.onPrimary : colorScheme.onError,
      );
    }
  }

  Future<void> _pickTime(BuildContext context, AlarmClockConfig config) async {
    final strings = context.strings;
    final picked = await showTimePicker(
      context: context,
      initialTime: TimeOfDay(hour: config.hour, minute: config.minute),
      helpText: strings.setAlarmTime,
      cancelText: strings.cancel,
      confirmText: strings.apply,
    );

    if (picked != null && mounted) {
      await _saveConfig(config.copyWith(hour: picked.hour, minute: picked.minute));
    }
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colorScheme = theme.colorScheme;
    final strings = context.strings;

    return Scaffold(
      backgroundColor: theme.scaffoldBackgroundColor,
      appBar: AppBar(
        title: Text(
          strings.alarmClockTitle,
          style: const TextStyle(fontWeight: FontWeight.bold, fontSize: 18),
        ),
        backgroundColor: colorScheme.surface,
        foregroundColor: colorScheme.onSurface,
        elevation: 0,
        actions: [
          if (_isSaving)
            Padding(
              padding: const EdgeInsets.symmetric(horizontal: 16.0),
              child: Center(
                child: SizedBox(
                  width: 20,
                  height: 20,
                  child: CircularProgressIndicator(
                    strokeWidth: 2,
                    color: colorScheme.primary,
                  ),
                ),
              ),
            ),
        ],
      ),
      body: Consumer<AlarmClockRepository>(
        builder: (context, repo, _) {
          final config = repo.config;
          final effectiveIp = _resolveEffectiveIp(context);

          return RefreshIndicator(
            onRefresh: () async {
              await repo.fetchAlarm(
                widget.device.fcmToken,
                localIpAddress: effectiveIp,
              );
            },
            child: SingleChildScrollView(
              physics: const AlwaysScrollableScrollPhysics(),
              padding: EdgeInsets.fromLTRB(
                20,
                20,
                20,
                20 + MediaQuery.paddingOf(context).bottom,
              ),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  _buildLiveStatusCard(context, config),
                  if (!config.canScheduleExactAlarms || !config.canUseFullScreenIntent) ...[
                    const SizedBox(height: 16),
                    _buildPermissionWarningCard(context, config),
                  ],
                  const SizedBox(height: 16),
                  _buildMasterSwitchCard(context, config),
                  const SizedBox(height: 16),
                  _buildTimePickerCard(context, config),
                  const SizedBox(height: 16),
                  _buildRepeatWeekdaysCard(context, config),
                  const SizedBox(height: 16),
                  _buildDetailsCard(context, config),
                  const SizedBox(height: 32),
                ],
              ),
            ),
          );
        },
      ),
    );
  }

  Widget _buildPermissionWarningCard(BuildContext context, AlarmClockConfig config) {
    final colorScheme = Theme.of(context).colorScheme;
    final strings = context.strings;

    final descriptions = <String>[
      if (!config.canScheduleExactAlarms) strings.alarmExactPermissionMissingDesc,
      if (!config.canUseFullScreenIntent) strings.alarmFullScreenPermissionMissingDesc,
    ];

    return Container(
      key: const Key('alarm_permission_warning_card'),
      padding: const EdgeInsets.all(16),
      decoration: BoxDecoration(
        color: colorScheme.errorContainer,
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: colorScheme.error.withValues(alpha: 0.5)),
      ),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Icon(
            Icons.warning_amber_rounded,
            color: colorScheme.onErrorContainer,
            size: 24,
          ),
          const SizedBox(width: 12),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  strings.alarmPermissionWarningTitle,
                  style: TextStyle(
                    color: colorScheme.onErrorContainer,
                    fontSize: 15,
                    fontWeight: FontWeight.bold,
                  ),
                ),
                const SizedBox(height: 6),
                for (int i = 0; i < descriptions.length; i++) ...[
                  if (i > 0) const SizedBox(height: 6),
                  Text(
                    descriptions[i],
                    style: TextStyle(
                      color: colorScheme.onErrorContainer,
                      fontSize: 13,
                      height: 1.35,
                    ),
                  ),
                ],
              ],
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildLiveStatusCard(BuildContext context, AlarmClockConfig config) {
    final colorScheme = Theme.of(context).colorScheme;
    final strings = context.strings;

    final Color accentColor;
    final IconData icon;
    final String statusText;
    final String descText;

    if (config.isRinging) {
      accentColor = colorScheme.error;
      icon = Icons.alarm_on_rounded;
      statusText = strings.alarmRingingStatus;
      descText = strings.alarmRingingDesc;
    } else if (config.isEnabled) {
      accentColor = const Color(0xFF10B981);
      icon = Icons.alarm_rounded;
      statusText = strings.alarmEnabledStatus;
      descText = strings.alarmEnabledDesc;
    } else {
      accentColor = colorScheme.onSurfaceVariant;
      icon = Icons.alarm_off_rounded;
      statusText = strings.alarmDisabledStatus;
      descText = strings.alarmDisabledDesc;
    }

    return Container(
      padding: const EdgeInsets.all(20),
      decoration: BoxDecoration(
        color: colorScheme.surface,
        borderRadius: BorderRadius.circular(20),
        border: Border.all(color: accentColor.withValues(alpha: 0.35)),
        boxShadow: [
          BoxShadow(
            color: accentColor.withValues(alpha: 0.1),
            blurRadius: 16,
            spreadRadius: 1,
          ),
        ],
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              Container(
                padding: const EdgeInsets.all(14),
                decoration: BoxDecoration(
                  color: accentColor.withValues(alpha: 0.15),
                  shape: BoxShape.circle,
                ),
                child: Icon(icon, color: accentColor, size: 28),
              ),
              const SizedBox(width: 16),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      statusText,
                      style: TextStyle(
                        color: accentColor,
                        fontSize: 17,
                        fontWeight: FontWeight.bold,
                      ),
                    ),
                    const SizedBox(height: 4),
                    Text(
                      descText,
                      style: TextStyle(
                        color: colorScheme.onSurfaceVariant,
                        fontSize: 13,
                        height: 1.3,
                      ),
                    ),
                    if (!config.isRinging && config.isEnabled) ...[
                      const SizedBox(height: 6),
                      Text(
                        strings.nextAlarmAt(config.timeFormatted),
                        style: TextStyle(
                          color: colorScheme.onSurface,
                          fontSize: 13,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                    ],
                  ],
                ),
              ),
            ],
          ),
          if (config.isRinging) ...[
            const SizedBox(height: 16),
            SizedBox(
              height: 48,
              child: ElevatedButton.icon(
                key: const ValueKey('stop_alarm_button'),
                onPressed: _isSaving ? null : _stopAlarm,
                icon: Icon(Icons.alarm_off_rounded, color: colorScheme.onError, size: 22),
                label: Text(
                  strings.stopAlarmNow,
                  style: TextStyle(
                    fontSize: 15,
                    fontWeight: FontWeight.bold,
                    color: colorScheme.onError,
                  ),
                ),
                style: ElevatedButton.styleFrom(
                  backgroundColor: colorScheme.error,
                  foregroundColor: colorScheme.onError,
                  shape: RoundedRectangleBorder(
                    borderRadius: BorderRadius.circular(14),
                  ),
                  elevation: 2,
                ),
              ),
            ),
          ],
        ],
      ),
    );
  }

  Widget _buildMasterSwitchCard(BuildContext context, AlarmClockConfig config) {
    final colorScheme = Theme.of(context).colorScheme;
    final strings = context.strings;

    return Container(
      padding: const EdgeInsets.all(18),
      decoration: BoxDecoration(
        color: colorScheme.surface,
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: colorScheme.outline.withValues(alpha: 0.3)),
      ),
      child: Row(
        children: [
          Container(
            padding: const EdgeInsets.all(10),
            decoration: BoxDecoration(
              color: colorScheme.primary.withValues(alpha: 0.15),
              borderRadius: BorderRadius.circular(12),
            ),
            child: Icon(
              Icons.notifications_active_outlined,
              color: colorScheme.primary,
              size: 24,
            ),
          ),
          const SizedBox(width: 16),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  strings.enableAlarmClock,
                  style: TextStyle(
                    color: colorScheme.onSurface,
                    fontSize: 15,
                    fontWeight: FontWeight.bold,
                  ),
                ),
                const SizedBox(height: 4),
                Text(
                  strings.enableAlarmClockDesc,
                  style: TextStyle(
                    color: colorScheme.onSurfaceVariant,
                    fontSize: 12,
                  ),
                ),
              ],
            ),
          ),
          Switch(
            key: const ValueKey('alarm_enabled_switch'),
            value: config.isEnabled,
            activeColor: colorScheme.primary,
            onChanged: _isSaving ? null : _toggleAlarm,
          ),
        ],
      ),
    );
  }

  Widget _buildTimePickerCard(BuildContext context, AlarmClockConfig config) {
    final theme = Theme.of(context);
    final colorScheme = theme.colorScheme;
    final strings = context.strings;

    return InkWell(
      key: const ValueKey('alarm_time_picker_card'),
      onTap: _isSaving ? null : () => _pickTime(context, config),
      borderRadius: BorderRadius.circular(16),
      child: Container(
        padding: const EdgeInsets.all(20),
        decoration: BoxDecoration(
          color: colorScheme.surface,
          borderRadius: BorderRadius.circular(16),
          border: Border.all(color: colorScheme.outline.withValues(alpha: 0.3)),
        ),
        child: Row(
          children: [
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    strings.alarmTimeSection,
                    style: TextStyle(
                      color: colorScheme.onSurfaceVariant,
                      fontSize: 13,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                  const SizedBox(height: 6),
                  Text(
                    config.timeFormatted,
                    style: TextStyle(
                      color: colorScheme.onSurface,
                      fontSize: 40,
                      fontWeight: FontWeight.bold,
                      letterSpacing: 1.5,
                    ),
                  ),
                  const SizedBox(height: 4),
                  Text(
                    strings.tapToChangeTime,
                    style: TextStyle(
                      color: colorScheme.primary,
                      fontSize: 12,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                ],
              ),
            ),
            Container(
              padding: const EdgeInsets.all(14),
              decoration: BoxDecoration(
                color: theme.scaffoldBackgroundColor,
                borderRadius: BorderRadius.circular(14),
                border: Border.all(color: colorScheme.outline.withValues(alpha: 0.3)),
              ),
              child: Icon(
                Icons.access_time_rounded,
                color: colorScheme.primary,
                size: 28,
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildRepeatWeekdaysCard(BuildContext context, AlarmClockConfig config) {
    final theme = Theme.of(context);
    final colorScheme = theme.colorScheme;
    final strings = context.strings;
    final dayMap = {
      1: strings.dayMo,
      2: strings.dayDi,
      3: strings.dayMi,
      4: strings.dayDo,
      5: strings.dayFr,
      6: strings.daySa,
      7: strings.daySo,
    };

    return Container(
      padding: const EdgeInsets.all(18),
      decoration: BoxDecoration(
        color: colorScheme.surface,
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: colorScheme.outline.withValues(alpha: 0.3)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            mainAxisAlignment: MainAxisAlignment.spaceBetween,
            children: [
              Text(
                strings.alarmRepeatSection,
                style: TextStyle(
                  color: colorScheme.onSurface,
                  fontSize: 15,
                  fontWeight: FontWeight.bold,
                ),
              ),
              Flexible(
                child: Text(
                  config.localizedRepeatSummary(strings),
                  style: TextStyle(
                    color: colorScheme.primary,
                    fontSize: 12,
                    fontWeight: FontWeight.w600,
                  ),
                  overflow: TextOverflow.ellipsis,
                ),
              ),
            ],
          ),
          const SizedBox(height: 14),
          Row(
            children: [
              Expanded(
                child: OutlinedButton(
                  key: const ValueKey('preset_once'),
                  onPressed: _isSaving
                      ? null
                      : () => _saveConfig(config.copyWith(activeDays: const [])),
                  style: OutlinedButton.styleFrom(
                    foregroundColor:
                        config.activeDays.isEmpty ? colorScheme.primary : colorScheme.onSurface,
                    side: BorderSide(
                      color: config.activeDays.isEmpty
                          ? colorScheme.primary
                          : colorScheme.outline.withValues(alpha: 0.4),
                    ),
                    padding: const EdgeInsets.symmetric(vertical: 8, horizontal: 4),
                    shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(10)),
                  ),
                  child: FittedBox(
                    fit: BoxFit.scaleDown,
                    child: Text(strings.alarmOnce, style: const TextStyle(fontSize: 12)),
                  ),
                ),
              ),
              const SizedBox(width: 8),
              Expanded(
                child: OutlinedButton(
                  key: const ValueKey('preset_school_days'),
                  onPressed: _isSaving
                      ? null
                      : () => _saveConfig(config.copyWith(activeDays: const [1, 2, 3, 4, 5])),
                  style: OutlinedButton.styleFrom(
                    foregroundColor: colorScheme.primary,
                    side: BorderSide(color: colorScheme.primary),
                    padding: const EdgeInsets.symmetric(vertical: 8, horizontal: 4),
                    shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(10)),
                  ),
                  child: FittedBox(
                    fit: BoxFit.scaleDown,
                    child: Text(strings.schoolDaysPreset, style: const TextStyle(fontSize: 12)),
                  ),
                ),
              ),
              const SizedBox(width: 8),
              Expanded(
                child: OutlinedButton(
                  key: const ValueKey('preset_every_day'),
                  onPressed: _isSaving
                      ? null
                      : () => _saveConfig(
                            config.copyWith(activeDays: const [1, 2, 3, 4, 5, 6, 7]),
                          ),
                  style: OutlinedButton.styleFrom(
                    foregroundColor: colorScheme.onSurface,
                    side: BorderSide(color: colorScheme.outline.withValues(alpha: 0.4)),
                    padding: const EdgeInsets.symmetric(vertical: 8, horizontal: 4),
                    shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(10)),
                  ),
                  child: FittedBox(
                    fit: BoxFit.scaleDown,
                    child: Text(strings.everyDayPreset, style: const TextStyle(fontSize: 12)),
                  ),
                ),
              ),
            ],
          ),
          const SizedBox(height: 16),
          Row(
            mainAxisAlignment: MainAxisAlignment.spaceBetween,
            children: dayMap.entries.map((entry) {
              final dayIndex = entry.key;
              final dayName = entry.value;
              final isSelected = config.isDayActive(dayIndex);

              return GestureDetector(
                key: ValueKey('alarm_day_$dayIndex'),
                onTap: _isSaving
                    ? null
                    : () {
                        final updatedDays = List<int>.from(config.activeDays);
                        if (isSelected) {
                          updatedDays.remove(dayIndex);
                        } else {
                          updatedDays.add(dayIndex);
                          updatedDays.sort();
                        }
                        _saveConfig(config.copyWith(activeDays: updatedDays));
                      },
                child: AnimatedContainer(
                  duration: const Duration(milliseconds: 200),
                  width: 40,
                  height: 40,
                  alignment: Alignment.center,
                  decoration: BoxDecoration(
                    color: isSelected ? colorScheme.primary : theme.scaffoldBackgroundColor,
                    borderRadius: BorderRadius.circular(10),
                    border: Border.all(
                      color: isSelected
                          ? colorScheme.primary
                          : colorScheme.outline.withValues(alpha: 0.4),
                      width: 1.5,
                    ),
                  ),
                  child: Text(
                    dayName,
                    style: TextStyle(
                      color: isSelected ? colorScheme.onPrimary : colorScheme.onSurfaceVariant,
                      fontSize: 13,
                      fontWeight: isSelected ? FontWeight.bold : FontWeight.normal,
                    ),
                  ),
                ),
              );
            }).toList(),
          ),
        ],
      ),
    );
  }

  Widget _buildDetailsCard(BuildContext context, AlarmClockConfig config) {
    final theme = Theme.of(context);
    final colorScheme = theme.colorScheme;
    final strings = context.strings;

    return Container(
      padding: const EdgeInsets.all(18),
      decoration: BoxDecoration(
        color: colorScheme.surface,
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: colorScheme.outline.withValues(alpha: 0.3)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            strings.alarmLabelSection,
            style: TextStyle(
              color: colorScheme.onSurface,
              fontSize: 15,
              fontWeight: FontWeight.bold,
            ),
          ),
          const SizedBox(height: 10),
          Row(
            children: [
              Expanded(
                child: TextField(
                  key: const ValueKey('alarm_label_field'),
                  controller: _labelController,
                  focusNode: _labelFocusNode,
                  style: TextStyle(color: colorScheme.onSurface),
                  textInputAction: TextInputAction.done,
                  onSubmitted: (val) => _saveConfig(config.copyWith(label: val.trim())),
                  decoration: InputDecoration(
                    hintText: strings.alarmLabelHint,
                    hintStyle: TextStyle(color: colorScheme.onSurfaceVariant),
                    filled: true,
                    fillColor: theme.scaffoldBackgroundColor,
                    contentPadding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
                    border: OutlineInputBorder(
                      borderRadius: BorderRadius.circular(12),
                      borderSide: BorderSide(color: colorScheme.outline.withValues(alpha: 0.3)),
                    ),
                    enabledBorder: OutlineInputBorder(
                      borderRadius: BorderRadius.circular(12),
                      borderSide: BorderSide(color: colorScheme.outline.withValues(alpha: 0.3)),
                    ),
                  ),
                ),
              ),
              const SizedBox(width: 8),
              IconButton.filled(
                key: const ValueKey('save_alarm_label_button'),
                onPressed: _isSaving
                    ? null
                    : () {
                        _labelFocusNode.unfocus();
                        _saveConfig(config.copyWith(label: _labelController.text.trim()));
                      },
                icon: const Icon(Icons.check_rounded),
                tooltip: strings.save,
              ),
            ],
          ),
          const SizedBox(height: 12),
          Divider(color: colorScheme.outline.withValues(alpha: 0.2)),
          Material(
            color: Colors.transparent,
            child: SwitchListTile(
              key: const ValueKey('alarm_vibrate_switch'),
              contentPadding: EdgeInsets.zero,
              title: Text(
                strings.alarmVibrate,
                style: TextStyle(
                  color: colorScheme.onSurface,
                  fontSize: 15,
                  fontWeight: FontWeight.w600,
                ),
              ),
              subtitle: Text(
                strings.alarmVibrateDesc,
                style: TextStyle(
                  color: colorScheme.onSurfaceVariant,
                  fontSize: 12,
                ),
              ),
              value: config.vibrate,
              activeColor: colorScheme.primary,
              onChanged: _isSaving
                  ? null
                  : (val) => _saveConfig(config.copyWith(vibrate: val)),
            ),
          ),
          Divider(color: colorScheme.outline.withValues(alpha: 0.2)),
          const SizedBox(height: 8),
          Text(
            strings.alarmSnoozeSection,
            style: TextStyle(
              color: colorScheme.onSurface,
              fontSize: 15,
              fontWeight: FontWeight.bold,
            ),
          ),
          const SizedBox(height: 10),
          Wrap(
            spacing: 10,
            children: _snoozeOptions.map((minutes) {
              final isSelected = config.snoozeMinutes == minutes;
              return ChoiceChip(
                key: ValueKey('snooze_$minutes'),
                label: Text(strings.snoozeMinutesLabel(minutes)),
                selected: isSelected,
                selectedColor: colorScheme.primary,
                backgroundColor: theme.scaffoldBackgroundColor,
                labelStyle: TextStyle(
                  color: isSelected ? colorScheme.onPrimary : colorScheme.onSurface,
                  fontWeight: isSelected ? FontWeight.bold : FontWeight.normal,
                ),
                onSelected: _isSaving
                    ? null
                    : (_) => _saveConfig(config.copyWith(snoozeMinutes: minutes)),
              );
            }).toList(),
          ),
        ],
      ),
    );
  }
}
