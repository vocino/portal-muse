#!/usr/bin/env bash
# Build the stock control firmware for the second XIAO ESP32-C5.
# Untouched SDK except devices/sdkconfig.xiao-c5 (LED NONE, BOOT GPIO28).
# Usage: bridge-control/build-control.sh [flash|monitor|flash-monitor] [PORT]
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$HERE/.." && pwd)"
UPSTREAM="$HOME/Code/muse-driver/gadget-upstream/esp32"
WORK="$ROOT/control-gadget"
BOARD=xiao-c5

ACTION="${1:-build}"
PORT="${2:-}"

if [ ! -d "$WORK/main" ]; then
  echo ">> copying stock tree to $WORK"
  rm -rf "$WORK"
  cp -a "$UPSTREAM" "$WORK"
  rm -rf "$WORK/.git" "$WORK/build" "$WORK/build-"*
fi
cp "$HERE/sdkconfig.$BOARD" "$WORK/devices/sdkconfig.$BOARD"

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
  echo ">> $BOARD on $PORT"
  PORT_ARGS=(-p "$PORT")
fi

case "$ACTION" in
  build|flash|monitor|flash-monitor) ;;
  *) echo "error: unknown action '$ACTION'" >&2; exit 2 ;;
esac

cd "$WORK"
exec idf.py -B "build-$BOARD" \
  -DIDF_TARGET=esp32c5 \
  -DSDKCONFIG="build-$BOARD/sdkconfig" \
  -DSDKCONFIG_DEFAULTS="sdkconfig.defaults;devices/sdkconfig.$BOARD$TOKEN_EXTRA" \
  ${PORT_ARGS[@]+"${PORT_ARGS[@]}"} "$ACTION"
