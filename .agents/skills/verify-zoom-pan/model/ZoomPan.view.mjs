export const title = "Zoom, Pan and Spring Animation";
export const colors = {
  reset: "teal",
  zoomed: "blue",
  anim: "purple",
  error: "tan",
  bug: "orange",
};
export const group = (v) =>
  !v.offsetClamped || (v.scale === "under" && v.activeAnims === 0) || (v.loadError && v.activeAnims > 0)
    ? "bug"
    : v.loadError
      ? "error"
      : v.activeAnims > 0
        ? "anim"
        : v.scale === "1x"
          ? "reset"
          : "zoomed";
export const state = (v) => {
  if (!v.offsetClamped) return "Offset out of bounds";
  if (v.loadError) return v.activeAnims > 0 ? "Load error (animation running)" : "Load error";
  if (v.scale === "under") return v.activeAnims === 0 ? "Stuck below 1x" : "Bouncing below 1x";
  if (v.activeAnims > 0) return v.animDir === "in" ? "Animating zoom in" : "Animating zoom out";
  if (v.scale === "1x") return "Fit (1x)";
  return "Zoomed";
};
export const step = (action) => {
  if (action === "ContainerResized" || action === "ImageLoaded") return null;
  const labels = {
    DoubleTap: "double-tap",
    AnimTick: "animation frame",
    AnimBounceUndershoot: "spring bounces below 1x",
    AnimComplete: "animation finishes",
    PinchOrPan: "pinch or pan",
    UriChanged: "new image opens",
    ImageLoadError: "image fails to load",
  };
  return labels[action] ?? action;
};
