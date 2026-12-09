# Android app architecture

CMF Companion is a link between the CMF Watch Pro 2 and Claude. It reads the watch over BLE, keeps the data on the phone, and turns it into summaries that Claude can read. It is a wellness tool, not a medical device.

```
 UI (Compose)          Today · Trends · Device · Log
      ▲
 ViewModels            screen state, button actions
      ▲
 Room database         activity, heart rate, SpO2, stress, sleep, workouts, sync state
      ▲                                    │
 Sync engine           fetch → parse → dedupe ─┘──► Summary builder ──► Share / Google Drive ──► Claude
      ▲                                                                  (later: Claude API in-app)
 BLE + protocol        WatchConnection · Frame · Auth · Cmd (blocked-command guard)
      ▲
 CMF Watch Pro 2
```

## Layers (package `io.github.daneshselwal.cmfcompanion`)

| Package | What it does | Status |
|---|---|---|
| `protocol/` | Pure Kotlin port of `src/cmfwatch`. `Cmd` table, `Frame` (AES-128-CBC + CRC32 framing, chunking), `Auth` (key maths). No Android imports, so it's unit-tested on the laptop against byte-exact vectors from the Python library. | written |
| `ble/` | `WatchConnection`: find, connect, MTU 247, notifications, serialized GATT ops, authenticate, read battery and firmware. Writes are write-without-response, and the firmware characteristic is never written. | written |
| `ui/` | Compose screens and ViewModels. M1 is a single screen: Connect and read. | M1 written |
| `records/` | Parsers for activity, HR, SpO2, stress, sleep and workouts (port of `records.py`). | M2 |
| `data/` | Room entities and DAOs. One table per record type, keyed by timestamp so re-fetches don't duplicate. A `sync_state` table holds the last sync time. | M2 |
| `sync/` | Sync engine: authenticate, TRIGGER_SYNC, ACTIVITY_FETCH, collect records until done, write to Room. Later a WorkManager job for background sync. | M2 |
| `ai/` | Summary builder (daily and weekly Markdown plus JSON). Export through the Android share sheet or Google Drive. Optional Claude API later, with the user's own key. | M4 |
| `key/` | Watch key storage: import from a file or pasted hex, stored encrypted with the Android Keystore, shown only as a fingerprint. | M1.5 |

## Rules the code enforces

- **Dangerous commands never leave the phone.** `Frame.encode` throws for factory reset and for every firmware, watch-face and AGPS command. `WatchConnection` refuses the firmware characteristic.
- **The key never appears in the UI or logs.** Only its 8-character fingerprint is shown.
- **TIME is not sent** until a guarded version exists: only the network-synced current time, never earlier than the watch's clock.
- **The app shares the watch with Nothing X.** Both use the same key, but only one can be connected at a time.

## Milestones

1. **M1**: connect, authenticate, show battery and firmware. The key is pushed with adb.
2. **M1.5**: in-app key import, so no adb or debugging is needed. GitHub release APK.
3. **M2**: Sync button, all records into Room, today view.
4. **M3**: trends and charts.
5. **M4**: Send to Claude (share / Drive export), then the optional in-app Claude API.
6. **Later**: background sync, watch control (Phase 4).
