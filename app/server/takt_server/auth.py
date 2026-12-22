"""Accounts without friction: a device gets an account on first start; email and password, or a pairing code,
join more devices to it. Access tokens are short and signed; refresh tokens are random, stored hashed, used once."""
from __future__ import annotations

import base64
import hashlib
import hmac
import json
import secrets
import time
import uuid

from .db import Db


def _b64(b: bytes) -> str:
    return base64.urlsafe_b64encode(b).rstrip(b"=").decode()


def _unb64(s: str) -> bytes:
    return base64.urlsafe_b64decode(s + "=" * (-len(s) % 4))


def sign_access(secret: bytes, user_id: str, device_id: str, ttl: int, now: int | None = None) -> str:
    payload = {"u": user_id, "d": device_id, "e": (now or int(time.time())) + ttl}
    body = _b64(json.dumps(payload, separators=(",", ":")).encode())
    mac = _b64(hmac.new(secret, body.encode(), hashlib.sha256).digest())
    return f"t1.{body}.{mac}"


def verify_access(secret: bytes, token: str, now: int | None = None) -> tuple[str, str] | None:
    try:
        v, body, mac = token.split(".")
        if v != "t1":
            return None
        want = _b64(hmac.new(secret, body.encode(), hashlib.sha256).digest())
        if not hmac.compare_digest(want, mac):
            return None
        p = json.loads(_unb64(body))
        if p["e"] < (now or int(time.time())):
            return None
        return p["u"], p["d"]
    except (ValueError, KeyError, TypeError):
        return None


def hash_password(password: str) -> str:
    salt = secrets.token_bytes(16)
    h = hashlib.scrypt(password.encode(), salt=salt, n=2**14, r=8, p=1, dklen=32)
    return f"scrypt$16384$8$1${_b64(salt)}${_b64(h)}"


def check_password(password: str, stored: str | None) -> bool:
    if not stored:
        # Same work as a real check, so an unknown email takes as long as a wrong password.
        hashlib.scrypt(b"x", salt=b"0" * 16, n=2**14, r=8, p=1, dklen=32)
        return False
    try:
        _, n, r, p, salt, h = stored.split("$")
        got = hashlib.scrypt(password.encode(), salt=_unb64(salt), n=int(n), r=int(r), p=int(p), dklen=32)
        return hmac.compare_digest(got, _unb64(h))
    except ValueError:
        return False


def _hash(token: str) -> str:
    return hashlib.sha256(token.encode()).hexdigest()


# A refresh token used again within this many seconds counts as a lost answer, not a theft.
REFRESH_GRACE_S = 120


