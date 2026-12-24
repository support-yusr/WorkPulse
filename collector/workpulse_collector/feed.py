"""Job feed files: a simple JSON format any producer can write, such as the
'kheira-job-search' Claude scheduled task, a person, or another script.

Schema "workpulse.jobfeed/1":
{
  "schema": "workpulse.jobfeed/1",
  "generated_at": "2026-12-24T07:10:00+03:00",
  "generator": "claude-scheduled-task:kheira-job-search",
  "jobs": [ { "title": "...", "company": "...", "apply_url": "https://...", "source": "LinkedIn",
              ...optional fields, see docs/job-feed-format.md... } ]
}
"""
from __future__ import annotations

import json
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any, Dict, List, Tuple

from .models import InvalidJob, Job

SCHEMA = "workpulse.jobfeed/1"
_JOB_FIELDS = set(Job.__dataclass_fields__)  # type: ignore[attr-defined]
_EXTRA_FIELDS = {"track", "cv_variant", "notes", "fit", "salary_text"}


@dataclass
class FeedResult:
    path: Path
    generator: str
    jobs: List[Job] = field(default_factory=list)
    errors: List[str] = field(default_factory=list)


def parse_feed(path: Path) -> FeedResult:
    try:
        doc = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as e:
        return FeedResult(path, "?", errors=[f"cannot read feed: {e}"])
    if not isinstance(doc, dict) or doc.get("schema") != SCHEMA:
        return FeedResult(path, "?", errors=[f"schema must be {SCHEMA!r}"])
    result = FeedResult(path, str(doc.get("generator") or "unknown"))
    items = doc.get("jobs")
    if not isinstance(items, list):
        result.errors.append("'jobs' must be a list")
        return result
    for i, item in enumerate(items):
        job, err = job_from_dict(item)
        if err:
            result.errors.append(f"jobs[{i}]: {err}")
        else:
            result.jobs.append(job)
    return result


def job_from_dict(item: Any) -> Tuple[Any, str]:
    if not isinstance(item, dict):
        return None, "not an object"
    kwargs: Dict[str, Any] = {k: v for k, v in item.items() if k in _JOB_FIELDS and k != "extra"}
    extra = dict(item.get("extra") or {})
    for k in _EXTRA_FIELDS:
        if item.get(k) is not None:
            extra[k] = item[k]
    kwargs["extra"] = extra
    try:
        return Job(**kwargs).validated(), ""
    except TypeError as e:
        return None, f"missing required field ({e})"
    except InvalidJob as e:
        return None, str(e)
