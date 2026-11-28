import 'dart:async';
import 'dart:collection';
import 'dart:convert';
import 'dart:io';
import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:http/http.dart' as http;
import '../volume/volume_repository.dart';
import 'pairing_repository.dart';

class LanDiscoveryService {
  static const MethodChannel _nsdChannel = MethodChannel('com.familylink.buddy.parent/nsd');

  final http.Client? _client;
  final List<String>? defaultCandidateIps;

  LanDiscoveryService({http.Client? client, this.defaultCandidateIps}) : _client = client;

  /// Discovers active local subnet prefixes from network interfaces (e.g. '192.168.1.').
  Future<List<String>> getLocalSubnetPrefixes() async {
    final prefixes = <String>{};
    if (kIsWeb) {
      // In browser sandbox, raw network sockets are restricted; use common home router subnets
      return ['192.168.1.', '192.168.0.', '192.168.178.'];
    }
    try {
      final interfaces = await NetworkInterface.list(
        includeLoopback: false,
        type: InternetAddressType.IPv4,
      );
      for (final iface in interfaces) {
        for (final addr in iface.addresses) {
          final ip = addr.address;
          final lastDot = ip.lastIndexOf('.');
          if (lastDot != -1) {
            prefixes.add('${ip.substring(0, lastDot)}.');
          }
        }
      }
    } catch (e) {
      debugPrint('LanDiscoveryService: Could not inspect NetworkInterface: $e');
    }
    return prefixes.toList();
  }

  String _normalizePrefix(String prefix) {
    final trimmed = prefix.trim();
    return trimmed.endsWith('.') ? trimmed : '$trimmed.';
  }

  (String?, String?) _splitIpv4(String? ip) {
    if (ip == null) return (null, null);
    final trimmed = ip.trim();
    final parts = trimmed.split('.');
    if (parts.length != 4) return (null, null);
    for (final p in parts) {
      final numVal = int.tryParse(p);
      if (numVal == null || numVal < 0 || numVal > 255) {
        return (null, null);
      }
    }
    return ('${parts[0]}.${parts[1]}.${parts[2]}.', parts[3]);
  }

  /// Probes a single IP on port [port] to check if it matches [expectedDeviceId].
  /// Returns the parsed JSON response body if matched, or null otherwise.
  Future<Map<String, dynamic>?> probeDevice({
    required String ip,
    int port = 8085,
    required String expectedDeviceId,
    String? token,
    http.Client? client,
    Duration timeout = const Duration(milliseconds: 450),
  }) async {
    final httpClient = client ?? _client ?? http.Client();
    try {
      final url = Uri.parse('http://$ip:$port/status');
      final headers = <String, String>{};
      if (token != null && token.isNotEmpty) {
        headers['X-Buddy-Token'] = token;
      }
      final response = await httpClient.get(url, headers: headers).timeout(timeout);
      if (response.statusCode == 200) {
        final body = jsonDecode(response.body) as Map<String, dynamic>;
        final deviceId = body['deviceId'] as String? ?? body['id'] as String? ?? '';
        final deviceName = body['deviceName'] as String? ?? '';
        final expected = expectedDeviceId.trim();

        if (expected.isEmpty ||
            deviceId.toLowerCase() == expected.toLowerCase() ||
            deviceName.toLowerCase() == expected.toLowerCase() ||
            deviceId.toLowerCase().contains(expected.toLowerCase()) ||
            deviceName.toLowerCase().contains(expected.toLowerCase())) {
          return body;
        }

        // If expected is a 6-digit code or pairing code:
        // Probe /pair to check if token prefix matches the 6-digit code
        if (expected.length == 6) {
          try {
            final pairUrl = Uri.parse('http://$ip:$port/pair');
            final pairRes = await httpClient.post(
              pairUrl,
              headers: {'Content-Type': 'application/json'},
              body: '{}',
            ).timeout(timeout);
            if (pairRes.statusCode == 200) {
              final pairData = jsonDecode(pairRes.body) as Map<String, dynamic>;
              final pToken = pairData['token'] as String? ?? '';
              final pCode = pToken.length >= 6
                  ? pToken.substring(0, 6).toUpperCase()
                  : pToken.toUpperCase();
              if (pCode == expected.toUpperCase() ||
                  pToken.toUpperCase().contains(expected.toUpperCase())) {
                return pairData;
              }
            }
          } catch (_) {
            // Ignore pair probe failure
          }
        }
      }
    } catch (_) {
      // Offline, timeout, or port closed
    } finally {
      if (client == null && _client == null) {
        httpClient.close();
      }
    }
    return null;
  }

