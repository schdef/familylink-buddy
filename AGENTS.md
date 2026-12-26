# AGENTS.md — Agentic Engineering Guidelines & System Architecture

> **Notice for AI Coding Agents & Autonomous Assistants (Antigravity, Claude, Cursor, Copilot, etc.):**
> This file defines the mandatory engineering workflows, architectural constraints, security rules, and feature models for **FamilyLink Buddy**. Read this document completely before modifying or extending this codebase.

---

## 1. Agentic Roles & Orchestration Loop

When developing in this repository, follow the **Orchestrator & Specialized Sub-Agent Pattern**:

```mermaid
flowchart TD
    O["The Orchestrator<br/>(Planner & Architect)"] -->|"1. Defines Upfront Criteria"| AC["Acceptance Criteria (AC-1..AC-n)"]
    O -->|"2. Spawns Specialized Agents"| SA["Implementation Agents<br/>(Android Core / Flutter UI)"]
    SA -->|"3. Code & Unit Tests"| PR["Working Code State"]
    PR -->|"4. Mandatory Review"| REV["Independent QA & Reviewer Agent"]
    REV -->|"5. Verify: Tests, Analyze & Release Build"| V{"All Criteria Met?"}
    V -->|No| SA
    V -->|Yes| DONE["Verify Release Build & Conclude Goal"]
```

### 1.1 The Orchestrator (The Planner)
* **Exclusively manages planning, task breakdown, tracking, and verification.**
* **Never implements complex code directly in the main session.**
* Defines strict, objective, and testable **Upfront Acceptance Criteria** in a markdown artifact before work begins.
* When tasks fail, the Orchestrator diagnoses root causes and dispatches new targeted sub-agents instead of hacking manual workarounds.

### 1.2 Mandatory Independent Reviewer Sub-Agent
* Before declaring any feature or `/goal` complete, a dedicated **Reviewer Sub-Agent** MUST independently audit:
  1. Automated test runs (100% passing across Child Android `./gradlew test` and Parent Flutter `flutter test`).
  2. Static analysis (`flutter analyze`: 0 errors, 0 warnings).
  3. Cross-platform JSON contract parity, localization parity, dark/light theme & safe-area compliance, and acceptance criteria compliance.
  4. Release build integrity (`./build_release.sh`, including `:app:lintVitalRelease` on Parent Android).

---

## 2. Core Architectural Principles (Non-Negotiable)

### 2.1 100% Local-First & Zero-Cloud (No Firebase)
* **Never reintroduce cloud backends, Firebase, Firestore, cloud LLM APIs, or external servers.**
* All communication occurs strictly over local Wi-Fi peer-to-peer HTTP (port `8085`).
* Screenshots, camera photos, chat messages, and activity metrics **never leave the home network**.
* This eliminates server costs, account friction, and GDPR/COPPA child privacy liabilities, and keeps the apps F-Droid / direct-APK ready.

### 2.2 Security & Authentication (`X-Buddy-Token`)
* The child device's embedded HTTP server (`LocalHttpServer.kt`) listens on port `8085`.
* Every privileged endpoint (screenshots, camera, volume, screen lock, app limits, pause mode, health status, bedtime, alarms, time bank, comms) MUST validate the incoming HTTP header:
  ```http
  X-Buddy-Token: <token>
  ```
  *(or `Authorization: Bearer <token>` / query parameter `?token=<token>`)* against the locally persisted pairing token in `FamilyTimeRepository`.
* Unauthenticated calls return `HTTP 401 Unauthorized` immediately. Only `/status` and initial `/pair` are public.

### 2.3 Dynamic Network Discovery (mDNS & Subnet Probe)
* The child tablet advertises itself over Android `NsdManager` + `ConnectivityManager.NetworkCallback` under service type:
  `_familylinkbuddy._tcp` with service name `FamilyLinkBuddy-<deviceId>`.
