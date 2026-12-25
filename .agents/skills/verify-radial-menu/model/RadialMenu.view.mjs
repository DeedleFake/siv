export const title = "Radial Menu Gesture and Overlay";
export const colors = {
  idle: "teal",
  holding: "blue",
  open: "purple",
  done: "tan",
};
export const group = (v) =>
  v.phase === "idle" ? "idle" : v.phase === "open" ? "open" : v.phase === "holding" ? "holding" : "done";
export const state = (v) => {
  if (v.phase === "idle") return v.menuOpen ? "Stuck open (idle)" : "Idle";
  if (v.phase === "holding") return "Two fingers holding";
  if (v.phase === "invalidated") return "Moved too early";
  if (v.phase === "draining") return "Lifting fingers";
  return v.selected === "slice" ? "Menu open (slice)" : "Menu open (center)";
};
export const step = (action, from, to) => {
  if (action === "ItemsChanged") return null;
  const labels = {
    TwoFingersDown: "two fingers touch",
    MovePastSlop: "fingers drift past slop",
    LongPressTimeout: to.phase === "open" ? "long-press completes" : "long-press [empty menu]",
    SlideToSlice: "slide to option",
    SlideToCenter: "slide back to center",
    ReleaseFinger: to.lastCommitted ? "lift finger (run option)" : "lift finger (cancel)",
    DrainDone: "remaining fingers lift",
    InvalidatedUp: "lift fingers",
    SystemCancel: "system cancels gesture",
  };
  return labels[action] ?? action;
};
