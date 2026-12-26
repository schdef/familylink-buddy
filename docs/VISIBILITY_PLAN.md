# FamilyLink Buddy — Visibility & Growth Plan

Collaborative working document to improve discoverability, adoption, and GitHub stars for [schdef/familylink-buddy](https://github.com/schdef/familylink-buddy).

> **Scope note:** Distribution is **GitHub-only** at the moment (direct APK + Web PWA bundle via GitHub Releases). F-Droid / IzzyOnDroid submissions are intentionally out of scope for now.

---

## Baseline Snapshot (2026-12-26)

| Metric / Field | Current State | Target |
| :--- | :--- | :--- |
| Latest release | `v1.2.9` | Keep releases tagged & checksummed |
| Stars / Forks | `1` star / `0` forks | Track weekly after launch |
| GitHub Topics | 12 topics set (`android`, `family`, `flutter`, `kotlin`, `local-first`, `mdns`, `offline`, `parental-control`, `privacy`, `pwa`, `screen-time`, `zero-cloud`) | Done |
| Homepage URL | `https://github.com/schdef/familylink-buddy/releases` | Done (swap to Pages site later if desired) |
| Custom Social Preview | Asset ready at `docs/social-preview.png` (upload in GitHub Settings → General → Social preview) | Manual 1-step upload |
| License | MIT | Keep prominent |
| Languages | German (default) & English | Highlight bilingual support in outreach |

---

## 1. Positioning & Framing (Do Before Promoting)

Open-source and parenting communities react strongly against anything that reads like stalkerware or spyware.

- **Avoid leading with:** *"silent remote camera"*, *"WhatsApp & SMS monitoring"*, *"check who they call without them knowing"*.
- **Lead with:** *"100% local-first, zero-cloud home-Wi-Fi companion to Google Family Link."*
  - Stop Spotify / YouTube at bedtime with 1 tap.
  - Instant Dinner & Homework Pause across all kids' tablets.
  - Shared daily screen-time pools, per-day limits, and allowed time windows.
  - Time Coin chores, Kid Alarm Clock, and WhatsApp-style local Family Chat.
  - Nothing leaves your home router — no accounts, no Firebase, no subscriptions.
- **Keep sensitive/optional features transparent:**
  - Document camera/calls/messages lower in the README with clear technical context (4-digit Parent PIN setup, `X-Buddy-Token` auth, local-only LAN storage).
  - Add a short **Responsible Use / Transparency Note** stating the app is intended for parents transparently managing their own children's devices.

### Action Items
- [x] Agree on new GitHub repo description and apply via `gh repo edit`.
- [x] Reorder the README top section so collaborative home-control features lead.
- [x] Add a brief **Responsible Use / Transparency Note** in `README.md`.
- [x] Remove/update *"F-Droid & Direct APK Ready"* wording in `README.md` so it accurately states **Direct GitHub Releases APK & Web PWA** instead.

### Draft GitHub Description (for review)
> `100% local-first, zero-cloud Android parental control companion over home Wi-Fi — pause tablets for dinner/homework, stop bedtime audio, manage shared screen-time pools, Time Bank chores & local Family Chat. No accounts, no servers, MIT licensed.`

---

## 2. GitHub Storefront Quick Wins

### Action Items
- [x] **Set GitHub Topics** (excluding `f-droid`):
  `parental-control`, `local-first`, `privacy`, `android`, `kotlin`, `flutter`, `pwa`, `zero-cloud`, `offline`, `screen-time`, `family`, `mdns`
- [x] **Update GitHub `description`** with the approved framing above.
- [x] **Set `homepageUrl`** to `https://github.com/schdef/familylink-buddy/releases` (can switch to a GitHub Pages landing page later).
- [x] **Create 1280×640 Custom Social Preview image** saved at [`docs/social-preview.png`](social-preview.png) — **manual step remaining:** upload in *GitHub Settings → General → Social preview* (GitHub API does not support uploading OG images).
- [x] **Add a hero animated demo GIF** at [`docs/demo-preview.gif`](demo-preview.gif) right at the top of `README.md` (4-step walkthrough: QR pairing → Stop Bedtime Audio → Dinner/Homework Pause Mode → Shared Time Pools) before the screenshot grid.
- [x] **Add a compact `FamilyLink Buddy vs. Google Family Link` comparison table** near the top of `README.md`.
- [x] **Add a 3-step Quick Start & Obtainium link** pointing directly to GitHub Releases (`https://github.com/schdef/familylink-buddy/releases`) — no external app store needed.
- [ ] **Label 3–5 starter issues** as `good first issue` / `help wanted` *(deferred for triage — current open issues are larger feature requests, so decide whether to create small starter issues such as translations/docs first)*.
- [ ] **Add a "Try the UI / Screenshots" highlight** (or optional read-only Web PWA demo mode later) so visitors can evaluate the app without immediately installing APKs on two devices.

---

## 3. Directories & Curated Lists (GitHub-Only Friendly) — **Deferred (Not Doing Now)**

> **Status (2026-12-26):** Paused — not submitting to external directories or curated lists right now.

Long-tail organic discovery options to revisit later:

- [ ] **Obtainium** — Document/badge direct GitHub Releases tracking so Android power users get automatic updates straight from GitHub.
- [ ] **AlternativeTo** — Submit *FamilyLink Buddy* as a free, open-source, local-first alternative to *Google Family Link*, *Qustodio*, *Bark*, and *Net Nanny*.
- [ ] **GitHub Awesome Lists (PRs)** — Submit concise, single-line PRs following each repo's contribution rules:
  - [ ] `offa/android-foss`
  - [ ] `pcqpcq/open-source-android-apps`
  - [ ] `Solido/awesome-flutter`
  - [ ] `pluja/awesome-privacy`
  - [ ] Relevant local-first / self-hosted lists (if eligible without a server backend)
- [ ] **Independently curated launch directories** (optional):
  - [ ] OpenAlternative / Uneed / Indie-style directories if they accept mobile/local-first tools.

> **Out of scope for now:** F-Droid, IzzyOnDroid, Google Play Store. Revisit only if distribution goals change.

---

## 4. Community Launch Plan (Paused — No External Advertising Yet)

> **Status (2026-12-26):** No external posting/advertising requested yet. Keep as a future draft plan.

Aim for **1–2 posts per day**, stay active in comments, and log feedback as GitHub issues rather than posting everywhere at once.

### Phase A — Technical & Privacy-First (English)
| Channel | Angle | Status | Notes / Draft Link |
| :--- | :--- | :--- | :--- |
| **Hacker News (`Show HN`)** | Engineering story: Kotlin + Flutter + embedded port-8085 REST/SSE server + mDNS + zero cloud + zombie Accessibility recovery | [ ] Planned | Best Tue–Thu ~14:00–16:00 CET |
| **`r/fossdroid`** | Open-source, MIT, zero-cloud, direct GitHub APKs, EN/DE | [ ] Planned | Emphasize no Play Services / no account |
| **`r/degoogle`** | Supplementing/replacing cloud parental control without Google accounts | [ ] Planned | Lead with privacy & LAN-only design |
| **`r/selfhosted`** | Installable Web PWA + optional Tailscale/WireGuard remote access + zero telemetry | [ ] Planned | Check subreddit rules on mobile apps first |
| **Lemmy / Mastodon** | `#FOSS`, `#Android`, `#LocalFirst`, `#Privacy`, `lemmy.world/c/fossdroid` | [ ] Planned | Attach social preview or demo GIF |

### Phase B — German-Speaking Communities (High-Leverage Advantage)
Because the app defaults to full German and is DSGVO-friendly by architecture (zero cloud, data never leaves the router):

| Channel | Angle | Status | Notes / Draft Link |
| :--- | :--- | :--- | :--- |
| **`r/de_EDV`** | Indie dev showcase: local-first Android parental control, DSGVO-friendly, MIT | [ ] Planned | Post in German |
| **`r/eltern`** | Non-technical everyday value: Dinner/Homework Pause, Stop Spotify at bedtime, Time Coins | [ ] Planned | Focus on practical family use, zero jargon |
| **Kuketz-Forum / Tip** | Play-Services-free, zero-cloud, local Wi-Fi Android app | [ ] Planned | Keep factual & privacy-focused |
| **Caschys Blog / Golem / heise / Tarnkappe** | Short 4-sentence press tip with screenshot + GitHub Releases link | [ ] Planned | Highlight German UI + no subscription |

### Phase C — Everyday Parenting & Android (English)
| Channel | Angle | Status | Notes / Draft Link |
| :--- | :--- | :--- | :--- |
| **`r/parenting`** | Non-technical story: *"I built a free app to pause my kids' tablets for dinner & stop bedtime Spotify"* | [ ] Planned | Check self-promo rules first |
| **`r/androidapps`** | Feature showcase + GIF + GitHub Releases link | [ ] Planned | Keep transparent about permissions |

---

## 5. Deep-Dive Content Ideas (Sustained Traffic)

Write 1 short technical post (Dev.to / Hashnode / personal blog) that earns organic search/HN clicks and links back to the repo:

- [ ] *"How I built a 100% local-first Android parental control app with zero cloud (Kotlin + Flutter + mDNS)"*
- [ ] *"Surviving Android 13–15: Detecting and recovering from zombie AccessibilityService bindings"*
- [ ] *"Building offline-first parent-child chat over LAN using SSE and SQLite"*

---

## 6. Metrics to Track

| Date | Stars | Forks | Releases Downloads | Traffic / Top Referrers | Notes |
| :--- | :---: | :---: | :---: | :--- | :--- |
| 2026-12-26 | 1 | 0 | — | Baseline | Plan created |
| _TBD_ | | | | | After GitHub storefront polish |
| _TBD_ | | | | | 1 week post-launch |
| _TBD_ | | | | | 1 month post-launch |

---

## 7. Open Decisions & Collaboration Notes

Add feedback, edits, or decisions below:

- **Repo homepage URL:** Should we leave it pointing at GitHub Releases, or set up a minimal GitHub Pages landing page (or hosted Web PWA info page)?
- **Sensitive features framing:** How prominently should silent camera / call logs / chat notification feeds appear in the README vs. a dedicated *"Advanced / Optional Features"* section?
- **Social preview banner:** Generate a clean 1280×640 image from existing `docs/screenshots/` assets?
- **Launch order:** Start with GitHub storefront tweaks → German communities (`r/de_EDV`) as a smaller warm-up → `Show HN` / `r/fossdroid` once feedback is folded in?
- **Demo GIF / video:** Record a quick 30s screen capture on a real device/emulator, or stitch screenshots into a short animated preview?
- **Draft posts:** Which community posts should we draft first inside this doc (or in a separate `docs/LAUNCH_POSTS.md`)?
