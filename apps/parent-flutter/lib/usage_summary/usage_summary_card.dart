import 'package:flutter/material.dart';
import '../l10n/app_strings.dart';
import 'usage_summary_engine.dart';
import 'usage_telemetry_models.dart';

/// Collapsible Material 3 card rendering grounded, 100% local usage summaries.
///
/// Uses `Theme.of(context).colorScheme` and `textTheme` exclusively for full
/// dark/light theme adaptability.
class UsageSummaryCard extends StatefulWidget {
  final UsageTelemetryPayload? payload;
  final bool isLoading;
  final bool isFromCache;
  final DateTime? lastUpdated;
  final VoidCallback? onRefresh;
  final VoidCallback? onNavigateToCategories;
  final VoidCallback? onNavigateToHistory;
  final UsageSummaryPeriod initialPeriod;
  final bool initiallyExpanded;
  final String? referenceDate;

  const UsageSummaryCard({
    super.key,
    required this.payload,
    this.isLoading = false,
    this.isFromCache = false,
    this.lastUpdated,
    this.onRefresh,
    this.onNavigateToCategories,
    this.onNavigateToHistory,
    this.initialPeriod = UsageSummaryPeriod.week,
    this.initiallyExpanded = true,
    this.referenceDate,
  });

  @override
  State<UsageSummaryCard> createState() => _UsageSummaryCardState();
}

class _UsageSummaryCardState extends State<UsageSummaryCard> {
  late UsageSummaryPeriod _period;
  late bool _isExpanded;

  @override
  void initState() {
    super.initState();
    _period = widget.initialPeriod;
    _isExpanded = widget.initiallyExpanded;
  }

  IconData _iconForBullet(String iconKey) {
    switch (iconKey) {
      case 'warning':
        return Icons.warning_amber_rounded;
      case 'trending_up':
        return Icons.trending_up_rounded;
      case 'trending_down':
        return Icons.trending_down_rounded;
      case 'apps':
        return Icons.apps_rounded;
      case 'block':
        return Icons.block_rounded;
      case 'calendar':
        return Icons.date_range_rounded;
      case 'schedule':
        return Icons.schedule_rounded;
      default:
        return Icons.insights_rounded;
    }
  }

  Color _accentForSeverity(
    BuildContext context,
    UsageInsightSeverity severity,
  ) {
    final colorScheme = Theme.of(context).colorScheme;
    switch (severity) {
      case UsageInsightSeverity.positive:
        return colorScheme.primary;
      case UsageInsightSeverity.warning:
        return colorScheme.error;
      case UsageInsightSeverity.info:
        return colorScheme.secondary;
    }
  }

  String _formatClock(DateTime dt) {
    final hh = dt.hour.toString().padLeft(2, '0');
    final mm = dt.minute.toString().padLeft(2, '0');
    return '$hh:$mm';
  }

