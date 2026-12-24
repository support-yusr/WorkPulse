"""SmartRecruiters public Posting API (documented, no key): api.smartrecruiters.com/v1/companies/<id>/postings"""
from ..models import Job, experience_from_title, guess_employment_type

_LEVELS = {"internship": "internship", "entry level": "entry", "associate": "junior",
           "mid-senior level": "mid", "director": "senior", "executive": "senior"}


def collect(http, cfg):
    out = []
    # Ask the API for each country separately instead of paging through every global posting.
    for country in cfg.get("countries") or [""]:
        out.extend(_collect_country(http, cfg, country.lower()))
    return out


def _collect_country(http, cfg, country):
    cid = cfg["company_id"]
    out, offset = [], 0
    while True:
        q = f"limit=100&offset={offset}" + (f"&country={country}" if country else "")
        data = http.api_json(f"https://api.smartrecruiters.com/v1/companies/{cid}/postings?{q}")
        content = data.get("content") or []
        for p in content:
            loc = p.get("location") or {}
            loc_text = loc.get("fullLocation") or ", ".join(
                x for x in (loc.get("city"), loc.get("region"), loc.get("country")) if x) or None
            level = ((p.get("experienceLevel") or {}).get("label") or "").lower()
            out.append(Job(
                title=p.get("name"), company=(p.get("company") or {}).get("name") or cfg.get("company") or cid,
                apply_url=f"https://jobs.smartrecruiters.com/{cid}/{p.get('id')}",
                source="SmartRecruiters", location=loc_text, city=loc.get("city"),
                country=(loc.get("country") or "").upper() or None,
                employment_type=guess_employment_type((p.get("typeOfEmployment") or {}).get("label")),
                # An explicit word in the title ("Sr.", "Lead", "Intern") beats the board's generic label.
                experience_level=experience_from_title(p.get("name") or "") or _LEVELS.get(level),
                industry=(p.get("industry") or {}).get("label") or cfg.get("industry"),
                posted_at=p.get("releasedDate"), verification="verified",
                verification_note="From the employer's SmartRecruiters job board",
            ))
        offset += len(content)
        if not content or offset >= int(data.get("totalFound") or 0) or offset >= 1000:
            return out
