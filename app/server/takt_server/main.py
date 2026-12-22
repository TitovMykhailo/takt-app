"""HTTP API of the Takt server. See app/API.md."""
from __future__ import annotations

import asyncio
import hashlib
import hmac
import ipaddress
import json
import os
import re
import time
from collections import defaultdict
from contextlib import asynccontextmanager

import httpx
from fastapi import Depends, FastAPI, Header, HTTPException, Query, Request, Response
from fastapi.responses import FileResponse, JSONResponse
from pydantic import BaseModel, Field

from . import __version__
from .ai import Gateway, LimitHit, ProviderError, Usage, extract_json, forget_usage, month, today
from .auth import Auth
from .config import AiConfigFile, Settings, load
from .db import Db
from .metrics import Metrics, system

NAME_RX = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,99}$")
EMAIL_RX = re.compile(r"^[^@\s]{1,64}@[^@\s]{1,190}\.[^@\s]{2,}$")
MAX_BODY = 6 * 1024 * 1024


class DeviceIn(BaseModel):
    name: str = Field("Устройство", max_length=60)
    platform: str = Field("unknown", max_length=20)


class LoginIn(DeviceIn):
    email: str = Field(max_length=254)
    password: str = Field(min_length=8, max_length=200)


class RegisterIn(BaseModel):
    email: str = Field(max_length=254)
    password: str = Field(min_length=8, max_length=200)


class RefreshIn(BaseModel):
    refresh_token: str = Field(max_length=200)


class PairIn(DeviceIn):
    code: str = Field(min_length=8, max_length=8)


class ChatMessage(BaseModel):
    role: str = Field(pattern="^(system|user)$")
    content: str = Field(max_length=16_000)


class ChatIn(BaseModel):
    messages: list[ChatMessage] = Field(min_length=1, max_length=4)
    max_tokens: int = Field(800, ge=1, le=4000)
    response_format: dict | None = None
    model: str | None = None  # ignored: the server chooses


class RateLimiter:
    """Token bucket per address, before anything else runs."""

    def __init__(self, rate: float, burst: int):
        self.rate, self.burst = rate, burst
        self.buckets: dict[str, list[float]] = defaultdict(lambda: [float(burst), time.monotonic()])

    def available(self, key: str) -> float:
        b = self.buckets[key]
        now = time.monotonic()
        b[0] = min(self.burst, b[0] + (now - b[1]) * self.rate)
        b[1] = now
        return b[0]

    def allow(self, key: str, cost: float = 1.0) -> bool:
        b = self.buckets[key]
        now = time.monotonic()
        b[0] = min(self.burst, b[0] + (now - b[1]) * self.rate)
        b[1] = now
        if b[0] < cost:
            return False
        b[0] -= cost
        if len(self.buckets) > 50_000:
            # Drop the quietest half (full buckets: addresses that were idle), never the ones being limited now.
            for k in sorted(self.buckets, key=lambda k: -self.buckets[k][0])[:25_000]:
                del self.buckets[k]
        return True


def client_ip(request: Request) -> str:
    peer = request.client.host if request.client else "?"
    # Behind Caddy on the same machine: the real address is in X-Forwarded-For, which only the local proxy may set.
    try:
        if ipaddress.ip_address(peer).is_loopback:
            fwd = request.headers.get("x-forwarded-for", "")
            if fwd:
                return fwd.split(",")[-1].strip()
    except ValueError:
        pass
    return peer


def is_local(request: Request) -> bool:
    """A process on the server itself, talking to the app directly and not through Caddy (which always adds
    X-Forwarded-For): the administrator's own tests on the machine. Nobody from outside can look like this."""
    peer = request.client.host if request.client else ""
    try:
        loop = ipaddress.ip_address(peer).is_loopback
    except ValueError:
        return False
    return loop and "x-forwarded-for" not in request.headers and "x-forwarded-proto" not in request.headers


