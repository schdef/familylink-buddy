import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:http/http.dart' as http;
import '../l10n/app_strings.dart';
import 'update_dialog.dart';

enum InstallStatus {
  success,
  permissionRequired,
  downloadFailed,
  installFailed,
}

class InstallResult {
  final InstallStatus status;
  final String? message;

  const InstallResult(this.status, [this.message]);
}

class ReleaseInfo {
  final String tagName;
  final String releaseNotes;
  final String? parentApkUrl;
  final String? childApkUrl;
  final String htmlUrl;

  const ReleaseInfo({
    required this.tagName,
    required this.releaseNotes,
    this.parentApkUrl,
    this.childApkUrl,
    required this.htmlUrl,
  });

  factory ReleaseInfo.fromJson(Map<String, dynamic> json) {
    final tagName = json['tag_name'] as String? ?? 'v1.0.0';
    final releaseNotes = json['body'] as String? ?? '';
    final htmlUrl = json['html_url'] as String? ?? 'https://github.com/schdef/familylink-buddy/releases';

    String? parentApk;
    String? childApk;

    final assets = json['assets'] as List<dynamic>?;
    if (assets != null) {
      for (final asset in assets) {
        if (asset is Map<String, dynamic>) {
          final name = (asset['name'] as String? ?? '').toLowerCase();
          final downloadUrl = asset['browser_download_url'] as String?;
          if (name == 'parent-app-release.apk' || (name.contains('parent') && name.endsWith('.apk'))) {
            parentApk = downloadUrl;
          } else if (name == 'child-app-release.apk' || (name.contains('child') && name.endsWith('.apk'))) {
            childApk = downloadUrl;
          }
        }
      }
    }

    // Fallback URL if assets not attached
    parentApk ??= 'https://raw.githubusercontent.com/schdef/familylink-buddy/main/build/parent-app-release.apk';
    childApk ??= 'https://raw.githubusercontent.com/schdef/familylink-buddy/main/build/child-app-release.apk';

    return ReleaseInfo(
      tagName: tagName,
      releaseNotes: releaseNotes,
      parentApkUrl: parentApk,
      childApkUrl: childApk,
      htmlUrl: htmlUrl,
    );
  }
}

class UpdaterService {
  static const MethodChannel _platform = MethodChannel('com.familylink.buddy.parent/updater');
  static const String currentVersion = '1.2.17';
  static const String fallbackTagName = 'v$currentVersion';
  static const String userAgent = 'FamilyLinkBuddy-Parent/$currentVersion';

  static MethodChannel get platformChannel => _platform;

  /// Compares semantic versions (e.g. 'v1.1.3' vs '1.1.2').
  /// Returns true if [latestTag] is higher than [current].
  static bool isNewerVersion(String latestTag, String current) {
    try {
      final cleanLatest = latestTag.replaceAll(RegExp(r'^[vV]'), '').split('+').first;
      final cleanCurrent = current.replaceAll(RegExp(r'^[vV]'), '').split('+').first;

      final latestParts = cleanLatest.split('.').map((p) => int.tryParse(p) ?? 0).toList();
      final currentParts = cleanCurrent.split('.').map((p) => int.tryParse(p) ?? 0).toList();

      for (int i = 0; i < 3; i++) {
        final l = i < latestParts.length ? latestParts[i] : 0;
        final c = i < currentParts.length ? currentParts[i] : 0;
        if (l > c) return true;
        if (l < c) return false;
      }
      return false;
    } catch (_) {
      return false;
    }
  }

  /// Fetches latest release metadata from GitHub repository releases endpoint.
  static Future<ReleaseInfo?> fetchLatestRelease({http.Client? client}) async {
    const fallbackRelease = ReleaseInfo(
      tagName: fallbackTagName,
      releaseNotes: '',
      parentApkUrl: 'https://github.com/schdef/familylink-buddy/releases/latest/download/parent-app-release.apk',
      childApkUrl: 'https://github.com/schdef/familylink-buddy/releases/latest/download/child-app-release.apk',
      htmlUrl: 'https://github.com/schdef/familylink-buddy/releases/latest',
    );

    final httpClient = client ?? http.Client();
    final url = Uri.parse('https://api.github.com/repos/schdef/familylink-buddy/releases/latest');
    try {
      final response = await httpClient.get(
        url,
        headers: {
          'Accept': 'application/vnd.github.v3+json',
          'User-Agent': userAgent,
        },
      ).timeout(const Duration(seconds: 10));

      if (response.statusCode == 200) {
        final jsonMap = jsonDecode(response.body) as Map<String, dynamic>;
        return ReleaseInfo.fromJson(jsonMap);
      }
      return fallbackRelease;
    } catch (e) {
      debugPrint('UpdaterService.fetchLatestRelease error: $e');
      return fallbackRelease;
    } finally {
      if (client == null) {
        httpClient.close();
      }
    }
  }

  /// Returns the Android app cache directory path via platform channel, falling back to systemTemp.
  static Future<String> getCacheDirectoryPath() async {
    if (!kIsWeb && Platform.isAndroid) {
      try {
        final cacheDir = await _platform.invokeMethod<String>('getAppCacheDir');
        if (cacheDir != null && cacheDir.isNotEmpty) {
          return cacheDir;
        }
      } catch (e) {
        debugPrint('UpdaterService.getCacheDirectoryPath error: $e');
      }
    }
    return Directory.systemTemp.path;
  }

