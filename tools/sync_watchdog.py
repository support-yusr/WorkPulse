#!/usr/bin/env python3
"""Watchdog: alert when a WorkPulse phone stops reporting.

Checks the most-recently-active device and raises an alert (exit code 1) when either:

  * the phone has not synced at all within SYNC_STALE_HOURS   -> phone offline, app killed,
    or background work blocked by the OS ("the phone blocks"); or
  * the phone still syncs but has produced no fresh usage reading within READING_STALE_HOURS
    -> Usage Access was turned off, so monitoring is no longer collecting ("the button is disabled").

Run on a schedule in CI: a non-zero exit fails the job, and GitHub emails the repository owner.
This only reads the backend's own health; it does not change any data, and it is not hidden from
the person using the phone. Monitoring should be disclosed to them.

Env:
  SUPABASE_URL          required
  SUPABASE_SECRET_KEY   required (service role; device_status/sync_history are owner-only)
  SYNC_STALE_HOURS      default 3
  READING_STALE_HOURS   default 14
"""
import json
import os
import sys
import urllib.error
import urllib.request
from datetime import datetime, timezone

URL = os.environ.get("SUPABASE_URL", "").rstrip("/")
KEY = os.environ.get("SUPABASE_SECRET_KEY", "")
SYNC_STALE_HOURS = float(os.environ.get("SYNC_STALE_HOURS", "3"))
READING_STALE_HOURS = float(os.environ.get("READING_STALE_HOURS", "14"))


def get(path):
    req = urllib.request.Request(
        f"{URL}/rest/v1/{path}",
        headers={"apikey": KEY, "Authorization": f"Bearer {KEY}"},
    )
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.load(r)


def parse(ts):
    # PostgREST returns e.g. 2026-12-28T04:38:21.217141+00:00
    return datetime.fromisoformat(ts)


def hours_since(ts):
    return (datetime.now(timezone.utc) - parse(ts)).total_seconds() / 3600


def main():
    if not URL or not KEY:
        print("CONFIG ERROR: SUPABASE_URL and SUPABASE_SECRET_KEY must be set", file=sys.stderr)
        return 2

    devices = get("device_status?select=id,model,last_seen_at&order=last_seen_at.desc&limit=1")
    if not devices:
        print("ALERT: no devices have ever reported to WorkPulse.")
        return 1
    dev = devices[0]
    dev_id, model = dev["id"], dev.get("model", "?")

    syncs = get(f"sync_history?device_id=eq.{dev_id}&select=started_at&order=started_at.desc&limit=1")
    readings = get(f"app_usage?device_id=eq.{dev_id}&select=updated_at&order=updated_at.desc&limit=1")

    sync_age = hours_since(syncs[0]["started_at"]) if syncs else None
    read_age = hours_since(readings[0]["updated_at"]) if readings else None

    print(f"Device {model} ({dev_id[:8]})")
    print(f"  last sync    : {sync_age:.1f}h ago" if sync_age is not None else "  last sync    : never")
    print(f"  last reading : {read_age:.1f}h ago" if read_age is not None else "  last reading : never")
    print(f"  thresholds   : sync>{SYNC_STALE_HOURS}h, reading>{READING_STALE_HOURS}h")

    problems = []
    if sync_age is None or sync_age > SYNC_STALE_HOURS:
        problems.append(
            f"phone has not synced for "
            + ("ever" if sync_age is None else f"{sync_age:.1f}h")
            + " (offline, app killed, or background work blocked)"
        )
    elif read_age is None or read_age > READING_STALE_HOURS:
        # phone still syncs, so it is reachable, but no fresh readings -> collection stopped
        problems.append(
            f"phone syncs but no usage reading for "
            + ("ever" if read_age is None else f"{read_age:.1f}h")
            + " (Usage Access likely turned off, or collection blocked)"
        )

    if problems:
        print("ALERT: " + "; ".join(problems))
        return 1
    print("OK: phone is reporting normally.")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except urllib.error.URLError as e:
        print(f"CHECK FAILED (network/backend): {e}", file=sys.stderr)
        sys.exit(2)
