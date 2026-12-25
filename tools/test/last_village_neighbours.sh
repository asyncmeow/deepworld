#!/bin/bash
# Do random cave villages get buried by the Last Village? Usage: last_village_neighbours.sh <name> <seed> <hole x> <hole z> [pre x1 z1 x2 z2]
# Fresh test world: digs a hole, builds the Last Village, visits it, then counts suffocated villagers and lists the bells
# round it (one much higher than the Last Village's own is a cave village's). "pre" generates that area of the shadow before the hole.
# Known cases: 61 at 8 8 (pre 52 -100 268 116), 303 at 1000 -696. Needs anvil-parser2 ($PY, default /tmp/sparkvenv/bin/python).
cd "$(dirname "$0")/../.."
name=$1; seed=$2; hx=$3; hz=$4; L=/tmp/deepworld-$name.log; P=run-test/server.properties
old=$(grep '^level-seed=' $P); trap 'sed -i "" "s/^level-seed=.*/$old/" $P' EXIT
sed -i '' "s/^level-seed=.*/level-seed=$seed/" $P
say() { echo "$1" > /tmp/dw-in; }
until_log() { for i in $(seq $2); do grep -qE "$1" $L && return 0; sleep 1; done; echo "timed out waiting for: $1"; return 1; }
printf '#sleep 1\n#waitfor CHECK FINISHED 1500\n' > /tmp/dw-$name.commands
rm -f $L /tmp/dw-$name.done; tools/test/run-test-server.sh $name /tmp/dw-$name.commands >/dev/null 2>&1 &
sleep 2; until_log 'Done \(|did not start' 200; sleep 7
say "tick sprint 2000000"
[ "$5" = pre ] && { say "execute in deepworld:shadow run forceload add $6 $7 $8 $9"; sleep 75; }
say "execute positioned $hx 70 $hz run deepworld sim dig 1"; until_log 'reached the floor' 300
for i in $(seq 100); do grep -q 'structure last_village at' $L && break; say "deepworld place lastvillage $hx 0 $hz"; sleep 3; done
until_log 'more lanterns in the Last' 90
read x y z <<< "$(grep 'structure last_village at' $L | head -1 | sed -E 's/.* at (-?[0-9]+), (-?[0-9]+), (-?[0-9]+) .*/\1 \2 \3/')"
for d in "0 0" "50 50" "-50 -50" "50 -50" "-50 50"; do read a b <<< "$d"; say "deepworld sim move $((x+a)) $y $((z+b))"; sleep 5; done
say "say CHECK FINISHED"; for i in $(seq 150); do [ -e /tmp/dw-$name.done ] && break; sleep 1; done
echo "== $name: seed $seed, hole $hx $hz, Last Village $x $y $z, suffocated $(grep -c 'Villager.*suffocated' $L), errors $(grep -E '/ERROR|Exception' $L | grep -vcE 'Error loading|spark')"
${PY:-/tmp/sparkvenv/bin/python} - $x $y $z <<'PY'
import sys
X, Y, Z = map(int, sys.argv[1:4])
src = open('tools/test/slice.py').read(); g = {}
for dim in ('minecraft/overworld', 'deepworld/shadow'):
    sys.argv = ['s', f'run-test/world/dimensions/{dim}/region', '/dev/null', 'y', '0', '0', '1', '0', '1']
    g = {}; exec(src[:src.index('def pixel(')], g)
    bells = []
    for cx in range((X - 190) >> 4, (X + 190 >> 4) + 1):
        for cz in range((Z - 190) >> 4, (Z + 190 >> 4) + 1):
            for sy in range(-127, -113):
                s = g['section'](cx, sy, cz)
                if s and 'bell' in s[0]:
                    bells += [(cx * 16 + x, sy * 16 + y, cz * 16 + z) for y in range(16) for x in range(16) for z in range(16)
                              if g['block'](cx * 16 + x, sy * 16 + y, cz * 16 + z) == 'bell']
    odd = [b for b in bells if abs(b[0] - X) > 108 or abs(b[2] - Z) > 108 or b[1] > Y + 22]
    print(f'{dim}: {len(bells)} bells, not the Last Village\'s own: {odd}')
PY
