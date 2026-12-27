import '../l10n/app_strings.dart';
import 'comms_models.dart';

/// Base item rendered inside the reversed Family Chat timeline list.
sealed class ChatTimelineItem {
  const ChatTimelineItem();
}

/// Centered WhatsApp-style date separator pill above the earliest message of a calendar day.
final class ChatDateSeparatorItem extends ChatTimelineItem {
  final String dayKey;
  final String label;

  const ChatDateSeparatorItem({
    required this.dayKey,
    required this.label,
  });
}

/// Individual chat message bubble entry in the timeline.
final class ChatMessageItem extends ChatTimelineItem {
  final FamilyMessage message;

  const ChatMessageItem(this.message);
}

/// Pure calendar-day formatting and reversed-timeline grouping helpers for Family Chat.
class ChatDateFormatter {
  static const List<String> _enMonths = [
    'Jan',
    'Feb',
    'Mar',
    'Apr',
    'May',
    'Jun',
    'Jul',
    'Aug',
    'Sep',
    'Oct',
    'Nov',
    'Dec',
  ];

  /// Returns an ISO-8601 local calendar day key (`YYYY-MM-DD`) for [dt].
  static String dayKey(DateTime dt) {
    final y = dt.year.toString().padLeft(4, '0');
    final m = dt.month.toString().padLeft(2, '0');
    final d = dt.day.toString().padLeft(2, '0');
    return '$y-$m-$d';
  }

  /// Formats a relative day label using local calendar-day comparison:
  /// today -> `Today`/`Heute`, yesterday -> `Yesterday`/`Gestern`,
  /// older -> `dd.MM.yyyy` (DE) or `MMM d, yyyy` (EN).
  static String formatDayLabel(
    int timestampMs, {
    required AppStrings strings,
    DateTime? now,
  }) {
    final reference = now ?? DateTime.now();
    final msgDt = DateTime.fromMillisecondsSinceEpoch(timestampMs);
    final msgDate = DateTime(msgDt.year, msgDt.month, msgDt.day);
    final todayDate = DateTime(reference.year, reference.month, reference.day);
    // DateTime constructor normalizes day - 1 cleanly across month/year/leap-year/DST boundaries.
    final yesterdayDate = DateTime(
      reference.year,
      reference.month,
      reference.day - 1,
    );

    if (msgDate == todayDate) {
      return strings.today;
    }
    if (msgDate == yesterdayDate) {
      return strings.yesterday;
    }
    if (strings.languageCode == 'de') {
      final dd = msgDate.day.toString().padLeft(2, '0');
      final mm = msgDate.month.toString().padLeft(2, '0');
      return '$dd.$mm.${msgDate.year}';
    }
    return '${_enMonths[msgDate.month - 1]} ${msgDate.day}, ${msgDate.year}';
  }

  /// Builds a reversed timeline for `ListView(reverse: true)` so index `0` is the newest
  /// message and each [ChatDateSeparatorItem] sits immediately after (visually above) the
  /// earliest message of its local calendar day.
  static List<ChatTimelineItem> buildReversedTimeline(
    List<FamilyMessage> messages, {
    required AppStrings strings,
    DateTime? now,
  }) {
    if (messages.isEmpty) return const [];
    final reference = now ?? DateTime.now();
    final chronological = <ChatTimelineItem>[];
    String? lastKey;

    for (final msg in messages) {
      final key = dayKey(DateTime.fromMillisecondsSinceEpoch(msg.timestamp));
      if (key != lastKey) {
        chronological.add(
          ChatDateSeparatorItem(
            dayKey: key,
            label: formatDayLabel(
              msg.timestamp,
              strings: strings,
              now: reference,
            ),
          ),
        );
        lastKey = key;
      }
      chronological.add(ChatMessageItem(msg));
    }

    return chronological.reversed.toList(growable: false);
  }
}
