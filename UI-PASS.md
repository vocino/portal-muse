# Portal Ember UI pass: Muse Charm in a wide view

Thesis: "the character is the interface." Mirror the Charm's soul at
10-inch landscape, read at six feet by a person cooking. Bar for every
screen: would this feel at home next to a Charm.

Method: build it, screenshot it on the actual Portal (screenrecord +
framestats for motion), prove it. No vague delight. No claim the
device has not earned. Full evidence/ dirs are local-only (gitignored);
docs/screens/ holds the curated public subset.

Reference: 1280x800. Zones: left avatar rail ~360px, center card
stage ~600px, right ambient/task rail ~320px (collapses in
conversation). Margins 48px, radius 32px, gaps >= 24px.

Baseline: `evidence/ui-before-1.png`.

## Prereq gate (before any UI item) — status Dec 28

Status: written before the homelink-over-USB pivot. The colon-gate
blocker below was on the old Ember-pairing path and is off-path now;
voice both directions, live captions on voice calls, wake-starts-call,
and daemon-drop + reboot recovery have since been proven on hardware
(see STATE.md and RUNLOG.md). Still genuinely owed: wake true-positive
on a live voice, captions on video calls (upstream-blocked), breakage
rest. Original ledger kept below.

- [x] G0 Fresh `android/` module scaffolds, builds, installs (old source dropped per user call).
- [ ] G1 Colon-gate fix in, tap-to-talk call proves refresh + VMs.
- [ ] G2 Voice both directions + captions + six-foot wake on hardware.
- [ ] G3 Breakage suite green (Wi-Fi drop, reboot, unplug, bad token).

## Screens (one bar, one screenshot set)

- [x] S01 Ambient day: true/warm black, Ember ~55% rail, clock ~96px,
      one suggestion max, timer/task pills.
      DONE: `android/evidence/fresh-ambient-2.png`.
- [x] S02 Ambient night: ~15% dim, clock readable, sleep feel.
      DONE: `android/evidence/state-night-1.png`.
      Post-pass: the orb settles WITHDRAWN (smaller, dimmer) at night
      instead of breathing at full glow.
      DONE: `android/evidence/state-night-2.png`.
- [x] S03 Listening: lean-in, LISTENING pill, live level, partial
      transcript, stage dims.
      DONE: `android/evidence/state-listening-4.png`. Mic live (room rms
      2.1-2.3); bar fill via labeled demo level on the same render path.
      Post-pass: entering LISTENING fires a wake beat (600 ms
      lean-in overshoot + brightening, once per entry) on top of the
      sustained lean. Proof: `android/evidence/wake2.mp4`
      (center brightness 82→104→87) + `wake-frame-1/2/3.png`
      (rest / peak / settled), log-verified.
- [x] S04 Thinking: working pose, WORKING pill, thinking line,
      progress steps, interruptible.
      DONE: `android/evidence/state-thinking-3.png`.
      Post-pass: the orb sways while thinking (a slow ~6 s
      side-to-side search on top of the pulse — restlessness, not
      pacing). Proof: `android/evidence/think1.mp4` (left/right
      balance +1.2→-1.8→+1.3 over one cycle) +
      `think-frame-left/right.png`.
- [x] S05 Speaking: voice-tracked glow, captions on ~28px max 2 lines,
      card already present.
      DONE: `android/evidence/state-speaking-3.png`. Glow cadence
      simulated until TTS level exists.
      Post-pass: the simulated swell is phrase-shaped (1.2 s
      syllables under a ~5 s smoothstep envelope: bursts, then
      breaths) instead of metronomic. Proof:
      `android/evidence/speak1.mp4` (peaks 83/75/83 with ~63
      breaths between) + `speak-frame-burst/breath.png`.
      (First 7 s of the take is the old kiosk, which stole
      foreground mid-roll; Ember footage follows.)
      Post-pass: she speaks aloud — framework TTS (default engine
      probed ready, US English) voices the SPEAKING caption, stops
      the moment she leaves SPEAKING, and degrades to captions-only
      with no engine. DONE: `ember says` → `tts speaking` →
      `tts done` chain + interrupt-no-done, log-verified. This is
      output voice only; G1–G3 (backend, input, wake) still gate.
- [x] S06 Done beat: result card + done stamp, 60 s return (recipe and
      timer cards persist).
      DONE: `android/evidence/state-done-3.png`. 60 s return
      implemented + log-verified.
- [x] S07 Timer running: hero digits, label, pause/cancel pills.
      DONE: `android/evidence/card-timer-running.png` (live 7:50,
      rail mirror) + `-paused.png` (Resume, frozen digits). Pause,
      resume, cancel all tap-proven, log-verified.
- [x] S08 Timer expired: audible + unmissable visual.
      DONE: `android/evidence/card-timer-expired.png` (0:00,
      DONE label, Dismiss, rail 'Timer done'). Beep fired, log-verified,
      no failure. Dismiss tap-proven.
      Post-pass: expiry fires the celebrate beat on the orb.
      DONE: `android/evidence/nod1.mp4` + `nod-frame-1/2.png`
      (rest vs celebrate peak), log-verified.
