#!/usr/bin/env python3
"""Fake Ember Portal receiver for bridge plumbing tests. Synthetic only.

Serves POST /provision on 0.0.0.0:PORT. Logs field PRESENCE, never values.
Usage: fake_portal_server.py [PORT] [ok|reject]; expected code via $FAKE_CODE.
Pair with avahi-publish-service for the mDNS side (see fake_portal.sh).
"""
import json
import os
import sys
from http.server import BaseHTTPRequestHandler, HTTPServer

MODE = "ok"
CODE = os.environ.get("FAKE_CODE", "000000")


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
        # Mirrors the real receiver: code top-level (403 when wrong), tokens
        # nested under "pair" with token_type=="device" (400 when malformed).
        if self.path != "/provision":
            return self._reply(404, {"ok": False})
        try:
            n = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            n = 0
        if n <= 0 or n > 8192:
            return self._reply(400, {"ok": False})
        raw = self.rfile.read(min(n, 16384))
        try:
            data = json.loads(raw.decode())
        except Exception:
            print("POST /provision invalid-json", flush=True)
            return self._reply(400, {"ok": False})
        if not isinstance(data, dict) or data.get("code") != CODE:
            print("POST /provision bad-code", flush=True)
            return self._reply(403, {"ok": False})
        pair = data.get("pair")
        keys = sorted(pair.keys()) if isinstance(pair, dict) else []
        print(f"POST /provision pair-keys={keys} mode={MODE}", flush=True)
        ok = (
            MODE == "ok"
            and isinstance(pair, dict)
            and pair.get("token_type") == "device"
            and bool(pair.get("access_token"))
            and bool(pair.get("refresh_token"))
        )
        self._reply(200 if ok else 400, {"ok": ok})


port = int(sys.argv[1]) if len(sys.argv) > 1 else 18923
if len(sys.argv) > 2:
    MODE = sys.argv[2]
print(f"fake receiver on :{port} mode={MODE} code_len={len(CODE)}", flush=True)
HTTPServer(("0.0.0.0", port), H).serve_forever()
