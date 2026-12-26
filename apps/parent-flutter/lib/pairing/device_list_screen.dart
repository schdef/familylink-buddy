import 'dart:async';
import 'package:flutter/material.dart';
import 'package:provider/provider.dart';
import 'device_rediscovery_coordinator.dart';
import 'lan_discovery_service.dart';
import 'pairing_screen.dart';
import 'pairing_repository.dart';
import '../backup/backup_settings_screen.dart';
import '../backup/settings_backup_service.dart';
import '../health/protection_health_screen.dart';
import '../pause_mode/pause_mode_model.dart';
import '../pause_mode/pause_mode_repository.dart';
import '../pause_mode/pause_mode_sheet.dart';
import '../volume/battery_badge.dart';
import '../volume/volume_control_screen.dart';
import '../time_bank/time_bank_screen.dart';
import '../comms/chat_notification_service.dart';
import '../comms/comms_screen.dart';
import '../screenshot/screenshot_screen.dart';
import '../updater/updater_service.dart';
import '../widget/parent_widget_service.dart';
import '../l10n/app_strings.dart';

class DeviceListScreen extends StatefulWidget {
  final PairingRepository? repository;
  final DeviceRediscoveryCoordinator? rediscoveryCoordinator;
  final LanDiscoveryService? discoveryService;
  final bool? autoRediscover;

  const DeviceListScreen({
    super.key,
    this.repository,
    this.rediscoveryCoordinator,
    this.discoveryService,
    this.autoRediscover,
  });

  @override
  State<DeviceListScreen> createState() => _DeviceListScreenState();
}

class _DeviceListScreenState extends State<DeviceListScreen> {
  late final PairingRepository _repository;
  late final DeviceRediscoveryCoordinator _coordinator;
  List<PairedDevice> _devices = [];
  bool _isLoading = true;
  final Map<String, bool?> _deviceOnlineState = {};
  final Map<String, bool> _deviceSearchingState = {};
  final Map<String, int> _deviceUnreadChatCounts = {};
  final Map<String, String> _deviceHealthStatus = {};
  final Map<String, int> _deviceHealthIssueCounts = {};
  final Map<String, int> _deviceHealthCriticalCounts = {};
  final Map<String, PauseModeState> _devicePauseStates = {};
  final Map<String, int?> _deviceBatteryLevels = {};
  final Map<String, bool> _deviceChargingStates = {};
  PauseModeRepository? _fallbackPauseRepo;
  bool _isPauseActionRunning = false;
  StreamSubscription<String>? _openChatSub;
  StreamSubscription<({String deviceId, String screen})>? _openScreenSub;
  bool _handledPendingNotification = false;
  bool _isOpeningChat = false;
  bool _isOpeningScreen = false;
  bool _triggeredDailyBackup = false;

