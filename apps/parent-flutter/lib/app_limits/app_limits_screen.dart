import 'package:flutter/material.dart';
import 'package:provider/provider.dart';
import 'package:uuid/uuid.dart';
import '../pairing/pairing_repository.dart';
import '../volume/volume_repository.dart';
import 'app_limits_model.dart';
import 'app_limits_repository.dart';
import '../l10n/app_strings.dart';

class AppLimitsScreen extends StatefulWidget {
  final PairedDevice device;
  final String? localIpAddress;

  const AppLimitsScreen({
    super.key,
    required this.device,
    this.localIpAddress,
  });

  @override
  State<AppLimitsScreen> createState() => _AppLimitsScreenState();
}

class _AppLimitsScreenState extends State<AppLimitsScreen>
    with SingleTickerProviderStateMixin {
  late TabController _tabController;
  final TextEditingController _availableAppsSearchController = TextEditingController();
  final Set<String> _expandedCategoryIds = {};
  String _availableAppsSearchQuery = '';
  bool _isSaving = false;
  AppLimitsRepository? _repo;

  @override
  void initState() {
    super.initState();
    _tabController = TabController(length: 3, vsync: this);
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) {
        final effectiveIp = _resolveEffectiveIp(context);
        final repo = Provider.of<AppLimitsRepository>(context, listen: false);
        _repo = repo;
        repo.subscribeToDevice(widget.device.fcmToken, localIpAddress: effectiveIp);
      }
    });
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _repo ??= Provider.of<AppLimitsRepository>(context, listen: false);
  }

  @override
  void dispose() {
    _repo?.stopPolling();
    _availableAppsSearchController.dispose();
    _tabController.dispose();
    super.dispose();
  }

  String? _resolveEffectiveIp(BuildContext context) {
    if (widget.localIpAddress != null && widget.localIpAddress!.isNotEmpty) {
      return widget.localIpAddress;
    }
    if (widget.device.localIpAddress != null && widget.device.localIpAddress!.isNotEmpty) {
      return widget.device.localIpAddress;
    }
    try {
      final volRepo = Provider.of<VolumeRepository>(context, listen: false);
      if (volRepo.localIpAddress != null &&
          volRepo.localIpAddress!.isNotEmpty) {
        return volRepo.localIpAddress;
      }
    } catch (_) {}
    return null;
  }

  Future<bool> _toggleBlacklist(String packageName, bool isBlocked) async {
    setState(() => _isSaving = true);
    final repo = Provider.of<AppLimitsRepository>(context, listen: false);
    final effectiveIp = _resolveEffectiveIp(context);

    final success = await repo.toggleBlacklist(
      widget.device.fcmToken,
      packageName,
      isBlocked,
      localIpAddress: effectiveIp,
    );

    if (mounted) {
      setState(() => _isSaving = false);
      final strings = context.strings;
      final appName = repo.state.getAppName(packageName);
      final msg = success
          ? (isBlocked
              ? strings.appBlockedInstant(appName)
              : strings.appUnblocked(appName))
          : strings.blacklistSyncFailed;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(msg),
          backgroundColor:
              success ? const Color(0xFF10B981) : const Color(0xFFEF4444),
          duration: const Duration(seconds: 2),
        ),
      );
    }
    return success;
  }

  Future<void> _grantBonus(String categoryId, String categoryName, int minutes) async {
    setState(() => _isSaving = true);
    final repo = Provider.of<AppLimitsRepository>(context, listen: false);
    final effectiveIp = _resolveEffectiveIp(context);

    final success = await repo.adjustBonusMinutes(
      widget.device.fcmToken,
      categoryId,
      minutes,
      localIpAddress: effectiveIp,
    );

    if (mounted) {
      final strings = context.strings;
      setState(() => _isSaving = false);
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            success
                ? strings.timeAdjusted(minutes, categoryName)
                : strings.bonusSyncFailed,
          ),
          backgroundColor:
              success ? const Color(0xFF10B981) : const Color(0xFFEF4444),
          duration: const Duration(seconds: 2),
        ),
      );
    }
  }

  Future<void> _saveCategory(AppCategoryRule rule) async {
    setState(() => _isSaving = true);
    final repo = Provider.of<AppLimitsRepository>(context, listen: false);
    final effectiveIp = _resolveEffectiveIp(context);

    final success = await repo.saveCategory(
      widget.device.fcmToken,
      rule,
      localIpAddress: effectiveIp,
    );

    if (mounted) {
      final strings = context.strings;
      setState(() => _isSaving = false);
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            success
                ? strings.categorySaved(rule.name)
                : strings.categorySaveFailed,
          ),
          backgroundColor:
              success ? const Color(0xFF10B981) : const Color(0xFFEF4444),
          duration: const Duration(seconds: 2),
        ),
      );
    }
  }

  Future<void> _deleteCategory(String categoryId, String categoryName) async {
    final strings = context.strings;
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: const Color(0xFF1E293B),
        title: Text(
          strings.deleteCategoryTitle,
          style: const TextStyle(color: Colors.white, fontWeight: FontWeight.bold),
        ),
        content: Text(
          strings.deleteCategoryConfirm(categoryName),
          style: const TextStyle(color: Color(0xFF94A3B8)),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(ctx).pop(false),
            child: Text(strings.cancel, style: const TextStyle(color: Color(0xFF94A3B8))),
          ),
          ElevatedButton(
            key: const ValueKey('confirm_delete_category_button'),
            style: ElevatedButton.styleFrom(
              backgroundColor: const Color(0xFFEF4444),
              foregroundColor: Colors.white,
            ),
            onPressed: () => Navigator.of(ctx).pop(true),
            child: Text(strings.delete),
          ),
        ],
      ),
    );

    if (confirmed == true && mounted) {
      setState(() => _isSaving = true);
      final repo = Provider.of<AppLimitsRepository>(context, listen: false);
      final effectiveIp = _resolveEffectiveIp(context);

      final success = await repo.deleteCategory(
        widget.device.fcmToken,
        categoryId,
        localIpAddress: effectiveIp,
      );

      if (mounted) {
        setState(() => _isSaving = false);
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(
              success
                  ? strings.categoryDeleted(categoryName)
                  : strings.categoryDeleteFailed,
            ),
            backgroundColor:
                success ? const Color(0xFF10B981) : const Color(0xFFEF4444),
            duration: const Duration(seconds: 2),
          ),
        );
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final strings = context.strings;
    final effectiveIp = _resolveEffectiveIp(context);
    final isLanDirect = effectiveIp != null && effectiveIp.isNotEmpty;

    return Consumer<AppLimitsRepository>(
      builder: (context, repo, child) {
        final state = repo.state;

        return Scaffold(
          backgroundColor: const Color(0xFF0F172A),
          appBar: AppBar(
            backgroundColor: const Color(0xFF0F172A),
            elevation: 0,
            leading: IconButton(
              icon: const Icon(Icons.arrow_back_ios_new_rounded, color: Colors.white, size: 20),
              onPressed: () => Navigator.of(context).pop(),
            ),
            title: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  strings.appLimitsTitle,
                  style: const TextStyle(
                    color: Colors.white,
                    fontSize: 18,
                    fontWeight: FontWeight.bold,
                  ),
                ),
                Text(
                  widget.device.name,
                  style: const TextStyle(
                    color: Color(0xFF94A3B8),
                    fontSize: 12,
                  ),
                ),
              ],
            ),
            actions: [
              Padding(
                padding: const EdgeInsets.only(right: 16),
                child: Center(
                  child: Container(
                    padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
                    decoration: BoxDecoration(
                      color: isLanDirect
                          ? const Color(0xFF10B981).withValues(alpha: 0.15)
                          : const Color(0xFF3B82F6).withValues(alpha: 0.15),
                      borderRadius: BorderRadius.circular(12),
                      border: Border.all(
                        color: isLanDirect
                            ? const Color(0xFF10B981).withValues(alpha: 0.4)
                            : const Color(0xFF3B82F6).withValues(alpha: 0.4),
                      ),
                    ),
                    child: Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        Container(
                          width: 6,
                          height: 6,
                          decoration: BoxDecoration(
                            shape: BoxShape.circle,
                            color: isLanDirect
                                ? const Color(0xFF10B981)
                                : const Color(0xFF3B82F6),
                          ),
                        ),
                        const SizedBox(width: 6),
                        Text(
                          isLanDirect ? strings.lanDirect : strings.cloudSync,
                          style: TextStyle(
                            color: isLanDirect
                                ? const Color(0xFF10B981)
                                : const Color(0xFF3B82F6),
                            fontSize: 11,
                            fontWeight: FontWeight.w600,
                          ),
                        ),
                      ],
                    ),
                  ),
                ),
              ),
            ],
            bottom: TabBar(
              controller: _tabController,
              indicatorColor: const Color(0xFFEC4899),
              indicatorWeight: 3,
              labelColor: const Color(0xFFEC4899),
              unselectedLabelColor: const Color(0xFF94A3B8),
              tabs: [
                Tab(
                  key: const ValueKey('tab_blacklist'),
                  child: Row(
                    mainAxisAlignment: MainAxisAlignment.center,
                    children: [
                      const Icon(Icons.block_rounded, size: 16),
                      const SizedBox(width: 6),
                      Flexible(
                        child: Text(
                          strings.tabBlacklist(state.blacklistedPackages.length),
                          style: const TextStyle(fontWeight: FontWeight.bold, fontSize: 13),
                          overflow: TextOverflow.ellipsis,
                        ),
                      ),
                    ],
                  ),
                ),
                Tab(
                  key: const ValueKey('tab_categories'),
                  child: Row(
                    mainAxisAlignment: MainAxisAlignment.center,
                    children: [
                      const Icon(Icons.hourglass_top_rounded, size: 16),
                      const SizedBox(width: 6),
                      Flexible(
                        child: Text(
                          strings.tabCategories(state.categories.length),
                          style: const TextStyle(fontWeight: FontWeight.bold, fontSize: 13),
                          overflow: TextOverflow.ellipsis,
                        ),
                      ),
                    ],
                  ),
                ),
                Tab(
                  key: const ValueKey('tab_app_history'),
                  child: Row(
                    mainAxisAlignment: MainAxisAlignment.center,
                    children: [
                      const Icon(Icons.history_rounded, size: 16),
                      const SizedBox(width: 6),
                      Flexible(
                        child: Text(
                          strings.tabAppHistory,
                          style: const TextStyle(fontWeight: FontWeight.bold, fontSize: 13),
                          overflow: TextOverflow.ellipsis,
                        ),
                      ),
                    ],
                  ),
                ),
              ],
            ),
          ),
          body: Stack(
            children: [
              TabBarView(
                controller: _tabController,
                children: [
                  _buildBlacklistTab(context, repo),
                  _buildCategoriesTab(context, repo),
                  _buildAppHistoryTab(context, repo),
                ],
              ),
              if (_isSaving)
                Container(
                  color: Colors.black.withValues(alpha: 0.3),
                  child: const Center(
                    child: CircularProgressIndicator(color: Color(0xFFEC4899)),
                  ),
                ),
            ],
          ),
        );
      },
    );
  }

  // ==========================================
  // TAB 1: SOFORT-SPERRE (BLACKLIST)
  // ==========================================
  Widget _buildBlacklistTab(BuildContext context, AppLimitsRepository repo) {
    final strings = context.strings;
    final state = repo.state;
    final blocked = state.blacklistedPackages;

    return SingleChildScrollView(
      padding: const EdgeInsets.all(16),
      child: Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 800),
          child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          // Info banner
          Container(
            padding: const EdgeInsets.all(14),
            decoration: BoxDecoration(
              gradient: LinearGradient(
                colors: [
                  const Color(0xFFEF4444).withValues(alpha: 0.12),
                  const Color(0xFF1E293B),
                ],
                begin: Alignment.topLeft,
                end: Alignment.bottomRight,
              ),
              borderRadius: BorderRadius.circular(16),
              border: Border.all(
                color: const Color(0xFFEF4444).withValues(alpha: 0.3),
              ),
            ),
            child: Row(
              children: [
                Container(
                  padding: const EdgeInsets.all(8),
                  decoration: BoxDecoration(
                    color: const Color(0xFFEF4444).withValues(alpha: 0.2),
                    shape: BoxShape.circle,
                  ),
                  child: const Icon(
                    Icons.app_blocking_rounded,
                    color: Color(0xFFEF4444),
                    size: 20,
                  ),
                ),
                const SizedBox(width: 12),
                Expanded(
                  child: Text(
                    strings.blacklistBanner,
                    style: const TextStyle(
                      color: Color(0xFFF1F5F9),
                      fontSize: 13,
                      height: 1.35,
                    ),
                  ),
                ),
              ],
            ),
          ),
          const SizedBox(height: 18),

          // Header & Add Button
          Row(
            mainAxisAlignment: MainAxisAlignment.spaceBetween,
            children: [
              Expanded(
                child: Text(
                  strings.blockedApps(blocked.length),
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: const TextStyle(
                    color: Colors.white,
                    fontSize: 16,
                    fontWeight: FontWeight.bold,
                  ),
                ),
              ),
              const SizedBox(width: 8),
              ElevatedButton.icon(
                key: const ValueKey('btn_add_blacklist'),
                icon: const Icon(Icons.add_circle_outline_rounded, size: 18),
                label: Text(strings.blockApp),
                style: ElevatedButton.styleFrom(
                  backgroundColor: const Color(0xFFEF4444),
                  foregroundColor: Colors.white,
                  elevation: 0,
                  padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
                  shape: RoundedRectangleBorder(
                    borderRadius: BorderRadius.circular(12),
                  ),
                ),
                onPressed: () => _showAddBlacklistModal(context, repo),
              ),
            ],
          ),
          const SizedBox(height: 14),

          // Blocked list or empty state
          if (blocked.isEmpty)
            _buildBlacklistEmptyState(context, repo)
          else
            ListView.separated(
              shrinkWrap: true,
              physics: const NeverScrollableScrollPhysics(),
              itemCount: blocked.length,
              separatorBuilder: (context, index) => const SizedBox(height: 10),
              itemBuilder: (context, index) {
                final pkg = blocked[index];
                final appName = state.getAppName(pkg);

                return Container(
                  padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
                  decoration: BoxDecoration(
                    color: const Color(0xFF1E293B),
                    borderRadius: BorderRadius.circular(14),
                    border: Border.all(
                      color: const Color(0xFFEF4444).withValues(alpha: 0.35),
                    ),
                  ),
                  child: Row(
                    children: [
                      Container(
                        width: 42,
                        height: 42,
                        decoration: BoxDecoration(
                          color: const Color(0xFFEF4444).withValues(alpha: 0.15),
                          borderRadius: BorderRadius.circular(10),
                          border: Border.all(
                            color: const Color(0xFFEF4444).withValues(alpha: 0.3),
                          ),
                        ),
                        child: Center(
                          child: Text(
                            appName.isNotEmpty ? appName[0].toUpperCase() : '?',
                            style: const TextStyle(
                              color: Color(0xFFEF4444),
                              fontSize: 18,
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                        ),
                      ),
                      const SizedBox(width: 14),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              appName,
                              style: const TextStyle(
                                color: Colors.white,
                                fontSize: 15,
                                fontWeight: FontWeight.w600,
                              ),
                            ),
                            const SizedBox(height: 2),
                            Text(
                              pkg,
                              style: const TextStyle(
                                color: Color(0xFF94A3B8),
                                fontSize: 11,
                              ),
                              overflow: TextOverflow.ellipsis,
                            ),
                          ],
                        ),
                      ),
                      Container(
                        padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
                        decoration: BoxDecoration(
                          color: const Color(0xFFEF4444).withValues(alpha: 0.2),
                          borderRadius: BorderRadius.circular(8),
                        ),
                        child: Text(
                          strings.statusBlocked,
                          style: const TextStyle(
                            color: Color(0xFFEF4444),
                            fontSize: 11,
                            fontWeight: FontWeight.bold,
                          ),
                        ),
                      ),
                      const SizedBox(width: 8),
                      IconButton(
                        key: ValueKey('btn_unblock_$pkg'),
                        icon: const Icon(
                          Icons.lock_open_rounded,
                          color: Color(0xFF10B981),
                          size: 22,
                        ),
                        tooltip: strings.unblock,
                        onPressed: () => _toggleBlacklist(pkg, false),
                      ),
                    ],
                  ),
                );
              },
            ),
          const SizedBox(height: 28),
          _buildAvailableAppsSection(context, repo),
        ],
      ),
    ),
  ),
);
  }

  Widget _buildBlacklistEmptyState(BuildContext context, AppLimitsRepository repo) {
    return Container(
      padding: const EdgeInsets.symmetric(vertical: 36, horizontal: 20),
      decoration: BoxDecoration(
        color: const Color(0xFF1E293B).withValues(alpha: 0.6),
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: const Color(0xFF334155)),
      ),
      child: Column(
        children: [
          Container(
            padding: const EdgeInsets.all(16),
            decoration: BoxDecoration(
              color: const Color(0xFF10B981).withValues(alpha: 0.15),
              shape: BoxShape.circle,
            ),
            child: const Icon(
              Icons.check_circle_outline_rounded,
              color: Color(0xFF10B981),
              size: 40,
            ),
          ),
          const SizedBox(height: 14),
          Text(
            context.strings.noAppsBlocked,
            style: const TextStyle(
              color: Colors.white,
              fontSize: 16,
              fontWeight: FontWeight.bold,
            ),
          ),
          const SizedBox(height: 6),
          Text(
            context.strings.noAppsBlockedDesc,
            textAlign: TextAlign.center,
            style: const TextStyle(
              color: Color(0xFF94A3B8),
              fontSize: 13,
              height: 1.4,
            ),
          ),
          const SizedBox(height: 18),
          OutlinedButton.icon(
            icon: const Icon(Icons.add, size: 16),
            label: Text(context.strings.addAppToBlacklist),
            style: OutlinedButton.styleFrom(
              foregroundColor: const Color(0xFFEF4444),
              side: const BorderSide(color: Color(0xFFEF4444)),
              shape: RoundedRectangleBorder(
                borderRadius: BorderRadius.circular(12),
              ),
            ),
            onPressed: () => _showAddBlacklistModal(context, repo),
          ),
        ],
      ),
    );
  }

  void _showAddBlacklistModal(BuildContext context, AppLimitsRepository repo) {
    showModalBottomSheet(
      context: context,
      isScrollControlled: true,
      backgroundColor: const Color(0xFF1E293B),
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(24)),
      ),
      builder: (ctx) {
        final strings = context.strings;
        return _SearchableAppChecklistModal(
          title: strings.blockApp,
          subtitle: strings.addAppToBlacklist,
          installedApps: repo.state.installedApps,
          selectedPackages: repo.state.blacklistedPackages.toSet(),
          actionColor: const Color(0xFFEF4444),
          actionLabel: strings.blockApp,
          onToggle: (pkg, isSelected) => _toggleBlacklist(pkg, isSelected),
        );
      },
    );
  }

  // ==========================================
  // TAB 2: ZEIT-KATEGORIEN (SHARED POOLS)
  // ==========================================
  Widget _buildCategoriesTab(BuildContext context, AppLimitsRepository repo) {
    final strings = context.strings;
    final state = repo.state;
    final categories = state.categories;

    return SingleChildScrollView(
      padding: const EdgeInsets.all(16),
      child: Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 800),
          child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          // Info banner
          Container(
            padding: const EdgeInsets.all(14),
            decoration: BoxDecoration(
              gradient: LinearGradient(
                colors: [
                  const Color(0xFF8B5CF6).withValues(alpha: 0.14),
                  const Color(0xFF1E293B),
                ],
                begin: Alignment.topLeft,
                end: Alignment.bottomRight,
              ),
              borderRadius: BorderRadius.circular(16),
              border: Border.all(
                color: const Color(0xFF8B5CF6).withValues(alpha: 0.35),
              ),
            ),
            child: Row(
              children: [
                Container(
                  padding: const EdgeInsets.all(8),
                  decoration: BoxDecoration(
                    color: const Color(0xFF8B5CF6).withValues(alpha: 0.2),
                    shape: BoxShape.circle,
                  ),
                  child: const Icon(
                    Icons.hourglass_top_rounded,
                    color: Color(0xFF8B5CF6),
                    size: 20,
                  ),
                ),
                const SizedBox(width: 12),
                Expanded(
                  child: Text(
                    strings.categoriesBannerText,
                    style: const TextStyle(
                      color: Color(0xFFF1F5F9),
                      fontSize: 13,
                      height: 1.35,
                    ),
                  ),
                ),
              ],
            ),
          ),
          const SizedBox(height: 18),

          if (state.globalTimeBankDeltaMinutes != 0) ...[
            Container(
              key: const ValueKey('banner_global_time_bank_delta'),
              padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
              decoration: BoxDecoration(
                color: (state.globalTimeBankDeltaMinutes > 0
                        ? const Color(0xFF10B981)
                        : const Color(0xFFEF4444))
                    .withValues(alpha: 0.14),
                borderRadius: BorderRadius.circular(12),
                border: Border.all(
                  color: (state.globalTimeBankDeltaMinutes > 0
                          ? const Color(0xFF10B981)
                          : const Color(0xFFEF4444))
                      .withValues(alpha: 0.4),
                ),
              ),
              child: Row(
                children: [
                  Icon(
                    state.globalTimeBankDeltaMinutes > 0
                        ? Icons.trending_up_rounded
                        : Icons.trending_down_rounded,
                    color: state.globalTimeBankDeltaMinutes > 0
                        ? const Color(0xFF10B981)
                        : const Color(0xFFEF4444),
                    size: 18,
                  ),
                  const SizedBox(width: 10),
                  Expanded(
                    child: Text(
                      strings.globalTimeBankDeltaBanner(
                        state.globalTimeBankDeltaMinutes,
                      ),
                      style: const TextStyle(
                        color: Color(0xFFF1F5F9),
                        fontSize: 12,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                  ),
                ],
              ),
            ),
            const SizedBox(height: 14),
          ],

          // Header & Add Category Button
          Row(
            mainAxisAlignment: MainAxisAlignment.spaceBetween,
            children: [
              Expanded(
                child: Text(
                  strings.timeCategoriesHeader(categories.length),
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: const TextStyle(
                    color: Colors.white,
                    fontSize: 16,
                    fontWeight: FontWeight.bold,
                  ),
                ),
              ),
              const SizedBox(width: 8),
              ElevatedButton.icon(
                key: const ValueKey('btn_new_category'),
                icon: const Icon(Icons.add_rounded, size: 18),
                label: Text(strings.newCategory),
                style: ElevatedButton.styleFrom(
                  backgroundColor: const Color(0xFF8B5CF6),
                  foregroundColor: Colors.white,
                  elevation: 0,
                  padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
                  shape: RoundedRectangleBorder(
                    borderRadius: BorderRadius.circular(12),
                  ),
                ),
                onPressed: () => _showCategoryEditor(context, repo),
              ),
            ],
          ),
          const SizedBox(height: 14),

          // Category Cards
          if (categories.isEmpty)
            _buildCategoriesEmptyState(context, repo)
          else
            ListView.separated(
              shrinkWrap: true,
              physics: const NeverScrollableScrollPhysics(),
              itemCount: categories.length,
              separatorBuilder: (context, index) => const SizedBox(height: 14),
              itemBuilder: (context, index) {
                final category = categories[index];
                return _buildCategoryCard(context, repo, category);
              },
            ),
        ],
      ),
    ),
  ),
);
  }

  Widget _buildCategoriesEmptyState(BuildContext context, AppLimitsRepository repo) {
    return Container(
      padding: const EdgeInsets.symmetric(vertical: 36, horizontal: 20),
      decoration: BoxDecoration(
        color: const Color(0xFF1E293B).withValues(alpha: 0.6),
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: const Color(0xFF334155)),
      ),
      child: Column(
        children: [
          Container(
            padding: const EdgeInsets.all(16),
            decoration: BoxDecoration(
              color: const Color(0xFF8B5CF6).withValues(alpha: 0.15),
              shape: BoxShape.circle,
            ),
            child: const Icon(
              Icons.hourglass_empty_rounded,
              color: Color(0xFF8B5CF6),
              size: 40,
            ),
          ),
          const SizedBox(height: 14),
          Text(
            context.strings.noCategoriesYet,
            style: const TextStyle(
              color: Colors.white,
              fontSize: 16,
              fontWeight: FontWeight.bold,
            ),
          ),
          const SizedBox(height: 6),
          Text(
            context.strings.noCategoriesDesc,
            textAlign: TextAlign.center,
            style: const TextStyle(
              color: Color(0xFF94A3B8),
              fontSize: 13,
              height: 1.4,
            ),
          ),
          const SizedBox(height: 18),
          OutlinedButton.icon(
            icon: const Icon(Icons.add, size: 16),
            label: Text(context.strings.createFirstCategory),
            style: OutlinedButton.styleFrom(
              foregroundColor: const Color(0xFF8B5CF6),
              side: const BorderSide(color: Color(0xFF8B5CF6)),
              shape: RoundedRectangleBorder(
                borderRadius: BorderRadius.circular(12),
              ),
            ),
            onPressed: () => _showCategoryEditor(context, repo),
          ),
        ],
      ),
    );
  }

  Widget _buildCategoryCard(
    BuildContext context,
    AppLimitsRepository repo,
    AppCategoryRule category,
  ) {
    final strings = context.strings;
    final state = repo.state;
    final globalDelta = state.globalTimeBankDeltaMinutes;
    final totalAllowed = category.effectiveTotalAllowedMinutes(globalDelta);
    final remaining = category.effectiveRemainingMinutes(globalDelta);
    final progress = category.effectiveUsageProgress(globalDelta);
    final isDepleted = category.effectiveIsLimitReached(globalDelta);

    // Determine progress color
    Color progressColor = const Color(0xFF8B5CF6);
    if (isDepleted) {
      progressColor = const Color(0xFFEF4444);
    } else if (progress >= 0.8) {
      progressColor = const Color(0xFFF59E0B);
    }

    final memberPackages = category.packageNames;
    final isExpanded = _expandedCategoryIds.contains(category.id);
    final displayedPackages =
        isExpanded ? memberPackages : memberPackages.take(6).toList();

    return Container(
      padding: const EdgeInsets.all(16),
      decoration: BoxDecoration(
        color: const Color(0xFF1E293B),
        borderRadius: BorderRadius.circular(18),
        border: Border.all(
          color: isDepleted
              ? const Color(0xFFEF4444).withValues(alpha: 0.5)
              : const Color(0xFF334155),
          width: 1.2,
        ),
        boxShadow: [
          BoxShadow(
            color: Colors.black.withValues(alpha: 0.2),
            blurRadius: 10,
            offset: const Offset(0, 4),
          ),
        ],
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          // Header: Category Name + Actions
          Row(
            children: [
              Container(
                padding: const EdgeInsets.all(10),
                decoration: BoxDecoration(
                  color: const Color(0xFF8B5CF6).withValues(alpha: 0.2),
                  shape: BoxShape.circle,
                ),
                child: const Icon(
                  Icons.category_rounded,
                  color: Color(0xFF8B5CF6),
                  size: 20,
                ),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      category.name,
                      style: const TextStyle(
                        color: Colors.white,
                        fontSize: 17,
                        fontWeight: FontWeight.bold,
                      ),
                    ),
                    const SizedBox(height: 2),
                    Text(
                      memberPackages.isEmpty
                          ? strings.noAppsInGroup
                          : '${memberPackages.length} ${strings.assignedApps}',
                      style: TextStyle(
                        color: memberPackages.isEmpty
                            ? const Color(0xFFEF4444)
                            : const Color(0xFF94A3B8),
                        fontSize: 12,
                      ),
                    ),
                  ],
                ),
              ),
              IconButton(
                key: ValueKey('btn_edit_category_${category.id}'),
                icon: const Icon(Icons.tune_rounded, color: Color(0xFF94A3B8), size: 20),
                tooltip: strings.editCategory,
                onPressed: () => _showCategoryEditor(context, repo, existing: category),
              ),
              IconButton(
                key: ValueKey('btn_delete_category_${category.id}'),
                icon: const Icon(Icons.delete_outline_rounded, color: Color(0xFFEF4444), size: 20),
                tooltip: strings.deleteCategoryTitle,
                onPressed: () => _deleteCategory(category.id, category.name),
              ),
            ],
          ),

          if (category.timeWindowEnabled) ...[
            const SizedBox(height: 10),
            Wrap(
              spacing: 6,
              runSpacing: 6,
              children: [
                Container(
                  key: ValueKey('badge_time_window_${category.id}'),
                  padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
                  decoration: BoxDecoration(
                    color: const Color(0xFF0EA5E9).withValues(alpha: 0.14),
                    borderRadius: BorderRadius.circular(8),
                    border: Border.all(
                      color: const Color(0xFF0EA5E9).withValues(alpha: 0.4),
                    ),
                  ),
                  child: Text(
                    '🕒 ${category.allowedTimeWindowFormatted}',
                    style: const TextStyle(
                      color: Color(0xFF7DD3FC),
                      fontSize: 11,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                ),
                if (!category.isWithinAllowedTimeWindow())
                  Container(
                    key: ValueKey('badge_outside_window_${category.id}'),
                    padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
                    decoration: BoxDecoration(
                      color: const Color(0xFFF59E0B).withValues(alpha: 0.16),
                      borderRadius: BorderRadius.circular(8),
                      border: Border.all(
                        color: const Color(0xFFF59E0B).withValues(alpha: 0.45),
                      ),
                    ),
                    child: Text(
                      strings.outsideAllowedWindowBadge,
                      style: const TextStyle(
                        color: Color(0xFFFBBF24),
                        fontSize: 11,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                  ),
              ],
            ),
          ],

          if (memberPackages.isNotEmpty) ...[
            const SizedBox(height: 10),
            Wrap(
              spacing: 6,
              runSpacing: 6,
              children: [
                ...displayedPackages.map((pkg) {
                  final name = state.getAppName(pkg);
                  final usedMin = state.appUsages[pkg] ?? 0;
                  final capMin = category.perAppLimitsMinutes[pkg];
                  final hasCap = capMin != null && capMin > 0;
                  final capReached = hasCap && usedMin >= capMin;

                  String label = name;
                  if (hasCap) {
                    label = '$name • ${strings.perAppUsageCap(usedMin, capMin)}';
                  } else if (usedMin > 0) {
                    label = '$name • ${strings.perAppUsageOnly(usedMin)}';
                  }

                  return Container(
                    padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
                    decoration: BoxDecoration(
                      color: capReached
                          ? const Color(0xFFEF4444).withValues(alpha: 0.14)
                          : const Color(0xFF0F172A),
                      borderRadius: BorderRadius.circular(8),
                      border: Border.all(
                        color: capReached
                            ? const Color(0xFFEF4444).withValues(alpha: 0.5)
                            : (hasCap
                                ? const Color(0xFF6366F1).withValues(alpha: 0.5)
                                : const Color(0xFF334155)),
                      ),
                    ),
                    child: Text(
                      label,
                      style: TextStyle(
                        color: capReached
                            ? const Color(0xFFEF4444)
                            : (hasCap
                                ? const Color(0xFFC7D2FE)
                                : const Color(0xFFF1F5F9)),
                        fontSize: 11,
                        fontWeight: hasCap ? FontWeight.w600 : FontWeight.normal,
                      ),
                    ),
                  );
                }),
                if (memberPackages.length > 6)
                  GestureDetector(
                    key: ValueKey('btn_toggle_expand_${category.id}'),
                    onTap: () {
                      setState(() {
                        if (isExpanded) {
                          _expandedCategoryIds.remove(category.id);
                        } else {
                          _expandedCategoryIds.add(category.id);
                        }
                      });
                    },
                    child: Container(
                      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
                      decoration: BoxDecoration(
                        color: const Color(0xFF0F172A),
                        borderRadius: BorderRadius.circular(8),
                        border: Border.all(
                          color: const Color(0xFF6366F1).withValues(alpha: 0.4),
                        ),
                      ),
                      child: Text(
                        isExpanded
                            ? strings.showFewerApps
                            : strings.moreAppsCount(memberPackages.length - 6),
                        style: const TextStyle(
                          color: Color(0xFFA5B4FC),
                          fontSize: 11,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                    ),
                  ),
              ],
            ),
          ],

          const SizedBox(height: 16),

          // Daily limit & Remaining time
          Row(
            mainAxisAlignment: MainAxisAlignment.spaceBetween,
            children: [
              Flexible(
                child: Wrap(
                  crossAxisAlignment: WrapCrossAlignment.center,
                  spacing: 8,
                  runSpacing: 4,
                  children: [
                    Text(
                      '${strings.sharedDailyPool}: ${strings.minuteChipLabel(category.dailyLimitMinutes)}',
                      style: const TextStyle(
                        color: Color(0xFF94A3B8),
                        fontSize: 13,
                      ),
                    ),
                    if (category.bonusMinutes != 0)
                      Container(
                        key: ValueKey('badge_bonus_${category.id}'),
                        padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
                        decoration: BoxDecoration(
                          color: (category.bonusMinutes > 0
                                  ? const Color(0xFF10B981)
                                  : const Color(0xFFEF4444))
                              .withValues(alpha: 0.15),
                          borderRadius: BorderRadius.circular(6),
                        ),
                        child: Text(
                          category.bonusMinutes > 0
                              ? strings.bonusPositiveBadge(category.bonusMinutes)
                              : strings.bonusNegativeBadge(category.bonusMinutes),
                          style: TextStyle(
                            color: category.bonusMinutes > 0
                                ? const Color(0xFF10B981)
                                : const Color(0xFFEF4444),
                            fontSize: 11,
                            fontWeight: FontWeight.bold,
                          ),
                        ),
                      ),
                    if (globalDelta != 0)
                      Container(
                        key: ValueKey('badge_global_tb_${category.id}'),
                        padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
                        decoration: BoxDecoration(
                          color: (globalDelta > 0
                                  ? const Color(0xFF6366F1)
                                  : const Color(0xFFF59E0B))
                              .withValues(alpha: 0.16),
                          borderRadius: BorderRadius.circular(6),
                        ),
                        child: Text(
                          strings.globalTimeBankBadge(globalDelta),
                          style: TextStyle(
                            color: globalDelta > 0
                                ? const Color(0xFFA5B4FC)
                                : const Color(0xFFFBBF24),
                            fontSize: 11,
                            fontWeight: FontWeight.bold,
                          ),
                        ),
                      ),
                  ],
                ),
              ),
              const SizedBox(width: 8),
              Text(
                isDepleted
                    ? strings.limitReached
                    : strings.minutesRemaining(remaining),
                style: TextStyle(
                  color: isDepleted
                      ? const Color(0xFFEF4444)
                      : const Color(0xFF10B981),
                  fontSize: 13,
                  fontWeight: FontWeight.bold,
                ),
              ),
            ],
          ),

          const SizedBox(height: 8),

          // Progress Bar
          ClipRRect(
            borderRadius: BorderRadius.circular(6),
            child: LinearProgressIndicator(
              value: progress,
              backgroundColor: const Color(0xFF0F172A),
              valueColor: AlwaysStoppedAnimation<Color>(progressColor),
              minHeight: 8,
            ),
          ),

          const SizedBox(height: 6),

          // Usage details text
          Row(
            mainAxisAlignment: MainAxisAlignment.spaceBetween,
            children: [
              Text(
                strings.usedOfAllowedToday(
                  category.usedMinutes,
                  totalAllowed,
                ),
                style: const TextStyle(
                  color: Color(0xFF94A3B8),
                  fontSize: 11,
                ),
              ),
              Text(
                '${(progress * 100).toInt()}%',
                style: TextStyle(
                  color: progressColor,
                  fontSize: 11,
                  fontWeight: FontWeight.bold,
                ),
              ),
            ],
          ),

          const SizedBox(height: 14),
          const Divider(color: Color(0xFF334155), height: 1),
          const SizedBox(height: 12),

          // Quick +/- Adjustment Buttons: -15 Min., +15 Min., +30 Min.
          Row(
            children: [
              Text(
                '${strings.bonusToday}:',
                style: const TextStyle(
                  color: Color(0xFF94A3B8),
                  fontSize: 12,
                  fontWeight: FontWeight.w600,
                ),
              ),
              const SizedBox(width: 8),
              Expanded(
                child: Wrap(
                  alignment: WrapAlignment.end,
                  spacing: 6,
                  runSpacing: 6,
                  children: [
                    OutlinedButton.icon(
                      key: ValueKey('btn_reduce_15_${category.id}'),
                      icon: const Icon(Icons.remove_circle_outline_rounded, size: 14),
                      label: Text(strings.reduce15Min),
                      style: OutlinedButton.styleFrom(
                        foregroundColor: const Color(0xFFEF4444),
                        side: BorderSide(
                          color: const Color(0xFFEF4444).withValues(alpha: 0.5),
                        ),
                        padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 6),
                        minimumSize: Size.zero,
                        tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                        shape: RoundedRectangleBorder(
                          borderRadius: BorderRadius.circular(10),
                        ),
                      ),
                      onPressed: () => _grantBonus(category.id, category.name, -15),
                    ),
                    OutlinedButton.icon(
                      key: ValueKey('btn_bonus_15_${category.id}'),
                      icon: const Icon(Icons.add_circle_outline_rounded, size: 14),
                      label: Text(strings.add15MinBonus),
                      style: OutlinedButton.styleFrom(
                        foregroundColor: const Color(0xFF10B981),
                        side: BorderSide(
                          color: const Color(0xFF10B981).withValues(alpha: 0.5),
                        ),
                        padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 6),
                        minimumSize: Size.zero,
                        tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                        shape: RoundedRectangleBorder(
                          borderRadius: BorderRadius.circular(10),
                        ),
                      ),
                      onPressed: () => _grantBonus(category.id, category.name, 15),
                    ),
                    OutlinedButton.icon(
                      key: ValueKey('btn_bonus_30_${category.id}'),
                      icon: const Icon(Icons.add_circle_outline_rounded, size: 14),
                      label: Text(strings.add30MinBonus),
                      style: OutlinedButton.styleFrom(
                        foregroundColor: const Color(0xFF10B981),
                        side: BorderSide(
                          color: const Color(0xFF10B981).withValues(alpha: 0.5),
                        ),
                        padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 6),
                        minimumSize: Size.zero,
                        tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                        shape: RoundedRectangleBorder(
                          borderRadius: BorderRadius.circular(10),
                        ),
                      ),
                      onPressed: () => _grantBonus(category.id, category.name, 30),
                    ),
                  ],
                ),
              ),
            ],
          ),
        ],
      ),
    );
  }

  void _showCategoryEditor(
    BuildContext context,
    AppLimitsRepository repo, {
    AppCategoryRule? existing,
  }) {
    showModalBottomSheet(
      context: context,
      isScrollControlled: true,
      backgroundColor: const Color(0xFF1E293B),
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(24)),
      ),
      builder: (ctx) {
        return _CategoryEditorModal(
          existing: existing,
          installedApps: repo.state.installedApps,
          onSave: (rule) {
            Navigator.of(ctx).pop();
            _saveCategory(rule);
          },
        );
      },
    );
  }

  Widget _buildAvailableAppsSection(BuildContext context, AppLimitsRepository repo) {
    final strings = context.strings;
    final state = repo.state;

    // Filter out Family Link allowed apps like Spotify, system apps, and already blocked apps
    final apps = state.installedApps.where((app) {
      final pkg = app.packageName.toLowerCase();
      if (pkg == 'com.spotify.music') return false;
      if (pkg == 'com.familylink.buddy.child') return false;
      if (pkg.contains('dialer') || pkg.contains('.phone')) return false;
      if (pkg == 'com.android.settings' || pkg == 'com.google.android.settings') return false;
      if (state.isBlacklisted(app.packageName)) return false;

      if (_availableAppsSearchQuery.isNotEmpty) {
        final q = _availableAppsSearchQuery.toLowerCase();
        final nameMatches = app.appName.toLowerCase().contains(q);
        final pkgMatches = pkg.contains(q);
        if (!nameMatches && !pkgMatches) return false;
      }
      return true;
    }).toList();

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Row(
          mainAxisAlignment: MainAxisAlignment.spaceBetween,
          children: [
            Expanded(
              child: Text(
                strings.availableApps,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: const TextStyle(
                  color: Colors.white,
                  fontSize: 16,
                  fontWeight: FontWeight.bold,
                ),
              ),
            ),
            const SizedBox(width: 8),
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
              decoration: BoxDecoration(
                color: const Color(0xFF6366F1).withValues(alpha: 0.15),
                borderRadius: BorderRadius.circular(8),
                border: Border.all(color: const Color(0xFF6366F1).withValues(alpha: 0.3)),
              ),
              child: Text(
                '${apps.length}',
                style: const TextStyle(
                  color: Color(0xFF818CF8),
                  fontSize: 12,
                  fontWeight: FontWeight.bold,
                ),
              ),
            ),
          ],
        ),
        const SizedBox(height: 6),
        Text(
          strings.availableAppsDesc,
          style: const TextStyle(
            color: Color(0xFF94A3B8),
            fontSize: 12,
          ),
        ),
        const SizedBox(height: 12),
        // Search bar
        TextField(
          key: const ValueKey('input_search_available_apps'),
          controller: _availableAppsSearchController,
          onChanged: (val) {
            setState(() {
              _availableAppsSearchQuery = val.trim();
            });
          },
          style: const TextStyle(color: Colors.white, fontSize: 14),
          decoration: InputDecoration(
            hintText: strings.searchAvailableApps,
            hintStyle: const TextStyle(color: Color(0xFF64748B), fontSize: 14),
            prefixIcon: const Icon(Icons.search, color: Color(0xFF818CF8), size: 20),
            suffixIcon: _availableAppsSearchQuery.isNotEmpty
                ? IconButton(
                    icon: const Icon(Icons.clear, color: Color(0xFF94A3B8), size: 18),
                    onPressed: () {
                      _availableAppsSearchController.clear();
                      setState(() {
                        _availableAppsSearchQuery = '';
                      });
                    },
                  )
                : null,
            filled: true,
            fillColor: const Color(0xFF1E293B),
            contentPadding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
            border: OutlineInputBorder(
              borderRadius: BorderRadius.circular(12),
              borderSide: BorderSide(color: const Color(0xFF6366F1).withValues(alpha: 0.3)),
            ),
            enabledBorder: OutlineInputBorder(
              borderRadius: BorderRadius.circular(12),
              borderSide: BorderSide(color: const Color(0xFF6366F1).withValues(alpha: 0.2)),
            ),
            focusedBorder: const OutlineInputBorder(
              borderRadius: BorderRadius.all(Radius.circular(12)),
              borderSide: BorderSide(color: Color(0xFF818CF8)),
            ),
          ),
        ),
        const SizedBox(height: 12),
        if (apps.isEmpty)
          Container(
            padding: const EdgeInsets.symmetric(vertical: 24, horizontal: 16),
            decoration: BoxDecoration(
              color: const Color(0xFF1E293B),
              borderRadius: BorderRadius.circular(12),
            ),
            child: Center(
              child: Text(
                strings.noInstalledAppsFound,
                style: const TextStyle(color: Color(0xFF94A3B8), fontSize: 13),
              ),
            ),
          )
        else
          ListView.separated(
            shrinkWrap: true,
            physics: const NeverScrollableScrollPhysics(),
            itemCount: apps.length,
            separatorBuilder: (context, index) => const SizedBox(height: 8),
            itemBuilder: (context, index) {
              final app = apps[index];
              final isBlocked = state.isBlacklisted(app.packageName);

              return Container(
                padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
                decoration: BoxDecoration(
                  color: const Color(0xFF1E293B),
                  borderRadius: BorderRadius.circular(12),
                  border: Border.all(
                    color: isBlocked
                        ? const Color(0xFFEF4444).withValues(alpha: 0.3)
                        : Colors.white.withValues(alpha: 0.05),
                  ),
                ),
                child: Row(
                  children: [
                    Container(
                      width: 38,
                      height: 38,
                      decoration: BoxDecoration(
                        color: isBlocked
                            ? const Color(0xFFEF4444).withValues(alpha: 0.15)
                            : const Color(0xFF6366F1).withValues(alpha: 0.15),
                        borderRadius: BorderRadius.circular(8),
                      ),
                      child: Center(
                        child: Text(
                          app.appName.isNotEmpty ? app.appName[0].toUpperCase() : '?',
                          style: TextStyle(
                            color: isBlocked ? const Color(0xFFEF4444) : const Color(0xFF818CF8),
                            fontSize: 16,
                            fontWeight: FontWeight.bold,
                          ),
                        ),
                      ),
                    ),
                    const SizedBox(width: 12),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            app.appName,
                            style: const TextStyle(
                              color: Colors.white,
                              fontSize: 14,
                              fontWeight: FontWeight.w600,
                            ),
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                          ),
                          const SizedBox(height: 2),
                          Text(
                            app.packageName,
                            style: const TextStyle(
                              color: Color(0xFF94A3B8),
                              fontSize: 11,
                            ),
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                          ),
                        ],
                      ),
                    ),
                    const SizedBox(width: 8),
                    if (isBlocked)
                      OutlinedButton(
                        key: ValueKey('btn_toggle_block_${app.packageName}'),
                        style: OutlinedButton.styleFrom(
                          foregroundColor: const Color(0xFF10B981),
                          side: const BorderSide(color: Color(0xFF10B981), width: 1.2),
                          padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
                          minimumSize: Size.zero,
                          tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                          shape: RoundedRectangleBorder(
                            borderRadius: BorderRadius.circular(8),
                          ),
                        ),
                        onPressed: () => _toggleBlacklist(app.packageName, false),
                        child: Text(
                          strings.unblock,
                          style: const TextStyle(fontSize: 12, fontWeight: FontWeight.bold),
                        ),
                      )
                    else
                      ElevatedButton.icon(
                        key: ValueKey('btn_toggle_block_${app.packageName}'),
                        style: ElevatedButton.styleFrom(
                          backgroundColor: const Color(0xFFEF4444),
                          foregroundColor: Colors.white,
                          elevation: 0,
                          padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
                          minimumSize: Size.zero,
                          tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                          shape: RoundedRectangleBorder(
                            borderRadius: BorderRadius.circular(8),
                          ),
                        ),
                        icon: const Icon(Icons.block_rounded, size: 14),
                        label: Text(
                          strings.blockApp,
                          style: const TextStyle(fontSize: 12, fontWeight: FontWeight.bold),
                        ),
                        onPressed: () => _toggleBlacklist(app.packageName, true),
                      ),
                  ],
                ),
              );
            },
          ),
        ],
      );
  }

  // ==========================================
  // TAB 3: APP-HISTORIE (5 TAGE)
  // ==========================================
  Widget _buildAppHistoryTab(BuildContext context, AppLimitsRepository repo) {
    final strings = context.strings;
    final state = repo.state;
    final history = repo.appHistory;

    return SingleChildScrollView(
      padding: const EdgeInsets.all(16),
      child: Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 800),
          child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          // Banner
          Container(
            padding: const EdgeInsets.all(14),
            decoration: BoxDecoration(
              gradient: LinearGradient(
                colors: [
                  const Color(0xFF6366F1).withValues(alpha: 0.15),
                  const Color(0xFF1E293B),
                ],
                begin: Alignment.topLeft,
                end: Alignment.bottomRight,
              ),
              borderRadius: BorderRadius.circular(16),
              border: Border.all(
                color: const Color(0xFF6366F1).withValues(alpha: 0.3),
              ),
            ),
            child: Row(
              children: [
                Container(
                  padding: const EdgeInsets.all(8),
                  decoration: BoxDecoration(
                    color: const Color(0xFF6366F1).withValues(alpha: 0.2),
                    shape: BoxShape.circle,
                  ),
                  child: const Icon(
                    Icons.history_rounded,
                    color: Color(0xFF818CF8),
                    size: 20,
                  ),
                ),
                const SizedBox(width: 12),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        strings.appHistoryTitle,
                        style: const TextStyle(
                          color: Colors.white,
                          fontSize: 14,
                          fontWeight: FontWeight.bold,
                        ),
                      ),
                      const SizedBox(height: 2),
                      Text(
                        strings.appHistorySubtitle,
                        style: const TextStyle(
                          color: Color(0xFF94A3B8),
                          fontSize: 12,
                        ),
                      ),
                    ],
                  ),
                ),
                IconButton(
                  key: const ValueKey('btn_refresh_history'),
                  icon: const Icon(Icons.refresh_rounded, color: Color(0xFF818CF8)),
                  tooltip: strings.refreshTooltip,
                  onPressed: () {
                    final effectiveIp = _resolveEffectiveIp(context);
                    repo.fetchAppHistory(
                      widget.device.fcmToken,
                      localIpAddress: effectiveIp,
                    );
                  },
                ),
              ],
            ),
          ),
          const SizedBox(height: 18),

          if (history.isEmpty)
            Container(
              key: const ValueKey('empty_app_history'),
              padding: const EdgeInsets.symmetric(vertical: 48, horizontal: 20),
              decoration: BoxDecoration(
                color: const Color(0xFF1E293B).withValues(alpha: 0.6),
                borderRadius: BorderRadius.circular(16),
                border: Border.all(
                  color: Colors.white.withValues(alpha: 0.05),
                ),
              ),
              child: Column(
                children: [
                  const Icon(
                    Icons.history_toggle_off_rounded,
                    size: 48,
                    color: Color(0xFF64748B),
                  ),
                  const SizedBox(height: 12),
                  Text(
                    strings.noAppHistory,
                    style: const TextStyle(
                      color: Color(0xFF94A3B8),
                      fontSize: 14,
                    ),
                    textAlign: TextAlign.center,
                  ),
                ],
              ),
            )
          else
            ListView.separated(
              shrinkWrap: true,
              physics: const NeverScrollableScrollPhysics(),
              itemCount: history.length,
              separatorBuilder: (context, index) => const SizedBox(height: 10),
              itemBuilder: (context, index) {
                final record = history[index];
                final isBlocked = state.isBlacklisted(record.packageName);
                final displayName = record.label.isNotEmpty
                    ? record.label
                    : state.getAppName(record.packageName);

                return Container(
                  padding: const EdgeInsets.all(14),
                  decoration: BoxDecoration(
                    color: const Color(0xFF1E293B),
                    borderRadius: BorderRadius.circular(14),
                    border: Border.all(
                      color: isBlocked
                          ? const Color(0xFFEF4444).withValues(alpha: 0.3)
                          : Colors.white.withValues(alpha: 0.06),
                    ),
                  ),
                  child: Row(
                    children: [
                      Container(
                        width: 40,
                        height: 40,
                        decoration: BoxDecoration(
                          color: isBlocked
                              ? const Color(0xFFEF4444).withValues(alpha: 0.15)
                              : const Color(0xFF6366F1).withValues(alpha: 0.15),
                          borderRadius: BorderRadius.circular(10),
                        ),
                        child: Center(
                          child: Text(
                            displayName.isNotEmpty ? displayName[0].toUpperCase() : '?',
                            style: TextStyle(
                              color: isBlocked
                                  ? const Color(0xFFEF4444)
                                  : const Color(0xFF818CF8),
                              fontSize: 16,
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                        ),
                      ),
                      const SizedBox(width: 12),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Row(
                              mainAxisAlignment: MainAxisAlignment.spaceBetween,
                              children: [
                                Expanded(
                                  child: Text(
                                    displayName,
                                    style: const TextStyle(
                                      color: Colors.white,
                                      fontSize: 14,
                                      fontWeight: FontWeight.w600,
                                    ),
                                    maxLines: 1,
                                    overflow: TextOverflow.ellipsis,
                                  ),
                                ),
                                const SizedBox(width: 8),
                                Text(
                                  _formatTimestamp(context, record.timestamp),
                                  style: const TextStyle(
                                    color: Color(0xFF94A3B8),
                                    fontSize: 11,
                                  ),
                                ),
                              ],
                            ),
                            const SizedBox(height: 2),
                            Text(
                              record.packageName,
                              style: const TextStyle(
                                color: Color(0xFF64748B),
                                fontSize: 11,
                              ),
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                            ),
                          ],
                        ),
                      ),
                      const SizedBox(width: 10),
                      if (isBlocked)
                        Container(
                          padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
                          decoration: BoxDecoration(
                            color: const Color(0xFFEF4444).withValues(alpha: 0.2),
                            borderRadius: BorderRadius.circular(8),
                          ),
                          child: Text(
                            strings.statusBlocked,
                            style: const TextStyle(
                              color: Color(0xFFEF4444),
                              fontSize: 11,
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                        )
                      else
                        ElevatedButton.icon(
                          key: ValueKey('btn_block_history_${record.packageName}'),
                          icon: const Icon(Icons.block_rounded, size: 14),
                          label: Text(strings.blockApp),
                          style: ElevatedButton.styleFrom(
                            backgroundColor: const Color(0xFFEF4444),
                            foregroundColor: Colors.white,
                            elevation: 0,
                            padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
                            minimumSize: Size.zero,
                            tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                            shape: RoundedRectangleBorder(
                              borderRadius: BorderRadius.circular(8),
                            ),
                          ),
                          onPressed: () => _toggleBlacklist(record.packageName, true),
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
  }

  String _formatTimestamp(BuildContext context, DateTime dt) {
    final now = DateTime.now();
    String pad2(int n) => n.toString().padLeft(2, '0');
    final timeStr = '${pad2(dt.hour)}:${pad2(dt.minute)}';
    final today = DateTime(now.year, now.month, now.day);
    final itemDate = DateTime(dt.year, dt.month, dt.day);
    final diffDays = today.difference(itemDate).inDays;

    if (diffDays == 0) {
      return '${context.strings.todayFilter}, $timeStr';
    } else if (diffDays == 1) {
      return '${context.strings.yesterday}, $timeStr';
    } else {
      return '${pad2(dt.day)}.${pad2(dt.month)}. $timeStr';
    }
  }
}

// ==========================================
// SEARCHABLE APP CHECKLIST MODAL (BOTTOM SHEET)
// ==========================================
class _SearchableAppChecklistModal extends StatefulWidget {
  final String title;
  final String subtitle;
  final List<InstalledAppInfo> installedApps;
  final Set<String> selectedPackages;
  final Color actionColor;
  final String actionLabel;
  final Future<bool> Function(String packageName, bool isSelected) onToggle;

  const _SearchableAppChecklistModal({
    required this.title,
    required this.subtitle,
    required this.installedApps,
    required this.selectedPackages,
    required this.actionColor,
    required this.actionLabel,
    required this.onToggle,
  });

  @override
  State<_SearchableAppChecklistModal> createState() =>
      _SearchableAppChecklistModalState();
}

class _SearchableAppChecklistModalState
    extends State<_SearchableAppChecklistModal> {
  final TextEditingController _searchCtrl = TextEditingController();
  late Set<String> _selected;
  final Set<String> _pendingPackages = <String>{};

  @override
  void initState() {
    super.initState();
    _selected = Set.from(widget.selectedPackages);
  }

  @override
  void dispose() {
    _searchCtrl.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final query = _searchCtrl.text.toLowerCase().trim();
    final filtered = widget.installedApps.where((app) {
      if (query.isEmpty) return true;
      return app.appName.toLowerCase().contains(query) ||
          app.packageName.toLowerCase().contains(query);
    }).toList();

    return Padding(
      padding: EdgeInsets.only(
        top: 20,
        left: 16,
        right: 16,
        bottom: MediaQuery.of(context).viewInsets.bottom + 20,
      ),
      child: ConstrainedBox(
        constraints: BoxConstraints(
          maxHeight: MediaQuery.of(context).size.height * 0.75,
        ),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            // Handle bar
            Center(
              child: Container(
                width: 40,
                height: 4,
                decoration: BoxDecoration(
                  color: const Color(0xFF475569),
                  borderRadius: BorderRadius.circular(2),
                ),
              ),
            ),
            const SizedBox(height: 16),

            // Header
            Text(
              widget.title,
              style: const TextStyle(
                color: Colors.white,
                fontSize: 18,
                fontWeight: FontWeight.bold,
              ),
            ),
            const SizedBox(height: 4),
            Text(
              widget.subtitle,
              style: const TextStyle(
                color: Color(0xFF94A3B8),
                fontSize: 13,
              ),
            ),
            const SizedBox(height: 14),

            // Search Bar
            TextField(
              controller: _searchCtrl,
              style: const TextStyle(color: Colors.white),
              decoration: InputDecoration(
                hintText: context.strings.searchApps,
                hintStyle: const TextStyle(color: Color(0xFF94A3B8)),
                prefixIcon: const Icon(Icons.search_rounded, color: Color(0xFF94A3B8)),
                filled: true,
                fillColor: const Color(0xFF0F172A),
                contentPadding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
                border: OutlineInputBorder(
                  borderRadius: BorderRadius.circular(12),
                  borderSide: const BorderSide(color: Color(0xFF334155)),
                ),
                enabledBorder: OutlineInputBorder(
                  borderRadius: BorderRadius.circular(12),
                  borderSide: const BorderSide(color: Color(0xFF334155)),
                ),
                focusedBorder: OutlineInputBorder(
                  borderRadius: BorderRadius.circular(12),
                  borderSide: BorderSide(color: widget.actionColor),
                ),
              ),
              onChanged: (_) => setState(() {}),
            ),
            const SizedBox(height: 12),

            // App Checklist
            Flexible(
              child: filtered.isEmpty
                  ? Padding(
                      padding: const EdgeInsets.symmetric(vertical: 30),
                      child: Center(
                        child: Text(
                          context.strings.noInstalledAppsFound,
                          style: const TextStyle(color: Color(0xFF94A3B8)),
                        ),
                      ),
                    )
                  : ListView.separated(
                      shrinkWrap: true,
                      itemCount: filtered.length,
                      separatorBuilder: (context, index) => const Divider(
                        color: Color(0xFF334155),
                        height: 1,
                      ),
                      itemBuilder: (context, index) {
                        final app = filtered[index];
                        final isChecked = _selected.contains(app.packageName);

                        return CheckboxListTile(
                          key: ValueKey('checklist_item_${app.packageName}'),
                          value: isChecked,
                          activeColor: widget.actionColor,
                          checkColor: Colors.white,
                          contentPadding: EdgeInsets.zero,
                          title: Text(
                            app.appName,
                            style: const TextStyle(
                              color: Colors.white,
                              fontSize: 15,
                              fontWeight: FontWeight.w500,
                            ),
                          ),
                          subtitle: Text(
                            app.packageName,
                            style: const TextStyle(
                              color: Color(0xFF94A3B8),
                              fontSize: 11,
                            ),
                          ),
                          secondary: Container(
                            width: 36,
                            height: 36,
                            decoration: BoxDecoration(
                              color: const Color(0xFF0F172A),
                              borderRadius: BorderRadius.circular(8),
                              border: Border.all(color: const Color(0xFF334155)),
                            ),
                            child: Center(
                              child: Text(
                                app.appName.isNotEmpty
                                    ? app.appName[0].toUpperCase()
                                    : '?',
                                style: TextStyle(
                                  color: widget.actionColor,
                                  fontWeight: FontWeight.bold,
                                ),
                              ),
                            ),
                          ),
                          onChanged: (val) async {
                            if (_pendingPackages.contains(app.packageName)) {
                              return;
                            }
                            final nextState = val ?? false;
                            setState(() {
                              _pendingPackages.add(app.packageName);
                              if (nextState) {
                                _selected.add(app.packageName);
                              } else {
                                _selected.remove(app.packageName);
                              }
                            });
                            bool ok = false;
                            try {
                              ok = await widget.onToggle(
                                app.packageName,
                                nextState,
                              );
                            } finally {
                              if (mounted) {
                                setState(() {
                                  _pendingPackages.remove(app.packageName);
                                  if (!ok) {
                                    if (nextState) {
                                      _selected.remove(app.packageName);
                                    } else {
                                      _selected.add(app.packageName);
                                    }
                                  }
                                });
                              }
                            }
                          },
                        );
                      },
                    ),
            ),

            const SizedBox(height: 14),

            // Done button
            ElevatedButton(
              key: const ValueKey('btn_modal_done'),
              style: ElevatedButton.styleFrom(
                backgroundColor: const Color(0xFF334155),
                foregroundColor: Colors.white,
                padding: const EdgeInsets.symmetric(vertical: 14),
                shape: RoundedRectangleBorder(
                  borderRadius: BorderRadius.circular(12),
                ),
              ),
              onPressed: () => Navigator.of(context).pop(),
              child: Text(context.strings.confirm, style: const TextStyle(fontWeight: FontWeight.bold)),
            ),
          ],
        ),
      ),
    );
  }
}

// ==========================================
// CATEGORY EDITOR MODAL (BOTTOM SHEET)
// ==========================================
class _CategoryEditorModal extends StatefulWidget {
  final AppCategoryRule? existing;
  final List<InstalledAppInfo> installedApps;
  final void Function(AppCategoryRule rule) onSave;

  const _CategoryEditorModal({
    this.existing,
    required this.installedApps,
    required this.onSave,
  });

  @override
  State<_CategoryEditorModal> createState() => _CategoryEditorModalState();
}

class _CategoryEditorModalState extends State<_CategoryEditorModal> {
  late TextEditingController _nameCtrl;
  late TextEditingController _poolLimitCtrl;
  late int _limitMinutes;
  late Set<String> _selectedPackages;
  late Map<String, int> _perAppLimits;
  late bool _timeWindowEnabled;
  late int _allowedStartHour;
  late int _allowedStartMinute;
  late int _allowedEndHour;
  late int _allowedEndMinute;
  final TextEditingController _searchCtrl = TextEditingController();
  String? _poolLimitError;
  String? _timeWindowError;

  static const List<int> _quickMinuteOptions = [15, 30, 45, 60, 90, 120, 180];
  static const List<int> _perAppCapOptions = [5, 10, 15, 20, 30, 45, 60];
  static const int _customCapSentinel = -1;

  @override
  void initState() {
    super.initState();
    _nameCtrl = TextEditingController(text: widget.existing?.name ?? '');
    _limitMinutes = widget.existing?.dailyLimitMinutes ?? 60;
    _poolLimitCtrl = TextEditingController(text: '$_limitMinutes');
    _selectedPackages = Set.from(widget.existing?.packageNames ?? []);
    _perAppLimits = Map<String, int>.from(
      widget.existing?.perAppLimitsMinutes ?? const {},
    );
    _timeWindowEnabled = widget.existing?.timeWindowEnabled ?? false;
    _allowedStartHour = widget.existing?.allowedStartHour ?? 15;
    _allowedStartMinute = widget.existing?.allowedStartMinute ?? 0;
    _allowedEndHour = widget.existing?.allowedEndHour ?? 19;
    _allowedEndMinute = widget.existing?.allowedEndMinute ?? 0;
  }

  @override
  void dispose() {
    _nameCtrl.dispose();
    _poolLimitCtrl.dispose();
    _searchCtrl.dispose();
    super.dispose();
  }

  Future<void> _promptCustomPerAppCap(String packageName, String appName) async {
    final current = _perAppLimits[packageName];
    final chosen = await showDialog<int>(
      context: context,
      builder: (ctx) => _CustomPerAppCapDialog(
        appName: appName,
        initialValue: current != null && current > 0 ? current : 15,
      ),
    );

    if (chosen != null && chosen > 0 && mounted) {
      setState(() {
        _perAppLimits[packageName] = chosen;
      });
    }
  }

  String _formatWindowTime(int hour, int minute, AppStrings strings) {
    final hh = hour.clamp(0, 23).toString().padLeft(2, '0');
    final mm = minute.clamp(0, 59).toString().padLeft(2, '0');
    return '$hh:$mm${strings.timeUnit}';
  }

  Future<void> _pickWindowTime({required bool isStart}) async {
    final strings = context.strings;
    final initialHour = isStart ? _allowedStartHour : _allowedEndHour;
    final initialMinute = isStart ? _allowedStartMinute : _allowedEndMinute;

    final picked = await showTimePicker(
      context: context,
      initialTime: TimeOfDay(hour: initialHour, minute: initialMinute),
      helpText: isStart ? strings.allowedTimeStart : strings.allowedTimeEnd,
      cancelText: strings.cancel,
      confirmText: strings.apply,
      builder: (context, child) {
        return Theme(
          data: ThemeData.dark().copyWith(
            colorScheme: const ColorScheme.dark(
              primary: Color(0xFF8B5CF6),
              onPrimary: Colors.white,
              surface: Color(0xFF1E293B),
              onSurface: Colors.white,
            ),
            timePickerTheme: const TimePickerThemeData(
              backgroundColor: Color(0xFF1E293B),
              hourMinuteColor: Color(0xFF0F172A),
              hourMinuteTextColor: Colors.white,
              dialBackgroundColor: Color(0xFF0F172A),
              dialHandColor: Color(0xFF8B5CF6),
              dialTextColor: Colors.white,
              entryModeIconColor: Color(0xFF94A3B8),
            ),
          ),
          child: child!,
        );
      },
    );

    if (picked != null && mounted) {
      setState(() {
        if (isStart) {
          _allowedStartHour = picked.hour;
          _allowedStartMinute = picked.minute;
        } else {
          _allowedEndHour = picked.hour;
          _allowedEndMinute = picked.minute;
        }
        _timeWindowError = null;
      });
    }
  }

  Widget _buildWindowTimeTile({
    required Key key,
    required String title,
    required String time,
    required IconData icon,
    required Color color,
    required VoidCallback onTap,
  }) {
    return InkWell(
      key: key,
      onTap: onTap,
      borderRadius: BorderRadius.circular(12),
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
        decoration: BoxDecoration(
          color: const Color(0xFF0F172A),
          borderRadius: BorderRadius.circular(12),
          border: Border.all(
            color: _timeWindowError != null
                ? const Color(0xFFEF4444)
                : const Color(0xFF334155),
          ),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Icon(icon, color: color, size: 15),
                const SizedBox(width: 6),
                Expanded(
                  child: Text(
                    title,
                    style: const TextStyle(
                      color: Color(0xFF94A3B8),
                      fontSize: 11,
                      fontWeight: FontWeight.w500,
                    ),
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                  ),
                ),
              ],
            ),
            const SizedBox(height: 6),
            Text(
              time,
              style: const TextStyle(
                color: Colors.white,
                fontSize: 16,
                fontWeight: FontWeight.bold,
              ),
            ),
          ],
        ),
      ),
    );
  }

  void _submit() {
    final strings = context.strings;
    final name = _nameCtrl.text.trim();
    if (name.isEmpty) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(strings.categoryNameValidator),
          backgroundColor: const Color(0xFFEF4444),
        ),
      );
      return;
    }

    final parsedPool = int.tryParse(_poolLimitCtrl.text.trim());
    if (parsedPool == null || parsedPool < 1 || parsedPool > 1440) {
      setState(() {
        _poolLimitError = strings.enterMinutesRangeValidator;
      });
      return;
    }
    _limitMinutes = parsedPool;

    if (_timeWindowEnabled) {
      final startTotal = _allowedStartHour * 60 + _allowedStartMinute;
      final endTotal = _allowedEndHour * 60 + _allowedEndMinute;
      if (startTotal == endTotal) {
        setState(() {
          _timeWindowError = strings.allowedTimeWindowInvalidEqual;
        });
        return;
      }
    }

    final cleanPerAppLimits = <String, int>{};
    for (final pkg in _selectedPackages) {
      final cap = _perAppLimits[pkg];
      if (cap != null && cap > 0) {
        cleanPerAppLimits[pkg] = cap;
      }
    }

    final id = widget.existing?.id ?? const Uuid().v4();
    final rule = AppCategoryRule(
      id: id,
      name: name,
      packageNames: _selectedPackages.toList(),
      dailyLimitMinutes: _limitMinutes,
      bonusMinutes: widget.existing?.bonusMinutes ?? 0,
      usedMinutes: widget.existing?.usedMinutes ?? 0,
      perAppLimitsMinutes: cleanPerAppLimits,
      iconName: widget.existing?.iconName,
      colorHex: widget.existing?.colorHex,
      timeWindowEnabled: _timeWindowEnabled,
      allowedStartHour: _allowedStartHour,
      allowedStartMinute: _allowedStartMinute,
      allowedEndHour: _allowedEndHour,
      allowedEndMinute: _allowedEndMinute,
    );

    widget.onSave(rule);
  }

  @override
  Widget build(BuildContext context) {
    final strings = context.strings;
    final isNew = widget.existing == null;
    final query = _searchCtrl.text.toLowerCase().trim();
    final filtered = widget.installedApps.where((app) {
      if (query.isEmpty) return true;
      return app.appName.toLowerCase().contains(query) ||
          app.packageName.toLowerCase().contains(query);
    }).toList();

    return Padding(
      padding: EdgeInsets.only(
        top: 12,
        left: 16,
        right: 16,
        bottom: MediaQuery.of(context).viewInsets.bottom + 12,
      ),
      child: ConstrainedBox(
        constraints: BoxConstraints(
          maxHeight: MediaQuery.of(context).size.height * 0.88,
        ),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            // Handle bar
            Center(
              child: Container(
                width: 40,
                height: 4,
                decoration: BoxDecoration(
                  color: const Color(0xFF475569),
                  borderRadius: BorderRadius.circular(2),
                ),
              ),
            ),
            const SizedBox(height: 8),

            // Title
            Text(
              isNew ? strings.newTimeCategory : strings.editCategory,
              style: const TextStyle(
                color: Colors.white,
                fontSize: 18,
                fontWeight: FontWeight.bold,
              ),
            ),
            const SizedBox(height: 8),

            Flexible(
              child: SingleChildScrollView(
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    // Category Name Input
                    TextField(
                      key: const ValueKey('input_category_name'),
                      controller: _nameCtrl,
                      style: const TextStyle(color: Colors.white),
                      decoration: InputDecoration(
                        isDense: true,
                        contentPadding: const EdgeInsets.symmetric(
                          horizontal: 12,
                          vertical: 10,
                        ),
                        labelText: strings.categoryNameLabel,
                        labelStyle: const TextStyle(color: Color(0xFF94A3B8)),
                        filled: true,
                        fillColor: const Color(0xFF0F172A),
                        border: OutlineInputBorder(
                          borderRadius: BorderRadius.circular(12),
                          borderSide: const BorderSide(color: Color(0xFF334155)),
                        ),
                        enabledBorder: OutlineInputBorder(
                          borderRadius: BorderRadius.circular(12),
                          borderSide: const BorderSide(color: Color(0xFF334155)),
                        ),
                        focusedBorder: const OutlineInputBorder(
                          borderRadius: BorderRadius.all(Radius.circular(12)),
                          borderSide: BorderSide(color: Color(0xFF8B5CF6)),
                        ),
                      ),
                    ),
                    const SizedBox(height: 8),

                    // Shared Daily Pool Limit Selector
                    Row(
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        Flexible(
                          child: Text(
                            '${strings.sharedDailyPool}:',
                            overflow: TextOverflow.ellipsis,
                            style: const TextStyle(
                              color: Colors.white,
                              fontSize: 14,
                              fontWeight: FontWeight.w600,
                            ),
                          ),
                        ),
                        const SizedBox(width: 8),
                        Row(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            Text(
                              strings.formatMinutes(_limitMinutes),
                              style: const TextStyle(
                                color: Color(0xFF8B5CF6),
                                fontSize: 14,
                                fontWeight: FontWeight.bold,
                              ),
                            ),
                            const SizedBox(width: 8),
                            SizedBox(
                              width: 78,
                              child: TextField(
                                key: const ValueKey('input_pool_limit_minutes'),
                                controller: _poolLimitCtrl,
                                keyboardType: TextInputType.number,
                                textAlign: TextAlign.center,
                                style: const TextStyle(
                                  color: Colors.white,
                                  fontSize: 13,
                                  fontWeight: FontWeight.bold,
                                ),
                                decoration: InputDecoration(
                                  isDense: true,
                                  contentPadding: const EdgeInsets.symmetric(
                                    horizontal: 8,
                                    vertical: 6,
                                  ),
                                  hintText: strings.customPoolLimitLabel,
                                  filled: true,
                                  fillColor: const Color(0xFF0F172A),
                                  border: OutlineInputBorder(
                                    borderRadius: BorderRadius.circular(8),
                                    borderSide: BorderSide(
                                      color: _poolLimitError != null
                                          ? const Color(0xFFEF4444)
                                          : const Color(0xFF334155),
                                    ),
                                  ),
                                  enabledBorder: OutlineInputBorder(
                                    borderRadius: BorderRadius.circular(8),
                                    borderSide: BorderSide(
                                      color: _poolLimitError != null
                                          ? const Color(0xFFEF4444)
                                          : const Color(0xFF334155),
                                    ),
                                  ),
                                ),
                                onChanged: (val) {
                                  final parsed = int.tryParse(val.trim());
                                  setState(() {
                                    if (parsed != null && parsed >= 1 && parsed <= 1440) {
                                      _limitMinutes = parsed;
                                      _poolLimitError = null;
                                    } else {
                                      _poolLimitError = strings.enterMinutesRangeValidator;
                                    }
                                  });
                                },
                              ),
                            ),
                          ],
                        ),
                      ],
                    ),
                    if (_poolLimitError != null) ...[
                      const SizedBox(height: 4),
                      Text(
                        _poolLimitError!,
                        style: const TextStyle(color: Color(0xFFEF4444), fontSize: 11),
                      ),
                    ],
                    const SizedBox(height: 2),
                    Text(
                      strings.sharedPoolHint,
                      style: const TextStyle(
                        color: Color(0xFF94A3B8),
                        fontSize: 11,
                      ),
                    ),
                    const SizedBox(height: 4),

                    SingleChildScrollView(
                      scrollDirection: Axis.horizontal,
                      child: Row(
                        children: _quickMinuteOptions.map((mins) {
                          final isSelected = _limitMinutes == mins;
                          return Padding(
                            padding: const EdgeInsets.only(right: 6),
                            child: ChoiceChip(
                              key: ValueKey('chip_limit_$mins'),
                              visualDensity: VisualDensity.compact,
                              label: Text(strings.minuteChipLabel(mins)),
                              selected: isSelected,
                              selectedColor: const Color(0xFF8B5CF6),
                              backgroundColor: const Color(0xFF0F172A),
                              labelStyle: TextStyle(
                                color: isSelected ? Colors.white : const Color(0xFF94A3B8),
                                fontWeight: isSelected ? FontWeight.bold : FontWeight.normal,
                              ),
                              onSelected: (selected) {
                                if (selected) {
                                  setState(() {
                                    _limitMinutes = mins;
                                    _poolLimitCtrl.text = '$mins';
                                    _poolLimitError = null;
                                  });
                                }
                              },
                            ),
                          );
                        }).toList(),
                      ),
                    ),

                    const SizedBox(height: 6),

                    // Allowed Daily Time Window Card
                    Container(
                      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
                      decoration: BoxDecoration(
                        color: const Color(0xFF0F172A).withValues(alpha: 0.65),
                        borderRadius: BorderRadius.circular(12),
                        border: Border.all(
                          color: _timeWindowError != null
                              ? const Color(0xFFEF4444)
                              : (_timeWindowEnabled
                                  ? const Color(0xFF0EA5E9).withValues(alpha: 0.45)
                                  : const Color(0xFF334155)),
                        ),
                      ),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: [
                          Row(
                            children: [
                              const Icon(
                                Icons.schedule_rounded,
                                color: Color(0xFF38BDF8),
                                size: 17,
                              ),
                              const SizedBox(width: 8),
                              Expanded(
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    Text(
                                      strings.allowedTimeWindowLabel,
                                      style: const TextStyle(
                                        color: Colors.white,
                                        fontSize: 13,
                                        fontWeight: FontWeight.w600,
                                      ),
                                    ),
                                    Text(
                                      strings.allowedTimeWindowToggleHint,
                                      style: const TextStyle(
                                        color: Color(0xFF94A3B8),
                                        fontSize: 10.5,
                                      ),
                                    ),
                                  ],
                                ),
                              ),
                              Switch(
                                key: const ValueKey('switch_category_time_window'),
                                materialTapTargetSize: MaterialTapTargetSize.shrinkWrap,
                                value: _timeWindowEnabled,
                                activeThumbColor: Colors.white,
                                activeTrackColor: const Color(0xFF0EA5E9),
                                onChanged: (val) {
                                  setState(() {
                                    _timeWindowEnabled = val;
                                    if (!val) _timeWindowError = null;
                                  });
                                },
                              ),
                            ],
                          ),
                          if (_timeWindowEnabled) ...[
                            const SizedBox(height: 6),
                            Row(
                              children: [
                                Expanded(
                                  child: _buildWindowTimeTile(
                                    key: const ValueKey('btn_category_start_time'),
                                    title: strings.allowedTimeStart,
                                    time: _formatWindowTime(
                                      _allowedStartHour,
                                      _allowedStartMinute,
                                      strings,
                                    ),
                                    icon: Icons.wb_sunny_outlined,
                                    color: const Color(0xFF38BDF8),
                                    onTap: () => _pickWindowTime(isStart: true),
                                  ),
                                ),
                                const SizedBox(width: 10),
                                Expanded(
                                  child: _buildWindowTimeTile(
                                    key: const ValueKey('btn_category_end_time'),
                                    title: strings.allowedTimeEnd,
                                    time: _formatWindowTime(
                                      _allowedEndHour,
                                      _allowedEndMinute,
                                      strings,
                                    ),
                                    icon: Icons.nights_stay_outlined,
                                    color: const Color(0xFF8B5CF6),
                                    onTap: () => _pickWindowTime(isStart: false),
                                  ),
                                ),
                              ],
                            ),
                            if (_timeWindowError != null) ...[
                              const SizedBox(height: 6),
                              Text(
                                _timeWindowError!,
                                key: const ValueKey('error_category_time_window'),
                                style: const TextStyle(
                                  color: Color(0xFFEF4444),
                                  fontSize: 11,
                                  fontWeight: FontWeight.w500,
                                ),
                              ),
                            ],
                            const SizedBox(height: 4),
                          ],
                        ],
                      ),
                    ),

                    const SizedBox(height: 8),

                    // Select Apps Header
                    Row(
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        Expanded(
                          child: Text(
                            strings.selectAppsForCategory,
                            style: const TextStyle(
                              color: Colors.white,
                              fontSize: 14,
                              fontWeight: FontWeight.w600,
                            ),
                          ),
                        ),
                        const SizedBox(width: 8),
                        Text(
                          strings.selectedAppsCount(_selectedPackages.length),
                          style: const TextStyle(
                            color: Color(0xFF94A3B8),
                            fontSize: 12,
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 6),

                    // Filter apps TextField
                    TextField(
                      controller: _searchCtrl,
                      style: const TextStyle(color: Colors.white),
                      decoration: InputDecoration(
                        isDense: true,
                        hintText: strings.searchApps,
                        hintStyle: const TextStyle(color: Color(0xFF94A3B8)),
                        prefixIcon: const Icon(Icons.search, color: Color(0xFF94A3B8), size: 18),
                        filled: true,
                        fillColor: const Color(0xFF0F172A),
                        contentPadding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
                        border: OutlineInputBorder(
                          borderRadius: BorderRadius.circular(10),
                          borderSide: const BorderSide(color: Color(0xFF334155)),
                        ),
                        enabledBorder: OutlineInputBorder(
                          borderRadius: BorderRadius.circular(10),
                          borderSide: const BorderSide(color: Color(0xFF334155)),
                        ),
                        focusedBorder: const OutlineInputBorder(
                          borderRadius: BorderRadius.all(Radius.circular(10)),
                          borderSide: BorderSide(color: Color(0xFF8B5CF6)),
                        ),
                      ),
                      onChanged: (_) => setState(() {}),
                    ),
                    const SizedBox(height: 8),

                    // Apps checklist with optional per-app max cap
                    ListView.separated(
                      shrinkWrap: true,
                      physics: const NeverScrollableScrollPhysics(),
                      itemCount: filtered.length,
                separatorBuilder: (context, index) => const Divider(
                  color: Color(0xFF334155),
                  height: 1,
                ),
                itemBuilder: (context, index) {
                  final app = filtered[index];
                  final isChecked = _selectedPackages.contains(app.packageName);
                  final currentCap = _perAppLimits[app.packageName];
                  final capValues = <int>{
                    ..._perAppCapOptions,
                    if (currentCap != null && currentCap > 0) currentCap,
                  }.toList()
                    ..sort();

                  return Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      CheckboxListTile(
                        key: ValueKey('cat_app_check_${app.packageName}'),
                        value: isChecked,
                        activeColor: const Color(0xFF8B5CF6),
                        checkColor: Colors.white,
                        contentPadding: EdgeInsets.zero,
                        title: Text(
                          app.appName,
                          style: const TextStyle(
                            color: Colors.white,
                            fontSize: 14,
                          ),
                        ),
                        subtitle: Text(
                          app.packageName,
                          style: const TextStyle(
                            color: Color(0xFF94A3B8),
                            fontSize: 11,
                          ),
                        ),
                        onChanged: (val) {
                          setState(() {
                            if (val == true) {
                              _selectedPackages.add(app.packageName);
                            } else {
                              _selectedPackages.remove(app.packageName);
                              _perAppLimits.remove(app.packageName);
                            }
                          });
                        },
                      ),
                      if (isChecked)
                        Padding(
                          padding: const EdgeInsets.only(bottom: 10, left: 4),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Row(
                                children: [
                                  const Icon(
                                    Icons.timer_outlined,
                                    size: 14,
                                    color: Color(0xFF818CF8),
                                  ),
                                  const SizedBox(width: 6),
                                  Expanded(
                                    child: Text(
                                      '${strings.perAppCapLabel}:',
                                      overflow: TextOverflow.ellipsis,
                                      style: const TextStyle(
                                        color: Color(0xFF94A3B8),
                                        fontSize: 12,
                                      ),
                                    ),
                                  ),
                                  const SizedBox(width: 8),
                                  Container(
                                    padding: const EdgeInsets.symmetric(horizontal: 10),
                                    decoration: BoxDecoration(
                                      color: const Color(0xFF0F172A),
                                      borderRadius: BorderRadius.circular(8),
                                      border: Border.all(
                                        color: currentCap != null && currentCap > 0
                                            ? const Color(0xFF6366F1)
                                            : const Color(0xFF334155),
                                      ),
                                    ),
                                    child: DropdownButtonHideUnderline(
                                      child: DropdownButton<int?>(
                                        key: ValueKey('dropdown_per_app_cap_${app.packageName}'),
                                        value: (currentCap != null && currentCap > 0)
                                            ? currentCap
                                            : null,
                                        dropdownColor: const Color(0xFF1E293B),
                                        isDense: true,
                                        icon: const Icon(
                                          Icons.arrow_drop_down,
                                          color: Color(0xFF94A3B8),
                                          size: 18,
                                        ),
                                        style: TextStyle(
                                          color: currentCap != null && currentCap > 0
                                              ? const Color(0xFFC7D2FE)
                                              : const Color(0xFF94A3B8),
                                          fontSize: 12,
                                          fontWeight: FontWeight.w600,
                                        ),
                                        items: [
                                          DropdownMenuItem<int?>(
                                            value: null,
                                            child: Text(strings.noPerAppCap),
                                          ),
                                          ...capValues.map(
                                            (mins) => DropdownMenuItem<int?>(
                                              value: mins,
                                              child: Text(strings.perAppMaxMinutes(mins)),
                                            ),
                                          ),
                                          DropdownMenuItem<int?>(
                                            value: _customCapSentinel,
                                            child: Text(strings.customOption),
                                          ),
                                        ],
                                        onChanged: (val) {
                                          if (val == _customCapSentinel) {
                                            _promptCustomPerAppCap(
                                              app.packageName,
                                              app.appName,
                                            );
                                            return;
                                          }
                                          setState(() {
                                            if (val == null || val <= 0) {
                                              _perAppLimits.remove(app.packageName);
                                            } else {
                                              _perAppLimits[app.packageName] = val;
                                            }
                                          });
                                        },
                                      ),
                                    ),
                                  ),
                                ],
                              ),
                              if (currentCap != null && currentCap > _limitMinutes)
                                Padding(
                                  padding: const EdgeInsets.only(top: 4),
                                  child: Text(
                                    strings.perAppCapExceedsPoolWarning(
                                      currentCap,
                                      _limitMinutes,
                                    ),
                                    style: const TextStyle(
                                      color: Color(0xFFF59E0B),
                                      fontSize: 11,
                                    ),
                                  ),
                                ),
                            ],
                          ),
                        ),
                    ],
                  );
                },
              ),
                  ],
                ),
              ),
            ),

            const SizedBox(height: 12),

            // Save and Cancel buttons
            Row(
              children: [
                Expanded(
                  child: OutlinedButton(
                    style: OutlinedButton.styleFrom(
                      foregroundColor: const Color(0xFF94A3B8),
                      side: const BorderSide(color: Color(0xFF334155)),
                      padding: const EdgeInsets.symmetric(vertical: 14),
                      shape: RoundedRectangleBorder(
                        borderRadius: BorderRadius.circular(12),
                      ),
                    ),
                    onPressed: () => Navigator.of(context).pop(),
                    child: Text(context.strings.cancel),
                  ),
                ),
                const SizedBox(width: 12),
                Expanded(
                  child: ElevatedButton(
                    key: const ValueKey('btn_save_category'),
                    style: ElevatedButton.styleFrom(
                      backgroundColor: const Color(0xFF8B5CF6),
                      foregroundColor: Colors.white,
                      padding: const EdgeInsets.symmetric(vertical: 14),
                      shape: RoundedRectangleBorder(
                        borderRadius: BorderRadius.circular(12),
                      ),
                    ),
                    onPressed: _submit,
                    child: Text(
                      context.strings.save,
                      style: const TextStyle(fontWeight: FontWeight.bold),
                    ),
                  ),
                ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}

class _CustomPerAppCapDialog extends StatefulWidget {
  final String appName;
  final int initialValue;

  const _CustomPerAppCapDialog({
    required this.appName,
    required this.initialValue,
  });

  @override
  State<_CustomPerAppCapDialog> createState() => _CustomPerAppCapDialogState();
}

class _CustomPerAppCapDialogState extends State<_CustomPerAppCapDialog> {
  final _formKey = GlobalKey<FormState>();
  late final TextEditingController _ctrl;

  @override
  void initState() {
    super.initState();
    _ctrl = TextEditingController(text: '${widget.initialValue}');
  }

  @override
  void dispose() {
    _ctrl.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final strings = context.strings;
    return AlertDialog(
      backgroundColor: const Color(0xFF1E293B),
      title: Text(
        widget.appName,
        style: const TextStyle(color: Colors.white, fontWeight: FontWeight.bold),
      ),
      content: Form(
        key: _formKey,
        child: TextFormField(
          key: const ValueKey('input_custom_per_app_cap'),
          controller: _ctrl,
          keyboardType: TextInputType.number,
          autofocus: true,
          style: const TextStyle(color: Colors.white),
          decoration: InputDecoration(
            labelText: strings.customPerAppCapLabel,
            labelStyle: const TextStyle(color: Color(0xFF94A3B8)),
            filled: true,
            fillColor: const Color(0xFF0F172A),
            border: OutlineInputBorder(
              borderRadius: BorderRadius.circular(10),
              borderSide: const BorderSide(color: Color(0xFF334155)),
            ),
          ),
          validator: (val) {
            final parsed = int.tryParse((val ?? '').trim());
            if (parsed == null || parsed < 1 || parsed > 1440) {
              return strings.enterMinutesRangeValidator;
            }
            return null;
          },
        ),
      ),
      actions: [
        TextButton(
          onPressed: () => Navigator.of(context).pop(),
          child: Text(strings.cancel, style: const TextStyle(color: Color(0xFF94A3B8))),
        ),
        ElevatedButton(
          key: const ValueKey('btn_confirm_custom_per_app_cap'),
          style: ElevatedButton.styleFrom(
            backgroundColor: const Color(0xFF8B5CF6),
            foregroundColor: Colors.white,
          ),
          onPressed: () {
            if (_formKey.currentState!.validate()) {
              Navigator.of(context).pop(int.parse(_ctrl.text.trim()));
            }
          },
          child: Text(strings.confirm),
        ),
      ],
    );
  }
}
