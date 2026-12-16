import 'dart:async';
import 'dart:convert';
import 'package:flutter/foundation.dart';
import 'package:http/http.dart' as http;
import 'package:shared_preferences/shared_preferences.dart';
import 'package:uuid/uuid.dart';
import '../pairing/device_rediscovery_coordinator.dart';
import '../pairing/pairing_repository.dart';

class TransactionModel {
  final String id;
  final DateTime timestamp;
  final String type;
  final int amount;
  final String description;
  final String emoji;
  final String date;
  final String? categoryId;

  TransactionModel({
    required this.id,
    required this.timestamp,
    required this.type,
    required this.amount,
    required this.description,
    required this.emoji,
    required this.date,
    this.categoryId,
  });

  Map<String, dynamic> toJson() => {
        'id': id,
        'timestamp': timestamp.millisecondsSinceEpoch,
        'type': type,
        'amount': amount,
        'description': description,
        'emoji': emoji,
        'date': date,
        'categoryId': ?categoryId,
      };

  factory TransactionModel.fromJson(Map<String, dynamic> json) =>
      TransactionModel.fromFirestore(json);

  factory TransactionModel.fromFirestore(dynamic doc) {
    final Map<String, dynamic> data = doc is Map<String, dynamic>
        ? doc
        : (doc.data() as Map<String, dynamic>? ?? {});
    final id = doc is Map ? (doc['id'] as String? ?? '') : doc.id as String;
    final timestampVal = data['timestamp'];
    DateTime ts;
    if (timestampVal is DateTime) {
      ts = timestampVal;
    } else if (timestampVal is int) {
      ts = DateTime.fromMillisecondsSinceEpoch(timestampVal);
    } else if (timestampVal != null && timestampVal.toString().isNotEmpty) {
      try {
        // Handle custom timestamp mocks with toDate()
        ts = (timestampVal as dynamic).toDate();
      } catch (_) {
        ts = DateTime.tryParse(timestampVal.toString()) ?? DateTime.now();
      }
    } else {
      ts = DateTime.now();
    }

    return TransactionModel(
      id: id,
      timestamp: ts,
      type: data['type'] as String? ?? 'MANUAL_AWARD',
      amount: (data['amount'] as num?)?.toInt() ?? 0,
      description: data['description'] as String? ?? '',
      emoji: data['emoji'] as String? ?? '⏳',
      date: data['date'] as String? ?? '',
      categoryId: data['categoryId'] as String?,
    );
  }
}

class TaskModel {
  final String id;
  final String title;
  final String emoji;
  final int reward;
  final bool hasDuration;
  final int durationMinutes;
  final int sortOrder;
  final String createdBy;

  TaskModel({
    required this.id,
    required this.title,
    required this.emoji,
    required this.reward,
    required this.hasDuration,
    required this.durationMinutes,
    required this.sortOrder,
    required this.createdBy,
  });

  factory TaskModel.fromFirestore(dynamic doc) {
    final Map<String, dynamic> data = doc is Map<String, dynamic>
        ? doc
        : (doc.data() as Map<String, dynamic>? ?? {});
    final id = doc is Map ? (doc['id'] as String? ?? '') : doc.id as String;
    return TaskModel(
      id: id,
      title: data['title'] as String? ?? '',
      emoji: data['emoji'] as String? ?? '📋',
      reward: (data['reward'] as num?)?.toInt() ?? 0,
      hasDuration: data['hasDuration'] as bool? ?? false,
      durationMinutes: (data['durationMinutes'] as num?)?.toInt() ?? 0,
      sortOrder: (data['sortOrder'] as num?)?.toInt() ?? 0,
      createdBy: data['createdBy'] as String? ?? '',
    );
  }
}

class RewardModel {
  final String id;
  final String title;
  final String emoji;
  final int cost;
  final int sortOrder;
  final String createdBy;

  RewardModel({
    required this.id,
    required this.title,
    required this.emoji,
    required this.cost,
    required this.sortOrder,
    required this.createdBy,
  });

