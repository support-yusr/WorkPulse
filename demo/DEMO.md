# WorkPulse demo

**Nothing here is live.** No GitHub repository, no release, no Supabase project. The "backend" in the demo is
`tools/fake_supabase.py`, a small local server on this Mac that stands in for Supabase.

## What's in this folder

| File | What it is |
|---|---|
| `WorkPulse-demo-emulator.apk` | Debug build wired to the local fake backend (`10.0.2.2:54321`). Emulator only. |
| `WorkPulse-1.0.2-local-only.apk` | Signed release build with no backend: runs entirely on the phone. Installs on a real Android 8+ phone. |
| `demo-jobs.json` | 106 real job listings: 87 from the collector's live run on 24 Dec 2026 (HBKU, SGS, Delivery Hero, Veolia, Tamara) plus the 19 from Kheira's 22 and 23 Dec reports. |
| `screenshots/` | Every screen, captured from the emulator in dark mode. |

## Run it

```bash
~/AndroidStudioProjects/WorkPulse/tools/run-demo.sh
```

This starts the emulator (if not running), the fake backend, and the demo app. Sign in under Settings with the test user in `tools/e2e-test-users.txt`. The jobs list and the sample tracker then sync down.

## On a real phone

Install `WorkPulse-1.0.2-local-only.apk` (allow "install unknown apps" for your file manager). Everything works on the phone itself:
activity monitor, reports, job portal, tracker, link import (Share > WorkPulse from the LinkedIn app or a browser), and job-feed import (copy
a `feed-*.json` from `Kheira Resume/job-feed/` to the phone, then Jobs > + > Import a job feed file). Sign-in is hidden because this build has no backend.

## Screens

1. `01-dashboard`: today's usage, recent app changes, newest jobs, sync status
2. `02-activity-today`, `03-activity-week`: per-app time, sessions, first and last use; 7-day chart
3. `04-app-events`: installs, updates, uninstalls (approximate times labelled as such)
4. `05-daily-report`: the 23:30 report (also generated on demand)
5. `06-jobs`, `07-filters`: search, country chips, full filter sheet
6. `08-job-detail`, `09-job-detail-tracker`: APPLY to the original posting, tracker status, private notes
7. `10-saved`: the private application tracker
8. `11-settings`: monitoring switch, Usage Access status, report time, account, data deletion, updates
