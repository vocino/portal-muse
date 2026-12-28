# Portal Lucy — build notes (Dec 25 2026 – present; status current Dec 28)

Goal: pair a first-gen Portal (Ember app) to Muse via a XIAO ESP32-C5 BLE
bridge, rehearsed to a test account first. PC repo intentionally NOT
imported; rebuilding from the stock Gadget SDK on this machine.

## Hardware inventory (verified Dec 25)

- Portal (aloha): USB `2ec6:1804`, adb authorized, Android 9 / SDK 28.
  Ember `com.vocino.emberportal` v0.5.0 is default HOME and foreground.
  `_emberprovision._tcp` resolves on kitchen LAN; receiver port accepts TCP.
- Bridge XIAO ESP32-C5 (old firmware): `/dev/ttyACM0` (usb 1-11.2).
  Back after a port swap moved the bad USB path to the Portal side.
  Serial captured: boots clean, GATT ready, advertising with a MAC-derived
  name (NOT the EMBR01 of the Dec 24 notes — this flash never got the fixed
  name), mfg flag 0x02 live, console works (help/wifi/plog/pair.confirm),
  plog shows only a clean boot, kitchen Wi-Fi stored in NVS. No panic, no
  adv-truncation warning in this boot. Old firmware left untouched on it.
- Portal USB went missing in the same swap (one bad cable/port path shared
  between the two devices). adb + Portal app last verified healthy before it.
- Dual-connectivity solved via network adb: one minute of Portal-on-USB for
  `adb tcpip 5555`, then Portal lives on power + `adb connect` over LAN while
  the C5 keeps the good USB path. tcpip lasts until a Portal reboot; if ADB
  drops after one, repeat the dance. (This machine reaches the Portal over wired
  Ethernet; its Wi-Fi interface is up but passes no traffic to it.)
- Second XIAO ESP32-C5 (control): not yet plugged in.

## Toolchain (this workspace)

- `toolchain/esp-idf-v6`: ESP-IDF v6.0.1, esp32c5 tools installed.
- `bridge-control/`: stock control build (overlay + script). Build verified:
  `build-xiao-c5/muse-gadget.bin`, esp32c5, BOOT GPIO28, LED backend NONE.
- `control-gadget/`: local stock-tree copy (regenerable, gitignored).

## Stock protocol baseline (from SDK source, for the fresh bridge)

- BT stack is NimBLE (old bridge firmware logged Bluedroid tags — it had
  diverged from stock at the stack level).
- Adv packet: flags + complete 128-bit service UUID + mfg data
  (company 0xFFFF + 1 paired-flag byte). Scan response: complete name only.
  This split is how stock fits the 31-byte legacy limit.
- GATT service `7fdd3d1c-…`, RX `4d593029-…`, TX `d75dc4ca-…`
  (full UUIDs in SDK `main/ble_server.c`). Chunk framing identical in both
  references: magic 0xFE + index + count, 160 B max packet, 8192 B max
  message, 50 ms stagger between packets.
- `device_info` = type, node_id (`homelink-XXXXXX`, MAC-derived), version,
  device_id, mac, model `hatch_link`, pairing_protocol 5,
  pairing_auth, pairing_auth_epoch, pairing_policy `confirm_press`, build_sha.
  No `mgcommands` / `wifi_auth` anywhere in stock — those were old-firmware
  additions; the control experiment will show if the app needs them.
- Identity: BLE name = PREFIX+SUFFIX+`-XXXXXX`. Fixed bridge name
  (`MuseGadget-EMBR01`) needs a small identity change in the fresh firmware.
- Provision flow (`on_provision`): join Wi-Fi from provision_v2, save API
  URLs, accept tokens, connect VM over Noise, `auth_ok`, stop BLE.
  Bridge hook: after Wi-Fi join, resolve Portal via mDNS and POST tokens
  with the one-time code instead of opening the VM session.

## portal-muse reference (wobsoriano, cloned to evidence/, Dec 25)

Independent Muse-on-Portal project. Confirms our premise and bounds the
solution space:

