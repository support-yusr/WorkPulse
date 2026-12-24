"""Source collectors. Each takes (http, config) and returns a list of unvalidated Job objects."""
from . import ashby, greenhouse, html, jsonld, lever, rss, smartrecruiters

COLLECTORS = {
    "greenhouse": greenhouse.collect,
    "lever": lever.collect,
    "smartrecruiters": smartrecruiters.collect,
    "ashby": ashby.collect,
    "rss": rss.collect,
    "jsonld": jsonld.collect,
    "html": html.collect,
}
