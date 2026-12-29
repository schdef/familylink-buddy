import 'dart:ui';
import 'package:flutter/foundation.dart';
import 'package:flutter/widgets.dart';
import 'package:shared_preferences/shared_preferences.dart';

/// Extension on [BuildContext] for simple access to [AppStrings].
extension LocalizationExtension on BuildContext {
  AppStrings get strings => AppStrings.of(this);
}

/// Abstract base class defining all user-facing strings in the parent app.
abstract class AppStrings {
  const AppStrings();

  static Locale? _manualLocale;
  static Locale? get manualLocale => _manualLocale;
  static set manualLocale(Locale? locale) {
    _manualLocale = locale;
    notifyLocaleChanged();
  }

  static final List<VoidCallback> _listeners = [];
  static void addListener(VoidCallback listener) => _listeners.add(listener);
  static void removeListener(VoidCallback listener) => _listeners.remove(listener);

  static void notifyLocaleChanged() {
    for (final listener in List<VoidCallback>.of(_listeners)) {
      listener();
    }
  }

  static const String _prefKey = 'app_language_override';

  /// Loads any previously saved language preference from SharedPreferences.
  static Future<void> loadSavedLocale() async {
    try {
      final prefs = await SharedPreferences.getInstance();
      final code = prefs.getString(_prefKey);
      if (code != null && code.isNotEmpty) {
        _manualLocale = Locale(code);
        notifyLocaleChanged();
      }
    } catch (_) {}
  }

  /// Sets a manual language preference and persists it.
  /// Pass null to revert to system default.
  static Future<void> setSavedLocale(String? languageCode) async {
    try {
      final prefs = await SharedPreferences.getInstance();
      if (languageCode == null || languageCode.isEmpty) {
        await prefs.remove(_prefKey);
        _manualLocale = null;
      } else {
        await prefs.setString(_prefKey, languageCode);
        _manualLocale = Locale(languageCode);
      }
      notifyLocaleChanged();
    } catch (_) {}
  }

  /// Returns the appropriate [AppStrings] instance based on context, manual setting, or system locale.
  static AppStrings of(BuildContext? context) {
    if (_manualLocale != null) {
      return getStrings(_manualLocale!.languageCode);
    }
    if (context != null) {
      final locale = Localizations.maybeLocaleOf(context);
      if (locale != null) {
        return getStrings(locale.languageCode);
      }
    }
    return current;
  }

  static Locale get _systemLocale {
    try {
      return WidgetsBinding.instance.platformDispatcher.locale;
    } catch (_) {
      return PlatformDispatcher.instance.locale;
    }
  }

  /// Returns the currently active Locale (manual override or system locale, defaulting to German if not English).
  static Locale get currentLocale {
    if (_manualLocale != null) return _manualLocale!;
    final systemLang = _systemLocale.languageCode;
    return systemLang.toLowerCase().startsWith('en')
        ? const Locale('en')
        : const Locale('de');
  }

  /// Returns current strings based on manual override or system locale (defaults to German if not English).
  static AppStrings get current {
    if (_manualLocale != null) {
      return getStrings(_manualLocale!.languageCode);
    }
    final systemLang = _systemLocale.languageCode;
    return getStrings(systemLang);
  }

  /// Resolves [AppStrings] by language code (defaults to German if not English).
  static AppStrings getStrings(String languageCode) {
    if (languageCode.toLowerCase().startsWith('en')) {
      return const AppStringsEn();
    }
    return const AppStringsDe();
  }

  String get languageCode;

  // ===========================================================================
  // 1. GENERAL / COMMON
  // ===========================================================================
  String get appName;
  String get appEdition;
  String appVersion(String version);
  String get appArchitecture;
  String get appCloudNotice;
  String get language;
  String get systemDefault;
  String get english;
  String get german;
  String get cancel;
  String get delete;
  String get confirm;
  String get save;
  String get close;
  String get refresh;
  String get settings;
  String get lanLocal;
  String get lanDirect;
  String get cloudSync;
  String get connected;
  String get online;
  String get offline;
  String get checking;
  String get errorPrefix;
  String get unknown;

  // ===========================================================================
  // 2. DEVICE LIST SCREEN
  // ===========================================================================
  String get myChildren;
  String get refreshTooltip;
  String get settingsTooltip;
  String get unpairDeviceTitle;
  String unpairDeviceConfirm(String name);
  String get unpair;
  String deviceUnpaired(String name);
  String get appSettingsTitle;
  String get noChildrenPaired;
  String get noChildrenPairedDesc;
  String get pairDevice;
  String get localLan;
  String get timeBankButton;
  String get commsButton;
  String get unpairTooltip;
  String get addChild;
  String get searchingWifi;
  String get reconnectDevice;
  String reconnectedAtIp(String ip);
  String get deviceNotFoundWifi;

  // ===========================================================================
  // 3. PAIRING SCREEN
  // ===========================================================================
  String get pairDeviceTitle;
  String get scanQrCodeTitle;
  String get pairChildLocally;
  String get pairChildLocallyDesc;
  String get invalidQrCode;
  String connectionFailed(String ip, int port);
  String connectionFailedHint(String ip, int port);
  String deviceNotFoundOnLan(String code);
  String get successfullyPaired;
  String get fillAllFields;
  String pairingFailed(dynamic error);
  String get enterCodeOrIp;
  String get deviceNameLabel;
  String get defaultChildName;
  String get methodA;
  String get codeOrIpHint;
  String get connect;
  String get methodB;
  String get cameraUnavailableTitle;
  String get cameraUnavailableDesc;
  String get enterManually;
  String get webManualPairingHint;
  String get localEmulatorPairing;

  // ===========================================================================
  // 4. VOLUME CONTROL SCREEN & P2P UPDATE
  // ===========================================================================
  String get volumeControlTitle;
  String get statusUpdated;
  String get updateErrorNoResponse;
  String get audioPlayingSpotify;
  String get activeMediaPlayback;
  String get stopPlayback;
  String get playbackStopped;
  String get errorStoppingPlayback;
  String get quickAccess;
  String get quickActionAppLimits;
  String get quickActionBedtime;
  String get quickActionScreenshot;
  String get quickActionUpdate;
  String get quickActionCalls;
  String get quickActionChats;
  String get quickActionAlarmClock;
  String get mediaVolume;
  String get ringtoneVolume;
  String get alarmVolume;
  String get muteAll;
  String get maxVolume;
  String get dashboardTabFocus;
  String get dashboardTabOverview;
  String get otherVolumesSection;
  String get sectionCommunication;
  String get sectionTimeAndRules;
  String get sectionAudioAndSystem;
  String alarmStatusActive(String time);
  String get alarmStatusOff;
  String get alarmStatusUnknown;
  String sharedPoolRemainingBadge(String category, int minutes);
  String sharedPoolRemainingMinutesOnly(int minutes);
  String sharedPoolLimitReached(String category);
  String get backgroundNotificationsTitle;
  String get backgroundNotificationsSubtitle;
  String get takeScreenshotNow;
  String get headerChatTooltip;
  String get audioControlsShortcut;
  String get lastSeenNever;
  String get lastSeenJustNow;
  String lastSeenSecondsAgo(int s);
  String lastSeenMinutesAgo(int m);
  String lastSeenHoursAgo(int h);
  String lastSeenDaysAgo(int d);
  String get p2pUpdateTitle;
  String get p2pUpdateDesc;
  String get childIpLabel;
  String get childIpHint;
  String get apkFileLabel;
  String get apkFileHint;
  String get selectApkTooltip;
  String get selectingFile;
  String get selectApkButton;
  String get unknownSize;
  String apkSelected(String name, String size);
  String filePickError(dynamic error);
  String get enterChildIp;
  String get preparingTransfer;
  String get noValidApk;
  String sendingApkWifi(String ip);
  String wifiTransferProgress(int percent);
  String get updateSuccess;
  String get transferring;
  String get transferUpdate;
  String get updatesTitle;
  String get checkForUpdates;
  String updateAvailable(String version);
  String get upToDate;
  String get downloadAndInstall;
  String downloadingUpdate(int percent);
  String get updateParentApp;
  String get updateChildApp;
  String get updateError;
  String get checkingForUpdates;
  String get releaseNotes;
  String currentVersionLabel(String version);
  String latestVersionLabel(String version);
  String get pushedToChildSuccess;
  String get parentAppUpdated;
  String get installPermissionRequired;
  String get installFailed;
  String get webManualDownloadNotice;
  String get downloadFailed;
  String get p2pTransferFailed;
  String get triggerTabletDownload;
  String get tabletDownloadTriggered;

  // ===========================================================================
  // 5. SCREENSHOT SCREEN
  // ===========================================================================
  String get liveScreenTitle;
  String screenshotNotReceived(String error);
  String cameraPhotoNotReceived(String error);
  String get screenshotDeleted;
  String errorDeletingScreenshot(String? error);
  String get screenshotNotDeleted;
  String get invalidImageFormat;
  String get imageLoadError;
  String get closeAppTitle;
  String closeAppConfirm(String app);
  String get closeAppButton;
  String appClosed(String app);
  String get appCloseFailed;
  String get lockTabletTitle;
  String get lockTabletConfirm;
  String get lockNow;
  String get tabletLocked;
  String get tabletLockFailed;
  String get deleteScreenshotTitle;
  String deleteScreenshotConfirm(String dt);
  String get deleteAllScreenshotsTitle;
  String deleteAllScreenshotsConfirm(int count);
  String get deleteAll;
  String get allScreenshotsDeleted;
  String errorDeletingAllScreenshots(String? error);
  String get cameraLabel;
  String get frontCamera;
  String get backCamera;
  String get frontCameraShort;
  String get backCameraShort;
  String get flashOff;
  String get screenshotSuccess;
  String get cameraSuccess;
  String get running;
  String get captureScreenshot;
  String get takeCameraPhoto;
  String get locking;
  String get lockScreen;
  String get firestorePermissionDenied;
  String get securityRulesUpdateRequired;
  String get firestorePermissionHelp;
  String get localFirstDiagnosisTitle;
  String get localFirstDiagnosisHelp;
  String get localFirstDiagnosisSteps;
  String get accessibilityServiceRequired;
  String get screenshotTimeoutError;
  String get cameraTimeoutError;
  String get noScreenshotYet;
  String get noScreenshotDesc;
  String get cameraBackLabel;
  String get cameraFrontLabel;
  String get screenLabel;
  String get zoom;
  String activeApp(String app);
  String get closingApp;
  String get closeAppImmediate;
  String get lockingTablet;
  String get lockTablet;
  String historyCount(int count);
  String get deletingAll;
  String get newBadge;

  // ===========================================================================
  // 6. APP LIMITS SCREEN
  // ===========================================================================
  String get appLimitsTitle;
  String appBlockedInstant(String name);
  String appUnblocked(String name);
  String get blacklistSyncFailed;
  String bonusAdded(int min, String category);
  String get bonusSyncFailed;
  String categorySaved(String name);
  String get categorySaveFailed;
  String get deleteCategoryTitle;
  String deleteCategoryConfirm(String name);
  String categoryDeleted(String name);
  String get categoryDeleteFailed;
  String tabBlacklist(int count);
  String tabCategories(int count);
  String get blacklistBanner;
  String blockedApps(int count);
  String get blockApp;
  String get noAppsBlocked;
  String get noAppsBlockedDesc;
  String get addAppToBlacklist;
  String get statusBlocked;
  String get unblock;
  String timeCategoriesHeader(int count);
  String get newCategory;
  String get noCategoriesYet;
  String get noCategoriesDesc;
  String get createFirstCategory;
  String get dailyLimit;
  String get bonusToday;
  String get assignedApps;
  String get noAppsInGroup;
  String get add15MinBonus;
  String get add30MinBonus;
  String get reduce15Min;
  String timeAdjusted(int min, String category);
  String get sharedDailyPool;
  String get sharedPoolHint;
  String get perAppCapLabel;
  String get noPerAppCap;
  String perAppMaxMinutes(int min);
  String perAppUsageCap(int used, int cap);
  String perAppUsageOnly(int used);
  String get limitReached;
  String minutesRemaining(int min);
  String usedOfAllowedToday(int used, int allowed);
  String moreAppsCount(int count);
  String selectedAppsCount(int count);
  String get categoriesBannerText;
  String bonusPositiveBadge(int min);
  String bonusNegativeBadge(int min);
  String get editCategory;
  String get newTimeCategory;
  String get categoryNameLabel;
  String get categoryNameValidator;
  String get dailyLimitMinutesLabel;
  String get validNumberValidator;
  String get selectAppsForCategory;
  String get noInstalledAppsFound;
  String get searchApps;
  String get saveCategoryButton;
  String appUnblockConfirm(String name);
  String get tabAppHistory;
  String get appHistoryTitle;
  String get appHistorySubtitle;
  String get noAppHistory;
  String get availableApps;
  String get availableAppsDesc;
  String get searchAvailableApps;
  String get switchKid;
  String get addKid;
  String globalTimeBankDeltaBanner(int deltaMin);
  String globalTimeBankBadge(int deltaMin);
  String get customPoolLimitLabel;
  String get customPerAppCapLabel;
  String get customOption;
  String get enterMinutesRangeValidator;
  String perAppCapExceedsPoolWarning(int cap, int pool);
  String get showAllApps;
  String get showFewerApps;
  String formatMinutes(int minutes);
  String minuteChipLabel(int minutes);
  String get allowedTimeWindowLabel;
  String get allowedTimeWindowToggleHint;
  String get allowedTimeStart;
  String get allowedTimeEnd;
  String get allowedTimeWindowInvalidEqual;
  String get outsideAllowedWindowBadge;
  String allowedWindowBadge(String window);
  String get scheduleModeLabel;
  String get scheduleModeEveryDay;
  String get scheduleModeWeekdayWeekend;
  String get scheduleModeCustom;
  String get weekdaysRangeLabel;
  String get weekendRangeLabel;
  String get enterMinutesRangeZeroValidator;
  String get blockedDayZeroHint;
  String get dayOffBadge;
  String get blockedTodayBadge;
  String categoryScheduleWeekdayWeekendSummary(
    int weekdayMinutes,
    int weekendMinutes,
  );
  String dayFullName(int isoWeekday);

  String dayShortName(int isoWeekday) {
    switch (isoWeekday) {
      case 1:
        return dayMo;
      case 2:
        return dayDi;
      case 3:
        return dayMi;
      case 4:
        return dayDo;
      case 5:
        return dayFr;
      case 6:
        return daySa;
      case 7:
        return daySo;
      default:
        return '$isoWeekday';
    }
  }

  String categoryScheduleCustomDayChip(int isoWeekday, int minutes) {
    final short = dayShortName(isoWeekday);
    if (minutes <= 0) return '$short $dayOffBadge';
    return '$short ${minutes}m';
  }

  // ===========================================================================
  // 7. BEDTIME SCHEDULE SCREEN
  // ===========================================================================
  String get bedtimeTitle;
  String get scheduleSaved;
  String get scheduleSaveFailed;
  String get wifiBlockedInstant;
  String get wifiUnblockedInstant;
  String get wifiToggleFailed;
  String get setBedtime;
  String get setWakeupTime;
  String get apply;
  String get wifiBlockedStatus;
  String get wifiActiveStatus;
  String get wifiBlockedDesc;
  String get wifiActiveDesc;
  String get turnWifiOnNow;
  String get turnWifiOffNow;
  String get autoControlBedtime;
  String get autoControlBedtimeDesc;
  String get scheduleTimes;
  String get bedtimeOff;
  String get wakeupOn;
  String get activeWeekdays;
  String get schoolDaysPreset;
  String get everyDayPreset;
  String get dayMo;
  String get dayDi;
  String get dayMi;
  String get dayDo;
  String get dayFr;
  String get daySa;
  String get daySo;
  String get daysSummaryNoDays;
  String get daysSummaryEveryDay;
  String get daysSummarySchoolDays;
  String get daysSummaryMonToFri;
  String get daysSummaryWeekend;
  String get timeUnit;

  /// Helper to format a summary of active weekdays in the current language
  String formatDaysSummary(List<int> activeDays) {
    if (activeDays.isEmpty) return daysSummaryNoDays;
    if (activeDays.length == 7) return daysSummaryEveryDay;
    final sorted = List<int>.from(activeDays)..sort();
    if (listEquals(sorted, [1, 2, 3, 4, 5])) return schoolDaysPreset;
    if (listEquals(sorted, [1, 2, 3, 4, 7])) {
      return languageCode == 'de' ? 'Schultage (So–Do)' : 'School days (Sun–Thu)';
    }
    if (listEquals(sorted, [6, 7])) {
      return languageCode == 'de' ? 'Wochenende (Sa–So)' : 'Weekend (Sat–Sun)';
    }
    if (listEquals(sorted, [5, 6])) {
      return daysSummaryWeekend;
    }

    final dayNames = {
      1: dayMo,
      2: dayDi,
      3: dayMi,
      4: dayDo,
      5: dayFr,
      6: daySa,
      7: daySo,
    };
    return sorted.map((d) => dayNames[d] ?? '$d').join(', ');
  }

  // ===========================================================================
  // 8. TIME BANK SCREENS
  // ===========================================================================
  String get timeBankTitle;
  String get awardCoinsTitle;
  String get quickSelect;
  String get reasonLabel;
  String get enterReasonValidator;
  String get selectIcon;
  String get awardButton;
  String coinsAwarded(int count);
  String get activated;
  String get deactivated;
  String get visibleForChild;
  String get hiddenForChild;
  String get timeCoins;
  String get awardCoins;
  String get addTimeBonus;
  String get reduceTime;
  String get reduceTimeTitle;
  String get applyDeductionButton;
  String timeReduced(int count);
  String get timeBankSyncFailed;
  String get todayImpactTitle;
  String todayImpactPositive(int min);
  String todayImpactNegative(int min);
  String get todayImpactNeutral;
  String get targetCategoryLabel;
  String get allOverallTimeOption;
  String get reduceReasonLabel;
  String get tasksAndRewards;
  String get pendingClaims;
  String costCoins(int cost);
  String get doneButton;
  String rewardFulfilled(String title);
  String get todayActivity;
  String get historyButton;
  String get noTransactionsToday;
  String get timeBankSettingsTitle;
  String get timeBankSettingsInfo;
  String get enableTimeBank;
  String get enableTimeBankDesc;
  String get visibleToChildTitle;
  String get visibleToChildDesc;
  String get activityHistoryTitle;
  String get todayFilter;
  String get weekFilter;
  String get monthFilter;
  String get earned;
  String get spent;
  String get noActivitiesPeriod;
  String get tasksAndRewardsTitle;
  String get createTaskTitle;
  String get taskTitleLabel;
  String get enterTitleValidator;
  String get rewardCoinsLabel;
  String get withTimerMinutes;
  String get durationMinutesLabel;
  String get enterMinutesValidator;
  String get addButton;
  String get createRewardTitle;
  String get rewardTitleLabel;
  String get costCoinsLabel;
  String get tasksTab;
  String get rewardsTab;
  String get noTasksYet;
  String get addTaskButton;
  String timerTaskSubtitle(int dur, int rew);
  String instantTaskSubtitle(int rew);
  String get noRewardsYet;
  String get addRewardButton;
  String get customMinutesLabel;
  String get quickReasonsLabel;
  List<String> get bonusReasonPresets;
  List<String> get deductReasonPresets;
  String get timeBankExtensionHint;
  String targetCategoryTag(String name);
  String get overallTimeTag;
  String get coinActivationBadge;
  String get manualAwardBadge;
  String get manualDeductBadge;

  // ===========================================================================
  // 9. COMMS SCREEN
  // ===========================================================================
  String get walkieTalkieTitle;
  String get missedCallTitle;
  String get channelSimulatedActive;
  String get channelReady;
  String get holdToTalk;
  String get talking;
  String get audioStreaming;
  String get walkieTalkieRules;
  String get autoPlayVoiceTitle;
  String get autoPlayVoiceSubtitle;
  String get childCanInitiateTitle;
  String get childCanInitiateSubtitle;
  String get devicesTitle;
  String get quickActionWalkieTalkie;
  String get chatInputHint;
  String get recordingLabel;
  String get tapMicToRecord;
  String get deleteMessageTitle;
  String get deleteMessageConfirm;
  String get messageDeleted;
  String get voiceMessageLabel;
  String get noFamilyMessagesTitle;
  String get noFamilyMessagesSubtitle;
  String get micPermissionRequired;
  String get recordingTooShort;
  String get sendFailed;
  String get deleteFailed;
  String get editMessage;
  String get editMessageHint;
  String get editedLabel;
  String get reactToMessage;
  String get editFailed;
  String get reactFailed;
  String unreadMessagesBadge(int count);
  String newChatMessageFrom(String name);
  String get newVoiceMessageNotification;
  String get chatReceiptSent;
  String get chatReceiptDelivered;
  String get chatReceiptRead;

  // ===========================================================================
  // 10. CALL HISTORY & CHAT MESSAGES
  // ===========================================================================
  String get callHistoryTitle;
  String get chatMessagesTitle;
  String get allCalls;
  String get incomingCalls;
  String get outgoingCalls;
  String get missedCalls;
  String get allApps;
  String get appWhatsApp;
  String get appSms;
  String get appTelegram;
  String get appSignal;
  String get syncNow;
  String get syncing;
  String get syncSuccess;
  String get syncFailed;
  String get noCallsFound;
  String get noChatsFound;
  String get searchCallsPlaceholder;
  String get searchChatsPlaceholder;
  String callDurationFormat(int seconds);
  String get incomingLabel;
  String get outgoingLabel;
  String get missedLabel;
  String get rejectedLabel;
  String get offlineNotice;
  String lastSyncedLabel(String time);
  String get neverSynced;
  String get conversationsTitle;
  String chatDetailTitle(String name);
  String get noMessagesInChat;
  String get today;
  String get yesterday;

