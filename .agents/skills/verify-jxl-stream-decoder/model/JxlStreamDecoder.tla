---- MODULE JxlStreamDecoder ----
EXTENDS Naturals

VARIABLES
  streamKind,
  pipeline,
  alphaMode,
  decPhase,
  frameIdx,
  atEnd,
  opState,
  rewindsInCall,
  usedMidFrameDecoder

vars == <<
  streamKind, pipeline, alphaMode, decPhase, frameIdx,
  atEnd, opState, rewindsInCall, usedMidFrameDecoder
>>

StreamKinds == {"still", "animated", "truncated_flushable", "truncated_err", "zero_frame"}
Pipelines == {"direct", "cms_opaque", "cms_alpha"}

\* Models JxlSession::open() in jxl/src/lib.rs (lines 326-452):
\* Reads BasicInfo with AlphaMode::Premultiplied, selects Direct or Cms pipeline,
\* and re-opens with AlphaMode::Unpremultiplied when pipeline is Cms with alpha.
Init ==
  /\ streamKind \in StreamKinds
  /\ pipeline \in Pipelines
  /\ alphaMode = IF pipeline = "cms_alpha" THEN "unpremultiplied" ELSE "premultiplied"
  /\ decPhase = "ready"
  /\ frameIdx = 0
  /\ atEnd = FALSE
  /\ opState = "idle"
  /\ rewindsInCall = 0
  /\ usedMidFrameDecoder = FALSE

\* Models entry into JxlSession::decode_next_frame() (lines 501-503):
\* If self.at_end is true, calls reset_to_start() first.
BeginDecodeFrame ==
  /\ opState = "idle"
  /\ opState' = "seeking_header"
  /\ IF atEnd
     THEN /\ decPhase' = "ready"
          /\ frameIdx' = 0
          /\ atEnd' = FALSE
          /\ rewindsInCall' = 1
     ELSE /\ rewindsInCall' = 0
          /\ UNCHANGED <<decPhase, frameIdx, atEnd>>
  /\ UNCHANGED <<streamKind, pipeline, alphaMode, usedMidFrameDecoder>>

\* Models the frame-header loop in decode_next_frame() (lines 507-526) at bd8ee76.
\* Note: at bd8ee76, Event::Complete rewinds unconditionally without a once-per-call guard.
SeekHeaderStep ==
  /\ opState = "seeking_header"
  /\ IF decPhase = "err_mid_frame"
     THEN \* Calling decoder.process(..., None, ...) while stuck mid-frame after an earlier error!
          /\ usedMidFrameDecoder' = TRUE
          /\ opState' = "idle"
          /\ UNCHANGED <<decPhase, frameIdx, atEnd, rewindsInCall>>
     ELSE IF streamKind = "zero_frame"
          THEN \* Event::Complete without any FrameHeader -> reset_to_start() loops!
               /\ rewindsInCall < 2
               /\ decPhase' = "ready"
               /\ frameIdx' = 0
               /\ atEnd' = FALSE
               /\ rewindsInCall' = rewindsInCall + 1
               /\ UNCHANGED <<opState, usedMidFrameDecoder>>
          ELSE IF decPhase = "eof"
               THEN /\ rewindsInCall < 2
                    /\ decPhase' = "ready"
                    /\ frameIdx' = 0
                    /\ atEnd' = FALSE
                    /\ rewindsInCall' = rewindsInCall + 1
                    /\ UNCHANGED <<opState, usedMidFrameDecoder>>
               ELSE \* Event::FrameHeader reached
                    /\ decPhase' = "await_pixels"
                    /\ opState' = "decoding_pixels"
                    /\ UNCHANGED <<frameIdx, atEnd, rewindsInCall, usedMidFrameDecoder>>
  /\ UNCHANGED <<streamKind, pipeline, alphaMode>>

\* Models decode_frame_into() / decode_cms_f32_frame() + at_end update (lines 540-679) at bd8ee76.
DecodePixelsStep ==
  /\ opState = "decoding_pixels"
  /\ decPhase = "await_pixels"
  /\ opState' = "idle"
  /\ rewindsInCall' = 0
  /\ IF streamKind = "still"
     THEN /\ decPhase' = "eof"
          /\ frameIdx' = 1
          /\ atEnd' = TRUE
     ELSE IF streamKind = "animated"
          THEN IF frameIdx = 0
               THEN /\ decPhase' = "ready"
                    /\ frameIdx' = 1
                    /\ atEnd' = FALSE
               ELSE /\ decPhase' = "eof"
                    /\ frameIdx' = 2
                    /\ atEnd' = TRUE
          ELSE IF streamKind = "truncated_flushable"
               THEN \* NeedMoreInput -> flush_pixels returns true -> Ok(false) -> at_end = true
                    /\ decPhase' = "eof"
                    /\ frameIdx' = 1
                    /\ atEnd' = TRUE
               ELSE \* truncated_err: NeedMoreInput -> flush_pixels returns false -> Err(...)
                    \* At bd8ee76: returns Err leaving self.at_end = FALSE and decoder mid-frame!
                    /\ decPhase' = "err_mid_frame"
                    /\ UNCHANGED <<frameIdx, atEnd>>
  /\ UNCHANGED <<streamKind, pipeline, alphaMode, usedMidFrameDecoder>>

Done ==
  /\ opState = "seeking_header" /\ rewindsInCall = 2
  /\ UNCHANGED vars

Next ==
  \/ BeginDecodeFrame
  \/ SeekHeaderStep
  \/ DecodePixelsStep
  \/ Done

Spec == Init /\ [][Next]_vars

TypeOK ==
  /\ streamKind \in StreamKinds
  /\ pipeline \in Pipelines
  /\ alphaMode \in {"premultiplied", "unpremultiplied"}
  /\ decPhase \in {"ready", "await_pixels", "eof", "err_mid_frame"}
  /\ frameIdx \in 0..2
  /\ atEnd \in BOOLEAN
  /\ opState \in {"idle", "seeking_header", "decoding_pixels"}
  /\ rewindsInCall \in 0..2
  /\ usedMidFrameDecoder \in BOOLEAN

BoundedRewindPerCall == rewindsInCall <= 1
NoProcessOnBrokenMidFrame == ~usedMidFrameDecoder
CmsAlphaUsesUnpremultiplied == (pipeline = "cms_alpha") => (alphaMode = "unpremultiplied")
====
