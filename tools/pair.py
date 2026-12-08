"""Pair the laptop with the watch (new key) or authenticate with a saved key.

    uv run tools/pair.py --pair     # negotiate a NEW key, save to secrets/watch_key.txt, then auth
    uv run tools/pair.py            # authenticate with the saved key

After auth it only reads battery, firmware version and serial number.
It never sends TIME, settings, data fetch, or anything on the block list.
The key is never printed; only a short fingerprint is shown.
"""

from __future__ import annotations

import argparse
import asyncio
import hashlib
import json
import logging
import time
import os
import sys
from pathlib import Path

from bleak import BleakScanner

from cmfwatch import auth
from cmfwatch.client import CmfClient

ROOT = Path(__file__).resolve().parent.parent
KEY_FILE = ROOT / "secrets" / "watch_key.txt"
NAME_PREFIX = "CMF Watch Pro"


def fingerprint(key: bytes) -> str:
    return hashlib.sha256(key).hexdigest()[:8]


def save_secret_json(path: Path, data: dict) -> None:
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "w") as f:
        json.dump(data, f)


def save_key(key: bytes) -> None:
    KEY_FILE.parent.mkdir(parents=True, exist_ok=True)
    fd = os.open(KEY_FILE, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "w") as f:
        f.write(key.hex() + "\n")


async def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--pair", action="store_true", help="negotiate a new key with the watch")
    ap.add_argument("-v", "--verbose", action="store_true")
    args = ap.parse_args()
    logging.basicConfig(level=logging.DEBUG if args.verbose else logging.INFO, format="%(levelname)s %(name)s: %(message)s")
    logging.getLogger("bleak").setLevel(logging.WARNING)

    if args.pair and KEY_FILE.exists():
        print(f"{KEY_FILE} already exists. Refusing to replace a key. Move it away first if you really mean it.")
        return 2
    if not args.pair and not KEY_FILE.exists():
        print(f"No key at {KEY_FILE}. Run with --pair first.")
        return 2

    print("Scanning for the watch (phone Bluetooth should be off) ...")
    dev = await BleakScanner.find_device_by_filter(
        lambda d, a: (a.local_name or d.name or "").startswith(NAME_PREFIX), timeout=15)
    if dev is None:
        print("Watch not found. Turn the phone's Bluetooth off, wake the watch, and retry.")
        return 1
    print(f"Found {dev.name}")

    async with CmfClient(dev) as watch:
        print(f"Connected (MTU {watch.mtu}).")
        if args.pair:
            print("Negotiating a new key ...")
            transcript: dict = {}
            k1 = await watch.pair(transcript)
            save_key(k1)
            save_secret_json(KEY_FILE.parent / f"pair_transcript_{int(time.time())}.json", transcript)
            print(f"New key saved to secrets/watch_key.txt (fingerprint {fingerprint(k1)}).")
            print("Listening 5 s for anything the watch sends after pairing ...")
            await asyncio.sleep(5)
        else:
            k1 = auth.parse_key(KEY_FILE.read_text())
            print(f"Using saved key (fingerprint {fingerprint(k1)}).")

        print("Authenticating ...")
        await watch.authenticate(k1)
        print("Authenticated.")

        print(f"  battery:  {await watch.battery_level()}%")
        print(f"  firmware: {await watch.firmware_version()}")
        try:
            serial = await watch.serial_number()
            print(f"  serial:   {'*' * 6} (read OK, hidden)" if serial else "  serial:   (empty)")
        except TimeoutError:
            # Watch ignores SERIAL_NUMBER_GET from us; Nothing X sends TIME/TRIGGER_SYNC first.
            print("  serial:   no reply (known open question)")

        await asyncio.sleep(3)  # collect anything the watch sends on its own
        while not watch.messages.empty():
            watch.unhandled.append(watch.messages.get_nowait())
        if watch.unhandled:
            print("Other messages from the watch:")
            for m in watch.unhandled:
                name = m.cmd.name if m.cmd else f"UNKNOWN {m.cmd1:04x}/{m.cmd2:04x}"
                print(f"  {name}: {m.payload.hex()}")
    print("Disconnected.")
    return 0


if __name__ == "__main__":
    sys.exit(asyncio.run(main()))
