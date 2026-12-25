export const title = "Double-Tap Recognizer";
export const colors = {
  idle: "teal",
  waiting: "blue",
  down: "purple",
  cancel: "tan",
};
export const group = (v) =>
  v.phase === "idle" ? "idle" : v.phase === "armed" ? "waiting" : v.phase === "held" || v.phase === "draining" ? "cancel" : "down";
export const state = (v) => {
  if (v.phase === "idle") return v.justFired ? "Double-tap fired" : "Idle";
  if (v.phase === "first_down") return "First finger down";
  if (v.phase === "armed") return "Waiting for second tap";
  if (v.phase === "second_down") return "Second finger down";
  if (v.phase === "held") return "Held past long-press";
  return "Multi-touch cancelled";
};
export const step = (action) => {
  if (action === "UriReset") return null;
  const labels = {
    SingleDown: "finger down",
    SecondFingerDown: "second finger touches",
    AllFingersUp: "both fingers lift",
    UpFirst: "first tap released",
    UpSecondNearInWindow: "near tap in time window",
    UpSecondFarOrBadTime: "far or late second tap",
    LongPressTimeout: "held past long-press",
    UpAfterHold: "long press released",
    WindowExpire: "tap window expires",
  };
  return labels[action] ?? action;
};
