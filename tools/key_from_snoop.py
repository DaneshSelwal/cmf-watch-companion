"""Recover the long-term key K1 from an HCI snoop capture of a pairing, and verify it.

    uv run tools/key_from_snoop.py secrets/snoop2/btsnoop_hci.log [--save]

Needs the watch's APP_SECRET S (from `AT GETSECRET`, saved in secrets/pair_transcript_*.json).
K1 = SHA256(R1 || R2 || S)[:16], where R1/R2 are the plaintext AUTH_PAIR_REQUEST/REPLY randoms.
The key is verified by decrypting the AUTH_WATCH_MAC that follows (CRC must match) and by
running the nonce -> session key -> AUTHENTICATED_CONFIRM_REPLY chain. Never prints the key.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import struct
import sys
from pathlib import Path

from cmfwatch import auth
from cmfwatch.commands import Cmd
from cmfwatch.frame import HEADER, aes_decrypt, crc32_le
from cmfwatch.snoop import att_packets

SECRETS = Path(__file__).resolve().parent.parent / "secrets"


def sha(*p: bytes) -> bytes:
    return hashlib.sha256(b"".join(p)).digest()


def cmf_frames(path: str):
    """Yield (time, direction, Cmd|None, body) for every single-chunk CMF frame."""
    for when, rx, _conn, pdu in att_packets(path):
        if pdu[0] not in (0x12, 0x52, 0x1B) or len(pdu) < 3 + HEADER.size:
            continue
        value = pdu[3:]
        if value[0] != 0xF5:
            continue
        _, ln, c1, n, i, c2 = HEADER.unpack_from(value)
        yield when, ("W->P" if rx else "P->W"), Cmd.from_codes(c1, c2), value[HEADER.size:HEADER.size + ln]


def decrypt_ok(body: bytes, key: bytes) -> bytes | None:
    try:
        plain = aes_decrypt(body, key)
    except ValueError:
        return None
    return plain[:-4] if crc32_le(plain[:-4]) == plain[-4:] else None


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("path")
    ap.add_argument("--save", action="store_true", help="write verified key to secrets/watch_key.txt")
    args = ap.parse_args()

    transcripts = sorted(SECRETS.glob("pair_transcript_*.json"))
    if not transcripts:
        print("No secrets/pair_transcript_*.json with the watch secret S.")
        return 1
    s = bytes.fromhex(json.loads(transcripts[-1].read_text())["secret"])

    frames = list(cmf_frames(args.path))
    print(f"{len(frames)} CMF frames in capture")
    found = None
    for idx, (when, d, cmd, body) in enumerate(frames):
        if cmd is Cmd.AUTH_PAIR_REQUEST and d == "P->W":
            r1, sig1 = body[:16], body[16:48]
            print(f"{when:%H:%M:%S} AUTH_PAIR_REQUEST: R1 signature with our S "
                  f"{'matches' if sig1 == sha(r1, s) else 'DOES NOT match'}")
            for when2, d2, cmd2, body2 in frames[idx + 1:]:
                if cmd2 is Cmd.AUTH_PAIR_REPLY and d2 == "W->P":
                    r2, sig2 = body2[:16], body2[16:48]
                    ok2 = sig2 == sha(r2, s)
                    print(f"{when2:%H:%M:%S} AUTH_PAIR_REPLY:   R2 signature {'matches' if ok2 else 'DOES NOT match'}")
                    found = (idx, sha(r1, r2, s)[:16])
                    break

    if found is None:
        print("No AUTH_PAIR_REQUEST/REPLY in this capture. Was the snoop log on during pairing?")
        return 1

    idx, k1 = found
    fp = hashlib.sha256(k1).hexdigest()[:8]
    print(f"Candidate K1 fingerprint {fp}")

    # Verify: decrypt the auth chain after pairing.
    session = None
    checks = []
    for when, d, cmd, body in frames[idx:]:
        if cmd is Cmd.AUTH_WATCH_MAC and body:
            checks.append(("AUTH_WATCH_MAC decrypts with K1", decrypt_ok(body, k1) is not None))
        elif cmd is Cmd.AUTH_NONCE_REPLY and body:
            nonce = decrypt_ok(body, k1)
            checks.append(("AUTH_NONCE_REPLY decrypts with K1", nonce is not None))
            if nonce is not None:
                session = auth.session_key(nonce, k1)
        elif cmd is Cmd.AUTHENTICATED_CONFIRM_REPLY and body and session:
            checks.append(("CONFIRM_REPLY decrypts with session key", decrypt_ok(body, session) is not None))
            break
    for name, ok in checks:
        print(f"  {'PASS' if ok else 'FAIL'}  {name}")
    verified = bool(checks) and all(ok for _, ok in checks)
    print("K1 VERIFIED" if verified else "K1 NOT verified")

    if verified and args.save:
        target = SECRETS / "watch_key.txt"
        if target.exists():
            target.rename(SECRETS / f"watch_key.replaced-{int(target.stat().st_mtime)}.txt")
        fd = os.open(target, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(fd, "w") as f:
            f.write(k1.hex() + "\n")
        print(f"Saved to secrets/watch_key.txt (fingerprint {fp})")
    return 0 if verified else 1


if __name__ == "__main__":
    sys.exit(main())
