"""schema.org JobPosting data that career pages embed for search engines (Google for Jobs).
Fetches the configured pages (robots.txt honoured), optionally follows links to posting pages,
and reads only what the page declares."""
import json
import re
from urllib.parse import urljoin

from ..locations import country_of
from ..models import Job, experience_from_title, guess_employment_type
from ..text import summarize

_SCRIPT = re.compile(r'<script[^>]+type=["\']application/ld\+json["\'][^>]*>(.*?)</script>', re.S | re.I)
_HREF = re.compile(r'href=["\']([^"\'#]+)["\']', re.I)


def _postings(obj):
    if isinstance(obj, list):
        for x in obj:
            yield from _postings(x)
    elif isinstance(obj, dict):
        typ = obj.get("@type")
        if typ == "JobPosting" or (isinstance(typ, list) and "JobPosting" in typ):
            yield obj
        for key in ("@graph", "itemListElement", "item"):
            if key in obj:
                yield from _postings(obj[key])


def _first(v):
    return v[0] if isinstance(v, list) and v else v


def _location(p):
    loc = _first(p.get("jobLocation")) or {}
    addr = loc.get("address") if isinstance(loc, dict) else None
    if isinstance(addr, str):
        return addr, None, None
    addr = addr or {}
    city = addr.get("addressLocality")
    country = addr.get("addressCountry")
    if isinstance(country, dict):
        country = country.get("name")
    parts = [x for x in (city, addr.get("addressRegion"), country) if x]
    return (", ".join(parts) or None), city, country


def parse_page(html_text, page_url, cfg):
    out = []
    for block in _SCRIPT.findall(html_text):
        try:
            data = json.loads(block.strip())
        except ValueError:
            continue
        for p in _postings(data):
            org = _first(p.get("hiringOrganization")) or {}
            company = org.get("name") if isinstance(org, dict) else org
            loc, city, country_text = _location(p)
            remote = p.get("jobLocationType") == "TELECOMMUTE"
            emp = _first(p.get("employmentType"))
            exp = p.get("experienceRequirements")
            if isinstance(exp, dict):
                months = exp.get("monthsOfExperience")
                exp = f"{months} months" if months else exp.get("description")
            out.append(Job(
                title=p.get("title"), company=company or cfg.get("company"),
                apply_url=p.get("url") or page_url, source=cfg.get("label") or "Career page",
                source_url=page_url, location=loc or ("Remote" if remote else None), city=city,
                country=country_of(country_text, loc),
                employment_type=guess_employment_type(emp),
                experience_level=experience_from_title(p.get("title") or ""),
                experience_text=exp if isinstance(exp, str) else None,
                industry=p.get("industry") if isinstance(p.get("industry"), str) else cfg.get("industry"),
                summary=summarize(p.get("description")), posted_at=p.get("datePosted"),
                deadline=p.get("validThrough"), verification="verified",
                verification_note="Read from structured data on the employer's page",
            ))
    return out


def collect(http, cfg):
    out = []
    follow = re.compile(cfg["follow_links_matching"]) if cfg.get("follow_links_matching") else None
    limit = int(cfg.get("max_pages", 30))
    for url in cfg["urls"]:
        html_text = http.page(url)
        out.extend(parse_page(html_text, url, cfg))
        if follow:
            seen = set()
            for href in _HREF.findall(html_text):
                full = urljoin(url, href)
                if follow.search(full) and full not in seen and len(seen) < limit:
                    seen.add(full)
                    try:
                        out.extend(parse_page(http.page(full), full, cfg))
                    except Exception:
                        continue
    return out
