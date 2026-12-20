# Potty Trainer

A tiny, privacy-first Android app for potty training. Set a schedule and the
phone will say **"I need to go potty"** out loud at each scheduled
time — whether or not the app is open, and even after a reboot.

Optionally, connect it to your **own server** (see [`server/`](server/README.md)).
With one tap you can then log meals (small, medium or large), snacks, drinks
and bowel movements. The server learns your child's pattern and the phone
alerts you when a bowel movement is likely:

- **High chance within 15 minutes** → spoken "I need to go potty" + notification
- **Likely within the hour** → silent notification

## Features

- **Flexible schedule** – add a single time, or a repeating interval
  (e.g. every 60 minutes from 8:00 until 19:00), on any days of the week.
  Each reminder can be edited, toggled on/off or deleted; a master switch pauses everything.
- **Spoken reminders in the background** – uses `AlarmManager.setAlarmClock`
  for on-time delivery even in Doze, then a short foreground service speaks the
  phrase with the phone's built-in text-to-speech engine.
- **Audible even when media is muted** – speech plays on the *alarm* audio
  stream (controlled by alarm volume) and briefly ducks other audio.
- **Survives reboots, updates, clock and time-zone changes.**
- **Test button** to hear the announcement immediately.
- **One-tap logging** of meals, snacks, drinks and bowel movements. Logging
  works offline and syncs when your server is reachable. A recent-entries list
  lets you delete mistakes.
- **Smart alerts** from a model trained on your own data, running on your
  own server. The app shows no probabilities or model details.
- **Fallback** – if speech isn't available, a regular sounding notification is posted instead.

## Sharing with other caregivers

Everyone who installs the app and connects it to **the same server address
and token** shares one log:

- Entries from every phone go into the same database. The Recent list on each
  phone shows everyone's entries, and anyone can delete a mistaken entry for everyone.
- The model learns from everyone's entries, so all phones get the same forecast
  chart and the same smart alerts.
- Phones check for others' entries every 15 minutes in the background, and
  about every minute while the app is open.
- Right before a smart alert goes off, the phone re-checks with the server. If
  someone else just logged a bowel movement, the alert is skipped. If the
  server can't be reached, the alert goes off anyway.

Scheduled reminders (the fixed times) are still set up separately on each phone.

Anyone with the token can read and change the log, so share it only with
people you trust (see `server/README.md` to change it).

## Privacy

- **Self-hosted only.** The app talks to exactly one server: the one you run
  yourself and enter in Settings. HTTPS is enforced (plain HTTP is refused)
  and requests are authenticated with your own token. Without a server
  configured, it never uses the network at all. CI fails if the APK ever asks
  for a permission beyond the expected list.
- **No push services.** Alerts are scheduled on the phone from the server's
  forecast, so nothing goes through Google/Firebase.
- **No third-party libraries** – only the Android framework and the Kotlin
  standard library ship in the app (JUnit is used for tests only).
- **No accounts, analytics, ads or crash reporting.**
- **No backups** – `allowBackup="false"` and data-extraction rules exclude all
  data from cloud backup and device-to-device transfer. The schedule lives only
  in app-private storage on the phone.
- **Offline voices only** – the app chooses an installed voice that does not
  require a network connection. (The TTS engine is a separate system app; to be
  certain, you can download your language's voice data in
  *Settings → Accessibility → Text-to-speech*.)

## Permissions used

| Permission | Why |
| --- | --- |
| `USE_EXACT_ALARM` / `SCHEDULE_EXACT_ALARM` (≤ Android 12L) | Fire reminders exactly on time |
| `RECEIVE_BOOT_COMPLETED` | Re-arm the schedule after a reboot |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `WAKE_LOCK` | Keep the phone awake for the few seconds it takes to speak |
| `POST_NOTIFICATIONS` | Show the reminder notification (Android 13+) |
| `INTERNET`, `ACCESS_NETWORK_STATE` | Sync with *your* server, waiting until a connection is available |

> Note: Google Play restricts `USE_EXACT_ALARM` to alarm/clock-style apps. If
> you publish on Play and that's a problem, remove it — the app already
> falls back to asking for the "Alarms & reminders" permission.

## Install

On your Android phone (8.0+), download the latest APK:

**https://github.com/Rblivingstone/pottytrainer/releases/latest/download/PottyTrainer.apk**

Tap the downloaded file and allow installing from your browser/Files app when
prompted. A new release is published automatically every time `main` changes.
Releases are signed with one permanent key, so opening a newer APK **updates**
the app in place and keeps its data (see [RELEASING.md](RELEASING.md) for the
one-time key setup).

## Building

Requires JDK 17+ and the Android SDK (API 35).

```bash
./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Install it with:

```bash
adb install app/build/outputs/apk/debug/app-debug.apk
```

Run the unit tests:

```bash
./gradlew testDebugUnitTest
```

Minimum Android version: 8.0 (API 26).

## Tips for reliable reminders

- Grant notifications and "Alarms & reminders" when prompted (the app shows a banner if either is missing).
- Turn the **alarm volume** up — that's the volume the announcement uses.
- Some manufacturers (Xiaomi, Huawei, Samsung, etc.) aggressively kill apps;
  if reminders stop, set the app's battery usage to *Unrestricted*.
