# Development progress

Updated: 24 Dec 2026

## Phase 1: Environment inspection and architecture ✅
- macOS 15.7.9, Intel i7-8750H, 16 GB RAM, 57 GB free.
- Android Studio Narwhal 3 (2025.1.3, build 251.26094) with bundled JBR 21. No separate JDK is installed; builds use the JBR.
- SDK: platforms 34 and 36, build-tools 34.0.0 and 36.1.0, emulator 36.1.9 with Hypervisor.Framework acceleration. AVDs: `Pixel_9_Pro` (API 35), `Medium_Phone_API_36.1` (API 36.1). No cmdline-tools (sdkmanager/avdmanager), Homebrew, Node, Docker or gh.
- **Nothing new was installed.** Gradle 8.14.3 and Maven dependencies were fetched by the Gradle wrapper.
- Versions pinned to what this Studio supports: AGP 8.13.2, Kotlin 2.2.21, KSP 2.2.21-2.0.5, Compose BOM 2025.10.01, Room 2.7.2, WorkManager 2.10.5, Retrofit 3.0.0, OkHttp 4.12.0. compileSdk/targetSdk 36, minSdk 26.
- Architecture decisions:
  - **No Hilt**: a single module with a small `AppContainer` gives the same testability without annotation processing or slower builds.
  - **Retrofit + OkHttp** against Supabase's REST APIs directly, instead of supabase-kt: fewer dependencies; token refresh is about 40 lines and unit-tested.
  - **No SQLCipher**: activity data lives in the app sandbox under Android file-based encryption; sign-in tokens are additionally AES-GCM encrypted with an Android Keystore key. Documented in README.
  - **No QUERY_ALL_PACKAGES**: package visibility limited to launcher apps (plus the home intent).
  - **Distribution**: GitHub Releases + in-app updater + Obtainium, because Google Play has a US$25 fee.
  - **Job feed**: one JSON contract (`workpulse.jobfeed/1`) shared by the Claude scheduled task, the GitHub Actions collector and the app's import.

## Phase 2: Project creation and Android UI ✅
Kotlin, Jetpack Compose, Material 3; dark navy/teal theme plus a light theme; bottom navigation (Dashboard, Activity, Jobs, Saved, Settings); onboarding with explicit consent.

## Phase 3: Activity monitor ✅
- `SessionBuilder` (pure): UsageEvents into sessions; one foreground app at a time; screen-off, keyguard and shutdown close sessions; restart detected by boot time; 15 s merge for in-app transitions; per-class instance counting.
- `DailyAggregator` (pure): midnight split, DST-safe, per-zone bucketing; launcher excluded.
- `InventoryDiff` (pure) + runtime receiver + manifest `PACKAGE_FULLY_REMOVED` receiver + periodic reconciliation; deterministic event ids.
- `ActivityRepository`: transactional checkpointing, mutex against concurrent passes; ON/OFF without backfill; local deletion.
- Daily report at a configurable time (default 23:30) with 7-day catch-up and notification.

## Phase 4: Supabase backend and sync ✅ (live project pending, needs your account)
- Migrations: schema (10 tables + `collector_runs`), RLS on every table, explicit grants (needed for projects created after 30 May 2026), `delete_my_activity_data` and `delete_my_account` RPCs, check constraints for server-side validation.
- Outbox upload with deterministic ids, conditional "synced" marking, WorkManager network constraint + exponential back-off, sync log.
- `supabase/tests/rls_test.py` ready to run against the live project.

## Phase 5: Job discovery and scheduled collection ✅
- Python collector (stdlib only): Greenhouse, Lever, SmartRecruiters, Ashby, RSS, schema.org JobPosting, HTML pattern; robots.txt, rate limiting, no block circumvention; nationality-restriction detection; dedupe; expiry of vanished ATS jobs.
- Live dry run: **87 real Gulf jobs** from 5 sources in 17 s.
- `.github/workflows/collect-jobs.yml`: daily at 06:00 Doha + manual run.
- `kheira-job-search` Claude scheduled task now writes a feed and runs `collector/upload_feed.py` each morning. The first feed (19 verified listings from 22 and 23 Dec) is waiting in `Kheira Resume/job-feed/`.

## Phase 6: Job portal and tracker ✅
Search, filters (country, city, company, industry, experience, type, posted date, source, restricted, expired, verified), newest or deadline sort, detail with APPLY to the original link, bookmark, 8-state tracker with notes and applied date, manual link import (share sheet + paste), feed-file import, two-way tracker sync.

