# Portal Lucy — autonomous run log (Dec 27 session)

Goal: full Portal experience end to end, unattended, verified on hardware.
Rule: never factory reset; no Zetatech reboot; no credentials in code/logs.

## Baseline established by testing (Dec 27, session start)

- Portal (aloha) on USB adb `818PGF01P113QA16`, authorized. Display
  override 1280x800 landscape (physical panel 800x1280, rotation 3).
- Foreground/HOME: kiosk `com.vocino.emberportal` 0.5.0 (overnight park).
  Charm `com.vocino.embercharm` 0.1.0 installed (lastUpdate Dec 25 21:57).
  Built APK on disk is Dec 25 21:59 — the swapText race fix is in the
  build; install state to be confirmed by reinstall + behavior.
- Daemon (`lucy-voice/lucyd.py`) not running. `musegadget.service`
  (homelink run service) active — untouched, as designed.
- STATE.md (Dec 25) claims proven: voice admission, USB echo 48 kB/s
  both ways 0 dropped, first live mic call (TTS self-talk), live video
  call (374 frames, 448x768, hw decoder), device commands at layer
  level, timer/banner fixes, Vosk Hey Lucy armed (detection unproven).
- Known gaps entering this session: captions on video calls unverified;
  voice E2E for portal.* commands waits on mic; 23 s question→reply
  latency unexplained; speaker underrun fix unverified on live reply;
  no FLAG_KEEP_SCREEN_ON (screen dozes at 300 s); video SurfaceView is
  match_parent so portrait video will stretch to 1280x800 (aspect bug
  vs goal spec); no clock on video overlay; no Zetatech watchdog for
  lucyd; HOME/reverse recovery after Portal reboot is manual.

## Entries

### Dec 27, bring-up (15:09)
- Reinstalled built APK (swapText race fix), set HOME to EmberCharm,
  force-stopped kiosk, charm foreground. Install -r clears preferred
  HOME (ResolverActivity appears); `cmd package set-home-activity` +
  HOME intent recovers with no physical tap. Watchdog now owns this.
- Daemon unit tests: 27/27 green (run from `lucy-voice/`, unittest).

### Dec 27, mic level check (15:10) — mic path LIVE, then user-muted
- `--record-only` captured 17.2 s of Portal mic PCM: continuous levels
  rms ~1000-3800, TTS blast peaks near clipping. Mic capture + USB
  transport + upsample path all work. Early `mic rms=1.0` readings at
  app start were startup quiet, not a dead mic.
- User then hardware-muted the Portal mic for the rest of testing
  (their choice). All later "no turn" results are explained by this;
  mic-in round trip is NOT a software failure. See Wall 1.

### Dec 27, video layout fix (Priority 1) — GREEN
- Was: SurfaceView match_parent → 448x768 portrait stream stretched
  to 1280x800. Now: `LucyVideo.onVideoSize` → `fitVideoSurface` sizes
  the surface to the stream aspect (466x800 from 448x768), centered,
  true-black letterbox. Added clock top-right on the video overlay
  (status pill top-left already mirrored call state; captions
  bottom-center got a bubble background). Rail name Ember → Lucy;
  ambient line now "Say Hey Lucy, or tap to ask".
- `FLAG_KEEP_SCREEN_ON` added: desk device on mains must not doze
  (was screen_off_timeout 300 s). Verified in `dumpsys window` flags.
- Live video call proof: admitted ~1.5 s, hw decoder
  OMX.qcom.video.decoder.avc, 2628 frames / ~105 s = 25 fps,
  0 units dropped. Screenshots: evidence/session-dec27/.

### Dec 27, silent turns — explained, not chased (user direction)
- Voice call mic stats: 52.5 s sent, 0.0% muted by threshold; zero
  replies. Same for a direct WAV-file call (ended idle_timeout).
  With the hardware mic muted, Portal calls had no speech to turn on.
  Per user: stop testing audio turns; the remaining mic proof needs
  their unmute + voice (batched below).

### Dec 27, device commands (Priority 5) — GREEN at every layer
- Via daemon card port :18701: portal.health (battery/version/mute/
  call returned), portal.show_timer (Eggs 9:58 counting on screen +
  rail mirror, screenshot), portal.set_volume 50% (log-verified),
  portal.set_brightness 70% (log-verified), portal.clear_card ok.
  These are the same commands Lucy invokes from conversation via the
  homelink executor; only the voice trigger waits on the mic.

