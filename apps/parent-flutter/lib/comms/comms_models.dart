import 'dart:convert';
import 'package:flutter/foundation.dart';

enum CallType {
  incoming,
  outgoing,
  missed,
  rejected;

  static CallType fromString(String? value) {
    if (value == null) return CallType.incoming;
    switch (value.toUpperCase().trim()) {
      case 'INCOMING':
        return CallType.incoming;
      case 'OUTGOING':
        return CallType.outgoing;
      case 'MISSED':
        return CallType.missed;
      case 'REJECTED':
        return CallType.rejected;
      default:
        return CallType.incoming;
    }
  }

  String toUppercaseString() {
    switch (this) {
      case CallType.incoming:
        return 'INCOMING';
      case CallType.outgoing:
        return 'OUTGOING';
      case CallType.missed:
        return 'MISSED';
      case CallType.rejected:
        return 'REJECTED';
    }
  }
}

class CallRecord {
  final String id;
  final String phoneNumber;
  final String? contactName;
  final CallType callType;
  final int timestamp;
  final int durationSeconds;

  const CallRecord({
    required this.id,
    required this.phoneNumber,
    this.contactName,
    required this.callType,
    required this.timestamp,
    required this.durationSeconds,
  });

  DateTime get dateTime => DateTime.fromMillisecondsSinceEpoch(timestamp);

  String get displayName =>
      (contactName != null && contactName!.trim().isNotEmpty)
          ? contactName!.trim()
          : phoneNumber;

  CallRecord copyWith({
    String? id,
    String? phoneNumber,
    String? contactName,
    CallType? callType,
    int? timestamp,
    int? durationSeconds,
  }) {
    return CallRecord(
      id: id ?? this.id,
      phoneNumber: phoneNumber ?? this.phoneNumber,
      contactName: contactName ?? this.contactName,
      callType: callType ?? this.callType,
      timestamp: timestamp ?? this.timestamp,
      durationSeconds: durationSeconds ?? this.durationSeconds,
    );
  }

  factory CallRecord.fromJson(Map<String, dynamic> json) {
    return CallRecord(
      id: json['id']?.toString() ?? '',
      phoneNumber: json['phoneNumber']?.toString() ??
          json['number']?.toString() ??
          '',
      contactName: json['contactName']?.toString() ?? json['name']?.toString(),
      callType: CallType.fromString(
        json['callType']?.toString() ?? json['type']?.toString(),
      ),
      timestamp: (json['timestamp'] is num)
          ? (json['timestamp'] as num).toInt()
          : (int.tryParse(json['timestamp']?.toString() ?? '') ?? 0),
      durationSeconds: (json['durationSeconds'] is num)
          ? (json['durationSeconds'] as num).toInt()
          : (json['duration'] is num)
              ? (json['duration'] as num).toInt()
              : (int.tryParse(json['durationSeconds']?.toString() ??
                      json['duration']?.toString() ??
                      '') ??
                  0),
    );
  }

  Map<String, dynamic> toJson() => {
    'id': id,
    'phoneNumber': phoneNumber,
    'contactName': contactName,
    'callType': callType.toUppercaseString(),
    'timestamp': timestamp,
    'durationSeconds': durationSeconds,
  };

  @override
  bool operator ==(Object other) =>
      identical(this, other) ||
      other is CallRecord &&
          runtimeType == other.runtimeType &&
          id == other.id &&
          phoneNumber == other.phoneNumber &&
          contactName == other.contactName &&
          callType == other.callType &&
          timestamp == other.timestamp &&
          durationSeconds == other.durationSeconds;

  @override
  int get hashCode =>
      id.hashCode ^
      phoneNumber.hashCode ^
      (contactName?.hashCode ?? 0) ^
      callType.hashCode ^
      timestamp.hashCode ^
      durationSeconds.hashCode;

  @override
  String toString() =>
      'CallRecord(id: $id, phone: $phoneNumber, name: $contactName, type: $callType, timestamp: $timestamp, duration: ${durationSeconds}s)';
}

class ChatMessageRecord {
  final String id;
  final String appPackage;
  final String appName;
  final String senderOrChat;
  final String text;
  final bool isOutgoing;
  final int timestamp;

  const ChatMessageRecord({
    required this.id,
    required this.appPackage,
    required this.appName,
    required this.senderOrChat,
    required this.text,
    required this.isOutgoing,
    required this.timestamp,
  });

  DateTime get dateTime => DateTime.fromMillisecondsSinceEpoch(timestamp);