  // ===========================================================================
  // 11. KID ALARM CLOCK
  // ===========================================================================
  String get alarmClockTitle;
  String get alarmSaved;
  String get alarmSaveFailed;
  String get alarmEnabledStatus;
  String get alarmDisabledStatus;
  String get alarmRingingStatus;
  String get alarmEnabledDesc;
  String get alarmDisabledDesc;
  String get alarmRingingDesc;
  String get stopAlarmNow;
  String get alarmStopped;
  String get alarmStopFailed;
  String get enableAlarmClock;
  String get enableAlarmClockDesc;
  String get alarmTimeSection;
  String get tapToChangeTime;
  String get setAlarmTime;
  String get alarmRepeatSection;
  String get alarmOnce;
  String get alarmLabelSection;
  String get alarmLabelHint;
  String get alarmVibrate;
  String get alarmVibrateDesc;
  String get alarmSnoozeSection;
  String snoozeMinutesLabel(int minutes);
  String nextAlarmAt(String time);
  String get alarmPermissionWarningTitle;
  String get alarmExactPermissionMissingDesc;
  String get alarmFullScreenPermissionMissingDesc;

  // ===========================================================================
  // 12. ADDITIONAL LOCALIZED DEFAULTS & DIAGNOSTIC MESSAGES
  // ===========================================================================
  String get defaultChildDeviceName;
  String get childEmulatorName;
  String get defaultCategoryGames;
  String get defaultCategoryVideos;
  String get defaultCategoryLearning;
  String chatOutgoingPreview(String text);
  String chatMessagesCount(int count);
  String callLogsHttpFailed(int statusCode);
  String chatLogsHttpFailed(int statusCode);
  String get screenshotPermissionDeniedError;
  String get shortMinuteUnit;
  String get p2pUpdateWebUnsupported;
  String get apkFileNotFound;
  String get apkFileEmpty;
  String apkUploadFailed(int statusCode, String body);
  String get webApkInstallUnsupported;
  String get downloadedFileNotFound;
  String get nativeInstallerFailed;
  String downloadUpdateHttpFailed(int statusCode);
  String get allDownloadCandidatesFailed;
  String get p2pApkOnlyAndroidDesktop;

  // ===========================================================================
  // 13. SETTINGS BACKUP & PROTECTION HEALTH CHECK
  // ===========================================================================
  String get backupSettingsTitle;
  String get backupSettingsButton;
  String get quickActionBackup;
  String get backupStatusTitle;
  String backupLastRunLabel(String dateTime);
  String get backupNeverRun;
  String backupLastFileLabel(String fileName);
  String backupFolderLocationLabel(String folder);
  String get backupDefaultFolderName;
  String get backupAutoDailyTitle;
  String get backupAutoDailySubtitle;
  String get backupFolderSectionTitle;
  String get backupPickFolderButton;
  String get backupResetFolderButton;
  String backupFolderUpdated(String folder);
  String get backupFolderReset;
  String get backupNowButton;
  String get backupExportButton;
  String get backupRestoreButton;
  String get backupInProgress;
  String backupSuccessToast(String fileName);
  String backupFailedToast(String error);
  String get backupExportSuccess;
  String get backupExportCancelled;
  String backupExportFailed(String error);
  String get backupRestoreDialogTitle;
  String get backupRestoreDialogDesc;
  String backupPreviewFile(String fileName);
  String backupPreviewCreatedAt(String dateTime);
  String backupPreviewAppVersion(String version);
  String backupPreviewDevices(int count);
  String backupPreviewCategories(int count);
  String get backupRestoreConfirmButton;
  String backupRestoreSuccess(int devices, int synced);
  String get backupRestoreInvalidFile;
  String backupRestoreFailed(String error);
  String get backupOsAutoBackupTitle;
  String get backupOsAutoBackupDesc;
  String get backupWebFallbackHint;
  String backupLastErrorLabel(String error);

  String get protectionHealthTitle;
  String get quickActionProtectionHealth;
  String get healthStatusHealthy;
  String get healthStatusWarning;
  String get healthStatusCritical;
  String healthIssuesSummary(int count);
  String healthCriticalBadge(int count);
  String healthWarningBadge(int count);
  String get healthAllGoodSubtitle;
  String healthBannerCriticalTitle(int count);
  String healthBannerWarningTitle(int count);
  String get healthBannerTapToInspect;
  String get healthSectionCritical;
  String get healthSectionFeatures;
  String get healthStatusOkBadge;
  String get healthStatusMissingBadge;
  String get healthStatusCriticalBadge;
  String get healthStatusZombieBadge;
  String get healthLoadFailed;
  String healthMetaSummary(int sdkInt, String version);
  String get healthCheckAccessibilityTitle;
  String get healthCheckAccessibilityZombieHint;
  String get healthCheckAccessibilityOffHint;
  String get healthCheckUsageAccessTitle;
  String get healthCheckUsageAccessHint;
  String get healthCheckBatteryOptTitle;
  String get healthCheckBatteryOptHint;
  String get healthCheckBgServiceTitle;
  String get healthCheckBgServiceHint;
  String get healthCheckOverlayTitle;
  String get healthCheckOverlayHint;
  String get healthCheckExactAlarmsTitle;
  String get healthCheckExactAlarmsHint;
  String get healthCheckFullScreenIntentTitle;
  String get healthCheckFullScreenIntentHint;
  String get healthCheckNotificationsTitle;
  String get healthCheckNotificationsHint;
  String get healthCheckChatListenerTitle;
  String get healthCheckChatListenerHint;
  String get healthCheckDndTitle;
  String get healthCheckDndHint;
  String get healthCheckCameraTitle;
  String get healthCheckCameraHint;
  String get healthCheckCallLogTitle;
  String get healthCheckCallLogHint;
  String get healthCheckParentPinTitle;
  String get healthCheckParentPinHint;

  // ===========================================================================
  // 14. HOUSEHOLD PAUSE / HOMEWORK & DINNER MODE
  // ===========================================================================
  String get householdPauseTitle;
  String get householdPauseSubtitle;
  String householdPauseActiveSummary(int active, int total);
  String get pauseModeTitle;
  String get pauseModeSheetTitle;
  String get pauseModeSheetSubtitle;
  String get pausePresetLabel;
  String get pausePresetDinner;
  String get pausePresetDinnerChip;
  String get pausePresetHomework;
  String get pausePresetHomeworkChip;
  String get pausePresetCustom;
  String get pauseDurationLabel;
  String get pauseDurationHint;
  String get pauseDurationRangeError;
  String get pauseCustomLabelField;
  String get pauseCustomLabelHint;
  String get pauseAllowLearningTitle;
  String get pauseAllowLearningSubtitle;
  String get pauseStopAudioTitle;
  String get pauseStopAudioSubtitle;
  String get pauseTargetScopeLabel;
  String get pauseScopeThisChild;
  String pauseScopeAllChildren(int count);
  String get pauseStartButton;
  String get pauseResumeNowButton;
  String get pauseResumeAllButton;
  String get pauseQuickCardTitle;
  String get pauseQuickCardSubtitle;
  String get quickActionPauseMode;
  String pauseBannerTitle(String label);
  String pauseRemainingMinutes(int minutes);
  String get pauseLearningAllowedBadge;
  String pauseBadgeLabel(String label, int minutes);
  String pauseResultAllSuccess(int succeeded, int total);
  String pauseResultPartial(int succeeded, int total, int failed);
  String pauseResultAllFailed(int total);
  String resumeResultAllSuccess(int succeeded, int total);
  String resumeResultPartial(int succeeded, int total, int failed);
  String get resumeResultAllFailed;

  // ===========================================================================
  // ALWAYS-ON WI-FI LOCK & TAMPER ALERTS (#10)
  // ===========================================================================
  String get quickActionWifiLock;
  String get tamperSheetTitle;
  String get tamperWifiLockTitle;
  String get tamperWifiLockSubtitle;
  String get tamperAutoRecoverTitle;
  String get tamperAutoRecoverSubtitle;
  String get tamperExemptionHint;
  String get tamperEventsTitle;
  String get tamperNoEvents;
  String get tamperAckAllButton;
  String get tamperEventWifiDisabled;
  String get tamperEventAirplaneMode;
  String get tamperAutoRecoveredBadge;
  String tamperDurationSeconds(int seconds);
  String get tamperSyncError;
  String tamperBannerTitle(int count);
  String get tamperBannerTapToInspect;
  String get tamperBannerDismiss;

  // ===========================================================================
  // BATTERY TELEMETRY (#1)
  // ===========================================================================
  String get batteryLabel;
  String get batteryCharging;
  String get batteryLow;
  String get batteryUnknown;
  String batteryPercentLabel(int pct);
  String batteryChargingPercentLabel(int pct);

  // ===========================================================================
  // USAGE SUMMARY (#12)
  // ===========================================================================
  String get usageSummaryTitle;
  String get usageSummaryPrivacyBadge;
  String get usagePeriodToday;
  String get usagePeriod7Days;
  String get usagePeriod30Days;
  String get usageBaselineTitle;
  String get usageBaselineBody;
  String get usageNoData;
  String usageSummaryTotalScreenTime(String dur);
  String usageSummaryDeltaUp(String pct, String period);
  String usageSummaryDeltaDown(String pct, String period);
  String get usageSummaryDeltaFlat;
  String usageSummaryTopRisingCategory(String cat, String delta);
  String usageSummaryTopFallingCategory(String cat, String delta);
  String usageSummaryTopApp(String app, String dur);
  String usageSummaryLimitPressure(String cat, int hits);
  String usageSummaryBlockedAttempts(int count);
  String usageSummaryWeekdayWeekend(String weekdayDur, String weekendDur);
  String usageSummaryPeakTime(String bucketLabel, String pct);
  String get usageBucketMorning;
  String get usageBucketAfternoon;
  String get usageBucketEvening;
  String get usageBucketNight;
  String get usageSummaryRefresh;
  String get usageSummaryViewCategories;
  String get usageSummaryViewHistory;
  String usageSummaryLastUpdated(String time);
  String get usageSummaryOfflineCache;

  // ===========================================================================
  // GLANCE WIDGET CARD
  // ===========================================================================
  String get glanceCardTitle;
  String get glanceLastScreenshot;
  String get glanceNoScreenshot;
  String get glanceCaptureNow;
  String get glanceCapturing;
  String get glanceOpenGallery;
  String get glanceAudioPlaying;
  String get glanceBedtimeActive;
  String get glanceOffline;
  String get glanceOnline;

  // ===========================================================================
  // BEDTIME ACTIVITY ALERTS (#22)
  // ===========================================================================
  String get bedtimeAlertsTitle;
  String get bedtimeAlertsSubtitle;
  String get bedtimeAlertsEnableToggle;
  String get bedtimeAlertsEnableDesc;
  String get bedtimeAlertsWifiWarningBanner;
  String get bedtimeAlertsStatusActiveWindow;
  String bedtimeAlertsStatusSnoozed(String until);
  String get bedtimeAlertsSchoolDaysTitle;
  String get bedtimeAlertsSchoolDaysRange;
  String get bedtimeAlertsWeekendTitle;
  String get bedtimeAlertsWeekendRange;
  String get bedtimeAlertsStartTime;
  String get bedtimeAlertsEndTime;
  String get bedtimeAlertsTonightOverrideTitle;
  String get bedtimeAlertsTonightOverrideToggle;
  String get bedtimeAlertsTonightOverrideHint;
  String get bedtimeAlertsHolidayTitle;
  String get bedtimeAlertsHolidayToggle;
  String get bedtimeAlertsHolidayStartDate;
  String get bedtimeAlertsHolidayEndDate;
  String get bedtimeAlertsHolidayHint;
  String get bedtimeAlertsAllowedAppsTitle;
  String get bedtimeAlertsAllowedAppsSubtitle;
  String bedtimeAlertsAllowedAppsCount(int count);
  String get bedtimeAlertsAllowedAppsEdit;
  String get bedtimeAlertsAllowedAppsModalTitle;
  String get bedtimeAlertsAllowedAppsSearchHint;
  String get bedtimeAlertsAllowedAppsEmpty;
  String get bedtimeAlertsAllowedAppsAudioBadge;
  String get bedtimeAlertsAllowedAppsClockNote;
  String get bedtimeAlertsSaved;
  String get bedtimeAlertsSaveFailed;
  String get bedtimeAlertsSnooze5Min;
  String get bedtimeAlertsSnoozedSuccess;
  String get bedtimeAlertsSnoozeFailed;
  String get bedtimeAlertsLoadFailed;
}

/// English localization implementation.
class AppStringsEn extends AppStrings {
  const AppStringsEn();

  @override
  String get languageCode => 'en';

  // 1. General
  @override
  String get appName => 'FamilyLink Buddy Parent';
  @override
  String get appEdition => 'FamilyLink Buddy - Local-First Edition';
  @override
  String appVersion(String version) => 'Version: $version';
  @override
  String get appArchitecture => 'Architecture: 100% LAN Direct REST / Local-First';
  @override
  String get appCloudNotice => 'No cloud requirement, no Google login required.';
  @override
  String get language => 'Language';
  @override
  String get systemDefault => 'System Default';
  @override
  String get english => 'English';
  @override
  String get german => 'German';
  @override
  String get cancel => 'Cancel';
  @override
  String get delete => 'Delete';
  @override
  String get confirm => 'Confirm';
  @override
  String get save => 'Save';
  @override
  String get close => 'Close';
  @override
  String get refresh => 'Refresh';
  @override
  String get settings => 'Settings';
  @override
  String get lanLocal => 'LAN Local';
  @override
  String get lanDirect => 'LAN Direct';
  @override
  String get cloudSync => 'Cloud Sync';
  @override
  String get connected => 'Connected';
  @override
  String get online => 'Online';
  @override
  String get offline => 'Offline';
  @override
  String get checking => 'Checking';
  @override
  String get errorPrefix => 'Error: ';
  @override
  String get unknown => 'Unknown';

  // 2. Device List Screen
  @override
  String get myChildren => 'My Children';
  @override
  String get refreshTooltip => 'Refresh';
  @override
  String get settingsTooltip => 'Settings';
  @override
  String get unpairDeviceTitle => 'Unpair device?';
  @override
  String unpairDeviceConfirm(String name) => 'Do you really want to unpair the device of $name?';
  @override
  String get unpair => 'Unpair';
  @override
  String deviceUnpaired(String name) => '$name was unpaired.';
  @override
  String get appSettingsTitle => 'App Settings';
  @override
  String get noChildrenPaired => 'No children paired yet';
  @override
  String get noChildrenPairedDesc => 'Pair your child\'s device via local Wi-Fi to manage it directly.';
  @override
  String get pairDevice => 'Pair device';
  @override
  String get localLan => 'Local (LAN)';
  @override
  String get timeBankButton => 'Time Bank ⏳';
  @override
  String get commsButton => 'Chat 💬';
  @override
  String get unpairTooltip => 'Unpair';
  @override
  String get addChild => 'Add child';
  @override
  String get searchingWifi => 'Searching Wi-Fi...';
  @override
  String get reconnectDevice => 'Reconnect';
  @override
  String reconnectedAtIp(String ip) => 'Reconnected at $ip';
  @override
  String get deviceNotFoundWifi => 'Device not found on current Wi-Fi';

  // 3. Pairing Screen
  @override
  String get pairDeviceTitle => 'Pair Device (LAN / Local)';
  @override
  String get scanQrCodeTitle => 'Scan QR Code';
  @override
  String get pairChildLocally => 'Pair child device locally';
  @override
  String get pairChildLocallyDesc => 'Pair your child\'s device via Wi-Fi / LAN using an IP address or QR code.';
  @override
  String get invalidQrCode => 'Invalid QR code. Please try again.';
  @override
  String connectionFailed(String ip, int port) => 'Connection to device at $ip:$port failed (timeout after 3s). Please check Wi-Fi.';
  @override
  String connectionFailedHint(String ip, int port) => 'Connection to $ip:$port failed. Please check:\n1. Both devices on same Wi-Fi? (Not Guest Wi-Fi)\n2. Router \'WLAN devices may communicate\' enabled?\n3. Tablet app open?';
  @override
  String deviceNotFoundOnLan(String code) => 'Device \'$code\' was not found on the local Wi-Fi. Please ensure both devices are on the same Wi-Fi network, or pair directly using the tablet\'s IP address or QR code.';
  @override
  String get successfullyPaired => 'Successfully paired!';
  @override
  String get fillAllFields => 'Please fill in all fields.';
  @override
  String pairingFailed(dynamic error) => 'Pairing failed: $error';
  @override
  String get enterCodeOrIp => 'Please enter the code or IP address.';
  @override
  String get deviceNameLabel => 'Device name (e.g. Child Tablet)';
  @override
  String get defaultChildName => 'Child';
  @override
  String get methodA => 'Method A: IP address or PIN';
  @override
  String get codeOrIpHint => 'e.g. 192.168.1.100 or code';
  @override
  String get connect => 'Connect';
  @override
  String get methodB => 'Method B: Scan QR code';
  @override
  String get cameraUnavailableTitle => 'Camera Not Available';
  @override
  String get cameraUnavailableDesc => 'Camera access was denied or is not supported in this browser. Please enter the tablet\'s IP address or 6-digit code manually.';
  @override
  String get enterManually => 'Enter Code / IP Manually';
  @override
  String get webManualPairingHint => 'Web Browser Mode: Enter the IP address or 6-digit pairing code shown on the child tablet.';
  @override
  String get localEmulatorPairing => 'Local emulator pairing (Auto-Pair)';

  // 4. Volume Control Screen
  @override
  String get volumeControlTitle => 'Volume Control';
  @override
  String get statusUpdated => 'Status updated successfully!';
  @override
  String get updateErrorNoResponse => 'Update error: No response from device. Is the child online?';
  @override
  String get audioPlayingSpotify => 'Audio is playing (e.g. Spotify)';
  @override
  String get activeMediaPlayback => 'Active media playback on tablet';
  @override
  String get stopPlayback => 'Stop playback';
  @override
  String get playbackStopped => 'Media playback stopped.';
  @override
  String get errorStoppingPlayback => 'Error stopping playback.';
  @override
  String get quickAccess => 'QUICK ACCESS';
  @override
  String get quickActionAppLimits => 'App Limits & Blocking';
  @override
  String get quickActionBedtime => 'Bedtime & Wi-Fi';
  @override
  String get quickActionScreenshot => 'Screenshot & Camera';
  @override
  String get quickActionUpdate => 'Wi-Fi Update';
  @override
  String get quickActionCalls => 'Call History';
  @override
  String get quickActionChats => 'Chat Messages';
  @override
  String get quickActionAlarmClock => 'Kid Alarm';
  @override
  String get mediaVolume => 'Media volume';
  @override
  String get ringtoneVolume => 'Ringtone';
  @override
  String get alarmVolume => 'Alarm volume';
  @override
  String get muteAll => 'Mute all';
  @override
  String get maxVolume => 'Maximum';
  @override
  String get dashboardTabFocus => 'Focus';
  @override
  String get dashboardTabOverview => 'Overview';
  @override
  String get otherVolumesSection => 'Other Volumes';
  @override
  String get sectionCommunication => 'Communication';
  @override
  String get sectionTimeAndRules => 'Time & Rules';
  @override
  String get sectionAudioAndSystem => 'Audio & System';
  @override
  String alarmStatusActive(String time) => '$time • Active';
  @override
  String get alarmStatusOff => 'Off';
  @override
  String get alarmStatusUnknown => '—';
  @override
  String sharedPoolRemainingBadge(String category, int minutes) =>
      '$category: $minutes min left';
  @override
  String sharedPoolRemainingMinutesOnly(int minutes) => '$minutes min left';
  @override
  String sharedPoolLimitReached(String category) => '$category: Limit reached';
  @override
  String get backgroundNotificationsTitle => 'Background Notifications';
  @override
  String get backgroundNotificationsSubtitle =>
      'Alert immediately for new chat messages on home Wi-Fi';
  @override
  String get takeScreenshotNow => 'Capture now';
  @override
  String get headerChatTooltip => 'Family Chat';
  @override
  String get audioControlsShortcut => 'Ringtone, Alarm & Mute';
  @override
  String get lastSeenNever => 'No connection history';
  @override
  String get lastSeenJustNow => 'Active just now';
  @override
  String lastSeenSecondsAgo(int s) => 'Active ${s}s ago';
  @override
  String lastSeenMinutesAgo(int m) => 'Active ${m}m ago';
  @override
  String lastSeenHoursAgo(int h) => 'Active ${h}h ago';
  @override
  String lastSeenDaysAgo(int d) => 'Active ${d}d ago';
  @override
  String get p2pUpdateTitle => 'P2P Wi-Fi Update';
  @override
  String get p2pUpdateDesc => 'Update the child app instantly over the local home network without downloading from the internet on the target device.';
  @override
  String get childIpLabel => 'Child IP address (Port 8085)';
  @override
  String get childIpHint => 'e.g. 192.168.1.100';
  @override
  String get apkFileLabel => 'APK file (Device / Google Drive)';
  @override
  String get apkFileHint => 'Path to APK or use button below';
  @override
  String get selectApkTooltip => 'Select APK from device or Google Drive';
  @override
  String get selectingFile => 'Selecting file...';
  @override
  String get selectApkButton => 'Select APK (Device / Google Drive)';
  @override
  String get unknownSize => 'Unknown size';
  @override
  String apkSelected(String name, String size) => 'APK selected: $name ($size)';
  @override
  String filePickError(dynamic error) => 'Error selecting file: $error';
  @override
  String get enterChildIp => 'Please enter the child device IP address.';
  @override
  String get preparingTransfer => 'Preparing transfer...';
  @override
  String get noValidApk => 'No valid APK found. Please select an APK file via "Select APK".';
  @override
  String sendingApkWifi(String ip) => 'Sending APK via Wi-Fi to $ip:8085...';
  @override
  String wifiTransferProgress(int percent) => 'Wi-Fi transfer: $percent%';
  @override
  String get updateSuccess => 'Update transferred successfully! Installation started.';
  @override
  String get transferring => 'Transferring...';
  @override
  String get transferUpdate => 'Transfer update';
  @override
  String get updatesTitle => 'App Updates';
  @override
  String get checkForUpdates => 'Check for Updates';
  @override
  String updateAvailable(String version) => 'New version available: $version';
  @override
  String get upToDate => 'You are using the latest version';
  @override
  String get downloadAndInstall => 'Download & Install';
  @override
  String downloadingUpdate(int percent) => 'Downloading update: $percent%';
  @override
  String get updateParentApp => 'Update Parent App';
  @override
  String get updateChildApp => 'Update Child Tablet';
  @override
  String get updateError => 'Failed to download update';
  @override
  String get checkingForUpdates => 'Checking for updates...';
  @override
  String get releaseNotes => 'Release Notes';
  @override
  String currentVersionLabel(String version) => 'Current version: $version';
  @override
  String latestVersionLabel(String version) => 'Latest version: $version';
  @override
  String get pushedToChildSuccess => 'Update pushed to Child Tablet! Installing...';
  @override
  String get parentAppUpdated => 'Starting installation...';
  @override
  String get installPermissionRequired => "Install permission required. Please enable 'Allow from this source' in Settings and tap Update again.";
  @override
  String get installFailed => "Failed to start installation.";
  @override
  String get downloadFailed => 'Failed to download update file';
  @override
  String get p2pTransferFailed => 'Failed to send update to tablet over Wi-Fi';
  @override
  String get triggerTabletDownload => 'Download directly on tablet';
  @override
  String get tabletDownloadTriggered => 'Update download started on tablet';
  @override
  String get webManualDownloadNotice => 'Please download the latest release APK from GitHub:';

