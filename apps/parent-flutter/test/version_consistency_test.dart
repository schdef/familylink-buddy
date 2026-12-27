import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:parent_app/updater/updater_service.dart';

void main() {
  Directory resolveRepoRoot() {
    final candidates = <Directory>[
      Directory.current.parent.parent,
      Directory.current,
    ];
    for (final dir in candidates) {
      if (File('${dir.path}/README.md').existsSync() &&
          File('${dir.path}/apps/parent-flutter/pubspec.yaml').existsSync()) {
        return dir;
      }
    }
    throw StateError(
      'Could not locate repository root from ${Directory.current.path}',
    );
  }

  test('version and build number match across all Parent, Child, Web, and README files', () {
    final repoRoot = resolveRepoRoot();
    final pubspec = File('${repoRoot.path}/apps/parent-flutter/pubspec.yaml').readAsStringSync();
    final pubspecMatch = RegExp(r'^version:\s*(\d+\.\d+\.\d+)\+(\d+)\s*$', multiLine: true)
        .firstMatch(pubspec);
    expect(pubspecMatch, isNotNull, reason: 'pubspec.yaml must declare version: X.Y.Z+N');
    final versionName = pubspecMatch!.group(1)!;
    final buildNumber = pubspecMatch.group(2)!;

    // 1. UpdaterService single source of truth constants
    expect(UpdaterService.currentVersion, versionName,
        reason: 'UpdaterService.currentVersion must match pubspec.yaml ($versionName)');
    expect(UpdaterService.fallbackTagName, 'v$versionName',
        reason: 'UpdaterService.fallbackTagName must match v$versionName');
    expect(UpdaterService.userAgent, 'FamilyLinkBuddy-Parent/$versionName',
        reason: 'UpdaterService.userAgent must match FamilyLinkBuddy-Parent/$versionName');

    // 2. No stale hardcoded version literals left inside class UpdaterService (ignoring comments)
    final updaterSource = File(
      '${repoRoot.path}/apps/parent-flutter/lib/updater/updater_service.dart',
    ).readAsStringSync();
    final updaterClassStart = updaterSource.indexOf('class UpdaterService');
    expect(updaterClassStart, greaterThanOrEqualTo(0));
    final updaterClassBody = updaterSource
        .substring(updaterClassStart)
        .split('\n')
        .where((line) => !line.trimLeft().startsWith('//'))
        .join('\n');
    final hardcodedVersions = RegExp(r"""['"]v?\d+\.\d+\.\d+['"]|FamilyLinkBuddy-Parent/\d+\.\d+\.\d+""")
        .allMatches(updaterClassBody)
        .map((m) => m.group(0)!)
        .toList();
    expect(
      hardcodedVersions,
      equals(["'$versionName'"]),
      reason: 'UpdaterService should declare the version literal only once (currentVersion)',
    );

    // 3. Child Android build.gradle.kts
    final gradle = File('${repoRoot.path}/apps/child-android/app/build.gradle.kts').readAsStringSync();
    final gradleCode = RegExp(r'versionCode\s*=\s*(\d+)').firstMatch(gradle)?.group(1);
    final gradleName = RegExp(r'versionName\s*=\s*"([^"]+)"').firstMatch(gradle)?.group(1);
    expect(gradleName, versionName, reason: 'Child build.gradle.kts versionName must match pubspec.yaml');
    expect(gradleCode, buildNumber, reason: 'Child build.gradle.kts versionCode must match pubspec.yaml build number');

    // 4. README.md active version markers
    final readme = File('${repoRoot.path}/README.md').readAsStringSync();
    expect(readme, contains('Version-v$versionName-'),
        reason: 'README.md badge must reference v$versionName');
    expect(readme, contains('(latest: **v$versionName**)'),
        reason: 'README.md What\'s New header must reference latest: **v$versionName**');
    expect(readme, contains('Download Pre-Compiled Release Artifacts (v$versionName)'),
        reason: 'README.md download heading must reference v$versionName');

    // 5. Built Web PWA version.json
    final webVersionFile = File('${repoRoot.path}/build/parent-app-web/version.json');
    expect(webVersionFile.existsSync(), isTrue, reason: 'build/parent-app-web/version.json must exist');
    final webVersion = jsonDecode(webVersionFile.readAsStringSync()) as Map<String, dynamic>;
    expect(webVersion['version'], versionName,
        reason: 'build/parent-app-web/version.json version must match pubspec.yaml');
    expect(webVersion['build_number'], buildNumber,
        reason: 'build/parent-app-web/version.json build_number must match pubspec.yaml');
  });
}