  ChatMessageRecord copyWith({
    String? id,
    String? appPackage,
    String? appName,
    String? senderOrChat,
    String? text,
    bool? isOutgoing,
    int? timestamp,
  }) {
    return ChatMessageRecord(
      id: id ?? this.id,
      appPackage: appPackage ?? this.appPackage,
      appName: appName ?? this.appName,
      senderOrChat: senderOrChat ?? this.senderOrChat,
      text: text ?? this.text,
      isOutgoing: isOutgoing ?? this.isOutgoing,
      timestamp: timestamp ?? this.timestamp,
    );
  }

  factory ChatMessageRecord.fromJson(Map<String, dynamic> json) {
    final rawOutgoing = json['isOutgoing'] ?? json['outgoing'];
    final bool isOutgoing = rawOutgoing == true ||
        rawOutgoing?.toString().toLowerCase() == 'true';

    return ChatMessageRecord(
      id: json['id']?.toString() ?? '',
      appPackage: json['appPackage']?.toString() ??
          json['package']?.toString() ??
          '',
      appName: json['appName']?.toString() ?? '',
      senderOrChat: json['senderOrChat']?.toString() ??
          json['sender']?.toString() ??
          json['chat']?.toString() ??
          '',
      text: json['text']?.toString() ??
          json['message']?.toString() ??
          json['body']?.toString() ??
          '',
      isOutgoing: isOutgoing,
      timestamp: (json['timestamp'] is num)
          ? (json['timestamp'] as num).toInt()
          : (int.tryParse(json['timestamp']?.toString() ?? '') ?? 0),
    );
  }

  Map<String, dynamic> toJson() => {
    'id': id,
    'appPackage': appPackage,
    'appName': appName,
    'senderOrChat': senderOrChat,
    'text': text,
    'isOutgoing': isOutgoing,
    'timestamp': timestamp,
  };

  @override
  bool operator ==(Object other) =>
      identical(this, other) ||
      other is ChatMessageRecord &&
          runtimeType == other.runtimeType &&
          id == other.id &&
          appPackage == other.appPackage &&
          appName == other.appName &&
          senderOrChat == other.senderOrChat &&
          text == other.text &&
          isOutgoing == other.isOutgoing &&
          timestamp == other.timestamp;

  @override
  int get hashCode =>
      id.hashCode ^
      appPackage.hashCode ^
      appName.hashCode ^
      senderOrChat.hashCode ^
      text.hashCode ^
      isOutgoing.hashCode ^
      timestamp.hashCode;

  @override
  String toString() =>
      'ChatMessageRecord(id: $id, app: $appName, package: $appPackage, sender: $senderOrChat, isOutgoing: $isOutgoing, timestamp: $timestamp, text: $text)';
}

enum MessageReceiptStatus { sending, failed, sent, delivered, read }

class FamilyMessage {
  final String id;
  final String sender; // 'parent' or 'child'
  final String type; // 'text' or 'voice'
  final String text;
  final int durationMs;
  final List<int> waveform;
  final int timestamp;
  final int? editedAt;
  final Map<String, String> reactions;
  final bool isSending;
  final bool localFailed;

  const FamilyMessage({
    required this.id,
    required this.sender,
    required this.type,
    this.text = '',
    this.durationMs = 0,
    this.waveform = const [],
    required this.timestamp,
    this.editedAt,
    this.reactions = const {},
    this.isSending = false,
    this.localFailed = false,
  });

  bool get isFromParent => sender.toLowerCase().trim() == 'parent';
  bool get isVoice => type.toLowerCase().trim() == 'voice';
  bool get isEdited => editedAt != null && editedAt! > 0;
  DateTime get dateTime => DateTime.fromMillisecondsSinceEpoch(timestamp);

  String get formattedDuration => formatDurationMs(durationMs);

  static String formatDurationMs(int ms) {
    if (ms <= 0) return '0:00';
    final totalSeconds = (ms / 1000).round();
    final minutes = totalSeconds ~/ 60;
    final seconds = totalSeconds % 60;
    return '$minutes:${seconds.toString().padLeft(2, '0')}';
  }

