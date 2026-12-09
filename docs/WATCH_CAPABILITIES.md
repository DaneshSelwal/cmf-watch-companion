# CMF Watch Pro 2: what the watch can do (firmware 1.0.0.73)

This map comes from the watch's own firmware, not from guesses. It was read on
the laptop only; nothing was sent to the watch to make it. Sources:

- `app_073.bin`, the exact app image of firmware 1.0.0.73, from fmctools/cmf-watch-utils.
- That project's Ghidra function map and string list. Its debug messages name each handler.
- Our own watch reports (2026-12-09) and Gadgetbridge's CMF driver.

## 1. Hardware and radios

- **Chip:** Actions ATS3089C running Zephyr. About 1 MB SRAM, 16 MB PSRAM, 128 MiB NAND, 4 MiB NOR. The UI is LVGL 8.
- **Screen:** 466×466, with a JPEG decoder and a VGLite 2D GPU.
- **Two Bluetooth links. This matters:**
  - **BLE (what our app uses):** health data, settings, notifications, weather, watch faces, the music *display*, find phone and find watch.
  - **Classic Bluetooth:**
    - **HFP** (hands-free): calls on the watch, covering ringing, answering, the dial pad, call records, contacts and call audio on the watch speaker. It is also how the voice assistant reaches the phone.
    - **AVRCP**: music control without the app.
    - Firmware evidence: `hfp_hf.c`, "Connect hfp", "Connect avrcp", `btcall_*`, `bt_manager_hfp_siri_switch`.
    - Android pairs this link separately, like a headset. **Without it, calling from the watch cannot work, whatever the app does.**

## 2. Every screen built into the watch (137)

- **Health:**
  - heart: heart report, resting HR, HR warning
  - blood-oxygen note
  - stress/pressure: detecting, ratio, warning
  - sleep and sleep details
  - breathing training
  - vitality index (4 screens)
  - women's health (main, guide)
- **Activity:** activity records (steps, calories, stands, strength), sports list, sport setup (time, distance, calories), sport report and records, warm-up animations, auto sport detection switch.
- **Tools:** alarms (5 screens), stopwatch, timers (home, custom, running), calculator, calendar, flashlight, find phone, world clock (4 screens), to-do list (6 screens), weather (4 screens), camera remote (photograph), voice assistant, ChatGPT (2 screens).
- **Calls:** contacts, dial pad, call records, in-call screens, volume.
- **Look and system:**
  - app list in grid, list or waterfall style, desktop style, card widgets (8)
  - control centre, do-not-disturb, power saving, brightness, screen-on time, vibration, volume, gestures (3)
  - language, about, legal, regulatory, QR code, welcome, goodbye
- **Not usable here:** Alipay and WeChat Pay (4 screens each, China only), factory test (hidden).

## 3. Every command the watch accepts from the phone

**Status key:**
- ✅ works in our app
- 🔧 our app sends it, but it was broken and is fixed in the latest APK
- 🆕 the watch supports it, our app doesn't use it yet
- 🚫 blocked on purpose

### System commands (`ffff/xxxx`)

