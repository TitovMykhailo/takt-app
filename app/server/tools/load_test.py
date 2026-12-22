"""Load test of a Takt server: N people at once, each syncing (list, read, write with a version) and, if asked,
asking the AI (use the server's mock provider: no cost). Uses throwaway accounts and erases them.

python load_test.py https://host --users 1,10,25,50 --seconds 30 [--ai] [--limited] [--ca bundle]
Counts separately: ok, HTTP 429 (a limit doing its job) and errors (5xx, network, unexpected 4xx).
The admin token (X-Admin-Token) lets one address act as many people; without it the server's per-address limit applies.
"""
import argparse
import asyncio
import os
import random
import statistics
import time

import httpx


async def vu(c, tok, i, until, stats, ai, think=0.0):
    h = {"Authorization": "Bearer " + tok}
    name = f"load-{i}.json"
    version = "0"
    while time.monotonic() < until:
        step = random.random()
        t0 = time.perf_counter()
        try:
            if ai and step < 0.3:
                r = await c.post("/api/v1/ai/chat", headers=h, json={"messages": [{"role": "system", "content": "s"}, {"role": "user", "content": "завтра в 10 к врачу, потом в аптеку"}], "response_format": {"type": "json_object"}})
                kind = "ai"
            elif step < 0.55:
                body = os.urandom(8).hex().encode() * 200  # ≈3 KB, a small calendar
                r = await c.put(f"/api/v1/files/{name}", headers=h | {"If-Match": version}, content=body)
                if r.status_code == 200:
                    version = str(r.json()["version"])
                elif r.status_code == 412:
                    version = r.headers.get("etag", '"0"').strip('"')
                kind = "write"
            elif step < 0.8:
                r = await c.get("/api/v1/files", headers=h)
                kind = "list"
            else:
                r = await c.get(f"/api/v1/files/{name}", headers=h)
                kind = "read"
            st = r.status_code
            expected = st < 400 or st == 412 or (kind == "read" and st == 404)
            ok = "limited" if st == 429 else "ok" if expected else "error"
        except httpx.HTTPError:
            ok, kind = "error", "net"
        stats.append((kind, time.perf_counter() - t0, ok))
        if think:
            await asyncio.sleep(random.uniform(0.5, 1.5) * think)  # a person, not a loop: pauses between actions


async def level(base, n, seconds, ai, verify, admin, limited, think=0.0):
    limits = httpx.Limits(max_connections=n + 5)
    headers = {"X-Admin-Token": admin} if admin else {}
    # With limited=True the traffic goes without the admin header, so the server's own per-address limits apply.
    async with httpx.AsyncClient(base_url=base, timeout=30, verify=verify, limits=limits, headers=headers) as c, \
            httpx.AsyncClient(base_url=base, timeout=30, verify=verify, limits=limits) as plain:
        accounts = []
        for _ in range(min(n, 20)):
            r = await c.post("/api/v1/auth/device", json={"name": "load", "platform": "test"})
            r.raise_for_status()
            accounts.append(r.json()["access_token"])
        before = (await c.get("/admin/metrics")).json() if admin else None
        stats = []
        until = time.monotonic() + seconds
        t0, cpu0 = time.monotonic(), time.process_time()
        await asyncio.gather(*(vu(plain if limited else c, accounts[i % len(accounts)], i, until, stats, ai, think) for i in range(n)))
        took, cpu = time.monotonic() - t0, time.process_time() - cpu0
        after = (await c.get("/admin/metrics")).json() if admin else None
        for tok in accounts:
            await c.delete("/api/v1/account", headers={"Authorization": "Bearer " + tok})
    lat = sorted(s[1] for s in stats)
    errors = sum(1 for s in stats if s[2] == "error")
    p = lambda q: lat[min(len(lat) - 1, int(q * len(lat)))] * 1000
    out = {"users": n, "requests": len(stats), "rps": round(len(stats) / took, 1), "avg_ms": round(statistics.mean(lat) * 1000, 1),
           "p50_ms": round(p(0.5), 1), "p95_ms": round(p(0.95), 1), "max_ms": round(lat[-1] * 1000, 1),
           "ok": sum(1 for s in stats if s[2] == "ok"), "http_429": sum(1 for s in stats if s[2] == "limited"), "errors": errors,
           "net_errors": sum(1 for s in stats if s[0] == "net"), "ai_ok": sum(1 for s in stats if s[0] == "ai" and s[2] == "ok"),
           "ai_429": sum(1 for s in stats if s[0] == "ai" and s[2] == "limited"),
           "client_cpu_pct": round(100 * cpu / took)}  # near 100: the test machine, not the server, sets the pace
    if after:
        sysm = after["system"]
        out |= {"load1": round(sysm["load"][0], 2), "mem_avail_mb": sysm.get("mem_available_mb"), "server_rss_mb": sysm.get("server_rss_mb"),
                "server_p95_ms": after["requests"]["p95_ms"]}
    return out


async def main():
    a = argparse.ArgumentParser()
    a.add_argument("base")
    a.add_argument("--users", default="1,10,25,50")
    a.add_argument("--seconds", type=int, default=30)
    a.add_argument("--ai", action="store_true")
    a.add_argument("--ca", default=None)
    a.add_argument("--think", type=float, default=0.0, help="average pause in seconds between one person's requests")
    a.add_argument("--limited", action="store_true", help="send the traffic without the admin header: the server's limits apply")
    a.add_argument("--stop-p95-ms", type=float, default=2000, help="stop raising the load when p95 passes this")
    args = a.parse_args()
    admin = os.environ.get("TAKT_ADMIN_TOKEN")
    for n in [int(x) for x in args.users.split(",")]:
        r = await level(args.base.rstrip("/"), n, args.seconds, args.ai, args.ca or True, admin, args.limited, args.think)
        print(r, flush=True)
        if r["errors"] > r["requests"] * 0.01 or r["p95_ms"] > args.stop_p95_ms:
            print("stopping: errors over 1% or p95 over the threshold (see client_cpu_pct to tell whether the client or the server is slow)")
            break
        await asyncio.sleep(5)


if __name__ == "__main__":
    asyncio.run(main())
