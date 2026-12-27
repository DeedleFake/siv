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

\* Models JxlSession::open() in jxl/src/lib.rs (lines 326-452).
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

\* Models entry into JxlSession::decode_next_frame() (lines 491-506):
\* Resets if self.at_end, records rewound flag, and marks self.at_end = true across decode until Ok(true).
BeginDecodeFrame ==
  /\ opState = "idle"
  /\ opState' = "seeking_header"
  /\ atEnd' = TRUE
  /\ IF atEnd
     THEN /\ decPhase' = "ready"
          /\ frameIdx' = 0
          /\ rewindsInCall' = 1
     ELSE /\ rewindsInCall' = 0
          /\ UNCHANGED <<decPhase, frameIdx>>
  /\ UNCHANGED <<streamKind, pipeline, alphaMode, usedMidFrameDecoder>>

\* Models the frame-header loop in decode_next_frame() (lines 508-534):
\* Event::Complete rewinds at most once per call (if rewound, returns Err).
SeekHeaderStep ==
  /\ opState = "seeking_header"
  /\ IF decPhase = "err_mid_frame"
     THEN /\ usedMidFrameDecoder' = TRUE
          /\ opState' = "idle"
          /\ UNCHANGED <<decPhase, frameIdx, atEnd, rewindsInCall>>
     ELSE IF streamKind = "zero_frame"
          THEN IF rewindsInCall >= 1
               THEN \* Already rewound once -> returns Err("JXL stream contains no decodable frames")
                    /\ opState' = "idle"
                    /\ atEnd' = TRUE
                    /\ rewindsInCall' = 0
                    /\ UNCHANGED <<decPhase, frameIdx, usedMidFrameDecoder>>
               ELSE /\ decPhase' = "ready"
                    /\ frameIdx' = 0
                    /\ atEnd' = TRUE
                    /\ rewindsInCall' = rewindsInCall + 1
                    /\ UNCHANGED <<opState, usedMidFrameDecoder>>
          ELSE IF decPhase = "eof"
               THEN IF rewindsInCall >= 1
                    THEN /\ opState' = "idle"
                         /\ atEnd' = TRUE
                         /\ rewindsInCall' = 0
                         /\ UNCHANGED <<decPhase, frameIdx, usedMidFrameDecoder>>
                    ELSE /\ decPhase' = "ready"
                         /\ frameIdx' = 0
                         /\ atEnd' = TRUE
                         /\ rewindsInCall' = rewindsInCall + 1
                         /\ UNCHANGED <<opState, usedMidFrameDecoder>>
               ELSE \* Event::FrameHeader reached
                    /\ decPhase' = "await_pixels"
                    /\ opState' = "decoding_pixels"
                    /\ UNCHANGED <<frameIdx, atEnd, rewindsInCall, usedMidFrameDecoder>>
  /\ UNCHANGED <<streamKind, pipeline, alphaMode>>

\* Models decode_frame_into() / decode_cms_f32_frame() + self.at_end = !has_more_frames (lines 548-687).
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
               THEN /\ decPhase' = "eof"
                    /\ frameIdx' = 1
                    /\ atEnd' = TRUE
               ELSE \* truncated_err: returns Err leaving self.at_end = TRUE so retry cleanly resets.
                    /\ decPhase' = "err_mid_frame"
                    /\ atEnd' = TRUE
                    /\ UNCHANGED <<frameIdx>>
  /\ UNCHANGED <<streamKind, pipeline, alphaMode, usedMidFrameDecoder>>

Next ==
  \/ BeginDecodeFrame
  \/ SeekHeaderStep
  \/ DecodePixelsStep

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
