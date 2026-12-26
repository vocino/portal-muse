"""Framing for the Lucy USB link: one TCP connection, multiplexed frames.

Portal (Android) <-> daemon (Zetatech) over ``adb reverse``. Every frame:

    u32be length + u8 type + payload      (length counts type + payload)

Audio is PCM16LE mono 24 kHz, the call client's native format, in whole
960-sample (40 ms) frames. Video is H.264 Annex-B access units, one per
frame. Control and captions are compact JSON objects.

Unknown types are skipped and counted, never fatal: either end may be
newer than the other. Over-bound frames close the connection: the peer
is corrupt or hostile, and audio/video must never accumulate unbounded
latency.
"""

from __future__ import annotations

import struct

PORT = 18700
CARD_PORT = 18701

MIC_UP = 0x01       # Portal -> daemon: mic PCM16LE mono 24 kHz
SPKR_DOWN = 0x02    # daemon -> Portal: speaker PCM16LE mono 24 kHz
VIDEO_DOWN = 0x03   # daemon -> Portal: one H.264 Annex-B access unit
JSON_DOWN = 0x04    # daemon -> Portal: one JSON object (caption/state/card)
JSON_UP = 0x05      # Portal -> daemon: one JSON object (command/health/ack)
PING = 0x06         # either way: liveness; payload echoed back as PONG
PONG = 0x07

SAMPLE_RATE = 24000
FRAME_SAMPLES = 960
FRAME_BYTES = FRAME_SAMPLES * 2

MAX_AUDIO_BYTES = FRAME_BYTES * 25      # 1 s of PCM per frame, hard cap
MAX_VIDEO_BYTES = 1024 * 1024           # one access unit, generous cap
MAX_JSON_BYTES = 64 * 1024
MAX_FRAME_BYTES = MAX_VIDEO_BYTES

HEADER = struct.Struct(">IB")


def encode(frame_type: int, payload: bytes) -> bytes:
    """One frame. Raises ValueError on a bad type or an over-bound payload."""
    if not 0 <= frame_type <= 255:
        raise ValueError(f"bad frame type: {frame_type!r}")
    bound = _bound(frame_type)
    if len(payload) > bound:
        raise ValueError(f"{len(payload)}-byte payload exceeds {bound} for type {frame_type:#x}")
    return HEADER.pack(len(payload) + 1, frame_type) + payload


def _bound(frame_type: int) -> int:
    if frame_type in (MIC_UP, SPKR_DOWN):
        return MAX_AUDIO_BYTES
    if frame_type == VIDEO_DOWN:
        return MAX_VIDEO_BYTES
    if frame_type in (JSON_DOWN, JSON_UP, PING, PONG):
        return MAX_JSON_BYTES
    return MAX_FRAME_BYTES


class OverBound(Exception):
    """A frame header announced more than the cap: the peer is untrustworthy."""


class Decoder:
    """Splits a byte stream into (type, payload) frames. Feed bytes, take frames."""

    def __init__(self) -> None:
        self._buf = bytearray()
        self.skipped = 0  # unknown types skipped

    def feed(self, data: bytes) -> list[tuple[int, bytes]]:
        self._buf += data
        frames = []
        while len(self._buf) >= HEADER.size:
            (length, frame_type) = HEADER.unpack_from(self._buf)
            if length < 1 or length - 1 > MAX_FRAME_BYTES:
                raise OverBound(f"frame announces {length - 1} payload bytes")
            if len(self._buf) < HEADER.size + length - 1:
                break
            payload = bytes(self._buf[HEADER.size:HEADER.size + length - 1])
            del self._buf[:HEADER.size + length - 1]
            if frame_type in (MIC_UP, SPKR_DOWN, VIDEO_DOWN, JSON_DOWN, JSON_UP, PING, PONG):
                frames.append((frame_type, payload))
            else:
                self.skipped += 1
        return frames
