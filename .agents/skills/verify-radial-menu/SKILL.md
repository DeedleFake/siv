---
name: verify-radial-menu
description: Formally verify Simple Image Viewer's two-finger radial menu gesture and overlay state machine (RadialMenu, awaitTwoPointerLongPress, sliceAt) with TLA+ and TLC. Use when modifying radial menu gesture handling, pointer consumption, cancellation, or menu item updates in ViewerUi.kt or MainActivity.kt.
---
# Verify Radial Menu

Checks every interleaving of two-finger press, slop invalidation, long-press open, slice selection, release consumption, empty-item guard, mid-gesture `items` updates, and system cancellation in `RadialMenu`.

## Tool choice

TLA+ with TLC (`tla2tools.jar` `v1.8.0`) was chosen because the hard bugs here are event-ordering bugs (mid-hold recomposition, `ACTION_CANCEL`, and pointer consumption across passes), not arithmetic bugs.

## Coverage

- `sync_commit`: `bd8ee768acd3a98febec1c99aecea76922d04663`
- Covered files and symbols:
  - `app/src/main/java/dev/deedles/simpleimageviewer/ui/ViewerUi.kt`: `RadialMenuItem` (line 257), `RadialMenu` (lines 260–302), `awaitTwoPointerLongPress` (lines 345–365), `PointerEvent.centroid` (lines 367–368), `sliceAt` (lines 370–377).
  - `app/src/main/java/dev/deedles/simpleimageviewer/MainActivity.kt`: `items` passed into `RadialMenu` (lines 112–121).

Move `sync_commit` forward only after confirming that `model/RadialMenu.tla` still describes the code at the new commit (see `/maintain-formal-verification-skill`).

## Invariants

| Invariant | Plain-English promise | Harm if broken |
|---|---|---|
| `NoStuckOverlayWhenNoFingers` | When no fingers are down and the recognizer is idle, the menu overlay and selection are cleared. | A dimmed menu stays frozen over the photo after cancellation or recomposition. |
| `NoLeakedReleaseEvent` | Lifting a finger to close the menu consumes all pointer changes before exiting the drag loop. | The underlying image viewer sees stray unconsumed release events and can zoom or pan. |
| `NoCommitOnCancel` | Cancelling a gesture (`ACTION_CANCEL`) never invokes a menu item's `onSelect`. | Accidental action (opening the picker, toggling brightness or auto-rotate) on system interruption. |
| `NoOpenAfterSlopInvalidation` | Moving past `touchSlop` before the long-press timeout never opens the menu. | Normal pinch/pan gestures accidentally pop open the radial menu. |
| `NoCommitWhenEmpty` | An empty menu never opens or commits an item. | Dead overlay with no actions. |
| Deadlock check (built-in) | Every reachable state can take another step. | Gesture recognizer wedges permanently until the activity restarts. |

## Run

```bash
.agents/skills/verify-radial-menu/scripts/check.sh
```

Read every TLC result with the `/statechart` skill so invariant failures appear as shortest plain-English counterexamples and passing runs render a Mermaid statechart using `model/RadialMenu.view.mjs`.

## Scope and bounds

- Bounded to 0–2 tracked fingers, a single abstract slice (`none` vs `slice`), and boolean `itemsEmpty`.
- Does not model exact pixel/angle geometry (`sliceAt` trigonometry), haptic feedback timing, fade animation (`animateFloatAsState`), or Canvas text layout (`drawRadialMenu`). Those are covered by `ViewerUiTest` and the `verify-siv` emulator skill.

## Real bug vs modeling error

- Replay any reported path against `RadialMenu` in Robolectric (`ViewerUiTest`) or on the emulator (`verify-siv`).
- If the path fails in the real code, it is a real bug: keep the invariant intact and report or fix the code.
- If the code prevents the step, tighten the model action to match the code and explain why.
- When changing intended behavior (for example, allowing 3-finger menu gestures), update `RadialMenu.tla`, `RadialMenu.cfg`, `RadialMenu.view.mjs`, and `sync_commit` together.
