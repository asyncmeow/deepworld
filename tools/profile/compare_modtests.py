#!/usr/bin/env python3
"""Compares tools/test/modtest.sh passes: /tmp/deepworld-mod-<setup>.log for each setup given.

  tools/profile/compare_modtests.py baseline lithium krypton ...

Per setup, over the dig (from the first netstats line to "reached the floor"): server tick time
(average, p95 and worst of the 5 s maxima), time the dig took, sections copied and main-thread fill time,
heap, plus the copy check (sections compared, exact matches, worst mismatch count) and any errors.
"""
import re, sys
from datetime import datetime


def secs(t):
    return datetime.strptime(t, '%H:%M:%S')


def pct(v, p):
    v = sorted(v)
    return v[min(len(v) - 1, int(len(v) * p))] if v else 0


print(f'{"setup":40} {"mspt avg":>8} {"p95 max":>8} {"worst":>7} {"dig s":>6} {"sections":>8} {"fill ms":>8} '
      f'{"heap MB":>8} {"compare":>12} {"errors":>6}')
for setup in sys.argv[1:]:
    path = f'/tmp/deepworld-mod-{setup}.log'
    try:
        lines = open(path, errors='replace').read().splitlines()
    except FileNotFoundError:
        print(f'{setup:40} (no log)')
        continue
    avg, mx, heap = [], [], []
    start = end = None
    sections = fill_ms = 0
    compares = []
    errors = 0
    digging = True
    for line in lines:
        t = line[1:9]
        if 'reached the floor' in line:
            end = t
            digging = False
        m = re.search(r'\[netstats\].*mspt_avg=([\d.]+) mspt_max=([\d.]+) loaded=\d+ heap=(\d+)MB', line)
        if m and digging:
            if start is None:
                start = t
            avg.append(float(m[1]))
            mx.append(float(m[2]))
            heap.append(int(m[3]))
        m = re.search(r'Fill: (\d+) sections in \d+ chunks, ([\d.]+) ms main-thread', line)
        if m and digging:
            sections += int(m[1])
            fill_ms += float(m[2])
        m = re.search(r'Section mismatches: (-?\d+)', line)
        if m:
            compares.append(int(m[1]))
        if re.search(r'Mixin apply failed|InjectionError|Crash report|Exception in server tick|\[Server thread/ERROR\]', line):
            errors += 1
    # Skip the first 30 s (spawn loading, the same for every setup).
    avg_d, mx_d = avg[6:], mx[6:]
    dig = (secs(end) - secs(start)).seconds if start and end else -1
    ok = sum(1 for c in compares if c == 0)
    cmp = f'{ok}/{len(compares)} max {max(compares) if compares else "-"}'
    print(f'{setup:40} {sum(avg_d) / max(1, len(avg_d)):8.1f} {pct(mx_d, .95):8.0f} {max(mx_d or [0]):7.0f} {dig:6d} '
          f'{sections:8d} {fill_ms:8.0f} {max(heap or [0]):8d} {cmp:>12} {errors:6d}')
