# Portal Muse

A first-generation Facebook Portal (aloha) becoming a kitchen home for
a Muse: a Charm-style voice interface on the 10-inch screen, paired
through a BLE bridge the Portal's firmware can't provide itself.

Two halves, one repo:

- `android/` — Ember Charm UI (`com.vocino.embercharm`): three-zone
  landscape layout, voice states, semantic cards, device-led pairing
  walkthrough. Proven item by item with screenshots on real hardware
  (see `UI-PASS.md`, `REPORT.md`, `docs/screens/`).
- `bridge-firmware/` + `bridge-control/` — XIAO ESP32-C5 Gadget SDK
  firmware: stock control plus a bridge that advertises the gadget,
  takes the phone's approval, and delivers device tokens to the Portal
  receiver over the LAN. Currently parked in favor of an official
  HomeLink device; the proven pairing run is documented in `STATE.md`.
- `tools/` — fake Portal receiver and serial helpers used for
  synthetic plumbing tests.

![ambient](docs/screens/ambient-day.png)
![recipe](docs/screens/recipe.png)
![pair wake](docs/screens/pair-wake.png)

## Build

Android (needs an Android SDK; point `android/local.properties` at it,
that file stays local):

    cd android && ./gradlew :app:assembleDebug

Firmware (needs ESP-IDF v6 and the Gadget SDK sources; see
`bridge-firmware/DESIGN.md`):

    ./bridge-firmware/assemble.sh

## Secrets

SDK tokens and Wi-Fi credentials live in `local-config/` (sdk-token.txt,
wifi.txt), which is gitignored and never committed. Build scripts read
them at build time and never echo values. Full screenshot evidence/
dirs are local-only for the same reason; `docs/screens/` holds a
curated public subset with no personal data.