- Root cause of no-BLE for apps verified on OUR Portal: it declares
  `android.hardware.bluetooth` but NOT `android.hardware.bluetooth_le`.
- They pair the Portal directly via `DirectGatt`: bind the exported
  `com.android.bluetooth` GattService and speak IBluetoothGatt by hand
  (API 28 transaction codes, no reflection). Fallback if the bridge path
  ever proves impossible — but it needs app-side code we would have to
  write from scratch (no Ember source on this machine), so bridge stays
  the primary path.
- Cross-validated wire facts (both stock SDK and this port agree):
  service/RX/TX UUIDs, adv = UUID + mfg 0xFFFF + 1 flag byte with name in
  scan response, NO mgcommands/wifi_auth in device_info, node
  `homelink-XXXXXX`. Old bridge differed on all three of mfg flag (0x02),
  node prefix (gadget-), and extra device_info fields.
- Policy flavors differ by SDK: ESP32 = confirm_press (device button),
  Linux/port = confirm_app (approve in app). Stock control tests
  confirm_press; confirm_app would skip the BOOT press if the app offers it.
- Reusable later: Vosk wake rule + wakeeval scoring, Noise/voice Kotlin
  port, byte-for-byte pairing test vectors.

## Control result (Dec 25, stock on bridge board, orig flash backed up)

Phone taps Connect -> full handshake over serial: connect, mtu 256,
subscribe, get_device_info (2 chunks), hello (4 chunks), encrypted +
finished, confirm_required, BOOT press -> pairing_confirmed. Then the phone
hangs up and the app reports the gadget has no SDK token. Proven:
- BLE + crypto + chunking + confirm_press all work with pure stock.
- The app sails past device_info with NO mgcommands/wifi_auth and a stock
  mfg flag: the old firmware's three divergences were unnecessary.
- An SDK token baked into the build is mandatory for pairing to proceed.
Next: rebuild control + bridge with the user's SDK token (local file only),
reflash, tap again; expect wifi_scan -> provision_v2 on the control.

## Control PASS (Dec 25, tokenized stock)

Second tap with the token: wifi_scan, user picks kitchen Wi-Fi,
provision_v2, wifi_connected, token refresh HTTP 200, auth_ok, setup
complete, BLE off, Noise handshake to the Muse VM, link.register acked,
tunnel open, app shows connected. Phone/app/account/RF fully exonerated.
No firmware diff needed for pairing itself.
Next: synthetic plumbing test (bridge-test build + fake receiver + BOOT
hold) needs kitchen Wi-Fi in local-config/wifi.txt (line 1 ssid, line 2
pass, gitignored, never in chat). Then flash the real bridge and run the
live provision -> Portal POST rehearsal.

## Plumbing rounds (Dec 25)

- Round 1 FAIL: mDNS found both Portals (SRV+A parsed) but TXT never
  landed. Root cause was NOT the parser: the test runs before app_run(),
  so identity was empty and the ble-match rejected every candidate.
  Fix: identity_init() in the test. Proven by hand-tracing reply bytes.
- Round 2 FAIL (different stage): resolve ok + POST 200, but the body
  read returned 0 bytes after perform(). Fix: treat HTTP 200 as the
  delivery contract; the fixed-shape body is not read.
- Test builds now self-run at every boot (no BOOT hold) after round 2.
- Portal dozes normally (screen OFF after 5 min idle, Ember keeps focus).
  Rehearsal must show the app waking the screen on connected/captions.
- Round 3 PASS: resolve ok + POST 200 + delivery ok against the fake.
  Fake saw 3 synthetic POSTs with the full key set across rounds.
- Real bridge flashed (fixed EMBR01 verified on boot banner, token baked,
  NVS wiped clean of the control pairing). Fake stopped, live receiver
  confirmed up. Staged for the live provision -> POST rehearsal.

## Live rehearsal round 1 (Dec 25): POST 400, root-caused

