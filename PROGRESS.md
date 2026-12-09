# Progress

## Works
- Mac BLE: Apple BCM4388 controller, powered on, GATT/LE supported.
- Python env: `uv` project, bleak 3.1.0.
- `tools/scan_connect.py`: scan (default) and an opt-in, read-only GATT listing (`--connect`, asks y/N first).
- Watch found (2026-12-08): advertises as `CMF Watch Pro 2-XXXX`, service `0xefe7`, manufacturer ID `0x0ccb`.
  Only visible while the phone's Bluetooth is off.
- GATT recon done (2026-12-08, MTU 247). All 4 Gadgetbridge CMF services present, plus Battery `180f`,
  Device Info `180a` and 3 unknown vendor services. **Phase 0 complete.**
- `src/cmfwatch/`: frame codec (AES-CBC + CRC32), auth maths, record parsers, dangerous-command
  block list, async BLE client, btsnoop reader. 70 offline tests pass (AES cross-checked with OpenSSL).
- **Laptop authenticates with the watch (2026-12-08)** using Nothing X's own key, recovered from an
  Android HCI snoop capture of a Nothing X re-pair (`tools/key_from_snoop.py`, verified offline by
  decrypting the post-pairing auth frames). Read battery (100%) and firmware (1.0.0.73).
  Nothing X keeps working with the same key; phone and laptop just can't be connected at once.
- Phone debugging: `adb` over Wi-Fi works (USB cable kept dropping). Pair via code, then `adb connect`.

- **Android app written (2026-12-08)** in `android/` (architecture: docs/ARCHITECTURE.md):
  BLE connection + auth, key import (file or paste, shows fingerprint only), Sync (Gadgetbridge fetch flow,
  no per-record ACK), Room database, a Today card, and "Send 7-day summary to Claude" (Markdown via the share sheet).
  Kotlin protocol + record parsers pass 18 tests against Python-generated vectors (run on plain JVM, JDK 17).
  Whole app also compile-checked offline (Kotlin + Compose against Android 13 framework classes; Room's
  processor validated every SQL query and its generated code compiles).
  **Not yet built as an APK or run on the phone**: needs the Android SDK licence accepted by Danesh.
- Toolchain (no sudo): Zulu JDK 17 in `~/.local/jdk`, Gradle 8.11.1 in `~/.local/gradle`, Android
  command-line tools via brew, SDK root `~/Library/Android/sdk`.

## Next
- Danesh accepts the SDK licence → install platform 35 + build-tools → `assembleDebug` → install over Wi-Fi adb
  → load key → "Check watch" → first "Sync now" with Danesh watching, then compare with Nothing X.
- Fetch activity / HR / sleep / SpO2 / stress over the laptop, store in SQLite, export CSV/JSON.
  Before the first fetch: answer the "since pointer" question below (compare with Nothing X after).
- Decode the ~24 command codes Nothing X uses that Gadgetbridge doesn't know (we can now decrypt captures).
- Add `TIME` with a guard (only the Mac's NTP-synced current time, never earlier than the watch's).

## Safety notes
- Gadgetbridge docs: setting the Pro 2's time to the past crashes it and may factory-reset it.
- Factory reset invalidates the auth key.
- Secrets (`secrets/`: key, pairing transcripts, bug reports, snoop logs) are git-ignored. Never commit them.

## Open questions
- ~~Does a fetch move the "since" pointer?~~ **Yes** (decrypted Nothing X capture): each record is sent once, to whichever app fetches first.
- Watch ignores our `SERIAL_NUMBER_GET` (payload `00`, same as Nothing X). Nothing X sends `TIME`
  and `TRIGGER_SYNC 00` first; maybe required.
- ~~Resting HR layout~~ decoded: `u32le ts, u8 bpm` (real capture: 73 bpm).
- Why the watch accepts `AT GETSECRET` + `AUTH_PAIR` from the laptop but never commits that binding
  while bound to Nothing X (answers `AUTH_FAILED "restar"`).

Gadgetbridge reference: Codeberg master, last CMF change 18e8b9ce62 (2026-10-16).
