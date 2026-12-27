#!/usr/bin/env bash
set -euo pipefail
. "$(dirname "$0")/env.sh"

usage() {
  cat >&2 <<'EOF'
usage: drive.sh <command> [args]
  view portrait|landscape        open a fixture through ACTION_VIEW (fresh process)
  wait-image portrait|landscape  block until the fixture's red quadrant is on screen
  shot <file.png>                screencap
  px <file.png> x,y ...          print RGB at points
  gesture <touch.py args>        inject a touch gesture (requires ROTATION_0)
  brightness                     applied display brightness
  state                          top activity, rotation, brightness
  dismiss-anr                    tap "Wait" on ANR dialogs until none show
  stop                           force-stop the app
EOF
  exit 2
}

[ $# -ge 1 ] || usage
cmd=$1; shift

red_probe() { case $1 in portrait) echo "135,300";; landscape) echo "300,135";; *) return 1;; esac; }

case $cmd in
  view)
    ashell am force-stop "$SIV_PKG"
    ashell am start -a android.intent.action.VIEW -d "file:///sdcard/Download/siv-$1.png" -t image/png "$SIV_PKG/.MainActivity" ;;
  wait-image)
    red=${PROBE_RED:-$(red_probe "$1")}
    deadline=$((SECONDS + ${SIV_IMAGE_TIMEOUT:-180}))
    while :; do
      adbs exec-out screencap -p >"$SIV_STATE/probe.png"
      read -r _ r g b < <(python3 "$SIV_SCRIPTS/png-pixel.py" "$SIV_STATE/probe.png" "$red" | tail -1)
      [ "$r" -gt 200 ] && [ "$g" -lt 50 ] && [ "$b" -lt 50 ] && { echo "image on screen: $red = $r $g $b"; break; }
      [ $SECONDS -lt $deadline ] || { echo "wait-image: image not shown, $red = $r $g $b (an ANR dialog dims it: run drive.sh dismiss-anr)" >&2; exit 1; }
    done ;;
  shot) mkdir -p "$(dirname "$1")"; adbs exec-out screencap -p >"$1" ;;
  px) python3 "$SIV_SCRIPTS/png-pixel.py" "$@" ;;
  gesture)
    ashell dumpsys window displays | grep -q "mCurrentRotation=ROTATION_0" || { echo "gesture: display must be in ROTATION_0" >&2; exit 1; }
    python3 "$SIV_SCRIPTS/touch.py" 540 1200 "$@" >"$SIV_STATE/gesture.sh"
    adbs push "$SIV_STATE/gesture.sh" /data/local/tmp/siv-gesture.sh >/dev/null
    SIV_SHELL_TIMEOUT=300 ashell sh /data/local/tmp/siv-gesture.sh ;;
  brightness) ashell dumpsys display | grep -m1 "Display Brightness=" | sed 's/^ *//' ;;
  state)
    ashell dumpsys activity activities | grep -m1 topResumedActivity | sed 's/^ *//'
    ashell dumpsys window displays | grep -m1 mCurrentRotation | sed 's/^ *//'
    "$0" brightness ;;
  dismiss-anr)
    for _ in 1 2 3 4 5; do
      ashell uiautomator dump /sdcard/siv-ui.xml >/dev/null
      xy=$(adbs exec-out cat /sdcard/siv-ui.xml | python3 -c '
import re, sys
xml = sys.stdin.read()
m = re.search(r"text=\"Wait\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", xml) if "isn\x27t responding" in xml else None
if m:
    x1, y1, x2, y2 = map(int, m.groups())
    print((x1 + x2) // 2, (y1 + y2) // 2)
else:
    print("clear")')
      [ "$xy" = clear ] && { echo clear; exit 0; }
      echo "ANR dialog, tapping Wait at $xy"
      ashell input tap $xy
      sleep 5
    done
    echo "ANR dialog still showing after 5 taps" >&2; exit 1 ;;
  stop) ashell am force-stop "$SIV_PKG" ;;
  *) echo "unknown command $cmd" >&2; usage ;;
esac
