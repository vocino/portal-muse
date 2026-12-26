#!/usr/bin/env python3
"""Lucy voice daemon: the Portal is the headset, Zetatech drives the call.

One TCP connection from the Portal app (over ``adb reverse``) carries mic
PCM up, speaker PCM down, H.264 down, and JSON events both ways (see
protocol.py). This daemon feeds Portal mic frames into an upstream
``VoiceCall``/``VideoCall`` on the existing pairing (exact VM ID only,
voice-only Noise transport, alongside the untouched run service) and
returns reply audio, video, captions, and state to the Portal.

Tokens never appear in argv, logs, or commits: pairing bytes are read,
never printed. Run with access to the pairing store (root on Zetatech);
--echo needs no pairing at all.
"""

from __future__ import annotations

import argparse
import asyncio
import json
import logging
import os
import struct
import subprocess
import sys
import time
from collections import deque

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import protocol
from protocol import Decoder, OverBound

log = logging.getLogger("lucyd")

# Mirror LiveAudio's playback queue default: 8 frames of 40 ms.
SPEAKER_QUEUE_BYTES = protocol.FRAME_BYTES * 8
# Mirror VideoStream's queue: whole access units, keyframe resync on drop.
VIDEO_QUEUE_UNITS = 8
# Capture keeps the newest 320 ms, like LiveAudio; older is stale mic.
MIC_QUEUE_FRAMES = 8


class LinkDown(Exception):
    """The Portal's TCP connection dropped."""


