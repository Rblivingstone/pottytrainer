# Potty Trainer

A tiny, privacy-first Android app for potty training. Set a schedule and the
phone will say **"It is time for a potty break"** out loud at each scheduled
time — whether or not the app is open, and even after a reboot.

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
- **Fallback** – if speech isn't available, a regular sounding notification is posted instead.

## Privacy

- **No internet permission.** The manifest explicitly removes `INTERNET` and
  `ACCESS_NETWORK_STATE`, and CI fails if either ever appears in the APK.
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

> Note: Google Play restricts `USE_EXACT_ALARM` to alarm/clock-style apps. If
> you publish on Play and that's a problem, remove it — the app already
> falls back to asking for the "Alarms & reminders" permission.

## Install

On your Android phone (8.0+), download the latest APK:

**https://github.com/Rblivingstone/pottytrainer/releases/latest/download/PottyTrainer.apk**

Tap the downloaded file and allow installing from your browser/Files app when
prompted. A new release is published automatically every time `main` changes.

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
