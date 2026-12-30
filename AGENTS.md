# AGENTS.md — Agentic Engineering Guidelines & System Architecture

> **Notice for AI Coding Agents:** This document defines mandatory workflows, architectural constraints, security rules, closed-bug regression guardrails, and release policy for **FamilyLink Buddy**.

---

## 1. Agentic Roles & Orchestration Loop

Follow the **Orchestrator & Specialized Sub-Agent Pattern**:
* **Orchestrator (Planner):** Manages planning, task breakdown, tracking, and verification. Defines testable upfront Acceptance Criteria (`AC-1..AC-n`) before coding. Diagnoses failures and dispatches targeted sub-agents instead of manual hacks.
* **Mandatory Independent Reviewer Sub-Agent:** Before declaring any feature or `/goal` complete, a dedicated Reviewer Sub-Agent MUST independently audit:
  1. Automated tests (100% passing across Child Android `./gradlew test` and Parent Flutter `flutter test`).
  2. Static analysis (`flutter analyze`: 0 errors, 0 warnings).
  3. Cross-platform JSON parity, EN/DE localization parity, dark/light theme & safe-area compliance, closed-bug guardrails, version parity, and acceptance criteria.
  4. Release build integrity (`./build_release.sh`, including `:app:lintVitalRelease` on Parent Android).

---

## 2. Core Architectural Principles (Non-Negotiable)

### 2.1 100% Local-First & Zero-Cloud (No Firebase)
* **Never reintroduce cloud backends, Firebase, Firestore, cloud LLM APIs, or external servers.**
* All traffic stays strictly on local Wi-Fi peer-to-peer HTTP (port `8085`). Screenshots, photos, chat, and usage metrics never leave the home network (F-Droid / direct-APK ready).

### 2.2 Security & Authentication (`X-Buddy-Token`)
* `LocalHttpServer.kt` listens on port `8085`. Every privileged endpoint MUST validate `X-Buddy-Token: <token>` (or `Authorization: Bearer <token>` / `?token=<token>`) against `FamilyTimeRepository`. Unauthenticated calls return `HTTP 401`. Only `/status` and initial `/pair` are public.

### 2.3 Dynamic Network Discovery (mDNS & Subnet Probe)
* Child advertises `_familylinkbuddy._tcp` (`FamilyLinkBuddy-<deviceId>`) via `NsdManager` + `ConnectivityManager.NetworkCallback`. Parent (`LanDiscoveryService` / `DeviceRediscoveryCoordinator`) discovers via native NSD/mDNS, active `/24` probing (`GET http://<ip>:8085/status`), or web proxy `/api/buddy/discover` without re-pairing.

### 2.4 Multi-Language Parity (DE Default & Full EN)
* **Every user-facing string MUST support German (default) and English.**
* **Android (`apps/child-android/app/src/main/res/`):** `values/strings.xml` (DE default), `values-de/strings.xml` (DE), and `values-en/strings.xml` (EN) MUST keep identical keys and format placeholders (enforced by `LocalizationResourcesTest.kt`). Never hardcode UI strings in Kotlin/Compose.
* **Flutter (`apps/parent-flutter`):** `lib/l10n/app_strings.dart` (`AppStringsDe` default, `AppStringsEn`, manual override `app_language_override`). Access via `context.strings.<key>` / `AppStrings.of(context).<key>` and cover in `test/localization_test.dart`.

### 2.5 UI Styling, Theme Awareness & Android Edge-to-Edge Safe Areas
* Never hardcode `Colors.white`, `Colors.black`, or fixed light/dark slate hexes in Flutter; use `Theme.of(context).colorScheme` and `textTheme`.
* **Edge-to-Edge & 48dp 3-Button Nav Bar Compliance (Mandatory):**
  * **Modal Bottom Sheets:** Always pass `useSafeArea: true` to `showModalBottomSheet`, wrap body in `Padding(padding: EdgeInsets.only(bottom: MediaQuery.viewInsetsOf(context).bottom), child: SafeArea(top: false, child: ...))`, and clamp `maxHeight` so pinned actions sit above both nav bar and keyboard without double-padding.
  * **Scrollable Screens:** Add `+ MediaQuery.paddingOf(context).bottom` to explicit bottom padding (plus `72–88px` when a FAB is present).
  * **Widget Tests:** Verify new modals/screens under `412 × 800` with `48dp` bottom `padding`/`viewPadding` (`test/safe_area_insets_test.dart`).

