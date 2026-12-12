<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/brand/header-dark.svg">
  <img src="docs/brand/header-light.svg" alt="Wristlore" width="440">
</picture>

**Your CMF Watch Pro 2's data, on your own phone, readable by you and by Claude.**

[![Android APK](https://github.com/DaneshSelwal/wristlore/actions/workflows/android.yml/badge.svg?branch=main)](https://github.com/DaneshSelwal/wristlore/actions/workflows/android.yml)
[![License: AGPL-3.0-or-later](https://img.shields.io/badge/license-AGPL--3.0--or--later-FF6A1A)](LICENSE)
![Android 13+](https://img.shields.io/badge/Android-13%2B-15161A?logo=android&logoColor=white)
![Python 3.12+](https://img.shields.io/badge/Python-3.12%2B-15161A?logo=python&logoColor=white)

[Features](#features) · [Quick start](#quick-start) · [How it works](#how-it-works) · [Safety](#safety) · [Contributing](#contributing)

</div>

Wristlore is an open-source, unofficial companion for the **CMF Watch Pro 2**. It talks to the watch
directly over Bluetooth Low Energy, with no vendor account or cloud, and has three parts:

- an **Android app** that syncs, charts and controls the watch (it appears on your phone as *Everything X*)
- an optional **Claude connector** you host yourself, so Claude can answer questions about your data
- a **Python library and tools** for exploring the watch's protocol from a laptop

> [!IMPORTANT]
> **Not a medical device.** This is a personal wellness tool. Wrist sensors have real accuracy limits,
> so look at trends, not exact numbers. Don't use it to diagnose or treat anything; talk to a doctor
> about health concerns.

## Features

**Health data.** Steps, distance, calories, heart rate, resting heart rate, SpO₂, stress, sleep stages
and workouts with GPS routes. The app keeps them in an on-phone database and charts them by day, week,
month and year. It can also import your Nothing X history from Health Connect (read-only).

**On your wrist.** Notifications, quick replies, call alerts, music control, weather and air quality,
find my phone, find my watch, and a camera remote.

**Watch settings.** Alarms, to-dos, world clock, contacts, reminders, do not disturb, raise to wake,
units, goals, card order, and heart-rate and SpO₂ alerts.

**Claude.** Through your own connector, Claude gets read-only tools for daily overviews, sleep,
workouts and trends. The phone uploads daily aggregates only; raw samples and GPS never leave it.
The watch's voice button can also open Claude's voice mode.

**Watch faces.** Seven faces drawn for this project, and scripts to make more. These four are
previews with sample values:

<p align="center"><img src="docs/watch-faces.png" alt="Arctic, Ember Pixel, Neon Grid and Sunset watch faces" width="680"></p>

### Project status

Wristlore is an early, actively developed project tested on one model.

| Part | State |
|---|---|
| Android app | Working: pairing, sync, charts and watch control. Debug builds only, no store release. |
| Claude connector | Working, self-hosted on Cloudflare Workers |
| Python library | Pairing, login, battery and firmware work. Record parsers exist, but downloading history from a laptop isn't built yet. |
| Live heart rate, Health Connect export | Not built yet |

Only the **Watch Pro 2** (firmware 1.0.0.73) has been tested. The Watch Pro and Pro 3 belong to the same
family but are untested. iOS is out of scope. See the [roadmap](docs/ROADMAP.md), the
[watch feature map](docs/WATCH_CAPABILITIES.md) and the [early development log](PROGRESS.md).

## Quick start

### Android app

You need Android 13 or newer and a CMF Watch Pro 2.

1. Install the APK from the [latest debug build](https://github.com/DaneshSelwal/wristlore/releases/tag/latest-debug), or build it yourself (below).
2. Close Nothing X. Only one app can be connected to the watch at a time.
3. Connect the watch in one of two ways:
   - **Unbound watch:** tap **Connect watch**. The app pairs and creates the key itself. A watch that is
     still bound to Nothing X has to be unbound there first.
   - **Keep using Nothing X too:** import the key both apps will share. See [the watch key](#the-watch-key).

> [!NOTE]
> The watch hands over each health record **once**, to whichever app syncs first. If you use both apps,
> anything Wristlore syncs won't reach Nothing X, and the other way round.

To build it, you need JDK 17 and Android SDK 35:

```bash
git clone https://github.com/DaneshSelwal/wristlore.git
cd wristlore/android
./gradlew testDebugUnitTest   # protocol and record tests
./gradlew assembleDebug       # app/build/outputs/apk/debug/app-debug.apk
```

### Claude connector (optional)

It runs on your own Cloudflare account, and only the Google accounts you list can sign in.
Setup takes about 15 minutes: [connector/README.md](connector/README.md).

### Python tools (macOS / Linux)

You need Python 3.12+ and [uv](https://docs.astral.sh/uv/). From the repository root:

```bash
uv sync
uv run pytest                            # offline protocol tests
uv run tools/scan_connect.py             # find the watch (scan only)
uv run tools/scan_connect.py --connect   # read-only GATT listing, asks first
```

On macOS, run these from a terminal app that has Bluetooth permission. The watch usually isn't visible
while it's connected to your phone, so turn the phone's Bluetooth off to scan.

## How it works

```mermaid
flowchart TB
    W["CMF Watch Pro 2"]
    W <-->|"Bluetooth LE, encrypted"| P["Android app<br>sync, charts, watch settings"]
    W <-.->|"Bluetooth LE, encrypted"| L["Python library<br>on a laptop"]
    P <--> D[("Database<br>on the phone")]
    P -.->|"daily aggregates, optional"| C["Your Claude connector<br>on Cloudflare Workers"]
    C -.->|"read-only tools"| A["Claude"]
```

The Kotlin protocol code is a port of the Python library, and its tests check it against byte-exact
vectors generated by that library. Details are in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) and
[PROTOCOL.md](PROTOCOL.md), which marks what was confirmed on a real watch.

### What's in the repository

| Path | Contents |
|---|---|
| [`android/`](android) | Android app (Kotlin, Compose, Room) |
| [`connector/`](connector) | Claude connector: remote MCP server (TypeScript, Cloudflare Workers) |
| [`src/cmfwatch/`](src/cmfwatch) | Python protocol library: commands, framing, auth, record parsers, watch faces |
| [`tools/`](tools) | Command-line scripts: scan, pair, decode captures, build watch faces |
| [`tests/`](tests) | Offline Python tests |
| [`docs/`](docs) | Architecture, roadmap, watch feature map, logo |
| [`PROTOCOL.md`](PROTOCOL.md) | The watch's Bluetooth protocol, as confirmed so far |

The project was called `cmf-watch-companion` before. Package names such as `cmfwatch` are unchanged.

## Safety

### Firmware

**Wristlore never flashes the watch's firmware.** Factory-reset, firmware and AGPS transfer commands are
on a block list in both the app and the Python library, and neither writes to the firmware characteristic.
The Python library blocks watch-face transfers too. The app can install watch faces, but only when you
confirm, and only after checking the file's structure and checksums.

Setting the Pro 2's clock to the **past** can crash it and may trigger a factory reset, so be careful
with the `TIME` command if you write your own tools.

### The watch key

The watch only talks to a phone that knows its 16-byte key. The app creates one when it pairs an unbound
watch. To share the key Nothing X already uses, recover it from a Bluetooth capture of Nothing X pairing
(see "Getting the key" in [PROTOCOL.md](PROTOCOL.md)), then load it in the app under **About** with **Key file**
or **Paste key**, as 32 hex characters.

The app stores the key encrypted with the Android Keystore and only ever shows its fingerprint.
**Never commit or share your key, or the Bluetooth captures it came from.** A factory reset makes the old key useless.

## Contributing

Issues and pull requests are welcome. Reports from a Watch Pro or Pro 3 are especially useful.

- Run `uv run pytest` and `./gradlew testDebugUnitTest` before opening a pull request.
- Add a test for every new encoder or decoder, and say in `PROTOCOL.md` whether you saw it on a real watch.
- Keep the block lists intact. Changes that flash firmware or factory-reset the watch won't be accepted.
- Remove keys, MAC addresses, serial numbers and health readings from logs and captures before you post them.
- Don't add Nothing's own files, such as firmware or stock watch faces.

## Credits

- **[Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge)** reverse-engineered the watch
  protocol. Wristlore builds on its `cmfwatchpro` driver.
- **[cmf-watch-utils](https://github.com/fmctools/cmf-watch-utils)** by fmctools mapped the watch's firmware and verified the watch-face install flow.
- [Open-Meteo](https://open-meteo.com) provides the weather and air-quality data, looked up by coarse location when weather is on.

## License

[AGPL-3.0-or-later](LICENSE), as required by the Gadgetbridge code this builds on.

Wristlore is an independent project. It is not affiliated with or endorsed by Nothing Technology, CMF or
Anthropic. Product names belong to their owners and are used only to say what the project works with.
