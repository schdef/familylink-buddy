import 'dart:async';
import 'dart:convert';
import 'dart:io' show Platform;
import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:http/http.dart' as http;
import 'package:shared_preferences/shared_preferences.dart';
import '../alarm_clock/alarm_clock_repository.dart';
import '../app_limits/app_limits_repository.dart';
import '../bedtime/bedtime_repository.dart';
import '../comms/chat_notification_service.dart';
import '../l10n/app_strings.dart';
import '../pairing/pairing_repository.dart';
import '../time_bank/time_bank_repository.dart';
import '../updater/updater_service.dart';

/// Summary metadata parsed from a validated settings backup JSON bundle.
class BackupPreview {
  final int schemaVersion;
  final DateTime createdAt;
  final String appVersion;
  final int deviceCount;
  final List<String> deviceNames;
  final int categoryCount;

  const BackupPreview({
    required this.schemaVersion,
    required this.createdAt,
    required this.appVersion,
    required this.deviceCount,
    required this.deviceNames,
    required this.categoryCount,
  });
}

/// Result of creating a backup bundle in memory.
class BackupBundle {
  final String json;
  final BackupPreview preview;

  const BackupBundle({
    required this.json,
    required this.preview,
  });
}

/// Result of picking and validating a backup file before restoring.
class PickedBackupFile {
  final String fileName;
  final BackupPreview preview;
  final String rawJson;

  const PickedBackupFile({
    required this.fileName,
    required this.preview,
    required this.rawJson,
  });
}

/// Result of writing a backup snapshot.
class BackupWriteResult {
  final bool success;
  final String fileName;
  final String? pathOrUri;
  final int rotatedDeleted;
  final String? error;

  const BackupWriteResult({
    required this.success,
    required this.fileName,
    this.pathOrUri,
    this.rotatedDeleted = 0,
    this.error,
  });
}

/// Result of restoring settings from a validated backup JSON bundle.
class RestoreResult {
  final int restoredDeviceCount;
  final int syncedOnlineCount;

  const RestoreResult({
    required this.restoredDeviceCount,
    required this.syncedOnlineCount,
  });
}

/// Platform storage abstraction for native Android SAF / local backups.
abstract class BackupPlatformAdapter {
  Future<Map<String, String>?> pickBackupFolder();

  Future<Map<String, dynamic>> writeBackupFile({
    required String fileName,
    required String content,
    String? treeUri,
    int maxKeep = 7,
  });

  Future<List<Map<String, dynamic>>> listBackupFiles({String? treeUri});

  Future<String> readBackupFile(String uriOrPath);

  Future<Map<String, dynamic>?> exportBackupFile({
    required String fileName,
    required String content,
  });

  Future<Map<String, String>?> pickAndReadBackupFile();
}

/// Default [BackupPlatformAdapter] backed by `MethodChannel('com.familylink.buddy.parent/backup')`.
class MethodChannelBackupPlatformAdapter implements BackupPlatformAdapter {
  static const String defaultChannelName = 'com.familylink.buddy.parent/backup';

  final MethodChannel _channel;

  const MethodChannelBackupPlatformAdapter([
    MethodChannel? channel,
  ]) : _channel = channel ?? const MethodChannel(defaultChannelName);

  @override
  Future<Map<String, String>?> pickBackupFolder() async {
    final result = await _channel.invokeMethod<dynamic>('pickBackupFolder');
    if (result == null) return null;
    if (result is Map) {
      return {
        'uri': result['uri']?.toString() ?? '',
        'displayName': result['displayName']?.toString() ?? '',
      };
    }
    return null;
  }

  @override
  Future<Map<String, dynamic>> writeBackupFile({
    required String fileName,
    required String content,
    String? treeUri,
    int maxKeep = 7,
  }) async {
    final result = await _channel.invokeMethod<dynamic>('writeBackupFile', {
      'fileName': fileName,
      'content': content,
      'treeUri': (treeUri != null && treeUri.isNotEmpty) ? treeUri : null,
      'maxKeep': maxKeep,
    });
    if (result is Map) {
      return Map<String, dynamic>.from(result);
    }
    return const {'success': false};
  }

