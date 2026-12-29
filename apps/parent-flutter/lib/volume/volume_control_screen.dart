import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:provider/provider.dart';
import '../pairing/pairing_repository.dart';
import '../pairing/pairing_screen.dart';
import '../pairing/device_rediscovery_coordinator.dart';
import '../pairing/lan_discovery_service.dart';
import '../pairing/device_list_screen.dart';
import '../bedtime/bedtime_schedule_screen.dart';
import '../screenshot/screenshot_repository.dart';
import '../screenshot/screenshot_screen.dart';
import '../app_limits/app_limits_screen.dart';
import '../time_bank/time_bank_screen.dart';
import '../comms/calls_screen.dart';
import '../comms/chat_notification_service.dart';
import '../comms/chats_screen.dart';
import '../comms/comms_screen.dart';
import '../alarm_clock/alarm_clock_repository.dart';
import '../alarm_clock/alarm_clock_screen.dart';
import '../backup/backup_settings_screen.dart';
import '../health/protection_health_screen.dart';
import '../pause_mode/pause_mode_model.dart';
import '../pause_mode/pause_mode_repository.dart';
import '../pause_mode/pause_mode_sheet.dart';
import '../tamper/tamper_lock_sheet.dart';
import '../tamper/tamper_repository.dart';
import '../usage_summary/usage_summary_card.dart';
import '../usage_summary/usage_telemetry_repository.dart';
import '../updater/p2p_updater_service.dart';
import '../updater/updater_service.dart';
import '../widget/parent_widget_service.dart';
import '../l10n/app_strings.dart';
import 'battery_badge.dart';
import 'volume_repository.dart';

class VolumeControlScreen extends StatefulWidget {
  final PairedDevice device;

  const VolumeControlScreen({
    super.key,
    required this.device,
  });

  @override
  State<VolumeControlScreen> createState() => _VolumeControlScreenState();
}

class _ScrollBehavior extends ScrollBehavior {
  @override
  Widget buildOverscrollIndicator(BuildContext context, Widget child, ScrollableDetails details) {
    return child;
  }
}

class _VolumeControlScreenState extends State<VolumeControlScreen> with SingleTickerProviderStateMixin {
  late VolumeRepository _volumeRepository;
  late AnimationController _animController;
  late Animation<double> _fadeAnimation;
  final Map<String, double> _localValues = {};
  final Map<String, DateTime> _lastSetTimes = {};
  bool _isRefreshing = false;
  Timer? _refreshTimeoutTimer;
  late PairedDevice _currentDevice;
  List<PairedDevice> _allDevices = [];
  StreamSubscription<String>? _openChatSub;
  StreamSubscription<({String deviceId, String screen})>? _openScreenSub;
  int _selectedTabIndex = 0;
  bool _otherVolumesExpanded = false;
  bool _bgNotificationsEnabled = true;
  bool _isOpeningChat = false;
  bool _isOpeningScreen = false;
  PauseModeRepository? _fallbackPauseRepo;
  TamperRepository? _fallbackTamperRepo;
  UsageTelemetryRepository? _fallbackUsageRepo;
  ScreenshotRepository? _fallbackScreenshotRepo;
  CachedWidgetScreenshot? _cachedGlanceScreenshot;
  bool _isGlanceCapturing = false;
  bool _isPauseActionRunning = false;

  @override
  void initState() {
    super.initState();
    _currentDevice = widget.device;
    _animController = AnimationController(
      vsync: this,
      duration: const Duration(milliseconds: 800),
    );
    _fadeAnimation = CurvedAnimation(
      parent: _animController,
      curve: Curves.easeOut,
    );
    _animController.forward();

    _volumeRepository = Provider.of<VolumeRepository>(context, listen: false);
    _volumeRepository.addListener(_onRepositoryUpdate);
    DeviceRediscoveryCoordinator.instance.addOnIpUpdatedListener(_onCoordinatorIpUpdated);
    _volumeRepository.initialize().then((_) {
      if (!mounted) return;
      _volumeRepository.subscribeToDevice(
        _currentDevice.fcmToken,
        ipAddress: _currentDevice.localIpAddress,
        deviceId: _currentDevice.id,
        deviceName: _currentDevice.name,
        pairingRepo: PairingRepository(),
        discoveryService: LanDiscoveryService(),
        rediscoveryCoordinator: DeviceRediscoveryCoordinator.instance,
      );
      _volumeRepository.requestVolumeReport(_currentDevice.fcmToken);
    });
    _loadAllDevices();
    _loadBackgroundMonitoringPreference();
    _loadGlanceCacheAndUsageTelemetry();

    unawaited(ChatNotificationService.instance.initialize());
    unawaited(ChatNotificationService.instance.requestNotificationPermission());
    _openChatSub = ChatNotificationService.instance.onOpenChatDeviceStream
        .listen(_openChatForDeviceId);
    _openScreenSub = ChatNotificationService.instance.onOpenScreenStream
        .listen((target) => _openScreenForTarget(target.deviceId, target.screen));
    WidgetsBinding.instance.addPostFrameCallback((_) async {
      final pendingScreen =
          await ChatNotificationService.instance.consumePendingOpenScreen();
      if (mounted &&
          pendingScreen != null &&
          pendingScreen.screen == 'screenshot') {
        await _openScreenForTarget(pendingScreen.deviceId, pendingScreen.screen);
        return;
      }
      final pendingDeviceId =
          await ChatNotificationService.instance.consumePendingOpenChatDeviceId();
      if (mounted && pendingDeviceId != null && pendingDeviceId.isNotEmpty) {
        await _openChatForDeviceId(pendingDeviceId);
      }
    });
  }

  Future<void> _loadBackgroundMonitoringPreference() async {
    final enabled =
        await ChatNotificationService.instance.isBackgroundMonitoringEnabled();
    if (mounted && _bgNotificationsEnabled != enabled) {
      setState(() {
        _bgNotificationsEnabled = enabled;
      });
    }
  }

  Future<void> _openChatForDeviceId(String deviceId) async {
    if (!mounted) return;
    if (ModalRoute.of(context)?.isCurrent != true) return;
    if (_isOpeningChat) return;
    if (ChatNotificationService.instance.activeChatDeviceId == deviceId) return;

    _isOpeningChat = true;
    try {
      PairedDevice? target;
      if (_currentDevice.id == deviceId || _currentDevice.token == deviceId) {
        target = _currentDevice;
      } else {
        target = _allDevices.cast<PairedDevice?>().firstWhere(
              (d) => d?.id == deviceId || d?.token == deviceId,
              orElse: () => null,
            );
        if (target == null) {
          final loaded = await PairingRepository().loadAllPairedDevices();
          if (!mounted) return;
          target = loaded.cast<PairedDevice?>().firstWhere(
                (d) => d?.id == deviceId || d?.token == deviceId,
                orElse: () => null,
              );
        }
      }

      target ??= _currentDevice;
      if (target.id != _currentDevice.id) {
        _switchDevice(target);
      }

      final effectiveIp = (_volumeRepository.localIpAddress != null &&
              _volumeRepository.localIpAddress!.isNotEmpty)
          ? _volumeRepository.localIpAddress
          : target.localIpAddress;

      if (!mounted) return;
      await Navigator.of(context)
          .push(
        MaterialPageRoute(
          builder: (_) => CommsScreen(
            device: target!,
            localIpAddress: effectiveIp,
          ),
        ),
      )
          .then((_) {
        if (!mounted) return;
        _volumeRepository.clearUnreadChatCount();
        unawaited(_volumeRepository.requestVolumeReport(_currentDevice.fcmToken));
      });
    } finally {
      _isOpeningChat = false;
    }
  }

  Future<void> _openScreenForTarget(String deviceId, String screen) async {
    if (!mounted) return;
    if (ModalRoute.of(context)?.isCurrent != true) return;
    if (_isOpeningScreen) return;
    if (screen != 'screenshot') return;

    _isOpeningScreen = true;
    try {
      PairedDevice? target;
      if (deviceId.isEmpty ||
          _currentDevice.id == deviceId ||
          _currentDevice.token == deviceId) {
        target = _currentDevice;
      } else {
        target = _allDevices.cast<PairedDevice?>().firstWhere(
              (d) => d?.id == deviceId || d?.token == deviceId,
              orElse: () => null,
            );
        if (target == null) {
          final loaded = await PairingRepository().loadAllPairedDevices();
          if (!mounted) return;
          target = loaded.cast<PairedDevice?>().firstWhere(
                (d) => d?.id == deviceId || d?.token == deviceId,
                orElse: () => null,
              );
        }
      }
      target ??= _currentDevice;
      if (target.id != _currentDevice.id) {
        _switchDevice(target);
      }
      final effectiveIp = (_volumeRepository.localIpAddress != null &&
              _volumeRepository.localIpAddress!.isNotEmpty)
          ? _volumeRepository.localIpAddress
          : target.localIpAddress;

      if (!mounted) return;
      await Navigator.of(context).push(
        MaterialPageRoute(
          builder: (_) => ScreenshotScreen(
            device: target!,
            localIpAddress: effectiveIp,
          ),
        ),
      );
    } finally {
      _isOpeningScreen = false;
    }
  }

  void _onCoordinatorIpUpdated(String deviceId, String newIp, int port) {
    if (!mounted || newIp.isEmpty) return;
    if (deviceId == _currentDevice.id || deviceId == _currentDevice.token) {
      if (_currentDevice.localIpAddress != newIp || _currentDevice.port != port) {
        setState(() {
          _currentDevice = _currentDevice.copyWith(localIpAddress: newIp, port: port);
          _allDevices = _allDevices
              .map((d) => (d.id == deviceId || d.token == deviceId)
                  ? d.copyWith(localIpAddress: newIp, port: port)
                  : d)
              .toList();
        });
      }
      if (_volumeRepository.localIpAddress != newIp) {
        _volumeRepository.localIpAddress = newIp;
      }
    }
  }

  Future<void> _loadAllDevices() async {
    final devices = await PairingRepository().loadAllPairedDevices();
    if (mounted) {
      setState(() {
        _allDevices = devices;
        final idx = devices.indexWhere((d) => d.id == _currentDevice.id);
        if (idx >= 0) {
          _currentDevice = devices[idx];
        }
      });
      final toSync = devices.isNotEmpty ? devices : [_currentDevice];
      unawaited(ChatNotificationService.instance.syncMonitoredDevices(toSync));
      unawaited(ParentWidgetService.instance.syncPairedDevices(toSync));
    }
  }

  void _switchDevice(PairedDevice newDevice) {
    if (newDevice.id == _currentDevice.id && newDevice.token == _currentDevice.token) return;
    setState(() {
      _currentDevice = newDevice;
      _localValues.clear();
      _lastSetTimes.clear();
    });
    _volumeRepository.subscribeToDevice(
      newDevice.fcmToken,
      ipAddress: newDevice.localIpAddress,
      deviceId: newDevice.id,
      deviceName: newDevice.name,
      pairingRepo: PairingRepository(),
      discoveryService: LanDiscoveryService(),
      rediscoveryCoordinator: DeviceRediscoveryCoordinator.instance,
    );
    _volumeRepository.requestVolumeReport(newDevice.fcmToken);
    PairingRepository().savePairedDevice(newDevice);
    _cachedGlanceScreenshot =
        ParentWidgetService.instance.getMemoryCachedScreenshot(newDevice.id);
    _loadGlanceCacheAndUsageTelemetry();
  }

  void _openAddKid() {
    Navigator.of(context).push(
      MaterialPageRoute(
        builder: (_) => const PairingScreen(),
      ),
    ).then((_) {
      _loadAllDevices();
    });
  }

