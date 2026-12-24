"""Ashby public Job Posting API (documented, no key): api.ashbyhq.com/posting-api/job-board/<org>"""
from ..locations import country_of
from ..models import Job, experience_from_title

_TYPES = {"FullTime": "full_time", "PartTime": "part_time", "Intern": "internship",
          "Contract": "contract", "Temporary": "temporary"}


def collect(http, cfg):
    org = cfg["org"]
    data = http.api_json(f"https://api.ashbyhq.com/posting-api/job-board/{org}")
    out = []
    for j in data.get("jobs", []):
        if j.get("isListed") is False:
            continue
        addr = ((j.get("address") or {}).get("postalAddress") or {})
        loc = j.get("location")
        out.append(Job(
            title=j.get("title"), company=cfg.get("company") or org, apply_url=j.get("jobUrl") or j.get("applyUrl"),
            source="Ashby", location=loc, city=addr.get("addressLocality"),
            country=country_of(addr.get("addressCountry"), loc),
            employment_type=_TYPES.get(j.get("employmentType") or ""),
            experience_level=experience_from_title(j.get("title") or ""),
            summary=(j.get("descriptionPlain") or "")[:600] or None, posted_at=j.get("publishedAt"),
            industry=cfg.get("industry"), verification="verified",
            verification_note="From the employer's Ashby job board",
        ))
    return out
