"""Prototype generated Wind and Ocean (to be ported to Kotlin FocusSynth if approved).

usage: gen_nature.py <out dir> [seconds]
"""
import subprocess, sys
import numpy as np
from scipy import signal

SR = 48000
BLOCK = 256


def smooth_random(n_blocks, rate_hz, rng, lo=0.0, hi=1.0):
    """Slowly wandering value per block: low-passed noise scaled to lo..hi."""
    fb = SR / BLOCK
    x = rng.standard_normal(n_blocks + 2000)
    b, a = signal.butter(2, rate_hz / (fb / 2))
    y = signal.lfilter(b, a, x)[2000:]
    y = (y - y.min()) / (y.max() - y.min())
    return lo + (hi - lo) * y


def pink(n, rng):
    w = rng.uniform(-1, 1, n)
    b, a = [0.049922035, -0.095993537, 0.050612699, -0.004408786], [1, -2.494956002, 2.017265875, -0.522189400]
    p = signal.lfilter(b, a, w)
    return p / np.sqrt(np.mean(p ** 2))


def brown(n, rng):
    w = rng.uniform(-1, 1, n)
    y = signal.lfilter([0.02 / 1.02], [1, -1 / 1.02], w)
    return y / np.sqrt(np.mean(y ** 2))


def varying_filter(x, kind, freqs, q=0.9):
    """Biquad whose cutoff/centre changes every block (coefficients per block, state carried)."""
    out = np.empty_like(x)
    zi = np.zeros(2)
    for i, f in enumerate(freqs):
        s = slice(i * BLOCK, (i + 1) * BLOCK)
        if s.start >= len(x):
            break
        w0 = 2 * np.pi * f / SR
        al = np.sin(w0) / (2 * q)
        c = np.cos(w0)
        if kind == "bp":
            b = np.array([al, 0, -al])
        else:  # low-pass
            b = np.array([(1 - c) / 2, 1 - c, (1 - c) / 2])
        a = np.array([1 + al, -2 * c, 1 - al])
        out[s], zi = signal.lfilter(b / a[0], a / a[0], x[s], zi=zi)
    return out


def wind(sec, seed):
    rng = np.random.default_rng(seed)
    n = sec * SR
    nb = n // BLOCK + 1
    gust = smooth_random(nb, 0.08, rng, 0.0, 1.0) ** 1.6  # mostly calm, sometimes strong
    chans = []
    for ch in range(2):
        g = np.roll(gust, ch * 40)  # the gust reaches one ear a little later
        centre = 250 + 1100 * g + 120 * smooth_random(nb, 0.5, rng)
        y = varying_filter(pink(n, rng), "bp", centre, q=1.4)
        # a softer, lower body underneath
        body = varying_filter(brown(n, rng), "lp", 180 + 300 * g, q=0.7)
        amp = np.repeat(0.35 + 0.65 * g, BLOCK)[:n]
        chans.append((y * 0.8 + body * 0.5) * amp)
    return np.stack(chans, 1)


def ocean(sec, seed):
    rng = np.random.default_rng(seed)
    n = sec * SR
    t = np.arange(n // BLOCK + 1) * BLOCK / SR
    env = np.zeros_like(t)
    pos = 0.0
    while pos < sec + 15:
        period = rng.uniform(7, 12)
        rise, height = rng.uniform(2.2, 3.5), rng.uniform(0.6, 1.0)
        tt = t - pos
        up = (tt >= 0) & (tt < rise)
        env[up] = np.maximum(env[up], height * np.sin(np.pi / 2 * tt[up] / rise) ** 2)
        down = tt >= rise
        env[down] = np.maximum(env[down], height * np.exp(-(tt[down] - rise) / rng.uniform(2.0, 3.5)))
        pos += period
    env = np.convolve(env, np.ones(30) / 30, mode="same")
    chans = []
    for ch in range(2):
        e = np.roll(env, ch * 25)
        cutoff = 220 + 2600 * e ** 1.5
        wash = varying_filter(pink(n, rng), "lp", cutoff, q=0.6)
        rumble = varying_filter(brown(n, rng), "lp", np.full(len(e), 160.0), q=0.7)
        amp = np.repeat(0.18 + 0.82 * e, BLOCK)[:n]
        chans.append(wash * amp + rumble * 0.35)
    return np.stack(chans, 1)


def write(path, y):
    y = y / np.sqrt(np.mean(y ** 2)) * 10 ** (-19 / 20)
    subprocess.run(["ffmpeg", "-nostdin", "-v", "error", "-y", "-f", "f32le", "-ar", str(SR), "-ac", "2", "-i", "-", path],
                   input=y.astype(np.float32).tobytes(), check=True)


if __name__ == "__main__":
    out = sys.argv[1]
    sec = int(sys.argv[2]) if len(sys.argv) > 2 else 90
    write(f"{out}/wind.wav", wind(sec, 7))
    write(f"{out}/ocean.wav", ocean(sec, 11))
