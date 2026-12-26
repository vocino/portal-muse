#!/usr/bin/env python3
"""Send console lines to ESP32 serial, capture the replies. No reset dance.

Usage: serial_cmd.py PORT CMD... [--baud N] [--wait SECC] [--out FILE]
Each CMD is sent as a line; output captured for --wait after the last one.
"""
import sys
import time

import serial

args = sys.argv[1:]
port = args.pop(0)
cmds, baud, wait, outfile = [], 115200, 6.0, None
i = 0
while i < len(args):
    if args[i] == "--baud":
        baud = int(args[i + 1]); i += 2
    elif args[i] == "--wait":
        wait = float(args[i + 1]); i += 2
    elif args[i] == "--out":
        outfile = args[i + 1]; i += 2
    else:
        cmds.append(args[i]); i += 1

out = open(outfile, "w", errors="replace") if outfile else None
s = serial.Serial(port, baud, timeout=0.2)
try:
    for c in cmds:
        s.write((c + "\n").encode())
        time.sleep(0.4)
    deadline = time.time() + wait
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
