# KHUD AARE TBT refresh backport — 2026-11-30

Status: SOURCE_ONLY / NOT BUILT / NOT INSTALLED / HU_RUNTIME_UNVERIFIED.

## Baseline
- Fork main before work: `e8da04dc422abd36be60a81bb9fc7f782e8d7e84`.
- Upstream reference: `prototux/AARE@b575c2b217b6714473dbef51702a1abd80a18d8a` (2026-11-04).
- KHUD main observed: `a7fe2ddccfd5bc46694f24c804f9383eef1c17af` (AA1 V3 code PRs still open/unmerged).
- This is a narrow port of the two navigation-template/icon updates, not an entire upstream merge.

## Changes
1. `CarAppConnection.kt`: `mutableStateOf<Template?>(null, neverEqualPolicy())`; refresh must not be discarded when CarIcon equality hides different bitmap content.
2. `IconsUi.kt`: `Same(icon)` identity-based remembered key; complete pixel hash for bitmaps <= 512 * 128 pixels, old sampling remains for larger artwork.
3. `NavigationUi.kt` is unchanged: it already chooses supplied maneuver icon then type fallback.

## Guardrails
- Separate existing OEM HU AA projection from AA1-to-V3 SE independent AA phone role.
- Existing AA1 Mirror #988 verifies *connection-only* TLS/SDR with primary DHU/SSH; #1007 records 800x480@30 input delivered but V3 screen shifted/corrupt. No proof of fully correct V3 video.
- The next transport change is a V3-only 1280x720@30 H.264 Baseline export from the AARE render tree over the *existing phone-AA1 Wi-Fi association*. AA1's distinct phone-role session must continue to V3 SE. AARE multi-session or S23 dual STA is not assumed.
- `tools/aa1-mirror-sender/src/main.cpp` PR #1001 requires 800x480 and reads `tcp://127.0.0.1:123` MPEG-TS. Adapt video input only after a separately tested second encoder stream exists. Do not feed 720p into its strict 480p gate.
- Whether the owner's installed AARE APK and AA1 main HU session are from these exact commits is UNKNOWN; stationary user device test required.
- Do not write credentials, private Wi-Fi details, certificate material or personal navigation logs.

## Next verification, parked
1. Establish phone AARE -> AA1 AP -> existing primary HU projection on the same actual topology; distinguish CPAAProxyEx-family adapter from AA1 before assuming one physical box.
2. Record accepted `videoConfig` raster and frame rate for primary HU from AARE connection log. Historic 800x480 source alone does not prove actual current HU FPS.
3. On a deterministic 3-maneuver route or fixture observe incoming Trip/RoutingInfo (left,right,straight), image identity/content changes, AARE preview and actual projected HU arrow. Pass only if both UI and AAP main video show transitions.
4. Confirm AA1 secondary AP+STA connection-only V3 SE gate separately without primary interruption. Do not infer real-car long-run from DHU.
5. Then design independent 720p30 H264 encoder export; no hardware MPP/RGA dependency.

## CI and merge
- Fork `.github/workflows/ci.yml` runs Ubuntu-hosted build on pull_request. To honor the owner rule **no build until explicitly requested**, keep this work on an unmerged branch and do **not** open PR or dispatch CI automatically.
- No compilation, unit tests, signing, APK output or vehicle work in this change.
