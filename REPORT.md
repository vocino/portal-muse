# Portal Ember design pass: final report

Bar: would this feel at home next to a Charm. Every screen below was
built, installed on the actual Portal (first-gen aloha, 1280x800),
screenshotted there, and eyeballed. No mockups, no emulator.

App: fresh `android/` module (`com.vocino.embercharm`), side by side
with the untouched old kiosk. Framework views, no AndroidX, minSdk 28.

## The set (all under `android/evidence/`, local-only; the curated
public subset is `docs/screens/`)

Ambient: `fresh-ambient-2.png` (day), `state-night-1.png` (~15% dim).
States: `state-listening-4.png` (live mic, dimmed stage),
`state-thinking-3.png`, `state-speaking-3.png` (captions on),
`state-done-3.png` (60 s return, log-verified), `state-muted-1.png`,
`state-recording-2.png` + `-paused.png` (LIVE + counting timer + Pause,
tap-toggled), `state-offline-1.png` (2 queued, live Try again),
`state-updating-1.png` (35%), `state-error-1.png` +
`state-recovery-tapped.png` (recovery tap, log-verified).
Cards: `card-timer-running.png` (live 7:50 + rail mirror),
`-paused.png`, `-expired.png` (beep fired, Dismiss tap-proven),
`card-recipe-1.png` + `-checked.png` + `-timer.png` + `-utf8.png`
(1/2 and degrees-F render exactly), `card-facts-1.png`,
`card-score-1.png` (computed quarter totals), `card-approval-1.png` +
`-allowed.png`, `card-tasks-ambient.png` + `-detail.png` + `-done.png`.
Walkthrough: `pair-wake-1.png` (grouped 96sp code) through
`pair-connected-1.png`, `pair-tour-1.png` + `-4.png`,
`pair-starters-1.png`, `pair-fail-pairing/find/wifi/account.png`.
Chain taps: Confirm, Got it, Next x4, Finish, starter, Start over --
all log-verified. `pair-banner-flash.png` catches the real 3 s yellow
banner mid-flash over the privacy step.

## Frame numbers (this hardware, gfxinfo framestats)

30 s idle: 0.80% janky, p50 5 ms, p99 16 ms. (Before the bitmap-bake
fix it was 91.94%; pre-pass baseline 1.48%.) Transitions: dim 300 ms,
crossfades 150+150, react 600, tumble 800, celebrate 900. Proof:
`motion-2.mp4` + mid frames (`motion-tumble-mid.png`,
`motion-react-mid.png`, `motion-dim-mid.png`). Smooth is earned, not
claimed. Refine-in-place: `card-refine-diff.png` shows only the
swapped glyphs differ (0.6%, step-text zone).

## Still green after the pass

Old kiosk (`com.vocino.emberportal` 0.5.0) was never reinstalled or
modified -- only disable/enable across dev sweeps, which preserves
data. Now: alive, resumed, normal ambient face with correct
hardware-mute mirror (`evidence/kiosk-after-pass.png`). Pairing state
untouched: nothing unpaired the Portal. Watchdog restart lines in
logcat are disable-window artifacts only; silent since re-enable.

## Owed, labeled in UI-PASS.md, not hidden — status Dec 28

Status: the voice/video backend this report awaited is now largely
proven (admission, USB echo, live voice + video calls, device commands
at every layer; see STATE.md and RUNLOG.md). The colon-gate item below
was on the old Ember-pairing path and is off-path since the
homelink-over-USB pivot; live re-pair never happens on the live path.
Remaining from this list: character art, chimes, wake true-positive on
a live voice, captions on video calls (upstream-blocked), breakage
rest. Original wording kept below.

Character art (wave/lean/turn, outfits, apron, blink), start/stop
chimes, and the voice backend (wake/Vosk/cloud) with G1-G3 (colon-gate
fix, two-way voice + captions + six-foot wake, breakage suite). Live
re-pair rehearsal waits on the HomeLink device. The fresh app holds
labeled placeholders and live hooks for all of it.
