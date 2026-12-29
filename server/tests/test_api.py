import uuid
from datetime import datetime, timedelta, timezone
from zoneinfo import ZoneInfo

import pytest
from fastapi.testclient import TestClient

from app.config import Settings
from app.main import create_app

from .sim import simulate

TOKEN = "t" * 40


@pytest.fixture
def client(tmp_path):
    s = Settings(api_token=TOKEN, db_path=str(tmp_path / "db.sqlite"), timezone=ZoneInfo("America/New_York"),
                 high_threshold=0.95, high_window_min=15, likely_threshold=0.8, likely_window_min=60,
                 min_bowel_movements=10)
    c = TestClient(create_app(s))
    c.headers["Authorization"] = f"Bearer {TOKEN}"
    return c


def put(client, kind, when, eid=None):
    eid = eid or str(uuid.uuid4())
    return client.put(f"/v1/events/{eid}", json={"type": kind, "occurred_at": when.isoformat()})


def test_auth_required(client):
    assert client.get("/healthz").status_code == 200
    assert client.get("/v1/events", headers={"Authorization": "Bearer nope"}).status_code == 401
    assert client.get("/v1/events", headers={"Authorization": ""}).status_code == 401


def test_event_crud_is_idempotent(client):
    now = datetime.now(timezone.utc)
    eid = str(uuid.uuid4())
    assert put(client, "meal_large", now, eid).status_code == 201
    assert put(client, "meal_large", now, eid).status_code == 200  # retry: no duplicate
    assert put(client, "snack", now, eid).json()["type"] == "snack"  # update
    events = client.get("/v1/events").json()
    assert len(events) == 1 and events[0]["id"] == eid
    assert client.delete(f"/v1/events/{eid}").status_code == 204
    assert client.delete(f"/v1/events/{eid}").status_code == 204
    assert client.get("/v1/events").json() == []


def test_validation(client):
    now = datetime.now(timezone.utc)
    assert put(client, "pizza", now).status_code == 422
    assert put(client, "snack", now + timedelta(hours=1)).status_code == 422
    r = client.put(f"/v1/events/{uuid.uuid4()}", json={"type": "snack", "occurred_at": "2026-01-01T10:00:00"})
    assert r.status_code == 422  # timezone required
    assert client.put("/v1/events/not-a-uuid", json={"type": "snack", "occurred_at": now.isoformat()}).status_code == 422


def test_forecast_lifecycle(client):
    f = client.get("/v1/forecast").json()
    assert f["model_ready"] is False and f["high"]["alert_at"] is None
    assert f["curve"] == {"window_minutes": 60, "points": []}

    # Load 60 days of simulated history ending now.
    start = datetime.now(timezone.utc) - timedelta(days=61)
    for e in simulate(days=60, seed=5, start=start.astimezone(ZoneInfo("America/New_York"))):
        put(client, e.type, datetime.fromtimestamp(e.occurred_at, timezone.utc), e.id)
    f = client.get("/v1/forecast").json()
    assert f["model_ready"] is True
    assert f["high"]["window_minutes"] == 15 and f["likely"]["window_minutes"] == 60
    assert 0 <= f["likely"]["probability_now"] <= 1
    pts = f["curve"]["points"]
    assert len(pts) == 145 and pts[0]["p"] == pytest.approx(f["likely"]["probability_now"], abs=1e-3)
    info = client.get("/v1/model").json()
    assert info["ready"] and "food_peak_30m" in info["coefficients"]


def test_pairing(client, monkeypatch):
    anon = {"Authorization": ""}
    # Issuing a code needs the token; redeeming one doesn't.
    assert client.post("/v1/pairing-code", headers={"Authorization": "Bearer nope"}).status_code == 401
    assert client.post("/v1/pair", json={"code": "00000000"}, headers=anon).status_code == 403

    code = client.post("/v1/pairing-code").json()["code"]
    assert len(code) == 8 and code.isdigit()
    r = client.post("/v1/pair", json={"code": f"{code[:4]} {code[4:]}"}, headers=anon)
    assert r.status_code == 200 and r.json() == {"token": TOKEN}
    # Single use.
    assert client.post("/v1/pair", json={"code": code}, headers=anon).status_code == 403

    # Five wrong guesses cancel the code.
    code = client.post("/v1/pairing-code").json()["code"]
    wrong = f"{(int(code) + 1) % 10**8:08d}"
    for _ in range(5):
        assert client.post("/v1/pair", json={"code": wrong}, headers=anon).status_code == 403
    assert client.post("/v1/pair", json={"code": code}, headers=anon).status_code == 403

    # Codes expire after 10 minutes.
    import app.main as main_mod
    code = client.post("/v1/pairing-code").json()["code"]
    real = main_mod.time.time
    monkeypatch.setattr(main_mod.time, "time", lambda: real() + 601)
    assert client.post("/v1/pair", json={"code": code}, headers=anon).status_code == 403


