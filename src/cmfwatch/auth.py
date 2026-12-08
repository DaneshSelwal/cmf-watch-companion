"""Authentication maths (port of the auth parts of Gadgetbridge CmfWatchProSupport.java).

Pairing (once, creates long-term key K1):
    phone -> shell WRITE   "AT GETSECRET"
    watch -> shell READ    "GETSECRET:<32 hex = S>,OK"
    phone -> AUTH_PAIR_REQUEST  R1 || SHA256(R1 || S)                (plaintext)
    watch -> AUTH_PAIR_REPLY    R2 || SHA256(R2 || S)                (plaintext)
    K1 = SHA256(R1 || R2 || S)[:16]

Every connection (with K1 as the AES key until the nonce arrives):
    phone -> AUTH_PHONE_NAME           A5 || utf8(name)
    watch -> AUTH_WATCH_MAC
    phone -> AUTH_NONCE_REQUEST        A5
    watch -> AUTH_NONCE_REPLY          nonce
    session key = SHA256(nonce || K1)[:16]
    phone -> AUTHENTICATED_CONFIRM_REQUEST  A5   (encrypted with session key)
    watch -> AUTHENTICATED_CONFIRM_REPLY    -> authenticated
"""

from __future__ import annotations

import hashlib
import hmac
import os
import re
import struct

from .commands import A5

GETSECRET_REQUEST = b"AT GETSECRET"


class AuthError(RuntimeError):
    pass


def _sha256(*parts: bytes) -> bytes:
    h = hashlib.sha256()
    for p in parts:
        h.update(p)
    return h.digest()


def parse_key(text: str) -> bytes:
    """Parse a 16-byte key typed as hex (accepts 0x prefix, spaces, colons)."""
    t = text.strip()
    if t.lower().startswith("0x"):
        t = t[2:]
    t = re.sub(r"[\s:-]", "", t)
    if not re.fullmatch(r"[0-9a-fA-F]{32}", t):
        raise AuthError("key must be 32 hex characters (16 bytes)")
    return bytes.fromhex(t)


def parse_getsecret(reply: bytes) -> bytes:
    text = reply.decode("ascii", errors="replace").strip()
    if not text.startswith("GETSECRET:"):
        raise AuthError(f"unexpected shell reply: {text!r}")
    if not text.endswith(",OK"):
        raise AuthError(f"watch refused GETSECRET: {text!r}")
    return bytes.fromhex(text[10:42])


def pair_request(secret: bytes, r1: bytes | None = None) -> tuple[bytes, bytes]:
    """Return (R1, AUTH_PAIR_REQUEST payload)."""
    r1 = os.urandom(16) if r1 is None else r1
    return r1, r1 + _sha256(r1, secret)


def pair_reply_to_k1(payload: bytes, r1: bytes, secret: bytes) -> bytes:
    """Verify the watch's AUTH_PAIR_REPLY and derive the long-term key K1."""
    if len(payload) < 48:
        raise AuthError(f"pair reply too short ({len(payload)} bytes)")
    r2, signed = payload[:16], payload[16:48]
    if not hmac.compare_digest(signed, _sha256(r2, secret)):
        raise AuthError("watch's random2 signature does not match")
    return _sha256(r1, r2, secret)[:16]


def phone_name_payload(name: str) -> bytes:
    return bytes([A5]) + name.encode("utf-8")


def session_key(nonce: bytes, k1: bytes) -> bytes:
    return _sha256(nonce, k1)[:16]


def time_payload(unix_seconds: int, utc_offset_ms: int) -> bytes:
    """TIME command payload. Note: big-endian, unlike the data records."""
    return struct.pack(">ii", unix_seconds, utc_offset_ms)