Phone -> BOOT -> wifi_scan -> provision_v2 -> Wi-Fi join -> mDNS resolve
ok -> POST -> 400, twice identically. Decompiled receiver shows why: it
wants `{code, pair: {token_type: device, access_token, refresh_token,
...}}` and our body was flat (no `pair` object). 403 = bad code, 400 =
bad pair. Fix: nested body + `node_id` key; fake now mirrors the real
contract (code check + nested validation).

## Live rehearsal round 2 (Dec 25): PAIRED, all legs proven

Bridge: resolve ok -> POST 200 -> delivery ok -> auth_ok -> BLE stopped.
Portal logcat: `EmberPortal: provisioned: Connected to Ember.`
mDNS: PortalEmber gone (receiver died on success, as designed).
Screenshot: clock + Listening + "Connected to Ember." live on screen.
Next: voice both directions + captions + six-foot wake (needs a human
voice), then breakage suite, then revoke/wipe the rehearsal token.

## Snag report + voice blocker (Dec 25, evening)

App list: the gadget vanished from the Muse app after "connected" and a
re-tap says "couldn't connect". Both explained, neither is breakage. The
bridge reboots after delivery, the BLE link drops, the app entry goes
with it; the re-tap correctly fails at "portal not found on LAN" because
the one-time receiver already died on success. UX wart for the family handoff (candidate fix: bridge stays BLE-connected as a quiet companion
after delivery). Fake rig killed.

Voice blocker: dev panel opened (5 taps on the clock), TAP-TO-TALK TEST
logs "call test: stored refresh unusable. Nothing sent." Root cause:
GadgetAuth.buildRefreshRequest returns null unless the refresh token
contains ":". Stock vm_api.c instead tolerates both shapes (strips a
prefix before ":" when present, else uses the whole token), and the
control refreshed identical-format tokens through Meta. Current device
refresh tokens carry no colon, so the app-side gate is stale. The whole
delivery chain is length-clean (heap strdup end to end, no truncation):
the stored token is complete and valid, only the gate rejects it. Voice
cannot work until the app is fixed. Fix: one line in GadgetAuth.kt on
the PC (drop the colon requirement), rebuild with the same signing key
so the stored pair survives, reinstall.

## Bridge parked, Portal UI track opens (Dec 25, evening)

User call: park the C5 bridge (official HomeLink device may replace it
later). Portal stays paired and untouched; dev panel toggled off; Tree
clean. C5 safe to unplug or leave (harmless either way, Portal needs
nothing from it now). UI refinement needs the Ember app SOURCE on
this machine (only the APK + decompilation live here). First change once
source lands: the colon-gate fix, then interface passes.

## Setup gates from wobsoriano research (Dec 25, evening)

Deep-read wobsoriano/portal-muse (`docs/portal-muse-research.md`) and
ported the onboarding/connection wins into `android/` with zero new
deps: gated Token → Name → Pair → HeyEmber setup (persisted, resumed),
in-app token entry (validated, masked, keyboard-Done + adb), live pair
line with retry, connection rail + honest ambient line, secret-free
diagnostics. All proven on the Portal with screenshots + tap/keyboard
proof; device left reset to first run with no credentials stored. Old
kiosk untouched (still default HOME; its watchdog re-takes foreground,
`pm disable` refused from shell). Deferred to backend work: DirectGatt
BLE, Vosk wake engine, MuseCore/AskState/CallGate port, overlay bar,
settings, probe app.

## Direct USB adb (Dec 25, evening)

Portal now on direct USB adb (authorized) as well as network adb;
USB is the fast path from here. C5 unplugged (no /dev/ttyACM* or
ttyUSB*), consistent with the parked bridge.

## Pivot (Dec 25, V approved): Lucy lives on the Portal

No new pairing. The Portal rides Zetatech's existing homelink pairing
(musegadget service, paired + registered) over the USB-C link. Ember +
Rachel pairing parked, C5 bridge parked as fallback hardware. Portal
keeps its rehearsal Ember pairing untouched but unused.

