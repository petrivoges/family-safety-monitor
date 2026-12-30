# Family Safety Monitor — Implementation Plan

## 1. Project Overview
Build a lightweight, self-hosted parental safety monitoring system for Android (starting with a **Samsung Galaxy A26 5G** running Android 15–17, scalable to 3 devices). The system runs alongside **Google Family Link** (which already handles app approvals, bedtime, and locking) and fills the specific visibility gap: proactive parent alerts for **Chrome browsing, Google Search queries, YouTube titles, and incoming WhatsApp notifications**.

### Goals
- Capture events on-device without root access using standard Android APIs.
- Batch and transmit events reliably over HTTPS (Wi-Fi and mobile data) to a backend on **Fly.io**.
- Store recent events in **SQLite** on a persistent Fly.io volume.
- Classify events for safety concerns (keywords/rules first, optional LLM escalation hook) and send concise alerts to a **Discord webhook**.
- Support multiple devices (`device_id` + friendly label) with per-device API tokens.

### Explicit Non-Goals (Do NOT Implement)
- No camera, microphone, screenshot, GPS tracking, SMS/call log dumping, or keylogger features.
- No remote lockscreen or device wipe commands (Family Link handles those).
- No heavy web frontend/dashboard in v1 (Discord webhook alerts + a simple JSON/HTML `/health` and `/events` endpoint are sufficient).

---

## 2. Repository Structure
```text
family-safety-monitor/
├── plan.md
├── backend/
│   ├── app/
│   │   ├── main.py              # FastAPI app & routes
│   │   ├── auth.py              # Bearer token verification per device
│   │   ├── db.py                # SQLite schema & queries
│   │   ├── classifier.py        # Keyword/regex risk rules + optional LLM stub
│   │   └── notifier.py          # Discord webhook sender (with rate-limiting/dedup)
│   ├── requirements.txt
│   ├── Dockerfile
│   ├── fly.toml
│   └── .env.example
└── android-agent/
    ├── app/
    │   └── src/main/
    │       ├── AndroidManifest.xml
    │       ├── java/com/family/monitor/
    │       │   ├── MainActivity.kt              # Setup UI: server URL, device token, permission checks
    │       │   ├── config/PrefsManager.kt       # EncryptedSharedPreferences / DataStore
    │       │   ├── data/
    │       │   │   ├── EventEntity.kt           # Room entity
    │       │   │   ├── EventDao.kt              # Room DAO
    │       │   │   └── MonitorDatabase.kt       # Room database
    │       │   ├── services/
    │       │   │   ├── WhatsAppNotificationService.kt  # NotificationListenerService
    │       │   │   └── BrowserAccessibilityService.kt  # AccessibilityService
    │       │   ├── sync/
    │       │   │   ├── ApiClient.kt             # Retrofit/OkHttp HTTPS client
    │       │   │   └── SyncWorker.kt            # WorkManager batch upload + retry
    │       │   └── util/EventDeduplicator.kt    # In-memory short TTL dedup
    │       └── res/xml/
    │           └── accessibility_service_config.xml
    ├── build.gradle.kts
    └── settings.gradle.kts

```

---

## 3. Data Contract (Android -> Fly.io)

**Endpoint:** `POST /api/v1/events`

**Header:** `Authorization: Bearer <DEVICE_TOKEN>`

```json
{
  "device_id": "daughter-1-a26",
  "sent_at": "2026-12-30T19:00:00Z",
  "events": [
    {
      "event_id": "uuid-v4",
      "timestamp": "2026-12-30T18:59:12Z",
      "source": "whatsapp_notification",
      "package_name": "com.whatsapp",
      "title": "Contact or Group Name",
      "content": "Message preview text",
      "metadata": {
        "is_group": false
      }
    },
    {
      "event_id": "uuid-v4",
      "timestamp": "2026-12-30T18:59:40Z",
      "source": "browser_url",
      "package_name": "com.android.chrome",
      "title": "Page or search",
      "content": "[https://www.google.com/search?q=example+query](https://www.google.com/search?q=example+query)",
      "metadata": {}
    }
  ]
}

```

**Allowed `source` values:**

* `whatsapp_notification`
* `browser_url`
* `search_query`
* `youtube_video`
* `heartbeat` (sent periodically so the backend can detect if monitoring is disabled or killed)

**Backend Response:** `200 OK` with `{ "accepted": 2, "duplicates": 0 }`.

---

## 4. Phase 1: Backend (Python + FastAPI + SQLite on Fly.io)

1. **Database (`db.py`)**:
* Use SQLite stored at `/data/monitor.db` (mounted Fly.io volume).
* Tables:
* `devices(device_id TEXT PRIMARY KEY, display_name TEXT, token_hash TEXT, last_seen_at TEXT)`
* `events(event_id TEXT PRIMARY KEY, device_id TEXT, timestamp TEXT, source TEXT, package_name TEXT, title TEXT, content TEXT, risk_level TEXT, matched_rule TEXT, created_at TEXT)`
* `alerts(alert_id INTEGER PRIMARY KEY AUTOINCREMENT, event_id TEXT, sent_at TEXT, channel TEXT)`
* Enforce idempotency using `INSERT OR IGNORE` on `event_id`.
* Include a retention helper to prune raw events older than 30 days.