  // 5. Screenshot Screen
  @override
  String get liveScreenTitle => 'Live Screen';
  @override
  String screenshotNotReceived(String error) => 'Could not receive screenshot: $error';
  @override
  String cameraPhotoNotReceived(String error) => 'Could not capture camera photo: $error';
  @override
  String get screenshotDeleted => 'Screenshot deleted.';
  @override
  String errorDeletingScreenshot(String? error) => error != null && error.isNotEmpty ? 'Error deleting: $error' : 'Screenshot could not be deleted.';
  @override
  String get screenshotNotDeleted => 'Screenshot could not be deleted.';
  @override
  String get invalidImageFormat => 'Invalid image format';
  @override
  String get imageLoadError => 'Image data could not be loaded';
  @override
  String get closeAppTitle => 'Close app?';
  @override
  String closeAppConfirm(String app) => 'Close app \'$app\'? The child device will immediately return to the home screen.';
  @override
  String get closeAppButton => 'Close app';
  @override
  String appClosed(String app) => 'App \'$app\' was closed.';
  @override
  String get appCloseFailed => 'App could not be closed. Is the device reachable?';
  @override
  String get lockTabletTitle => 'Lock tablet screen?';
  @override
  String get lockTabletConfirm => 'Do you want to turn off and lock the tablet screen right now?';
  @override
  String get lockNow => 'Lock now';
  @override
  String get tabletLocked => 'Tablet screen was locked.';
  @override
  String get tabletLockFailed => 'Screen could not be locked. Is the device online?';
  @override
  String get deleteScreenshotTitle => 'Delete screenshot?';
  @override
  String deleteScreenshotConfirm(String dt) => 'Do you really want to delete this capture ($dt)?';
  @override
  String get deleteAllScreenshotsTitle => 'Delete all screenshots?';
  @override
  String deleteAllScreenshotsConfirm(int count) => 'Do you really want to permanently delete all $count captures? This action cannot be undone.';
  @override
  String get deleteAll => 'Delete all';
  @override
  String get allScreenshotsDeleted => 'All screenshots were deleted.';
  @override
  String errorDeletingAllScreenshots(String? error) => error != null && error.isNotEmpty ? 'Error deleting all screenshots: $error' : 'All screenshots could not be deleted.';
  @override
  String get cameraLabel => 'Camera:';
  @override
  String get frontCamera => 'Front camera (Default)';
  @override
  String get backCamera => 'Back camera';
  @override
  String get frontCameraShort => 'Front camera';
  @override
  String get backCameraShort => 'Back camera';
  @override
  String get flashOff => 'Flash: Off';
  @override
  String get screenshotSuccess => 'Screenshot received successfully!';
  @override
  String get cameraSuccess => 'Camera photo captured successfully!';
  @override
  String get running => 'Running...';
  @override
  String get captureScreenshot => 'Screenshot';
  @override
  String get takeCameraPhoto => 'Take Camera Photo';
  @override
  String get locking => 'Locking...';
  @override
  String get lockScreen => 'Lock Screen';
  @override
  String get firestorePermissionDenied => 'Connection / Permission Warning';
  @override
  String get securityRulesUpdateRequired => 'Check Local Network & Accessibility Service';
  @override
  String get firestorePermissionHelp => 'Could not connect to child tablet over LAN. Please ensure:';
  @override
  String get localFirstDiagnosisTitle => 'Connection / Permission Warning';
  @override
  String get localFirstDiagnosisHelp => 'Could not connect to child tablet over LAN. Please verify:';
  @override
  String get localFirstDiagnosisSteps => '1. Both devices are connected to the same Wi-Fi.\n2. Tablet screen is awake and unlocked.\n3. Accessibility Service is granted in Tablet Settings.';
  @override
  String get accessibilityServiceRequired => 'Screenshot failed: Accessibility service must be enabled on the child device.';
  @override
  String get screenshotTimeoutError => 'Screenshot request timed out. Make sure the child tablet is awake, unlocked, and on the same Wi-Fi, then try again.';
  @override
  String get cameraTimeoutError => 'Camera photo request timed out. Make sure the child tablet is awake, unlocked, and on the same Wi-Fi, then try again.';
  @override
  String get noScreenshotYet => 'No screenshot available yet';
  @override
  String get noScreenshotDesc => 'Tap the button above to retrieve the child\'s current screen in real time.';
  @override
  String get cameraBackLabel => '📷 Back Camera';
  @override
  String get cameraFrontLabel => '📷 Front Camera';
  @override
  String get screenLabel => '📱 Screen';
  @override
  String get zoom => 'Zoom';
  @override
  String activeApp(String app) => 'Active app: $app';
  @override
  String get closingApp => 'Closing...';
  @override
  String get closeAppImmediate => 'Close app immediately';
  @override
  String get lockingTablet => 'Locking...';
  @override
  String get lockTablet => 'Lock tablet';
  @override
  String historyCount(int count) => 'History ($count)';
  @override
  String get deletingAll => 'Deleting...';
  @override
  String get newBadge => 'NEW';

  // 6. App Limits Screen
  @override
  String get appLimitsTitle => 'App Limits & Blocking';
  @override
  String appBlockedInstant(String name) => '"$name" was blocked immediately.';
  @override
  String appUnblocked(String name) => '"$name" was unblocked.';
  @override
  String get blacklistSyncFailed =>
      'Device unreachable. App lock setting was not changed.';
  @override
  String bonusAdded(int min, String category) => '+$min min bonus added for "$category"!';
  @override
  String get bonusSyncFailed => 'Bonus could not be synchronized.';
  @override
  String categorySaved(String name) => 'Category "$name" saved successfully.';
  @override
  String get categorySaveFailed => 'Category could not be saved.';
  @override
  String get deleteCategoryTitle => 'Delete category?';
  @override
  String deleteCategoryConfirm(String name) => 'Do you really want to remove category "$name"? Assigned apps will no longer have a shared group limit.';
  @override
  String categoryDeleted(String name) => 'Category "$name" deleted.';
  @override
  String get categoryDeleteFailed => 'Category could not be deleted.';
  @override
  String tabBlacklist(int count) => 'Instant Block ($count)';
  @override
  String tabCategories(int count) => 'Time Categories ($count)';
  @override
  String get blacklistBanner => 'Apps in this list are immediately blocked on the tablet and close automatically when opened.';
  @override
  String blockedApps(int count) => 'Blocked Apps ($count)';
  @override
  String get blockApp => 'Block app';
  @override
  String get noAppsBlocked => 'No apps blocked';
  @override
  String get noAppsBlockedDesc => 'Currently no apps are completely blocked. Block unwanted games or apps here.';
  @override
  String get addAppToBlacklist => 'Add app to block list';
  @override
  String get statusBlocked => 'Blocked';
  @override
  String get unblock => 'Unblock';
  @override
  String timeCategoriesHeader(int count) => 'Time Categories ($count)';
  @override
  String get newCategory => 'New Category';
  @override
  String get noCategoriesYet => 'No time categories yet';
  @override
  String get noCategoriesDesc => 'Create groups like "Games" or "Videos" with a shared daily limit and bonus minutes.';
  @override
  String get createFirstCategory => 'Create first category';
  @override
  String get dailyLimit => 'Daily limit';
  @override
  String get bonusToday => 'Bonus today';
  @override
  String get assignedApps => 'Assigned apps';
  @override
  String get noAppsInGroup => 'No apps in this group yet';
  @override
  String get add15MinBonus => '+15 min';
  @override
  String get add30MinBonus => '+30 min';
  @override
  String get reduce15Min => '-15 min';
  @override
  String timeAdjusted(int min, String category) => min >= 0
      ? '+$min min bonus added for "$category"!'
      : '${min.abs()} min deducted from "$category".';
  @override
  String get sharedDailyPool => 'Shared Daily Pool';
  @override
  String get sharedPoolHint => 'All apps in this category share this daily time pool.';
  @override
  String get perAppCapLabel => 'Per-app limit';
  @override
  String get noPerAppCap => 'No extra limit';
  @override
  String perAppMaxMinutes(int min) => '$min min max';
  @override
  String perAppUsageCap(int used, int cap) => '$used / $cap min max';
  @override
  String perAppUsageOnly(int used) => '$used min';
  @override
  String get limitReached => 'Limit reached';
  @override
  String minutesRemaining(int min) => '$min min remaining';
  @override
  String usedOfAllowedToday(int used, int allowed) =>
      '$used of $allowed min used today';
  @override
  String moreAppsCount(int count) => '+$count more';
  @override
  String selectedAppsCount(int count) => '$count selected';
  @override
  String get categoriesBannerText =>
      'Shared time pools for app groups. When the daily limit (or an app cap) is reached, the tablet pauses those apps.';
  @override
  String bonusPositiveBadge(int min) => '+${min}m Bonus';
  @override
  String bonusNegativeBadge(int min) => '${min}m';
  @override
  String get editCategory => 'Edit Category';
  @override
  String get newTimeCategory => 'New Time Category';
  @override
  String get categoryNameLabel => 'Category name (e.g. Games)';
  @override
  String get categoryNameValidator => 'Please enter a name';
  @override
  String get dailyLimitMinutesLabel => 'Daily limit in minutes';
  @override
  String get validNumberValidator => 'Please enter a valid number';
  @override
  String get selectAppsForCategory => 'Select apps for this category:';
  @override
  String get noInstalledAppsFound => 'No apps found (or child tablet offline)';
  @override
  String get searchApps => 'Search apps...';
  @override
  String get saveCategoryButton => 'Save category';
  @override
  String appUnblockConfirm(String name) => 'Do you really want to unblock "$name"?';
  @override
  String get tabAppHistory => 'History';
  @override
  String get appHistoryTitle => 'App Activity History';
  @override
  String get appHistorySubtitle => 'App launches over the last 5 days on this tablet';
  @override
  String get noAppHistory => 'No app activity recorded in the last 5 days.';
  @override
  String get availableApps => 'Available Apps on Tablet';
  @override
  String get availableAppsDesc => 'Tap to block or unblock apps directly without modals.';
  @override
  String get searchAvailableApps => 'Filter available apps...';
  @override
  String get switchKid => 'Switch Kid';
  @override
  String get addKid => 'Add Kid';
  @override
  String globalTimeBankDeltaBanner(int deltaMin) => deltaMin >= 0
      ? 'Time Bank bonus active today: +$deltaMin min added to shared pools'
      : 'Time Bank deduction active today: $deltaMin min on shared pools';
  @override
  String globalTimeBankBadge(int deltaMin) =>
      deltaMin >= 0 ? '+${deltaMin}m Time Bank' : '${deltaMin}m Time Bank';
  @override
  String get customPoolLimitLabel => 'Custom pool limit (min)';
  @override
  String get customPerAppCapLabel => 'Custom per-app cap (min)';
  @override
  String get customOption => 'Custom...';
  @override
  String get enterMinutesRangeValidator => 'Enter 1 to 1440 minutes';
  @override
  String perAppCapExceedsPoolWarning(int cap, int pool) =>
      'Note: App cap ($cap min) exceeds pool ($pool min); effective max is $pool min.';
  @override
  String get showAllApps => 'Show all';
  @override
  String get showFewerApps => 'Show fewer';
  @override
  String get allowedTimeWindowLabel => 'Allowed time window';
  @override
  String get allowedTimeWindowToggleHint => 'Restrict usage to specific hours';
  @override
  String get allowedTimeStart => 'From';
  @override
  String get allowedTimeEnd => 'To';
  @override
  String get allowedTimeWindowInvalidEqual =>
      'Start and end time cannot be the same.';
  @override
  String get outsideAllowedWindowBadge => 'Outside allowed hours';
  @override
  String allowedWindowBadge(String window) => 'Allowed: $window';
  @override
  String formatMinutes(int minutes) {
    if (minutes <= 0) return '0 min';
    if (minutes < 60) return '$minutes min';
    final hours = minutes ~/ 60;
    final remainder = minutes % 60;
    if (remainder == 0) {
      return hours == 1 ? '1 hr' : '$hours hrs';
    }
    return '$hours hr $remainder min';
  }
  @override
  String minuteChipLabel(int minutes) => '$minutes min';
  @override
  String get scheduleModeLabel => 'Daily schedule';
  @override
  String get scheduleModeEveryDay => 'Every day';
  @override
  String get scheduleModeWeekdayWeekend => 'Weekdays & Weekend';
  @override
  String get scheduleModeCustom => 'Custom per day';
  @override
  String get weekdaysRangeLabel => 'Mon–Fri (Weekdays)';
  @override
  String get weekendRangeLabel => 'Sat–Sun (Weekend)';
  @override
  String get enterMinutesRangeZeroValidator => 'Enter 0 to 1440 minutes';
  @override
  String get blockedDayZeroHint =>
      '0 min = blocked all day (bonus time can still be added)';
  @override
  String get dayOffBadge => 'Off';
  @override
  String get blockedTodayBadge => 'Blocked today';
  @override
  String categoryScheduleWeekdayWeekendSummary(
    int weekdayMinutes,
    int weekendMinutes,
  ) =>
      'Mon–Fri: ${minuteChipLabel(weekdayMinutes)} · Sat–Sun: ${minuteChipLabel(weekendMinutes)}';
  @override
  String dayFullName(int isoWeekday) {
    switch (isoWeekday) {
      case 1:
        return 'Monday';
      case 2:
        return 'Tuesday';
      case 3:
        return 'Wednesday';
      case 4:
        return 'Thursday';
      case 5:
        return 'Friday';
      case 6:
        return 'Saturday';
      case 7:
        return 'Sunday';
      default:
        return '$isoWeekday';
    }
  }

  // 7. Bedtime Schedule Screen
  @override
  String get bedtimeTitle => 'Bedtime & Wi-Fi';
  @override
  String get scheduleSaved => 'Wi-Fi schedule saved successfully';
  @override
  String get scheduleSaveFailed => 'Schedule could not be saved';
  @override
  String get wifiBlockedInstant => 'Wi-Fi blocked immediately';
  @override
  String get wifiUnblockedInstant => 'Wi-Fi unblocked';
  @override
  String get wifiToggleFailed => 'Could not toggle Wi-Fi';
  @override
  String get setBedtime => 'Set bedtime';
  @override
  String get setWakeupTime => 'Set wake-up time';
  @override
  String get apply => 'Apply';
  @override
  String get wifiBlockedStatus => 'Wi-Fi is blocked';
  @override
  String get wifiActiveStatus => 'Wi-Fi is active';
  @override
  String get wifiBlockedDesc => 'The child device\'s Wi-Fi connection is currently blocked.';
  @override
  String get wifiActiveDesc => 'The child has unrestricted access to the Wi-Fi network.';
  @override
  String get turnWifiOnNow => 'Turn Wi-Fi ON now';
  @override
  String get turnWifiOffNow => 'Turn Wi-Fi OFF now';
  @override
  String get autoControlBedtime => 'Control bedtime automatically';
  @override
  String get autoControlBedtimeDesc => 'Cut off Wi-Fi at scheduled times';
  @override
  String get scheduleTimes => 'Times';
  @override
  String get bedtimeOff => 'Bedtime (Wi-Fi Off)';
  @override
  String get wakeupOn => 'Wake-up time (Wi-Fi On)';
  @override
  String get activeWeekdays => 'Active weekdays';
  @override
  String get schoolDaysPreset => 'School days (Mon–Fri)';
  @override
  String get everyDayPreset => 'Every day';
  @override
  String get dayMo => 'Mo';
  @override
  String get dayDi => 'Tu';
  @override
  String get dayMi => 'We';
  @override
  String get dayDo => 'Th';
  @override
  String get dayFr => 'Fr';
  @override
  String get daySa => 'Sa';
  @override
  String get daySo => 'Su';
  @override
  String get daysSummaryNoDays => 'No days';
  @override
  String get daysSummaryEveryDay => 'Every day';
  @override
  String get daysSummarySchoolDays => 'School days (Mon–Fri)';
  @override
  String get daysSummaryMonToFri => 'Monday – Friday';
  @override
  String get daysSummaryWeekend => 'Weekend (Fri–Sat)';
  @override
  String get timeUnit => '';

  // 8. Time Bank Screens
  @override
  String get timeBankTitle => 'Time Bank';
  @override
  String get awardCoinsTitle => 'Award Coins ⏳';
  @override
  String get quickSelect => 'Quick selection:';
  @override
  String get reasonLabel => 'Reason (e.g. read 30 min)';
  @override
  String get enterReasonValidator => 'Please enter a reason';
  @override
  String get selectIcon => 'Select icon:';
  @override
  String get awardButton => 'Award ✓';
  @override
  String coinsAwarded(int count) => '$count coins awarded successfully!';
  @override
  String get activated => 'Activated';
  @override
  String get deactivated => 'Deactivated';
  @override
  String get visibleForChild => 'Visible to child';
  @override
  String get hiddenForChild => 'Hidden from child';
  @override
  String get timeCoins => 'Time Coins ⏳';
  @override
  String get awardCoins => 'Award coins';
  @override
  String get addTimeBonus => '+ Add Time / Bonus';
  @override
  String get reduceTime => '- Reduce Time';
  @override
  String get reduceTimeTitle => 'Reduce Time ⏳';
  @override
  String get applyDeductionButton => 'Reduce ✓';
  @override
  String timeReduced(int count) => '$count min reduced successfully!';
  @override
  String get timeBankSyncFailed => 'Device unreachable. Changes were not saved.';
  @override
  String get todayImpactTitle => 'Today\'s impact on screen time';
  @override
  String todayImpactPositive(int min) => '+$min min activated today';
  @override
  String todayImpactNegative(int min) => '$min min less time today';
  @override
  String get todayImpactNeutral => 'No coins activated today';
  @override
  String get targetCategoryLabel => 'Target category pool';
  @override
  String get allOverallTimeOption => 'All / Overall Time';
  @override
  String get reduceReasonLabel => 'Reason (e.g. chores not done)';
  @override
  String get tasksAndRewards => 'Tasks & Rewards';
  @override
  String get pendingClaims => 'Pending payouts';
  @override
  String costCoins(int cost) => 'Cost: $cost Coins ⏳';
  @override
  String get doneButton => 'Done ✓';
  @override
  String rewardFulfilled(String title) => 'Reward "$title" approved.';
  @override
  String get todayActivity => 'Today\'s activity';
  @override
  String get historyButton => 'History 📊';
  @override
  String get noTransactionsToday => 'No transactions today yet.';
  @override
  String get timeBankSettingsTitle => 'Settings';
  @override
  String get timeBankSettingsInfo => 'Set up the reward system here. The child earns coins for tasks and can exchange them for rewards.';
  @override
  String get enableTimeBank => 'Enable time bank';
  @override
  String get enableTimeBankDesc => 'Enables the coin system and registering transactions/tasks.';
  @override
  String get visibleToChildTitle => 'Visible to child';
  @override
  String get visibleToChildDesc => 'When enabled, the child can view balance, tasks and shop in their app. When disabled, the feature remains completely invisible to the child.';
  @override
  String get activityHistoryTitle => 'Activity History';
  @override
  String get todayFilter => 'Today';
  @override
  String get weekFilter => 'Week';
  @override
  String get monthFilter => 'Month';
  @override
  String get earned => 'Earned';
  @override
  String get spent => 'Activated / Spent';
  @override
  String get noActivitiesPeriod => 'No activities in this period.';
  @override
  String get tasksAndRewardsTitle => 'Tasks & Rewards';
  @override
  String get createTaskTitle => 'Create new task';
  @override
  String get taskTitleLabel => 'Title (e.g. Clean room)';
  @override
  String get enterTitleValidator => 'Please enter a title';
  @override
  String get rewardCoinsLabel => 'Reward (Coins)';
  @override
  String get withTimerMinutes => 'With timer (minutes):';
  @override
  String get durationMinutesLabel => 'Duration in minutes';
  @override
  String get enterMinutesValidator => 'Please enter a valid number of minutes';
  @override
  String get addButton => 'Add';
  @override
  String get createRewardTitle => 'Create new reward';
  @override
  String get rewardTitleLabel => 'Title (e.g. 1 hr Minecraft)';
  @override
  String get costCoinsLabel => 'Cost (Coins)';
  @override
  String get tasksTab => 'Tasks 🌟';
  @override
  String get rewardsTab => 'Rewards 🎁';
  @override
  String get noTasksYet => 'No tasks created yet.';
  @override
  String get addTaskButton => 'Add task';
  @override
  String timerTaskSubtitle(int dur, int rew) => 'Timer: $dur min | +$rew Coins';
  @override
  String instantTaskSubtitle(int rew) => 'Instant | +$rew Coins';
  @override
  String get noRewardsYet => 'No rewards created yet.';
  @override
  String get addRewardButton => 'Add reward';
  @override
  String get customMinutesLabel => 'Custom minutes (1–1440)';
  @override
  String get quickReasonsLabel => 'Quick reasons:';
  @override
  List<String> get bonusReasonPresets => const [
        'Read 30 min',
        'Cleaned room',
        'Homework done',
        'Helped at home',
      ];
  @override
  List<String> get deductReasonPresets => const [
        'Chores not done',
        'Screen time exceeded',
        'Bedtime late',
        'Rule broken',
      ];
  @override
  String get timeBankExtensionHint =>
      '1 Time Coin = 1 min of screen time. Awarded coins stay saved in your child\'s account across days until your child activates them for today.';
  @override
  String targetCategoryTag(String name) => 'Pool: $name';
  @override
  String get overallTimeTag => 'All pools';
  @override
  String get coinActivationBadge => 'Activated for today';
  @override
  String get manualAwardBadge => 'Awarded';
  @override
  String get manualDeductBadge => 'Deducted';

