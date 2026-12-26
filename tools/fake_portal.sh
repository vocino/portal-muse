#!/usr/bin/env bash
# Fake Portal for bridge plumbing tests: mDNS advert + HTTP receiver.
# Usage: fake_portal.sh BLE_NAME [CODE] [PORT] [ok|reject]
# Advertise a DIFFERENT ble name than the real Portal so the bridge under
# test (flashed with a matching test name) binds to the fake, never the real
# receiver. Ctrl-C stops both.
set -euo pipefail
BLE="${1:?usage: fake_portal.sh BLE_NAME [CODE] [PORT] [ok|reject]}"
CODE="${2:-000000}"
PORT="${3:-18923}"
MODE="${4:-ok}"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cleanup() { kill "$SRV" "$MDNS" 2>/dev/null; }
trap cleanup EXIT
FAKE_CODE="$CODE" python3 "$HERE/fake_portal_server.py" "$PORT" "$MODE" & SRV=$!
avahi-publish-service "FakePortal" _emberprovision._tcp "$PORT" \
  "node=fakeportal" "code=$CODE" "ble=$BLE" & MDNS=$!
wait