### Dec 27, wake word now starts the call — GREEN (mechanism)
- Was: `onHeyLucy` only chimed + showed LISTENING; no call was ever
  started by the wake. Now: linked → `lucy.startCall()`; call-active
  re-enters LISTENING live. Lab trigger `-e heyLucy 1` added.
- Proven: simulated wake → daemon call admitted (voice ~0.9 s,
  video ~1.4 s post-reboot). True-positive "Hey Lucy" by voice still
  needs the user's voice + unmuted mic (batched below). 0 false
  positives matters more than lab proof here; Vosk grammar unchanged.

### Dec 27, reliability (Priority 6) — GREEN
- `lucyd.service` (system, Restart=always, --video) and
  `portal-watchdog.service` (user, 30 s tick: daemon up, adb reverse
  re-asserted, HOME re-set, kiosk force-stopped if it steals
  foreground, charm raised if missing). One-command control:
  `tools/portal-lucy.sh start|stop|restart|status`.
- Proven: kill -9 lucyd → systemd restart ~5 s → Portal relink ~4 s,
  no touch. Force-stop charm → watchdog raised it within one tick.
  Full Portal reboot 15:19:52 → reverse re-asserted 15:20:43 →
  relinked 15:20:46 → charm foreground, kiosk parked, no touch.
- Old manual daemon (setsid) retired; services own the runtime now.

### Dec 27, in-call hang-up control (15:24) — GREEN
- Double-tap the video ends the call (app log → daemon "call ended:
  cancelled" → overlay hidden). First attempt failed silently: the
  SurfaceView consumes taps, so the handler lives on both the surface
  and the overlay. Simulated taps must land <400 ms apart to count —
  a 1 s gap between test taps tested my test, not the feature.

### Dec 27, polish pass (15:34-15:37) — GREEN, one named limit
- Video: square bust viewport (800x800 centered, stream overscans at
  its own aspect — uniform scale, zero warp; crop starts 1.5% down
  the stream so her head has room). She fills the frame face-first;
  everything outside the square is true black. The white inside the
  frame is baked into the server's render (no background/avatar knob
  exists in the join protocol — verified in rtc/join.py); the crop
  is the client-side answer, GL luma-keying is the named future path.
  Sharpness is source-limited: 448x768 is what the pipeline sends,
  the client never downscales it.
- Idle rebuilt: one centered column — status top-left, clock
  top-right, Lucy center (square 240dp orb so she stays round),
  greeting below, timers/tasks on a bottom strip. Orb repainted out
  of Ember orange into her palette: ice-cyan core, deep teal falloff,
  cyan rim with a slow magenta sweep; muted stays red; recipe heat
  is magenta now. Timer cards mount as dark sheets over the presence
  (they were transparent text colliding with her; stage-clipping of
  Pause/Cancel found and fixed by rooting the card stage).
- Tap to ask is literal now: tapping Lucy in ambient starts the call
  (proven by tap: daemon admitted video call 5). Before, the tap
  muted — the copy promised ask, the gesture did mute. Hey Lucy is
  unchanged and still starts calls too.
- Evidence: evidence/session-dec27-polish/ (idle, video bust,
  timer sheet, muted, listening).
- Bug found by the new layout, fixed same pass: timer Cancel nulled
  `timerTick` before `stopTimerEngine()` could remove its callbacks,
  so the queued tick repainted the rail forever ("cancelled" in the
  log, still counting on screen). Handler no longer pre-nulls, and
  the tick refuses to run unless it is still the current chain.
  Verified: cancel → rail reads "No timers".

### Dec 27, avatar background trace (15:40-15:46) — root cause
Asked: switch Portal to the dark variant (call-dark / darkmode video /
rgba-keyed frames) the way Charm and the app do. Verified instead of
assumed; the described asset system does not exist in Portal's actual
pipeline. Evidence:
- Portal's video path, end to end: lucyd -> upstream `VideoCall` ->
  GET `/voice/calls/media-endpoint` -> POST `/voice/calls/join`
  (Thrift JOIN, rtc/join.py) -> SRTP H.264 rendered by the Muse media
  service. No asset URL, asset name, or still is ever requested.
- The endpoint's whole offer (probed live, keys only): host, ip4/ip6,
  port, route, vip_type, enable_media_to_cosmos. No variant field.