class Auth:
    def __init__(self, db: Db, secret: bytes, access_ttl: int, refresh_ttl: int):
        self.db, self.secret, self.access_ttl, self.refresh_ttl = db, secret, access_ttl, refresh_ttl

    def _tokens(self, conn, user_id: str, device_id: str) -> dict:
        refresh = secrets.token_urlsafe(32)
        conn.execute("INSERT INTO refresh_tokens(hash, device_id, expires) VALUES (?, ?, ?)",
                     (_hash(refresh), device_id, int(time.time()) + self.refresh_ttl))
        return {
            "access_token": sign_access(self.secret, user_id, device_id, self.access_ttl),
            "refresh_token": refresh,
            "expires_in": self.access_ttl,
            "user_id": user_id,
            "device_id": device_id,
        }

    def _device(self, conn, user_id: str, name: str, platform: str) -> str:
        now = int(time.time())
        did = str(uuid.uuid4())
        conn.execute("INSERT INTO devices(id, user_id, name, platform, created, last_seen) VALUES (?,?,?,?,?,?)",
                     (did, user_id, name[:60], platform[:20], now, now))
        return did

    def new_device_account(self, name: str, platform: str) -> dict:
        now = int(time.time())
        uid = str(uuid.uuid4())
        with self.db.tx() as c:
            c.execute("INSERT INTO users(id, created, last_seen) VALUES (?,?,?)", (uid, now, now))
            return self._tokens(c, uid, self._device(c, uid, name, platform))

    def set_login(self, user_id: str, email: str, password: str) -> bool:
        """Adds email and password to this account; false when the email belongs to another account."""
        with self.db.tx() as c:
            other = c.execute("SELECT id FROM users WHERE email = ?", (email,)).fetchone()
            if other and other["id"] != user_id:
                return False
            c.execute("UPDATE users SET email = ?, password = ? WHERE id = ?", (email, hash_password(password), user_id))
            return True

    def login(self, email: str, password: str, name: str, platform: str) -> dict | None:
        row = self.db.one("SELECT id, password FROM users WHERE email = ?", (email,))
        if not check_password(password, row["password"] if row else None):
            return None
        with self.db.tx() as c:
            return self._tokens(c, row["id"], self._device(c, row["id"], name, platform))

    def pair_start(self, user_id: str) -> str:
        code = f"{secrets.randbelow(10**8):08d}"
        with self.db.tx() as c:
            c.execute("DELETE FROM pair_codes WHERE user_id = ? OR expires < ?", (user_id, int(time.time())))
            c.execute("INSERT INTO pair_codes(code, user_id, expires) VALUES (?,?,?)", (code, user_id, int(time.time()) + 600))
        return code

    def pair_finish(self, code: str, name: str, platform: str) -> dict | None:
        with self.db.tx() as c:
            row = c.execute("SELECT user_id, expires FROM pair_codes WHERE code = ?", (code,)).fetchone()
            if not row or row["expires"] < int(time.time()):
                return None
            c.execute("DELETE FROM pair_codes WHERE code = ?", (code,))  # one use
            return self._tokens(c, row["user_id"], self._device(c, row["user_id"], name, platform))

    def refresh(self, token: str) -> dict | None:
        h = _hash(token)
        with self.db.tx() as c:
            row = c.execute(
                "SELECT r.device_id, r.expires, r.used, d.user_id, d.revoked FROM refresh_tokens r JOIN devices d ON d.id = r.device_id WHERE r.hash = ?",
                (h,)).fetchone()
            if not row or row["revoked"] or row["expires"] < int(time.time()):
                return None
            now = int(time.time())
            if row["used"]:
                if now - row["used"] <= REFRESH_GRACE_S:
                    # The same token again within a short time: the answer to the first use was lost (network,
                    # a cancelled request, a second browser tab), not stolen. Give a new pair instead of a lockout.
                    return self._tokens(c, row["user_id"], row["device_id"])
                # Used twice long apart: a copy was stolen. Sign that device out everywhere.
                c.execute("UPDATE devices SET revoked = 1 WHERE id = ?", (row["device_id"],))
                c.execute("DELETE FROM refresh_tokens WHERE device_id = ?", (row["device_id"],))
                return None
            c.execute("UPDATE refresh_tokens SET used = ? WHERE hash = ?", (now, h))
            # Tokens used before the grace window are dead weight; the newest used one stays for the window.
            c.execute("DELETE FROM refresh_tokens WHERE device_id = ? AND used != 0 AND used < ? AND hash != ?",
                      (row["device_id"], now - REFRESH_GRACE_S, h))
            return self._tokens(c, row["user_id"], row["device_id"])

    def check(self, token: str) -> tuple[str, str] | None:
        got = verify_access(self.secret, token)
        if not got:
            return None
        row = self.db.one("SELECT revoked FROM devices WHERE id = ? AND user_id = ?", (got[1], got[0]))
        return got if row and not row["revoked"] else None

    def revoke(self, user_id: str, device_id: str) -> bool:
        with self.db.tx() as c:
            n = c.execute("UPDATE devices SET revoked = 1 WHERE id = ? AND user_id = ?", (device_id, user_id)).rowcount
            # Only one's own device: a stranger who knows a device id must not sign it out.
            if n:
                c.execute("DELETE FROM refresh_tokens WHERE device_id = ?", (device_id,))
            return n > 0
