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
- **Pee and accident tracking** – one tap for **Pee**, **Accident (pee)** or
  **Accident (BM)**. The main screen shows today's count of pees, BMs and
  accidents. A poop accident counts as a bowel movement for the forecast.
- **Full log** – *See full log* (or the menu) shows everyone's history by day,
  with each day's pee/BM/accident counts and a filter (pee, bowel movements,
  accidents, food and drink). Tap any entry to change its type, date or time,
  or to delete it; **Add past entry** records something after the fact.
  Changes reach everyone's phone. Older history loads from the server.
- **Constipation clean-outs** – record a laxative clean-out so it doesn't
  confuse smart alerts or the report, and get a caregiver notification when
  the log shows signs of constipation (see below).
- **Monthly report** – *Monthly report* (or the menu) builds an analysis of
  any month on demand, entirely on the phone (see below). Save it as a PDF or print it.
- **Smart alerts** from a model trained on your own data, running on your
  own server. The app shows no probabilities or model details.
- **Fallback** – if speech isn't available, a regular sounding notification is posted instead.

## Monthly report

Tap **Monthly report** and pick a month with the arrows. The phone downloads
that month's entries (plus the month before, for comparison) from your
server, merges them with anything not yet synced, and does every
calculation itself. The server only supplies the raw log. The report is not
stored or sent anywhere. **Save PDF** writes it to a location you choose, and
**Print** sends it to a printer or "Save as PDF".

The report covers:

- **At a glance** – trips, accidents and success rates with 95% confidence
  intervals, compared with last month using a two-proportion z-test, plus
  plain-language highlights.
- **Day by day** – stacked daily chart of pees, BMs and accidents with the
  success-rate line, and success by weekday.
- **Control charts** – a p-chart (share of trips that were accidents), a
  c-chart (accidents per day) and an XmR chart (hours between bowel
  movements), with unusual points flagged.
- **Patterns** – histograms by hour of day, time between pees and time from
  eating to a BM, and a Kaplan-Meier curve of time to the next BM.
- **Statistical models** – full coefficient tables (estimates, standard
  errors, tests, p-values, ratios and intervals) for a logistic regression of
  what makes a trip an accident, a Poisson regression of accidents per day, a
  linear regression of pees per day, and a discrete-time hazard model of BM
  timing with a calibration chart.
- **Methods** – how each figure was calculated.

With little data, sections that need more entries say so instead of showing a
model. If the server can't be reached, the report uses what this phone has
stored and says so on the first page.

## Constipation and clean-outs

### Recording a clean-out

When laxatives are given to clear constipation, choose **Start constipation
clean-out** from the menu. While it runs, a card on the main screen shows how
many doses and bowel movements have been logged, with **Laxative given** and
**End clean-out** buttons. Keep logging each bowel movement as usual. Tap
**End clean-out** once bowel movements have settled down, not when the last
dose is given. If nobody ends it, it ends by itself after 7 days. A past
clean-out can be added from the full log (*Add past entry*, types *Clean-out
started* and *Clean-out ended*), and doses at other times with **Log laxative
dose** in the menu.

A clean-out would otherwise confuse the analysis in several ways: dozens of
bowel movements in two days, many of them accidents, then often a day or two
with none while the bowel refills. So:

- **Smart alerts pause** for every phone and watch during the clean-out and
  afterwards until the first bowel movement (at most 3 days). Scheduled
  reminders still play.
- **The alert model leaves it out**: no training data comes from the clean-out
  or the settling time after it, and its bowel movements don't count towards
  the minimum needed to start. In a simulated two months with a clean-out,
  recording it kept the model within 0.26 of its normal coefficients (log-odds,
  per standard deviation); leaving it unrecorded moved them by up to 2.4.
- **The monthly report** lists each clean-out (doses, bowel movements,
  accidents, how long until the first bowel movement afterwards) and leaves it
  out of success rates, accident figures, histograms, control charts and
  models. Clean-out days are shaded in the daily chart.

### Signs of constipation

The server checks the shared log for signs of constipation, compared with the
child's own usual pattern over the previous four weeks:

- no bowel movement for 3 days or more
- 2 or fewer bowel movements in the last 7 days, or less than half the usual number
- more poop accidents than usual (frequent small accidents can be leakage
  around a blockage)
- more pee accidents than usual over the last 3 days, as a share of all pees
  (a full bowel presses on the bladder). This only adds weight to another
  sign, since illness or a bladder infection can do the same.
- fewer drinks than usual (this only adds weight to another sign)

When enough of these add up, every caregiver's phone gets a **Signs of
constipation** notification (the *Caregiver advice* channel) saying what was
seen, and the main screen shows a card with **Start clean-out** and **Not
now**. It repeats at most once a day while the signs last, and **Not now**
snoozes it for a day. It stays quiet during a clean-out and for a week after,
when nobody has logged anything in the last day (or on fewer than 6 of the
last 7 days), and for the first two weeks of logging.

