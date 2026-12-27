export const title = "Viewer Activity and Screen Lifecycle";
export const colors = {
  empty: "tan",
  loading: "blue",
  ready: "teal",
  error: "purple",
  bug: "orange",
};
export const group = (v) =>
  v.wipedByMain || (v.loadError && v.requestedOrient !== "unspecified")
    ? "bug"
    : v.loadError
      ? "error"
      : v.activeUri === "none"
        ? "empty"
        : v.imgSizeFor === "none"
          ? "loading"
          : "ready";
export const state = (v) => {
  if (v.wipedByMain) return "Cleared by launcher tap";
  if (v.loadError) return v.requestedOrient !== "unspecified" ? "Load error (orientation stuck)" : "Load error";
  if (v.activeUri === "none") return "Empty (picker opens)";
  return v.imgSizeFor === "none" ? "Image loading" : "Image ready";
};
export const step = (action) => {
  if (action === "ToggleBrightness" || action === "ToggleAutoRotate") return null;
  const labels = {
    PickImage: "pick image",
    ImageDecoded: "image decoded",
    ImageLoadError: "image fails to load",
    NewIntentView: "open image intent",
    NewIntentMain: "launcher icon tapped",
    RecreateActivity: "activity recreated",
  };
  return labels[action] ?? action;
};