Wire plan (corrected Dec 25: no STT/TTS pipeline — the upstream SDK
has a realtime voice/video call client, `linux/README.md` Realtime
voice + Video calls): repo-owned Zetatech daemon drives
`musegadget VoiceCall`/`VideoCall` from the upstream checkout against
the existing pairing, exact VM ID only, voice-only Noise transport
alongside the untouched run service. Portal mic PCM streams over USB
as the call's live input; reply PCM returns over USB to the Portal
speaker (half duplex first, barge-in verified); Muse's H.264 access
units forward over USB to Portal hardware decode. Captions, cards,
and narrow device commands ride the existing text link. Wake word
Hey Lucy runs local in the house (upstream detector contract or a
Vosk spotter); waiting audio never leaves the house. Tokens never in
argv, logs, or commits. One active call per VM: Portal call replacing
a phone call is expected, handled gracefully.

Upstream: muse-gadget-sdk main @ 1c26f96 (mirror updated Dec 25;
was Oct 5). Daemon venv `lucy-voice/.venv` installs its `linux/`.
Pairing store migrated for the new client (added the true node_id the
tokens were issued for; backup `pairing.json.bak-dec25` beside it):
state valid, VM lookup 200, run service untouched and healthy.

Admission PROVEN Dec 25 20:00: WAV voice call on the exact leased VM
ID admitted (`/voice/realtime` + readiness + Noise up), uploaded
frames, ended `idle_timeout` on non-speech input, end-call acked,
exit 0. No rejection. Speech round trip still owed (needs the Portal
mic, the real path).

## USB audio path PROVEN (Dec 25, echo)

Daemon `lucy-voice/lucyd.py` + `protocol.py` (12/12 unit tests green)
talk to the Portal app's `LucyLink.kt` over `adb reverse` TCP 18700:
framed mic PCM up, speaker PCM down, H.264 down, JSON both ways, with
a hello handshake (a dead reverse accepts-then-EOFs; audio starts on
hello, backoff resets on hello). Echo round trip, 70 s continuous:
3,383,040 bytes up = 3,383,040 down, 0 dropped, exactly 48 kB/s both
ways; Portal speaker consumed 600k+ samples via HAL with one initial
underrun then clean; 0 crashes.

Hardware facts learned the hard way:
- Portal mic is EXCLUSIVE and the parked kiosk holds it persistently.
  Kiosk force-stop frees it cleanly (no wedge, no auto-restart in
  105 s+); relaunch restores everything. Dev hold: kiosk stopped.
- Kiosk watchdog retakes foreground: 15 s checks, 20 s grace fresh /
  90 s once resumed, plus a BOOT_COMPLETED activity launch. `am
  stopservice` refused; force-stop is the hold. Product answer owed
  in move 5 (likely kiosk parked-disabled while Lucy reigns).
- Preferred HOME set to EmberCharm (reversible one-liner back to the
  kiosk): clean boot lands on Lucy; kiosk boot launch steals it ~30 s
  later until parked.
- 24 kHz AudioRecord initializes but never delivers on this HAL.
  Link captures 16 kHz native and upsamples to the link's 24 kHz in
  app (linear interp, SDK-precedented). Speaker at 24 kHz plays fine.

## First live Portal-mic call PROVEN (Dec 25, TTS self-talk)

Daemon call mode (sudo, exact VM ID) + Portal mic/speaker: call
admitted in ~1.5 s, app LISTENING. Portal TTS asked "What time is
it" through its own speaker; Lucy heard it via the Portal mic and
replied correctly ("Eight thirty-five …"); reply PCM played on the
Portal speaker (220,800 bytes ≈ 4.6 s through the HAL) with captions
(final + deltas) and LISTENING/SPEAKING states cycling on screen.
Echo re-verified after fixes (2.4 MB, 0 dropped, 0 underruns).

Owed answers from this test: question→reply took ~23 s (endpointing
in a loud room? characterize with real voice); 8 speaker underruns
in the reply (prebuffer + 320 ms track buffer added, unverified on
a live reply until the next call). UI-thread socket writes are now
banned (sender executor) after they silently ate start/end_call.

## Live video call PROVEN (Dec 25)

