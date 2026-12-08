"""Decode an Android btsnoop_hci.log into ATT writes/notifications and CMF frames.

    uv run tools/btsnoop.py secrets/btsnoop_hci.log [--payloads]

Prints one line per ATT write/notification: time, direction, handle, and for CMF
frames (0xF5 ...) the command name, chunk info and body length. Bodies of
encrypted frames are not printed unless --payloads.
"""

from __future__ import annotations

import argparse
import struct
import sys

from cmfwatch.commands import Cmd
from cmfwatch.frame import HEADER
from cmfwatch.snoop import ATT_NAMES, att_packets


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("path")
    ap.add_argument("--payloads", action="store_true")
    args = ap.parse_args()

    for when, rx, conn, pdu in att_packets(args.path):
        op = pdu[0]
        name = ATT_NAMES.get(op, f"op{op:02x}")
        line = f"{when:%H:%M:%S.%f}"[:-3] + f" {'W->P' if rx else 'P->W'} c{conn:03x} {name:9s}"
        if op in (0x12, 0x52, 0x1B, 0x1D) and len(pdu) >= 3:
            att_handle = struct.unpack_from("<H", pdu, 1)[0]
            value = pdu[3:]
            line += f" h=0x{att_handle:04x} len={len(value):3d} "
            if len(value) >= HEADER.size and value[0] == 0xF5:
                _, ln, c1, n, i, c2 = HEADER.unpack_from(value)
                cmd = Cmd.from_codes(c1, c2)
                label = cmd.name if cmd else f"UNKNOWN {c1:04x}/{c2:04x}"
                line += f"CMF {label} [{i}/{n}] body={ln}"
                if args.payloads:
                    line += f" {value[HEADER.size:].hex()}"
            elif value[:2].isascii() and all(32 <= b < 127 or b in (10, 13) for b in value):
                line += f"ASCII {value.decode()[:9]!r}..."  # never print shell secrets in full
            else:
                line += value[:16].hex()
        elif op in (0x02, 0x03) and len(pdu) >= 3:
            line += f" mtu={struct.unpack_from('<H', pdu, 1)[0]}"
        elif op == 0x01 and len(pdu) >= 5:
            line += f" req=0x{pdu[1]:02x} h=0x{struct.unpack_from('<H', pdu, 2)[0]:04x} err=0x{pdu[4]:02x}"
        print(line)
    return 0


if __name__ == "__main__":
    sys.exit(main())
