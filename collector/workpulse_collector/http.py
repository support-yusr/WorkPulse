"""Polite HTTP: identifies itself, obeys robots.txt for web pages, rate-limits per host,
and never tries to get around blocks (a 401/403/429 or CAPTCHA page is simply reported)."""
from __future__ import annotations

import json
import time
import urllib.error
import urllib.request
import urllib.robotparser
from typing import Any, Dict, Optional
from urllib.parse import urlsplit


class FetchError(RuntimeError):
    pass


class Blocked(FetchError):
    """The site refused automated access. We stop; we do not work around it."""


class Http:
    def __init__(self, user_agent: str, min_interval: float = 1.5, timeout: float = 30.0):
        self.ua = user_agent
        self.min_interval = min_interval
        self.timeout = timeout
        self._last: Dict[str, float] = {}
        self._robots: Dict[str, Optional[urllib.robotparser.RobotFileParser]] = {}

    def _wait(self, host: str) -> None:
        last = self._last.get(host)
        if last is not None:
            delay = self.min_interval - (time.monotonic() - last)
            if delay > 0:
                time.sleep(delay)
        self._last[host] = time.monotonic()

    def allowed(self, url: str) -> bool:
        parts = urlsplit(url)
        origin = f"{parts.scheme}://{parts.netloc}"
        if origin not in self._robots:
            rp = urllib.robotparser.RobotFileParser()
            try:
                text = self._get(origin + "/robots.txt", check_robots=False, accept="text/plain")
                rp.parse(text.splitlines())
            except Blocked:
                rp = None          # robots.txt itself refused: treat the whole site as off limits
            except FetchError:
                rp = urllib.robotparser.RobotFileParser()
                rp.parse([])       # no robots.txt: crawling allowed
            self._robots[origin] = rp
        rp = self._robots[origin]
        return bool(rp and rp.can_fetch(self.ua, url))

    def _get(self, url: str, check_robots: bool, accept: str,
             data: Optional[bytes] = None, headers: Optional[Dict[str, str]] = None) -> str:
        if check_robots and not self.allowed(url):
            raise Blocked(f"robots.txt disallows {url}")
        host = urlsplit(url).netloc
        h = {"User-Agent": self.ua, "Accept": accept}
        h.update(headers or {})
        for attempt in range(3):
            self._wait(host)
            req = urllib.request.Request(url, data=data, headers=h, method="POST" if data else "GET")
            try:
                with urllib.request.urlopen(req, timeout=self.timeout) as resp:
                    return resp.read().decode(resp.headers.get_content_charset() or "utf-8", "replace")
            except urllib.error.HTTPError as e:
                if e.code in (401, 403, 407, 429, 451):
                    raise Blocked(f"HTTP {e.code} from {host}")
                if e.code in (404, 410):
                    raise FetchError(f"HTTP {e.code} {url}")
                if attempt == 2:
                    raise FetchError(f"HTTP {e.code} {url}")
            except (urllib.error.URLError, TimeoutError, OSError) as e:
                if attempt == 2:
                    raise FetchError(f"{url}: {e}")
            time.sleep(2 ** attempt)
        raise FetchError(url)

    def page(self, url: str) -> str:
        """A web page (HTML/RSS): robots.txt is honoured."""
        return self._get(url, check_robots=True,
                         accept="text/html,application/xhtml+xml,application/xml,application/rss+xml;q=0.9,*/*;q=0.5")

    def api_json(self, url: str, body: Optional[Dict[str, Any]] = None) -> Any:
        """A documented public JSON API published for job-board integrations."""
        data = json.dumps(body).encode() if body is not None else None
        text = self._get(url, check_robots=False, accept="application/json", data=data,
                         headers={"Content-Type": "application/json"} if data else None)
        return json.loads(text)
