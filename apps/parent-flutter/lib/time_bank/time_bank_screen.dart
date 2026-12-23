import 'package:flutter/material.dart';
import 'package:provider/provider.dart';
import '../app_limits/app_limits_model.dart';
import '../app_limits/app_limits_repository.dart';
import '../l10n/app_strings.dart';
import '../pairing/pairing_repository.dart';
import 'time_bank_activity_screen.dart';
import 'time_bank_repository.dart';
import 'time_bank_settings_screen.dart';
import 'time_bank_tasks_screen.dart';

class TimeBankScreen extends StatefulWidget {
  final PairedDevice device;

  const TimeBankScreen({
    super.key,
    required this.device,
  });

  @override
  State<TimeBankScreen> createState() => _TimeBankScreenState();
}

class _ScrollBehavior extends ScrollBehavior {
  @override
  Widget buildOverscrollIndicator(
    BuildContext context,
    Widget child,
    ScrollableDetails details,
  ) {
    return child;
  }
}

class _TimeBankScreenState extends State<TimeBankScreen>
    with SingleTickerProviderStateMixin {
  late TimeBankRepository _repository;
  late AnimationController _animController;
  late Animation<double> _fadeAnimation;

  @override
  void initState() {
    super.initState();
    _animController = AnimationController(
      vsync: this,
      duration: const Duration(milliseconds: 600),
    );
    _fadeAnimation = CurvedAnimation(
      parent: _animController,
      curve: Curves.easeOut,
    );
    _animController.forward();

    _repository = Provider.of<TimeBankRepository>(context, listen: false);
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted) return;
      _repository.setDiscoveryDependencies(deviceId: widget.device.deviceId);
      if (widget.device.localIpAddress != null &&
          widget.device.localIpAddress!.isNotEmpty) {
        _repository.localIpAddress = widget.device.localIpAddress;
      }
      _repository.subscribeToDevice(
        widget.device.fcmToken,
        localIpAddress: widget.device.localIpAddress,
        deviceId: widget.device.deviceId,
      );
    });
  }

  @override
  void dispose() {
    _repository.stopPolling();
    _animController.dispose();
    super.dispose();
  }

  void _showAdjustTimeDialog({bool isDeduct = false}) {
    AppLimitsRepository? appLimitsRepo;
    List<AppCategoryRule> categories = const [];
    try {
      appLimitsRepo = Provider.of<AppLimitsRepository>(context, listen: false);
      categories = appLimitsRepo.state.categories;
    } catch (_) {}

    showDialog(
      context: context,
      builder: (ctx) => _AdjustTimeDialog(
        isDeduct: isDeduct,
        categories: categories,
        onSubmit: (amount, reason, emoji, categoryId) async {
          final messenger = ScaffoldMessenger.of(context);
          final strings = context.strings;
          final accentColor =
              isDeduct ? const Color(0xFFEF4444) : const Color(0xFF10B981);
          final signedAmount = isDeduct ? -amount : amount;
          final synced = await _repository.adjustTimeCoins(
            widget.device.fcmToken,
            signedAmount,
            reason,
            emoji,
            categoryId: categoryId,
            localIpAddress: widget.device.localIpAddress,
          );
          if (synced && appLimitsRepo != null) {
            appLimitsRepo.fetchRules(
              widget.device.fcmToken,
              localIpAddress: widget.device.localIpAddress,
            );
          }
          if (mounted) {
            messenger.showSnackBar(
              SnackBar(
                content: Text(
                  synced
                      ? (isDeduct
                          ? strings.timeReduced(amount)
                          : strings.coinsAwarded(amount))
                      : strings.timeBankSyncFailed,
                ),
                backgroundColor:
                    synced ? accentColor : const Color(0xFFEF4444),
              ),
            );
          }
        },
      ),
    );
  }

  Widget _buildTodayImpactPill(BuildContext context, int delta) {
    final strings = context.strings;
    final Color pillColor;
    final IconData icon;
    final String impactText;

    if (delta > 0) {
      pillColor = const Color(0xFF10B981);
      icon = Icons.trending_up_rounded;
      impactText = strings.todayImpactPositive(delta);
    } else if (delta < 0) {
      pillColor = const Color(0xFFEF4444);
      icon = Icons.trending_down_rounded;
      impactText = strings.todayImpactNegative(delta);
    } else {
      pillColor = const Color(0xFF94A3B8);
      icon = Icons.schedule_rounded;
      impactText = strings.todayImpactNeutral;
    }

    return Center(
      child: Container(
        key: const ValueKey('today_impact_pill'),
        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
        decoration: BoxDecoration(
          color: pillColor.withValues(alpha: 0.14),
          borderRadius: BorderRadius.circular(20),
          border: Border.all(color: pillColor.withValues(alpha: 0.4)),
        ),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(icon, color: pillColor, size: 18),
            const SizedBox(width: 8),
            Flexible(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                mainAxisSize: MainAxisSize.min,
                children: [
                  Text(
                    strings.todayImpactTitle,
                    style: const TextStyle(
                      color: Color(0xFF94A3B8),
                      fontSize: 10,
                      fontWeight: FontWeight.w500,
                    ),
                  ),
                  Text(
                    impactText,
                    style: TextStyle(
                      color: pillColor,
                      fontSize: 13,
                      fontWeight: FontWeight.bold,
                    ),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final strings = context.strings;

    return Scaffold(
      backgroundColor: const Color(0xFF0F172A),
      appBar: AppBar(
        title: Text(strings.timeBankTitle),
        backgroundColor: const Color(0xFF1E293B),
        elevation: 0,
        actions: [
          IconButton(
            icon: const Icon(Icons.refresh, color: Color(0xFF94A3B8)),
            tooltip: strings.refreshTooltip,
            onPressed: () => _repository.fetchState(
              widget.device.fcmToken,
              localIpAddress: widget.device.localIpAddress,
            ),
          ),
          IconButton(
            icon: const Icon(Icons.settings, color: Color(0xFF94A3B8)),
            onPressed: () => Navigator.of(context).push(
              MaterialPageRoute(
                builder: (_) => TimeBankSettingsScreen(device: widget.device),
              ),
            ),
          ),
        ],
      ),
      body: Consumer<TimeBankRepository>(
        builder: (context, repo, child) {
          final pendingClaims =
              repo.claims.where((c) => c.status == 'PENDING').toList();

          return FadeTransition(
            opacity: _fadeAnimation,
            child: ScrollConfiguration(
              behavior: _ScrollBehavior(),
              child: SingleChildScrollView(
                padding: EdgeInsets.fromLTRB(
                  24,
                  24,
                  24,
                  24 + MediaQuery.paddingOf(context).bottom,
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    // Status Badge (Enabled / Configured)
                    Row(
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        Text(
                          repo.isEnabled
                              ? strings.activated
                              : strings.deactivated,
                          style: TextStyle(
                            color: repo.isEnabled
                                ? const Color(0xFF10B981)
                                : const Color(0xFFF59E0B),
                            fontWeight: FontWeight.bold,
                            fontSize: 14,
                          ),
                        ),
                        Text(
                          repo.isChildVisible
                              ? strings.visibleForChild
                              : strings.hiddenForChild,
                          style: TextStyle(
                            color: repo.isChildVisible
                                ? const Color(0xFF6366F1)
                                : const Color(0xFF94A3B8),
                            fontWeight: FontWeight.bold,
                            fontSize: 14,
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 24),

                    // Balance Card
                    Center(
                      child: Container(
                        width: 180,
                        height: 180,
                        decoration: BoxDecoration(
                          shape: BoxShape.circle,
                          color: const Color(0xFF1E293B),
                          border: Border.all(
                            color: const Color(0xFF6366F1),
                            width: 4,
                          ),
                          boxShadow: [
                            BoxShadow(
                              color:
                                  const Color(0xFF6366F1).withValues(alpha: 0.2),
                              blurRadius: 30,
                              spreadRadius: 5,
                            ),
                          ],
                        ),
                        child: Column(
                          mainAxisAlignment: MainAxisAlignment.center,
                          children: [
                            Text(
                              '${repo.balance}',
                              style: const TextStyle(
                                fontSize: 48,
                                fontWeight: FontWeight.bold,
                                color: Colors.white,
                              ),
                            ),
                            Text(
                              strings.timeCoins,
                              style: const TextStyle(
                                fontSize: 16,
                                color: Color(0xFF94A3B8),
                                fontWeight: FontWeight.w600,
                              ),
                            ),
                          ],
                        ),
                      ),
                    ),
                    const SizedBox(height: 16),

                    // Today's Impact on Screen Time Pill
                    _buildTodayImpactPill(context, repo.todayDeltaMinutes),
                    const SizedBox(height: 10),
                    Text(
                      strings.timeBankExtensionHint,
                      key: const ValueKey('time_bank_extension_hint'),
                      textAlign: TextAlign.center,
                      style: const TextStyle(
                        color: Color(0xFF94A3B8),
                        fontSize: 12,
                        height: 1.35,
                      ),
                    ),
                    const SizedBox(height: 20),

                    // Action Buttons: Add Time / Bonus & Reduce Time
                    Row(
                      children: [
                        Expanded(
                          child: ElevatedButton.icon(
                            key: const ValueKey('btn_add_time_bonus'),
                            style: ElevatedButton.styleFrom(
                              backgroundColor: const Color(0xFF10B981),
                              foregroundColor: Colors.white,
                              padding: const EdgeInsets.symmetric(
                                vertical: 16,
                                horizontal: 10,
                              ),
                              shape: RoundedRectangleBorder(
                                borderRadius: BorderRadius.circular(16),
                              ),
                            ),
                            onPressed: repo.isEnabled
                                ? () => _showAdjustTimeDialog(isDeduct: false)
                                : null,
                            icon: const Icon(Icons.add_circle_outline, size: 18),
                            label: Text(
                              strings.addTimeBonus,
                              style: const TextStyle(
                                fontWeight: FontWeight.bold,
                                fontSize: 13,
                              ),
                              overflow: TextOverflow.ellipsis,
                            ),
                          ),
                        ),
                        const SizedBox(width: 12),
                        Expanded(
                          child: ElevatedButton.icon(
                            key: const ValueKey('btn_reduce_time'),
                            style: ElevatedButton.styleFrom(
                              backgroundColor: const Color(0xFFEF4444),
                              foregroundColor: Colors.white,
                              padding: const EdgeInsets.symmetric(
                                vertical: 16,
                                horizontal: 10,
                              ),
                              shape: RoundedRectangleBorder(
                                borderRadius: BorderRadius.circular(16),
                              ),
                            ),
                            onPressed: repo.isEnabled
                                ? () => _showAdjustTimeDialog(isDeduct: true)
                                : null,
                            icon:
                                const Icon(Icons.remove_circle_outline, size: 18),
                            label: Text(
                              strings.reduceTime,
                              style: const TextStyle(
                                fontWeight: FontWeight.bold,
                                fontSize: 13,
                              ),
                              overflow: TextOverflow.ellipsis,
                            ),
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 12),
                    OutlinedButton.icon(
                      key: const ValueKey('btn_tasks_rewards'),
                      style: OutlinedButton.styleFrom(
                        foregroundColor: Colors.white,
                        side: const BorderSide(color: Color(0xFF334155)),
                        padding: const EdgeInsets.symmetric(vertical: 14),
                        shape: RoundedRectangleBorder(
                          borderRadius: BorderRadius.circular(16),
                        ),
                      ),
                      onPressed: () => Navigator.of(context).push(
                        MaterialPageRoute(
                          builder: (_) =>
                              TimeBankTasksScreen(device: widget.device),
                        ),
                      ),
                      icon: const Icon(Icons.list),
                      label: Text(
                        strings.tasksAndRewards,
                        style: const TextStyle(fontWeight: FontWeight.bold),
                      ),
                    ),
                    const SizedBox(height: 32),

                    // Pending Claims Alert Section
                    if (pendingClaims.isNotEmpty) ...[
                      Text(
                        strings.pendingClaims,
                        style: const TextStyle(
                          color: Colors.white,
                          fontSize: 18,
                          fontWeight: FontWeight.bold,
                        ),
                      ),
                      const SizedBox(height: 12),
                      ...pendingClaims.map((claim) {
                        return Container(
                          margin: const EdgeInsets.only(bottom: 12),
                          padding: const EdgeInsets.all(16),
                          decoration: BoxDecoration(
                            color:
                                const Color(0xFFEF4444).withValues(alpha: 0.1),
                            borderRadius: BorderRadius.circular(16),
                            border: Border.all(
                              color: const Color(0xFFEF4444)
                                  .withValues(alpha: 0.3),
                            ),
                          ),
                          child: Row(
                            children: [
                              Text(
                                claim.emoji,
                                style: const TextStyle(fontSize: 28),
                              ),
                              const SizedBox(width: 16),
                              Expanded(
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    Text(
                                      claim.title,
                                      style: const TextStyle(
                                        color: Colors.white,
                                        fontWeight: FontWeight.bold,
                                        fontSize: 16,
                                      ),
                                    ),
                                    const SizedBox(height: 4),
                                    Text(
                                      strings.costCoins(claim.cost),
                                      style: const TextStyle(
                                        color: Color(0xFFEF4444),
                                        fontWeight: FontWeight.w600,
                                        fontSize: 13,
                                      ),
                                    ),
                                  ],
                                ),
                              ),
                              ElevatedButton(
                                style: ElevatedButton.styleFrom(
                                  backgroundColor: const Color(0xFF10B981),
                                  foregroundColor: Colors.white,
                                  shape: RoundedRectangleBorder(
                                    borderRadius: BorderRadius.circular(12),
                                  ),
                                ),
                                child: Text(strings.doneButton),
                                onPressed: () async {
                                  final title = claim.title;
                                  await repo.fulfillClaim(
                                    widget.device.fcmToken,
                                    claim.id,
                                  );
                                  if (context.mounted) {
                                    ScaffoldMessenger.of(context).showSnackBar(
                                      SnackBar(
                                        content: Text(
                                          strings.rewardFulfilled(title),
                                        ),
                                      ),
                                    );
                                  }
                                },
                              ),
                            ],
                          ),
                        );
                      }),
                      const SizedBox(height: 24),
                    ],

                    // Transactions Log Section Header
                    Row(
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        Text(
                          strings.todayActivity,
                          style: const TextStyle(
                            color: Colors.white,
                            fontSize: 18,
                            fontWeight: FontWeight.bold,
                          ),
                        ),
                        TextButton(
                          child: Text(
                            strings.historyButton,
                            style: const TextStyle(color: Color(0xFF6366F1)),
                          ),
                          onPressed: () => Navigator.of(context).push(
                            MaterialPageRoute(
                              builder: (_) =>
                                  TimeBankActivityScreen(device: widget.device),
                            ),
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 12),

                    // Today's Transactions List
                    if (repo.transactions.isEmpty)
                      Container(
                        padding: const EdgeInsets.symmetric(vertical: 32),
                        decoration: BoxDecoration(
                          color: const Color(0xFF1E293B).withValues(alpha: 0.4),
                          borderRadius: BorderRadius.circular(16),
                        ),
                        child: Center(
                          child: Text(
                            strings.noTransactionsToday,
                            style: const TextStyle(color: Color(0xFF94A3B8)),
                          ),
                        ),
                      )
                    else
                      ListView.builder(
                        shrinkWrap: true,
                        physics: const NeverScrollableScrollPhysics(),
                        itemCount: repo.transactions.length > 5
                            ? 5
                            : repo.transactions.length,
                        itemBuilder: (context, index) {
                          final tx = repo.transactions[index];
                          final isActivation = tx.type == 'COIN_ACTIVATION';
                          final isPositive = !isActivation && tx.amount >= 0;
                          final accentColor = isActivation
                              ? const Color(0xFF38BDF8)
                              : (isPositive
                                  ? const Color(0xFF10B981)
                                  : const Color(0xFFEF4444));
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
                            padding: const EdgeInsets.symmetric(
                              horizontal: 16,
                              vertical: 12,
                            ),
                            decoration: BoxDecoration(
                              color: const Color(0xFF1E293B)
                                  .withValues(alpha: 0.4),
                              borderRadius: BorderRadius.circular(16),
                              border: Border.all(
                                color: accentColor.withValues(alpha: 0.2),
                              ),
                            ),
                            child: Row(
                              children: [
                                Text(
                                  tx.emoji,
                                  style: const TextStyle(fontSize: 24),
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
                                          fontWeight: FontWeight.w600,
                                          fontSize: 14,
                                        ),
                                      ),
                                      const SizedBox(height: 4),
                                      Wrap(
                                        spacing: 8,
                                        runSpacing: 4,
                                        crossAxisAlignment:
                                            WrapCrossAlignment.center,
                                        children: [
                                          Text(
                                            '${tx.timestamp.hour.toString().padLeft(2, '0')}:${tx.timestamp.minute.toString().padLeft(2, '0')}',
                                            style: const TextStyle(
                                              color: Color(0xFF94A3B8),
                                              fontSize: 12,
                                            ),
                                          ),
                                          if (isActivation)
                                            Container(
                                              padding:
                                                  const EdgeInsets.symmetric(
                                                horizontal: 6,
                                                vertical: 2,
                                              ),
                                              decoration: BoxDecoration(
                                                color: accentColor
                                                    .withValues(alpha: 0.15),
                                                borderRadius:
                                                    BorderRadius.circular(6),
                                              ),
                                              child: Text(
                                                strings.coinActivationBadge,
                                                style: TextStyle(
                                                  color: accentColor,
                                                  fontSize: 10,
                                                  fontWeight: FontWeight.w600,
                                                ),
                                              ),
                                            ),
                                          if (catLabel != null)
                                            Container(
                                              padding:
                                                  const EdgeInsets.symmetric(
                                                horizontal: 6,
                                                vertical: 2,
                                              ),
                                              decoration: BoxDecoration(
                                                color: const Color(0xFF6366F1)
                                                    .withValues(alpha: 0.15),
                                                borderRadius:
                                                    BorderRadius.circular(6),
                                              ),
                                              child: Text(
                                                strings.targetCategoryTag(catLabel),
                                                style: const TextStyle(
                                                  color: Color(0xFFA5B4FC),
                                                  fontSize: 10,
                                                  fontWeight: FontWeight.w600,
                                                ),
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
                                    fontSize: 16,
                                  ),
                                ),
                              ],
                            ),
                          );
                        },
                      ),
                  ],
                ),
              ),
            ),
          );
        },
      ),
    );
  }
}

class _AdjustTimeDialog extends StatefulWidget {
  final bool isDeduct;
  final List<AppCategoryRule> categories;
  final Future<void> Function(
    int amount,
    String reason,
    String emoji,
    String? categoryId,
  ) onSubmit;

  const _AdjustTimeDialog({
    required this.isDeduct,
    required this.categories,
    required this.onSubmit,
  });

  @override
  State<_AdjustTimeDialog> createState() => _AdjustTimeDialogState();
}

class _AdjustTimeDialogState extends State<_AdjustTimeDialog> {
  final _formKey = GlobalKey<FormState>();
  int _selectedAmount = 15;
  final _amountCtrl = TextEditingController(text: '15');
  final _reasonCtrl = TextEditingController();
  late String _emoji;
  String? _selectedCategoryId;

  @override
  void initState() {
    super.initState();
    _emoji = widget.isDeduct ? '⚠️' : '📚';
  }

  @override
  void dispose() {
    _amountCtrl.dispose();
    _reasonCtrl.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final strings = context.strings;
    final isDeduct = widget.isDeduct;
    final emojis = isDeduct
        ? ['⚠️', '📱', '🛑', '💢', '🧹', '📚', '⏰', '⏳']
        : ['📚', '🧹', '🏃', '🐕', '🥦', '💡', '⏰', '⏳'];
    final quickAmounts = isDeduct ? [5, 10, 15, 30] : [5, 10, 15, 30, 60];
    final accentColor =
        isDeduct ? const Color(0xFFEF4444) : const Color(0xFF10B981);
    final reasonPresets =
        isDeduct ? strings.deductReasonPresets : strings.bonusReasonPresets;

    return AlertDialog(
      backgroundColor: const Color(0xFF1E293B),
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(20),
      ),
      title: Text(
        isDeduct ? strings.reduceTimeTitle : strings.awardCoinsTitle,
        style: const TextStyle(
          color: Colors.white,
          fontWeight: FontWeight.bold,
        ),
      ),
      content: Form(
        key: _formKey,
        child: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                strings.quickSelect,
                style: const TextStyle(
                  color: Color(0xFF94A3B8),
                  fontSize: 13,
                ),
              ),
              const SizedBox(height: 8),
              Wrap(
                spacing: 8,
                runSpacing: 6,
                children: quickAmounts.map((amt) {
                  final isSelected = _selectedAmount == amt;
                  final signedValue = isDeduct ? -amt : amt;
                  return ChoiceChip(
                    key: ValueKey('chip_amount_$signedValue'),
                    label: Text(
                      isDeduct ? '-$amt' : '+$amt',
                      style: TextStyle(
                        color: isSelected
                            ? Colors.white
                            : const Color(0xFF94A3B8),
                        fontWeight:
                            isSelected ? FontWeight.bold : FontWeight.normal,
                      ),
                    ),
                    selected: isSelected,
                    selectedColor: accentColor,
                    backgroundColor: const Color(0xFF0F172A),
                    onSelected: (val) {
                      if (val) {
                        setState(() {
                          _selectedAmount = amt;
                          _amountCtrl.text = '$amt';
                        });
                      }
                    },
                  );
                }).toList(),
              ),
              const SizedBox(height: 10),
              TextFormField(
                key: const ValueKey('input_custom_minutes'),
                controller: _amountCtrl,
                keyboardType: TextInputType.number,
                style: const TextStyle(color: Colors.white, fontSize: 14),
                decoration: InputDecoration(
                  isDense: true,
                  contentPadding: const EdgeInsets.symmetric(
                    horizontal: 12,
                    vertical: 10,
                  ),
                  labelText: strings.customMinutesLabel,
                  labelStyle: const TextStyle(color: Color(0xFF94A3B8), fontSize: 13),
                  enabledBorder: OutlineInputBorder(
                    borderSide: const BorderSide(color: Color(0xFF334155)),
                    borderRadius: BorderRadius.circular(12),
                  ),
                  focusedBorder: OutlineInputBorder(
                    borderSide: BorderSide(color: accentColor),
                    borderRadius: BorderRadius.circular(12),
                  ),
                  filled: true,
                  fillColor: const Color(0xFF0F172A),
                ),
                validator: (val) {
                  final parsed = int.tryParse((val ?? '').trim());
                  if (parsed == null || parsed < 1 || parsed > 1440) {
                    return strings.enterMinutesRangeValidator;
                  }
                  return null;
                },
                onChanged: (val) {
                  final parsed = int.tryParse(val.trim());
                  if (parsed != null && parsed >= 1 && parsed <= 1440) {
                    setState(() {
                      _selectedAmount = parsed;
                    });
                  }
                },
              ),
              const SizedBox(height: 10),
              SingleChildScrollView(
                scrollDirection: Axis.horizontal,
                child: Row(
                  children: reasonPresets.map((preset) {
                    return Padding(
                      padding: const EdgeInsets.only(right: 6),
                      child: ActionChip(
                        visualDensity: VisualDensity.compact,
                        label: Text(
                          preset,
                          style: const TextStyle(
                            color: Color(0xFFE2E8F0),
                            fontSize: 11,
                          ),
                        ),
                        backgroundColor: const Color(0xFF0F172A),
                        side: const BorderSide(color: Color(0xFF334155)),
                        onPressed: () {
                          setState(() {
                            _reasonCtrl.text = preset;
                          });
                        },
                      ),
                    );
                  }).toList(),
                ),
              ),
              const SizedBox(height: 8),
              TextFormField(
                key: const ValueKey('input_adjust_reason'),
                controller: _reasonCtrl,
                style: const TextStyle(color: Colors.white, fontSize: 14),
                decoration: InputDecoration(
                  isDense: true,
                  contentPadding: const EdgeInsets.symmetric(
                    horizontal: 12,
                    vertical: 10,
                  ),
                  labelText: isDeduct
                      ? strings.reduceReasonLabel
                      : strings.reasonLabel,
                  labelStyle: const TextStyle(color: Color(0xFF94A3B8), fontSize: 13),
                  enabledBorder: OutlineInputBorder(
                    borderSide: const BorderSide(color: Color(0xFF334155)),
                    borderRadius: BorderRadius.circular(12),
                  ),
                  focusedBorder: OutlineInputBorder(
                    borderSide: BorderSide(color: accentColor),
                    borderRadius: BorderRadius.circular(12),
                  ),
                  filled: true,
                  fillColor: const Color(0xFF0F172A),
                ),
                validator: (val) {
                  if (val == null || val.trim().isEmpty) {
                    return strings.enterReasonValidator;
                  }
                  return null;
                },
              ),
              const SizedBox(height: 10),
              Text(
                strings.targetCategoryLabel,
                style: const TextStyle(
                  color: Color(0xFF94A3B8),
                  fontSize: 13,
                ),
              ),
              const SizedBox(height: 8),
              DropdownButtonFormField<String?>(
                key: const ValueKey('dropdown_target_category'),
                initialValue: _selectedCategoryId,
                dropdownColor: const Color(0xFF1E293B),
                style: const TextStyle(color: Colors.white, fontSize: 14),
                decoration: InputDecoration(
                  filled: true,
                  fillColor: const Color(0xFF0F172A),
                  contentPadding: const EdgeInsets.symmetric(
                    horizontal: 12,
                    vertical: 12,
                  ),
                  enabledBorder: OutlineInputBorder(
                    borderSide: const BorderSide(color: Color(0xFF334155)),
                    borderRadius: BorderRadius.circular(12),
                  ),
                  focusedBorder: OutlineInputBorder(
                    borderSide: BorderSide(color: accentColor),
                    borderRadius: BorderRadius.circular(12),
                  ),
                ),
                items: [
                  DropdownMenuItem<String?>(
                    value: null,
                    child: Text(strings.allOverallTimeOption),
                  ),
                  ...widget.categories.map(
                    (c) => DropdownMenuItem<String?>(
                      value: c.id,
                      child: Text(c.name),
                    ),
                  ),
                ],
                onChanged: (val) {
                  setState(() {
                    _selectedCategoryId = val;
                  });
                },
              ),
              const SizedBox(height: 16),
              Text(
                strings.selectIcon,
                style: const TextStyle(
                  color: Color(0xFF94A3B8),
                  fontSize: 13,
                ),
              ),
              const SizedBox(height: 8),
              Wrap(
                spacing: 8,
                runSpacing: 6,
                children: emojis.map((e) {
                  final isSelected = _emoji == e;
                  return GestureDetector(
                    onTap: () {
                      setState(() {
                        _emoji = e;
                      });
                    },
                    child: Container(
                      padding: const EdgeInsets.all(8),
                      decoration: BoxDecoration(
                        color: isSelected
                            ? accentColor.withValues(alpha: 0.2)
                            : Colors.transparent,
                        border: Border.all(
                          color: isSelected ? accentColor : Colors.transparent,
                          width: 2,
                        ),
                        borderRadius: BorderRadius.circular(12),
                      ),
                      child: Text(e, style: const TextStyle(fontSize: 24)),
                    ),
                  );
                }).toList(),
              ),
            ],
          ),
        ),
      ),
      actions: [
        TextButton(
          child: Text(
            strings.cancel,
            style: const TextStyle(color: Colors.white),
          ),
          onPressed: () => Navigator.of(context).pop(),
        ),
        ElevatedButton(
          key: const ValueKey('btn_submit_time_adjust'),
          style: ElevatedButton.styleFrom(
            backgroundColor: accentColor,
            foregroundColor: Colors.white,
            shape: RoundedRectangleBorder(
              borderRadius: BorderRadius.circular(12),
            ),
          ),
          child: Text(
            isDeduct ? strings.applyDeductionButton : strings.awardButton,
          ),
          onPressed: () {
            if (_formKey.currentState!.validate()) {
              final finalAmount = int.parse(_amountCtrl.text.trim());
              final finalReason = _reasonCtrl.text.trim();
              final chosenEmoji = _emoji;
              final chosenCategory = _selectedCategoryId;
              Navigator.of(context).pop();
              widget.onSubmit(
                finalAmount,
                finalReason,
                chosenEmoji,
                chosenCategory,
              );
            }
          },
        ),
      ],
    );
  }
}
