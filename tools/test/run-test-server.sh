#!/bin/bash
# Usage: run-test-server.sh <logname> <commands-file> [keep]. Fresh test world on port 25566 (unless keep), stopped via console.
# The log goes to /tmp/deepworld-<logname>.log; /tmp/dw-<logname>.done is touched when the server has fully exited.
# The old test world is moved to /tmp/deepworld-world-<logname>-<time> (not deleted).
# The server runs with ZGC (build.gradle); set DW_GRADLE_ARGS="-Pdeepworld.g1=true" to run with G1 instead.
# Command file lines: console commands; "#sleep N" pauses; "#waitfor <regex> [timeout s]" waits until a NEW log line
# matches (grep -E) since the previous command was sent, default timeout 600 s.
cd "$(dirname "$0")/../.."
LOG=/tmp/deepworld-$1.log
for i in $(seq 1 120); do lsof -nP -iTCP:25566 -sTCP:LISTEN >/dev/null 2>&1 || break; sleep 5; done
[ "$3" != keep ] && [ -d run-test/world ] && mv run-test/world /tmp/deepworld-world-$1-$(date +%s)
rm -f /tmp/dw-in /tmp/dw-$1.done; mkfifo /tmp/dw-in
sleep 3600 > /tmp/dw-in &
SLEEP=$!
./gradlew runServer -Pdeepworld.runDir=run-test -Pdeepworld.buildDir=build-test $DW_GRADLE_ARGS < /tmp/dw-in > $LOG 2>&1 &
for i in $(seq 1 160); do grep -q "Done (\|Exception in server tick loop\|Crash report\|FAILURE" $LOG && break; sleep 1; done
if ! grep -q "Done (" $LOG; then
  echo "server did not start" >> $LOG
  kill $SLEEP 2>/dev/null
  touch /tmp/dw-$1.done
  exit 1
fi
exec 3>/tmp/dw-in
mark=$(wc -l < $LOG)
while IFS= read -r line; do
  case "$line" in
    "#sleep "*) sleep ${line#\#sleep } ;;
    "#waitfor "*)
      rest=${line#\#waitfor }
      timeout=600
      if [[ "$rest" =~ ^(.*)\ ([0-9]+)$ ]]; then rest="${BASH_REMATCH[1]}"; timeout="${BASH_REMATCH[2]}"; fi
      start=$mark
      for i in $(seq 1 $((timeout * 2))); do
        # (Skip the stray "System chat: ;{ ...shell command... }" line the terminal sometimes injects.)
        tail -n +$((start + 1)) $LOG | grep -v 'System chat: ;' | grep -qE "$rest" && break
        grep -q "Crash report\|Exception in server tick loop" $LOG && break
        sleep 0.5
      done
      mark=$(wc -l < $LOG) ;;
    *) mark=$(wc -l < $LOG); echo "$line" >&3 ;;
  esac
done < $2
echo stop >&3
for i in $(seq 1 60); do grep -q "All dimensions are saved\|Stopping server" $LOG && lsof -nP -iTCP:25566 -sTCP:LISTEN >/dev/null 2>&1 || break; sleep 1; done
kill $SLEEP 2>/dev/null
# Wait for the server to really exit (it saves while shutting down).
for i in $(seq 1 120); do pgrep -f "runDir=run-test" >/dev/null || break; sleep 1; done
# A test server that hangs after saving (seen once, with spark still sampling) is ended, so it can't linger.
if pgrep -f "runDir=run-test" >/dev/null; then
  echo "test server still running 120 s after stop: ending it" >> $LOG
  pkill -TERM -f "runDir=run-test"; sleep 10; pkill -KILL -f "runDir=run-test"
fi
touch /tmp/dw-$1.done