  @override
  Widget build(BuildContext context) {
    final strings = context.strings;
    final colorScheme = Theme.of(context).colorScheme;
    final textTheme = Theme.of(context).textTheme;

    final payload = widget.payload;
    final summary = payload == null
        ? null
        : UsageSummaryEngine.summarize(
            payload,
            _period,
            strings,
            referenceDate: widget.referenceDate,
            isFromCache: widget.isFromCache,
          );

    return Card(
      key: const ValueKey('usage_summary_card'),
      elevation: 0,
      color: colorScheme.surfaceContainerLow,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(18),
        side: BorderSide(color: colorScheme.outlineVariant),
      ),
      margin: EdgeInsets.zero,
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            // Header row: title, 100% Local badge, refresh, collapse toggle
            Row(
              children: [
                Container(
                  padding: const EdgeInsets.all(8),
                  decoration: BoxDecoration(
                    color: colorScheme.primaryContainer,
                    borderRadius: BorderRadius.circular(10),
                  ),
                  child: Icon(
                    Icons.insights_rounded,
                    size: 18,
                    color: colorScheme.onPrimaryContainer,
                  ),
                ),
                const SizedBox(width: 10),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Wrap(
                        spacing: 6,
                        runSpacing: 4,
                        crossAxisAlignment: WrapCrossAlignment.center,
                        children: [
                          Text(
                            strings.usageSummaryTitle,
                            style: textTheme.titleSmall?.copyWith(
                              color: colorScheme.onSurface,
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                          Container(
                            key: const ValueKey('usage_summary_privacy_badge'),
                            padding: const EdgeInsets.symmetric(
                              horizontal: 6,
                              vertical: 2,
                            ),
                            decoration: BoxDecoration(
                              color: colorScheme.secondaryContainer,
                              borderRadius: BorderRadius.circular(6),
                            ),
                            child: Row(
                              mainAxisSize: MainAxisSize.min,
                              children: [
                                Icon(
                                  Icons.verified_user_outlined,
                                  size: 11,
                                  color: colorScheme.onSecondaryContainer,
                                ),
                                const SizedBox(width: 3),
                                Text(
                                  strings.usageSummaryPrivacyBadge,
                                  style: textTheme.labelSmall?.copyWith(
                                    color: colorScheme.onSecondaryContainer,
                                    fontWeight: FontWeight.w700,
                                    fontSize: 10,
                                  ),
                                ),
                              ],
                            ),
                          ),
                        ],
                      ),
                      if (widget.isFromCache || widget.lastUpdated != null) ...[
                        const SizedBox(height: 2),
                        Wrap(
                          spacing: 6,
                          children: [
                            if (widget.isFromCache)
                              Text(
                                strings.usageSummaryOfflineCache,
                                key: const ValueKey(
                                  'usage_summary_cache_label',
                                ),
                                style: textTheme.labelSmall?.copyWith(
                                  color: colorScheme.tertiary,
                                  fontWeight: FontWeight.w600,
                                ),
                              ),
                            if (widget.lastUpdated != null)
                              Text(
                                strings.usageSummaryLastUpdated(
                                  _formatClock(widget.lastUpdated!),
                                ),
                                style: textTheme.labelSmall?.copyWith(
                                  color: colorScheme.onSurfaceVariant,
                                ),
                              ),
                          ],
                        ),
                      ],
                    ],
                  ),
                ),
                if (widget.onRefresh != null)
                  IconButton(
                    key: const ValueKey('usage_summary_refresh_btn'),
                    tooltip: strings.usageSummaryRefresh,
                    visualDensity: VisualDensity.compact,
                    onPressed: widget.isLoading ? null : widget.onRefresh,
                    icon: widget.isLoading
                        ? SizedBox(
                            width: 16,
                            height: 16,
                            child: CircularProgressIndicator(
                              strokeWidth: 2,
                              color: colorScheme.primary,
                            ),
                          )
                        : Icon(
                            Icons.refresh_rounded,
                            size: 20,
                            color: colorScheme.onSurfaceVariant,
                          ),
                  ),
                IconButton(
                  key: const ValueKey('usage_summary_collapse_btn'),
                  visualDensity: VisualDensity.compact,
                  onPressed: () {
                    setState(() => _isExpanded = !_isExpanded);
                  },
                  icon: Icon(
                    _isExpanded
                        ? Icons.expand_less_rounded
                        : Icons.expand_more_rounded,
                    color: colorScheme.onSurfaceVariant,
                  ),
                ),
              ],
            ),