  /// Queries the same-origin web backend proxy `/api/buddy/discover` when running on Web.
  @visibleForTesting
  Future<String?> discoverViaWebEndpoint({
    required String deviceId,
    int port = 8085,
    http.Client? client,
  }) async {
    final httpClient = client ?? _client ?? http.Client();
    try {
      final uri = Uri(
        path: '/api/buddy/discover',
        queryParameters: {
          'deviceId': deviceId,
          'port': port.toString(),
        },
      );
      final response = await httpClient.get(uri).timeout(const Duration(seconds: 4));
      if (response.statusCode == 200) {
        final decoded = jsonDecode(response.body);
        if (decoded is Map<String, dynamic> &&
            decoded['found'] == true &&
            decoded['ip'] is String) {
          final ip = (decoded['ip'] as String).trim();
          if (ip.isNotEmpty) {
            debugPrint('LanDiscoveryService: Located device via web proxy at $ip');
            return ip;
          }
        }
      }
    } catch (_) {
      // Endpoint unavailable (e.g. standalone web build outside FamilyAssistant)
    } finally {
      if (client == null && _client == null) {
        httpClient.close();
      }
    }
    return null;
  }

  Future<String?> _discoverViaNsd({
    required String deviceId,
    required int port,
    String? token,
    required http.Client httpClient,
    required Duration probeTimeout,
  }) async {
    try {
      final nsdIp = await _nsdChannel.invokeMethod<String>('discoverDevice', {
        'deviceId': deviceId,
        'timeoutMs': 1500,
      });
      if (nsdIp != null && nsdIp.trim().isNotEmpty) {
        final cleanIp = nsdIp.trim();
        final res = await probeDevice(
          ip: cleanIp,
          port: port,
          expectedDeviceId: deviceId,
          token: token,
          client: httpClient,
          timeout: probeTimeout,
        );
        if (res != null) {
          debugPrint('LanDiscoveryService: Located device via Android NSD at $cleanIp');
          return cleanIp;
        }
      }
    } on MissingPluginException {
      // NSD channel not registered on this platform
    } catch (_) {
      // Ignore platform or binding errors
    }
    return null;
  }

  Future<String?> _discoverViaMdns({
    required String deviceId,
    required int port,
    String? token,
    required http.Client httpClient,
    required Duration probeTimeout,
  }) async {
    if (deviceId.trim().isEmpty) return null;
    try {
      final mDnsAddresses = await InternetAddress.lookup('FamilyLinkBuddy-$deviceId.local')
          .timeout(const Duration(milliseconds: 400));
      for (final addr in mDnsAddresses) {
        final res = await probeDevice(
          ip: addr.address,
          port: port,
          expectedDeviceId: deviceId,
          token: token,
          client: httpClient,
          timeout: probeTimeout,
        );
        if (res != null) {
          debugPrint('LanDiscoveryService: Located device via mDNS at ${addr.address}');
          return addr.address;
        }
      }
    } catch (_) {
      // mDNS not available or unresolvable
    }
    return null;
  }

