# CMF Watch Pro 2 BLE protocol

Source of truth so far: Gadgetbridge `cmfwatchpro` driver (Codeberg, commit `18e8b9ce62`, 2026-10-16).
Status column: **confirmed** = seen on the boss's watch; **GB** = from Gadgetbridge source, not yet seen on our watch.

## Advertising

| Item | Value | Status |
|---|---|---|
| Name | `CMF Watch Pro 2-XXXX` | confirmed |
| Advertised service | `0000efe7-…` | confirmed |
| Manufacturer data | company `0x0ccb`, 14 bytes | confirmed, not decoded |
| Advertises while connected to phone | No (only seen with phone BT off) | confirmed once |

## GATT (confirmed 2026-12-08, MTU 247)

| Service | Characteristic | Props | Use |
|---|---|---|---|
| `0000fff0-…` command | `fff2` | write | commands to watch |
| | `fff1` | notify | command replies (encrypted) |
| `02f00000-…-ffe0` data | `…ffe1` | write | data channel to watch |
| | `…ffe2` | notify | data channel from watch |
| `77d4e67c-…` shell | `77d4ff01-…` | write | `AT GETSECRET` |
| | `77d4ff02-…` | notify | shell replies |
| `02f00000-…-fe00` firmware | `…ff01` / `…ff02` | write / notify | **never write** |
| `180f` Battery, `180a` Device Info | standard | read/notify | |
| `ffd0`, `e49a3001-f69a-11e8-…`, `f48a23c0-f69a-11e8-…` | | | unknown, unused by GB |

## Frame format (GB)

```
F5 | len:u16 | cmd1:u16 | chunk_count:u16 | chunk_index:u16 (1-based) | cmd2:u16 | body[len]
```
Header is big-endian, 11 bytes. Max frame = MTU − 3 (244 at MTU 247).

- **Encrypted body** (default): `AES-128-CBC/PKCS7(chunk || crc32_le(chunk))`,
  IV `50 51 52 53 54 55 56 57 60 61 62 63 64 65 66 5a`. Empty payload → empty body.
- **Plaintext body**: `chunk || crc32_le(chunk)`. Only `AUTH_PAIR_REQUEST/REPLY` and the
  firmware / watch-face / AGPS chunk writes.
- Long payloads are split; each chunk has its own CRC and encryption. Receiver concatenates.
- Encrypted frames need MTU ≥ 30.

## Authentication (GB)

