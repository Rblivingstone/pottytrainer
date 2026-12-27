# Potty Trainer server

A small self-hosted API for the Potty Trainer Android app. It stores the meals,
snacks, drinks and bowel movements you log, learns your child's pattern, and
tells the app when to alert you. Built with FastAPI + SQLite and shipped as Docker, it
works behind your existing web server or with the bundled Caddy for automatic HTTPS.

## Deploy on your VPS

Prerequisites: a VPS with Docker (and the Compose plugin), and a domain you control.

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

   Edit `.env`: paste the random string as `API_TOKEN` and set `TIMEZONE`
   (e.g. `Europe/London`). If port 8000 is already in use on the server,
   set `API_PORT` to a free port, e.g. `8050`.

4. **Start the API:**

   ```bash
   docker compose up -d --build
   ```

   It listens only on `127.0.0.1:API_PORT`. Check it (use your `API_PORT`):

   ```bash
   curl http://127.0.0.1:8000/healthz
   ```

5. **Put your subdomain in front of it with HTTPS.** Pick the option that matches the server.

   **The server already runs a web server** (ports 80/443 are taken). Add the
   subdomain to it. For Caddy, add this to its Caddyfile (usually
   `/etc/caddy/Caddyfile`), then run `sudo systemctl reload caddy`:

   ```
   potty.example.com {
   	reverse_proxy 127.0.0.1:8000
   }
   ```

   For nginx, proxy the subdomain to `http://127.0.0.1:8000` (set the `Host`,
   `X-Forwarded-For` and `X-Forwarded-Proto` headers), then get a certificate
   with `certbot --nginx -d potty.example.com`.

   **Nothing else runs on the server.** Set `DOMAIN` in `.env` and start the
   bundled Caddy as well. It gets a Let's Encrypt certificate automatically:

   ```bash
   docker compose --profile caddy up -d --build
   ```

   Either way, check it works from anywhere (should print `{"ok":true}`):

   ```bash
   curl https://potty.example.com/healthz
   ```

6. **Connect the app:** in the app open **⋮ → Settings**, enter
   `potty.example.com` and the same `API_TOKEN`, and tap **Save & test connection**.

### Sharing with other caregivers

Give each caregiver the server address and the `API_TOKEN`. Every phone that
connects with them reads and writes the same log and gets the same forecast
and alerts. To revoke access, change `API_TOKEN` in `.env`, run
`docker compose up -d`, and enter the new token on the phones that should keep access.

### Updating

```bash
git pull
```

```bash
docker compose up -d --build
```

Add `--profile caddy` before `up` if you use the bundled Caddy.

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
| High | P(bowel movement within **15 min**) ≥ **95%** | Spoken "I need to go potty" + notification "High chance of a bowel movement in the next 15 minutes" |
| Likely | P(bowel movement within **60 min**) ≥ **80%** | Silent notification |

The model is refit automatically whenever data changes (it takes well under a
second, even with a year of data). It stays off until at least
`MIN_BOWEL_MOVEMENTS` (default 10) bowel movements have been logged. The more
consistently you log meals *and* bowel movements, the better it gets.

**Clean-outs.** A clean-out runs from a `cleanout_start` entry to the next
`cleanout_end` (or 7 days, if never ended). It and the settling time after it,
until the first bowel movement (at most 72 hours), are left out of training
and of the bowel-movement count. During them, `/v1/forecast` returns
`"paused": "cleanout"` or `"settling"` with no alert times and an empty curve,
so older apps go quiet too.

**Signs of constipation** (`app/constipation.py`): simple rules comparing the
last 7 days with the 4 weeks before (days since the last BM, BMs this week,
poop accidents, the share of pees that were accidents in the last 3 days,
drinks). The result is in `/v1/forecast` as `constipation`,
and phones turn it into a caregiver notification. Set `CONSTIPATION_CHECK=false`
to turn it off.

**Notifications are generated on the phone.** The app fetches the forecast
(the times at which alerts are due) and sets local alarms. Nothing goes
through Google/Firebase or any other push service.

To see what the model has learned:

```bash
curl -H "Authorization: Bearer $API_TOKEN" https://potty.example.com/v1/model
```

## API

All endpoints except `/healthz` and `/v1/pair` need `Authorization: Bearer <API_TOKEN>`.

| Method & path | Description |
| --- | --- |
| `GET /healthz` | Liveness check |
| `PUT /v1/events/{uuid}` | Create or update an event: `{"type": "meal_large", "occurred_at": "2026-12-20T12:30:00Z"}`. Types: `meal_small`, `meal_medium`, `meal_large`, `snack`, `drink`, `bowel_movement`, `urination`, `accident_urine`, `accident_bm` (an `accident_bm` counts as a bowel movement for the model), `laxative`, `cleanout_start`, `cleanout_end`. PUT an existing UUID to change an entry's type or time. Idempotent: the client picks the UUID, so retries never duplicate. |
| `DELETE /v1/events/{uuid}` | Delete an event (idempotent) |
| `GET /v1/events?since=&until=&limit=` | List events, newest first |
| `GET /v1/forecast` | When the high and likely alerts are next due (`alert_at`, or `null`), the 24-hour curve, `last_bowel_movement_at`, `paused` / `paused_until` (clean-outs), and `constipation`: `{"recommend": bool, "reasons": [...], "key": ...}` (`null` if turned off) |
| `POST /v1/pairing-code` | Issue a one-time 8-digit code for connecting a watch. Valid for 10 minutes; issuing a new code cancels the old one. |
| `POST /v1/pair` | `{"code": "12345678"}` → `{"token": "..."}`. No token needed. Each code works once, and 5 wrong tries cancel it. |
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
