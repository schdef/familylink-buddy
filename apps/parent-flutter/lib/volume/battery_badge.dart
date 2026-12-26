import 'package:flutter/material.dart';
import '../l10n/app_strings.dart';

/// Semantic theme-aware Material 3 battery percentage & charging badge.
///
/// Colors:
/// - `> 40%`: green (`#10B981`)
/// - `20..40%`: amber (`#F59E0B`)
/// - `< 20%`: `colorScheme.error`
/// - unknown (`null` or `< 0`): muted `colorScheme.onSurfaceVariant`
class BatteryBadge extends StatelessWidget {
  final int? batteryLevel;
  final bool isCharging;
  final bool compact;

  const BatteryBadge({
    super.key,
    required this.batteryLevel,
    this.isCharging = false,
    this.compact = false,
  });

  static const Color positiveGreen = Color(0xFF10B981);
  static const Color warningAmber = Color(0xFFF59E0B);

  static Color resolveAccentColor(BuildContext context, int? level) {
    final colorScheme = Theme.of(context).colorScheme;
    if (level == null || level < 0) return colorScheme.onSurfaceVariant;
    final clamped = level.clamp(0, 100);
    if (clamped > 40) return positiveGreen;
    if (clamped >= 20) return warningAmber;
    return colorScheme.error;
  }

  static IconData resolveBatteryIcon(int? level, {required bool isCharging}) {
    if (level == null || level < 0) return Icons.battery_unknown_rounded;
    if (isCharging) return Icons.battery_charging_full_rounded;
    final clamped = level.clamp(0, 100);
    if (clamped >= 90) return Icons.battery_full_rounded;
    if (clamped >= 70) return Icons.battery_5_bar_rounded;
    if (clamped >= 50) return Icons.battery_4_bar_rounded;
    if (clamped >= 30) return Icons.battery_3_bar_rounded;
    if (clamped >= 15) return Icons.battery_2_bar_rounded;
    return Icons.battery_alert_rounded;
  }

  @override
  Widget build(BuildContext context) {
    final strings = context.strings;
    final colorScheme = Theme.of(context).colorScheme;
    final textTheme = Theme.of(context).textTheme;
    final isKnown = batteryLevel != null && batteryLevel! >= 0;
    final clamped = isKnown ? batteryLevel!.clamp(0, 100) : null;
    final accent = resolveAccentColor(context, clamped);
    final isDark = Theme.of(context).brightness == Brightness.dark;
    final bgColor = isKnown
        ? accent.withValues(alpha: isDark ? 0.18 : 0.12)
        : colorScheme.surfaceContainerHighest.withValues(alpha: 0.7);
    final borderColor = isKnown
        ? accent.withValues(alpha: isDark ? 0.5 : 0.4)
        : colorScheme.outlineVariant;

    final String text;
    if (!isKnown) {
      text = compact ? '--%' : strings.batteryUnknown;
    } else if (isCharging && !compact) {
      text = strings.batteryChargingPercentLabel(clamped!);
    } else {
      text = strings.batteryPercentLabel(clamped!);
    }

    final tooltipText = !isKnown
        ? strings.batteryUnknown
        : (isCharging
            ? '${strings.batteryLabel}: ${strings.batteryChargingPercentLabel(clamped!)}'
            : '${strings.batteryLabel}: ${strings.batteryPercentLabel(clamped!)}');

    return Tooltip(
      message: tooltipText,
      child: Container(
        key: const ValueKey('battery_badge'),
        padding: EdgeInsets.symmetric(
          horizontal: compact ? 7 : 9,
          vertical: compact ? 3 : 5,
        ),
        decoration: BoxDecoration(
          color: bgColor,
          borderRadius: BorderRadius.circular(compact ? 8 : 10),
          border: Border.all(color: borderColor, width: 1),
        ),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(
              resolveBatteryIcon(clamped, isCharging: isCharging),
              size: compact ? 14 : 16,
              color: accent,
            ),
            if (isCharging && compact && isKnown) ...[
              const SizedBox(width: 1),
              Icon(
                Icons.bolt_rounded,
                size: 12,
                color: accent,
              ),
            ],
            const SizedBox(width: 4),
            Text(
              text,
              style: (compact ? textTheme.labelSmall : textTheme.labelMedium)
                  ?.copyWith(
                color: accent,
                fontWeight: FontWeight.w700,
              ),
            ),
          ],
        ),
      ),
    );
  }
}
