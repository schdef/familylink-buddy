# FamilyLink Buddy 🟢

> **The 100% Local-First, Zero-Cloud Companion for Android Parental Control.**
>
> FamilyLink Buddy gives parents real-time visibility, audio controls, silent camera checks, communication monitoring, bedtime Wi-Fi automation, category app limits, and screen controls for their children's Android tablets — **completely offline on your home Wi-Fi**, without cloud accounts, Firebase, subscriptions, or external servers.

[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](https://opensource.org/licenses/MIT)
[![Version](https://img.shields.io/badge/Version-v1.2.8-informational.svg)]()
[![Build Status](https://img.shields.io/badge/Build-Passing-brightgreen.svg)]()
[![Platform](https://img.shields.io/badge/Platform-Android%20%7C%20Flutter%20%7C%20Web%20PWA-blue.svg)]()
[![Privacy](https://img.shields.io/badge/Privacy-100%25%20Local--First-green.svg)]()
[![Language](https://img.shields.io/badge/Language-English%20%7C%20Deutsch-orange.svg)]()
[![Architecture](https://img.shields.io/badge/Cloud-Zero--Cloud%20(Local%20REST)-success.svg)]()

---

## 📱 Visual Overview & Screenshots

| Parent Control Dashboard (`Focus` & `Quick Pause`) | 1-Second QR-Code Pairing |
| :---: | :---: |
| <img src="docs/screenshots/parent_dashboard.png" width="360" alt="Parent Control Dashboard" /> | <img src="docs/screenshots/parent_pairing.png" width="360" alt="1-Second QR-Code Pairing" /> |
| *Real-time Spotify track info, 1-tap remote audio stop, live alarm & shared-pool status, and Quick Pause presets.* | *Instant local Wi-Fi pairing via QR-code scan or IP/PIN entry without accounts or cloud setup.* |

| Instant Household Pause / Focus Mode | Multi-Kid Device List & Household Pause |
| :---: | :---: |
| <img src="docs/screenshots/parent_pause_mode.png" width="360" alt="Instant Household Pause & Focus Mode" /> | <img src="docs/screenshots/parent_device_list.png" width="360" alt="Multi-Kid Device List & Household Pause" /> |
| *`PauseModeSheet`: Dinner (30m), Homework (60m) with Learning-app access, custom duration/label, audio stop, and 1-child or All-children targeting.* | *`DeviceListScreen`: Household Pause All card (`Dinner`, `Homework`, `Resume All`), live LAN status, paused & health badges, and Time Bank / Chat shortcuts.* |

| Protection Health Check | Daily Automatic Settings Backup & Restore |
| :---: | :---: |
| <img src="docs/screenshots/parent_protection_health.png" width="360" alt="Protection Health Check" /> | <img src="docs/screenshots/parent_backup_settings.png" width="360" alt="Daily Automatic Settings Backup & Restore" /> |
| *`ProtectionHealthScreen`: 15 live critical & feature permission checks (including Accessibility zombie detection) with actionable fix guidance.* | *`BackupSettingsScreen`: 7-day rotating local/SAF daily auto-backups, Android OS Auto Backup support (zero cloud SDKs), manual export, and validated restore.* |

| WhatsApp-Style Family Chat & Voice Notes | Time Bank & Task Rewards |
| :---: | :---: |
| <img src="docs/screenshots/parent_walkie_talkie_chat.png" width="360" alt="WhatsApp-Style Family Chat & Voice Notes" /> | <img src="docs/screenshots/parent_time_bank.png" width="360" alt="Time Bank & Task Rewards" /> |
| *`CommsScreen`: parent-child text chat, `.m4a` voice messages with 24-bar waveforms, delivery/read checkmarks, edit/delete, and emoji reactions.* | *`TimeBankScreen`: persistent Time Coin wallet, chore/task rewards, and shared pool ledger.* |

| Kid Alarm Clock | App Limits, Per-Day Schedules & Time Windows |
| :---: | :---: |
| <img src="docs/screenshots/parent_alarm_clock.png" width="360" alt="Kid Alarm Clock" /> | <img src="docs/screenshots/parent_app_limits.png" width="360" alt="App Limits, Per-Day Schedules & Time Windows" /> |
| *`AlarmClockScreen`: weekday wake-up schedule, snooze, and remote alarm stop.* | *Shared daily pools with weekday/weekend or custom per-day limits (e.g. Mon–Fri 30 min · Sat–Sun 60 min), allowed time windows, per-app caps, and quick bonus buttons.* |

| Communication & Calls Monitor | WhatsApp & SMS Message Feeds |
| :---: | :---: |
| <img src="docs/screenshots/parent_calls_monitoring.png" width="360" alt="Calls Activity Monitoring" /> | <img src="docs/screenshots/parent_chats_monitoring.png" width="360" alt="Chats & Messaging Monitoring" /> |
| *Live call logs (Incoming, Outgoing, Missed), call durations, contact avatars, and search.* | *Chat notifications log from WhatsApp and SMS with search, app filters, and thread history.* |

| Bedtime & Nightly Wi-Fi Automation | Silent Camera & Remote Screenshots |
| :---: | :---: |
| <img src="docs/screenshots/parent_bedtime.png" width="360" alt="Bedtime Schedule & Wi-Fi Automation" /> | <img src="docs/screenshots/parent_camera_screenshots.png" width="360" alt="Silent Camera & Remote Screenshots" /> |
| *Automated bedtime/wake-up hours, weekday selection, and auto Wi-Fi deactivation.* | *Silent front/back camera photo capture (flash OFF) and live remote screen capture gallery.* |

---

## 🌟 Why FamilyLink Buddy?

Google Family Link is useful for high-level administration, but it lacks critical real-time tools for parents at home:
* *How do I stop Spotify or YouTube from playing in the kid's bedroom after bedtime?*
* *How can I see what track/artist is currently playing or if my child is still awake?*
* *How can I check who my child is calling or texting without invading their device physically?*
* *How can I grant bonus screen time (+15m / +30m) for good behavior with 1 tap?*
* *How can I check their screen activity or take a silent camera photo when they don't respond?*
* *How do I ensure the tablet Wi-Fi is automatically turned off during bedtime so they sleep?*
* *How do I control the tablet from my desktop PC, Mac, Linux laptop, or iPhone without installing an APK?*

Most third-party parental control apps upload private screenshots, camera photos, and activity logs to commercial cloud servers. **FamilyLink Buddy is 100% Local-First:**
- 🛡️ **Zero Cloud & Zero Firebase:** No accounts, no passwords, no servers. All data stays strictly inside your home Wi-Fi network.
- ⚡ **Lightning Fast (50–100ms):** Direct peer-to-peer REST communication over LAN (port 8085).
- 🌐 **Available as Android APK & Progressive Web App (PWA):** Control from your Android phone, or run directly in any desktop/mobile web browser (Chrome, Edge, Safari, Firefox) as an installable standalone PWA.
- 👨‍👩‍👧 **Multi-Kid Support:** Seamlessly switch between multiple children's tablets from a single unified dashboard.
- 🌍 **Full Multi-Language Support (EN & DE):** Automatic system language detection with in-app manual toggle between German (default) and English.
- 🔓 **F-Droid & Direct APK Ready:** No proprietary Google Play Services dependencies.

---

## 🆕 What's New in v1.2.8

* **Daily Automatic Settings Backup & Protection Health Check:** Parent app now automatically saves daily rotating local backups (last 7 days via Storage Access Framework or app backup folder) alongside Android OS Auto Backup rules, with 1-tap manual export and validated restore (plus best-effort LAN sync to online child tablets). A new **Protection Health** monitor (`GET /health_status`) checks all 15 critical & recommended permissions on the child tablet (including Accessibility zombie detection) and surfaces actionable status banners and badges on the Focus tab, Overview tab, and Device List.
* **Instant Household "Pause All / Homework & Dinner Mode":** Pause one child or **all paired children's devices simultaneously** with 1-tap presets (`Dinner 30m`, `Homework 60m` with optional Learning-app access, or custom duration/label) over LAN (`POST /pause_mode`, `POST /resume_mode`), stopping active media, enforcing strict essential-only exemptions on the tablet, and displaying a calm live countdown banner and floating pill until expiry or `Resume Now`.

### Previous Release Highlights (v1.2.7)

* **Android Edge-to-Edge & Virtual Navigation Bar Safe-Area Fixes (Parent App):** Pinned bottom sheet action bars (`Save`/`Cancel`, `Confirm`), all scrollable screens (`AppLimits`, `DeviceList`, `TimeBank`, `Calls`, `Chats`, `Volume`, `Screenshot`, `Bedtime`, `AlarmClock`), and system navigation bar styling now dynamically respect Android's 3-button virtual navigation bar and keyboard insets so controls are never overlaid on Android 15/16 devices.

### Previous Release Highlights (v1.2.6)

* **Per-Day Time Limits for App Categories (#7):** Configure different daily screen-time limits per weekday — choose **Every day**, **Weekdays & Weekend** (e.g., Mon–Fri 30 min & Sat–Sun 60 min), or **Custom per day** (Mon–Sun, including `0` min to block a category on specific days) with full EN/DE localization, automatic midnight rollover, and seamless coexistence with allowed time windows and Time Bank bonuses.

### Previous Release Highlights (v1.2.5)

* **WhatsApp-Style Delivery & Read Checkmarks:** Sent (`✓`), Delivered (`✓✓` grey), and Read (`✓✓` blue) receipts across both Child Android and Parent Flutter with live SSE updates and background delivery acknowledgements (`POST /comms/messages/delivered`).
* **Active `MessagingStyle` Chat Notifications & Foreground Chimes:** Fresh `IMPORTANCE_HIGH` channels (`family_chat_messages_v2` / `family_chat_parent_v2`) with explicit sound, vibration (`VIBRATE` permission added on Parent Android), message stacking, and in-chat foreground chimes on both devices.
* **Strict Rollback on Sync Failure (Parent App):** Bedtime schedules, App Limits, blacklist toggles, and Time Bank settings now cleanly roll back both UI/memory and local cache whenever the child tablet is unreachable or returns an error.

### Previous Release Highlights (v1.2.4)

* **Persistent Time Coin Wallet & Kid Activation:** Time Coins now persist indefinitely in the child's Time Account across days instead of resetting or activating automatically; children choose when and how many coins to redeem into daily screen time directly on the tablet.
* **Coin Award Notification & Full-Screen Celebration:** Receiving new coins triggers a localized notification on the child tablet that launches an auto-dismissing full-screen golden coin animation with the awarded amount, task reason, and updated balance.
* **Dismissible Countdown / Locked Overlay:** Added a close (`✕`) button with smart re-show suppression to the child's floating 3-minute countdown / `"Gesperrt"` overlay widget.

### Previous Release Highlights (v1.2.3)

* **Allowed Time Windows per App Category:** Parents can now restrict any shared category (e.g., *Games* from `15:00 – 19:00`) to specific daily allowed hours, supporting same-day and overnight windows, automatic Home kickout outside allowed hours (including mid-play boundary checks), localized status pills on both the Child Dashboard and Parent App, and priority enforcement that prevents bonuses from bypassing schedule restrictions.

### Previous Release Highlights (v1.2.2)

* **WLAN-Gated Background Chat Notifications (`Variante 1`):** Native Android `ChatMonitorForegroundService` (`TRANSPORT_WIFI`-gated) with a sleeping LAN SSE stream (`/comms/events`) on Parent Android so incoming child chat messages trigger notifications immediately in the home Wi-Fi while using zero polling/battery outside Wi-Fi, paired with Android 13+ `POST_NOTIFICATIONS` permission reliability, clock-skew-safe read cursors, and duplicate-open prevention.
* **Focus & Overview Parent Dashboard (`Fokus` | `Übersicht`):** Reorganized `VolumeControlScreen` into a streamlined default `Fokus` tab (Live Screenshot, Live Alarm Check status, Shared Category remaining time, Media Volume + Active Audio Stop, expandable Ringtone/Alarm sliders) and an organized `Übersicht` tab for all remaining tools.

### Previous Release Highlights (v1.2.1)

* **Full EN & DE Localization (German Default):** Complete English and German translations across both Child Android (`values/strings.xml`, `values-de/strings.xml`, `values-en/strings.xml`) and Parent Flutter apps/PWA (`AppStringsDe`, `AppStringsEn`), with German (`de`) as the default fallback language.
* **Accurate Shared Category Timer Fix:** Eliminated double-counting from zombie Accessibility ticker instances, paused tracking reliably on Lock Screen / Keyguard and unresolved foreground states, and prevented `UsageEvents`/`UsageStats` from resurrecting paused or stopped apps.

### Previous Release Highlights (v1.2.0)
* **Family Chat Enhancements:** Added text message editing (`"edited"` / `"bearbeitet"`), emoji reactions, direct-jump native chat notifications (`ChatNotificationService`), and live unread message badges across the dashboard, device list, child home screen, and `FamilyBuddyWidget`.
* **Foreground Category Timer Resilience:** Introduced `ForegroundAppTracker` to keep active category countdowns running cleanly when transient system overlays (`SystemUI`, IME keyboards, permission dialogs, Play Games popups) appear.
* **Multi-Kid & Home Control Expansion:** Added `TimeBankScreen`, `AlarmClockScreen`, and `DeviceListScreen` with direct AppBar Devices navigation and per-device shortcuts.

---

## ✨ Complete Feature Overview

### 🎵 1. Real-Time Audio Playback Detection, Spotify Track Info & Remote Stop
* **Live Audio & Media Metadata:** Automatically detects when audio is playing on the child tablet and displays the active **Track Title** and **Artist** in real-time (Spotify, YouTube, podcasts, audiobooks, games).
* **1-Tap Remote Stop:** Instantly pause playback from the parent app via transient audio focus request and media key events (`KEYCODE_MEDIA_PAUSE`).

### 📞 2. Communication Monitoring: Call Activity Logs
* **Real-Time Call Logging:** Logs all incoming, outgoing, and missed phone/tablet calls with exact timestamps and durations.
* **Smart Filter Chips:** Filter call logs instantly by *All*, *Incoming* (green), *Outgoing* (blue), or *Missed* (red).
* **Search & Contact Lookup:** Search records by contact name or telephone number.
* **100% Offline Cache:** Call history is transferred directly over LAN and cached locally on the parent device.

### 💬 3. Chat & Messaging Notification Feeds
* **WhatsApp & SMS Feeds:** Captures incoming messages from popular messaging apps (WhatsApp, SMS, Messages) via accessibility notification inspection.
* **Thread Grouping:** Automatically aggregates messages by sender and chat thread.
* **Unread Counters & Timestamps:** View thread timeline, unread message badges, and parent reply logs.
* **Privacy Preserving:** Messages never leave your home network; zero cloud synchronization.

### 💬 4. Family Chat & Voice Messages (WhatsApp-Style)
* **100% Local-First Text & Voice Notes:** Exchange text messages and `.m4a` AAC voice messages directly between parent and child over local Wi-Fi (port `8085`) with `X-Buddy-Token` authentication (`CommsScreen` & `CommsActivity`).
* **24-Bar Waveforms & Play/Pause Playback:** Voice clips record live amplitude samples rendered as interactive 24-bar waveforms with instant Play/Pause controls.
* **Edit & Delete:** Senders can edit their own text messages (marked with an `"edited"` / `"bearbeitet"` tag) or delete their own text or voice messages synced across both devices, backed by local SQLite persistence (`family_messages` in `comms_history.db`).
* **Emoji Reactions:** Tap or long-press any message to add or toggle emoji reactions (`❤️`, `😂`, `👍`, `😮`, `😢`, `🙏`).
* **Direct-Jump Notifications & Unread Badges:** Receiving a new message posts a native notification on either the parent phone (`ChatNotificationService`) or child tablet that opens directly into the Chat screen, while unread message count badges appear on the parent dashboard, device list, child home screen, and home-screen widget (`FamilyBuddyWidget`).

### 🪙 5. Time Bank & Chore Rewards
* **Time Coins & Shared Daily Pool:** Track and award Time Coins (`TimeBankScreen`) that convert into shared daily pool extra minutes across the child's device.
* **Configurable Chores & Tasks:** Parents can define custom tasks and chores (`TimeBankTasksScreen`) and award or deduct minutes with one tap.
* **Ledger History:** Full transaction ledger (`TimeBankActivityScreen`) logging awarded rewards, manual adjustments, and usage deltas.

### ⏰ 6. Kid Alarm Clock
* **Weekday Wake-Up Scheduling:** Configure recurring weekday or one-time alarms, custom alarm labels, vibration, and snooze intervals (`5`, `10`, or `15` minutes) from `AlarmClockScreen`.
* **Reliable Exact Wake-Up (`USE_EXACT_ALARM`):** Triggers the full-screen `KidAlarmActivity` and `KidAlarmService` on time even when the tablet is idle.
* **Snooze & Remote Stop:** Children can snooze or dismiss on the tablet, and parents can remotely stop a ringing alarm from the parent app.

### 📸 7. Silent Remote Camera (Flash OFF by default)
* **Silent Camera Snapshot:** Capture a photo on the child tablet from the parent app (Front or Back camera).
* **Guaranteed Flash OFF (`FLASH_MODE_OFF`):** Does not trigger the camera flash, preventing disturbance or sudden glare.
* **Integrated Gallery:** View camera photos with clear badges (`📷 Front Camera` vs `📱 Screenshot`), zoom in full-screen, or delete.

### 🖼️ 8. Remote Screenshots
* **Instant Screen Capture:** Request a real-time screenshot of the tablet's current screen in under 200ms via Android Accessibility.
* **Local Gallery & Batch Deletion:** Stored locally in parent app memory with option to delete individual shots or clear all history.

### 🛑 9. Instant App Blacklist & Google Assistant Blocking
* **Block Specific Apps:** Close unwanted foreground apps (e.g. TikTok, Roblox, browsers, settings) the second they are opened.
* **Google Quick Search Box & Assistant Interception:** Intercepts and blocks `com.google.android.googlequicksearchbox` and Google Assistant overlays to prevent bypassing browser restrictions.
* **Immediate Home Redirect:** Triggers `GLOBAL_ACTION_HOME` and displays a localized warning toast (`"[App] is blocked on this tablet"`).

### 📜 10. 5-Day App History & Available Apps Quick-Block
* **5-Day Launch History:** Chronological log tracking which apps were launched over the past 5 days with timestamps.
* **1-Tap Direct Block:** Instantly block any app directly from the history view.
* **Searchable Available Apps Picker:** Filter and search installed launcher apps with smart Spotify exclusion (ensuring music remains accessible unless explicitly blocked).

### ⏳ 11. Shared Category Limits, Per-Day Schedules, Time Windows & Per-App Caps
* **Shared Category Time Pools:** Group apps into shared categories (e.g. *Games*, *Streaming*, *Social*) with per-app caps (`perAppLimitsMinutes`) inside each shared daily pool.
* **Per-Day Category Schedules (`dailyLimitsByDay`):** Choose **Every day**, **Weekdays & Weekend** (e.g. Mon–Fri 30 min & Sat–Sun 60 min), or **Custom per day** (Mon–Sun, including `0` min to block a category on specific days), with automatic midnight rollover.
* **Allowed Time Windows:** Restrict any category to specific daily allowed hours (e.g. `15:00 – 19:00`, same-day or overnight) that cannot be bypassed by bonus minutes.
* **Reliable Foreground Game Timer Tracking:** `ForegroundAppTracker` combines live foreground accessibility window inspection with `UsageStats` event resolution so transient overlays (`SystemUI`, keyboards, permission prompts, Play Games popups) do not pause active category countdowns.
* **Auto-Close & Quick Bonus Buttons:** Automatically closes apps when quotas or windows are exceeded, and lets parents grant **-15 min**, **+15 min**, or **+30 min** adjustments with one tap.

### 🌙 12. Bedtime Schedule & Wi-Fi Automation
* **Automated Bedtime Hours:** Set specific bedtime and wakeup times per weekday.
* **Nightly Wi-Fi Deactivation:** Automatically disable the tablet's Wi-Fi connection during bedtime hours to ensure peaceful sleep.
* **Multi-Parent Sync & DataStore Persistence:** Bedtime settings are saved in Jetpack DataStore on the child tablet and synced across all parent phones/tablets. Settings persist reliably across app updates and tablet reboots.

### 🚀 13. In-App Updates & Accessibility Persistence
* **1-Tap Parent App Update:** In-app check for latest GitHub releases, background APK download with progress bar, and automatic installation launch.
* **P2P Child Tablet Update:** Push updated APKs from the parent app straight to the child tablet over local Wi-Fi without internet needed on the tablet.
* **Session-Based Self-Update (`PackageInstaller.Session`):** Upgrades the child companion app in-place without triggering Android 13/14 "Restricted Settings" sideload penalties.
* **Zombie Binding Detection & Rate-Limited Auto-Recovery:** `WifiAccessibilityHelperService.isConnectedFlow` monitors real-time service binding health to detect zombie/malfunctioning states (enabled in Android Settings but disconnected). When `WRITE_SECURE_SETTINGS` is granted, `AccessibilityAutoRecovery` automatically re-enables on package replacement (`ACTION_MY_PACKAGE_REPLACED`), boot, and launch, and performs rate-limited bounce recovery (30s cooldown) to rebind zombie services.
* **Separate Timeout vs. Accessibility Diagnostics:** Parent-side diagnostics (`ScreenshotRepository.isTimeoutError` vs. `isAccessibilityError`) and child-side setup cards distinguish transient LAN request timeouts from disconnected/malfunctioning Accessibility services, while a 1-tap warning banner provides instant access to Accessibility Settings.

### 🔒 14. Instant Remote Screen Lock
* **1-Tap Lock Button:** Remotely lock the tablet screen from the parent app at any time via Android Accessibility actions.

### 👨‍👩‍👧 15. Multi-Kid Management & Fast Routing
* **Multiple Children & Tablets:** Pair and manage multiple tablets concurrently via `DeviceListScreen` with live LAN online/offline status, auto-reconnect, unread chat count badges, and per-device **Time Bank** and **Chat** shortcuts.
* **AppBar Devices Shortcut & Top-Bar Switcher:** Jump directly from `VolumeControlScreen` to `DeviceListScreen` via the AppBar **Devices** icon without unpairing, or toggle between children via the header dropdown.
* **Direct Dashboard Routing & Quick Action Tiles:** Auto-routes directly to the active child's dashboard with quick action tiles including **Chat** (`CommsScreen`, with live unread badge), **Time Bank** (`TimeBankScreen`), **Kid Alarm** (`AlarmClockScreen`), and "+ Add Child" pairing.

### 📲 16. Zero-Config 1-Second QR-Code Pairing
* **No IP Typing:** The child tablet displays a high-contrast QR code containing local network discovery information and a random security token.
* **Instant Verification:** The parent app scans the QR code with its camera, verifies connectivity via `GET /status`, and pairs immediately.

### 🔄 17. Dynamic mDNS & Subnet Auto-Discovery
* **DHCP & Wi-Fi Switching Resilience:** If your home router assigns a new IP address or you switch to a different Wi-Fi network, the child tablet automatically re-advertises `_familylinkbuddy._tcp` via Android `NsdManager` + `ConnectivityManager.NetworkCallback`. The parent app automatically rediscovers the new IP via native NSD/mDNS, active subnet probing, or the `/api/buddy/discover` host proxy (in web mode) without requiring re-pairing.

### 🛡️ 18. Guided Setup Wizard (Android 13/14/15)
* **Bypass "Restricted Settings":** Step-by-step visual guidance helping non-technical parents navigate Android's *"Allow Restricted Settings"* prompt.
* **Direct Shortcuts:** 1-tap buttons directly open App Info, Accessibility Settings, and Battery Optimization exemptions.

### 🔐 19. Anti-Tamper & 4-Digit Parent PIN
* **Settings Lock:** Accessing the Setup Wizard or configuration on the tablet requires entering a 4-digit parent PIN.
* **Accessibility Watchdog:** Automatically intercepts and blocks attempts by the child to turn off the Accessibility service in Android Settings.

### 🌐 20. Progressive Web App (PWA) Parent App
* **Zero-Install Web App:** Run the parent control app on any device with a modern browser (Chrome, Edge, Safari, Firefox).
* **Installable Standalone App:** Install as a standalone PWA on Windows, macOS, Linux, ChromeOS, iPadOS, or iOS.
* **Self-Host Anywhere:** Serve via any static web server (Nginx, Caddy, Apache, or Python's `http.server`).

### 🌍 21. Complete Multi-Language Support (English & German)
* **Automatic System Locale Detection:** Both Child Android and Parent Flutter/Web apps automatically detect your device language.
* **German Default with Full English Localization:** Defaults to German (`de`) across Android (`values/strings.xml` and `values-de/strings.xml`) and Flutter/Web (`AppStringsDe`), with complete English translations (`values-en/strings.xml` and `AppStringsEn`).
* **Manual In-App Language Toggle:** Switch languages on the fly via the top bar selector (`EN` / `DE`) with persisted preferences.

### ⏸️ 22. Instant Household "Pause All / Homework & Dinner Mode"
* **1-Tap Household & Single-Child Presets:** Pause one tablet or **all paired children's devices simultaneously** for **Dinner (30m)**, **Homework (60m)**, or a custom duration/label (`POST /pause_mode`, `POST /resume_mode`) right from the Device List or Focus dashboard.
* **Optional Learning-Apps Access & Audio Stop:** Homework mode keeps apps in the *Learning* category accessible while blocking games, videos, and music (Spotify/entertainment are not exempted during pause) and optionally stops active media playback immediately.
* **Calm Child Countdown UI & Auto-Expiry:** Persists across restarts on the child tablet, displays a calm live countdown card on the child dashboard plus a floating countdown pill overlay, and automatically resumes when time expires or when parents tap **Resume Now / Resume All**.

### 🩺 23. Child Protection Health Check
* **15 Live Permission & Service Diagnostics:** Authenticated `GET /health_status` checks all 4 critical protections (Accessibility live vs. zombie state, Usage Access, Battery Optimization exemption, Background Service) plus 9 recommended feature permissions (Overlay, Exact Alarms, Full-Screen Intent, Notifications, Chat Notification Access, DND, Camera, Call Logs, 4-Digit Parent PIN).
* **Actionable Parent Visibility:** Compact health summaries surface on the Focus tab warning banner, Overview status card, and Multi-Kid Device List badges, linking directly to `ProtectionHealthScreen` with step-by-step fix instructions.

### 💾 24. Daily Automatic Settings Backup & Restore (Local + Android OS Auto Backup)
* **7-Day Rotating Local / SAF Auto-Backups:** Automatically saves a daily JSON settings snapshot (paired devices, app categories, per-day limits, bedtime schedules, alarms, Time Bank, and language preferences — excluding transient logs) into a user-selected Android Storage Access Framework folder or default app backup folder, keeping the last 7 daily files.
* **Android OS Auto Backup (Zero Cloud SDKs):** Configured via `android:allowBackup="true"` with `backup_rules.xml` and `data_extraction_rules.xml` so Android's built-in device backup protects parent settings without adding any cloud SDKs or breaking F-Droid readiness.
* **1-Tap Export & Validated Restore:** Export a copy anywhere, or restore from any saved backup with a confirmation preview (timestamp, device & category counts) and best-effort LAN sync to online child tablets.

---

## 🏗️ Repository Architecture

```
familylink-buddy/
├── apps/
│   ├── child-android/        # Native Android Child App (Kotlin, Jetpack Compose, Camera2, Accessibility)
│   │   ├── app/src/main/res/
│   │   │   ├── values/       # German string resources (default fallback)
│   │   │   ├── values-de/    # German string resources
│   │   │   └── values-en/    # English string resources
│   │   └── app/src/main/java/com/familylink/buddy/child/
│   │       ├── data/         # AppLimitsManager, ProtectionHealthChecker, ForegroundAppTracker, BedtimeWifiPolicy, CommunicationDatabaseHelper, TimeBankData, AlarmClockConfig, UpdateManager
│   │       ├── service/      # LocalHttpServer (Port 8085), Accessibility, WidgetUpdateService, Bedtime, CommsActivity, KidAlarmService
│   │       ├── ui/           # SetupWizardScreen, SetupGuideDialog, ParentPinDialog, SharedPoolDashboard, CoinCelebrationActivity
│   │       └── widget/       # FamilyBuddyWidget (Glance home widget with unread Chat badge)
│   └── parent-flutter/       # Cross-Platform Parent App (Flutter Android & Web PWA, Material3)
│       ├── android/          # Native SAF BackupStorageHelper, Auto Backup XML rules, WLAN SSE ChatMonitorForegroundService
│       ├── lib/
│       │   ├── l10n/         # Reactive bilingual dictionary (DE default & EN)
│       │   ├── backup/       # Daily rotating local/SAF backup & validated restore (`SettingsBackupService`, `BackupSettingsScreen`)
│       │   ├── health/       # Child protection health monitor (`ProtectionHealthRepository`, `ProtectionHealthScreen`)
│       │   ├── pause_mode/   # Instant Household Pause / Dinner & Homework Mode (`PauseModeRepository`, `PauseModeSheet`)
│       │   ├── volume/       # Focus & Overview dashboard, volume sliders, live Spotify stop card
│       │   ├── comms/        # Family Chat & Voice Messages, ChatNotificationService, Calls & Chats monitoring
│       │   ├── time_bank/    # Persistent Time Coin wallet, chores, rewards & ledger history
│       │   ├── alarm_clock/  # Kid Alarm Clock scheduling & remote stop
│       │   ├── app_limits/   # Blacklist, shared categories, per-day limits, time windows & history
│       │   ├── bedtime/      # Bedtime & Wi-Fi automation
│       │   ├── screenshot/   # Remote screen & silent camera capture
│       │   ├── pairing/      # LAN discovery, QR code pairing & DeviceListScreen (with Household Pause All)
│       │   └── updater/      # In-App updater & P2P tablet update push
│       └── web/              # Progressive Web App manifest, index.html & service worker
├── docs/
│   └── screenshots/          # Real high-resolution PNG screenshots
├── build/                    # Pre-compiled, signed Release Artifacts
│   ├── child-app-release.apk # Child tablet APK (~25 MB)
│   ├── parent-app-release.apk# Parent Android phone APK (~87 MB)
│   └── parent-app-web/       # Parent Progressive Web App static bundle
├── .github/workflows/        # Automated GitHub Actions CI/CD (release.yml: APKs + parent-app-web.zip)
├── build_release.sh          # Multi-target release compiler script (--all, --web-only, etc.)
├── run_tests.sh              # Unified automated test runner (Android + Flutter)
└── run_app.sh                # Local Android deployment & emulator runner
```

---

## 🚀 Installation & Setup

### 📥 1. Download Pre-Compiled Release Artifacts (v1.2.8)
Download the latest signed APKs or Web PWA bundle directly from the [GitHub Releases](../../releases) page or from the local `build/` directory:
* **Child Tablet:** `child-app-release.apk`
* **Parent Phone:** `parent-app-release.apk`
* **Parent Web PWA:** `parent-app-web.zip` on GitHub Releases (or `build/parent-app-web/` locally)

> **CI/CD Automation (`.github/workflows/release.yml`):** On every push to `main`, `v*` tag, or manual `workflow_dispatch`, GitHub Actions builds `child-app-release.apk`, `parent-app-release.apk`, and `parent-app-web.zip` as workflow artifacts. On `v*` tag pushes, it publishes a GitHub Release containing all three release artifacts plus `checksums.txt`.

### 📱 2. Setup on Child Tablet
1. Install `child-app-release.apk` on the child tablet.
2. Open the app — the **Setup Wizard** will guide you through 4 simple steps:
   * **Step 1:** Tap *Unlock Restricted Settings* (Android 13+: App Info → 3 dots → *Allow restricted settings*).
   * **Step 2:** Tap *Enable Accessibility* and activate **FamilyLink Buddy**.
   * **Step 3:** Tap *Disable Battery Optimization* (ensures reliable background execution).
   * **Step 4:** Set your 4-digit Parent PIN.
3. The tablet will display the **Pairing QR Code**.

#### ⚡ Permanent Accessibility Setup (Optional, Highly Recommended)
To prevent Android OEM battery cleaners or system updates from ever disabling the Accessibility service, connect the tablet to your computer once and run:

```bash
adb shell pm grant com.familylink.buddy.child android.permission.WRITE_SECURE_SETTINGS
```

*(Once granted, the app automatically recovers and re-enables its accessibility service upon device reboot, package update, and app launch without any user interaction).*

### 👨‍👩‍👧 3. Setup on Parent Device

#### Option A: Android Phone App
1. Install `parent-app-release.apk` on your phone.
2. Open the app (no registration or login required!).
3. Tap **Add Device / Pair** and scan the QR code from the child tablet.
4. **Done!** The dashboard opens immediately with live controls.

#### Option B: Progressive Web App (Desktop / Laptop / Tablet / iOS)
1. Build or serve the static web app from `build/parent-app-web`:
   ```bash
   # Quick local launch using Python:
   python3 -m http.server 8080 --directory build/parent-app-web
   ```
   *(Or deploy `build/parent-app-web/` to your home server, Nginx, Caddy, or Synology NAS).*
2. Open `http://<your-server-ip>:8080` in Chrome, Edge, Safari, or Firefox.
3. Click the **Install** icon in your browser's address bar to install FamilyLink Buddy as a standalone desktop app.
4. Enter the child tablet's IP address (or scan QR code if your laptop has a webcam) and pairing token.

---

## 📶 Switching Wi-Fi Networks & Dynamic IPs

When you move between home routers, mesh nodes, or travel Wi-Fi networks, your child tablet's local IP address will change. FamilyLink Buddy handles this automatically without requiring you to scan the pairing QR code again:

### How Automatic Rediscovery Works
1. **Child Tablet (`NsdManager` + `ConnectivityManager.NetworkCallback`):** Whenever the tablet joins a new Wi-Fi network or receives a new DHCP lease, it automatically restarts its mDNS registration (`_familylinkbuddy._tcp` on port `8085`).
2. **Parent Android App:** If the previously cached IP becomes unreachable, the parent app automatically performs native NSD/mDNS lookup and probes active local `/24` Wi-Fi subnets for the paired `deviceId` (verifying with the existing `X-Buddy-Token`), then updates the stored IP transparently.
3. **Parent Web PWA (via FamilyOps / Host Proxy):** Because browsers cannot directly scan local subnets or resolve mDNS in standard web sandboxes, the web app queries the host server's `GET /api/buddy/discover` endpoint, which inspects local host interfaces and probes `/24` subnets on your behalf to locate the tablet and update the connection.

### Network Requirements & Troubleshooting
* **Same Wi-Fi Subnet Required:** Both the parent device (or the machine hosting the FamilyOps/web proxy) and the child tablet must be connected to the **same local Wi-Fi network / LAN** so traffic can reach port `8085`.
* **Disable AP / Client Isolation:** Guest Wi-Fi networks, hotel hotspots, and some router "Client Isolation" / "AP Isolation" settings block device-to-device communication on the same SSID. If discovery fails on a public or guest network, switch to a private Wi-Fi network or disable Client Isolation in your router settings.
* **Separate or Isolated Networks (VPN Option):** Because FamilyLink Buddy is 100% local-first with zero cloud relay, direct LAN discovery cannot cross separate networks (e.g., cellular LTE to home Wi-Fi). If you need remote access across separate or isolated networks, connect both devices to a private mesh VPN such as **Tailscale** or **WireGuard**.

---

## 🛠️ Building From Source

### Prerequisites
* **Java:** OpenJDK 17+
* **Android SDK:** API 34+
* **Flutter SDK:** 3.19+

### Compiling With `./build_release.sh`
The build script supports multiple build targets:

```bash
# Build everything (Child APK, Parent Android APK, and Parent Web PWA)
./build_release.sh --all

# Build only the Parent Progressive Web App (fastest, ~15s)
./build_release.sh --web-only

# Build only the Parent Android APK
./build_release.sh --parent-only

# Build only the Child Android APK
./build_release.sh --child-only
```

### Running Automated Test Suites
To run both Android and Flutter unit and integration tests:
```bash
./run_tests.sh
```

---

## 🔒 Security & Privacy FAQ

* **Are my child's photos, calls, or screenshots uploaded to the internet?**
  **No.** FamilyLink Buddy contains no cloud SDKs, no tracking, and no external analytics. All communication occurs strictly within your local Wi-Fi router subnet using `http://<local-ip>:8085`.
* **Is the local connection secured?**
  **Yes.** Every LAN request between the parent app and child tablet is authenticated with an `X-Buddy-Token` header exchanged securely during the initial pairing scan.
* **Can other devices on my Wi-Fi access the camera or screenshots?**
  Requests without a valid `X-Buddy-Token` are immediately rejected with `HTTP 401 Unauthorized`.
* **What happens when the child tablet IP changes?**
  The parent app automatically rediscovers the tablet without re-pairing: the child tablet re-advertises `_familylinkbuddy._tcp` on network changes via `NsdManager` + `ConnectivityManager.NetworkCallback`, while the parent app uses native NSD/mDNS, active-subnet probing, or the host's `/api/buddy/discover` proxy (in web mode) to find the new IP and keep your existing pairing token.
* **Can the child tamper with settings or disable accessibility?**
  Access to the Setup Wizard and configuration is protected by a 4-digit Parent PIN. The anti-tamper watchdog detects attempts to disable accessibility in Android Settings and closes the window automatically.

---

## 📄 License
This project is licensed under the [MIT License](LICENSE).