def test_forecast_reports_last_bowel_movement(client):
    assert client.get("/v1/forecast").json()["last_bowel_movement_at"] is None
    when = datetime.now(timezone.utc) - timedelta(hours=2)
    put(client, "bowel_movement", when)
    put(client, "meal_large", when + timedelta(hours=1))
    got = client.get("/v1/forecast").json()["last_bowel_movement_at"]
    assert abs(datetime.fromisoformat(got) - when) < timedelta(seconds=1)


def test_pee_and_accidents(client):
    now = datetime.now(timezone.utc)
    for kind in ("urination", "accident_urine", "accident_bm"):
        assert put(client, kind, now - timedelta(minutes=5)).status_code == 201
    assert put(client, "accident_other", now).status_code == 422
    kinds = {e["type"] for e in client.get("/v1/events").json()}
    assert kinds == {"urination", "accident_urine", "accident_bm"}
    # A poop accident is a bowel movement as far as alerts are concerned.
    got = client.get("/v1/forecast").json()["last_bowel_movement_at"]
    assert abs(datetime.fromisoformat(got) - (now - timedelta(minutes=5))) < timedelta(seconds=1)


def test_retroactive_edit(client):
    eid = str(uuid.uuid4())
    now = datetime.now(timezone.utc)
    assert put(client, "urination", now, eid).status_code == 201
    earlier = now - timedelta(days=30)
    r = put(client, "accident_urine", earlier, eid)
    assert r.status_code == 200
    # Paging back through old history finds the edited entry.
    page = client.get("/v1/events", params={"until": (now - timedelta(days=7)).isoformat(), "limit": 50}).json()
    assert [(e["id"], e["type"]) for e in page] == [(eid, "accident_urine")]


def test_cleanout_pauses_alerts(client):
    tz = ZoneInfo("America/New_York")
    start = datetime.now(timezone.utc) - timedelta(days=61)
    for e in simulate(days=60, seed=5, start=start.astimezone(tz)):
        put(client, e.type, datetime.fromtimestamp(e.occurred_at, timezone.utc), e.id)
    now = datetime.now(timezone.utc)
    f = client.get("/v1/forecast").json()
    assert f["paused"] is None and f["curve"]["points"]

    put(client, "cleanout_start", now - timedelta(hours=3))
    put(client, "laxative", now - timedelta(hours=3))
    put(client, "bowel_movement", now - timedelta(hours=1))
    f = client.get("/v1/forecast").json()
    assert f["paused"] == "cleanout" and f["paused_until"] is None
    assert f["high"]["alert_at"] is None and f["likely"]["alert_at"] is None and f["curve"]["points"] == []
    assert f["model_ready"] is True  # older apps just see no alerts

    end = now - timedelta(minutes=30)
    put(client, "cleanout_end", end)
    f = client.get("/v1/forecast").json()
    assert f["paused"] == "settling"
    assert abs(datetime.fromisoformat(f["paused_until"]) - (end + timedelta(hours=72))) < timedelta(seconds=1)
    assert f["curve"]["points"] == []

    put(client, "bowel_movement", now - timedelta(minutes=10))  # first BM after the clean-out
    f = client.get("/v1/forecast").json()
    assert f["paused"] is None and f["curve"]["points"]
    kinds = {e["type"] for e in client.get("/v1/events", params={"since": (now - timedelta(hours=4)).isoformat()}).json()}
    assert {"cleanout_start", "cleanout_end", "laxative"} <= kinds


def test_constipation_advice_in_forecast(client):
    tz = ZoneInfo("America/New_York")
    start = datetime.now(timezone.utc) - timedelta(days=40)
    cutoff = datetime.now(timezone.utc) - timedelta(days=4)
    for e in simulate(days=40, seed=12, start=start.astimezone(tz)):
        when = datetime.fromtimestamp(e.occurred_at, timezone.utc)
        if when > datetime.now(timezone.utc) or (e.type == "bowel_movement" and when > cutoff):
            continue
        put(client, e.type, when, e.id)
    put(client, "urination", datetime.now(timezone.utc) - timedelta(minutes=5))
    got = client.get("/v1/forecast").json()["constipation"]
    assert got["recommend"] is True and got["key"] and got["reasons"]

    # Starting a clean-out silences it.
    put(client, "cleanout_start", datetime.now(timezone.utc) - timedelta(minutes=1))
    assert client.get("/v1/forecast").json()["constipation"]["recommend"] is False


def test_constipation_check_can_be_turned_off(tmp_path):
    s = Settings(api_token=TOKEN, db_path=str(tmp_path / "db.sqlite"), timezone=ZoneInfo("UTC"),
                 high_threshold=0.95, high_window_min=15, likely_threshold=0.8, likely_window_min=60,
                 min_bowel_movements=10, constipation_check=False)
    c = TestClient(create_app(s))
    c.headers["Authorization"] = f"Bearer {TOKEN}"
    assert c.get("/v1/forecast").json()["constipation"] is None
