"""Plain career listing pages with no structured data. Each source supplies a regex whose named
groups (title, url, and optionally deadline, location, posted) pick out one listing. Only matched
text is used; anything the page doesn't show stays empty."""
import html as _html
import re
from urllib.parse import urljoin

from ..locations import country_of
from ..models import Job, experience_from_title


def collect(http, cfg):
    page = http.page(cfg["url"])
    pattern = re.compile(cfg["item_pattern"], re.S | re.I)
    out = []
    for m in pattern.finditer(page):
        g = {k: (_html.unescape(re.sub(r"\s+", " ", v)).strip() if v else None) for k, v in m.groupdict().items()}
        location = g.get("location") or cfg.get("location")
        out.append(Job(
            title=g.get("title"), company=cfg["company"], apply_url=urljoin(cfg["url"], g.get("url") or ""),
            source=cfg.get("label") or "Career page", source_url=cfg["url"], location=location,
            country=country_of(location), experience_level=experience_from_title(g.get("title") or ""),
            deadline=g.get("deadline"), posted_at=g.get("posted"), industry=cfg.get("industry"),
            verification="verified", verification_note="Listed on the employer's own careers page",
        ))
    return out
