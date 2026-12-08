# CMF Watch Companion

An open-source health companion for the **CMF Watch Pro 2** (by Nothing). It reads
everything the watch records over Bluetooth Low Energy and turns it into trends,
assessments and coaching, instead of the raw lists the official app shows.

> **Not a medical device.** This is a personal wellness tool. Wrist sensors have real
> accuracy limits, so the analysis focuses on trends, not exact numbers. Don't use it
> to diagnose or treat anything; talk to a doctor about health concerns.

## Status

Early development. See [PROGRESS.md](PROGRESS.md).

| Phase | What | State |
|---|---|---|
| 0 | BLE recon: find the watch, map its GATT services | done |
| 1 | Python library + CLI: auth, fetch all data, SQLite, CSV/JSON export | in progress |
| 2 | Android app (Kotlin, Jetpack Compose, Room): sync + dashboard | planned |
| 3 | AI assessments and coaching | planned |
| 4 | Watch control: settings, alarms, watch faces | planned |

Scope: the CMF watch family (Watch Pro / Pro 2 / Pro 3). Only the Pro 2 has been tested.
iOS is out of scope.

## How it works

The watch protocol was reverse-engineered by the [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge)
project; this project builds on their `cmfwatchpro` driver. What we have confirmed on real
hardware is tracked in [PROTOCOL.md](PROTOCOL.md).

**No firmware modification.** This project never flashes the watch. Factory-reset and all
firmware / watch-face / AGPS transfer commands are on a block list in the library.

## Try it (macOS / Linux, Python ≥ 3.12)

```bash
uv sync
uv run pytest                       # offline protocol tests
uv run tools/scan_connect.py        # find the watch (scan only)
uv run tools/scan_connect.py --connect   # read-only GATT listing, asks first
```

On macOS, run BLE scripts from a terminal app that has Bluetooth permission.
The watch usually isn't visible while it's connected to your phone; turn the phone's
Bluetooth off to scan.

## Layout

```
src/cmfwatch/   protocol library (commands, framing/crypto, auth, record parsers)
tools/          command-line scripts
tests/          offline tests
```

## License

[AGPL-3.0-or-later](LICENSE), as required by the Gadgetbridge code this builds on.
Not affiliated with Nothing Technology or CMF.
