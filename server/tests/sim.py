"""Synthetic child: BMs are much more likely 15-45 min after a big meal."""
from __future__ import annotations

import uuid
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo

import numpy as np

from app.db import Event

TZ = ZoneInfo("America/New_York")
MEALS = [(7.5, "meal_medium"), (10.0, "snack"), (12.0, "meal_large"),
         (15.0, "snack"), (17.5, "meal_large"), (12.1, "drink"), (17.6, "drink")]


def simulate(days: int = 60, seed: int = 0, start: datetime | None = None) -> list[Event]:
    rng = np.random.default_rng(seed)
    start = start or datetime(2026, 9, 1, tzinfo=TZ)
    events: list[Event] = []
    last_bm = start.timestamp() - 12 * 3600
    for d in range(days):
        day = start + timedelta(days=d)
        meal_times = []
        for hour, kind in MEALS:
            t = (day + timedelta(hours=hour + rng.normal(0, 0.25))).timestamp()
            events.append(Event(str(uuid.uuid4()), kind, t))
            if kind.startswith("meal"):
                meal_times.append((t, {"meal_medium": 0.5, "meal_large": 1.0}[kind]))
        # Walk the day in 5-minute steps (awake 7:00-20:00).
        t = (day + timedelta(hours=7)).timestamp()
        end = (day + timedelta(hours=20)).timestamp()
        while t < end:
            h = 0.001
            for mt, w in meal_times:
                if 15 * 60 <= t - mt <= 45 * 60 and t - last_bm > 6 * 3600:
                    h += 0.30 * w
            if rng.random() < h:
                events.append(Event(str(uuid.uuid4()), "bowel_movement", t + rng.uniform(0, 300)))
                last_bm = t
            t += 300
    return sorted(events, key=lambda e: e.occurred_at)