  /// Downloads parent APK to temporary storage and invokes native package installer.
  static Future<InstallResult> downloadAndInstallParentApk({
    required String apkUrl,
    required Function(double progress) onProgress,
    http.Client? client,
  }) async {
    if (kIsWeb) {
      return InstallResult(InstallStatus.installFailed, AppStrings.current.webApkInstallUnsupported);
    }
    final httpClient = client ?? http.Client();
    try {
      File? file;
      try {
        file = await _downloadFile(
          url: apkUrl,
          fileName: 'parent-update.apk',
          onProgress: onProgress,
          client: httpClient,
        );
      } catch (e) {
        debugPrint('UpdaterService.downloadAndInstallParentApk download error: $e');
        return InstallResult(InstallStatus.downloadFailed, e.toString());
      }

      if (file == null || !await file.exists()) {
        return InstallResult(InstallStatus.downloadFailed, AppStrings.current.downloadedFileNotFound);
      }

      try {
        final bool? result = await _platform.invokeMethod<bool>('installApk', {'filePath': file.path});
        if (result == true) {
          return const InstallResult(InstallStatus.success, null);
        } else {
          return InstallResult(InstallStatus.installFailed, AppStrings.current.nativeInstallerFailed);
        }
      } on PlatformException catch (pe) {
        if (pe.code == 'PERMISSION_REQUIRED') {
          return InstallResult(InstallStatus.permissionRequired, pe.message);
        }
        return InstallResult(InstallStatus.installFailed, pe.message);
      } catch (e) {
        return InstallResult(InstallStatus.installFailed, e.toString());
      }
    } finally {
      if (client == null) {
        httpClient.close();
      }
    }
  }

  /// Downloads child APK to temporary storage for subsequent P2P push to child tablet.
  static Future<String?> downloadChildApk({
    required String apkUrl,
    required Function(double progress) onProgress,
    http.Client? client,
  }) async {
    if (kIsWeb) {
      return null;
    }
    final httpClient = client ?? http.Client();
    try {
      final file = await _downloadFile(
        url: apkUrl,
        fileName: 'child-update.apk',
        onProgress: onProgress,
        client: httpClient,
      );
      return file?.path;
    } catch (e) {
      debugPrint('UpdaterService.downloadChildApk error: $e');
      return null;
    } finally {
      if (client == null) {
        httpClient.close();
      }
    }
  }

  static Future<File?> _downloadFile({
    required String url,
    required String fileName,
    required Function(double progress) onProgress,
    required http.Client client,
  }) async {
    final releaseAssetName = fileName.contains('child')
        ? 'child-app-release.apk'
        : (fileName.contains('parent') ? 'parent-app-release.apk' : fileName);

    final candidates = <String>[
      url,
      'https://github.com/schdef/familylink-buddy/releases/latest/download/$fileName',
      'https://github.com/schdef/familylink-buddy/releases/latest/download/$releaseAssetName',
      'https://raw.githubusercontent.com/schdef/familylink-buddy/main/build/$fileName',
      'https://raw.githubusercontent.com/schdef/familylink-buddy/main/build/$releaseAssetName',
    ];
    final uniqueCandidates = candidates.toSet().toList();

    final cacheDirPath = await getCacheDirectoryPath();
    final file = File('$cacheDirPath/$fileName');
    Object? lastError;

    for (final candidateUrl in uniqueCandidates) {
      try {
        final uri = Uri.parse(candidateUrl);
        final request = http.Request('GET', uri);
        request.headers['User-Agent'] = userAgent;
        final response = await client.send(request).timeout(const Duration(seconds: 15));

        if (response.statusCode < 200 || response.statusCode >= 300) {
          throw HttpException(
            AppStrings.current.downloadUpdateHttpFailed(response.statusCode),
            uri: uri,
          );
        }

        if (await file.exists()) {
          try {
            await file.delete();
          } catch (_) {}
        }

        final totalBytes = response.contentLength ?? -1;
        final sink = file.openWrite();
        int receivedBytes = 0;
        onProgress(0.0);

        final completer = Completer<void>();

        response.stream.listen(
          (chunk) {
            sink.add(chunk);
            receivedBytes += chunk.length;
            if (totalBytes > 0) {
              final progress = (receivedBytes / totalBytes).clamp(0.0, 1.0);
              onProgress(progress);
            }
          },
          onDone: () async {
            await sink.flush();
            await sink.close();
            onProgress(1.0);
            completer.complete();
          },
          onError: (err, stackTrace) async {
            await sink.close();
            completer.completeError(err, stackTrace);
          },
          cancelOnError: true,
        );

        await completer.future;
        return file;
      } catch (e) {
        debugPrint('Download attempt failed from $candidateUrl: $e');
        lastError = e;
        if (await file.exists()) {
          try {
            await file.delete();
          } catch (_) {}
        }
      }
    }

    if (lastError != null) {
      if (lastError is Exception) {
        throw lastError;
      }
      throw Exception(lastError.toString());
    }
    throw HttpException(AppStrings.current.allDownloadCandidatesFailed);
  }

  /// Displays the interactive update dialog to check, download, and install updates.
  static Future<void> showUpdateDialog(
    BuildContext context, {
    String? childIp,
    http.Client? client,
    VoidCallback? onOpenManualP2p,
  }) async {
    await showDialog(
      context: context,
      builder: (ctx) => UpdateDialog(
        childIp: childIp,
        client: client,
        onOpenManualP2p: onOpenManualP2p,
      ),
    );
  }

  /// Silent check or manual trigger.
  static Future<void> checkForUpdates(BuildContext context) async {
    // Silent check on launch, no intrusive popups unless user manually requests updates.
  }

  static Future<int> getLocalVersionCode() async {
    try {
      final int localVersionCode = await _platform.invokeMethod('getAppVersionCode');
      return localVersionCode;
    } catch (_) {
      return 1;
    }
  }
}
