import 'package:flutter/material.dart';
import 'package:provider/provider.dart';
import 'time_bank_repository.dart';
import '../l10n/app_strings.dart';
import '../pairing/pairing_repository.dart';

class TimeBankSettingsScreen extends StatefulWidget {
  final PairedDevice device;

  const TimeBankSettingsScreen({
    super.key,
    required this.device,
  });

  @override
  State<TimeBankSettingsScreen> createState() => _TimeBankSettingsScreenState();
}

class _TimeBankSettingsScreenState extends State<TimeBankSettingsScreen> {
  @override
  Widget build(BuildContext context) {
    return Scaffold(
      backgroundColor: const Color(0xFF0F172A),
      appBar: AppBar(
        title: Text(context.strings.timeBankSettingsTitle),
        backgroundColor: const Color(0xFF1E293B),
        elevation: 0,
      ),
      body: Consumer<TimeBankRepository>(
        builder: (context, repo, child) {
          final strings = context.strings;
          return ListView(
            padding: EdgeInsets.fromLTRB(
              24,
              24,
              24,
              24 + MediaQuery.paddingOf(context).bottom,
            ),
            children: [
              // Main description card
              Container(
                padding: const EdgeInsets.all(16),
                decoration: BoxDecoration(
                  color: const Color(0xFF6366F1).withValues(alpha: 0.1),
                  borderRadius: BorderRadius.circular(16),
                  border: Border.all(
                    color: const Color(0xFF6366F1).withValues(alpha: 0.3),
                  ),
                ),
                child: Row(
                  children: [
                    const Icon(Icons.info_outline, color: Color(0xFF6366F1)),
                    const SizedBox(width: 12),
                    Expanded(
                      child: Text(
                        strings.timeBankSettingsInfo,
                        style: const TextStyle(color: Colors.white, fontSize: 14),
                      ),
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 24),

              // Switch 1: timeBankEnabled
              Card(
                color: const Color(0xFF1E293B),
                shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(16)),
                child: Padding(
                  padding: const EdgeInsets.all(16.0),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(
                        mainAxisAlignment: MainAxisAlignment.spaceBetween,
                        children: [
                          Expanded(
                            child: Text(
                              strings.enableTimeBank,
                              style: const TextStyle(
                                color: Colors.white,
                                fontWeight: FontWeight.bold,
                                fontSize: 16,
                              ),
                            ),
                          ),
                          Switch(
                            key: const ValueKey('switch_time_bank_enabled'),
                            value: repo.isEnabled,
                            activeThumbColor: const Color(0xFF6366F1),
                            onChanged: (val) async {
                              final messenger = ScaffoldMessenger.of(context);
                              final syncFailedMsg = strings.timeBankSyncFailed;
                              final ok = await repo.setTimeBankEnabled(
                                widget.device.fcmToken,
                                val,
                                localIpAddress: widget.device.localIpAddress,
                              );
                              if (mounted && !ok) {
                                messenger.showSnackBar(
                                  SnackBar(
                                    content: Text(syncFailedMsg),
                                    backgroundColor: const Color(0xFFEF4444),
                                    duration: const Duration(seconds: 2),
                                  ),
                                );
                              }
                            },
                          ),
                        ],
                      ),
                      const SizedBox(height: 8),
                      Text(
                        strings.enableTimeBankDesc,
                        style: const TextStyle(color: Color(0xFF94A3B8), fontSize: 13),
                      ),
                    ],
                  ),
                ),
              ),
              const SizedBox(height: 16),

              // Switch 2: timeBankChildVisible
              Card(
                color: const Color(0xFF1E293B),
                shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(16)),
                child: Padding(
                  padding: const EdgeInsets.all(16.0),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(
                        mainAxisAlignment: MainAxisAlignment.spaceBetween,
                        children: [
                          Expanded(
                            child: Text(
                              strings.visibleToChildTitle,
                              style: const TextStyle(
                                color: Colors.white,
                                fontWeight: FontWeight.bold,
                                fontSize: 16,
                              ),
                            ),
                          ),
                          Switch(
                            key: const ValueKey('switch_time_bank_child_visible'),
                            value: repo.isChildVisible,
                            activeThumbColor: const Color(0xFF6366F1),
                            onChanged: (val) async {
                              final messenger = ScaffoldMessenger.of(context);
                              final syncFailedMsg = strings.timeBankSyncFailed;
                              final ok = await repo.setChildVisible(
                                widget.device.fcmToken,
                                val,
                                localIpAddress: widget.device.localIpAddress,
                              );
                              if (mounted && !ok) {
                                messenger.showSnackBar(
                                  SnackBar(
                                    content: Text(syncFailedMsg),
                                    backgroundColor: const Color(0xFFEF4444),
                                    duration: const Duration(seconds: 2),
                                  ),
                                );
                              }
                            },
                          ),
                        ],
                      ),
                      const SizedBox(height: 8),
                      Text(
                        strings.visibleToChildDesc,
                        style: const TextStyle(color: Color(0xFF94A3B8), fontSize: 13),
                      ),
                    ],
                  ),
                ),
              ),
            ],
          );
        },
      ),
    );
  }
}
