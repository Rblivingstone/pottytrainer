# Potty Trainer server

A small self-hosted API for the Potty Trainer Android app. It stores the meals,
snacks, drinks and bowel movements you log, learns your child's pattern, and
tells the app when to alert you. Built with FastAPI + SQLite, shipped as Docker,
with automatic HTTPS via Caddy.

## Deploy on your VPS

Prerequisites: a VPS with Docker (and the Compose plugin), ports 80 and 443
open, and a domain you control.

1. **DNS:** create an `A` (and/or `AAAA`) record for a subdomain, e.g.
   `potty.example.com`, pointing to the VPS's IP address.

2. **Get the code** onto the VPS:

   ```bash
   git clone https://github.com/Rblivingstone/pottytrainer.git
   ```

   ```bash
   cd pottytrainer/server
   ```

3. **Configure:**

   ```bash
   cp .env.example .env
   ```

   ```bash
   openssl rand -hex 32
   ```

   Edit `.env`: set `DOMAIN` to your subdomain, paste the random string from
   the previous command as `API_TOKEN`, and set `TIMEZONE` (e.g. `Europe/London`).

4. **Start it:**

   ```bash
   docker compose up -d --build
   ```

   Caddy obtains a Let's Encrypt certificate automatically on first start.
   Check it works (should print `{"ok":true}`):

   ```bash
   curl https://potty.example.com/healthz
   ```

5. **Connect the app:** in the app open **⋮ → Settings**, enter
   `potty.example.com` and the same `API_TOKEN`, and tap **Save & test connection**.

### Already running nginx/Traefik/Caddy on the VPS?

Start only the API, which listens on `127.0.0.1:8000`, and proxy your subdomain to it:

```bash
docker compose up -d --build api
```

### Updating

```bash
git pull
```

```bash
docker compose up -d --build
```

### Backups

All data lives in one SQLite file in the `api_data` Docker volume. To take a
consistent backup while the server is running:

```bash
docker compose exec api python -m app.backup /data/backup.db
```

```bash
docker compose cp api:/data/backup.db ./pottytrainer-backup.db
```

## How the alerts work

The server fits a **discrete-time hazard model**: a logistic regression over
5-minute intervals. It's the discrete-time version of a Cox
proportional-hazards model, and it handles predictors that change over time
naturally. Unlike Cox, it gives absolute probabilities directly. For each
interval it estimates the chance of a bowel movement from:

- time since the last bowel movement
- recent meals and snacks, weighted by size (snack < small < medium < large),
  through a response that peaks about 30 minutes after eating (the
  gastrocolic reflex), plus slower 3-hour and 12-hour effects
- recent drinks
- time of day

From those it computes, looking ahead from now and assuming nothing new is logged:

| Alert | Rule (defaults, configurable in `.env`) | On the phone |
| --- | --- | --- |
| High | P(bowel movement within **15 min**) ≥ **95%** | Spoken "It is time for a potty break" + notification "High chance of a bowel movement in the next 15 minutes" |
| Likely | P(bowel movement within **60 min**) ≥ **80%** | Silent notification |

The model is refit automatically whenever data changes (it takes well under a
second, even with a year of data). It stays off until at least
`MIN_BOWEL_MOVEMENTS` (default 10) bowel movements have been logged. The more
consistently you log meals *and* bowel movements, the better it gets.

**Notifications are generated on the phone.** The app fetches the forecast
(the times at which alerts are due) and sets local alarms. Nothing goes
through Google/Firebase or any other push service.

To see what the model has learned:

```bash
curl -H "Authorization: Bearer $API_TOKEN" https://potty.example.com/v1/model
```

## API

All endpoints except `/healthz` need `Authorization: Bearer <API_TOKEN>`.

| Method & path | Description |
| --- | --- |
| `GET /healthz` | Liveness check |
| `PUT /v1/events/{uuid}` | Create or update an event: `{"type": "meal_large", "occurred_at": "2026-12-20T12:30:00Z"}`. Types: `meal_small`, `meal_medium`, `meal_large`, `snack`, `drink`, `bowel_movement`. Idempotent: the client picks the UUID, so retries never duplicate. |
| `DELETE /v1/events/{uuid}` | Delete an event (idempotent) |
| `GET /v1/events?since=&until=&limit=` | List events, newest first |
| `GET /v1/forecast` | When the high and likely alerts are next due (`alert_at`, or `null`) |
| `GET /v1/model` | Model status and coefficients |

## Development

```bash
pip install -r requirements-dev.txt
```

```bash
python -m pytest
```

The tests include a simulated child (bowel movements tend to follow large
meals) and check that the model learns that pattern and predicts it on held-out data.
