"""Greenhouse public Job Board API (documented, no key): boards-api.greenhouse.io"""
from ..locations import country_of
from ..models import Job, experience_from_title
from ..text import summarize


def collect(http, cfg):
    board = cfg["board"]
    data = http.api_json(f"https://boards-api.greenhouse.io/v1/boards/{board}/jobs?content=true")
    company = cfg.get("company") or board
    out = []
    for j in data.get("jobs", []):
        loc = (j.get("location") or {}).get("name")
        out.append(Job(
            title=j.get("title"), company=company, apply_url=j.get("absolute_url"),
            source="Greenhouse", location=loc, country=country_of(loc),
            experience_level=experience_from_title(j.get("title") or ""),
            summary=summarize(j.get("content")),
            posted_at=j.get("first_published") or j.get("updated_at"),
            industry=cfg.get("industry"), verification="verified",
            verification_note="From the employer's Greenhouse job board",
        ))
    return out
