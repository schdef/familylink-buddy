import 'dart:async';
import 'dart:convert';
import 'package:flutter/foundation.dart';
import 'package:http/http.dart' as http;
import '../l10n/app_strings.dart';
import 'protection_health_model.dart';

/// Repository fetching and caching child tablet protection health from `GET /health_status`.
class ProtectionHealthRepository extends ChangeNotifier {
  final http.Client? _httpClient;
  final Map<String, ProtectionHealthReport> _reportsByToken = {};
  final Map<String, bool> _loadingByToken = {};
  final Map<String, String?> _errorByToken = {};
  String? _lastActiveToken;
  bool _isDisposed = false;

  ProtectionHealthRepository({http.Client? httpClient})
      : _httpClient = httpClient;

  bool get isLoading =>
      _lastActiveToken != null ? (_loadingByToken[_lastActiveToken] ?? false) : false;

  String? get error =>
      _lastActiveToken != null ? _errorByToken[_lastActiveToken] : null;

  ProtectionHealthReport? get latestReport =>
      _lastActiveToken != null ? _reportsByToken[_lastActiveToken] : null;

  ProtectionHealthReport? reportFor(String childToken) =>
      _reportsByToken[childToken];

  bool isLoadingFor(String childToken) => _loadingByToken[childToken] ?? false;

  String? errorFor(String childToken) => _errorByToken[childToken];

  @visibleForTesting
  void setReportForTesting(String childToken, ProtectionHealthReport report) {
    _lastActiveToken = childToken;
    _reportsByToken[childToken] = report;
    _errorByToken[childToken] = null;
    _loadingByToken[childToken] = false;
    notifyListeners();
  }

  String _resolveHost(String? localIpAddress, String childToken) {
    if (localIpAddress != null && localIpAddress.isNotEmpty) {
      return localIpAddress;
    }
    if (childToken == 'emulator') {
      return '10.0.2.2';
    }
    if (childToken.contains('.')) {
      return childToken;
    }
    return '10.0.2.2';
  }

  /// Fetches `GET http://<ip>:<port>/health_status` with `X-Buddy-Token` header.
  Future<ProtectionHealthReport?> fetchHealthStatus({
    required String childToken,
    String? localIpAddress,
    int port = 8085,
  }) async {
    _lastActiveToken = childToken;
    _loadingByToken[childToken] = true;
    _errorByToken[childToken] = null;
    notifyListeners();

    final host = _resolveHost(localIpAddress, childToken);
    final url = Uri.parse('http://$host:$port/health_status');
    final client = _httpClient;

    try {
      final response = client != null
          ? await client
              .get(url, headers: {'X-Buddy-Token': childToken})
              .timeout(const Duration(seconds: 3))
          : await http
              .get(url, headers: {'X-Buddy-Token': childToken})
              .timeout(const Duration(seconds: 3));

      if (response.statusCode >= 200 && response.statusCode < 300) {
        final decoded = jsonDecode(utf8.decode(response.bodyBytes));
        if (decoded is Map) {
          final report = ProtectionHealthReport.fromJson(
            Map<String, dynamic>.from(decoded),
            fetchedAt: DateTime.now(),
          );
          _reportsByToken[childToken] = report;
          _errorByToken[childToken] = null;
          _loadingByToken[childToken] = false;
          notifyListeners();
          return report;
        }
      }
      _errorByToken[childToken] = AppStrings.current.healthLoadFailed;
    } catch (e) {
      debugPrint('ProtectionHealthRepository.fetchHealthStatus error: $e');
      _errorByToken[childToken] = AppStrings.current.healthLoadFailed;
    }

    _loadingByToken[childToken] = false;
    notifyListeners();
    return null;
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
