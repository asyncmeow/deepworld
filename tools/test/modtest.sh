#!/bin/bash
# Usage: modtest.sh <mods dir> <setup>... Server-only passes (simulated digger to the floor, then a copy check)
# on a fresh test world per setup, with seed 5261103622562487696. A setup is "baseline" or a list of jar name
# prefixes joined by "+" (e.g. lithium+krypton), copied from <mods dir> into run-test/mods for that pass only.
# Logs: /tmp/deepworld-mod-<setup>.log. Puts run-test/mods and the seed back afterwards.
cd "$(dirname "$0")/../.."
shopt -s nocaseglob nullglob
MODS=$1; shift
OLD_SEED=$(grep '^level-seed=' run-test/server.properties)
sed -i '' "s/^level-seed=.*/level-seed=5261103622562487696/" run-test/server.properties
for setup in "$@"; do
  added=()
  if [ "$setup" != baseline ]; then
    for prefix in ${setup//+/ }; do
      for jar in "$MODS"/$prefix*.jar; do
        [ -f "$jar" ] && cp "$jar" run-test/mods/ && added+=("run-test/mods/$(basename "$jar")")
      done
    done
  fi
  echo "== $setup: ${added[*]}"
  tools/test/run-test-server.sh mod-$setup tools/test/modtest.commands > /dev/null 2>&1
  for f in "${added[@]}"; do rm -f "$f"; done
done
sed -i '' "s/^level-seed=.*/$OLD_SEED/" run-test/server.properties
ls run-test/mods