* If router DHCP assigns a new IP address or the Wi-Fi network changes, the parent app's `LanDiscoveryService` / `DeviceRediscoveryCoordinator` automatically locates the tablet via native NSD/mDNS, active `/24` subnet probing (`GET http://<ip>:8085/status`), or the host `/api/buddy/discover` proxy (in web mode), updating cached addresses without re-pairing.

### 2.4 Multi-Language Parity (DE Default & Full EN)
* **Every new user-facing string MUST support both German (default fallback) and English.**
* **Android (`apps/child-android`):**
  * `app/src/main/res/values/strings.xml` — Complete **German (default fallback)**.
  * `app/src/main/res/values-de/strings.xml` — Complete **German** translation.
  * `app/src/main/res/values-en/strings.xml` — Complete **English** translation.
  * All three files MUST have identical string keys and format placeholders (enforced automatically by `LocalizationResourcesTest.kt`).
  * Never hardcode user-facing strings in Jetpack Compose or Kotlin files; always use `stringResource(R.string.xyz)` or `context.getString(R.string.xyz)`.
* **Flutter (`apps/parent-flutter`):**
  * `lib/l10n/app_strings.dart` — Pure Dart reactive dictionary supporting `'de'` (`AppStringsDe`, default fallback) and `'en'` (`AppStringsEn`), plus in-app manual language override (`app_language_override`).
  * Access via `context.strings.<key>` or `AppStrings.of(context).<key>`.
  * Cover all new strings in `test/localization_test.dart`.

### 2.5 UI Styling, Theme Awareness & Android Edge-to-Edge Safe Areas
* Never hardcode `Colors.white`, `Colors.black`, or fixed light/dark slate hexes in Flutter or Android components; use `Theme.of(context).colorScheme` and `Theme.of(context).textTheme` so UI adapts cleanly across dark and light modes.
* **Android 15/16 Edge-to-Edge & 3-Button Virtual Navigation Bar Compliance (Mandatory):**
  * **Modal Bottom Sheets:** Always pass `useSafeArea: true` to `showModalBottomSheet`, wrap sheet body in `Padding(padding: EdgeInsets.only(bottom: MediaQuery.viewInsetsOf(context).bottom), child: SafeArea(top: false, child: ...))`, and clamp `maxHeight` to usable viewport height so pinned action buttons (`Save`/`Cancel`, `Confirm`) sit strictly above both the 48dp 3-button virtual nav bar and the IME keyboard without double-padding.
  * **Scrollable Screens (`ListView` / `SingleChildScrollView`):** Whenever explicit `padding:` is set, always add `+ MediaQuery.paddingOf(context).bottom` to the bottom edge (plus `72–88px` extra clearance when a `FloatingActionButton` is present).
  * **Widget Tests:** Verify new modals and screens under a `412 × 800` viewport with simulated `48dp` bottom `padding`/`viewPadding` (see `test/safe_area_insets_test.dart`).

### 2.6 Strict Rollback on Sync Failure (Parent App)
* Mutating LAN operations (App Limits, Blacklist, Bedtime, Alarm Clock, Time Bank) must roll back optimistic UI/memory state and local `SharedPreferences` cache whenever the child tablet is unreachable or returns a non-2xx HTTP status.

---

## 3. App Rules & Feature Implementation Details

### 3.1 1-Second QR-Code Pairing
* **Child Tablet Payload Schema:**
  ```json
  {
    "v": 1,
    "deviceId": "tablet-abc1234",
    "deviceName": "Samsung Galaxy Tab",
    "ip": "192.168.1.145",
    "port": 8085,
    "token": "sec_9f83a0bc..."
  }
  ```
* **Parent Scan Handler:** `MobileScanner` captures QR → `PairingQrPayload.tryParse()` → verifies `GET /status` with `X-Buddy-Token` → persists via `PairingRepository` and routes to `VolumeControlScreen`.

