"""Parsers for health records the watch streams after ACTIVITY_FETCH.

Layouts from Gadgetbridge CmfActivitySync.java. All little-endian, timestamps in
unix seconds. Fields marked `raw`/`unknown` are not decoded by Gadgetbridge either;
we keep the bytes so nothing is lost.
"""

from __future__ import annotations

import struct
from dataclasses import dataclass, field

from .commands import Cmd


class RecordError(ValueError):
    pass


@dataclass(frozen=True)
class ActivitySample:  # one per minute-ish bucket
    ts: int
    steps: int
    distance: int  # units unconfirmed (likely metres)
    calories: int  # units unconfirmed
    unknown: bytes


@dataclass(frozen=True)
class RawRecord:
    """A record type whose layout nobody has decoded yet."""
    name: str
    raw: bytes


@dataclass(frozen=True)
class HeartRateSample:
    ts: int
    bpm: int
    kind: str  # "auto" (manual/auto) or "workout"


@dataclass(frozen=True)
class RestingHeartRate:
    ts: int
    bpm: int


@dataclass(frozen=True)
class StressSample:
    ts: int
    stress: int


@dataclass(frozen=True)
class Spo2Sample:
    ts: int
    spo2: int


@dataclass(frozen=True)
class SleepStage:
    ts: int
    duration: int  # units unconfirmed
    stage: int  # mapping to light/deep/REM/awake unconfirmed


@dataclass(frozen=True)
class SleepSession:
    start: int
    wakeup: int
    metadata: bytes  # 10 undecoded bytes
    stages: list[SleepStage] = field(default_factory=list)


@dataclass(frozen=True)
class WorkoutSummary:
    raw: bytes  # 32 or 54 bytes (v1) or whole payload (v3); decode later
    version: int


@dataclass(frozen=True)
class GpsPoint:
    ts: int
    lon_raw: int  # scale unconfirmed
    lat_raw: int


@dataclass(frozen=True)
class FetchSince:
    """ACTIVITY_FETCH_ACK_2: the watch says what it will send."""
    since_ts: int
    flags: bytes


def _fixed(payload: bytes, size: int, name: str) -> None:
    if len(payload) % size:
        raise RecordError(f"{name}: {len(payload)} bytes is not a multiple of {size}")


def parse_activity(p: bytes) -> list[ActivitySample]:
    _fixed(p, 32, "activity")
    return [ActivitySample(*struct.unpack_from("<IIII", p, o), unknown=p[o + 16:o + 32])
            for o in range(0, len(p), 32)]


def _pairs(p: bytes, name: str) -> list[tuple[int, int]]:
    _fixed(p, 8, name)
    return [struct.unpack_from("<Ii", p, o) for o in range(0, len(p), 8)]


def parse_heart_rate(p: bytes, kind: str) -> list[HeartRateSample]:
    return [HeartRateSample(ts, v, kind) for ts, v in _pairs(p, "heart rate")]


def parse_resting_heart_rate(p: bytes) -> list[RestingHeartRate] | RawRecord:
    """u32le ts + u8 bpm (decoded from a real Pro 2 capture, 2026-12-08; Gadgetbridge doesn't decode it)."""
    if not p or len(p) % 5:
        return RawRecord(Cmd.HEART_RATE_RESTING.name, p)
    return [RestingHeartRate(*struct.unpack_from("<IB", p, o)) for o in range(0, len(p), 5)]


def parse_stress(p: bytes) -> list[StressSample]:
    return [StressSample(ts, v) for ts, v in _pairs(p, "stress")]


def parse_spo2(p: bytes) -> list[Spo2Sample]:
    return [Spo2Sample(ts, v) for ts, v in _pairs(p, "spo2")]


def parse_sleep(p: bytes) -> SleepSession:
    if len(p) < 18 or (len(p) - 18) % 8:
        raise RecordError(f"sleep: unexpected length {len(p)}")
    start, wake = struct.unpack_from("<II", p, 0)
    stages = [SleepStage(*struct.unpack_from("<IHH", p, o)) for o in range(18, len(p), 8)]
    return SleepSession(start, wake, p[8:18], stages)


def parse_workout_summary(p: bytes, version: int) -> list[WorkoutSummary]:
    if version == 3:
        return [WorkoutSummary(p, 3)]
    size = 32 if len(p) % 32 == 0 else 54 if len(p) % 54 == 0 else 0
    if not size:
        raise RecordError(f"workout summary: {len(p)} bytes not a multiple of 32 or 54")
    return [WorkoutSummary(p[o:o + size], version) for o in range(0, len(p), size)]


def parse_gps(p: bytes) -> list[GpsPoint]:
    _fixed(p, 12, "gps")
    return [GpsPoint(*struct.unpack_from("<Iii", p, o)) for o in range(0, len(p), 12)]


def parse_fetch_since(p: bytes) -> FetchSince:
    if len(p) < 8:
        raise RecordError("fetch ack 2 too short")
    return FetchSince(struct.unpack_from("<I", p)[0], p[4:8])


def parse(cmd: Cmd, payload: bytes):
    """Dispatch a data message to its parser. Returns None for non-record commands."""
    match cmd:
        case Cmd.ACTIVITY_DATA:
            return parse_activity(payload)
        case Cmd.HEART_RATE_MANUAL_AUTO:
            return parse_heart_rate(payload, "auto")
        case Cmd.HEART_RATE_WORKOUT:
            return parse_heart_rate(payload, "workout")
        case Cmd.HEART_RATE_RESTING:
            return parse_resting_heart_rate(payload)
        case Cmd.STRESS:
            return parse_stress(payload)
        case Cmd.SPO2:
            return parse_spo2(payload)
        case Cmd.SLEEP_DATA:
            return parse_sleep(payload)
        case Cmd.WORKOUT_SUMMARY:
            return parse_workout_summary(payload, 1)
        case Cmd.WORKOUT_SUMMARY_V3:
            return parse_workout_summary(payload, 3)
        case Cmd.WORKOUT_GPS:
            return parse_gps(payload)
        case Cmd.ACTIVITY_FETCH_ACK_2:
            return parse_fetch_since(payload)
    return None
