import 'dart:math' as math;
import 'package:flutter/material.dart';
import '../l10n/app_strings.dart';
import '../pairing/pairing_repository.dart';
import 'pause_mode_model.dart';

/// User selection returned from [showPauseModeSheet].
class PauseModeSheetResult {
  final int durationMinutes;
  final String preset;
  final String label;
  final bool allowLearningApps;
  final bool stopAudio;
  final List<PairedDevice> targetDevices;
  final bool applyToAll;

  const PauseModeSheetResult({
    required this.durationMinutes,
    required this.preset,
    required this.label,
    required this.allowLearningApps,
    required this.stopAudio,
    required this.targetDevices,
    required this.applyToAll,
  });
}

/// Opens the reusable, Material 3, safe-area compliant Pause / Focus Mode modal
/// bottom sheet.
Future<PauseModeSheetResult?> showPauseModeSheet({
  required BuildContext context,
  required List<PairedDevice> allDevices,
  PairedDevice? currentDevice,
  bool initialScopeAll = false,
  String initialPreset = PauseModeState.presetCustom,
}) {
  final colorScheme = Theme.of(context).colorScheme;
  return showModalBottomSheet<PauseModeSheetResult>(
    context: context,
    isScrollControlled: true,
    useSafeArea: true,
    backgroundColor: colorScheme.surface,
    shape: const RoundedRectangleBorder(
      borderRadius: BorderRadius.vertical(top: Radius.circular(24)),
    ),
    builder: (ctx) {
      return _PauseModeModalSheet(
        allDevices: allDevices,
        currentDevice: currentDevice,
        initialScopeAll: initialScopeAll,
        initialPreset: initialPreset,
      );
    },
  );
}

class _PauseModeModalSheet extends StatefulWidget {
  final List<PairedDevice> allDevices;
  final PairedDevice? currentDevice;
  final bool initialScopeAll;
  final String initialPreset;

  const _PauseModeModalSheet({
    required this.allDevices,
    required this.currentDevice,
    required this.initialScopeAll,
    required this.initialPreset,
  });

  @override
  State<_PauseModeModalSheet> createState() => _PauseModeModalSheetState();
}

class _PauseModeModalSheetState extends State<_PauseModeModalSheet> {
  static const List<int> _quickDurations = [15, 30, 45, 60, 90, 120];

  late String _preset;
  late int _durationMinutes;
  late bool _allowLearningApps;
  bool _stopAudio = true;
  late bool _applyToAll;
  String? _durationError;

  late final TextEditingController _durationController;
  late final TextEditingController _labelController;

  @override
  void initState() {
    super.initState();
    _preset = PauseModeState.normalizePreset(widget.initialPreset);
    if (_preset == PauseModeState.presetDinner) {
      _durationMinutes = 30;
      _allowLearningApps = false;
    } else if (_preset == PauseModeState.presetHomework) {
      _durationMinutes = 60;
      _allowLearningApps = true;
    } else {
      _durationMinutes = 30;
      _allowLearningApps = false;
    }
    _applyToAll = widget.allDevices.length <= 1
        ? false
        : (widget.currentDevice == null ? true : widget.initialScopeAll);

    _durationController = TextEditingController(text: '$_durationMinutes');
    _labelController = TextEditingController();
  }

  @override
  void dispose() {
    _durationController.dispose();
    _labelController.dispose();
    super.dispose();
  }

  void _selectPreset(String preset) {
    setState(() {
      _preset = preset;
      _durationError = null;
      if (preset == PauseModeState.presetDinner) {
        _durationMinutes = 30;
        _durationController.text = '30';
        _allowLearningApps = false;
      } else if (preset == PauseModeState.presetHomework) {
        _durationMinutes = 60;
        _durationController.text = '60';
        _allowLearningApps = true;
      }
    });
  }

  void _selectQuickDuration(int minutes) {
    setState(() {
      _durationMinutes = minutes;
      _durationController.text = '$minutes';
      _durationError = null;
    });
  }

  void _onDurationTextChanged(String raw) {
    final parsed = int.tryParse(raw.trim());
    setState(() {
      if (parsed == null || parsed < 1 || parsed > 720) {
        _durationError = context.strings.pauseDurationRangeError;
      } else {
        _durationMinutes = parsed;
        _durationError = null;
      }
    });
  }

