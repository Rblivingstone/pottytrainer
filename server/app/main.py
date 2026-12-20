"""Potty Trainer API: stores logged events and serves bowel-movement forecasts."""
from __future__ import annotations

import hmac
import threading
import time
import uuid
from datetime import datetime, timedelta, timezone
from typing import Literal

from fastapi import Depends, FastAPI, HTTPException, Query, Response, status
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from pydantic import AwareDatetime, BaseModel

from . import model as m
from .config import Settings
from .db import Database, Event

EventType = Literal["meal_small", "meal_medium", "meal_large", "snack", "drink", "bowel_movement"]
assert set(EventType.__args__) == set(m.EVENT_TYPES)  # type: ignore[attr-defined]

MAX_FUTURE = timedelta(minutes=10)


class EventIn(BaseModel):
    type: EventType
    occurred_at: AwareDatetime


class EventOut(BaseModel):
    id: uuid.UUID
    type: EventType
    occurred_at: datetime


class AlertOut(BaseModel):
    alert_at: datetime | None
    window_minutes: int
    threshold: float
    probability_now: float


class CurvePoint(BaseModel):
    at: datetime
    p: float


class CurveOut(BaseModel):
    """P(BM within `window_minutes` of each time), for the next 24 h."""
    window_minutes: int
    points: list[CurvePoint]


class ForecastOut(BaseModel):
    generated_at: datetime
    model_ready: bool
    high: AlertOut    # audible: likely BM within ~15 min
    likely: AlertOut  # silent: likely BM within ~60 min
    curve: CurveOut


def _dt(ts: float) -> datetime:
    return datetime.fromtimestamp(ts, timezone.utc)


def _out(e: Event) -> EventOut:
    return EventOut(id=uuid.UUID(e.id), type=e.type, occurred_at=_dt(e.occurred_at))  # type: ignore[arg-type]


def create_app(settings: Settings | None = None) -> FastAPI:
    settings = settings or Settings.from_env()
    db = Database(settings.db_path)
    bearer = HTTPBearer(auto_error=False)

    cache_lock = threading.Lock()
    cache: dict[str, object] = {"revision": None, "model": None}

    def current_model(events: list[Event]) -> m.Model:
        rev = db.revision()
        with cache_lock:
            if cache["revision"] != rev:
                cache["model"] = m.train(events, settings.timezone, settings.min_bowel_movements)
                cache["revision"] = rev
            return cache["model"]  # type: ignore[return-value]

    def require_token(creds: HTTPAuthorizationCredentials | None = Depends(bearer)) -> None:
        if creds is None or not hmac.compare_digest(creds.credentials.encode(), settings.api_token.encode()):
            raise HTTPException(status.HTTP_401_UNAUTHORIZED, "Invalid or missing token",
                                headers={"WWW-Authenticate": "Bearer"})

    app = FastAPI(title="Potty Trainer API", version="1.0", docs_url=None, redoc_url=None, openapi_url=None)
    auth = [Depends(require_token)]

    @app.get("/healthz")
    def healthz() -> dict:
        return {"ok": True}

    @app.put("/v1/events/{event_id}", response_model=EventOut, dependencies=auth)
    def put_event(event_id: uuid.UUID, body: EventIn, response: Response) -> EventOut:
        """Idempotent create/update. The client generates the UUID so offline retries never duplicate."""
        if body.occurred_at > datetime.now(timezone.utc) + MAX_FUTURE:
            raise HTTPException(status.HTTP_422_UNPROCESSABLE_CONTENT, "occurred_at is in the future")
        e = Event(str(event_id), body.type, body.occurred_at.timestamp())
        if db.upsert(e):
            response.status_code = status.HTTP_201_CREATED
        return _out(e)

    @app.delete("/v1/events/{event_id}", status_code=status.HTTP_204_NO_CONTENT, dependencies=auth)
    def delete_event(event_id: uuid.UUID) -> Response:
        db.delete(str(event_id))
        return Response(status_code=status.HTTP_204_NO_CONTENT)

    @app.get("/v1/events", response_model=list[EventOut], dependencies=auth)
    def list_events(
        since: AwareDatetime | None = None,
        until: AwareDatetime | None = None,
        limit: int = Query(200, ge=1, le=10000),
    ) -> list[EventOut]:
        """Newest first."""
        events = db.list(
            since=since.timestamp() if since else None,
            until=until.timestamp() if until else None,
            limit=limit,
            newest_first=True,
        )
        return [_out(e) for e in events]

    @app.get("/v1/forecast", response_model=ForecastOut, dependencies=auth)
    def get_forecast() -> ForecastOut:
        now = time.time()
        events = db.list()
        model = current_model(events)
        rules = {
            "high": m.AlertRule(settings.high_threshold, settings.high_window_min),
            "likely": m.AlertRule(settings.likely_threshold, settings.likely_window_min),
        }
        f = m.forecast(model, events, now, settings.timezone, rules)

        def alert(d: dict) -> AlertOut:
            return AlertOut(
                alert_at=_dt(d["alert_at"]) if d["alert_at"] is not None else None,
                window_minutes=d["window_minutes"],
                threshold=d["threshold"],
                probability_now=round(d["probability_now"], 4),
            )

        window = settings.likely_window_min
        points = m.curve(model, events, now, settings.timezone, window_minutes=window)
        curve = CurveOut(
            window_minutes=window,
            points=[CurvePoint(at=_dt(t), p=round(p, 4)) for t, p in points],
        )
        return ForecastOut(generated_at=_dt(now), model_ready=model.ready,
                           high=alert(f["high"]), likely=alert(f["likely"]), curve=curve)

    @app.get("/v1/model", dependencies=auth)
    def get_model() -> dict:
        return current_model(db.list()).describe()

    return app


def app_factory() -> FastAPI:  # used by uvicorn --factory
    return create_app()
