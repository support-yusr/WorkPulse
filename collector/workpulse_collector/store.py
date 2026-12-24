"""Writes validated jobs to Supabase and records each run."""
from __future__ import annotations

from datetime import datetime, timezone
from typing import Any, Dict, List, Optional
from urllib.parse import quote

from .models import Job
from .supabase_client import SupabaseClient


def now_iso() -> str:
    return datetime.now(timezone.utc).replace(microsecond=0).isoformat()


def ensure_source(client: SupabaseClient, slug: str, name: str, kind: str,
                  config: Optional[Dict[str, Any]] = None) -> str:
    client.upsert("job_sources", [{"slug": slug, "name": name, "kind": kind,
                                   "config": config or {}}], on_conflict="slug")
    rows = client.select("job_sources", f"select=id&slug=eq.{slug}")
    return rows[0]["id"]


def store_jobs(client: SupabaseClient, source_id: str, jobs: List[Job], seen_at: str) -> int:
    rows = [j.to_row(source_id, seen_at) for j in jobs]
    return client.upsert("jobs", rows, on_conflict="dedupe_key")


def expire_unseen(client: SupabaseClient, source_id: str, run_started: str) -> None:
    """For sources that list every open job (ATS boards), a job missing from this run has closed."""
    # run_started is an ISO timestamp with a "+00:00" offset; its "+" must be percent-encoded or
    # PostgREST reads it as a space and rejects the timestamp.
    client.patch("jobs", f"source_id=eq.{source_id}&status=eq.active&last_seen_at=lt.{quote(run_started, safe='')}",
                 {"status": "expired"})


def record_run(client: SupabaseClient, source_id: Optional[str], started: str, status: str,
               found: int, stored: int, error: Optional[str] = None) -> None:
    client.insert("collector_runs", {"source_id": source_id, "started_at": started,
                                     "finished_at": now_iso(), "status": status,
                                     "found": found, "stored": stored,
                                     "error": (error or "")[:2000] or None})
    if source_id:
        client.patch("job_sources", f"id=eq.{source_id}",
                     {"last_run_at": started, "last_status": status, "last_count": found})
