"""Minimal btsnoop (Android HCI snoop log) reader: yields ATT PDUs."""

from __future__ import annotations

import struct
from collections import defaultdict
from datetime import datetime, timedelta

EPOCH_DELTA_US = 0x00DCDDB30F2F8000  # btsnoop epoch (year 0) -> unix epoch
ATT_NAMES = {0x12: "WRITE_REQ", 0x52: "WRITE_CMD", 0x1B: "NOTIFY", 0x1D: "INDICATE",
             0x0A: "READ_REQ", 0x0B: "READ_RSP", 0x13: "WRITE_RSP", 0x01: "ERROR",
             0x02: "MTU_REQ", 0x03: "MTU_RSP"}


def records(path: str):
    with open(path, "rb") as f:
        if f.read(8) != b"btsnoop\0":
            raise SystemExit("not a btsnoop file")
        _version, datalink = struct.unpack(">II", f.read(8))
        if datalink != 1002:
            raise SystemExit(f"unsupported datalink {datalink}")
        while hdr := f.read(24):
            if len(hdr) < 24:
                break
            _orig, incl, flags, _drops, ts = struct.unpack(">IIIIq", hdr)
            data = f.read(incl)
            when = datetime(1970, 1, 1) + timedelta(microseconds=ts - EPOCH_DELTA_US)
            yield when, flags & 1, data  # flags bit0: 1 = received (controller->host)


def att_packets(path: str):
    """Reassemble ACL -> L2CAP and yield ATT PDUs (CID 4)."""
    partial: dict[tuple[int, int], bytearray] = {}
    want: dict[tuple[int, int], int] = defaultdict(int)
    for when, rx, data in records(path):
        if not data or data[0] != 0x02:  # H4 ACL
            continue
        handle_flags, _length = struct.unpack_from("<HH", data, 1)
        conn, pb = handle_flags & 0x0FFF, (handle_flags >> 12) & 0x3
        payload = data[5:]
        key = (conn, rx)
        if pb in (0b00, 0b10):  # start of L2CAP PDU
            if len(payload) < 4:
                continue
            l2len, _cid = struct.unpack_from("<HH", payload)
            partial[key] = bytearray(payload)
            want[key] = l2len + 4
        elif pb == 0b01 and key in partial:  # continuation
            partial[key] += payload
        else:
            continue
        buf = partial.get(key)
        if buf is not None and len(buf) >= want[key]:
            l2len, cid = struct.unpack_from("<HH", buf)
            del partial[key]
            if cid == 4:
                yield when, rx, conn, bytes(buf[4:4 + l2len])