  void _onRepositoryUpdate() {
    if (mounted) {
      final strings = context.strings;
      setState(() {
        final repoIp = _volumeRepository.localIpAddress;
        if (repoIp != null &&
            repoIp.isNotEmpty &&
            repoIp != _currentDevice.localIpAddress) {
          _currentDevice = _currentDevice.copyWith(localIpAddress: repoIp);
          _allDevices = _allDevices
              .map((d) => d.id == _currentDevice.id
                  ? d.copyWith(localIpAddress: repoIp)
                  : d)
              .toList();
        }

        // Check if we were refreshing and just received a fresh volume report timestamp
        if (_isRefreshing &&
            _volumeRepository.volumeState.timestamp != null &&
            _volumeRepository.volumeState.timestamp!.isAfter(DateTime.now().subtract(const Duration(seconds: 5)))) {
          _isRefreshing = false;
          _refreshTimeoutTimer?.cancel();
          ScaffoldMessenger.of(context).showSnackBar(
            SnackBar(
              content: Text(strings.statusUpdated),
              backgroundColor: const Color(0xFF10B981),
              duration: const Duration(seconds: 2),
            ),
          );
        }

        _localValues.removeWhere((streamName, localVal) {
          int repoVal = -1;
          if (streamName == 'MEDIA') repoVal = _volumeRepository.volumeState.mediaVolume;
          if (streamName == 'RINGTONE') repoVal = _volumeRepository.volumeState.ringtoneVolume;
          if (streamName == 'ALARM') repoVal = _volumeRepository.volumeState.alarmVolume;
          return repoVal >= 0 && repoVal == localVal.round();
        });
      });

      final volState = _volumeRepository.volumeState;
      final volTs = volState.timestamp;
      if (volTs != null) {
        final tamperRepo = _resolveTamperRepo(context, listen: false);
        final lastUpdated = tamperRepo.lastUpdatedAtFor(_currentDevice.token);
        if (lastUpdated == null || volTs.isAfter(lastUpdated)) {
          tamperRepo.ingestSummary(_currentDevice.token, volState.tamperSnapshot);
        }
      }
    }
  }

  @override
  void dispose() {
    _openChatSub?.cancel();
    _openScreenSub?.cancel();
    _refreshTimeoutTimer?.cancel();
    DeviceRediscoveryCoordinator.instance.removeOnIpUpdatedListener(_onCoordinatorIpUpdated);
    _volumeRepository.removeListener(_onRepositoryUpdate);
    _volumeRepository.stopPolling();
    _fallbackPauseRepo?.dispose();
    _fallbackTamperRepo?.dispose();
    _fallbackUsageRepo?.dispose();
    _fallbackScreenshotRepo?.dispose();
    _animController.dispose();
    super.dispose();
  }

  UsageTelemetryRepository? _resolveUsageRepo(
    BuildContext context, {
    bool listen = true,
  }) {
    try {
      return Provider.of<UsageTelemetryRepository>(context, listen: listen);
    } catch (_) {
      return _fallbackUsageRepo;
    }
  }

  ScreenshotRepository? _resolveScreenshotRepo(
    BuildContext context, {
    bool listen = true,
  }) {
    try {
      return Provider.of<ScreenshotRepository>(context, listen: listen);
    } catch (_) {
      return _fallbackScreenshotRepo;
    }
  }

  void _loadGlanceCacheAndUsageTelemetry({bool refreshTelemetry = false}) {
    final device = _currentDevice;
    final memCached =
        ParentWidgetService.instance.getMemoryCachedScreenshot(device.id);
    if (memCached != null && mounted) {
      setState(() => _cachedGlanceScreenshot = memCached);
    } else {
      unawaited(
        ParentWidgetService.instance
            .loadCachedScreenshot(device.id)
            .then((snap) {
          if (mounted &&
              snap != null &&
              _currentDevice.id == device.id) {
            setState(() => _cachedGlanceScreenshot = snap);
          }
        }),
      );
    }

    final usageRepo = _resolveUsageRepo(context, listen: false);
    if (usageRepo != null) {
      final ip = _effectiveIp(_volumeRepository);
      unawaited(
        usageRepo.fetchTelemetry(
          deviceId: device.id,
          childToken: device.fcmToken,
          localIpAddress: ip,
          port: device.port,
          days: 30,
          loadCacheFirst: !refreshTelemetry,
        ),
      );
    }
  }

  Uint8List? _decodeScreenshotBytes(String raw) {
    final trimmed = raw.trim();
    if (trimmed.isEmpty) return null;
    final commaIdx = trimmed.indexOf(',');
    final payload = (trimmed.startsWith('data:') && commaIdx >= 0)
        ? trimmed.substring(commaIdx + 1).trim()
        : trimmed;
    try {
      return base64Decode(payload);
    } catch (_) {
      return null;
    }
  }

