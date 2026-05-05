# SMS Forwarder

A self-hosted, sideload-only Android app for a **dedicated relay phone** that:

- Forwards every incoming SMS to one or more destination phone numbers.
- Continuously verifies the phone is actually able to do its job.
- Plays a short escalating warning sound (audible in DND/silent) whenever
  anything is amiss, so a passer-by notices.

No accounts, no cloud, no analytics — all data stays on the device.

---

## Download & install

Pre-built APKs are on the [**Releases**](../../releases) page. On the relay
phone, open `SmsForwarder-vX.Y.Z.apk` and accept the "install from unknown
sources" prompt for your browser/file manager.

> Not distributed via Play Store; SMS-permission policy makes that
> impractical for this use case.

---

## Setup on the relay phone

Open the app and walk through the **Setup** tab top-to-bottom. Each row turns
green when satisfied. Status auto-refreshes every 2 seconds.

1. **Runtime permissions** — tap **Grant all** (or each individually).
2. **Battery optimization disabled** — opt this app out of Doze.
3. **Schedule exact alarms** (Android 12+) — needed for hourly warnings.
4. **Default SMS app** — strongly recommended on a dedicated relay phone:
   - Guarantees we receive every incoming SMS (no other app can race or
     drop it).
   - **Disables RCS on this phone**, forcing senders' phones to fall back
     to plain SMS, which is what we forward. Without this, RCS messages
     bypass us entirely (Google Messages handles them and we never see them).
5. **Disable permission auto-revoke** (Android 11+) — the app is opened
   rarely by design, and Android revokes permissions for unused apps after
   a few months. The row deep-links to the correct screen and shows the
   exact menu path for your phone's manufacturer when not yet disabled.
6. **Auto-start on this device** — on Xiaomi/Huawei/Oppo/Vivo/Samsung etc.
   the OS kills background apps unless explicitly allowed to auto-start.
   The Open button deep-links to the OEM-specific screen (e.g. *Xiaomi
   Security ▶ Permissions ▶ Autostart*) when known. Android exposes no API
   to verify this; you have to flip it manually.

Then open **Settings**, enter at least one destination phone number in
international format (with leading `+` and country code, e.g. `+972501234567`),
and that's it. Settings save automatically as you type.

---

## Features

### Forwarding
- One or more destination numbers (comma-separated; live-validated).
- SMS and MMS toggles. *(MMS body extraction is a placeholder — see Limitations.)*
- Configurable message template. Default: `Forwarded from {sender}:\n{body}`.
  Available variables: `{sender}`, `{time}`, `{body}`. Independent toggles
  for including sender and timestamp.
- Multipart split for long messages.
- Per-attempt logging via real `sentIntent`/`deliveryIntent` callbacks: rows
  go `PENDING → SENT → DELIVERED` (or `FAILED` with the carrier error code).
- Automatic retry queue with exponential backoff (up to 24 h, 6 attempts).
- Strips the RCS-fallback tracking nonce that Google Messages and similar
  apps append to downgraded SMS, so forwarded messages are clean.

### Reliability watchdog
Runs every minute inside the foreground service and every 15 minutes via
WorkManager. Flags any of the following as "amiss":

- Missing runtime permission
- Battery optimization not whitelisted
- OS-level background restriction
- Schedule-exact-alarm denied (Android 12+)
- Do Not Disturb on, ringer silent
- No SIM, airplane mode, no signal for over 10 minutes
- Storage under 50 MB or battery under 15 %
- No destinations configured
- Not the default SMS app

When amiss, the app posts a full-screen red notification, plays a short
alarm-stream tone (audible in DND/silent), and pulses the flashlight. The
tone starts at ~20 % volume and ramps linearly to 100 % over 12 hours.
Repeats at the configured interval until the condition clears.

Each component is configurable: the **parent toggle** is a tri-state checkbox
covering all 18+ conditions; **Customize** expands a per-condition checklist.
Sound, flashlight, and full-screen alert can be toggled independently. Repeat
interval: *off / 15 / 30 / 60 (default) / 120 minutes*.

Warnings are suppressed for the **first 5 minutes after install** so the user
has time to walk through Setup and enter destinations without being alarmed at.

### Resilience
- Foreground service with persistent notification, `START_STICKY`.
- Boot receiver auto-starts the service after reboot.
- WorkManager periodic worker re-starts the service every 15 minutes
  (best-effort; respects Android 12+ background-start restrictions).
