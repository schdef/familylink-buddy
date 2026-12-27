import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

void main() {
  Directory resolveLayoutDir() {
    final candidates = <Directory>[
      Directory('${Directory.current.path}/android/app/src/main/res/layout'),
      Directory('${Directory.current.path}/apps/parent-flutter/android/app/src/main/res/layout'),
    ];
    for (final dir in candidates) {
      if (dir.existsSync()) return dir;
    }
    throw StateError('Could not locate Android layout dir from ${Directory.current.path}');
  }

  /// Extracts opening tag content for a specific `android:id="@+id/<viewId>"`.
  String extractElementTag(String xml, String viewId) {
    final pattern = RegExp(
      r'<([A-Za-z0-9_.]+)\b[^>]*android:id="@\+id/' + RegExp.escape(viewId) + r'"[^>]*>',
      dotAll: true,
    );
    final match = pattern.firstMatch(xml);
    expect(match, isNotNull, reason: 'Missing required view id @+id/$viewId');
    return match!.group(0)!;
  }

  /// Extracts a numeric `sp` value from an attribute inside an element tag.
  double extractSp(String tag, String attrName) {
    final match = RegExp(attrName + r'="(\d+(?:\.\d+)?)sp"').firstMatch(tag);
    expect(match, isNotNull, reason: 'Missing $attrName in tag:\n$tag');
    return double.parse(match!.group(1)!);
  }

  /// Extracts a numeric `dp` value from an attribute inside an element tag.
  double extractDp(String tag, String attrName) {
    final match = RegExp(attrName + r'="(\d+(?:\.\d+)?)dp"').firstMatch(tag);
    expect(match, isNotNull, reason: 'Missing $attrName in tag:\n$tag');
    return double.parse(match!.group(1)!);
  }

  test('All Parent widget XML layouts enforce >= 12sp minimum font size', () {
    final layoutDir = resolveLayoutDir();
    final files = [
      'widget_tablet_glance.xml',
      'widget_quick_action_bar.xml',
      'widget_quick_silence.xml',
      'item_widget_config_device.xml',
    ];
    final textSizeRegex = RegExp(r'android:textSize="(\d+(?:\.\d+)?)sp"');

    for (final name in files) {
      final content = File('${layoutDir.path}/$name').readAsStringSync();
      final matches = textSizeRegex.allMatches(content).toList();
      expect(matches, isNotEmpty, reason: '$name should declare at least one textSize');
      for (final m in matches) {
        final sp = double.parse(m.group(1)!);
        expect(
          sp,
          greaterThanOrEqualTo(12.0),
          reason: '$name has sub-12sp textSize (${sp}sp)',
        );
      }
    }
  });

  test('widget_tablet_glance.xml preserves IDs, typography hierarchy, and >= 48dp action buttons', () {
    final xml = File('${resolveLayoutDir().path}/widget_tablet_glance.xml').readAsStringSync();

    // Required text views & typography scale
    expect(extractSp(extractElementTag(xml, 'widget_device_name'), 'android:textSize'), greaterThanOrEqualTo(17.0));
    expect(extractSp(extractElementTag(xml, 'widget_screen_time_text'), 'android:textSize'), greaterThanOrEqualTo(13.0));
    expect(extractSp(extractElementTag(xml, 'widget_status_text'), 'android:textSize'), greaterThanOrEqualTo(12.0));
    expect(extractSp(extractElementTag(xml, 'widget_updated_at'), 'android:textSize'), greaterThanOrEqualTo(12.0));
    expect(extractSp(extractElementTag(xml, 'widget_battery_text'), 'android:textSize'), greaterThanOrEqualTo(12.0));
    expect(extractSp(extractElementTag(xml, 'widget_audio_text'), 'android:textSize'), greaterThanOrEqualTo(12.0));

    // Action buttons: >= 48dp height with 26dp icons
    final buttonIds = [
      'widget_btn_refresh',
      'widget_btn_stop_audio',
      'widget_btn_lock',
      'widget_btn_capture',
    ];
    for (final id in buttonIds) {
      final btnTag = extractElementTag(xml, id);
      expect(
        extractDp(btnTag, 'android:layout_height'),
        greaterThanOrEqualTo(48.0),
        reason: '$id height must be >= 48dp',
      );
      final blockPattern = RegExp(
        r'<LinearLayout\b[^>]*android:id="@\+id/' + RegExp.escape(id) + r'"[^>]*>.*?</LinearLayout>',
        dotAll: true,
      );
      final block = blockPattern.firstMatch(xml)?.group(0);
      expect(block, isNotNull, reason: 'Could not extract $id container block');
      expect(block!, contains('android:layout_width="26dp"'));
      expect(block, contains('android:layout_height="26dp"'));
    }
  });

  test('widget_quick_action_bar.xml preserves IDs, typography hierarchy, and >= 48dp buttons', () {
    final xml = File('${resolveLayoutDir().path}/widget_quick_action_bar.xml').readAsStringSync();

    expect(extractSp(extractElementTag(xml, 'qab_device_name'), 'android:textSize'), greaterThanOrEqualTo(16.0));
    expect(extractSp(extractElementTag(xml, 'qab_battery_text'), 'android:textSize'), greaterThanOrEqualTo(13.0));

    final stopTag = extractElementTag(xml, 'qab_btn_stop_audio');
    expect(extractDp(stopTag, 'android:layout_width'), greaterThanOrEqualTo(54.0));
    expect(extractDp(stopTag, 'android:minHeight'), greaterThanOrEqualTo(48.0));

    final lockTag = extractElementTag(xml, 'qab_btn_lock');
    expect(extractDp(lockTag, 'android:layout_width'), greaterThanOrEqualTo(54.0));
    expect(extractDp(lockTag, 'android:minHeight'), greaterThanOrEqualTo(48.0));

    final bonusBlockPattern = RegExp(
      r'<LinearLayout\b[^>]*android:id="@\+id/qab_btn_bonus_15"[^>]*>.*?</LinearLayout>',
      dotAll: true,
    );
    final bonusBlock = bonusBlockPattern.firstMatch(xml)?.group(0);
    expect(bonusBlock, isNotNull);
    expect(extractSp(bonusBlock!, 'android:textSize'), greaterThanOrEqualTo(16.0));
    expect(extractDp(extractElementTag(xml, 'qab_btn_bonus_15'), 'android:minHeight'), greaterThanOrEqualTo(48.0));
  });

  test('widget_quick_silence.xml preserves label ID and >= 12sp font size', () {
    final xml = File('${resolveLayoutDir().path}/widget_quick_silence.xml').readAsStringSync();
    expect(extractSp(extractElementTag(xml, 'quick_silence_label'), 'android:textSize'), greaterThanOrEqualTo(12.0));
  });
}
