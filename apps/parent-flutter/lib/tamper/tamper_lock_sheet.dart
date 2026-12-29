import 'dart:math' as math;
import 'package:flutter/material.dart';
import 'package:provider/provider.dart';
import '../l10n/app_strings.dart';
import '../pairing/pairing_repository.dart';
import 'tamper_models.dart';
import 'tamper_repository.dart';

/// Opens the Material 3, edge-to-edge safe-area compliant Always-On Wi-Fi Lock &
/// Tamper Alerts configuration modal bottom sheet (#10).
Future<void> showTamperLockSheet({
  required BuildContext context,
  required PairedDevice device,
  TamperRepository? repository,
}) {
  final colorScheme = Theme.of(context).colorScheme;
  final resolvedRepo = repository ?? _tryReadRepo(context);
  return showModalBottomSheet<void>(
    context: context,
    isScrollControlled: true,
    useSafeArea: true,
    backgroundColor: colorScheme.surface,
    shape: const RoundedRectangleBorder(
      borderRadius: BorderRadius.vertical(top: Radius.circular(24)),
    ),
    builder: (ctx) {
      if (resolvedRepo != null) {
        return ChangeNotifierProvider<TamperRepository>.value(
          value: resolvedRepo,
          child: _TamperLockSheetBody(device: device),
        );
      }
      return _TamperLockSheetBody(device: device);
    },
  );
}

TamperRepository? _tryReadRepo(BuildContext context) {
  try {
    return Provider.of<TamperRepository>(context, listen: false);
  } catch (_) {
    return null;
  }
}

class _TamperLockSheetBody extends StatefulWidget {
  final PairedDevice device;

  const _TamperLockSheetBody({required this.device});

  @override
  State<_TamperLockSheetBody> createState() => _TamperLockSheetBodyState();
}

class _TamperLockSheetBodyState extends State<_TamperLockSheetBody> {
  TamperRepository? _localFallbackRepo;
  String? _syncError;

