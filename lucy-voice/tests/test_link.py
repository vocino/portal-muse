import asyncio
import json
import unittest

from lucyd import LinkDown, PortalLink
import protocol
from protocol import Decoder


async def linked():
    """A PortalLink fed by a fake portal; returns (link, send, recv_task_holder)."""
    srv_reader_holder = {}

    async def handle(reader, writer):
        srv_reader_holder["link"] = PortalLink(reader, writer)

    server = await asyncio.start_server(handle, "127.0.0.1", 0)
    port = server.sockets[0].getsockname()[1]
    reader, writer = await asyncio.open_connection("127.0.0.1", port)
    for _ in range(100):
        if "link" in srv_reader_holder:
            break
        await asyncio.sleep(0.01)
    link = srv_reader_holder["link"]
    run_task = asyncio.create_task(link.run())
    return server, link, run_task, reader, writer


class LinkTest(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.server, self.link, self.run_task, self.reader, self.writer = await linked()
        self.decoder = Decoder()

    async def asyncTearDown(self):
        self.writer.close()
        await self.link.close()
        await asyncio.gather(self.run_task, return_exceptions=True)
        self.server.close()
        await self.server.wait_closed()

    async def read_frames(self, count, timeout=2.0):
        frames = []
        try:
            async with asyncio.timeout(timeout):
                while len(frames) < count:
                    data = await self.reader.read(65536)
                    if not data:
                        break
                    frames += self.decoder.feed(data)
        except TimeoutError:
            pass
        return frames

    async def test_speaker_levels_track_replies(self):
        self.assertEqual(self.link.speaker_levels, (0, 0.0))
        import struct
        pcm = struct.pack("<4h", 0, 1000, -2000, 500)
        self.link.write(pcm)
        peak, rms = self.link.speaker_levels
        self.assertEqual(peak, 2000)
        self.assertAlmostEqual(rms, (5250000 / 4) ** 0.5, places=1)

    def send(self, frame_type, payload):
        self.writer.write(protocol.encode(frame_type, payload))

    async def test_mic_splits_into_call_frames(self):
        self.send(protocol.MIC_UP, b"\x01\x02" * 960 * 2 + b"\x03\x04" * 100)
        await self.writer.drain()
        gen = self.link.mic_frames()
        first = await asyncio.wait_for(gen.__anext__(), 2.0)
        second = await asyncio.wait_for(gen.__anext__(), 2.0)
        self.assertEqual(len(first), protocol.FRAME_BYTES)
        self.assertEqual(len(second), protocol.FRAME_BYTES)
        self.assertEqual(first, b"\x01\x02" * 960)
        await gen.aclose()

    def test_speaker_accounting_follows_acks(self):
        link = self.link
        self.assertEqual(link.write(b"\x00" * 1920), 1920)
        self.assertEqual(link.write(b"\x00" * 1920), 3840)
        self.assertEqual(link.queued_bytes, 3840)
        link._handle_json({"ack_bytes": 1920})
        self.assertEqual(link.queued_bytes, 1920)
        # Stale and wild acks never rewind or jump ahead.
        link._handle_json({"ack_bytes": 100})
        self.assertEqual(link.queued_bytes, 1920)
        link._handle_json({"ack_bytes": 10**9})
        self.assertEqual(link.queued_bytes, 0)

    def test_speaker_queue_full_refuses(self):
        link = self.link
        chunk = b"\x00" * protocol.FRAME_BYTES
        for _ in range(8):
            link.write(chunk)
        with self.assertRaises(OSError):
            link.write(chunk)
        with self.assertRaises(ValueError):
            link.write(b"")
        with self.assertRaises(ValueError):
            link.write(b"\x00" * (protocol.FRAME_BYTES + 2))

    async def test_flush_drops_queue_and_tells_portal(self):
        link = self.link
        link.write(b"\x00" * 1920)
        self.assertEqual(link.flush(), 1920)
        frames = await self.read_frames(1)
        self.assertEqual(len(frames), 1)
        ftype, payload = frames[0]
        self.assertEqual(ftype, protocol.JSON_DOWN)
        self.assertEqual(json.loads(payload), {"flush_playback": True})

    async def test_json_down_reaches_portal(self):
        self.link.send_json({"caption": "hello", "final": False})
        frames = await self.read_frames(1)
        self.assertEqual(frames[0][0], protocol.JSON_DOWN)
        self.assertEqual(json.loads(frames[0][1]), {"caption": "hello", "final": False})

    async def test_link_down_ends_mic_source(self):
        gen = self.link.mic_frames()
        self.writer.write(protocol.encode(protocol.MIC_UP, b"\x00" * 1920))
        await self.writer.drain()
        first = await asyncio.wait_for(gen.__anext__(), 2.0)
        self.assertEqual(len(first), protocol.FRAME_BYTES)
        self.writer.close()
        with self.assertRaises(LinkDown):
            async with asyncio.timeout(3.0):
                async for _ in gen:
                    pass


if __name__ == "__main__":
    unittest.main()
