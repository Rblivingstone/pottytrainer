"""
Bowel-movement forecasting with a discrete-time hazard model.

Time is cut into 5-minute bins. For every bin we compute features from what
happened *before* it, and the label "was a bowel movement (BM) logged in this
bin?". A logistic regression on those rows estimates the per-bin hazard

    h(t) = P(BM in [t, t+5min) | no BM yet, history up to t)

This is the discrete-time equivalent of a Cox proportional-hazards model with
time-varying covariates, but it directly yields absolute probabilities:

    P(BM within the next k bins) = 1 - prod_{j<k} (1 - h(t + j*5min))

Features (all computed from events strictly before t):
  * time since the last BM (linear and log)
  * "food load": recent meals/snacks weighted by size, through a kernel that
    peaks ~30 min after eating (gastrocolic reflex) plus exponential decays
    with 3 h and 12 h time constants (slower transit)
  * drink load (1 h time constant)
  * time of day (sin/cos), since many children have a daily rhythm

Constipation clean-outs (laxatives and many bowel movements over a day or
two) are marked with `cleanout_start` / `cleanout_end` entries. The clean-out
itself, and the settling period after it until the first bowel movement (at
most 72 h), are left out of training and the BM count, and smart alerts are
paused during them: the timing of bowel movements then says nothing about
the child's usual pattern.
"""
from __future__ import annotations

import math
import time
from dataclasses import dataclass, field
from datetime import datetime, timezone
from typing import Iterable, Sequence
from zoneinfo import ZoneInfo

import numpy as np

from .db import Event

BIN_SECONDS = 300
LOOKBACK_SECONDS = 48 * 3600
MAX_HOURS_SINCE_BM = 48.0  # longer gaps are treated as "missing data"

BOWEL_MOVEMENT = "bowel_movement"
ACCIDENT_BM = "accident_bm"
# A poop accident is still a bowel movement, so the model counts it as one.
BM_TYPES = frozenset({BOWEL_MOVEMENT, ACCIDENT_BM})
# Tracked for the log, not used by the bowel-movement model.
LAXATIVE = "laxative"
CLEANOUT_START = "cleanout_start"
CLEANOUT_END = "cleanout_end"
OTHER_TYPES = ("urination", "accident_urine", LAXATIVE, CLEANOUT_START, CLEANOUT_END)
FOOD_WEIGHTS = {"snack": 0.5, "meal_small": 1.0, "meal_medium": 2.0, "meal_large": 3.0}
DRINK_WEIGHTS = {"drink": 1.0}
EVENT_TYPES = (BOWEL_MOVEMENT, ACCIDENT_BM, *FOOD_WEIGHTS, *DRINK_WEIGHTS, *OTHER_TYPES)

# A clean-out with no end entry ends by itself after this long, so a forgotten
# "End" doesn't pause alerts forever. After the end, the model waits for the
# first bowel movement, but at most this long.
CLEANOUT_MAX_SECONDS = 7 * 24 * 3600
SETTLE_MAX_SECONDS = 72 * 3600

FOOD_PEAK_HOURS = 0.5            # gastrocolic reflex: peaks ~30 min after eating
FOOD_TAUS_HOURS = (3.0, 12.0)     # slower transit
DRINK_TAU_HOURS = 1.0

FEATURE_NAMES = (
    "days_since_bm",
    "log1p_hours_since_bm",
    "food_peak_30m",
    "food_load_3h",
    "food_load_12h",
    "drink_load_1h",
    "time_of_day_sin",
    "time_of_day_cos",
)


def _load(times: np.ndarray, events: Iterable[tuple[float, float]], tau_hours: float,
          peaked: bool = False) -> np.ndarray:
    """
    Sum over events in (t - 48h, t) of weight * kernel(t - t_e). `times` must be sorted.
    kernel = exp(-dt/tau), or with peaked=True (dt/tau)*exp(1 - dt/tau), which
    rises from 0 to 1 at dt = tau and then decays (a delayed response).
    """
    out = np.zeros_like(times)
    tau = tau_hours * 3600.0
    for t_e, w in events:
        lo = np.searchsorted(times, t_e, side="right")  # strictly after the event
        hi = np.searchsorted(times, t_e + LOOKBACK_SECONDS, side="right")
        if lo < hi:
            x = (times[lo:hi] - t_e) / tau
            out[lo:hi] += w * (x * np.exp(1.0 - x) if peaked else np.exp(-x))
    return out