Daemon `--video` drives upstream `VideoCall` (Opus + H.264 over SRTP,
media over TCP here); H.264 access units forward over USB to the
Portal's hardware decoder (OMX.qcom.video.decoder.avc, explicit
selection — the software decoder can't render to a Surface). First
call: 374 frames in ~16 s at 448x768, 0 units dropped, Lucy
full-screen with a state pill; screenshot verified by eye. Video
self-test (encoder loopback through the production decoder):
201 encoded, 199 decoded, 640x480, all hardware. Decoder notes: QC
encoder emits Annex-B, not AVCC; Surface output reports size 0 (count
releases); failed codec instances must be released or they exhaust.

Owed: captions on video calls (VideoCall has no transcript events;
chat-subscribe path unverified), narrow device commands end to end.

## Mic: one owner (Dec 25)

Two AudioRecords in one process starve the newcomer on this Portal,
even sequential ones across link sessions (a 138 s silent call traced
to a second recorder). `MicFeed.kt` is now the only recorder: 16 kHz,
process-lifetime, fanning out to the meter and the link sender (which
upsamples to 24 kHz). Mute silences both taps at the source. Kei's
bridge (evidence/external/portal-muse-bridge) confirms exclusivity
with reference-counted handoff; ours never hands off. Echo
re-verified through the feed (2 MB, 0 dropped, 0 crashes).

## Community intel (Dec 25, Discord)

- Kei: same-hardware Portal gadget (see above); Portal BLE stack
  incomplete, pairing loops real — we bypass pairing via homelink.
- Amy: 403s cured by fresh token + re-pair. WE NEVER RE-PAIR: on any
  403/denied (incl. the `voice_gate_denied` Kei saw after working
  calls), capture the exact error, wait out edge warmup (Kei: 2-7
  min), report. No re-pair, no token rotation without V's word.
- Our route (homelink + voice-call video to Portal) is untried
  publicly; video-on-Linux was the flagged risk — RETIRED tonight
  (374 frames, Lucy on screen).
- Screen target: docs/portal-lucy-screen-mockup.webp — Lucy center,
  status top-left, clock top-right, captions bottom-center bubble.

## Device commands (Dec 25, night) — GREEN at the layers

- Chain: homelink Executor `portal.*` -> lucyd localhost :18701 ->
  Portal JSON_DOWN -> card on screen. Health round-trips back.
- Daemon: card port with per-command validation (seconds 1..86400,
  volume 0..1, brightness 0.05..1, http(s) photo URLs), health
  request/waiter plumbing, per-command logging. 9 card tests.
- Homelink: `portal_forward.py` (stdlib-only, 8 specs + TCP relay)
  deployed to the service venv; executor.py gained a 3-line hook
  (import, spec merge, `portal.*` dispatch). Service restarted,
  Noise re-established, registered. 4 forward tests.
- Portal: photo card (capped download, downsampled, dismiss),
  `photo` dispatch in lucyCard. BUG FOUND + FIXED: onLucyEvent's
  live-caption shortcut (`event["caption"]`, early return) swallowed
  every card carrying a caption key — photo events vanished while
  the daemon reported ok. Cards/cmds now dispatch first.
- Proven on hardware: timer card (counting, screenshot), photo card
  (800x800 fetched + rendered, screenshot), health
  (battery/version/mute/call), clear_card. 25/25 daemon tests green.
- Voice E2E (Lucy invoking `portal.*` from speech) waits on the mic.

## Mic dead (Dec 25, night) — V GATE

- 30 s of recorded mic PCM during TTS: rms 1.0, peak <= 5 the whole
  way. The mic delivers digital zeros — not TTS, not transport.
- Worked 20:56 (two turns w/ captions), dead by 20:59 with no
  software change in between; transport verified after (1.9 MB echo,
  0 dropped). Prime suspect: the physical mic-mute switch — V was
  in the kitchen in that window. Second: HAL wedge (reboot clears).
- Turn cliff explained: no mic audio, no turns. Volume (lowered to
  6/18 for V) was not the cause. Voice calls still admit fine.
- ASK V: is the Portal's mic-mute slider on? If off and mic still
  zeros after a Portal reboot, the mic path needs deeper work.
