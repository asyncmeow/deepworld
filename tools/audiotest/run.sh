#!/bin/bash
# Throwaway: runs the audio listening test on Linux with no screen or sound card, and records what the client plays.
#
#   tools/audiotest/run.sh <main|quiet|laggy|smoke>...      e.g. tools/audiotest/run.sh main quiet laggy
#
# Needs: Java 25 (JAVA_HOME), Xvfb, Mesa's lavapipe (mesa-vulkan-drivers), ffmpeg, python3 with numpy, scipy and matplotlib,
# `tools/client/vanilla_client.py setup`, `tools/client/shotagent/build.sh`, and run-test/ with eula.txt and server.properties
# (port 25566, online-mode=false, white-list=false, pause-when-empty-seconds=0). Uses only the test server and test client.
# Everything goes in $OUT (default run-client/audiotest): <run>.wav, logs, and <run>.txt with the measurements.
# "main" takes about 6 minutes, "quiet" 3, "laggy" 5, "smoke" 1.
set -u
cd "$(dirname "$0")/../.."
ROOT=$PWD; HERE=$ROOT/tools/audiotest; OUT=${OUT:-$ROOT/run-client/audiotest}; REQ=$ROOT/run-client/shot-requests
JAVA=${JAVA_HOME:?set JAVA_HOME to Java 25}/bin/java
mkdir -p "$OUT"
LOG=$OUT/server.log

srv() { echo "$*" >&3; }
# Lines for the agent in the client (tools/client/shotagent).
act() {
  local n=a$(date +%s%N); printf '%s\n' "$@" > "$REQ/$n.tmp"; mv "$REQ/$n.tmp" "$REQ/$n.act"
  for i in $(seq 1 100); do [ -f "$REQ/$n.done" ] && break; sleep 0.1; done; cat "$REQ/$n.done" 2>/dev/null || echo "no answer: $*"
}
waitlog() { for i in $(seq 1 $(($2 * 5))); do tail -n "+$3" "$LOG" | grep -qE "$1" && return 0; sleep 0.2; done; echo "timed out waiting for: $1"; return 1; }
lines() { echo $(($(wc -l < "$LOG") + 1)); }
scene() { local m=$(lines); srv "audiotest $1 $2"; waitlog "$1 .*END" 90 "$m"; }
mark() { echo "$(date +%s%3N) $*" >> "$OUT/$RUN.marks"; }
at() { srv "execute in audiotest:flat run tp Tester $1 2 0 -90 0"; mark "at $2"; }

join() {
  RUN=$1; rm -f "$OUT/$RUN".*; rm -rf "$REQ"
  printf '[general]\ndrivers = wave\nfrequency = 48000\nchannels = stereo\nsample-type = int16\n\n[wave]\nfile = %s\n' "$OUT/$RUN.wav" > "$OUT/alsoft.conf"
  local m=$(lines)
  # The game refuses software Vulkan without its own allowcpudevice switch.
  env -u JAVA_TOOL_OPTIONS -u _JAVA_OPTIONS DISPLAY=:77 SDL_VIDEODRIVER=x11 ALSOFT_DRIVERS=wave ALSOFT_CONF="$OUT/alsoft.conf" \
    JDK_JAVA_OPTIONS="-Drenderpearl.vulkan.allowcpudevice=true -Daudiotest.ticks=$OUT/$RUN.ticks.csv" \
    VK_ICD_FILENAMES=${VK_ICD_FILENAMES:-/usr/share/vulkan/icd.d/lvp_icd.json} LP_NUM_THREADS=2 \
    python3 tools/client/vanilla_client.py launch --name Tester --java "$JAVA" --width 320 --height 240 --shots \
    --option soundCategory_master=1.0 --option soundCategory_music=1.0 --option soundCategory_ambient=1.0 --option soundCategory_record=1.0 \
    --option soundCategory_player=0.0 --option soundCategory_block=0.0 --option soundCategory_ui=0.0 --option renderDistance=2 --option maxFps=60
  waitlog 'Tester joined' 90 "$m" || return 1
  sleep 3; srv "audiotest world"; sleep 3; srv "audiotest biomes"; sleep 1
  # Loading the pack reopens the sound device, so the recording starts again here.
  srv "audiotest pack"; sleep 8; act audio
}
quit() {
  act quit; for i in $(seq 1 60); do kill -0 "$(cat run-client/client.pid)" 2>/dev/null || break; sleep 0.5; done
  cp run-client/client-stdout.log "$OUT/$RUN.client.log"
}
measure() { python3 "$HERE/analyze.py" "$OUT/$RUN.wav" "$LOG" "$OUT/$RUN.client.log" "$OUT/pack" "$OUT/plots-$RUN" | tee "$OUT/$RUN.txt"; }
measure_tones() { python3 "$HERE/analyze.py" tones "$OUT/$RUN.wav" "$OUT/$RUN.client.log" "$OUT/$RUN.marks" "$@" | tee -a "$OUT/$RUN.txt"; }

