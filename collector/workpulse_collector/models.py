"""Job model, normalisation and de-duplication.

Every field is either taken from a source or left as None. Nothing is guessed:
the collector never invents an employer, link, date or salary.
"""
from __future__ import annotations

import hashlib
import re
import unicodedata
from dataclasses import dataclass, field, asdict
from datetime import date, datetime, timezone
from typing import Any, Dict, List, Optional
from urllib.parse import parse_qsl, urlencode, urlsplit, urlunsplit

EMPLOYMENT_TYPES = {"full_time", "part_time", "contract", "internship", "temporary", "other"}
EXPERIENCE_LEVELS = {"internship", "entry", "junior", "mid", "senior", "unknown"}
VERIFICATION = {"verified", "unverified"}

# Query parameters that only track the visitor and never identify the job.
_TRACKING_PARAMS = {
    "trk", "trkinfo", "refid", "trackingid", "position", "pagenum", "originalsubdomain",
    "src", "source", "ref", "referrer", "gh_src", "lever-source", "lever-origin", "from",
    "fbclid", "gclid", "mc_cid", "mc_eid", "_ga", "currentjobid", "eboid", "ebp", "eci",
}

_COMPANY_SUFFIXES = re.compile(
    r"\b(w\.?l\.?l|l\.?l\.?c|ltd|limited|inc|incorporated|corp|corporation|co|company|"
    r"q\.?p\.?s\.?c|q\.?s\.?c|q\.?j\.?s\.?c|plc|gmbh|s\.?a|bv|group|holding|holdings)\b\.?"
)


class InvalidJob(ValueError):
    """Raised when a record lacks the minimum verifiable fields."""


def _clean_text(value: Any, limit: int = 0) -> Optional[str]:
    if value is None:
        return None
    text = re.sub(r"\s+", " ", str(value)).strip()
    if not text:
        return None
    if limit and len(text) > limit:
        text = text[: limit - 1].rstrip() + "…"
    return text


def _fold(text: str) -> str:
    text = unicodedata.normalize("NFKD", text)
    text = "".join(c for c in text if not unicodedata.combining(c))
    return text.lower()


def normalize_title(title: str) -> str:
    t = _fold(title)
    t = re.sub(r"\(.*?\)|\[.*?\]", " ", t)          # "(m/f)", "[Doha]"
    t = re.sub(r"\b(ref|req|job id|id)[:#\s-]*[a-z0-9-]+\b", " ", t)
    t = re.sub(r"[^a-z0-9]+", " ", t)
    return re.sub(r"\s+", " ", t).strip()


def normalize_company(company: str) -> str:
    c = _fold(company)
    c = c.replace("&", " and ")
    c = _COMPANY_SUFFIXES.sub(" ", c)
    c = re.sub(r"[^a-z0-9]+", " ", c)
    return re.sub(r"\s+", " ", c).strip()


def normalize_city(location: Optional[str]) -> str:
    if not location:
        return ""
    first = _fold(location).split(",")[0]
    first = re.sub(r"[^a-z0-9]+", " ", first)
    return re.sub(r"\s+", " ", first).strip()


def canonical_url(url: str) -> str:
    parts = urlsplit(url.strip())
    if parts.scheme not in ("http", "https") or not parts.netloc:
        raise InvalidJob(f"not an absolute web URL: {url!r}")
    query = [(k, v) for k, v in parse_qsl(parts.query, keep_blank_values=False)
             if k.lower() not in _TRACKING_PARAMS and not k.lower().startswith("utm_")]
    host = parts.netloc.lower()
    path = re.sub(r"/+$", "", parts.path) or "/"
    return urlunsplit(("https" if parts.scheme == "http" else parts.scheme, host, path,
                       urlencode(query), ""))


def dedupe_key(title: str, company: str, location: Optional[str]) -> str:
    raw = "|".join((normalize_title(title), normalize_company(company), normalize_city(location)))
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()[:32]


def _parse_date(value: Any) -> Optional[str]:
    if value in (None, ""):
        return None
    if isinstance(value, datetime):
        return value.date().isoformat()
    if isinstance(value, date):
        return value.isoformat()
    text = str(value).strip()
    # ISO date or datetime ("2026-12-13", "2026-12-13T08:00:00Z")
    m = re.match(r"^(\d{4})-(\d{2})-(\d{2})", text)
    if m:
        try:
            return date(int(m.group(1)), int(m.group(2)), int(m.group(3))).isoformat()
        except ValueError:
            return None
    # "08 FEB 2027", "8 February 2027"
    m = re.match(r"^(\d{1,2})\s+([A-Za-z]{3,9})\.?\s+(\d{4})$", text)
    if m:
        for fmt in ("%d %b %Y", "%d %B %Y"):
            try:
                return datetime.strptime(f"{m.group(1)} {m.group(2).title()} {m.group(3)}", fmt).date().isoformat()
            except ValueError:
                continue
        return None
    # Epoch milliseconds (Lever)
    if re.fullmatch(r"\d{12,13}", text):
        return datetime.fromtimestamp(int(text) / 1000, tz=timezone.utc).date().isoformat()
    return None