  void _submit() {
    final strings = context.strings;
    final parsed = int.tryParse(_durationController.text.trim());
    if (parsed == null || parsed < 1 || parsed > 720) {
      setState(() {
        _durationError = strings.pauseDurationRangeError;
      });
      return;
    }

    final customLabel = _labelController.text.trim();
    final effectiveLabel = customLabel.isNotEmpty
        ? customLabel
        : (_preset == PauseModeState.presetDinner
            ? strings.pausePresetDinner
            : (_preset == PauseModeState.presetHomework
                ? strings.pausePresetHomework
                : ''));

    final targets = (_applyToAll || widget.currentDevice == null)
        ? List<PairedDevice>.of(widget.allDevices)
        : <PairedDevice>[widget.currentDevice!];

    Navigator.of(context).pop(
      PauseModeSheetResult(
        durationMinutes: parsed,
        preset: _preset,
        label: effectiveLabel,
        allowLearningApps: _allowLearningApps,
        stopAudio: _stopAudio,
        targetDevices: targets,
        applyToAll: _applyToAll && widget.allDevices.length > 1,
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final strings = context.strings;
    final colorScheme = Theme.of(context).colorScheme;
    final textTheme = Theme.of(context).textTheme;

    final mediaQuery = MediaQuery.of(context);
    final keyboardInset = mediaQuery.viewInsets.bottom;
    final bottomSafeInset = mediaQuery.padding.bottom;
    final availableHeight = math.max(
      240.0,
      mediaQuery.size.height -
          mediaQuery.viewPadding.top -
          keyboardInset -
          bottomSafeInset,
    );
    final maxSheetContentHeight = math.min(
      availableHeight * 0.90,
      math.max(0.0, availableHeight - 24.0),
    );

    return Padding(
      padding: EdgeInsets.only(bottom: keyboardInset),
      child: SafeArea(
        top: false,
        child: Padding(
          padding: const EdgeInsets.fromLTRB(16, 12, 16, 12),
          child: ConstrainedBox(
            constraints: BoxConstraints(
              maxHeight: maxSheetContentHeight,
            ),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                // Handle bar
                Center(
                  child: Container(
                    width: 40,
                    height: 4,
                    decoration: BoxDecoration(
                      color: colorScheme.outlineVariant,
                      borderRadius: BorderRadius.circular(2),
                    ),
                  ),
                ),
                const SizedBox(height: 12),

                // Header
                Row(
                  children: [
                    Container(
                      padding: const EdgeInsets.all(8),
                      decoration: BoxDecoration(
                        color: colorScheme.primaryContainer,
                        borderRadius: BorderRadius.circular(12),
                      ),
                      child: Icon(
                        Icons.pause_circle_filled_rounded,
                        color: colorScheme.onPrimaryContainer,
                        size: 22,
                      ),
                    ),
                    const SizedBox(width: 12),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            strings.pauseModeSheetTitle,
                            style: textTheme.titleMedium?.copyWith(
                              color: colorScheme.onSurface,
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                          const SizedBox(height: 2),
                          Text(
                            strings.pauseModeSheetSubtitle,
                            style: textTheme.bodySmall?.copyWith(
                              color: colorScheme.onSurfaceVariant,
                            ),
                          ),
                        ],
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 14),

                // Scrollable body
                Flexible(
                  child: SingleChildScrollView(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        // 1. Presets
                        Text(
                          strings.pausePresetLabel,
                          style: textTheme.labelLarge?.copyWith(
                            color: colorScheme.onSurface,
                            fontWeight: FontWeight.w600,
                          ),
                        ),
                        const SizedBox(height: 8),
                        Wrap(
                          spacing: 8,
                          runSpacing: 8,
                          children: [
                            ChoiceChip(
                              key: const ValueKey('chip_pause_preset_dinner'),
                              avatar: Icon(
                                Icons.restaurant_rounded,
                                size: 16,
                                color: _preset == PauseModeState.presetDinner
                                    ? colorScheme.onPrimaryContainer
                                    : colorScheme.onSurfaceVariant,
                              ),
                              label: Text(strings.pausePresetDinnerChip),
                              selected: _preset == PauseModeState.presetDinner,
                              selectedColor: colorScheme.primaryContainer,
                              backgroundColor:
                                  colorScheme.surfaceContainerHighest,
                              checkmarkColor: colorScheme.onPrimaryContainer,
                              labelStyle: TextStyle(
                                color: _preset == PauseModeState.presetDinner
                                    ? colorScheme.onPrimaryContainer
                                    : colorScheme.onSurfaceVariant,
                                fontWeight:
                                    _preset == PauseModeState.presetDinner
                                        ? FontWeight.bold
                                        : FontWeight.w500,
                              ),
                              onSelected: (selected) {
                                if (selected) {
                                  _selectPreset(PauseModeState.presetDinner);
                                }
                              },
                            ),
                            ChoiceChip(
                              key: const ValueKey('chip_pause_preset_homework'),
                              avatar: Icon(
                                Icons.menu_book_rounded,
                                size: 16,
                                color: _preset == PauseModeState.presetHomework
                                    ? colorScheme.onPrimaryContainer
                                    : colorScheme.onSurfaceVariant,
                              ),
                              label: Text(strings.pausePresetHomeworkChip),
                              selected:
                                  _preset == PauseModeState.presetHomework,
                              selectedColor: colorScheme.primaryContainer,
                              backgroundColor:
                                  colorScheme.surfaceContainerHighest,
                              checkmarkColor: colorScheme.onPrimaryContainer,
                              labelStyle: TextStyle(
                                color: _preset == PauseModeState.presetHomework
                                    ? colorScheme.onPrimaryContainer
                                    : colorScheme.onSurfaceVariant,
                                fontWeight:
                                    _preset == PauseModeState.presetHomework
                                        ? FontWeight.bold
                                        : FontWeight.w500,
                              ),
                              onSelected: (selected) {
                                if (selected) {
                                  _selectPreset(PauseModeState.presetHomework);
                                }
                              },
                            ),
                            ChoiceChip(
                              key: const ValueKey('chip_pause_preset_custom'),
                              avatar: Icon(
                                Icons.tune_rounded,
                                size: 16,
                                color: _preset == PauseModeState.presetCustom
                                    ? colorScheme.onPrimaryContainer
                                    : colorScheme.onSurfaceVariant,
                              ),
                              label: Text(strings.pausePresetCustom),
                              selected: _preset == PauseModeState.presetCustom,
                              selectedColor: colorScheme.primaryContainer,
                              backgroundColor:
                                  colorScheme.surfaceContainerHighest,
                              checkmarkColor: colorScheme.onPrimaryContainer,
                              labelStyle: TextStyle(
                                color: _preset == PauseModeState.presetCustom
                                    ? colorScheme.onPrimaryContainer
                                    : colorScheme.onSurfaceVariant,
                                fontWeight:
                                    _preset == PauseModeState.presetCustom
                                        ? FontWeight.bold
                                        : FontWeight.w500,
                              ),
                              onSelected: (selected) {
                                if (selected) {
                                  _selectPreset(PauseModeState.presetCustom);
                                }
                              },
                            ),
                          ],
                        ),
                        const SizedBox(height: 14),

                        // 2. Duration
                        Text(
                          strings.pauseDurationLabel,
                          style: textTheme.labelLarge?.copyWith(
                            color: colorScheme.onSurface,
                            fontWeight: FontWeight.w600,
                          ),
                        ),
                        const SizedBox(height: 8),
                        Wrap(
                          spacing: 8,
                          runSpacing: 8,
                          children: _quickDurations.map((mins) {
                            final isSelected = _durationMinutes == mins &&
                                _durationError == null;
                            return ChoiceChip(
                              key: ValueKey('chip_pause_duration_$mins'),
                              label: Text(strings.minuteChipLabel(mins)),
                              selected: isSelected,
                              visualDensity: VisualDensity.compact,
                              materialTapTargetSize:
                                  MaterialTapTargetSize.shrinkWrap,
                              selectedColor: colorScheme.primary,
                              backgroundColor:
                                  colorScheme.surfaceContainerHighest,
                              checkmarkColor: colorScheme.onPrimary,
                              labelStyle: TextStyle(
                                color: isSelected
                                    ? colorScheme.onPrimary
                                    : colorScheme.onSurfaceVariant,
                                fontWeight: isSelected
                                    ? FontWeight.bold
                                    : FontWeight.w500,
                              ),
                              onSelected: (selected) {
                                if (selected) _selectQuickDuration(mins);
                              },
                            );
                          }).toList(),
                        ),
                        const SizedBox(height: 10),
                        TextField(
                          key: const ValueKey('input_pause_duration_minutes'),
                          controller: _durationController,
                          keyboardType: TextInputType.number,
                          style: TextStyle(color: colorScheme.onSurface),
                          decoration: InputDecoration(
                            isDense: true,
                            labelText: strings.pauseDurationLabel,
                            hintText: strings.pauseDurationHint,
                            errorText: _durationError,
                            filled: true,
                            fillColor: colorScheme.surfaceContainerLow,
                            prefixIcon: Icon(
                              Icons.timer_outlined,
                              color: colorScheme.primary,
                              size: 20,
                            ),
                            border: OutlineInputBorder(
                              borderRadius: BorderRadius.circular(12),
                              borderSide:
                                  BorderSide(color: colorScheme.outlineVariant),
                            ),
                            enabledBorder: OutlineInputBorder(
                              borderRadius: BorderRadius.circular(12),
                              borderSide:
                                  BorderSide(color: colorScheme.outlineVariant),
                            ),
                            focusedBorder: OutlineInputBorder(
                              borderRadius: BorderRadius.circular(12),
                              borderSide:
                                  BorderSide(color: colorScheme.primary),
                            ),
                          ),
                          onChanged: _onDurationTextChanged,
                        ),
                        const SizedBox(height: 12),

                        // 3. Optional Custom Label
                        TextField(
                          key: const ValueKey('input_pause_label'),
                          controller: _labelController,
                          style: TextStyle(color: colorScheme.onSurface),
                          decoration: InputDecoration(
                            isDense: true,
                            labelText: strings.pauseCustomLabelField,
                            hintText: strings.pauseCustomLabelHint,
                            filled: true,
                            fillColor: colorScheme.surfaceContainerLow,
                            prefixIcon: Icon(
                              Icons.label_outline_rounded,
                              color: colorScheme.secondary,
                              size: 20,
                            ),
                            border: OutlineInputBorder(
                              borderRadius: BorderRadius.circular(12),
                              borderSide:
                                  BorderSide(color: colorScheme.outlineVariant),
                            ),
                            enabledBorder: OutlineInputBorder(
                              borderRadius: BorderRadius.circular(12),
                              borderSide:
                                  BorderSide(color: colorScheme.outlineVariant),
                            ),
                            focusedBorder: OutlineInputBorder(
                              borderRadius: BorderRadius.circular(12),
                              borderSide:
                                  BorderSide(color: colorScheme.primary),
                            ),
                          ),
                        ),
                        const SizedBox(height: 12),

                        // 4. Switches container
                        Material(
                          color: colorScheme.surfaceContainerLow,
                          shape: RoundedRectangleBorder(
                            borderRadius: BorderRadius.circular(12),
                            side: BorderSide(
                              color: colorScheme.outlineVariant,
                            ),
                          ),
                          clipBehavior: Clip.antiAlias,
                          child: Column(
                            children: [
                              SwitchListTile.adaptive(
                                key: const ValueKey(
                                  'switch_pause_allow_learning',
                                ),
                                value: _allowLearningApps,
                                dense: true,
                                contentPadding: const EdgeInsets.symmetric(
                                  horizontal: 12,
                                  vertical: 2,
                                ),
                                secondary: Icon(
                                  Icons.school_rounded,
                                  color: colorScheme.secondary,
                                ),
                                title: Text(
                                  strings.pauseAllowLearningTitle,
                                  style: textTheme.bodyMedium?.copyWith(
                                    color: colorScheme.onSurface,
                                    fontWeight: FontWeight.w600,
                                  ),
                                ),
                                subtitle: Text(
                                  strings.pauseAllowLearningSubtitle,
                                  style: textTheme.bodySmall?.copyWith(
                                    color: colorScheme.onSurfaceVariant,
                                  ),
                                ),
                                onChanged: (val) {
                                  setState(() => _allowLearningApps = val);
                                },
                              ),
                              Divider(
                                color: colorScheme.outlineVariant,
                                height: 1,
                              ),
                              SwitchListTile.adaptive(
                                key: const ValueKey('switch_pause_stop_audio'),
                                value: _stopAudio,
                                dense: true,
                                contentPadding: const EdgeInsets.symmetric(
                                  horizontal: 12,
                                  vertical: 2,
                                ),
                                secondary: Icon(
                                  Icons.volume_off_rounded,
                                  color: colorScheme.primary,
                                ),
                                title: Text(
                                  strings.pauseStopAudioTitle,
                                  style: textTheme.bodyMedium?.copyWith(
                                    color: colorScheme.onSurface,
                                    fontWeight: FontWeight.w600,
                                  ),
                                ),
                                subtitle: Text(
                                  strings.pauseStopAudioSubtitle,
                                  style: textTheme.bodySmall?.copyWith(
                                    color: colorScheme.onSurfaceVariant,
                                  ),
                                ),
                                onChanged: (val) {
                                  setState(() => _stopAudio = val);
                                },
                              ),
                            ],
                          ),
                        ),

                        // 5. Target scope selector (only when >1 paired devices)
                        if (widget.allDevices.length > 1) ...[
                          const SizedBox(height: 14),
                          Text(
                            strings.pauseTargetScopeLabel,
                            style: textTheme.labelLarge?.copyWith(
                              color: colorScheme.onSurface,
                              fontWeight: FontWeight.w600,
                            ),
                          ),
                          const SizedBox(height: 8),
                          Wrap(
                            spacing: 8,
                            runSpacing: 8,
                            children: [
                              if (widget.currentDevice != null)
                                ChoiceChip(
                                  key: const ValueKey(
                                    'chip_pause_scope_single',
                                  ),
                                  avatar: Icon(
                                    Icons.tablet_android_rounded,
                                    size: 16,
                                    color: !_applyToAll
                                        ? colorScheme.onPrimaryContainer
                                        : colorScheme.onSurfaceVariant,
                                  ),
                                  label: Text(strings.pauseScopeThisChild),
                                  selected: !_applyToAll,
                                  selectedColor: colorScheme.primaryContainer,
                                  backgroundColor:
                                      colorScheme.surfaceContainerHighest,
                                  checkmarkColor:
                                      colorScheme.onPrimaryContainer,
                                  labelStyle: TextStyle(
                                    color: !_applyToAll
                                        ? colorScheme.onPrimaryContainer
                                        : colorScheme.onSurfaceVariant,
                                    fontWeight: !_applyToAll
                                        ? FontWeight.bold
                                        : FontWeight.w500,
                                  ),
                                  onSelected: (selected) {
                                    if (selected) {
                                      setState(() => _applyToAll = false);
                                    }
                                  },
                                ),
                              ChoiceChip(
                                key: const ValueKey('chip_pause_scope_all'),
                                avatar: Icon(
                                  Icons.groups_rounded,
                                  size: 16,
                                  color: _applyToAll
                                      ? colorScheme.onPrimaryContainer
                                      : colorScheme.onSurfaceVariant,
                                ),
                                label: Text(
                                  strings.pauseScopeAllChildren(
                                    widget.allDevices.length,
                                  ),
                                ),
                                selected: _applyToAll,
                                selectedColor: colorScheme.primaryContainer,
                                backgroundColor:
                                    colorScheme.surfaceContainerHighest,
                                checkmarkColor: colorScheme.onPrimaryContainer,
                                labelStyle: TextStyle(
                                  color: _applyToAll
                                      ? colorScheme.onPrimaryContainer
                                      : colorScheme.onSurfaceVariant,
                                  fontWeight: _applyToAll
                                      ? FontWeight.bold
                                      : FontWeight.w500,
                                ),
                                onSelected: (selected) {
                                  if (selected) {
                                    setState(() => _applyToAll = true);
                                  }
                                },
                              ),
                            ],
                          ),
                        ],
                      ],
                    ),
                  ),
                ),

                const SizedBox(height: 12),

                // Pinned action buttons strictly above keyboard & virtual nav bar
                Row(
                  children: [
                    Expanded(
                      child: OutlinedButton(
                        key: const ValueKey('btn_cancel_pause_mode'),
                        style: OutlinedButton.styleFrom(
                          foregroundColor: colorScheme.onSurfaceVariant,
                          side: BorderSide(color: colorScheme.outlineVariant),
                          padding: const EdgeInsets.symmetric(vertical: 14),
                          shape: RoundedRectangleBorder(
                            borderRadius: BorderRadius.circular(12),
                          ),
                        ),
                        onPressed: () => Navigator.of(context).pop(),
                        child: Text(strings.cancel),
                      ),
                    ),
                    const SizedBox(width: 12),
                    Expanded(
                      child: FilledButton.icon(
                        key: const ValueKey('btn_confirm_pause_mode'),
                        style: FilledButton.styleFrom(
                          backgroundColor: colorScheme.primary,
                          foregroundColor: colorScheme.onPrimary,
                          padding: const EdgeInsets.symmetric(vertical: 14),
                          shape: RoundedRectangleBorder(
                            borderRadius: BorderRadius.circular(12),
                          ),
                        ),
                        icon: const Icon(
                          Icons.pause_circle_outline_rounded,
                          size: 18,
                        ),
                        onPressed: _submit,
                        label: Text(
                          strings.pauseStartButton,
                          style: const TextStyle(fontWeight: FontWeight.bold),
                        ),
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