### 3.2 Real-Time Audio Detection & Remote Stop
* **Detection:** `AudioPlaybackManager.isMusicActive(context)` + active media metadata (`mediaTitle`, `mediaArtist`, `mediaPackage`) exposed in `GET /volume_report`.
* **Remote Stop (`POST /stop_audio`):** Requests transient audio focus (`AUDIOFOCUS_GAIN_TRANSIENT`) and abandons it, then dispatches `KEYCODE_MEDIA_PAUSE` and `KEYCODE_MEDIA_STOP`.

### 3.3 Silent Remote Camera (Flash OFF by default)
* **Endpoint:** `POST /take_camera_photo?facing=front|back&flash=false`
* **Implementation (`SilentCameraManager.kt`):** Android Camera2 API (`ImageReader` JPEG 1280×720), enforces `CONTROL_AE_MODE_ON` + `FLASH_MODE_OFF` when `flash == false`, 6s watchdog timer.

### 3.4 Remote Screenshot Capture
* **Endpoint:** `GET /take_screenshot` (or `POST /take_screenshot`).
* **Implementation:** `AccessibilityService.takeScreenshot()` (Android 9+ API 28+) silently captures display without `MediaProjection` prompts.

### 3.5 Instant App Blacklist & Google Assistant Blocking
* `WifiAccessibilityHelperService.kt` monitors `TYPE_WINDOW_STATE_CHANGED` and a 1-second ticker via `ForegroundAppTracker`.
* Blacklisted foreground packages (and Google Quick Search Box / Assistant bypasses) immediately trigger `GLOBAL_ACTION_HOME` with a localized Toast. Installed launcher apps are discovered via `GET /installed_apps` and 5-day launch history via `GET /app_history`.

### 3.6 Shared Category Limits, Per-Day Schedules, Time Windows & Per-App Caps
* Categories (`CategoryConfig` / `AppCategoryRule`) support:
  * **Uniform or Per-Day Limits (`dailyLimitsByDay`):** ISO-8601 weekday map (`"1"` = Monday … `"7"` = Sunday, `0..1440` min; `0` = blocked all day unless bonus/Time Bank minutes are added). Empty map falls back to `dailyMinutes` / `dailyLimitMinutes`.
  * **Allowed Time Windows:** `timeWindowEnabled`, `allowedStartHour/Minute`, `allowedEndHour/Minute` (same-day and overnight windows; bonuses cannot bypass outside-window blocks).
  * **Per-App Caps:** `perAppLimitsMinutes` per package inside a shared category pool.
  * **Foreground Tracking & Rollover:** `AppLimitsManager.kt` + `ForegroundAppTracker.kt` track active usage while keeping countdowns running across transient system overlays (`SystemUI`, IME, Play Games popups), and reset usage/bonuses at midnight while applying the new day's per-day limit.
  * **Endpoints:** `POST /set_app_rules`, `GET /get_app_rules`, `POST /toggle_block_app`, `POST /add_bonus_minutes`.

### 3.7 Instant Household "Pause All / Homework & Dinner Mode"
* **Endpoints (`X-Buddy-Token` required):** `POST /pause_mode` (`durationMinutes: 1..720`, `label`, `preset: "dinner"|"homework"|"custom"`, `allowLearningApps`, `stopAudio`), `POST /resume_mode`, `GET /pause_mode`. Compact pause state (`pauseActive`, `pauseLabel`, `pausePreset`, `pauseEndsAtMillis`, `pauseRemainingSeconds`, `pauseAllowLearning`) is included in `GET /status` and `GET /volume_report`.
* **Child Enforcement:** `AppLimitsManager` persists `PauseModeState` in `app_limits_prefs`, auto-expires at `endsAtMillis`, and evaluates Pause Mode at top priority before accumulating category usage. `WifiAccessibilityHelperService.isEssentialPauseExemptPackage` exempts ONLY own app, launcher, transient overlays, PIN-guarded Settings, and dialer/emergency/contacts (never Spotify/entertainment), plus `cat-learning` / learning apps when `allowLearningApps == true`.
* **Child Calm UI:** Active `PauseModeBannerCard` on `MainActivity` and non-dismissible live countdown pill in `WidgetUpdateService`.
* **Parent Multi-Device Fan-Out:** `PauseModeRepository` concurrently fans out `POST /pause_mode` / `POST /resume_mode` across 1 or all paired children (`DeviceListScreen` Household Pause All card + `VolumeControlScreen` Focus banner & `showPauseModeSheet`).

