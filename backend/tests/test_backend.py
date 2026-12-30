import json

import pytest
from fastapi.testclient import TestClient
from fastapi import HTTPException

from app.auth import authenticate
from app.classifier import classify, load_rules
from app.main import app


def test_authentication_requires_a_valid_device_token(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("DEVICE_TOKENS_JSON", json.dumps({"device-1": "correct-token"}))

    assert authenticate("Bearer correct-token").device_id == "device-1"
    with pytest.raises(HTTPException) as missing:
        authenticate(None)
    assert missing.value.status_code == 401
    with pytest.raises(HTTPException) as invalid:
        authenticate("Bearer wrong-token")
    assert invalid.value.status_code == 401


def test_classifier_loads_configurable_rules(tmp_path) -> None:
    rules_file = tmp_path / "rules.json"
    rules_file.write_text(
        json.dumps(
            {
                "bullying": [
                    {
                        "id": "threat",
                        "risk_level": "high",
                        "patterns": [r"\bthreat\b"],
                    }
                ]
            }
        ),
        encoding="utf-8",
    )
    rules = load_rules(rules_file)

    assert classify({"title": "", "content": "a THREAT"}, rules).risk_level == "high"
    assert classify({"title": "", "content": "ordinary"}, rules).risk_level == "none"


def test_event_ingestion_is_idempotent_and_scoped_to_device(
    tmp_path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("DATABASE_PATH", str(tmp_path / "events.db"))
    monkeypatch.setenv("DEVICE_TOKENS_JSON", json.dumps({"device-1": "correct-token"}))
    monkeypatch.setenv("DEVICE_LABELS_JSON", json.dumps({"device-1": "Test device"}))
    monkeypatch.delenv("DISCORD_WEBHOOK_URL", raising=False)

    payload = {
        "device_id": "device-1",
        "sent_at": "2026-12-30T19:00:00Z",
        "events": [
            {
                "event_id": "event-1",
                "timestamp": "2026-12-30T18:59:12Z",
                "source": "browser_url",
                "package_name": "com.android.chrome",
                "title": "Page",
                "content": "https://example.com",
                "metadata": {},
            }
        ],
    }

    with TestClient(app) as client:
        headers = {"Authorization": "Bearer correct-token"}
        first = client.post("/api/v1/events", headers=headers, json=payload)
        second = client.post("/api/v1/events", headers=headers, json=payload)
        mismatch = client.post(
            "/api/v1/events",
            headers=headers,
            json={**payload, "device_id": "device-2"},
        )
        listed = client.get("/api/v1/events", headers=headers)

    assert first.status_code == 200
    assert first.json() == {"accepted": 1, "duplicates": 0}
    assert second.status_code == 200
    assert second.json() == {"accepted": 0, "duplicates": 1}
    assert mismatch.status_code == 403
    assert len(listed.json()) == 1
