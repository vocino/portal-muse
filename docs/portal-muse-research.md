# wobsoriano/portal-muse: research and what we took

Studied: `evidence/external/portal-muse` at `0741856` (merge of
realtime-voice), Dec 25 2026. Independent Muse-on-Portal project with the
same goal as ours: first-gen Portal (aloha, Android 9) as a Muse voice
device, sideloaded, no root. Where they are backend-complete and we are
UI-complete, their onboarding and connection UX ports directly.

## Architecture contrast

| Area | wobsoriano | Ours (before) | Ours (now) |
|---|---|---|---|
| UI toolkit | Compose + Material3 | Framework views, no AndroidX | Unchanged (constraint kept) |
| Onboarding | 4 gated steps, resumable | 9-step walkthrough, adb-only, no gates | 4 gates drive the 9-step walkthrough |
| Token | In-app entry + `mgst_` validation + masked | Firmware-baked, no UI | In-app entry, validated, masked, persisted |
| Pairing | Live BLE states on Portal via DirectGatt | Static code screens | Live link states, backend-agnostic |
| Connection | `MuseCore` phases + auto-reconnect | Static OFFLINE/ERROR cards | Phase rail + honest ambient line |
| Wake | Vosk listener, yields mic, portal-wake delegate | Room-RMS meter only | Switch persisted; engine still owed (G2) |
| Voice | Ask/call state machines, TTS, overlay bar | States + captions, no backend | Unchanged (G1–G3 still gate) |
| Support | Day-one probe app + one-block diagnostics | Ad-hoc logcat | One-block diagnostics; probe deferred |

## Onboarding: what they do well

- **Setup as a pure function.** `SetupFacts(hasToken, named, paired,
  progress)` maps to `Loading / Setup(step) / Home`. Restarts resume;
  installs paired before setup existed go straight home. No lost
  progress, no re-asking. (`setup/SetupFlow.kt`)
- **Token UX that respects the user.** `mgst_` prefix/length/printable
  validation, `mgst_…last4` masking everywhere (logs, UI, `toString`),
  Show/Hide, "Save & verify" with live verdicts: malformed, checking,
  accepted, until-pairing, offline+reason. (`setup/SdkToken.kt`,
  `ui/TokenField.kt`)
- **Pairing tells the truth.** The step auto-starts when the core runs,
  names the real gadget (`MuseGadgetXXXXXX`), and shows exactly one of:
  getting-ready, waiting, phone-connected, paired, failed+error+retry,
  timed-out+retry. (`ui/SetupScreens.kt` `PairStep`)
- **Wake setup is step 4, not an appendix.** Shared switch component with
  Settings; download % bar, loading, ready-to-try, mic-yielded, and
  failed-with-retry states. Overlay permission offered with plain
  benefit copy. (Same file, `HeyMuseStep`/`OverlayOffer`)
- **Progress is always visible.** Step dots + "Step N of 4" on every
  gated screen.

## Connection: what they do well

- **One core, one loop, supervised.** `MuseCore` owns client + pairing +
  state file behind an event queue; the controller restarts it with
  backoff and surfaces `Restarting(error, inMs)` to the UI instead of
  dying quietly. (`muse/core/MuseCore.kt`, `MuseController.kt`)
- **Phases in plain words.** Top bar: Starting / Connecting / Online /
  Reconnecting / Not paired / Restarting with a green/amber dot. One
  status line under the orb covers hearing, thinking, reply-follow-up,
  offline, wake-ready, mic-yielded, and wake-failed. (`ui/Mood.kt`)
- **Ask as a state machine, not flags.** Recording/Sending/Heard/
  Answered/Failed/Calling with explicit effects: speak-once on
  complete, listen-for-reply on `?` or keep-listening, fall back to a
  voice note when a call is declined, tap interrupts speech but never
  hangs up, tapped recordings die on app-leave. Mic conflicts are
  unrepresentable (`holdsMic`, `inFlight`). (`ask/AskState.kt`)