  @override
  Future<List<Map<String, dynamic>>> listBackupFiles({String? treeUri}) async {
    final result = await _channel.invokeMethod<dynamic>('listBackupFiles', {
      'treeUri': (treeUri != null && treeUri.isNotEmpty) ? treeUri : null,
    });
    if (result is List) {
      return result
          .whereType<Map>()
          .map((e) => Map<String, dynamic>.from(e))
          .toList();
    }
    return const [];
  }

  @override
  Future<String> readBackupFile(String uriOrPath) async {
    final result = await _channel.invokeMethod<String>('readBackupFile', {
      'uriOrPath': uriOrPath,
    });
    return result ?? '';
  }

  @override
  Future<Map<String, dynamic>?> exportBackupFile({
    required String fileName,
    required String content,
  }) async {
    final result = await _channel.invokeMethod<dynamic>('exportBackupFile', {
      'fileName': fileName,
      'content': content,
    });
    if (result == null) return null;
    if (result is Map) {
      return Map<String, dynamic>.from(result);
    }
    return null;
  }

  @override
  Future<Map<String, String>?> pickAndReadBackupFile() async {
    final result =
        await _channel.invokeMethod<dynamic>('pickAndReadBackupFile');
    if (result == null) return null;
    if (result is Map) {
      return {
        'fileName': result['fileName']?.toString() ?? 'backup.json',
        'content': result['content']?.toString() ?? '',
      };
    }
    return null;
  }
}

/// Manages daily automatic local/SAF backups, manual export, and validated restore
/// of all local parent app settings and per-device cached rules.
class SettingsBackupService extends ChangeNotifier {
  static const int currentSchemaVersion = 1;
  static const int defaultMaxKeepDays = 7;

  // Backup preference keys
  static const String keyAutoDailyEnabled = 'backup_auto_daily_enabled';
  static const String keyFolderUri = 'backup_folder_uri';
  static const String keyFolderLabel = 'backup_folder_label';
  static const String keyLastDate = 'backup_last_date';
  static const String keyLastTimestampMs = 'backup_last_timestamp_ms';
  static const String keyLastFileName = 'backup_last_file_name';
  static const String keyLastError = 'backup_last_error';
  static const String keyLocalLatestSnapshot = 'backup_local_latest_snapshot';

  // Existing app preference keys included in backups
  static const String _keyLanguageOverride = 'app_language_override';
  static const String _keyDeviceId = 'paired_device_id';
  static const String _keyDeviceName = 'paired_device_name';
  static const String _keyDeviceToken = 'paired_device_token';
  static const String _keyLastSeen = 'paired_device_last_seen';
  static const String _keyDeviceIp = 'paired_device_ip';
  static const String _keyDevicePort = 'paired_device_port';
  static const String _keyDevicesList = 'paired_devices_list';

  final BackupPlatformAdapter _platformAdapter;
  final DateTime Function() _clock;
  final ChatNotificationService _chatNotificationService;
  final SharedPreferences? _injectedPrefs;
  final bool? _useNativeStorageOverride;

  bool _isLoaded = false;
  bool _isBusy = false;
  bool _dailyBackupInFlight = false;
  bool _isDisposed = false;

  bool _autoDailyEnabled = true;
  String _folderUri = '';
  String _folderLabel = '';
  String _lastBackupDate = '';
  int _lastBackupTimestampMs = 0;
  String _lastBackupFileName = '';
  String _lastError = '';

  SettingsBackupService({
    MethodChannel? channel,
    BackupPlatformAdapter? platformAdapter,
    DateTime Function()? clock,
    ChatNotificationService? chatNotificationService,
    SharedPreferences? prefs,
    bool? useNativeStorage,
  })  : _platformAdapter = platformAdapter ??
            MethodChannelBackupPlatformAdapter(channel),
        _clock = clock ?? DateTime.now,
        _chatNotificationService =
            chatNotificationService ?? ChatNotificationService.instance,
        _injectedPrefs = prefs,
        _useNativeStorageOverride = useNativeStorage ??
            ((platformAdapter != null || channel != null) ? true : null);

