"""
Signs of constipation, so caregivers can be told when a clean-out may be needed.

Clean-outs are too rare to learn from, so this is a small set of transparent
rules comparing the last few days with the child's own usual pattern (the
four weeks before), rather than a fitted model:

  * no bowel movement (BM) for 3 days or more
  * 2 or fewer BMs in the last 7 days (a common clinical cut-off for children)
  * BMs at less than half the child's usual rate
  * more poop accidents than usual: frequent small accidents can be overflow
    soiling around a blockage
  * more pee accidents than usual: a full bowel presses on the bladder
    (only adds weight to another sign, since illness or a bladder infection
    can do the same)
  * fewer drinks logged than usual (only adds weight to another sign)

It stays silent when it can't tell "no BM" from "nobody is logging" (no
entries in the last 24 h, or on fewer than 6 of the last 7 days), before two weeks of history, and during a
clean-out or for a week after one.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Sequence

from . import model as m
from .db import Event

DAY = 86400.0
RECENT_DAYS = 7
BASELINE_DAYS = 28
MIN_HISTORY_DAYS = 14
MIN_BASELINE_BMS = 7
MIN_LOGGED_RECENT_DAYS = 6
PEE_WINDOW_DAYS = 3
AFTER_CLEANOUT_DAYS = 7
THRESHOLD = 3  # points needed, including at least one sign about BM frequency


@dataclass
class Assessment:
    recommend: bool
    # Plain-language reasons, shown to caregivers.
    reasons: list[str] = field(default_factory=list)
    # Stays the same while the situation does (until the next BM), so phones
    # don't repeat the same notification more than once a day.
    key: str | None = None
    score: int = 0


def _plural(n: int, word: str) -> str:
    return f"{n} {word}" + ("" if n == 1 else "s")


def assess(events: Sequence[Event], now: float) -> Assessment:
    past = [e for e in events if e.occurred_at <= now]
    if not past or now - min(e.occurred_at for e in past) < MIN_HISTORY_DAYS * DAY:
        return Assessment(False)
    # "No BM" only means something if people are still logging: entries in
    # the last 24 h, and in at least 6 of the last 7 days.
    logged_days = {int((now - e.occurred_at) // DAY) for e in past if now - e.occurred_at < RECENT_DAYS * DAY}
    if 0 not in logged_days or len(logged_days) < MIN_LOGGED_RECENT_DAYS:
        return Assessment(False)
    periods = m.cleanouts(past)
    if any(c.start <= now < c.end + AFTER_CLEANOUT_DAYS * DAY for c in periods):
        return Assessment(False)

    def excluded(t: float) -> bool:
        return any(c.start <= t < c.resume for c in periods)

    recent_from = now - RECENT_DAYS * DAY
    base_from = recent_from - BASELINE_DAYS * DAY
    bms = sorted(e.occurred_at for e in past if e.type in m.BM_TYPES and not excluded(e.occurred_at))
    bm_accidents = [e.occurred_at for e in past if e.type == m.ACCIDENT_BM and not excluded(e.occurred_at)]
    drinks = [e.occurred_at for e in past if e.type in m.DRINK_WEIGHTS]
    pees = [(e.occurred_at, e.type == "accident_urine") for e in past
            if e.type in ("urination", "accident_urine") and not excluded(e.occurred_at)]

    # Baseline: days in the four weeks before that had any entry and no clean-out.
    base_days = {int(e.occurred_at // DAY) for e in past
                 if base_from <= e.occurred_at < recent_from and not excluded(e.occurred_at)}
    n_base_days = len(base_days)
    base_bms = sum(1 for t in bms if base_from <= t < recent_from)
    if n_base_days < MIN_HISTORY_DAYS // 2 or base_bms < MIN_BASELINE_BMS:
        return Assessment(False)
    base_bm_rate = base_bms / n_base_days  # per day
    base_accident_rate = sum(1 for t in bm_accidents if base_from <= t < recent_from) / n_base_days
    base_drink_rate = sum(1 for t in drinks if base_from <= t < recent_from) / n_base_days

    score = 0
    frequency_sign = False
    reasons: list[str] = []
    last_bm = bms[-1] if bms else None
    gap_days = (now - last_bm) / DAY if last_bm is not None else float("inf")
    if gap_days >= 3:
        score += 3 if gap_days >= 4 else 2
        frequency_sign = True
        reasons.append(f"No bowel movement for {int(gap_days)} days.")

    recent_bms = sum(1 for t in bms if t >= recent_from)
    usual_week = base_bm_rate * RECENT_DAYS
    if recent_bms <= 2:
        score += 2
        frequency_sign = True
        reasons.append(f"Only {_plural(recent_bms, 'bowel movement')} in the last 7 days.")
    if recent_bms < 0.5 * usual_week:
        score += 1
        frequency_sign = True
        if recent_bms > 2:
            reasons.append(f"Fewer bowel movements than usual: {recent_bms} this week, usually about {round(usual_week)}.")

    recent_accidents = sum(1 for t in bm_accidents if t >= recent_from)
    usual_accidents = base_accident_rate * RECENT_DAYS
    if recent_accidents >= 3 and recent_accidents >= 2 * usual_accidents + 1:
        score += 2
        reasons.append(f"{_plural(recent_accidents, 'poop accident')} this week, usually about {round(usual_accidents)}. "
                       "Frequent small accidents can be leakage around a blockage.")

    # Pee accidents, as a share of all pees (so busier days don't count as worse).
    base_pees = [acc for t, acc in pees if base_from <= t < recent_from]
    recent_pees = [acc for t, acc in pees if t >= now - PEE_WINDOW_DAYS * DAY]
    if len(base_pees) >= 20 and len(recent_pees) >= 6 and score > 0:
        usual_share = sum(base_pees) / len(base_pees)
        share = sum(recent_pees) / len(recent_pees)
        if sum(recent_pees) >= 2 and share >= 2 * usual_share and share - usual_share >= 0.15:
            score += 1
            reasons.append(f"More pee accidents than usual: {sum(recent_pees)} of {len(recent_pees)} pees in the "
                           f"last {PEE_WINDOW_DAYS} days ({share:.0%}), usually about {usual_share:.0%}. "
                           "A full bowel can press on the bladder.")

    recent_drinks = sum(1 for t in drinks if t >= now - 3 * DAY) / 3
    if base_drink_rate >= 2 and recent_drinks < 0.5 * base_drink_rate and score > 0:
        score += 1
        reasons.append(f"Fewer drinks logged than usual: about {recent_drinks:.0f} a day over the last 3 days, "
                       f"usually {base_drink_rate:.0f}.")

    recommend = score >= THRESHOLD and frequency_sign
    key = f"bm-{int(last_bm)}" if last_bm is not None else "bm-none"
    return Assessment(recommend, reasons if recommend else [], key if recommend else None, score)