  FamilyMessage copyWith({
    String? id,
    String? sender,
    String? type,
    String? text,
    int? durationMs,
    List<int>? waveform,
    int? timestamp,
    int? editedAt,
    bool clearEditedAt = false,
    Map<String, String>? reactions,
    bool? isSending,
    bool? localFailed,
  }) {
    return FamilyMessage(
      id: id ?? this.id,
      sender: sender ?? this.sender,
      type: type ?? this.type,
      text: text ?? this.text,
      durationMs: durationMs ?? this.durationMs,
      waveform: waveform ?? this.waveform,
      timestamp: timestamp ?? this.timestamp,
      editedAt: clearEditedAt ? null : (editedAt ?? this.editedAt),
      reactions: reactions ?? this.reactions,
      isSending: isSending ?? this.isSending,
      localFailed: localFailed ?? this.localFailed,
    );
  }

  static List<int> _parseWaveform(dynamic raw) {
    if (raw == null) return const [];
    if (raw is List) {
      return raw
          .map((e) => (e is num) ? e.toInt() : (int.tryParse(e.toString()) ?? 0))
          .map((v) => v.clamp(0, 100))
          .toList();
    }
    if (raw is String && raw.trim().isNotEmpty) {
      try {
        final decoded = jsonDecode(raw);
        if (decoded is List) {
          return _parseWaveform(decoded);
        }
      } catch (_) {}
    }
    return const [];
  }

  static int? _parseOptionalInt(dynamic raw) {
    if (raw == null) return null;
    final parsed = (raw is num) ? raw.toInt() : int.tryParse(raw.toString());
    if (parsed == null || parsed <= 0) return null;
    return parsed;
  }

  static Map<String, String> _parseReactions(dynamic raw) {
    if (raw == null) return const {};
    if (raw is Map) {
      final result = <String, String>{};
      raw.forEach((key, value) {
        final k = key?.toString().trim() ?? '';
        final v = value?.toString().trim() ?? '';
        if (k.isNotEmpty && v.isNotEmpty) {
          result[k] = v;
        }
      });
      return Map.unmodifiable(result);
    }
    if (raw is String && raw.trim().isNotEmpty) {
      try {
        final decoded = jsonDecode(raw);
        if (decoded is Map) {
          return _parseReactions(decoded);
        }
      } catch (_) {}
    }
    return const {};
  }

  factory FamilyMessage.fromJson(Map<String, dynamic> json) {
    return FamilyMessage(
      id: json['id']?.toString() ?? '',
      sender: json['sender']?.toString() ?? 'child',
      type: json['type']?.toString() ?? 'text',
      text: json['text']?.toString() ?? '',
      durationMs: (json['durationMs'] is num)
          ? (json['durationMs'] as num).toInt()
          : (int.tryParse(json['durationMs']?.toString() ?? '') ?? 0),
      waveform: _parseWaveform(json['waveform']),
      timestamp: (json['timestamp'] is num)
          ? (json['timestamp'] as num).toInt()
          : (int.tryParse(json['timestamp']?.toString() ?? '') ?? 0),
      editedAt: _parseOptionalInt(json['editedAt'] ?? json['edited_at']),
      reactions: _parseReactions(json['reactions'] ?? json['reactionsJson']),
      isSending: json['isSending'] == true,
      localFailed: json['localFailed'] == true,
    );
  }

  Map<String, dynamic> toJson() => {
        'id': id,
        'sender': sender,
        'type': type,
        'text': text,
        'durationMs': durationMs,
        'waveform': waveform,
        'timestamp': timestamp,
        if (editedAt != null && editedAt! > 0) 'editedAt': editedAt,
        'reactions': reactions,
      };

  @override
  bool operator ==(Object other) =>
      identical(this, other) ||
      other is FamilyMessage &&
          runtimeType == other.runtimeType &&
          id == other.id &&
          sender == other.sender &&
          type == other.type &&
          text == other.text &&
          durationMs == other.durationMs &&
          listEquals(waveform, other.waveform) &&
          timestamp == other.timestamp &&
          editedAt == other.editedAt &&
          mapEquals(reactions, other.reactions) &&
          isSending == other.isSending &&
          localFailed == other.localFailed;

  @override
  int get hashCode =>
      id.hashCode ^
      sender.hashCode ^
      type.hashCode ^
      text.hashCode ^
      durationMs.hashCode ^
      Object.hashAll(waveform) ^
      timestamp.hashCode ^
      (editedAt?.hashCode ?? 0) ^
      Object.hashAllUnordered(
        reactions.entries.map((e) => Object.hash(e.key, e.value)),
      ) ^
      isSending.hashCode ^
      localFailed.hashCode;

  @override
  String toString() =>
      'FamilyMessage(id: $id, sender: $sender, type: $type, durationMs: $durationMs, timestamp: $timestamp, editedAt: $editedAt, reactions: $reactions, text: $text)';
}
