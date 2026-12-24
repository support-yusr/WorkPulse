"""RSS 2.0 / Atom job feeds. The company comes from config or from a regex over the item title;
items whose company cannot be determined are skipped rather than guessed."""
import re
import xml.etree.ElementTree as ET
from email.utils import parsedate_to_datetime

from ..locations import country_of
from ..models import Job, experience_from_title
from ..text import summarize

_ATOM = "{http://www.w3.org/2005/Atom}"


def _date(text):
    if not text:
        return None
    try:
        return parsedate_to_datetime(text).date().isoformat()
    except (TypeError, ValueError):
        return text  # ISO dates are handled by Job validation; anything else becomes None there


def collect(http, cfg):
    root = ET.fromstring(http.page(cfg["url"]).encode("utf-8"))
    pattern = re.compile(cfg["title_pattern"]) if cfg.get("title_pattern") else None
    items = root.findall(".//item") or root.findall(f".//{_ATOM}entry")
    out = []
    for it in items:
        def t(tag):
            el = it.find(tag)
            if el is None:
                el = it.find(_ATOM + tag)
            return (el.text or "").strip() if el is not None and el.text else None

        title = t("title")
        link = t("link")
        if not link:
            el = it.find(_ATOM + "link")
            link = el.get("href") if el is not None else None
        company, location = cfg.get("company"), cfg.get("location")
        if pattern and title:
            m = pattern.search(title)
            if m:
                g = m.groupdict()
                title = g.get("title") or title
                company = g.get("company") or company
                location = g.get("location") or location
        if not company:
            continue
        desc = t("description") or t("summary") or t("content")
        out.append(Job(
            title=title, company=company, apply_url=link, source=cfg.get("label") or "RSS",
            location=location, country=country_of(location, title),
            experience_level=experience_from_title(title or ""), summary=summarize(desc),
            posted_at=_date(t("pubDate") or t("published") or t("updated")),
            industry=cfg.get("industry"), verification="verified",
            verification_note="From the publisher's RSS feed",
        ))
    return out
