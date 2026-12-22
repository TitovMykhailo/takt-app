"""Metrics in memory: counts, errors and response times since the start. No paths with ids, no bodies."""
from __future__ import annotations

import os
import shutil
import time
from collections import Counter, deque


class Metrics:
    def __init__(self):
        self.started = time.time()
        self.requests = Counter()
        self.errors = Counter()
        self.times: deque[float] = deque(maxlen=5000)

    def record(self, route: str, status: int, seconds: float) -> None:
        self.requests[route] += 1
        if status >= 500:
            self.errors[route] += 1
        if not route.endswith("/wait"):  # a long poll waits on purpose: it would hide real response times
            self.times.append(seconds)

    def latency(self) -> dict:
        t = sorted(self.times)
        if not t:
            return {"p50_ms": None, "p95_ms": None, "avg_ms": None}
        pick = lambda q: round(t[min(len(t) - 1, int(q * len(t)))] * 1000, 1)
        return {"p50_ms": pick(0.5), "p95_ms": pick(0.95), "avg_ms": round(sum(t) / len(t) * 1000, 1)}


def system(data_dir) -> dict:
    out: dict = {}
    try:
        out["load"] = os.getloadavg()
        out["cpus"] = os.cpu_count()
    except OSError:
        pass
    try:
        info = {}
        with open("/proc/meminfo") as f:
            for line in f:
                k, v = line.split(":")
                info[k] = int(v.split()[0]) * 1024
        out["mem_total_mb"] = info["MemTotal"] // 2**20
        out["mem_available_mb"] = info["MemAvailable"] // 2**20
    except (OSError, KeyError, ValueError):
        pass
    try:
        with open("/proc/self/status") as f:
            for line in f:
                if line.startswith("VmRSS:"):
                    out["server_rss_mb"] = int(line.split()[1]) // 1024
    except OSError:
        pass
    du = shutil.disk_usage(data_dir)
    out["disk_free_gb"] = round(du.free / 2**30, 2)
    out["disk_used_pct"] = round(du.used / du.total * 100, 1)
    return out
