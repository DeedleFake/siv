# Open an image

Opening shows one image fullscreen on black with the system bars hidden. The app opens an image from another app's `ACTION_VIEW` or `ACTION_SEND` intent, or from the system photo picker (auto-launched when the app has no image, or triggered from the empty state or the radial menu's `Open Image` slice).

## Sub-features

- `open-view` shows the image from an `ACTION_VIEW` intent.
- `open-orientation` rotates the screen (`SCREEN_ORIENTATION_SENSOR_LANDSCAPE` for landscape, `SCREEN_ORIENTATION_SENSOR_PORTRAIT` for portrait or square) when Auto-Rotate is ON, and falls back to in-app quarter-turn rotation (`Modifier.rotateToFit`, ±90°; never turns square images) when the system ignores orientation requests and keeps the window in the opposite orientation.
- `open-empty` resets orientation to unspecified, auto-launches the system photo picker when launched with no image, and after dismissing the picker shows the empty-state prompt on a full-screen clickable surface that re-opens the picker on tap.
- `open-send` shows the image from an `ACTION_SEND` intent with `EXTRA_STREAM`.
- `open-new-intent` replaces the active image (and resets zoom/pan) when a new `VIEW` or `SEND` intent arrives at the `singleTask` activity, while preserving the active image when a URI-less intent such as `ACTION_MAIN` arrives.
- `open-error` shows `"Unable to load image"` on a full-screen clickable surface that opens the photo picker on tap (and unlocks orientation if it was locked for a previous image) when a URI fails to load.

## How to get to it (user POV)

- Choose the app from another app's "Open with" list.
- Share an image to the app.
- Launch the app from the launcher with no image. The picker opens on its own; dismissing it shows the empty state, and tapping anywhere on screen opens the picker again.
- Use `Open Image` in the two-finger radial menu while viewing an image or on the empty state.

## Driving it with scripts/drive.sh

Preconditions: baseline from the index.

- **View portrait (proven).** Run `drive.sh view portrait` then `drive.sh wait-image portrait`. `drive.sh state` reports `MainActivity` on top and `mCurrentRotation=ROTATION_0`; quadrant probes `(135,300)`, `(405,300)`, `(135,900)`, `(405,900)` read red, green, blue, yellow, and letterbox probes `(270,50)` and `(270,1150)` read black (`0 0 0`, confirming system bars are hidden).
- **View landscape (proven).** Run `drive.sh view landscape` then `drive.sh wait-image landscape`. `drive.sh state` reports `mCurrentRotation=ROTATION_90` (or `ROTATION_270` under `SENSOR_LANDSCAPE`); on the `1200x540` screenshot, `(300,135)`, `(900,135)`, `(300,405)`, `(900,405)` read red, green, blue, yellow and pillarbox probes `(50,270)` and `(1150,270)` read black (`0 0 0`).
- **Rotate-to-fit fallback (proven).** Simulate a large screen (`sw720dp`) where Android 16 ignores `requestedOrientation` without compatibility-letterboxing the activity: run `adb -s "$SIV_SERIAL" shell wm density 120` and `wm set-ignore-orientation-request true`, then `drive.sh view landscape` and `PROBE_RED=135,900 drive.sh wait-image landscape`. Expect `mCurrentRotation=ROTATION_0` (`540x1200`) with the landscape fixture turned `-90°` CCW in-app: `(135,300)` green, `(405,300)` yellow, `(135,900)` red, `(405,900)` blue, and `(270,50)`/`(270,1150)` black. Always restore `wm set-ignore-orientation-request false` and `wm density reset` afterwards.
- **Send image & `onNewIntent` (proven).** While `MainActivity` is running, run `drive.sh send portrait` then `drive.sh wait-image portrait`. Expect the image to switch to portrait (`ROTATION_0`, red/green/blue/yellow probes). Delivering `ACTION_MAIN` to the running instance (`am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n dev.deedles.simpleimageviewer/.MainActivity`) leaves `MainActivity` on top with the portrait image intact.
- **Empty state (proven).** Run `drive.sh open-empty` and poll `drive.sh state` until `PhotoPickerActivity` is on top. Send Back (`adb -s "$SIV_SERIAL" shell input keyevent 4`); `MainActivity` returns on top at `ROTATION_0`, and `uiautomator dump` contains `"No image selected"`. Tap anywhere on screen (`input tap 270 600`); `PhotoPickerActivity` opens on top again. Dismiss the picker with Back before subsequent recipes.
- **Proof.** `drive.sh shot` after each step, `drive.sh px` on the probes, and `drive.sh state` for activity/rotation.

## Gotchas

- `MainActivity` uses `launchMode="singleTask"`. `drive.sh view` force-stops first for a clean process; use `drive.sh view-live` or `drive.sh send` to test `onNewIntent` delivery.
- `drive.sh stop` (`am force-stop dev.deedles.simpleimageviewer`) does not dismiss `PhotoPickerActivity` because the picker runs in `com.android.providers.media.module`. Send `input keyevent 4` (Back) to close the picker first.
- At phone density (`sw360dp`), `wm set-ignore-orientation-request true` puts a landscape-requesting activity into a compatibility-letterboxed landscape window (`w > h`), so `shouldRotateToFit` stays `false`; `wm density 120` (`sw720dp`) is needed to exercise the unletterboxed portrait-window fallback.
- The first image load after install is slow. `wait-image` polls up to 180 seconds.
- An ANR dialog dims the image to about 40 percent. A probe of 102 0 0 instead of 255 0 0 means a dialog is up. Run `drive.sh dismiss-anr`.
- `file://` needs `READ_MEDIA_IMAGES` and MediaStore indexing (`content call --uri content://media --method scan_file`). `launch.sh` handles both. Real galleries send `content://` URIs, which this recipe does not cover.
