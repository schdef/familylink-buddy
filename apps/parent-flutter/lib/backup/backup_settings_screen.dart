import 'dart:async';
import 'package:flutter/material.dart';
import 'package:provider/provider.dart';
import '../l10n/app_strings.dart';
import 'settings_backup_service.dart';

class BackupSettingsScreen extends StatefulWidget {
  final SettingsBackupService? service;

  const BackupSettingsScreen({
    super.key,
    this.service,
  });

  @override
  State<BackupSettingsScreen> createState() => _BackupSettingsScreenState();
}

class _BackupSettingsScreenState extends State<BackupSettingsScreen> {
  SettingsBackupService? _ownedService;
  SettingsBackupService? _activeService;
  bool _actionBusy = false;

  SettingsBackupService _resolveService(BuildContext context) {
    if (widget.service != null) return widget.service!;
    try {
      return Provider.of<SettingsBackupService>(context, listen: false);
    } catch (_) {
      _ownedService ??= SettingsBackupService();
      return _ownedService!;
    }
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    if (_activeService == null) {
      _activeService = _resolveService(context);
      if (!_activeService!.isLoaded) {
        unawaited(_activeService!.loadPreferences());
      }
    }
  }

  @override
  void dispose() {
    _ownedService?.dispose();
    super.dispose();
  }

  String _formatDateTime(DateTime dt) {
    final local = dt.toLocal();
    final y = local.year.toString().padLeft(4, '0');
    final m = local.month.toString().padLeft(2, '0');
    final d = local.day.toString().padLeft(2, '0');
    final hh = local.hour.toString().padLeft(2, '0');
    final mm = local.minute.toString().padLeft(2, '0');
    return '$y-$m-$d $hh:$mm';
  }

