import 'package:flutter/material.dart';
import 'package:provider/provider.dart';
import '../app_limits/app_limits_repository.dart';
import '../l10n/app_strings.dart';
import '../pairing/pairing_repository.dart';
import 'time_bank_repository.dart';

class TimeBankActivityScreen extends StatefulWidget {
  final PairedDevice device;

  const TimeBankActivityScreen({
    super.key,
    required this.device,
  });

  @override
  State<TimeBankActivityScreen> createState() => _TimeBankActivityScreenState();
}

class _TimeBankActivityScreenState extends State<TimeBankActivityScreen> {
  int _selectedFilter = 0; // 0 = Day, 1 = Week, 2 = Month

  List<TransactionModel> _filterTransactions(List<TransactionModel> txs) {
    final now = DateTime.now();
    if (_selectedFilter == 0) {
      return txs.where((t) {
        return t.timestamp.year == now.year &&
            t.timestamp.month == now.month &&
            t.timestamp.day == now.day;
      }).toList();
    } else if (_selectedFilter == 1) {
      return txs.where((t) {
        final diff = now.difference(t.timestamp).inDays;
        return diff <= 7;
      }).toList();
    } else {
      return txs.where((t) {
        return t.timestamp.month == now.month && t.timestamp.year == now.year;
      }).toList();
    }
  }

