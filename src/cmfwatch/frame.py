"""Frame encoding/decoding (port of Gadgetbridge CmfCharacteristic.java).

Wire format of one frame (header big-endian):

    F5 | len:u16 | cmd1:u16 | chunk_count:u16 | chunk_index:u16 (1-based) | cmd2:u16 | body[len]

Encrypted body:  AES-128-CBC/PKCS7( chunk || crc32_le(chunk) ), fixed IV.
Plaintext body:  chunk || crc32_le(chunk)
A long payload is split into chunks; each chunk gets its own CRC (and its own
encryption), and the receiver concatenates the decoded chunks.
"""

from __future__ import annotations

import logging
import math
import struct
import zlib
from dataclasses import dataclass

from cryptography.hazmat.primitives import padding
from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes

from .commands import BLOCKED, PLAINTEXT, Cmd, DangerousCommandError

log = logging.getLogger(__name__)

HEADER = struct.Struct(">BHHHHH")  # 11 bytes
MAGIC = 0xF5
AES_IV = bytes([0x50, 0x51, 0x52, 0x53, 0x54, 0x55, 0x56, 0x57,
                0x60, 0x61, 0x62, 0x63, 0x64, 0x65, 0x66, 0x5A])
DEFAULT_MTU = 247


class ProtocolError(ValueError):
    pass


@dataclass(frozen=True)
class Message:
    cmd: Cmd | None  # None = command code not in our table (worth logging during recon)
    cmd1: int
    cmd2: int
    payload: bytes


def crc32_le(data: bytes) -> bytes:
    return struct.pack("<I", zlib.crc32(data) & 0xFFFFFFFF)


def aes_encrypt(data: bytes, key: bytes) -> bytes:
    padder = padding.PKCS7(128).padder()
    padded = padder.update(data) + padder.finalize()
    enc = Cipher(algorithms.AES(key), modes.CBC(AES_IV)).encryptor()
    return enc.update(padded) + enc.finalize()


def aes_decrypt(data: bytes, key: bytes) -> bytes:
    dec = Cipher(algorithms.AES(key), modes.CBC(AES_IV)).decryptor()
    padded = dec.update(data) + dec.finalize()
    unpadder = padding.PKCS7(128).unpadder()
    return unpadder.update(padded) + unpadder.finalize()


def max_write_chunk(mtu: int) -> int:
    """Largest ATT write value for a given MTU (Gadgetbridge calcMaxWriteChunk)."""
    return min(512, max(23, mtu) - 3)


def is_encrypted(cmd: Cmd | None) -> bool:
    return cmd is None or cmd not in PLAINTEXT


def encode(cmd: Cmd, payload: bytes = b"", key: bytes | None = None, mtu: int = DEFAULT_MTU,
           allow_dangerous: bool = False) -> list[bytes]:
    """Build the list of GATT writes that carry `payload` for `cmd`."""
    if cmd in BLOCKED and not allow_dangerous:
        raise DangerousCommandError(f"{cmd.name} is blocked (writes flash or wipes the watch)")

    write_max = max_write_chunk(mtu)
    if is_encrypted(cmd):
        if key is None or len(key) != 16:
            raise ProtocolError(f"{cmd.name} needs a 16-byte key")
        if not payload:
            bodies = [b""]  # Gadgetbridge sends an empty body, not an encrypted CRC
        else:
            max_plain = ((write_max - HEADER.size) // 16) * 16 - 4 - 1
            if max_plain < 1:
                raise ProtocolError(f"MTU {mtu} too small for an encrypted frame (need >= 30)")
            bodies = [aes_encrypt(c + crc32_le(c), key) for c in _split(payload, max_plain)]
    else:
        max_plain = write_max - HEADER.size - 4 - 2
        bodies = [c + crc32_le(c) for c in _split(payload, max_plain)] if payload else [b""]

    n = len(bodies)
    return [HEADER.pack(MAGIC, len(b), cmd.cmd1, n, i + 1, cmd.cmd2) + b for i, b in enumerate(bodies)]


def _split(data: bytes, size: int) -> list[bytes]:
    return [data[i * size:(i + 1) * size] for i in range(math.ceil(len(data) / size))]


class FrameDecoder:
    """Feed it raw notification values from one characteristic; get whole messages out.

    Handles frames split across notifications and payloads split into chunks.
    One decoder per notify characteristic (command READ, data READ).
    """

    def __init__(self, key: bytes | None = None):
        self.key = key
        self._buf = bytearray()
        self._chunks: dict[tuple[int, int], tuple[int, bytearray]] = {}  # codes -> (next index, data)

    def feed(self, data: bytes) -> list[Message]:
        self._buf += data
        out: list[Message] = []
        while self._buf:
            if self._buf[0] != MAGIC:
                log.error("bad frame start 0x%02x, dropping %d bytes", self._buf[0], len(self._buf))
                self._buf.clear()
                break
            if len(self._buf) < HEADER.size:
                break
            _, length, cmd1, count, index, cmd2 = HEADER.unpack_from(self._buf)
            # Quirk (confirmed on a Pro 2): plaintext replies declare len = payload + 4 (a CRC)
            # but omit the CRC. Gadgetbridge only checks len against the bytes after the
            # 3-byte prefix, which tolerates that; we use the same rule.
            if len(self._buf) < 3 + length:
                break  # wait for the rest of this frame
            end = min(HEADER.size + length, len(self._buf))
            body = bytes(self._buf[HEADER.size:end])
            del self._buf[:end]
            msg = self._frame(cmd1, cmd2, count, index, body)
            if msg is not None:
                out.append(msg)
        return out

    def _frame(self, cmd1: int, cmd2: int, count: int, index: int, body: bytes) -> Message | None:
        cmd = Cmd.from_codes(cmd1, cmd2)
        codes = (cmd1, cmd2)

        if not body:
            chunk = b""
        elif is_encrypted(cmd):
            if self.key is None:
                log.error("encrypted frame %04x/%04x but no key", cmd1, cmd2)
                return None
            try:
                plain = aes_decrypt(body, self.key)
            except ValueError:
                log.error("decrypt failed for %04x/%04x (wrong key?)", cmd1, cmd2)
                self._chunks.pop(codes, None)
                # AUTH_FAILED arrives in plaintext; on a Pro 2 the body was ASCII "restar" ("restart").
                return Message(cmd, cmd1, cmd2, body) if cmd is Cmd.AUTH_FAILED else None
            chunk, crc = plain[:-4], plain[-4:]
            if crc32_le(chunk) != crc:
                log.error("CRC mismatch for %04x/%04x", cmd1, cmd2)
                self._chunks.pop(codes, None)
                return None
        else:
            # Plaintext from the watch: Gadgetbridge takes the whole body and does not check a CRC.
            chunk = body

        if count <= 1:
            return Message(cmd, cmd1, cmd2, chunk)

        expected, acc = self._chunks.get(codes, (1, bytearray()))
        if index != expected:
            log.warning("chunk %d/%d for %04x/%04x out of order (expected %d)", index, count, cmd1, cmd2, expected)
            if index != 1:
                return None
            acc = bytearray()
        acc += chunk
        if index < count:
            self._chunks[codes] = (index + 1, acc)
            return None
        self._chunks.pop(codes, None)
        return Message(cmd, cmd1, cmd2, bytes(acc))
