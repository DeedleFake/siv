# Radial menu

Holding two fingers still for `longPressTimeoutMillis` (default 400 ms) opens a three-slice menu centered between them. Sliding the pair toward a slice and lifting either finger runs that slice and closes the menu (any remaining finger is drained until lifted). The menu works with or without an image.

## Sub-features

- `menu-open` draws the dimmed circle and the labels `Open Image`, `Brightness: AUTO` or `Brightness: MAX`, and `Auto-Rotate: ON` or `Auto-Rotate: OFF`.
- `menu-brightness` toggles the window brightness between the system value (`-1f`) and full (`1f`).
- `menu-rotate` toggles automatic rotation to the image's aspect ratio: both the system orientation request (`requestedOrientation`) and the in-app `Modifier.rotateToFit` quarter-turn fallback.
- `menu-open-image` opens the system photo picker.
- `menu-cancel` lifts a finger while the touch midpoint is inside the center circle (`30.dp`, 45 px at 240 dpi) and does nothing.

## How to get to it (user POV)

- Hold two fingers down on the image or the empty state, slide, release.

## Driving it with scripts/drive.sh

Preconditions: baseline from the index, portrait fixture open (`drive.sh view portrait`, `drive.sh wait-image portrait`).

Slice directions from the touch midpoint, in display pixels (down is positive y): `Open Image` straight up `(0, -100)`, `Brightness` down-right `(+100, +58)`, `Auto-Rotate` down-left `(-100, +58)`.

- **Toggle brightness (proven).** Run `scripts/prove-brightness.sh`. It runs `drive.sh gesture hold2 270 600 100 58 1500 30000`, takes a screenshot while the menu is held, then reads `drive.sh brightness`. Expect the held screenshot's yellow-quadrant probe `(330,700)` inside the highlighted Brightness slice to read `122 122 51` (`89 89 0` unhighlighted), the same probe back to `255 255 0` after release, and `Display Brightness=1.0` where it was about `0.4` before. Running `drive.sh gesture hold2 270 600 100 58 1500 500` a second time toggles back to `Brightness: AUTO` (restoring the baseline brightness without stopping the app), and `drive.sh stop` also restores it.
- **Toggle auto-rotate (proven).** Run `drive.sh gesture hold2 270 600 -100 58 1500 1000` to switch to `Auto-Rotate: OFF`, then run `drive.sh view-live landscape` (do not use `drive.sh view`, which force-stops and resets the toggle). Expect `drive.sh state` to stay at `mCurrentRotation=ROTATION_0` (`540x1200`), with the landscape fixture unrotated and letterboxed vertically: `(270,200)` black (`0 0 0`), `(135,520)` red, `(405,520)` green, `(135,680)` blue, `(405,680)` yellow (confirming neither OS rotation nor `rotateToFit` rotated it). Running `drive.sh gesture hold2 270 600 -100 58 1500 1000` again switches back to `Auto-Rotate: ON` and rotates to `ROTATION_90` (`1200x540`, quadrants at `(300,135)`..`(900,405)`).
- **Open Image (proven).** From portrait `ROTATION_0`, run `drive.sh gesture hold2 270 600 0 -100 1500 1000`. Expect `PhotoPickerActivity` on top in `drive.sh state`. Dismiss it with `adb -s "$SIV_SERIAL" shell input keyevent 4` before subsequent tests.
- **Cancel (proven).** Run `drive.sh gesture hold2 270 600 0 0 1500 25000 &`, capture a screenshot while held (expect `(330,700)` unhighlighted dim `89 89 0`), wait for release, and confirm `drive.sh state` (top activity, rotation, and brightness) is unchanged.
- **Proof.** Screenshots before, during, and after, the `.px` files, and the `drive.sh state` / `brightness` lines in `steps.log`.

## Gotchas

- Labels are drawn on a Canvas. There is no accessibility node, so read the screenshot or probe pixels.
- Toggled state uses `rememberSaveable` (survives configuration changes and `onNewIntent` via `drive.sh view-live`); finishing or `drive.sh stop` resets it.
- Touch injection needs root adbd and portrait rotation 0. `drive.sh gesture` takes display pixels in `540x1200` (which `touch.py` scales to `0..32767` evdev units).
- The kernel drops repeated identical touch coordinates. `touch.py` offsets repeats by one pixel where it matters.
- The long-press timeout counts guest time. Without KVM keep `hold_ms` at `1500` or above.
