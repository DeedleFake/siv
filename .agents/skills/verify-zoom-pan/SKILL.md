---
name: verify-zoom-pan
description: Formally verify Simple Image Viewer's zoom, pan, animation cancellation, clamping, load error handling, and URI reset state machine (ZoomableAsyncImage, Offset.clamp) with TLA+ and TLC. Use when modifying zoom/pan gestures, spring animations, offset clamping, resize handling, image-size updates, load-error state, or image-change resets in ViewerUi.kt.
---
# Verify Zoom & Pan

Checks every interleaving of double-tap zoom animations, pinch/pan gestures, container resizes, image size resolution, load errors, and URI switches in `ZoomableAsyncImage`.

## Tool choice

TLA+ with TLC (`tla2tools.jar` `v1.8.0`) was chosen because the main risks are concurrent/overlapping coroutine animations, mid-animation gestures, container resizes or intrinsic-size arrivals invalidating animation targets, load errors, and URI switches.

## Coverage

- `sync_commit`: `a7af7bd47def811b6493fcb511426996f5691247`
- Covered files and symbols:
  - `app/src/main/java/dev/deedles/simpleimageviewer/ui/ViewerUi.kt`: `ZoomableAsyncImage` (lines 113–215), `Offset.clamp` (lines 248–261).

Move `sync_commit` forward only after confirming that `model/ZoomPan.tla` still describes the code at the new commit (see `/maintain-formal-verification-skill`).

## Invariants

| Invariant | Plain-English promise | Harm if broken |
|---|---|---|
| `AtMostOneAnimation` | Starting a double-tap animation cancels any prior zoom animation first. | Two spring animations fight over `scale` and `offset`, causing jitter. |
| `NewUriStaysReset` | Switching to a new image resets zoom to 1x and cancels any running animation so it stays at 1x. | A newly opened image opens zoomed in unexpectedly. |
| `GestureStopsAnimation` | Starting a pinch or pan cancels any active double-tap animation. | The animation fights the user's fingers and snaps the photo back after release. |
| `OffsetAlwaysClamped` | After every gesture, animation frame/completion, URI change, image-size resolution, or container resize, pan offset stays clamped inside current `(boxSize, imageSize)` bounds. | Resizing, rotating, or resolving image aspect mid-animation exposes a black gap and leaves the photo partly off-screen. |
| `SettledScaleAtLeastOne` | Whenever no zoom animation is running (after completion, pinch/pan, or URI change), scale is at least 1x; brief spring bounce below 1x during zoom-out is allowed. | The photo stays stuck shrunken smaller than fit-to-screen. |
| `NoActiveAnimOnLoadError` | When an image load error occurs (`State.Error`), any active zoom animation is cancelled so it does not keep running behind the error message. | A stale spring animation keeps mutating zoom/pan state while showing the error prompt. |
| Deadlock check (built-in) | Every reachable state can take another step. | Zoom/pan stops accepting input. |

## Run

```bash
.agents/skills/verify-zoom-pan/scripts/check.sh
```

Read every TLC result with the `/statechart` skill so violations appear as shortest plain-English counterexamples and passing runs render a Mermaid statechart using `model/ZoomPan.view.mjs`.

## Scope and bounds

- Bounded to abstract scales (`under`, `1x`, `3x`, `8x`), two URIs (`A`, `B`), two container shapes (`landscape`, `portrait`), three image sizes (`none`, `portrait`, `landscape`), `loadError` boolean, and `0..2` active animations.
- Assumes `onErrorClick` is supplied (as in `MainActivity`), so taps while `loadError` is true hit the clickable error overlay instead of starting a new double-tap animation.
- Does not verify continuous floating-point pinch-centroid math (`((offset + pivot) * factor - pivot + pan)`), Coil image decoding, or JXL playback.

## Real bug vs modeling error

- Replay any reported path against `ZoomableAsyncImage` in `ViewerUiTest`.
- If zoom-out spring damping or clamping changes intentionally, update `AnimBounceUndershoot`, `SettledScaleAtLeastOne`, `ZoomPan.view.mjs`, and `sync_commit` together.
