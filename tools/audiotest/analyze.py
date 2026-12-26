#!/usr/bin/env python3
"""Throwaway: measures the audio listening test's recordings (needs numpy, scipy, matplotlib, ffmpeg).

  tools/audiotest/analyze.py <recording.wav> <server log> <client log of that run> <pack folder> [plots folder]

The client log gives when the recording started, the server log when things were sent. Times are found in the recording
by matching it against the decoded sound files, so they're good to a sample (0.02 ms). The start of the recording is only
known to a few ms, so "sent to heard" has that error; differences between sounds don't.
"""
import os, re, subprocess, sys
import numpy as np
from scipy.signal import butter, fftconvolve, sosfiltfilt

R = 48000


def read(path):
    raw = subprocess.run(['ffmpeg', '-loglevel', 'error', '-i', path, '-f', 'f32le', '-ar', str(R), '-ac', '2', '-'], capture_output=True, check=True).stdout
    return np.frombuffer(raw, '<f4').reshape(-1, 2).astype(float)


def ref(pack, name):
    return read(os.path.join(pack, 'assets/audiotest/sounds', name + '.ogg'))[:, 0]


def envelope(x, f, win=0.010):
    """Level and phase of a tone at f."""
    n = int(win * R)
    w = np.hanning(n)
    z = x * np.exp(-2j * np.pi * f * np.arange(len(x)) / R)
    return 2 * fftconvolve(z, w / w.sum(), 'same')


def find(x, r):
    """Where r starts in x, in samples (with a parabola for the fraction), and how sure (peak over the runner-up)."""
    c = fftconvolve(x, r[::-1], 'valid')
    i = int(np.argmax(np.abs(c)))
    a = np.abs(c)
    frac = 0.0
    if 0 < i < len(c) - 1:
        d = a[i - 1] - 2 * a[i] + a[i + 1]
        frac = 0.5 * (a[i - 1] - a[i + 1]) / d if d else 0.0
    away = np.concatenate([a[:max(0, i - 200)], a[i + 200:]])
    return i + frac, a[i] / (away.max() if len(away) else 1), c[i] / np.dot(r, r)


def db(v):
    return 20 * np.log10(np.maximum(v, 1e-9))


def stats(name, v, unit='ms'):
    v = np.asarray(v)
    print(f'  {name}: mean {v.mean():.2f}, sd {v.std():.2f}, min {v.min():.2f}, max {v.max():.2f} {unit} (n={len(v)})')


