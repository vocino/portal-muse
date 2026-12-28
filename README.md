# Portal Muse

A first-generation Facebook Portal (aloha) as a home-office desk
companion for a Muse: Lucy's voice/video interface on the 10-inch
screen over USB. (It started life as a kitchen device; "kitchen" in
older notes is where the rehearsals happened.)

Current path (Dec 27–28): the Portal rides the existing homelink
pairing over USB (`adb reverse` TCP 18700/18701); no BLE bridge is in
the loop. The C5 bridge is parked fallback hardware and the old kiosk
is parked while Lucy reigns. Details live in `STATE.md`, with the
latest session in `RUNLOG.md`.

Repo map:

- `android/` — Lucy Charm UI (`com.vocino.embercharm`, label "Lucy
  Charm"): centered presence layout, voice states, semantic cards,
  wake/tap-to-ask, video overlay. Proven with screenshots on real
  hardware (see `UI-PASS.md`, `REPORT.md`, `docs/screens/`).
- `lucy-voice/` — repo-owned Zetatech daemon driving voice/video
  calls against the existing pairing, plus the USB framing protocol,
  unit tests, and the systemd unit. `homelink/portal_forward.py` is
  the stdlib-only relay deployed to the homelink service venv so Lucy
  can invoke `portal.*` commands from conversation.
- `bridge-firmware/` + `bridge-control/` — parked XIAO ESP32-C5
  bridge path (stock control plus the provision-then-POST bridge).
  The proven pairing run is history in `STATE.md`, not the live path.
- `tools/` — `portal-lucy.sh` one-command control
  (`start|stop|restart|status`), the HOME/reverse/foreground
  watchdog service + script, and the retired fake Portal receiver and
  serial helpers from the synthetic plumbing tests.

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
