---
name: verify-jxl-animated-drawable
description: Formally verify Simple Image Viewer's animated JXL producer-consumer and visibility state machine (JxlAnimatedDrawable) with TLA+ and TLC. Use when modifying start/stop, setVisible, close, producer thread lifecycle, prefetch queue, pendingFrame carry-over, or waitingForFrame wakeup in JxlAnimatedDrawable.kt.
---
# Verify JXL Animated Drawable

Checks every concurrent interleaving of main-thread `start()`, `stop()`, `setVisible()`, `close()`, `onTick()`, and background producer thread decode/enqueue/error/cancellation steps in `JxlAnimatedDrawable`.

## Tool choice

TLA+ with TLC (`tla2tools.jar` `v1.8.0`) was chosen because the hardest bugs here are multi-thread race conditions between the main-thread ticker, `stop()`/`start()` generation switches, `pendingFrame` handoff, `waitingForFrame` lost wakeups, and `close()`.

## Coverage

- `sync_commit`: `a7af7bd47def811b6493fcb511426996f5691247`
- Covered files and symbols:
  - `app/src/main/java/dev/deedles/simpleimageviewer/jxl/JxlAnimatedDrawable.kt`: `JxlAnimatedDrawable` (`start`, `stop`, `setVisible`, `close`, `stopInternal`, `startProducer`, `wakeTickerIfWaiting`, `onTick`).

Move `sync_commit` forward only after confirming that `model/JxlAnimatedDrawable.tla` still describes the code at the new commit (see `/maintain-formal-verification-skill`).

## Invariants

| Invariant | Plain-English promise | Harm if broken |
|---|---|---|
| `FramesDisplayedInOrder` | Every frame popped by `onTick()` matches the exact sequential decode order without reordering or silent drops. | Pausing/resuming animation skips frames or flashes frames backwards. |
| `NoStuckRunningWhenFinished` | While `running` is true with an empty queue after the producer finishes or errors, a ticker callback is still pending to stop playback cleanly. | A decode error leaves `isRunning()` stuck `true` forever with a frozen frame. |
| `ClosedNeverRunning` | Once `close()` has been called, `running` and `shouldRunWhenVisible` stay `false` even if `start()` or `setVisible()` is called. | Late view callbacks restart ticker work against a closed drawable. |
| `NoDecodeAfterClose` | No producer thread calls `session.decodeNextFrame()` after `close()`. | Decoding races with native session teardown. |
| Deadlock check (built-in) | Every reachable state can take another step. | Playback wedges permanently. |

## Run

```bash
.agents/skills/verify-jxl-animated-drawable/scripts/check.sh
```

Read every TLC result with the `/statechart` skill so violations appear as shortest plain-English counterexamples and passing runs render a Mermaid statechart using `model/JxlAnimatedDrawable.view.mjs`.

## Scope and bounds

- Bounded to `MaxGen = 3` generation transitions, `MaxSeq = 3` decoded frames, queue capacity `1`, and up to `2` producer threads.
- Does not verify frame duration normalization (`normalizeDuration`), `SystemClock.uptimeMillis()` deadline drift clamping, Canvas rendering, or finite `numLoops` arithmetic beyond producer termination. Those are covered by `JxlDecoderTest`.

## Real bug vs modeling error

- Replay any counterexample against `JxlAnimatedDrawable` in `JxlDecoderTest` (or a controlled unit test with a stubbed/real `JxlSession`).
- If the race can happen on the JVM, fix `JxlAnimatedDrawable.kt` and keep the invariant intact.
- If locking in `JxlAnimatedDrawable.kt` prevents the interleaving, tighten the model action to match and explain why.
