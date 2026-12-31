# Family Safety Monitor

Phase 1 implements the authenticated FastAPI backend. Android agent scaffolding is
intentionally deferred until Phase 1 is reviewed and approved.

## Run locally

```sh
cd backend
python -m venv .venv
. .venv/bin/activate
pip install -r requirements-dev.txt
cp .env.example .env
# Edit .env to replace the example tokens, then run:
DATABASE_PATH=./monitor.db uvicorn app.main:app --env-file .env --reload --host 127.0.0.1 --port 8080
```

Run the backend tests from `backend/` with `pytest`.

`POST /api/v1/events` accepts batches authenticated with a per-device bearer token.
`GET /api/v1/events` returns only the authenticated device's events. Configure
`DISCORD_WEBHOOK_URL` to enable risk alerts and daily summaries. The admin endpoints
require a separate `ADMIN_TOKEN`. The full variable list and defaults are in
`backend/.env.example`.

## Deploy to Fly.io

```sh
cd backend
fly launch --no-deploy
fly volumes create monitor_data --region iad --size 1
fly secrets set \
  DEVICE_TOKENS_JSON='{"daughter-1-a26":"replace-with-a-long-random-token"}' \
  DEVICE_LABELS_JSON='{"daughter-1-a26":"Daughter A26"}' \
  ADMIN_TOKEN='replace-with-a-different-long-random-token' \
  DISCORD_WEBHOOK_URL='https://discord.com/api/webhooks/REPLACE/ME'
fly deploy
```

The configured Fly.io health check uses `GET /health`. Do not commit `.env` files
or real device, admin, or webhook tokens.

## Android agent

Phase 2 is in `android-agent/`. Open that directory in Android Studio or build it
with Gradle:

```sh
cd android-agent
gradle assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The app requires Android 10 or newer. Use the setup screen to enter an HTTPS
backend URL, a configured `DEVICE_TOKENS_JSON` device ID and token. Then grant
Notification Access and enable the app's Accessibility service in Android settings.
The accessibility service is restricted to Chrome, Google Search, and YouTube.