def main(wav, server, client, pack, plots=None):
    x = read(wav)
    begins = [int(m.group(1)) for m in re.finditer(r'timestamp="(\d+)"[^\n]*\n[^\n]*OpenAL initialized', open(client, errors='replace').read())]
    # A pack load reopens the sound device, and the recording starts again: the last one is ours.
    t0 = begins[-1]
    print(f'{os.path.basename(wav)}: {len(x) / R:.1f} s, peak {db(np.abs(x).max()):.1f} dBFS')
    runs, run = [], None
    for line in open(server, errors='replace'):
        if m := re.search(r'\) (\w+) (\w+) START at ([\d.]+)', line):
            run = dict(name=m[1], how=m[2], at=(float(m[3]) - t0) / 1e3, plays=[])
            if 0 <= run['at'] < len(x) / R:
                runs.append(run)
        elif (m := re.search(r'\) play (\w+) at ([\d.]+)', line)) and run:
            run['plays'].append((m[1], (float(m[2]) - t0) / 1e3))
        elif (m := re.search(r'\) (\w+) (\w+) END at ([\d.]+)', line)) and run:
            run['end'] = (float(m[3]) - t0) / 1e3
    cut = lambda a, b: x[max(0, int(a * R)):int(b * R)]
    for run in runs:
        print(f"\n== {run['name']} ({run['how']}), {run['at']:.1f} s into the recording")
        if run['name'] == 'fade':
            fade(cut(run['at'], run['at'] + 33), run, plots)
        elif run['name'] == 'layers':
            ra, rb = ref(pack, 'noise_a'), ref(pack, 'noise_b')
            lag, heard = [], []
            for (_, sent), (_, sent_b) in zip(run['plays'][::2], run['plays'][1::2]):
                part = cut(sent - 0.1, sent + 2.95).mean(1)
                a, sure_a, _ = find(part, ra[:2 * R])
                b, sure_b, _ = find(part, rb[:2 * R])
                if min(sure_a, sure_b) < 2:
                    print('  unsure match', sure_a, sure_b)
                    continue
                lag.append((b - a) / R * 1e3)
                heard.append(a / R * 1e3 - 100)
            print('  second layer minus first, ms:', ' '.join(f'{v:.2f}' for v in lag))
            stats('layer offset (absolute)', np.abs(lag))
            stats('sent to heard', heard)
        elif run['name'] == 'seam':
            r = ref(pack, 'seam')
            starts, heard = [], []
            for _, sent in run['plays']:
                part = cut(sent - 0.3, sent + 5.0).mean(1)
                i, sure, _ = find(part, r[:4 * R])
                if sure < 2:
                    print('  unsure match', sure)
                    continue
                starts.append((sent - 0.3) * 1e3 + i / R * 1e3)
                heard.append(i / R * 1e3 - 300)
            gaps = np.diff(starts) - 5000
            print('  seam error per pass, ms (+ is late):', ' '.join(f'{g:+.1f}' for g in gaps))
            stats('seam error', gaps)
            stats('seam error (absolute)', np.abs(gaps))
            stats('sent to heard', heard)
            print('  drift over all passes: %.1f ms' % (starts[-1] - starts[0] - 5000 * (len(starts) - 1)))
        elif run['name'] == 'short':
            env = np.abs(envelope(cut(run['at'], run['at'] + 18).mean(1), 440, 0.005))
            env /= np.median(env[int(3.2 * R):int(3.8 * R)])
            for label, at, length in (('0.25 s', 2, 0.25), ('0.5 s', 6, 0.5), ('1 s', 10, 1), ('2 s', 14, 2)):
                y = env[int((at - 0.1) * R):int((at + length + 0.3) * R)][::48]
                print(f'  {label} fade in: largest rise {np.abs(y[10:] - y[:-10]).max() * 100:.0f}% of full in 10 ms')
        elif run['name'] == 'pair':
            la, lb = ref(pack, 'noise_a_long'), ref(pack, 'noise_b_long')
            at = run['plays'][0][1]
            part = cut(at - 0.1, at + 4)
            a, sa, _ = find(part.sum(1), la[:2 * R])
            b, sb, _ = find(part.sum(1), lb[:2 * R])
            print(f'  start offset right minus left: {(b - a) / R * 1e3:.2f} ms (sure {sa:.1f}, {sb:.1f})')
            for label, s in (('straight left/right', 1), ('45 degrees', 6), ('turned, entities not yet moved', None), ('turned and followed', 11.5)):
                if s is None:
                    continue
                out = []
                for r, start in ((la, a), (lb, b)):
                    o = int((at - 0.1) * R + round(start))
                    seg, rr = x[o + int(s * R):o + int((s + 2) * R)], r[int(s * R):int((s + 2) * R)]
                    out.append([db(abs(np.dot(seg[:, c], rr) / np.dot(rr, rr))) for c in (0, 1)])
                print(f'  {label}: left file L {out[0][0]:.1f} dB, R {out[0][1]:.1f} dB; right file L {out[1][0]:.1f} dB, R {out[1][1]:.1f} dB')
            # Balance of the left file over the turn, in 50 ms pieces.
            o = int((at - 0.1) * R + round(a))
            bal = []
            for k in range(int(9.5 * 20), int(11 * 20)):
                seg, rr = x[o + k * 2400:o + k * 2400 + 2400], la[k * 2400:k * 2400 + 2400]
                g = [np.dot(seg[:, c], rr) / np.dot(rr, rr) for c in (0, 1)]
                bal.append(g[0] - g[1])
            bal = np.array(bal)
            print('  left file, L minus R level, every 50 ms round the turn:', ' '.join(f'{v:+.2f}' for v in bal))