This is a prompt to check, not a diagnosis: follow your child's doctor's
advice on when and how to do a clean-out. The phones receive it when they
check in with the server (every 15 minutes in the background), so like
everything else here it doesn't use Google/Firebase push. To turn it off for
everyone, set `CONSTIPATION_CHECK=false` in the server's `.env`.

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

> **Updating from an earlier version?** Update your server first
> (`git pull` then `docker compose up -d --build`, see `server/README.md`),
> then the phones. An older server doesn't know about pee, accident,
> laxative and clean-out entries and would reject them.

## Smartwatch (Wear OS)

A companion watch app gives the **same smart alerts** from the server
forecast, for the person wearing the watch. It has no buttons for logging;
it only listens:

- **High chance within 15 minutes** → the watch vibrates, says
  **"I need to go potty"** out loud twice, and shows the words on screen for
  whoever is nearby.
- **Likely within the hour** → a silent notification.

Details:

- Works on **Wear OS 3 or newer** watches with a speaker (Pixel Watch,
  Galaxy Watch 4 and newer, and others). Watches without a speaker vibrate and
  show the words instead; the app tells you if that's the case.
- The voice is a short recording built into the app (made with a
  public-domain voice), so it doesn't depend on the watch having a speech
  engine and never uses the network to speak. It plays on the watch's
  **alarm volume**.
- The watch checks the forecast every 15 minutes over its own Wi-Fi/LTE or
  through the paired phone's Bluetooth connection. Right before speaking, it
  re-checks, so if someone just logged a bowel movement on a phone, it stays
  quiet. It follows the same 90-minute rule as the phones, so it doesn't
  repeat itself.
- It stores nothing but the server address, token and the latest forecast.
  It has no scheduled reminders; those stay on the phones.

### Connect a watch

Update your server first (`git pull` then `docker compose up -d --build`;
see `server/README.md`), since pairing is new.

1. On a phone that's already connected: **Settings → Get pairing code**. You
   get an 8-digit code that works once, for 10 minutes.
2. On the watch, open Potty Trainer and tap **Set up**. Enter your server
   address (e.g. `potty.example.com`) and the code, then tap **Connect**.
3. Tap **Test voice** to hear it, and turn up the watch's alarm volume if needed.

The code just hands the watch your server's token, so nobody has to type the
long token on a watch keyboard.

### Install on a watch

Watches can't install an APK by tapping it, so you install it once from a
computer with `adb`
([Android platform tools](https://developer.android.com/tools/releases/platform-tools)).
Put the watch and the computer on the same Wi-Fi.

1. Download **https://github.com/Rblivingstone/pottytrainer/releases/latest/download/PottyTrainerWatch.apk**
   to the computer.
2. On the watch, turn on developer options: **Settings → System → About →
   Versions**, then tap **Build number** 7 times. (Galaxy Watch: **Settings →
   About watch → Software information**, tap **Software version** 7 times.)
3. In **Settings → Developer options**, turn on **ADB debugging** and
   **Wireless debugging**. Open **Wireless debugging → Pair new device**. It
   shows an IP address, a port and a pairing code.
4. On the computer, pair with the address and port from the pairing screen
   (it asks for the code):

   ```bash
   adb pair 192.168.1.50:37123
   ```

5. Connect using the address and port shown on the main **Wireless
   debugging** screen (a different port), then install:

   ```bash
   adb connect 192.168.1.50:41234
   ```

   ```bash
   adb install -r PottyTrainerWatch.apk
   ```

6. Turn **ADB debugging** off again on the watch.

To update the watch later, download the newer `PottyTrainerWatch.apk` and
repeat steps 3–6. It installs over the old one and stays connected.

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

The watch app uses the same permissions plus
`VIBRATE`, to buzz when it speaks.

> Note: Google Play restricts `USE_EXACT_ALARM` to alarm/clock-style apps. If
> you publish on Play and that's a problem, remove it — the app already
> falls back to asking for the "Alarms & reminders" permission.

## Install

On your Android phone (8.0+), download the latest APK:

**https://github.com/Rblivingstone/pottytrainer/releases/latest/download/PottyTrainer.apk**

Tap the downloaded file and allow installing from your browser/Files app when
prompted. A new release is published automatically every time `main` changes.
For the watch app, see [Install on a watch](#install-on-a-watch).
Releases are signed with one permanent key, so opening a newer APK **updates**
the app in place and keeps its data (see [RELEASING.md](RELEASING.md) for the
one-time key setup).

## Building

Requires JDK 17+ and the Android SDK (API 35).

```bash
./gradlew assembleDebug
```

The phone APK is written to `app/build/outputs/apk/debug/app-debug.apk` and
the watch APK to `wear/build/outputs/apk/debug/wear-debug.apk`. Install the phone one with:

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
