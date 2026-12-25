---
name: verify-viewer-lifecycle
description: Formally verify Simple Image Viewer's Activity and screen lifecycle (MainActivity, Intent.imageUri, optimalOrientationRequest, ImageViewerScreen) with TLA+ and TLC. Use when modifying intent handling, saved instance state, picker launch, brightness, or auto-rotate state in MainActivity.kt.
---
# Verify Viewer Lifecycle

Checks every sequence of `ACTION_VIEW` / `ACTION_SEND` / `ACTION_MAIN` intents, photo-picker selections, image decode callbacks, auto-rotate and brightness toggles, and Activity recreations in `MainActivity` and `ImageViewerScreen`.

## Tool choice

TLA+ with TLC (`tla2tools.jar` `v1.8.0`) was chosen because these bugs are cross-event lifecycle bugs (state outliving a URI switch or getting dropped on Activity recreation).

## Coverage

- `sync_commit`: `da3d9595866aefc790dcec0d44d49bc834610a75`
- Covered files and symbols:
  - `app/src/main/java/dev/deedles/simpleimageviewer/MainActivity.kt`: `MainActivity` (lines 26–54), `Intent.imageUri` (lines 56–60), `optimalOrientationRequest` (lines 63–67), `ImageViewerScreen` (lines 70–123).

Move `sync_commit` forward only after confirming that `model/ViewerLifecycle.tla` still describes the code at the new commit (see `/maintain-formal-verification-skill`).

## Invariants

| Invariant | Plain-English promise | Harm if broken |
|---|---|---|
| `ImgSizeMatchesActiveUri` | Stored `imgSize` is either unknown (`none`) or belongs to the currently active `uri`. | Toggling auto-rotate off and on rotates the new image using the old image's aspect ratio. |
| `NoOrientationLockWithoutImage` | When no image is active (`uri == null`), requested orientation is reset to `unspecified`. | Empty screen and photo picker stay locked sideways. |
| `RecreationPreservesActiveImage` | Recreating `MainActivity` keeps the active image URI (including one picked via `PickVisualMedia`). | Folding, theme change, or process recreation loses the photo the user picked. |
| `LauncherReturnPreservesImage` | Receiving `ACTION_MAIN` via `onNewIntent` does not wipe the currently viewed photo. | Tapping the launcher icon while an image is open wipes the photo and pops open the photo picker. |
| Deadlock check (built-in) | Every reachable state can take another step. | Activity lifecycle stalls. |

## Run

```bash
.agents/skills/verify-viewer-lifecycle/scripts/check.sh
```

Read every TLC result with the `/statechart` skill so violations appear as shortest plain-English counterexamples and passing runs render a Mermaid statechart using `model/ViewerLifecycle.view.mjs`.

## Scope and bounds

- Bounded to 2 abstract image URIs (`imgA` landscape, `imgB` portrait) plus `none`.
- Does not verify `WindowInsetsController` system-bar hiding, `PickVisualMedia` system UI internals, or Android `Bundle` parceling implementation details. Those are covered by `MainActivityTest` and `verify-siv`.

## Real bug vs modeling error

- Replay any counterexample against `MainActivity` / `ImageViewerScreen` in `MainActivityTest`.
- If a change to `onNewIntent` intentionally decides to reset `imageUri` on `ACTION_MAIN`, update `NewIntentMain`, `LauncherReturnPreservesImage`, `ViewerLifecycle.view.mjs`, and `sync_commit` together.
