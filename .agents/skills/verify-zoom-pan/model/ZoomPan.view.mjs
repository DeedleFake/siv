export const title = "Zoom, Pan and Spring Animation";
export const colors = {
  reset: "teal",
  zoomed: "blue",
  anim: "purple",
  bug: "orange",
};
export const group = (v) =>
  v.scale === "under" && v.activeAnims === 0 ? "bug" : v.activeAnims > 0 ? "anim" : v.scale === "1x" ? "reset" : "zoomed";
export const state = (v) => {
  if (v.scale === "under") return v.activeAnims === 0 ? "Stuck below 1x" : "Bouncing below 1x";
  if (v.activeAnims > 0) return v.animDir === "in" ? "Animating zoom in" : "Animating zoom out";
  if (v.scale === "1x") return "Fit (1x)";
  return "Zoomed";
};
export const step = (action) => {
  if (action === "ContainerResized") return null;
  const labels = {
    DoubleTap: "double-tap",
    AnimTick: "animation frame",
    AnimBounceUndershoot: "spring bounces below 1x",
    AnimComplete: "animation finishes",
    PinchOrPan: "pinch or pan",
    UriChanged: "new image opens",
  };
  return labels[action] ?? action;
};