  factory RewardModel.fromFirestore(dynamic doc) {
    final Map<String, dynamic> data = doc is Map<String, dynamic>
        ? doc
        : (doc.data() as Map<String, dynamic>? ?? {});
    final id = doc is Map ? (doc['id'] as String? ?? '') : doc.id as String;
    return RewardModel(
      id: id,
      title: data['title'] as String? ?? '',
      emoji: data['emoji'] as String? ?? '🎁',
      cost: (data['cost'] as num?)?.toInt() ?? 0,
      sortOrder: (data['sortOrder'] as num?)?.toInt() ?? 0,
      createdBy: data['createdBy'] as String? ?? '',
    );
  }
}

class ClaimModel {
  final String id;
  final String rewardId;
  final String title;
  final String emoji;
  final int cost;
  final String status;
  final DateTime claimedAt;
  final DateTime? fulfilledAt;

  ClaimModel({
    required this.id,
    required this.rewardId,
    required this.title,
    required this.emoji,
    required this.cost,
    required this.status,
    required this.claimedAt,
    this.fulfilledAt,
  });

  factory ClaimModel.fromFirestore(dynamic doc) {
    final Map<String, dynamic> data = doc is Map<String, dynamic>
        ? doc
        : (doc.data() as Map<String, dynamic>? ?? {});
    final id = doc is Map ? (doc['id'] as String? ?? '') : doc.id as String;
    final claimedAtVal = data['claimedAt'];
    final fulfilledAtVal = data['fulfilledAt'];

    DateTime claimed;
    if (claimedAtVal is DateTime) {
      claimed = claimedAtVal;
    } else if (claimedAtVal is int) {
      claimed = DateTime.fromMillisecondsSinceEpoch(claimedAtVal);
    } else if (claimedAtVal != null) {
      try {
        claimed = (claimedAtVal as dynamic).toDate();
      } catch (_) {
        claimed = DateTime.tryParse(claimedAtVal.toString()) ?? DateTime.now();
      }
    } else {
      claimed = DateTime.now();
    }

    DateTime? fulfilled;
    if (fulfilledAtVal is DateTime) {
      fulfilled = fulfilledAtVal;
    } else if (fulfilledAtVal is int) {
      fulfilled = DateTime.fromMillisecondsSinceEpoch(fulfilledAtVal);
    } else if (fulfilledAtVal != null) {
      try {
        fulfilled = (fulfilledAtVal as dynamic).toDate();
      } catch (_) {
        fulfilled = DateTime.tryParse(fulfilledAtVal.toString());
      }
    }

    return ClaimModel(
      id: id,
      rewardId: data['rewardId'] as String? ?? '',
      title: data['title'] as String? ?? '',
      emoji: data['emoji'] as String? ?? '🎁',
      cost: (data['cost'] as num?)?.toInt() ?? 0,
      status: data['status'] as String? ?? 'PENDING',
      claimedAt: claimed,
      fulfilledAt: fulfilled,
    );
  }
}

class TimeBankRepository extends ChangeNotifier {
  final http.Client? _httpClient;
  final SharedPreferences? _prefs;
  DeviceRediscoveryCoordinator? _rediscoveryCoordinator;
  DeviceRediscoveryCoordinator? _attachedCoordinator;
  DeviceIpUpdatedCallback? _ipUpdatedListener;
  PairingRepository? _pairingRepository;

  int _balance = 0;
  int _todayDeltaMinutes = 0;
  bool _isEnabled = true;
  bool _isChildVisible = true;
  final List<TransactionModel> _transactions = [];
  final List<TaskModel> _tasks = [];
  final List<RewardModel> _rewards = [];
  final List<ClaimModel> _claims = [];

  Timer? _pollingTimer;
  bool _isDisposed = false;
  bool _isRediscovering = false;
  String? _localIpAddress;
  String? _discoveredIpAddress;
  String? _activeChildToken;
  String? _deviceId;

  TimeBankRepository({
    http.Client? httpClient,
    SharedPreferences? prefs,
    DeviceRediscoveryCoordinator? rediscoveryCoordinator,
    PairingRepository? pairingRepository,
  })  : _httpClient = httpClient,
        _prefs = prefs,
        _rediscoveryCoordinator = rediscoveryCoordinator,
        _pairingRepository = pairingRepository;

