export const title = "JXL Animated Drawable Producer-Consumer";
export const colors = {
  stopped: "tan",
  running: "teal",
  waiting: "blue",
  closed: "purple",
  bug: "orange",
};
export const group = (v) => {
  if (v.frameOrderBroken || v.decodedAfterClose) return "bug";
  if (v.closed && (v.running || v.shouldRunWhenVisible)) return "bug";
  if (v.running && v.producerFinished && v.qFrame === 0 && v.tickState === "idle") return "bug";
  if (v.closed) return "closed";
  if (!v.running) return "stopped";
  return v.waitingForFrame ? "waiting" : "running";
};
export const state = (v) => {
  if (v.frameOrderBroken) return "Frame order broken";
  if (v.decodedAfterClose) return "Decoded after close";
  if (v.closed) return v.running ? "Closed but running" : "Closed";
  if (!v.running) return v.visible ? "Stopped" : "Paused (invisible)";
  if (v.producerFinished && v.qFrame === 0 && v.tickState === "idle") return "Stuck running (finished)";
  if (v.waitingForFrame) return "Waiting for next frame";
  return v.qFrame > 0 ? "Playing (frame buffered)" : "Playing (buffer empty)";
};
export const step = (action) => {
  if (action === "Done") return null;
  const labels = {
    Start: "start playback",
    Stop: "stop playback",
    SetInvisible: "drawable hidden",
    SetVisible: "drawable shown",
    Close: "close drawable",
    ProducerAcquireSlot: "producer acquires slot",
    ProducerDecode: "producer decodes frame",
    ProducerError: "producer decode fails",
    ProducerPut: "producer enqueues frame",
    TickPoll: "ticker polls queue",
    TickArmWait: "ticker arms wakeup",
  };
  return labels[action] ?? action;
};
