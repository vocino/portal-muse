#!/usr/bin/env bash
# Assemble + build the Ember bridge firmware from the stock SDK tree.
# Usage: bridge-firmware/assemble.sh [build|flash|monitor|flash-monitor] [PORT] [OVERLAY]
# OVERLAY defaults to 'bridge'; 'bridge-test' builds the plumbing-test variant.
# The work tree (bridge-gadget/, gitignored) is rebuilt from upstream + the
# committed patchset whenever this runs, so edits always go in
# bridge-firmware/{src,patches} and are applied here.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$HERE/.." && pwd)"
UPSTREAM="$HOME/Code/muse-driver/gadget-upstream/esp32"
WORK="$ROOT/bridge-gadget"

ACTION="${1:-build}"
PORT="${2:-}"
OVERLAY="${3:-bridge}"

echo ">> assembling $WORK from stock + patchset"
rm -rf "$WORK"
cp -a "$UPSTREAM" "$WORK"
rm -rf "$WORK/.git" "$WORK/build" "$WORK/build-"*
cp "$HERE"/src/bridge_* "$WORK/main/"
cp "$HERE/sdkconfig.$OVERLAY" "$WORK/devices/sdkconfig.$OVERLAY"

# Optional local test Wi-Fi (never committed): local-config/wifi.txt holds
# ssid on line 1, password on line 2. Values are never echoed.
WIFI_EXTRA=""
WIFI_FILE="$ROOT/local-config/wifi.txt"
if [ -f "$WIFI_FILE" ]; then
  WIFI_SSID=$(sed -n '1p' "$WIFI_FILE" | tr -d '\r\n')
  WIFI_PASS=$(sed -n '2p' "$WIFI_FILE" | tr -d '\r\n')
  {
    printf 'CONFIG_HOMEHUB_TEST_WIFI_SSID="%s"\n' "$(printf '%s' "$WIFI_SSID" | sed 's/\\/\\\\/g; s/"/\\"/g')"
    printf 'CONFIG_HOMEHUB_TEST_WIFI_PASS="%s"\n' "$(printf '%s' "$WIFI_PASS" | sed 's/\\/\\\\/g; s/"/\\"/g')"
  } > "$WORK/devices/sdkconfig.wifi-local"
  WIFI_EXTRA=";devices/sdkconfig.wifi-local"
fi

# Optional local SDK token (never committed): local-config/sdk-token.txt holds
# the raw token; it becomes a generated defaults file, never echoed.
TOKEN_EXTRA=""
TOKEN_FILE="$ROOT/local-config/sdk-token.txt"
if [ -f "$TOKEN_FILE" ]; then
  tr -d '\r\n' < "$TOKEN_FILE" > "$WORK/devices/.sdk-token-raw"
  { printf 'CONFIG_GADGET_SDK_TOKEN="'; cat "$WORK/devices/.sdk-token-raw"; printf '"\n'; } > "$WORK/devices/sdkconfig.token-local"
  rm -f "$WORK/devices/.sdk-token-raw"
  TOKEN_EXTRA=";devices/sdkconfig.token-local"
fi
for p in "$HERE"/patches/*.patch; do
  patch -s -p1 -d "$WORK" < "$p"
done

# shellcheck disable=SC1091
. "$ROOT/toolchain/esp-idf-v6/export.sh" >/dev/null 2>&1

PORT_ARGS=()
if [ "$ACTION" != build ]; then
  if [ -z "$PORT" ]; then
    FOUND=($(ls /dev/ttyACM* /dev/ttyUSB* 2>/dev/null || true))
    if [ "${#FOUND[@]}" -ne 1 ]; then
      echo "error: pass the port; found ${#FOUND[@]} candidate(s): ${FOUND[*]:-none}" >&2
      exit 1
    fi
    PORT="${FOUND[0]}"
  fi
  echo ">> bridge on $PORT"
  PORT_ARGS=(-p "$PORT")
fi

case "$ACTION" in
  build|flash|monitor|flash-monitor) ;;
  *) echo "error: unknown action '$ACTION'" >&2; exit 2 ;;
esac

cd "$WORK"
exec idf.py -B "build-$OVERLAY" \
  -DIDF_TARGET=esp32c5 \
  -DSDKCONFIG="build-$OVERLAY/sdkconfig" \
  -DSDKCONFIG_DEFAULTS="sdkconfig.defaults;devices/sdkconfig.$OVERLAY$TOKEN_EXTRA$WIFI_EXTRA" \
  ${PORT_ARGS[@]+"${PORT_ARGS[@]}"} "$ACTION"
