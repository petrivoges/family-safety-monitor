import hmac
import json
import os
from dataclasses import dataclass

from fastapi import HTTPException, status


@dataclass(frozen=True)
class Device:
    device_id: str
    token: str


def load_device_tokens() -> dict[str, str]:
    raw = os.getenv("DEVICE_TOKENS_JSON", "{}")
    try:
        tokens = json.loads(raw)
    except json.JSONDecodeError as exc:
        raise RuntimeError("DEVICE_TOKENS_JSON must contain valid JSON") from exc
    if not isinstance(tokens, dict) or any(
        not isinstance(device_id, str)
        or not device_id
        or not isinstance(token, str)
        or not token
        for device_id, token in tokens.items()
    ):
        raise RuntimeError("DEVICE_TOKENS_JSON must map device IDs to non-empty tokens")
    if not tokens:
        raise RuntimeError("DEVICE_TOKENS_JSON must configure at least one device token")
    return tokens


def authenticate(authorization: str | None) -> Device:
    if not authorization:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Missing bearer token")
    scheme, _, supplied_token = authorization.partition(" ")
    if scheme.lower() != "bearer" or not supplied_token:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid bearer token")

    for device_id, configured_token in load_device_tokens().items():
        if hmac.compare_digest(supplied_token, configured_token):
            return Device(device_id=device_id, token=configured_token)
    raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid bearer token")


def authenticate_admin(authorization: str | None) -> None:
    expected = os.getenv("ADMIN_TOKEN", "")
    scheme, _, supplied_token = (authorization or "").partition(" ")
    if not expected or scheme.lower() != "bearer" or not hmac.compare_digest(supplied_token, expected):
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid admin token")
