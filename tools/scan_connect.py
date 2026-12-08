"""Phase 0 recon: find a CMF watch over BLE and (optionally) list its GATT table.

Usage:
    uv run tools/scan_connect.py                 # scan only, never connects
    uv run tools/scan_connect.py --all           # scan, show every BLE device seen
    uv run tools/scan_connect.py --connect       # scan, then connect to the watch after a y/N prompt

Safety: this script is read-only. It never writes to any characteristic,
never subscribes to notifications, never pairs/bonds, and never reads
characteristic values. Connecting only runs GATT service discovery.

UUIDs and name patterns come from Gadgetbridge (AGPL-3.0):
  service/devices/cmfwatchpro/CmfWatchProSupport.java
  devices/cmfwatchpro/CmfWatchPro*Coordinator.java
"""

from __future__ import annotations

import argparse
import asyncio
import re
import sys

from bleak import BleakClient, BleakScanner
from bleak.backends.device import BLEDevice
from bleak.backends.scanner import AdvertisementData

# Advertised names Gadgetbridge matches (Pro 2 is "CMF Watch Pro 2-XXXX").
CMF_NAME = re.compile(r"^(Watch Pro|CMF Watch Pro( \d)?(-[A-Z0-9]{4})?)$")

# What Gadgetbridge expects on the watch.
KNOWN = {
    "0000fff0-0000-1000-8000-00805f9b34fb": "CMF command service",
    "0000fff1-0000-1000-8000-00805f9b34fb": "  command READ (notify, encrypted)",
    "0000fff2-0000-1000-8000-00805f9b34fb": "  command WRITE",
    "02f00000-0000-0000-0000-00000000ffe0": "CMF data service",
    "02f00000-0000-0000-0000-00000000ffe1": "  data WRITE",
    "02f00000-0000-0000-0000-00000000ffe2": "  data READ (notify)",
    "77d4e67c-2fe2-2334-0d35-9ccd078f529c": "CMF shell service",
    "77d4ff01-2fe2-2334-0d35-9ccd078f529c": "  shell WRITE ('AT GETSECRET')",
    "77d4ff02-2fe2-2334-0d35-9ccd078f529c": "  shell READ (notify)",
    "02f00000-0000-0000-0000-00000000fe00": "CMF firmware service  (DO NOT WRITE)",
    "02f00000-0000-0000-0000-00000000ff01": "  firmware WRITE      (DO NOT WRITE)",
    "02f00000-0000-0000-0000-00000000ff02": "  firmware READ",
}
REQUIRED = [u for u, label in KNOWN.items() if not label.startswith(" ")]


def is_cmf(dev: BLEDevice, adv: AdvertisementData) -> bool:
    name = adv.local_name or dev.name or ""
    if CMF_NAME.match(name):
        return True
    return "0000fff0-0000-1000-8000-00805f9b34fb" in (adv.service_uuids or [])


async def scan(seconds: float, show_all: bool) -> list[tuple[BLEDevice, AdvertisementData]]:
    print(f"Scanning for {seconds:.0f}s ...")
    found = await BleakScanner.discover(timeout=seconds, return_adv=True)
    rows = sorted(found.values(), key=lambda da: da[1].rssi, reverse=True)
    watches = [(d, a) for d, a in rows if is_cmf(d, a)]

    shown = rows if show_all else watches
    for d, a in shown:
        tag = "  <-- CMF watch" if (d, a) in watches else ""
        print(f"  {d.address}  rssi={a.rssi:>4}  name={a.local_name or d.name!r}{tag}")
        if (d, a) in watches:
            if a.service_uuids:
                print(f"      adv services: {', '.join(a.service_uuids)}")
            if a.manufacturer_data:
                for cid, data in a.manufacturer_data.items():
                    print(f"      manufacturer 0x{cid:04x}: {data.hex()}")
    print(f"{len(rows)} BLE devices seen, {len(watches)} look like a CMF watch.")
    return watches


async def list_gatt(dev: BLEDevice) -> None:
    print(f"\nConnecting to {dev.name} ({dev.address}) ... (discovery only, no writes)")
    async with BleakClient(dev, timeout=20) as client:
        print(f"Connected. MTU={client.mtu_size}")
        seen = set()
        for svc in client.services:
            seen.add(svc.uuid)
            print(f"\n[service] {svc.uuid}  {KNOWN.get(svc.uuid, svc.description)}")
            for ch in svc.characteristics:
                seen.add(ch.uuid)
                props = ",".join(ch.properties)
                print(f"   [char] {ch.uuid}  ({props})  {KNOWN.get(ch.uuid, ch.description).strip()}")
        print("\nMatch against Gadgetbridge's expected services:")
        for u in REQUIRED:
            print(f"  {'OK     ' if u in seen else 'MISSING'}  {u}  {KNOWN[u]}")
    print("Disconnected.")


async def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--seconds", type=float, default=10)
    ap.add_argument("--all", action="store_true", help="list every BLE device, not just CMF watches")
    ap.add_argument("--connect", action="store_true", help="offer to connect and list GATT services")
    args = ap.parse_args()

    watches = await scan(args.seconds, args.all)
    if not watches:
        print("\nNo watch found. If it is connected to your phone, it may not be advertising:"
              "\nturn Bluetooth off on the phone for a minute and scan again.")
        return 1
    if not args.connect:
        print("\nScan only. Re-run with --connect to list the GATT table.")
        return 0

    dev = watches[0][0]
    answer = input(f"\nConnect to {dev.name} ({dev.address})? [y/N] ").strip().lower()
    if answer != "y":
        print("Not connecting.")
        return 0
    await list_gatt(dev)
    return 0


if __name__ == "__main__":
    sys.exit(asyncio.run(main()))
