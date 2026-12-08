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

Then GB sends `TIME` (`>ii`: unix seconds, UTC offset in **ms**, big-endian), `FIRMWARE_VERSION_GET`, `SERIAL_NUMBER_GET`.

## Fetching recorded data (GB)

1. Send `ACTIVITY_FETCH_1` (`A5`). Watch: `ACTIVITY_FETCH_ACK_1` `01`.
2. Send `ACTIVITY_FETCH_2` (`A5`). Watch: `ACTIVITY_FETCH_ACK_2` = `since_ts:u32le, flags[4]`, then streams records.
3. `ACTIVITY_FETCH_ACK_1` `02` = finished.

Records (little-endian, timestamps in unix seconds):

| Command | Record | Status |
|---|---|---|
| `ACTIVITY_DATA` 0056/0001 | 32 B: ts, steps, distance, calories (u32), 16 B unknown | GB |
| `HEART_RATE_MANUAL_AUTO` 0053/0001, `HEART_RATE_WORKOUT` 00e0/0001 | 8 B: ts, bpm | GB |
| `HEART_RATE_RESTING` 00da/0001 | **unknown** — GB does not decode it | open |
| `STRESS` 009d/0001 | 8 B: ts, value | GB |
| `SPO2` 0055/0001 | 8 B: ts, value | GB |
| `SLEEP_DATA` 0058/0001 | start, wakeup (u32), 10 B metadata, then 8 B stages: ts u32, duration u16, stage u16 | GB |
| `WORKOUT_SUMMARY` 0057/0001 | 32 or 54 B each; `_V3` 0160/0001 = whole payload | GB, not decoded yet |
| `WORKOUT_GPS` ffff/a05a | 12 B: ts, lon, lat (i32, scale unknown) | GB |

## Dangerous commands (blocked in `cmfwatch.commands.BLOCKED`)

`FACTORY_RESET` 009a/0001, all firmware, watch-face and AGPS transfer commands.
The firmware characteristic `…ff01` is never written.

Full command table: `src/cmfwatch/commands.py`.
