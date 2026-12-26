import unittest

from protocol import (
    JSON_DOWN,
    JSON_UP,
    MIC_UP,
    PING,
    SPKR_DOWN,
    VIDEO_DOWN,
    Decoder,
    OverBound,
    encode,
)


class FrameTest(unittest.TestCase):
    def test_round_trip(self):
        for ftype, payload in [
            (MIC_UP, b"\x00\x01" * 960),
            (SPKR_DOWN, b"\xff" * 100),
            (VIDEO_DOWN, b"\x00\x00\x00\x01\x65" + b"\x00" * 5000),
            (JSON_DOWN, b'{"caption":"hi"}'),
            (JSON_UP, b"{}"),
            (PING, b""),
        ]:
            frames = Decoder().feed(encode(ftype, payload))
            self.assertEqual(frames, [(ftype, payload)])

    def test_split_feeds_reassemble(self):
        blob = encode(MIC_UP, b"A" * 1920) + encode(PING, b"xy")
        decoder = Decoder()
        frames = []
        for i in range(0, len(blob), 7):
            frames += decoder.feed(blob[i:i + 7])
        self.assertEqual(frames, [(MIC_UP, b"A" * 1920), (PING, b"xy")])

    def test_unknown_type_skipped_not_fatal(self):
        from protocol import HEADER

        blob = HEADER.pack(3, 0x77) + b"zz" + encode(PING, b"ok")
        decoder = Decoder()
        self.assertEqual(decoder.feed(blob), [(PING, b"ok")])
        self.assertEqual(decoder.skipped, 1)

    def test_over_bound_encode_refused(self):
        with self.assertRaises(ValueError):
            encode(MIC_UP, b"\x00" * (1920 * 25 + 1))
        with self.assertRaises(ValueError):
            encode(0x1FF, b"")

    def test_over_bound_header_closes(self):
        from protocol import HEADER, MAX_FRAME_BYTES

        with self.assertRaises(OverBound):
            Decoder().feed(HEADER.pack(MAX_FRAME_BYTES + 2, VIDEO_DOWN))

    def test_empty_payload_ok(self):
        self.assertEqual(Decoder().feed(encode(PING, b"")), [(PING, b"")])


if __name__ == "__main__":
    unittest.main()
