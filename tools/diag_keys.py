"""Diagnostic: try K1 derivation variants from the latest saved pairing transcript.

Each attempt is one fresh connection + AUTH_PHONE_NAME. A wrong key just gets
AUTH_FAILED; nothing is written to the watch beyond the auth handshake.
Keys are never printed, only fingerprints.
"""

from __future__ import annotations

import asyncio
import hashlib
import json
import logging
import sys
from pathlib import Path

from bleak import BleakScanner

from cmfwatch import auth
from cmfwatch.client import CmfClient

SECRETS = Path(__file__).resolve().parent.parent / "secrets"


def sha(*p: bytes) -> bytes:
    return hashlib.sha256(b"".join(p)).digest()


def variants(t: dict) -> list[tuple[str, bytes]]:
    s, r1 = bytes.fromhex(t["secret"]), bytes.fromhex(t["r1"])
    r2 = bytes.fromhex(t["reply"])[:16]
    return [
        ("sha(r1 r2 S)[:16]  (Gadgetbridge)", sha(r1, r2, s)[:16]),
        ("sha(r1 r2 S)[16:]", sha(r1, r2, s)[16:]),
        ("sha(r2 r1 S)[:16]", sha(r2, r1, s)[:16]),
        ("sha(S r1 r2)[:16]", sha(s, r1, r2)[:16]),
        ("sha(r1 r2 hex(S))[:16]", sha(r1, r2, s.hex().upper().encode())[:16]),
        ("md5(r1 r2 S)", hashlib.md5(r1 + r2 + s).digest()),
        ("S itself", s),
    ]


async def attempt(name: str, key: bytes) -> str:
    dev = await BleakScanner.find_device_by_filter(
        lambda d, a: (a.local_name or d.name or "").startswith("CMF Watch Pro"), timeout=15)
    if dev is None:
        return "watch not found"
    try:
        async with CmfClient(dev, timeout=8) as w:
            await w.authenticate(key)
            return "SUCCESS"
    except auth.AuthError as e:
        return f"rejected ({e})"
    except TimeoutError:
        return "no reply (timeout)"


async def main() -> int:
    logging.basicConfig(level=logging.WARNING)
    transcripts = sorted(SECRETS.glob("pair_transcript_*.json"))
    if not transcripts:
        print("no transcript in secrets/")
        return 1
    t = json.loads(transcripts[-1].read_text())
    print(f"Using {transcripts[-1].name}")
    for name, key in variants(t):
        result = await attempt(name, key)
        print(f"  {name:36s} fp={hashlib.sha256(key).hexdigest()[:8]}  -> {result}")
        if result == "SUCCESS":
            return 0
        await asyncio.sleep(2)
    return 1


if __name__ == "__main__":
    sys.exit(asyncio.run(main()))