  @override
  Widget build(BuildContext context) {
    final strings = context.strings;

    return Scaffold(
      backgroundColor: const Color(0xFF0F172A),
      appBar: AppBar(
        title: Text(strings.activityHistoryTitle),
        backgroundColor: const Color(0xFF1E293B),
        elevation: 0,
      ),
      body: Consumer<TimeBankRepository>(
        builder: (context, repo, child) {
          final filteredTxs = _filterTransactions(repo.transactions);

          int earned = 0;
          int spent = 0;

          for (var tx in filteredTxs) {
            if (tx.type == 'COIN_ACTIVATION') {
              spent += tx.amount.abs();
            } else if (tx.amount >= 0) {
              earned += tx.amount;
            } else {
              spent += tx.amount.abs();
            }
          }

          return Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              // Segmented Filter Bar
              Container(
                color: const Color(0xFF1E293B),
                padding:
                    const EdgeInsets.symmetric(vertical: 12, horizontal: 16),
                child: Row(
                  children: [
                    Expanded(
                      child: GestureDetector(
                        onTap: () => setState(() => _selectedFilter = 0),
                        child: Container(
                          padding: const EdgeInsets.symmetric(vertical: 10),
                          decoration: BoxDecoration(
                            color: _selectedFilter == 0
                                ? const Color(0xFF6366F1)
                                : Colors.transparent,
                            borderRadius: BorderRadius.circular(10),
                          ),
                          alignment: Alignment.center,
                          child: Text(
                            strings.todayFilter,
                            style: TextStyle(
                              color: _selectedFilter == 0
                                  ? Colors.white
                                  : const Color(0xFF94A3B8),
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                        ),
                      ),
                    ),
                    Expanded(
                      child: GestureDetector(
                        onTap: () => setState(() => _selectedFilter = 1),
                        child: Container(
                          padding: const EdgeInsets.symmetric(vertical: 10),
                          decoration: BoxDecoration(
                            color: _selectedFilter == 1
                                ? const Color(0xFF6366F1)
                                : Colors.transparent,
                            borderRadius: BorderRadius.circular(10),
                          ),
                          alignment: Alignment.center,
                          child: Text(
                            strings.weekFilter,
                            style: TextStyle(
                              color: _selectedFilter == 1
                                  ? Colors.white
                                  : const Color(0xFF94A3B8),
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                        ),
                      ),
                    ),
                    Expanded(
                      child: GestureDetector(
                        onTap: () => setState(() => _selectedFilter = 2),
                        child: Container(
                          padding: const EdgeInsets.symmetric(vertical: 10),
                          decoration: BoxDecoration(
                            color: _selectedFilter == 2
                                ? const Color(0xFF6366F1)
                                : Colors.transparent,
                            borderRadius: BorderRadius.circular(10),
                          ),
                          alignment: Alignment.center,
                          child: Text(
                            strings.monthFilter,
                            style: TextStyle(
                              color: _selectedFilter == 2
                                  ? Colors.white
                                  : const Color(0xFF94A3B8),
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                        ),
                      ),
                    ),
                  ],
                ),
              ),

              // Summary Card
              Padding(
                padding: const EdgeInsets.all(24),
                child: Container(
                  padding: const EdgeInsets.all(20),
                  decoration: BoxDecoration(
                    color: const Color(0xFF1E293B),
                    borderRadius: BorderRadius.circular(20),
                    border: Border.all(color: const Color(0xFF334155)),
                  ),
                  child: Row(
                    mainAxisAlignment: MainAxisAlignment.spaceAround,
                    children: [
                      Expanded(
                        child: Column(
                          children: [
                            Text(
                              strings.earned,
                              style: const TextStyle(
                                color: Color(0xFF94A3B8),
                                fontSize: 14,
                              ),
                              overflow: TextOverflow.ellipsis,
                            ),
                            const SizedBox(height: 8),
                            FittedBox(
                              fit: BoxFit.scaleDown,
                              child: Text(
                                '+$earned${strings.shortMinuteUnit} ⏳',
                                style: const TextStyle(
                                  color: Color(0xFF10B981),
                                  fontSize: 24,
                                  fontWeight: FontWeight.bold,
                                ),
                              ),
                            ),
                          ],
                        ),
                      ),
                      Container(
                        width: 1,
                        height: 40,
                        margin: const EdgeInsets.symmetric(horizontal: 8),
                        color: const Color(0xFF334155),
                      ),
                      Expanded(
                        child: Column(
                          children: [
                            Text(
                              strings.spent,
                              style: const TextStyle(
                                color: Color(0xFF94A3B8),
                                fontSize: 14,
                              ),
                              overflow: TextOverflow.ellipsis,
                            ),
                            const SizedBox(height: 8),
                            FittedBox(
                              fit: BoxFit.scaleDown,
                              child: Text(
                                '-$spent${strings.shortMinuteUnit} ⏳',
                                style: const TextStyle(
                                  color: Color(0xFFEF4444),
                                  fontSize: 24,
                                  fontWeight: FontWeight.bold,
                                ),
                              ),
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                ),
              ),

              // Transactions list
              Expanded(
                child: filteredTxs.isEmpty
                    ? Center(
                        child: Text(
                          strings.noActivitiesPeriod,
                          style: const TextStyle(color: Color(0xFF94A3B8)),
                        ),
                      )
                    : ListView.builder(
                        padding: EdgeInsets.fromLTRB(
                          24,
                          0,
                          24,
                          16 + MediaQuery.paddingOf(context).bottom,
                        ),
                        itemCount: filteredTxs.length,
                        itemBuilder: (context, index) {
                          final tx = filteredTxs[index];
                          final isActivation = tx.type == 'COIN_ACTIVATION';
                          final isPositive = !isActivation && tx.amount >= 0;
                          final accentColor = isActivation
                              ? const Color(0xFF38BDF8)
                              : (isPositive
                                  ? const Color(0xFF10B981)
                                  : const Color(0xFFEF4444));
                          final badgeLabel = switch (tx.type) {
                            'COIN_ACTIVATION' => strings.coinActivationBadge,
                            'MANUAL_AWARD' => strings.manualAwardBadge,
                            'MANUAL_DEDUCT' => strings.manualDeductBadge,
                            _ => isPositive
                                ? strings.manualAwardBadge
                                : strings.manualDeductBadge,
                          };
                          final amountText = isActivation
                              ? '-${tx.amount.abs()}${strings.shortMinuteUnit}'
                              : (isPositive
                                  ? '+${tx.amount}${strings.shortMinuteUnit}'
                                  : '${tx.amount}${strings.shortMinuteUnit}');
                          String? catLabel;
                          if (tx.categoryId != null && tx.categoryId!.isNotEmpty) {
                            try {
                              catLabel = Provider.of<AppLimitsRepository>(
                                context,
                                listen: false,
                              ).state.resolveCategoryName(tx.categoryId!);
                            } catch (_) {
                              catLabel = tx.categoryId;
                            }
                          }
                          return Container(
                            margin: const EdgeInsets.only(bottom: 12),
                            padding: const EdgeInsets.all(16),
                            decoration: BoxDecoration(
                              color: const Color(0xFF1E293B)
                                  .withValues(alpha: 0.4),
                              borderRadius: BorderRadius.circular(16),
                              border: Border.all(
                                color: accentColor.withValues(alpha: 0.25),
                              ),
                            ),
                            child: Row(
                              children: [
                                Text(
                                  tx.emoji,
                                  style: const TextStyle(fontSize: 28),
                                ),
                                const SizedBox(width: 16),
                                Expanded(
                                  child: Column(
                                    crossAxisAlignment:
                                        CrossAxisAlignment.start,
                                    children: [
                                      Text(
                                        tx.description,
                                        style: const TextStyle(
                                          color: Colors.white,
                                          fontWeight: FontWeight.bold,
                                          fontSize: 15,
                                        ),
                                      ),
                                      const SizedBox(height: 4),
                                      Text(
                                        '${tx.timestamp.day}.${tx.timestamp.month}.${tx.timestamp.year} — ${tx.timestamp.hour.toString().padLeft(2, '0')}:${tx.timestamp.minute.toString().padLeft(2, '0')}',
                                        style: const TextStyle(
                                          color: Color(0xFF94A3B8),
                                          fontSize: 12,
                                        ),
                                      ),
                                      const SizedBox(height: 6),
                                      Wrap(
                                        spacing: 8,
                                        runSpacing: 4,
                                        crossAxisAlignment:
                                            WrapCrossAlignment.center,
                                        children: [
                                          Container(
                                            padding: const EdgeInsets.symmetric(
                                              horizontal: 6,
                                              vertical: 2,
                                            ),
                                            decoration: BoxDecoration(
                                              color: accentColor
                                                  .withValues(alpha: 0.16),
                                              borderRadius:
                                                  BorderRadius.circular(6),
                                            ),
                                            child: Text(
                                              badgeLabel,
                                              style: TextStyle(
                                                color: accentColor,
                                                fontSize: 10,
                                                fontWeight: FontWeight.w600,
                                              ),
                                            ),
                                          ),
                                          if (catLabel != null)
                                            Text(
                                              strings.targetCategoryTag(catLabel),
                                              style: const TextStyle(
                                                color: Color(0xFFA5B4FC),
                                                fontSize: 11,
                                                fontWeight: FontWeight.w600,
                                              ),
                                            ),
                                        ],
                                      ),
                                    ],
                                  ),
                                ),
                                Text(
                                  amountText,
                                  style: TextStyle(
                                    color: accentColor,
                                    fontWeight: FontWeight.bold,
                                    fontSize: 18,
                                  ),
                                ),
                              ],
                            ),
                          );
                        },
                      ),
              ),
            ],
          );
        },
      ),
    );
  }
}