  @override
  void initState() {
    super.initState();
    _repository = widget.repository ?? PairingRepository();
    _coordinator = widget.rediscoveryCoordinator ??
        (widget.discoveryService != null
            ? DeviceRediscoveryCoordinator(
                discoveryService: widget.discoveryService,
                pairingRepository: _repository,
              )
            : DeviceRediscoveryCoordinator.instance);
    unawaited(ChatNotificationService.instance.initialize());
    _openChatSub = ChatNotificationService.instance.onOpenChatDeviceStream
        .listen(_openChatForDeviceId);
    _openScreenSub = ChatNotificationService.instance.onOpenScreenStream
        .listen((target) => _openScreenForTarget(target.deviceId, target.screen));
    _loadDevices();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted) return;
      UpdaterService.checkForUpdates(context);
      if (!_triggeredDailyBackup) {
        _triggeredDailyBackup = true;
        try {
          unawaited(
            Provider.of<SettingsBackupService>(context, listen: false)
                .maybeRunDailyBackup(),
          );
        } catch (_) {}
      }
    });
  }

  @override
  void dispose() {
    _openChatSub?.cancel();
    _openScreenSub?.cancel();
    _fallbackPauseRepo?.dispose();
    super.dispose();
  }

  PauseModeRepository _resolvePauseRepo(
    BuildContext context, {
    bool listen = true,
  }) {
    try {
      return Provider.of<PauseModeRepository>(context, listen: listen);
    } catch (_) {
      _fallbackPauseRepo ??= PauseModeRepository();
      return _fallbackPauseRepo!;
    }
  }

  PauseModeState _effectivePauseState(
    PairedDevice device,
    PauseModeRepository pauseRepo,
  ) {
    final repoState = pauseRepo.stateForDevice(device.token);
    if (repoState != null) return repoState;
    return _devicePauseStates[device.id] ?? PauseModeState.inactive;
  }

  String _resolvePauseDisplayLabel(PauseModeState state, AppStrings strings) {
    if (state.label.isNotEmpty) return state.label;
    if (state.preset == PauseModeState.presetDinner) {
      return strings.pausePresetDinner;
    }
    if (state.preset == PauseModeState.presetHomework) {
      return strings.pausePresetHomework;
    }
    return '';
  }

  Future<void> _executeHouseholdPause({
    required List<PairedDevice> devices,
    required int durationMinutes,
    required String preset,
    required String label,
    required bool allowLearningApps,
    required bool stopAudio,
  }) async {
    if (_isPauseActionRunning || devices.isEmpty) return;
    final pauseRepo = _resolvePauseRepo(context, listen: false);
    setState(() => _isPauseActionRunning = true);
    try {
      final result = await pauseRepo.activatePause(
        devices: devices,
        durationMinutes: durationMinutes,
        preset: preset,
        label: label,
        allowLearningApps: allowLearningApps,
        stopAudio: stopAudio,
      );
      if (!mounted) return;
      for (final outcome in result.outcomes) {
        if (outcome.success && outcome.state != null) {
          _devicePauseStates[outcome.device.id] = outcome.state!;
        }
      }
      setState(() {});
      _showPauseFeedbackSnackBar(result, isResume: false);
    } finally {
      if (mounted) {
        setState(() => _isPauseActionRunning = false);
      }
    }
  }

  Future<void> _executeHouseholdResume(List<PairedDevice> devices) async {
    if (_isPauseActionRunning || devices.isEmpty) return;
    final pauseRepo = _resolvePauseRepo(context, listen: false);
    setState(() => _isPauseActionRunning = true);
    try {
      final result = await pauseRepo.resumeDevices(devices: devices);
      if (!mounted) return;
      for (final outcome in result.outcomes) {
        if (outcome.success) {
          _devicePauseStates[outcome.device.id] = PauseModeState.inactive;
        }
      }
      setState(() {});
      _showPauseFeedbackSnackBar(result, isResume: true);
    } finally {
      if (mounted) {
        setState(() => _isPauseActionRunning = false);
      }
    }
  }

  Future<void> _openCustomHouseholdPauseSheet() async {
    if (_devices.isEmpty) return;
    final selection = await showPauseModeSheet(
      context: context,
      allDevices: _devices,
      currentDevice: _devices.first,
      initialScopeAll: _devices.length > 1,
    );
    if (!mounted || selection == null) return;
    await _executeHouseholdPause(
      devices: selection.targetDevices,
      durationMinutes: selection.durationMinutes,
      preset: selection.preset,
      label: selection.label,
      allowLearningApps: selection.allowLearningApps,
      stopAudio: selection.stopAudio,
    );
  }

  void _showPauseFeedbackSnackBar(
    HouseholdPauseResult result, {
    required bool isResume,
  }) {
    final strings = context.strings;
    final colorScheme = Theme.of(context).colorScheme;
    final String message;
    final Color bgColor;
    final Color fgColor;

    if (result.allSucceeded) {
      message = isResume
          ? strings.resumeResultAllSuccess(
              result.successCount,
              result.totalCount,
            )
          : strings.pauseResultAllSuccess(
              result.successCount,
              result.totalCount,
            );
      bgColor = colorScheme.primaryContainer;
      fgColor = colorScheme.onPrimaryContainer;
    } else if (result.anySucceeded) {
      message = isResume
          ? strings.resumeResultPartial(
              result.successCount,
              result.totalCount,
              result.failureCount,
            )
          : strings.pauseResultPartial(
              result.successCount,
              result.totalCount,
              result.failureCount,
            );
      bgColor = colorScheme.tertiaryContainer;
      fgColor = colorScheme.onTertiaryContainer;
    } else {
      message = isResume
          ? strings.resumeResultAllFailed
          : strings.pauseResultAllFailed(result.totalCount);
      bgColor = colorScheme.errorContainer;
      fgColor = colorScheme.onErrorContainer;
    }

    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(message, style: TextStyle(color: fgColor)),
        backgroundColor: bgColor,
      ),
    );
  }

  void _openChatForDeviceId(String deviceId) {
    if (!mounted || _devices.isEmpty) return;
    if (ModalRoute.of(context)?.isCurrent != true) return;
    if (_isOpeningChat) return;
    if (ChatNotificationService.instance.activeChatDeviceId == deviceId) return;
    final match = _devices.cast<PairedDevice?>().firstWhere(
          (d) => d?.id == deviceId || d?.token == deviceId,
          orElse: () => null,
        );
    if (match == null) return;
    _isOpeningChat = true;
    Navigator.of(context)
        .push(
      MaterialPageRoute(
        builder: (_) => CommsScreen(
          device: match,
          localIpAddress: match.localIpAddress,
        ),
      ),
    )
        .then((_) {
      if (!mounted) return;
      setState(() {
        _deviceUnreadChatCounts[match.id] = 0;
      });
      _loadDevices();
    }).whenComplete(() {
      _isOpeningChat = false;
    });
  }

  void _openScreenForTarget(String deviceId, String screen) {
    if (!mounted || _devices.isEmpty) return;
    if (ModalRoute.of(context)?.isCurrent != true) return;
    if (_isOpeningScreen) return;
    if (screen != 'screenshot') return;

    final match = deviceId.isNotEmpty
        ? _devices.cast<PairedDevice?>().firstWhere(
              (d) => d?.id == deviceId || d?.token == deviceId,
              orElse: () => _devices.first,
            )
        : _devices.first;
    if (match == null) return;

    _isOpeningScreen = true;
    Navigator.of(context)
        .push(
      MaterialPageRoute(
        builder: (_) => ScreenshotScreen(
          device: match,
          localIpAddress: match.localIpAddress,
        ),
      ),
    )
        .whenComplete(() {
      _isOpeningScreen = false;
    });
  }

  bool get _shouldAutoRediscover =>
      widget.autoRediscover ??
      (widget.repository == null ||
          widget.rediscoveryCoordinator != null ||
          widget.discoveryService != null);

  Future<void> _loadDevices() async {
    setState(() => _isLoading = true);
    final devices = await _repository.loadPairedDevices();
    if (mounted) {
      setState(() {
        _devices = devices;
        _isLoading = false;
      });
      unawaited(ChatNotificationService.instance.syncMonitoredDevices(devices));
      unawaited(ParentWidgetService.instance.syncPairedDevices(devices));
      if (devices.isNotEmpty) {
        unawaited(ChatNotificationService.instance.requestNotificationPermission());
      }

      for (final device in devices) {
        final ip = (device.localIpAddress != null && device.localIpAddress!.isNotEmpty)
            ? device.localIpAddress
            : (device.fcmToken == 'emulator' ? '10.0.2.2' : null);
        if (ip != null && ip.isNotEmpty) {
          _deviceOnlineState[device.id] = null; // checking
          _deviceSearchingState[device.id] = false;
          _repository
              .verifyDeviceConnectivity(ip, device.port, device.token,
                  timeout: const Duration(seconds: 2))
              .then((isOnline) {
            if (!mounted) return;
            if (isOnline) {
              final unread = _repository.getCachedUnreadChatCount(ip, device.port);
              final health = _repository.getCachedHealthSummary(ip, device.port);
              final pauseSummary =
                  _repository.getCachedPauseSummary(ip, device.port);
              final batteryInfo =
                  _repository.getCachedBatteryInfo(ip, device.port);
              final cachedStatus = _repository.getCachedStatus(ip, device.port);
              if (cachedStatus != null) {
                _resolvePauseRepo(context, listen: false)
                    .syncFromStatusMap(device.token, cachedStatus);
              }
              setState(() {
                _deviceOnlineState[device.id] = true;
                _deviceSearchingState[device.id] = false;
                _deviceUnreadChatCounts[device.id] = unread;
                _deviceHealthStatus[device.id] = health.status;
                _deviceHealthIssueCounts[device.id] = health.issueCount;
                _deviceHealthCriticalCounts[device.id] = health.criticalCount;
                _devicePauseStates[device.id] = pauseSummary;
                _deviceBatteryLevels[device.id] = batteryInfo.batteryLevel;
                _deviceChargingStates[device.id] = batteryInfo.isCharging;
              });
            } else if (_shouldAutoRediscover) {
              _triggerRediscovery(device);
            } else {
              setState(() {
                _deviceOnlineState[device.id] = false;
                _deviceSearchingState[device.id] = false;
              });
            }
          });
        } else if (_shouldAutoRediscover) {
          _deviceOnlineState[device.id] = null;
          _triggerRediscovery(device);
        } else {
          _deviceOnlineState[device.id] = false;
        }
      }

      if (!_handledPendingNotification && devices.isNotEmpty) {
        _handledPendingNotification = true;
        unawaited(_checkPendingOpenChatNotification());
      }
    }
  }

  Future<void> _checkPendingOpenChatNotification() async {
    final pendingScreen =
        await ChatNotificationService.instance.consumePendingOpenScreen();
    if (mounted &&
        pendingScreen != null &&
        pendingScreen.screen == 'screenshot') {
      _openScreenForTarget(pendingScreen.deviceId, pendingScreen.screen);
      return;
    }
    final pendingDeviceId =
        await ChatNotificationService.instance.consumePendingOpenChatDeviceId();
    if (mounted && pendingDeviceId != null && pendingDeviceId.isNotEmpty) {
      _openChatForDeviceId(pendingDeviceId);
    }
  }

  Future<void> _triggerRediscovery(
    PairedDevice device, {
    bool force = false,
  }) async {
    if (!mounted) return;
    setState(() {
      _deviceSearchingState[device.id] = true;
      _deviceOnlineState[device.id] = null;
    });

    final newIp = await _coordinator.rediscoverDevice(
      deviceId: device.id,
      port: device.port,
      token: device.token,
      preferredIp: device.localIpAddress,
      force: force,
      pairingRepository: _repository,
      discoveryService: widget.discoveryService,
    );

    if (!mounted) return;
    final strings = context.strings;
    if (newIp != null && newIp.isNotEmpty) {
      await _repository.fetchDeviceStatus(
        newIp,
        device.port,
        device.token,
        timeout: const Duration(seconds: 2),
      );
      if (!mounted) return;
      final unread = _repository.getCachedUnreadChatCount(newIp, device.port);
      final health = _repository.getCachedHealthSummary(newIp, device.port);
      final pauseSummary = _repository.getCachedPauseSummary(newIp, device.port);
      final batteryInfo = _repository.getCachedBatteryInfo(newIp, device.port);
      final cachedStatus = _repository.getCachedStatus(newIp, device.port);
      if (cachedStatus != null) {
        _resolvePauseRepo(context, listen: false)
            .syncFromStatusMap(device.token, cachedStatus);
      }
      setState(() {
        _devices = _devices
            .map((d) => d.id == device.id
                ? d.copyWith(localIpAddress: newIp, lastSeen: DateTime.now())
                : d)
            .toList();
        _deviceSearchingState[device.id] = false;
        _deviceOnlineState[device.id] = true;
        _deviceUnreadChatCounts[device.id] = unread;
        _deviceHealthStatus[device.id] = health.status;
        _deviceHealthIssueCounts[device.id] = health.issueCount;
        _deviceHealthCriticalCounts[device.id] = health.criticalCount;
        _devicePauseStates[device.id] = pauseSummary;
        _deviceBatteryLevels[device.id] = batteryInfo.batteryLevel;
        _deviceChargingStates[device.id] = batteryInfo.isCharging;
      });
      if (force) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(strings.reconnectedAtIp(newIp)),
            backgroundColor: const Color(0xFF10B981),
          ),
        );
      }
    } else {
      setState(() {
        _deviceSearchingState[device.id] = false;
        _deviceOnlineState[device.id] = false;
      });
      if (force) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(strings.deviceNotFoundWifi),
            backgroundColor: const Color(0xFFEF4444),
          ),
        );
      }
    }
  }

  Future<void> _unpairDevice(PairedDevice device) async {
    final strings = context.strings;
    final confirm = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: const Color(0xFF1E293B),
        title: Text(strings.unpairDeviceTitle, style: const TextStyle(color: Colors.white)),
        content: Text(
          strings.unpairDeviceConfirm(device.name),
          style: const TextStyle(color: Color(0xFF94A3B8)),
        ),
        actions: [
          TextButton(
            child: Text(strings.cancel, style: const TextStyle(color: Colors.white)),
            onPressed: () => Navigator.of(ctx).pop(false),
          ),
          TextButton(
            child: Text(strings.unpair, style: const TextStyle(color: Color(0xFFEF4444))),
            onPressed: () => Navigator.of(ctx).pop(true),
          ),
        ],
      ),
    );

    if (confirm == true) {
      await _repository.clearPairedDevice();
      await _loadDevices();
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text(strings.deviceUnpaired(device.name))),
        );
      }
    }
  }

  void _showAppSettings() {
    showDialog(
      context: context,
      builder: (ctx) => StatefulBuilder(
        builder: (dialogCtx, setDialogState) {
          final strings = AppStrings.of(dialogCtx);
          final currentCode = AppStrings.manualLocale?.languageCode;

          return AlertDialog(
            backgroundColor: const Color(0xFF1E293B),
            title: Row(
              children: [
                const Icon(Icons.settings, color: Color(0xFF6366F1)),
                const SizedBox(width: 8),
                Text(strings.appSettingsTitle, style: const TextStyle(color: Colors.white)),
              ],
            ),
            content: SingleChildScrollView(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    strings.appEdition,
                    style: const TextStyle(color: Colors.white, fontWeight: FontWeight.bold),
                  ),
                  const SizedBox(height: 8),
                  Text(
                    strings.appVersion(UpdaterService.currentVersion),
                    key: const ValueKey('device_list_app_version'),
                    style: const TextStyle(color: Color(0xFF94A3B8)),
                  ),
                  const SizedBox(height: 4),
                  Text(strings.appArchitecture, style: const TextStyle(color: Color(0xFF10B981))),
                  const SizedBox(height: 4),
                  Text(strings.appCloudNotice, style: const TextStyle(color: Color(0xFF94A3B8))),
                  const SizedBox(height: 12),
                  ElevatedButton.icon(
                    key: const ValueKey('btn_dialog_check_updates'),
                    style: ElevatedButton.styleFrom(
                      backgroundColor: const Color(0xFF6366F1),
                      foregroundColor: Colors.white,
                      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(8)),
                    ),
                    icon: const Icon(Icons.system_update_rounded, size: 16),
                    label: Text(strings.checkForUpdates),
                    onPressed: () {
                      Navigator.of(dialogCtx).pop();
                      UpdaterService.showUpdateDialog(context);
                    },
                  ),
                  const SizedBox(height: 8),
                  OutlinedButton.icon(
                    key: const ValueKey('btn_open_backup_settings'),
                    style: OutlinedButton.styleFrom(
                      foregroundColor: Theme.of(dialogCtx).colorScheme.onSurface,
                      side: BorderSide(
                        color: Theme.of(dialogCtx)
                            .colorScheme
                            .primary
                            .withValues(alpha: 0.6),
                      ),
                      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(8)),
                    ),
                    icon: const Icon(Icons.backup_rounded, size: 16),
                    label: Text(strings.backupSettingsButton),
                    onPressed: () {
                      Navigator.of(dialogCtx).pop();
                      Navigator.of(context).push(
                        MaterialPageRoute(
                          builder: (_) => const BackupSettingsScreen(),
                        ),
                      ).then((_) => _loadDevices());
                    },
                  ),
                  const SizedBox(height: 16),
                  const Divider(color: Color(0xFF334155)),
                  const SizedBox(height: 8),
                  Text(
                    strings.language,
                    style: const TextStyle(color: Colors.white, fontWeight: FontWeight.bold, fontSize: 14),
                  ),
                  const SizedBox(height: 8),
                  Container(
                    padding: const EdgeInsets.symmetric(horizontal: 12),
                    decoration: BoxDecoration(
                      color: const Color(0xFF0F172A),
                      borderRadius: BorderRadius.circular(10),
                      border: Border.all(color: const Color(0xFF334155)),
                    ),
                    child: DropdownButtonHideUnderline(
                      child: DropdownButton<String?>(
                        value: currentCode,
                        dropdownColor: const Color(0xFF1E293B),
                        isExpanded: true,
                        items: [
                          DropdownMenuItem<String?>(
                            value: null,
                            child: Text(strings.systemDefault, style: const TextStyle(color: Colors.white)),
                          ),
                          DropdownMenuItem<String?>(
                            value: 'en',
                            child: Text(strings.english, style: const TextStyle(color: Colors.white)),
                          ),
                          DropdownMenuItem<String?>(
                            value: 'de',
                            child: Text(strings.german, style: const TextStyle(color: Colors.white)),
                          ),
                        ],
                        onChanged: (newCode) async {
                          await AppStrings.setSavedLocale(newCode);
                          setDialogState(() {});
                          if (mounted) setState(() {});
                        },
                      ),
                    ),
                  ),
                ],
              ),
            ),
            actions: [
              TextButton(
                child: Text(strings.close, style: const TextStyle(color: Color(0xFF6366F1))),
                onPressed: () => Navigator.of(ctx).pop(),
              ),
            ],
          );
        },
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final strings = context.strings;
    final pauseRepo = _resolvePauseRepo(context, listen: true);

    return Scaffold(
      backgroundColor: const Color(0xFF0F172A),
      appBar: AppBar(
        title: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Flexible(
              child: Text(
                strings.myChildren,
                overflow: TextOverflow.ellipsis,
              ),
            ),
            const SizedBox(width: 8),
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
              decoration: BoxDecoration(
                color: const Color(0xFF10B981).withValues(alpha: 0.2),
                borderRadius: BorderRadius.circular(6),
                border: Border.all(color: const Color(0xFF10B981).withValues(alpha: 0.5)),
              ),
              child: Text(
                strings.lanLocal,
                style: const TextStyle(
                  fontSize: 12,
                  fontWeight: FontWeight.bold,
                  color: Color(0xFF34D399),
                ),
              ),
            ),
          ],
        ),
        backgroundColor: const Color(0xFF1E293B),
        elevation: 0,
        actions: [
          IconButton(
            key: const ValueKey('btn_app_updates'),
            icon: const Icon(Icons.system_update_rounded, color: Color(0xFF94A3B8)),
            onPressed: () => UpdaterService.showUpdateDialog(context),
            tooltip: strings.updatesTitle,
          ),
          IconButton(
            icon: const Icon(Icons.refresh, color: Color(0xFF94A3B8)),
            onPressed: _loadDevices,
            tooltip: strings.refreshTooltip,
          ),
          IconButton(
            key: const ValueKey('btn_app_settings'),
            icon: const Icon(Icons.settings, color: Color(0xFF94A3B8)),
            onPressed: _showAppSettings,
            tooltip: strings.settingsTooltip,
          ),
        ],
      ),
      body: _isLoading
          ? const Center(child: CircularProgressIndicator(color: Color(0xFF6366F1)))
          : _devices.isEmpty
              ? Center(
                  child: Padding(
                    padding: const EdgeInsets.all(24.0),
                    child: Column(
                      mainAxisAlignment: MainAxisAlignment.center,
                      children: [
                        const Icon(Icons.people_outline, color: Color(0xFF475569), size: 80),
                        const SizedBox(height: 24),
                        Text(
                          strings.noChildrenPaired,
                          style: const TextStyle(color: Colors.white, fontSize: 20, fontWeight: FontWeight.bold),
                        ),
                        const SizedBox(height: 12),
                        Text(
                          strings.noChildrenPairedDesc,
                          textAlign: TextAlign.center,
                          style: const TextStyle(color: Color(0xFF94A3B8), fontSize: 15),
                        ),
                        const SizedBox(height: 32),
                        ElevatedButton.icon(
                          onPressed: () async {
                            await Navigator.of(context).push(
                              MaterialPageRoute(
                                builder: (_) => const PairingScreen(),
                              ),
                            );
                            _loadDevices();
                          },
                          icon: const Icon(Icons.add),
                          label: Text(strings.pairDevice),
                          style: ElevatedButton.styleFrom(
                            backgroundColor: const Color(0xFF6366F1),
                            foregroundColor: Colors.white,
                            padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 14),
                            shape: RoundedRectangleBorder(
                              borderRadius: BorderRadius.circular(12),
                            ),
                          ),
                        ),
                      ],
                    ),
                  ),
                )
              : ListView.builder(
                  padding: EdgeInsets.fromLTRB(
                    16,
                    16,
                    16,
                    88 + MediaQuery.paddingOf(context).bottom,
                  ),
                  itemCount: _devices.length + 1,
                  itemBuilder: (context, index) {
                    if (index == 0) {
                      return _buildHouseholdPauseCard(
                        context,
                        pauseRepo,
                        strings,
                      );
                    }
                    final device = _devices[index - 1];
                    final pauseState = _effectivePauseState(device, pauseRepo);
                    final isDevicePaused = pauseState.isCurrentlyActive();
                    return Card(
                      color: const Color(0xFF1E293B),
                      shape: RoundedRectangleBorder(
                        borderRadius: BorderRadius.circular(16),
                        side: BorderSide(color: const Color(0xFF334155).withValues(alpha: 0.5)),
                      ),
                      margin: const EdgeInsets.only(bottom: 16),
                      child: InkWell(
                        borderRadius: BorderRadius.circular(16),
                        onTap: () {
                          Navigator.of(context).push(
                            MaterialPageRoute(
                              builder: (_) => VolumeControlScreen(
                                device: device,
                              ),
                            ),
                          ).then((_) => _loadDevices());
                        },
                        child: Padding(
                          padding: const EdgeInsets.all(16.0),
                          child: Row(
                            children: [
                              Container(
                                width: 50,
                                height: 50,
                                decoration: BoxDecoration(
                                  color: const Color(0xFF6366F1).withValues(alpha: 0.15),
                                  shape: BoxShape.circle,
                                ),
                                child: const Icon(
                                  Icons.child_care,
                                  color: Color(0xFF6366F1),
                                  size: 28,
                                ),
                              ),
                              const SizedBox(width: 16),
                              Expanded(
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    Text(
                                      device.name,
                                      style: const TextStyle(
                                        color: Colors.white,
                                        fontSize: 18,
                                        fontWeight: FontWeight.bold,
                                      ),
                                    ),
                                    const SizedBox(height: 6),
                                    _buildDeviceStatus(device, strings),
                                    if (isDevicePaused) ...[
                                      const SizedBox(height: 6),
                                      _buildDevicePausedBadge(
                                        context,
                                        device,
                                        pauseState,
                                        strings,
                                      ),
                                    ],
                                    if ((_deviceHealthIssueCounts[device.id] ?? 0) > 0) ...[
                                      const SizedBox(height: 6),
                                      _buildDeviceHealthChip(device, strings),
                                    ],
                                    const SizedBox(height: 8),
                                    Wrap(
                                      spacing: 8,
                                      runSpacing: 8,
                                      children: [
                                        ElevatedButton.icon(
                                          style: ElevatedButton.styleFrom(
                                            backgroundColor: const Color(0xFF6366F1),
                                            foregroundColor: Colors.white,
                                            padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
                                            shape: RoundedRectangleBorder(
                                              borderRadius: BorderRadius.circular(8),
                                            ),
                                          ),
                                          icon: const Icon(Icons.timer, size: 14),
                                          label: Text(strings.timeBankButton, style: const TextStyle(fontSize: 11, fontWeight: FontWeight.bold)),
                                          onPressed: () {
                                            Navigator.of(context).push(
                                              MaterialPageRoute(
                                                builder: (_) => TimeBankScreen(
                                                  device: device,
                                                ),
                                              ),
                                            );
                                          },
                                        ),
                                        Stack(
                                          clipBehavior: Clip.none,
                                          children: [
                                            ElevatedButton.icon(
                                              key: ValueKey('btn_device_chat_${device.id}'),
                                              style: ElevatedButton.styleFrom(
                                                backgroundColor: const Color(0xFF818CF8),
                                                foregroundColor: Colors.white,
                                                padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
                                                shape: RoundedRectangleBorder(
                                                  borderRadius: BorderRadius.circular(8),
                                                ),
                                              ),
                                              icon: const Icon(Icons.chat_bubble_rounded, size: 14),
                                              label: Text(strings.commsButton, style: const TextStyle(fontSize: 11, fontWeight: FontWeight.bold)),
                                              onPressed: () {
                                                Navigator.of(context).push(
                                                  MaterialPageRoute(
                                                    builder: (_) => CommsScreen(
                                                      device: device,
                                                      localIpAddress: device.localIpAddress,
                                                    ),
                                                  ),
                                                ).then((_) {
                                                  if (!mounted) return;
                                                  setState(() {
                                                    _deviceUnreadChatCounts[device.id] = 0;
                                                  });
                                                  _loadDevices();
                                                });
                                              },
                                            ),
                                            if ((_deviceUnreadChatCounts[device.id] ?? 0) > 0)
                                              Positioned(
                                                top: -6,
                                                right: -6,
                                                child: Container(
                                                  key: ValueKey('device_chat_unread_badge_${device.id}'),
                                                  padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
                                                  decoration: BoxDecoration(
                                                    color: const Color(0xFFEF4444),
                                                    borderRadius: BorderRadius.circular(10),
                                                    border: Border.all(
                                                      color: const Color(0xFF1E293B),
                                                      width: 1.5,
                                                    ),
                                                  ),
                                                  child: Text(
                                                    (_deviceUnreadChatCounts[device.id] ?? 0) > 99
                                                        ? '99+'
                                                        : '${_deviceUnreadChatCounts[device.id]}',
                                                    style: const TextStyle(
                                                      color: Colors.white,
                                                      fontSize: 10,
                                                      fontWeight: FontWeight.bold,
                                                    ),
                                                  ),
                                                ),
                                              ),
                                          ],
                                        ),
                                        if (_deviceOnlineState[device.id] == false &&
                                            _deviceSearchingState[device.id] != true)
                                          OutlinedButton.icon(
                                            key: ValueKey('btn_reconnect_${device.id}'),
                                            style: OutlinedButton.styleFrom(
                                              foregroundColor: Theme.of(context).colorScheme.primary,
                                              side: BorderSide(
                                                color: Theme.of(context)
                                                    .colorScheme
                                                    .primary
                                                    .withValues(alpha: 0.7),
                                              ),
                                              padding: const EdgeInsets.symmetric(
                                                horizontal: 10,
                                                vertical: 6,
                                              ),
                                              shape: RoundedRectangleBorder(
                                                borderRadius: BorderRadius.circular(8),
                                              ),
                                            ),
                                            icon: const Icon(Icons.wifi_find, size: 14),
                                            label: Text(
                                              strings.reconnectDevice,
                                              style: const TextStyle(
                                                fontSize: 11,
                                                fontWeight: FontWeight.bold,
                                              ),
                                            ),
                                            onPressed: () => _triggerRediscovery(
                                              device,
                                              force: true,
                                            ),
                                          ),
                                      ],
                                    ),
                                  ],
                                ),
                              ),
                              IconButton(
                                constraints: const BoxConstraints(),
                                padding: EdgeInsets.zero,
                                icon: const Icon(Icons.delete_outline, color: Color(0xFFEF4444), size: 20),
                                tooltip: strings.unpairTooltip,
                                onPressed: () => _unpairDevice(device),
                              ),
                              const SizedBox(width: 8),
                              const Icon(
                                Icons.arrow_forward_ios,
                                color: Color(0xFF475569),
                                size: 14,
                              ),
                            ],
                          ),
                        ),
                      ),
                    );
                  },
                ),
      floatingActionButton: _devices.isEmpty
          ? null
          : FloatingActionButton.extended(
              onPressed: () async {
                await Navigator.of(context).push(
                  MaterialPageRoute(
                    builder: (_) => const PairingScreen(),
                  ),
                );
                _loadDevices();
              },
              icon: const Icon(Icons.add),
              label: Text(strings.addChild),
              backgroundColor: const Color(0xFF6366F1),
              foregroundColor: Colors.white,
            ),
    );
  }

  Widget _buildHouseholdPauseCard(
    BuildContext context,
    PauseModeRepository pauseRepo,
    AppStrings strings,
  ) {
    final colorScheme = Theme.of(context).colorScheme;
    final textTheme = Theme.of(context).textTheme;
    final pausedDevices = _devices
        .where((d) => _effectivePauseState(d, pauseRepo).isCurrentlyActive())
        .toList();
    final activeCount = pausedDevices.length;
    final hasActive = activeCount > 0;
    final isBusy = _isPauseActionRunning || pauseRepo.isBusy;

    return Card(
      key: const ValueKey('card_household_pause'),
      color: hasActive
          ? colorScheme.secondaryContainer.withValues(alpha: 0.35)
          : colorScheme.surface,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(16),
        side: BorderSide(
          color: hasActive
              ? colorScheme.primary.withValues(alpha: 0.6)
              : colorScheme.outlineVariant,
        ),
      ),
      margin: const EdgeInsets.only(bottom: 16),
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Row(
              children: [
                Container(
                  padding: const EdgeInsets.all(10),
                  decoration: BoxDecoration(
                    color: hasActive
                        ? colorScheme.primaryContainer
                        : colorScheme.surfaceContainerHighest,
                    shape: BoxShape.circle,
                  ),
                  child: Icon(
                    hasActive
                        ? Icons.pause_circle_filled_rounded
                        : Icons.family_restroom_rounded,
                    color: hasActive
                        ? colorScheme.onPrimaryContainer
                        : colorScheme.primary,
                    size: 22,
                  ),
                ),
                const SizedBox(width: 12),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(
                        children: [
                          Flexible(
                            child: Text(
                              strings.householdPauseTitle,
                              style: textTheme.titleMedium?.copyWith(
                                color: colorScheme.onSurface,
                                fontWeight: FontWeight.bold,
                              ),
                              overflow: TextOverflow.ellipsis,
                            ),
                          ),
                          if (hasActive) ...[
                            const SizedBox(width: 8),
                            Container(
                              key: const ValueKey(
                                'badge_household_pause_active_count',
                              ),
                              padding: const EdgeInsets.symmetric(
                                horizontal: 8,
                                vertical: 2,
                              ),
                              decoration: BoxDecoration(
                                color: colorScheme.primaryContainer,
                                borderRadius: BorderRadius.circular(10),
                              ),
                              child: Text(
                                strings.householdPauseActiveSummary(
                                  activeCount,
                                  _devices.length,
                                ),
                                style: textTheme.labelSmall?.copyWith(
                                  color: colorScheme.onPrimaryContainer,
                                  fontWeight: FontWeight.bold,
                                ),
                              ),
                            ),
                          ],
                        ],
                      ),
                      const SizedBox(height: 2),
                      Text(
                        strings.householdPauseSubtitle,
                        style: textTheme.bodySmall?.copyWith(
                          color: colorScheme.onSurfaceVariant,
                        ),
                      ),
                    ],
                  ),
                ),
                if (isBusy)
                  SizedBox(
                    width: 18,
                    height: 18,
                    child: CircularProgressIndicator(
                      strokeWidth: 2,
                      color: colorScheme.primary,
                    ),
                  ),
              ],
            ),
            const SizedBox(height: 12),
            Wrap(
              spacing: 8,
              runSpacing: 8,
              children: [
                FilledButton.tonalIcon(
                  key: const ValueKey('btn_household_pause_dinner'),
                  onPressed: isBusy
                      ? null
                      : () => _executeHouseholdPause(
                            devices: _devices,
                            durationMinutes: 30,
                            preset: PauseModeState.presetDinner,
                            label: strings.pausePresetDinner,
                            allowLearningApps: false,
                            stopAudio: true,
                          ),
                  icon: const Icon(Icons.restaurant_rounded, size: 16),
                  label: Text(strings.pausePresetDinnerChip),
                  style: FilledButton.styleFrom(
                    backgroundColor: colorScheme.primaryContainer,
                    foregroundColor: colorScheme.onPrimaryContainer,
                    padding: const EdgeInsets.symmetric(
                      horizontal: 12,
                      vertical: 8,
                    ),
                    shape: RoundedRectangleBorder(
                      borderRadius: BorderRadius.circular(10),
                    ),
                  ),
                ),
                FilledButton.tonalIcon(
                  key: const ValueKey('btn_household_pause_homework'),
                  onPressed: isBusy
                      ? null
                      : () => _executeHouseholdPause(
                            devices: _devices,
                            durationMinutes: 60,
                            preset: PauseModeState.presetHomework,
                            label: strings.pausePresetHomework,
                            allowLearningApps: true,
                            stopAudio: true,
                          ),
                  icon: const Icon(Icons.menu_book_rounded, size: 16),
                  label: Text(strings.pausePresetHomeworkChip),
                  style: FilledButton.styleFrom(
                    backgroundColor: colorScheme.secondaryContainer,
                    foregroundColor: colorScheme.onSecondaryContainer,
                    padding: const EdgeInsets.symmetric(
                      horizontal: 12,
                      vertical: 8,
                    ),
                    shape: RoundedRectangleBorder(
                      borderRadius: BorderRadius.circular(10),
                    ),
                  ),
                ),
                OutlinedButton.icon(
                  key: const ValueKey('btn_household_pause_custom'),
                  onPressed: isBusy ? null : _openCustomHouseholdPauseSheet,
                  icon: const Icon(Icons.tune_rounded, size: 16),
                  label: Text(strings.pausePresetCustom),
                  style: OutlinedButton.styleFrom(
                    foregroundColor: colorScheme.onSurface,
                    side: BorderSide(color: colorScheme.outlineVariant),
                    padding: const EdgeInsets.symmetric(
                      horizontal: 12,
                      vertical: 8,
                    ),
                    shape: RoundedRectangleBorder(
                      borderRadius: BorderRadius.circular(10),
                    ),
                  ),
                ),
                if (hasActive)
                  FilledButton.icon(
                    key: const ValueKey('btn_household_resume_all'),
                    onPressed: isBusy
                        ? null
                        : () => _executeHouseholdResume(pausedDevices),
                    icon: const Icon(Icons.play_arrow_rounded, size: 18),
                    label: Text(strings.pauseResumeAllButton),
                    style: FilledButton.styleFrom(
                      backgroundColor: colorScheme.tertiaryContainer,
                      foregroundColor: colorScheme.onTertiaryContainer,
                      padding: const EdgeInsets.symmetric(
                        horizontal: 12,
                        vertical: 8,
                      ),
                      shape: RoundedRectangleBorder(
                        borderRadius: BorderRadius.circular(10),
                      ),
                    ),
                  ),
              ],
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildDevicePausedBadge(
    BuildContext context,
    PairedDevice device,
    PauseModeState pauseState,
    AppStrings strings,
  ) {
    final colorScheme = Theme.of(context).colorScheme;
    final textTheme = Theme.of(context).textTheme;
    final displayLabel = _resolvePauseDisplayLabel(pauseState, strings);
    final minutes = pauseState.computedRemainingMinutes();

    return Container(
      key: ValueKey('badge_device_paused_${device.id}'),
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
      decoration: BoxDecoration(
        color: colorScheme.primaryContainer,
        borderRadius: BorderRadius.circular(8),
        border: Border.all(
          color: colorScheme.primary.withValues(alpha: 0.5),
        ),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(
            pauseState.allowLearningApps
                ? Icons.menu_book_rounded
                : Icons.pause_circle_filled_rounded,
            size: 14,
            color: colorScheme.onPrimaryContainer,
          ),
          const SizedBox(width: 5),
          Flexible(
            child: Text(
              strings.pauseBadgeLabel(displayLabel, minutes),
              style: textTheme.labelSmall?.copyWith(
                color: colorScheme.onPrimaryContainer,
                fontWeight: FontWeight.w700,
              ),
              overflow: TextOverflow.ellipsis,
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildDeviceHealthChip(PairedDevice device, AppStrings strings) {
    final issueCount = _deviceHealthIssueCounts[device.id] ?? 0;
    final criticalCount = _deviceHealthCriticalCounts[device.id] ?? 0;
    final status = _deviceHealthStatus[device.id] ?? 'warning';
    final isCritical = status == 'critical' || criticalCount > 0;
    final accent = isCritical
        ? const Color(0xFFEF4444)
        : const Color(0xFFF59E0B);
    final label = isCritical
        ? strings.healthCriticalBadge(
            criticalCount > 0 ? criticalCount : issueCount,
          )
        : strings.healthIssuesSummary(issueCount);

    return InkWell(
      key: ValueKey('badge_device_health_${device.id}'),
      borderRadius: BorderRadius.circular(8),
      onTap: () {
        Navigator.of(context).push(
          MaterialPageRoute(
            builder: (_) => ProtectionHealthScreen(
              device: device,
              localIpAddress: device.localIpAddress,
            ),
          ),
        ).then((_) => _loadDevices());
      },
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
        decoration: BoxDecoration(
          color: accent.withValues(alpha: 0.16),
          borderRadius: BorderRadius.circular(8),
          border: Border.all(color: accent.withValues(alpha: 0.5)),
        ),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(
              isCritical ? Icons.gpp_bad_rounded : Icons.gpp_maybe_rounded,
              size: 14,
              color: accent,
            ),
            const SizedBox(width: 5),
            Text(
              '${strings.protectionHealthTitle}: $label',
              style: TextStyle(
                color: accent,
                fontSize: 11,
                fontWeight: FontWeight.w700,
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildDeviceStatus(PairedDevice device, AppStrings strings) {
    final ip = (device.localIpAddress != null && device.localIpAddress!.isNotEmpty)
        ? device.localIpAddress
        : (device.fcmToken == 'emulator' ? '10.0.2.2' : null);
    final isOnline = _deviceOnlineState[device.id];
    final isSearching = _deviceSearchingState[device.id] == true;

    final String ipLabel;
    if (ip != null && ip.isNotEmpty) {
      ipLabel = (device.fcmToken == 'emulator' && (device.localIpAddress == null || device.localIpAddress!.isEmpty))
          ? 'Emulator (10.0.2.2)'
          : 'LAN ($ip)';
    } else {
      ipLabel = strings.localLan;
    }

    final Color statusColor;
    final String statusText;
    final Widget dotWidget;

    if (isSearching) {
      statusColor = const Color(0xFFF59E0B);
      statusText = strings.searchingWifi;
      dotWidget = const SizedBox(
        width: 8,
        height: 8,
        child: CircularProgressIndicator(
          strokeWidth: 1.5,
          color: Color(0xFFF59E0B),
        ),
      );
    } else if (isOnline == true) {
      statusColor = const Color(0xFF10B981);
      statusText = '${strings.online} • $ipLabel';
      dotWidget = Container(
        width: 8,
        height: 8,
        decoration: const BoxDecoration(
          color: Color(0xFF10B981),
          shape: BoxShape.circle,
        ),
      );
    } else if (isOnline == false) {
      statusColor = const Color(0xFFEF4444);
      statusText = '${strings.offline} • $ipLabel';
      dotWidget = Container(
        width: 8,
        height: 8,
        decoration: const BoxDecoration(
          color: Color(0xFFEF4444),
          shape: BoxShape.circle,
        ),
      );
    } else {
      // isOnline == null (Checking)
      statusColor = const Color(0xFFF59E0B);
      statusText = '${strings.checking} • $ipLabel';
      dotWidget = const SizedBox(
        width: 8,
        height: 8,
        child: CircularProgressIndicator(
          strokeWidth: 1.5,
          color: Color(0xFFF59E0B),
        ),
      );
    }

    return Row(
      children: [
        dotWidget,
        const SizedBox(width: 6),
        Expanded(
          child: Text(
            statusText,
            style: TextStyle(
              color: statusColor,
              fontSize: 13,
            ),
            overflow: TextOverflow.ellipsis,
          ),
        ),
        if (isOnline == true && _deviceBatteryLevels[device.id] != null) ...[
          const SizedBox(width: 8),
          BatteryBadge(
            key: ValueKey('device_battery_badge_${device.id}'),
            batteryLevel: _deviceBatteryLevels[device.id],
            isCharging: _deviceChargingStates[device.id] ?? false,
            compact: true,
          ),
        ],
      ],
    );
  }
}