### 2.6 Strict Rollback on Sync Failure (Parent App)
* Mutating LAN operations (App Limits, Blacklist, Bedtime, Alarm Clock, Time Bank) must roll back optimistic UI/memory state and `SharedPreferences` cache if the child tablet is unreachable or returns non-2xx.

### 2.7 Mandatory Bug-Fix Regression Rule & Closed-Bug Guardrails
* **Rule (Non-Negotiable):** Every bug fix MUST add:
  1. A **deterministic automated regression test** that would have failed before the fix.
  2. A **concise guardrail row** in the table below (when rooted in a cross-platform, OS API, lifecycle, or release pitfall) **before closing the ticket**.

| Ticket / Bug | Guardrail (Do Not Regress) | Automated Regression Tests |
| :--- | :--- | :--- |
| **#5** Morning Wi-Fi re-enable failure | Bedtime wake-up schedules must re-enable Wi-Fi reliably across weekday/school-day transitions and wake the screen safely when toggling via Settings panel. | `BedtimeScheduleLogicTest.kt`, `BedtimeScheduleSchoolDaysTest.kt`, `BedtimeWifiEnforcementTest.kt` |
| **#6** Missing chat notifications | Keep `TRANSPORT_WIFI`-gated SSE background notifications (`ChatMonitorForegroundService`), unread counts, and child chat notifications covered on both platforms. | `WalkieTalkieChatLogicTest.kt`, `LocalHttpServerCommsTest.kt`, `family_chat_test.dart` |
| **#21** Chat scroll & 30-day retention | Keep reverse-anchored chat (`reverse: true` / `reverseLayout = true`) opening on index `0` (newest) and purge chat history older than 30 days. | `ChatRetentionAndScrollTest.kt`, `family_chat_scroll_and_retention_test.dart` |
| **#23** Screenshot / camera error diagnostics | Return structured `source`/`screenInteractive`/`keyguardLocked` error JSON; Parent UI must route camera errors to camera-specific banners/SnackBars (never screenshot text). | `ScreenshotLogicTest.kt`, `AudioAndCameraLogicTest.kt`, `screenshot_and_comms_coverage_test.dart` |
| **#25** Child widget categories & scrollability | Differentiate per-category pools (`CategoryTimeSummary`), clamp app rows strictly to their own category pool (and per-app cap), track persistent `packageLastUsedMillis`, and render all apps in a scrollable Glance `LazyColumn` (no 3-app cap). | `FamilyTimeDataTest.kt`, `WidgetAndUiLogicTest.kt` |
| **#26** False-positive screenshot sleep error | **Never pre-block `AccessibilityService.takeScreenshot()`** on `Display.state != STATE_ON` or `!isInteractive`. Classify `screen_off` only in `onFailure(ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR)` when **both** `!isInteractive` AND `displayState ∈ {STATE_OFF, STATE_DOZE, STATE_DOZE_SUSPEND}`. | `ScreenshotLogicTest.kt` |
| **#38** Child 3-minute countdown overlay not triggered for shared category pool | `WidgetUpdateService.evaluateOverlayLockState()` must clamp per-app remaining via `categoryRemainingMinutes` (shared pool) — not just `totalRemainingMinutes` — when computing countdown triggers. Foreground package must be resolved from `AppLimitsManager.activePackageName` (live WifiAccessibilityHelperService tracking) as primary, with `UsageStatsManager` fallback. Countdown seconds reflect effective remaining minutes of the active shared category. Dismiss key must not suppress warnings across different categories. | `WidgetAndUiLogicTest.kt` (`testOverlayCountdown_*` regression tests), `FamilyTimeDataTest.kt` (`testAppUsageEffectiveRemainingMinutes_withCategoryRemaining`) |
| **Version drift** (`UpdaterService` stuck at `1.2.10`) | Keep `UpdaterService.currentVersion` as the single Dart version literal (with derived `fallbackTagName` / `userAgent`) synced with `pubspec.yaml`, `build.gradle.kts`, `README.md`, and `build/parent-app-web/version.json`. | `version_consistency_test.dart`, `VersionConsistencyTest.kt` |
| **Parent widget typography & tap targets** | Keep all Parent Android widget XML labels `>= 12sp` (`widget_device_name >= 17sp`, `widget_screen_time_text >= 13sp`, `qab_device_name >= 16sp`), preserve all view IDs, and keep action buttons `>= 48dp` tall. | `parent_widget_layout_test.dart` |
| **#27** Security audit hardening | Never disclose/overwrite tokens via unauthenticated `/pair` or fail open on empty token; no wildcard CORS (`*`); redact query strings in logs; rate-limit `/pair`; enforce 1–50 MB `Content-Length`, signing-cert verification, `USER_ACTION_REQUIRED`, and GitHub HTTPS allowlist on updates; keep alarm/bedtime receivers `exported="false"`; exclude sensitive Parent `SharedPreferences` from cloud backups; use dedicated 6-digit numeric pairing codes. | `SecurityAuditRegressionTest.kt`, `security_audit_test.dart` |

