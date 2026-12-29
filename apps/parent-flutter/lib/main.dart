import 'dart:async';
import 'package:flutter/cupertino.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:provider/provider.dart';
import 'pairing/device_list_screen.dart';
import 'pairing/pairing_repository.dart';
import 'volume/volume_control_screen.dart';
import 'volume/volume_repository.dart';
import 'time_bank/time_bank_repository.dart';
import 'bedtime/bedtime_repository.dart';
import 'bedtime_alerts/bedtime_alerts_repository.dart';
import 'screenshot/screenshot_repository.dart';
import 'app_limits/app_limits_repository.dart';
import 'comms/chat_notification_service.dart';
import 'comms/comms_repository.dart';
import 'alarm_clock/alarm_clock_repository.dart';
import 'backup/settings_backup_service.dart';
import 'health/protection_health_repository.dart';
import 'pause_mode/pause_mode_repository.dart';
import 'tamper/tamper_repository.dart';
import 'usage_summary/usage_telemetry_repository.dart';
import 'l10n/app_strings.dart';

const SystemUiOverlayStyle _systemUiOverlayStyle = SystemUiOverlayStyle(
  statusBarColor: Colors.transparent,
  statusBarIconBrightness: Brightness.light,
  systemNavigationBarColor: Colors.transparent,
  systemNavigationBarIconBrightness: Brightness.light,
);

void main() async {
  WidgetsFlutterBinding.ensureInitialized();
  SystemChrome.setSystemUIOverlayStyle(_systemUiOverlayStyle);
  await AppStrings.loadSavedLocale();

  runApp(
    MultiProvider(
      providers: [
        ChangeNotifierProvider(create: (_) => VolumeRepository()),
        ChangeNotifierProvider(create: (_) => TimeBankRepository()),
        ChangeNotifierProvider(create: (_) => BedtimeRepository()),
        ChangeNotifierProvider(create: (_) => BedtimeAlertsRepository()),
        ChangeNotifierProvider(create: (_) => ScreenshotRepository()),
        ChangeNotifierProvider(create: (_) => AppLimitsRepository()),
        ChangeNotifierProvider(create: (_) => CommsRepository()),
        ChangeNotifierProvider(create: (_) => AlarmClockRepository()),
        ChangeNotifierProvider(create: (_) => SettingsBackupService()),
        ChangeNotifierProvider(create: (_) => ProtectionHealthRepository()),
        ChangeNotifierProvider(create: (_) => PauseModeRepository()),
        ChangeNotifierProvider(create: (_) => TamperRepository()),
        ChangeNotifierProvider(create: (_) => UsageTelemetryRepository()),
      ],
      child: const FamilyLinkBuddyParentApp(),
    ),
  );
}

class FamilyLinkBuddyParentApp extends StatefulWidget {
  const FamilyLinkBuddyParentApp({super.key});

  @override
  State<FamilyLinkBuddyParentApp> createState() => _FamilyLinkBuddyParentAppState();
}

class _FamilyLinkBuddyParentAppState extends State<FamilyLinkBuddyParentApp> {
  @override
  void initState() {
    super.initState();
    AppStrings.addListener(_onLocaleChanged);
  }

  @override
  void dispose() {
    AppStrings.removeListener(_onLocaleChanged);
    super.dispose();
  }

  void _onLocaleChanged() {
    if (mounted) setState(() {});
  }

  @override
  Widget build(BuildContext context) {
    return AnnotatedRegion<SystemUiOverlayStyle>(
      value: _systemUiOverlayStyle,
      child: MaterialApp(
        onGenerateTitle: (ctx) => AppStrings.of(ctx).appName,
        debugShowCheckedModeBanner: false,
        locale: AppStrings.currentLocale,
        supportedLocales: const [
          Locale('de'),
          Locale('en'),
        ],
        localizationsDelegates: const [
          _FallbackMaterialLocalizationsDelegate(),
          _FallbackCupertinoLocalizationsDelegate(),
          DefaultWidgetsLocalizations.delegate,
        ],
        theme: ThemeData(
          brightness: Brightness.dark,
          primaryColor: const Color(0xFF6366F1),
          scaffoldBackgroundColor: const Color(0xFF0F172A),
          colorScheme: const ColorScheme.dark(
            primary: Color(0xFF6366F1),
            secondary: Color(0xFF8B5CF6),
            surface: Color(0xFF1E293B),
          ),
          useMaterial3: true,
        ),
        home: const InitialRouter(),
      ),
    );
  }
}

class InitialRouter extends StatefulWidget {
  const InitialRouter({super.key});

  @override
  State<InitialRouter> createState() => _InitialRouterState();
}

class _InitialRouterState extends State<InitialRouter> {
  bool _isLoading = true;
  Widget _targetScreen = const DeviceListScreen();

  @override
  void initState() {
    super.initState();
    _routeInitialScreen();
  }

  Future<void> _routeInitialScreen() async {
    try {
      try {
        final backupService =
            Provider.of<SettingsBackupService>(context, listen: false);
        unawaited(backupService.maybeRunDailyBackup());
      } catch (_) {}
      await ChatNotificationService.instance.initialize();
      final pairingRepo = PairingRepository();
      final allDevices = await pairingRepo.loadAllPairedDevices();
      unawaited(ChatNotificationService.instance.syncMonitoredDevices(allDevices));
      final pairedDevice = await pairingRepo.loadPairedDevice();
      if (mounted) {
        setState(() {
          if (pairedDevice != null) {
            _targetScreen = VolumeControlScreen(device: pairedDevice);
          } else {
            _targetScreen = const DeviceListScreen();
          }
          _isLoading = false;
        });
      }
    } catch (_) {
      if (mounted) {
        setState(() {
          _targetScreen = const DeviceListScreen();
          _isLoading = false;
        });
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    if (_isLoading) {
      return const Scaffold(
        backgroundColor: Color(0xFF0F172A),
        body: Center(
          child: CircularProgressIndicator(color: Color(0xFF6366F1)),
        ),
      );
    }
    return _targetScreen;
  }
}

class _FallbackMaterialLocalizationsDelegate
    extends LocalizationsDelegate<MaterialLocalizations> {
  const _FallbackMaterialLocalizationsDelegate();

  @override
  bool isSupported(Locale locale) =>
      locale.languageCode == 'de' || locale.languageCode == 'en';

  @override
  Future<MaterialLocalizations> load(Locale locale) =>
      DefaultMaterialLocalizations.load(locale);

  @override
  bool shouldReload(_FallbackMaterialLocalizationsDelegate old) => false;
}

class _FallbackCupertinoLocalizationsDelegate
    extends LocalizationsDelegate<CupertinoLocalizations> {
  const _FallbackCupertinoLocalizationsDelegate();

  @override
  bool isSupported(Locale locale) =>
      locale.languageCode == 'de' || locale.languageCode == 'en';

  @override
  Future<CupertinoLocalizations> load(Locale locale) =>
      DefaultCupertinoLocalizations.load(locale);

  @override
  bool shouldReload(_FallbackCupertinoLocalizationsDelegate old) => false;
}