**Pairing, once** (creates long-term key K1; probably replaces any previous client's key — unverified):
1. Write `AT GETSECRET` to shell; watch notifies `GETSECRET:<32 hex = S>,OK`.
2. Send `AUTH_PAIR_REQUEST` = `R1 || SHA256(R1||S)` (R1 = 16 random bytes).
3. Watch sends `AUTH_PAIR_REPLY` = `R2 || SHA256(R2||S)`; verify.
4. `K1 = SHA256(R1||R2||S)[:16]`.

**Each connection:** (AES key = K1 until step 4)
1. `AUTH_PHONE_NAME` = `A5 || utf8(name)` → watch sends `AUTH_WATCH_MAC`.
2. `AUTH_NONCE_REQUEST` = `A5` → watch sends `AUTH_NONCE_REPLY` = nonce.
3. Session key = `SHA256(nonce||K1)[:16]`.
4. `AUTHENTICATED_CONFIRM_REQUEST` = `A5` → `AUTHENTICATED_CONFIRM_REPLY`. `AUTH_FAILED` = wrong key.

**Observed on our Pro 2 (2026-12-08, laptop pairing):**
- Writes must be *write-without-response* (Android's default); with-response writes on `fff2` get no reply.
- `AUTH_PAIR_REPLY` header declares len 52 but carries 48 bytes (no CRC). R2 signature verifies.
- In the same connection, `AUTH_PHONE_NAME` (encrypted with the new K1) gets **no reply**.
- On a new connection the watch sends `AUTH_FAILED` with plaintext body `72 65 73 74 61 72` = `"restar"`
  (likely "restart"). A watch reboot did not change this.
- 7 K1 derivation variants (incl. Gadgetbridge's, swapped order, other hash half, MD5, raw S)
  all get the identical instant `AUTH_FAILED "restar"`. Confirmed by the capture below: the
  watch is still bound to Nothing X and did not commit our binding.

**Nothing X 3.10.5 capture (HCI snoop, 2026-12-08, Nothing Phone (1), Android 15):**
- Nothing X auth = exactly the Gadgetbridge flow: `AUTH_PHONE_NAME → AUTH_WATCH_MAC → AUTH_NONCE_REQUEST →
  AUTH_NONCE_REPLY → AUTHENTICATED_CONFIRM_REQUEST → REPLY`, ~0.2 s. Writes are WRITE_CMD (no response)
  to handle 0x0038 (`fff2`), notifications on 0x003a (`fff1`). Watch requests MTU 247.
- So the watch stayed bound to Nothing X's K1; our laptop pairing (above) was never committed.
- Then: `TIME`, `WEATHER_SET_1`, `GPS_COORDS`, `TRIGGER_SYNC`, `SERIAL_NUMBER_GET`, settings, and
  `ACTIVITY_FETCH_1/2` with the same ACK pattern as Gadgetbridge.
- Command codes Gadgetbridge doesn't know (phone→watch / watch→phone pairs look like `9xxx`/`axxx`):
  `ffff/8051`↔`0051`, `9055`↔`a055`, `9072`↔`a072`, `9073`↔`a073`, `9076`↔`a076`, `9079`↔`a079`,
  `908a`↔`a08a`, `908b`↔`a08b`, plus `a067`, `a068`, `a06a`, `0095/0001`↔`0095/0003`, `00dc/0002`,
  `005e/0003`, `005f/0003` (likely "get" replies for goals / time format). Bodies still encrypted.

**Getting the key while bound to Nothing X (works, 2026-12-08):** enable Android's Bluetooth HCI snoop
log, unpair + re-pair the watch in Nothing X, pull `adb bugreport`, then
`tools/key_from_snoop.py`. R1/R2 are plaintext in `AUTH_PAIR_REQUEST/REPLY`; S comes from
`AT GETSECRET`; K1 = SHA256(R1‖R2‖S)[:16] is verified by decrypting the following auth frames.
Laptop auth with that K1 confirmed on firmware 1.0.0.73.

Request payloads seen from Nothing X (decrypted): `FIRMWARE_VERSION_GET a5`, `SERIAL_NUMBER_GET 00`,
`TRIGGER_SYNC 00`, `ACTIVITY_FETCH_1/2 a5`. `SERIAL_NUMBER_RET` = len byte (0x10) + 16 chars.

> **Hazard (Gadgetbridge docs, Pro 2):** setting the watch time to the *past* crashes the watch
> and may cause a factory reset. Never send a `TIME` earlier than the watch's current time.

Then GB sends `TIME` (`>ii`: unix seconds, UTC offset in **ms**, big-endian), `FIRMWARE_VERSION_GET`, `SERIAL_NUMBER_GET`.

## Fetching recorded data (GB)

**Confirmed from a decrypted Nothing X capture (2026-12-08, `tools/decrypt_snoop.py`):** the flow below is
exactly what Nothing X does. Some record messages arrive right after `ACK_1 01`, before `FETCH_2` is sent.
The watch sends each record **once**: a fetch at 22:05 returned HR 22:00–22:05, the next at 22:11 returned only
the new 22:10 samples. So whichever app fetches first gets the data; the other won't see it.
`HEART_RATE_RESTING` = `u32le ts, u8 bpm` (5 bytes; ts = time of the fetch).

1. Send `ACTIVITY_FETCH_1` (`A5`). Watch: `ACTIVITY_FETCH_ACK_1` `01`.
2. Send `ACTIVITY_FETCH_2` (`A5`). Watch: `ACTIVITY_FETCH_ACK_2` = `since_ts:u32le, flags[4]`, then streams records.
3. `ACTIVITY_FETCH_ACK_1` `02` = finished.

Records (little-endian, timestamps in unix seconds):

| Command | Record | Status |
|---|---|---|
| `ACTIVITY_DATA` 0056/0001 | 32 B: ts, steps, distance, calories (u32), 16 B unknown | GB |
| `HEART_RATE_MANUAL_AUTO` 0053/0001, `HEART_RATE_WORKOUT` 00e0/0001 | 8 B: ts, bpm | GB |
| `HEART_RATE_RESTING` 00da/0001 | `u32le ts, u8 bpm` (5 B) | decoded from real capture |
| `STRESS` 009d/0001 | 8 B: ts, value | GB |
| `SPO2` 0055/0001 | 8 B: ts, value | GB |
| `SLEEP_DATA` 0058/0001 | start, wakeup (u32), 10 B metadata, then 8 B stages: ts u32, duration u16, stage u16 | GB |
| `WORKOUT_SUMMARY` 0057/0001 | 32 or 54 B each; `_V3` 0160/0001 = whole payload | GB, not decoded yet |
| `WORKOUT_GPS` ffff/a05a | 12 B: ts, lon, lat (i32, scale unknown) | GB |

## Dangerous commands (blocked in `cmfwatch.commands.BLOCKED`)

`FACTORY_RESET` 009a/0001, all firmware, watch-face and AGPS transfer commands.
The firmware characteristic `…ff01` is never written.

Full command table: `src/cmfwatch/commands.py`.
