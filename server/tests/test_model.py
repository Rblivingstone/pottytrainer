import numpy as np
import pytest

from app import model as m
from app.db import Event

from .sim import TZ, simulate


def auc(scores: np.ndarray, labels: np.ndarray) -> float:
    order = np.argsort(scores)
    ranks = np.empty(len(scores))
    ranks[order] = np.arange(1, len(scores) + 1)
    pos = labels == 1
    return (ranks[pos].sum() - pos.sum() * (pos.sum() + 1) / 2) / (pos.sum() * (~pos).sum())


def test_window_probabilities_math():
    h = np.array([0.1, 0.2, 0.5, 0.0])
    p = m.window_probabilities(h, 2)
    np.testing.assert_allclose(p, [1 - 0.9 * 0.8, 1 - 0.8 * 0.5, 1 - 0.5 * 1.0])
    np.testing.assert_allclose(m.window_probabilities(h, 1), h)


def test_features_use_only_the_past():
    t0 = 1_800_000_000.0
    events = [Event("a", "bowel_movement", t0), Event("b", "meal_large", t0 + 600)]
    X, valid = m.features(np.array([t0, t0 + 600, t0 + 900]), events, TZ)
    assert list(valid) == [False, True, True]          # no BM strictly before t0
    assert X[1, 2] == 0.0                               # meal at t isn't "before" t
    x = 300 / 1800
    assert X[2, 2] == pytest.approx(3.0 * x * np.exp(1 - x))


def test_not_ready_without_enough_data():
    model = m.train(simulate(days=1), TZ, min_bowel_movements=10)
    assert not model.ready
    f = m.forecast(model, [], 1_800_000_000.0, TZ, {"x": m.AlertRule(0.5, 15)})
    assert f["x"]["alert_at"] is None


def test_learns_meal_effect_and_generalises():
    train_ev = simulate(days=60, seed=1)
    model = m.train(train_ev, TZ)
    assert model.ready
    coefs = model.describe()["coefficients"]
    assert coefs["food_peak_30m"] > 0
    assert all(abs(c) < 20 for c in coefs.values()), coefs  # solver converged sensibly

    test_ev = simulate(days=20, seed=2)
    X, y = m.training_rows(test_ev, TZ)
    Z = np.column_stack([np.ones(len(X)), (X - model.mean) / model.scale])
    scores = Z @ model.coef
    assert auc(scores, y) > 0.8


def test_forecast_rises_after_a_big_meal():
    events = simulate(days=60, seed=3)
    model = m.train(events, TZ)
    # Shortly after the last logged BM's day: pick a time 7 hours after the last BM.
    last_bm = max(e.occurred_at for e in events if e.type == "bowel_movement")
    now = last_bm + 7 * 3600
    rules = {"r": m.AlertRule(0.99, 60)}
    before = m.forecast(model, events, now, TZ, rules)["r"]["probability_now"]
    with_meal = events + [Event("x", "meal_large", now - 10 * 60)]
    after = m.forecast(model, with_meal, now, TZ, rules)["r"]["probability_now"]
    assert after > before * 2


def test_forecast_finds_threshold_crossing():
    events = simulate(days=60, seed=4)
    model = m.train(events, TZ)
    last_bm = max(e.occurred_at for e in events if e.type == "bowel_movement")
    now = last_bm + 7 * 3600
    events = events + [Event("x", "meal_large", now)]
    f = m.forecast(model, events, now, TZ, {"r": m.AlertRule(0.3, 60)})["r"]
    assert f["alert_at"] is not None and now <= f["alert_at"] <= now + 3600


def test_calibrated_on_training_data():
    events = simulate(days=60, seed=6)
    model = m.train(events, TZ)
    X, y = m.training_rows(events, TZ)
    Z = np.column_stack([np.ones(len(X)), (X - model.mean) / model.scale])
    p = 1 / (1 + np.exp(-(Z @ model.coef)))
    # Logistic MLE matches the observed event count (up to the L2 shrinkage).
    assert p.sum() == pytest.approx(y.sum(), rel=0.05)


def test_curve_matches_forecast_and_spans_24h():
    events = simulate(days=60, seed=7)
    model = m.train(events, TZ)
    now = max(e.occurred_at for e in events) + 3600
    pts = m.curve(model, events, now, TZ, window_minutes=60, step_minutes=10)
    assert len(pts) == 24 * 6 + 1
    assert pts[0][0] == now and pts[-1][0] == now + 24 * 3600
    assert all(0.0 <= p <= 1.0 for _, p in pts)
    f = m.forecast(model, events, now, TZ, {"r": m.AlertRule(0.8, 60)})["r"]
    assert pts[0][1] == pytest.approx(f["probability_now"])
    assert m.curve(m.Model(ready=False, n_bowel_movements=0), events, now, TZ) == []


def test_accident_bm_counts_as_bowel_movement():
    t0 = 1_700_000_000.0
    events = [Event("a", "accident_bm", t0), Event("b", "urination", t0 + 600), Event("c", "meal_large", t0 + 900)]
    X, valid = m.features([t0 + 3600], events, TZ)
    assert valid[0] and abs(X[0][0] - 1 / 24) < 1e-9  # one hour since the (accident) BM
    sim = simulate(days=20)
    relabelled = [Event(e.id, "accident_bm", e.occurred_at) if e.type == "bowel_movement" and i % 3 == 0 else e
                  for i, e in enumerate(sim)]
    assert m.train(relabelled, TZ).n_bowel_movements == m.train(sim, TZ).n_bowel_movements