  int get balance => _balance;
  int get todayDeltaMinutes => _todayDeltaMinutes;
  bool get isEnabled => _isEnabled;
  bool get isChildVisible => _isChildVisible;
  List<TransactionModel> get transactions => List.unmodifiable(_transactions);
  List<TaskModel> get tasks => List.unmodifiable(_tasks);
  List<RewardModel> get rewards => List.unmodifiable(_rewards);
  List<ClaimModel> get claims => List.unmodifiable(_claims);
  String? get localIpAddress => _discoveredIpAddress ?? _localIpAddress;

  @visibleForTesting
  Timer? get pollingTimer => _pollingTimer;

  set localIpAddress(String? ip) {
    _localIpAddress = ip;
    _discoveredIpAddress = ip;
    notifyListeners();
  }

  void setDiscoveryDependencies({
    DeviceRediscoveryCoordinator? rediscoveryCoordinator,
    PairingRepository? pairingRepository,
    String? deviceId,
  }) {
    if (rediscoveryCoordinator != null) {
      _rediscoveryCoordinator = rediscoveryCoordinator;
    }
    if (pairingRepository != null) {
      _pairingRepository = pairingRepository;
    }
    if (deviceId != null) {
      _deviceId = deviceId;
    }
    _attachCoordinatorListener();
  }

  void _attachCoordinatorListener() {
    final target =
        _rediscoveryCoordinator ?? DeviceRediscoveryCoordinator.instance;
    if (_attachedCoordinator == target && _ipUpdatedListener != null) {
      return;
    }
    if (_attachedCoordinator != null && _ipUpdatedListener != null) {
      _attachedCoordinator!.removeOnIpUpdatedListener(_ipUpdatedListener!);
    }
    _ipUpdatedListener = (String devId, String newIp, int port) {
      if (_isDisposed) return;
      final matches = (_deviceId != null && _deviceId == devId) ||
          (_activeChildToken != null && _activeChildToken == devId);
      if (matches && newIp.isNotEmpty && _discoveredIpAddress != newIp) {
        _discoveredIpAddress = newIp;
        _localIpAddress = newIp;
        notifyListeners();
      }
    };
    target.addOnIpUpdatedListener(_ipUpdatedListener!);
    _attachedCoordinator = target;
  }

  static String stateKey(String childToken) => 'key_time_bank_state_$childToken';

  Future<SharedPreferences?> _getPrefs() async {
    if (_prefs != null) return _prefs;
    try {
      return await SharedPreferences.getInstance();
    } catch (e) {
      debugPrint('TimeBankRepository: error getting SharedPreferences: $e');
      return null;
    }
  }

  Future<void> _loadCache(String childToken) async {
    try {
      final prefs = await _getPrefs();
      if (prefs == null) return;

      final raw = prefs.getString(stateKey(childToken));
      if (raw == null || raw.isEmpty) return;

      final decoded = jsonDecode(raw);
      if (decoded is Map<String, dynamic>) {
        _applyStatePayload(decoded);
        notifyListeners();
      }
    } catch (e) {
      debugPrint('TimeBankRepository: _loadCache error: $e');
    }
  }

  Future<void> _saveCache(String childToken) async {
    try {
      final prefs = await _getPrefs();
      if (prefs == null) return;

      final payload = jsonEncode({
        'balance': _balance,
        'todayDeltaMinutes': _todayDeltaMinutes,
        'isEnabled': _isEnabled,
        'isChildVisible': _isChildVisible,
        'transactions': _transactions.map((t) => t.toJson()).toList(),
      });
      await prefs.setString(stateKey(childToken), payload);
    } catch (e) {
      debugPrint('TimeBankRepository: _saveCache error: $e');
    }
  }