  bool get isLoaded => _isLoaded;
  bool get isBusy => _isBusy;
  bool get autoDailyEnabled => _autoDailyEnabled;
  String get folderUri => _folderUri;
  String get folderLabel => _folderLabel;
  bool get hasCustomFolder => _folderUri.isNotEmpty;
  String get lastBackupDate => _lastBackupDate;
  int get lastBackupTimestampMs => _lastBackupTimestampMs;
  DateTime? get lastBackupDateTime => _lastBackupTimestampMs > 0
      ? DateTime.fromMillisecondsSinceEpoch(_lastBackupTimestampMs)
      : null;
  String get lastBackupFileName => _lastBackupFileName;
  String get lastError => _lastError;

  bool get usesNativeStorage =>
      _useNativeStorageOverride ?? (!kIsWeb && Platform.isAndroid);

  Future<SharedPreferences> _getPrefs() async {
    return _injectedPrefs ?? await SharedPreferences.getInstance();
  }

  /// Formats a [DateTime] as `YYYY-MM-DD`.
  static String formatDateYmd(DateTime dt) {
    final y = dt.year.toString().padLeft(4, '0');
    final m = dt.month.toString().padLeft(2, '0');
    final d = dt.day.toString().padLeft(2, '0');
    return '$y-$m-$d';
  }

  /// Builds the rotating daily backup filename for [date].
  static String dailyFileNameFor(DateTime date) =>
      'familylink-backup-${formatDateYmd(date)}.json';

  /// Loads persisted backup preferences into memory.
  Future<void> loadPreferences() async {
    final prefs = await _getPrefs();
    _autoDailyEnabled = prefs.getBool(keyAutoDailyEnabled) ?? true;
    _folderUri = prefs.getString(keyFolderUri) ?? '';
    _folderLabel = prefs.getString(keyFolderLabel) ?? '';
    _lastBackupDate = prefs.getString(keyLastDate) ?? '';
    _lastBackupTimestampMs = prefs.getInt(keyLastTimestampMs) ?? 0;
    _lastBackupFileName = prefs.getString(keyLastFileName) ?? '';
    _lastError = prefs.getString(keyLastError) ?? '';
    _isLoaded = true;
    notifyListeners();
  }

  Future<void> setAutoDailyEnabled(bool enabled) async {
    final prefs = await _getPrefs();
    _autoDailyEnabled = enabled;
    await prefs.setBool(keyAutoDailyEnabled, enabled);
    notifyListeners();
  }

  /// Opens the Android SAF folder picker and persists the selected folder URI.
  /// Returns the readable folder label, or `null` if cancelled or unsupported.
  Future<String?> pickBackupFolder() async {
    if (!usesNativeStorage) return null;
    try {
      final result = await _platformAdapter.pickBackupFolder();
      if (result == null) return null;
      final uri = (result['uri'] ?? '').trim();
      if (uri.isEmpty) return null;
      final label = (result['displayName'] ?? '').trim();
      final prefs = await _getPrefs();
      _folderUri = uri;
      _folderLabel = label.isNotEmpty ? label : uri;
      await prefs.setString(keyFolderUri, _folderUri);
      await prefs.setString(keyFolderLabel, _folderLabel);
      notifyListeners();
      return _folderLabel;
    } on MissingPluginException {
      return null;
    } on PlatformException catch (e) {
      _lastError = e.message ?? e.code;
      notifyListeners();
      rethrow;
    }
  }

  /// Clears any custom SAF backup folder and reverts to the app's default backup directory.
  Future<void> clearBackupFolder() async {
    final prefs = await _getPrefs();
    _folderUri = '';
    _folderLabel = '';
    await prefs.remove(keyFolderUri);
    await prefs.remove(keyFolderLabel);
    notifyListeners();
  }

  List<Map<String, dynamic>> _readPairedDevicesRaw(SharedPreferences prefs) {
    final rawList = prefs.getString(_keyDevicesList);
    if (rawList != null && rawList.isNotEmpty) {
      try {
        final decoded = jsonDecode(rawList);
        if (decoded is List && decoded.isNotEmpty) {
          return decoded
              .whereType<Map>()
              .map((e) => Map<String, dynamic>.from(e))
              .toList();
        }
      } catch (_) {}
    }

    final token = prefs.getString(_keyDeviceToken);
    if (token != null && token.isNotEmpty) {
      final single = PairedDevice(
        id: prefs.getString(_keyDeviceId) ?? token,
        name: prefs.getString(_keyDeviceName) ?? AppStrings.current.defaultChildName,
        token: token,
        localIpAddress: prefs.getString(_keyDeviceIp),
        port: prefs.getInt(_keyDevicePort) ?? 8085,
        lastSeen: DateTime.fromMillisecondsSinceEpoch(
          prefs.getInt(_keyLastSeen) ?? 0,
        ),
      );
      return [single.toJson()];
    }
    return [];
  }

