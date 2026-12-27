import numpy as np

from app import model as m
from app.db import Event

from .sim import TZ, add_cleanout, simulate

H = 3600.0
T0 = 1_800_000_000.0


def ev(kind: str, t: float) -> Event:
    return Event(f"{kind}-{t}", kind, t)


def test_pairing_rules():
    events = [
        ev("cleanout_end", T0 - H),             # end with nothing open: ignored
        ev("cleanout_start", T0),
        ev("cleanout_start", T0 + H),           # already open: ignored
        ev("bowel_movement", T0 + 2 * H),
        ev("cleanout_end", T0 + 40 * H),
        ev("bowel_movement", T0 + 70 * H),      # first BM after the end
        ev("cleanout_start", T0 + 200 * H),     # never ended
    ]
    a, b = m.cleanouts(events)
    assert (a.start, a.end, a.ended, a.resume) == (T0, T0 + 40 * H, True, T0 + 70 * H)
    assert (b.start, b.end, b.ended) == (T0 + 200 * H, T0 + 200 * H + m.CLEANOUT_MAX_SECONDS, False)
    assert b.resume == b.end + m.SETTLE_MAX_SECONDS  # no BM afterwards: capped


def test_forgotten_end_closes_after_seven_days():
    events = [ev("cleanout_start", T0), ev("cleanout_end", T0 + 9 * 24 * H)]
    (c,) = m.cleanouts(events)
    assert c.end == T0 + m.CLEANOUT_MAX_SECONDS and not c.ended


def test_pause_state():
    events = [ev("bowel_movement", T0 - 5 * H), ev("cleanout_start", T0), ev("bowel_movement", T0 + H),
              ev("cleanout_end", T0 + 30 * H), ev("bowel_movement", T0 + 50 * H)]
    assert m.pause_state(events, T0 - H) == (None, None)
    assert m.pause_state(events, T0 + 10 * H) == ("cleanout", None)
    assert m.pause_state(events, T0 + 40 * H) == ("settling", T0 + 30 * H + m.SETTLE_MAX_SECONDS)
    assert m.pause_state(events, T0 + 50 * H) == (None, None)  # the first BM afterwards resumes alerts
    # Ongoing, with no end yet: paused until it's ended (or for at most 7 days + settling).
    assert m.pause_state(events[:3], T0 + 100 * H)[0] == "cleanout"


def test_cleanout_is_left_out_of_training():
    base = simulate(days=60, seed=5)
    events, t_start, t_end = add_cleanout(base, day=30)
    (c,) = m.cleanouts(events)
    assert c.start == t_start and c.end == t_end and t_end < c.resume < t_end + m.SETTLE_MAX_SECONDS

    # No training row comes from inside the clean-out or before the first BM after it.
    bms = sorted(e.occurred_at for e in events if e.type in m.BM_TYPES)
    times = bms[0] + m.BIN_SECONDS * np.arange(int((events[-1].occurred_at - bms[0]) // m.BIN_SECONDS))
    excluded = m.excluded_bins(times, [c])
    overlaps = (times + m.BIN_SECONDS > c.start) & (times < c.resume)
    assert (excluded == overlaps).all() and excluded.sum() > 1000
    X, _ = m.training_rows(events, TZ)
    _, valid = m.features(times, events, TZ)
    assert len(X) == (valid & ~excluded).sum()

    # Clean-out BMs don't count towards the model's BM total.
    in_cleanout = sum(1 for e in events if e.type in m.BM_TYPES and c.start <= e.occurred_at < c.resume)
    assert in_cleanout > 20
    assert m.countable_bowel_movements(events) == sum(1 for e in events if e.type in m.BM_TYPES) - in_cleanout


def test_marking_the_cleanout_keeps_the_model_close_to_normal():
    """Recorded clean-out: coefficients stay close to a log without one. Unrecorded: they drift."""
    base = simulate(days=60, seed=6)
    normal = m.train(base, TZ)
    marked, _, _ = add_cleanout(base, day=30)
    unmarked, _, _ = add_cleanout(base, day=30, marked=False)

    def drift(model: m.Model) -> float:
        return float(np.abs(model.coef - normal.coef).max())

    assert drift(m.train(marked, TZ)) < 0.5 * drift(m.train(unmarked, TZ))
    # And predictions on new, normal days are as good as without a clean-out.
    test = simulate(days=20, seed=7)
    X, y = m.training_rows(test, TZ)

    def auc(model: m.Model) -> float:
        s = np.column_stack([np.ones(len(X)), (X - model.mean) / model.scale]) @ model.coef
        pos, neg = s[y == 1], s[y == 0]
        return float((pos[:, None] > neg[None, :]).mean())

    assert auc(m.train(marked, TZ)) > auc(normal) - 0.01
