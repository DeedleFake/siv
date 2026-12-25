---
name: verify-zoom-pan
description: Formally verify Simple Image Viewer's zoom, pan, animation cancellation, clamping, and URI reset state machine (ZoomableAsyncImage, Offset.clamp) with TLA+ and TLC. Use when modifying zoom/pan gestures, spring animations, offset clamping, resize handling, or image-change resets in ViewerUi.kt.
---
# Verify Zoom & Pan

Checks every interleaving of double-tap zoom animations, pinch/pan gestures, container resizes, and URI switches in `ZoomableAsyncImage`.

## Tool choice

TLA+ with TLC (`tla2tools.jar` `v1.7.4`) was chosen because the main risks are concurrent/overlapping coroutine animations, mid-animation gestures, URI switches, and container resizes.

## Coverage

- `sync_commit`: `507754e760ee139e18edb48222dd1d156dd83a75`
- Covered files and symbols:
  - `app/src/main/java/dev/deedles/simpleimageviewer/ui/ViewerUi.kt`: `ZoomableAsyncImage` (lines 108–162), `Offset.clamp` (lines 195–200).

Move `sync_commit` forward only after confirming that `model/ZoomPan.tla` still describes the code at the new commit (see `/maintain-formal-verification-skill`).

## Invariants

| Invariant | Plain-English promise | Harm if broken |
|---|---|---|
| `AtMostOneAnimation` | Starting a double-tap animation cancels any prior zoom animation first. | Two spring animations fight over `scale` and `offset`, causing jitter. |
| `NewUriStaysReset` | Switching to a new image resets zoom to 1x and cancels any running animation so it stays at 1x. | A newly opened image opens zoomed in unexpectedly. |
| `GestureStopsAnimation` | Starting a pinch or pan cancels any active double-tap animation. | The animation fights the user's fingers and snaps the photo back after release. |
| `OffsetAlwaysClamped` | After every gesture, animation completion, URI change, or container resize, pan offset stays clamped inside bounds. | Resizing/rotating exposes a black gap and lets the photo sit partly off-screen. |
| `ScaleNeverUndershoots` | Zoom-out animation never shrinks the photo below 1x. | **Known open finding (skipped UX decision)**: `Spring.DampingRatioLowBouncy` visibly bounces to `~0.94x` from `3x` and `~0.80x` from `8x`. |
| Deadlock check (built-in) | Every reachable state can take another step. | Zoom/pan stops accepting input. |

## Run

```bash
.agents/skills/verify-zoom-pan/scripts/check.sh
```

Read every TLC result with the `/statechart` skill so violations appear as shortest plain-English counterexamples and passing runs render a Mermaid statechart using `model/ZoomPan.view.mjs`.

At `sync_commit`, `check.sh` is expected to exit non-zero **only** because of `ScaleNeverUndershoots`. Do not weaken that invariant; remove the finding only if the product intentionally changes the zoom-out spring damping or clamps animated `scale` to `>= 1f`.

## Scope and bounds

- Bounded to abstract scales (`under`, `1x`, `3x`, `8x`), two URIs (`A`, `B`), two container shapes (`landscape`, `portrait`), and `0..2` active animations.
- Does not verify continuous floating-point pinch-centroid math (`((offset + pivot) * factor - pivot + pan)`), Coil image decoding, or JXL playback.

## Real bug vs modeling error

- Replay any reported path against `ZoomableAsyncImage` in `ViewerUiTest`.
- Keep `ScaleNeverUndershoots` unweakened as long as `Spring.DampingRatioLowBouncy` can overshoot below `1f` on zoom-out.
