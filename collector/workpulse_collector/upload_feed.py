"""Upload pending job-feed files to Supabase.

    python3 collector/upload_feed.py --feed-dir "<folder with feed-*.json>" [--dry-run]

Feed files are moved to <feed-dir>/uploaded/ once Supabase confirms them. If Supabase is not
configured yet, files stay pending and the command still exits 0, so a scheduled run never fails
just because the backend is not set up.
"""
from __future__ import annotations

import argparse
import shutil
import sys
from pathlib import Path
from typing import List

from .config import load_settings
from .feed import parse_feed
from .models import dedupe
from .store import ensure_source, now_iso, record_run, store_jobs


def pending_files(feed_dir: Path) -> List[Path]:
    return sorted(p for p in feed_dir.glob("*.json") if p.is_file())


def main(argv: List[str] = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--feed-dir", required=True, type=Path)
    ap.add_argument("--dry-run", action="store_true", help="validate only, upload nothing")
    args = ap.parse_args(argv)

    feed_dir: Path = args.feed_dir.expanduser()
    if not feed_dir.is_dir():
        print(f"Feed folder not found: {feed_dir}")
        return 2
    files = pending_files(feed_dir)
    if not files:
        print("No pending feed files.")
        return 0

    parsed = [parse_feed(p) for p in files]
    for r in parsed:
        print(f"{r.path.name}: {len(r.jobs)} valid job(s), {len(r.errors)} rejected")
        for e in r.errors:
            print(f"   rejected - {e}")

    settings = load_settings()
    if args.dry_run:
        print("Dry run: nothing uploaded.")
        return 0
    if not settings.configured:
        print(f"Supabase is not configured yet (collector/.env). {len(files)} feed file(s) "
              "kept pending; they will upload on the next run after setup.")
        return 0

    from .supabase_client import SupabaseClient
    client = SupabaseClient(settings)
    done = feed_dir / "uploaded"
    done.mkdir(exist_ok=True)
    failures = 0
    for r in parsed:
        started = now_iso()
        slug = "feed-" + "".join(c if c.isalnum() else "-" for c in r.generator.lower()).strip("-")
        try:
            source_id = ensure_source(client, slug[:60], r.generator, "feed")
            jobs = dedupe(r.jobs)
            stored = store_jobs(client, source_id, jobs, started)
            record_run(client, source_id, started, "ok" if not r.errors else "partial",
                       len(r.jobs), stored, "; ".join(r.errors) or None)
            shutil.move(str(r.path), str(done / r.path.name))
            print(f"{r.path.name}: uploaded {stored} job(s)")
        except Exception as e:  # keep the file pending; report and continue with the next
            failures += 1
            print(f"{r.path.name}: upload failed, kept pending - {e}")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