- The JOIN body carries call_id, call_media_type, device_id,
  proactive flag, cosmos flag; `session_params` = {use case 0,
  callee "", entry "", thread}. The SDK deliberately sends NO device
  class — upstream test asserts it ("no device class, as in voice
  calls (#344)"). There is no dark/light dimension a client may set.
- Searched for the described assets (call-dark, call-light 7x12
  stills, aod-dark, rgba-keyed frames, darkmode video) across the SDK
  (linux + esp32), daemon, Portal app, VM API surface (VM list / wake
  / token only) and local research trees: zero hits.
- Measured the stream itself: a fresh CLI video call captured
  568 frames @ 448x768, 24.4 fps, 997 kbit/s, 0 dropped. Background
  pixels in extracted frames are flat (251, 251, 251) — the light
  backdrop is rendered INTO the video by the media service.
- Follow-up probes (same day, closing the "absence" question on every
  reachable surface, keys only): the VM list object is exactly
  {is_default, vm_auth_token, vm_id, vm_name, vm_url} — no avatar
  fields. `/api/gadget/me` returns {api_version, home_time_zone,
  muse_name, owner_time_zone} — a name, not assets. The SDK's only
  image path is outbound (`send_image`, device -> Muse photos). The
  SDK's full request surface is: /api/gadget/control, /api/gadget/me,
  /chat/stream, /v1/noise, /voice/*. No stills, no keyed frames, no
  darkmode category exists on any of them. Step 3's specified
  fallback (call-dark still + rgba-keyed frames) is therefore not
  shippable from this surface: its inputs do not exist here.
Conclusion: Portal is not "requesting the light variant"; its
surface has no variant to request. The dark assets live in a
different client pipeline (app/Charm) that the gadget surface
cannot select without inventing undocumented protocol fields —
declined, per "do not assume". Chroma-keying also declined (would
eat her white armor, as the task itself warns).
Shipped fallback (best available on this surface, already live):
square bust crop on true black surroundings — her figure covers
most of the frame; idle presence is black by design. A GL luma-key
is NOT that fallback (keying by brightness is chroma-keying).
- Presentation follow-up (user ask, same day): with the dark render
  unreachable, the call frame now matches the stream's backdrop
  exactly (`stream_backdrop` #FBFBFB, measured from the frames) on
  the overlay and viewport, so the letterbox seam disappears and the
  call reads as one continuous scene. The video clock flipped to a
  dark tone to stay readable. Idle and all other screens keep true
  black. Evidence: evidence/session-dec27-polish/video-seamless.png.
Remaining wall: server-side render choice for the gadget surface;
moving it needs Meta-side variant generation for this surface or
SDK support for requesting it.

### Dec 27, face on the desk (15:58) — next polish, shipped
- The idle presence was an abstract ring while Lucy has a face.
  Extracted a clean frontal frame from the captured call video
  (frame 520 of the probe capture), square-cropped head+shoulders,
  shipped as `res/drawable-nodpi/lucy_face.png`. `EmberOrbView` now
  draws her circle-clipped inside the neon rim; every existing
  behavior rides unchanged on the same dst/alpha (breathing, wake
  lean, blinks, sweeps). Muted adds a red wash + red rim. Gradient
  remains as the no-asset fallback. Tap-to-ask and double-tap
  hang-up re-proven (call 12 admitted/ended). Evidence:
  evidence/session-dec27-polish/muse-idle-face1.png, muse-face-muted.png.

## Walls (evidence-backed; only a human moves these)

1. **Mic-in conversation proof needs the hardware mic unmuted.**
   User muted it deliberately for testing. Everything upstream of the
   diaphragm is proven (capture levels, 52.5 s streamed, commands,
   admission). Unmute + say "Hey Lucy" + ask anything = final proof.
2. **Captions on video calls: upstream `VideoCall` takes no event
   callback** (only `VoiceCall` does — see lucyd `_call`: on_event is
   wired for voice only). Video calls show state pill + clock today;
   captions work on voice calls (proven Dec 25). Fix belongs upstream
   or in a chat-subscribe side channel; not invented here.
3. **Lucy's stream is a portrait 448x768 feed with its own light
   backdrop.** We present it aspect-true, centered, full height —
   the highest quality the pipeline offers. Wider/higher video is a
   server-side property, not a Portal one.
