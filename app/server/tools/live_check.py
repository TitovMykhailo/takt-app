"""Checks a running Takt server from outside, as two devices of one person and one stranger would use it.
Makes throwaway accounts and erases them at the end. Usage: python live_check.py https://host"""
import json
import sys
import time

import httpx

base = sys.argv[1].rstrip("/")
c = httpx.Client(base_url=base, timeout=30, verify=sys.argv[2] if len(sys.argv) > 2 else True)
ok = 0
made = []  # throwaway accounts, erased even when a check fails


def cleanup():
    for t in made:
        try:
            c.delete("/api/v1/account", headers=h(t))
        except httpx.HTTPError:
            pass


def check(name, cond, extra=""):
    global ok
    print(("PASS " if cond else "FAIL ") + name + (f"  {extra}" if extra else ""))
    if not cond:
        cleanup()
        sys.exit(1)
    ok += 1


def h(t):
    return {"Authorization": "Bearer " + t["access_token"]}


check("health", c.get("/health").json()["ok"])
check("ready", c.get("/ready").json()["ok"])
iphone = c.post("/api/v1/auth/device", json={"name": "check iPhone", "platform": "ios"}).json()
made.append(iphone)
check("account made on first start", "access_token" in iphone)
code = c.post("/api/v1/auth/pair/start", headers=h(iphone)).json()["code"]
mac = c.post("/api/v1/auth/pair/finish", json={"code": code, "name": "check Mac", "platform": "macos"}).json()
check("Mac joined by pairing code", mac["user_id"] == iphone["user_id"])
stranger = c.post("/api/v1/auth/device", json={"name": "check stranger", "platform": "web"}).json()
made.append(stranger)

cal = json.dumps({"events": [{"id": "e1", "title": "Стоматолог", "date": "2026-12-23"}]}).encode()
t0 = time.perf_counter()
v1 = c.put("/api/v1/files/calendar.json", content=cal, headers=h(iphone) | {"If-Match": "0"}).json()["version"]
got = c.get("/api/v1/files/calendar.json", headers=h(mac))
check("iPhone's task seen on Mac through the server", got.content == cal, f"{(time.perf_counter() - t0) * 1000:.0f} ms")
cal2 = cal.replace("Стоматолог".encode(), "Стоматолог в 11".encode())
v2 = c.put("/api/v1/files/calendar.json", content=cal2, headers=h(mac) | {"If-Match": got.headers["etag"]}).json()["version"]
check("Mac's change has a newer version", v2 > v1)
stale = c.put("/api/v1/files/calendar.json", content=b"{}", headers=h(iphone) | {"If-Match": str(v1)})
check("iPhone's write over the old version is refused (no silent overwrite)", stale.status_code == 412)
check("iPhone reads Mac's change", c.get("/api/v1/files/calendar.json", headers=h(iphone)).content == cal2)
check("same write again is not a duplicate", c.put("/api/v1/files/calendar.json", content=cal2, headers=h(iphone) | {"If-Match": str(v1)}).status_code == 412)
w = c.get("/api/v1/files/wait", params={"cursor": v1}, headers=h(iphone)).json()
check("change notice", w["changed"] and w["cursor"] == v2)
check("stranger sees nothing", c.get("/api/v1/files", headers=h(stranger)).json()["files"] == [])
check("stranger cannot read by name", c.get("/api/v1/files/calendar.json", headers=h(stranger)).status_code == 404)
check("stranger cannot sign out our device", c.delete(f"/api/v1/devices/{mac['device_id']}", headers=h(stranger)).status_code == 404)
check("no token, no data", c.get("/api/v1/files").status_code == 401)
r = c.post("/api/v1/auth/refresh", json={"refresh_token": mac["refresh_token"]}).json()
check("token refresh", "access_token" in r)
check("old refresh token is refused", c.post("/api/v1/auth/refresh", json={"refresh_token": mac["refresh_token"]}).status_code == 401)
check("AI says honestly it is not connected", c.post("/api/v1/ai/chat", json={"messages": [{"role": "user", "content": "x"}]}, headers=h(iphone)).status_code == 503)
check("too large body refused", c.put("/api/v1/files/big.bin", content=b"0" * (7 * 1024 * 1024), headers=h(iphone) | {"If-Match": "0"}).status_code == 413)
for t in (iphone, stranger):
    check("erase test account", c.delete("/api/v1/account", headers=h(t)).status_code == 200)
made.clear()
check("erased account is gone", c.get("/api/v1/files", headers=h(iphone)).status_code == 401)
print(f"{ok} checks passed")
