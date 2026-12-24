#!/usr/bin/env python3
"""Row Level Security check against a real Supabase project.

Needs two ordinary test users that YOU create in the dashboard (Authentication > Users > Add user),
and the project's publishable key. It never uses the secret key, so it tests exactly what the app can do.

    export SUPABASE_URL=https://<ref>.supabase.co
    export SUPABASE_PUBLISHABLE_KEY=sb_publishable_...
    export RLS_USER_A_EMAIL=... RLS_USER_A_PASSWORD=...
    export RLS_USER_B_EMAIL=... RLS_USER_B_PASSWORD=...
    python3 supabase/tests/rls_test.py

It creates a test device for each user, checks isolation, and deletes what it created.
"""
import json
import os
import sys
import urllib.error
import urllib.request
import uuid

URL = os.environ["SUPABASE_URL"].rstrip("/")
KEY = os.environ["SUPABASE_PUBLISHABLE_KEY"]
results = []


def call(method, path, token=None, body=None, prefer=None):
    h = {"apikey": KEY, "Content-Type": "application/json"}
    if token:
        h["Authorization"] = "Bearer " + token
    if prefer:
        h["Prefer"] = prefer
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(URL + path, data=data, method=method, headers=h)
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            raw = r.read().decode()
            return r.status, (json.loads(raw) if raw else None)
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode()


def check(name, ok, detail=""):
    results.append(ok)
    print(("PASS " if ok else "FAIL ") + name + (f"  ({detail})" if detail and not ok else ""))


def sign_in(prefix):
    st, body = call("POST", "/auth/v1/token?grant_type=password", body={
        "email": os.environ[prefix + "_EMAIL"], "password": os.environ[prefix + "_PASSWORD"]})
    if st != 200:
        sys.exit(f"sign-in failed for {prefix}: {st} {body}")
    return body["access_token"], body["user"]["id"]


st, body = call("POST", "/auth/v1/token?grant_type=password",
                body={"email": "nobody@example.invalid", "password": "wrong-password"})
check("invalid credentials are refused", st == 400, f"{st}")

ta, ua = sign_in("RLS_USER_A")
tb, ub = sign_in("RLS_USER_B")
da, db = str(uuid.uuid4()), str(uuid.uuid4())

st, _ = call("POST", "/rest/v1/devices", ta, {"id": da, "user_id": ua, "name": "rls-test-A"})
check("A registers own device", st in (200, 201), st)
st, _ = call("POST", "/rest/v1/devices", tb, {"id": db, "user_id": ub, "name": "rls-test-B"})
check("B registers own device", st in (200, 201), st)

usage = {"id": str(uuid.uuid4()), "user_id": ua, "device_id": da, "usage_date": "2026-12-24",
         "package_name": "com.example.rlstest", "foreground_ms": 60000, "sessions": 1}
st, _ = call("POST", "/rest/v1/app_usage", ta, usage)
check("A inserts own usage", st in (200, 201), st)

st, rows = call("GET", "/rest/v1/app_usage?select=id&package_name=eq.com.example.rlstest", tb)
check("B cannot read A's usage", st == 200 and rows == [], f"{st} {rows}")

forged = dict(usage, id=str(uuid.uuid4()), user_id=ua, device_id=da)
st, _ = call("POST", "/rest/v1/app_usage", tb, forged)
check("B cannot write rows as A", st in (401, 403), st)

forged2 = dict(usage, id=str(uuid.uuid4()), user_id=ub, device_id=da)
st, _ = call("POST", "/rest/v1/app_usage", tb, forged2)
check("B cannot attach rows to A's device", st in (401, 403), st)

st, _ = call("PATCH", "/rest/v1/app_usage?id=eq." + usage["id"], tb, {"foreground_ms": 1},
             prefer="return=representation")
st2, rows = call("GET", "/rest/v1/app_usage?select=foreground_ms&id=eq." + usage["id"], ta)
check("B cannot modify A's usage", rows and rows[0]["foreground_ms"] == 60000, f"{rows}")

bad = dict(usage, id=str(uuid.uuid4()), foreground_ms=999999999)
st, _ = call("POST", "/rest/v1/app_usage", ta, bad)
check("server rejects impossible duration (>24h)", st == 400, st)

st, rows = call("GET", "/rest/v1/jobs?select=id&limit=1", None)
check("anonymous key alone cannot read jobs", st in (401, 403) or rows == [], f"{st}")

st, _ = call("POST", "/rest/v1/jobs", ta, {"dedupe_key": "rls-test-shared-0001", "title": "x",
             "company": "y", "apply_url": "https://example.com", "source": "test"})
check("users cannot create shared (collector) jobs", st in (401, 403), st)

mine = {"dedupe_key": "user:" + ua + ":rlstest", "owner_id": ua, "title": "Manual import",
        "company": "Example", "apply_url": "https://example.com/job", "source": "manual"}
st, created = call("POST", "/rest/v1/jobs", ta, mine, prefer="return=representation")
check("A imports a private job", st == 201, st)
st, rows = call("GET", "/rest/v1/jobs?select=id&dedupe_key=eq." + mine["dedupe_key"], tb)
check("B cannot see A's private job", rows == [], f"{rows}")

# cleanup
call("DELETE", "/rest/v1/jobs?dedupe_key=eq." + mine["dedupe_key"], ta)
call("POST", "/rest/v1/rpc/delete_my_activity_data", ta, {"p_device_id": da})
st, rows = call("GET", "/rest/v1/app_usage?select=id&device_id=eq." + da, ta)
check("delete_my_activity_data removes uploaded usage", rows == [], f"{rows}")
call("DELETE", "/rest/v1/devices?id=eq." + da, ta)
call("DELETE", "/rest/v1/devices?id=eq." + db, tb)

print(f"\n{sum(results)}/{len(results)} checks passed")
sys.exit(0 if all(results) else 1)