- [x] S09 Recipe: hero title, takeaway, ingredient table (tabular,
      72px check rows), current step 36px + next preview, inline timer.
      DONE: `android/evidence/card-recipe-1.png`, `-checked.png`
      (strikethrough + check, tap-proven), `-timer.png` (inline chip
      jumps to a live timer card), `-utf8.png` (1/2 and degrees-F
      render exactly).
      Post-pass: checking an ingredient fires a nod beat on the orb
      (uncheck stays silent). DONE: `nod-recipe-checked.png`,
      tap- + log-proven.
- [x] S10 List / facts / score: hero + 3-5 key-values, source line.
      DONE: `android/evidence/card-facts-1.png` (3 KV rows + source)
      and `card-score-1.png` (quarter table, computed totals).
- [x] S11 Mic muted: soft red, plain words, stove-legible.
      DONE: `android/evidence/state-muted-1.png` (dark-red orb, red pill).
      Post-pass: muting lands via the settle beat in red instead of
      snapping, then the orb goes still (draws once).
      DONE: `android/evidence/mute2.mp4` (36.8→31.6→36.8 valley)
      + `mute-frame-1/2.png`, log-verified.
- [x] S12 Recording: full-width yellow #FFD21F banner (>= 96px), LIVE +
      counting timer + Pause, chime, mute/camera mirrored. Yellow
      reserved for recording only.
      DONE: `android/evidence/state-recording-2.png` (LIVE + counting
      timer + Pause, MIC + CAMERA, rail pills) + `-paused.png` (Pause
      toggles live, log-verified). Chimes still sound-design debt.
      Post-pass: the orb borrows the listening body while recording
      (lean-in + live mic level; the yellow banner carries the
      distinction) instead of idling unaware.
      DONE: `android/evidence/state-recording-3.png`.
- [x] S13 Wi-Fi lost: queued pill, plain copy, recovery path.
      DONE: `android/evidence/state-offline-1.png` (OFFLINE pill,
      2 waiting, live Try again).
- [x] S14 Updating: progress bar, Ember present, honest estimate.
      DONE: `android/evidence/state-updating-1.png` (35% bar).
- [x] S15 Error/blocked: puzzled pose, plain-language card, ONE
      primary recovery action. Never a dead end.
      DONE: `android/evidence/state-error-1.png` + recovery tap
      proven live (`state-recovery-tapped.png`, log-verified).
      Post-pass: entering ERROR fires a puzzled beat (900 ms uneven
      double-swell + wobble, once per entry) before resting
      withdrawn. Proof: `android/evidence/puzzled1.mp4`
      (63→46 drop, humps +5.6/+1.9) +
      `puzzled-frame-1/2/3.png`, log-verified.

## Cards beyond the S-list (goal CARDS section)

- [x] Approval: ask + What-you-are-allowing box + Allow / Always /
      Do-not, all live into DONE resolutions.
      DONE: `android/evidence/card-approval-1.png` +
      `card-approval-allowed.png`, log-verified.
      Post-pass: decline no longer celebrates — it fires a settle
      beat (700 ms shrink-and-dim) into a cheerless DONE.
      DONE: `android/evidence/settle1.mp4` (dip onset locks to the
      tap frame) + `settle-frame-1/2.png` + `settle-done.png`;
      Allow path re-proven (`settle-allow.png`).
- [x] Task cards: rail title + status, tap to detail, Mark done
      removes + DONE.
      DONE: `android/evidence/card-tasks-ambient.png`,
      `card-task-detail.png`, `card-task-done.png`, log-verified.

## Motion (measured on this hardware, smooth or bug)

- [x] M1 Idle micro-motion only (breathing + brightness blink every
      4.6 s in IDLE/THINKING/SPEAKING, never mid-listen; a true eyelid
      blink still needs eyes, i.e. character art); fps reported: 0.80%
      janky, p50 5 ms, p99 16 ms over 30 s idle (was 91.94% before the
      bitmap-bake fix). Blink proof: `android/evidence/blink1.mp4`
      (3 dips in 12 s, 63→45 region brightness) +
      `blink-frame-1/2.png` (mid-blink vs bright).
      Frame regression across all post-pass beats (blink, glance,
      wake, settle, puzzled, phrase cadence, sway): 30 s idle 625
      frames 0.00% janky p99 10 ms; 30 s beats-active 1509 frames
      0.20% janky p99 12 ms, 0 missed vsync both. No regression
      vs the 0.80% / p99 16 ms baseline.
      Baseline (pre-pass, gfxinfo): 63611 frames, 1.48% janky, p50 6 ms,
      p90 11 ms, p99 17 ms, 7 missed vsync.
- [x] M2 Transitions <= 300 ms (dim 300, crossfades 150+150),
      beats 600-1200 (react 600, tumble 800, celebrate 900), ease
      never snap. Proof: `motion-2.mp4` + mid frames (crossfade +
      tumble arc caught in pixels).