  List<String>? _readBlacklistForToken(SharedPreferences prefs, String token) {
    final key = AppLimitsRepository.blacklistKey(token);
    final asList = prefs.getStringList(key);
    if (asList != null) return List<String>.from(asList);
    final asString = prefs.getString(key);
    if (asString != null && asString.isNotEmpty) {
      try {
        final decoded = jsonDecode(asString);
        if (decoded is List) {
          return decoded.map((e) => e.toString()).toList();
        }
      } catch (_) {}
    }
    return null;
  }

  dynamic _tryDecodeJsonString(SharedPreferences prefs, String key) {
    final raw = prefs.getString(key);
    if (raw == null || raw.isEmpty) return null;
    try {
      return jsonDecode(raw);
    } catch (_) {
      return null;
    }
  }

  /// Creates the schemaVersion 1 backup bundle JSON and its preview metadata.
  Future<BackupBundle> createBackupBundle() async {
    final prefs = await _getPrefs();
    final now = _clock();
    final languageOverride = prefs.getString(_keyLanguageOverride);

    bool bgNotificationsEnabled = true;
    try {
      bgNotificationsEnabled =
          await _chatNotificationService.isBackgroundMonitoringEnabled();
    } catch (_) {
      bgNotificationsEnabled = true;
    }

    final activeDeviceId = prefs.getString(_keyDeviceId);
    final pairedDevices = _readPairedDevicesRaw(prefs);

    final deviceSettings = <String, Map<String, dynamic>>{};
    final deviceNames = <String>[];
    int totalCategories = 0;

    for (final rawDev in pairedDevices) {
      final token = (rawDev['token'] ?? rawDev['fcmToken'] ?? '')
          .toString()
          .trim();
      final name = (rawDev['name'] ?? '').toString().trim();
      if (name.isNotEmpty) {
        deviceNames.add(name);
      }
      if (token.isEmpty) continue;

      final entry = <String, dynamic>{};

      final blacklist = _readBlacklistForToken(prefs, token);
      if (blacklist != null) {
        entry['blacklist'] = blacklist;
      }

      final categories = _tryDecodeJsonString(
        prefs,
        AppLimitsRepository.categoriesKey(token),
      );
      if (categories is List) {
        entry['categories'] = categories;
        totalCategories += categories.length;
      }

      final bedtime = _tryDecodeJsonString(
        prefs,
        BedtimeRepository.cacheKey(token),
      );
      if (bedtime is Map) {
        entry['bedtimeSchedule'] = Map<String, dynamic>.from(bedtime);
      }

      final alarmClock = _tryDecodeJsonString(
        prefs,
        AlarmClockRepository.cacheKey(token),
      );
      if (alarmClock is Map) {
        entry['alarmClock'] = Map<String, dynamic>.from(alarmClock);
      }

      final timeBank = _tryDecodeJsonString(
        prefs,
        TimeBankRepository.stateKey(token),
      );
      if (timeBank is Map) {
        entry['timeBank'] = Map<String, dynamic>.from(timeBank);
      }

      deviceSettings[token] = entry;
    }

    final bundleMap = <String, dynamic>{
      'schemaVersion': currentSchemaVersion,
      'createdAt': now.toUtc().toIso8601String(),
      'appVersion': UpdaterService.currentVersion,
      'languageOverride': languageOverride,
      'backgroundNotificationsEnabled': bgNotificationsEnabled,
      'activeDeviceId': activeDeviceId,
      'pairedDevices': pairedDevices,
      'deviceSettings': deviceSettings,
    };

    const encoder = JsonEncoder.withIndent('  ');
    final jsonString = encoder.convert(bundleMap);

    final preview = BackupPreview(
      schemaVersion: currentSchemaVersion,
      createdAt: now,
      appVersion: UpdaterService.currentVersion,
      deviceCount: pairedDevices.length,
      deviceNames: deviceNames,
      categoryCount: totalCategories,
    );

    return BackupBundle(json: jsonString, preview: preview);
  }

