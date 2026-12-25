<div align="center">

# 👀 OpenWatch

**One open-source companion for your Fire-Boltt 039 and Noise NF 2 — no stock apps required.**

Background Android service + browser consoles · payloads updated over the internet · watches talk to *your* software.

[![Latest release](https://img.shields.io/github/v/release/sahilwasgood/OpenWatch?style=flat-square&color=38e1ff)](https://github.com/sahilwasgood/OpenWatch/releases/latest)
[![Android](https://img.shields.io/badge/Android-background%20service-38e1ff?style=flat-square)](#-android-app)
[![Web](https://img.shields.io/badge/Web%20Bluetooth-Chrome%20%7C%20Edge-38e1ff?style=flat-square)](#-web-consoles)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow?style=flat-square)](LICENSE)

</div>

Fire-Boltt 039 speaks **MoYoung CRP** (FEEA). Noise NF 2 speaks **Zhbracelet/Apricot protobuf** (16186f00). OpenWatch reverse-engineers both wire protocols and drives them from one small native app — or from your browser, on any OS.

|  | Fire-Boltt 039 | Noise NF 2 |
|---|---|---|
| Protocol | MoYoung CRP over FEEA (`fee2` write / `fee3` notify) | SEWear protobuf over `16186f00` (announce→ready→LE16 chunks) |
| Pairing | LE connect, no OS bond needed for data | SMP bond (tap **Yes** on watch) + bind handshake (`17`/`18`) |
| Live data | HR, SpO₂, BP, steps/dist/cal (FEE1), stress hourly, sleep | Daily/HR/sleep fitness packs (113/115), device info, battery |
| Settings | Timing-HR, DND, sedentary, vibration, brightness, alarms (legacy + advanced `{21,4}`), faces, weather push | HR monitor, reminders, DND, sleep mode, clock alarms, scheduler, screen/wrist, profile (68) |

## 📱 Android app

One tiny foreground service (`com.oc.watchclient`, ~85 KB APK) runs **both** engines in background:

- Auto-reconnects to bonded watches; per-watch engine toggles in the app
- **Payloads update over the internet** — the service refetches `payloads.json` from GitHub Pages every 60s (localhost:8443 fallback) and applies new command steps *without reinstalling*
- **Auto-updater** — hourly check against GitHub Releases; downloads the new APK and installs silently via Shizuku when available (otherwise opens the system installer)
- Live log streaming to the local server (`POST /log`) + on-device log file
- No auto-start on reboot (by design); force-stop from Android Settings kills it instantly and permanently

```bash
# install (signed in this repo's releases)
adb install OpenWatch-v1.0.0.apk
# then open the app once and tap "Start service" — Settings tab controls everything after that
```

UI: dark navy liquid-glass design — Today rings (steps/distance/calories, combined across both watches), heart-rate sparkline + detail charts (tap any metric), battery ring, executor log with Copy/Download/Clear.

![App home](docs/screenshots/app-home.png)

## 🌐 Web consoles

Hosted on GitHub Pages — no install:

- **Fire-Boltt console** → [`fireboltt.html`](https://sahilwasgood.github.io/OpenWatch/fireboltt.html) — full CRP console: diagnose sweep (26 queries), continuous HR, stress chains, alarms, watchfaces, music, weather, OTA checks, live log
- **Noise client** → [`noise.html`](https://sahilwasgood.github.io/OpenWatch/noise.html) — pair/bond flow, monitoring, reminders, schedules, weather push, raw SEWear console

![Web console](docs/screenshots/console.png)

## 🖥 Desktop server (Linux / Windows / macOS)

Prefer everything local? Grab `openwatch-server` for your OS from [Releases](https://github.com/sahilwasgood/OpenWatch/releases/latest), run it beside the `docs/` folder:

```bash
./openwatch-server            # serves docs/ on http://127.0.0.1:8443
./openwatch-server ./docs 8443
```

It serves the consoles + `payloads.json` and sinks app logs (`POST /log` → `server-log.txt`). Zero dependencies, single binary.

## 🔄 Updating payloads (the fun part)

Everything the service *does* is data. Edit [`docs/payloads.json`](docs/payloads.json) on GitHub (or locally and push):

```json
{ "name": "hr-measure", "cmd": "0x6D", "payload": "00", "waitMs": 55000 }
```

Fire-Boltt steps are `{cmd, payloadHex, waitMs}` repeating forever (`fireboltt`) or once per connection (`firebolttOnce`); Noise steps are `{id, payloadHex}` SEWear frames, with dynamic builders for `timesync48`, `daily113`, `hr113`, `profile68`, … The app refetches every 60s and logs `[SVC] payloads updated`. Push a new `payloads.json` → every install picks it up within a minute. **No APK update needed for payload changes** — APK updates (new features/UI) ride GitHub Releases + the built-in updater.

## 🤖 AI analysis (optional)

Settings → AI analysis: paste any OpenAI-compatible API key + base URL + model (OpenAI, OpenRouter, Groq…). Health detail views then offer one-tap AI insights over your real watch data. Without a key, the built-in rule-based analysis (HR zones, sleep debt, stress load, BP categories, step pacing) runs fully offline. Keys never leave the phone except to the provider you choose.

## 🏗 Layout

```
app/      Android service + UI (Views, no AndroidX — tiny APK on purpose)
docs/     GitHub Pages: landing, both web consoles, payloads.json
server/   Deno single-file web server (compiled per-OS in Releases)
```

## ⚠️ Notes

- Noise NF 2's latest firmware returns `NOT_SUPPORT` (error 1) for several setting groups (continuous SpO2/temp, sleep-mode, scheduler, measure-frequency…) — the app implements them faithfully; the watch simply refuses. Other equivalents (HR frequency via cmd 215, alarms via `{21,4}`) work.
- Web Bluetooth needs Chrome/Edge and a user gesture for the device picker — that's a browser security rule, not a bug.
- Not affiliated with Fire-Boltt, Noise, MoYoung, Da Fit or Zhbracelet. Reverse-engineered for interoperability and tinkering.

## License

MIT — do useful things, keep the notice.
