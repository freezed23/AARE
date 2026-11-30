# KHUD / V3 SE AUX720 parked bench — 2026-11-30

SOURCE ONLY / NOT BUILT / NO DEVICE TEST. This branch extends the TBT backport
`7a81c0ad4393be06449f12831e14aaad8948b493`. It is a synthetic video diagnostic,
not a finished screen mirror. Existing AA1 hardware only. No new proxy hardware.

## Source rationale
- Existing AA1 receiver-negotiation [khud #1005](https://github.com/freezed23/khud/pull/1005)
  `9154eba3` accepts matching landscape 720p H.264 Baseline sources, but is
  unmerged and not built. Reuse it instead of implementing another sender.
- Prior [#988](https://github.com/freezed23/khud/pull/988) is connection evidence;
  [#1007](https://github.com/freezed23/khud/pull/1007) is mismatched raster display
  corruption, not clean video. Source HUD 800x480 FPS must still be measured on HU.
- Existing AA1 proxy source `freezed23/aa-proxy-rs@00068ed9c6f14b5e0a70b212b07a893e4aeea732`
  `src/display.rs` creates the requested injected display, H.264 BP configuration,
  emulated CONFIG READY with index 0, and focus; `src/mitm.rs` maps MAIN offset 0,
  CLUSTER offset 1, AUXILIARY from offset 15 to MPEG-TS media tap.
  Actual installed proxy revision and port assignment remain unverified.
- Avoid a new network server or changes to phone Wi-Fi concurrency. AARE uses
  one existing wireless AA association; the existing AA1 phone-role sender uses
  its separate connection to V3. No changes to proxy or AA1 sender were made.

## Opt-in build and source behavior
- Only a debug variant built with explicit Gradle property
  `khudAux720Bench=true` can enable this code. Normal debug/release default OFF.
  Build is intentionally not executed; the owner must separately authorize it.
- AARE selects only one AUX video sink, exactly one H.264 BP 1280x720@30
  configuration with total margins 256/360. Other video sinks are untouched.
  Bench requires an explicit accepted CONFIG index. No duplicate MAIN or
  takeover of real CLUSTER. No injected input source or initial key actions.
- `Aux720Bench` owns a second encoder and recordable EGL surface on a worker.
  It draws a moving asymmetric test pattern in the centered 1024x360 region.
  Frame timestamps are generated on a rational 30 fps grid; missed deadlines
  are counted. The receiver cadence and actual stream metadata remain the
  acceptance criteria. Old VideoEncoder has a fallback chain; log actual
  encoder/profile, do not infer hardware or Baseline success from requested
  config. There is no automatic restart on bench failure.
- Added source-only selection tests. Compile, unit tests, EGL runtime, resource
  contention, and stop/reconnect behavior are all UNVERIFIED.

## Parked verification gates (not an installation request)
1. Confirm actual S23 -> AA1 -> existing HU path, and TBT transition using the
   previous backport. Do not use a second phone Wi-Fi AP. Record exact installed
   APK/AA1 version, accepted main raster and FPS, with no private navigation log.
2. In the existing AA1 display-injection UI, preserve MAIN/CLUSTER settings
   and define exactly one AUX profile: 1280x720, 30 fps, total width margin
   256, total height margin 360, H.264 BP, input source/touch/initial action OFF.
   Verify actual phone-facing SDR has one such AUX, plus original MAIN.
   Reconnect only after the owner deliberately chooses the parked test.
3. Verify media tap base and registered AUX endpoint; first AUX at base+15
   (if base 123 and first AUX, TCP138). Use a local tap consumer and observe
   AUX_BENCH_CHANNEL_REGISTERED, AUX_BENCH_STARTED, AUX_BENCH_CODEC_CONFIG,
   AUX_BENCH_PATTERN_FRAME; no main-disconnect or main-video regression.
4. Probe AUX tap stream raster/profile/PTS/DTS/IDR. Use the already-existing
   #1005 source after separate authorized build. Its manager accepts a local
   TCP tap via `input=tcp://127.0.0.1:138` (only if port verified).
   Keep experimental_native480=false, connection_test=false,
   auto_reconnect=false, allow_multichannel=false for the parked video bench.
   Do not overwrite the user's working config; back up and change only
   confirmed settings after approval.
5. V3 must negotiate accepted 720p30 CONFIG, render the RGB pattern and moving
   stripe without corruption, and maintain existing HU playback. Measure
   actual cadence and clean stop/reconnect. A first transmitted packet alone
   does not count as display success. If margin crop or cadence differs,
   investigate evidence before changing dimensions or thresholds.
6. Only after successful AUX delivery, implement shared main-render fan-out
   (single app host/SurfaceTexture -> separate encoder surfaces), preserving
   primary lifecycle and avoiding a second map-surface owner. This is NOT
   implemented by the current synthetic producer.

No PR opened in the AARE fork because its pull_request workflow builds on a
GitHub-hosted runner. No build, install, device action, signing or CI dispatched.