  /// Convenience wrapper returning only the formatted backup JSON string.
  Future<String> createBackupJson() async {
    final bundle = await createBackupBundle();
    return bundle.json;
  }

  /// Validates a backup JSON payload and extracts its [BackupPreview].
  /// Throws [FormatException] if JSON or schema is invalid.
  static BackupPreview parseAndValidateBackup(String jsonStr) {
    if (jsonStr.trim().isEmpty) {
      throw const FormatException('Backup file is empty.');
    }

    final dynamic decoded;
    try {
      decoded = jsonDecode(jsonStr);
    } catch (e) {
      throw FormatException('Invalid JSON syntax: $e');
    }

    if (decoded is! Map) {
      throw const FormatException('Backup root must be a JSON object.');
    }
    final map = Map<String, dynamic>.from(decoded);

    final rawSchema = map['schemaVersion'];
    final schemaVersion = rawSchema is num ? rawSchema.toInt() : null;
    if (schemaVersion != currentSchemaVersion) {
      throw FormatException(
        'Unsupported backup schemaVersion: $rawSchema (expected $currentSchemaVersion).',
      );
    }

    final createdAtRaw = map['createdAt'];
    if (createdAtRaw is! String || createdAtRaw.trim().isEmpty) {
      throw const FormatException('Backup is missing a valid createdAt timestamp.');
    }
    final createdAt = DateTime.tryParse(createdAtRaw);
    if (createdAt == null) {
      throw FormatException('Invalid createdAt timestamp: $createdAtRaw');
    }

    final rawDevices = map['pairedDevices'];
    if (rawDevices is! List) {
      throw const FormatException('Backup pairedDevices must be a JSON array.');
    }

    final deviceNames = <String>[];
    for (final item in rawDevices) {
      if (item is! Map) {
        throw const FormatException('Each entry in pairedDevices must be an object.');
      }
      final token = (item['token'] ?? item['fcmToken'] ?? '').toString().trim();
      if (token.isEmpty) {
        throw const FormatException('Paired device entry is missing token.');
      }
      final name = (item['name'] ?? '').toString().trim();
      if (name.isNotEmpty) {
        deviceNames.add(name);
      }
    }

    final rawSettings = map['deviceSettings'];
    if (rawSettings != null && rawSettings is! Map) {
      throw const FormatException('Backup deviceSettings must be a JSON object.');
    }

    int categoryCount = 0;
    if (rawSettings is Map) {
      for (final value in rawSettings.values) {
        if (value is! Map) {
          throw const FormatException(
            'Each deviceSettings entry must be a JSON object.',
          );
        }
        final cats = value['categories'];
        if (cats != null && cats is! List) {
          throw const FormatException('Device categories must be a JSON array.');
        }
        if (cats is List) {
          categoryCount += cats.length;
        }
        final blacklist = value['blacklist'];
        if (blacklist != null && blacklist is! List) {
          throw const FormatException('Device blacklist must be a JSON array.');
        }
      }
    }

    final appVersion = (map['appVersion']?.toString().trim().isNotEmpty == true)
        ? map['appVersion'].toString().trim()
        : UpdaterService.currentVersion;

    return BackupPreview(
      schemaVersion: schemaVersion!,
      createdAt: createdAt.toLocal(),
      appVersion: appVersion,
      deviceCount: rawDevices.length,
      deviceNames: deviceNames,
      categoryCount: categoryCount,
    );
  }