def tones(wav, client, marks, *freqs):
    """analyze.py tones <wav> <client log> <marks file> <channel:hz>...: levels at and between the driver's marks, and any break."""
    x = read(wav)
    t0 = [int(m.group(1)) for m in re.finditer(r'timestamp="(\d+)"[^\n]*\n[^\n]*OpenAL initialized', open(client, errors='replace').read())][-1]
    events = [((int(l.split(' ', 1)[0]) - t0) / 1e3, l.split(' ', 1)[1].strip()[:60]) for l in open(marks)]
    events = [e for e in events if 0 < e[0] < len(x) / R]
    print('marks:', *(f'{a:.2f} {b}' for a, b in events if not b.startswith('audio')), sep='\n  ')
    for spec in freqs:
        c, f = spec.split(':')
        z = envelope(x[:, int(c)], float(f), 0.04)
        z[:int(max(0, events[0][0] - 3) * R)] = 0
        z[int((events[-1][0] + 25) * R):] = 0
        lev = np.abs(z)
        top = np.percentile(lev[lev > 0.002], 90) if (lev > 0.002).any() else 1
        on = lev > top * 0.02
        edges = np.flatnonzero(np.diff(on.astype(int)))
        edges = [0, *edges, len(on) - 1]
        print(f'{f} Hz, channel {c}, usual level {db(top):.1f} dBFS')
        for a, b in zip(edges, edges[1:]):
            if b - a < R * 0.5 or not on[(a + b) // 2]:
                continue
            seg = lev[a:b]
            line = f'  {a / R:.2f} to {b / R:.2f} s:'
            # A level per second, and jumps in phase (a break, or a loop of the wrong length).
            line += ' levels each s ' + ' '.join(f'{v / top:.3f}' for v in seg[R // 2::R])
            steady = np.flatnonzero(seg > top * 0.5)
            if len(steady) > R:
                i = np.arange(a + steady[0] + 960, a + steady[-1] - 960, 240)
                ph = np.unwrap(np.angle(z[i]))
                ph -= np.polyval(np.polyfit(i, ph, 1), i) if len(i) > 2 else 0
                # Compare the phase 20 ms apart, wider than the measuring window.
                jump = ph[4:] - ph[:-4]
                k = int(np.argmax(np.abs(jump)))
                line += f'\n     largest phase jump {jump[k] / (2 * np.pi * float(f)) * 1e3:+.3f} ms at {i[k] / R:.2f} s'
            print(line)


def fade(seg, run, plots):
    m = seg.mean(1)
    env = np.abs(envelope(m, 440))
    full = np.median(env[int(8.3 * R):int(8.7 * R)])
    e = env / full
    high = sosfiltfilt(butter(6, 1500, 'high', fs=R, output='sos'), m)
    print(f'  left/right difference at full volume: {db(np.sqrt(np.mean(seg[int(8.3*R):int(8.7*R),0]**2)) / np.sqrt(np.mean(seg[int(8.3*R):int(8.7*R),1]**2))):.2f} dB')
    for label, start, rising, indb in (('in, even amplitude', 2, True, False), ('out, even amplitude', 9, False, False), ('in, even dB', 16, True, True), ('out, even dB', 23, False, True)):
        a, b = int((start - 0.2) * R), int((start + 6.6) * R)
        y = e[a:b] * 0.99  # full is the fader's top, 0.99
        k = np.arange(len(y)) / R
        # Fit the delay, then compare with the smooth fade that was asked for.
        def want(delay):
            p = np.clip((k - 0.2 - delay) / 6, 0, 1)
            p = p if rising else 1 - p
            return np.where(p > 0, 10 ** (-60 * (1 - p) / 20), 0) if indb else p
        delays = np.arange(-0.05, 0.3, 0.001)
        delay = delays[np.argmin([np.mean((y - want(d)) ** 2) for d in delays])]
        w = want(delay)
        inside = (w > 0.01) & (w < 0.985)
        err = y - w
        every = y[inside][::240]  # 5 ms
        steps = np.abs(np.diff(every))
        idle = steps < 0.0004 if not indb else np.abs(np.diff(db(every))) < 0.02
        longest = max((len(s) for s in ''.join('1' if i else '0' for i in idle).split('0')), default=0) * 5
        loud = w > 0.1
        d = np.abs(db(y[inside & loud][240:]) - db(y[inside & loud][:-240]))
        hiss = np.sqrt(np.mean(high[a:b][inside] ** 2)) / (full / np.sqrt(2))
        print(f'  {label}: largest error {np.abs(err[inside]).max() * 100:.2f}% of full, rms {np.sqrt(np.mean(err[inside] ** 2)) * 100:.2f}%, '
              f'fastest change {d.max():.2f} dB in 5 ms (above -20 dB), longest still stretch {longest} ms, side noise above 1.5 kHz {db(hiss):.0f} dB, delay {delay * 1e3:.0f} ms')
    for label, at in (('jump up', 30), ('jump down', 31)):
        y = e[int((at - 0.05) * R):int((at + 0.4) * R)]
        lo, hi = (0.1, 0.9)
        above = np.where((y[:-1] < hi) != (y[1:] < hi))[0], np.where((y[:-1] < lo) != (y[1:] < lo))[0]
        if len(above[0]) and len(above[1]):
            print(f'  {label}: 10% to 90% takes {abs(above[0][0] - above[1][0]) / R * 1e3:.1f} ms (the measuring window itself is about 5)')
    if plots:
        import matplotlib
        matplotlib.use('Agg')
        import matplotlib.pyplot as plt
        os.makedirs(plots, exist_ok=True)
        fig, ax = plt.subplots(2, 1, figsize=(11, 6))
        k = np.arange(len(e))[::48] / R
        ax[0].plot(k, e[::48])
        ax[0].set(title=f"Fader level, sent by {run['how']}", xlabel='seconds', ylabel='level')
        s = slice(int(4.5 * R), int(5.5 * R), 24)
        ax[1].plot(np.arange(len(e))[s] / R, e[s])
        ax[1].set(title='one second of the first fade', xlabel='seconds', ylabel='level')
        fig.tight_layout()
        fig.savefig(os.path.join(plots, f"fade-{run['how']}.png"), dpi=110)


if __name__ == '__main__':
    tones(*sys.argv[2:]) if sys.argv[1] == 'tones' else main(*sys.argv[1:])
