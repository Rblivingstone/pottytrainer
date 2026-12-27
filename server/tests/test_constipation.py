import uuid
from datetime import datetime, timedelta

from app import constipation as c
from app.db import Event

from .sim import TZ, add_cleanout, simulate

DAY = 86400.0
START = datetime(2026, 9, 1, tzinfo=TZ)


def days_in(n: float) -> float:
    return (START + timedelta(days=n)).timestamp()


def without_bms(events, after: float):
    return [e for e in events if not (e.type in ("bowel_movement", "accident_bm") and e.occurred_at >= after)]


def test_quiet_for_a_normal_child():
    events = simulate(days=40, seed=11)
    for d in range(16, 40):
        a = c.assess(events, days_in(d) + 0.75 * DAY)
        assert not a.recommend, (d, a)


def test_three_days_without_a_bm():
    events = without_bms(simulate(days=40, seed=12), after=days_in(36))
    assert not c.assess(events, days_in(37) + 0.75 * DAY).recommend  # 1-2 days: normal variation
    a = c.assess(events, days_in(39) + 0.75 * DAY)
    assert a.recommend
    assert any(r.startswith("No bowel movement for 4 days") for r in a.reasons)
    assert any("Fewer bowel movements than usual" in r for r in a.reasons)
    # The key stays the same until the next BM, so phones notify once (plus a daily reminder).
    later = c.assess(events, days_in(39) + 0.9 * DAY)
    assert later.key == a.key


def test_overflow_accidents_with_few_bms():
    events = without_bms(simulate(days=40, seed=13), after=days_in(33))
    # Small, frequent poop accidents and only a couple of real BMs: typical of overflow soiling.
    events += [Event(str(uuid.uuid4()), "accident_bm", days_in(d) + h * 3600) for d, h in
               [(34, 10), (35, 15), (37, 11), (38, 16)]]
    a = c.assess(sorted(events, key=lambda e: e.occurred_at), days_in(39) + 0.75 * DAY)
    assert a.recommend
    assert any("poop accidents" in r for r in a.reasons)


def test_silent_when_nobody_is_logging():
    events = without_bms(simulate(days=40, seed=14), after=days_in(36))
    gone = [e for e in events if e.occurred_at < days_in(36)]
    assert not c.assess(gone, days_in(39) + 0.75 * DAY).recommend


def test_silent_during_and_after_a_cleanout():
    events, t_start, t_end = add_cleanout(simulate(days=40, seed=15), day=30)
    for t in (t_start + DAY, t_end + 2 * DAY, t_end + 6 * DAY):
        assert not c.assess([e for e in events if e.occurred_at <= t], t).recommend


def test_silent_without_enough_history():
    events = without_bms(simulate(days=10, seed=16), after=days_in(5))
    assert not c.assess(events, days_in(9) + 0.75 * DAY).recommend