def create_app(settings: Settings | None = None) -> FastAPI:
    s = settings or load()
    db = Db(s.db_path)
    auth = Auth(db, s.secret, s.access_ttl, s.refresh_ttl)
    usage = Usage(db, s.limits)
    ai_cfg = AiConfigFile(s.ai_config)
    metrics = Metrics()
    general = RateLimiter(rate=20, burst=60)
    logins = RateLimiter(rate=0.1, burst=10)  # 10 tries, then one per 10 s per address
    # Wrong pairing codes from everywhere together: many addresses must not add up to a guessing machine.
    # 20 a minute server-wide keeps the chance of hitting one live 8-digit code below 1 in 3 000 a day.
    pair_misses = RateLimiter(rate=20 / 60, burst=20)
    signups = RateLimiter(rate=s.limits.signups_per_hour / 3600, burst=max(10, s.limits.signups_per_hour // 4))
    waiters: dict[str, asyncio.Event] = {}
    state: dict = {}

    @asynccontextmanager
    async def lifespan(app: FastAPI):
        state["http"] = httpx.AsyncClient(http2=False, limits=httpx.Limits(max_connections=20))
        state["gw"] = Gateway(state["http"])
        yield
        await state["http"].aclose()
        db.close()

    app = FastAPI(title="Takt", version=__version__, lifespan=lifespan, docs_url=None, redoc_url=None, openapi_url=None)
    app.state.db, app.state.auth, app.state.settings = db, auth, s

    @app.middleware("http")
    async def guard(request: Request, call_next):
        t0 = time.perf_counter()
        ip = client_ip(request)
        # The administrator's own load tests come from one address; with the admin token they skip the per-address
        # limit (every user check still applies). Without it, one address is one client.
        trusted = is_admin(request.headers.get("x-admin-token")) or is_local(request)
        request.state.trusted = trusted
        if not trusted and not general.allow(ip):
            return JSONResponse({"error": "rate_limited", "message": "Слишком много запросов."}, status_code=429, headers={"Retry-After": "5"})
        cl = request.headers.get("content-length")
        if cl and (not cl.isdigit() or int(cl) > MAX_BODY):
            return JSONResponse({"error": "too_large"}, status_code=413)
        try:
            response = await call_next(request)
        except Exception:  # noqa: BLE001 — never a stack trace with data to the client
            response = JSONResponse({"error": "internal"}, status_code=500)
        route = request.scope.get("route")
        metrics.record(getattr(route, "path", "other"), response.status_code, time.perf_counter() - t0)
        response.headers["Cache-Control"] = "no-store"
        response.headers["X-Content-Type-Options"] = "nosniff"
        return response

    admin_file = s.data_dir / "admin.json"

    def admin_hashes() -> list[str]:
        """Once a token was set over HTTPS only its SHA-256 is kept (admin.json) and the one in the environment
        file stops working; before that, the environment's token is the only one."""
        try:
            return [h for h in json.loads(admin_file.read_text()).get("sha256", []) if isinstance(h, str) and len(h) == 64]
        except (OSError, ValueError, AttributeError):
            return [hashlib.sha256(s.admin_token.encode()).hexdigest()] if s.admin_token else []

    def is_admin(token: str | None) -> bool:
        if not token or len(token.strip()) < 32:
            return False
        got = hashlib.sha256(token.strip().encode()).hexdigest()
        return any(hmac.compare_digest(got, h) for h in admin_hashes())

    def user(authorization: str | None = Header(None)) -> tuple[str, str]:
        if not authorization or not authorization.startswith("Bearer "):
            raise HTTPException(401, "Нужен вход.")
        got = auth.check(authorization[7:].strip())
        if not got:
            raise HTTPException(401, "Вход устарел.")
        return got

    def admin(request: Request, authorization: str | None = Header(None), x_admin_token: str | None = Header(None)) -> None:
        if not (is_local(request) or is_admin(x_admin_token) or is_admin((authorization or "").removeprefix("Bearer "))):
            raise HTTPException(404)  # the admin part does not show itself

    # ---------- health ----------

    release = (s.data_dir / "deployed_ref")

    @app.get("/health")
    def health():
        # The release is a public commit of the mirror: saying which one runs helps checking a deploy from outside.
        try:
            ref = release.read_text().strip()[:12]
        except OSError:
            ref = None
        return {"ok": True, "version": __version__, "release": ref}

    @app.get("/ready")
    def ready():
        try:
            db.one("SELECT 1")
            free = system(s.data_dir).get("disk_free_gb", 0)
        except Exception:  # noqa: BLE001
            return JSONResponse({"ok": False, "db": False}, status_code=503)
        ok = free > 0.5
        return JSONResponse({"ok": ok, "db": True, "disk_free_gb": free}, status_code=200 if ok else 503)

    @app.get("/api/v1/config")
    def config():
        c = ai_cfg.get()
        return {
            "api": 1,
            "server_version": __version__,
            "ai": {"available": c.available, "real": c.available and c.provider != "mock", "label": c.label or "ИИ Такта"},
            "sync": {"available": True, "poll_seconds": 60},
            "limits": {"ai_per_day": s.limits.ai_per_day_user, "ai_per_month": s.limits.ai_per_month_user},
        }

    # ---------- accounts ----------

    def login_gate(request: Request):
        if not getattr(request.state, "trusted", False) and not logins.allow(client_ip(request)):
            raise HTTPException(429, "Слишком много попыток. Подожди немного.")

    @app.post("/api/v1/auth/device", dependencies=[Depends(login_gate)])
    def device(request: Request, body: DeviceIn):
        # New accounts from everywhere together: a crowd of addresses must not fill the disk with empty accounts.
        if not getattr(request.state, "trusted", False) and not signups.allow("*"):
            raise HTTPException(429, "Сейчас слишком много новых аккаунтов. Попробуй через несколько минут.")
        return auth.new_device_account(body.name, body.platform)

    @app.post("/api/v1/auth/register")
    def register(body: RegisterIn, who=Depends(user)):
        email = body.email.strip().lower()
        if not EMAIL_RX.match(email):
            raise HTTPException(422, "Проверь адрес почты.")
        if not auth.set_login(who[0], email, body.password):
            raise HTTPException(409, "Эта почта уже занята.")
        return {"ok": True}

    @app.post("/api/v1/auth/login", dependencies=[Depends(login_gate)])
    def login(body: LoginIn):
        got = auth.login(body.email.strip().lower(), body.password, body.name, body.platform)
        if not got:
            raise HTTPException(401, "Почта или пароль не подошли.")
        return got

    @app.post("/api/v1/auth/refresh")
    def refresh(body: RefreshIn):
        got = auth.refresh(body.refresh_token)
        if not got:
            raise HTTPException(401, "Войди заново.")
        return got

    @app.post("/api/v1/auth/pair/start")
    def pair_start(who=Depends(user)):
        return {"code": auth.pair_start(who[0]), "expires_in": 600}

    @app.post("/api/v1/auth/pair/finish", dependencies=[Depends(login_gate)])
    def pair_finish(body: PairIn):
        if pair_misses.available("*") < 1:
            raise HTTPException(429, "Слишком много попыток. Подожди минуту.")
        got = auth.pair_finish(body.code, body.name, body.platform)
        if not got:
            pair_misses.allow("*")
            raise HTTPException(401, "Код не подошёл или устарел.")
        return got

    @app.post("/api/v1/auth/logout")
    def logout(who=Depends(user)):
        auth.revoke(who[0], who[1])
        return {"ok": True}

    @app.get("/api/v1/devices")
    def devices(who=Depends(user)):
        rows = db.q("SELECT id, name, platform, created, last_seen FROM devices WHERE user_id = ? AND revoked = 0 ORDER BY created", (who[0],))
        return {"devices": [dict(r) | {"current": r["id"] == who[1]} for r in rows]}

    @app.delete("/api/v1/devices/{device_id}")
    def device_delete(device_id: str, who=Depends(user)):
        if not auth.revoke(who[0], device_id):
            raise HTTPException(404)
        return {"ok": True}

    # ---------- sync: the calendar document and its files, each with a version ----------

    def touch(uid: str, did: str) -> None:
        now = int(time.time())
        db.run("UPDATE users SET last_seen = ? WHERE id = ? AND last_seen < ?", (now, uid, now - 300))
        db.run("UPDATE devices SET last_seen = ? WHERE id = ? AND last_seen < ?", (now, did, now - 300))

    def notify(uid: str) -> None:
        ev = waiters.pop(uid, None)
        if ev:
            ev.set()

    def cursor(uid: str) -> int:
        r = db.one("SELECT cursor FROM users WHERE id = ?", (uid,))
        return r["cursor"] if r else 0

    @app.get("/api/v1/files")
    def files(who=Depends(user)):
        touch(*who)
        rows = db.q("SELECT name, version, size, updated FROM files WHERE user_id = ? ORDER BY name", (who[0],))
        return {"cursor": cursor(who[0]), "files": [dict(r) for r in rows]}

    @app.get("/api/v1/files/wait")
    async def wait(cursor_: int = Query(0, alias="cursor"), who=Depends(user)):
        """Returns at once when something changed after [cursor_], else within 25 s: the app's «listen for changes»."""
        uid = who[0]
        for _ in range(2):
            now = await asyncio.to_thread(cursor, uid)
            if now != cursor_:
                return {"cursor": now, "changed": True}
            ev = waiters.setdefault(uid, asyncio.Event())
            try:
                await asyncio.wait_for(ev.wait(), timeout=25)
            except asyncio.TimeoutError:
                return {"cursor": now, "changed": False}
        return {"cursor": await asyncio.to_thread(cursor, uid), "changed": True}

    @app.get("/api/v1/files/{name}")
    def file_get(name: str, who=Depends(user)):
        if not NAME_RX.match(name):
            raise HTTPException(400)
        r = db.one("SELECT body, version FROM files WHERE user_id = ? AND name = ?", (who[0], name))
        if not r:
            raise HTTPException(404)
        return Response(bytes(r["body"]), media_type="application/octet-stream", headers={"ETag": f'"{r["version"]}"'})

    def low_disk() -> bool:
        """Under 1 GB free the server stops taking attachments (the calendars keep syncing): a full disk breaks everyone."""
        try:
            st = os.statvfs(s.data_dir)
            return st.f_bavail * st.f_frsize < 1024 ** 3
        except OSError:
            return False

    @app.put("/api/v1/files/{name}")
    async def file_put(name: str, request: Request, who=Depends(user), if_match: str | None = Header(None)):
        """Writes only over the version the device read (If-Match), so two devices never overwrite each other."""
        if not NAME_RX.match(name):
            raise HTTPException(400)
        if if_match is None:
            raise HTTPException(428, "Нужен If-Match.")
        body = await request.body()
        if len(body) > s.limits.file_max_bytes:
            raise HTTPException(413)
        expected = if_match.strip().strip('"')
        if not expected.isdigit():
            raise HTTPException(400)
        uid, did = who

        def write() -> tuple[int, int]:
            with db.tx() as c:
                cur = c.execute("SELECT version FROM files WHERE user_id = ? AND name = ?", (uid, name)).fetchone()
                have = cur["version"] if cur else 0
                if have != int(expected):
                    return 412, have
                if cur is None and low_disk():
                    return 507, have  # nothing new while the disk is nearly full; existing calendars still update
                # Only attachments count against the quota: the calendar itself must always fit, or all sync stops.
                if name.startswith("file-"):
                    tot = c.execute("SELECT COALESCE(SUM(size),0) t, COUNT(*) n FROM files WHERE user_id = ? AND name != ? AND name LIKE 'file-%'", (uid, name)).fetchone()
                    if tot["t"] + len(body) > s.limits.user_max_bytes or tot["n"] >= s.limits.user_max_files or low_disk():
                        return 507, have
                c.execute("UPDATE users SET cursor = cursor + 1 WHERE id = ?", (uid,))
                v = c.execute("SELECT cursor FROM users WHERE id = ?", (uid,)).fetchone()["cursor"]
                c.execute("""INSERT INTO files(user_id, name, version, size, updated, device_id, body) VALUES (?,?,?,?,?,?,?)
                             ON CONFLICT(user_id, name) DO UPDATE SET version = excluded.version, size = excluded.size,
                             updated = excluded.updated, device_id = excluded.device_id, body = excluded.body""",
                          (uid, name, v, len(body), int(time.time()), did, body))
                return 200, v

        code, v = await asyncio.to_thread(write)
        if code == 412:
            return JSONResponse({"error": "conflict", "version": v}, status_code=412, headers={"ETag": f'"{v}"'})
        if code == 507:
            raise HTTPException(507, "Место в облаке закончилось.")
        notify(uid)
        return JSONResponse({"version": v}, headers={"ETag": f'"{v}"'})

    @app.delete("/api/v1/files/{name}")
    def file_delete(name: str, who=Depends(user)):
        if not NAME_RX.match(name):
            raise HTTPException(400)
        with db.tx() as c:
            n = c.execute("DELETE FROM files WHERE user_id = ? AND name = ?", (who[0], name)).rowcount
            if n:
                c.execute("UPDATE users SET cursor = cursor + 1 WHERE id = ?", (who[0],))
        if not n:
            raise HTTPException(404)
        notify(who[0])
        return {"ok": True}

    # ---------- AI ----------

    @app.post("/api/v1/ai/chat")
    async def ai_chat(body: ChatIn, who=Depends(user)):
        cfg = ai_cfg.get()
        if not cfg.available:
            raise HTTPException(503, "ИИ сервера не подключён. Такт разбирает фразы сам.")
        if sum(len(m.content) for m in body.messages) > s.limits.max_prompt_chars:
            raise HTTPException(413, "Слишком длинный запрос.")
        try:
            await asyncio.to_thread(usage.check, *who)
        except LimitHit as e:
            return JSONResponse({"error": e.code, "message": e.message}, status_code=429, headers={"Retry-After": str(e.retry_after)})
        json_mode = (body.response_format or {}).get("type") == "json_object"
        try:
            text, tin, tout = await state["gw"].chat(cfg, [m.model_dump() for m in body.messages], min(body.max_tokens, s.limits.max_output_tokens), json_mode)
        except ProviderError as e:
            return JSONResponse({"error": "provider", "message": e.message}, status_code=e.status)
        cost = (tin * cfg.price_in + tout * cfg.price_out) / 1_000_000
        await asyncio.to_thread(usage.add, who[0], who[1], tin, tout, cost)
        if json_mode:
            j = extract_json(text)
            if j is None:
                return JSONResponse({"error": "format", "message": "Модель ответила не в нужном формате."}, status_code=502)
            text = j
        # The same shape as OpenAI's reply, so the app's existing cloud layer reads it unchanged.
        return {"choices": [{"message": {"role": "assistant", "content": text}}], "usage": {"prompt_tokens": tin, "completion_tokens": tout}}

    @app.get("/api/v1/usage")
    def my_usage(who=Depends(user)):
        t = usage.totals(who[0])
        l = s.limits
        return {"ai": {"today": t["day"], "per_day": l.ai_per_day_user, "month": t["month"], "per_month": l.ai_per_month_user},
                "storage": {"bytes": db.one("SELECT COALESCE(SUM(size),0) b FROM files WHERE user_id = ?", (who[0],))["b"], "max_bytes": l.user_max_bytes}}

    # ---------- personal data (GDPR: access and erasure) ----------

    @app.get("/api/v1/account/export")
    def export(who=Depends(user)):
        uid = who[0]
        u = db.one("SELECT id, email, created, last_seen FROM users WHERE id = ?", (uid,))
        files_ = [{"name": r["name"], "version": r["version"], "updated": r["updated"],
                   "body": bytes(r["body"]).decode("utf-8", "replace") if r["name"].endswith(".json") else None}
                  for r in db.q("SELECT name, version, updated, body FROM files WHERE user_id = ?", (uid,))]
        devs = [dict(r) for r in db.q("SELECT id, name, platform, created, last_seen, revoked FROM devices WHERE user_id = ?", (uid,))]
        use = [dict(r) for r in db.q("SELECT day, device_id, requests, tokens_in, tokens_out FROM usage WHERE user_id = ?", (uid,))]
        return {"user": dict(u) if u else None, "devices": devs, "files": files_, "ai_usage": use}

    @app.delete("/api/v1/account")
    def erase(who=Depends(user)):
        uid = who[0]
        with db.tx() as c:
            c.execute("DELETE FROM users WHERE id = ?", (uid,))
            forget_usage(c, uid)
        return {"ok": True}

    # ---------- admin ----------

    @app.get("/admin/metrics", dependencies=[Depends(admin)])
    def admin_metrics():
        now = int(time.time())
        day, mon = usage.spend()
        ai_today = usage.project(today())
        ai_month = usage.project(month() + "%")
        stamp = s.backup_dir / "last-backup.json"
        try:
            backup = json.loads(stamp.read_text())
        except (OSError, ValueError):
            backup = None
        cfg = ai_cfg.get()
        try:
            deploy = json.loads((s.data_dir / "deploy.json").read_text())
        except (OSError, ValueError):
            deploy = None
        return {
            "version": __version__,
            "deploy": deploy,
            "uptime_s": int(time.time() - metrics.started),
            "system": system(s.data_dir),
            # How many client addresses the per-address limit tracks now (a count, never the addresses).
            "limiter_addresses": len(general.buckets),
            "db_mb": round(s.db_path.stat().st_size / 2**20, 2),
            "users": {
                "total": db.one("SELECT COUNT(*) n FROM users")["n"],
                "active_24h": db.one("SELECT COUNT(*) n FROM users WHERE last_seen > ?", (now - 86400,))["n"],
                "active_30d": db.one("SELECT COUNT(*) n FROM users WHERE last_seen > ?", (now - 30 * 86400,))["n"],
                "devices": db.one("SELECT COUNT(*) n FROM devices WHERE revoked = 0")["n"],
            },
            "requests": {"total": sum(metrics.requests.values()), "errors_5xx": sum(metrics.errors.values()),
                         "by_route": dict(metrics.requests.most_common(20)), **metrics.latency()},
            "ai": {"provider": cfg.provider, "model": cfg.model, "available": cfg.available,
                   "today": dict(ai_today), "month": dict(ai_month),
                   "spend_today_usd": round(day, 4), "spend_month_usd": round(mon, 4),
                   "caps_usd": {"day": s.limits.ai_spend_per_day, "month": s.limits.ai_spend_per_month}},
            "last_backup": backup,
        }

    @app.put("/admin/token", dependencies=[Depends(admin)])
    def admin_token(body: dict):
        """Replaces every admin token by one whose SHA-256 is given: the token itself never reaches the server,
        its logs or this reply."""
        h = str(body.get("sha256", "")).lower()
        if len(h) != 64 or any(ch not in "0123456789abcdef" for ch in h):
            raise HTTPException(422, "sha256 of the new token, 64 hex characters.")
        tmp = admin_file.with_suffix(".tmp")
        tmp.write_text(json.dumps({"sha256": [h], "set": int(time.time())}))
        tmp.chmod(0o600)
        tmp.replace(admin_file)
        return {"ok": True}

    @app.get("/admin/backup/latest", dependencies=[Depends(admin)])
    def admin_backup():
        """The newest encrypted backup, to keep a copy off this machine (it opens only with backup.key, which
        the server never sends)."""
        files = sorted(s.backup_dir.glob("takt-*.db.gz.enc"))
        if not files:
            raise HTTPException(404, "Нет резервных копий.")
        f = files[-1]
        return FileResponse(f, media_type="application/octet-stream", filename=f.name,
                            headers={"X-Sha256": hashlib.sha256(f.read_bytes()).hexdigest()})

    @app.get("/admin/users", dependencies=[Depends(admin)])
    def admin_users():
        """Accounts without their content: when they were made and seen, their devices, how much they store.
        For erasure requests and cleaning up test accounts; tasks are never shown here."""
        out = []
        for u in db.q("SELECT id, created, last_seen, email IS NOT NULL AS has_email FROM users ORDER BY created"):
            devs = db.q("SELECT name, platform, revoked FROM devices WHERE user_id = ?", (u["id"],))
            f = db.one("SELECT COUNT(*) n, COALESCE(SUM(size),0) b FROM files WHERE user_id = ?", (u["id"],))
            out.append({"id": u["id"], "created": u["created"], "last_seen": u["last_seen"], "has_email": bool(u["has_email"]),
                        "devices": [{"name": d["name"], "platform": d["platform"], "active": not d["revoked"]} for d in devs],
                        "files": f["n"], "bytes": f["b"]})
        return {"users": out}

    @app.delete("/admin/users/{user_id}", dependencies=[Depends(admin)])
    def admin_user_delete(user_id: str):
        """Erases an account and everything of it (the same as the person's own «delete account»)."""
        with db.tx() as c:
            n = c.execute("DELETE FROM users WHERE id = ?", (user_id,)).rowcount
            forget_usage(c, user_id)
        if not n:
            raise HTTPException(404)
        return {"ok": True}

    @app.get("/admin/ai", dependencies=[Depends(admin)])
    def admin_ai_get():
        c = ai_cfg.get()
        return {k: getattr(c, k) for k in ("provider", "url", "model", "label", "price_in", "price_out", "timeout_s", "mock_latency_ms")} | {"key_set": bool(c.key), "available": c.available}

    @app.put("/admin/ai", dependencies=[Depends(admin)])
    def admin_ai_put(body: dict):
        """Switches provider or model without an app update. The key itself stays in the server's environment file."""
        allowed = {"provider", "url", "model", "label", "price_in", "price_out", "timeout_s", "mock_latency_ms"}
        if not set(body) <= allowed or body.get("provider", "none") not in ("none", "openai", "azure", "compatible", "mock"):
            raise HTTPException(422, "Неизвестные поля или провайдер.")
        if body.get("url") and not str(body["url"]).startswith("https://"):
            raise HTTPException(422, "Только https://.")
        tmp = s.ai_config.with_suffix(".tmp")
        tmp.write_text(json.dumps(body, ensure_ascii=False, indent=1))
        tmp.replace(s.ai_config)
        return admin_ai_get()

    @app.exception_handler(HTTPException)
    async def http_error(_: Request, e: HTTPException):
        return JSONResponse({"error": str(e.status_code), "message": e.detail if isinstance(e.detail, str) else ""}, status_code=e.status_code)

    return app


app = None


def main() -> None:
    import uvicorn
    import os
    uvicorn.run(create_app(), host=os.environ.get("TAKT_HOST", "127.0.0.1"), port=int(os.environ.get("TAKT_PORT", "8080")),
                proxy_headers=False, server_header=False, access_log=False, workers=1)


if __name__ == "__main__":
    main()
