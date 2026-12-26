#!/usr/bin/env python3
"""Fake Ember Portal receiver for bridge plumbing tests. Synthetic only.

Serves POST /provision on 0.0.0.0:PORT. Logs field PRESENCE, never values.
Usage: fake_portal_server.py [PORT] [ok|reject]
Pair with avahi-publish-service for the mDNS side (see fake_portal.sh).
"""
import json
import sys
from http.server import BaseHTTPRequestHandler, HTTPServer

MODE = "ok"


class H(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def _reply(self, code, obj):
        body = json.dumps(obj).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        self._reply(404, {"ok": False})

    def do_POST(self):
        if self.path != "/provision":
            return self._reply(404, {"ok": False})
        try:
            n = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            n = 0
        raw = self.rfile.read(min(n, 16384)) if n > 0 else b""
        try:
            data = json.loads(raw.decode())
        except Exception:
            print("POST /provision invalid-json", flush=True)
            return self._reply(400, {"ok": False})
        keys = sorted(data.keys()) if isinstance(data, dict) else []
        print(f"POST /provision keys={keys} mode={MODE}", flush=True)
        ok = (
            MODE == "ok"
            and isinstance(data, dict)
            and all(k in data and data[k] for k in ("code", "access_token", "refresh_token"))
        )
        self._reply(200 if ok else 400, {"ok": ok})


port = int(sys.argv[1]) if len(sys.argv) > 1 else 18923
if len(sys.argv) > 2:
    MODE = sys.argv[2]
print(f"fake receiver on :{port} mode={MODE}", flush=True)
HTTPServer(("0.0.0.0", port), H).serve_forever()