- Call sessions learned (suffixes only): sess 730d24 then 015892,
  thread 3c85f0 stable across calls. Temp probe reverted.

## Turn outage (Dec 25, night) — server-side, quiet period

- Mic live again (V flipped the switch; capture shows room tone +
  loud TTS), but turns still dead: 7 straight misses over 40 min.
- Fresh thread `portal-probe-1`: ADMITTED (server takes
  client-chosen IDs — side-chat plan validated) but silent. The
  stable-thread wedge theory is dead.
- Video call in the outage: 1184 frames down, 0 dropped. Media flows
  both ways; only turn-taking is dead, all threads, voice + video.
- Upstream mirror is current (1c26f96, today) — no newer client to
  take. No hangup/list-calls API exists to clear a zombie.
- Quiet period: no more calls until V reports or time passes.
  V-asks pending: (1) Muse app — does `portal-probe-1` show, did
  Lucy hear tonight's calls? (2) press volume-up 5x, report.

## Volume (Dec 25, night)

- Keyevents drive STREAM_MUSIC (proven 2->0->3). TTS speaks on
  MUSIC; the link speaker is USAGE_VOICE_COMMUNICATION.
- Fix in: setVolumeControlStream follows the call (VOICE_CALL in
  call, MUSIC otherwise). UNVERIFIED — needs a real call.
- Physical buttons possibly dead (V: slider does nothing). V test
  pending (press 5x, I compare dumpsys).

## Boot to ambient (Dec 25, night) — GREEN

- `lucyHome` pref: routeSetup returns early, cold start lands on
  ambient, token prompt never shows. Proven by force-stop + start.
- Reboot finding: install -r clears preferred HOME (chooser
  appeared); re-set via cmd package. Recovery must re-set HOME
  after any reinstall. adb reverse rules die on reboot too.

## Design pass (Dec 25, night) — 14 states shot

- listening, thinking, speaking+captions, done, error, muted,
  recording, night, updating, offline, timer, recipe, shoplist,
  ambient. All render; muted unmissable, LIVE banner yellow.
- Findings: LIVE banner overlaps the clock; rail timer text goes
  stale across card switches; action button persists into states
  without one; "Ember" label + "Reconnecting…" wording await the
  Lucy rename pass.
- Contract bug FOUND + FIXED: daemon sent recipe.steps / flat
  items, Portal reads step/next/ingredients + kv/score. Daemon now
  speaks the rich shape, Portal renders plain items; rich recipe
  and items list proven via the executor path with screenshots.
- 26/26 daemon tests green.

## Timer + banner fixes (Dec 25, night) — GREEN

- Timer engine used to die on any card switch or state change
  (mountCard/clearCard stopped it, tick gave up off-card). Now it
  survives: rail keeps counting, expiry beeps, cancel/dismiss still
  stop it, a new timer replaces the old chain. Proven: 8 s Eggs
  timer under a cover card, rail 0:03, expired with beep.
- LIVE banner narrowed to the avatar rail + stage; clock stays
  visible. Proven by screenshot. Offline "Try again" with no copy
  was a sparse lab shot, not a bug — the recovery action is by
  design.

## Wake word v1 (Dec 25, night) — armed, detection unproven

- Vosk 0.3.75, small-en model (68 MB, git-ignored, fetch in
  assets/README), grammar ["hey lucy","[unk]"], fed from MicFeed
  at 16 kHz. No second recorder, nothing leaves the Portal.
- Suppressed while speaking/in call; chime + LISTENING on wake;
  call start waits on FP sanity. TTS self-test can't trigger it
  (suppression by design) — needs V's voice for first proof.
- Reference: Kei runs Meta's hey_muse.pte MixedNet; ours is Vosk
  since the phrase is Hey Lucy, not Hey Muse.

## Outage over + reply routing (Dec 25, night) — GREEN

- Turns back ~21:44 after ~50 min silent. Lucy replied across
  calls with thread memory ("Mango too... fruit basket"). No
  suppression events seen; cause stays server-side unknown.
