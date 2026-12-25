---
name: verify-double-tap
description: Formally verify Simple Image Viewer's double-tap gesture recognizer (detectDoubleTap, awaitSinglePointerUp) with TLA+ and TLC. Use when changing tap timing, slop distance, long-press cancellation, or multi-touch handling in ViewerUi.kt.
---
# Verify Double-Tap Recognizer

Checks every sequence of single taps, second-finger touches, far/late taps, long-press holds, window expirations, and URI resets in `detectDoubleTap`.

## Tool choice

TLA+ with TLC (`tla2tools.jar` `v1.8.0`) was chosen because `detectDoubleTap` is a sequential state machine driven by interleaved pointer-down, pointer-up, multi-touch, and timeout events.

## Coverage

- `sync_commit`: `507754e760ee139e18edb48222dd1d156dd83a75`
- Covered files and symbols:
  - `app/src/main/java/dev/deedles/simpleimageviewer/ui/ViewerUi.kt`: `detectDoubleTap` (lines 164–181), `awaitSinglePointerUp` (lines 183–193).

Move `sync_commit` forward only after confirming that `model/DoubleTap.tla` still describes the code at the new commit (see `/maintain-formal-verification-skill`).

## Invariants

| Invariant | Plain-English promise | Harm if broken |
|---|---|---|
| `NoDoubleTapOnFarSecondTap` | A second tap outside `doubleTapSlop` or outside the timeout window re-arms as a new first tap instead of zooming. | Tapping two distant spots accidentally zooms the photo. |
| `NoDoubleTapOnHeldPress` | A second press held past `longPressTimeoutMillis` is cancelled and does not fire on release. | Holding a finger and lifting unexpectedly zooms the photo. |
| `NoDoubleTapOnTripleTap` | After a double-tap fires, the next single tap starts fresh rather than immediately firing again. | Triple-tapping fires two zooms back-to-back. |
| `NoDoubleTapOnMultiTouch` | Any gesture where a second finger touches down neither fires a double-tap nor arms the next single tap. | Pinching or opening the radial menu accidentally zooms the photo. |
| Deadlock check (built-in) | Every reachable state can take another step. | Tap detection stops working until the image changes. |

## Run

```bash
.agents/skills/verify-double-tap/scripts/check.sh
```

Read every TLC result with the `/statechart` skill so violations appear as shortest plain-English counterexamples and passing runs render a Mermaid statechart using `model/DoubleTap.view.mjs`.

## Scope and bounds

- Bounded to 0–2 fingers and abstract time/distance buckets (`near/in_window` vs `far/bad_time`).
- Does not verify numeric pixel distance arithmetic (`scaledDoubleTapSlop`), `doubleTapMinTimeMillis` / `doubleTapTimeoutMillis` constants, or `isOutOfBounds` geometry. Those are covered by `ViewerUiTest`.

## Real bug vs modeling error

- Replay any counterexample against `ZoomableAsyncImage` in `ViewerUiTest`.
- If it zooms when it should not, fix the recognizer and keep the invariant intact.
- If Compose's `awaitEachGesture` prevents the transition, tighten the model action to match and explain why.
