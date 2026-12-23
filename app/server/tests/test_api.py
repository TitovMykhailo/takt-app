"""The API end to end in one process: accounts, isolation, sync with versions, AI limits, admin, erasure."""
import json
import os
import tempfile
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from takt_server.config import Limits, Settings
from takt_server.main import create_app


@pytest.fixture()
def env(tmp_path: Path):
    ai = tmp_path / "ai.json"
    s = Settings(data_dir=tmp_path, secret=b"x" * 32, admin_token="admin-test-token-0123456789abcdef0123", ai_config=ai,
                 backup_dir=tmp_path / "backups", limits=Limits(ai_per_minute=3, ai_per_day_user=5, ai_per_day_device=4))
    with TestClient(create_app(s)) as c:
        yield c, ai


def device(c, name="iPhone"):
    r = c.post("/api/v1/auth/device", json={"name": name, "platform": "ios"})
    assert r.status_code == 200, r.text
    return r.json()


def h(t):
    return {"Authorization": "Bearer " + t["access_token"]}


def test_health_and_config(env):
    c, _ = env
    assert c.get("/health").json()["ok"]
    assert c.get("/ready").json()["ok"]
    cfg = c.get("/api/v1/config").json()
    assert cfg["ai"]["available"] is False and cfg["sync"]["available"]


def test_auth_required_and_refresh_rotation(env):
    c, _ = env
    assert c.get("/api/v1/files").status_code == 401
    assert c.get("/api/v1/files", headers={"Authorization": "Bearer t1.bad.token"}).status_code == 401
    t = device(c)
    assert c.get("/api/v1/files", headers=h(t)).status_code == 200
    t2 = c.post("/api/v1/auth/refresh", json={"refresh_token": t["refresh_token"]}).json()
    assert t2["device_id"] == t["device_id"] and t2["refresh_token"] != t["refresh_token"]
    # The same token again at once: the first answer was lost (network, cancelled request). Not a lockout.
    t3 = c.post("/api/v1/auth/refresh", json={"refresh_token": t["refresh_token"]})
    assert t3.status_code == 200 and c.get("/api/v1/files", headers=h(t3.json())).status_code == 200
    # Long after (past the grace window) the old token again means it was copied: the device is signed out.
    import takt_server.auth as A
    real = A.time.time
    A.time.time = lambda: real() + A.REFRESH_GRACE_S + 5
    try:
        assert c.post("/api/v1/auth/refresh", json={"refresh_token": t["refresh_token"]}).status_code == 401
    finally:
        A.time.time = real
    assert c.get("/api/v1/files", headers=h(t2)).status_code == 401


def test_two_devices_one_account_by_password_and_by_code(env):
    c, _ = env
    a = device(c, "iPhone")
    assert c.post("/api/v1/auth/register", json={"email": "Me@Example.com", "password": "correct horse"}, headers=h(a)).status_code == 200
    assert c.post("/api/v1/auth/login", json={"email": "me@example.com", "password": "wrong pass!", "name": "Mac"}).status_code == 401
    b = c.post("/api/v1/auth/login", json={"email": "me@example.com", "password": "correct horse", "name": "Mac", "platform": "macos"}).json()
    assert b["user_id"] == a["user_id"] and b["device_id"] != a["device_id"]
    code = c.post("/api/v1/auth/pair/start", headers=h(a)).json()["code"]
    w = c.post("/api/v1/auth/pair/finish", json={"code": code, "name": "Windows", "platform": "windows"}).json()
    assert w["user_id"] == a["user_id"]
    assert c.post("/api/v1/auth/pair/finish", json={"code": code, "name": "x"}).status_code == 401  # one use
    names = [d["name"] for d in c.get("/api/v1/devices", headers=h(a)).json()["devices"]]
    assert names == ["iPhone", "Mac", "Windows"]