  // 9. Comms Screen
  @override
  String get walkieTalkieTitle => 'Chat';
  @override
  String get missedCallTitle => 'Missed chat message';
  @override
  String get channelSimulatedActive => 'Simulated Channel Active';
  @override
  String get channelReady => 'Channel Ready';
  @override
  String get holdToTalk => 'HOLD TO TALK';
  @override
  String get talking => 'TALKING...';
  @override
  String get audioStreaming => '🎙️ Streaming audio...';
  @override
  String get walkieTalkieRules => 'CHAT RULES';
  @override
  String get autoPlayVoiceTitle => 'Play directly on child device';
  @override
  String get autoPlayVoiceSubtitle => 'Audio plays immediately through speaker without ringing.';
  @override
  String get childCanInitiateTitle => 'Child can initiate call';
  @override
  String get childCanInitiateSubtitle => 'Allows child to start chat from their widget.';
  @override
  String get devicesTitle => 'Devices';
  @override
  String get quickActionWalkieTalkie => 'Chat';
  @override
  String get chatInputHint => 'Write a message...';
  @override
  String get recordingLabel => 'Recording...';
  @override
  String get tapMicToRecord => 'Tap mic to record a voice message';
  @override
  String get deleteMessageTitle => 'Delete message?';
  @override
  String get deleteMessageConfirm => 'Do you really want to delete this message on both devices?';
  @override
  String get messageDeleted => 'Message deleted.';
  @override
  String get voiceMessageLabel => 'Voice message';
  @override
  String get noFamilyMessagesTitle => 'No messages yet';
  @override
  String get noFamilyMessagesSubtitle => 'Send a text or voice message directly to your child\'s tablet over local Wi-Fi.';
  @override
  String get micPermissionRequired => 'Microphone permission is required to record voice messages.';
  @override
  String get recordingTooShort => 'Recording too short. Please record a bit longer.';
  @override
  String get sendFailed => 'Message could not be sent. Is the tablet online?';
  @override
  String get deleteFailed => 'Message could not be deleted.';
  @override
  String get editMessage => 'Edit message';
  @override
  String get editMessageHint => 'Edit message...';
  @override
  String get editedLabel => 'edited';
  @override
  String get reactToMessage => 'React';
  @override
  String get editFailed => 'Message could not be edited.';
  @override
  String get reactFailed => 'Reaction could not be updated.';
  @override
  String unreadMessagesBadge(int count) =>
      count == 1 ? '1 new message' : '$count new messages';
  @override
  String newChatMessageFrom(String name) => 'New message from $name';
  @override
  String get newVoiceMessageNotification => 'New voice message';
  @override
  String get chatReceiptSent => 'Sent';
  @override
  String get chatReceiptDelivered => 'Delivered';
  @override
  String get chatReceiptRead => 'Read';

  // 10. Call History & Chat Messages
  @override
  String get callHistoryTitle => 'Call History';
  @override
  String get chatMessagesTitle => 'Chat Messages';
  @override
  String get allCalls => 'All';
  @override
  String get incomingCalls => 'Incoming';
  @override
  String get outgoingCalls => 'Outgoing';
  @override
  String get missedCalls => 'Missed';
  @override
  String get allApps => 'All Apps';
  @override
  String get appWhatsApp => 'WhatsApp';
  @override
  String get appSms => 'SMS / Messages';
  @override
  String get appTelegram => 'Telegram';
  @override
  String get appSignal => 'Signal';
  @override
  String get syncNow => 'Sync Now';
  @override
  String get syncing => 'Syncing...';
  @override
  String get syncSuccess => 'Logs synced successfully';
  @override
  String get syncFailed => 'Failed to sync logs';
  @override
  String get noCallsFound => 'No call records found';
  @override
  String get noChatsFound => 'No chat messages found';
  @override
  String get searchCallsPlaceholder => 'Search by name or number...';
  @override
  String get searchChatsPlaceholder => 'Search messages or contacts...';
  @override
  String callDurationFormat(int seconds) {
    if (seconds <= 0) return '0s';
    final m = seconds ~/ 60;
    final s = seconds % 60;
    if (m > 0) {
      return s > 0 ? '${m}m ${s}s' : '${m}m';
    }
    return '${s}s';
  }
  @override
  String get incomingLabel => 'Incoming';
  @override
  String get outgoingLabel => 'Outgoing';
  @override
  String get missedLabel => 'Missed';
  @override
  String get rejectedLabel => 'Rejected';
  @override
  String get offlineNotice => 'Offline • Showing cached records';
  @override
  String lastSyncedLabel(String time) => 'Last synced: $time';
  @override
  String get neverSynced => 'Never synced';
  @override
  String get conversationsTitle => 'Conversations';
  @override
  String chatDetailTitle(String name) => 'Chat with $name';
  @override
  String get noMessagesInChat => 'No messages in this chat';
  @override
  String get today => 'Today';
  @override
  String get yesterday => 'Yesterday';

  // 11. Kid Alarm Clock
  @override
  String get alarmClockTitle => 'Kid Alarm Clock';
  @override
  String get alarmSaved => 'Alarm settings saved!';
  @override
  String get alarmSaveFailed => 'Failed to save alarm settings.';
  @override
  String get alarmEnabledStatus => 'Alarm Active';
  @override
  String get alarmDisabledStatus => 'Alarm Disabled';
  @override
  String get alarmRingingStatus => 'Alarm Ringing Now!';
  @override
  String get alarmEnabledDesc => 'The child tablet will ring at the scheduled time.';
  @override
  String get alarmDisabledDesc => 'No alarm is currently scheduled on the tablet.';
  @override
  String get alarmRingingDesc => 'The alarm is currently ringing on the child tablet.';
  @override
  String get stopAlarmNow => 'Stop Alarm Now';
  @override
  String get alarmStopped => 'Alarm stopped.';
  @override
  String get alarmStopFailed => 'Failed to stop alarm.';
  @override
  String get enableAlarmClock => 'Enable Alarm Clock';
  @override
  String get enableAlarmClockDesc => 'Automatically wake up your child at the chosen time';
  @override
  String get alarmTimeSection => 'Wake-up Time';
  @override
  String get tapToChangeTime => 'Tap to change';
  @override
  String get setAlarmTime => 'Set alarm time';
  @override
  String get alarmRepeatSection => 'Repeat';
  @override
  String get alarmOnce => 'Once';
  @override
  String get alarmLabelSection => 'Alarm Label';
  @override
  String get alarmLabelHint => 'e.g. Wake up for school!';
  @override
  String get alarmVibrate => 'Vibrate';
  @override
  String get alarmVibrateDesc => 'Vibrate tablet while alarm rings';
  @override
  String get alarmSnoozeSection => 'Snooze Duration';
  @override
  String snoozeMinutesLabel(int minutes) => '$minutes min';
  @override
  String nextAlarmAt(String time) => 'Next alarm: $time';
  @override
  String get alarmPermissionWarningTitle => 'Alarm permission missing on tablet';
  @override
  String get alarmExactPermissionMissingDesc =>
      'Exact alarms are not allowed on the child tablet. The alarm may ring late while the device is asleep. Open the Setup Wizard on the tablet to grant "Alarms & reminders".';
  @override
  String get alarmFullScreenPermissionMissingDesc =>
      'Full-screen alarm display is disabled on the child tablet. Open the Setup Wizard on the tablet to allow full-screen notifications so the alarm wakes the screen.';

  // 12. Additional Localized Defaults & Diagnostic Messages
  @override
  String get defaultChildDeviceName => 'Child Tablet';
  @override
  String get childEmulatorName => 'Child (Emulator)';
  @override
  String get defaultCategoryGames => 'Games';
  @override
  String get defaultCategoryVideos => 'Videos';
  @override
  String get defaultCategoryLearning => 'Learning & Knowledge';
  @override
  String chatOutgoingPreview(String text) => 'You: $text';
  @override
  String chatMessagesCount(int count) => count == 1 ? '1 message' : '$count messages';
  @override
  String callLogsHttpFailed(int statusCode) => 'Call logs request failed with HTTP $statusCode';
  @override
  String chatLogsHttpFailed(int statusCode) => 'Chat logs request failed with HTTP $statusCode';
  @override
  String get screenshotPermissionDeniedError =>
      'Screenshot permission denied (permission-denied): Ensure the Accessibility Service and local Wi-Fi connection are active on the child tablet.';
  @override
  String get shortMinuteUnit => 'm';
  @override
  String get p2pUpdateWebUnsupported => 'P2P APK update is not supported on web';
  @override
  String get apkFileNotFound => 'APK file not found';
  @override
  String get apkFileEmpty => 'APK file is empty';
  @override
  String apkUploadFailed(int statusCode, String body) => 'Upload failed: status $statusCode - $body';
  @override
  String get webApkInstallUnsupported => 'Web platform does not support APK installation';
  @override
  String get downloadedFileNotFound => 'Downloaded file not found';
  @override
  String get nativeInstallerFailed => 'Native installer returned false';
  @override
  String downloadUpdateHttpFailed(int statusCode) => 'Failed to download update: HTTP $statusCode';
  @override
  String get allDownloadCandidatesFailed => 'All download candidates failed';
  @override
  String get p2pApkOnlyAndroidDesktop => 'P2P APK update is only supported on Android / desktop app.';

  // 13. Settings Backup & Protection Health Check
  @override
  String get backupSettingsTitle => 'Settings Backup';
  @override
  String get backupSettingsButton => 'Settings Backup & Restore';
  @override
  String get quickActionBackup => 'Settings Backup';
  @override
  String get backupStatusTitle => 'Backup Status';
  @override
  String backupLastRunLabel(String dateTime) => 'Last backup: $dateTime';
  @override
  String get backupNeverRun => 'No backup created yet';
  @override
  String backupLastFileLabel(String fileName) => 'File: $fileName';
  @override
  String backupFolderLocationLabel(String folder) => 'Folder: $folder';
  @override
  String get backupDefaultFolderName => 'App Backup Folder (Default)';
  @override
  String get backupAutoDailyTitle => 'Daily Automatic Backup';
  @override
  String get backupAutoDailySubtitle =>
      'Automatically backs up paired devices, app limits, bedtime, alarm & Time Bank once per day (keeps last 7 days).';
  @override
  String get backupFolderSectionTitle => 'Backup Folder';
  @override
  String get backupPickFolderButton => 'Choose Folder';
  @override
  String get backupResetFolderButton => 'Use Default';
  @override
  String backupFolderUpdated(String folder) => 'Backup folder set to: $folder';
  @override
  String get backupFolderReset => 'Reset to default app backup folder.';
  @override
  String get backupNowButton => 'Back Up Now';
  @override
  String get backupExportButton => 'Export Copy';
  @override
  String get backupRestoreButton => 'Restore from Backup';
  @override
  String get backupInProgress => 'Creating backup...';
  @override
  String backupSuccessToast(String fileName) => 'Backup saved: $fileName';
  @override
  String backupFailedToast(String error) => 'Backup failed: $error';
  @override
  String get backupExportSuccess => 'Backup copy exported successfully.';
  @override
  String get backupExportCancelled => 'Export cancelled.';
  @override
  String backupExportFailed(String error) => 'Export failed: $error';
  @override
  String get backupRestoreDialogTitle => 'Restore Settings?';
  @override
  String get backupRestoreDialogDesc =>
      'This will replace your local paired devices and saved rules with the contents of this backup.';
  @override
  String backupPreviewFile(String fileName) => 'File: $fileName';
  @override
  String backupPreviewCreatedAt(String dateTime) => 'Created: $dateTime';
  @override
  String backupPreviewAppVersion(String version) => 'App version: v$version';
  @override
  String backupPreviewDevices(int count) =>
      count == 1 ? '1 child device' : '$count child devices';
  @override
  String backupPreviewCategories(int count) =>
      count == 1 ? '1 time category' : '$count time categories';
  @override
  String get backupRestoreConfirmButton => 'Restore Now';
  @override
  String backupRestoreSuccess(int devices, int synced) =>
      'Restored $devices device(s) ($synced synced online).';
  @override
  String get backupRestoreInvalidFile => 'Invalid or unsupported backup file.';
  @override
  String backupRestoreFailed(String error) => 'Restore failed: $error';
  @override
  String get backupOsAutoBackupTitle => 'Android OS Auto Backup Enabled';
  @override
  String get backupOsAutoBackupDesc =>
      'Your app settings are also included in Android\'s built-in device backup when switching phones — with zero external FamilyLink Buddy servers.';
  @override
  String get backupWebFallbackHint =>
      'On this platform, backups are stored locally in app preferences.';
  @override
  String backupLastErrorLabel(String error) => 'Last error: $error';

  @override
  String get protectionHealthTitle => 'Protection Health';
  @override
  String get quickActionProtectionHealth => 'Protection Health';
  @override
  String get healthStatusHealthy => 'All Protections Active';
  @override
  String get healthStatusWarning => 'Recommended Permissions Missing';
  @override
  String get healthStatusCritical => 'Critical Protection Issues';
  @override
  String healthIssuesSummary(int count) =>
      count == 1 ? '1 issue found' : '$count issues found';
  @override
  String healthCriticalBadge(int count) => '$count critical';
  @override
  String healthWarningBadge(int count) =>
      count == 1 ? '1 warning' : '$count warnings';
  @override
  String get healthAllGoodSubtitle =>
      'All core protections and feature permissions on the child tablet are active.';
  @override
  String healthBannerCriticalTitle(int count) => count == 1
      ? 'Protection Alert: 1 critical issue'
      : 'Protection Alert: $count critical issues';
  @override
  String healthBannerWarningTitle(int count) => count == 1
      ? 'Protection Check: 1 item needs attention'
      : 'Protection Check: $count items need attention';
  @override
  String get healthBannerTapToInspect =>
      'Tap to inspect permissions and fix steps';
  @override
  String get healthSectionCritical => 'Critical Protection Checks';
  @override
  String get healthSectionFeatures => 'Feature Permissions & Security';
  @override
  String get healthStatusOkBadge => 'OK';
  @override
  String get healthStatusMissingBadge => 'Missing';
  @override
  String get healthStatusCriticalBadge => 'Critical';
  @override
  String get healthStatusZombieBadge => 'Malfunction';
  @override
  String get healthLoadFailed =>
      'Could not load protection health from the child tablet. Make sure it is online and on the same Wi-Fi.';
  @override
  String healthMetaSummary(int sdkInt, String version) =>
      'Android API $sdkInt • Child app v$version';
  @override
  String get healthCheckAccessibilityTitle => 'Accessibility Protection Service';
  @override
  String get healthCheckAccessibilityZombieHint =>
      'The service is enabled in Android Settings but not responding (zombie state). On the tablet, open Settings → Accessibility → FamilyLink Buddy, turn it OFF and back ON.';
  @override
  String get healthCheckAccessibilityOffHint =>
      'Required for app blocking, time limits, screenshots, and anti-tamper protection. Open the Setup Wizard on the child tablet and enable FamilyLink Buddy in Accessibility.';
  @override
  String get healthCheckUsageAccessTitle => 'Usage Access';
  @override
  String get healthCheckUsageAccessHint =>
      'Required to accurately track active apps and daily screen-time pools. Enable Usage Access for FamilyLink Buddy in the tablet Setup Wizard.';
  @override
  String get healthCheckBatteryOptTitle => 'Battery Optimization Exemption';
  @override
  String get healthCheckBatteryOptHint =>
      'Android may stop protection in the background. Set battery usage to Unrestricted for FamilyLink Buddy on the child tablet.';
  @override
  String get healthCheckBgServiceTitle => 'Background Protection Service';
  @override
  String get healthCheckBgServiceHint =>
      'The local LAN server and protection watcher are not running. Open the FamilyLink Buddy app on the child tablet to restart it.';
  @override
  String get healthCheckOverlayTitle => 'Floating Overlay Permission';
  @override
  String get healthCheckOverlayHint =>
      'Allows displaying the remaining time bubble and lock/pause banners on the tablet.';
  @override
  String get healthCheckExactAlarmsTitle => 'Exact Alarms';
  @override
  String get healthCheckExactAlarmsHint =>
      'Needed so Kid Alarm Clock and Bedtime schedules fire reliably on time.';
  @override
  String get healthCheckFullScreenIntentTitle => 'Full-Screen Alarm Intent';
  @override
  String get healthCheckFullScreenIntentHint =>
      'Allows the Kid Alarm Clock to wake the lock screen when ringing.';
  @override
  String get healthCheckNotificationsTitle => 'Notifications Permission';
  @override
  String get healthCheckNotificationsHint =>
      'Allows foreground service notifications, chat alerts, and limit warnings on the child tablet.';
  @override
  String get healthCheckChatListenerTitle => 'Chat Notification Access';
  @override
  String get healthCheckChatListenerHint =>
      'Needed only if you want to monitor incoming WhatsApp/Telegram/SMS messages.';
  @override
  String get healthCheckDndTitle => 'Do Not Disturb Access';
  @override
  String get healthCheckDndHint =>
      'Allows remote volume and mute controls even when Do Not Disturb is active.';
  @override
  String get healthCheckCameraTitle => 'Camera Permission';
  @override
  String get healthCheckCameraHint =>
      'Needed for remote camera snapshots from the Live Screen tab.';
  @override
  String get healthCheckCallLogTitle => 'Call Logs Permission';
  @override
  String get healthCheckCallLogHint =>
      'Needed only if you want to inspect call history on the child device.';
  @override
  String get healthCheckParentPinTitle => '4-Digit Parent PIN';
  @override
  String get healthCheckParentPinHint =>
      'No Parent PIN is configured yet. Set a 4-digit PIN on the child tablet to prevent tampering with settings.';

