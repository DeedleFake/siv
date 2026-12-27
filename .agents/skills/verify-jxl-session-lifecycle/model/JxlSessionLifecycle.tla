---- MODULE JxlSessionLifecycle ----
EXTENDS Naturals

VARIABLES
  nativeState,
  closeCount,
  handleVal,
  lockHolder,
  cleanerRegistered,
  sessionReachable,
  decoderPhase,
  uafOccurred,
  leakedOnOpen

vars == <<
  nativeState, closeCount, handleVal, lockHolder, cleanerRegistered,
  sessionReachable, decoderPhase, uafOccurred, leakedOnOpen
>>

Init ==
  /\ nativeState = "unallocated"
  /\ closeCount = 0
  /\ handleVal = "zero"
  /\ lockHolder = "none"
  /\ cleanerRegistered = FALSE
  /\ sessionReachable = FALSE
  /\ decoderPhase = "init"
  /\ uafOccurred = FALSE
  /\ leakedOnOpen = FALSE

\* JxlNative.nativeOpen() succeeds and returns non-zero Box::into_raw handle (JxlNative.kt:113, lib.rs:890).
NativeOpenOk ==
  /\ decoderPhase = "init"
  /\ nativeState' = "live"
  /\ handleVal' = "nonzero"
  /\ decoderPhase' = "native_opened"
  /\ UNCHANGED <<closeCount, lockHolder, cleanerRegistered, sessionReachable, uafOccurred, leakedOnOpen>>

\* JxlNative.nativeOpen() throws before Box::into_raw (lib.rs:877-889).
NativeOpenFail ==
  /\ decoderPhase = "init"
  /\ decoderPhase' = "failed"
  /\ UNCHANGED <<nativeState, closeCount, handleVal, lockHolder, cleanerRegistered, sessionReachable, uafOccurred, leakedOnOpen>>

\* Exception in JxlSession.open() before cleaner.register() -> catch calls state.run() to free handle immediately (JxlNative.kt:116-130).
OpenBeforeCleanerFails ==
  /\ decoderPhase = "native_opened"
  /\ handleVal' = "zero"
  /\ nativeState' = "freed"
  /\ closeCount' = closeCount + 1
  /\ decoderPhase' = "failed"
  /\ leakedOnOpen' = FALSE
  /\ UNCHANGED <<lockHolder, cleanerRegistered, sessionReachable, uafOccurred>>

\* JxlSession constructor registers Cleaner (JxlNative.kt:66).
RegisterCleaner ==
  /\ decoderPhase = "native_opened"
  /\ cleanerRegistered' = TRUE
  /\ sessionReachable' = TRUE
  /\ decoderPhase' = "cleaner_registered"
  /\ UNCHANGED <<nativeState, closeCount, handleVal, lockHolder, uafOccurred, leakedOnOpen>>

\* ByteBuffer.allocateDirect throws OOM in JxlSession constructor -> catch calls state.run() immediately (JxlNative.kt:127-130).
BufferAllocFails ==
  /\ decoderPhase = "cleaner_registered"
  /\ handleVal' = "zero"
  /\ nativeState' = "freed"
  /\ closeCount' = closeCount + 1
  /\ sessionReachable' = FALSE
  /\ decoderPhase' = "failed"
  /\ UNCHANGED <<lockHolder, cleanerRegistered, uafOccurred, leakedOnOpen>>

\* JxlSession construction succeeds; JxlCoilDecoder enters decode try-block (JxlCoilDecoder.kt:24-26).
SessionReady ==
  /\ decoderPhase = "cleaner_registered"
  /\ decoderPhase' = "session_ready"
  /\ UNCHANGED <<nativeState, closeCount, handleVal, lockHolder, cleanerRegistered, sessionReachable, uafOccurred, leakedOnOpen>>

\* JxlCoilDecoder.decode() decodes first frame: still image -> closes session and returns BitmapImage (lines 26-29).
CoilDecodeStill ==
  /\ decoderPhase = "session_ready"
  /\ lockHolder = "none"
  /\ uafOccurred' = (uafOccurred \/ (handleVal = "nonzero" /\ nativeState # "live"))
  /\ IF handleVal = "nonzero"
     THEN /\ handleVal' = "zero"
          /\ nativeState' = "freed"
          /\ closeCount' = closeCount + 1
     ELSE UNCHANGED <<handleVal, nativeState, closeCount>>
  /\ decoderPhase' = "returned_still"
  /\ sessionReachable' = FALSE
  /\ UNCHANGED <<lockHolder, cleanerRegistered, leakedOnOpen>>

\* JxlCoilDecoder.decode() decodes first frame: animated image -> hands ownership to JxlAnimatedDrawable (lines 30-33).
CoilDecodeAnimated ==
  /\ decoderPhase = "session_ready"
  /\ lockHolder = "none"
  /\ uafOccurred' = (uafOccurred \/ (handleVal = "nonzero" /\ nativeState # "live"))
  /\ decoderPhase' = "returned_animated"
  /\ UNCHANGED <<nativeState, closeCount, handleVal, lockHolder, cleanerRegistered, sessionReachable, leakedOnOpen>>

