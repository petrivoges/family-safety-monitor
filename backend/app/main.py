import asyncio
import json
import logging
import os
from contextlib import asynccontextmanager, suppress
from datetime import datetime, timezone
from typing import Any, Literal

from fastapi import FastAPI, Header, HTTPException, Query
from pydantic import BaseModel, Field, field_validator

from app import db, notifier
from app.auth import Device, authenticate, authenticate_admin, load_device_tokens
from app.classifier import classify

logging.basicConfig(level=os.getenv("LOG_LEVEL", "INFO"))
logger = logging.getLogger(__name__)


class EventInput(BaseModel):
    event_id: str = Field(min_length=1, max_length=128)
    timestamp: datetime
    source: Literal[
        "whatsapp_notification",
        "browser_url",
        "search_query",
        "youtube_video",
        "heartbeat",
    ]
    package_name: str = Field(default="", max_length=255)
    title: str = Field(default="", max_length=1000)
    content: str = Field(default="", max_length=10000)
    metadata: dict[str, Any] = Field(default_factory=dict)

    @field_validator("timestamp")
    @classmethod
    def timestamp_must_include_timezone(cls, value: datetime) -> datetime:
        if value.tzinfo is None:
            raise ValueError("timestamp must include a timezone")
        return value.astimezone(timezone.utc)


class EventBatch(BaseModel):
    device_id: str = Field(min_length=1, max_length=128)
    sent_at: datetime
    events: list[EventInput] = Field(min_length=1, max_length=100)

    @field_validator("sent_at")
    @classmethod
    def sent_at_must_include_timezone(cls, value: datetime) -> datetime:
        if value.tzinfo is None:
            raise ValueError("sent_at must include a timezone")
        return value.astimezone(timezone.utc)


def _device_labels() -> dict[str, str]:
    raw = os.getenv("DEVICE_LABELS_JSON", "{}")
    try:
        labels = json.loads(raw)
    except json.JSONDecodeError as exc:
        raise RuntimeError("DEVICE_LABELS_JSON must contain valid JSON") from exc
    if not isinstance(labels, dict) or any(not isinstance(value, str) for value in labels.values()):
        raise RuntimeError("DEVICE_LABELS_JSON must map device IDs to display names")
    return labels


def _device_from_header(authorization: str | None) -> Device:
    return authenticate(authorization)


async def _stale_device_loop() -> None:
    interval = max(60, int(os.getenv("STALE_CHECK_INTERVAL_SECONDS", "3600")))
    while True:
        await asyncio.sleep(interval)
        try:
            for device in db.stale_devices():
                if notifier.send_stale_device_alert(device):
                    logger.info("Sent stale-device alert for %s", device["device_id"])
        except Exception:
            logger.exception("Stale-device check failed")


@asynccontextmanager
async def lifespan(_app: FastAPI):
    load_device_tokens()
    db.initialize()
    task = asyncio.create_task(_stale_device_loop())
    try:
        yield
    finally:
        task.cancel()
        with suppress(asyncio.CancelledError):
            await task


app = FastAPI(title="Family Safety Monitor API", version="1.0.0", lifespan=lifespan)


@app.get("/health")
def health() -> dict[str, str]:
    return {"status": "ok"}


@app.post("/api/v1/events")
async def ingest_events(
    batch: EventBatch,
    authorization: str | None = Header(default=None),
) -> dict[str, int]:
    device = _device_from_header(authorization)
    if batch.device_id != device.device_id:
        raise HTTPException(status_code=403, detail="Token does not match device_id")

    classified_events = []
    for event_model in batch.events:
        event = event_model.model_dump()
        event["timestamp"] = event_model.timestamp.isoformat()
        classification = classify(event)
        event["risk_level"] = classification.risk_level
        event["matched_rule"] = classification.matched_rule
        classified_events.append(event)

    display_name = _device_labels().get(device.device_id, device.device_id)
    accepted, duplicates, new_events = db.insert_events(
        device_id=device.device_id,
        token=device.token,
        display_name=display_name,
        events=classified_events,
    )
    for event in new_events:
        event["device_id"] = device.device_id
        try:
            await asyncio.to_thread(
                notifier.notify_risk_event,
                display_name,
                event,
            )
        except Exception:
            logger.exception("Event stored but alert delivery failed for %s", event["event_id"])
    return {"accepted": accepted, "duplicates": duplicates}


@app.get("/api/v1/events")
def get_events(
    authorization: str | None = Header(default=None),
    limit: int = Query(default=100, ge=1, le=500),
) -> list[dict[str, Any]]:
    device = _device_from_header(authorization)
    return db.list_events(device.device_id, limit)


@app.post("/api/v1/reports/daily")
async def daily_report(authorization: str | None = Header(default=None)) -> dict[str, str]:
    authenticate_admin(authorization)
    sent = await asyncio.to_thread(notifier.send_daily_summary)
    if not sent:
        raise HTTPException(status_code=503, detail="Discord webhook is not configured")
    return {"status": "sent"}


@app.post("/api/v1/admin/prune")
def prune_old_events(authorization: str | None = Header(default=None)) -> dict[str, int]:
    authenticate_admin(authorization)
    return {"deleted": db.prune_events()}
