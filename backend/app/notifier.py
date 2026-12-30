import json
import logging
import os
import re
import urllib.error
import urllib.request
from collections import Counter, defaultdict
from datetime import datetime, timezone
from typing import Any

from app import db

logger = logging.getLogger(__name__)


def _post_webhook(payload: dict[str, Any]) -> bool:
    webhook_url = os.getenv("DISCORD_WEBHOOK_URL", "")
    if not webhook_url:
        return False
    request = urllib.request.Request(
        webhook_url,
        data=json.dumps(payload).encode("utf-8"),
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    try:
        with urllib.request.urlopen(request, timeout=5) as response:
            if not 200 <= response.status < 300:
                raise RuntimeError(f"Discord webhook returned HTTP {response.status}")
    except (urllib.error.URLError, TimeoutError) as exc:
        logger.exception("Discord webhook delivery failed")
        raise RuntimeError("Discord webhook delivery failed") from exc
    return True


def notify_risk_event(device_name: str, event: dict[str, Any]) -> bool:
    if event["risk_level"] not in {"medium", "high"}:
        return False
    device_id = event["device_id"]
    if db.was_recently_alerted(device_id, event["content"]):
        return False
    category, _, _rule = (event.get("matched_rule") or "unclassified").partition(":")
    payload = {
        "embeds": [
            {
                "title": f"{event['risk_level'].title()} safety alert",
                "color": 15158332 if event["risk_level"] == "high" else 16753920,
                "fields": [
                    {"name": "Device", "value": device_name, "inline": True},
                    {"name": "Time", "value": event["timestamp"], "inline": True},
                    {"name": "Source", "value": event["source"], "inline": True},
                    {"name": "Category", "value": category, "inline": True},
                    {"name": "Snippet", "value": event["content"][:500] or "(empty)", "inline": False},
                ],
            }
        ]
    }
    if _post_webhook(payload):
        db.record_alert(event["event_id"])
        return True
    return False


def send_daily_summary() -> bool:
    rows = db.daily_events()
    by_device: dict[str, list[dict[str, Any]]] = defaultdict(list)
    for row in rows:
        by_device[row["display_name"]].append(row)

    summary_lines = []
    for device_name, device_rows in sorted(by_device.items()):
        top_items: Counter[str] = Counter()
        for row in device_rows:
            if row["source"] == "browser_url":
                match = re.search(r"https?://([^/?#]+)", row["content"])
                if match:
                    top_items[f"Domain: {match.group(1)}"] += 1
                query = re.search(r"[?&]q=([^&#]+)", row["content"])
                if query:
                    top_items[f"Search: {query.group(1)[:100]}"] += 1
            elif row["source"] == "search_query":
                top_items[f"Search: {row['content'][:100]}"] += 1
            elif row["source"] == "youtube_video":
                top_items[f"YouTube: {row['title'] or row['content'][:100]}"] += 1
        entries = [f"{item} ({count})" for item, count in top_items.most_common(5)]
        summary_lines.append(f"**{device_name}**\n" + ("\n".join(entries) or "No browsing activity"))

    body = "\n\n".join(summary_lines) or "No events received in the last 24 hours."
    sent = _post_webhook(
        {
            "embeds": [
                {
                    "title": "Daily family safety summary",
                    "description": body[:4000],
                    "timestamp": datetime.now(timezone.utc).isoformat(),
                }
            ]
        }
    )
    return sent


def send_stale_device_alert(device: dict[str, str]) -> bool:
    alert_key = f"stale:{device['device_id']}"
    if db.was_recently_sent(alert_key, within_minutes=360):
        return False
    sent = _post_webhook(
        {
            "embeds": [
                {
                    "title": "Device has stopped reporting",
                    "description": (
                        f"{device['display_name']} ({device['device_id']}) last reported "
                        f"at {device['last_seen_at']}."
                    ),
                    "color": 15158332,
                }
            ]
        }
    )
    if sent:
        db.record_alert(alert_key)
    return sent
