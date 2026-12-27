export const title = "Rust JXL Streaming Decoder Session";
export const colors = {
  ready: "teal",
  decoding: "blue",
  eof: "purple",
  err: "tan",
  bug: "orange",
};
export const group = (v) => {
  if (v.usedMidFrameDecoder || v.rewindsInCall > 1) return "bug";
  if (v.opState !== "idle") return "decoding";
  if (v.decPhase === "err_mid_frame") return "err";
  return v.atEnd ? "eof" : "ready";
};
export const state = (v) => {
  if (v.usedMidFrameDecoder) return "Fed mid-frame decoder without reset";
  if (v.rewindsInCall > 1) return "Infinite rewind loop";
  if (v.opState === "seeking_header") return "Scanning for frame header";
  if (v.opState === "decoding_pixels") return "Decoding frame pixels";
  if (v.decPhase === "err_mid_frame") return v.atEnd ? "Error (reset pending)" : "Error (mid-frame)";
  return v.atEnd ? "At end (will rewind)" : "Ready for next frame";
};
export const step = (action) => {
  if (action === "Done") return null;
  const labels = {
    BeginDecodeFrame: "call decode_next_frame",
    SeekHeaderStep: "advance to frame header",
    DecodePixelsStep: "decode frame pixels",
  };
  return labels[action] ?? action;
};