  void _applyStatePayload(Map<String, dynamic> data) {
    if (data.containsKey('isEnabled')) {
      _isEnabled = data['isEnabled'] as bool? ?? _isEnabled;
    }
    if (data.containsKey('isChildVisible')) {
      _isChildVisible = data['isChildVisible'] as bool? ?? _isChildVisible;
    }
    if (data.containsKey('balance')) {
      final parsedBalance = (data['balance'] as num?)?.toInt() ?? _balance;
      _balance = parsedBalance < 0 ? 0 : parsedBalance;
    }
    if (data.containsKey('todayDeltaMinutes')) {
      _todayDeltaMinutes =
          (data['todayDeltaMinutes'] as num?)?.toInt() ?? _todayDeltaMinutes;
    }
    final rawTxs = data['transactions'];
    if (rawTxs is List) {
      _transactions
        ..clear()
        ..addAll(
          rawTxs.whereType<Map>().map(
                (e) => TransactionModel.fromFirestore(
                  Map<String, dynamic>.from(e),
                ),
              ),
        );
    }
    final rawTasks = data['tasks'];
    if (rawTasks is List) {
      _tasks
        ..clear()
        ..addAll(
          rawTasks.whereType<Map>().map(
                (e) => TaskModel.fromFirestore(Map<String, dynamic>.from(e)),
              ),
        );
    }
    final rawRewards = data['rewards'];
    if (rawRewards is List) {
      _rewards
        ..clear()
        ..addAll(
          rawRewards.whereType<Map>().map(
                (e) => RewardModel.fromFirestore(Map<String, dynamic>.from(e)),
              ),
        );
    }
    final rawClaims = data['claims'];
    if (rawClaims is List) {
      _claims
        ..clear()
        ..addAll(
          rawClaims.whereType<Map>().map(
                (e) => ClaimModel.fromFirestore(Map<String, dynamic>.from(e)),
              ),
        );
    }
  }

  String _resolveHost(String? localIpAddress, String childToken) {
    if (_discoveredIpAddress != null &&
        _discoveredIpAddress!.isNotEmpty &&
        (_activeChildToken == null || _activeChildToken == childToken)) {
      return _discoveredIpAddress!;
    }
    if (localIpAddress != null && localIpAddress.isNotEmpty) {
      return localIpAddress;
    }
    if (_localIpAddress != null && _localIpAddress!.isNotEmpty) {
      return _localIpAddress!;
    }
    if (childToken == 'emulator') {
      return '10.0.2.2';
    }
    if (childToken.contains('.')) {
      return childToken;
    }
    return '10.0.2.2';
  }

  Future<void> _handleConnectionFailure(
      String childToken, String failedHost) async {
    if (_isDisposed || _isRediscovering) return;
    _isRediscovering = true;
    try {
      final coordinator =
          _rediscoveryCoordinator ?? DeviceRediscoveryCoordinator.instance;
      final newIp = await coordinator.rediscoverOnUnreachable(
        deviceId: _deviceId,
        token: childToken,
        failedIp: failedHost,
        hasExplicitConfig:
            _rediscoveryCoordinator != null || _pairingRepository != null,
        client: _httpClient,
        pairingRepository: _pairingRepository,
      );
      if (newIp != null && newIp.isNotEmpty && !_isDisposed) {
        _discoveredIpAddress = newIp;
        _localIpAddress = newIp;
        notifyListeners();
      }
    } catch (e) {
      debugPrint('TimeBankRepository: rediscovery error: $e');
    } finally {
      _isRediscovering = false;
    }
  }

  Future<void> subscribeToDevice(
    String childToken, {
    String? localIpAddress,
    String? deviceId,
    DeviceRediscoveryCoordinator? rediscoveryCoordinator,
    PairingRepository? pairingRepository,
  }) async {
    if (_activeChildToken != childToken) {
      _discoveredIpAddress = null;
    }
    _activeChildToken = childToken;
    if (localIpAddress != null && localIpAddress.isNotEmpty) {
      _localIpAddress = localIpAddress;
    }
    if (deviceId != null) {
      _deviceId = deviceId;
    }
    if (rediscoveryCoordinator != null) {
      _rediscoveryCoordinator = rediscoveryCoordinator;
    }
    if (pairingRepository != null) {
      _pairingRepository = pairingRepository;
    }
    _attachCoordinatorListener();

    await _loadCache(childToken);
    unawaited(fetchState(childToken, localIpAddress: localIpAddress));

    _pollingTimer?.cancel();
    _pollingTimer = Timer.periodic(
      const Duration(seconds: 5),
      (_) => fetchState(
        childToken,
        localIpAddress: _discoveredIpAddress ?? localIpAddress,
      ),
    );
  }

  void stopPolling() {
    _pollingTimer?.cancel();
    _pollingTimer = null;
  }