  Future<void> _handlePickFolder(SettingsBackupService service) async {
    final strings = context.strings;
    try {
      final folder = await service.pickBackupFolder();
      if (!mounted || folder == null) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(strings.backupFolderUpdated(folder)),
          backgroundColor: const Color(0xFF10B981),
        ),
      );
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(strings.backupFailedToast(e.toString())),
          backgroundColor: Theme.of(context).colorScheme.error,
        ),
      );
    }
  }

  Future<void> _handleResetFolder(SettingsBackupService service) async {
    final strings = context.strings;
    await service.clearBackupFolder();
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(content: Text(strings.backupFolderReset)),
    );
  }

  Future<void> _handleBackupNow(SettingsBackupService service) async {
    final strings = context.strings;
    final result = await service.runBackupNow();
    if (!mounted) return;
    if (result.success) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(strings.backupSuccessToast(result.fileName)),
          backgroundColor: const Color(0xFF10B981),
        ),
      );
    } else {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            strings.backupFailedToast(result.error ?? strings.unknown),
          ),
          backgroundColor: Theme.of(context).colorScheme.error,
        ),
      );
    }
  }

  Future<void> _handleExportCopy(SettingsBackupService service) async {
    final strings = context.strings;
    setState(() => _actionBusy = true);
    try {
      final exported = await service.exportBackupCopy();
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            exported
                ? strings.backupExportSuccess
                : strings.backupExportCancelled,
          ),
          backgroundColor: exported ? const Color(0xFF10B981) : null,
        ),
      );
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(strings.backupExportFailed(e.toString())),
          backgroundColor: Theme.of(context).colorScheme.error,
        ),
      );
    } finally {
      if (mounted) {
        setState(() => _actionBusy = false);
      }
    }
  }

  Future<void> _handleRestoreFromBackup(SettingsBackupService service) async {
    final strings = context.strings;
    setState(() => _actionBusy = true);
    PickedBackupFile? picked;
    try {
      picked = await service.pickBackupForRestore();
    } on FormatException {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(strings.backupRestoreInvalidFile),
            backgroundColor: Theme.of(context).colorScheme.error,
          ),
        );
      }
      if (mounted) setState(() => _actionBusy = false);
      return;
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(strings.backupRestoreFailed(e.toString())),
            backgroundColor: Theme.of(context).colorScheme.error,
          ),
        );
      }
      if (mounted) setState(() => _actionBusy = false);
      return;
    } finally {
      if (mounted) setState(() => _actionBusy = false);
    }

    if (!mounted || picked == null) return;

    final confirmed = await showDialog<bool>(
      context: context,
      builder: (dialogCtx) {
        final dialogStrings = AppStrings.of(dialogCtx);
        final colorScheme = Theme.of(dialogCtx).colorScheme;
        final textTheme = Theme.of(dialogCtx).textTheme;
        final preview = picked!.preview;
        return AlertDialog(
          title: Row(
            children: [
              Icon(Icons.restore_rounded, color: colorScheme.primary),
              const SizedBox(width: 8),
              Expanded(child: Text(dialogStrings.backupRestoreDialogTitle)),
            ],
          ),
          content: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                dialogStrings.backupRestoreDialogDesc,
                style: textTheme.bodyMedium?.copyWith(
                  color: colorScheme.onSurfaceVariant,
                ),
              ),
              const SizedBox(height: 14),
              Container(
                width: double.infinity,
                padding: const EdgeInsets.all(12),
                decoration: BoxDecoration(
                  color: colorScheme.surfaceContainerHighest
                      .withValues(alpha: 0.45),
                  borderRadius: BorderRadius.circular(12),
                  border: Border.all(
                    color: colorScheme.outlineVariant.withValues(alpha: 0.5),
                  ),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      dialogStrings.backupPreviewFile(picked.fileName),
                      style: textTheme.bodySmall?.copyWith(
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                    const SizedBox(height: 4),
                    Text(
                      dialogStrings.backupPreviewCreatedAt(
                        _formatDateTime(preview.createdAt),
                      ),
                      style: textTheme.bodySmall,
                    ),
                    const SizedBox(height: 4),
                    Text(
                      dialogStrings.backupPreviewAppVersion(preview.appVersion),
                      style: textTheme.bodySmall,
                    ),
                    const SizedBox(height: 4),
                    Text(
                      dialogStrings.backupPreviewDevices(preview.deviceCount),
                      style: textTheme.bodySmall?.copyWith(
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                    if (preview.deviceNames.isNotEmpty) ...[
                      const SizedBox(height: 2),
                      Text(
                        preview.deviceNames.join(', '),
                        style: textTheme.bodySmall?.copyWith(
                          color: colorScheme.onSurfaceVariant,
                        ),
                      ),
                    ],
                    const SizedBox(height: 4),
                    Text(
                      dialogStrings.backupPreviewCategories(
                        preview.categoryCount,
                      ),
                      style: textTheme.bodySmall,
                    ),
                  ],
                ),
              ),
            ],
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.of(dialogCtx).pop(false),
              child: Text(dialogStrings.cancel),
            ),
            FilledButton(
              key: const ValueKey('btn_confirm_restore'),
              onPressed: () => Navigator.of(dialogCtx).pop(true),
              child: Text(dialogStrings.backupRestoreConfirmButton),
            ),
          ],
        );
      },
    );

    if (confirmed != true || !mounted) return;

    setState(() => _actionBusy = true);
    try {
      final result = await service.restoreFromBackupJson(picked.rawJson);
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            strings.backupRestoreSuccess(
              result.restoredDeviceCount,
              result.syncedOnlineCount,
            ),
          ),
          backgroundColor: const Color(0xFF10B981),
        ),
      );
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(strings.backupRestoreFailed(e.toString())),
          backgroundColor: Theme.of(context).colorScheme.error,
        ),
      );
    } finally {
      if (mounted) setState(() => _actionBusy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final strings = context.strings;
    final theme = Theme.of(context);
    final colorScheme = theme.colorScheme;
    final service = _activeService ?? _resolveService(context);
    final bottomInset = MediaQuery.paddingOf(context).bottom;

    return Scaffold(
      appBar: AppBar(
        title: Text(strings.backupSettingsTitle),
      ),
      body: AnimatedBuilder(
        animation: service,
        builder: (context, _) {
          final isBusy = service.isBusy || _actionBusy;
          final lastDt = service.lastBackupDateTime;
          final folderDisplay = service.hasCustomFolder
              ? (service.folderLabel.isNotEmpty
                  ? service.folderLabel
                  : service.folderUri)
              : strings.backupDefaultFolderName;

          return SingleChildScrollView(
            padding: EdgeInsets.fromLTRB(16, 16, 16, 20 + bottomInset),
            child: Center(
              child: ConstrainedBox(
                constraints: const BoxConstraints(maxWidth: 720),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    // 1. Status Card
                    Card(
                      key: const ValueKey('backup_status_card'),
                      color: colorScheme.surface,
                      shape: RoundedRectangleBorder(
                        borderRadius: BorderRadius.circular(16),
                        side: BorderSide(
                          color: colorScheme.outlineVariant
                              .withValues(alpha: 0.5),
                        ),
                      ),
                      child: Padding(
                        padding: const EdgeInsets.all(16),
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Row(
                              children: [
                                Container(
                                  padding: const EdgeInsets.all(10),
                                  decoration: BoxDecoration(
                                    color: (lastDt != null
                                            ? const Color(0xFF10B981)
                                            : colorScheme.primary)
                                        .withValues(alpha: 0.16),
                                    shape: BoxShape.circle,
                                  ),
                                  child: Icon(
                                    lastDt != null
                                        ? Icons.cloud_done_outlined
                                        : Icons.backup_outlined,
                                    color: lastDt != null
                                        ? const Color(0xFF10B981)
                                        : colorScheme.primary,
                                    size: 24,
                                  ),
                                ),
                                const SizedBox(width: 12),
                                Expanded(
                                  child: Column(
                                    crossAxisAlignment:
                                        CrossAxisAlignment.start,
                                    children: [
                                      Text(
                                        strings.backupStatusTitle,
                                        style: theme.textTheme.titleMedium
                                            ?.copyWith(
                                          fontWeight: FontWeight.bold,
                                        ),
                                      ),
                                      const SizedBox(height: 2),
                                      Text(
                                        lastDt != null
                                            ? strings.backupLastRunLabel(
                                                _formatDateTime(lastDt),
                                              )
                                            : strings.backupNeverRun,
                                        style: theme.textTheme.bodySmall
                                            ?.copyWith(
                                          color: colorScheme.onSurfaceVariant,
                                        ),
                                      ),
                                    ],
                                  ),
                                ),
                              ],
                            ),
                            if (service.lastBackupFileName.isNotEmpty) ...[
                              const SizedBox(height: 12),
                              Text(
                                strings.backupLastFileLabel(
                                  service.lastBackupFileName,
                                ),
                                style: theme.textTheme.bodySmall?.copyWith(
                                  color: colorScheme.onSurfaceVariant,
                                ),
                              ),
                            ],
                            const SizedBox(height: 6),
                            Text(
                              strings.backupFolderLocationLabel(folderDisplay),
                              style: theme.textTheme.bodySmall?.copyWith(
                                color: colorScheme.onSurfaceVariant,
                              ),
                            ),
                            if (service.lastError.isNotEmpty) ...[
                              const SizedBox(height: 10),
                              Container(
                                padding: const EdgeInsets.all(10),
                                decoration: BoxDecoration(
                                  color: colorScheme.errorContainer
                                      .withValues(alpha: 0.35),
                                  borderRadius: BorderRadius.circular(10),
                                  border: Border.all(
                                    color: colorScheme.error
                                        .withValues(alpha: 0.5),
                                  ),
                                ),
                                child: Text(
                                  strings.backupLastErrorLabel(
                                    service.lastError,
                                  ),
                                  style: theme.textTheme.bodySmall?.copyWith(
                                    color: colorScheme.error,
                                  ),
                                ),
                              ),
                            ],
                            const SizedBox(height: 14),
                            Container(
                              padding: const EdgeInsets.all(12),
                              decoration: BoxDecoration(
                                color:
                                    colorScheme.primary.withValues(alpha: 0.1),
                                borderRadius: BorderRadius.circular(12),
                                border: Border.all(
                                  color: colorScheme.primary
                                      .withValues(alpha: 0.3),
                                ),
                              ),
                              child: Row(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  Icon(
                                    Icons.verified_outlined,
                                    color: colorScheme.primary,
                                    size: 18,
                                  ),
                                  const SizedBox(width: 10),
                                  Expanded(
                                    child: Column(
                                      crossAxisAlignment:
                                          CrossAxisAlignment.start,
                                      children: [
                                        Text(
                                          strings.backupOsAutoBackupTitle,
                                          style: theme.textTheme.labelMedium
                                              ?.copyWith(
                                            fontWeight: FontWeight.bold,
                                            color: colorScheme.onSurface,
                                          ),
                                        ),
                                        const SizedBox(height: 3),
                                        Text(
                                          service.usesNativeStorage
                                              ? strings.backupOsAutoBackupDesc
                                              : '${strings.backupOsAutoBackupDesc}\n${strings.backupWebFallbackHint}',
                                          style: theme.textTheme.bodySmall
                                              ?.copyWith(
                                            color: colorScheme.onSurfaceVariant,
                                            height: 1.35,
                                          ),
                                        ),
                                      ],
                                    ),
                                  ),
                                ],
                              ),
                            ),
                          ],
                        ),
                      ),
                    ),
                    const SizedBox(height: 14),

                    // 2. Daily Automatic Backup Switch
                    Card(
                      color: colorScheme.surface,
                      shape: RoundedRectangleBorder(
                        borderRadius: BorderRadius.circular(16),
                        side: BorderSide(
                          color: colorScheme.outlineVariant
                              .withValues(alpha: 0.5),
                        ),
                      ),
                      clipBehavior: Clip.antiAlias,
                      child: SwitchListTile.adaptive(
                        key: const ValueKey('switch_auto_daily_backup'),
                        value: service.autoDailyEnabled,
                        secondary: Icon(
                          Icons.schedule_rounded,
                          color: colorScheme.primary,
                        ),
                        title: Text(
                          strings.backupAutoDailyTitle,
                          style: theme.textTheme.bodyMedium?.copyWith(
                            fontWeight: FontWeight.w600,
                          ),
                        ),
                        subtitle: Text(
                          strings.backupAutoDailySubtitle,
                          style: theme.textTheme.bodySmall?.copyWith(
                            color: colorScheme.onSurfaceVariant,
                          ),
                        ),
                        onChanged: isBusy
                            ? null
                            : (val) => service.setAutoDailyEnabled(val),
                      ),
                    ),
                    const SizedBox(height: 14),

                    // 3. Backup Folder Selector
                    Card(
                      color: colorScheme.surface,
                      shape: RoundedRectangleBorder(
                        borderRadius: BorderRadius.circular(16),
                        side: BorderSide(
                          color: colorScheme.outlineVariant
                              .withValues(alpha: 0.5),
                        ),
                      ),
                      child: Padding(
                        padding: const EdgeInsets.all(16),
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Row(
                              children: [
                                Icon(
                                  Icons.folder_outlined,
                                  color: colorScheme.primary,
                                ),
                                const SizedBox(width: 10),
                                Expanded(
                                  child: Column(
                                    crossAxisAlignment:
                                        CrossAxisAlignment.start,
                                    children: [
                                      Text(
                                        strings.backupFolderSectionTitle,
                                        style: theme.textTheme.bodyMedium
                                            ?.copyWith(
                                          fontWeight: FontWeight.w600,
                                        ),
                                      ),
                                      const SizedBox(height: 2),
                                      Text(
                                        folderDisplay,
                                        key: const ValueKey(
                                          'backup_folder_label_text',
                                        ),
                                        style: theme.textTheme.bodySmall
                                            ?.copyWith(
                                          color: colorScheme.onSurfaceVariant,
                                        ),
                                      ),
                                    ],
                                  ),
                                ),
                              ],
                            ),
                            const SizedBox(height: 12),
                            Wrap(
                              spacing: 8,
                              runSpacing: 8,
                              children: [
                                OutlinedButton.icon(
                                  key: const ValueKey('btn_pick_backup_folder'),
                                  onPressed:
                                      isBusy || !service.usesNativeStorage
                                          ? null
                                          : () => _handlePickFolder(service),
                                  icon: const Icon(
                                    Icons.create_new_folder_outlined,
                                    size: 18,
                                  ),
                                  label: Text(strings.backupPickFolderButton),
                                ),
                                if (service.hasCustomFolder)
                                  TextButton.icon(
                                    key: const ValueKey(
                                      'btn_reset_backup_folder',
                                    ),
                                    onPressed: isBusy
                                        ? null
                                        : () => _handleResetFolder(service),
                                    icon: const Icon(
                                      Icons.restart_alt_rounded,
                                      size: 18,
                                    ),
                                    label:
                                        Text(strings.backupResetFolderButton),
                                  ),
                              ],
                            ),
                          ],
                        ),
                      ),
                    ),
                    const SizedBox(height: 18),

                    // 4. Primary Action Buttons
                    FilledButton.icon(
                      key: const ValueKey('btn_backup_now'),
                      onPressed:
                          isBusy ? null : () => _handleBackupNow(service),
                      icon: isBusy
                          ? SizedBox(
                              width: 18,
                              height: 18,
                              child: CircularProgressIndicator(
                                strokeWidth: 2,
                                color: colorScheme.onPrimary,
                              ),
                            )
                          : const Icon(Icons.save_alt_rounded),
                      label: Text(
                        isBusy
                            ? strings.backupInProgress
                            : strings.backupNowButton,
                      ),
                      style: FilledButton.styleFrom(
                        padding: const EdgeInsets.symmetric(vertical: 14),
                        shape: RoundedRectangleBorder(
                          borderRadius: BorderRadius.circular(12),
                        ),
                      ),
                    ),
                    const SizedBox(height: 10),
                    OutlinedButton.icon(
                      key: const ValueKey('btn_export_backup'),
                      onPressed:
                          isBusy ? null : () => _handleExportCopy(service),
                      icon: const Icon(Icons.ios_share_rounded),
                      label: Text(strings.backupExportButton),
                      style: OutlinedButton.styleFrom(
                        padding: const EdgeInsets.symmetric(vertical: 14),
                        shape: RoundedRectangleBorder(
                          borderRadius: BorderRadius.circular(12),
                        ),
                      ),
                    ),
                    const SizedBox(height: 10),
                    OutlinedButton.icon(
                      key: const ValueKey('btn_restore_backup'),
                      onPressed: isBusy
                          ? null
                          : () => _handleRestoreFromBackup(service),
                      icon: const Icon(Icons.restore_rounded),
                      label: Text(strings.backupRestoreButton),
                      style: OutlinedButton.styleFrom(
                        padding: const EdgeInsets.symmetric(vertical: 14),
                        shape: RoundedRectangleBorder(
                          borderRadius: BorderRadius.circular(12),
                        ),
                      ),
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
}