## Phase 7: Security and permissions ✅
HTTPS-only network config; no secrets in code (local.properties, keystore.properties, collector/.env all git-ignored and verified with `git check-ignore`); backup/device-transfer exclusion; permission rationale in-app; permanent-delete confirmations.

## Phase 8: Automated and emulator testing ✅
**Automated:** 67 JVM/Robolectric tests (session building, midnight/DST/time-zone bucketing, restarts, install/update/uninstall diff,
job keys matching the Python collector, filters, importer, scheduling, repository with in-memory Room, sync against a mock server)
+ 3 instrumented tests on the emulator (Compose UI: search, detail, APPLY link, bookmark, tracker, nationality flag; Usage Access
granted and denied) + 20 Python collector tests. All pass.

**On the emulator (Android 16, API 36), all passed after the fixes below:**
| Test | Result |
|---|---|
| Usage Access denied | "Permission needed", nothing recorded |
| Usage Access granted (deep link to WorkPulse's own switch) | Status updates on return |
| Usage duration vs Android's own totals | Within 0 to 2 s (547/545 s, 179/179 s, 138/137 s) |
| Install / update / uninstall (live broadcasts) | Exact times; update recorded as "updated" |
| Changes made while the app was force-stopped | Found by reconciliation; uninstall marked approximate |
| Install then update between checks | Both reported; unknown first version left empty |
| 23:30 report job (forced via JobScheduler) | Report + "monitoring is on" notification; re-scheduled |
| Graceful and abrupt restarts | No usage credited across the restart; pre-shutdown events kept |
| Boot without opening the app | Boot receiver starts collection |
| Offline collection, then reconnect | Queued on phone, uploaded within 5 s of reconnecting, no duplicates |
| Server outage (503) | Logged as failed, retried after 30 s back-off, succeeded |
| Sign-in, device registration, job download (106), tracker pull | Pass (local fake backend) |
| Cold start, release build | ~0.5 s (healthy emulator) |
| Light and dark theme | Pass |

## Phase 9: Bug fixing (found by testing)
| Found by | Bug | Fix |
|---|---|---|
| Unit test | Escaped HTML in job descriptions showed raw `<p>` tags | Unescape before stripping tags |
| Unit test | An edit in the same millisecond as a sync was never uploaded | Strictly increasing version numbers |
| Emulator | Light mode: dark text on navy (no background painted) | Root `Surface` |
| Emulator | Settings usage cut short: late `STOPPED` of an older activity instance | Ignore STOPPED; count instances per class |
| Emulator | Home screen counted as an app | Package visibility for the HOME intent |
| Emulator | Android Settings excluded (its FallbackHome claims HOME) | Exclude only the *default* launcher |
| Emulator | Usage credited across a reboot (launcher logged before STARTUP) | Detect restarts by boot time |
| Emulator | Missed installs only found after up to 15 min | Reconcile when the dashboard opens |
| Emulator | Graceful restart dropped events saved before shutdown | Apply the restart at its position in the event stream |
| Screenshot review | Job notes blank when opening a job | Load notes once the tracker row arrives |
| Screenshot review | Install + update between checks showed only "installed" | Report both, in new and reinstall paths |
| Instrumented tests | Tests assumed off-screen rows exist | Search first (lazy lists build visible rows only) |

## Phase 10: APK generation and delivery ✅ (demo only, by request)
- `demo/WorkPulse-1.0.2-local-only.apk`: signed release, local-only, verified with apksigner, installed as an update over 1.0.1 on the emulator.
- `demo/WorkPulse-demo-emulator.apk`: debug build wired to the local fake backend.
- `tools/run-demo.sh` starts emulator + fake backend + app. See `demo/DEMO.md`.
- **Nothing is published or live**, as requested: no GitHub repository, release or Supabase project. The release and collector workflows, migrations and setup steps are ready but unused.

## If you later decide to go live (not done, by request)
1. Supabase project + the two migrations + `supabase/tests/rls_test.py` (README > Backend setup).
2. GitHub repository + secrets; tag `v1.0.x` to publish (README > GitHub setup).
3. Back up `keystore.properties` and `~/AndroidStudioProjects/WorkPulse-signing/workpulse-release.jks` either way.
4. Set a git identity (`git config user.name / user.email`); no commit has been made yet.
