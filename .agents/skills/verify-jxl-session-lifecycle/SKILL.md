---
name: verify-jxl-session-lifecycle
description: Formally verify Simple Image Viewer's JNI native handle ownership and cleanup state machine (JxlSession, HandleState, Cleaner, JxlCoilDecoder.decode, JNI nativeOpen/nativeNextFrame/nativeClose) with TLA+ and TLC. Use when modifying native handle allocation, locking, Cleaner registration, close(), or Coil decoder handoff in JxlNative.kt, JxlCoilDecoder.kt, or jxl/src/lib.rs.
---
# Verify JXL Session Lifecycle

Checks every interleaving of native handle allocation, open-time exceptions, still vs animated Coil decoder ownership handoff, synchronized frame decoding, explicit `close()`, and background `Cleaner` finalization across `JxlNative.kt`, `JxlCoilDecoder.kt`, and `jxl/src/lib.rs`.

## Tool choice

TLA+ with TLC (`tla2tools.jar` `v1.8.0`) was chosen because the critical risks at the JNI boundary are lifetime and concurrency bugs (use-after-free, double-free, and handle leaks on exceptional paths).

## Coverage

- `sync_commit`: `bd8ee768acd3a98febec1c99aecea76922d04663`
- Covered files and symbols:
  - `app/src/main/java/dev/deedles/simpleimageviewer/jxl/JxlNative.kt`: `JxlSession` (lines 62–127), `JxlSession.HandleState` (lines 94–106), `JxlSession.open` (lines 111–125).
  - `app/src/main/java/dev/deedles/simpleimageviewer/jxl/JxlCoilDecoder.kt`: `JxlCoilDecoder.decode` (lines 22–38).
  - `jxl/src/lib.rs`: `Java_dev_deedles_simpleimageviewer_jxl_JxlNative_nativeOpen` (lines 859–896), `nativeNextFrame` (lines 899–933), `nativeClose` (lines 936–946).

Move `sync_commit` forward only after confirming that `model/JxlSessionLifecycle.tla` still describes the code at the new commit (see `/maintain-formal-verification-skill`).

## Invariants

| Invariant | Plain-English promise | Harm if broken |
|---|---|---|
| `NoUseAfterFree` | `nativeNextFrame` never runs on a freed native handle and never races with `nativeClose`. | Use-after-free or mutable aliasing in Rust JNI crashes the process (`SIGSEGV`). |
| `NoDoubleFree` | `nativeClose` is called at most once per allocated handle across repeated `close()` calls and `Cleaner` finalization. | Double-free of `Box<JxlSession>` corrupts the native heap. |
| `NoLeakOnOpenFailure` | If `JxlSession.open` throws after `nativeOpen` succeeds, the native handle is immediately freed instead of leaking permanently. | An error during metadata mapping or direct buffer allocation leaks the native decoder and JXL byte buffer. |
| `StillDecodeFreesHandle` | Decoding a still JXL image always closes its native session before returning the `BitmapImage`. | Still JXL images leak native decoder memory until GC. |
| `FailedDecodeFreesHandle` | Any failure during `JxlCoilDecoder.decode` frees the native handle before propagating the error. | Failed or cancelled JXL decodes leak native memory. |
| Deadlock check (built-in) | Every reachable state can take another step. | Session lock deadlocks between decode and cleanup. |

## Run

```bash
.agents/skills/verify-jxl-session-lifecycle/scripts/check.sh
```

Read every TLC result with the `/statechart` skill so violations appear as shortest plain-English counterexamples and passing runs render a Mermaid statechart using `model/JxlSessionLifecycle.view.mjs`.

## Scope and bounds

- Exhaustive over one native handle allocation, single-frame still vs animated handoff, open/buffer/decode failures, explicit `close()`, and `Cleaner` execution.
- Does not verify JNI array/buffer bounds checking inside `lib.rs`, `catch_unwind` panic catching, or `Bitmap` pixel copying. Those are covered by `JxlDecoderTest` and `cargo test`.

## Real bug vs modeling error

- Replay any counterexample against `JxlSession` / `JxlCoilDecoder` in `JxlDecoderTest`.
- If a leak, double-free, or use-after-free path is reachable in Kotlin/Rust, fix the code and keep the invariant intact.
- If `synchronized(state.lock)` or `Cleanable.clean()` prevents the interleaving, tighten the model action to match and explain why.
