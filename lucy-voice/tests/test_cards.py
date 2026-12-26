import asyncio
import types
import unittest

from lucyd import Daemon


class FakeLink:
    def __init__(self, daemon=None):
        self.alive = True
        self.sent = []
        self.daemon = daemon

    def send_json(self, message):
        self.sent.append(message)
        # Answer health requests the way the portal app does.
        if message.get("cmd") == "health" and self.daemon is not None:
            self.daemon._command(self, {"health": {"battery": 77, "version": "t"}})


def make_daemon(link=None):
    daemon = Daemon(types.SimpleNamespace())
    daemon.link = link
    return daemon


class CardTest(unittest.IsolatedAsyncioTestCase):
    async def test_no_link_is_unreachable(self):
        daemon = make_daemon(None)
        reply = await daemon._card_command({"cmd": "portal.show_timer", "seconds": 5})
        self.assertEqual(reply, {"ok": False, "error": "portal unreachable"})

    async def test_timer_forwards(self):
        link = FakeLink()
        daemon = make_daemon(link)
        reply = await daemon._card_command({"cmd": "portal.show_timer", "label": "Pasta", "seconds": 30})
        self.assertEqual(reply, {"ok": True})
        self.assertEqual(link.sent, [{"card": "timer", "label": "Pasta", "seconds": 30}])

    async def test_timer_bounds(self):
        link = FakeLink()
        daemon = make_daemon(link)
        for bad in ["soon", 0, -5, 100000, None]:
            reply = await daemon._card_command({"cmd": "portal.show_timer", "seconds": bad})
            self.assertFalse(reply["ok"], bad)
        self.assertEqual(link.sent, [])

    async def test_recipe_list_photo_forward(self):
        link = FakeLink()
        daemon = make_daemon(link)
        self.assertEqual(await daemon._card_command(
            {"cmd": "portal.show_recipe", "title": "T", "step": "Boil.",
             "steplabel": "Step 1 of 2", "timersec": 300}), {"ok": True})
        self.assertEqual(await daemon._card_command(
            {"cmd": "portal.show_list", "title": "L", "items": "a\nb"}), {"ok": True})
        self.assertEqual(await daemon._card_command(
            {"cmd": "portal.show_photo", "url": "https://x/y.png", "caption": "C"}), {"ok": True})
        self.assertEqual([m["card"] for m in link.sent], ["recipe", "facts", "photo"])
        self.assertEqual(link.sent[0]["step"], "Boil.")
        self.assertEqual(link.sent[0]["timersec"], 300)

    async def test_recipe_timersec_validated(self):
        link = FakeLink()
        daemon = make_daemon(link)
        self.assertFalse((await daemon._card_command(
            {"cmd": "portal.show_recipe", "title": "T", "timersec": "soon"}))["ok"])
        self.assertFalse((await daemon._card_command(
            {"cmd": "portal.show_recipe", "title": "T", "timersec": -5}))["ok"])
        self.assertEqual(link.sent, [])

    async def test_photo_url_gated(self):
        link = FakeLink()
        daemon = make_daemon(link)
        for bad in ["", "ftp://x", "file:///etc/passwd", "https://" + "x" * 2048]:
            reply = await daemon._card_command({"cmd": "portal.show_photo", "url": bad})
            self.assertFalse(reply["ok"], bad)
        self.assertEqual(link.sent, [])

    async def test_volume_brightness_bounds(self):
        link = FakeLink()
        daemon = make_daemon(link)
        self.assertEqual(await daemon._card_command(
            {"cmd": "portal.set_volume", "volume": 0.5}), {"ok": True})
        self.assertEqual(await daemon._card_command(
            {"cmd": "portal.set_brightness", "brightness": 0.8}), {"ok": True})
        self.assertFalse((await daemon._card_command(
            {"cmd": "portal.set_volume", "volume": 2}))["ok"])
        self.assertFalse((await daemon._card_command(
            {"cmd": "portal.set_brightness", "brightness": 0.01}))["ok"])
        self.assertEqual(len(link.sent), 2)

    async def test_unknown_command(self):
        link = FakeLink()
        daemon = make_daemon(link)
        reply = await daemon._card_command({"cmd": "portal.self_destruct"})
        self.assertFalse(reply["ok"])
        self.assertEqual(link.sent, [])

    async def test_health_round_trip(self):
        daemon = make_daemon(None)
        link = FakeLink(daemon)
        daemon.link = link
        reply = await daemon._card_command({"cmd": "portal.health"})
        self.assertTrue(reply["ok"])
        self.assertEqual(reply["portal"], {"battery": 77, "version": "t"})

    async def test_health_timeout(self):
        link = FakeLink()  # never answers
        daemon = make_daemon(link)
        reply = await daemon._card_command({"cmd": "portal.health"})
        self.assertEqual(reply, {"ok": False, "error": "portal health timed out"})


if __name__ == "__main__":
    unittest.main()