class PortalLink:
    """One Portal connection: framed I/O plus the call's audio queues."""

    def __init__(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        self._reader = reader
        self._writer = writer
        self.peer = writer.get_extra_info("peername")
        self.mic: asyncio.Queue = asyncio.Queue(maxsize=MIC_QUEUE_FRAMES)
        self._mic_remainder = bytearray()
        self._spkr: deque = deque()
        self._spkr_bytes = 0
        self._spkr_written = 0   # bytes handed to write(), ever
        self._spkr_acked = 0     # bytes the Portal confirms played
        self._spkr_peak = 0      # loudest reply sample, ever
        self._spkr_sum_sq = 0    # reply energy accumulator
        self._spkr_samples = 0   # reply samples measured
        self._video: asyncio.Queue = asyncio.Queue(maxsize=VIDEO_QUEUE_UNITS)
        self._json: asyncio.Queue = asyncio.Queue(maxsize=64)
        self._send_lock = asyncio.Lock()
        self.alive = True
        self.video_dropped = 0
        self.video_needs_keyframe = True
        self.on_command = None  # PortalLink -> None, set by the daemon
        self._reader_task: asyncio.Task | None = None
        self._sender_task: asyncio.Task | None = None

    async def run(self) -> None:
        self._reader_task = asyncio.create_task(self._read_loop(), name="link-read")
        self._sender_task = asyncio.create_task(self._send_loop(), name="link-send")
        done, _ = await asyncio.wait(
            {self._reader_task, self._sender_task}, return_when=asyncio.FIRST_COMPLETED)
        for task in done:
            try:
                task.result()
            except (LinkDown, ConnectionError, OverBound) as exc:
                log.info("portal link ended: %s", exc)
            except Exception:
                log.exception("portal link failed")
        await self.close()

    async def close(self) -> None:
        self.alive = False
        for task in (self._reader_task, self._sender_task):
            if task is not None and task is not asyncio.current_task():
                task.cancel()
        try:
            self._writer.close()
            await self._writer.wait_closed()
        except Exception:
            pass
        # Wake any source blocked for mic: the call must end, not hang.
        try:
            self.mic.put_nowait(None)
        except asyncio.QueueFull:
            pass

    # -- receiving ------------------------------------------------------

    async def _read_loop(self) -> None:
        decoder = Decoder()
        while True:
            try:
                data = await self._reader.read(65536)
            except (ConnectionError, asyncio.IncompleteReadError) as exc:
                raise LinkDown(f"read failed: {type(exc).__name__}") from exc
            if not data:
                raise LinkDown("portal closed the connection")
            for frame_type, payload in decoder.feed(data):
                self._handle(frame_type, payload)

    def _handle(self, frame_type: int, payload: bytes) -> None:
        if frame_type == protocol.MIC_UP:
            self._mic_remainder += payload
            while len(self._mic_remainder) >= protocol.FRAME_BYTES:
                frame = bytes(self._mic_remainder[:protocol.FRAME_BYTES])
                del self._mic_remainder[:protocol.FRAME_BYTES]
                try:
                    self.mic.put_nowait(frame)
                except asyncio.QueueFull:
                    try:
                        self.mic.get_nowait()
                    except asyncio.QueueEmpty:
                        pass
                    try:
                        self.mic.put_nowait(frame)
                    except asyncio.QueueFull:
                        pass
        elif frame_type == protocol.JSON_UP:
            try:
                message = json.loads(payload)
            except ValueError:
                log.warning("dropping malformed portal JSON (%d bytes)", len(payload))
                return
            if isinstance(message, dict):
                self._handle_json(message)
        elif frame_type == protocol.PING:
            try:
                self._json.put_nowait((protocol.PONG, payload))
            except asyncio.QueueFull:
                pass
        elif frame_type == protocol.PONG:
            pass  # liveness only; no RTT bookkeeping yet

    def _handle_json(self, message: dict) -> None:
        if message.get("ack_bytes") is not None:
            try:
                acked = int(message["ack_bytes"])
            except (TypeError, ValueError):
                pass
            else:
                # Monotonic: a stale or wild ack never rewinds or jumps ahead.
                self._spkr_acked = min(self._spkr_written, max(self._spkr_acked, acked))
        if self.on_command is not None:
            try:
                self.on_command(message)
            except Exception:
                log.exception("portal command handler failed")

    # -- sending --------------------------------------------------------

    def send_json(self, message: dict) -> None:
        """Queue a JSON event; drops (and logs) when the Portal is behind."""
        try:
            blob = json.dumps(message, separators=(",", ":")).encode()
        except (TypeError, ValueError):
            log.warning("dropping unserializable event")
            return
        if len(blob) > protocol.MAX_JSON_BYTES:
            log.warning("dropping %d-byte event, over bound", len(blob))
            return
        try:
            self._json.put_nowait((protocol.JSON_DOWN, blob))
        except asyncio.QueueFull:
            log.warning("dropping event, portal is behind")

    async def _send_loop(self) -> None:
        while True:
            # Control first, then audio, then video: captions and state must
            # never queue behind a fat keyframe.
            if not self._json.empty():
                frame_type, payload = await self._json.get()
                await self._send_frame(frame_type, payload)
            elif self._spkr:
                chunk = self._spkr.popleft()
                self._spkr_bytes -= len(chunk)
                await self._send_frame(protocol.SPKR_DOWN, chunk)
                # queued_bytes counts what the Portal hasn't played, not what
                # left this queue; acks move it, not sends.
            elif not self._video.empty():
                await self._send_frame(protocol.VIDEO_DOWN, await self._video.get())
            else:
                await asyncio.sleep(0.005)

    async def _send_frame(self, frame_type: int, payload: bytes) -> None:
        try:
            async with self._send_lock:
                self._writer.write(protocol.encode(frame_type, payload))
                await self._writer.drain()
        except (ConnectionError, asyncio.IncompleteReadError) as exc:
            raise LinkDown(f"write failed: {type(exc).__name__}") from exc

    # -- the call's mic source ------------------------------------------

    def clear_mic(self) -> None:
        """Drop pre-call capture: admission takes seconds, stale mic lies."""
        self._mic_remainder.clear()
        while True:
            try:
                item = self.mic.get_nowait()
                if item is None:
                    try:
                        self.mic.put_nowait(None)
                    except asyncio.QueueFull:
                        pass
                    return
            except asyncio.QueueEmpty:
                return

    async def mic_frames(self):
        """Async iterator of 24 kHz PCM16 frames, like LiveAudio.frames()."""
        self.clear_mic()
        while True:
            frame = await self.mic.get()
            if frame is None or not self.alive:
                raise LinkDown("portal link down mid-call")
            yield frame

    # -- the call's speaker output ---------------------------------------

    @property
    def queue_bytes(self) -> int:
        return SPEAKER_QUEUE_BYTES

    @property
    def queued_bytes(self) -> int:
        if not self.alive:
            raise OSError("portal link down")
        return self._spkr_written - self._spkr_acked

    # Device latencies: honest estimates until the loopback rig measures
    # the Portal's real AudioTrack/AudioRecord path. The half-duplex gate
    # waits these out; overestimates only hold the mic a little longer.
    output_latency = 0.25
    input_latency = 0.15

    def write(self, pcm: bytes) -> int:
        """Queue reply PCM; returns bytes the Portal hasn't played yet."""
        if not pcm or len(pcm) > protocol.FRAME_BYTES or len(pcm) % 2:
            raise ValueError("playback needs 1-960 PCM16 samples")
        if not self.alive:
            raise OSError("portal link down")
        if self._spkr_bytes + len(pcm) > self.queue_bytes:
            raise OSError("portal speaker queue full")
        self._spkr.append(pcm)
        self._spkr_bytes += len(pcm)
        self._spkr_written += len(pcm)
        for (sample,) in struct.iter_unpack("<h", pcm):
            magnitude = abs(sample)
            if magnitude > self._spkr_peak:
                self._spkr_peak = magnitude
            self._spkr_sum_sq += magnitude * magnitude
            self._spkr_samples += 1
        return self._spkr_written - self._spkr_acked

    @property
    def speaker_levels(self) -> tuple[int, float]:
        """Reply (peak, rms) so far; rms 0 with no samples yet."""
        if not self._spkr_samples:
            return 0, 0.0
        return (self._spkr_peak,
                (self._spkr_sum_sq / self._spkr_samples) ** 0.5)

    def flush(self) -> int:
        """Discard unsent reply PCM. The Portal drops its own buffer on the
        flush event; in-flight bytes already on the wire still play, and the
        next ack re-syncs the count. Returns daemon-side discarded bytes."""
        discarded = self._spkr_bytes
        self._spkr.clear()
        self._spkr_bytes = 0
        self.send_json({"flush_playback": True})
        return discarded

    # -- the call's video output -----------------------------------------

    def write_unit(self, unit: bytes) -> None:
        """Queue one Annex-B access unit; never blocks. Falls behind by
        dropping whole units to the next keyframe, like VideoStream."""
        from musegadget.voice_video import is_keyframe

        if self.video_needs_keyframe:
            if not is_keyframe(unit):
                self.video_dropped += 1
                return
            self.video_needs_keyframe = False
        try:
            self._video.put_nowait(unit)
        except asyncio.QueueFull:
            self.video_dropped += 1
            self.video_needs_keyframe = True


class Daemon:
    """One Portal link at a time, one call at a time. A new link replaces
    the old; a dropped link ends its call. Calls never overlap: admitting
    a second cancels the first, and the VM holds one active call anyway."""

    def __init__(self, args: argparse.Namespace) -> None:
        self.args = args
        self.link: PortalLink | None = None
        self._call_task: asyncio.Task | None = None
        self._call_id = 0
        self._health_waiters: list[asyncio.Future] = []

    async def serve(self) -> None:
        portal = await asyncio.start_server(self._accept, "127.0.0.1", protocol.PORT)
        log.info("listening on 127.0.0.1:%d (portal reaches it via adb reverse)", protocol.PORT)
        cards = await asyncio.start_server(self._accept_card, "127.0.0.1", protocol.CARD_PORT)
        log.info("card commands on 127.0.0.1:%d (localhost only)", protocol.CARD_PORT)
        async with portal, cards:
            await asyncio.gather(portal.serve_forever(), cards.serve_forever())

    # -- card commands: homelink executor -> portal screen ----------------
    # Localhost only. One JSON object per line, one reply per line:
    # {"cmd": "portal.show_timer", "label": "...", "seconds": N}
    # -> {"ok": true} once queued, or {"ok": false, "error": ...}.

    async def _accept_card(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        try:
            line = await asyncio.wait_for(reader.readline(), 10)
        except (asyncio.TimeoutError, ConnectionError):
            writer.close()
            return
        try:
            request = json.loads(line)
            if not isinstance(request, dict):
                raise ValueError("not an object")
        except ValueError:
            reply: dict = {"ok": False, "error": "malformed json"}
        else:
            reply = await self._card_command(request)
        try:
            writer.write((json.dumps(reply) + "\n").encode())
            await writer.drain()
        except ConnectionError:
            pass
        writer.close()

    async def _card_command(self, request: dict) -> dict:
        link = self.link
        command = request.get("cmd")
        if link is None or not link.alive:
            log.info("card %s: portal unreachable", command)
            return {"ok": False, "error": "portal unreachable"}
        if command == "portal.health":
            return await self._portal_health(link)
        if command == "portal.show_timer":
            try:
                seconds = int(request["seconds"])
            except (KeyError, TypeError, ValueError):
                return {"ok": False, "error": "seconds must be an integer"}
            if not 1 <= seconds <= 24 * 3600:
                return {"ok": False, "error": "seconds out of range 1..86400"}
            link.send_json({"card": "timer", "label": str(request.get("label", "Timer"))[:80],
                            "seconds": seconds})
        elif command == "portal.show_recipe":
            try:
                timersec = int(request.get("timersec", 0))
            except (TypeError, ValueError):
                return {"ok": False, "error": "timersec must be an integer"}
            if timersec < 0:
                return {"ok": False, "error": "timersec must be 0 or more"}
            card: dict = {"card": "recipe",
                          "title": str(request.get("title", ""))[:120],
                          "step": str(request.get("step", ""))[:2000]}
            for key, limit in (("steplabel", 120), ("next", 500),
                               ("takeaway", 500), ("ingredients", 2000),
                               ("timerlabel", 120)):
                value = str(request.get(key, ""))
                if value:
                    card[key] = value[:limit]
            if timersec:
                card["timersec"] = timersec
            link.send_json(card)
        elif command == "portal.show_list":
            card = {"card": "facts", "title": str(request.get("title", ""))[:120]}
            for key, limit in (("kv", 4000), ("items", 4000),
                               ("score", 2000), ("source", 200)):
                value = str(request.get(key, ""))
                if value:
                    card[key] = value[:limit]
            link.send_json(card)
        elif command == "portal.show_photo":
            url = str(request.get("url", ""))
            if not url.startswith(("https://", "http://")) or len(url) > 2048:
                return {"ok": False, "error": "url must be http(s), under 2048 chars"}
            link.send_json({"card": "photo", "url": url,
                            "caption": str(request.get("caption", ""))[:200]})
        elif command == "portal.set_volume":
            try:
                volume = float(request["volume"])
            except (KeyError, TypeError, ValueError):
                return {"ok": False, "error": "volume must be a number"}
            if not 0.0 <= volume <= 1.0:
                return {"ok": False, "error": "volume out of range 0..1"}
            link.send_json({"cmd": "volume", "volume": volume})
        elif command == "portal.set_brightness":
            try:
                brightness = float(request["brightness"])
            except (KeyError, TypeError, ValueError):
                return {"ok": False, "error": "brightness must be a number"}
            if not 0.05 <= brightness <= 1.0:
                return {"ok": False, "error": "brightness out of range 0.05..1"}
            link.send_json({"cmd": "brightness", "brightness": brightness})
        elif command == "portal.clear_card":
            link.send_json({"card": "clear"})
        else:
            log.info("card %s: unknown command", command)
            return {"ok": False, "error": f"unknown card command: {command}"}
        log.info("card %s: sent to portal", command)
        return {"ok": True}

    async def _portal_health(self, link: PortalLink) -> dict:
        loop = asyncio.get_running_loop()
        waiter: asyncio.Future = loop.create_future()
        self._health_waiters.append(waiter)
        link.send_json({"cmd": "health"})
        try:
            report = await asyncio.wait_for(asyncio.shield(waiter), 8)
        except asyncio.TimeoutError:
            return {"ok": False, "error": "portal health timed out"}
        finally:
            if waiter in self._health_waiters:
                self._health_waiters.remove(waiter)
        return {"ok": True, "portal": report}

    def _on_health_report(self, report: dict) -> None:
        for waiter in list(self._health_waiters):
            if not waiter.done():
                waiter.set_result(report)

    async def _accept(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        old = self.link
        if old is not None:
            log.info("portal reconnected; dropping the old link")
            await self._end_call("replaced")
            await old.close()
        link = PortalLink(reader, writer)
        self.link = link
        log.info("portal linked from %s", link.peer)
        link.send_json({"hello": "lucyd", "version": 1})
        link.on_command = lambda message: self._command(link, message)
        if self.args.echo:
            asyncio.create_task(self._echo_loop(link), name="echo")
        elif self.args.record_only:
            asyncio.create_task(self._record_loop(link), name="record")
        try:
            await link.run()
        finally:
            if self.link is link:
                self.link = None
            await self._end_call("link_down")

    async def _record_loop(self, link: PortalLink) -> None:
        """Mic frames to a file, nothing played back. For level checks."""
        received = 0
        try:
            with open(self.args.record_only, "wb") as handle:
                async for frame in link.mic_frames():
                    handle.write(frame)
                    received += len(frame)
        except LinkDown:
            pass
        finally:
            log.info("record totals: %d bytes up", received)

    # -- echo mode: transport proof with no pairing and no call ----------

    async def _echo_loop(self, link: PortalLink) -> None:
        """Mic frames straight back to the speaker, with byte counts."""
        received = sent = dropped = 0
        started = last_report = time.monotonic()
        record = None
        if self.args.record_mic:
            record = open(self.args.record_mic, "wb")
            log.info("echo: recording portal mic to %s", self.args.record_mic)
        try:
            async for frame in link.mic_frames():
                received += len(frame)
                if record is not None:
                    record.write(frame)
                try:
                    link.write(frame)
                    sent += len(frame)
                except OSError:
                    dropped += len(frame)  # portal behind; live audio drops
                now = time.monotonic()
                if now - last_report >= 5:
                    last_report = now
                    log.info("echo: %d bytes up, %d down, %d dropped in %.0fs",
                             received, sent, dropped, now - started)
        except LinkDown:
            pass
        finally:
            if record is not None:
                record.close()
            log.info("echo totals: %d bytes up, %d down, %d dropped",
                     received, sent, dropped)

    # -- portal commands --------------------------------------------------

    def _command(self, link: PortalLink, message: dict) -> None:
        if isinstance(message.get("health"), dict):
            self._on_health_report(message["health"])
        command = message.get("cmd")
        if command == "start_call":
            if self._call_task is None or self._call_task.done():
                self._call_id += 1
                self._call_task = asyncio.create_task(
                    self._call(link, self._call_id), name=f"call-{self._call_id}")
            else:
                link.send_json({"call": "already_active"})
        elif command == "end_call":
            if self._call_task is not None and not self._call_task.done():
                self._call_task.cancel()
        elif command == "ping":
            link.send_json({"pong": message.get("n")})
        elif command is not None:
            log.warning("unknown portal command: %r", command)

    async def _end_call(self, reason: str) -> None:
        task, self._call_task = self._call_task, None
        if task is not None and not task.done():
            task.cancel()
            try:
                await task
            except (asyncio.CancelledError, Exception):
                pass
            log.info("call ended: %s", reason)

    # -- the call ----------------------------------------------------------

    def _on_voice_event(self, link: PortalLink, call_id: int, event) -> None:
        """Upstream VoiceEvent -> portal JSON. Sync and nonblocking."""
        if self.link is not link:
            return
        name = type(event).__name__
        if name == "TranscriptDelta":
            link.send_json({"caption": event.text, "final": False, "response": event.response_id})
        elif name == "TranscriptDone":
            link.send_json({"caption": event.text, "final": True, "response": event.response_id})
        elif name == "Working":
            link.send_json({"thinking": bool(event.working)})
        elif name == "ResponseStarted":
            link.send_json({"speaking": True, "response": event.response_id})
        elif name == "ResponseDone":
            link.send_json({"speaking": False, "response": event.response_id,
                            "status": event.status})
        elif name == "PlaybackFlushed":
            link.send_json({"flushed": list(event.response_ids)})
        elif name == "InputSuppressed":
            log.info("call %d: server suppressed the input", call_id)
            link.send_json({"suppressed": True})
        elif name == "AudioChunk":
            pass  # playback flows through write(); the event is accounting

    async def _call(self, link: PortalLink, call_id: int) -> None:
        # Imported here so --echo runs without musegadget importable.
        from musegadget import __version__, config, muse_api, server_hosts
        from musegadget.identity import load_or_create
        from musegadget.link_client import DeviceDescription, LinkSession
        from musegadget.voice_call import TRANSPORT_READY_TIMEOUT_S, VoiceCall

        vm_id = self.args.vm_id.strip()
        log.info("call %d: proving the pairing, looking up the VM", call_id)
        state, pairing = config.pairing_state()
        if state not in (config.VALID, config.INVALID) or not pairing or not pairing.get("access_token"):
            link.send_json({"call": "failed", "error": "pairing unavailable"})
            log.warning("call %d: pairing %s, refusing", call_id, state)
            return
        ident = load_or_create()
        node_id = ident.paired_node_id(pairing)
        if node_id is None:
            link.send_json({"call": "failed", "error": "pairing predates node ids"})
            return
        try:
            vms, status = await asyncio.to_thread(
                muse_api.fetch_vms_with_status, pairing["access_token"],
                muse_api.api_root(pairing.get("api_url_v2", "")))
        except Exception as exc:
            link.send_json({"call": "failed", "error": "vm lookup failed"})
            log.warning("call %d: vm lookup failed (%s)", call_id, type(exc).__name__)
            return
        matches = [vm for vm in vms if muse_api.vm_session_id(vm) == vm_id]
        if len(matches) != 1:
            link.send_json({"call": "failed", "error": "vm id matches nothing leased"})
            log.warning("call %d: exact vm id matched %d vms", call_id, len(matches))
            return
        vm = matches[0]
        owner = config.pairing_owner(pairing)
        stop = asyncio.Event()
        session = LinkSession(
            noise_host=server_hosts.noise_host(pairing.get("noise_host")),
            vm_id=muse_api.vm_session_id(vm), vm_auth_token=vm["vm_auth_token"],
            app_id="hatch-web", register_device=False,
            device=DeviceDescription(node_id, "Lucy Portal", __version__, {}),
            run_command=lambda *unused: {"ok": False, "error": "unsupported command"},
            owner_guard=lambda: config.pairing_is(owner),
        )
        connection = asyncio.create_task(session.run(stop), name=f"call-{call_id}-transport")
        try:
            await session.wait_transport_ready(TRANSPORT_READY_TIMEOUT_S)
        except Exception as exc:
            link.send_json({"call": "failed", "error": "transport not ready"})
            log.warning("call %d: transport failed (%s: %s)",
                        call_id, type(exc).__name__, exc)
            stop.set()
            await asyncio.gather(connection, return_exceptions=True)
            return
        options = dict(device_id=node_id, thread_id=self.args.thread_id,
                       half_duplex=not self.args.full_duplex,
                       mic_threshold=self.args.mic_threshold,
                       idle_timeout=self.args.idle_timeout,
                       overall_timeout=self.args.overall_timeout)
        if self.args.video:
            from musegadget.video_call import VideoCall

            call = VideoCall(session, video_output=link, **options)
        else:
            call = VoiceCall(
                session, collect_mic_stats=True,
                on_event=lambda event: self._on_voice_event(link, call_id, event),
                **options)
        log.info("call %d: admitted (%s), running", call_id,
                 "video" if self.args.video else "voice")
        link.send_json({"call": "active", "video": bool(self.args.video)})
        reason = "unknown"
        try:
            reason = await call.run(link.mic_frames(), link, realtime_input=True)
        except asyncio.CancelledError:
            reason = "cancelled"
            raise
        except LinkDown as exc:
            reason = f"link_down: {exc}"
        except Exception as exc:
            reason = f"{type(exc).__name__}: {exc}"
        finally:
            stop.set()
            await asyncio.gather(connection, return_exceptions=True)
            stats = getattr(call, "mic_stats", None)
            if stats is not None:
                log.info("call %d: mic %.1f s sent, %.1f%% muted by threshold",
                         call_id, stats.sent_seconds, stats.muted_fraction * 100)
            if self.args.video:
                log.info("call %d: video %d frames, size %s, stopped %s, "
                         "portal dropped %d units",
                         call_id, call.video_frames, call.video_size,
                         call.video_stopped, link.video_dropped)
            peak, rms = link.speaker_levels
            if link._spkr_written:
                log.info("call %d: reply peak %d rms %.0f over %.1f s",
                         call_id, peak, rms, link._spkr_written / 2 / 24000)
            log.info("call %d ended: %s", call_id, reason)
            link.send_json({"call": "ended", "reason": str(reason)[:200]})


def find_serial(explicit: str | None) -> str | None:
    """The Portal's adb serial: explicit flag/env, else the only device."""
    if explicit:
        return explicit
    try:
        out = subprocess.run(["adb", "devices"], capture_output=True, text=True,
                             timeout=15).stdout
    except Exception:
        return None
    serials = [line.split()[0] for line in out.splitlines()[1:] if line.strip().endswith("device")]
    return serials[0] if len(serials) == 1 else None


def ensure_reverse(serial: str | None) -> None:
    if serial is None:
        log.warning("no adb serial (none or several devices); skipping adb reverse")
        return
    try:
        subprocess.run(["adb", "-s", serial, "reverse",
                        f"tcp:{protocol.PORT}", f"tcp:{protocol.PORT}"],
                       capture_output=True, text=True, timeout=15, check=True)
        log.info("adb reverse tcp:%d in place", protocol.PORT)
    except Exception as exc:
        log.warning("adb reverse failed (%s); the portal cannot reach the daemon",
                    type(exc).__name__)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Lucy voice daemon")
    parser.add_argument("--echo", action="store_true",
                        help="loop portal mic back to its speaker; no pairing, no call")
    parser.add_argument("--record-mic", default=None, metavar="FILE",
                        help="in echo mode, also dump raw portal mic PCM16 to FILE")
    parser.add_argument("--record-only", default=None, metavar="FILE",
                        help="dump portal mic PCM16 to FILE without playing it back")
    parser.add_argument("--video", action="store_true", help="video calls (needs libopus)")
    parser.add_argument("--vm-id-file", default=None,
                        help="file holding the exact leased VM ID (default: local-config/vm-id.txt)")
    parser.add_argument("--thread-id", default=None, help="target a conversation thread")
    parser.add_argument("--full-duplex", action="store_true",
                        help="disable the half-duplex mic gate (needs AEC or headphones)")
    parser.add_argument("--mic-threshold", type=int, default=0)
    parser.add_argument("--idle-timeout", type=float, default=45)
    parser.add_argument("--overall-timeout", type=float, default=300)
    parser.add_argument("--adb-serial", default=os.environ.get("LUCY_ADB_SERIAL"),
                        help="portal adb serial (default: env, else the only device)")
    parser.add_argument("--no-reverse", action="store_true", help="skip adb reverse setup")
    parser.add_argument("-v", "--verbose", action="store_true")
    args = parser.parse_args(argv)

    logging.basicConfig(level=logging.DEBUG if args.verbose else logging.INFO,
                        format="%(asctime)s %(name)s %(levelname)s %(message)s")
    # WebSocket debug logs include the Authorization header: never.
    logging.getLogger("websockets").setLevel(logging.WARNING)

    if args.echo:
        args.vm_id = ""
    else:
        vm_file = args.vm_id_file or os.path.join(
            os.path.dirname(os.path.abspath(__file__)), "..", "local-config", "vm-id.txt")
        try:
            with open(vm_file, encoding="utf-8") as f:
                args.vm_id = f.read().strip()
        except OSError:
            print(f"cannot read {vm_file}", file=sys.stderr)
            return 2
        if not args.vm_id:
            print(f"{vm_file} is empty", file=sys.stderr)
            return 2
    if not args.no_reverse:
        ensure_reverse(find_serial(args.adb_serial))

    daemon = Daemon(args)
    try:
        asyncio.run(daemon.serve())
    except KeyboardInterrupt:
        pass
    return 0


if __name__ == "__main__":
    sys.exit(main())

