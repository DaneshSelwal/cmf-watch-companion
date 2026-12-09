# CMF Companion — roadmap to "everything the watch can do, Nothing X quality"

Written 2026-12-09 (night). Owner: the boss. Built by Miss Potts (Claude).
Ground rules (unchanged): no firmware, no factory reset, no UI reset (9053) or reboot (9040);
watch-changing actions only with the boss's OK; Nothing's copyrighted files stay out of git.

## 1. Where we are

| Area | State |
|---|---|
| Pairing, encryption, keep-alive | ✅ working, "Stay connected" service |
| History sync (steps, HR, resting HR, SpO₂, stress, sleep + stages, workouts, GPS) | ✅ |
| Nothing X history import (Health Connect, read-only) | ✅ 143 days |
| Notifications, quick replies, music, find phone, weather + AQI, alarms, to-do, world clock, DND, contacts, cards, women's health | ✅ (see WATCH_CAPABILITIES.md) |
| Custom watch faces | ✅ Claude Sun (per-second typing, sun/moon by sunrise/sunset, weather clouds) |
| App layout | 🟡 Nothing X structure done (tabs, tiles, device settings); detail pages being rebuilt |
| ChatGPT voice (908b) | 🔴 protocol unknown |
| Live heart rate / real-time steps | 🔴 not exposed in app |

## 2. Architecture (target)

```
 watch ──BLE──► WatchConnection ─► Frame/Auth (AES) ─► WatchLink (command bus)
                                                      ├─ WatchSync      history → Room (HealthDb)
                                                      ├─ ExtrasSync     settings both ways
                                                      └─ bridges        notify / music / weather / find phone
 Room (HealthDb) ──Flow──► Repository functions (day / week / month / year aggregates)
                       └──► WatchViewModel ──► Compose screens (Nothing X layout)
 Health Connect ◄──► import (done) / export (planned)
```

Principles: one source of truth (Room); every screen reads aggregates, never raw packets;
every watch command goes through WatchLink with BLOCKED enforced; every feature has a unit test
for its encoder/decoder; CI builds every push.

## 3. Schedule

### Night 1 (tonight) — app quality, no watch changes
1. **Detail pages like Nothing X** — Heart rate, Blood oxygen, Stress: D / W / M / Y switch, date
   stepping, big dot-matrix value, chart, Highest / Lowest (/ Resting) rows, level bands
   (SpO₂: ≥95 / 90–94 / <90; stress: relaxed / normal / medium / high) with time shares.
2. **Sleep page like Nothing X** — D: total asleep, hypnogram, night sleep distribution bar,
   analysis rows with reference ranges (deep 20–60 %, light < 55 %, REM 10–30 %, awake times),
   sleep goal bar. W / M / Y: nightly duration bars and averages.
3. **Activity details like Nothing X** — D: hourly steps / calories bars; W / M / Y: daily totals
   with goal line; workout list below.
4. Health tab tiles open their own page (no shared "vitals" page).
5. CI green after every step; install on the phone when wireless debugging is back.

### Day 2 — sync to the max (needs the boss for anything that changes the watch)
6. Sync health check screen: last sync per data type, gaps, record counts (data already in
   `statX()` queries) — read-only.
7. Background sync cadence tuned (WorkManager + service): every 30 min while connected,
   catch-up on reconnect; retry with backoff; never block the UI.
8. Health Connect **export** (write our watch data so Google Fit etc. see it) — needs the boss's
   permission grant on the phone.
9. Live heart rate in the app (watch measurement trigger + stream) — read-only probe first.
10. ChatGPT voice: switch 908b on (with OK), log what the watch sends, then bridge to the ChatGPT
    app's voice mode on the phone.

### Day 3 — polish
11. Dial gallery like Nothing X: round previews, "current" mark, install / replace sheet.
12. Notifications page like Nothing X (call reminder, sync contact names, app list, alarm).
13. Common sports page: reorderable list (drag handles) synced to the watch.
14. Widgets page: watch card order with previews.
15. Reminder page like Nothing X (empty state, + to add).
16. About page: firmware (read-only, update stays blocked), model, serial, BT address, version.

### Later
17. Weekly / monthly reports (and a Claude summary on request).
18. Face editor in the app (pick colours, data slots) on top of `make_animated_face.py` logic.
19. Tests: screenshot tests for each Nothing X page; DAO aggregate tests.

## 4. Risks / open questions
- Watch only refreshes face pictures once a second; true animation is not available to custom faces.
- 12-hour watch setting changes the hour value faces see; faces use sunrise/sunset flags instead.
- Wireless debugging drops when the phone sleeps; installs wait for the boss.