2. **Authentication (`auth.py`)**:
* Map device tokens from env var `DEVICE_TOKENS_JSON` (e.g., `{"daughter-1-a26": "secret-token"}`) or hashed tokens in SQLite.
* Reject missing/invalid tokens with `401 Unauthorized`.

3. **Safety Classifier (`classifier.py`)**:
* Implement deterministic, configurable keyword/regex rules loaded from a YAML or JSON config grouped by category: `self_harm`, `explicit`, `bullying`, `grooming`, `violence`, `substances`.
* Assign `risk_level`: `none`, `low`, `medium`, `high`.
* Add an optional `classify_with_llm(event)` interface (disabled by default via env flag `ENABLE_LLM_CLASSIFIER=false`) so an API model can be plugged in later for ambiguous medium-risk messages.

4. **Discord Notifier (`notifier.py`)**:
* Post formatted embeds to `DISCORD_WEBHOOK_URL` for `medium`/`high` risk events (include device name, timestamp, source, category, and short snippet).
* Deduplicate repeated alerts for the same device + content within 15 minutes.
* Add a **Daily Summary** option (triggered by a simple background task or cron endpoint `POST /api/v1/reports/daily`) listing top domains/searches/YouTube videos per device.
* Add a **Stale Heartbeat Alert** if a registered device has not sent a `heartbeat` or event in more than 6 hours.

5. **Deployment (`Dockerfile`, `fly.toml`)**:
* Minimal `python:3.12-slim` image running `uvicorn app.main:app --host 0.0.0.0 --port 8080`.
* Mount Fly.io volume to `/data`.
* Expose `GET /health` for Fly.io health checks.

---

## 5. Phase 2: Android Agent (Kotlin, Min SDK 29, Target SDK 35+)

1. **`WhatsAppNotificationService` (`NotificationListenerService`)**:
* Listen strictly to `com.whatsapp` (and `com.whatsapp.w4b` if needed).
* Ignore ongoing/summary notifications (`FLAG_GROUP_SUMMARY` or blank text).
* Extract `Notification.EXTRA_TITLE` (sender/group), `Notification.EXTRA_TEXT` (message preview), and `isGroupConversation`.
* Deduplicate rapid duplicate notification updates within a 10-second window.
* Save event into local Room database and trigger sync.

2. **`BrowserAccessibilityService` (`AccessibilityService`)**:
* Configure `accessibility_service_config.xml` with `packageNames` **strictly restricted** to:
* `com.android.chrome`
* `com.google.android.googlequicksearchbox`
* `com.google.android.youtube`
* Capture:
* **Chrome**: URL bar text (fallback gracefully across Chrome resource ID changes; extract `q=` parameter if URL is a Google Search).
* **YouTube**: Active video/search text node when screen content changes, throttled and deduplicated.
* **Google Search**: Search box query text on submit/change.
* Throttle processing (minimum 1.5s debounce per package) so CPU and battery impact remain minimal on the Galaxy A26.

3. **Local Queue & Sync (`Room` + `WorkManager`)**:
* Persist every captured event in Room first (`synced = false`).
* Run `SyncWorker` every 15 minutes (and opportunistically when buffer hits 20+ events) with `NetworkType.CONNECTED`.
* On `200 OK`, delete synced rows older than 24 hours.
* Include a `heartbeat` event once per hour so the backend knows the service is still alive.

4. **Minimal Setup UI (`MainActivity.kt`)**:
* Inputs for: Backend Base URL, Device ID, Device Token, Save button.
* Clear status indicators showing:
* Notification Access: Granted / Missing (button opens system settings)
* Accessibility Service: Enabled / Disabled (button opens system settings)
* Battery Optimization: Unrestricted / Restricted (button opens app info)
* Last Successful Sync timestamp + "Send Test Event" button.

---

## 6. Phase 3: Galaxy A26 Deployment & Verification Checklist

1. Build debug/release APK via Gradle.
2. Install via ADB (`adb install -r app-debug.apk`) to bypass sideloading friction.
3. On the Galaxy A26:
* **Settings > Apps > [App] > Battery** -> set to **Unrestricted**.
* **Settings > Battery > Background usage limits** -> confirm app is not in Sleeping or Deep sleeping apps.
* **Settings > Battery > More battery settings** -> turn off **Adaptive battery**.
* If Restricted Settings blocks permissions: **Settings > Apps > [App] > three-dot menu > Allow restricted settings**.
* Enable **Notification access** and **Accessibility**.
4. Tap **Send Test Event** in `MainActivity` and verify it lands in Fly.io SQLite and posts to Discord.
5. Verify a Chrome search, a YouTube video, and a test WhatsApp message each produce clean, deduplicated events.

---

## 7. Instructions for Copilot

Implement this plan **one phase at a time**:

1. Start with **Phase 1 (`backend/`)** only, including unit tests for `auth.py`, `classifier.py`, and idempotent event ingestion.
2. Wait for confirmation before scaffolding **Phase 2 (`android-agent/`)**.
3. Keep all dependencies minimal and strictly adhere to the **Explicit Non-Goals** in Section 1.
4. Provide exact environment variables in `backend/.env.example` and concise run/deploy commands in `README.md`.