  TamperRepository _repo(BuildContext context, {bool listen = true}) {
    try {
      return Provider.of<TamperRepository>(context, listen: listen);
    } catch (_) {
      _localFallbackRepo ??= TamperRepository();
      return _localFallbackRepo!;
    }
  }

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted) return;
      final repo = _repo(context, listen: false);
      repo.loadCached(widget.device.token);
      repo.fetchPolicy(widget.device);
      repo.fetchEvents(widget.device);
    });
  }

  @override
  void dispose() {
    _localFallbackRepo?.dispose();
    super.dispose();
  }

  Future<void> _updatePolicy(
    TamperRepository repo,
    ConnectivityTamperPolicy next,
    AppStrings strings,
  ) async {
    setState(() => _syncError = null);
    final ok = await repo.savePolicy(widget.device, next);
    if (!mounted) return;
    if (!ok) {
      setState(() => _syncError = strings.tamperSyncError);
    }
  }

  Future<void> _acknowledgeAll(
    TamperRepository repo,
    AppStrings strings,
  ) async {
    setState(() => _syncError = null);
    final ok = await repo.acknowledgeEvents(widget.device);
    if (!mounted) return;
    if (!ok) {
      setState(() => _syncError = strings.tamperSyncError);
    }
  }

  String _formatEventTimestamp(int tsMillis) {
    if (tsMillis <= 0) return '--:--';
    final dt = DateTime.fromMillisecondsSinceEpoch(tsMillis);
    final day = dt.day.toString().padLeft(2, '0');
    final month = dt.month.toString().padLeft(2, '0');
    final hour = dt.hour.toString().padLeft(2, '0');
    final minute = dt.minute.toString().padLeft(2, '0');
    return '$day.$month. $hour:$minute';
  }

  @override
  Widget build(BuildContext context) {
    final strings = AppStrings.of(context);
    final theme = Theme.of(context);
    final colorScheme = theme.colorScheme;
    final repo = _repo(context);
    final token = widget.device.token;
    final policy = repo.policyFor(token);
    final events = repo.eventsFor(token);
    final unackCount = repo.unacknowledgedCountFor(token);
    final isSaving = repo.isSavingFor(token);
    final isLoading = repo.isLoadingFor(token);

    final mediaQuery = MediaQuery.of(context);
    final maxHeight = math.max(280.0, mediaQuery.size.height * 0.88);

    return Padding(
      padding: EdgeInsets.only(bottom: mediaQuery.viewInsets.bottom),
      child: SafeArea(
        top: false,
        child: ConstrainedBox(
          constraints: BoxConstraints(maxHeight: maxHeight),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              // Drag handle
              Center(
                child: Container(
                  width: 40,
                  height: 4,
                  margin: const EdgeInsets.only(top: 10, bottom: 8),
                  decoration: BoxDecoration(
                    color: colorScheme.outlineVariant,
                    borderRadius: BorderRadius.circular(2),
                  ),
                ),
              ),
              Padding(
                padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 4),
                child: Row(
                  children: [
                    Container(
                      padding: const EdgeInsets.all(10),
                      decoration: BoxDecoration(
                        color: colorScheme.primaryContainer,
                        shape: BoxShape.circle,
                      ),
                      child: Icon(
                        Icons.wifi_lock_rounded,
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
                            strings.tamperSheetTitle,
                            style: theme.textTheme.titleMedium?.copyWith(
                              color: colorScheme.onSurface,
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                          Text(
                            widget.device.name,
                            style: theme.textTheme.bodySmall?.copyWith(
                              color: colorScheme.onSurfaceVariant,
                            ),
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                          ),
                        ],
                      ),
                    ),
                    IconButton(
                      onPressed: () => Navigator.of(context).pop(),
                      icon: Icon(
                        Icons.close_rounded,
                        color: colorScheme.onSurfaceVariant,
                      ),
                    ),
                  ],
                ),
              ),
              const Divider(height: 16),
              Flexible(
                child: SingleChildScrollView(
                  padding: const EdgeInsets.fromLTRB(20, 4, 20, 12),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      if (_syncError != null) ...[
                        Container(
                          key: const ValueKey('tamper_sync_error_banner'),
                          margin: const EdgeInsets.only(bottom: 12),
                          padding: const EdgeInsets.all(12),
                          decoration: BoxDecoration(
                            color: colorScheme.errorContainer,
                            borderRadius: BorderRadius.circular(12),
                          ),
                          child: Row(
                            children: [
                              Icon(
                                Icons.error_outline_rounded,
                                color: colorScheme.onErrorContainer,
                                size: 20,
                              ),
                              const SizedBox(width: 10),
                              Expanded(
                                child: Text(
                                  _syncError!,
                                  style: theme.textTheme.bodySmall?.copyWith(
                                    color: colorScheme.onErrorContainer,
                                    fontWeight: FontWeight.w600,
                                  ),
                                ),
                              ),
                            ],
                          ),
                        ),
                      ],
                      // Always-On Wi-Fi Lock switch
                      Card(
                        elevation: 0,
                        color: colorScheme.surfaceContainerHighest,
                        shape: RoundedRectangleBorder(
                          borderRadius: BorderRadius.circular(14),
                        ),
                        child: SwitchListTile(
                          key: const ValueKey('tamper_wifi_lock_switch'),
                          title: Text(
                            strings.tamperWifiLockTitle,
                            style: theme.textTheme.bodyLarge?.copyWith(
                              color: colorScheme.onSurface,
                              fontWeight: FontWeight.w600,
                            ),
                          ),
                          subtitle: Text(
                            strings.tamperWifiLockSubtitle,
                            style: theme.textTheme.bodySmall?.copyWith(
                              color: colorScheme.onSurfaceVariant,
                            ),
                          ),
                          value: policy.wifiLockEnabled,
                          onChanged: isSaving
                              ? null
                              : (val) => _updatePolicy(
                                    repo,
                                    policy.copyWith(wifiLockEnabled: val),
                                    strings,
                                  ),
                        ),
                      ),
                      const SizedBox(height: 8),
                      // Auto-Recover Wi-Fi switch
                      Card(
                        elevation: 0,
                        color: colorScheme.surfaceContainerHighest,
                        shape: RoundedRectangleBorder(
                          borderRadius: BorderRadius.circular(14),
                        ),
                        child: SwitchListTile(
                          key: const ValueKey('tamper_auto_recover_switch'),
                          title: Text(
                            strings.tamperAutoRecoverTitle,
                            style: theme.textTheme.bodyLarge?.copyWith(
                              color: colorScheme.onSurface,
                              fontWeight: FontWeight.w600,
                            ),
                          ),
                          subtitle: Text(
                            strings.tamperAutoRecoverSubtitle,
                            style: theme.textTheme.bodySmall?.copyWith(
                              color: colorScheme.onSurfaceVariant,
                            ),
                          ),
                          value: policy.autoRecoverWifi,
                          onChanged: isSaving
                              ? null
                              : (val) => _updatePolicy(
                                    repo,
                                    policy.copyWith(autoRecoverWifi: val),
                                    strings,
                                  ),
                        ),
                      ),
                      const SizedBox(height: 10),
                      // Exemption info hint
                      Container(
                        padding: const EdgeInsets.all(12),
                        decoration: BoxDecoration(
                          color: colorScheme.secondaryContainer.withValues(alpha: 0.6),
                          borderRadius: BorderRadius.circular(12),
                        ),
                        child: Row(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Icon(
                              Icons.info_outline_rounded,
                              size: 18,
                              color: colorScheme.onSecondaryContainer,
                            ),
                            const SizedBox(width: 10),
                            Expanded(
                              child: Text(
                                strings.tamperExemptionHint,
                                style: theme.textTheme.bodySmall?.copyWith(
                                  color: colorScheme.onSecondaryContainer,
                                ),
                              ),
                            ),
                          ],
                        ),
                      ),
                      const SizedBox(height: 16),
                      Row(
                        children: [
                          Expanded(
                            child: Text(
                              strings.tamperEventsTitle,
                              style: theme.textTheme.titleSmall?.copyWith(
                                color: colorScheme.onSurface,
                                fontWeight: FontWeight.bold,
                              ),
                            ),
                          ),
                          if (unackCount > 0)
                            Container(
                              padding: const EdgeInsets.symmetric(
                                  horizontal: 8, vertical: 2),
                              decoration: BoxDecoration(
                                color: colorScheme.errorContainer,
                                borderRadius: BorderRadius.circular(10),
                              ),
                              child: Text(
                                '$unackCount',
                                style: theme.textTheme.labelSmall?.copyWith(
                                  color: colorScheme.onErrorContainer,
                                  fontWeight: FontWeight.bold,
                                ),
                              ),
                            ),
                        ],
                      ),
                      const SizedBox(height: 8),
                      if (isLoading && events.isEmpty)
                        const Padding(
                          padding: EdgeInsets.symmetric(vertical: 16),
                          child: Center(child: CircularProgressIndicator()),
                        )
                      else if (events.isEmpty)
                        Padding(
                          padding: const EdgeInsets.symmetric(vertical: 12),
                          child: Text(
                            strings.tamperNoEvents,
                            style: theme.textTheme.bodyMedium?.copyWith(
                              color: colorScheme.onSurfaceVariant,
                            ),
                          ),
                        )
                      else
                        ...events.map((event) => _buildEventTile(
                              context,
                              event,
                              strings,
                            )),
                    ],
                  ),
                ),
              ),
              if (unackCount > 0)
                Padding(
                  padding: const EdgeInsets.fromLTRB(20, 8, 20, 14),
                  child: FilledButton.icon(
                    key: const ValueKey('tamper_ack_all_btn'),
                    onPressed:
                        isSaving ? null : () => _acknowledgeAll(repo, strings),
                    icon: const Icon(Icons.done_all_rounded),
                    label: Text(strings.tamperAckAllButton),
                  ),
                )
              else
                const SizedBox(height: 8),
            ],
          ),
        ),
      ),
    );
  }

  Widget _buildEventTile(
    BuildContext context,
    ConnectivityTamperEvent event,
    AppStrings strings,
  ) {
    final theme = Theme.of(context);
    final colorScheme = theme.colorScheme;
    final label = event.isAirplaneMode
        ? strings.tamperEventAirplaneMode
        : strings.tamperEventWifiDisabled;
    final details = <String>[_formatEventTimestamp(event.timestampMillis)];
    if (event.offlineDurationSec > 0) {
      details.add(strings.tamperDurationSeconds(event.offlineDurationSec));
    }
    if (event.autoRecovered) {
      details.add(strings.tamperAutoRecoveredBadge);
    }

    return Container(
      margin: const EdgeInsets.only(bottom: 8),
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
      decoration: BoxDecoration(
        color: event.acknowledged
            ? colorScheme.surfaceContainerLow
            : colorScheme.errorContainer.withValues(alpha: 0.45),
        borderRadius: BorderRadius.circular(12),
        border: Border.all(
          color: event.acknowledged
              ? colorScheme.outlineVariant
              : colorScheme.error.withValues(alpha: 0.45),
        ),
      ),
      child: Row(
        children: [
          Icon(
            event.isAirplaneMode
                ? Icons.airplanemode_active_rounded
                : Icons.wifi_off_rounded,
            color: event.acknowledged
                ? colorScheme.onSurfaceVariant
                : colorScheme.error,
            size: 20,
          ),
          const SizedBox(width: 10),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  label,
                  style: theme.textTheme.bodyMedium?.copyWith(
                    color: colorScheme.onSurface,
                    fontWeight:
                        event.acknowledged ? FontWeight.normal : FontWeight.w600,
                  ),
                ),
                const SizedBox(height: 2),
                Text(
                  details.join(' · '),
                  style: theme.textTheme.bodySmall?.copyWith(
                    color: colorScheme.onSurfaceVariant,
                  ),
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }
}