  Future<String?> _discoverViaNsdAndMdns({
    required String deviceId,
    required int port,
    String? token,
    required http.Client httpClient,
    required Duration probeTimeout,
  }) async {
    final completer = Completer<String?>();
    int remaining = 2;

    void handleResult(String? ip) {
      remaining--;
      if (ip != null && !completer.isCompleted) {
        completer.complete(ip);
      } else if (remaining <= 0 && !completer.isCompleted) {
        completer.complete(null);
      }
    }

    _discoverViaNsd(
      deviceId: deviceId,
      port: port,
      token: token,
      httpClient: httpClient,
      probeTimeout: probeTimeout,
    ).then(handleResult);

    _discoverViaMdns(
      deviceId: deviceId,
      port: port,
      token: token,
      httpClient: httpClient,
      probeTimeout: probeTimeout,
    ).then(handleResult);

    return completer.future;
  }

  Future<String?> _probeCandidatesInBatches({
    required List<String> candidates,
    required String deviceId,
    required int port,
    String? token,
    required http.Client httpClient,
    required Duration probeTimeout,
    required int concurrency,
  }) async {
    for (int i = 0; i < candidates.length; i += concurrency) {
      final end = (i + concurrency).clamp(0, candidates.length);
      final batch = candidates.sublist(i, end);

      final futures = batch.map((ip) async {
        final res = await probeDevice(
          ip: ip,
          port: port,
          expectedDeviceId: deviceId,
          token: token,
          client: httpClient,
          timeout: probeTimeout,
        );
        return res != null ? ip : null;
      });

      final results = await Future.wait(futures);
      for (final foundIp in results) {
        if (foundIp != null) {
          debugPrint('LanDiscoveryService: Located device via subnet probe at $foundIp');
          return foundIp;
        }
      }
    }
    return null;
  }

  /// Searches Web proxy (on web), NSD/mDNS (on native), and active local Wi-Fi subnets
  /// for a device matching [deviceId].
  /// [preferredIp]: optional last-known IP used to prioritize its last octet on active subnets
  /// and serve as a fallback subnet if active subnets do not match.
  /// [candidateIps]: optional direct list of IPs to probe (ideal for tests or fixed IP pools).
  /// [subnetPrefix]: optional subnet prefix (e.g. '192.168.1.'). If omitted, discovers automatically.
  Future<String?> discoverDevice({
    required String deviceId,
    int port = 8085,
    String? token,
    String? preferredIp,
    List<String>? candidateIps,
    String? subnetPrefix,
    http.Client? client,
    Duration probeTimeout = const Duration(milliseconds: 450),
    int concurrency = 40,
  }) async {
    final httpClient = client ?? _client ?? http.Client();
    final List<String>? explicitCandidates = candidateIps ?? defaultCandidateIps;

    try {
      if (explicitCandidates != null && explicitCandidates.isNotEmpty) {
        final uniqueCandidates = LinkedHashSet<String>.from(explicitCandidates).toList();
        return await _probeCandidatesInBatches(
          candidates: uniqueCandidates,
          deviceId: deviceId,
          port: port,
          token: token,
          httpClient: httpClient,
          probeTimeout: probeTimeout,
          concurrency: concurrency,
        );
      }

      // 1. On Web, query same-origin FamilyAssistant discovery proxy first
      if (kIsWeb) {
        final proxyIp = await discoverViaWebEndpoint(
          deviceId: deviceId,
          port: port,
          client: httpClient,
        );
        if (proxyIp != null) {
          return proxyIp;
        }
      }

      // 2. On native platforms, try Android NSD and mDNS .local lookup concurrently
      if (!kIsWeb) {
        final nsdOrMdnsIp = await _discoverViaNsdAndMdns(
          deviceId: deviceId,
          port: port,
          token: token,
          httpClient: httpClient,
          probeTimeout: probeTimeout,
        );
        if (nsdOrMdnsIp != null) {
          return nsdOrMdnsIp;
        }
      }

      // 3. Scan active local subnets, prioritizing the old last-octet first
      final activePrefixes = <String>{};
      if (subnetPrefix != null && subnetPrefix.isNotEmpty) {
        activePrefixes.add(_normalizePrefix(subnetPrefix));
      } else {
        final discovered = await getLocalSubnetPrefixes();
        for (final p in discovered) {
          activePrefixes.add(_normalizePrefix(p));
        }
      }

      final (preferredPrefix, preferredLastOctet) = _splitIpv4(preferredIp);
      final primaryCandidates = <String>{};

      if (preferredLastOctet != null) {
        for (final prefix in activePrefixes) {
          primaryCandidates.add('$prefix$preferredLastOctet');
        }
      }

      for (final prefix in activePrefixes) {
        for (int i = 1; i <= 254; i++) {
          primaryCandidates.add('$prefix$i');
        }
      }

      if (activePrefixes.isEmpty) {
        primaryCandidates.addAll(['10.0.2.2', '127.0.0.1', 'localhost']);
      }

      final primaryHit = await _probeCandidatesInBatches(
        candidates: primaryCandidates.toList(),
        deviceId: deviceId,
        port: port,
        token: token,
        httpClient: httpClient,
        probeTimeout: probeTimeout,
        concurrency: concurrency,
      );
      if (primaryHit != null) {
        return primaryHit;
      }

      // Fallback: if preferredIp belonged to a different subnet, probe it and its subnet
      if (preferredIp != null && preferredIp.trim().isNotEmpty) {
        final cleanPreferred = preferredIp.trim();
        final fallbackCandidates = <String>{};
        if (!primaryCandidates.contains(cleanPreferred)) {
          fallbackCandidates.add(cleanPreferred);
        }
        if (preferredPrefix != null && !activePrefixes.contains(preferredPrefix)) {
          for (int i = 1; i <= 254; i++) {
            final ip = '$preferredPrefix$i';
            if (!primaryCandidates.contains(ip)) {
              fallbackCandidates.add(ip);
            }
          }
        }
        if (fallbackCandidates.isNotEmpty) {
          return await _probeCandidatesInBatches(
            candidates: fallbackCandidates.toList(),
            deviceId: deviceId,
            port: port,
            token: token,
            httpClient: httpClient,
            probeTimeout: probeTimeout,
            concurrency: concurrency,
          );
        }
      }

      return null;
    } finally {
      if (client == null && _client == null) {
        httpClient.close();
      }
    }
  }

