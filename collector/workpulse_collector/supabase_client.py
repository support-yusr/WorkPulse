"""Minimal Supabase PostgREST client using only the standard library."""
from __future__ import annotations

import json
import time
import urllib.error
import urllib.request
from typing import Any, Dict, Iterable, List, Optional
from urllib.parse import quote

from .config import Settings


class SupabaseError(RuntimeError):
    def __init__(self, status: int, body: str):
        super().__init__(f"Supabase HTTP {status}: {body[:500]}")
        self.status = status
        self.body = body


class SupabaseClient:
    def __init__(self, settings: Settings, timeout: float = 30.0, retries: int = 3):
        if not settings.configured:
            raise ValueError("Supabase URL and secret key are not configured")
        self.base = settings.supabase_url + "/rest/v1"
        self.key = settings.secret_key
        self.timeout = timeout
        self.retries = retries

    def _headers(self, prefer: Optional[str] = None) -> Dict[str, str]:
        h = {"apikey": self.key, "Content-Type": "application/json", "Accept": "application/json"}
        # Legacy JWT keys (eyJ...) also go in Authorization; new sb_secret_ keys go in apikey only.
        if self.key.startswith("eyJ"):
            h["Authorization"] = "Bearer " + self.key
        if prefer:
            h["Prefer"] = prefer
        return h

    def request(self, method: str, path: str, body: Any = None,
                prefer: Optional[str] = None) -> Any:
        data = json.dumps(body).encode("utf-8") if body is not None else None
        last: Optional[Exception] = None
        for attempt in range(self.retries):
            req = urllib.request.Request(self.base + path, data=data, method=method,
                                         headers=self._headers(prefer))
            try:
                with urllib.request.urlopen(req, timeout=self.timeout) as resp:
                    raw = resp.read().decode("utf-8")
                    return json.loads(raw) if raw else None
            except urllib.error.HTTPError as e:
                text = e.read().decode("utf-8", "replace")
                if e.code < 500 and e.code != 429:
                    raise SupabaseError(e.code, text)   # client error: retrying won't help
                last = SupabaseError(e.code, text)
            except (urllib.error.URLError, TimeoutError, OSError) as e:
                last = e
            time.sleep(2 ** attempt)
        raise last if last else RuntimeError("request failed")

    def upsert(self, table: str, rows: List[Dict[str, Any]], on_conflict: str,
               ignore_nulls: bool = True) -> int:
        """Upsert rows. With ignore_nulls, None fields are dropped so they never wipe stored data.
        Rows are grouped by their key set because PostgREST bulk inserts need uniform columns."""
        if not rows:
            return 0
        groups: Dict[tuple, List[Dict[str, Any]]] = {}
        for row in rows:
            clean = {k: v for k, v in row.items() if not (ignore_nulls and v is None)}
            groups.setdefault(tuple(sorted(clean)), []).append(clean)
        total = 0
        for batch_rows in groups.values():
            for chunk in _chunks(batch_rows, 200):
                self.request("POST", f"/{table}?on_conflict={quote(on_conflict)}", chunk,
                             prefer="resolution=merge-duplicates,return=minimal")
                total += len(chunk)
        return total

    def select(self, table: str, query: str) -> List[Dict[str, Any]]:
        return self.request("GET", f"/{table}?{query}") or []

    def patch(self, table: str, query: str, values: Dict[str, Any]) -> None:
        self.request("PATCH", f"/{table}?{query}", values, prefer="return=minimal")

    def insert(self, table: str, row: Dict[str, Any]) -> Optional[Dict[str, Any]]:
        out = self.request("POST", f"/{table}", row, prefer="return=representation")
        return out[0] if out else None


def _chunks(items: List[Any], size: int) -> Iterable[List[Any]]:
    for i in range(0, len(items), size):
        yield items[i:i + size]