run_smoke() {
  join smoke || return; srv "audiotest lag150"; scene fade thread; srv "audiotest lag0"; quit; measure
}
run_main() {
  join main || return
  for how in tick thread; do scene fade $how; scene layers $how; scene seam $how; done
  scene pair thread; scene short thread
  at 24 "one biome"; sleep 4
  mark walking; act "down forward"; sleep 4.5; act "up forward"; mark "stopped: $(act audio)"; sleep 5
  at 56 "other bed"; sleep 5; at 24 "first bed again"; sleep 5
  for v in 0.5 0.0 1.0; do act "volume ambient $v"; mark "ambient slider $v"; sleep 3; done
  at 8 "no bed"; sleep 4
  srv "audiotest hold thread"; sleep 4; for v in 0.5 0.25 0.0 1.0; do act "volume music $v"; mark "music slider $v"; sleep 3; done; sleep 22
  quit; measure; measure_tones 0:300 1:500 0:700 0:440
}
run_quiet() {
  join quiet || return
  at 72 "vanilla-like music"; sleep 8; srv "audiotest hold thread"; sleep 2
  at 88 "music_volume 0"; sleep 4; mark "$(act audio)"; at 72 music; sleep 3; mark "$(act audio)"
  at 88 "music_volume 0"; sleep 17; mark "$(act audio)"; at 8 "volume 1, no music"; sleep 14; mark "$(act audio)"
  srv "audiotest hold thread"; sleep 3; at 104 "volume 1, silent music"; sleep 13; mark "$(act audio)"; sleep 23
  at 120 "for listening"; sleep 6; srv "audiotest descent thread"; sleep 26; act "down forward"; sleep 4; act "up forward"; sleep 28
  quit; cat "$OUT/$RUN.marks"; measure_tones 0:440 0:1500
}
run_laggy() {
  join laggy || return
  srv "audiotest lag150"; for how in tick thread; do scene seam $how; scene fade $how; scene layers $how; done; srv "audiotest lag0"
  quit; measure
}

[ -f "$OUT/pack.zip" ] || python3 "$HERE/make_sounds.py" "$OUT"
Xvfb :77 -screen 0 640x480x24 > "$OUT/xvfb.log" 2>&1 & XVFB=$!
rm -f "$OUT/in"; mkfifo "$OUT/in"; : > "$LOG"
DW_AUDIOTEST=$OUT ./gradlew runServer -Pdeepworld.runDir=run-test -Pdeepworld.buildDir=build-test -Dorg.gradle.java.home="$JAVA_HOME" < "$OUT/in" > "$LOG" 2>&1 & SERVER=$!
exec 3> "$OUT/in"
waitlog 'serving the resource pack|FAILURE|Crash report' 180 1
for what in "$@"; do "run_$what"; done
srv stop
for i in $(seq 1 60); do kill -0 $SERVER 2>/dev/null || break; sleep 1; done
exec 3>&-
kill $XVFB
