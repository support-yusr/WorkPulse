#!/usr/bin/env python3
"""A small stateful stand-in for Supabase, for end-to-end tests on the emulator before a real project
exists. Implements the Auth and PostgREST calls WorkPulse makes, enforces per-user row isolation like the
RLS policies, applies the schema's key constraints, and can be told to fail. Not for production.

    python3 tools/fake_supabase.py --port 54321 --user me@example.com:password123 --jobs jobs.json
    debug build:  SUPABASE_URL=http://10.0.2.2:54321 SUPABASE_PUBLISHABLE_KEY=test ./gradlew assembleDebug

Test controls:  GET /__state   POST /__fail?n=3   POST /__offline?on=1
"""
import argparse, json, threading, time, uuid
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qsl, urlsplit

LOCK = threading.Lock()
DB = {t: {} for t in ["devices", "app_usage", "app_events", "daily_activity_reports", "sync_history",
                      "jobs", "saved_jobs", "job_applications"]}
USERS, TOKENS, REFRESH = {}, {}, {}
CTRL = {"fail": 0, "offline": False, "requests": 0, "upserts": {}}
PUBLISHABLE = "test"


def now():
    return datetime.now(timezone.utc).isoformat()


class H(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def send(self, code, body=None):
        raw = b"" if body is None else json.dumps(body).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def body(self):
        n = int(self.headers.get("Content-Length") or 0)
        return json.loads(self.rfile.read(n) or b"null") if n else None

    def user(self):
        tok = (self.headers.get("Authorization") or "").removeprefix("Bearer ")
        u = TOKENS.get(tok)
        return u if u and u["exp"] > time.time() else None

    def handle_any(self, method):
        url = urlsplit(self.path)
        q = dict(parse_qsl(url.query))
        if url.path.startswith("/__"):
            return self.control(url.path, q)
        # Demo-only, human/updater facing (no apikey): the backend log viewer and the update channel.
        if method == "GET" and url.path in ("/", "/admin", "/viewer"):
            return self.dashboard()
        if method == "GET" and url.path == "/update.json":
            return self.update_manifest()
        if method == "GET" and url.path.startswith("/download/"):
            return self.serve_apk()
        if CTRL["offline"]:
            self.close_connection = True
            return
        if self.headers.get("apikey") != PUBLISHABLE:
            return self.send(401, {"message": "Invalid API key"})
        with LOCK:
            CTRL["requests"] += 1
            if url.path.startswith("/rest/") and CTRL["fail"] > 0:
                CTRL["fail"] -= 1
                return self.send(503, {"message": "simulated outage"})
        if url.path.startswith("/auth/v1/"):
            return self.auth(url.path[9:], q)
        if url.path.startswith("/rest/v1/"):
            u = self.user()
            # Shared jobs are world-readable (the anon RLS policy), so GET /jobs needs no account.
            public_jobs = method == "GET" and url.path[9:].split("?")[0] == "jobs"
            if not u and not public_jobs:
                return self.send(401, {"message": "JWT expired or missing"})
            return self.rest(method, url.path[9:], q, u["id"] if u else None)
        self.send(404)

    def control(self, path, q):
        with LOCK:
            if path == "/__state":
                return self.send(200, {"counts": {t: len(r) for t, r in DB.items()}, "requests": CTRL["requests"],
                                       "upserts": CTRL["upserts"], "app_usage": list(DB["app_usage"].values()),
                                       "app_events": list(DB["app_events"].values()),
                                       "tracker": [list(DB["saved_jobs"].values()), list(DB["job_applications"].values())]})
            if path == "/__fail":
                CTRL["fail"] = int(q.get("n", 1)); return self.send(200, CTRL)
            if path == "/__seed_tracker":
                # body: [{"title": "...", "status": "applied"|null, "bookmarked": true, "notes": "...", "applied_on": "YYYY-MM-DD"}]
                u = USERS[q["email"]]
                n = int(self.headers.get("Content-Length") or 0)
                for item in json.loads(self.rfile.read(n)):
                    job = next(r for r in DB["jobs"].values() if r["title"] == item["title"])
                    if item.get("bookmarked"):
                        DB["saved_jobs"][(u["id"], job["id"])] = {"user_id": u["id"], "job_id": job["id"], "saved_at": now()}
                    if item.get("status"):
                        DB["job_applications"][(u["id"], job["id"])] = {"id": str(uuid.uuid4()), "user_id": u["id"], "job_id": job["id"],
                            "status": item["status"], "notes": item.get("notes"), "applied_on": item.get("applied_on"), "updated_at": now()}
                return self.send(200, {"saved": len(DB["saved_jobs"]), "applications": len(DB["job_applications"])})
            if path == "/__offline":
                CTRL["offline"] = q.get("on") == "1"; return self.send(200, {"offline": CTRL["offline"]})
        self.send(404)

    def auth(self, path, q):
        b = self.body() or {}
        if path == "token" and q.get("grant_type") == "password":
            u = USERS.get(b.get("email"))
            if not u or u["password"] != b.get("password"):
                return self.send(400, {"error": "invalid_grant", "error_description": "Invalid login credentials"})
            return self.send(200, self.issue(u))
        if path == "token" and q.get("grant_type") == "refresh_token":
            u = REFRESH.pop(b.get("refresh_token"), None)
            return self.send(200, self.issue(u)) if u else self.send(400, {"error": "invalid_grant"})
        if path == "signup":
            return self.send(422, {"msg": "Signups not allowed for this instance"})
        if path == "logout":
            return self.send(204)
        self.send(404)

    def issue(self, u):
        tok, ref = "tok-" + uuid.uuid4().hex, "ref-" + uuid.uuid4().hex
        TOKENS[tok] = {"id": u["id"], "exp": time.time() + 3600}
        REFRESH[ref] = u
        return {"access_token": tok, "refresh_token": ref, "expires_in": 3600, "user": {"id": u["id"], "email": u["email"]}}

    def rest(self, method, path, q, uid):
        if path.startswith("rpc/"):
            if path == "rpc/delete_my_activity_data":
                with LOCK:
                    for t in ["app_usage", "app_events", "daily_activity_reports", "sync_history"]:
                        DB[t] = {k: r for k, r in DB[t].items() if r.get("user_id") != uid}
                return self.send(204)
            return self.send(404)
        table = path
        if table not in DB:
            return self.send(404, {"message": f"relation {table} does not exist"})
        if method == "GET":
            rows = [r for r in DB[table].values() if self.visible(table, r, uid)]
            for k, v in q.items():
                if k in ("select", "order", "limit"):
                    continue
                op, val = v.split(".", 1)
                if op == "is":
                    want = None if val == "null" else val
                    rows = [r for r in rows if r.get(k) == want]
                    continue
                rows = [r for r in rows if (op == "eq" and str(r.get(k)) == val) or (op == "gt" and str(r.get(k) or "") > val)]
            if q.get("order", "").startswith("updated_at"):
                rows.sort(key=lambda r: r.get("updated_at") or "")
            return self.send(200, rows[: int(q.get("limit", 10000))])
        if method == "DELETE":
            with LOCK:
                keep = {}
                for k, r in DB[table].items():
                    match = all(str(r.get(c)) == v.split(".", 1)[1] for c, v in q.items())
                    if match and self.owned(table, r, uid):
                        continue
                    keep[k] = r
                DB[table] = keep
            return self.send(204)
        # POST = insert or upsert
        rows = self.body()
        rows = rows if isinstance(rows, list) else [rows]
        cols = (q.get("on_conflict") or "id").split(",")
        prefer = self.headers.get("Prefer", "")
        with LOCK:
            for r in rows:
                err = self.check(table, r, uid)
                if err:
                    return self.send(*err)
            for r in rows:
                r = dict(r)
                if table in ("jobs",):
                    r.setdefault("id", str(uuid.uuid4())); r["updated_at"] = now(); r.setdefault("first_seen_at", now())
                if table == "sync_history":
                    r["id"] = str(uuid.uuid4())
                key = tuple(str(r.get(c)) for c in cols)
                existing = DB[table].get(key)
                if existing and "ignore-duplicates" in prefer:
                    continue
                if existing and "merge-duplicates" not in prefer:
                    return self.send(409, {"message": "duplicate key value violates unique constraint"})
                DB[table][key] = {**(existing or {}), **r}
                CTRL["upserts"][table] = CTRL["upserts"].get(table, 0) + 1
        return self.send(201)

    @staticmethod
    def visible(table, r, uid):
        if table == "jobs":
            return r.get("owner_id") in (None, uid)
        return r.get("user_id") == uid

    @staticmethod
    def owned(table, r, uid):
        return r.get("owner_id" if table == "jobs" else "user_id") == uid

    def check(self, table, r, uid):
        """The RLS 'with check' clauses and a few schema constraints."""
        if table == "jobs":
            if r.get("owner_id") != uid:
                return 403, {"message": "new row violates row-level security policy for table \"jobs\""}
        elif r.get("user_id") != uid:
            return 403, {"message": f"new row violates row-level security policy for table \"{table}\""}
        if table in ("app_usage", "app_events", "daily_activity_reports"):
            dev = DB["devices"].get((str(r.get("device_id")),))
            if not dev or dev["user_id"] != uid:
                return 403, {"message": "device does not belong to user"}
        if table == "app_usage" and not (0 <= int(r.get("foreground_ms", 0)) <= 86_400_000):
            return 400, {"message": "violates check constraint app_usage_foreground_ms_check"}
        if table == "app_events" and r.get("event_type") not in ("installed", "updated", "uninstalled"):
            return 400, {"message": "violates check constraint app_events_event_type_check"}
        return None

    # ---- demo backend viewer -------------------------------------------------
    def send_html(self, html):
        raw = html.encode()
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def dashboard(self):
        import html as _h
        with LOCK:
            emails = {u["id"]: e for e, u in USERS.items()}
            dev_names = {k[0]: r.get("name") for k, r in DB["devices"].items()}
            usage = sorted(DB["app_usage"].values(), key=lambda r: (r.get("usage_date", ""), r.get("foreground_ms") or 0), reverse=True)
            events = sorted(DB["app_events"].values(), key=lambda r: r.get("occurred_at") or "", reverse=True)
            reports = sorted(DB["daily_activity_reports"].values(), key=lambda r: r.get("report_date", ""), reverse=True)
            devices = list(DB["devices"].values())
            counts = {t: len(r) for t, r in DB.items()}

        def esc(v):
            return _h.escape("" if v is None else str(v))

        def ms(v):
            v = int(v or 0)
            return f"{v // 3600000}h {v % 3600000 // 60000}m" if v >= 3600000 else f"{v // 60000}m {v % 60000 // 1000}s"

        def table(headers, rows):
            if not rows:
                return "<p class=empty>No rows yet.</p>"
            head = "".join(f"<th>{h}</th>" for h in headers)
            body = "".join("<tr>" + "".join(f"<td>{c}</td>" for c in r) + "</tr>" for r in rows)
            return f"<table><thead><tr>{head}</tr></thead><tbody>{body}</tbody></table>"

        usage_rows = [[esc(r.get("usage_date")), esc(emails.get(r.get("user_id"), "?")), esc(dev_names.get(str(r.get("device_id")), r.get("device_id"))),
                       esc(r.get("app_name")), esc(r.get("package_name")), ms(r.get("foreground_ms")), esc(r.get("sessions"))]
                      for r in usage[:300]]
        event_rows = [[esc((r.get("occurred_at") or "")[:19].replace("T", " ")), esc(emails.get(r.get("user_id"), "?")),
                       esc(r.get("app_name") or r.get("package_name")), f"<span class='tag {esc(r.get('event_type'))}'>{esc(r.get('event_type'))}</span>",
                       esc(r.get("version_name"))] for r in events[:300]]
        report_rows = [[esc(r.get("report_date")), esc(emails.get(r.get("user_id"), "?")), ms(r.get("total_foreground_ms")),
                        esc(r.get("app_count")), esc(r.get("sessions")), esc(r.get("installs")), esc(r.get("updates")), esc(r.get("uninstalls"))]
                       for r in reports[:120]]
        device_rows = [[esc(r.get("name")), esc(emails.get(r.get("user_id"), "?")), esc(r.get("model")), esc(r.get("os_version")),
                        esc(r.get("app_version")), esc((r.get("last_seen_at") or "")[:19].replace("T", " "))] for r in devices]

        pills = " ".join(f"<span class=pill><b>{counts[t]}</b> {t.replace('_',' ')}</span>"
                         for t in ("devices", "app_usage", "app_events", "daily_activity_reports", "jobs", "saved_jobs", "job_applications"))
        html = f"""<!doctype html><html><head><meta charset=utf-8><meta http-equiv=refresh content=5>
<title>WorkPulse backend (local demo)</title><style>
:root{{color-scheme:dark}}
body{{margin:0;background:#0b1220;color:#e6edf6;font:14px/1.5 -apple-system,Segoe UI,Roboto,sans-serif}}
header{{padding:20px 28px;background:#111b2e;border-bottom:1px solid #22304d}}
h1{{margin:0;font-size:20px}} h1 small{{color:#7f8ea8;font-weight:400;font-size:13px}}
.sub{{color:#7f8ea8;margin-top:4px}}
.pills{{margin-top:14px;display:flex;flex-wrap:wrap;gap:8px}}
.pill{{background:#0b1220;border:1px solid #22304d;border-radius:999px;padding:4px 12px;color:#9fb0cc}}
.pill b{{color:#4fd1a6}}
main{{padding:20px 28px;max-width:1200px}}
section{{margin-bottom:28px}} h2{{font-size:15px;color:#9fb0cc;border-bottom:1px solid #22304d;padding-bottom:6px}}
table{{width:100%;border-collapse:collapse;font-size:13px}}
th{{text-align:left;color:#7f8ea8;font-weight:600;padding:6px 10px;border-bottom:1px solid #22304d}}
td{{padding:6px 10px;border-bottom:1px solid #16213a}}
tr:hover td{{background:#111b2e}}
.empty{{color:#7f8ea8;font-style:italic}}
.tag{{border-radius:6px;padding:1px 8px;font-size:12px}}
.tag.installed{{background:#113c2b;color:#4fd1a6}} .tag.updated{{background:#143050;color:#7fb4ff}} .tag.uninstalled{{background:#3c1c1c;color:#ff9a9a}}
</style></head><body>
<header><h1>WorkPulse backend <small>— local demo stand-in (not Supabase)</small></h1>
<div class=sub>Auto-refreshes every 5s · {esc(now()[:19].replace('T',' '))} · {CTRL['requests']} API calls served</div>
<div class=pills>{pills}</div></header>
<main>
<section><h2>Devices</h2>{table(["Device","Account","Model","Android","App version","Last seen"], device_rows)}</section>
<section><h2>App usage (per app, per day)</h2>{table(["Date","Account","Device","App","Package","Foreground","Sessions"], usage_rows)}</section>
<section><h2>App events (installs · updates · uninstalls)</h2>{table(["When","Account","App","Event","Version"], event_rows)}</section>
<section><h2>Daily activity reports</h2>{table(["Date","Account","Total time","Apps","Sessions","Installs","Updates","Uninstalls"], report_rows)}</section>
</main></body></html>"""
        self.send_html(html)

    def update_manifest(self):
        if not CTRL.get("update"):
            return self.send(404, {"message": "no demo update configured"})
        return self.send(200, CTRL["update"]["manifest"])

    def serve_apk(self):
        upd = CTRL.get("update")
        if not upd:
            return self.send(404, {"message": "no demo update configured"})
        data = upd["apk_bytes"]
        self.send_response(200)
        self.send_header("Content-Type", "application/vnd.android.package-archive")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self): self.handle_any("GET")
    def do_POST(self): self.handle_any("POST")
    def do_DELETE(self): self.handle_any("DELETE")
    def do_PATCH(self): self.handle_any("PATCH")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=54321)
    ap.add_argument("--user", action="append", default=[], help="email:password (repeatable)")
    ap.add_argument("--jobs", help="a workpulse.jobfeed/1 file to serve as shared jobs")
    ap.add_argument("--update-apk", help="APK file to offer through /update.json (demo update push)")
    ap.add_argument("--update-version-code", type=int, default=0)
    ap.add_argument("--update-version-name", default="")
    ap.add_argument("--update-notes", default="Demo update pushed from the local backend.")
    a = ap.parse_args()
    for spec in a.user:
        email, pw = spec.split(":", 1)
        USERS[email] = {"id": str(uuid.uuid4()), "email": email, "password": pw}
    if a.jobs:
        import sys, os
        sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "collector"))
        from workpulse_collector.feed import parse_feed
        from pathlib import Path
        for j in parse_feed(Path(a.jobs)).jobs:
            row = {k: v for k, v in j.__dict__.items()}
            row.update(id=str(uuid.uuid4()), dedupe_key=j.key, owner_id=None, status="active",
                       first_seen_at=now(), updated_at=now())
            DB["jobs"][(row["dedupe_key"],)] = row
    if a.update_apk:
        import hashlib
        from pathlib import Path
        data = Path(a.update_apk).read_bytes()
        CTRL["update"] = {
            "apk_bytes": data,
            "manifest": {"versionCode": a.update_version_code, "versionName": a.update_version_name,
                         "apk": "download/app.apk", "sha256": hashlib.sha256(data).hexdigest(), "notes": a.update_notes},
        }
        print(f"demo update: v{a.update_version_name} ({a.update_version_code}), {len(data)} bytes", flush=True)
    print(f"fake Supabase on :{a.port} | users {list(USERS)} | {len(DB['jobs'])} shared jobs | viewer http://localhost:{a.port}/", flush=True)
    ThreadingHTTPServer(("0.0.0.0", a.port), H).serve_forever()


if __name__ == "__main__":
    main()
