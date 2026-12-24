# WorkPulse

> **Status: local demo only.** Nothing is published. See [`demo/DEMO.md`](demo/DEMO.md) to run it; the backend and release sections below are for later, if ever wanted.

An Android app with two independent modules:

1. **Activity monitor**: a transparent, opt-in record of app usage on *your own* phone: which apps, for how long, how often, plus installs, updates and uninstalls. Daily reports, optional upload to your private backend.
2. **Job portal**: discover, filter, save and track job openings (Qatar by default), fed by a daily collector and by the `kheira-job-search` Claude scheduled task.

Everything runs at **zero recurring cost**: Supabase Free, GitHub Free (Actions + Releases), no paid APIs.

---

## Contents
- [Install on a phone](#install-on-a-phone)
- [Automatic updates](#automatic-updates-free)
- [Backend setup (Supabase)](#backend-setup-supabase--about-10-minutes)
- [GitHub setup](#github-setup)
- [Job sources](#job-sources)
- [Build from source](#build-from-source)
- [Privacy](#privacy-and-what-is-recorded)
- [Known limitations](#known-limitations)
- [Troubleshooting](#troubleshooting)

---

## Install on a phone

1. Copy `WorkPulse-<version>.apk` to the phone (from GitHub Releases, email, USB, or Google Drive).
2. Open it. Android asks to allow installs from that source (browser, Files app): allow it once.
3. Open WorkPulse. Choose **Turn on activity monitoring** or **Not now - jobs only**.
4. If you turn monitoring on: tap **Open Usage Access settings**, switch on **Permit usage access** for WorkPulse, come back, tap **Done - start monitoring**.
5. Android 13+: allow notifications when asked (Settings > Report notification), so you get the daily report notice.
6. **Battery**: on Samsung, Xiaomi, Oppo/Realme, Huawei and similar, set WorkPulse's battery use to *Unrestricted*, or the system may delay background work for hours. See [dontkillmyapp.com](https://dontkillmyapp.com).

Requires Android 8.0 (API 26) or newer.

## Automatic updates (free)

Google Play is not free (US$25 one-off developer fee), so releases go to **GitHub Releases** of this repository:

- **In-app**: Settings > App updates > *Check for updates*. WorkPulse also checks daily and shows a notification. It downloads the APK, verifies its SHA-256, and hands it to Android, which asks you to confirm.
- **Obtainium** (free, open source): add `https://github.com/<you>/WorkPulse`. On Android 12+ Obtainium can install updates in the background for apps it installed.

Android only accepts an update signed with the same key as the installed app. **Back up the signing key** (see below).

## Backend setup (Supabase, about 10 minutes)

Without a backend the app works fully offline. With it you get uploads, multi-device sync and jobs from the daily collector.

1. Create a free account at [supabase.com](https://supabase.com) and a **new project** (Free plan; region: *Middle East* or *Europe* closest to you). Keep the database password somewhere safe.
2. **SQL Editor** > New query > paste and run, in order:
   - `supabase/migrations/20261224000100_schema.sql`
   - `supabase/migrations/20261224000200_rls.sql`
3. **Authentication > Users > Add user**: create your account (email + password, tick *Auto confirm*).
4. **Authentication > Sign In / Providers > Email**: turn **off** *Allow new users to sign up*. The APK is public on GitHub; this stops strangers from creating accounts on your backend.
5. **Project Settings > API Keys**: note
   - the **Project URL** (`https://<ref>.supabase.co`)
   - the **publishable** key (`sb_publishable_...`): this goes into the app
   - the **secret** key (`sb_secret_...`): this goes **only** into GitHub Secrets and `collector/.env`. Never into the app.
6. On this Mac, put the URL and publishable key in `local.properties` (and `UPDATE_REPO=<you>/WorkPulse`), then rebuild. Create `collector/.env` from `collector/.env.example` with the URL and secret key.
7. Check isolation with the RLS test (needs two users from step 3):
   ```bash
   SUPABASE_URL=... SUPABASE_PUBLISHABLE_KEY=... RLS_USER_A_EMAIL=... RLS_USER_A_PASSWORD=... RLS_USER_B_EMAIL=... RLS_USER_B_PASSWORD=... python3 supabase/tests/rls_test.py
   ```

Free plan limits (checked Dec 2026): 500 MB database, 50,000 monthly active users, 5 GB egress, 2 active projects. **Free projects pause after 7 days without activity**; the daily collector and scheduled-task uploads keep it active.

## GitHub setup

1. Create a **public** repository named `WorkPulse` (public: free unlimited Actions minutes, and Releases downloadable without a token, which automatic updates need). No secrets are in the code.
2. Push this folder:
   ```bash
   git remote add origin https://github.com/<you>/WorkPulse.git
   git push -u origin main
   ```
3. **Settings > Secrets and variables > Actions > New repository secret**:

   | Secret | Value |
   |---|---|
   | `SUPABASE_URL` | Project URL |
   | `SUPABASE_SECRET_KEY` | secret key (collector only) |
   | `SUPABASE_PUBLISHABLE_KEY` | publishable key (baked into release APKs) |
   | `WORKPULSE_KEYSTORE_BASE64` | output of `base64 -i ~/AndroidStudioProjects/WorkPulse-signing/workpulse-release.jks` |
   | `WORKPULSE_KEYSTORE_PASSWORD`, `WORKPULSE_KEY_PASSWORD` | from `keystore.properties` |
   | `WORKPULSE_KEY_ALIAS` | `workpulse` |

4. Release: `git tag v1.0.0 && git push --tags`. The **Release APK** workflow tests, builds, signs and publishes `WorkPulse-1.0.0.apk` + `update.json`.
5. The **Collect jobs** workflow runs daily at 06:00 Doha; use *Run workflow* to run it now. GitHub disables scheduled workflows in public repositories after 60 days without any commit; push any commit, or press *Enable workflow*, to resume.

## Job sources

| Source | How | Notes |
|---|---|---|
| Claude scheduled task `kheira-job-search` | Writes a daily job-feed file and runs `collector/upload_feed.py` | Covers LinkedIn, Indeed (via the Indeed connector), Bayt, GulfTalent etc. with human-grade verification. Runs on this Mac; no paid API. |
| SmartRecruiters public API | SGS, Delivery Hero (talabat), Veolia | Qatar / Saudi / Bahrain |
| Greenhouse public API | Tamara | |
| HBKU careers page | Pattern over its listing (robots.txt allows it) | Includes QEERI |
| Lever, Ashby, RSS, schema.org JobPosting pages | Templates in `collector/sources.json` | Add employers there |
| **Manual import** | Share a link into WorkPulse, or paste it (+ > Add from a link) | Reads the page's published JobPosting data once |
| Feed file import | + > Import a job feed file | Works without a backend |

**Deliberately not scraped:** LinkedIn and Indeed (their terms forbid automated collection, and Indeed blocks it), and QatarEnergy LNG's RSS feed (its `robots.txt` disallows `/services/`). Use manual import or the scheduled task for those. The collector honours `robots.txt`, rate-limits, identifies itself, and stops at any 401/403/429 instead of working around it. Every stored field comes from the source; missing values stay empty.

Job feed format: [`docs/job-feed-format.md`](docs/job-feed-format.md).

## Build from source

Needs Android Studio (Narwhal 2025.1.3+) or any JDK 17+ plus the Android SDK (platform 36, build-tools 36.1.0).

```bash
./gradlew :app:testDebugUnitTest      # 67 unit/integration tests
./gradlew :app:connectedDebugAndroidTest   # 3 UI tests on a running emulator
./gradlew :app:assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease        # needs keystore.properties
python3 -m unittest discover -s collector/tests
python3 collector/collect.py --dry-run --output /tmp/jobs.json
```

`local.properties` (git-ignored): `sdk.dir`, `SUPABASE_URL`, `SUPABASE_PUBLISHABLE_KEY`, `UPDATE_REPO`.
`keystore.properties` (git-ignored): release signing. **Back up `keystore.properties` and `~/AndroidStudioProjects/WorkPulse-signing/workpulse-release.jks` together** (password manager, encrypted drive). If you lose them, installed copies can never be updated; you would have to uninstall and reinstall, losing local data.

## Privacy and what is recorded

| Recorded | Never recorded |
|---|---|
| App name, package name | Messages, emails, notifications |
| Foreground time, session count, first/last use per day | Passwords, OTPs, tokens, cookies |
| Installs, updates, uninstalls (with time) | Keystrokes, screen content, anything inside apps |
| Daily summary (top 10 apps) | Location, contacts, photos |

- Opening an app is **not** evidence of logging in to an account, and the app does not claim it. Android has no general API that reveals log-in status of other apps.
- Monitoring is **off by default**, shows its status on the dashboard, sends a daily "monitoring is on" notice, and can be switched off at any time. Turning it back on does **not** backfill the off period.
- Settings > Your data: delete activity data on the phone, delete uploaded activity data, delete the account (removes all server data by cascade).
- Sign-in tokens are AES-GCM encrypted with a key held in the Android Keystore. App data is excluded from cloud backup and device transfer. HTTPS only.
- The app ships only the publishable key; Row Level Security confines every user to their own rows. The secret key exists only in GitHub Secrets and `collector/.env`.
- Package visibility is limited to apps with a launcher icon (no `QUERY_ALL_PACKAGES`).

Use this on your own device. Installing it on someone else's phone to watch them without their informed agreement is not what it is for.

## Known limitations

- **Background timing**: Android batches background work. The 23:30 report may run minutes late (or later in deep battery saving); a report missed while the phone was off is created the next time it runs (it back-fills up to 7 days).
- **Split-screen**: only one app is counted as foreground at a time, so in split-screen the second app's time isn't counted. This is deliberate, to avoid double counting.
- **Abrupt shutdowns**: if the phone loses power or is force-rebooted, Android may not save the last few minutes of its own usage events; those minutes can't be recovered by any app. Apps open at the time are closed at the last moment WorkPulse saw them in use, never extended across the restart.
- **Install + uninstall while WorkPulse never ran**: if both happen while WorkPulse is force-stopped, Android keeps no trace and it can't be reported. Uninstalls found by reconciliation (rather than the live broadcast) are marked *approximate*.
- **Apps without a launcher icon** are not tracked for installs (privacy choice: no `QUERY_ALL_PACKAGES`).
- **Sessions**: an app left and resumed within 15 s with nothing else in between counts as one session.
- **Job sources**: most Qatar employers don't offer a public job API; coverage depends on the scheduled task and manual imports.

## Troubleshooting

| Problem | Fix |
|---|---|
| Dashboard says *Permission needed* | Settings > Usage Access > Open Android settings > switch on WorkPulse. Some phones hide it under *Special app access > Usage access*. |
| Usage stops updating overnight | Set battery to *Unrestricted* for WorkPulse; disable "pause app activity if unused". |
| No daily report notification | Allow notifications (Android 13+); check battery settings. |
| *Sign-in failed* | Is the user confirmed in Supabase (Authentication > Users)? Is the project paused (dashboard > Restore)? |
| *New sign-ups are turned off* | Expected after setup step 4; create users in the dashboard instead. |
| Uploads show *failed* | Open Dashboard > Sync for the error. HTTP 401/403: sign out and in. 5xx/offline: it retries automatically, data stays on the phone. |
| Jobs never refresh | Run the *Collect jobs* workflow manually; check the `SUPABASE_*` secrets; check the project isn't paused. |
| *Update failed integrity check* | The download was corrupted or tampered with; it was discarded. Try again on a stable network. |
| *App not installed* when updating | The APK was signed with a different key. Uninstall, then install the new version. |
| Collector shows `SKIPPED - site refused` | That site blocks automated access; it is skipped on purpose. |