- Global uncaught-exception handler captures every crash to a shareable
  log file and tries to relaunch the foreground service.
- All SMS/MMS receiver paths are wrapped in defensive try/catch — any
  exception is recorded as a `FAILED` row in the in-app log so a non-technical
  user can see what went wrong without needing logcat.

### Remote query (optional)
Set a STATUS password in Settings to enable:

| Command | Reply |
|---|---|
| `STATUS <password>` | Battery %, last-24h sent/failed counts, health state |
| `PING <password>` | `PONG` |

These messages are consumed and not forwarded.

### Observability
- In-app log of every forward (PENDING / SENT / DELIVERED / FAILED / RETRY)
  including SIM subscription ID and the underlying error message for failures.
  Retained forever; **Clear log** button in Settings.
- CSV export.
- **Share crash log** button — bundles any captured uncaught exceptions into
  a text file you can email/share for debugging.
- Optional periodic summary SMS to all destinations
  (*off / 1 / 2 / 3 (default) / 4 weeks*; doubles as a proof-of-life signal).

---

## Building locally

Requires **Android Studio Koala+ (AGP 8.7)** and **JDK 17**.

```powershell
# Open in Android Studio (Gradle sync builds the wrapper).
# Or via command line, after the wrapper jar exists:
./gradlew :app:assembleRelease
# Output: app/build/outputs/apk/release/app-release.apk
```

Release builds are signed with the debug key by default. To sign with a real
keystore, set these environment variables before building:

| Variable | Meaning |
|---|---|
| `SMSF_KEYSTORE_PATH` | Path to a JKS keystore file |
| `SMSF_KEYSTORE_PASSWORD` | Keystore password |
| `SMSF_KEY_ALIAS` | Key alias inside the keystore |
| `SMSF_KEY_PASSWORD` | Password for the alias |

---

## Publishing a release (maintainer)

[`.github/workflows/release.yml`](.github/workflows/release.yml) builds
`:app:assembleRelease` on every `v*` tag push and attaches the APK to a new
GitHub Release with auto-generated notes.

```powershell
git tag v0.1.0
git push origin v0.1.0
```

Manual runs (Actions tab → *Release APK* → *Run workflow*) produce a
workflow artifact only.

### Optional: signed CI releases

By default the CI APK is debug-signed. To sign with a real keystore, add
these repo secrets (**Settings → Secrets and variables → Actions**):

- `KEYSTORE_BASE64` — base64-encoded `.jks` keystore
  (PowerShell: `[Convert]::ToBase64String([IO.File]::ReadAllBytes("release.jks")) | Set-Clipboard`).
- `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`

The workflow auto-detects and signs with the keystore when present.

---

## Limitations

- **MMS body is a placeholder.** Full MMS parsing requires downloading from
  the carrier's MMSC over the cellular APN; out of scope. The app forwards
  a notice that an MMS arrived.
- **No PIN lock.** Anyone with the phone can change settings. The watchdog
  warns if anything they break results in a non-functional state.
- **No internet-channel forwarding** (no email, Telegram, webhook). Keeps
  the SIM's data plan untouched.
- **No end-to-end self-test.** The watchdog checks readiness, not actual
  deliverability. Use the periodic summary SMS as a proof-of-life signal.
- **Senders on iMessage / WhatsApp / Signal etc.** bypass SMS entirely.
  Outside Android's control.
- **OEM auto-start can't be programmatically verified.** Android exposes no
  API for it; the Setup row deep-links to the right screen but you have to
  flip the toggle yourself.
- **Android 14+ full-screen warnings** silently degrade to heads-up
  notifications unless `USE_FULL_SCREEN_INTENT` is user-granted (auto-granted
  only for calling/clock apps). Sound and flashlight still fire.

---

## Permissions used

`RECEIVE_SMS`, `READ_SMS`, `SEND_SMS`, `RECEIVE_MMS`, `RECEIVE_WAP_PUSH`,
`READ_PHONE_STATE`, `INTERNET`, `ACCESS_NETWORK_STATE`, `FOREGROUND_SERVICE`,
`FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`,
`USE_FULL_SCREEN_INTENT`, `SCHEDULE_EXACT_ALARM`, `USE_EXACT_ALARM`,
`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, `RECEIVE_BOOT_COMPLETED`, `WAKE_LOCK`,
`CAMERA` (flashlight), `FLASHLIGHT`, `VIBRATE`, `MODIFY_AUDIO_SETTINGS`.

---

## License

MIT — see [LICENSE](LICENSE).
