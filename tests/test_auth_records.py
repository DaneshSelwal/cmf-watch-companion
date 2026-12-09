import hashlib
import os
import struct

import pytest

from cmfwatch import Cmd, FrameDecoder, encode
from cmfwatch import auth, records


def sha(*p):
    return hashlib.sha256(b"".join(p)).digest()


class FakeWatch:
    """Simulates the watch side of the handshake, written straight from the protocol description."""

    def __init__(self):
        self.secret = os.urandom(16)
        self.k1 = None

    def getsecret(self) -> bytes:
        return f"GETSECRET:{self.secret.hex().upper()},OK\r\n".encode()

    def pair(self, req: bytes) -> bytes:
        r1, signed = req[:16], req[16:48]
        assert signed == sha(r1, self.secret)
        r2 = os.urandom(16)
        self.k1 = sha(r1, r2, self.secret)[:16]
        return r2 + sha(r2, self.secret)


def test_full_pairing_and_session_key():
    watch = FakeWatch()
    secret = auth.parse_getsecret(watch.getsecret())
    assert secret == watch.secret

    r1, req = auth.pair_request(secret)
    # The request travels as a plaintext frame; round-trip it through the codec too.
    [frame] = encode(Cmd.AUTH_PAIR_REQUEST, req)
    [msg] = FrameDecoder().feed(frame)
    reply = watch.pair(msg.payload[:48])

    k1 = auth.pair_reply_to_k1(reply, r1, secret)
    assert k1 == watch.k1

    nonce = os.urandom(16)
    assert auth.session_key(nonce, k1) == sha(nonce, watch.k1)[:16]


def test_pair_reply_with_bad_signature_rejected():
    secret = os.urandom(16)
    r1, _ = auth.pair_request(secret)
    with pytest.raises(auth.AuthError):
        auth.pair_reply_to_k1(os.urandom(48), r1, secret)


def test_getsecret_refused():
    with pytest.raises(auth.AuthError):
        auth.parse_getsecret(b"GETSECRET:00000000000000000000000000000000,ERR")


@pytest.mark.parametrize("text", [
    "00112233445566778899aabbccddeeff",
    "0x00112233445566778899AABBCCDDEEFF",
    "00:11:22:33:44:55:66:77:88:99:aa:bb:cc:dd:ee:ff",
])
def test_parse_key(text):
    assert auth.parse_key(text) == bytes.fromhex("00112233445566778899aabbccddeeff")


def test_parse_key_rejects_short():
    with pytest.raises(auth.AuthError):
        auth.parse_key("abcd")


def test_phone_name_and_time_payloads():
    assert auth.phone_name_payload("Mac") == b"\xa5Mac"
    assert auth.time_payload(0x01020304, -1) == bytes.fromhex("01020304ffffffff")


def test_activity_records():
    raw = struct.pack("<IIII", 1700000000, 120, 90, 5) + bytes(16)
    raw += struct.pack("<IIII", 1700000060, 30, 20, 1) + b"\xff" * 16
    a, b = records.parse(Cmd.ACTIVITY_DATA, raw)
    assert (a.ts, a.steps, a.distance, a.calories) == (1700000000, 120, 90, 5)
    assert b.unknown == b"\xff" * 16


def test_heart_rate_stress_spo2():
    raw = struct.pack("<Ii", 1700000000, 62) + struct.pack("<Ii", 1700000300, 75)
    assert [s.bpm for s in records.parse(Cmd.HEART_RATE_MANUAL_AUTO, raw)] == [62, 75]
    assert records.parse(Cmd.HEART_RATE_WORKOUT, raw)[0].kind == "workout"
    assert records.parse(Cmd.STRESS, raw)[1].stress == 75
    assert records.parse(Cmd.SPO2, raw)[0].spo2 == 62


def test_resting_hr_kept_raw():
    r = records.parse(Cmd.HEART_RATE_RESTING, b"\x01\x02\x03")
    assert isinstance(r, records.RawRecord) and r.raw == b"\x01\x02\x03"


def test_sleep():
    raw = struct.pack("<II", 1700000000, 1700028800) + bytes(range(10))
    raw += struct.pack("<IHH", 1700000000, 1800, 2) + struct.pack("<IHH", 1700001800, 600, 3)
    s = records.parse(Cmd.SLEEP_DATA, raw)
    assert (s.start, s.wakeup, s.metadata) == (1700000000, 1700028800, bytes(range(10)))
    assert [(x.duration, x.stage) for x in s.stages] == [(1800, 2), (600, 3)]


def test_bad_lengths_raise():
    with pytest.raises(records.RecordError):
        records.parse(Cmd.STRESS, b"\x00" * 7)
    with pytest.raises(records.RecordError):
        records.parse(Cmd.SLEEP_DATA, b"\x00" * 20)


def test_workouts_and_gps_and_fetch_ack():
    assert len(records.parse(Cmd.WORKOUT_SUMMARY, bytes(64))) == 2
    assert len(records.parse(Cmd.WORKOUT_SUMMARY, bytes(54))) == 1
    p = records.parse(Cmd.WORKOUT_GPS, struct.pack("<Iii", 1, -2, 3))[0]
    assert (p.ts, p.lon_raw, p.lat_raw) == (1, -2, 3)
    f = records.parse(Cmd.ACTIVITY_FETCH_ACK_2, struct.pack("<I", 1700000000) + b"\x01\x02\x03\x04")
    assert f.since_ts == 1700000000 and f.flags == b"\x01\x02\x03\x04"


def test_resting_heart_rate_real_capture():
    # Decrypted from a real Nothing X <-> Pro 2 sync (2026-12-08 22:05:43, 73 bpm).
    r = records.parse(Cmd.HEART_RATE_RESTING, bytes.fromhex("e738186b49"))
    assert r == [records.RestingHeartRate(1796749543, 73)]

