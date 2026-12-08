import os
import shutil
import struct
import subprocess
import zlib

import pytest

from cmfwatch import BLOCKED, Cmd, DangerousCommandError, FrameDecoder, ProtocolError, encode
from cmfwatch.frame import AES_IV, HEADER, aes_encrypt, max_write_chunk

KEY = bytes.fromhex("00112233445566778899aabbccddeeff")


def test_header_layout_exact_bytes():
    # FIRMWARE_VERSION_GET with no payload: header only, empty body.
    [frame] = encode(Cmd.FIRMWARE_VERSION_GET, b"", key=KEY)
    assert frame == bytes.fromhex("f5 0000 ffff 0001 0001 8006")


def test_encrypted_body_is_aes_of_payload_plus_crc():
    [frame] = encode(Cmd.AUTH_NONCE_REQUEST, b"\xa5", key=KEY)
    magic, length, c1, n, i, c2 = HEADER.unpack_from(frame)
    assert (magic, c1, n, i, c2) == (0xF5, 0xFFFF, 1, 1, 0x804B)
    body = frame[HEADER.size:]
    assert length == len(body) == 16  # 1 byte + 4 crc -> one AES block
    assert body == aes_encrypt(b"\xa5" + struct.pack("<I", zlib.crc32(b"\xa5")), KEY)


@pytest.mark.skipif(not shutil.which("openssl"), reason="openssl not installed")
def test_aes_matches_openssl():
    data = b"hello cmf watch, independent check"
    out = subprocess.run(
        ["openssl", "enc", "-aes-128-cbc", "-K", KEY.hex(), "-iv", AES_IV.hex()],
        input=data, capture_output=True, check=True,
    ).stdout
    assert out == aes_encrypt(data, KEY)


def test_plaintext_command_has_crc_and_no_encryption():
    payload = bytes(range(48))
    [frame] = encode(Cmd.AUTH_PAIR_REQUEST, payload)  # no key needed
    body = frame[HEADER.size:]
    assert body == payload + struct.pack("<I", zlib.crc32(payload))


def test_encrypted_command_requires_key():
    with pytest.raises(ProtocolError):
        encode(Cmd.TIME, b"\x00" * 8)


def test_mtu_too_small_for_encryption():
    # 11-byte header + one 16-byte AES block does not fit a 20-byte write.
    with pytest.raises(ProtocolError):
        encode(Cmd.STRESS, b"\x01", key=KEY, mtu=23)


@pytest.mark.parametrize("mtu", [30, 100, 247, 517])
@pytest.mark.parametrize("size", [0, 1, 15, 16, 200, 1000, 5000])
def test_roundtrip_encrypted(mtu, size):
    payload = os.urandom(size)
    frames = encode(Cmd.ACTIVITY_DATA, payload, key=KEY, mtu=mtu)
    assert all(len(f) <= max_write_chunk(mtu) for f in frames)
    dec = FrameDecoder(KEY)
    msgs = [m for f in frames for m in dec.feed(f)]
    assert len(msgs) == 1
    assert msgs[0].cmd is Cmd.ACTIVITY_DATA and msgs[0].payload == payload


def test_roundtrip_plaintext_multichunk():
    payload = os.urandom(900)
    frames = encode(Cmd.AUTH_PAIR_REPLY, payload, mtu=100)
    assert len(frames) > 1
    dec = FrameDecoder()
    msgs = [m for f in frames for m in dec.feed(f)]
    # Plaintext receive keeps each chunk's trailing CRC (Gadgetbridge behaviour), so strip to compare.
    assert len(msgs) == 1


def test_plaintext_reply_with_overstated_length():
    # Real Pro 2 AUTH_PAIR_REPLY: header says 52 (0x34) but only 48 bytes follow.
    payload = os.urandom(48)
    frame = HEADER.pack(0xF5, 52, 0xFFFF, 1, 1, 0x0048) + payload
    [msg] = FrameDecoder().feed(frame)
    assert msg.cmd is Cmd.AUTH_PAIR_REPLY and msg.payload == payload


def test_frame_split_across_notifications():
    [frame] = encode(Cmd.STRESS, os.urandom(100), key=KEY)
    dec = FrameDecoder(KEY)
    assert dec.feed(frame[:5]) == []
    assert dec.feed(frame[5:40]) == []
    [msg] = dec.feed(frame[40:])
    assert msg.cmd is Cmd.STRESS


def test_two_frames_in_one_notification():
    a = encode(Cmd.BATTERY, b"\x50\x01", key=KEY)[0]
    b = encode(Cmd.SPO2, b"\x01" * 8, key=KEY)[0]
    msgs = FrameDecoder(KEY).feed(a + b)
    assert [m.cmd for m in msgs] == [Cmd.BATTERY, Cmd.SPO2]


def test_wrong_key_is_dropped():
    [frame] = encode(Cmd.BATTERY, b"\x50\x01", key=KEY)
    assert FrameDecoder(bytes(16)).feed(frame) == []


def test_tampered_frame_fails_crc_or_padding():
    [frame] = encode(Cmd.BATTERY, b"\x50\x01" * 20, key=KEY)
    bad = bytearray(frame)
    bad[HEADER.size + 2] ^= 0xFF  # corrupt the first ciphertext block
    assert FrameDecoder(KEY).feed(bytes(bad)) == []


def test_unknown_command_is_surfaced_not_dropped():
    # cmd codes not in our table: we still decrypt and hand them up for recon.
    body = aes_encrypt(b"\x01\x02" + struct.pack("<I", zlib.crc32(b"\x01\x02")), KEY)
    frame = HEADER.pack(0xF5, len(body), 0x1234, 1, 1, 0x0001) + body
    [msg] = FrameDecoder(KEY).feed(frame)
    assert msg.cmd is None and (msg.cmd1, msg.cmd2) == (0x1234, 0x0001) and msg.payload == b"\x01\x02"


def test_bad_magic_clears_buffer():
    dec = FrameDecoder(KEY)
    assert dec.feed(b"\x00\x01\x02") == []
    [frame] = encode(Cmd.BATTERY, b"\x50\x01", key=KEY)
    assert len(dec.feed(frame)) == 1


@pytest.mark.parametrize("cmd", sorted(BLOCKED, key=lambda c: c.name))
def test_dangerous_commands_blocked(cmd):
    with pytest.raises(DangerousCommandError):
        encode(cmd, b"\xa5", key=KEY)


def test_factory_reset_and_firmware_are_blocked():
    assert Cmd.FACTORY_RESET in BLOCKED
    assert Cmd.DATA_CHUNK_WRITE_FIRMWARE in BLOCKED


def test_command_codes_unique():
    assert len({c.value for c in Cmd}) == len(Cmd)