  // 14. Household Pause / Homework & Dinner Mode
  @override
  String get householdPauseTitle => 'Household Pause';
  @override
  String get householdPauseSubtitle =>
      'Pause all kids at once for dinner or homework';
  @override
  String householdPauseActiveSummary(int active, int total) =>
      '$active of $total paused';
  @override
  String get pauseModeTitle => 'Pause Mode';
  @override
  String get pauseModeSheetTitle => 'Start Pause / Focus Mode';
  @override
  String get pauseModeSheetSubtitle =>
      'Temporarily pause entertainment apps across selected devices';
  @override
  String get pausePresetLabel => 'Preset';
  @override
  String get pausePresetDinner => 'Dinner';
  @override
  String get pausePresetDinnerChip => 'Dinner (30m)';
  @override
  String get pausePresetHomework => 'Homework';
  @override
  String get pausePresetHomeworkChip => 'Homework (60m)';
  @override
  String get pausePresetCustom => 'Custom';
  @override
  String get pauseDurationLabel => 'Duration (minutes)';
  @override
  String get pauseDurationHint => 'e.g. 30';
  @override
  String get pauseDurationRangeError => 'Enter a duration between 1 and 720 min';
  @override
  String get pauseCustomLabelField => 'Custom Label (optional)';
  @override
  String get pauseCustomLabelHint => 'e.g. Family dinner, Reading time';
  @override
  String get pauseAllowLearningTitle => 'Allow Learning Apps';
  @override
  String get pauseAllowLearningSubtitle =>
      'Keep apps in the Learning category accessible during pause';
  @override
  String get pauseStopAudioTitle => 'Stop Active Audio';
  @override
  String get pauseStopAudioSubtitle =>
      'Pause music, podcasts, and videos immediately';
  @override
  String get pauseTargetScopeLabel => 'Apply To';
  @override
  String get pauseScopeThisChild => 'This child only';
  @override
  String pauseScopeAllChildren(int count) => 'All children ($count)';
  @override
  String get pauseStartButton => 'Start Pause';
  @override
  String get pauseResumeNowButton => 'Resume Now';
  @override
  String get pauseResumeAllButton => 'Resume All';
  @override
  String get pauseQuickCardTitle => 'Quick Pause';
  @override
  String get pauseQuickCardSubtitle =>
      '1-tap Dinner or Homework mode for this tablet';
  @override
  String get quickActionPauseMode => 'Pause / Focus';
  @override
  String pauseBannerTitle(String label) =>
      label.isEmpty ? 'Pause Mode Active' : '$label Pause Active';
  @override
  String pauseRemainingMinutes(int minutes) => '$minutes min remaining';
  @override
  String get pauseLearningAllowedBadge => 'Learning apps allowed';
  @override
  String pauseBadgeLabel(String label, int minutes) =>
      label.isEmpty ? 'Paused · ${minutes}m' : 'Paused ($label) · ${minutes}m';
  @override
  String pauseResultAllSuccess(int succeeded, int total) => total == 1
      ? 'Pause mode activated'
      : 'Paused $succeeded of $total devices';
  @override
  String pauseResultPartial(int succeeded, int total, int failed) =>
      'Paused $succeeded of $total devices ($failed unreachable)';
  @override
  String pauseResultAllFailed(int total) => total == 1
      ? 'Could not pause device (unreachable)'
      : 'Could not pause any devices ($total unreachable)';
  @override
  String resumeResultAllSuccess(int succeeded, int total) => total == 1
      ? 'Device resumed'
      : 'Resumed $succeeded of $total devices';
  @override
  String resumeResultPartial(int succeeded, int total, int failed) =>
      'Resumed $succeeded of $total devices ($failed unreachable)';
  @override
  String get resumeResultAllFailed =>
      'Could not resume device (unreachable)';

  // ===========================================================================
  // ALWAYS-ON WI-FI LOCK & TAMPER ALERTS (#10)
  // ===========================================================================
  @override
  String get quickActionWifiLock => 'Wi-Fi Lock';
  @override
  String get tamperSheetTitle => 'Always-On Wi-Fi Lock';
  @override
  String get tamperWifiLockTitle => 'Lock Wi-Fi & Airplane Mode';
  @override
  String get tamperWifiLockSubtitle =>
      'Require 4-digit Parent PIN to disable Wi-Fi or enable Airplane Mode';
  @override
  String get tamperAutoRecoverTitle => 'Auto-Recover Wi-Fi';
  @override
  String get tamperAutoRecoverSubtitle =>
      'Automatically turn Wi-Fi back on (max once per 60s)';
  @override
  String get tamperExemptionHint =>
      'Mobile Data stays unrestricted. Scheduled bedtime and manual parent Wi-Fi blocks never trigger tamper alerts.';
  @override
  String get tamperEventsTitle => 'Recent tamper events';
  @override
  String get tamperNoEvents => 'No tamper events recorded.';
  @override
  String get tamperAckAllButton => 'Mark all as read';
  @override
  String get tamperEventWifiDisabled => 'Wi-Fi was turned off';
  @override
  String get tamperEventAirplaneMode => 'Airplane Mode was turned on';
  @override
  String get tamperAutoRecoveredBadge => 'Auto-recovered';
  @override
  String tamperDurationSeconds(int seconds) => 'Offline ${seconds}s';
  @override
  String get tamperSyncError =>
      'Could not reach child device. Changes were rolled back.';
  @override
  String tamperBannerTitle(int count) => count == 1
      ? '1 connectivity tamper alert'
      : '$count connectivity tamper alerts';
  @override
  String get tamperBannerTapToInspect => 'Tap to inspect & configure Wi-Fi Lock';
  @override
  String get tamperBannerDismiss => 'Dismiss';

  // ===========================================================================
  // BATTERY TELEMETRY (#1)
  // ===========================================================================
  @override
  String get batteryLabel => 'Battery';
  @override
  String get batteryCharging => 'Charging';
  @override
  String get batteryLow => 'Low battery';
  @override
  String get batteryUnknown => 'Battery --';
  @override
  String batteryPercentLabel(int pct) => '$pct%';
  @override
  String batteryChargingPercentLabel(int pct) => '$pct% charging';

  // ===========================================================================
  // USAGE SUMMARY (#12)
  // ===========================================================================
  @override
  String get usageSummaryTitle => 'Usage Summary';
  @override
  String get usageSummaryPrivacyBadge => '100% Local';
  @override
  String get usagePeriodToday => 'Today';
  @override
  String get usagePeriod7Days => '7 Days';
  @override
  String get usagePeriod30Days => '30 Days';
  @override
  String get usageBaselineTitle => 'Collecting baseline';
  @override
  String get usageBaselineBody =>
      'At least 2 days of usage data are needed to compare trends locally.';
  @override
  String get usageNoData => 'No usage data recorded yet.';
  @override
  String usageSummaryTotalScreenTime(String dur) => '$dur screen time';
  @override
  String usageSummaryDeltaUp(String pct, String period) =>
      '+$pct% vs. $period';
  @override
  String usageSummaryDeltaDown(String pct, String period) =>
      '-$pct% vs. $period';
  @override
  String get usageSummaryDeltaFlat => 'Unchanged vs. prior period';
  @override
  String usageSummaryTopRisingCategory(String cat, String delta) =>
      '$cat is up by $delta';
  @override
  String usageSummaryTopFallingCategory(String cat, String delta) =>
      '$cat is down by $delta';
  @override
  String usageSummaryTopApp(String app, String dur) =>
      'Top app: $app ($dur)';
  @override
  String usageSummaryLimitPressure(String cat, int hits) =>
      '$cat hit its limit $hits×';
  @override
  String usageSummaryBlockedAttempts(int count) =>
      '$count blocked ${count == 1 ? 'attempt' : 'attempts'}';
  @override
  String usageSummaryWeekdayWeekend(String weekdayDur, String weekendDur) =>
      'Mon–Fri avg $weekdayDur · Sat–Sun avg $weekendDur';
  @override
  String usageSummaryPeakTime(String bucketLabel, String pct) =>
      'Peak time: $bucketLabel ($pct%)';
  @override
  String get usageBucketMorning => 'Morning';
  @override
  String get usageBucketAfternoon => 'Afternoon';
  @override
  String get usageBucketEvening => 'Evening';
  @override
  String get usageBucketNight => 'Night';
  @override
  String get usageSummaryRefresh => 'Refresh summary';
  @override
  String get usageSummaryViewCategories => 'View limits';
  @override
  String get usageSummaryViewHistory => 'View history';
  @override
  String usageSummaryLastUpdated(String time) => 'Updated $time';
  @override
  String get usageSummaryOfflineCache => 'Offline cache';

  // ===========================================================================
  // GLANCE WIDGET CARD
  // ===========================================================================
  @override
  String get glanceCardTitle => 'Tablet Glance';
  @override
  String get glanceLastScreenshot => 'Latest screenshot';
  @override
  String get glanceNoScreenshot => 'No screenshot yet';
  @override
  String get glanceCaptureNow => 'Capture';
  @override
  String get glanceCapturing => 'Capturing…';
  @override
  String get glanceOpenGallery => 'Open gallery';
  @override
  String get glanceAudioPlaying => 'Audio playing';
  @override
  String get glanceBedtimeActive => 'Bedtime active';
  @override
  String get glanceOffline => 'Offline';
  @override
  String get glanceOnline => 'Online';

  // ===========================================================================
  // BEDTIME ACTIVITY ALERTS (#22)
  // ===========================================================================
  @override
  String get bedtimeAlertsTitle => 'Bedtime Activity Alerts';
  @override
  String get bedtimeAlertsSubtitle =>
      'Optional local notification if apps stay open during bedtime';
  @override
  String get bedtimeAlertsEnableToggle => 'Enable Bedtime Alerts';
  @override
  String get bedtimeAlertsEnableDesc =>
      'Notify on non-allowed apps immediately and allowed apps after 2 min';
  @override
  String get bedtimeAlertsWifiWarningBanner =>
      'Bedtime Wi-Fi Shutdown is enabled: alerts are logged locally on the tablet and delivered when Wi-Fi reconnects.';
  @override
  String get bedtimeAlertsStatusActiveWindow => 'Monitoring window active';
  @override
  String bedtimeAlertsStatusSnoozed(String until) => 'Snoozed until $until';
  @override
  String get bedtimeAlertsSchoolDaysTitle => 'School Days';
  @override
  String get bedtimeAlertsSchoolDaysRange => 'Mon–Fri';
  @override
  String get bedtimeAlertsWeekendTitle => 'Weekend';
  @override
  String get bedtimeAlertsWeekendRange => 'Sat–Sun';
  @override
  String get bedtimeAlertsStartTime => 'Start';
  @override
  String get bedtimeAlertsEndTime => 'End';
  @override
  String get bedtimeAlertsTonightOverrideTitle => 'Tonight-Only Override';
  @override
  String get bedtimeAlertsTonightOverrideToggle => 'Override bedtime tonight';
  @override
  String get bedtimeAlertsTonightOverrideHint =>
      'Applies only to today and automatically resets tomorrow.';
  @override
  String get bedtimeAlertsHolidayTitle => 'Holiday Schedule';
  @override
  String get bedtimeAlertsHolidayToggle => 'Use holiday hours for date range';
  @override
  String get bedtimeAlertsHolidayStartDate => 'From date';
  @override
  String get bedtimeAlertsHolidayEndDate => 'To date';
  @override
  String get bedtimeAlertsHolidayHint =>
      'Automatically reverts to School/Weekend schedules after the end date.';
  @override
  String get bedtimeAlertsAllowedAppsTitle => 'Allowed Bedtime Apps';
  @override
  String get bedtimeAlertsAllowedAppsSubtitle =>
      'Audio playback with screen off stays quiet; active browsing triggers an alert after 2 min.';
  @override
  String bedtimeAlertsAllowedAppsCount(int count) =>
      count == 1 ? '1 app allowed' : '$count apps allowed';
  @override
  String get bedtimeAlertsAllowedAppsEdit => 'Edit apps';
  @override
  String get bedtimeAlertsAllowedAppsModalTitle => 'Allowed Bedtime Apps';
  @override
  String get bedtimeAlertsAllowedAppsSearchHint => 'Search apps…';
  @override
  String get bedtimeAlertsAllowedAppsEmpty => 'No matching apps found.';
  @override
  String get bedtimeAlertsAllowedAppsAudioBadge => 'Audio';
  @override
  String get bedtimeAlertsAllowedAppsClockNote =>
      'Clock & alarm apps are always exempt during bedtime.';
  @override
  String get bedtimeAlertsSaved => 'Bedtime alert settings saved.';
  @override
  String get bedtimeAlertsSaveFailed => 'Failed to save bedtime alert settings.';
  @override
  String get bedtimeAlertsSnooze5Min => 'Snooze 5 min';
  @override
  String get bedtimeAlertsSnoozedSuccess => 'Alerts snoozed for 5 minutes.';
  @override
  String get bedtimeAlertsSnoozeFailed => 'Could not snooze bedtime alerts.';
  @override
  String get bedtimeAlertsLoadFailed => 'Could not load bedtime alert settings.';
}

/// German localization implementation (Default).
class AppStringsDe extends AppStrings {
  const AppStringsDe();

  @override
  String get languageCode => 'de';

  // 1. General
  @override
  String get appName => 'FamilyLink Buddy Eltern';
  @override
  String get appEdition => 'FamilyLink Buddy – Lokale Edition';
  @override
  String appVersion(String version) => 'Version: $version';
  @override
  String get appArchitecture => 'Architektur: 100% LAN Direct REST / Local-First';
  @override
  String get appCloudNotice => 'Kein Cloud-Zwang, keine Google-Anmeldung erforderlich.';
  @override
  String get language => 'Sprache';
  @override
  String get systemDefault => 'Systemstandard';
  @override
  String get english => 'Englisch';
  @override
  String get german => 'Deutsch';
  @override
  String get cancel => 'Abbrechen';
  @override
  String get delete => 'Löschen';
  @override
  String get confirm => 'Bestätigen';
  @override
  String get save => 'Speichern';
  @override
  String get close => 'Schließen';
  @override
  String get refresh => 'Aktualisieren';
  @override
  String get settings => 'Einstellungen';
  @override
  String get lanLocal => 'LAN Lokal';
  @override
  String get lanDirect => 'LAN Direkt';
  @override
  String get cloudSync => 'Cloud-Sync';
  @override
  String get connected => 'Verbunden';
  @override
  String get online => 'Online';
  @override
  String get offline => 'Offline';
  @override
  String get checking => 'Prüfe...';
  @override
  String get errorPrefix => 'Fehler: ';
  @override
  String get unknown => 'Unbekannt';

  // 2. Device List Screen
  @override
  String get myChildren => 'Meine Kinder';
  @override
  String get refreshTooltip => 'Aktualisieren';
  @override
  String get settingsTooltip => 'Einstellungen';
  @override
  String get unpairDeviceTitle => 'Gerät abkoppeln?';
  @override
  String unpairDeviceConfirm(String name) => 'Möchten Sie das Gerät von $name wirklich abkoppeln?';
  @override
  String get unpair => 'Abkoppeln';
  @override
  String deviceUnpaired(String name) => '$name wurde entkoppelt.';
  @override
  String get appSettingsTitle => 'App-Einstellungen';
  @override
  String get noChildrenPaired => 'Noch keine Kinder gekoppelt';
  @override
  String get noChildrenPairedDesc => 'Koppeln Sie das Gerät Ihres Kindes über das lokale WLAN, um es direkt zu steuern.';
  @override
  String get pairDevice => 'Gerät koppeln';
  @override
  String get localLan => 'Lokal (LAN)';
  @override
  String get timeBankButton => 'Zeitkonto ⏳';
  @override
  String get commsButton => 'Chat 💬';
  @override
  String get unpairTooltip => 'Abkoppeln';
  @override
  String get addChild => 'Kind hinzufügen';
  @override
  String get searchingWifi => 'Suche im WLAN...';
  @override
  String get reconnectDevice => 'Neu verbinden';
  @override
  String reconnectedAtIp(String ip) => 'Wieder verbunden unter $ip';
  @override
  String get deviceNotFoundWifi => 'Gerät im aktuellen WLAN nicht gefunden';

  // 3. Pairing Screen
  @override
  String get pairDeviceTitle => 'Gerät koppeln (LAN / Local)';
  @override
  String get scanQrCodeTitle => 'QR-Code scannen';
  @override
  String get pairChildLocally => 'Kinder-Gerät lokal koppeln';
  @override
  String get pairChildLocallyDesc => 'Koppeln Sie das Gerät Ihres Kindes über WLAN / LAN per IP-Adresse oder QR-Code.';
  @override
  String get invalidQrCode => 'Ungültiger QR-Code. Bitte erneut versuchen.';
  @override
  String connectionFailed(String ip, int port) => 'Verbindung zum Gerät unter $ip:$port fehlgeschlagen (Timeout nach 3s). Bitte WLAN prüfen.';
  @override
  String connectionFailedHint(String ip, int port) => 'Verbindung zu $ip:$port fehlgeschlagen. Bitte prüfen:\n1. Beide Geräte im selben WLAN? (Kein Gast-WLAN)\n2. Im Router \'WLAN-Geräte dürfen untereinander kommunizieren\' aktiviert?\n3. Tablet-App geöffnet?';
  @override
  String deviceNotFoundOnLan(String code) => 'Gerät \'$code\' wurde im lokalen WLAN nicht gefunden. Bitte sicherstellen, dass beide Geräte im selben WLAN sind, oder direkt per IP-Adresse oder QR-Code koppeln.';
  @override
  String get successfullyPaired => 'Erfolgreich gekoppelt!';
  @override
  String get fillAllFields => 'Bitte füllen Sie alle Felder aus.';
  @override
  String pairingFailed(dynamic error) => 'Kopplung fehlgeschlagen: $error';
  @override
  String get enterCodeOrIp => 'Bitte geben Sie den Code oder die IP-Adresse ein.';
  @override
  String get deviceNameLabel => 'Geräte-Name (z.B. Kind Tablet)';
  @override
  String get defaultChildName => 'Kind';
  @override
  String get methodA => 'Methode A: IP-Adresse oder PIN';
  @override
  String get codeOrIpHint => 'z.B. 192.168.1.100 oder Code';
  @override
  String get connect => 'Verbinden';
  @override
  String get methodB => 'Methode B: QR-Code scannen';
  @override
  String get cameraUnavailableTitle => 'Kamera nicht verfügbar';
  @override
  String get cameraUnavailableDesc => 'Kamerazugriff wurde verweigert oder wird in diesem Browser nicht unterstützt. Bitte gib die IP-Adresse oder den 6-stelligen Code des Tablets manuell ein.';
  @override
  String get enterManually => 'Code / IP manuell eingeben';
  @override
  String get webManualPairingHint => 'Webbrowser-Modus: Gib die IP-Adresse oder den 6-stelligen Kopplungscode ein, der auf dem Kind-Tablet angezeigt wird.';
  @override
  String get localEmulatorPairing => 'Lokale Emulator-Kopplung (Auto-Pair)';

  // 4. Volume Control Screen
  @override
  String get volumeControlTitle => 'Lautstärke-Steuerung';
  @override
  String get statusUpdated => 'Status erfolgreich aktualisiert!';
  @override
  String get updateErrorNoResponse => 'Fehler beim Aktualisieren: Keine Antwort vom Gerät. Ist das Kind online?';
  @override
  String get audioPlayingSpotify => 'Audio wird wiedergegeben (z. B. Spotify)';
  @override
  String get activeMediaPlayback => 'Aktive Medienwiedergabe auf dem Tablet';
  @override
  String get stopPlayback => 'Wiedergabe stoppen';
  @override
  String get playbackStopped => 'Medienwiedergabe gestoppt.';
  @override
  String get errorStoppingPlayback => 'Fehler beim Stoppen der Wiedergabe.';
  @override
  String get quickAccess => 'SCHNELLZUGRIFF';
  @override
  String get quickActionAppLimits => 'App-Limits & Sperren';
  @override
  String get quickActionBedtime => 'WLAN-Nachtruhe';
  @override
  String get quickActionScreenshot => 'Live-Screenshot';
  @override
  String get quickActionUpdate => 'WLAN-Update';
  @override
  String get quickActionCalls => 'Anrufverlauf';
  @override
  String get quickActionChats => 'Chat-Nachrichten';
  @override
  String get quickActionAlarmClock => 'Kinder-Wecker';
  @override
  String get mediaVolume => 'Medien-Lautstärke';
  @override
  String get ringtoneVolume => 'Klingelton';
  @override
  String get alarmVolume => 'Wecker-Lautstärke';
  @override
  String get muteAll => 'Alles stumm';
  @override
  String get maxVolume => 'Maximal';
  @override
  String get dashboardTabFocus => 'Fokus';
  @override
  String get dashboardTabOverview => 'Übersicht';
  @override
  String get otherVolumesSection => 'Weitere Lautstärken';
  @override
  String get sectionCommunication => 'Kommunikation';
  @override
  String get sectionTimeAndRules => 'Zeit & Regeln';
  @override
  String get sectionAudioAndSystem => 'Audio & System';
  @override
  String alarmStatusActive(String time) => '$time • Aktiv';
  @override
  String get alarmStatusOff => 'Aus';
  @override
  String get alarmStatusUnknown => '—';
  @override
  String sharedPoolRemainingBadge(String category, int minutes) =>
      '$category: $minutes Min. übrig';
  @override
  String sharedPoolRemainingMinutesOnly(int minutes) => '$minutes Min. übrig';
  @override
  String sharedPoolLimitReached(String category) => '$category: Aufgebraucht';
  @override
  String get backgroundNotificationsTitle => 'Hintergrund-Benachrichtigungen';
  @override
  String get backgroundNotificationsSubtitle =>
      'Im Heim-WLAN sofort über neue Chat-Nachrichten informieren';
  @override
  String get takeScreenshotNow => 'Jetzt aufnehmen';
  @override
  String get headerChatTooltip => 'Familienchat';
  @override
  String get audioControlsShortcut => 'Klingelton, Wecker & Stumm';
  @override
  String get lastSeenNever => 'Keine Verbindungshistorie';
  @override
  String get lastSeenJustNow => 'Gerade eben aktiv';
  @override
  String lastSeenSecondsAgo(int s) => 'Vor $s Sek. aktiv';
  @override
  String lastSeenMinutesAgo(int m) => 'Vor $m Min. aktiv';
  @override
  String lastSeenHoursAgo(int h) => 'Vor $h Std. aktiv';
  @override
  String lastSeenDaysAgo(int d) => 'Vor $d Tagen aktiv';
  @override
  String get p2pUpdateTitle => 'P2P WLAN-Update';
  @override
  String get p2pUpdateDesc => 'Aktualisiere die Kinder-App blitzschnell direkt über das lokale Heimnetzwerk ohne Internet-Download auf dem Zielgerät.';
  @override
  String get childIpLabel => 'IP-Adresse des Kindes (Port 8085)';
  @override
  String get childIpHint => 'z.B. 192.168.1.100';
  @override
  String get apkFileLabel => 'APK-Datei (Gerät / Google Drive)';
  @override
  String get apkFileHint => 'Pfad zur APK oder Button unten nutzen';
  @override
  String get selectApkTooltip => 'APK von Gerät oder Google Drive wählen';
  @override
  String get selectingFile => 'Wähle Datei...';
  @override
  String get selectApkButton => 'APK auswählen (Gerät / Google Drive)';
  @override
  String get unknownSize => 'Unbekannte Größe';
  @override
  String apkSelected(String name, String size) => 'APK ausgewählt: $name ($size)';
  @override
  String filePickError(dynamic error) => 'Fehler bei Dateiauswahl: $error';
  @override
  String get enterChildIp => 'Bitte geben Sie die IP-Adresse des Kinder-Geräts ein.';
  @override
  String get preparingTransfer => 'Bereite Übertragung vor...';
  @override
  String get noValidApk => 'Keine gültige APK vorhanden. Bitte wählen Sie eine APK-Datei über "APK auswählen" aus.';
  @override
  String sendingApkWifi(String ip) => 'Sende APK per WLAN an $ip:8085...';
  @override
  String wifiTransferProgress(int percent) => 'WLAN-Übertragung: $percent%';
  @override
  String get updateSuccess => 'Update erfolgreich übertragen! Installation gestartet.';
  @override
  String get transferring => 'Übertrage...';
  @override
  String get transferUpdate => 'Update übertragen';
  @override
  String get updatesTitle => 'App-Aktualisierungen';
  @override
  String get checkForUpdates => 'Nach Updates suchen';
  @override
  String updateAvailable(String version) => 'Neue Version verfügbar: $version';
  @override
  String get upToDate => 'Die App ist auf dem neuesten Stand';
  @override
  String get downloadAndInstall => 'Herunterladen & Installieren';
  @override
  String downloadingUpdate(int percent) => 'Update wird heruntergeladen: $percent%';
  @override
  String get updateParentApp => 'Eltern-App aktualisieren';
  @override
  String get updateChildApp => 'Kinder-Tablet aktualisieren';
  @override
  String get updateError => 'Update konnte nicht heruntergeladen werden';
  @override
  String get checkingForUpdates => 'Suche nach Updates...';
  @override
  String get releaseNotes => 'Versionshinweise';
  @override
  String currentVersionLabel(String version) => 'Aktuelle Version: $version';
  @override
  String latestVersionLabel(String version) => 'Neueste Version: $version';
  @override
  String get pushedToChildSuccess => 'Update an Kinder-Tablet gesendet! Wird installiert...';
  @override
  String get parentAppUpdated => 'Installation wird gestartet...';
  @override
  String get installPermissionRequired => "Installationsberechtigung erforderlich. Bitte aktiviere 'Aus dieser Quelle zulassen' in den Einstellungen und tippe erneut auf Aktualisieren.";
  @override
  String get installFailed => "Installation konnte nicht gestartet werden.";
  @override
  String get downloadFailed => 'Update-Datei konnte nicht heruntergeladen werden';
  @override
  String get p2pTransferFailed => 'Update-Übertragung an das Tablet über WLAN fehlgeschlagen';
  @override
  String get triggerTabletDownload => 'Direkt auf dem Tablet herunterladen';
  @override
  String get tabletDownloadTriggered => 'Update-Download auf dem Tablet gestartet';
  @override
  String get webManualDownloadNotice => 'Bitte lade die neueste Release-APK von GitHub herunter:';

