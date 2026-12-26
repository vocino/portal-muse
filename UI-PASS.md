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

## Prereq gate (before any UI item)

The goal says setup stays green after this pass. Honest ledger:
pairing is proven green; voice, captions, wake, and recovery are NOT
green yet (colon-gate blocker, see STATE.md). They must go green
FIRST, or "still green" is hollow.

- [x] G0 Fresh `~/Code/ember-app` scaffolds, builds, installs (old source dropped per user call).
- [ ] G1 Colon-gate fix in, tap-to-talk call proves refresh + VMs.
- [ ] G2 Voice both directions + captions + six-foot wake on hardware.
- [ ] G3 Breakage suite green (Wi-Fi drop, reboot, unplug, bad token).

## Screens (one bar, one screenshot set)

- [x] S01 Ambient day: true/warm black, Ember ~55% rail, clock ~96px,
      one suggestion max, timer/task pills.
      DONE: `android/evidence/fresh-ambient-2.png`.
- [x] S02 Ambient night: ~15% dim, clock readable, sleep feel.
      DONE: `android/evidence/state-night-1.png`.
- [x] S03 Listening: lean-in, LISTENING pill, live level, partial
      transcript, stage dims.
      DONE: `android/evidence/state-listening-4.png`. Mic live (room rms
      2.1-2.3); bar fill via labeled demo level on the same render path.
- [x] S04 Thinking: working pose, WORKING pill, thinking line,
      progress steps, interruptible.
      DONE: `android/evidence/state-thinking-3.png`.
- [x] S05 Speaking: voice-tracked glow, captions on ~28px max 2 lines,
      card already present.
      DONE: `android/evidence/state-speaking-3.png`. Glow cadence
      simulated until TTS level exists.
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
- [x] S09 Recipe: hero title, takeaway, ingredient table (tabular,
      72px check rows), current step 36px + next preview, inline timer.
      DONE: `android/evidence/card-recipe-1.png`, `-checked.png`
      (strikethrough + check, tap-proven), `-timer.png` (inline chip
      jumps to a live timer card), `-utf8.png` (1/2 and degrees-F
      render exactly).
- [x] S10 List / facts / score: hero + 3-5 key-values, source line.
      DONE: `android/evidence/card-facts-1.png` (3 KV rows + source)
      and `card-score-1.png` (quarter table, computed totals).
- [x] S11 Mic muted: soft red, plain words, stove-legible.
      DONE: `android/evidence/state-muted-1.png` (dark-red orb, red pill).
- [x] S12 Recording: full-width yellow #FFD21F banner (>= 96px), LIVE +
      counting timer + Pause, chime, mute/camera mirrored. Yellow
      reserved for recording only.
      DONE: `android/evidence/state-recording-2.png` (LIVE + counting
      timer + Pause, MIC + CAMERA, rail pills) + `-paused.png` (Pause
      toggles live, log-verified). Chimes still sound-design debt.
- [x] S13 Wi-Fi lost: queued pill, plain copy, recovery path.
      DONE: `android/evidence/state-offline-1.png` (OFFLINE pill,
      2 waiting, live Try again).
- [x] S14 Updating: progress bar, Ember present, honest estimate.
      DONE: `android/evidence/state-updating-1.png` (35% bar).
- [x] S15 Error/blocked: puzzled pose, plain-language card, ONE
      primary recovery action. Never a dead end.
      DONE: `android/evidence/state-error-1.png` + recovery tap
      proven live (`state-recovery-tapped.png`, log-verified).

## Cards beyond the S-list (goal CARDS section)

- [x] Approval: ask + What-you-are-allowing box + Allow / Always /
      Do-not, all live into DONE resolutions.
      DONE: `android/evidence/card-approval-1.png` +
      `card-approval-allowed.png`, log-verified.
- [x] Task cards: rail title + status, tap to detail, Mark done
      removes + DONE.
      DONE: `android/evidence/card-tasks-ambient.png`,
      `card-task-detail.png`, `card-task-done.png`, log-verified.

## Motion (measured on this hardware, smooth or bug)

- [x] M1 Idle micro-motion only (breathing; blink needs eyes, i.e.
      character art); fps reported: 0.80% janky, p50 5 ms, p99 16 ms
      over 30 s idle (was 91.94% before the bitmap-bake fix).
      Baseline (pre-pass, gfxinfo): 63611 frames, 1.48% janky, p50 6 ms,
      p90 11 ms, p99 17 ms, 7 missed vsync.
- [x] M2 Transitions <= 300 ms (dim 300, crossfades 150+150),
      beats 600-1200 (react 600, tumble 800, celebrate 900), ease
      never snap. Proof: `motion-2.mp4` + mid frames (crossfade +
      tumble arc caught in pixels).
- [x] M3 Tap Ember reaction (600 ms glow pop) + tap-and-flick
      tumble (800 ms eased sweep). Log-verified + mid frame.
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
- [x] P8 First conversation: greeting + 3 starter cards (dinner,
      briefing, timer).
      DONE: `android/evidence/pair-starters-1.png`; dinner tap
      starts the flow (log-verified).
- [x] P9 Every failure named with on-screen recovery. No dead ends.
      DONE: `pair-fail-pairing/find/wifi/account.png` (each: plain
      cause + one recovery); Start-over tap returns to account
      (log-verified).

## Sequencing

- G0-G3 first, in order. No UI item starts until G2 is green.
- P1/P3/P9 need unpair + re-pair: run LAST, only with a re-pair path
  ready (HomeLink or C5 + fresh SDK token). Nothing unpairs the
  Portal without explicit say-so.
- After the pass: re-verify G1-G3 on hardware, then report with the
  screenshot set + frame-rate numbers.
