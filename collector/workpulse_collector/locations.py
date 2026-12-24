"""Reads a country out of the location text a source gave. Returns None if the text doesn't say."""
from __future__ import annotations

import re
from typing import Iterable, Optional

_PLACES = {
    "QA": ["qatar", "doha", "lusail", "al rayyan", "ar rayyan", "rayyan", "ras laffan", "mesaieed",
           "mesaied", "al wakrah", "wakrah", "al khor", "dukhan", "education city", "west bay", "قطر", "الدوحة"],
    "SA": ["saudi", "ksa", "riyadh", "jeddah", "jiddah", "dammam", "khobar", "dhahran", "jubail", "yanbu",
           "neom", "mecca", "makkah", "medina", "madinah", "tabuk", "abha", "السعودية", "الرياض"],
    "BH": ["bahrain", "manama", "muharraq", "sitra", "isa town", "البحرين", "المنامة"],
    "AE": ["united arab emirates", "uae", "dubai", "abu dhabi", "sharjah", "ajman", "ras al khaimah", "fujairah"],
    "OM": ["oman", "muscat", "sohar", "salalah", "duqm"],
    "KW": ["kuwait"],
    "EG": ["egypt", "cairo", "alexandria"],
    "DZ": ["algeria", "algiers", "oran", "tlemcen", "constantine"],
    "FR": ["france", "paris", "lyon"],
    "GB": ["united kingdom", "london", "manchester"],
    "US": ["united states", "usa"],
    "IN": ["india", "bangalore", "bengaluru", "mumbai", "pune", "hyderabad", "chennai", "new delhi"],
}
_ISO = {"qa", "sa", "bh", "ae", "om", "kw", "eg", "dz", "fr", "gb", "us", "in"}


def country_of(*texts: Optional[str]) -> Optional[str]:
    for text in texts:
        if not text:
            continue
        t = " " + re.sub(r"[^\w\u0600-\u06ff]+", " ", text.lower()) + " "
        for code, names in _PLACES.items():
            if any(f" {n} " in t for n in names):
                return code
        stripped = text.strip().lower()
        if stripped in _ISO:
            return stripped.upper()
    return None


def is_remote(*texts: Optional[str]) -> bool:
    return any(t and re.search(r"\bremote\b|\banywhere\b|work from home", t, re.I) for t in texts)


def wanted(country: Optional[str], remote: bool, countries: Iterable[str], include_remote: bool) -> bool:
    allowed = {c.upper() for c in countries}
    if "*" in allowed:
        return True
    if country and country in allowed:
        return True
    return include_remote and remote
