"""Run every enabled source in sources.json.

    python3 collector/collect.py                     # collect and store in Supabase
    python3 collector/collect.py --dry-run           # collect and print, store nothing
    python3 collector/collect.py --output feed.json  # also write results as a job-feed file
    python3 collector/collect.py --only greenhouse-careem
"""
from __future__ import annotations

import argparse
import json
import sys
import traceback
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Dict, List

from .config import COLLECTOR_DIR, load_settings
from .feed import SCHEMA
from .http import Blocked, Http
from .locations import is_remote, wanted
from .models import InvalidJob, Job, dedupe
from .sources import COLLECTORS


def load_sources(path: Path) -> Dict[str, Any]:
    return json.loads(path.read_text(encoding="utf-8"))


def collect_source(http: Http, src: Dict[str, Any], defaults: Dict[str, Any]):
    raw = COLLECTORS[src["kind"]](http, src.get("config", {}))
    countries = src.get("countries", defaults.get("countries", ["QA"]))
    include_remote = src.get("include_remote", defaults.get("include_remote", False))
    kept, invalid = [], 0
    for job in raw:
        try:
            v = job.validated()
        except InvalidJob:
            invalid += 1
            continue
        if wanted(v.country, is_remote(v.location, v.title), countries, include_remote):
            kept.append(v)
    return dedupe(kept), len(raw), invalid


def main(argv: List[str] = None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--sources", type=Path, default=COLLECTOR_DIR / "sources.json")
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--output", type=Path, help="write a workpulse.jobfeed/1 file with the results")
    ap.add_argument("--only", help="run a single source by slug")
    args = ap.parse_args(argv)

    cfg = load_sources(args.sources)
    defaults = cfg.get("defaults", {})
    settings = load_settings()
    http = Http(settings.user_agent)
    client = None
    if not args.dry_run:
        if not settings.configured:
            print("Supabase is not configured: running as --dry-run.")
            args.dry_run = True
        else:
            from .supabase_client import SupabaseClient
            client = SupabaseClient(settings)

    from .store import ensure_source, expire_unseen, now_iso, record_run, store_jobs
    all_jobs: List[Job] = []
    failures = 0
    for src in cfg["sources"]:
        if not src.get("enabled", True) or (args.only and src["slug"] != args.only):
            continue
        started = now_iso()
        source_id = None
        try:
            if client:
                source_id = ensure_source(client, src["slug"], src["name"], src["kind"], src.get("config"))
            jobs, found, invalid = collect_source(http, src, defaults)
            stored = store_jobs(client, source_id, jobs, started) if client else 0
            if client and src.get("expire_on_absence"):
                expire_unseen(client, source_id, started)
            if client:
                record_run(client, source_id, started, "ok", found, stored)
            all_jobs.extend(jobs)
            print(f"{src['slug']:<34} found {found:>4}  in-scope {len(jobs):>4}  invalid {invalid:>3}"
                  + (f"  stored {stored}" if client else ""))
        except Blocked as e:
            # Respect the refusal: report it, don't retry or work around it.
            print(f"{src['slug']:<34} SKIPPED - site refused automated access ({e})")
            if client:
                record_run(client, source_id, started, "skipped", 0, 0, str(e))
        except Exception as e:
            failures += 1
            print(f"{src['slug']:<34} FAILED - {e}")
            traceback.print_exc(limit=1)
            if client:
                try:
                    record_run(client, source_id, started, "failed", 0, 0, str(e))
                except Exception:
                    pass

    all_jobs = dedupe(all_jobs)
    print(f"\nTotal in scope after de-duplication: {len(all_jobs)}")
    if args.output:
        doc = {"schema": SCHEMA, "generated_at": datetime.now(timezone.utc).isoformat(timespec="seconds"),
               "generator": "workpulse-collector", "jobs": []}
        for j in all_jobs:
            d = {k: v for k, v in j.__dict__.items() if v not in (None, {}, "")}
            d.update(d.pop("extra", {}) or {})
            doc["jobs"].append(d)
        args.output.write_text(json.dumps(doc, ensure_ascii=False, indent=1), encoding="utf-8")
        print(f"Wrote {args.output}")
    return 1 if failures and not all_jobs else 0


if __name__ == "__main__":
    sys.exit(main())
