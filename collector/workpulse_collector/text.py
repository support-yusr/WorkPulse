"""HTML to short plain-text summaries."""
from __future__ import annotations

import html
import re
from html.parser import HTMLParser
from typing import List, Optional


class _Text(HTMLParser):
    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.parts: List[str] = []
        self.skip = 0

    def handle_starttag(self, tag, attrs):
        if tag in ("script", "style"):
            self.skip += 1
        elif tag in ("p", "br", "li", "div", "h1", "h2", "h3", "h4", "tr"):
            self.parts.append(" ")

    def handle_endtag(self, tag):
        if tag in ("script", "style") and self.skip:
            self.skip -= 1

    def handle_data(self, data):
        if not self.skip:
            self.parts.append(data)


def html_to_text(value: Optional[str]) -> Optional[str]:
    if not value:
        return None
    raw = html.unescape(value) if "&lt;" in value else value
    p = _Text()
    try:
        p.feed(raw)
        text = "".join(p.parts)
    except Exception:
        text = re.sub(r"<[^>]+>", " ", raw)
    text = re.sub(r"\s+", " ", text).strip()
    return text or None


def summarize(value: Optional[str], limit: int = 600) -> Optional[str]:
    text = html_to_text(value)
    if not text:
        return None
    if len(text) <= limit:
        return text
    cut = text[:limit]
    dot = cut.rfind(". ")
    return (cut[: dot + 1] if dot > limit * 0.5 else cut.rstrip()) + " …"
