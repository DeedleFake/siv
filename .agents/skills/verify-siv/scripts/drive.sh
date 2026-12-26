#!/usr/bin/env bash
# Drive the app on the verification emulator.
#   drive.sh view portrait|landscape       open a fixture through ACTION_VIEW (fresh app process)
#   drive.sh view-live portrait|landscape  deliver ACTION_VIEW without force-stop (preserves toggles via onNewIntent)
#   drive.sh send portrait|landscape       deliver ACTION_SEND with EXTRA_STREAM without force-stop
#   drive.sh open-empty                    stop the app and launch ACTION_MAIN (empty state + auto photo picker)
#   drive.sh wait-image portrait|landscape block until the fixture's red quadrant is on screen (override with PROBE_RED=x,y)
#   drive.sh shot <file.png>               screencap (takes ~10s without KVM)
#   drive.sh px <file.png> x,y ...         print RGB at points
#   drive.sh gesture <touch.py args>       stream a touch gesture, e.g. gesture dtap 150 320 or gesture drag 480 1050 60 150
#   drive.sh brightness                    the display brightness the system is applying
#   drive.sh state                         top activity, rotation, brightness
#   drive.sh dismiss-anr                   tap "Wait" on ANR dialogs until none show
#   drive.sh stop                          force-stop the app (also drops its brightness override)
set -euo pipefail
. "$(dirname "$0")/env.sh"
cmd=${1:?usage: drive.sh <command> [args]}; shift

# Quadrant probe points (red, green, blue, yellow) on the 540x1200 display for each fixture.
probes() { case $1 in portrait) echo "135,300 405,300 135,900 405,900";; landscape) echo "300,135 900,135 300,405 900,405";; *) return 1;; esac; }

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
    red=${PROBE_RED:-$(probes "$1" | cut -d' ' -f1)}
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
    timeout "${SIV_GESTURE_TIMEOUT:-300}" python3 "$SIV_SCRIPTS/touch.py" --stream "$SIV_SERIAL" 540 1200 "$@" ;;
  brightness) ashell dumpsys display | grep -m1 "Display Brightness=" | sed 's/^ *//' || true ;;
  state)
    ashell dumpsys activity activities | grep -m1 topResumedActivity | sed 's/^ *//' || true
    ashell dumpsys window displays | grep -m1 mCurrentRotation | sed 's/^ *//' || true
    "$0" brightness ;;
  dismiss-anr)
    # Taps "Wait" up to 5 times until no ANR dialog remains. Prints "clear" when none is showing.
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
  *) echo "unknown command $cmd" >&2; exit 2 ;;
esac
