export const title = "Rotate-to-Fit and Display Tracking";
export const colors = {
  detached: "tan",
  sync: "teal",
  stale: "orange",
};
export const group = (v) =>
  !v.viewAttached ? "detached" : v.trackedRot === v.actualRot ? "sync" : "stale";
export const state = (v) => {
  if (!v.viewAttached) return "View detached";
  if (v.trackedRot !== v.actualRot) return "Rotation out of sync";
  const win =
    v.actualRot === 0 || v.actualRot === 180
      ? v.natural
      : v.natural === "portrait"
        ? "landscape"
        : "portrait";
  const mismatch =
    v.autoRotate && (v.image === "portrait" || v.image === "landscape") && v.image !== win;
  return mismatch ? "Rotated to fill" : "Unrotated";
};
export const step = (action) => {
  if (action === "OtherDisplayChanged") return null;
  const labels = {
    AttachView: "view attaches to display",
    RotateDisplay: "display rotates",
    ChangeImage: "image aspect changes",
    ToggleAutoRotate: "toggle auto-rotate",
  };
  return labels[action] ?? action;
};
