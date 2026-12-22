"""Settings from the environment (systemd EnvironmentFile). Secrets never have defaults and are never logged."""
from __future__ import annotations

import json
import os
from dataclasses import dataclass, field
from pathlib import Path


def _int(name: str, default: int) -> int:
    v = os.environ.get(name)
    return int(v) if v and v.strip().isdigit() else default


def _float(name: str, default: float) -> float:
    try:
        return float(os.environ.get(name, default))
    except ValueError:
        return default


@dataclass
class Limits:
    # Per person and per device: one account cannot spend the project's budget.
    signups_per_hour: int = 300  # new accounts, all addresses together
    ai_per_minute: int = 10
    ai_per_day_user: int = 50
    ai_per_day_device: int = 50
    ai_per_month_user: int = 800
    # Whole server, in US dollars: the gateway stops answering when either is reached.
    ai_spend_per_day: float = 1.00
    ai_spend_per_month: float = 15.00
    max_prompt_chars: int = 16_000
    max_output_tokens: int = 1500
    file_max_bytes: int = 5 * 1024 * 1024
    user_max_bytes: int = 50 * 1024 * 1024
    user_max_files: int = 500


@dataclass
class Settings:
    data_dir: Path
    secret: bytes
    admin_token: str | None
    ai_config: Path
    backup_dir: Path
    limits: Limits = field(default_factory=Limits)
    access_ttl: int = 3600
    refresh_ttl: int = 90 * 24 * 3600

    @property
    def db_path(self) -> Path:
        return self.data_dir / "takt.db"


def load() -> Settings:
    data = Path(os.environ.get("TAKT_DATA_DIR", "./data"))
    data.mkdir(parents=True, exist_ok=True)
    secret = os.environ.get("TAKT_SECRET", "")
    if len(secret) < 32:
        # Development only: a random secret per start (tokens stop working after a restart).
        secret = os.urandom(32).hex()
    l = Limits(
        signups_per_hour=_int("TAKT_SIGNUPS_PER_HOUR", 300),
        ai_per_minute=_int("TAKT_AI_PER_MINUTE", 10),
        ai_per_day_user=_int("TAKT_AI_PER_DAY_USER", 50),
        ai_per_day_device=_int("TAKT_AI_PER_DAY_DEVICE", 50),
        ai_per_month_user=_int("TAKT_AI_PER_MONTH_USER", 800),
        ai_spend_per_day=_float("TAKT_AI_SPEND_PER_DAY", 1.0),
        ai_spend_per_month=_float("TAKT_AI_SPEND_PER_MONTH", 15.0),
    )
    return Settings(
        data_dir=data,
        secret=secret.encode(),
        admin_token=os.environ.get("TAKT_ADMIN_TOKEN") or None,
        ai_config=Path(os.environ.get("TAKT_AI_CONFIG", str(data / "ai.json"))),
        backup_dir=Path(os.environ.get("TAKT_BACKUP_DIR", str(data / "backups"))),
        limits=l,
    )


@dataclass
class AiConfig:
    """Which provider answers, read from a JSON file on every change: the model is switched without an app update."""
    provider: str = "none"  # none | openai | azure | compatible | mock
    url: str = ""
    model: str = ""
    label: str = ""
    key_env: str = "TAKT_AI_KEY"
    # US dollars per million tokens, for the spending limit.
    price_in: float = 0.0
    price_out: float = 0.0
    timeout_s: float = 25.0
    mock_latency_ms: int = 300

    @property
    def key(self) -> str | None:
        return os.environ.get(self.key_env) or None

    @property
    def available(self) -> bool:
        if self.provider == "mock":
            return True
        return self.provider in ("openai", "azure", "compatible") and self.url.startswith("https://") and bool(self.key)


class AiConfigFile:
    def __init__(self, path: Path):
        self.path = path
        self._mtime = -1.0
        self._cfg = AiConfig()

    def get(self) -> AiConfig:
        try:
            m = self.path.stat().st_mtime
        except FileNotFoundError:
            self._cfg, self._mtime = AiConfig(), -1.0
            return self._cfg
        if m != self._mtime:
            try:
                raw = json.loads(self.path.read_text())
                allowed = AiConfig.__dataclass_fields__.keys()
                self._cfg = AiConfig(**{k: v for k, v in raw.items() if k in allowed})
            except (ValueError, TypeError):
                self._cfg = AiConfig()  # a broken file turns AI off rather than guessing
            self._mtime = m
        return self._cfg
