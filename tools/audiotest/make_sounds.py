#!/usr/bin/env python3
"""Throwaway: makes the placeholder sounds and the resource pack for the audio listening test.

  tools/audiotest/make_sounds.py <out folder>     (needs numpy and ffmpeg with libvorbis)

Writes <out>/wav/*.wav, <out>/pack/ and <out>/pack.zip. To try real clips, put WAV files of the same names in
tools/audiotest/clips/ (listen_low, listen_high: mono; bed_a, bed_b: stereo): they're used instead of the placeholders.
The measuring sounds (tone, noise_*, seam) should stay as they are, because analyze.py knows them.
"""
import json, os, shutil, subprocess, sys, zipfile
import numpy as np

R = 48000
HERE = os.path.dirname(os.path.abspath(__file__))


def t(s):
    return np.arange(int(round(s * R))) / R


def tone(f, s, a=0.25):
    return a * np.sin(2 * np.pi * f * t(s))


def noise(seed, s, a=0.12, lo=400, hi=6000):
    """Band-limited noise that is the same every time, so its position in a recording can be found to the sample."""
    n = int(round(s * R))
    spec = np.fft.rfft(np.random.default_rng(seed).standard_normal(n))
    f = np.fft.rfftfreq(n, 1 / R)
    spec[(f < lo) | (f > hi)] = 0
    x = np.fft.irfft(spec, n)
    return a * x / x.std() / 3


def pad(freqs, s, a, fade=0.0):
    """Soft chord whose partials all fit a whole number of cycles in s, so it loops cleanly."""
    x = np.zeros(int(round(s * R)))
    for i, f in enumerate(freqs):
        k = round(f * s)
        slow = round(0.13 * (i + 1) * s) / s
        x += np.sin(2 * np.pi * k / s * t(s)) * (0.7 + 0.3 * np.sin(2 * np.pi * slow * t(s) + i)) / (1 + 0.4 * i)
    x *= a / np.abs(x).max()
    if fade:
        n = int(fade * R)
        x[:n] *= np.linspace(0, 1, n) ** 2
        x[-n:] *= np.linspace(1, 0, n) ** 2
    return x


def main(out):
    wav, pack = os.path.join(out, 'wav'), os.path.join(out, 'pack')
    shutil.rmtree(pack, ignore_errors=True)
    snd = os.path.join(pack, 'assets/audiotest/sounds')
    os.makedirs(wav, exist_ok=True)
    os.makedirs(snd)
    seam = noise(3, 6)
    n = R // 2
    seam[-n:] *= np.linspace(1, 0, n)
    sounds = {
        'tone': tone(440, 45), 'tone_record': tone(1000, 45, 0.1), 'noise_a': noise(1, 2.5), 'noise_b': noise(2, 2.5),
        'noise_a_long': noise(1, 16), 'noise_b_long': noise(2, 16), 'seam': seam,
        # Whole cycles in 8 s, left and right different: a break or a wrong loop length shows as a jump in phase.
        'bed_a': np.stack([tone(300, 8, 0.15), tone(500, 8, 0.15)], 1), 'bed_b': np.stack([tone(700, 8, 0.15), tone(900, 8, 0.15)], 1),
        'music': tone(1500, 120, 0.1), 'silence': np.zeros(R * 120),
        'listen_bed': np.stack([pad([55, 110.3, 164.8, 220.5], 12, 0.2), pad([55, 109.7, 165.2, 277.2], 12, 0.2)], 1),
        'listen_low': pad([82.4, 164.8, 246.9, 329.6], 34, 0.25, 4), 'listen_high': pad([440, 554.4, 659.3, 987.8], 34, 0.15, 4),
    }
    events = {}
    for name, x in sounds.items():
        path = os.path.join(wav, name + '.wav')
        clip = os.path.join(HERE, 'clips', name + '.wav')
        if not os.path.exists(clip):
            channels = 1 if x.ndim == 1 else 2
            data = (np.clip(x, -1, 1) * 32767).round().astype('<i2').tobytes()
            subprocess.run(['ffmpeg', '-y', '-loglevel', 'error', '-f', 's16le', '-ar', str(R), '-ac', str(channels), '-i', '-', path], input=data, check=True)
            clip = path
        subprocess.run(['ffmpeg', '-y', '-loglevel', 'error', '-i', clip, '-map_metadata', '-1', '-c:a', 'libvorbis', '-q:a', '6', os.path.join(snd, name + '.ogg')], check=True)
        events[name] = {'sounds': [{'name': 'audiotest:' + name, 'stream': True, 'attenuation_distance': 10000}]}
    json.dump(events, open(os.path.join(pack, 'assets/audiotest/sounds.json'), 'w'), indent=1)
    json.dump({'pack': {'description': 'audio test', 'min_format': 104, 'max_format': 104}}, open(os.path.join(pack, 'pack.mcmeta'), 'w'))
    with zipfile.ZipFile(os.path.join(out, 'pack.zip'), 'w', zipfile.ZIP_STORED) as z:
        for d, _, files in os.walk(pack):
            for f in files:
                z.write(os.path.join(d, f), os.path.relpath(os.path.join(d, f), pack))
    print(out, os.path.getsize(os.path.join(out, 'pack.zip')) // 1024, 'KB')


if __name__ == '__main__':
    main(sys.argv[1])
