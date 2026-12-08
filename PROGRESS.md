# Progress

## Works
- Mac BLE: Apple BCM4388 controller, powered on, GATT/LE supported.
- Python env: `uv` project, Python 3.12, bleak 3.1.0.
- `tools/scan_connect.py`: scan (default) and an opt-in, read-only GATT listing (`--connect`, asks y/N first).

- Watch found (2026-12-08): advertises as `CMF Watch Pro 2-XXXX` (matches Gadgetbridge's name pattern),
  RSSI -60, advertised service `0xefe7`, manufacturer ID `0x0ccb`. Only visible with phone Bluetooth off.
- GATT recon done (2026-12-08, read-only connect, MTU 247). All 4 Gadgetbridge CMF services present:
  command `fff0` (fff2 write / fff1 notify), data `…ffe0` (ffe1/ffe2), shell `77d4e67c…` (ff01/ff02),
  firmware `…fe00` (ff01/ff02, never write). Extra services not used by Gadgetbridge:
  Battery `180f`, Device Info `180a`, `ffd0` (ffd1/ffd2/ffd3), `e49a3001-f69a-11e8-…`, `f48a23c0-f69a-11e8-…`.
  **Phase 0 complete.**
- BLE scripts must be run from the user's own terminal; Claude's shell gets killed by macOS (no Bluetooth permission).

- Phase 1 started: `src/cmfwatch/` library (frame codec, AES/CRC, auth maths, record parsers,
  dangerous-command block list). 69 offline tests pass, incl. AES cross-checked against OpenSSL.
  Not yet tested against the real watch.

## Next
- Boss: pair Gadgetbridge on the phone, copy its auth key (K1). Back up Nothing X data first.
- Me: BLE transport + `auth` CLI (connect, handshake with K1, read battery/firmware/serial). Read-only.
- Then: fetch + SQLite storage + CSV/JSON export.

## Open questions
- The watch's key negotiation (`AT GETSECRET` → K1) likely makes it trust only the last client
  that paired. Pairing from the laptop may break Nothing X / Gadgetbridge on the phone (and vice versa).
  Need to decide: reuse the K1 key Gadgetbridge negotiated, or pair the laptop fresh.
- Does the watch advertise while it is connected to the phone?
- Does a fetch move the watch's "since" pointer, so Nothing X / Gadgetbridge no longer get that data?
- Resting HR record layout (Gadgetbridge doesn't decode it).
- Gadgetbridge requests bonding (`BONDING_STYLE_BOND`). Is an OS-level bond needed on macOS?

Gadgetbridge reference: Codeberg master, last CMF change 18e8b9ce62 (2026-10-16).
