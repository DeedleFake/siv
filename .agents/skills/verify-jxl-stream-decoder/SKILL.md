---
name: verify-jxl-stream-decoder
description: Formally verify Simple Image Viewer's Rust JXL streaming decoder state machine (JxlSession::open, reset_to_start, decode_next_frame, decode_frame_into, decode_cms_f32_frame) with TLA+ and TLC. Use when changing decoder event handling, looping rewinds, truncated progressive flushing, error recovery, or AlphaMode reopening in jxl/src/lib.rs.
---
# Verify JXL Stream Decoder

Checks every sequence of `open`, `decode_next_frame`, codestream rewind, truncated progressive flush, decode error recovery, and CMS alpha-mode setup in `jxl/src/lib.rs`.

## Tool choice

TLA+ with TLC (`tla2tools.jar` `v1.8.0`) was chosen because `JxlSession` is an event-driven streaming state machine wrapping `jxl-rs`'s `JxlDecoder` across frame boundaries, loop rewinds, and error exits.

## Coverage

- `sync_commit`: `bd8ee768acd3a98febec1c99aecea76922d04663`
- Covered files and symbols:
  - `jxl/src/lib.rs`: `read_basic_info` (lines 114–137), `JxlSession::open` (lines 326–452), `JxlSession::reset_to_start` (lines 462–488), `JxlSession::decode_next_frame` (lines 490–591), `JxlSession::decode_frame_into` (lines 593–621), `JxlSession::decode_cms_f32_frame` (lines 623–679).

Move `sync_commit` forward only after confirming that `model/JxlStreamDecoder.tla` still describes the code at the new commit (see `/maintain-formal-verification-skill`).

## Invariants

| Invariant | Plain-English promise | Harm if broken |
|---|---|---|
| `BoundedRewindPerCall` | A single `decode_next_frame` call rewinds the codestream at most once, returning an error instead of looping forever on a zero-frame stream. | A malformed zero-frame JXL hangs the background decoder thread indefinitely. |
| `NoProcessOnBrokenMidFrame` | After a mid-frame decode error, any subsequent `decode_next_frame` call resets the decoder before scanning for a frame header. | Retrying after an error feeds a mid-frame `jxl-rs` decoder without output buffers. |
| `CmsAlphaUsesUnpremultiplied` | Images converted through `moxcms` with alpha are opened with `AlphaMode::Unpremultiplied` so ICC transfer curves run before premultiplication. | Semi-transparent pixels suffer dark color fringing. |
| Deadlock check (built-in) | Every reachable state can take another step. | Decoder session stalls permanently. |

## Run

```bash
.agents/skills/verify-jxl-stream-decoder/scripts/check.sh
```

Read every TLC result with the `/statechart` skill so violations appear as shortest plain-English counterexamples and passing runs render a Mermaid statechart using `model/JxlStreamDecoder.view.mjs`.

## Scope and bounds

- Exhaustive over 5 abstract stream shapes (`still`, `animated` with 2 frames, `truncated_flushable`, `truncated_err`, `zero_frame`) and 3 color pipelines (`direct`, `cms_opaque`, `cms_alpha`).
- Does not verify pixel math, `moxcms` ICC conversion accuracy, dimension overflow arithmetic, or SIMD/buffer alignment. Those are covered by `cargo test --manifest-path jxl/Cargo.toml`.

## Real bug vs modeling error

- Replay any counterexample as a unit test in `jxl/src/lib.rs` (`cargo test --manifest-path jxl/Cargo.toml`).
- If `JxlSession` exhibits the bug, fix `jxl/src/lib.rs` and keep the invariant intact.
- If `jxl-rs` prevents a modeled event sequence, tighten the model action and explain why.