  // 5. Screenshot Screen
  @override
  String get liveScreenTitle => 'Live-Bildschirm';
  @override
  String screenshotNotReceived(String error) => 'Screenshot konnte nicht empfangen werden: $error';
  @override
  String cameraPhotoNotReceived(String error) => 'Kamera-Foto konnte nicht aufgenommen werden: $error';
  @override
  String get screenshotDeleted => 'Screenshot gelöscht.';
  @override
  String errorDeletingScreenshot(String? error) => error != null && error.isNotEmpty ? 'Fehler beim Löschen: $error' : 'Screenshot konnte nicht gelöscht werden.';
  @override
  String get screenshotNotDeleted => 'Screenshot konnte nicht gelöscht werden.';
  @override
  String get invalidImageFormat => 'Bildformat ungültig';
  @override
  String get imageLoadError => 'Bilddaten konnten nicht geladen werden';
  @override
  String get closeAppTitle => 'App beenden?';
  @override
  String closeAppConfirm(String app) => 'App \'$app\' beenden? Das Gerät des Kindes kehrt sofort zum Startbildschirm zurück.';
  @override
  String get closeAppButton => 'App beenden';
  @override
  String appClosed(String app) => 'App \'$app\' wurde beendet.';
  @override
  String get appCloseFailed => 'App konnte nicht beendet werden. Ist das Gerät erreichbar?';
  @override
  String get lockTabletTitle => 'Tablet-Bildschirm sperren?';
  @override
  String get lockTabletConfirm => 'Möchtest du den Bildschirm des Tablets jetzt sofort ausschalten und sperren?';
  @override
  String get lockNow => 'Jetzt sperren';
  @override
  String get tabletLocked => 'Tablet-Bildschirm wurde gesperrt.';
  @override
  String get tabletLockFailed => 'Bildschirm konnte nicht gesperrt werden. Ist das Gerät online?';
  @override
  String get deleteScreenshotTitle => 'Screenshot löschen?';
  @override
  String deleteScreenshotConfirm(String dt) => 'Möchtest du diese Aufnahme ($dt) wirklich löschen?';
  @override
  String get deleteAllScreenshotsTitle => 'Alle Screenshots löschen?';
  @override
  String deleteAllScreenshotsConfirm(int count) => 'Möchtest du alle $count Aufnahmen wirklich unwiderruflich löschen? Diese Aktion kann nicht rückgängig gemacht werden.';
  @override
  String get deleteAll => 'Alle löschen';
  @override
  String get allScreenshotsDeleted => 'Alle Screenshots wurden gelöscht.';
  @override
  String errorDeletingAllScreenshots(String? error) => error != null && error.isNotEmpty ? 'Fehler beim Löschen aller Screenshots: $error' : 'Screenshots konnten nicht gelöscht werden.';
  @override
  String get cameraLabel => 'Kamera:';
  @override
  String get frontCamera => 'Frontkamera (Standard)';
  @override
  String get backCamera => 'Rückkamera';
  @override
  String get frontCameraShort => 'Frontkamera';
  @override
  String get backCameraShort => 'Rückkamera';
  @override
  String get flashOff => 'Blitz: Aus';
  @override
  String get screenshotSuccess => 'Screenshot erfolgreich empfangen!';
  @override
  String get cameraSuccess => 'Kamera-Foto erfolgreich aufgenommen!';
  @override
  String get running => 'Läuft...';
  @override
  String get captureScreenshot => 'Screenshot';
  @override
  String get takeCameraPhoto => 'Kamera-Foto aufnehmen';
  @override
  String get locking => 'Wird gesperrt...';
  @override
  String get lockScreen => 'Bildschirm sperren';
  @override
  String get firestorePermissionDenied => 'Verbindungs- / Berechtigungs-Hinweis';
  @override
  String get securityRulesUpdateRequired => 'Lokales Netzwerk & Bedienungshilfen prüfen';
  @override
  String get firestorePermissionHelp => 'Keine Verbindung zum Kinder-Tablet über LAN. Bitte prüfe:';
  @override
  String get localFirstDiagnosisTitle => 'Verbindungs- / Berechtigungs-Hinweis';
  @override
  String get localFirstDiagnosisHelp => 'Keine Verbindung zum Kinder-Tablet über LAN. Bitte prüfe:';
  @override
  String get localFirstDiagnosisSteps => '1. Beide Geräte sind im selben WLAN verbunden.\n2. Tablet-Bildschirm ist an und entsperrt.\n3. Bedienungshilfen-Dienst ist in den Tablet-Einstellungen aktiviert.';
  @override
  String get accessibilityServiceRequired => 'Screenshot fehlgeschlagen: Auf dem Kinder-Gerät muss der Bedienungshilfen-Dienst (Accessibility) aktiviert sein.';
  @override
  String get screenshotTimeoutError => 'Zeitüberschreitung beim Screenshot. Stelle sicher, dass das Kinder-Tablet wach, entsperrt und im selben WLAN ist, und versuche es erneut.';
  @override
  String get cameraTimeoutError => 'Zeitüberschreitung beim Kamera-Foto. Stelle sicher, dass das Kinder-Tablet wach, entsperrt und im selben WLAN ist, und versuche es erneut.';
  @override
  String get noScreenshotYet => 'Noch kein Screenshot vorhanden';
  @override
  String get noScreenshotDesc => 'Tippe auf den Button oben, um den aktuellen Bildschirm des Kindes in Echtzeit abzurufen.';
  @override
  String get cameraBackLabel => '📷 Rück-Kamera';
  @override
  String get cameraFrontLabel => '📷 Front-Kamera';
  @override
  String get screenLabel => '📱 Bildschirm';
  @override
  String get zoom => 'Vergrößern';
  @override
  String activeApp(String app) => 'Aktive App: $app';
  @override
  String get closingApp => 'Wird beendet...';
  @override
  String get closeAppImmediate => 'App sofort beenden';
  @override
  String get lockingTablet => 'Wird gesperrt...';
  @override
  String get lockTablet => 'Tablet sperren';
  @override
  String historyCount(int count) => 'Verlauf ($count)';
  @override
  String get deletingAll => 'Wird gelöscht...';
  @override
  String get newBadge => 'NEU';

  // 6. App Limits Screen
  @override
  String get appLimitsTitle => 'App-Limits & Sperren';
  @override
  String appBlockedInstant(String name) => '„$name“ wurde sofort gesperrt.';
  @override
  String appUnblocked(String name) => '„$name“ wurde entsperrt.';
  @override
  String get blacklistSyncFailed =>
      'Gerät nicht erreichbar. App-Sperre nicht geändert.';
  @override
  String bonusAdded(int min, String category) => '+$min Min. Bonus für „$category“ hinzugefügt!';
  @override
  String get bonusSyncFailed => 'Bonus konnte nicht synchronisiert werden.';
  @override
  String categorySaved(String name) => 'Kategorie „$name“ erfolgreich gespeichert.';
  @override
  String get categorySaveFailed => 'Kategorie konnte nicht gespeichert werden.';
  @override
  String get deleteCategoryTitle => 'Kategorie löschen?';
  @override
  String deleteCategoryConfirm(String name) => 'Möchtest du die Kategorie „$name“ wirklich entfernen? Die zugewiesenen Apps haben dann kein gemeinsames Gruppen-Limit mehr.';
  @override
  String categoryDeleted(String name) => 'Kategorie „$name“ gelöscht.';
  @override
  String get categoryDeleteFailed => 'Kategorie konnte nicht gelöscht werden.';
  @override
  String tabBlacklist(int count) => 'Sofort-Sperre ($count)';
  @override
  String tabCategories(int count) => 'Zeit-Kategorien ($count)';
  @override
  String get blacklistBanner => 'Apps in dieser Liste werden auf dem Tablet sofort blockiert und schließen sich automatisch beim Öffnen.';
  @override
  String blockedApps(int count) => 'Blockierte Apps ($count)';
  @override
  String get blockApp => 'App sperren';
  @override
  String get noAppsBlocked => 'Keine Apps gesperrt';
  @override
  String get noAppsBlockedDesc => 'Derzeit sind keine Apps komplett gesperrt. Sperre hier gezielt unerwünschte Spiele oder Apps.';
  @override
  String get addAppToBlacklist => 'App zur Sperrliste hinzufügen';
  @override
  String get statusBlocked => 'Gesperrt';
  @override
  String get unblock => 'Entsperren';
  @override
  String timeCategoriesHeader(int count) => 'Zeit-Kategorien ($count)';
  @override
  String get newCategory => 'Neue Kategorie';
  @override
  String get noCategoriesYet => 'Noch keine Zeit-Kategorien';
  @override
  String get noCategoriesDesc => 'Erstelle Gruppen wie „Spiele“ oder „Videos“ mit gemeinsamem Tageslimit und Bonusminuten.';
  @override
  String get createFirstCategory => 'Erste Kategorie anlegen';
  @override
  String get dailyLimit => 'Tageslimit';
  @override
  String get bonusToday => 'Bonus heute';
  @override
  String get assignedApps => 'Zugewiesene Apps';
  @override
  String get noAppsInGroup => 'Noch keine Apps in dieser Gruppe';
  @override
  String get add15MinBonus => '+15 Min.';
  @override
  String get add30MinBonus => '+30 Min.';
  @override
  String get reduce15Min => '-15 Min.';
  @override
  String timeAdjusted(int min, String category) => min >= 0
      ? '+$min Min. Bonus für „$category“ hinzugefügt!'
      : '${min.abs()} Min. bei „$category“ abgezogen.';
  @override
  String get sharedDailyPool => 'Gesamt-Zeitpool';
  @override
  String get sharedPoolHint =>
      'Alle Apps dieser Kategorie teilen sich diesen gemeinsamen Tages-Zeitpool.';
  @override
  String get perAppCapLabel => 'App-Einzellimit';
  @override
  String get noPerAppCap => 'Kein Extra-Limit';
  @override
  String perAppMaxMinutes(int min) => '$min Min. max';
  @override
  String perAppUsageCap(int used, int cap) => '$used / $cap Min. max';
  @override
  String perAppUsageOnly(int used) => '$used Min.';
  @override
  String get limitReached => 'Limit erreicht';
  @override
  String minutesRemaining(int min) => '$min Min. verbleibend';
  @override
  String usedOfAllowedToday(int used, int allowed) =>
      '$used von $allowed Min. heute genutzt';
  @override
  String moreAppsCount(int count) => '+$count weitere';
  @override
  String selectedAppsCount(int count) => '$count ausgewählt';
  @override
  String get categoriesBannerText =>
      'Gemeinsame Zeit-Pools für App-Gruppen. Wenn das Tageslimit (oder ein App-Einzellimit) erreicht ist, pausiert das Tablet die Apps.';
  @override
  String bonusPositiveBadge(int min) => '+${min}m Bonus';
  @override
  String bonusNegativeBadge(int min) => '${min}m';
  @override
  String get editCategory => 'Kategorie bearbeiten';
  @override
  String get newTimeCategory => 'Neue Zeit-Kategorie';
  @override
  String get categoryNameLabel => 'Kategorie-Name (z.B. Spiele)';
  @override
  String get categoryNameValidator => 'Bitte einen Namen eingeben';
  @override
  String get dailyLimitMinutesLabel => 'Tageslimit in Minuten';
  @override
  String get validNumberValidator => 'Bitte eine gültige Zahl eingeben';
  @override
  String get selectAppsForCategory => 'Apps für diese Kategorie auswählen:';
  @override
  String get noInstalledAppsFound => 'Keine Apps gefunden (oder Kinder-Tablet offline)';
  @override
  String get searchApps => 'Apps durchsuchen...';
  @override
  String get saveCategoryButton => 'Kategorie speichern';
  @override
  String appUnblockConfirm(String name) => 'Möchtest du „$name“ wirklich entsperren?';
  @override
  String get tabAppHistory => 'Historie';
  @override
  String get appHistoryTitle => 'App-Öffnungsverlauf';
  @override
  String get appHistorySubtitle => 'App-Starts der letzten 5 Tage auf diesem Tablet';
  @override
  String get noAppHistory => 'Keine App-Aktivitäten in den letzten 5 Tagen aufgezeichnet.';
  @override
  String get availableApps => 'Verfügbare Apps auf dem Tablet';
  @override
  String get availableAppsDesc => 'Tippe auf Sperren, um eine App direkt zu blockieren.';
  @override
  String get searchAvailableApps => 'Verfügbare Apps filtern...';
  @override
  String get switchKid => 'Kind wechseln';
  @override
  String get addKid => 'Kind hinzufügen';
  @override
  String globalTimeBankDeltaBanner(int deltaMin) => deltaMin >= 0
      ? 'Zeitkonto-Bonus heute aktiv: +$deltaMin Min. auf alle Zeit-Pools'
      : 'Zeitkonto-Abzug heute aktiv: $deltaMin Min. auf alle Zeit-Pools';
  @override
  String globalTimeBankBadge(int deltaMin) =>
      deltaMin >= 0 ? '+${deltaMin}m Zeitkonto' : '${deltaMin}m Zeitkonto';
  @override
  String get customPoolLimitLabel => 'Eigenes Pool-Limit (Min.)';
  @override
  String get customPerAppCapLabel => 'Eigenes App-Limit (Min.)';
  @override
  String get customOption => 'Eigene Zeit...';
  @override
  String get enterMinutesRangeValidator => '1 bis 1440 Min. eingeben';
  @override
  String perAppCapExceedsPoolWarning(int cap, int pool) =>
      'Hinweis: App-Limit ($cap Min.) liegt über dem Pool ($pool Min.); effektiv max. $pool Min.';
  @override
  String get showAllApps => 'Alle zeigen';
  @override
  String get showFewerApps => 'Weniger';
  @override
  String get allowedTimeWindowLabel => 'Erlaubter Zeitraum';
  @override
  String get allowedTimeWindowToggleHint =>
      'Nutzung auf bestimmte Uhrzeiten beschränken';
  @override
  String get allowedTimeStart => 'Von';
  @override
  String get allowedTimeEnd => 'Bis';
  @override
  String get allowedTimeWindowInvalidEqual =>
      'Start- und Endzeit dürfen nicht gleich sein.';
  @override
  String get outsideAllowedWindowBadge => 'Außerhalb der Spielzeit';
  @override
  String allowedWindowBadge(String window) => 'Erlaubt: $window';
  @override
  String formatMinutes(int minutes) {
    if (minutes <= 0) return '0 Min.';
    if (minutes < 60) return '$minutes Min.';
    final hours = minutes ~/ 60;
    final remainder = minutes % 60;
    if (remainder == 0) {
      return hours == 1 ? '1 Std.' : '$hours Std.';
    }
    return '$hours Std. $remainder Min.';
  }
  @override
  String minuteChipLabel(int minutes) => '$minutes Min.';
  @override
  String get scheduleModeLabel => 'Tagesplan';
  @override
  String get scheduleModeEveryDay => 'Jeden Tag';
  @override
  String get scheduleModeWeekdayWeekend => 'Mo–Fr & Sa–So';
  @override
  String get scheduleModeCustom => 'Individuell';
  @override
  String get weekdaysRangeLabel => 'Mo–Fr (Wochentage)';
  @override
  String get weekendRangeLabel => 'Sa–So (Wochenende)';
  @override
  String get enterMinutesRangeZeroValidator => '0 bis 1440 Min. eingeben';
  @override
  String get blockedDayZeroHint =>
      '0 Min. = ganzen Tag gesperrt (Bonuszeit weiterhin möglich)';
  @override
  String get dayOffBadge => 'Aus';
  @override
  String get blockedTodayBadge => 'Heute gesperrt';
  @override
  String categoryScheduleWeekdayWeekendSummary(
    int weekdayMinutes,
    int weekendMinutes,
  ) =>
      'Mo–Fr: ${minuteChipLabel(weekdayMinutes)} · Sa–So: ${minuteChipLabel(weekendMinutes)}';
  @override
  String dayFullName(int isoWeekday) {
    switch (isoWeekday) {
      case 1:
        return 'Montag';
      case 2:
        return 'Dienstag';
      case 3:
        return 'Mittwoch';
      case 4:
        return 'Donnerstag';
      case 5:
        return 'Freitag';
      case 6:
        return 'Samstag';
      case 7:
        return 'Sonntag';
      default:
        return '$isoWeekday';
    }
  }

  // 7. Bedtime Schedule Screen
  @override
  String get bedtimeTitle => 'WLAN-Nachtruhe';
  @override
  String get scheduleSaved => 'WLAN-Zeitplan erfolgreich gespeichert';
  @override
  String get scheduleSaveFailed => 'Zeitplan konnte nicht gespeichert werden';
  @override
  String get wifiBlockedInstant => 'WLAN wurde sofort gesperrt';
  @override
  String get wifiUnblockedInstant => 'WLAN wurde wieder freigegeben';
  @override
  String get wifiToggleFailed => 'WLAN konnte nicht umgeschaltet werden';
  @override
  String get setBedtime => 'Schlafenszeit festlegen';
  @override
  String get setWakeupTime => 'Aufstehzeit festlegen';
  @override
  String get apply => 'Übernehmen';
  @override
  String get wifiBlockedStatus => 'WLAN ist gesperrt';
  @override
  String get wifiActiveStatus => 'WLAN ist aktiv';
  @override
  String get wifiBlockedDesc => 'Die WLAN-Verbindung des Kindergeräts ist derzeit blockiert.';
  @override
  String get wifiActiveDesc => 'Das Kind hat uneingeschränkten Zugriff auf das WLAN-Netzwerk.';
  @override
  String get turnWifiOnNow => 'WLAN jetzt einschalten';
  @override
  String get turnWifiOffNow => 'WLAN jetzt ausschalten';
  @override
  String get autoControlBedtime => 'WLAN-Nachtruhe automatisch steuern';
  @override
  String get autoControlBedtimeDesc => 'WLAN zu festgelegten Uhrzeiten kappen';
  @override
  String get scheduleTimes => 'Uhrzeiten';
  @override
  String get bedtimeOff => 'Schlafenszeit (WLAN Aus)';
  @override
  String get wakeupOn => 'Aufstehzeit (WLAN An)';
  @override
  String get activeWeekdays => 'Aktive Wochentage';
  @override
  String get schoolDaysPreset => 'Schultage (Mo–Fr)';
  @override
  String get everyDayPreset => 'Jeden Tag';
  @override
  String get dayMo => 'Mo';
  @override
  String get dayDi => 'Di';
  @override
  String get dayMi => 'Mi';
  @override
  String get dayDo => 'Do';
  @override
  String get dayFr => 'Fr';
  @override
  String get daySa => 'Sa';
  @override
  String get daySo => 'So';
  @override
  String get daysSummaryNoDays => 'Keine Tage';
  @override
  String get daysSummaryEveryDay => 'Jeden Tag';
  @override
  String get daysSummarySchoolDays => 'Schultage (Mo–Fr)';
  @override
  String get daysSummaryMonToFri => 'Montag – Freitag';
  @override
  String get daysSummaryWeekend => 'Wochenende (Fr–Sa)';
  @override
  String get timeUnit => ' Uhr';