  Future<void> _captureGlanceScreenshot(VolumeRepository repo) async {
    if (_isGlanceCapturing) return;
    final screenRepo = _resolveScreenshotRepo(context, listen: false) ??
        (_fallbackScreenshotRepo ??= ScreenshotRepository());
    final ip = _effectiveIp(repo);
    screenRepo.setDiscoveryDependencies(
      deviceId: _currentDevice.id,
      rediscoveryCoordinator: DeviceRediscoveryCoordinator.instance,
    );
    setState(() => _isGlanceCapturing = true);
    try {
      final item = await screenRepo.captureScreenshot(
        _currentDevice.fcmToken,
        localIpAddress: ip,
      );
      if (!mounted) return;
      if (item != null && item.base64Image.isNotEmpty) {
        final cached = await ParentWidgetService.instance
            .loadCachedScreenshot(_currentDevice.id);
        if (mounted && cached != null) {
          setState(() => _cachedGlanceScreenshot = cached);
        } else {
          final bytes = _decodeScreenshotBytes(item.base64Image);
          if (bytes != null && bytes.isNotEmpty && mounted) {
            setState(() {
              _cachedGlanceScreenshot = CachedWidgetScreenshot(
                deviceId: _currentDevice.id,
                imageBase64: item.base64Image,
                bytes: bytes,
                capturedAt: item.timestamp,
              );
            });
          }
        }
      } else {
        final strings = context.strings;
        final err = screenRepo.lastError;
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(
              err != null && err.isNotEmpty ? err : strings.glanceOffline,
            ),
            backgroundColor: Theme.of(context).colorScheme.error,
          ),
        );
      }
    } finally {
      if (mounted) {
        setState(() => _isGlanceCapturing = false);
      }
    }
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

  TamperRepository _resolveTamperRepo(
    BuildContext context, {
    bool listen = true,
  }) {
    try {
      return Provider.of<TamperRepository>(context, listen: listen);
    } catch (_) {
      _fallbackTamperRepo ??= TamperRepository();
      return _fallbackTamperRepo!;
    }
  }

  int _resolveUnacknowledgedTamperCount(
    VolumeRepository repo,
    TamperRepository tamperRepo,
  ) {
    final token = _currentDevice.token;
    final repoUpdatedAt = tamperRepo.lastUpdatedAtFor(token);
    final volState = repo.volumeState;
    if (repoUpdatedAt != null) {
      if (volState.timestamp == null || repoUpdatedAt.isAfter(volState.timestamp!)) {
        return tamperRepo.unacknowledgedCountFor(token);
      }
    }
    return volState.unacknowledgedTamperCount;
  }

  PauseModeState _resolveActivePauseState(
    VolumeRepository repo,
    PauseModeRepository pauseRepo,
  ) {
    final token = _currentDevice.token;
    final repoPause = pauseRepo.stateForDevice(token);
    final repoUpdatedAt = pauseRepo.lastUpdatedAtFor(token);
    final volState = repo.volumeState;
    final volPause = volState.pauseModeState;

    if (repoPause != null) {
      if (volState.timestamp == null ||
          (repoUpdatedAt != null && repoUpdatedAt.isAfter(volState.timestamp!))) {
        return repoPause;
      }
      if (repoUpdatedAt != null && !repoUpdatedAt.isAfter(volState.timestamp!)) {
        return volPause.isCurrentlyActive() ? volPause : PauseModeState.inactive;
      }
    }
    if (volPause.isCurrentlyActive()) {
      return volPause;
    }
    if (repoPause != null && repoPause.isCurrentlyActive()) {
      return repoPause;
    }
    return PauseModeState.inactive;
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

  PairedDevice _currentDeviceWithEffectiveIp(VolumeRepository repo) {
    final ip = _effectiveIp(repo);
    return (ip != null && ip.isNotEmpty)
        ? _currentDevice.copyWith(localIpAddress: ip)
        : _currentDevice;
  }

  Future<void> _executePauseAction({
    required VolumeRepository repo,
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
      _showPauseActionSnackBar(result, isResume: false);
      if (result.anySucceeded) {
        unawaited(repo.requestVolumeReport(_currentDevice.fcmToken));
      }
    } finally {
      if (mounted) {
        setState(() => _isPauseActionRunning = false);
      }
    }
  }

  Future<void> _executeResumeCurrentDevice(VolumeRepository repo) async {
    if (_isPauseActionRunning) return;
    final pauseRepo = _resolvePauseRepo(context, listen: false);
    final target = _currentDeviceWithEffectiveIp(repo);
    setState(() => _isPauseActionRunning = true);
    try {
      final result = await pauseRepo.resumeDevices(devices: [target]);
      if (!mounted) return;
      _showPauseActionSnackBar(result, isResume: true);
      if (result.anySucceeded) {
        unawaited(repo.requestVolumeReport(_currentDevice.fcmToken));
      }
    } finally {
      if (mounted) {
        setState(() => _isPauseActionRunning = false);
      }
    }
  }

  Future<void> _openPauseModeSheet(VolumeRepository repo) async {
    final current = _currentDeviceWithEffectiveIp(repo);
    final devices = _allDevices.isNotEmpty
        ? _allDevices
            .map((d) => d.id == current.id ? current : d)
            .toList()
        : <PairedDevice>[current];
    final selection = await showPauseModeSheet(
      context: context,
      allDevices: devices,
      currentDevice: current,
      initialScopeAll: false,
    );
    if (!mounted || selection == null) return;
    await _executePauseAction(
      repo: repo,
      devices: selection.targetDevices,
      durationMinutes: selection.durationMinutes,
      preset: selection.preset,
      label: selection.label,
      allowLearningApps: selection.allowLearningApps,
      stopAudio: selection.stopAudio,
    );
  }

  void _showPauseActionSnackBar(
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

  Future<void> _triggerRefresh() async {
    if (_isRefreshing) return;

    setState(() {
      _isRefreshing = true;
    });

    final strings = context.strings;
    _refreshTimeoutTimer?.cancel();
    _refreshTimeoutTimer = Timer(const Duration(seconds: 8), () {
      if (mounted && _isRefreshing) {
        setState(() {
          _isRefreshing = false;
        });
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(
              strings.updateErrorNoResponse,
              style: const TextStyle(color: Colors.white),
            ),
            backgroundColor: const Color(0xFFEF4444),
          ),
        );
      }
    });

    await _volumeRepository.requestVolumeReport(_currentDevice.fcmToken);
    _loadGlanceCacheAndUsageTelemetry(refreshTelemetry: true);
  }

  // Using static utility from VolumeRepository instead

  Future<void> _handleUnpair() async {
    final pairingRepo = PairingRepository();
    await pairingRepo.removePairedDevice(_currentDevice.id);
    final remaining = await pairingRepo.loadAllPairedDevices();
    if (remaining.isNotEmpty) {
      if (mounted) {
        _switchDevice(remaining.first);
        _loadAllDevices();
      }
    } else {
      if (mounted) {
        Navigator.of(context).pushAndRemoveUntil(
          MaterialPageRoute(builder: (_) => const DeviceListScreen()),
          (route) => false,
        );
      }
    }
  }

  Widget _buildActiveAudioCard(BuildContext context, VolumeRepository repo) {
    final strings = context.strings;
    return Container(
      key: const ValueKey('active_audio_card'),
      margin: const EdgeInsets.only(bottom: 20),
      padding: const EdgeInsets.all(16),
      decoration: BoxDecoration(
        gradient: LinearGradient(
          colors: [
            const Color(0xFF10B981).withValues(alpha: 0.15),
            const Color(0xFF1E293B).withValues(alpha: 0.8),
          ],
          begin: Alignment.topLeft,
          end: Alignment.bottomRight,
        ),
        borderRadius: BorderRadius.circular(16),
        border: Border.all(
          color: const Color(0xFF10B981).withValues(alpha: 0.5),
          width: 1.2,
        ),
        boxShadow: [
          BoxShadow(
            color: const Color(0xFF10B981).withValues(alpha: 0.1),
            blurRadius: 16,
            offset: const Offset(0, 4),
          ),
        ],
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              Container(
                padding: const EdgeInsets.all(10),
                decoration: BoxDecoration(
                  color: const Color(0xFF10B981).withValues(alpha: 0.2),
                  shape: BoxShape.circle,
                  border: Border.all(
                    color: const Color(0xFF10B981).withValues(alpha: 0.4),
                  ),
                ),
                child: const Icon(
                  Icons.graphic_eq,
                  color: Color(0xFF10B981),
                  size: 24,
                ),
              ),
              const SizedBox(width: 14),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      (repo.volumeState.mediaTitle != null && repo.volumeState.mediaTitle!.isNotEmpty)
                          ? repo.volumeState.mediaTitle!
                          : strings.audioPlayingSpotify,
                      style: const TextStyle(
                        color: Colors.white,
                        fontSize: 15,
                        fontWeight: FontWeight.bold,
                      ),
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                    ),
                    const SizedBox(height: 3),
                    Text(
                      (repo.volumeState.mediaArtist != null && repo.volumeState.mediaArtist!.isNotEmpty)
                          ? '${repo.volumeState.mediaArtist} • ${strings.activeMediaPlayback}'
                          : strings.activeMediaPlayback,
                      style: const TextStyle(
                        color: Color(0xFF94A3B8),
                        fontSize: 12,
                      ),
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                    ),
                  ],
                ),
              ),
            ],
          ),
          const SizedBox(height: 14),
          ElevatedButton.icon(
            key: const ValueKey('stop_audio_button'),
            onPressed: () async {
              HapticFeedback.mediumImpact();
              final success = await repo.stopAudioPlayback(childToken: _currentDevice.fcmToken);
              if (!context.mounted) return;
              if (success) {
                ScaffoldMessenger.of(context).showSnackBar(
                  SnackBar(
                    content: Text(strings.playbackStopped),
                    backgroundColor: const Color(0xFF10B981),
                    duration: const Duration(seconds: 2),
                  ),
                );
              } else {
                ScaffoldMessenger.of(context).showSnackBar(
                  SnackBar(
                    content: Text(strings.errorStoppingPlayback),
                    backgroundColor: const Color(0xFFEF4444),
                    duration: const Duration(seconds: 3),
                  ),
                );
              }
            },
            icon: const Icon(Icons.pause_circle_filled, size: 20),
            label: Text(strings.stopPlayback),
            style: ElevatedButton.styleFrom(
              backgroundColor: const Color(0xFFEF4444),
              foregroundColor: Colors.white,
              padding: const EdgeInsets.symmetric(vertical: 12, horizontal: 16),
              shape: RoundedRectangleBorder(
                borderRadius: BorderRadius.circular(12),
              ),
              elevation: 0,
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildVolumeSlider({
    required String title,
    required IconData icon,
    required int value,
    required int maxValue,
    required String streamName,
    required ValueChanged<double> onChanged,
  }) {
    final double? localVal = _localValues[streamName];
    final DateTime? lastSet = _lastSetTimes[streamName];
    final bool useLocal = localVal != null &&
        lastSet != null &&
        DateTime.now().difference(lastSet).inSeconds < 8;

    final double displayValue = useLocal ? localVal : (value >= 0 ? value.toDouble() : 0);
    return Container(
      margin: const EdgeInsets.only(bottom: 16),
      padding: const EdgeInsets.all(16),
      decoration: BoxDecoration(
        color: const Color(0xFF1E293B).withOpacity(0.6),
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: const Color(0xFF334155).withOpacity(0.5)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            mainAxisAlignment: MainAxisAlignment.spaceBetween,
            children: [
              Row(
                children: [
                  Icon(icon, color: const Color(0xFF6366F1), size: 20),
                  const SizedBox(width: 12),
                  Text(
                    title,
                    style: const TextStyle(
                      color: Colors.white,
                      fontSize: 15,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                ],
              ),
              Text(
                '${displayValue.round()}/$maxValue',
                style: const TextStyle(
                  color: Color(0xFF94A3B8),
                  fontSize: 14,
                  fontWeight: FontWeight.bold,
                ),
              ),
            ],
          ),
          const SizedBox(height: 12),
          SliderTheme(
            data: SliderTheme.of(context).copyWith(
              activeTrackColor: const Color(0xFF6366F1),
              inactiveTrackColor: const Color(0xFF334155),
              thumbColor: Colors.white,
              overlayColor: const Color(0xFF6366F1).withOpacity(0.2),
              trackHeight: 6,
              thumbShape: const RoundSliderThumbShape(enabledThumbRadius: 10),
            ),
            child: Slider(
              value: displayValue.clamp(0.0, maxValue.toDouble()),
              min: 0,
              max: maxValue.toDouble(),
              divisions: maxValue > 0 ? maxValue : 1,
              onChanged: (val) {
                setState(() {
                  _localValues[streamName] = val;
                  _lastSetTimes[streamName] = DateTime.now();
                });
              },
              onChangeEnd: (val) {
                onChanged(val);
              },
            ),
          ),
        ],
      ),
    );
  }

  String? _effectiveIp(VolumeRepository repo) {
    return (repo.localIpAddress != null && repo.localIpAddress!.isNotEmpty)
        ? repo.localIpAddress
        : _currentDevice.localIpAddress;
  }

  void _openCommsScreen(VolumeRepository repo) {
    Navigator.of(context)
        .push(
      MaterialPageRoute(
        builder: (_) => CommsScreen(
          device: _currentDevice,
          localIpAddress: _effectiveIp(repo),
        ),
      ),
    )
        .then((_) {
      if (!mounted) return;
      repo.clearUnreadChatCount();
      unawaited(repo.requestVolumeReport(_currentDevice.fcmToken));
    });
  }

  void _openScreenshotScreen(VolumeRepository repo) {
    Navigator.of(context).push(
      MaterialPageRoute(
        builder: (_) => ScreenshotScreen(
          device: _currentDevice,
          localIpAddress: _effectiveIp(repo),
        ),
      ),
    );
  }

  void _openAlarmClockScreen(VolumeRepository repo) {
    Navigator.of(context).push(
      MaterialPageRoute(
        builder: (_) => AlarmClockScreen(
          device: _currentDevice,
          localIpAddress: _effectiveIp(repo),
        ),
      ),
    );
  }

  void _openAppLimitsScreen(VolumeRepository repo, {int initialTabIndex = 0}) {
    Navigator.of(context).push(
      MaterialPageRoute(
        builder: (_) => AppLimitsScreen(
          device: _currentDevice,
          localIpAddress: _effectiveIp(repo),
          initialTabIndex: initialTabIndex,
        ),
      ),
    );
  }

  void _openProtectionHealthScreen(VolumeRepository repo) {
    Navigator.of(context).push(
      MaterialPageRoute(
        builder: (_) => ProtectionHealthScreen(
          device: _currentDevice,
          localIpAddress: _effectiveIp(repo),
        ),
      ),
    );
  }

  void _openBackupSettingsScreen() {
    Navigator.of(context).push(
      MaterialPageRoute(
        builder: (_) => const BackupSettingsScreen(),
      ),
    ).then((_) => _loadAllDevices());
  }

  Widget _buildTamperAlertBanner(
    BuildContext context,
    TamperRepository tamperRepo,
    int unackCount,
    AppStrings strings,
  ) {
    final theme = Theme.of(context);
    final colorScheme = theme.colorScheme;

    return Container(
      key: const ValueKey('tamper_alert_banner'),
      margin: const EdgeInsets.only(bottom: 14),
      decoration: BoxDecoration(
        color: colorScheme.errorContainer,
        borderRadius: BorderRadius.circular(16),
        border: Border.all(
          color: colorScheme.error.withValues(alpha: 0.55),
          width: 1.2,
        ),
      ),
      child: Material(
        color: Colors.transparent,
        child: InkWell(
          borderRadius: BorderRadius.circular(16),
          onTap: () => showTamperLockSheet(
            context: context,
            device: _currentDevice,
            repository: tamperRepo,
          ),
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
            child: Row(
              children: [
                Container(
                  padding: const EdgeInsets.all(8),
                  decoration: BoxDecoration(
                    color: colorScheme.error.withValues(alpha: 0.16),
                    shape: BoxShape.circle,
                  ),
                  child: Icon(
                    Icons.wifi_off_rounded,
                    color: colorScheme.error,
                    size: 22,
                  ),
                ),
                const SizedBox(width: 12),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        strings.tamperBannerTitle(unackCount),
                        style: theme.textTheme.bodyMedium?.copyWith(
                          color: colorScheme.onErrorContainer,
                          fontWeight: FontWeight.bold,
                        ),
                      ),
                      const SizedBox(height: 2),
                      Text(
                        strings.tamperBannerTapToInspect,
                        style: theme.textTheme.bodySmall?.copyWith(
                          color: colorScheme.onErrorContainer
                              .withValues(alpha: 0.85),
                        ),
                      ),
                    ],
                  ),
                ),
                IconButton(
                  key: const ValueKey('tamper_alert_dismiss_btn'),
                  tooltip: strings.tamperBannerDismiss,
                  onPressed: () async {
                    final ok = await tamperRepo.acknowledgeEvents(_currentDevice);
                    if (!context.mounted) return;
                    if (!ok) {
                      ScaffoldMessenger.of(context).showSnackBar(
                        SnackBar(content: Text(strings.tamperSyncError)),
                      );
                    }
                  },
                  icon: Icon(
                    Icons.close_rounded,
                    color: colorScheme.onErrorContainer,
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }

  Widget _buildProtectionHealthBanner(
    BuildContext context,
    VolumeRepository repo,
    AppStrings strings,
  ) {
    final state = repo.volumeState;
    final isCritical = state.healthStatus.toLowerCase() == 'critical' ||
        state.healthCriticalCount > 0;
    final accent = isCritical
        ? const Color(0xFFEF4444)
        : const Color(0xFFF59E0B);
    final title = isCritical
        ? strings.healthBannerCriticalTitle(
            state.healthCriticalCount > 0
                ? state.healthCriticalCount
                : state.healthIssueCount,
          )
        : strings.healthBannerWarningTitle(state.healthIssueCount);
    final colorScheme = Theme.of(context).colorScheme;

    return Container(
      key: const ValueKey('banner_protection_health'),
      margin: const EdgeInsets.only(bottom: 14),
      decoration: BoxDecoration(
        color: accent.withValues(alpha: 0.14),
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: accent.withValues(alpha: 0.55), width: 1.2),
      ),
      child: Material(
        color: Colors.transparent,
        child: InkWell(
          borderRadius: BorderRadius.circular(16),
          onTap: () => _openProtectionHealthScreen(repo),
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
            child: Row(
              children: [
                Container(
                  padding: const EdgeInsets.all(8),
                  decoration: BoxDecoration(
                    color: accent.withValues(alpha: 0.2),
                    shape: BoxShape.circle,
                  ),
                  child: Icon(
                    isCritical
                        ? Icons.gpp_bad_rounded
                        : Icons.gpp_maybe_rounded,
                    color: accent,
                    size: 22,
                  ),
                ),
                const SizedBox(width: 12),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        title,
                        style: Theme.of(context).textTheme.bodyMedium?.copyWith(
                              color: colorScheme.onSurface,
                              fontWeight: FontWeight.bold,
                            ),
                      ),
                      const SizedBox(height: 2),
                      Text(
                        strings.healthBannerTapToInspect,
                        style: Theme.of(context).textTheme.bodySmall?.copyWith(
                              color: colorScheme.onSurfaceVariant,
                            ),
                      ),
                    ],
                  ),
                ),
                Icon(
                  Icons.arrow_forward_ios_rounded,
                  size: 14,
                  color: accent,
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }

  String _resolveAlarmSummary(
    BuildContext context,
    VolumeState state,
    AppStrings strings,
  ) {
    if (state.alarmHour != null && state.alarmMinute != null) {
      if (!state.alarmEnabled) return strings.alarmStatusOff;
      final hh = state.alarmHour!.toString().padLeft(2, '0');
      final mm = state.alarmMinute!.toString().padLeft(2, '0');
      return strings.alarmStatusActive('$hh:$mm');
    }
    try {
      final alarmRepo = Provider.of<AlarmClockRepository>(context, listen: true);
      if (alarmRepo.config.isEnabled) {
        final hh = alarmRepo.config.hour.toString().padLeft(2, '0');
        final mm = alarmRepo.config.minute.toString().padLeft(2, '0');
        return strings.alarmStatusActive('$hh:$mm');
      }
    } catch (_) {
      // AlarmClockRepository is optional in widget tree.
    }
    return strings.alarmStatusUnknown;
  }

  String _resolveSharedPoolSummary(VolumeState state, AppStrings strings) {
    final remaining = state.sharedPoolRemainingMinutes;
    if (remaining == null) return strings.alarmStatusUnknown;
    final category = state.sharedPoolCategoryName;
    if (remaining <= 0 && category != null && category.isNotEmpty) {
      return strings.sharedPoolLimitReached(category);
    }
    if (category != null && category.isNotEmpty) {
      return strings.sharedPoolRemainingBadge(category, remaining);
    }
    return strings.sharedPoolRemainingMinutesOnly(remaining);
  }

  String? _resolveSharedPoolWindowSummary(
    VolumeState state,
    AppStrings strings,
  ) {
    final window = state.sharedPoolTimeWindow;
    if (window == null || window.isEmpty) return null;
    if (state.sharedPoolOutsideWindow) {
      return '🕒 $window • ${strings.outsideAllowedWindowBadge}';
    }
    return '🕒 $window';
  }

  Widget _buildHeaderChatButton(
    BuildContext context,
    VolumeRepository repo,
    AppStrings strings,
  ) {
    final unread = repo.unreadChatCount;
    return Stack(
      clipBehavior: Clip.none,
      children: [
        IconButton(
          key: const ValueKey('header_chat_button'),
          tooltip: strings.headerChatTooltip,
          icon: Icon(
            Icons.chat_bubble_rounded,
            color: unread > 0
                ? const Color(0xFF818CF8)
                : const Color(0xFF94A3B8),
          ),
          onPressed: () => _openCommsScreen(repo),
        ),
        if (unread > 0)
          Positioned(
            top: 4,
            right: 4,
            child: IgnorePointer(
              child: Container(
                key: const ValueKey('chat_unread_badge'),
                padding: const EdgeInsets.symmetric(horizontal: 5, vertical: 1),
                decoration: BoxDecoration(
                  color: const Color(0xFFEF4444),
                  borderRadius: BorderRadius.circular(10),
                  border: Border.all(
                    color: const Color(0xFF0F172A),
                    width: 1.5,
                  ),
                ),
                child: Text(
                  unread > 99 ? '99+' : '$unread',
                  style: const TextStyle(
                    color: Color(0xFFF8FAFC),
                    fontSize: 10,
                    fontWeight: FontWeight.bold,
                  ),
                ),
              ),
            ),
          ),
      ],
    );
  }

  Widget _buildDashboardTabSwitcher(AppStrings strings) {
    return Container(
      padding: const EdgeInsets.all(4),
      decoration: BoxDecoration(
        color: const Color(0xFF1E293B),
        borderRadius: BorderRadius.circular(14),
        border: Border.all(
          color: const Color(0xFF334155).withValues(alpha: 0.7),
        ),
      ),
      child: Row(
        children: [
          Expanded(
            child: _buildSegmentTab(
              key: const ValueKey('dashboard_tab_focus'),
              icon: Icons.center_focus_strong_rounded,
              label: strings.dashboardTabFocus,
              selected: _selectedTabIndex == 0,
              onTap: () {
                if (_selectedTabIndex != 0) {
                  setState(() => _selectedTabIndex = 0);
                }
              },
            ),
          ),
          const SizedBox(width: 4),
          Expanded(
            child: _buildSegmentTab(
              key: const ValueKey('dashboard_tab_overview'),
              icon: Icons.grid_view_rounded,
              label: strings.dashboardTabOverview,
              selected: _selectedTabIndex == 1,
              onTap: () {
                if (_selectedTabIndex != 1) {
                  setState(() => _selectedTabIndex = 1);
                }
              },
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildSegmentTab({
    required Key key,
    required IconData icon,
    required String label,
    required bool selected,
    required VoidCallback onTap,
  }) {
    return Material(
      color: selected
          ? const Color(0xFF6366F1)
          : const Color(0xFF000000).withValues(alpha: 0.0),
      borderRadius: BorderRadius.circular(10),
      child: InkWell(
        key: key,
        onTap: onTap,
        borderRadius: BorderRadius.circular(10),
        child: Padding(
          padding: const EdgeInsets.symmetric(vertical: 10, horizontal: 12),
          child: Row(
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              Icon(
                icon,
                size: 17,
                color: selected
                    ? const Color(0xFFF8FAFC)
                    : const Color(0xFF94A3B8),
              ),
              const SizedBox(width: 8),
              Flexible(
                child: Text(
                  label,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(
                    color: selected
                        ? const Color(0xFFF8FAFC)
                        : const Color(0xFF94A3B8),
                    fontSize: 13,
                    fontWeight: selected ? FontWeight.w700 : FontWeight.w500,
                  ),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _buildActivePauseBanner(
    BuildContext context,
    VolumeRepository repo,
    PauseModeState pauseState,
    AppStrings strings,
  ) {
    final colorScheme = Theme.of(context).colorScheme;
    final textTheme = Theme.of(context).textTheme;
    final displayLabel = _resolvePauseDisplayLabel(pauseState, strings);
    final remainingMinutes = pauseState.computedRemainingMinutes();
    final isBusy = _isPauseActionRunning;

    return Container(
      key: const ValueKey('banner_pause_mode_active'),
      margin: const EdgeInsets.only(bottom: 14),
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: colorScheme.primaryContainer.withValues(alpha: 0.45),
        borderRadius: BorderRadius.circular(16),
        border: Border.all(
          color: colorScheme.primary.withValues(alpha: 0.7),
          width: 1.2,
        ),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              Container(
                padding: const EdgeInsets.all(10),
                decoration: BoxDecoration(
                  color: colorScheme.primaryContainer,
                  shape: BoxShape.circle,
                ),
                child: Icon(
                  pauseState.preset == PauseModeState.presetDinner
                      ? Icons.restaurant_rounded
                      : (pauseState.preset == PauseModeState.presetHomework
                          ? Icons.menu_book_rounded
                          : Icons.pause_circle_filled_rounded),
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
                      strings.pauseBannerTitle(displayLabel),
                      style: textTheme.titleSmall?.copyWith(
                        color: colorScheme.onSurface,
                        fontWeight: FontWeight.bold,
                      ),
                    ),
                    const SizedBox(height: 2),
                    Text(
                      strings.pauseRemainingMinutes(remainingMinutes),
                      style: textTheme.bodySmall?.copyWith(
                        color: colorScheme.onSurfaceVariant,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                  ],
                ),
              ),
            ],
          ),
          if (pauseState.allowLearningApps) ...[
            const SizedBox(height: 8),
            Align(
              alignment: Alignment.centerLeft,
              child: Container(
                key: const ValueKey('badge_pause_learning_allowed'),
                padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
                decoration: BoxDecoration(
                  color: colorScheme.secondaryContainer,
                  borderRadius: BorderRadius.circular(8),
                ),
                child: Row(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Icon(
                      Icons.school_rounded,
                      size: 14,
                      color: colorScheme.onSecondaryContainer,
                    ),
                    const SizedBox(width: 6),
                    Text(
                      strings.pauseLearningAllowedBadge,
                      style: textTheme.labelSmall?.copyWith(
                        color: colorScheme.onSecondaryContainer,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                  ],
                ),
              ),
            ),
          ],
          const SizedBox(height: 12),
          FilledButton.icon(
            key: const ValueKey('btn_resume_pause_mode'),
            onPressed: isBusy ? null : () => _executeResumeCurrentDevice(repo),
            icon: const Icon(Icons.play_arrow_rounded, size: 18),
            label: Text(
              strings.pauseResumeNowButton,
              style: const TextStyle(fontWeight: FontWeight.bold),
            ),
            style: FilledButton.styleFrom(
              backgroundColor: colorScheme.primary,
              foregroundColor: colorScheme.onPrimary,
              padding: const EdgeInsets.symmetric(vertical: 10, horizontal: 14),
              shape: RoundedRectangleBorder(
                borderRadius: BorderRadius.circular(12),
              ),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildQuickPauseCard(
    BuildContext context,
    VolumeRepository repo,
    AppStrings strings,
  ) {
    final colorScheme = Theme.of(context).colorScheme;
    final textTheme = Theme.of(context).textTheme;
    final target = _currentDeviceWithEffectiveIp(repo);
    final isBusy = _isPauseActionRunning;

    return Container(
      key: const ValueKey('card_quick_pause_mode'),
      margin: const EdgeInsets.only(bottom: 14),
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: colorScheme.surface,
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: colorScheme.outlineVariant),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              Icon(
                Icons.pause_circle_outline_rounded,
                color: colorScheme.primary,
                size: 20,
              ),
              const SizedBox(width: 8),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      strings.pauseQuickCardTitle,
                      style: textTheme.titleSmall?.copyWith(
                        color: colorScheme.onSurface,
                        fontWeight: FontWeight.bold,
                      ),
                    ),
                    Text(
                      strings.pauseQuickCardSubtitle,
                      style: textTheme.bodySmall?.copyWith(
                        color: colorScheme.onSurfaceVariant,
                      ),
                    ),
                  ],
                ),
              ),
            ],
          ),
          const SizedBox(height: 10),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              FilledButton.tonalIcon(
                key: const ValueKey('btn_quick_pause_dinner'),
                onPressed: isBusy
                    ? null
                    : () => _executePauseAction(
                          repo: repo,
                          devices: [target],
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
                key: const ValueKey('btn_quick_pause_homework'),
                onPressed: isBusy
                    ? null
                    : () => _executePauseAction(
                          repo: repo,
                          devices: [target],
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
                key: const ValueKey('btn_quick_pause_custom'),
                onPressed: isBusy ? null : () => _openPauseModeSheet(repo),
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
            ],
          ),
        ],
      ),
    );
  }

  Widget _buildFocusTab(
    BuildContext context,
    VolumeRepository repo,
    PauseModeRepository pauseRepo,
    AppStrings strings,
  ) {
    final alarmSummary = _resolveAlarmSummary(context, repo.volumeState, strings);
    final sharedPoolSummary = _resolveSharedPoolSummary(repo.volumeState, strings);
    final activePauseState = _resolveActivePauseState(repo, pauseRepo);
    final tamperRepo = _resolveTamperRepo(context, listen: true);
    final unackTamperCount = _resolveUnacknowledgedTamperCount(repo, tamperRepo);
    final usageRepo = _resolveUsageRepo(context, listen: true);
    final isOnline = repo.isConnected &&
        repo.lastSeen != null &&
        DateTime.now().difference(repo.lastSeen!).inMinutes < 2;

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (activePauseState.isCurrentlyActive())
          _buildActivePauseBanner(context, repo, activePauseState, strings),
        if (unackTamperCount > 0)
          _buildTamperAlertBanner(context, tamperRepo, unackTamperCount, strings),
        if (repo.volumeState.healthIssueCount > 0)
          _buildProtectionHealthBanner(context, repo, strings),
        if (repo.volumeState.isMusicActive) _buildActiveAudioCard(context, repo),

        // 1. Live Tablet Glance Card (Battery + Screenshot Thumbnail + Quick Capture)
        _buildFocusHeroScreenshotCard(
          context: context,
          repo: repo,
          isOnline: isOnline,
          strings: strings,
          onTap: () => _openScreenshotScreen(repo),
        ),
        const SizedBox(height: 12),

        // 1b. Grounded Local Usage Summary Card (#12)
        if (usageRepo != null) ...[
          UsageSummaryCard(
            payload: usageRepo.payloadFor(_currentDevice.id),
            isLoading: usageRepo.isLoadingFor(_currentDevice.id),
            isFromCache: usageRepo.isFromCacheFor(_currentDevice.id),
            lastUpdated: usageRepo.lastUpdatedFor(_currentDevice.id),
            onRefresh: () =>
                _loadGlanceCacheAndUsageTelemetry(refreshTelemetry: true),
            onNavigateToCategories: () =>
                _openAppLimitsScreen(repo, initialTabIndex: 1),
            onNavigateToHistory: () =>
                _openAppLimitsScreen(repo, initialTabIndex: 2),
          ),
          const SizedBox(height: 12),
        ],

        // 2 & 3. Wecker-Check & Geteilte Apps Focus Cards
        IntrinsicHeight(
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Expanded(
                child: _buildFocusStatusCard(
                  key: const ValueKey('action_alarm_clock_button'),
                  statusKey: const ValueKey('focus_alarm_status'),
                  icon: Icons.alarm_rounded,
                  label: strings.quickActionAlarmClock,
                  statusText: alarmSummary,
                  accentColor: const Color(0xFFF97316),
                  isHighlight: repo.volumeState.alarmEnabled,
                  onTap: () => _openAlarmClockScreen(repo),
                ),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: _buildFocusStatusCard(
                  key: const ValueKey('action_app_limits_button'),
                  statusKey: const ValueKey('focus_shared_pool_status'),
                  icon: Icons.timer_outlined,
                  label: strings.quickActionAppLimits,
                  statusText: sharedPoolSummary,
                  secondaryText: _resolveSharedPoolWindowSummary(
                    repo.volumeState,
                    strings,
                  ),
                  secondaryAlert: repo.volumeState.sharedPoolOutsideWindow,
                  secondaryKey: const ValueKey('focus_shared_pool_window'),
                  accentColor: const Color(0xFFEC4899),
                  isHighlight: (repo.volumeState.sharedPoolRemainingMinutes ?? 1) > 0 &&
                      repo.volumeState.sharedPoolRemainingMinutes != null,
                  onTap: () => _openAppLimitsScreen(repo),
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: 14),

        // 4. Quick Pause Card (1-tap Dinner / Homework / Custom)
        _buildQuickPauseCard(context, repo, strings),
        const SizedBox(height: 6),

        // Media Volume Slider directly in Focus
        _buildVolumeSlider(
          title: strings.mediaVolume,
          icon: Icons.music_note,
          value: repo.volumeState.mediaVolume,
          maxValue: repo.volumeState.maxMediaVolume,
          streamName: 'MEDIA',
          onChanged: (val) => _commitVolumeChange(repo, 'MEDIA', val),
        ),

        // Expandable "Weitere Lautstärken" (Ringtone, Alarm, Mute All)
        _buildOtherVolumesSection(context, repo, strings),
        const SizedBox(height: 24),
      ],
    );
  }

  Widget _buildFocusHeroScreenshotCard({
    required BuildContext context,
    required VolumeRepository repo,
    required bool isOnline,
    required AppStrings strings,
    required VoidCallback onTap,
  }) {
    final colorScheme = Theme.of(context).colorScheme;
    final textTheme = Theme.of(context).textTheme;
    final screenRepo = _resolveScreenshotRepo(context, listen: true);
    final latestItem = screenRepo?.latestScreenshot;
    Uint8List? thumbBytes;
    DateTime? capturedAt;
    if (_cachedGlanceScreenshot != null &&
        _cachedGlanceScreenshot!.deviceId == _currentDevice.id &&
        _cachedGlanceScreenshot!.bytes.isNotEmpty) {
      thumbBytes = _cachedGlanceScreenshot!.bytes;
      capturedAt = _cachedGlanceScreenshot!.capturedAt;
    } else if (latestItem != null && latestItem.base64Image.isNotEmpty) {
      thumbBytes = _decodeScreenshotBytes(latestItem.base64Image);
      capturedAt = latestItem.timestamp;
    }

    final isCapturing =
        _isGlanceCapturing || (screenRepo?.isCapturing ?? false);
    final isAudioPlaying = repo.volumeState.isMusicActive;

    return Card(
      key: const ValueKey('focus_screenshot_card'),
      elevation: 0,
      color: colorScheme.surfaceContainerLow,
      margin: EdgeInsets.zero,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(18),
        side: BorderSide(
          color: colorScheme.primary.withValues(alpha: 0.4),
          width: 1.2,
        ),
      ),
      clipBehavior: Clip.antiAlias,
      child: InkWell(
        onTap: onTap,
        child: Padding(
          padding: const EdgeInsets.all(14),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              // Header row: title + status pill + BatteryBadge
              Row(
                children: [
                  Icon(
                    Icons.tablet_android_rounded,
                    size: 18,
                    color: colorScheme.primary,
                  ),
                  const SizedBox(width: 8),
                  Expanded(
                    child: Wrap(
                      spacing: 6,
                      runSpacing: 4,
                      crossAxisAlignment: WrapCrossAlignment.center,
                      children: [
                        Text(
                          strings.quickActionScreenshot,
                          style: textTheme.titleSmall?.copyWith(
                            color: colorScheme.onSurface,
                            fontWeight: FontWeight.bold,
                          ),
                        ),
                        Container(
                          padding: const EdgeInsets.symmetric(
                            horizontal: 6,
                            vertical: 2,
                          ),
                          decoration: BoxDecoration(
                            color: isAudioPlaying
                                ? colorScheme.tertiaryContainer
                                : (isOnline
                                    ? colorScheme.primaryContainer
                                    : colorScheme.surfaceContainerHighest),
                            borderRadius: BorderRadius.circular(6),
                          ),
                          child: Text(
                            isAudioPlaying
                                ? strings.glanceAudioPlaying
                                : (isOnline
                                    ? strings.glanceOnline
                                    : strings.glanceOffline),
                            style: textTheme.labelSmall?.copyWith(
                              color: isAudioPlaying
                                  ? colorScheme.onTertiaryContainer
                                  : (isOnline
                                      ? colorScheme.onPrimaryContainer
                                      : colorScheme.onSurfaceVariant),
                              fontWeight: FontWeight.w600,
                              fontSize: 10,
                            ),
                          ),
                        ),
                      ],
                    ),
                  ),
                  const SizedBox(width: 8),
                  BatteryBadge(
                    key: const ValueKey('glance_battery_badge'),
                    batteryLevel: repo.volumeState.batteryLevel,
                    isCharging: repo.volumeState.isCharging,
                    compact: true,
                  ),
                ],
              ),
              const SizedBox(height: 12),
              // Body row: thumbnail preview + info + quick capture button
              Row(
                children: [
                  Container(
                    key: const ValueKey('glance_screenshot_thumbnail'),
                    width: 88,
                    height: 62,
                    decoration: BoxDecoration(
                      color: colorScheme.surfaceContainerHighest,
                      borderRadius: BorderRadius.circular(10),
                      border: Border.all(color: colorScheme.outlineVariant),
                    ),
                    clipBehavior: Clip.antiAlias,
                    child: thumbBytes != null
                        ? Image.memory(
                            thumbBytes,
                            fit: BoxFit.cover,
                            gaplessPlayback: true,
                            errorBuilder: (context, error, stackTrace) => Icon(
                              Icons.camera_alt_rounded,
                              color: colorScheme.onSurfaceVariant,
                              size: 24,
                            ),
                          )
                        : Icon(
                            Icons.camera_alt_outlined,
                            color: colorScheme.onSurfaceVariant,
                            size: 26,
                          ),
                  ),
                  const SizedBox(width: 12),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          thumbBytes != null
                              ? strings.glanceLastScreenshot
                              : strings.glanceNoScreenshot,
                          style: textTheme.bodyMedium?.copyWith(
                            color: colorScheme.onSurface,
                            fontWeight: FontWeight.w600,
                          ),
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                        ),
                        const SizedBox(height: 2),
                        Text(
                          capturedAt != null
                              ? VolumeRepository.getLastSeenText(
                                  capturedAt,
                                  strings: strings,
                                )
                              : strings.takeScreenshotNow,
                          style: textTheme.bodySmall?.copyWith(
                            color: colorScheme.onSurfaceVariant,
                          ),
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                        ),
                        const SizedBox(height: 6),
                        Wrap(
                          spacing: 8,
                          runSpacing: 4,
                          crossAxisAlignment: WrapCrossAlignment.center,
                          children: [
                            FilledButton.tonalIcon(
                              key: const ValueKey('glance_quick_capture_btn'),
                              style: FilledButton.styleFrom(
                                visualDensity: VisualDensity.compact,
                                padding: const EdgeInsets.symmetric(
                                  horizontal: 10,
                                  vertical: 6,
                                ),
                                shape: RoundedRectangleBorder(
                                  borderRadius: BorderRadius.circular(10),
                                ),
                              ),
                              onPressed: isCapturing
                                  ? null
                                  : () => _captureGlanceScreenshot(repo),
                              icon: isCapturing
                                  ? SizedBox(
                                      width: 14,
                                      height: 14,
                                      child: CircularProgressIndicator(
                                        strokeWidth: 2,
                                        color: colorScheme.primary,
                                      ),
                                    )
                                  : const Icon(
                                      Icons.camera_alt_rounded,
                                      size: 15,
                                    ),
                              label: Text(
                                isCapturing
                                    ? strings.glanceCapturing
                                    : strings.glanceCaptureNow,
                                style: textTheme.labelSmall?.copyWith(
                                  fontWeight: FontWeight.w700,
                                ),
                              ),
                            ),
                            Text(
                              strings.glanceOpenGallery,
                              style: textTheme.labelSmall?.copyWith(
                                color: colorScheme.primary,
                                fontWeight: FontWeight.w600,
                              ),
                            ),
                          ],
                        ),
                      ],
                    ),
                  ),
                ],
              ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _buildFocusStatusCard({
    required Key key,
    required Key statusKey,
    required IconData icon,
    required String label,
    required String statusText,
    String? secondaryText,
    bool secondaryAlert = false,
    Key? secondaryKey,
    required Color accentColor,
    required bool isHighlight,
    required VoidCallback onTap,
  }) {
    return Container(
      key: key,
      decoration: BoxDecoration(
        gradient: LinearGradient(
          colors: [
            accentColor.withValues(alpha: 0.14),
            const Color(0xFF1E293B).withValues(alpha: 0.8),
          ],
          begin: Alignment.topLeft,
          end: Alignment.bottomRight,
        ),
        borderRadius: BorderRadius.circular(16),
        border: Border.all(
          color: accentColor.withValues(alpha: 0.38),
          width: 1.2,
        ),
      ),
      child: Material(
        color: const Color(0xFF000000).withValues(alpha: 0.0),
        child: InkWell(
          onTap: onTap,
          borderRadius: BorderRadius.circular(16),
          child: Padding(
            padding: const EdgeInsets.symmetric(vertical: 14, horizontal: 12),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                Container(
                  padding: const EdgeInsets.all(10),
                  decoration: BoxDecoration(
                    color: accentColor.withValues(alpha: 0.18),
                    shape: BoxShape.circle,
                    border: Border.all(
                      color: accentColor.withValues(alpha: 0.32),
                    ),
                  ),
                  child: Icon(icon, color: accentColor, size: 22),
                ),
                const SizedBox(height: 10),
                FittedBox(
                  fit: BoxFit.scaleDown,
                  child: Text(
                    label,
                    textAlign: TextAlign.center,
                    style: const TextStyle(
                      color: Color(0xFFF8FAFC),
                      fontSize: 13,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                ),
                const SizedBox(height: 6),
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
                  decoration: BoxDecoration(
                    color: isHighlight
                        ? accentColor.withValues(alpha: 0.18)
                        : const Color(0xFF0F172A).withValues(alpha: 0.6),
                    borderRadius: BorderRadius.circular(8),
                    border: Border.all(
                      color: isHighlight
                          ? accentColor.withValues(alpha: 0.4)
                          : const Color(0xFF334155),
                    ),
                  ),
                  child: Text(
                    statusText,
                    key: statusKey,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    textAlign: TextAlign.center,
                    style: TextStyle(
                      color: isHighlight
                          ? const Color(0xFFF8FAFC)
                          : const Color(0xFF94A3B8),
                      fontSize: 11,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                ),
                if (secondaryText != null && secondaryText.isNotEmpty) ...[
                  const SizedBox(height: 5),
                  Text(
                    secondaryText,
                    key: secondaryKey,
                    maxLines: 2,
                    overflow: TextOverflow.ellipsis,
                    textAlign: TextAlign.center,
                    style: TextStyle(
                      color: secondaryAlert
                          ? const Color(0xFFFBBF24)
                          : const Color(0xFF94A3B8),
                      fontSize: 10.5,
                      fontWeight:
                          secondaryAlert ? FontWeight.w600 : FontWeight.w500,
                    ),
                  ),
                ],
              ],
            ),
          ),
        ),
      ),
    );
  }

  Widget _buildOtherVolumesSection(
    BuildContext context,
    VolumeRepository repo,
    AppStrings strings,
  ) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Container(
          decoration: BoxDecoration(
            color: const Color(0xFF1E293B).withValues(alpha: 0.6),
            borderRadius: BorderRadius.circular(16),
            border: Border.all(
              color: const Color(0xFF334155).withValues(alpha: 0.6),
            ),
          ),
          child: Material(
            color: const Color(0xFF000000).withValues(alpha: 0.0),
            child: InkWell(
              key: const ValueKey('expand_other_volumes_button'),
              borderRadius: BorderRadius.circular(16),
              onTap: () {
                setState(() {
                  _otherVolumesExpanded = !_otherVolumesExpanded;
                });
              },
              child: Padding(
                padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 14),
                child: Row(
                  children: [
                    const Icon(
                      Icons.tune_rounded,
                      color: Color(0xFF818CF8),
                      size: 20,
                    ),
                    const SizedBox(width: 12),
                    Expanded(
                      child: Text(
                        strings.otherVolumesSection,
                        style: const TextStyle(
                          color: Color(0xFFF8FAFC),
                          fontSize: 14,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                    ),
                    Icon(
                      _otherVolumesExpanded
                          ? Icons.expand_less_rounded
                          : Icons.expand_more_rounded,
                      color: const Color(0xFF94A3B8),
                    ),
                  ],
                ),
              ),
            ),
          ),
        ),
        if (_otherVolumesExpanded) ...[
          const SizedBox(height: 12),
          _buildVolumeSlider(
            title: strings.ringtoneVolume,
            icon: Icons.notifications,
            value: repo.volumeState.ringtoneVolume,
            maxValue: repo.volumeState.maxRingtoneVolume,
            streamName: 'RINGTONE',
            onChanged: (val) => _commitVolumeChange(repo, 'RINGTONE', val),
          ),
          _buildVolumeSlider(
            title: strings.alarmVolume,
            icon: Icons.alarm,
            value: repo.volumeState.alarmVolume,
            maxValue: repo.volumeState.maxAlarmVolume,
            streamName: 'ALARM',
            onChanged: (val) => _commitVolumeChange(repo, 'ALARM', val),
          ),
          const SizedBox(height: 8),
          SizedBox(
            width: double.infinity,
            child: OutlinedButton.icon(
              key: const ValueKey('btn_mute_all'),
              onPressed: () => _muteAllStreams(repo),
              icon: const Icon(Icons.volume_mute, size: 20),
              label: Text(strings.muteAll),
              style: OutlinedButton.styleFrom(
                foregroundColor: const Color(0xFFEF4444),
                side: const BorderSide(color: Color(0xFFEF4444), width: 1.5),
                padding: const EdgeInsets.symmetric(vertical: 14),
                shape: RoundedRectangleBorder(
                  borderRadius: BorderRadius.circular(12),
                ),
              ),
            ),
          ),
        ],
      ],
    );
  }

  Future<void> _commitVolumeChange(
    VolumeRepository repo,
    String streamName,
    double val,
  ) async {
    final success = await repo.setVolume(
      childFcmToken: _currentDevice.fcmToken,
      stream: streamName,
      level: val.round(),
    );
    if (!mounted) return;
    if (success) {
      setState(() {
        _localValues[streamName] = val;
        _lastSetTimes[streamName] = DateTime.now();
      });
    } else {
      setState(() {
        _localValues.remove(streamName);
        _lastSetTimes.remove(streamName);
      });
    }
  }

  Future<void> _muteAllStreams(VolumeRepository repo) async {
    final now = DateTime.now();
    setState(() {
      _localValues['MEDIA'] = 0;
      _localValues['RINGTONE'] = 0;
      _localValues['ALARM'] = 0;
      _lastSetTimes['MEDIA'] = now;
      _lastSetTimes['RINGTONE'] = now;
      _lastSetTimes['ALARM'] = now;
    });
    final success = await repo.setVolume(
      childFcmToken: _currentDevice.fcmToken,
      stream: 'ALL',
      level: 0,
    );
    if (!mounted) return;
    if (!success) {
      setState(() {
        _localValues.clear();
        _lastSetTimes.clear();
      });
    }
  }

  Widget _buildOverviewSectionHeader(String title) {
    return Padding(
      padding: const EdgeInsets.only(left: 4, bottom: 10),
      child: Row(
        children: [
          Container(
            width: 6,
            height: 6,
            decoration: const BoxDecoration(
              color: Color(0xFF6366F1),
              shape: BoxShape.circle,
            ),
          ),
          const SizedBox(width: 8),
          Text(
            title.toUpperCase(),
            style: const TextStyle(
              color: Color(0xFF94A3B8),
              fontSize: 11,
              fontWeight: FontWeight.w700,
              letterSpacing: 1.1,
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildOverviewTab(
    BuildContext context,
    VolumeRepository repo,
    AppStrings strings,
  ) {
    final effectiveIp = _effectiveIp(repo);
    final tamperRepo = _resolveTamperRepo(context, listen: true);
    final unackTamperCount = _resolveUnacknowledgedTamperCount(repo, tamperRepo);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        // 1. Kommunikation
        _buildOverviewSectionHeader(strings.sectionCommunication),
        Row(
          children: [
            Expanded(
              child: _buildQuickActionCard(
                key: const ValueKey('action_walkie_talkie_button'),
                icon: Icons.chat_rounded,
                label: strings.quickActionWalkieTalkie,
                accentColor: const Color(0xFF6366F1),
                badgeCount: repo.unreadChatCount,
                badgeKey: const ValueKey('overview_chat_unread_badge'),
                onTap: () => _openCommsScreen(repo),
              ),
            ),
            const SizedBox(width: 10),
            Expanded(
              child: _buildQuickActionCard(
                key: const ValueKey('action_calls_button'),
                icon: Icons.phone_in_talk_rounded,
                label: strings.quickActionCalls,
                accentColor: const Color(0xFFF59E0B),
                onTap: () {
                  Navigator.of(context).push(
                    MaterialPageRoute(
                      builder: (_) => CallsScreen(
                        device: _currentDevice,
                        localIpAddress: effectiveIp,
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
              child: _buildQuickActionCard(
                key: const ValueKey('action_chats_button'),
                icon: Icons.chat_bubble_outline_rounded,
                label: strings.quickActionChats,
                accentColor: const Color(0xFF14B8A6),
                onTap: () {
                  Navigator.of(context).push(
                    MaterialPageRoute(
                      builder: (_) => ChatsScreen(
                        device: _currentDevice,
                        localIpAddress: effectiveIp,
                      ),
                    ),
                  );
                },
              ),
            ),
            const SizedBox(width: 10),
            Expanded(
              child: _buildQuickActionCard(
                key: const ValueKey('overview_screenshot_button'),
                icon: Icons.camera_alt_rounded,
                label: strings.quickActionScreenshot,
                accentColor: const Color(0xFF06B6D4),
                onTap: () => _openScreenshotScreen(repo),
              ),
            ),
          ],
        ),

        const SizedBox(height: 22),

        // 2. Zeit & Regeln
        _buildOverviewSectionHeader(strings.sectionTimeAndRules),
        Row(
          children: [
            Expanded(
              child: _buildQuickActionCard(
                key: const ValueKey('overview_app_limits_button'),
                icon: Icons.timer_outlined,
                label: strings.quickActionAppLimits,
                accentColor: const Color(0xFFEC4899),
                onTap: () => _openAppLimitsScreen(repo),
              ),
            ),
            const SizedBox(width: 10),
            Expanded(
              child: _buildQuickActionCard(
                key: const ValueKey('action_bedtime_button'),
                icon: Icons.bedtime_rounded,
                label: strings.quickActionBedtime,
                accentColor: const Color(0xFF8B5CF6),
                onTap: () {
                  Navigator.of(context).push(
                    MaterialPageRoute(
                      builder: (_) => BedtimeScheduleScreen(
                        device: _currentDevice,
                        localIpAddress: effectiveIp,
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
              child: _buildQuickActionCard(
                key: const ValueKey('action_time_bank_button'),
                icon: Icons.hourglass_top_rounded,
                label: strings.timeBankTitle,
                accentColor: const Color(0xFF6366F1),
                onTap: () {
                  Navigator.of(context).push(
                    MaterialPageRoute(
                      builder: (_) => TimeBankScreen(
                        device: _currentDevice.copyWith(
                          localIpAddress: effectiveIp,
                        ),
                      ),
                    ),
                  );
                },
              ),
            ),
            const SizedBox(width: 10),
            Expanded(
              child: _buildQuickActionCard(
                key: const ValueKey('overview_alarm_clock_button'),
                icon: Icons.alarm_rounded,
                label: strings.quickActionAlarmClock,
                accentColor: const Color(0xFFF97316),
                onTap: () => _openAlarmClockScreen(repo),
              ),
            ),
          ],
        ),
        const SizedBox(height: 10),
        Row(
          children: [
            Expanded(
              child: _buildQuickActionCard(
                key: const ValueKey('action_pause_mode_button'),
                icon: Icons.pause_circle_filled_rounded,
                label: strings.quickActionPauseMode,
                accentColor: Theme.of(context).colorScheme.primary,
                onTap: () => _openPauseModeSheet(repo),
              ),
            ),
            const SizedBox(width: 10),
            Expanded(
              child: _buildQuickActionCard(
                key: const ValueKey('action_wifi_lock_button'),
                icon: Icons.wifi_lock_rounded,
                label: strings.quickActionWifiLock,
                accentColor: Theme.of(context).colorScheme.tertiary,
                badgeCount: unackTamperCount,
                badgeKey: const ValueKey('overview_tamper_badge'),
                onTap: () => showTamperLockSheet(
                  context: context,
                  device: _currentDevice,
                  repository: tamperRepo,
                ),
              ),
            ),
          ],
        ),

        const SizedBox(height: 22),

        // 3. Audio & System
        _buildOverviewSectionHeader(strings.sectionAudioAndSystem),
        Row(
          children: [
            Expanded(
              child: _buildQuickActionCard(
                key: const ValueKey('overview_audio_shortcut_button'),
                icon: Icons.tune_rounded,
                label: strings.audioControlsShortcut,
                accentColor: const Color(0xFF818CF8),
                onTap: () {
                  setState(() {
                    _selectedTabIndex = 0;
                    _otherVolumesExpanded = true;
                  });
                },
              ),
            ),
            const SizedBox(width: 10),
            Expanded(
              child: _buildQuickActionCard(
                key: const ValueKey('action_wlan_update_button'),
                icon: Icons.wifi_protected_setup_rounded,
                label: strings.quickActionUpdate,
                accentColor: const Color(0xFF10B981),
                onTap: () {
                  UpdaterService.showUpdateDialog(
                    context,
                    childIp: effectiveIp,
                    onOpenManualP2p: () => _showP2PUpdateDialog(context, effectiveIp),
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
              child: _buildQuickActionCard(
                key: const ValueKey('action_protection_health_button'),
                icon: repo.volumeState.healthCriticalCount > 0 ||
                        repo.volumeState.healthStatus.toLowerCase() ==
                            'critical'
                    ? Icons.gpp_bad_rounded
                    : (repo.volumeState.healthIssueCount > 0
                        ? Icons.gpp_maybe_rounded
                        : Icons.verified_user_rounded),
                label: strings.quickActionProtectionHealth,
                accentColor: repo.volumeState.healthCriticalCount > 0 ||
                        repo.volumeState.healthStatus.toLowerCase() ==
                            'critical'
                    ? const Color(0xFFEF4444)
                    : (repo.volumeState.healthIssueCount > 0
                        ? const Color(0xFFF59E0B)
                        : const Color(0xFF10B981)),
                badgeCount: repo.volumeState.healthIssueCount,
                badgeKey: const ValueKey('overview_health_issue_badge'),
                onTap: () => _openProtectionHealthScreen(repo),
              ),
            ),
            const SizedBox(width: 10),
            Expanded(
              child: _buildQuickActionCard(
                key: const ValueKey('action_backup_settings_button'),
                icon: Icons.backup_rounded,
                label: strings.quickActionBackup,
                accentColor: const Color(0xFF38BDF8),
                onTap: _openBackupSettingsScreen,
              ),
            ),
          ],
        ),
        const SizedBox(height: 12),

        // Background Notifications Switch
        Material(
          color: const Color(0xFF1E293B).withValues(alpha: 0.7),
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(16),
            side: BorderSide(
              color: const Color(0xFF334155).withValues(alpha: 0.6),
            ),
          ),
          clipBehavior: Clip.antiAlias,
          child: SwitchListTile.adaptive(
            key: const ValueKey('bg_notifications_switch'),
            value: _bgNotificationsEnabled,
            activeThumbColor: const Color(0xFF6366F1),
            secondary: const Icon(
              Icons.notifications_active_outlined,
              color: Color(0xFF818CF8),
            ),
            title: Text(
              strings.backgroundNotificationsTitle,
              style: const TextStyle(
                color: Color(0xFFF8FAFC),
                fontSize: 14,
                fontWeight: FontWeight.w600,
              ),
            ),
            subtitle: Text(
              strings.backgroundNotificationsSubtitle,
              style: const TextStyle(
                color: Color(0xFF94A3B8),
                fontSize: 12,
              ),
            ),
            onChanged: (enabled) async {
              setState(() => _bgNotificationsEnabled = enabled);
              await ChatNotificationService.instance
                  .setBackgroundMonitoringEnabled(enabled);
              if (enabled) {
                final toSync = _allDevices.isNotEmpty ? _allDevices : [_currentDevice];
                await ChatNotificationService.instance.syncMonitoredDevices(toSync);
              }
            },
          ),
        ),
        const SizedBox(height: 24),
      ],
    );
  }

  Widget _buildQuickActionCard({
    Key? key,
    required IconData icon,
    required String label,
    required Color accentColor,
    required VoidCallback onTap,
    int badgeCount = 0,
    Key? badgeKey,
  }) {
    return Container(
      key: key,
      decoration: BoxDecoration(
        gradient: LinearGradient(
          colors: [
            accentColor.withOpacity(0.12),
            const Color(0xFF1E293B).withOpacity(0.7),
          ],
          begin: Alignment.topLeft,
          end: Alignment.bottomRight,
        ),
        borderRadius: BorderRadius.circular(16),
        border: Border.all(
          color: accentColor.withOpacity(0.35),
          width: 1.2,
        ),
        boxShadow: [
          BoxShadow(
            color: accentColor.withOpacity(0.08),
            blurRadius: 10,
            offset: const Offset(0, 3),
          ),
        ],
      ),
      child: Material(
        color: Colors.transparent,
        child: InkWell(
          onTap: onTap,
          borderRadius: BorderRadius.circular(16),
          splashColor: accentColor.withOpacity(0.2),
          highlightColor: accentColor.withOpacity(0.1),
          child: Stack(
            children: [
              Padding(
                padding: const EdgeInsets.symmetric(vertical: 14, horizontal: 6),
                child: Center(
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Container(
                        padding: const EdgeInsets.all(10),
                        decoration: BoxDecoration(
                          color: accentColor.withOpacity(0.18),
                          shape: BoxShape.circle,
                          border: Border.all(
                            color: accentColor.withOpacity(0.3),
                            width: 1,
                          ),
                        ),
                        child: Icon(
                          icon,
                          color: accentColor,
                          size: 22,
                        ),
                      ),
                      const SizedBox(height: 10),
                      FittedBox(
                        fit: BoxFit.scaleDown,
                        child: Text(
                          label,
                          textAlign: TextAlign.center,
                          style: const TextStyle(
                            color: Colors.white,
                            fontSize: 12,
                            fontWeight: FontWeight.w600,
                            letterSpacing: -0.2,
                          ),
                        ),
                      ),
                    ],
                  ),
                ),
              ),
              if (badgeCount > 0)
                Positioned(
                  top: 8,
                  right: 8,
                  child: Container(
                    key: badgeKey,
                    padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 2),
                    decoration: BoxDecoration(
                      color: const Color(0xFFEF4444),
                      borderRadius: BorderRadius.circular(12),
                      border: Border.all(
                        color: const Color(0xFF0F172A),
                        width: 1.5,
                      ),
                    ),
                    child: Text(
                      badgeCount > 99 ? '99+' : '$badgeCount',
                      style: const TextStyle(
                        color: Colors.white,
                        fontSize: 11,
                        fontWeight: FontWeight.bold,
                      ),
                    ),
                  ),
                ),
            ],
          ),
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final strings = context.strings;
    return Scaffold(
      backgroundColor: const Color(0xFF0F172A),
      appBar: AppBar(
        title: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Flexible(
              child: FittedBox(
                fit: BoxFit.scaleDown,
                alignment: Alignment.centerLeft,
                child: Text(strings.volumeControlTitle),
              ),
            ),
            const SizedBox(width: 8),
            Container(
              key: const ValueKey('app_version_badge'),
              padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
              decoration: BoxDecoration(
                color: const Color(0xFF6366F1).withValues(alpha: 0.2),
                borderRadius: BorderRadius.circular(6),
                border: Border.all(color: const Color(0xFF6366F1).withValues(alpha: 0.5)),
              ),
              child: Text(
                'v${UpdaterService.currentVersion}',
                style: const TextStyle(
                  fontSize: 12,
                  fontWeight: FontWeight.bold,
                  color: Color(0xFF818CF8),
                ),
              ),
            ),
          ],
        ),
        backgroundColor: const Color(0xFF1E293B),
        elevation: 0,
        actions: [
          if (_allDevices.length > 1)
            PopupMenuButton<PairedDevice>(
              key: const ValueKey('btn_switch_kid'),
              icon: const Icon(Icons.people_alt_outlined, color: Color(0xFF818CF8)),
              tooltip: strings.switchKid,
              onSelected: _switchDevice,
              itemBuilder: (context) => _allDevices.map((d) {
                final isSelected = d.deviceId == _currentDevice.deviceId;
                return PopupMenuItem<PairedDevice>(
                  value: d,
                  child: Row(
                    children: [
                      Icon(
                        isSelected ? Icons.check_circle_rounded : Icons.radio_button_unchecked_rounded,
                        color: isSelected ? const Color(0xFF10B981) : const Color(0xFF64748B),
                        size: 20,
                      ),
                      const SizedBox(width: 8),
                      Expanded(
                        child: Text(
                          d.name,
                          style: TextStyle(
                            color: isSelected ? Colors.white : const Color(0xFF94A3B8),
                            fontWeight: isSelected ? FontWeight.bold : FontWeight.normal,
                          ),
                        ),
                      ),
                    ],
                  ),
                );
              }).toList(),
            ),
          IconButton(
            key: const ValueKey('btn_devices_list'),
            visualDensity: VisualDensity.compact,
            icon: const Icon(Icons.devices_rounded, color: Color(0xFF818CF8)),
            tooltip: strings.devicesTitle,
            onPressed: () {
              Navigator.of(context).push(
                MaterialPageRoute(builder: (_) => const DeviceListScreen()),
              ).then((_) => _loadAllDevices());
            },
          ),
          IconButton(
            key: const ValueKey('btn_app_updates'),
            visualDensity: VisualDensity.compact,
            icon: const Icon(Icons.system_update_rounded, color: Color(0xFF818CF8)),
            tooltip: strings.updatesTitle,
            onPressed: () {
              final effectiveIp = (_volumeRepository.localIpAddress != null && _volumeRepository.localIpAddress!.isNotEmpty)
                  ? _volumeRepository.localIpAddress
                  : _currentDevice.localIpAddress;
              UpdaterService.showUpdateDialog(
                context,
                childIp: effectiveIp,
                onOpenManualP2p: () => _showP2PUpdateDialog(context, effectiveIp),
              );
            },
          ),
          IconButton(
            key: const ValueKey('btn_add_kid'),
            visualDensity: VisualDensity.compact,
            icon: const Icon(Icons.person_add_alt_1_rounded, color: Color(0xFF818CF8)),
            tooltip: strings.addKid,
            onPressed: _openAddKid,
          ),
          IconButton(
            visualDensity: VisualDensity.compact,
            icon: const Icon(Icons.delete_outline, color: Color(0xFFEF4444)),
            tooltip: strings.unpairTooltip,
            onPressed: () {
              showDialog(
                context: context,
                builder: (ctx) => AlertDialog(
                  backgroundColor: const Color(0xFF1E293B),
                  title: Text(strings.unpairDeviceTitle, style: const TextStyle(color: Colors.white)),
                  content: Text(
                    strings.unpairDeviceConfirm(_currentDevice.name),
                    style: const TextStyle(color: Color(0xFF94A3B8)),
                  ),
                  actions: [
                    TextButton(
                      child: Text(strings.cancel, style: const TextStyle(color: Colors.white)),
                      onPressed: () => Navigator.of(ctx).pop(),
                    ),
                    TextButton(
                      child: Text(strings.unpair, style: const TextStyle(color: Color(0xFFEF4444))),
                      onPressed: () async {
                        Navigator.of(ctx).pop();
                        final name = _currentDevice.name;
                        await _handleUnpair();
                        if (context.mounted) {
                          ScaffoldMessenger.of(context).showSnackBar(
                            SnackBar(content: Text(strings.deviceUnpaired(name))),
                          );
                        }
                      },
                    ),
                  ],
                ),
              );
            },
          ),
        ],
      ),
      body: Consumer<VolumeRepository>(
        builder: (context, repo, child) {
          final pauseRepo = _resolvePauseRepo(context, listen: true);
          final isOnline = repo.isConnected &&
              repo.lastSeen != null &&
              DateTime.now().difference(repo.lastSeen!).inMinutes < 2;

          return FadeTransition(
            opacity: _fadeAnimation,
            child: ScrollConfiguration(
              behavior: _ScrollBehavior(),
              child: SingleChildScrollView(
                padding: EdgeInsets.fromLTRB(
                  24,
                  24,
                  24,
                  24 + MediaQuery.paddingOf(context).bottom,
                ),
                child: Center(
                  child: ConstrainedBox(
                    constraints: const BoxConstraints(maxWidth: 800),
                    child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    // Header card
                    Container(
                      padding: const EdgeInsets.all(20),
                      decoration: BoxDecoration(
                        gradient: const LinearGradient(
                          colors: [Color(0xFF1E1B4B), Color(0xFF0F172A)],
                          begin: Alignment.topLeft,
                          end: Alignment.bottomRight,
                        ),
                        borderRadius: BorderRadius.circular(20),
                        border: Border.all(color: const Color(0xFF6366F1).withValues(alpha: 0.2)),
                        boxShadow: [
                          BoxShadow(
                            color: const Color(0xFF6366F1).withValues(alpha: 0.1),
                            blurRadius: 20,
                            spreadRadius: 2,
                          ),
                        ],
                      ),
                      child: Row(
                        children: [
                          Container(
                            padding: const EdgeInsets.all(12),
                            decoration: BoxDecoration(
                              color: const Color(0xFF6366F1).withValues(alpha: 0.1),
                              shape: BoxShape.circle,
                            ),
                            child: const Icon(Icons.person, color: Color(0xFF6366F1), size: 28),
                          ),
                          const SizedBox(width: 16),
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Row(
                                  children: [
                                    Expanded(
                                      child: Text(
                                        _currentDevice.name,
                                        style: const TextStyle(
                                          color: Colors.white,
                                          fontSize: 20,
                                          fontWeight: FontWeight.bold,
                                        ),
                                        overflow: TextOverflow.ellipsis,
                                      ),
                                    ),
                                    if (_allDevices.length > 1) ...[
                                      const SizedBox(width: 8),
                                      PopupMenuButton<PairedDevice>(
                                        key: const ValueKey('header_switch_kid'),
                                        tooltip: strings.switchKid,
                                        onSelected: _switchDevice,
                                        child: Container(
                                          padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
                                          decoration: BoxDecoration(
                                            color: const Color(0xFF6366F1).withValues(alpha: 0.2),
                                            borderRadius: BorderRadius.circular(8),
                                            border: Border.all(color: const Color(0xFF6366F1).withValues(alpha: 0.4)),
                                          ),
                                          child: Row(
                                            mainAxisSize: MainAxisSize.min,
                                            children: [
                                              Text(
                                                strings.switchKid,
                                                style: const TextStyle(
                                                  color: Color(0xFF818CF8),
                                                  fontSize: 12,
                                                  fontWeight: FontWeight.w600,
                                                ),
                                              ),
                                              const SizedBox(width: 4),
                                              const Icon(Icons.arrow_drop_down, color: Color(0xFF818CF8), size: 16),
                                            ],
                                          ),
                                        ),
                                        itemBuilder: (context) => _allDevices.map((d) {
                                          final isSelected = d.deviceId == _currentDevice.deviceId;
                                          return PopupMenuItem<PairedDevice>(
                                            value: d,
                                            child: Row(
                                              children: [
                                                Icon(
                                                  isSelected ? Icons.check_circle_rounded : Icons.radio_button_unchecked_rounded,
                                                  color: isSelected ? const Color(0xFF10B981) : const Color(0xFF64748B),
                                                  size: 20,
                                                ),
                                                const SizedBox(width: 8),
                                                Expanded(
                                                  child: Text(
                                                    d.name,
                                                    style: TextStyle(
                                                      color: isSelected ? Colors.white : const Color(0xFF94A3B8),
                                                      fontWeight: isSelected ? FontWeight.bold : FontWeight.normal,
                                                    ),
                                                  ),
                                                ),
                                              ],
                                            ),
                                          );
                                        }).toList(),
                                      ),
                                    ],
                                  ],
                                ),
                                const SizedBox(height: 4),
                                Wrap(
                                  spacing: 8,
                                  crossAxisAlignment: WrapCrossAlignment.center,
                                  children: [
                                    Container(
                                      width: 8,
                                      height: 8,
                                      decoration: BoxDecoration(
                                        color: isOnline ? const Color(0xFF10B981) : const Color(0xFFEF4444),
                                        shape: BoxShape.circle,
                                      ),
                                    ),
                                    Text(
                                      isOnline ? strings.connected : strings.offline,
                                      style: TextStyle(
                                        color: isOnline ? const Color(0xFF10B981) : const Color(0xFFEF4444),
                                        fontSize: 13,
                                        fontWeight: FontWeight.w600,
                                      ),
                                    ),
                                    Text(
                                      '(${VolumeRepository.getLastSeenText(repo.lastSeen, strings: strings)})',
                                      style: const TextStyle(
                                        color: Color(0xFF94A3B8),
                                        fontSize: 12,
                                      ),
                                    ),
                                    if (repo.volumeState.batteryLevel != null)
                                      BatteryBadge(
                                        key: const ValueKey(
                                          'header_battery_badge',
                                        ),
                                        batteryLevel:
                                            repo.volumeState.batteryLevel,
                                        isCharging: repo.volumeState.isCharging,
                                        compact: true,
                                      ),
                                  ],
                                ),
                              ],
                            ),
                          ),
                          _buildHeaderChatButton(context, repo, strings),
                          _isRefreshing
                              ? const Padding(
                                  padding: EdgeInsets.all(12),
                                  child: SizedBox(
                                    width: 24,
                                    height: 24,
                                    child: CircularProgressIndicator(
                                      strokeWidth: 2.5,
                                      color: Color(0xFF6366F1),
                                    ),
                                  ),
                                )
                              : IconButton(
                                  icon: const Icon(Icons.refresh, color: Color(0xFF94A3B8)),
                                  onPressed: _triggerRefresh,
                                ),
                        ],
                      ),
                    ),
                    const SizedBox(height: 16),

                    // Segmented Tab Switcher (Focus | Overview)
                    _buildDashboardTabSwitcher(strings),

                    const SizedBox(height: 20),

                    if (_selectedTabIndex == 0)
                      _buildFocusTab(context, repo, pauseRepo, strings)
                    else
                      _buildOverviewTab(context, repo, strings),
                  ],
                ),
              ),
            ),
          ),
        ),
          );
        },
      ),
    );
  }

  void _showP2PUpdateDialog(BuildContext context, String? localIpAddress) {
    showDialog(
      context: context,
      builder: (ctx) => _P2PUpdateDialog(
        initialLocalIp: localIpAddress,
        childFcmToken: _currentDevice.fcmToken,
        authToken: _currentDevice.token,
      ),
    );
  }
}

class _P2PUpdateDialog extends StatefulWidget {
  final String? initialLocalIp;
  final String childFcmToken;
  final String? authToken;

  const _P2PUpdateDialog({
    this.initialLocalIp,
    required this.childFcmToken,
    this.authToken,
  });

  @override
  State<_P2PUpdateDialog> createState() => _P2PUpdateDialogState();
}

class _P2PUpdateDialogState extends State<_P2PUpdateDialog> {
  late TextEditingController _ipController;
  late TextEditingController _pathController;
  bool _isUploading = false;
  bool _isPicking = false;
  double _progress = -1.0;
  String _statusMessage = '';
  bool _hasError = false;
  String? _selectedFileName;
  int? _selectedFileSize;

  @override
  void initState() {
    super.initState();
    _ipController = TextEditingController(text: widget.initialLocalIp ?? '');
    _pathController = TextEditingController();
    _checkDefaultApk();
  }

  void _checkDefaultApk() {
    if (kIsWeb) return;
    final candidates = [
      'build/child-app-release.apk',
      '/tmp/child-app-release.apk',
      '${Directory.systemTemp.path}/child-update.apk',
    ];
    for (final path in candidates) {
      final file = File(path);
      if (file.existsSync()) {
        _pathController.text = path;
        _selectedFileName = file.uri.pathSegments.isNotEmpty ? file.uri.pathSegments.last : 'child-update.apk';
        _selectedFileSize = file.lengthSync();
        break;
      }
    }
  }

  @override
  void dispose() {
    _ipController.dispose();
    _pathController.dispose();
    super.dispose();
  }

  String _formatFileSize(int? bytes, AppStrings strings) {
    if (bytes == null || bytes <= 0) return strings.unknownSize;
    if (bytes < 1024) return '$bytes B';
    if (bytes < 1024 * 1024) return '${(bytes / 1024).toStringAsFixed(1)} KB';
    return '${(bytes / (1024 * 1024)).toStringAsFixed(1)} MB';
  }

  Future<void> _pickApkFile() async {
    final strings = context.strings;
    if (kIsWeb) {
      setState(() {
        _hasError = true;
        _statusMessage = strings.p2pApkOnlyAndroidDesktop;
      });
      return;
    }
    setState(() {
      _isPicking = true;
      _hasError = false;
    });

    try {
      final updater = P2PUpdaterService();
      final result = await updater.pickApkFile();
      if (result != null) {
        final path = result['path'] as String?;
        final name = result['name'] as String?;
        final size = result['size'] as int?;

        if (path != null && path.isNotEmpty) {
          setState(() {
            _pathController.text = path;
            _selectedFileName = name ?? (File(path).existsSync() ? File(path).uri.pathSegments.last : 'update.apk');
            _selectedFileSize = size ?? (File(path).existsSync() ? File(path).lengthSync() : null);
            _statusMessage = strings.apkSelected(_selectedFileName!, _formatFileSize(_selectedFileSize, strings));
          });
        }
      }
    } catch (e) {
      setState(() {
        _hasError = true;
        _statusMessage = strings.filePickError(e);
      });
    } finally {
      if (mounted) {
        setState(() {
          _isPicking = false;
        });
      }
    }
  }

  Future<void> _startP2PUpdate() async {
    final strings = context.strings;
    if (kIsWeb) {
      setState(() {
        _hasError = true;
        _statusMessage = strings.p2pApkOnlyAndroidDesktop;
      });
      return;
    }
    final ip = _ipController.text.trim();
    if (ip.isEmpty) {
      setState(() {
        _hasError = true;
        _statusMessage = strings.enterChildIp;
      });
      return;
    }

    setState(() {
      _isUploading = true;
      _hasError = false;
      _progress = 0.0;
      _statusMessage = strings.preparingTransfer;
    });

    try {
      String apkPath = _pathController.text.trim();

      if (apkPath.isEmpty || !File(apkPath).existsSync()) {
        throw Exception(strings.noValidApk);
      }

      setState(() {
        _statusMessage = strings.sendingApkWifi(ip);
      });

      final updater = P2PUpdaterService();
      await updater.pushUpdateToChild(
        childLocalIp: ip,
        apkFilePath: apkPath,
        authToken: widget.authToken,
        onProgress: (p) {
          if (mounted) {
            setState(() {
              _progress = p;
              _statusMessage = strings.wifiTransferProgress((p * 100).toInt());
            });
          }
        },
      );

      if (mounted) {
        setState(() {
          _isUploading = false;
          _progress = 1.0;
          _statusMessage = strings.updateSuccess;
        });
      }
    } catch (e) {
      if (mounted) {
        setState(() {
          _isUploading = false;
          _hasError = true;
          _statusMessage = '${strings.errorPrefix}$e';
        });
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final strings = context.strings;

    return AlertDialog(
      backgroundColor: const Color(0xFF1E293B),
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(20)),
      title: Row(
        children: [
          const Icon(Icons.wifi_protected_setup, color: Color(0xFF10B981)),
          const SizedBox(width: 10),
          Text(
            strings.p2pUpdateTitle,
            style: const TextStyle(color: Colors.white, fontSize: 18, fontWeight: FontWeight.bold),
          ),
        ],
      ),
      content: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              strings.p2pUpdateDesc,
              style: const TextStyle(color: Color(0xFF94A3B8), fontSize: 13, height: 1.4),
            ),
            const SizedBox(height: 18),

            Text(
              strings.childIpLabel,
              style: const TextStyle(color: Colors.white, fontSize: 12, fontWeight: FontWeight.w600),
            ),
            const SizedBox(height: 6),
            TextField(
              controller: _ipController,
              enabled: !_isUploading,
              style: const TextStyle(color: Colors.white, fontSize: 14),
              decoration: InputDecoration(
                filled: true,
                fillColor: const Color(0xFF0F172A),
                hintText: strings.childIpHint,
                hintStyle: const TextStyle(color: Color(0xFF64748B)),
                prefixIcon: const Icon(Icons.lan, color: Color(0xFF6366F1), size: 18),
                contentPadding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
                border: OutlineInputBorder(
                  borderRadius: BorderRadius.circular(10),
                  borderSide: const BorderSide(color: Color(0xFF334155)),
                ),
                enabledBorder: OutlineInputBorder(
                  borderRadius: BorderRadius.circular(10),
                  borderSide: const BorderSide(color: Color(0xFF334155)),
                ),
              ),
            ),
            const SizedBox(height: 14),

            Text(
              strings.apkFileLabel,
              style: const TextStyle(color: Colors.white, fontSize: 12, fontWeight: FontWeight.w600),
            ),
            const SizedBox(height: 6),
            TextField(
              controller: _pathController,
              enabled: !_isUploading && !_isPicking,
              style: const TextStyle(color: Colors.white, fontSize: 13),
              decoration: InputDecoration(
                filled: true,
                fillColor: const Color(0xFF0F172A),
                hintText: strings.apkFileHint,
                hintStyle: const TextStyle(color: Color(0xFF64748B)),
                prefixIcon: const Icon(Icons.folder_zip_outlined, color: Color(0xFF94A3B8), size: 18),
                suffixIcon: IconButton(
                  tooltip: strings.selectApkTooltip,
                  icon: _isPicking
                      ? const SizedBox(
                          width: 16,
                          height: 16,
                          child: CircularProgressIndicator(strokeWidth: 2, color: Color(0xFF38BDF8)),
                        )
                      : const Icon(Icons.file_open, color: Color(0xFF38BDF8), size: 20),
                  onPressed: _isUploading || _isPicking ? null : _pickApkFile,
                ),
                contentPadding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
                border: OutlineInputBorder(
                  borderRadius: BorderRadius.circular(10),
                  borderSide: const BorderSide(color: Color(0xFF334155)),
                ),
                enabledBorder: OutlineInputBorder(
                  borderRadius: BorderRadius.circular(10),
                  borderSide: const BorderSide(color: Color(0xFF334155)),
                ),
              ),
            ),
            const SizedBox(height: 8),

            SizedBox(
              width: double.infinity,
              child: OutlinedButton.icon(
                onPressed: _isUploading || _isPicking ? null : _pickApkFile,
                icon: const Icon(Icons.add_to_drive, size: 18, color: Color(0xFF38BDF8)),
                label: Text(
                  _isPicking ? strings.selectingFile : strings.selectApkButton,
                  style: const TextStyle(color: Color(0xFF38BDF8), fontSize: 13, fontWeight: FontWeight.w600),
                ),
                style: OutlinedButton.styleFrom(
                  side: const BorderSide(color: Color(0xFF0284C7), width: 1.2),
                  backgroundColor: const Color(0xFF0284C7).withValues(alpha: 0.12),
                  padding: const EdgeInsets.symmetric(vertical: 10, horizontal: 12),
                  shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(10)),
                ),
              ),
            ),

            if (_selectedFileName != null) ...[
              const SizedBox(height: 8),
              Container(
                padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
                decoration: BoxDecoration(
                  color: const Color(0xFF10B981).withValues(alpha: 0.12),
                  borderRadius: BorderRadius.circular(8),
                  border: Border.all(color: const Color(0xFF10B981).withValues(alpha: 0.35)),
                ),
                child: Row(
                  children: [
                    const Icon(Icons.check_circle_outline, color: Color(0xFF10B981), size: 16),
                    const SizedBox(width: 8),
                    Expanded(
                      child: Text(
                        '$_selectedFileName (${_formatFileSize(_selectedFileSize, strings)})',
                        style: const TextStyle(color: Color(0xFF6EE7B7), fontSize: 12, fontWeight: FontWeight.w500),
                        overflow: TextOverflow.ellipsis,
                      ),
                    ),
                  ],
                ),
              ),
            ],

            if (_progress >= 0.0) ...[
              const SizedBox(height: 18),
              LinearProgressIndicator(
                value: _progress,
                backgroundColor: const Color(0xFF0F172A),
                color: _hasError ? const Color(0xFFEF4444) : const Color(0xFF10B981),
                minHeight: 6,
                borderRadius: BorderRadius.circular(3),
              ),
            ],

            if (_statusMessage.isNotEmpty) ...[
              const SizedBox(height: 12),
              Text(
                _statusMessage,
                style: TextStyle(
                  color: _hasError
                      ? const Color(0xFFEF4444)
                      : (_progress >= 1.0 ? const Color(0xFF10B981) : const Color(0xFF94A3B8)),
                  fontSize: 12,
                  fontWeight: FontWeight.w500,
                ),
              ),
            ],
          ],
        ),
      ),
      actions: [
        TextButton(
          onPressed: _isUploading ? null : () => Navigator.of(context).pop(),
          child: Text(strings.close, style: const TextStyle(color: Color(0xFF94A3B8))),
        ),
        ElevatedButton.icon(
          onPressed: _isUploading ? null : _startP2PUpdate,
          icon: _isUploading
              ? const SizedBox(
                  width: 14,
                  height: 14,
                  child: CircularProgressIndicator(strokeWidth: 2, color: Colors.white),
                )
              : const Icon(Icons.send_rounded, size: 16),
          label: Text(_isUploading ? strings.transferring : strings.transferUpdate),
          style: ElevatedButton.styleFrom(
            backgroundColor: const Color(0xFF10B981),
            foregroundColor: Colors.white,
            shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(10)),
          ),
        ),
      ],
    );
  }
}