  /// Automatically re-discovers a paired device when unreachable across current Wi-Fi subnets.
  /// When found, updates [PairingRepository] by [deviceId] and notifies [VolumeRepository].
  Future<String?> rediscoverDevice({
    required String deviceId,
    int port = 8085,
    String? token,
    String? preferredIp,
    required PairingRepository pairingRepository,
    VolumeRepository? volumeRepository,
    List<String>? candidateIps,
    String? subnetPrefix,
    http.Client? client,
    Duration probeTimeout = const Duration(milliseconds: 450),
    int concurrency = 40,
  }) async {
    String? cachedIp = preferredIp;
    if (cachedIp == null || cachedIp.isEmpty) {
      final allDevices = await pairingRepository.loadAllPairedDevices();
      PairedDevice? matched;
      for (final d in allDevices) {
        if (d.id == deviceId || d.token == deviceId || (token != null && d.token == token)) {
          matched = d;
          break;
        }
      }
      matched ??= await pairingRepository.loadPairedDevice();
      cachedIp = matched?.localIpAddress;
    }

    // Do NOT lock subnetPrefix to cachedIp's old subnet when subnetPrefix is null;
    // allow discoverDevice() to inspect active Wi-Fi interfaces via getLocalSubnetPrefixes().
    final newIp = await discoverDevice(
      deviceId: deviceId,
      port: port,
      token: token,
      preferredIp: cachedIp,
      candidateIps: candidateIps,
      subnetPrefix: subnetPrefix,
      client: client,
      probeTimeout: probeTimeout,
      concurrency: concurrency,
    );

    if (newIp != null) {
      await pairingRepository.updateDeviceIp(newIp, deviceId: deviceId, port: port);
      if (volumeRepository != null) {
        volumeRepository.localIpAddress = newIp;
      }
    }

    return newIp;
  }
}