  // 8. Time Bank Screens
  @override
  String get timeBankTitle => 'Zeitkonto';
  @override
  String get awardCoinsTitle => 'Coins vergeben ⏳';
  @override
  String get quickSelect => 'Schnellauswahl:';
  @override
  String get reasonLabel => 'Grund (z.B. 30 Min gelesen)';
  @override
  String get enterReasonValidator => 'Bitte einen Grund eingeben';
  @override
  String get selectIcon => 'Symbol wählen:';
  @override
  String get awardButton => 'Vergeben ✓';
  @override
  String coinsAwarded(int count) => '$count Coins erfolgreich vergeben!';
  @override
  String get activated => 'Aktiviert';
  @override
  String get deactivated => 'Deaktiviert';
  @override
  String get visibleForChild => 'Sichtbar für Kind';
  @override
  String get hiddenForChild => 'Versteckt für Kind';
  @override
  String get timeCoins => 'Time Coins ⏳';
  @override
  String get awardCoins => 'Coins vergeben';
  @override
  String get addTimeBonus => '+ Zeit / Bonus';
  @override
  String get reduceTime => '- Zeit abziehen';
  @override
  String get reduceTimeTitle => 'Zeit abziehen ⏳';
  @override
  String get applyDeductionButton => 'Abziehen ✓';
  @override
  String timeReduced(int count) => '$count Min. erfolgreich abgezogen!';
  @override
  String get timeBankSyncFailed =>
      'Gerät nicht erreichbar. Änderung nicht gespeichert.';
  @override
  String get todayImpactTitle => 'Auswirkung auf heutige Bildschirmzeit';
  @override
  String todayImpactPositive(int min) => '+$min Min. heute aktiviert';
  @override
  String todayImpactNegative(int min) => '$min Min. weniger Zeit heute';
  @override
  String get todayImpactNeutral => 'Heute keine Coins aktiviert';
  @override
  String get targetCategoryLabel => 'Gilt für Zeit-Kategorie';
  @override
  String get allOverallTimeOption => 'Alle / Gesamtzeit';
  @override
  String get reduceReasonLabel => 'Grund (z.B. Aufgaben nicht erledigt)';
  @override
  String get tasksAndRewards => 'Aufgaben & Bel.';
  @override
  String get pendingClaims => 'Offene Auszahlungen';
  @override
  String costCoins(int cost) => 'Kosten: $cost Coins ⏳';
  @override
  String get doneButton => 'Erledigt ✓';
  @override
  String rewardFulfilled(String title) => 'Belohnung "$title" freigegeben.';
  @override
  String get todayActivity => 'Aktivitäten von heute';
  @override
  String get historyButton => 'Verlauf 📊';
  @override
  String get noTransactionsToday => 'Heute noch keine Buchungen.';
  @override
  String get timeBankSettingsTitle => 'Einstellungen';
  @override
  String get timeBankSettingsInfo => 'Richten Sie hier das Belohnungssystem ein. Das Kind verdient Coins für Aufgaben und kann diese gegen Belohnungen eintauschen.';
  @override
  String get enableTimeBank => 'Zeitkonto aktivieren';
  @override
  String get enableTimeBankDesc => 'Schaltet das Münzsystem und das Eintragen von Transaktionen/Aufgaben frei.';
  @override
  String get visibleToChildTitle => 'Für Kind sichtbar';
  @override
  String get visibleToChildDesc => 'Wenn diese Option aktiviert ist, kann das Kind sein Guthaben, Aufgaben und den Shop in der eigenen App einsehen. Wenn sie deaktiviert ist, bleibt das Feature für das Kind komplett unsichtbar.';
  @override
  String get activityHistoryTitle => 'Aktivitätsverlauf';
  @override
  String get todayFilter => 'Heute';
  @override
  String get weekFilter => 'Woche';
  @override
  String get monthFilter => 'Monat';
  @override
  String get earned => 'Verdient';
  @override
  String get spent => 'Aktiviert / Ausgegeben';
  @override
  String get noActivitiesPeriod => 'Keine Aktivitäten in diesem Zeitraum.';
  @override
  String get tasksAndRewardsTitle => 'Aufgaben & Belohnungen';
  @override
  String get createTaskTitle => 'Neue Aufgabe erstellen';
  @override
  String get taskTitleLabel => 'Titel (z.B. Zimmer aufräumen)';
  @override
  String get enterTitleValidator => 'Bitte einen Titel eingeben';
  @override
  String get rewardCoinsLabel => 'Belohnung (Coins)';
  @override
  String get withTimerMinutes => 'Mit Timer (Minuten):';
  @override
  String get durationMinutesLabel => 'Dauer in Minuten';
  @override
  String get enterMinutesValidator => 'Bitte eine gültige Minutenzahl eingeben';
  @override
  String get addButton => 'Hinzufügen';
  @override
  String get createRewardTitle => 'Neue Belohnung erstellen';
  @override
  String get rewardTitleLabel => 'Titel (z.B. 1 Std. Minecraft)';
  @override
  String get costCoinsLabel => 'Kosten (Coins)';
  @override
  String get tasksTab => 'Aufgaben 🌟';
  @override
  String get rewardsTab => 'Belohnungen 🎁';
  @override
  String get noTasksYet => 'Noch keine Aufgaben erstellt.';
  @override
  String get addTaskButton => 'Aufgabe hinzufügen';
  @override
  String timerTaskSubtitle(int dur, int rew) => 'Timer: $dur Min | +$rew Coins';
  @override
  String instantTaskSubtitle(int rew) => 'Direkt | +$rew Coins';
  @override
  String get noRewardsYet => 'Noch keine Belohnungen erstellt.';
  @override
  String get addRewardButton => 'Belohnung hinzufügen';
  @override
  String get customMinutesLabel => 'Eigene Minuten (1–1440)';
  @override
  String get quickReasonsLabel => 'Schnellauswahl Grund:';
  @override
  List<String> get bonusReasonPresets => const [
        '30 Min. gelesen',
        'Zimmer aufgeräumt',
        'Hausaufgaben erledigt',
        'Im Haushalt geholfen',
      ];
  @override
  List<String> get deductReasonPresets => const [
        'Aufgaben nicht erledigt',
        'Zeit überschritten',
        'Zu spät ins Bett',
        'Regel verletzt',
      ];
  @override
  String get timeBankExtensionHint =>
      '1 Time Coin = 1 Min. Bildschirmzeit. Gutgeschriebene Coins bleiben über Tage im Konto gespeichert, bis dein Kind sie selbst für heute aktiviert.';
  @override
  String targetCategoryTag(String name) => 'Pool: $name';
  @override
  String get overallTimeTag => 'Alle Pools';
  @override
  String get coinActivationBadge => 'Heute aktiviert';
  @override
  String get manualAwardBadge => 'Gutgeschrieben';
  @override
  String get manualDeductBadge => 'Abgezogen';

  // 9. Comms Screen
  @override
  String get walkieTalkieTitle => 'Chat';
  @override
  String get missedCallTitle => 'Verpasste Chat-Nachricht';
  @override
  String get channelSimulatedActive => 'Simulierter Kanal Aktiv';
  @override
  String get channelReady => 'Kanal Bereit';
  @override
  String get holdToTalk => 'DRÜCKEN & HALTEN';
  @override
  String get talking => 'SPRECHEN...';
  @override
  String get audioStreaming => '🎙️ Audio wird übertragen...';
  @override
  String get walkieTalkieRules => 'CHAT-REGELN';
  @override
  String get autoPlayVoiceTitle => 'Direkt beim Kind abspielen';
  @override
  String get autoPlayVoiceSubtitle => 'Audio wird sofort über Lautsprecher abgespielt ohne anzuklopfen.';
  @override
  String get childCanInitiateTitle => 'Kind darf Anruf starten';
  @override
  String get childCanInitiateSubtitle => 'Erlaubt dem Kind, den Chat über sein Widget zu starten.';
  @override
  String get devicesTitle => 'Geräte';
  @override
  String get quickActionWalkieTalkie => 'Chat';
  @override
  String get chatInputHint => 'Nachricht schreiben...';
  @override
  String get recordingLabel => 'Aufnahme läuft...';
  @override
  String get tapMicToRecord => 'Mikrofon antippen für Sprachnachricht';
  @override
  String get deleteMessageTitle => 'Nachricht löschen?';
  @override
  String get deleteMessageConfirm => 'Möchtest du diese Nachricht wirklich auf beiden Geräten löschen?';
  @override
  String get messageDeleted => 'Nachricht gelöscht.';
  @override
  String get voiceMessageLabel => 'Sprachnachricht';
  @override
  String get noFamilyMessagesTitle => 'Noch keine Nachrichten';
  @override
  String get noFamilyMessagesSubtitle => 'Sende eine Text- oder Sprachnachricht direkt über das lokale WLAN an das Tablet deines Kindes.';
  @override
  String get micPermissionRequired => 'Mikrofon-Berechtigung erforderlich, um Sprachnachrichten aufzunehmen.';
  @override
  String get recordingTooShort => 'Aufnahme zu kurz. Bitte etwas länger aufnehmen.';
  @override
  String get sendFailed => 'Nachricht konnte nicht gesendet werden. Ist das Tablet online?';
  @override
  String get deleteFailed => 'Nachricht konnte nicht gelöscht werden.';
  @override
  String get editMessage => 'Nachricht bearbeiten';
  @override
  String get editMessageHint => 'Nachricht bearbeiten...';
  @override
  String get editedLabel => 'bearbeitet';
  @override
  String get reactToMessage => 'Reagieren';
  @override
  String get editFailed => 'Nachricht konnte nicht bearbeitet werden.';
  @override
  String get reactFailed => 'Reaktion konnte nicht aktualisiert werden.';
  @override
  String unreadMessagesBadge(int count) =>
      count == 1 ? '1 neue Nachricht' : '$count neue Nachrichten';
  @override
  String newChatMessageFrom(String name) => 'Neue Nachricht von $name';
  @override
  String get newVoiceMessageNotification => 'Neue Sprachnachricht';
  @override
  String get chatReceiptSent => 'Gesendet';
  @override
  String get chatReceiptDelivered => 'Zugestellt';
  @override
  String get chatReceiptRead => 'Gelesen';

  // 10. Call History & Chat Messages
  @override
  String get callHistoryTitle => 'Anrufprotokoll';
  @override
  String get chatMessagesTitle => 'Chat-Nachrichten';
  @override
  String get allCalls => 'Alle';
  @override
  String get incomingCalls => 'Eingehend';
  @override
  String get outgoingCalls => 'Ausgehend';
  @override
  String get missedCalls => 'Verpasst';
  @override
  String get allApps => 'Alle Apps';
  @override
  String get appWhatsApp => 'WhatsApp';
  @override
  String get appSms => 'SMS / Nachrichten';
  @override
  String get appTelegram => 'Telegram';
  @override
  String get appSignal => 'Signal';
  @override
  String get syncNow => 'Jetzt synchronisieren';
  @override
  String get syncing => 'Synchronisiere...';
  @override
  String get syncSuccess => 'Protokolle erfolgreich synchronisiert';
  @override
  String get syncFailed => 'Synchronisierung fehlgeschlagen';
  @override
  String get noCallsFound => 'Keine Anrufe gefunden';
  @override
  String get noChatsFound => 'Keine Chat-Nachrichten gefunden';
  @override
  String get searchCallsPlaceholder => 'Nach Name oder Nummer suchen...';
  @override
  String get searchChatsPlaceholder => 'Nachrichten oder Kontakte suchen...';
  @override
  String callDurationFormat(int seconds) {
    if (seconds <= 0) return '0 Sek.';
    final m = seconds ~/ 60;
    final s = seconds % 60;
    if (m > 0) {
      return s > 0 ? '$m Min. $s Sek.' : '$m Min.';
    }
    return '$s Sek.';
  }
  @override
  String get incomingLabel => 'Eingehend';
  @override
  String get outgoingLabel => 'Ausgehend';
  @override
  String get missedLabel => 'Verpasst';
  @override
  String get rejectedLabel => 'Abgelehnt';
  @override
  String get offlineNotice => 'Offline • Gespeicherte Daten';
  @override
  String lastSyncedLabel(String time) => 'Zuletzt synchronisiert: $time';
  @override
  String get neverSynced => 'Noch nicht synchronisiert';
  @override
  String get conversationsTitle => 'Unterhaltungen';
  @override
  String chatDetailTitle(String name) => 'Chat mit $name';
  @override
  String get noMessagesInChat => 'Keine Nachrichten in diesem Chat';
  @override
  String get today => 'Heute';
  @override
  String get yesterday => 'Gestern';

  // 11. Kid Alarm Clock
  @override
  String get alarmClockTitle => 'Kinder-Wecker';
  @override
  String get alarmSaved => 'Wecker-Einstellungen gespeichert!';
  @override
  String get alarmSaveFailed => 'Speichern der Wecker-Einstellungen fehlgeschlagen.';
  @override
  String get alarmEnabledStatus => 'Wecker aktiv';
  @override
  String get alarmDisabledStatus => 'Wecker deaktiviert';
  @override
  String get alarmRingingStatus => 'Wecker klingelt gerade!';
  @override
  String get alarmEnabledDesc => 'Das Kinder-Tablet klingelt zur eingestellten Zeit.';
  @override
  String get alarmDisabledDesc => 'Auf dem Tablet ist derzeit kein Wecker aktiv.';
  @override
  String get alarmRingingDesc => 'Der Wecker klingelt gerade auf dem Kinder-Tablet.';
  @override
  String get stopAlarmNow => 'Wecker jetzt stoppen';
  @override
  String get alarmStopped => 'Wecker gestoppt.';
  @override
  String get alarmStopFailed => 'Wecker konnte nicht gestoppt werden.';
  @override
  String get enableAlarmClock => 'Wecker aktivieren';
  @override
  String get enableAlarmClockDesc => 'Kind automatisch zur gewählten Uhrzeit wecken';
  @override
  String get alarmTimeSection => 'Weckzeit';
  @override
  String get tapToChangeTime => 'Tippen zum Ändern';
  @override
  String get setAlarmTime => 'Weckzeit festlegen';
  @override
  String get alarmRepeatSection => 'Wiederholung';
  @override
  String get alarmOnce => 'Einmalig';
  @override
  String get alarmLabelSection => 'Wecker-Bezeichnung';
  @override
  String get alarmLabelHint => 'z. B. Aufstehen für die Schule!';
  @override
  String get alarmVibrate => 'Vibrieren';
  @override
  String get alarmVibrateDesc => 'Tablet während des Klingelns vibrieren lassen';
  @override
  String get alarmSnoozeSection => 'Schlummerdauer';
  @override
  String snoozeMinutesLabel(int minutes) => '$minutes Min.';
  @override
  String nextAlarmAt(String time) => 'Nächster Wecker: $time';
  @override
  String get alarmPermissionWarningTitle => 'Wecker-Berechtigung auf dem Tablet fehlt';
  @override
  String get alarmExactPermissionMissingDesc =>
      'Exakte Wecker sind auf dem Kinder-Tablet nicht erlaubt. Der Wecker kann im Ruhemodus verspätet klingeln. Öffne den Einrichtungsassistenten auf dem Tablet und erlaube „Wecker & Erinnerungen“.' ;
  @override
  String get alarmFullScreenPermissionMissingDesc =>
      'Die Vollbild-Weckeranzeige ist auf dem Kinder-Tablet deaktiviert. Öffne den Einrichtungsassistenten auf dem Tablet und erlaube Vollbild-Benachrichtigungen, damit der Bildschirm aufwacht.';

  // 12. Additional Localized Defaults & Diagnostic Messages
  @override
  String get defaultChildDeviceName => 'Kinder-Tablet';
  @override
  String get childEmulatorName => 'Kind (Emulator)';
  @override
  String get defaultCategoryGames => 'Spiele';
  @override
  String get defaultCategoryVideos => 'Videos';
  @override
  String get defaultCategoryLearning => 'Lernen & Wissen';
  @override
  String chatOutgoingPreview(String text) => 'Du: $text';
  @override
  String chatMessagesCount(int count) => count == 1 ? '1 Nachricht' : '$count Nachrichten';
  @override
  String callLogsHttpFailed(int statusCode) => 'Anruflisten-Anfrage fehlgeschlagen (HTTP $statusCode)';
  @override
  String chatLogsHttpFailed(int statusCode) => 'Chat-Anfrage fehlgeschlagen (HTTP $statusCode)';
  @override
  String get screenshotPermissionDeniedError =>
      'Screenshot-Berechtigung verweigert (permission-denied): Stelle sicher, dass der Bedienungshilfen-Dienst (Accessibility Service) und die lokale WLAN-Verbindung auf dem Kinder-Tablet aktiv sind.';
  @override
  String get shortMinuteUnit => ' Min.';
  @override
  String get p2pUpdateWebUnsupported => 'P2P-APK-Update wird im Web nicht unterstützt';
  @override
  String get apkFileNotFound => 'APK-Datei nicht gefunden';
  @override
  String get apkFileEmpty => 'APK-Datei ist leer';
  @override
  String apkUploadFailed(int statusCode, String body) => 'Upload fehlgeschlagen: Status $statusCode - $body';
  @override
  String get webApkInstallUnsupported => 'Die Web-Plattform unterstützt keine APK-Installation';
  @override
  String get downloadedFileNotFound => 'Heruntergeladene Datei nicht gefunden';
  @override
  String get nativeInstallerFailed => 'Der Android-Installer hat einen Fehler gemeldet';
  @override
  String downloadUpdateHttpFailed(int statusCode) => 'Update-Download fehlgeschlagen: HTTP $statusCode';
  @override
  String get allDownloadCandidatesFailed => 'Alle Download-Quellen sind fehlgeschlagen';
  @override
  String get p2pApkOnlyAndroidDesktop => 'Das P2P-APK-Update wird nur in der Android- oder Desktop-App unterstützt.';

  // 13. Settings Backup & Protection Health Check
  @override
  String get backupSettingsTitle => 'Einstellungs-Backup';
  @override
  String get backupSettingsButton => 'Backup & Wiederherstellen';
  @override
  String get quickActionBackup => 'Einstellungs-Backup';
  @override
  String get backupStatusTitle => 'Backup-Status';
  @override
  String backupLastRunLabel(String dateTime) => 'Letztes Backup: $dateTime';
  @override
  String get backupNeverRun => 'Noch kein Backup erstellt';
  @override
  String backupLastFileLabel(String fileName) => 'Datei: $fileName';
  @override
  String backupFolderLocationLabel(String folder) => 'Ordner: $folder';
  @override
  String get backupDefaultFolderName => 'App-Backup-Ordner (Standard)';
  @override
  String get backupAutoDailyTitle => 'Tägliches automatisches Backup';
  @override
  String get backupAutoDailySubtitle =>
      'Sichert gekoppelte Geräte, App-Limits, Nachtruhe, Wecker & Zeitkonto einmal täglich automatisch (behält die letzten 7 Tage).';
  @override
  String get backupFolderSectionTitle => 'Backup-Ordner';
  @override
  String get backupPickFolderButton => 'Ordner wählen';
  @override
  String get backupResetFolderButton => 'Standard';
  @override
  String backupFolderUpdated(String folder) => 'Backup-Ordner geändert zu: $folder';
  @override
  String get backupFolderReset => 'Auf Standard-Backup-Ordner zurückgesetzt.';
  @override
  String get backupNowButton => 'Jetzt sichern';
  @override
  String get backupExportButton => 'Kopie exportieren';
  @override
  String get backupRestoreButton => 'Aus Backup wiederherstellen';
  @override
  String get backupInProgress => 'Erstelle Backup...';
  @override
  String backupSuccessToast(String fileName) => 'Backup gespeichert: $fileName';
  @override
  String backupFailedToast(String error) => 'Backup fehlgeschlagen: $error';
  @override
  String get backupExportSuccess => 'Backup-Kopie erfolgreich exportiert.';
  @override
  String get backupExportCancelled => 'Export abgebrochen.';
  @override
  String backupExportFailed(String error) => 'Export fehlgeschlagen: $error';
  @override
  String get backupRestoreDialogTitle => 'Einstellungen wiederherstellen?';
  @override
  String get backupRestoreDialogDesc =>
      'Dadurch werden deine lokal gekoppelten Geräte und gespeicherten Regeln durch dieses Backup ersetzt.';
  @override
  String backupPreviewFile(String fileName) => 'Datei: $fileName';
  @override
  String backupPreviewCreatedAt(String dateTime) => 'Erstellt: $dateTime';
  @override
  String backupPreviewAppVersion(String version) => 'App-Version: v$version';
  @override
  String backupPreviewDevices(int count) =>
      count == 1 ? '1 Kinder-Gerät' : '$count Kinder-Geräte';
  @override
  String backupPreviewCategories(int count) =>
      count == 1 ? '1 Zeit-Kategorie' : '$count Zeit-Kategorien';
  @override
  String get backupRestoreConfirmButton => 'Jetzt wiederherstellen';
  @override
  String backupRestoreSuccess(int devices, int synced) =>
      '$devices Gerät(e) wiederhergestellt ($synced online synchronisiert).';
  @override
  String get backupRestoreInvalidFile =>
      'Ungültige oder nicht unterstützte Backup-Datei.';
  @override
  String backupRestoreFailed(String error) =>
      'Wiederherstellung fehlgeschlagen: $error';
  @override
  String get backupOsAutoBackupTitle => 'Android OS Auto-Backup aktiv';
  @override
  String get backupOsAutoBackupDesc =>
      'Deine App-Einstellungen werden bei einem Handywechsel auch automatisch über das integrierte Android-System-Backup gesichert – ganz ohne externe FamilyLink-Buddy-Server.';
  @override
  String get backupWebFallbackHint =>
      'Auf dieser Plattform werden Backups lokal in den App-Einstellungen gespeichert.';
  @override
  String backupLastErrorLabel(String error) => 'Letzter Fehler: $error';

