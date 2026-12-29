"""Settings, read from environment variables (see .env.example)."""
from __future__ import annotations

import os
from dataclasses import dataclass
from zoneinfo import ZoneInfo


@dataclass(frozen=True)
class Settings:
    api_token: str
    db_path: str
    timezone: ZoneInfo
    # Alert rules: P(bowel movement within `window` minutes) >= threshold.
    high_threshold: float
    high_window_min: int
    likely_threshold: float
    likely_window_min: int
    # Don't forecast anything until this many bowel movements are logged.
    min_bowel_movements: int
    # Tell caregivers' phones when there are signs of constipation.
    constipation_check: bool = True

    @classmethod
    def from_env(cls) -> "Settings":
        token = os.environ.get("API_TOKEN", "")
        if len(token) < 32:
            raise RuntimeError(
                "API_TOKEN must be set to a random string of at least 32 characters "
                "(e.g. `openssl rand -hex 32`)."
            )
        s = cls(
            api_token=token,
            db_path=os.environ.get("DB_PATH", "/data/pottytrainer.db"),
            timezone=ZoneInfo(os.environ.get("TIMEZONE", "UTC")),
            high_threshold=float(os.environ.get("HIGH_THRESHOLD", "0.95")),
            high_window_min=int(os.environ.get("HIGH_WINDOW_MINUTES", "15")),
            likely_threshold=float(os.environ.get("LIKELY_THRESHOLD", "0.80")),
            likely_window_min=int(os.environ.get("LIKELY_WINDOW_MINUTES", "60")),
            min_bowel_movements=int(os.environ.get("MIN_BOWEL_MOVEMENTS", "10")),
            constipation_check=os.environ.get("CONSTIPATION_CHECK", "true").strip().lower() not in ("0", "false", "no", "off"),
        )
        for w in (s.high_window_min, s.likely_window_min):
            if w <= 0 or w % 5:
                raise RuntimeError("Alert windows must be positive multiples of 5 minutes.")
        return s
