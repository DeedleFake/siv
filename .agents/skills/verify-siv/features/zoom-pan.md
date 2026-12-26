# Zoom and pan

An open image zooms from 1x to 8x with pinch or double-tap (3x when `scale <= 1.15f`, back to 1x when `scale > 1.15f`), and pans while zoomed. `Offset.clamp` clamps translation to the `ContentScale.Fit` rendered image bounds (`±max(0, (fit * scale - viewport) / 2)`), keeping an axis centered while smaller than the viewport and stopping at the image edge rather than exposing black letterbox/pillarbox bars (falling back to viewport bounds when intrinsic size is unknown).

## Sub-features

- `zoom-double-tap` uses the custom `detectDoubleTap` + `awaitSinglePointerUp` recognizer: two taps within `scaledDoubleTapSlop` and `doubleTapMinTimeMillis..doubleTapTimeoutMillis` (without holding either tap past `longPressTimeoutMillis`) spring-animate to 3x centered on the tap point, or back to 1x (`Offset.Zero`) when `scale > 1.15f`.
- `zoom-pinch` scales between 1x and 8x around the pinch centroid via `detectTransformGestures` (cancelling any running double-tap animation).
- `pan-clamp` pans with one or two fingers while zoomed and clamps offset to the fitted image bounds (returning `Offset.Zero` at 1x); `.onSizeChanged` and image decode both re-clamp offset while preserving `scale`.

## How to get to it (user POV)

- Double-tap the image to zoom to 3x or back to 1x (a held second tap cancels zoom).
- Pinch with two fingers (moving past `touchSlop` before `longPressTimeoutMillis` avoids opening the radial menu).
- Drag with one finger (or two) while zoomed.

## Driving it with scripts/drive.sh

Preconditions: baseline from the index, portrait fixture open (`drive.sh view portrait`, `drive.sh wait-image portrait`). Baseline probes: `(135,300)` red, `(405,300)` green, `(135,900)` blue, `(405,900)` yellow, `(135,50)` black letterbox.

- **Double-tap (proven).** Run `drive.sh gesture dtap 150 320`. Zooming 3x around `(150,320)` in the red quadrant shifts the quadrant boundaries past `(405,300)` and `(135,900)` and pushes the top letterbox off-screen, so `(135,300)`, `(405,300)`, `(135,900)`, `(405,900)`, and `(135,50)` all read red (`255 0 0`). Run `drive.sh gesture dtap 270 600` to zoom back out to 1x and restore red/green/blue/yellow/black.
- **Drag / pan while zoomed (proven).** While zoomed in at 3x from the double-tap above, run `drive.sh gesture drag 480 1050 60 150`. Panning up-left brings the green and yellow quadrants into view (`(135,300)`, `(405,300)`, `(135,900)`, `(405,900)` read yellow `255 255 0` and `(135,50)` reads green `0 255 0`).
- **Off-center pinch (proven).** From 1x, run `drive.sh gesture pinch 190 380 80 340`. Pinching off-center inside the red quadrant moves the quadrant boundaries and letterbox off-screen so all five probes `(135,300)`, `(405,300)`, `(135,900)`, `(405,900)`, `(135,50)` read red (`255 0 0`). (Pinching centered at `(270,600)` scales symmetrically around the quadrant intersection, so quadrant boundaries stay fixed and only the top/bottom black letterbox bars disappear.) Run `drive.sh gesture pinch 270 600 400 60` (or `dtap 270 600`) to return to 1x.
- **Proof.** Screenshot before and after each gesture with `drive.sh px` on the five probes. Zoom and pan have no system `dumpsys` side effect.

## Gotchas

- Zoom and pan reset when `uri` changes (`LaunchedEffect(uri)`). Re-delivering the exact same URI or a URI-less `ACTION_MAIN` intent preserves the current zoom and pan.
- When `Modifier.rotateToFit` rotates the image ±90°, zoom/pan coordinates and clamp bounds operate in that rotated child coordinate space.
- `launch.sh` sets `animator_duration_scale 0`, so the double-tap spring animation snaps immediately instead of animating over several frames.
- `drive.sh gesture` streams raw `input_event` frames from the host through `tee /dev/input/event2` with host-side sleeps so guest shell fork latency cannot blow past `doubleTapTimeoutMillis` (300 ms) or `longPressTimeoutMillis` (400 ms).