  /// Creates and persists a backup snapshot right now.
  Future<BackupWriteResult> runBackupNow({
    int maxKeep = defaultMaxKeepDays,
  }) async {
    if (!_isLoaded) {
      await loadPreferences();
    }
    _isBusy = true;
    notifyListeners();

    final now = _clock();
    final dateStr = formatDateYmd(now);
    final fileName = dailyFileNameFor(now);

    try {
      final bundle = await createBackupBundle();
      final prefs = await _getPrefs();

      String? writtenPath;
      int rotatedDeleted = 0;

      if (usesNativeStorage) {
        try {
          final resp = await _platformAdapter.writeBackupFile(
            fileName: fileName,
            content: bundle.json,
            treeUri: _folderUri.isNotEmpty ? _folderUri : null,
            maxKeep: maxKeep,
          );
          if (resp['success'] != true) {
            throw PlatformException(
              code: 'WRITE_FAILED',
              message: resp['error']?.toString() ?? 'Native backup write failed.',
            );
          }
          writtenPath = resp['path']?.toString();
          rotatedDeleted = (resp['rotatedDeleted'] as num?)?.toInt() ?? 0;
        } on MissingPluginException {
          // Graceful fallback in non-Android/unit-test environments without handler.
          await prefs.setString(keyLocalLatestSnapshot, bundle.json);
          writtenPath = keyLocalLatestSnapshot;
        }
      } else {
        // Web / non-Android fallback: store latest snapshot in SharedPreferences.
        await prefs.setString(keyLocalLatestSnapshot, bundle.json);
        writtenPath = keyLocalLatestSnapshot;
      }

      _lastBackupDate = dateStr;
      _lastBackupTimestampMs = now.millisecondsSinceEpoch;
      _lastBackupFileName = fileName;
      _lastError = '';

      await prefs.setString(keyLastDate, _lastBackupDate);
      await prefs.setInt(keyLastTimestampMs, _lastBackupTimestampMs);
      await prefs.setString(keyLastFileName, _lastBackupFileName);
      await prefs.remove(keyLastError);

      return BackupWriteResult(
        success: true,
        fileName: fileName,
        pathOrUri: writtenPath,
        rotatedDeleted: rotatedDeleted,
      );
    } catch (e) {
      final errorMsg = e is PlatformException ? (e.message ?? e.code) : e.toString();
      _lastError = errorMsg;
      try {
        final prefs = await _getPrefs();
        await prefs.setString(keyLastError, _lastError);
      } catch (_) {}
      return BackupWriteResult(
        success: false,
        fileName: fileName,
        error: errorMsg,
      );
    } finally {
      _isBusy = false;
      notifyListeners();
    }
  }

  /// Runs a silent daily backup once per calendar day when [autoDailyEnabled] is true.
  /// Returns `true` if a new backup was written, `false` if skipped or failed.
  Future<bool> maybeRunDailyBackup() async {
    if (_dailyBackupInFlight) return false;
    _dailyBackupInFlight = true;
    try {
      if (!_isLoaded) {
        await loadPreferences();
      }
      if (!_autoDailyEnabled) return false;

      final todayStr = formatDateYmd(_clock());
      if (_lastBackupDate == todayStr) return false;

      final result = await runBackupNow();
      return result.success;
    } catch (e) {
      debugPrint('SettingsBackupService.maybeRunDailyBackup error: $e');
      return false;
    } finally {
      _dailyBackupInFlight = false;
    }
  }

  /// Opens the Android system "Save as" picker (`ACTION_CREATE_DOCUMENT`) to export a copy.
  /// Returns `true` if exported, `false` if cancelled.
  Future<bool> exportBackupCopy() async {
    if (!_isLoaded) {
      await loadPreferences();
    }
    final bundle = await createBackupBundle();
    final fileName = dailyFileNameFor(_clock());

    if (!usesNativeStorage) {
      final prefs = await _getPrefs();
      await prefs.setString(keyLocalLatestSnapshot, bundle.json);
      return true;
    }

    try {
      final res = await _platformAdapter.exportBackupFile(
        fileName: fileName,
        content: bundle.json,
      );
      if (res == null) return false;
      return res['success'] == true;
    } on MissingPluginException {
      return false;
    }
  }

