#!/usr/bin/env python3
"""Summarises a profiles/<name>/ folder from tools/test/profile-with-client.sh.

  tools/profile/analyze_run.py profiles/run2

Prints per phase (from the "PHASE <name>" chat lines, which mark the END of each phase):
  server tick time (avg / p95 / max of the 5 s netstats lines), bytes sent (raw and on the wire),
  client FPS (min / p10 / median, from Minecraft's own JFR ClientFps event),
then the client's hottest methods by thread, and Deep World's share of each spark profile.
Needs a JDK with the `jfr` tool (JFR env var, or found through java_home).
"""
import collections, glob, json, os, re, subprocess, sys, tempfile

RUN = sys.argv[1]
JFR = os.environ.get('JFR') or os.path.join(
    subprocess.run(['/usr/libexec/java_home'], capture_output=True, text=True).stdout.strip(), 'bin', 'jfr')
UNITS = {'MB': 1024.0, 'KB': 1.0, 'B': 1 / 1024}


def kb(v, u):
    return float(v) * UNITS[u]


def jfr_events(path, event, depth=None):
    args = [JFR, 'print', '--json', '--events', event]
    if depth:
        args[2:2] = ['--stack-depth', str(depth)]
    with tempfile.NamedTemporaryFile(suffix='.json') as tmp:
        with open(tmp.name, 'w') as out:
            subprocess.run(args + [path], stdout=out, check=True)
        return json.load(open(tmp.name))['recording']['events']


def pct(values, p):
    v = sorted(values)
    return v[min(len(v) - 1, int(len(v) * p))] if v else 0


# --- server log: phases and netstats lines --------------------------------------------------
phases, rows = [], []
start = None
for line in open(os.path.join(RUN, 'server.log'), errors='replace'):
    t = line[1:9]
    m = re.search(r'\[netstats\] \S+ raw=([\d.]+)(MB|KB|B)/s wire=([\d.]+)(MB|KB|B)/s .*mspt_avg=([\d.]+) mspt_max=([\d.]+) loaded=(\d+) heap=(\d+)MB(?: player=\S+@-?\d+,(-?\d+),)?', line)
    if m:
        start = start or t
        rows.append(dict(t=t, raw=kb(m[1], m[2]), wire=kb(m[3], m[4]), avg=float(m[5]), max=float(m[6]),
                         loaded=int(m[7]), heap=int(m[8]), y=m[9]))
    m = re.search(r'\[Server\] PHASE (\S+)', line)
    if m:
        phases.append((m[1], t))

bounds = []
prev = start or '00:00:00'
for name, end in phases:
    bounds.append((name, prev, end))
    prev = end

# --- client FPS -----------------------------------------------------------------------------
mc_jfr = sorted(glob.glob(os.path.join(RUN, 'client-2*.jfr')))
fps = []
if mc_jfr:
    fps = [(e['values']['startTime'][11:19], e['values']['fps']) for e in jfr_events(mc_jfr[0], 'minecraft.ClientFps')]

print(f'{"phase":14} {"secs":>5} {"mspt avg":>8} {"p95":>6} {"max":>6} {"raw MB/s":>9} {"wire KB/s":>9} {"fps min":>7} {"p10":>4} {"med":>4}')
for name, a, b in bounds:
    r = [x for x in rows if a <= x['t'] < b]
    f = [v for t, v in fps if a <= t < b]
    if not r:
        continue
    secs = 5 * len(r)
    print(f'{name:14} {secs:5d} {sum(x["avg"] for x in r) / len(r):8.1f} {pct([x["max"] for x in r], .95):6.0f} '
          f'{max(x["max"] for x in r):6.0f} {sum(x["raw"] for x in r) / len(r) / 1024:9.1f} '
          f'{sum(x["wire"] for x in r) / len(r):9.0f} {min(f) if f else 0:7d} {pct(f, .1):4d} {pct(f, .5):4d}')

# Depth bands in the descent (every 250 blocks).
print('\nby depth (player Y), descent only:')
bands = collections.defaultdict(list)
for x in rows:
    if x['y'] is not None and int(x['y']) < 60:
        bands[int(x['y']) // 250 * 250].append(x)
fps_by_t = dict(fps)
for band in sorted(bands, reverse=True):
    r = bands[band]
    f = [fps_by_t[x['t']] for x in r if x['t'] in fps_by_t]
    print(f'  y {band:6d}: mspt avg {sum(x["avg"] for x in r) / len(r):5.1f} max {max(x["max"] for x in r):6.0f}  '
          f'raw {sum(x["raw"] for x in r) / len(r) / 1024:5.1f} MB/s  fps min {min(f) if f else "-"}')

# --- client CPU by thread -------------------------------------------------------------------
cj = os.path.join(RUN, 'client-jvm.jfr')
if os.path.exists(cj):
    by_thread = collections.Counter()
    incl = collections.defaultdict(collections.Counter)
    for e in jfr_events(cj, 'jdk.ExecutionSample', 64):
        v = e['values']
        t = re.sub(r'[\d\-# ]+$', '', v['sampledThread']['javaName'] or '?')
        by_thread[t] += 1
        frames = {f['method']['type']['name'].split('/')[-1] + '.' + f['method']['name'] for f in v['stackTrace']['frames']}
        for f in frames:
            incl[t][f] += 1
    total = sum(by_thread.values())
    print(f'\nclient CPU samples: {total}')
    keys = ('SectionCompiler.compile', 'LevelLightEngine.runLightUpdates', 'handleLevelChunkWithLight',
            'LevelRenderer.render', 'ClientLevel.tickEntities', 'animateTick', 'PacketDecoder.decode',
            'handleLightUpdatePacket', 'handleChunkBlocksUpdate')
    for t, n in by_thread.most_common(4):
        print(f'  {100 * n / total:5.1f}% {t}')
        for k in keys:
            hits = sum(c for f, c in incl[t].items() if f.endswith(k))
            if hits * 100 >= n:
                print(f'          {100 * hits / n:5.1f}% of thread  {k}')
