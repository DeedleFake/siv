#!/usr/bin/env python3
"""Inject or emit multi-touch and single-finger gestures for the emulator's touch device.

Usage: touch.py [--stream <serial>] <W> <H> hold2 <cx> <cy> <dx> <dy> <hold_ms> <post_ms>
       touch.py [--stream <serial>] <W> <H> dtap <x> <y>
       touch.py [--stream <serial>] <W> <H> pinch <cx> <cy> <from_px> <to_px>
       touch.py [--stream <serial>] <W> <H> drag <x1> <y1> <x2> <y2>
W and H are the portrait pixel size from `wm size`. The second tap of dtap is 1px right of the first,
because the kernel drops repeated identical coordinates. Two-finger gestures use fingers 60px apart
horizontally. With `--stream <serial>`, binary input_event frames are streamed directly to
`adb -s <serial> shell "tee /dev/input/event2"` using a round-trip EV_SYN handshake and host-side
sleeps so guest mksh fork latency cannot stretch tap or drag timing. Without `--stream`, prints a
shell script to stdout. Only valid while the display is in rotation 0.
"""
import struct
import subprocess
import sys
import time

DEV = "/dev/input/event2"
EV_ABS, EV_SYN = 3, 0
SLOT, TID, PX, PY, PRESSURE = 0x2F, 0x39, 0x35, 0x36, 0x3A


class Gesture:
    def __init__(self, w, h):
        self.w, self.h = w, h
        self.ops = []

    def raw(self, x, y):
        return round(x * 32767 / (self.w - 1)), round(y * 32767 / (self.h - 1))

    @staticmethod
    def pack(events):
        data = b""
        for kind, code, value in events + [(EV_SYN, 0, 0)]:
            data += struct.pack("<qqHHi", 0, 0, kind, code, value)
        return data

    def frame(self, events):
        self.ops.append(("frame", self.pack(events)))

    def sleep(self, ms):
        if ms > 0:
            self.ops.append(("sleep", ms))

    def down(self, slot, tid, x, y):
        rx, ry = self.raw(x, y)
        return [(EV_ABS, SLOT, slot), (EV_ABS, TID, tid), (EV_ABS, PX, rx), (EV_ABS, PY, ry), (EV_ABS, PRESSURE, 100)]

    def move(self, slot, x, y):
        rx, ry = self.raw(x, y)
        return [(EV_ABS, SLOT, slot), (EV_ABS, PX, rx), (EV_ABS, PY, ry)]

    @staticmethod
    def up(slot):
        return [(EV_ABS, SLOT, slot), (EV_ABS, TID, -1)]

    def to_shell(self):
        lines = []
        for kind, arg in self.ops:
            if kind == "frame":
                esc = "".join(f"\\{b:03o}" for b in arg)
                lines.append(f"printf '{esc}' > {DEV}")
            else:
                lines.append(f"sleep {arg / 1000:.2f}")
        return "\n".join(lines)

    def stream(self, serial):
        p = subprocess.Popen(
            ["adb", "-s", serial, "shell", f"tee {DEV}"],
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
        )
        assert p.stdin is not None and p.stdout is not None

        def write_and_sync(data):
            p.stdin.write(data)
            p.stdin.flush()
            rem = len(data)
            while rem > 0:
                chunk = p.stdout.read(rem)
                if not chunk:
                    raise RuntimeError("adb tee stream exited early")
                rem -= len(chunk)

        try:
            # Wait until guest `tee` has opened DEV and echoed one no-op EV_SYN.
            write_and_sync(struct.pack("<qqHHi", 0, 0, EV_SYN, 0, 0))
            for kind, arg in self.ops:
                if kind == "frame":
                    write_and_sync(arg)
                else:
                    time.sleep(arg / 1000.0)
        finally:
            p.stdin.close()
            rc = p.wait()
        if rc != 0:
            raise RuntimeError(f"adb tee exited with status {rc}")


def hold2(g, cx, cy, dx, dy, hold_ms, post_ms, gap=30):
    g.frame(g.down(0, 100, cx - gap, cy) + g.down(1, 101, cx + gap, cy))
    g.sleep(hold_ms)
    if dx != 0 or dy != 0:
        steps = 8
        for i in range(1, steps + 1):
            mx, my = cx + dx * i / steps, cy + dy * i / steps
            g.frame(g.move(0, mx - gap, my) + g.move(1, mx + gap, my))
            g.sleep(80)
    g.sleep(post_ms)
    g.frame(g.up(0) + g.up(1))


def dtap(g, x, y):
    for i in range(2):
        g.frame(g.down(0, 100 + i, x + i, y))
        g.sleep(50)
        g.frame(g.up(0))
        if i == 0:
            g.sleep(120)


def pinch(g, cx, cy, start, end):
    g.frame(g.down(0, 100, cx - start / 2, cy) + g.down(1, 101, cx + start / 2, cy))
    for i in range(1, 11):
        d = start + (end - start) * i / 10
        g.frame(g.move(0, cx - d / 2, cy) + g.move(1, cx + d / 2, cy))
        g.sleep(60)
    g.frame(g.up(0) + g.up(1))


def drag(g, x1, y1, x2, y2):
    g.frame(g.down(0, 100, x1, y1))
    g.sleep(50)
    steps = 12
    for i in range(1, steps + 1):
        g.frame(g.move(0, x1 + (x2 - x1) * i / steps, y1 + (y2 - y1) * i / steps))
        g.sleep(40)
    g.frame(g.up(0))


if __name__ == "__main__":
    args = sys.argv[1:]
    serial = None
    if len(args) >= 2 and args[0] == "--stream":
        serial = args[1]
        args = args[2:]
    w, h, kind, *a = args
    g = Gesture(int(w), int(h))
    {"hold2": hold2, "pinch": pinch, "dtap": dtap, "drag": drag}[kind](g, *[float(v) for v in a])
    if serial:
        g.stream(serial)
    else:
        print(g.to_shell())
