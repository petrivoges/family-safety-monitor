import hashlib
import os
import sqlite3
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Any


def _database_path() -> str:
    return os.getenv("DATABASE_PATH", "/data/monitor.db")


def connect() -> sqlite3.Connection:
    path = _database_path()
    if path != ":memory:":
        Path(path).parent.mkdir(parents=True, exist_ok=True)
    connection = sqlite3.connect(path, timeout=10)
    connection.row_factory = sqlite3.Row
    return connection


def initialize() -> None:
    with connect() as connection:
        connection.executescript(
            """
            PRAGMA journal_mode=WAL;
            CREATE TABLE IF NOT EXISTS devices (
                device_id TEXT PRIMARY KEY,
                display_name TEXT NOT NULL,
                token_hash TEXT NOT NULL,
                last_seen_at TEXT NOT NULL
            );
            CREATE TABLE IF NOT EXISTS events (
                event_id TEXT PRIMARY KEY,
                device_id TEXT NOT NULL REFERENCES devices(device_id),
                timestamp TEXT NOT NULL,
                source TEXT NOT NULL,
                package_name TEXT NOT NULL,
                title TEXT NOT NULL,
                content TEXT NOT NULL,
                risk_level TEXT NOT NULL,
                matched_rule TEXT,
                created_at TEXT NOT NULL
            );
            CREATE INDEX IF NOT EXISTS events_device_time
                ON events(device_id, timestamp DESC);
            CREATE TABLE IF NOT EXISTS alerts (
                alert_id INTEGER PRIMARY KEY AUTOINCREMENT,
                event_id TEXT NOT NULL,
                sent_at TEXT NOT NULL,
                channel TEXT NOT NULL
            );
            CREATE INDEX IF NOT EXISTS alerts_event_sent
                ON alerts(event_id, sent_at DESC);
            """
        )


def insert_events(
    *,
    device_id: str,
    token: str,
    display_name: str,
    events: list[dict[str, Any]],
) -> tuple[int, int, list[dict[str, Any]]]:
    now = datetime.now(timezone.utc).isoformat()
    accepted: list[dict[str, Any]] = []
    duplicates = 0
    with connect() as connection:
        connection.execute(
            """
            INSERT INTO devices (device_id, display_name, token_hash, last_seen_at)
            VALUES (?, ?, ?, ?)
            ON CONFLICT(device_id) DO UPDATE SET
                display_name = excluded.display_name,
                token_hash = excluded.token_hash,
                last_seen_at = excluded.last_seen_at
            """,
            (device_id, display_name, hashlib.sha256(token.encode()).hexdigest(), now),
        )
        for event in events:
            cursor = connection.execute(
                """
                INSERT OR IGNORE INTO events (
                    event_id, device_id, timestamp, source, package_name, title,
                    content, risk_level, matched_rule, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    event["event_id"],
                    device_id,
                    event["timestamp"],
                    event["source"],
                    event["package_name"],
                    event["title"],
                    event["content"],
                    event["risk_level"],
                    event["matched_rule"],
                    now,
                ),
            )
            if cursor.rowcount:
                accepted.append(event)
            else:
                duplicates += 1
    return len(accepted), duplicates, accepted


def list_events(device_id: str, limit: int = 100) -> list[dict[str, Any]]:
    with connect() as connection:
        rows = connection.execute(
            """
            SELECT event_id, timestamp, source, package_name, title, content,
                   risk_level, matched_rule, created_at
            FROM events WHERE device_id = ?
            ORDER BY timestamp DESC LIMIT ?
            """,
            (device_id, limit),
        ).fetchall()
    return [dict(row) for row in rows]


def record_alert(event_id: str, channel: str = "discord") -> None:
    with connect() as connection:
        connection.execute(
            "INSERT INTO alerts (event_id, sent_at, channel) VALUES (?, ?, ?)",
            (event_id, datetime.now(timezone.utc).isoformat(), channel),
        )


def was_recently_alerted(device_id: str, content: str, within_minutes: int = 15) -> bool:
    cutoff = (datetime.now(timezone.utc) - timedelta(minutes=within_minutes)).isoformat()
    with connect() as connection:
        row = connection.execute(
            """
            SELECT 1 FROM alerts a
            JOIN events e ON e.event_id = a.event_id
            WHERE e.device_id = ? AND e.content = ? AND a.sent_at >= ?
            LIMIT 1
            """,
            (device_id, content, cutoff),
        ).fetchone()
    return row is not None


def was_recently_sent(event_id: str, within_minutes: int) -> bool:
    cutoff = (datetime.now(timezone.utc) - timedelta(minutes=within_minutes)).isoformat()
    with connect() as connection:
        row = connection.execute(
            "SELECT 1 FROM alerts WHERE event_id = ? AND sent_at >= ? LIMIT 1",
            (event_id, cutoff),
        ).fetchone()
    return row is not None


def daily_events() -> list[dict[str, Any]]:
    cutoff = (datetime.now(timezone.utc) - timedelta(days=1)).isoformat()
    with connect() as connection:
        rows = connection.execute(
            """
            SELECT e.device_id, d.display_name, e.timestamp, e.source,
                   e.package_name, e.title, e.content
            FROM events e JOIN devices d ON d.device_id = e.device_id
            WHERE e.timestamp >= ? AND e.source != 'heartbeat'
            ORDER BY e.timestamp DESC
            """,
            (cutoff,),
        ).fetchall()
    return [dict(row) for row in rows]


def stale_devices(hours: int = 6) -> list[dict[str, str]]:
    cutoff = (datetime.now(timezone.utc) - timedelta(hours=hours)).isoformat()
    with connect() as connection:
        rows = connection.execute(
            """
            SELECT device_id, display_name, last_seen_at
            FROM devices WHERE last_seen_at < ?
            """,
            (cutoff,),
        ).fetchall()
    return [dict(row) for row in rows]


def prune_events(days: int = 30) -> int:
    cutoff = (datetime.now(timezone.utc) - timedelta(days=days)).isoformat()
    with connect() as connection:
        cursor = connection.execute("DELETE FROM events WHERE timestamp < ?", (cutoff,))
    return cursor.rowcount
