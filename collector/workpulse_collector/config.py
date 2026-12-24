"""Settings come from environment variables, falling back to collector/.env (never committed)."""
from __future__ import annotations

import os
from dataclasses import dataclass
from pathlib import Path
from typing import Dict, Optional

COLLECTOR_DIR = Path(__file__).resolve().parent.parent


def _read_env_file(path: Path) -> Dict[str, str]:
    values: Dict[str, str] = {}
    if not path.is_file():
        return values
    for line in path.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        k, v = line.split("=", 1)
        values[k.strip()] = v.strip().strip('"').strip("'")
    return values


@dataclass(frozen=True)
class Settings:
    supabase_url: Optional[str]
    secret_key: Optional[str]
    user_agent: str

    @property
    def configured(self) -> bool:
        return bool(self.supabase_url and self.secret_key)


def load_settings(env_file: Optional[Path] = None) -> Settings:
    file_values = _read_env_file(env_file or COLLECTOR_DIR / ".env")

    def get(*names: str) -> Optional[str]:
        for n in names:
            v = os.environ.get(n) or file_values.get(n)
            if v:
                return v
        return None

    url = get("SUPABASE_URL")
    return Settings(
        supabase_url=url.rstrip("/") if url else None,
        # The secret (formerly service_role) key bypasses RLS. It lives only in GitHub
        # Secrets or this machine's collector/.env. It must never reach the Android app.
        secret_key=get("SUPABASE_SECRET_KEY", "SUPABASE_SERVICE_ROLE_KEY"),
        user_agent=get("COLLECTOR_USER_AGENT")
        or "WorkPulseJobCollector/1.0 (personal job tracker; respects robots.txt)",
    )