### 3.8 Protection Health Check
* **Child Evaluator (`ProtectionHealthChecker.kt`):** Evaluates 15 permission & service health checks (4 critical: Accessibility live/zombie state, Usage Access, Battery Optimization Exemption, Background Service; 9 warnings: Overlay, Exact Alarms, Full-Screen Intent, Post Notifications, Notification Listener, DND Access, Camera, Call Logs, Parent PIN).
* **Endpoints:** Authenticated `GET /health_status`, plus compact `healthStatus`, `healthIssueCount`, `healthCriticalCount` appended to `GET /status` and `GET /volume_report`.
* **Parent UI:** `ProtectionHealthRepository` & `ProtectionHealthScreen`, Focus tab actionable warning banner, Overview status card, and Device List health badges.

### 3.9 Daily Automatic Settings Backup & Restore (Local + Android OS Auto Backup)
* **Android OS Auto Backup:** `apps/parent-flutter/android/app/src/main/AndroidManifest.xml` enables `android:allowBackup="true"` with `res/xml/backup_rules.xml` and `res/xml/data_extraction_rules.xml` declaring ONLY explicit `<include domain="sharedpref" ... />` entries (`FlutterSharedPreferences.xml`, `familylink_chat_monitor_prefs.xml`) — never add `<exclude>` on non-included domains (breaks `:app:lintVitalRelease` `[FullBackupContent]`).
* **Native SAF Backup Channel:** `BackupStorageHelper.kt` registers `MethodChannel('com.familylink.buddy.parent/backup')` (request codes `3001–3003`) for SAF folder selection (`ACTION_OPEN_DOCUMENT_TREE`), 7-day rotating local backup writes, manual export (`ACTION_CREATE_DOCUMENT`), and restore file picking (`ACTION_OPEN_DOCUMENT`), with app-external `backups/` fallback.
* **Dart Engine (`SettingsBackupService`):** Schema v1 JSON bundle covering paired devices, per-device app limits, bedtime, alarms, time bank, language override, and background notifications (excluding transient history/chat logs). Automatically runs once per day on startup when enabled, and supports validated restore with confirmation preview + best-effort LAN sync.

### 3.10 Bedtime Wi-Fi Automation, Kid Alarm Clock, Time Bank & Family Chat
* **Bedtime (`BedtimeWifiPolicy.kt`, `BedtimeScheduleReceiver.kt`):** Automated nightly Wi-Fi shutdown/restore per weekday via `POST /set_schedule` & `GET /get_schedule`.
* **Kid Alarm Clock (`AlarmClockConfig.kt`, `KidAlarmService.kt`, `AlarmClockReceiver.kt`):** `USE_EXACT_ALARM` weekday wake-up schedules, snooze, and remote stop via `POST /set_alarm`, `GET /get_alarm`, `POST /stop_alarm`.
* **Persistent Time Coin Wallet (`TimeBankData.kt`, `CoinCelebrationActivity.kt`):** Persistent Time Coins across days, kid-initiated redemption, chore rewards, ledger history, and full-screen coin celebration.
* **Family Chat & WLAN SSE (`CommsActivity.kt`, `ChatMonitorForegroundService.kt`):** Text & `.m4a` voice messages with waveforms, edit/delete, emoji reactions, WhatsApp-style delivery/read checkmarks (`POST /comms/messages/delivered`), and `TRANSPORT_WIFI`-gated background `MessagingStyle` notifications over SSE (`GET /comms/events`).

