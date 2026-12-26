#!/usr/bin/env bash
set -euo pipefail
. "$(dirname "$0")/env.sh"

usage() {
  cat >&2 <<'EOF'
usage: drive.sh <command> [args]
  view portrait|landscape        open a fixture through ACTION_VIEW (fresh process)
  view-live portrait|landscape   deliver ACTION_VIEW without force-stop (preserves toggles via onNewIntent)
  send portrait|landscape        deliver ACTION_SEND with EXTRA_STREAM without force-stop
  open-empty                     stop the app and launch ACTION_MAIN (empty state + auto photo picker)
  wait-image portrait|landscape  block until the fixture's red quadrant is on screen (override with PROBE_RED=x,y)
  shot <file.png>                screencap
  px <file.png> x,y ...          print RGB at points
  gesture <touch.py args>        stream a touch gesture (requires ROTATION_0)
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
  view-live)
    ashell am start -a android.intent.action.VIEW -d "file:///sdcard/Download/siv-$1.png" -t image/png "$SIV_PKG/.MainActivity" ;;
  send)
    ashell am start -a android.intent.action.SEND -t image/png --eu android.intent.extra.STREAM "file:///sdcard/Download/siv-$1.png" -n "$SIV_PKG/.MainActivity" ;;
  open-empty)
    ashell am force-stop "$SIV_PKG"
    ashell am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$SIV_PKG/.MainActivity" ;;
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
    timeout "${SIV_GESTURE_TIMEOUT:-300}" python3 "$SIV_SCRIPTS/touch.py" --stream "$SIV_SERIAL" 540 1200 "$@" ;;
  brightness) ashell dumpsys display | grep -m1 "Display Brightness=" | sed 's/^ *//' || true ;;
  state)
    ashell dumpsys activity activities | grep -m1 topResumedActivity | sed 's/^ *//' || true
    ashell dumpsys window displays | grep -m1 mCurrentRotation | sed 's/^ *//' || true
    "$0" brightness ;;
  dismiss-anr)
    for _ in 1 2 3 4 5; do
      if ! ashell dumpsys window | grep -q "Application Not Responding"; then
        echo clear
        exit 0
      fi
      xy=""
      if ashell uiautomator dump /sdcard/siv-ui.xml >/dev/null 2>&1; then
        xy=$(adbs exec-out cat /sdcard/siv-ui.xml | python3 -c '
import re, sys
xml = sys.stdin.read()
m = re.search(r"text=\"Wait\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", xml) if "isn\x27t responding" in xml else None
if m:
    x1, y1, x2, y2 = map(int, m.groups())
    print((x1 + x2) // 2, (y1 + y2) // 2)')
      fi
      if [ -z "$xy" ]; then
        # Fallback when SystemUI ANR kills uiautomator: locate the ANR window frame and tap the lower "Wait" row.
        xy=$(ashell dumpsys window windows | python3 -c '
import re, sys
text = sys.stdin.read()
m = re.search(r"Application Not Responding:.*?frame=\[(\d+),(\d+)\]\[(\d+),(\d+)\]", text, re.S)
if m:
    x1, y1, x2, y2 = map(int, m.groups())
    print((x1 + x2) // 2, y2 - (y2 - y1) * 22 // 100)')
      fi
      [ -n "$xy" ] || { echo "clear"; exit 0; }
      echo "ANR dialog, tapping Wait at $xy"
      ashell input tap $xy
      sleep 5
    done
    echo "ANR dialog still showing after 5 taps" >&2; exit 1 ;;
  stop) ashell am force-stop "$SIV_PKG" ;;
  *) echo "unknown command $cmd" >&2; usage ;;
esac