- **Polite telephony.** `CallGate` cools off refused calls (2 min –
  6 h by cause) so every wake doesn't wait out a refusal; answered
  calls reopen the gate. (`call/CallGate.kt`)
- **Support in one paste.** Version, device, token set/not-set (never
  the value), core, connection+error, pairing, wake, TTS, Wi-Fi SSID —
  copied to clipboard from Settings. (`MuseController.diagnostics`)
- **Probe before promise.** A separate probe app reports day-one
  capabilities (GATT reachability, adapter rename, 60 s live advertise,
  mic matrix, background-mic, Vosk, echo, call audio) so behavior
  differences become facts. (`probe/Checks.kt`)

## Incorporated (all proven on Portal hardware)

Zero new dependencies; framework views; Ember copy and palette kept.
Evidence under `android/evidence/` (local-only, gitignored).

- **Gated setup** (`Setup.kt`, `EmberSettings.kt`): Token → Name →
  Pair → HeyEmber, persisted in app-private prefs, resumed on cold
  start; finished installs go straight home. Shots: `setup-token-1`,
  `setup-name-1`, `setup-pair-natural`, `setup-privacy-1`,
  `setup-done-home`.
- **Token entry** (`SdkToken.kt`): same validation/masking rules,
  Show/Hide, verdicts, keyboard-Done submission (the only path while
  the IME covers the buttons), `adjustPan`. Tap- and keyboard-proven:
  `setup-token-malformed`, `setup-ime-done`. adb remains a first-class
  route (`-e sdkToken`), as upstream documents.
- **Live pair line** (`PairLink.kt`): waiting / phone-connected /
  paired / failed+cause+retry / timed-out+retry on the wake step;
  Try-again tap-proven. Shots: `setup-pair-waiting`,
  `setup-pair-failed`, `setup-pair-retry`.
- **Connection rail** (`Connection.kt`): `● Online` green,
  `● Reconnecting…` amber, etc., plus an honest ambient line
  (getting-ready vs offline vs tap-to-ask). Shots: `conn-online`,
  `conn-offline`.
- **Diagnostics** (`Diagnostics.kt`): one secret-free block to logcat
  + clipboard via `-e diag 1`.
- **Lab hardening**: `pair`/`tasks`/`card` extras no longer require
  `-e state`; leaving PAIRING clears pair artifacts (fixed a linger
  bug this work exposed); IME Done fires once (down-only guard).

## Deliberately deferred — status Dec 28

Status: the Vosk row below is half-done — the spotter is armed in the
app and wake now starts the call (mechanism proven by lab trigger);
true-positive proof on a live voice is still owed. DirectGatt stays
deferred (the live path is homelink-over-USB, not BLE). Overlay bar,
settings, and probe app remain future passes. Original notes kept
below.

- **DirectGatt BLE on the Portal.** Their biggest moat: binding the
  exported GattService and speaking IBluetoothGatt solves no-BLE
  without our ESP32 bridge. But the bridge path is proven end-to-end
  and currently parked for a possible official HomeLink device; a
  from-scratch GATT port is the documented fallback, not today's work.
- **Vosk wake engine + `MuseCore` port.** Needs Compose-era deps
  (coroutines, OkHttp, Vosk, 41 MB model) and duplicates G1–G3. When
  the voice backend lands, port `WakeFacts`/`AskState`/`CallGate` as
  the state design — they are the right shape.
- **Overlay bar, settings screens, probe app.** Real wins (linger-3s
  captions, voice picker, day-one report) but each is its own pass;
  take them when the backend they observe exists.

## Lab notes (learned the hard way)

- `adb shell` re-splits argv remotely: quote-stripped values with
  spaces become stray tokens (`pkg=internet`) and can eat later
  extras. Use single-word extra values.
- The old kiosk (`emberportal`, uid 10023) re-takes foreground on its
  own schedule; `pm disable` from shell is now refused
  (SecurityException). Keep sweeps quick; every `am start`
  re-foregrounds us.
- The Portal has a working soft keyboard and `input tap`/`input text`
  both work — on-device token entry is viable, not just adb.