### 3.11 Remote Screen Lock, Anti-Tamper & 4-Digit Parent PIN
* **Screen Lock:** `POST /lock_screen` triggers `GLOBAL_ACTION_LOCK_SCREEN`.
* **Anti-Tamper (`AntiTamperDetector.kt`, `ParentPinManager.kt`):** 4-digit PIN persisted in `FamilyTimeRepository` (`KEY_PARENT_PIN`); blocks child attempts to disable Accessibility or uninstall FamilyLink Buddy in Android Settings (`GLOBAL_ACTION_BACK` + Toast).

---

## 4. Repository Structure & Key Files

```
familylink-buddy/
├── AGENTS.md                          # This engineering guide
├── README.md                          # Public documentation, screenshots & release highlights
├── LICENSE                            # MIT License
├── build_release.sh                   # Multi-target release compiler (--all, --web-only, etc.)
├── run_tests.sh                       # Unified test runner (Android + Flutter)
├── run_app.sh                         # Android deployment & emulator runner
├── .github/workflows/release.yml      # CI/CD GitHub Actions (signed release APKs + Web PWA)
│
├── apps/
│   ├── child-android/                 # Native Android Child App (Kotlin, Jetpack Compose)
│   │   ├── app/src/main/res/
│   │   │   ├── values/strings.xml     # German (Default fallback) string resources
│   │   │   ├── values-de/strings.xml  # German string resources
│   │   │   └── values-en/strings.xml  # English string resources
│   │   └── app/src/main/java/com/familylink/buddy/child/
│   │       ├── data/
│   │       │   ├── AppLimitsModels.kt        # CategoryConfig (per-day/window/caps) & PauseModeState
│   │       │   ├── AppLimitsManager.kt       # Blacklist, category pools, per-day & pause enforcement
│   │       │   ├── ForegroundAppTracker.kt   # Overlay-resilient foreground app tracking
│   │       │   ├── ProtectionHealthChecker.kt# 15-check child health & zombie accessibility evaluator
│   │       │   ├── BedtimeWifiPolicy.kt      # Bedtime Wi-Fi state machine & schedule policy
│   │       │   ├── AlarmClockConfig.kt       # Kid Alarm Clock schedule model
│   │       │   ├── TimeBankData.kt           # Persistent Time Coin wallet, chores & ledger
│   │       │   ├── AudioPlaybackManager.kt   # Audio detection & remote stop
│   │       │   ├── SilentCameraManager.kt    # Camera2 silent capture (flash OFF)
│   │       │   ├── FamilyTimeRepository.kt   # Jetpack DataStore persistence & sync
│   │       │   ├── AntiTamperDetector.kt     # Settings & Accessibility anti-tamper watchdog
│   │       │   ├── AccessibilityAutoRecovery.kt # Zombie binding detection & bounce recovery
│   │       │   ├── ParentPinManager.kt       # 4-digit Parent PIN verification
│   │       │   └── QrCodeGenerator.kt        # Pairing QR payload generator
│   │       ├── service/
│   │       │   ├── LocalHttpServer.kt        # Embedded LAN REST + SSE server (Port 8085)
│   │       │   ├── WifiAccessibilityHelperService.kt # Accessibility & foreground engine
│   │       │   ├── WidgetUpdateService.kt    # Floating countdown/pause overlay & widget sync
│   │       │   ├── NsdHelper.kt              # Native Android mDNS broadcaster
│   │       │   ├── CommsActivity.kt          # Child Family Chat & voice messages
│   │       │   └── KidAlarmService.kt        # Exact alarm playback & activity
│   │       └── ui/
│   │           ├── SetupWizardScreen.kt      # Android 13/14/15 Guided Setup Wizard
│   │           ├── SetupGuideDialog.kt       # Permission checks & SetupGuideHelper
│   │           ├── SharedPoolDashboard.kt    # Shared pool pie charts & kid UI
│   │           ├── CoinCelebrationActivity.kt# Full-screen coin reward animation
│   │           └── ParentPinDialog.kt        # 4-digit PIN Keypad Dialog
│   │
│   └── parent-flutter/                # Cross-Platform Parent App (Flutter Android & Web PWA)
│       ├── android/app/src/main/
│       │   ├── AndroidManifest.xml           # allowBackup + FileProvider + foreground services
│       │   ├── res/xml/
│       │   │   ├── backup_rules.xml          # Android OS Auto Backup rules (API <= 30)
│       │   │   └── data_extraction_rules.xml # Android OS Auto Backup rules (API 31+)
│       │   └── kotlin/com/familylink/buddy/parent/
│       │       ├── MainActivity.kt           # MethodChannels (updater, nsd, audio, notifications, backup)
│       │       ├── BackupStorageHelper.kt    # Native SAF folder/export/restore & 7-day rotation
│       │       ├── ChatMonitorForegroundService.kt # WLAN-gated SSE background notifications
│       │       └── ChatNotificationManager.kt# MessagingStyle notifications & chimes
│       └── lib/
│           ├── l10n/app_strings.dart         # Reactive DE (default) & EN dictionary
│           ├── backup/                       # SettingsBackupService & BackupSettingsScreen
│           ├── health/                       # ProtectionHealthRepository & ProtectionHealthScreen
│           ├── pause_mode/                   # PauseModeRepository (multi-kid fan-out) & PauseModeSheet
│           ├── pairing/                      # LAN discovery, QR scanner & DeviceListScreen
│           ├── volume/                       # Focus & Overview Dashboard, volume & audio stop
│           ├── app_limits/                   # Blacklist, per-day categories, time windows & history
│           ├── bedtime/                      # Bedtime & Wi-Fi automation
│           ├── alarm_clock/                  # Kid Alarm Clock scheduling & remote stop
│           ├── time_bank/                    # Time Coins, chores, rewards & ledger
│           ├── comms/                        # Family Chat, Calls & Chats monitoring
│           ├── screenshot/                   # Silent camera & remote screenshot gallery
│           └── updater/                      # In-app GitHub updater & P2P child APK push
│
├── docs/screenshots/                  # Generated high-resolution PNG README screenshots
└── build/                             # Release artifacts (Web PWA updated locally; signed APKs built in CI)
```