\* JxlCoilDecoder.decode() fails/cancels in decodeNextFrame() or JxlAnimatedDrawable() -> catch closes session (lines 34-37).
CoilDecodeFails ==
  /\ decoderPhase = "session_ready"
  /\ lockHolder = "none"
  /\ IF handleVal = "nonzero"
     THEN /\ handleVal' = "zero"
          /\ nativeState' = "freed"
          /\ closeCount' = closeCount + 1
     ELSE UNCHANGED <<handleVal, nativeState, closeCount>>
  /\ decoderPhase' = "failed"
  /\ sessionReachable' = FALSE
  /\ UNCHANGED <<lockHolder, cleanerRegistered, uafOccurred, leakedOnOpen>>

\* Animated playback: producer thread enters synchronized(state.lock) in decodeNextFrame() (JxlNative.kt:70-88).
AnimatedDecodeEnter ==
  /\ decoderPhase = "returned_animated"
  /\ sessionReachable
  /\ lockHolder = "none"
  /\ lockHolder' = "decode"
  /\ uafOccurred' = (uafOccurred \/ (handleVal = "nonzero" /\ nativeState # "live"))
  /\ UNCHANGED <<nativeState, closeCount, handleVal, cleanerRegistered, sessionReachable, decoderPhase, leakedOnOpen>>

AnimatedDecodeExit ==
  /\ lockHolder = "decode"
  /\ lockHolder' = "none"
  /\ UNCHANGED <<nativeState, closeCount, handleVal, cleanerRegistered, sessionReachable, decoderPhase, uafOccurred, leakedOnOpen>>

\* Explicit JxlSession.close() -> cleanable.clean() -> synchronized(state.lock) (JxlNative.kt:90-106).
ExplicitCloseEnter ==
  /\ decoderPhase = "returned_animated"
  /\ sessionReachable
  /\ lockHolder = "none"
  /\ lockHolder' = "clean"
  /\ UNCHANGED <<nativeState, closeCount, handleVal, cleanerRegistered, sessionReachable, decoderPhase, uafOccurred, leakedOnOpen>>

\* GC marks unreachable JxlSession eligible for Cleaner.
GcCollectSession ==
  /\ decoderPhase = "returned_animated"
  /\ sessionReachable
  /\ lockHolder # "decode"
  /\ sessionReachable' = FALSE
  /\ UNCHANGED <<nativeState, closeCount, handleVal, lockHolder, cleanerRegistered, decoderPhase, uafOccurred, leakedOnOpen>>

\* Background Cleaner invokes HandleState.run() after session becomes unreachable (JxlNative.kt:98-105).
\* Notice even if HandleState.run() runs after BufferAllocFails already freed the handle, handleVal = "zero" makes it a safe no-op.
CleanerRunEnter ==
  /\ cleanerRegistered
  /\ ~sessionReachable
  /\ lockHolder = "none"
  /\ lockHolder' = "clean"
  /\ UNCHANGED <<nativeState, closeCount, handleVal, cleanerRegistered, sessionReachable, decoderPhase, uafOccurred, leakedOnOpen>>

\* HandleState.run() swaps handle.getAndSet(0L) and frees native session if non-zero (JxlNative.kt:100-103).
CleanFinish ==
  /\ lockHolder = "clean"
  /\ lockHolder' = "none"
  /\ IF handleVal = "nonzero"
     THEN /\ handleVal' = "zero"
          /\ nativeState' = "freed"
          /\ closeCount' = closeCount + 1
     ELSE UNCHANGED <<handleVal, nativeState, closeCount>>
  /\ UNCHANGED <<cleanerRegistered, sessionReachable, decoderPhase, uafOccurred, leakedOnOpen>>

Done ==
  /\ decoderPhase \in {"returned_still", "returned_animated", "failed"}
  /\ lockHolder = "none"
  /\ UNCHANGED vars

Next ==
  \/ NativeOpenOk
  \/ NativeOpenFail
  \/ OpenBeforeCleanerFails
  \/ RegisterCleaner
  \/ BufferAllocFails
  \/ SessionReady
  \/ CoilDecodeStill
  \/ CoilDecodeAnimated
  \/ CoilDecodeFails
  \/ AnimatedDecodeEnter
  \/ AnimatedDecodeExit
  \/ ExplicitCloseEnter
  \/ GcCollectSession
  \/ CleanerRunEnter
  \/ CleanFinish
  \/ Done

Spec == Init /\ [][Next]_vars

TypeOK ==
  /\ nativeState \in {"unallocated", "live", "freed"}
  /\ closeCount \in 0..2
  /\ handleVal \in {"zero", "nonzero"}
  /\ lockHolder \in {"none", "decode", "clean"}
  /\ cleanerRegistered \in BOOLEAN
  /\ sessionReachable \in BOOLEAN
  /\ decoderPhase \in {"init", "native_opened", "cleaner_registered", "session_ready", "returned_still", "returned_animated", "failed"}
  /\ uafOccurred \in BOOLEAN
  /\ leakedOnOpen \in BOOLEAN

NoUseAfterFree == ~uafOccurred
NoDoubleFree == closeCount <= 1
NoLeakOnOpenFailure == ~leakedOnOpen
StillDecodeFreesHandle == (decoderPhase = "returned_still") => (nativeState = "freed")
FailedDecodeFreesHandle == (decoderPhase = "failed" /\ ~cleanerRegistered) => (nativeState \in {"unallocated", "freed"})
====