- [x] M3 Tap Ember reaction (600 ms glow pop) + tap-and-flick
      tumble (800 ms eased sweep). Log-verified + mid frame.
      Post-pass: the tap is now the one button — it toggles mute in
      ambient (guarded: mid-conversation/setup it only acknowledges).
      The glow-pop beat lives on as the nod/unmute ack.
      DONE: `android/evidence/tap-muted/unmuted.png`, tap-proven.
      Post-pass: card-mount glance (700 ms lean toward the stage +
      brightening, skipped withdrawn). Proof:
      `android/evidence/glance1.mp4` (left/right balance 0→+6.8→0
      over the beat) + `glance-frame-1/2.png` (rest vs peak).
- [x] M4 Context hook done (recipe activates apron warmth +
      log); daily + real outfits OWED to character art.
- [x] M5 Placeholder: lean-in + dim on LISTENING (video +
      shots); true turn OWED to character art.
- [x] M6 Refinements mutate cards in place: `card-refine-diff.png`
      shows ONLY swapped glyphs differ (0.6%, step-text zone).

## Pairing walkthrough (rehearsed on a test account first)

- [x] P1 Wake: Ember waves, "Ready when you are," LARGE pairing code,
      "Open the Muse app, tap Add Device, choose Portal Ember."
      DONE: `android/evidence/pair-wake-1.png` (grouped 96sp code,
      wave placeholder logged).
- [x] P2 Account preview (Ember by name + face) before approval.
      DONE: `android/evidence/pair-account-1.png` (Pairing-as
      headline + Yes/Not-me, both chained).
- [x] P3 Bluetooth code match on both screens, big Confirm.
      DONE: `android/evidence/pair-confirm-1.png`; Confirm tap
      advances to wifi (`pair-chain-wifi.png`, log-verified).
- [x] P4 Wi-Fi via phone only; update progress honest + resumable.
      DONE: `android/evidence/pair-wifi-1.png` (estimate +
      resumable note + 40% bar).
- [x] P5 Privacy demo: mic-mute flip + yellow banner shown once.
      DONE: `android/evidence/pair-privacy-1.png` +
      `pair-banner-flash.png` (real banner, 3 s, auto-hides).
- [x] P6 "Connected to Ember": avatar + voice arrive, name headline.
      DONE: `android/evidence/pair-connected-1.png`, reached by
      tapping Got it (log-verified chain).
- [x] P7 60-second tour: Hey Ember, tap mute, swipe history, timers.
      DONE: `android/evidence/pair-tour-1.png` + `-4.png`; Next
      walked 1-4 + Finish to DONE (all log-verified).
      Post-pass: step 3 reworded — "swipe down for history" promised
      a chat log the goal forbids and the build lacks; it now teaches
      the flick ("Flick Ember. A little spin, just for fun.").
      Tap-mute (step 2) is now literally true.
      DONE: `android/evidence/pair-tour-3.png`.
- [x] P8 First conversation: greeting + 3 starter cards (dinner,
      briefing, timer).
      DONE: `android/evidence/pair-starters-1.png`; dinner tap
      starts the flow (log-verified).
- [x] P9 Every failure named with on-screen recovery. No dead ends.
      DONE: `pair-fail-pairing/find/wifi/account.png` (each: plain
      cause + one recovery); Start-over tap returns to account
      (log-verified).

## Setup gates (post-pass addition, from wobsoriano research)

Gated onboarding drives the P1-P9 walkthrough instead of adb alone;
see `docs/portal-muse-research.md`. All proven on the Portal.

- [x] Gated Token → Name → Pair → HeyEmber flow with step dots,
      persisted and resumed across restarts; finished installs land home.
      DONE: `android/evidence/setup-token-1.png`, `setup-name-1.png`,
      `setup-pair-natural.png`, `setup-privacy-1.png`,
      `setup-done-home.png`.
- [x] Token entry: `mgst_` validation, masked logs, Show/Hide,
      verdicts, keyboard-Done + adb routes.
      DONE: `setup-token-malformed.png` (tap-proven),
      `setup-ime-done.png` (keyboard-proven).
- [x] Live pair line: waiting / failed+cause+retry; Try-again
      tap-proven. DONE: `setup-pair-waiting/failed/retry.png`.
- [x] Connection rail + honest ambient line.
      DONE: `conn-online.png`, `conn-offline.png`.
- [x] One-block secret-free diagnostics (`-e diag 1`, logcat-proven).
- [x] Legacy state lab regression green
      (`setup-regression-listening.png`).

## Sequencing

- G0-G3 first, in order. No UI item starts until G2 is green.
- P1/P3/P9 need unpair + re-pair: run LAST, only with a re-pair path
  ready (HomeLink or C5 + fresh SDK token). Nothing unpairs the
  Portal without explicit say-so.
- After the pass: re-verify G1-G3 on hardware, then report with the
  screenshot set + frame-rate numbers.