---

## 5. Development & Verification Commands

### 5.1 Running Automated Unit & Widget Tests
```bash
# Unified runner:
./run_tests.sh

# Child Android unit tests (use Android Studio JBR + ANDROID_HOME on macOS if default JDK > 21):
cd apps/child-android && ./gradlew test

# Parent Flutter non-golden unit & widget tests:
cd apps/parent-flutter && flutter test $(ls test/*_test.dart | grep -v generate_readme_screenshots_test.dart)

# Regenerate README screenshots (golden tests):
cd apps/parent-flutter && flutter test --update-goldens test/generate_readme_screenshots_test.dart
```

### 5.2 Running Static Analysis
```bash
cd apps/parent-flutter && flutter analyze
```
*(Must output `No issues found!`)*

### 5.3 Building Release Artifacts
```bash
./build_release.sh
```
*(Compiles Child APK, Parent APK including `:app:lintVitalRelease`, and Parent Web PWA. On machines without `keystore/key.properties`, do NOT commit debug-signed `build/*.apk` files — commit only `build/parent-app-web/` and let `.github/workflows/release.yml` sign and publish the official APKs on `v*` tag push.)*

### 5.4 Deploying Child App to Connected Device / Emulator
```bash
./run_app.sh
```

---

## 6. Ticket-Driven Development & Feature Checklist