| cmd | firmware name | what it is | status |
|---|---|---|---|
| 8004 | TIME | set time and time zone | ✅ |
| 8005 / 9057 | activity fetch 1/2 | health data sync | ✅ |
| 8006 | FIRMWARE_VERSION | version | ✅ |
| 8047 / 8049 / 804b / 804d | auth | pairing and session | ✅ |
| 804a, 8051 | (unnamed) | probably auth/session helpers | unknown, not needed |
| 8052 / 9075 / 9064 / 9065 | watch-face upload | install and delete faces | ✅ |
| 9052 / 9040–9042 | firmware update | | 🚫 (your rule) |
| 9053 | **resets the watch UI** | | 🚫 never send |
| 905e–9060 | AGPS upload | | 🚫 |
| 9055 | `clock list` | alarm/clock list sync | 🆕 |
| 9056 | (outLen…) | unknown | unknown |
| 9058 | LANGUAGE_SET | watch language | 🆕 (watch reports `en`) |
| 9059 | `Healthy monitor setting` | HR/SpO2 alert limits | ✅ |
| 905c | `player state` | music title, artist, state, volume | 🔧 resent after reconnect |
| 905d | (small) | unknown, possibly a music ack | unknown |
| 9066 | CALL_REMINDER | turns the watch's call alert on or off | ✅ |
| 9067 / 9068 | units | length, temperature | ✅ |
| 9069 | `camera_switch_cmd_receive` | **camera remote** on/off | 🆕 |
| 906a | `auxiliary_gps_receive` | phone GPS position for the watch | 🆕 |
| 906b | WEATHER | 7-day and 24-hour forecast (firmware accepts 112–199 bytes; ours is 199) | 🔧 was off by default |
| 906d | `view_card_setting` | **which cards/apps the watch shows, and their order** | 🆕 |
| 906e | `quick_reply_cmd` | quick reply to a message or call | 🆕 |
| 906f | `world_clock_list` | **world clocks** | 🆕 |
| 9070 | `vitality_index_sw` | vitality index on/off | 🆕 |
| 9071 | `women_health` | cycle tracking data | 🆕 |
| 9072 | `todo_list` | **to-do list** | 🆕 |
| 9073 | `quick_reply_list_sync` | **quick-reply texts** | 🆕 |
| 9074 | `sleep_target_sync` | sleep goal (firmware says "coming soon") | 🆕 (may do nothing) |
| 9076 | `remote_sport_ctrl` | start/stop a workout from the phone | 🆕 |
| 9077 / 9078 | `sport_gps_data_sync`, `sport_data_sync` | phone GPS during workouts | 🆕 |
| 9079 | `daily_vitality_index` | vitality data | 🆕 |
| 907a | `sport_detection_sw` | auto workout detection on/off | 🆕 |
| 907f | `watch_resolution_rsq` | asks for the screen size | 🆕 (read-only) |
| 9080 | (status, sends `5a`) | unknown | unknown |
| 9083 | `dst_world_clock_list` | world clocks with daylight saving | 🆕 |
| 908a | (unnamed) | unknown | unknown |
| 908b | `gpt_func_2_app` | ChatGPT feature flag | 🆕 (needs a phone-side AI) |

### Feature groups (`<group>/0001` = set, `/0002` = get)

| group | what it is | status |
|---|---|---|
| 53 | HR manual/auto | ✅ |
| 56 / 57 / 58 | activity, workouts, sleep data | ✅ |
| 5b / 5d | find phone, find watch | ✅ |
| 5c | battery, trigger sync | ✅ |
| 5e / 5f | goals, 12/24 h | ✅ |
| 60 / 61 | stand / water reminders | ✅ |
| 62 | raise to wake | ✅ |
| 63 | alarms | ✅ |
| 65 | notifications (also used for the call alert) | ✅ 🔧 (calls were filtered) |
| 99 | do not disturb | 🆕 |
| 9a | FACTORY_RESET | 🚫 |
| 9b | heart monitoring settings | ✅ |
| 9f | watch face | ✅ |
| d5 | contacts (for the watch dial pad) | ✅ |
| dc | sports list on the watch | 🆕 |
| de | serial number | ✅ |
| 54, 5a, 64, 95, 155 | 95 = `user_data_refresh`; 64 = an internal event; others unknown | unknown |

The **watch → phone** messages we already handle: find phone, music buttons,
battery, data, the face list (a055) and the language (a06b). The firmware also
reports camera-shutter presses, quick-reply choices and the to-do state; those
need the 🆕 features above first.

## 4. Why calls and music "don't work"

- **Call alert (incoming-call popup):** sent over BLE. It was being skipped by the "only when the phone screen is off" filter, because a ringing call turns the screen on. Fixed.
- **Calling from the watch** (answer, dial, talk): needs the classic Bluetooth hands-free link (section 1). On the phone, open **Settings → Bluetooth** and pair the watch's audio/calls device, then allow "Phone calls". The watch must have Bluetooth calling switched on.
- **Music:**
  - The watch's music screen gets the track over BLE (fixed: it was not resent after a reconnect).
  - Buttons come back over BLE (`a05d`) and need a music app with an active media session on the phone.
  - With the classic link connected, the watch can also control music by itself (AVRCP).

## 5. How we go further safely

1. Never send commands blindly: `9053` resets the UI, `9040` reboots, `9a` is factory reset, and the shell has SHUTDOWN, SHIPMODE and SETSECRET.
2. Each 🆕 feature needs its payload layout, which comes from disassembling its handler (addresses are in cmf-watch-utils `dumps/analysis/function_map.tsv`, e.g. world clock `0x100d03a8`, quick replies `0x100cf520`, cards `0x100d0594`, camera `0x100d24e0`, to-do `0x100cf218`).
3. Add one feature at a time and test it on the watch.
4. Priorities: world clock, quick replies, card/app order, camera remote, to-do list, do-not-disturb, sports list.
