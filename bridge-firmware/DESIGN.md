# Fresh bridge firmware — design

Base: stock Gadget SDK ESP32 firmware (NimBLE), XIAO ESP32-C5 overlay
(`bridge-control/`). The old Bluedroid-based firmware is abandoned; nothing
is carried over except the architecture and this receiver contract.

## Receiver contract (reverse-engineered from the installed app, Dec 25)

- Portal advertises `_emberprovision._tcp`, TXT keys `node`, `code`, `ble`.
- Bridge resolves it over mDNS after joining kitchen Wi-Fi.
- `POST /provision`, JSON body: `code` (one-time, from TXT) top-level,
  tokens nested under `pair`: `token_type` ("device", required),
  `access_token` + `refresh_token` (required, non-empty), `node_id`,
  `api_url`, `api_url_v2`, `noise_host` (optional). Flat bodies get 400.
- Verified live: `GET /` -> 404, `GET /provision` -> 404, empty POST -> 400,
  wrong/missing code -> 403 + 1 s delay, right code + bad pair -> 400.
  All error bodies are 12-byte `{"ok":false}` shapes.
- On success the receiver stores the pair, dies, and the Portal comes
  online with the tokens.

## Firmware deltas vs stock (minimal set)

1. **Fixed BLE name** `MuseGadget-EMBR01`. Stock derives
   PREFIX+SUFFIX`-XXXXXX` from MAC; add a Kconfig fixed-name option used only
   by the bridge build. node_id stays stock (`homelink-XXXXXX`).
2. **Bridge provision hook** in `on_provision`, after Wi-Fi join and credential
   acceptance, replacing the VM-connect stage:
   - resolve `_emberprovision._tcp` via a small mDNS query (imitate
     `net_discovery.c` raw-socket probe; no new components),
   - `POST /provision` with tokens + TXT code over `esp_http_client`,
   - RAM-only token handling: zeroize after POST, never write tokens or
     Wi-Fi password to NVS/config store (stock persists both — disable),
   - on 200/ok: send `auth_ok` to the phone, stop BLE, idle quietly;
     on failure: report failure to the phone, keep BLE up for retry.
3. **No other changes**: stock hello (v5 ECDH), button confirm, chunking,
   wifi_scan, OTA-disabled responses stay untouched.

## Questions the control experiment answers

- Does the app pair stock firmware with no `mgcommands`/`wifi_auth` in
  `device_info`? (Stock lacks them; old firmware added them.)
- Does pairing work with no SDK token baked in, or must the bridge build
  carry one?
- After `auth_ok`, does the app require the gadget itself to come online,
  or is the Portal coming online on the same tokens enough?

## Recovery (must be consumer-grade, no terminal)

- Wi-Fi drop / reboot / unplug mid-pairing: bridge reboots clean, resumes
  advertising, phone retries; Portal receiver re-advertises with a new code.
- Bad token delivered: Portal rejects, receiver stays up with a fresh code,
  bridge reports failure, user just taps Connect again.
- Long BOOT hold (5 s): stock reset behavior, re-pair from scratch.