When an AI agent or developer implements a bug fix or new feature:
1. **Start From a GitHub Ticket:** Inspect the target issue (`gh issue view <n> --comments`), or clarify scope first (e.g., via `/grill-me`) and create/refine the GitHub ticket before coding.
2. **Analyze & Write a Short PRD with Acceptance Criteria:** Document a concise PRD and strict, testable **Upfront Acceptance Criteria** (`AC-1..AC-n`) in a markdown artifact before writing code, noting cross-platform JSON / `MethodChannel` contracts up front.
3. **Keep the Ticket Updated:** Update the GitHub issue as work progresses (scope clarifications, target release version when fixed before a bump, commit SHA, verification summary, and remaining open follow-ups if any).
4. **Local-First & Security Compliance:** Implement communication via `LocalHttpServer.kt` with `X-Buddy-Token` authentication and zero cloud dependencies.
5. **Localization (All 3 Android Files + Flutter):** Add all string keys to `values/strings.xml` (DE default), `values-de/strings.xml`, and `values-en/strings.xml` in Android, and both `AppStringsDe` and `AppStringsEn` in `lib/l10n/app_strings.dart`.
6. **Theme & Edge-to-Edge Safe-Area Compliance:** Use `Theme.of(context).colorScheme` exclusively and protect all modals and scrollable lists against Android's 48dp 3-button virtual navigation bar + keyboard insets.
7. **Unit & Widget Tests:** Add corresponding tests in `apps/child-android/app/src/test/` and `apps/parent-flutter/test/` (including `localization_test.dart` and cross-platform payload contract tests).
8. **Independent QA Review & Verification:** Verify cross-platform contract parity, security, localization, and acceptance criteria via an independent Reviewer Sub-Agent, and confirm Android `./gradlew test`, `flutter analyze`, Flutter tests, and `./build_release.sh` (including `:app:lintVitalRelease`) all exit `0`.

---

## 7. Versioning & Release Policy

- **Explicit Request Only:** Only create or increment app versions when the user explicitly requests it. Never bump or tag automatically.
- **Sync First:** Always run `git fetch --all --tags` before bumping to confirm the latest remote `v*` tag on `origin/main`.
- **Semantic Versioning & Build Number:** Increment patch version (e.g. `1.2.8` → `1.2.9`) and build number / `versionCode` (e.g. `+20` → `+21`) consistently across:
  1. `apps/child-android/app/build.gradle.kts` (`versionCode`, `versionName`)
  2. `apps/parent-flutter/pubspec.yaml` (`version: X.Y.Z+N`)
  3. `apps/parent-flutter/lib/updater/updater_service.dart` (`currentVersion`, fallback `tagName`, both `User-Agent` headers)
  4. `README.md` (version badge, release download header, architecture tree if modules changed, and concise `What's New` release summary against the previous minor/patch baseline)
  5. Flutter version tests (`updater_test.dart`, `volume_and_updater_coverage_test.dart`, `volume_state_test.dart`, `widget_test.dart`, `generate_readme_screenshots_test.dart`)
  6. `build/parent-app-web/` (via `./build_release.sh --web-only` or `--all`, checking `build/parent-app-web/version.json`)
- **Update README Before Tagging:** Ensure `README.md` reflects the new version and concisely summarizes what changed (e.g., `1.2.x` highlights vs. `v1.1`).
- **Annotated Tag With Brief Summary:** Create an **annotated tag** (`git tag -a vX.Y.Z -m "..."`) summarizing the key changes compared to the previous patch release (bullet list of shipped tickets/features/fixes).
- **Push & Publish:** Push `origin main` + tag `vX.Y.Z` to trigger `.github/workflows/release.yml` for permanent-keystore signed APKs and GitHub Release publishing.
- **Close Completed Tickets:** Close the corresponding 1 or more GitHub issues (`gh issue close <n> --comment "..."`) with the release version, commit SHA, brief summary, and verification results (leaving partially implemented tickets open with a note on what remains).