- V: replies much louder than TTS, slider didn't touch them.
  Cause: replies played on VOICE_CALL (5/18) while the slider
  drives MUSIC (3/18); digital levels match (reply rms ~2000).
- Fix: replies route USAGE_MEDIA (one slider, one curve); the
  call-based stream switching is reverted. Verified in-call:
  keys move MUSIC 3->1, voice untouched, reply played (184
  speaker writes, mango caption). V judges loudness by ear.
- Daemon now logs reply peak/rms/s + input suppressions; app
  logs suppressions too. 27/27 daemon tests green.

## Breakage: daemon drop (Dec 25, night) — GREEN

- kill -9 the daemon mid-link: app logs EOF, backs off 2/4/8s,
  pill goes amber Reconnecting. Restart: auto relink, green
  Online, no touch. Screenshots both sides.
- Ambient line went stale on drop ("Tap Ember to ask" while
  offline) — fixed by re-rendering idle on link change.
- Screenshots then caught the line FLAPPING offline/online text:
  swapText's equality check ran before cancel, so a rapid
  A->B->A dropped the final A and B's fade installed stale
  text. Fixed (cancel + alpha reset first). Built, NOT installed
  — V asked for a calm screen; verify on next engagement.

## Overnight park (Dec 25, 22:00) — resumed Dec 27, see RUNLOG

- V asked for calm: kiosk is HOME + foreground (ambient, night
  dim), charm force-stopped, no daemon running, nothing speaks.
- Wake FP so far: 0 in ~20 min of live kitchen conversation.
  True positive still needs V's "hey lucy".
- MORNING RESUME (executed Dec 27, see RUNLOG bring-up): reinstalled
  the built APK (race fix), set HOME to charm, force-stopped kiosk,
  started charm + daemon. Current steady state: charm is HOME +
  foreground, kiosk parked, `lucyd.service` (system) + user watchdog
  own the runtime via `tools/portal-lucy.sh`. Still owed: voice wake
  proof with V (mic deliberately muted for testing), volume-ear
  check, breakage rest (wifi drop, app kill), desk test with V.
- V asks standing: say "hey lucy"; 5x volume-up; reply loudness;
  Muse app peek at `portal-probe-1`.

## Location (Dec 28)

The Portal is no longer a kitchen device: it lives on the home office
desk. "Kitchen" elsewhere in these notes is history (rehearsal network,
mic-mute window, far-field wake phrasing); forward work below is
near-field at the desk.

## Status (Dec 28) — what changed since Dec 25

Dec 27 is recorded in RUNLOG.md (uncommitted working-tree file): video
layout fix, device commands at every layer, wake now starts the call,
`lucyd.service` + watchdog + one-command control, in-call hang-up,
polish pass (square bust crop, seamless backdrop, face asset),
reboot recovery proven. Daemon suite 27/27 green. Working tree also
carries the Lucy rename pass (orb/settings/labels/theme, package name
kept) plus new `lucy_face` / caption / card-sheet assets.

Superseded framing above: the colon-gate voice blocker was on the old
Ember-pairing path and is off-path since the homelink-over-USB pivot;
the mic/turn/volume walls of Dec 25 night resolved into "mic
 deliberately muted for testing, turns otherwise flow" plus
replies-as-media routing. Captions on video calls stay upstream-blocked
(`VideoCall` takes no event callback); the light stream backdrop is a
server-side property with no client-selectable variant.

## Next

1. ~~Admission / USB echo / first voice call / live video call~~ GREEN.
2. ~~USB transport + daemon + Portal ends + video layout + services~~
   GREEN (Dec 27, RUNLOG).
3. Hey Lucy local wake with pre-roll, gated on desk metrics
   (near-field now, not six-foot). Mechanism GREEN (wake starts the
   call); true-positive proof needs V's voice + unmuted mic.
4. Voice end to end for `portal.*` commands (layers GREEN; only the
   spoken trigger waits on the mic).
5. Charm-wide Lucy copy/polish sweep + screenshot every state on hardware.
6. Breakage rest (Wi-Fi drop, app kill), then desk test with V.
