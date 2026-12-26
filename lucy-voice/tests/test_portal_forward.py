import importlib.util
import json
import socket
import threading
import unittest

# portal_forward is stdlib-only; load it straight from the repo copy that
# deploys into the homelink venv.
SPEC = importlib.util.spec_from_file_location(
    "portal_forward", "homelink/portal_forward.py")
portal_forward = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(portal_forward)


class ForwardTest(unittest.TestCase):
    def test_specs_cover_commands(self):
        self.assertEqual(set(portal_forward.PORTAL_SPECS), set(portal_forward.PORTAL_COMMANDS))

    def test_unknown_command_rejected_locally(self):
        reply = portal_forward.forward("portal.self_destruct", {})
        self.assertFalse(reply["ok"])

    def test_unreachable_daemon_is_an_error(self):
        real_port = portal_forward.CARD_PORT
        portal_forward.CARD_PORT = 9  # discard; nothing answers
        try:
            reply = portal_forward.forward("portal.clear_card", {})
        finally:
            portal_forward.CARD_PORT = real_port
        self.assertFalse(reply["ok"])
        self.assertIn("unreachable", reply["error"])

    def test_round_trip_through_fake_daemon(self):
        received = {}

        def fake_daemon(server):
            conn, _ = server.accept()
            with conn, conn.makefile() as lines:
                request = json.loads(lines.readline())
                received.update(request)
                conn.sendall(b'{"ok": true, "portal": {"battery": 42}}\n')

        server = socket.socket()
        server.bind(("127.0.0.1", 0))
        server.listen(1)
        real_port = portal_forward.CARD_PORT
        portal_forward.CARD_PORT = server.getsockname()[1]
        worker = threading.Thread(target=fake_daemon, args=(server,))
        worker.start()
        try:
            reply = portal_forward.forward("portal.health", {})
        finally:
            portal_forward.CARD_PORT = real_port
            worker.join()
            server.close()
        self.assertEqual(received, {"cmd": "portal.health"})
        self.assertTrue(reply["ok"])
        self.assertEqual(reply["payload"], {"portal": {"battery": 42}})


if __name__ == "__main__":
    unittest.main()