def test_sync_versions_conflicts_and_wait(env):
    c, _ = env
    a = device(c, "iPhone")
    code = c.post("/api/v1/auth/pair/start", headers=h(a)).json()["code"]
    b = c.post("/api/v1/auth/pair/finish", json={"code": code, "name": "Mac"}).json()
    assert c.put("/api/v1/files/calendar.json", content=b"{}", headers=h(a)).status_code == 428
    r = c.put("/api/v1/files/calendar.json", content=b'{"v":1}', headers=h(a) | {"If-Match": "0"})
    v1 = r.json()["version"]
    # B sees A's file and its version.
    lst = c.get("/api/v1/files", headers=h(b)).json()
    assert lst["files"][0]["name"] == "calendar.json" and lst["files"][0]["version"] == v1
    got = c.get("/api/v1/files/calendar.json", headers=h(b))
    assert got.content == b'{"v":1}' and got.headers["etag"] == f'"{v1}"'
    # A writes again; B's write over the old version is refused, not lost silently.
    v2 = c.put("/api/v1/files/calendar.json", content=b'{"v":2}', headers=h(a) | {"If-Match": str(v1)}).json()["version"]
    stale = c.put("/api/v1/files/calendar.json", content=b'{"v":"b"}', headers=h(b) | {"If-Match": str(v1)})
    assert stale.status_code == 412 and stale.json()["version"] == v2
    # Creating what exists is a conflict too (no duplicates).
    assert c.put("/api/v1/files/calendar.json", content=b"x", headers=h(b) | {"If-Match": "0"}).status_code == 412
    w = c.get("/api/v1/files/wait", params={"cursor": 0}, headers=h(b)).json()
    assert w["changed"] and w["cursor"] == v2
    assert c.delete("/api/v1/files/calendar.json", headers=h(b)).status_code == 200
    assert c.get("/api/v1/files/calendar.json", headers=h(a)).status_code == 404
    assert c.get("/api/v1/files", headers=h(a)).json()["cursor"] > v2


def test_users_cannot_see_each_other(env):
    c, _ = env
    a, x = device(c, "A"), device(c, "X")
    c.put("/api/v1/files/calendar.json", content=b"secret of A", headers=h(a) | {"If-Match": "0"})
    assert c.get("/api/v1/files", headers=h(x)).json()["files"] == []
    assert c.get("/api/v1/files/calendar.json", headers=h(x)).status_code == 404
    # X writing the same name makes X's own file, A's stays.
    c.put("/api/v1/files/calendar.json", content=b"X", headers=h(x) | {"If-Match": "0"})
    assert c.get("/api/v1/files/calendar.json", headers=h(a)).content == b"secret of A"
    assert c.delete(f"/api/v1/devices/{a['device_id']}", headers=h(x)).status_code == 404
    # ... and A's device keeps working, its refresh token too (found by the live check on Azure).
    assert c.post("/api/v1/auth/refresh", json={"refresh_token": a["refresh_token"]}).status_code == 200
    assert c.get("/api/v1/files/..%2Fetc", headers=h(a)).status_code in (400, 404)


def test_ai_off_then_mock_with_limits(env):
    c, ai = env
    t = device(c)
    msg = {"messages": [{"role": "system", "content": "s"}, {"role": "user", "content": "завтра в 10 к врачу"}], "response_format": {"type": "json_object"}}
    assert c.post("/api/v1/ai/chat", json=msg, headers=h(t)).status_code == 503
    ai.write_text(json.dumps({"provider": "mock", "mock_latency_ms": 1}))
    os.utime(ai, (1, 1))
    assert c.get("/api/v1/config").json()["ai"] == {"available": True, "real": False, "label": "ИИ Такта"}
    r = c.post("/api/v1/ai/chat", json=msg, headers=h(t))
    assert r.status_code == 200
    assert json.loads(r.json()["choices"][0]["message"]["content"])["action"] == "none"
    codes = [c.post("/api/v1/ai/chat", json=msg, headers=h(t)).status_code for _ in range(4)]
    assert codes[:2] == [200, 200] and codes[2] == 429  # 3 a minute
    assert c.get("/api/v1/usage", headers=h(t)).json()["ai"]["today"] == 3
    big = {"messages": [{"role": "user", "content": "x" * 16001}]}
    assert c.post("/api/v1/ai/chat", json=big, headers=h(t)).status_code == 422


def test_admin_hidden_and_erasure(env):
    c, _ = env
    assert c.get("/admin/metrics").status_code == 404
    assert c.get("/admin/metrics", headers={"Authorization": "Bearer nope"}).status_code == 404
    t = device(c)
    c.put("/api/v1/files/calendar.json", content=b'{"events":[]}', headers=h(t) | {"If-Match": "0"})
    m = c.get("/admin/metrics", headers={"Authorization": "Bearer admin-test-token-0123456789abcdef0123"}).json()
    assert m["users"]["total"] == 1 and m["requests"]["total"] > 0
    ex = c.get("/api/v1/account/export", headers=h(t)).json()
    assert ex["files"][0]["body"] == '{"events":[]}'
    assert c.delete("/api/v1/account", headers=h(t)).status_code == 200
    assert c.get("/api/v1/files", headers=h(t)).status_code == 401
    assert c.get("/admin/metrics", headers={"Authorization": "Bearer admin-test-token-0123456789abcdef0123"}).json()["users"]["total"] == 0