  @override
  String get protectionHealthTitle => 'Schutz-Status';
  @override
  String get quickActionProtectionHealth => 'Schutz-Status';
  @override
  String get healthStatusHealthy => 'Alle Schutzfunktionen aktiv';
  @override
  String get healthStatusWarning => 'Empfohlene Berechtigungen fehlen';
  @override
  String get healthStatusCritical => 'Kritische Schutzprobleme';
  @override
  String healthIssuesSummary(int count) =>
      count == 1 ? '1 Problem gefunden' : '$count Probleme gefunden';
  @override
  String healthCriticalBadge(int count) => '$count kritisch';
  @override
  String healthWarningBadge(int count) =>
      count == 1 ? '1 Hinweis' : '$count Hinweise';
  @override
  String get healthAllGoodSubtitle =>
      'Alle Kernschutz-Funktionen und Berechtigungen auf dem Kinder-Tablet sind aktiv.';
  @override
  String healthBannerCriticalTitle(int count) => count == 1
      ? 'Schutz-Warnung: 1 kritisches Problem'
      : 'Schutz-Warnung: $count kritische Probleme';
  @override
  String healthBannerWarningTitle(int count) => count == 1
      ? 'Schutz-Check: 1 Punkt prüfen'
      : 'Schutz-Check: $count Punkte prüfen';
  @override
  String get healthBannerTapToInspect =>
      'Tippen für Details und Lösungsschritte';
  @override
  String get healthSectionCritical => 'Kritische Schutzfunktionen';
  @override
  String get healthSectionFeatures => 'Funktions-Berechtigungen & Sicherheit';
  @override
  String get healthStatusOkBadge => 'OK';
  @override
  String get healthStatusMissingBadge => 'Fehlt';
  @override
  String get healthStatusCriticalBadge => 'Kritisch';
  @override
  String get healthStatusZombieBadge => 'Störung';
  @override
  String get healthLoadFailed =>
      'Schutz-Status konnte nicht vom Kinder-Tablet geladen werden. Stelle sicher, dass es online und im selben WLAN ist.';
  @override
  String healthMetaSummary(int sdkInt, String version) =>
      'Android API $sdkInt • Kinder-App v$version';
  @override
  String get healthCheckAccessibilityTitle => 'Bedienungshilfen-Schutzdienst';
  @override
  String get healthCheckAccessibilityZombieHint =>
      'Der Dienst ist in den Android-Einstellungen aktiviert, reagiert aber nicht (Zombie-Zustand). Öffne auf dem Tablet Einstellungen → Bedienungshilfen → FamilyLink Buddy, schalte ihn AUS und wieder EIN.';
  @override
  String get healthCheckAccessibilityOffHint =>
      'Erforderlich für App-Sperren, Zeitlimits, Screenshots und Manipulationsschutz. Öffne den Einrichtungsassistenten auf dem Kinder-Tablet und aktiviere FamilyLink Buddy in den Bedienungshilfen.';
  @override
  String get healthCheckUsageAccessTitle => 'Nutzungsdatenzugriff';
  @override
  String get healthCheckUsageAccessHint =>
      'Erforderlich für genaue App-Erkennung und tägliche Zeitlimits. Aktiviere den Nutzungsdatenzugriff für FamilyLink Buddy im Einrichtungsassistenten.';
  @override
  String get healthCheckBatteryOptTitle => 'Akku-Optimierung deaktiviert';
  @override
  String get healthCheckBatteryOptHint =>
      'Android kann den Schutz im Hintergrund beenden. Stelle die Akku-Nutzung für FamilyLink Buddy auf dem Tablet auf „Nicht eingeschränkt“.';
  @override
  String get healthCheckBgServiceTitle => 'Hintergrund-Schutzdienst';
  @override
  String get healthCheckBgServiceHint =>
      'Der lokale WLAN-Server und Schutz-Dienst laufen nicht. Öffne die FamilyLink-Buddy-App auf dem Kinder-Tablet, um ihn neu zu starten.';
  @override
  String get healthCheckOverlayTitle => 'Über anderen Apps einblenden';
  @override
  String get healthCheckOverlayHint =>
      'Ermöglicht die Anzeige des Zeitkonto-Widgets und von Pausen-/Sperr-Hinweisen auf dem Tablet.';
  @override
  String get healthCheckExactAlarmsTitle => 'Exakte Wecker';
  @override
  String get healthCheckExactAlarmsHint =>
      'Erforderlich, damit Kinder-Wecker und Nachtruhe pünktlich auslösen.';
  @override
  String get healthCheckFullScreenIntentTitle => 'Vollbild-Weckeranzeige';
  @override
  String get healthCheckFullScreenIntentHint =>
      'Ermöglicht dem Kinder-Wecker, den Sperrbildschirm beim Klingeln aufzuwecken.';
  @override
  String get healthCheckNotificationsTitle => 'Benachrichtigungen';
  @override
  String get healthCheckNotificationsHint =>
      'Ermöglicht Statusmeldungen, Chat-Hinweise und Zeitlimit-Warnungen auf dem Kinder-Tablet.';
  @override
  String get healthCheckChatListenerTitle => 'Benachrichtigungszugriff (Chats)';
  @override
  String get healthCheckChatListenerHint =>
      'Wird nur benötigt, wenn eingehende WhatsApp-/Telegram-/SMS-Nachrichten erfasst werden sollen.';
  @override
  String get healthCheckDndTitle => 'Bitte-nicht-stören-Zugriff';
  @override
  String get healthCheckDndHint =>
      'Ermöglicht Lautstärke- und Stummschaltungs-Steuerung auch bei aktivem „Bitte nicht stören“.';
  @override
  String get healthCheckCameraTitle => 'Kamera-Berechtigung';
  @override
  String get healthCheckCameraHint =>
      'Erforderlich für Kamera-Aufnahmen im Live-Bildschirm.';
  @override
  String get healthCheckCallLogTitle => 'Anrufprotokoll-Berechtigung';
  @override
  String get healthCheckCallLogHint =>
      'Wird nur benötigt, wenn du das Anrufprotokoll auf dem Kinder-Gerät einsehen möchtest.';
  @override
  String get healthCheckParentPinTitle => '4-stellige Eltern-PIN';
  @override
  String get healthCheckParentPinHint =>
      'Es ist noch keine Eltern-PIN eingerichtet. Lege auf dem Kinder-Tablet eine 4-stellige PIN fest, um Änderungen zu verhindern.';

  // 14. Household Pause / Homework & Dinner Mode
  @override
  String get householdPauseTitle => 'Haushalts-Pause';
  @override
  String get householdPauseSubtitle =>
      'Alle Kinder gleichzeitig fürs Essen oder Hausaufgaben pausieren';
  @override
  String householdPauseActiveSummary(int active, int total) =>
      '$active von $total pausiert';
  @override
  String get pauseModeTitle => 'Pausen-Modus';
  @override
  String get pauseModeSheetTitle => 'Pause / Fokus-Modus starten';
  @override
  String get pauseModeSheetSubtitle =>
      'Unterhaltungs-Apps auf den gewählten Geräten vorübergehend pausieren';
  @override
  String get pausePresetLabel => 'Vorlage';
  @override
  String get pausePresetDinner => 'Abendessen';
  @override
  String get pausePresetDinnerChip => 'Essen (30 Min.)';
  @override
  String get pausePresetHomework => 'Hausaufgaben';
  @override
  String get pausePresetHomeworkChip => 'Hausaufgaben (60 Min.)';
  @override
  String get pausePresetCustom => 'Eigene';
  @override
  String get pauseDurationLabel => 'Dauer (Minuten)';
  @override
  String get pauseDurationHint => 'z. B. 30';
  @override
  String get pauseDurationRangeError => 'Bitte 1 bis 720 Minuten eingeben';
  @override
  String get pauseCustomLabelField => 'Eigene Bezeichnung (optional)';
  @override
  String get pauseCustomLabelHint => 'z. B. Familienessen, Lesezeit';
  @override
  String get pauseAllowLearningTitle => 'Lern-Apps erlauben';
  @override
  String get pauseAllowLearningSubtitle =>
      'Apps der Kategorie Lernen bleiben während der Pause nutzbar';
  @override
  String get pauseStopAudioTitle => 'Aktives Audio stoppen';
  @override
  String get pauseStopAudioSubtitle =>
      'Musik, Hörspiele und Videos sofort anhalten';
  @override
  String get pauseTargetScopeLabel => 'Anwenden auf';
  @override
  String get pauseScopeThisChild => 'Nur dieses Kind';
  @override
  String pauseScopeAllChildren(int count) => 'Alle Kinder ($count)';
  @override
  String get pauseStartButton => 'Pause starten';
  @override
  String get pauseResumeNowButton => 'Jetzt fortsetzen';
  @override
  String get pauseResumeAllButton => 'Alle fortsetzen';
  @override
  String get pauseQuickCardTitle => 'Schnell-Pause';
  @override
  String get pauseQuickCardSubtitle =>
      '1-Tippen Essen- oder Hausaufgaben-Modus für dieses Tablet';
  @override
  String get quickActionPauseMode => 'Pause / Fokus';
  @override
  String pauseBannerTitle(String label) =>
      label.isEmpty ? 'Pausen-Modus aktiv' : 'Pause „$label“ aktiv';
  @override
  String pauseRemainingMinutes(int minutes) => 'Noch $minutes Min.';
  @override
  String get pauseLearningAllowedBadge => 'Lern-Apps erlaubt';
  @override
  String pauseBadgeLabel(String label, int minutes) =>
      label.isEmpty ? 'Pausiert · $minutes Min.' : 'Pausiert ($label) · $minutes Min.';
  @override
  String pauseResultAllSuccess(int succeeded, int total) => total == 1
      ? 'Pausen-Modus aktiviert'
      : '$succeeded von $total Geräten pausiert';
  @override
  String pauseResultPartial(int succeeded, int total, int failed) =>
      '$succeeded von $total Geräten pausiert ($failed nicht erreichbar)';
  @override
  String pauseResultAllFailed(int total) => total == 1
      ? 'Gerät konnte nicht pausiert werden (nicht erreichbar)'
      : 'Kein Gerät konnte pausiert werden ($total nicht erreichbar)';
  @override
  String resumeResultAllSuccess(int succeeded, int total) => total == 1
      ? 'Pause beendet'
      : '$succeeded von $total Geräten fortgesetzt';
  @override
  String resumeResultPartial(int succeeded, int total, int failed) =>
      '$succeeded von $total Geräten fortgesetzt ($failed nicht erreichbar)';
  @override
  String get resumeResultAllFailed =>
      'Gerät konnte nicht fortgesetzt werden (nicht erreichbar)';

  // ===========================================================================
  // ALWAYS-ON WI-FI LOCK & TAMPER ALERTS (#10)
  // ===========================================================================
  @override
  String get quickActionWifiLock => 'WLAN-Sperre';
  @override
  String get tamperSheetTitle => 'Dauerhafte WLAN-Sperre';
  @override
  String get tamperWifiLockTitle => 'WLAN & Flugmodus sperren';
  @override
  String get tamperWifiLockSubtitle =>
      '4-stellige Eltern-PIN zum Ausschalten von WLAN oder Flugmodus erforderlich';
  @override
  String get tamperAutoRecoverTitle => 'WLAN automatisch reaktivieren';
  @override
  String get tamperAutoRecoverSubtitle =>
      'Schaltet WLAN automatisch wieder ein (max. 1× pro 60 Sek.)';
  @override
  String get tamperExemptionHint =>
      'Mobile Daten bleiben frei. Schlafenszeit-Pläne und manuelle Eltern-Sperren lösen keinen Manipulations-Alarm aus.';
  @override
  String get tamperEventsTitle => 'Letzte Manipulations-Ereignisse';
  @override
  String get tamperNoEvents => 'Keine Manipulations-Ereignisse aufgezeichnet.';
  @override
  String get tamperAckAllButton => 'Alle als gelesen markieren';
  @override
  String get tamperEventWifiDisabled => 'WLAN wurde ausgeschaltet';
  @override
  String get tamperEventAirplaneMode => 'Flugmodus wurde aktiviert';
  @override
  String get tamperAutoRecoveredBadge => 'Automatisch wiederhergestellt';
  @override
  String tamperDurationSeconds(int seconds) => 'Offline $seconds Sek.';
  @override
  String get tamperSyncError =>
      'Kindergerät nicht erreichbar. Änderungen wurden zurückgesetzt.';
  @override
  String tamperBannerTitle(int count) => count == 1
      ? '1 Verbindungs-Warnung'
      : '$count Verbindungs-Warnungen';
  @override
  String get tamperBannerTapToInspect =>
      'Tippen zum Prüfen & Einstellen der WLAN-Sperre';
  @override
  String get tamperBannerDismiss => 'Ausblenden';

  // ===========================================================================
  // BATTERY TELEMETRY (#1)
  // ===========================================================================
  @override
  String get batteryLabel => 'Akku';
  @override
  String get batteryCharging => 'Lädt';
  @override
  String get batteryLow => 'Akku schwach';
  @override
  String get batteryUnknown => 'Akku --';
  @override
  String batteryPercentLabel(int pct) => '$pct %';
  @override
  String batteryChargingPercentLabel(int pct) => '$pct % lädt';

  // ===========================================================================
  // USAGE SUMMARY (#12)
  // ===========================================================================
  @override
  String get usageSummaryTitle => 'Nutzungsübersicht';
  @override
  String get usageSummaryPrivacyBadge => '100 % Lokal';
  @override
  String get usagePeriodToday => 'Heute';
  @override
  String get usagePeriod7Days => '7 Tage';
  @override
  String get usagePeriod30Days => '30 Tage';
  @override
  String get usageBaselineTitle => 'Basis wird gesammelt';
  @override
  String get usageBaselineBody =>
      'Mindestens 2 Tage Nutzungsdaten sind nötig, um Trends lokal zu vergleichen.';
  @override
  String get usageNoData => 'Noch keine Nutzungsdaten vorhanden.';
  @override
  String usageSummaryTotalScreenTime(String dur) => '$dur Bildschirmzeit';
  @override
  String usageSummaryDeltaUp(String pct, String period) =>
      '+$pct % ggü. $period';
  @override
  String usageSummaryDeltaDown(String pct, String period) =>
      '-$pct % ggü. $period';
  @override
  String get usageSummaryDeltaFlat => 'Unverändert ggü. Vorzeitraum';
  @override
  String usageSummaryTopRisingCategory(String cat, String delta) =>
      '$cat stieg um $delta';
  @override
  String usageSummaryTopFallingCategory(String cat, String delta) =>
      '$cat sank um $delta';
  @override
  String usageSummaryTopApp(String app, String dur) =>
      'Top-App: $app ($dur)';
  @override
  String usageSummaryLimitPressure(String cat, int hits) =>
      '$cat erreichte Limit $hits×';
  @override
  String usageSummaryBlockedAttempts(int count) =>
      '$count blockierte ${count == 1 ? 'Versuch' : 'Versuche'}';
  @override
  String usageSummaryWeekdayWeekend(String weekdayDur, String weekendDur) =>
      'Mo–Fr Ø $weekdayDur · Sa–So Ø $weekendDur';
  @override
  String usageSummaryPeakTime(String bucketLabel, String pct) =>
      'Hauptzeit: $bucketLabel ($pct %)';
  @override
  String get usageBucketMorning => 'Morgens';
  @override
  String get usageBucketAfternoon => 'Nachmittags';
  @override
  String get usageBucketEvening => 'Abends';
  @override
  String get usageBucketNight => 'Nachts';
  @override
  String get usageSummaryRefresh => 'Übersicht aktualisieren';
  @override
  String get usageSummaryViewCategories => 'Limits ansehen';
  @override
  String get usageSummaryViewHistory => 'Verlauf ansehen';
  @override
  String usageSummaryLastUpdated(String time) => 'Aktualisiert $time';
  @override
  String get usageSummaryOfflineCache => 'Offline-Cache';

  // ===========================================================================
  // GLANCE WIDGET CARD
  // ===========================================================================
  @override
  String get glanceCardTitle => 'Tablet-Blick';
  @override
  String get glanceLastScreenshot => 'Letzter Screenshot';
  @override
  String get glanceNoScreenshot => 'Noch kein Screenshot';
  @override
  String get glanceCaptureNow => 'Aufnehmen';
  @override
  String get glanceCapturing => 'Aufnahme…';
  @override
  String get glanceOpenGallery => 'Galerie öffnen';
  @override
  String get glanceAudioPlaying => 'Audio läuft';
  @override
  String get glanceBedtimeActive => 'Nachtruhe aktiv';
  @override
  String get glanceOffline => 'Offline';
  @override
  String get glanceOnline => 'Online';

  // ===========================================================================
  // BEDTIME ACTIVITY ALERTS (#22)
  // ===========================================================================
  @override
  String get bedtimeAlertsTitle => 'Nachtruhe-Aktivitätsalarme';
  @override
  String get bedtimeAlertsSubtitle =>
      'Optionale lokale Meldung, wenn Apps während der Schlafenszeit genutzt werden';
  @override
  String get bedtimeAlertsEnableToggle => 'Aktivitätsalarme aktivieren';
  @override
  String get bedtimeAlertsEnableDesc =>
      'Meldet nicht erlaubte Apps sofort und erlaubte Apps nach 2 Min. Nutzung';
  @override
  String get bedtimeAlertsWifiWarningBanner =>
      'WLAN-Nachtruhe ist aktiv: Alarme werden lokal auf dem Tablet gespeichert und beim erneuten Verbinden zugestellt.';
  @override
  String get bedtimeAlertsStatusActiveWindow => 'Überwachungszeitraum aktiv';
  @override
  String bedtimeAlertsStatusSnoozed(String until) => 'Schlummert bis $until Uhr';
  @override
  String get bedtimeAlertsSchoolDaysTitle => 'Schultage';
  @override
  String get bedtimeAlertsSchoolDaysRange => 'Mo–Fr';
  @override
  String get bedtimeAlertsWeekendTitle => 'Wochenende';
  @override
  String get bedtimeAlertsWeekendRange => 'Sa–So';
  @override
  String get bedtimeAlertsStartTime => 'Beginn';
  @override
  String get bedtimeAlertsEndTime => 'Ende';
  @override
  String get bedtimeAlertsTonightOverrideTitle => 'Ausnahme nur für heute Nacht';
  @override
  String get bedtimeAlertsTonightOverrideToggle => 'Heute Nacht abweichende Zeit';
  @override
  String get bedtimeAlertsTonightOverrideHint =>
      'Gilt nur heute und setzt sich morgen automatisch zurück.';
  @override
  String get bedtimeAlertsHolidayTitle => 'Ferienmodus';
  @override
  String get bedtimeAlertsHolidayToggle => 'Ferienzeiten für Zeitraum nutzen';
  @override
  String get bedtimeAlertsHolidayStartDate => 'Von Datum';
  @override
  String get bedtimeAlertsHolidayEndDate => 'Bis Datum';
  @override
  String get bedtimeAlertsHolidayHint =>
      'Wechselt nach dem Enddatum automatisch zurück zum Normalplan.';
  @override
  String get bedtimeAlertsAllowedAppsTitle => 'Erlaubte Nachtruhe-Apps';
  @override
  String get bedtimeAlertsAllowedAppsSubtitle =>
      'Audio bei ausgeschaltetem Bildschirm bleibt still; aktives Stöbern meldet nach 2 Min.';
  @override
  String bedtimeAlertsAllowedAppsCount(int count) =>
      count == 1 ? '1 App erlaubt' : '$count Apps erlaubt';
  @override
  String get bedtimeAlertsAllowedAppsEdit => 'Apps bearbeiten';
  @override
  String get bedtimeAlertsAllowedAppsModalTitle => 'Erlaubte Nachtruhe-Apps';
  @override
  String get bedtimeAlertsAllowedAppsSearchHint => 'Apps suchen…';
  @override
  String get bedtimeAlertsAllowedAppsEmpty => 'Keine passenden Apps gefunden.';
  @override
  String get bedtimeAlertsAllowedAppsAudioBadge => 'Audio';
  @override
  String get bedtimeAlertsAllowedAppsClockNote =>
      'Uhr- & Wecker-Apps sind während der Nachtruhe immer ausgenommen.';
  @override
  String get bedtimeAlertsSaved => 'Alarm-Einstellungen gespeichert.';
  @override
  String get bedtimeAlertsSaveFailed =>
      'Alarm-Einstellungen konnten nicht gespeichert werden.';
  @override
  String get bedtimeAlertsSnooze5Min => '5 Min. schlummern';
  @override
  String get bedtimeAlertsSnoozedSuccess => 'Alarme für 5 Minuten pausiert.';
  @override
  String get bedtimeAlertsSnoozeFailed =>
      'Alarme konnten nicht pausiert werden.';
  @override
  String get bedtimeAlertsLoadFailed =>
      'Alarm-Einstellungen konnten nicht geladen werden.';
}