  void unsubscribe() {
    stopPolling();
    _balance = 0;
    _todayDeltaMinutes = 0;
    _transactions.clear();
    _tasks.clear();
    _rewards.clear();
    _claims.clear();
  }

  @override
  void dispose() {
    _isDisposed = true;
    stopPolling();
    if (_attachedCoordinator != null && _ipUpdatedListener != null) {
      _attachedCoordinator!.removeOnIpUpdatedListener(_ipUpdatedListener!);
    }
    super.dispose();
  }

  @override
  void notifyListeners() {
    if (!_isDisposed) {
      super.notifyListeners();
    }
  }

  Future<bool> fetchState(
    String childToken, {
    String? localIpAddress,
  }) async {
    final host = _resolveHost(localIpAddress, childToken);
    try {
      final url = Uri.parse('http://$host:8085/time_bank/state');
      final client = _httpClient;
      final response = client != null
          ? await client
              .get(url, headers: {'X-Buddy-Token': childToken})
              .timeout(const Duration(seconds: 3))
          : await http
              .get(url, headers: {'X-Buddy-Token': childToken})
              .timeout(const Duration(seconds: 3));

      if (response.statusCode >= 200 && response.statusCode < 300) {
        final decoded = jsonDecode(utf8.decode(response.bodyBytes));
        if (decoded is Map<String, dynamic>) {
          final statePayload = decoded['state'] is Map<String, dynamic>
              ? decoded['state'] as Map<String, dynamic>
              : decoded;
          _applyStatePayload(statePayload);
          notifyListeners();
          await _saveCache(childToken);
          return true;
        }
      }
    } catch (e) {
      debugPrint('TimeBankRepository: fetchState error: $e');
      unawaited(_handleConnectionFailure(childToken, host));
    }
    return false;
  }

  Future<bool> awardCoins(
    String childToken,
    int amount,
    String description,
    String emoji, {
    String? categoryId,
    String? localIpAddress,
  }) {
    return adjustTimeCoins(
      childToken,
      amount,
      description,
      emoji,
      categoryId: categoryId,
      localIpAddress: localIpAddress,
    );
  }

  Future<bool> adjustTimeCoins(
    String childToken,
    int amount,
    String description,
    String emoji, {
    String? categoryId,
    String? localIpAddress,
  }) async {
    if (amount == 0) return false;
    final previousBalance = _balance;
    final previousTodayDelta = _todayDeltaMinutes;
    final previousTransactions = List<TransactionModel>.from(_transactions);

    _balance = (_balance + amount).clamp(0, 9999999);
    final now = DateTime.now();
    final tx = TransactionModel(
      id: const Uuid().v4(),
      timestamp: now,
      type: amount >= 0 ? 'MANUAL_AWARD' : 'MANUAL_DEDUCT',
      amount: amount,
      description: description,
      emoji: emoji,
      date: now.toIso8601String().split('T')[0],
      categoryId: categoryId,
    );
    _transactions.insert(0, tx);
    notifyListeners();

    final host = _resolveHost(localIpAddress, childToken);
    try {
      final url = Uri.parse('http://$host:8085/time_bank/adjust');
      final payload = jsonEncode({
        'amount': amount,
        'description': description,
        'emoji': emoji,
        'categoryId': ?categoryId,
      });

      final client = _httpClient;
      final response = client != null
          ? await client
              .post(
                url,
                headers: {
                  'Content-Type': 'application/json',
                  'X-Buddy-Token': childToken,
                },
                body: payload,
              )
              .timeout(const Duration(seconds: 3))
          : await http
              .post(
                url,
                headers: {
                  'Content-Type': 'application/json',
                  'X-Buddy-Token': childToken,
                },
                body: payload,
              )
              .timeout(const Duration(seconds: 3));

      if (response.statusCode >= 200 && response.statusCode < 300) {
        try {
          final decoded = jsonDecode(utf8.decode(response.bodyBytes));
          if (decoded is Map<String, dynamic>) {
            final statePayload = decoded['state'] is Map<String, dynamic>
                ? decoded['state'] as Map<String, dynamic>
                : decoded;
            if (statePayload.containsKey('balance') ||
                statePayload.containsKey('todayDeltaMinutes') ||
                statePayload.containsKey('transactions')) {
              _applyStatePayload(statePayload);
              notifyListeners();
            }
          }
        } catch (_) {}
        await _saveCache(childToken);
        return true;
      }
    } catch (e) {
      debugPrint('TimeBankRepository: adjustTimeCoins error: $e');
      unawaited(_handleConnectionFailure(childToken, host));
    }

    _balance = previousBalance;
    _todayDeltaMinutes = previousTodayDelta;
    _transactions
      ..clear()
      ..addAll(previousTransactions);
    notifyListeners();
    await _saveCache(childToken);
    return false;
  }

