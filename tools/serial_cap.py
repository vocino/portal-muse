#!/usr/bin/env python3
"""Capture ESP32 serial output without a console. No reset dance on open.

Usage: serial_cap.py PORT [BAUD] [SECONDS] [OUTFILE]
Logs to stdout and, if given, OUTFILE. Control lines left alone.
"""
import sys
import time

import serial

port = sys.argv[1]
baud = int(sys.argv[2]) if len(sys.argv) > 2 else 115200
secs = float(sys.argv[3]) if len(sys.argv) > 3 else 30
out = open(sys.argv[4], "w", errors="replace") if len(sys.argv) > 4 else None

s = serial.Serial(port, baud, timeout=0.2)
deadline = time.time() + secs
try:
    while time.time() < deadline:
        chunk = s.read(4096)
        if chunk:
            text = chunk.decode("utf-8", errors="replace")
            sys.stdout.write(text)
            sys.stdout.flush()
            if out:
                out.write(text)
                out.flush()
finally:
    s.close()
    if out:
        out.close()
