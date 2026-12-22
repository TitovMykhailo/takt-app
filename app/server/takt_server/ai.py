"""The AI gateway: the app sends an OpenAI-style chat request, the server picks the provider and the model,
checks every limit first and counts tokens and money after. The phrase is never written to a log.

The model only proposes: the app checks its JSON ([ModelPrompt.decode] in the app) and its own planner places
the tasks; nothing is saved until the person confirms.
"""
from __future__ import annotations

import asyncio
import json
import time
from collections import defaultdict, deque
from datetime import datetime, timezone

import httpx

from .config import AiConfig, Limits
from .db import Db


class LimitHit(Exception):
    def __init__(self, code: str, message: str, retry_after: int):
        super().__init__(message)
        self.code, self.message, self.retry_after = code, message, retry_after


def today() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%d")


def month() -> str:
    return today()[:7]


class Usage:
    def __init__(self, db: Db, limits: Limits):
        self.db, self.limits = db, limits
        self.minute: dict[str, deque] = defaultdict(deque)

    def totals(self, user_id: str) -> dict:
        d, m = today(), month()
        day = self.db.one("SELECT COALESCE(SUM(requests),0) n FROM usage WHERE user_id = ? AND day = ?", (user_id, d))["n"]
        mon = self.db.one("SELECT COALESCE(SUM(requests),0) n FROM usage WHERE user_id = ? AND day LIKE ?", (user_id, m + "%"))["n"]
        return {"day": day, "month": mon}

    def spend(self) -> tuple[float, float]:
        d, m = today(), month()
        day = self.db.one("SELECT COALESCE(SUM(cost),0) c FROM usage WHERE day = ?", (d,))["c"]
        mon = self.db.one("SELECT COALESCE(SUM(cost),0) c FROM usage WHERE day LIKE ?", (m + "%",))["c"]
        return day, mon

    def check(self, user_id: str, device_id: str) -> None:
        l = self.limits
        now = time.monotonic()
        q = self.minute[user_id]
        while q and now - q[0] > 60:
            q.popleft()
        if len(q) >= l.ai_per_minute:
            raise LimitHit("per_minute", "Слишком много запросов подряд. Подожди минуту.", 60)
        t = self.totals(user_id)
        if t["day"] >= l.ai_per_day_user:
            raise LimitHit("per_day", "Дневной лимит ИИ исчерпан. Такт разбирает фразы сам до завтра.", 3600)
        dev = self.db.one("SELECT COALESCE(SUM(requests),0) n FROM usage WHERE device_id = ? AND day = ?", (device_id, today()))["n"]
        if dev >= l.ai_per_day_device:
            raise LimitHit("per_device", "Дневной лимит ИИ на этом устройстве исчерпан.", 3600)
        if t["month"] >= l.ai_per_month_user:
            raise LimitHit("per_month", "Месячный лимит ИИ исчерпан.", 86400)
        day, mon = self.spend()
        if day >= l.ai_spend_per_day or mon >= l.ai_spend_per_month:
            raise LimitHit("budget", "ИИ сервера сейчас отдыхает. Такт разбирает фразы сам.", 3600)
        q.append(now)

    def add(self, user_id: str, device_id: str, tin: int, tout: int, cost: float) -> None:
        self.db.run(
            """INSERT INTO usage(user_id, device_id, day, requests, tokens_in, tokens_out, cost) VALUES (?,?,?,1,?,?,?)
               ON CONFLICT(user_id, device_id, day) DO UPDATE SET requests = requests + 1,
               tokens_in = tokens_in + excluded.tokens_in, tokens_out = tokens_out + excluded.tokens_out, cost = cost + excluded.cost""",
            (user_id, device_id, today(), tin, tout, cost))


class ProviderError(Exception):
    def __init__(self, status: int, message: str):
        super().__init__(message)
        self.status, self.message = status, message


MOCK_REPLY = {"action": "none", "events": [], "question": ""}


class Gateway:
    def __init__(self, client: httpx.AsyncClient):
        self.client = client

    async def chat(self, cfg: AiConfig, messages: list[dict], max_tokens: int, json_mode: bool) -> tuple[str, int, int]:
        """Returns the model's text and the tokens in and out."""
        if cfg.provider == "mock":
            # Load tests and development only: no network, no cost. Marked as not real in /config.
            await asyncio.sleep(cfg.mock_latency_ms / 1000)
            return json.dumps(MOCK_REPLY), sum(len(m.get("content", "")) for m in messages) // 4, 20
        body: dict = {"messages": messages, "max_tokens": max_tokens, "temperature": 0}
        if json_mode:
            body["response_format"] = {"type": "json_object"}
        headers = {"Content-Type": "application/json"}
        if cfg.provider == "azure":
            headers["api-key"] = cfg.key or ""
        else:
            headers["Authorization"] = "Bearer " + (cfg.key or "")
            body["model"] = cfg.model
        try:
            r = await self.client.post(cfg.url, headers=headers, json=body, timeout=cfg.timeout_s)
        except httpx.HTTPError:
            raise ProviderError(503, "Модель сейчас недоступна.")
        if r.status_code == 400 and json_mode and "response_format" in r.text:
            return await self.chat(cfg, messages, max_tokens, json_mode=False)
        if r.status_code == 429:
            raise ProviderError(503, "Модель перегружена. Попробуй позже.")
        if r.status_code >= 400:
            raise ProviderError(502, f"Провайдер ответил ошибкой {r.status_code}.")
        try:
            data = r.json()
            text = data["choices"][0]["message"]["content"] or ""
            u = data.get("usage") or {}
            return text, int(u.get("prompt_tokens", 0)), int(u.get("completion_tokens", 0))
        except (ValueError, KeyError, IndexError, TypeError):
            raise ProviderError(502, "Провайдер прислал непонятный ответ.")


def extract_json(text: str) -> str | None:
    """The JSON object in a reply, also inside ``` fences; checked to parse, so the app never gets half an answer."""
    a, b = text.find("{"), text.rfind("}")
    if a < 0 or b <= a:
        return None
    s = text[a:b + 1]
    try:
        return s if isinstance(json.loads(s), dict) else None
    except ValueError:
        return None
