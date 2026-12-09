"""Decrypt a Nothing X <-> watch Bluetooth capture and run our record parsers on the real data.

    uv run tools/decrypt_snoop.py secrets/snoop2/btsnoop_hci.log [--key secrets/watch_key.txt] [--hex]

Uses the long-term key K1 and follows each connection's nonce to derive the session key.
Prints one line per decoded message; record messages are parsed with cmfwatch.records,
so this checks the parsers against what the watch really sends. Prints no key material.
"""

from __future__ import annotations

import argparse
import logging
import struct
import sys
from collections import Counter
from datetime import datetime, timezone

from cmfwatch import records
from cmfwatch.auth import parse_key, session_key
from cmfwatch.commands import Cmd
from cmfwatch.frame import FrameDecoder
from cmfwatch.snoop import att_packets

logging.disable(logging.CRITICAL)  # decoder logs wrong-key noise for frames from before the re-pair


def ts(t: int) -> str:
    return datetime.fromtimestamp(t, timezone.utc).astimezone().strftime("%m-%d %H:%M")


def summarize(cmd: Cmd, payload: bytes) -> str:
    try:
        r = records.parse(cmd, payload)
    except records.RecordError as e:
        return f"PARSE ERROR: {e}"
    if r is None:
        return ""
    if isinstance(r, records.SleepSession):
        return f"sleep {ts(r.start)} -> {ts(r.wakeup)}, {len(r.stages)} stages, codes {sorted({s.stage for s in r.stages})}"
    if isinstance(r, records.RawRecord):
        return f"raw {len(r.raw)} B"
    if isinstance(r, records.FetchSince):
        return f"since {ts(r.since_ts)} flags {r.flags.hex()}"
    if not r:
        return "0 records"
    first, last = r[0], r[-1]
    t0 = getattr(first, "ts", None)
    t1 = getattr(last, "ts", None)
    span = f" {ts(t0)}..{ts(t1)}" if t0 is not None else ""
    vals = ""
    if isinstance(first, records.ActivitySample):
        vals = f" steps={sum(x.steps for x in r)} cal={sum(x.calories for x in r)}"
    elif isinstance(first, records.HeartRateSample):
        b = [x.bpm for x in r]
        vals = f" bpm {min(b)}-{max(b)}"
    elif isinstance(first, (records.StressSample, records.Spo2Sample)):
        v = [getattr(x, "stress", None) or getattr(x, "spo2", 0) for x in r]
        vals = f" values {min(v)}-{max(v)}"
    return f"{len(r)} x {type(first).__name__}{span}{vals}"


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("path")
    ap.add_argument("--key", default="secrets/watch_key.txt")
    ap.add_argument("--hex", action="store_true", help="also print payload hex for non-auth messages")
    args = ap.parse_args()
    k1 = parse_key(open(args.key).read())

    decoders: dict[tuple, FrameDecoder] = {}
    keys: dict[int, bytes] = {}
    counts: Counter = Counter()
    errors = 0
    for when, rx, conn, pdu in att_packets(args.path):
        if pdu[0] not in (0x12, 0x52, 0x1B, 0x1D) or len(pdu) < 4:
            continue
        handle = struct.unpack_from("<H", pdu, 1)[0]
        value = bytes(pdu[3:])
        d = decoders.setdefault((conn, rx, handle), FrameDecoder())
        if d._buf == b"" and value[:1] != b"\xf5":
            continue  # not a CMF frame (shell, battery, ...)
        d.key = keys.get(conn, k1)
        for m in d.feed(value):
            name = m.cmd.name if m.cmd else f"UNKNOWN {m.cmd1:04x}/{m.cmd2:04x}"
            if m.cmd == Cmd.AUTH_NONCE_REPLY:
                keys[conn] = session_key(m.payload, k1)
                for (c, _, _), other in decoders.items():
                    if c == conn:
                        other.key = keys[conn]
            counts[name] += 1
            info = summarize(m.cmd, m.payload) if m.cmd else ""
            if info.startswith("PARSE ERROR"):
                errors += 1
            secret = m.cmd in (Cmd.AUTH_PAIR_REQUEST, Cmd.AUTH_PAIR_REPLY, Cmd.AUTH_NONCE_REPLY)
            extra = f" {m.payload[:48].hex()}" if args.hex and not secret and not info else ""
            print(f"{when:%H:%M:%S} {'W->P' if rx else 'P->W'} c{conn:03x} {name:28s} {len(m.payload):5d} B {info}{extra}")
    print("\nmessage counts:")
    for name, n in counts.most_common():
        print(f"  {n:4d}  {name}")
    print(f"parse errors: {errors}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