def test_brute_force_is_slowed(env):
    c, _ = env
    codes = [c.post("/api/v1/auth/login", json={"email": "a@b.cd", "password": "12345678", "name": "x"}).status_code for _ in range(12)]
    assert 429 in codes
    # The administrator's load test is not one attacker; every account check still applies.
    t = c.post("/api/v1/auth/device", json={"name": "load"}, headers={"X-Admin-Token": "admin-test-token-0123456789abcdef0123"})
    assert t.status_code == 200
    assert c.get("/admin/metrics", headers={"X-Admin-Token": "admin-test-token-0123456789abcdef0123"}).status_code == 200
    assert c.get("/api/v1/files", headers={"X-Admin-Token": "admin-test-token-0123456789abcdef0123"}).status_code == 401
    # The model is switched by the administrator, without an app update; the key never passes through here.
    adm = {"X-Admin-Token": "admin-test-token-0123456789abcdef0123"}
    assert c.put("/admin/ai", json={"provider": "mock", "mock_latency_ms": 1}, headers=adm).json()["available"]
    assert c.get("/api/v1/config").json()["ai"]["available"]
    assert c.put("/admin/ai", json={"provider": "mock", "key_env": "PATH"}, headers=adm).status_code == 422
    assert c.put("/admin/ai", json={"provider": "none"}).status_code == 404


def test_admin_token_rotation_and_backup_download(env):
    import hashlib
    c, _ = env
    old = {"X-Admin-Token": "admin-test-token-0123456789abcdef0123"}
    new_token = "n" * 48
    # A token too short or a wrong hash is refused; the admin part never shows itself to others.
    assert c.put("/admin/token", json={"sha256": "zz"}, headers=old).status_code == 422
    assert c.put("/admin/token", json={"sha256": "0" * 64}).status_code == 404
    assert c.put("/admin/token", json={"sha256": hashlib.sha256(new_token.encode()).hexdigest()}, headers=old).json()["ok"]
    # The old token, the one in the environment file, no longer works; the new one does.
    assert c.get("/admin/metrics", headers=old).status_code == 404
    assert c.get("/admin/metrics", headers={"X-Admin-Token": new_token}).status_code == 200
    assert c.get("/admin/metrics", headers={"Authorization": "Bearer " + new_token}).status_code == 200
    # Only the hash is on disk.
    assert new_token not in (c.app.state.settings.data_dir / "admin.json").read_text()
    # The newest encrypted backup can be taken off the machine, with its checksum.
    bdir = c.app.state.settings.backup_dir
    assert c.get("/admin/backup/latest", headers={"X-Admin-Token": new_token}).status_code == 404
    bdir.mkdir(parents=True, exist_ok=True)
    (bdir / "takt-20260101T000000Z.db.gz.enc").write_bytes(b"old")
    (bdir / "takt-20260102T000000Z.db.gz.enc").write_bytes(b"newest")
    r = c.get("/admin/backup/latest", headers={"X-Admin-Token": new_token})
    assert r.content == b"newest" and r.headers["x-sha256"] == hashlib.sha256(b"newest").hexdigest()
    assert c.get("/admin/backup/latest").status_code == 404


def test_only_direct_local_processes_are_trusted():
    from starlette.requests import Request
    from takt_server.main import is_local

    def req(host, headers=()):
        return Request({"type": "http", "client": (host, 1234), "headers": [(k.encode(), v.encode()) for k, v in headers]})

    assert is_local(req("127.0.0.1"))
    assert is_local(req("::1"))
    # Everything that came through Caddy carries X-Forwarded-For: a person on the internet is never "local".
    assert not is_local(req("127.0.0.1", [("x-forwarded-for", "203.0.113.5")]))
    assert not is_local(req("127.0.0.1", [("x-forwarded-proto", "https")]))
    assert not is_local(req("203.0.113.5"))
    assert not is_local(req("testclient"))