            if (_isExpanded) ...[
              const SizedBox(height: 12),

              // Period selector (Today / 7 Days / 30 Days)
              SegmentedButton<UsageSummaryPeriod>(
                key: const ValueKey('usage_summary_period_selector'),
                showSelectedIcon: false,
                style: ButtonStyle(
                  visualDensity: VisualDensity.compact,
                  tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                ),
                segments: [
                  ButtonSegment<UsageSummaryPeriod>(
                    value: UsageSummaryPeriod.today,
                    label: Text(
                      strings.usagePeriodToday,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                    ),
                  ),
                  ButtonSegment<UsageSummaryPeriod>(
                    value: UsageSummaryPeriod.week,
                    label: Text(
                      strings.usagePeriod7Days,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                    ),
                  ),
                  ButtonSegment<UsageSummaryPeriod>(
                    value: UsageSummaryPeriod.month,
                    label: Text(
                      strings.usagePeriod30Days,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                    ),
                  ),
                ],
                selected: {_period},
                onSelectionChanged: (selection) {
                  if (selection.isNotEmpty) {
                    setState(() => _period = selection.first);
                  }
                },
              ),
              const SizedBox(height: 14),

              if (widget.isLoading && summary == null)
                Padding(
                  padding: const EdgeInsets.symmetric(vertical: 18),
                  child: Center(
                    child: CircularProgressIndicator(
                      strokeWidth: 2.5,
                      color: colorScheme.primary,
                    ),
                  ),
                )
              else if (summary == null || payload!.days.isEmpty)
                Container(
                  key: const ValueKey('usage_summary_empty_state'),
                  padding: const EdgeInsets.all(14),
                  decoration: BoxDecoration(
                    color: colorScheme.surfaceContainerHighest
                        .withValues(alpha: 0.5),
                    borderRadius: BorderRadius.circular(12),
                  ),
                  child: Row(
                    children: [
                      Icon(
                        Icons.hourglass_empty_rounded,
                        size: 20,
                        color: colorScheme.onSurfaceVariant,
                      ),
                      const SizedBox(width: 10),
                      Expanded(
                        child: Text(
                          strings.usageNoData,
                          style: textTheme.bodySmall?.copyWith(
                            color: colorScheme.onSurfaceVariant,
                          ),
                        ),
                      ),
                    ],
                  ),
                )
              else if (summary.isCollectingBaseline)
                Container(
                  key: const ValueKey('usage_summary_baseline_notice'),
                  padding: const EdgeInsets.all(14),
                  decoration: BoxDecoration(
                    color: colorScheme.tertiaryContainer.withValues(alpha: 0.5),
                    borderRadius: BorderRadius.circular(12),
                    border: Border.all(
                      color: colorScheme.tertiary.withValues(alpha: 0.35),
                    ),
                  ),
                  child: Row(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Icon(
                        Icons.auto_graph_rounded,
                        size: 20,
                        color: colorScheme.onTertiaryContainer,
                      ),
                      const SizedBox(width: 10),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              strings.usageBaselineTitle,
                              style: textTheme.labelLarge?.copyWith(
                                color: colorScheme.onTertiaryContainer,
                                fontWeight: FontWeight.bold,
                              ),
                            ),
                            const SizedBox(height: 2),
                            Text(
                              strings.usageBaselineBody,
                              style: textTheme.bodySmall?.copyWith(
                                color: colorScheme.onTertiaryContainer,
                              ),
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                )
              else ...[
                // Headline KPI row
                _buildKpiRow(context, summary, strings),
                if (summary.bullets.isNotEmpty) ...[
                  const SizedBox(height: 12),
                  ...summary.bullets.map(
                    (bullet) => _buildInsightBullet(context, bullet),
                  ),
                ],
                const SizedBox(height: 8),
                // Deep-link footer actions
                Wrap(
                  spacing: 8,
                  runSpacing: 4,
                  children: [
                    if (widget.onNavigateToCategories != null)
                      TextButton.icon(
                        key: const ValueKey('usage_summary_link_categories'),
                        style: TextButton.styleFrom(
                          visualDensity: VisualDensity.compact,
                          padding: const EdgeInsets.symmetric(horizontal: 8),
                        ),
                        onPressed: widget.onNavigateToCategories,
                        icon: const Icon(Icons.tune_rounded, size: 16),
                        label: Text(strings.usageSummaryViewCategories),
                      ),
                    if (widget.onNavigateToHistory != null)
                      TextButton.icon(
                        key: const ValueKey('usage_summary_link_history'),
                        style: TextButton.styleFrom(
                          visualDensity: VisualDensity.compact,
                          padding: const EdgeInsets.symmetric(horizontal: 8),
                        ),
                        onPressed: widget.onNavigateToHistory,
                        icon: const Icon(Icons.history_rounded, size: 16),
                        label: Text(strings.usageSummaryViewHistory),
                      ),
                  ],
                ),
              ],
            ],
          ],
        ),
      ),
    );
  }

  Widget _buildKpiRow(
    BuildContext context,
    UsageSummaryResult summary,
    AppStrings strings,
  ) {
    final colorScheme = Theme.of(context).colorScheme;
    final textTheme = Theme.of(context).textTheme;
    final durationLabel =
        UsageSummaryEngine.formatDuration(summary.totalMinutes, strings);

    Widget? deltaChip;
    if (summary.deltaPercent != null) {
      final pctRounded = summary.deltaPercent!.abs().round();
      final isUp = summary.deltaPercent! > 0.5;
      final isDown = summary.deltaPercent! < -0.5;
      final String label;
      final Color bg;
      final Color fg;
      if (isUp) {
        label = strings.usageSummaryDeltaUp(
          '$pctRounded',
          strings.usagePeriod7Days,
        );
        bg = colorScheme.errorContainer;
        fg = colorScheme.onErrorContainer;
      } else if (isDown) {
        label = strings.usageSummaryDeltaDown(
          '$pctRounded',
          strings.usagePeriod7Days,
        );
        bg = colorScheme.primaryContainer;
        fg = colorScheme.onPrimaryContainer;
      } else {
        label = strings.usageSummaryDeltaFlat;
        bg = colorScheme.surfaceContainerHighest;
        fg = colorScheme.onSurfaceVariant;
      }
      deltaChip = Container(
        key: const ValueKey('usage_summary_delta_chip'),
        padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
        decoration: BoxDecoration(
          color: bg,
          borderRadius: BorderRadius.circular(8),
        ),
        child: Text(
          label,
          style: textTheme.labelSmall?.copyWith(
            color: fg,
            fontWeight: FontWeight.w700,
          ),
        ),
      );
    }

    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
      decoration: BoxDecoration(
        color: colorScheme.surfaceContainerHighest.withValues(alpha: 0.45),
        borderRadius: BorderRadius.circular(12),
      ),
      child: Wrap(
        spacing: 10,
        runSpacing: 6,
        alignment: WrapAlignment.spaceBetween,
        crossAxisAlignment: WrapCrossAlignment.center,
        children: [
          Text(
            strings.usageSummaryTotalScreenTime(durationLabel),
            key: const ValueKey('usage_summary_total_label'),
            style: textTheme.titleMedium?.copyWith(
              color: colorScheme.onSurface,
              fontWeight: FontWeight.bold,
            ),
          ),
          ?deltaChip,
          if (summary.totalBlockedAttempts > 0)
            Container(
              key: const ValueKey('usage_summary_blocked_chip'),
              padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
              decoration: BoxDecoration(
                color: colorScheme.errorContainer.withValues(alpha: 0.7),
                borderRadius: BorderRadius.circular(8),
              ),
              child: Text(
                strings.usageSummaryBlockedAttempts(
                  summary.totalBlockedAttempts,
                ),
                style: textTheme.labelSmall?.copyWith(
                  color: colorScheme.onErrorContainer,
                  fontWeight: FontWeight.w600,
                ),
              ),
            ),
        ],
      ),
    );
  }

  Widget _buildInsightBullet(
    BuildContext context,
    UsageInsightBullet bullet,
  ) {
    final colorScheme = Theme.of(context).colorScheme;
    final textTheme = Theme.of(context).textTheme;
    final accent = _accentForSeverity(context, bullet.severity);
    final callback = bullet.target == UsageInsightTarget.categories
        ? widget.onNavigateToCategories
        : widget.onNavigateToHistory;

    return Padding(
      padding: const EdgeInsets.only(bottom: 6),
      child: Material(
        color: colorScheme.surface.withValues(alpha: 0.65),
        borderRadius: BorderRadius.circular(10),
        child: InkWell(
          key: ValueKey('usage_insight_${bullet.id}'),
          borderRadius: BorderRadius.circular(10),
          onTap: callback,
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
            child: Row(
              children: [
                Icon(
                  _iconForBullet(bullet.icon),
                  size: 16,
                  color: accent,
                ),
                const SizedBox(width: 8),
                Expanded(
                  child: Text(
                    bullet.text,
                    style: textTheme.bodySmall?.copyWith(
                      color: colorScheme.onSurface,
                      fontWeight: FontWeight.w500,
                    ),
                  ),
                ),
                if (callback != null)
                  Icon(
                    Icons.chevron_right_rounded,
                    size: 16,
                    color: colorScheme.onSurfaceVariant,
                  ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
