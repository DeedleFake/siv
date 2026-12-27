export const title = "JXL Native Session Handle Lifecycle";
export const colors = {
  init: "tan",
  live: "blue",
  freed: "teal",
  bug: "orange",
};
export const group = (v) => {
  if (v.uafOccurred || v.closeCount > 1 || v.leakedOnOpen) return "bug";
  if (v.decoderPhase === "failed" && !v.cleanerRegistered && v.nativeState === "live") return "bug";
  if (v.nativeState === "freed") return "freed";
  if (v.nativeState === "live") return "live";
  return "init";
};
export const state = (v) => {
  if (v.uafOccurred) return "Use-after-free";
  if (v.closeCount > 1) return "Double-free";
  if (v.leakedOnOpen) return "Native handle leaked on open";
  if (v.nativeState === "freed") return "Native handle freed";
  if (v.nativeState === "unallocated") return v.decoderPhase === "failed" ? "Open failed (no handle)" : "Not opened";
  if (v.lockHolder === "decode") return "Decoding native frame";
  if (v.lockHolder === "clean") return "Closing native handle";
  if (v.decoderPhase === "returned_animated") return v.sessionReachable ? "Animated session live" : "Awaiting Cleaner";
  if (v.decoderPhase === "failed") return "Failed (Cleaner pending)";
  return "Opening / decoding first frame";
};
export const step = (action) => {
  if (action === "Done") return null;
  const labels = {
    NativeOpenOk: "nativeOpen succeeds",
    NativeOpenFail: "nativeOpen fails",
    OpenBeforeCleanerFails: "metadata mapping fails",
    RegisterCleaner: "register Cleaner",
    BufferAllocFails: "direct buffer OOM",
    SessionReady: "session ready",
    CoilDecodeStill: "still image decoded & closed",
    CoilDecodeAnimated: "animated image handed off",
    CoilDecodeFails: "first-frame decode fails",
    AnimatedDecodeEnter: "decode next frame",
    AnimatedDecodeExit: "frame decoded",
    ExplicitCloseEnter: "close() called",
    GcCollectSession: "session garbage-collected",
    CleanerRunEnter: "Cleaner runs",
    CleanFinish: "nativeClose finishes",
  };
  return labels[action] ?? action;
};