  /// Opens the Android system file picker (`ACTION_OPEN_DOCUMENT`) and validates the chosen JSON.
  /// Returns `null` if the user cancelled; throws [FormatException] if the file is invalid.
  Future<PickedBackupFile?> pickBackupForRestore() async {
    if (!usesNativeStorage) {
      final prefs = await _getPrefs();
      final fallback = prefs.getString(keyLocalLatestSnapshot);
      if (fallback == null || fallback.isEmpty) return null;
      final preview = parseAndValidateBackup(fallback);
      return PickedBackupFile(
        fileName: _lastBackupFileName.isNotEmpty
            ? _lastBackupFileName
            : 'local-backup.json',
        preview: preview,
        rawJson: fallback,
      );
    }

    try {
      final picked = await _platformAdapter.pickAndReadBackupFile();
      if (picked == null) return null;
      final fileName = (picked['fileName'] ?? 'backup.json').trim();
      final rawJson = picked['content'] ?? '';
      final preview = parseAndValidateBackup(rawJson);
      return PickedBackupFile(
        fileName: fileName.isNotEmpty ? fileName : 'backup.json',
        preview: preview,
        rawJson: rawJson,
      );
    } on MissingPluginException {
      return null;
    }
  }

  /// Restores all local preferences and per-device settings from a validated backup JSON string.
  /// Optionally pushes restored rules to any reachable online child device over LAN.
  Future<RestoreResult> restoreFromBackupJson(
    String rawJson, {
    bool syncOnlineDevices = true,
    http.Client? client,
  }) async {
    // Validate strictly before mutating any persisted state.
    parseAndValidateBackup(rawJson);

    final map = Map<String, dynamic>.from(jsonDecode(rawJson) as Map);
    final prefs = await _getPrefs();

    // 1. Restore paired devices list & active device keys
    final rawDevices = (map['pairedDevices'] as List)
        .map((e) => Map<String, dynamic>.from(e as Map))
        .toList();
    final restoredDevices = rawDevices.map(PairedDevice.fromJson).toList();
    final activeDeviceId = map['activeDeviceId']?.toString().trim();

    if (restoredDevices.isNotEmpty) {
      await prefs.setString(
        _keyDevicesList,
        jsonEncode(restoredDevices.map((d) => d.toJson()).toList()),
      );
      PairedDevice active = restoredDevices.first;
      if (activeDeviceId != null && activeDeviceId.isNotEmpty) {
        for (final d in restoredDevices) {
          if (d.id == activeDeviceId || d.token == activeDeviceId) {
            active = d;
            break;
          }
        }
      }
      await prefs.setString(_keyDeviceId, active.id);
      await prefs.setString(_keyDeviceName, active.name);
      await prefs.setString(_keyDeviceToken, active.token);
      await prefs.setInt(_keyLastSeen, active.lastSeen.millisecondsSinceEpoch);
      if (active.localIpAddress != null && active.localIpAddress!.isNotEmpty) {
        await prefs.setString(_keyDeviceIp, active.localIpAddress!);
      } else {
        await prefs.remove(_keyDeviceIp);
      }
      await prefs.setInt(_keyDevicePort, active.port);
    } else {
      await prefs.remove(_keyDevicesList);
      await prefs.remove(_keyDeviceId);
      await prefs.remove(_keyDeviceName);
      await prefs.remove(_keyDeviceToken);
      await prefs.remove(_keyLastSeen);
      await prefs.remove(_keyDeviceIp);
      await prefs.remove(_keyDevicePort);
    }

    // 2. Restore per-device settings
    final rawDeviceSettings = map['deviceSettings'] is Map
        ? Map<String, dynamic>.from(map['deviceSettings'] as Map)
        : <String, dynamic>{};

    for (final entry in rawDeviceSettings.entries) {
      final token = entry.key.trim();
      if (token.isEmpty || entry.value is! Map) continue;
      final settings = Map<String, dynamic>.from(entry.value as Map);

      final blacklist = settings['blacklist'];
      if (blacklist is List) {
        await prefs.setStringList(
          AppLimitsRepository.blacklistKey(token),
          blacklist.map((e) => e.toString()).toList(),
        );
      }

      final categories = settings['categories'];
      if (categories is List) {
        await prefs.setString(
          AppLimitsRepository.categoriesKey(token),
          jsonEncode(categories),
        );
      }

      final bedtime = settings['bedtimeSchedule'];
      if (bedtime is Map) {
        await prefs.setString(
          BedtimeRepository.cacheKey(token),
          jsonEncode(bedtime),
        );
      }

      final alarmClock = settings['alarmClock'];
      if (alarmClock is Map) {
        await prefs.setString(
          AlarmClockRepository.cacheKey(token),
          jsonEncode(alarmClock),
        );
      }

      final timeBank = settings['timeBank'];
      if (timeBank is Map) {
        await prefs.setString(
          TimeBankRepository.stateKey(token),
          jsonEncode(timeBank),
        );
      }
    }

    // 3. Restore language override & reload locale
    final langRaw = map['languageOverride']?.toString().trim();
    if (langRaw != null && langRaw.isNotEmpty) {
      await prefs.setString(_keyLanguageOverride, langRaw);
    } else {
      await prefs.remove(_keyLanguageOverride);
      AppStrings.manualLocale = null;
    }
    await AppStrings.loadSavedLocale();

    // 4. Restore background monitoring flag & sync monitored devices
    if (map['backgroundNotificationsEnabled'] is bool) {
      try {
        await _chatNotificationService.setBackgroundMonitoringEnabled(
          map['backgroundNotificationsEnabled'] as bool,
        );
      } catch (_) {}
    }
    try {
      await _chatNotificationService.syncMonitoredDevices(restoredDevices);
    } catch (_) {}

    // 5. Best-effort LAN push to online child devices
    int syncedOnlineCount = 0;
    if (syncOnlineDevices && restoredDevices.isNotEmpty) {
      final httpClient = client ?? http.Client();
      final shouldCloseClient = client == null;
      try {
        for (final device in restoredDevices) {
          final host = (device.localIpAddress != null &&
                  device.localIpAddress!.isNotEmpty)
              ? device.localIpAddress!
              : (device.token == 'emulator' ? '10.0.2.2' : '');
          if (host.isEmpty) continue;

          final rawDevSettings = rawDeviceSettings[device.token];
          if (rawDevSettings is! Map) continue;
          final settings = Map<String, dynamic>.from(rawDevSettings);

          final headers = {
            'Content-Type': 'application/json',
            'X-Buddy-Token': device.token,
          };

          bool deviceSynced = false;

          // Push app rules (/set_app_rules)
          if (settings.containsKey('blacklist') ||
              settings.containsKey('categories')) {
            try {
              final payload = jsonEncode({
                'blacklistedPackages': settings['blacklist'] ?? const [],
                'categories': settings['categories'] ?? const [],
                'timestamp': _clock().millisecondsSinceEpoch,
              });
              final resp = await httpClient
                  .post(
                    Uri.parse('http://$host:${device.port}/set_app_rules'),
                    headers: headers,
                    body: payload,
                  )
                  .timeout(const Duration(seconds: 3));
              if (resp.statusCode >= 200 && resp.statusCode < 300) {
                deviceSynced = true;
              }
            } catch (_) {}
          }

          // Push bedtime schedule (/set_schedule)
          if (settings['bedtimeSchedule'] is Map) {
            try {
              final resp = await httpClient
                  .post(
                    Uri.parse('http://$host:${device.port}/set_schedule'),
                    headers: headers,
                    body: jsonEncode(settings['bedtimeSchedule']),
                  )
                  .timeout(const Duration(seconds: 3));
              if (resp.statusCode >= 200 && resp.statusCode < 300) {
                deviceSynced = true;
              }
            } catch (_) {}
          }

          // Push alarm clock (/set_alarm)
          if (settings['alarmClock'] is Map) {
            try {
              final resp = await httpClient
                  .post(
                    Uri.parse('http://$host:${device.port}/set_alarm'),
                    headers: headers,
                    body: jsonEncode(settings['alarmClock']),
                  )
                  .timeout(const Duration(seconds: 3));
              if (resp.statusCode >= 200 && resp.statusCode < 300) {
                deviceSynced = true;
              }
            } catch (_) {}
          }

          if (deviceSynced) {
            syncedOnlineCount++;
          }
        }
      } finally {
        if (shouldCloseClient) {
          httpClient.close();
        }
      }
    }

    notifyListeners();
    return RestoreResult(
      restoredDeviceCount: restoredDevices.length,
      syncedOnlineCount: syncedOnlineCount,
    );
  }

  @override
  void notifyListeners() {
    if (!_isDisposed) {
      super.notifyListeners();
    }
  }

  @override
  void dispose() {
    _isDisposed = true;
    super.dispose();
  }
}
