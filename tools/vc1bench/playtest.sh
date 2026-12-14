#!/usr/bin/env bash
# In-app playback test on the TV (see PERFORMANCE.md): plays <url> from the
# start for <seconds> in the installed debug build, then prints the player's
# stats lines (rendered / dropped frames) and the busiest threads. With
# <seeks>, it first skips ahead that many times 30 s (fast-forward key).
#
#   tools/vc1bench/playtest.sh <url> [seconds=120] [seeks=0]
set -euo pipefail
URL=$1
SECONDS_TO_PLAY=${2:-120}
SEEKS=${3:-0}
PACKAGE=io.github.mads256h.nfvid
adb shell am force-stop $PACKAGE
adb logcat -c
adb shell am start -n $PACKAGE/.MainActivity --es play_url "'$URL'" >/dev/null
if ((SEEKS > 0)); then
  sleep 8
  for ((i = 0; i < SEEKS; i++)); do adb shell input keyevent KEYCODE_MEDIA_FAST_FORWARD; done
fi
sleep $((SECONDS_TO_PLAY / 2))
PID=$(adb shell pidof $PACKAGE)
echo "Busiest threads at $((SECONDS_TO_PLAY / 2)) s (%CPU of one core):"
# Two samples 3 s apart; the second is the CPU use over those 3 s.
adb shell top -H -b -n 2 -d 3 -p "$PID" |
  awk '/^Threads:/ {block++} block == 2 && $1 ~ /^[0-9]+$/ && $9 + 0 >= 3 {print "  " $9 "% " $12}' | head -12
sleep $((SECONDS_TO_PLAY - SECONDS_TO_PLAY / 2))
adb logcat -d -s nfvid.Player:V | grep -E "Video decoder|Stats:|Dropped|First frame" | sed 's/^.*nfvid.Player: //'
adb shell am force-stop $PACKAGE
