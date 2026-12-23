#!/bin/bash
# Usage: profile-with-client.sh <name> [seed]. Profiles a scripted playthrough with a real vanilla client:
# starts a fresh test server (port 25566), launches the vanilla 26.4 client (tools/client/vanilla_client.py)
# which joins as "Profiler", runs tools/test/profile-client.commands (spectator following a simdig to the
# floor, then the showcase and the Last Village), then closes the client and collects:
#   server log /tmp/deepworld-<name>.log (netstats + tickmonitor lines), spark profiles, client JFR files
# into profiles/<name>/. DW_COMMANDS=<file> uses another commands file. The client opens a window and uses the GPU: ask the owner before running this.
cd "$(dirname "$0")/../.."
NAME=$1; SEED=${2:-5261103622562487696}
OUT=profiles/$NAME; mkdir -p $OUT
OLD_SEED=$(grep '^level-seed=' run-test/server.properties)
sed -i '' "s/^level-seed=.*/level-seed=$SEED/" run-test/server.properties
touch $OUT/.start
nohup tools/test/run-test-server.sh $NAME ${DW_COMMANDS:-tools/test/profile-client.commands} > /dev/null 2>&1 &
LOG=/tmp/deepworld-$NAME.log
for i in $(seq 1 300); do [ -f $LOG ] && grep -q "Done (" $LOG && break; [ -f /tmp/dw-$NAME.done ] && break; sleep 1; done
rm -rf run-client/debug
python3 tools/client/vanilla_client.py launch --name Profiler --shots --jfr $OUT/client-jvm.jfr
CPID=$(cat run-client/client.pid)
while [ ! -f /tmp/dw-$NAME.done ]; do sleep 5; kill -0 $CPID 2>/dev/null || { echo "client exited early" >> $OUT/notes.txt; break; }; done
kill -TERM $CPID 2>/dev/null
for i in $(seq 1 60); do kill -0 $CPID 2>/dev/null || break; sleep 1; done
sed -i '' "s/^level-seed=.*/$OLD_SEED/" run-test/server.properties
cp $LOG $OUT/server.log
find run-test -name "*.sparkprofile" -newer $OUT/.start -exec cp {} $OUT/ \; 2>/dev/null
cp run-client/debug/*.jfr $OUT/ 2>/dev/null; cp run-client/logs/latest.log $OUT/client.log 2>/dev/null
echo "done: $OUT"; ls -la $OUT