  Future<void> createTask(
    String childToken,
    String title,
    String emoji,
    int reward,
    bool hasDuration,
    int durationMinutes,
  ) async {
    final task = TaskModel(
      id: const Uuid().v4(),
      title: title,
      emoji: emoji,
      reward: reward,
      hasDuration: hasDuration,
      durationMinutes: durationMinutes,
      sortOrder: _tasks.length,
      createdBy: 'parent',
    );
    _tasks.add(task);
    notifyListeners();
  }

  Future<void> deleteTask(String childToken, String taskId) async {
    _tasks.removeWhere((t) => t.id == taskId);
    notifyListeners();
  }

  Future<void> createReward(
    String childToken,
    String title,
    String emoji,
    int cost,
  ) async {
    final reward = RewardModel(
      id: const Uuid().v4(),
      title: title,
      emoji: emoji,
      cost: cost,
      sortOrder: _rewards.length,
      createdBy: 'parent',
    );
    _rewards.add(reward);
    notifyListeners();
  }

  Future<void> deleteReward(String childToken, String rewardId) async {
    _rewards.removeWhere((r) => r.id == rewardId);
    notifyListeners();
  }

  Future<void> fulfillClaim(String childToken, String claimId) async {
    final idx = _claims.indexWhere((c) => c.id == claimId);
    if (idx >= 0) {
      final old = _claims[idx];
      _claims[idx] = ClaimModel(
        id: old.id,
        rewardId: old.rewardId,
        title: old.title,
        emoji: old.emoji,
        cost: old.cost,
        status: 'FULFILLED',
        claimedAt: old.claimedAt,
        fulfilledAt: DateTime.now(),
      );
      notifyListeners();
    }
  }

  Future<bool> _syncSettings(
    String childToken, {
    String? localIpAddress,
  }) async {
    final host = _resolveHost(localIpAddress, childToken);
    try {
      final url = Uri.parse('http://$host:8085/time_bank/settings');
      final payload = jsonEncode({
        'isEnabled': _isEnabled,
        'isChildVisible': _isChildVisible,
      });

      final client = _httpClient;
      final response = client != null
          ? await client
              .post(
                url,
                headers: {
                  'Content-Type': 'application/json',
                  'X-Buddy-Token': childToken,
                },
                body: payload,
              )
              .timeout(const Duration(seconds: 3))
          : await http
              .post(
                url,
                headers: {
                  'Content-Type': 'application/json',
                  'X-Buddy-Token': childToken,
                },
                body: payload,
              )
              .timeout(const Duration(seconds: 3));

      if (response.statusCode >= 200 && response.statusCode < 300) {
        await _saveCache(childToken);
        return true;
      }
    } catch (e) {
      debugPrint('TimeBankRepository: settings sync error: $e');
      unawaited(_handleConnectionFailure(childToken, host));
    }
    return false;
  }

  Future<bool> setTimeBankEnabled(
    String childToken,
    bool enabled, {
    String? localIpAddress,
  }) async {
    final previousEnabled = _isEnabled;
    _isEnabled = enabled;
    notifyListeners();
    final ok = await _syncSettings(childToken, localIpAddress: localIpAddress);
    if (!ok) {
      _isEnabled = previousEnabled;
      notifyListeners();
      await _saveCache(childToken);
    }
    return ok;
  }

  Future<bool> setChildVisible(
    String childToken,
    bool visible, {
    String? localIpAddress,
  }) async {
    final previousVisible = _isChildVisible;
    _isChildVisible = visible;
    notifyListeners();
    final ok = await _syncSettings(childToken, localIpAddress: localIpAddress);
    if (!ok) {
      _isChildVisible = previousVisible;
      notifyListeners();
      await _saveCache(childToken);
    }
    return ok;
  }
}