### 2.8 Cross-Platform Version Parity
* Every release bump MUST keep `X.Y.Z` and build number `N` identical across all 5 locations:
  1. `apps/child-android/app/build.gradle.kts` (`versionCode = N`, `versionName = "X.Y.Z"`)
  2. `apps/parent-flutter/pubspec.yaml` (`version: X.Y.Z+N`)
  3. `apps/parent-flutter/lib/updater/updater_service.dart` (`static const String currentVersion = 'X.Y.Z';` — `fallbackTagName` and `userAgent` derive from it)
  4. `README.md` (badge `Version-vX.Y.Z-`, `(latest: **vX.Y.Z**)`, `Download Pre-Compiled Release Artifacts (vX.Y.Z)`)
  5. `build/parent-app-web/version.json` (rebuilt via `./build_release.sh --web-only`)
* Enforced automatically on both suites by `apps/parent-flutter/test/version_consistency_test.dart` and `apps/child-android/app/src/test/java/com/familylink/buddy/child/VersionConsistencyTest.kt`.

---

## 3. App Rules & Feature Implementation Details

* **3.1 QR-Code Pairing:** Payload `{v:1, deviceId, deviceName, ip, port:8085, token}`. `MobileScanner` → `PairingQrPayload.tryParse()` → verify `GET /status` with `X-Buddy-Token` → persist in `PairingRepository`.
* **3.2 Audio Detection & Remote Stop:** `AudioPlaybackManager` exposes `isMusicActive` + media metadata in `GET /volume_report`. `POST /stop_audio` requests/abandons `AUDIOFOCUS_GAIN_TRANSIENT` and sends `KEYCODE_MEDIA_PAUSE` + `KEYCODE_MEDIA_STOP`.
* **3.3 Silent Remote Camera:** `POST /take_camera_photo?facing=front|back&flash=false`. `SilentCameraManager.kt` uses Camera2 (`ImageReader` JPEG 1280×720), enforces `FLASH_MODE_OFF` when `flash == false`, 6s watchdog.
* **3.4 Remote Screenshot:** `GET|POST /take_screenshot` via `AccessibilityService.takeScreenshot()` (no `MediaProjection`). Always call `takeScreenshot()` directly; see §2.7 `#26`.
* **3.5 App Blacklist & Assistant Blocking:** `WifiAccessibilityHelperService.kt` + `ForegroundAppTracker` trigger `GLOBAL_ACTION_HOME` + Toast on blacklisted apps / Assistant bypasses. Endpoints: `GET /installed_apps`, `GET /app_history`.
* **3.6 Shared Category Limits, Per-Day Schedules, Time Windows & Per-App Caps:** Supports `dailyLimitsByDay` (ISO `"1".."7"`, `0..1440`), same-day/overnight time windows (bonuses cannot bypass), `perAppLimitsMinutes`, overlay-resilient tracking, midnight reset. Endpoints: `POST /set_app_rules`, `GET /get_app_rules`, `POST /toggle_block_app`, `POST /add_bonus_minutes`.
* **3.7 Household Pause Mode:** `POST /pause_mode`, `POST /resume_mode`, `GET /pause_mode` (compact state in `/status` & `/volume_report`). Evaluated first in `AppLimitsManager`, persisted in `app_limits_prefs`, auto-expires. Only own app, launcher, overlays, PIN-guarded Settings, dialer/emergency/contacts (+ learning apps when `allowLearningApps`) are exempt. Parent `PauseModeRepository` fans out across 1 or all devices.
* **3.8 Protection Health Check:** `ProtectionHealthChecker.kt` evaluates 15 checks (4 critical incl. Accessibility zombie state, 9 warnings). Exposed via `GET /health_status` and compact fields in `/status` & `/volume_report`.
* **3.9 Daily Automatic Settings Backup & Restore:** `backup_rules.xml` & `data_extraction_rules.xml` explicitly `<exclude>` `FlutterSharedPreferences.xml` and `familylink_chat_monitor_prefs.xml` so tokens/device IDs/PINs never enter cloud backups (#27). `BackupStorageHelper.kt` registers `MethodChannel('com.familylink.buddy.parent/backup')` (`3001–3003`) for 7-day rotating local/SAF backups. `SettingsBackupService` produces schema v1 JSON bundles.
* **3.10 Bedtime, Kid Alarm Clock, Time Bank & Family Chat:** Bedtime (`POST|GET /set_schedule`, `/get_schedule`); Alarm Clock (`USE_EXACT_ALARM`, `POST /set_alarm`, `GET /get_alarm`, `POST /stop_alarm`); persistent Time Coin wallet + celebration UI; Family Chat (text + `.m4a` voice, waveforms, edit/delete, reactions, delivery/read checkmarks, WhatsApp-style date separators, `TRANSPORT_WIFI`-gated SSE notifications).
* **3.11 Screen Lock, Anti-Tamper & 4-Digit PIN:** `POST /lock_screen` → `GLOBAL_ACTION_LOCK_SCREEN`. `AntiTamperDetector.kt` + `ParentPinManager.kt` block Settings/Accessibility tampering and uninstall attempts (`GLOBAL_ACTION_BACK` + Toast).

---

## 4. Repository Structure & Key Files

```
familylink-buddy/
├── AGENTS.md, README.md, LICENSE, build_release.sh, run_tests.sh, run_app.sh
├── .github/workflows/release.yml           # Signed release APKs + Web PWA CI
├── apps/
│   ├── child-android/                      # Kotlin + Jetpack Compose + Glance Widget
│   │   ├── app/src/main/res/{values,values-de,values-en}/strings.xml
│   │   ├── app/src/main/java/com/familylink/buddy/child/
│   │   │   ├── data/                       # AppLimits*, ForegroundAppTracker, ProtectionHealthChecker,
│   │   │   │                               # BedtimeWifiPolicy, AlarmClockConfig, TimeBankData,
│   │   │   │                               # AudioPlaybackManager, SilentCameraManager, FamilyTime*,
│   │   │   │                               # AntiTamperDetector, AccessibilityAutoRecovery, ParentPinManager
│   │   │   ├── service/                    # LocalHttpServer, WifiAccessibilityHelperService,
│   │   │   │                               # WidgetUpdateService, NsdHelper, CommsActivity, KidAlarmService
│   │   │   ├── widget/                     # FamilyBuddyWidget (Glance LazyColumn), Receiver
│   │   │   └── ui/                         # SetupWizardScreen, SetupGuideDialog, SharedPoolDashboard, etc.
│   │   └── app/src/test/.../               # Unit tests incl. LocalizationResourcesTest, VersionConsistencyTest
│   └── parent-flutter/                     # Flutter Android & Web PWA
│       ├── android/app/src/main/           # AndroidManifest, backup_rules, MainActivity, BackupStorageHelper,
│       │                                   # ChatMonitorForegroundService, ChatNotificationManager
│       ├── lib/                            # l10n/app_strings.dart, backup/, health/, pause_mode/, pairing/,
│       │                                   # volume/, app_limits/, bedtime/, alarm_clock/, time_bank/, comms/,
│       │                                   # screenshot/, updater/ (updater_service.dart = single version const)
│       └── test/                           # Unit/widget tests incl. version_consistency_test.dart
├── docs/screenshots/                       # Generated PNG README screenshots
└── build/                                  # Web PWA updated locally; signed APKs built in CI
```

---

## 5. Development & Verification Commands

```bash
# Child Android unit tests (incl. LocalizationResourcesTest & VersionConsistencyTest):
cd apps/child-android && ./gradlew test

# Parent Flutter static analysis (must output "No issues found!"):
cd apps/parent-flutter && flutter analyze

# Parent Flutter non-golden unit & widget tests (incl. version_consistency_test.dart):
cd apps/parent-flutter && flutter test $(ls test/*_test.dart | grep -v generate_readme_screenshots_test.dart)

# Regenerate README golden screenshots:
cd apps/parent-flutter && flutter test --update-goldens test/generate_readme_screenshots_test.dart

# Release build (do NOT commit debug-signed build/*.apk or Flutter 3.50 pubspec.lock):
./build_release.sh
```

---

## 6. Ticket-Driven Development & Ticket Update Checklist

> **Applies to every ticket type** — feature, enhancement, bug, security, chore, and release tickets. The GitHub ticket is the source of truth throughout development: update it whenever scope, progress, code, or verification changes.

1. **Inspect / Create GitHub Ticket:** Read `gh issue view <n> --comments` (or clarify scope and create the ticket before coding). Search existing open/closed tickets first to avoid duplicates.
2. **Write Short PRD & Upfront Criteria:** Define testable `AC-1..AC-n` and note cross-platform JSON / `MethodChannel` contracts.
3. **Keep Any Ticket Updated During Development:** For **all ticket types** (feature, enhancement, bug, security, chore, release), post progress updates, target version, commit SHA, verification summary, and any open follow-ups via `gh issue comment <n>` / `gh issue edit <n>`. Keep labels, assignees, milestone, and the PRD/AC checklist current; update the ticket when scope changes, code is pushed, or verification results change.
4. **Local-First & Security:** LAN HTTP port `8085` with `X-Buddy-Token`; zero cloud dependencies.
5. **Localization Parity:** Update all 3 Android `strings.xml` files and both `AppStringsDe` / `AppStringsEn`.
6. **Theme & Safe-Area Compliance:** Use `Theme.of(context).colorScheme` and protect modals/lists from the 48dp 3-button nav bar + IME.
7. **Regression & Unit Tests (Mandatory for Bug Fixes):** Add deterministic tests that would have failed before the fix, plus a guardrail entry in **§2.7** when closing a bug rooted in an OS/lifecycle/parity/release pitfall. Feature/enhancement tickets must add unit/widget tests covering their acceptance criteria.
8. **Independent QA Review & Verification:** Verify contract parity, localization, version consistency, and acceptance criteria via an independent Reviewer Sub-Agent; confirm Android `./gradlew test`, `flutter analyze`, Flutter tests, and `./build_release.sh` (incl. `:app:lintVitalRelease`) exit `0`.
9. **Close Any Completed Ticket:** Close completed tickets of any type with a closing comment (release URL, commit SHA, CI run URL, verification summary, AC checklist) and leave partially implemented tickets open with a status comment.

---

## 7. Versioning & Release Policy

- **Explicit Request Only:** Only bump or tag versions when the user explicitly requests it.
- **Sync First:** Run `git fetch --all --tags` to confirm the latest remote `v*` tag on `origin/main`.
- **Update All 5 Version Locations (§2.8):** `build.gradle.kts`, `pubspec.yaml`, `updater_service.dart` (`currentVersion` only — `fallbackTagName`/`userAgent` derive from it), `README.md` (badge, `latest:`, download heading, `What's New`), and `build/parent-app-web/` (via `./build_release.sh --web-only`).
- **Automated Gate:** Both `version_consistency_test.dart` (Flutter) and `VersionConsistencyTest.kt` (Android) MUST pass before committing/tagging.
- **Annotated Tag & Push:** Create `git tag -a vX.Y.Z -m "..."` summarizing shipped tickets/changes, then push `origin main` + `vX.Y.Z` to trigger `.github/workflows/release.yml`.
- **Close Completed Tickets (Any Type):** Update release notes, close completed GitHub issues of any type (`gh issue close <n> --reason completed`) with release URL, commit SHA, CI run URL, verification summary, and AC checklist. Leave partially implemented tickets open with a status comment.