@dataclass
class Job:
    title: str
    company: str
    apply_url: str
    source: str
    location: Optional[str] = None
    city: Optional[str] = None
    country: Optional[str] = None          # ISO 3166-1 alpha-2, e.g. "QA"
    employment_type: Optional[str] = None
    experience_level: Optional[str] = None
    experience_text: Optional[str] = None
    industry: Optional[str] = None
    summary: Optional[str] = None
    posted_at: Optional[str] = None        # YYYY-MM-DD
    deadline: Optional[str] = None         # YYYY-MM-DD
    source_url: Optional[str] = None
    verification: str = "unverified"
    verification_note: Optional[str] = None
    nationality_restriction: Optional[str] = None
    extra: Dict[str, Any] = field(default_factory=dict)

    def validated(self) -> "Job":
        """Return a cleaned copy, or raise InvalidJob. Unknown values become None, never guesses."""
        title = _clean_text(self.title, 300)
        company = _clean_text(self.company, 200)
        if not title or not company:
            raise InvalidJob("title and company are required")
        if not self.apply_url:
            raise InvalidJob("apply_url is required")
        url = canonical_url(self.apply_url)
        src_url = canonical_url(self.source_url) if self.source_url else None
        country = (_clean_text(self.country) or "").upper() or None
        if country and not re.fullmatch(r"[A-Z]{2}", country):
            country = None
        emp = self.employment_type if self.employment_type in EMPLOYMENT_TYPES else None
        exp = self.experience_level if self.experience_level in EXPERIENCE_LEVELS else None
        ver = self.verification if self.verification in VERIFICATION else "unverified"
        location = _clean_text(self.location, 200)
        restriction = _clean_text(self.nationality_restriction, 300) or nationality_restriction_in(
            title, self.summary, self.experience_text)
        city = _clean_text(self.city, 100) or (_clean_text(location.split(",")[0]) if location else None)
        return Job(
            title=title, company=company, apply_url=url, source=_clean_text(self.source, 80) or "unknown",
            location=location, city=city, country=country, employment_type=emp,
            experience_level=exp, experience_text=_clean_text(self.experience_text, 300),
            industry=_clean_text(self.industry, 100), summary=_clean_text(self.summary, 1200),
            posted_at=_parse_date(self.posted_at), deadline=_parse_date(self.deadline),
            source_url=src_url, verification=ver,
            verification_note=_clean_text(self.verification_note, 300),
            nationality_restriction=restriction,
            extra=dict(self.extra or {}),
        )

    @property
    def key(self) -> str:
        return dedupe_key(self.title, self.company, self.city or self.location)

    def to_row(self, source_id: Optional[str], seen_at: str) -> Dict[str, Any]:
        row = asdict(self)
        row["dedupe_key"] = self.key
        row["source_id"] = source_id
        row["last_seen_at"] = seen_at
        row["status"] = "active"
        return row


def guess_employment_type(text: Optional[str]) -> Optional[str]:
    """Map a source's own employment-type wording onto our vocabulary. Returns None if unclear."""
    if not text:
        return None
    t = _fold(text)
    if "intern" in t:
        return "internship"
    if "part" in t:
        return "part_time"
    if "contract" in t or "freelance" in t or "consult" in t:
        return "contract"
    if "temp" in t or "fixed term" in t or "fixed-term" in t:
        return "temporary"
    if "full" in t or "permanent" in t or "regular" in t:
        return "full_time"
    return None


def experience_from_title(title: str) -> Optional[str]:
    """Only reads explicit seniority words in the title; returns None when the title says nothing."""
    t = normalize_title(title)
    words = set(t.split())
    if words & {"intern", "internship", "trainee", "apprentice"}:
        return "internship" if words & {"intern", "internship"} else "entry"
    if words & {"graduate", "grad", "fresher", "entry"}:
        return "entry"
    if words & {"junior", "jr", "associate"}:
        return "junior"
    if words & {"senior", "sr", "lead", "principal", "head", "manager", "director", "chief"}:
        return "senior"
    return None


def dedupe(jobs: List[Job]) -> List[Job]:
    """Keep one job per dedupe key, preferring verified records and those with more detail."""
    best: Dict[str, Job] = {}
    for job in jobs:
        k = job.key
        cur = best.get(k)
        if cur is None or _score(job) > _score(cur):
            best[k] = job
    return list(best.values())


def _score(job: Job) -> int:
    filled = sum(1 for v in (job.location, job.employment_type, job.experience_level,
                             job.summary, job.posted_at, job.deadline) if v)
    return (10 if job.verification == "verified" else 0) + filled


_RESTRICTION = re.compile(
    r"(\b(?:qatari|saudi|bahraini|emirati|omani|kuwaiti)s?\s+(?:nationals?|citizens?)\s*(?:only)?"
    r"|\b(?:qatari|saudi|bahraini|emirati)\s+(?:&|and)\s+children of [a-z]+ mothers?"
    r"|\bqatari[sz]ation\b|\bsaudi[sz]ation\b|\bbahraini[sz]ation\b|\bemirati[sz]ation\b|\bnationali[sz]ation\b"
    r"|\bnationals?\s+only\b|\bfor\s+(?:qatari|saudi|bahraini|emirati)s?\s+only\b)",
    re.I)


def nationality_restriction_in(*texts: Optional[str]) -> Optional[str]:
    """Quote the posting's own nationals-only wording, if it has any. Never inferred otherwise."""
    for t in texts:
        if t:
            m = _RESTRICTION.search(t)
            if m:
                return "Posting states: " + m.group(0).strip()
    return None