def _local_hours(times: np.ndarray, tz: ZoneInfo) -> np.ndarray:
    # Offsets only change at DST transitions, so cache them per UTC hour.
    cache: dict[int, float] = {}
    out = np.empty_like(times)
    for i, t in enumerate(times):
        key = int(t // 3600)
        off = cache.get(key)
        if off is None:
            off = datetime.fromtimestamp(t, tz).utcoffset().total_seconds()  # type: ignore[union-attr]
            cache[key] = off
        out[i] = ((t + off) % 86400) / 3600.0
    return out


@dataclass(frozen=True)
class Cleanout:
    start: float
    end: float       # the end entry, or start + 7 days if there is none
    ended: bool      # True if closed by an end entry
    resume: float    # first BM after `end`, or end + 72 h, whichever comes first

    def excludes(self, t: float) -> bool:
        return self.start <= t < self.resume


def cleanouts(events: Sequence[Event]) -> list[Cleanout]:
    """
    Pair clean-out start/end entries into periods. A start while one is open
    is ignored, as is an end with none open; a clean-out with no end closes
    itself after CLEANOUT_MAX_SECONDS. (Mirrored in the app's Cleanout.kt.)
    """
    order = {CLEANOUT_START: 0, CLEANOUT_END: 1}
    marks = sorted(((e.occurred_at, order[e.type]) for e in events if e.type in order))
    periods: list[tuple[float, float, bool]] = []
    open_at: float | None = None
    for t, kind in marks:
        if open_at is not None and t >= open_at + CLEANOUT_MAX_SECONDS:
            periods.append((open_at, open_at + CLEANOUT_MAX_SECONDS, False))
            open_at = None
        if kind == 0 and open_at is None:
            open_at = t
        elif kind == 1 and open_at is not None:
            periods.append((open_at, t, True))
            open_at = None
    if open_at is not None:
        periods.append((open_at, open_at + CLEANOUT_MAX_SECONDS, False))
    bms = np.array(sorted(e.occurred_at for e in events if e.type in BM_TYPES), dtype=float)
    out = []
    for start, end, ended in periods:
        i = np.searchsorted(bms, end, side="right")
        cap = end + SETTLE_MAX_SECONDS
        resume = min(float(bms[i]), cap) if i < len(bms) else cap
        out.append(Cleanout(start, end, ended, resume))
    return out


def excluded_bins(times: np.ndarray, periods: Sequence[Cleanout]) -> np.ndarray:
    """True for every 5-minute bin that overlaps a clean-out or its settling period."""
    times = np.asarray(times, dtype=float)
    mask = np.zeros(len(times), dtype=bool)
    for c in periods:
        mask |= (times + BIN_SECONDS > c.start) & (times < c.resume)
    return mask


def pause_state(events: Sequence[Event], now: float) -> tuple[str | None, float | None]:
    """
    Whether smart alerts are paused at `now`: ("cleanout", None) during a
    clean-out, ("settling", latest resume time) after one until the first
    bowel movement, else (None, None).
    """
    for c in cleanouts(events):
        if c.start <= now < c.end:
            return "cleanout", None
        if c.end <= now < c.resume:
            return "settling", c.end + SETTLE_MAX_SECONDS
    return None, None


def countable_bowel_movements(events: Sequence[Event]) -> int:
    """BMs outside clean-outs and their settling periods."""
    periods = cleanouts(events)
    return sum(1 for e in events if e.type in BM_TYPES and not any(c.excludes(e.occurred_at) for c in periods))


def features(times: np.ndarray, events: Sequence[Event], tz: ZoneInfo) -> tuple[np.ndarray, np.ndarray]:
    """
    Raw feature matrix for each time in `times` (sorted, epoch seconds), using
    only events strictly before each time. Returns (X, valid) where `valid` is
    False when there is no BM in the previous 48 h (unknown/missing history).
    """
    times = np.asarray(times, dtype=float)
    bms = np.array(sorted(e.occurred_at for e in events if e.type in BM_TYPES), dtype=float)
    idx = np.searchsorted(bms, times, side="left")
    if len(bms):
        last_bm = np.where(idx > 0, bms[np.maximum(idx - 1, 0)], np.nan)
    else:
        last_bm = np.full_like(times, np.nan)
    hours = (times - last_bm) / 3600.0
    valid = (idx > 0) & (hours <= MAX_HOURS_SINCE_BM)
    hours = np.clip(np.nan_to_num(hours, nan=MAX_HOURS_SINCE_BM), 0.0, MAX_HOURS_SINCE_BM)

    food = [(e.occurred_at, FOOD_WEIGHTS[e.type]) for e in events if e.type in FOOD_WEIGHTS]
    drink = [(e.occurred_at, DRINK_WEIGHTS[e.type]) for e in events if e.type in DRINK_WEIGHTS]
    tod = _local_hours(times, tz) * (2 * math.pi / 24.0)

    X = np.column_stack(
        [
            hours / 24.0,
            np.log1p(hours),
            _load(times, food, FOOD_PEAK_HOURS, peaked=True),
            *(_load(times, food, tau) for tau in FOOD_TAUS_HOURS),
            _load(times, drink, DRINK_TAU_HOURS),
            np.sin(tod),
            np.cos(tod),
        ]
    )
    return X, valid


def training_rows(events: Sequence[Event], tz: ZoneInfo) -> tuple[np.ndarray, np.ndarray]:
    """Person-period rows from the first BM until the last logged event, minus clean-outs."""
    bms = np.array(sorted(e.occurred_at for e in events if e.type in BM_TYPES), dtype=float)
    if len(bms) == 0:
        return np.empty((0, len(FEATURE_NAMES))), np.empty(0)
    start, end = bms[0], max(e.occurred_at for e in events)
    n = int((end - start) // BIN_SECONDS)
    if n <= 0:
        return np.empty((0, len(FEATURE_NAMES))), np.empty(0)
    times = start + BIN_SECONDS * np.arange(n, dtype=float)
    y = (np.searchsorted(bms, times + BIN_SECONDS, side="left")
         - np.searchsorted(bms, times, side="left")) > 0
    X, valid = features(times, events, tz)
    valid &= ~excluded_bins(times, cleanouts(events))
    return X[valid], y[valid].astype(float)


def _sigmoid(z: np.ndarray) -> np.ndarray:
    return np.exp(-np.logaddexp(0.0, -z))  # numerically stable 1/(1+e^-z)


def fit_logistic(X: np.ndarray, y: np.ndarray, l2: float = 1.0, max_iter: int = 100) -> np.ndarray:
    """
    L2-penalised logistic regression by Newton's method with backtracking line
    search (guaranteed not to diverge). X must include an intercept column 0.
    """
    d = X.shape[1]
    penalty = np.full(d, l2)
    penalty[0] = 0.0  # don't shrink the intercept

    def objective(w: np.ndarray) -> float:
        z = X @ w
        return float(np.sum(y * z - np.logaddexp(0.0, z)) - 0.5 * np.sum(penalty * w * w))

    w = np.zeros(d)
    rate = float(np.clip(y.mean(), 1e-6, 1 - 1e-6))
    w[0] = math.log(rate / (1 - rate))
    current = objective(w)
    for _ in range(max_iter):
        p = _sigmoid(X @ w)
        grad = X.T @ (y - p) - penalty * w
        H = (X * (p * (1 - p))[:, None]).T @ X + np.diag(penalty) + 1e-9 * np.eye(d)
        step = np.linalg.solve(H, grad)
        t = 1.0
        while t > 1e-10:
            candidate = objective(w + t * step)
            if candidate >= current - 1e-12:
                break
            t *= 0.5
        w = w + t * step
        improvement = candidate - current
        current = candidate
        if np.max(np.abs(t * step)) < 1e-8 or abs(improvement) < 1e-10:
            break
    return w


@dataclass
class Model:
    ready: bool
    n_bowel_movements: int
    trained_at: float = field(default_factory=time.time)
    coef: np.ndarray | None = None
    mean: np.ndarray | None = None
    scale: np.ndarray | None = None
    n_rows: int = 0

    def hazard(self, times: np.ndarray, events: Sequence[Event], tz: ZoneInfo) -> np.ndarray:
        """Per-5-minute-bin BM probability; 0 where history is missing."""
        if not self.ready:
            return np.zeros(len(times))
        X, valid = features(times, events, tz)
        Z = np.column_stack([np.ones(len(X)), (X - self.mean) / self.scale])
        return np.where(valid, _sigmoid(Z @ self.coef), 0.0)

    def describe(self) -> dict:
        info: dict = {
            "ready": self.ready,
            "bowel_movements": self.n_bowel_movements,
            "training_rows": self.n_rows,
            "trained_at": datetime.fromtimestamp(self.trained_at, timezone.utc).isoformat(),
            "model": "discrete-time hazard (logistic regression on 5-minute bins)",
        }
        if self.ready:
            # Coefficients on the standardised scale (comparable magnitudes).
            info["coefficients"] = {"intercept": float(self.coef[0])} | {
                n: float(c) for n, c in zip(FEATURE_NAMES, self.coef[1:])
            }
        return info


def train(events: Sequence[Event], tz: ZoneInfo, min_bowel_movements: int = 10, l2: float = 1.0) -> Model:
    n_bm = countable_bowel_movements(events)
    if n_bm < max(min_bowel_movements, 2):
        return Model(ready=False, n_bowel_movements=n_bm)
    X, y = training_rows(events, tz)
    if len(y) == 0 or y.sum() < 2:
        return Model(ready=False, n_bowel_movements=n_bm)
    mean = X.mean(axis=0)
    scale = X.std(axis=0)
    scale[scale < 1e-9] = 1.0
    Z = np.column_stack([np.ones(len(X)), (X - mean) / scale])
    coef = fit_logistic(Z, y, l2=l2)
    return Model(ready=True, n_bowel_movements=n_bm, coef=coef, mean=mean, scale=scale, n_rows=len(y))


def window_probabilities(hazard: np.ndarray, bins: int) -> np.ndarray:
    """P(at least one BM in bins [i, i+bins)) for every start index i with a full window."""
    log_surv = np.concatenate([[0.0], np.cumsum(np.log1p(-np.clip(hazard, 0.0, 1 - 1e-12)))])
    n = len(hazard) - bins + 1
    if n <= 0:
        return np.empty(0)
    return 1.0 - np.exp(log_surv[bins:bins + n] - log_surv[:n])


@dataclass
class AlertRule:
    threshold: float
    window_minutes: int


def forecast(model: Model, events: Sequence[Event], now: float, tz: ZoneInfo,
             rules: dict[str, AlertRule], horizon_hours: float = 24.0) -> dict:
    """
    Assuming nothing new is logged, find the first moment (from now, in 5-minute
    steps) at which each alert rule's probability crosses its threshold.
    """
    max_bins = max(r.window_minutes for r in rules.values()) // 5
    steps = int(horizon_hours * 3600 // BIN_SECONDS)
    times = now + BIN_SECONDS * np.arange(steps + max_bins, dtype=float)
    h = model.hazard(times, events, tz)
    out: dict = {}
    for name, rule in rules.items():
        p = window_probabilities(h, rule.window_minutes // 5)[: steps + 1]
        hit = np.flatnonzero(p >= rule.threshold) if model.ready else np.empty(0, dtype=int)
        out[name] = {
            "alert_at": float(times[hit[0]]) if len(hit) else None,
            "probability_now": float(p[0]) if len(p) else 0.0,
            "threshold": rule.threshold,
            "window_minutes": rule.window_minutes,
        }
    return out


def curve(model: Model, events: Sequence[Event], now: float, tz: ZoneInfo,
          window_minutes: int = 60, step_minutes: int = 10, horizon_hours: float = 24.0) -> list[tuple[float, float]]:
    """
    Rolling forecast for charting: for each future time t (every `step_minutes`
    from now for `horizon_hours`), P(BM within `window_minutes` of t), assuming
    nothing new is logged. Empty until the model is ready.
    """
    if not model.ready:
        return []
    k = window_minutes // 5
    stride = max(1, step_minutes // 5)
    steps = int(horizon_hours * 3600 // BIN_SECONDS)
    times = now + BIN_SECONDS * np.arange(steps + k, dtype=float)
    p = window_probabilities(model.hazard(times, events, tz), k)[: steps + 1]
    return [(float(times[i]), float(p[i])) for i in range(0, len(p), stride)]