def test_admin_sees_accounts_without_content_and_can_erase(env):
    c, _ = env
    adm = {"X-Admin-Token": "admin-test-token-0123456789abcdef0123"}
    a = device(c, "check iPhone")
    c.put("/api/v1/files/calendar.json", content=b'{"secret":"diary"}', headers=h(a) | {"If-Match": "0"})
    users = c.get("/admin/users", headers=adm).json()["users"]
    assert len(users) == 1 and users[0]["devices"][0]["name"] == "check iPhone" and users[0]["files"] == 1
    assert "diary" not in c.get("/admin/users", headers=adm).text
    assert c.get("/admin/users").status_code == 404
    assert c.delete(f"/admin/users/{users[0]['id']}", headers=adm).json()["ok"]
    assert c.get("/api/v1/files", headers=h(a)).status_code == 401
    assert c.delete(f"/admin/users/{users[0]['id']}", headers=adm).status_code == 404


def test_erasing_an_account_does_not_reset_the_project_spend(tmp_path: Path):
    """Create, spend, delete, repeat must not get around the project's daily cap; and nothing personal stays."""
    ai = tmp_path / "ai.json"
    ai.write_text(json.dumps({"provider": "mock", "mock_latency_ms": 1, "price_out": 50000}))  # 20 tokens out ≈ $1
    s = Settings(data_dir=tmp_path, secret=b"x" * 32, admin_token="admin-test-token-0123456789abcdef0123", ai_config=ai,
                 backup_dir=tmp_path / "backups", limits=Limits(ai_spend_per_day=0.5))
    msg = {"messages": [{"role": "user", "content": "через месяц бассейн"}]}
    adm = {"X-Admin-Token": "admin-test-token-0123456789abcdef0123"}
    with TestClient(create_app(s)) as c:
        t = device(c)
        assert c.post("/api/v1/ai/chat", json=msg, headers=h(t)).status_code == 200
        assert c.post("/api/v1/ai/chat", json=msg, headers=h(t)).status_code == 429  # over the cap
        assert c.delete("/api/v1/account", headers=h(t)).json()["ok"]
        t2 = device(c, "again")
        r = c.post("/api/v1/ai/chat", json=msg, headers=h(t2))
        assert r.status_code == 429 and "отдыхает" in r.json()["message"]
        m = c.get("/admin/metrics", headers=adm).json()["ai"]
        assert m["today"]["r"] == 1 and m["spend_today_usd"] >= 0.5
    import sqlite3
    db = sqlite3.connect(tmp_path / "takt.db")
    assert db.execute("SELECT COUNT(*) FROM usage").fetchone()[0] == 0
    cols = [r[1] for r in db.execute("PRAGMA table_info(usage_erased)")]
    assert cols == ["day", "requests", "tokens_in", "tokens_out", "cost"]  # no id of a person or a device
    assert db.execute("SELECT requests FROM usage_erased").fetchone()[0] == 1


def test_guessing_pairing_codes_from_many_addresses_is_capped(env):
    """Per-address limits do not stop a crowd of addresses; wrong codes are capped for the whole server."""
    c, _ = env
    owner = device(c)
    code = c.post("/api/v1/auth/pair/start", headers=h(owner)).json()["code"]
    adm = {"X-Admin-Token": "admin-test-token-0123456789abcdef0123"}  # skips the per-address limit, like many addresses
    wrong = f"{(int(code) + 1) % 10**8:08d}"
    codes = [c.post("/api/v1/auth/pair/finish", json={"code": wrong, "name": "x", "platform": "web"}, headers=adm).status_code for _ in range(25)]
    assert codes[:20] == [401] * 20 and set(codes[20:]) == {429}
    # Even the right code waits now: guessing stops for everyone for a while (documented trade-off).
    assert c.post("/api/v1/auth/pair/finish", json={"code": code, "name": "x", "platform": "web"}, headers=adm).status_code == 429


def test_nearly_full_disk_keeps_calendars_and_refuses_new_files(env, disk):
    c, _ = env
    a, b = device(c, "A"), device(c, "B")
    v = c.put("/api/v1/files/calendar.json", content=b'{"v":1}', headers=h(a) | {"If-Match": "0"}).json()["version"]
    disk["free"] = 900 * 2**20
    assert c.get("/ready").status_code == 200
    assert c.put("/api/v1/files/calendar.json", content=b'{"v":2}', headers=h(a) | {"If-Match": str(v)}).status_code == 200
    assert c.put("/api/v1/files/file-1", content=b"x", headers=h(a) | {"If-Match": "0"}).status_code == 507
    assert c.put("/api/v1/files/calendar.json", content=b"{}", headers=h(b) | {"If-Match": "0"}).status_code == 507
    assert c.get("/api/v1/files/calendar.json", headers=h(a)).content == b'{"v":2}'
    disk["free"] = 400 * 2**20
    assert c.get("/ready").status_code == 503
