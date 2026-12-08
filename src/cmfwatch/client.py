"""Async BLE client for the CMF watch (bleak).

Flow mirrors Gadgetbridge CmfWatchProSupport: subscribe to the command, data and
shell notify characteristics, then either negotiate a new key (pair) or
authenticate with an existing K1.
"""

from __future__ import annotations

import asyncio
import logging

from bleak import BleakClient
from bleak.backends.device import BLEDevice

from . import auth
from .commands import (
    A5, CHAR_COMMAND_READ, CHAR_COMMAND_WRITE, CHAR_DATA_READ, CHAR_DATA_WRITE, CHAR_FIRMWARE_READ,
    CHAR_SHELL_READ, CHAR_SHELL_WRITE, FORBIDDEN_WRITE_CHARS, Cmd,
)
from .frame import FrameDecoder, Message, encode

log = logging.getLogger(__name__)

BATTERY_LEVEL_CHAR = "00002a19-0000-1000-8000-00805f9b34fb"


class CmfClient:
    def __init__(self, device: BLEDevice | str, phone_name: str = "cmfwatch-mac", timeout: float = 10.0):
        self._ble = BleakClient(device, timeout=20)
        self.phone_name = phone_name
        self.timeout = timeout
        self.key: bytes | None = None
        self.cmd_decoder = FrameDecoder()
        self.data_decoder = FrameDecoder()
        self.messages: asyncio.Queue[Message] = asyncio.Queue()
        self.unhandled: list[Message] = []
        self._shell = bytearray()
        self._shell_event = asyncio.Event()

    # --- connection -------------------------------------------------------
    async def __aenter__(self) -> "CmfClient":
        await self._ble.connect()
        log.info("connected, MTU=%s", self._ble.mtu_size)
        await self._ble.start_notify(CHAR_COMMAND_READ, self._on_cmd)
        await self._ble.start_notify(CHAR_DATA_READ, self._on_data)
        await self._ble.start_notify(CHAR_SHELL_READ, self._on_shell)
        # Gadgetbridge also subscribes to the firmware notify channel (read-only).
        await self._ble.start_notify(CHAR_FIRMWARE_READ, self._on_data)
        return self

    async def __aexit__(self, *exc) -> None:
        await self._ble.disconnect()

    @property
    def mtu(self) -> int:
        return self._ble.mtu_size

    def _set_key(self, key: bytes) -> None:
        self.key = key
        self.cmd_decoder.key = key
        self.data_decoder.key = key

    # --- notifications ----------------------------------------------------
    def _on_cmd(self, _char, data: bytearray) -> None:
        log.debug("notify cmd  (%d B): %s", len(data), data.hex())
        for m in self.cmd_decoder.feed(bytes(data)):
            self.messages.put_nowait(m)

    def _on_data(self, _char, data: bytearray) -> None:
        log.debug("notify data (%d B): %s", len(data), data[:11].hex())
        for m in self.data_decoder.feed(bytes(data)):
            self.messages.put_nowait(m)

    def _on_shell(self, _char, data: bytearray) -> None:
        # Shell replies carry the pairing secret: log the length only.
        log.debug("notify shell (%d B)", len(data))
        self._shell += data
        self._shell_event.set()

    # --- sending ----------------------------------------------------------
    async def _write(self, char: str, data: bytes) -> None:
        if char in FORBIDDEN_WRITE_CHARS:
            raise PermissionError(f"refusing to write to {char}")
        # Android (and so Gadgetbridge) defaults to write-without-response when a
        # characteristic supports it; all CMF write characteristics do.
        log.debug("write %s: %s", char[:8], data.hex())
        await self._ble.write_gatt_char(char, data, response=False)

    async def send(self, cmd: Cmd, payload: bytes = b"", data_channel: bool = False) -> None:
        char = CHAR_DATA_WRITE if data_channel else CHAR_COMMAND_WRITE
        for frame in encode(cmd, payload, key=self.key, mtu=self.mtu):
            await self._write(char, frame)
        log.debug("sent %s (%d bytes payload)", cmd.name, len(payload))

    async def wait_for(self, *cmds: Cmd, timeout: float | None = None) -> Message:
        """Wait for one of `cmds`; other messages are kept in self.unhandled."""
        loop = asyncio.get_running_loop()
        deadline = loop.time() + (timeout or self.timeout)
        while True:
            remaining = deadline - loop.time()
            if remaining <= 0:
                raise TimeoutError(f"no {', '.join(c.name for c in cmds)} within timeout")
            m = await asyncio.wait_for(self.messages.get(), remaining)
            if m.cmd is Cmd.AUTH_FAILED and Cmd.AUTH_FAILED not in cmds:
                raise auth.AuthError(f"watch replied AUTH_FAILED (payload {m.payload.hex() or 'empty'})")
            if m.cmd in cmds:
                return m
            self.unhandled.append(m)

    # --- auth -------------------------------------------------------------
    async def _shell_request(self, data: bytes) -> bytes:
        self._shell.clear()
        self._shell_event.clear()
        await self._write(CHAR_SHELL_WRITE, data)
        loop = asyncio.get_running_loop()
        deadline = loop.time() + self.timeout
        while b",OK" not in self._shell and b"ERR" not in self._shell.upper():
            remaining = deadline - loop.time()
            if remaining <= 0:
                raise TimeoutError(f"shell reply incomplete: {bytes(self._shell)!r}")
            self._shell_event.clear()
            await asyncio.wait_for(self._shell_event.wait(), remaining)
        return bytes(self._shell)

    async def pair(self, transcript: dict | None = None) -> bytes:
        """Negotiate a NEW long-term key K1 with the watch and return it.

        This likely replaces the key of any app paired before (Nothing X / Gadgetbridge).
        If `transcript` is given, the exchanged values are stored in it (secret material!).
        """
        secret = auth.parse_getsecret(await self._shell_request(auth.GETSECRET_REQUEST))
        r1, req = auth.pair_request(secret)
        await self.send(Cmd.AUTH_PAIR_REQUEST, req)
        # Generous timeout: the watch may ask the user to confirm on screen.
        reply = await self.wait_for(Cmd.AUTH_PAIR_REPLY, timeout=60)
        if transcript is not None:
            transcript.update(secret=secret.hex(), r1=r1.hex(), reply=reply.payload.hex())
        return auth.pair_reply_to_k1(reply.payload, r1, secret)

    async def authenticate(self, k1: bytes) -> None:
        self._set_key(k1)
        await self.send(Cmd.AUTH_PHONE_NAME, auth.phone_name_payload(self.phone_name))
        await self.wait_for(Cmd.AUTH_WATCH_MAC)
        await self.send(Cmd.AUTH_NONCE_REQUEST, bytes([A5]))
        nonce = await self.wait_for(Cmd.AUTH_NONCE_REPLY)
        self._set_key(auth.session_key(nonce.payload, k1))
        await self.send(Cmd.AUTHENTICATED_CONFIRM_REQUEST, bytes([A5]))
        await self.wait_for(Cmd.AUTHENTICATED_CONFIRM_REPLY)
        log.info("authenticated")

    # --- simple read-only queries -----------------------------------------
    async def firmware_version(self) -> str:
        await self.send(Cmd.FIRMWARE_VERSION_GET, bytes([A5]))  # Nothing X sends a5
        m = await self.wait_for(Cmd.FIRMWARE_VERSION_RET)
        return ".".join(str(b) for b in m.payload)

    async def serial_number(self) -> str:
        await self.send(Cmd.SERIAL_NUMBER_GET, b"\x00")  # Nothing X sends 00; empty gets no reply
        p = (await self.wait_for(Cmd.SERIAL_NUMBER_RET)).payload
        return p[1:1 + p[0]].decode("ascii", errors="replace") if p else ""

    async def battery_level(self) -> int:
        """Standard GATT battery level (no protocol command needed)."""
        return (await self._ble.read_gatt_char(BATTERY_LEVEL_CHAR))[0]
