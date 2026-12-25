---
name: verify-rotate-to-fit
description: Formally verify Simple Image Viewer's display rotation tracking and quarter-turn orientation-fitting logic (rememberDisplayRotation, rotateToFitTurn, shouldRotateToFit, naturalOrientation, Modifier.rotateToFit) with TLA+ and TLC. Use when modifying rotation tracking, turn direction math, or auto-rotate layout in ViewerUi.kt.
---
# Verify Rotate-to-Fit

Checks every combination of natural display orientation (`portrait`, `landscape`), display rotation (`0`, `90`, `180`, `270`), view attach timing, unrelated display changes, image aspect (`none`, `portrait`, `landscape`, `square`), and auto-rotate toggle.

## Tool choice

TLA+ with TLC (`tla2tools.jar` `v1.8.0`) was chosen because the bugs span both lifecycle ordering (reading `view.display?.rotation` while detached vs after attach) and exhaustive case checking across all `(natural, rotation, image)` triples against the independent physical-top specification.

## Coverage

- `sync_commit`: `507754e760ee139e18edb48222dd1d156dd83a75`
- Covered files and symbols:
  - `app/src/main/java/dev/deedles/simpleimageviewer/ui/ViewerUi.kt`: `Orientation` (lines 36–44), `DisplayRotation` (lines 46–49), `Turn` (line 51), `shouldRotateToFit` (lines 53–54), `naturalOrientation` (lines 56–57), `rotateToFitTurn` (lines 60–65), `rememberDisplayRotation` (lines 68–92), `Modifier.rotateToFit` (lines 94–105).

Move `sync_commit` forward only after confirming that `model/RotateToFit.tla` still describes the code at the new commit (see `/maintain-formal-verification-skill`).

## Invariants

| Invariant | Plain-English promise | Harm if broken |
|---|---|---|
| `TrackedRotationMatchesDisplayWhenAttached` | Once the view is attached, tracked rotation always matches the display's actual rotation. | Rotating the tablet 180 degrees or attaching already rotated leaves the photo turned upside down. |
| `MismatchFilledWhenEnabled` | With auto-rotate on, a non-square image whose orientation disagrees with the window is rotated a quarter turn. | Large-screen devices letterbox photos instead of filling the screen. |
| `NoUnnecessaryTurn` | When disabled, unknown, square, or already matching the window, no turn is applied. | Square or matching photos get needlessly rotated sideways. |
| `TurnMatchesPhysicalTop` | The chosen turn (`cw` vs `ccw`) matches the independent physical-top + tie-break specification for every `(natural, rotation)`. | Photo appears upside down relative to the physical device buttons/top edge. |
| Deadlock check (built-in) | Every reachable state can take another step. | Rotation stops reacting to changes. |

## Run

```bash
.agents/skills/verify-rotate-to-fit/scripts/check.sh
```

Read every TLC result with the `/statechart` skill so violations appear as shortest plain-English counterexamples and passing runs render a Mermaid statechart using `model/RotateToFit.view.mjs`.

## Scope and bounds

- Exhaustive over all 2 natural orientations, 4 rotations, 4 image categories, 2 attach states, and 2 auto-rotate states.
- Does not verify `Constraints.fixed(h, w)` pixel placement offsets or GPU `rotationZ` rendering, and does not verify on real naturally-landscape hardware (Pixel Tablet checked naturally portrait). Those layout checks live in `ViewerUiTest`.

## Real bug vs modeling error

- Replay any counterexample against `rotateToFitTurn` or `rememberDisplayRotation` in `ViewerUiTest`.
- If the physical-top rule itself changes intentionally, update `ExpectedTurn`, `ChosenTurn`, `RotateToFit.view.mjs`, and `sync_commit` together.
