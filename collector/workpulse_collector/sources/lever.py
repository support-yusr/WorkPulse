"""Lever public Postings API (documented, no key): api.lever.co/v0/postings/<site>"""
from ..locations import country_of
from ..models import Job, experience_from_title, guess_employment_type


def collect(http, cfg):
    site = cfg["site"]
    host = "api.eu.lever.co" if cfg.get("region") == "eu" else "api.lever.co"
    data = http.api_json(f"https://{host}/v0/postings/{site}?mode=json")
    company = cfg.get("company") or site
    out = []
    for p in data:
        cats = p.get("categories") or {}
        loc = cats.get("location") or ", ".join(cats.get("allLocations") or []) or None
        desc = p.get("descriptionPlain") or p.get("openingPlain")
        out.append(Job(
            title=p.get("text"), company=company, apply_url=p.get("hostedUrl") or p.get("applyUrl"),
            source="Lever", location=loc, country=(p.get("country") or country_of(loc)),
            employment_type=guess_employment_type(cats.get("commitment")),
            experience_level=experience_from_title(p.get("text") or ""),
            summary=(desc or "")[:600] or None, posted_at=str(p.get("createdAt") or ""),
            industry=cfg.get("industry"), verification="verified",
            verification_note="From the employer's Lever job board",
        ))
    return out
