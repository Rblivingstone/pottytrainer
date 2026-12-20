"""Tiny SQLite event store. One table, one writer, no ORM."""
from __future__ import annotations

import sqlite3
import threading
import time
from dataclasses import dataclass

SCHEMA = """
CREATE TABLE IF NOT EXISTS events (
    id          TEXT PRIMARY KEY,          -- client-generated UUID (idempotent writes)
    type        TEXT NOT NULL,
    occurred_at REAL NOT NULL,             -- unix epoch seconds, UTC
    created_at  REAL NOT NULL,
    updated_at  REAL NOT NULL
);
CREATE INDEX IF NOT EXISTS events_occurred_at ON events (occurred_at);
CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT NOT NULL);
"""


@dataclass(frozen=True)
class Event:
    id: str
    type: str
    occurred_at: float


class Database:
    def __init__(self, path: str):
        self._conn = sqlite3.connect(path, check_same_thread=False, isolation_level=None)
        self._lock = threading.Lock()
        with self._lock:
            self._conn.execute("PRAGMA journal_mode=WAL")
            self._conn.execute("PRAGMA synchronous=NORMAL")
            self._conn.executescript(SCHEMA)

    def _bump_revision(self) -> None:
        self._conn.execute(
            "INSERT INTO meta (key, value) VALUES ('revision', '1') "
            "ON CONFLICT(key) DO UPDATE SET value = CAST(value AS INTEGER) + 1"
        )

    def revision(self) -> int:
        with self._lock:
            row = self._conn.execute("SELECT value FROM meta WHERE key = 'revision'").fetchone()
        return int(row[0]) if row else 0

    def upsert(self, event: Event) -> bool:
        """Insert or update an event. Returns True when it was newly created."""
        now = time.time()
        with self._lock:
            self._conn.execute("BEGIN")
            try:
                existed = self._conn.execute(
                    "SELECT 1 FROM events WHERE id = ?", (event.id,)
                ).fetchone() is not None
                self._conn.execute(
                    "INSERT INTO events (id, type, occurred_at, created_at, updated_at) "
                    "VALUES (?, ?, ?, ?, ?) "
                    "ON CONFLICT(id) DO UPDATE SET type = excluded.type, "
                    "occurred_at = excluded.occurred_at, updated_at = excluded.updated_at",
                    (event.id, event.type, event.occurred_at, now, now),
                )
                self._bump_revision()
                self._conn.execute("COMMIT")
            except Exception:
                self._conn.execute("ROLLBACK")
                raise
        return not existed

    def delete(self, event_id: str) -> None:
        with self._lock:
            self._conn.execute("BEGIN")
            cur = self._conn.execute("DELETE FROM events WHERE id = ?", (event_id,))
            if cur.rowcount:
                self._bump_revision()
            self._conn.execute("COMMIT")

    def list(self, since: float | None = None, until: float | None = None,
             limit: int | None = None, newest_first: bool = False) -> list[Event]:
        sql = "SELECT id, type, occurred_at FROM events WHERE 1=1"
        args: list[object] = []
        if since is not None:
            sql += " AND occurred_at >= ?"
            args.append(since)
        if until is not None:
            sql += " AND occurred_at < ?"
            args.append(until)
        sql += " ORDER BY occurred_at " + ("DESC" if newest_first else "ASC")
        if limit is not None:
            sql += " LIMIT ?"
            args.append(limit)
        with self._lock:
            rows = self._conn.execute(sql, args).fetchall()
        return [Event(*r) for r in rows]

    def backup(self, dest_path: str) -> None:
        with self._lock:
            dest = sqlite3.connect(dest_path)
            with dest:
                self._conn.backup(dest)
            dest.close()
