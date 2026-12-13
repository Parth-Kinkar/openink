"""Find the steadiest stretch of each candidate recording.

usage: analyse.py <cands.txt> <audio dir> <out dir> [segment seconds]
Writes <out>/report.json and a spectrogram PNG per file.
"""
import json, subprocess, sys, os
import numpy as np
from scipy import signal

SR = 16000
HOP = 0.05  # 50 ms frames


def decode(path, sr=SR, channels=1):
    out = subprocess.run(
        ["ffmpeg", "-v", "error", "-i", path, "-ac", str(channels), "-ar", str(sr), "-f", "f32le", "-"],
        capture_output=True,
    ).stdout
    a = np.frombuffer(out, dtype=np.float32)
    return a.reshape(-1, channels) if channels > 1 else a


def features(x):
    hop = int(SR * HOP)
    f, t, Z = signal.stft(x, SR, nperseg=1024, noverlap=1024 - hop, boundary=None)
    P = np.abs(Z) ** 2 + 1e-12
    # 24 log-spaced bands, 60 Hz .. 7.5 kHz
    edges = np.geomspace(60, 7500, 25)
    bands = np.stack([P[(f >= lo) & (f < hi)].sum(0) for lo, hi in zip(edges[:-1], edges[1:])])
    B = 10 * np.log10(bands)
    level = 10 * np.log10(P.sum(0))
    low = 10 * np.log10(P[(f >= 20) & (f < 120)].sum(0))
    return B, level, low


def rolling_median(v, n):
    pad = np.pad(v, (n // 2, n // 2), mode="edge")
    return np.array([np.median(pad[i:i + n]) for i in range(len(v))])


def analyse(path, seg_s):
    x = decode(path)
    if len(x) < SR * 20:
        return None
    B, level, low = features(x)
    n = B.shape[1]
    med_spec = np.median(B, axis=1, keepdims=True)
    # novelty: how far each frame's spectrum is from the file's typical spectrum (1-s smoothed)
    nov = np.sqrt(np.mean((B - med_spec) ** 2, axis=0))
    k = int(1 / HOP)
    nov_s = np.convolve(nov, np.ones(k) / k, mode="same")
    # transients: level jumps above the local (10 s) median
    lm = rolling_median(level[::4], int(10 / HOP / 4))
    lm = np.repeat(lm, 4)[:n]
    jump = level - lm
    lowm = np.repeat(rolling_median(low[::4], int(10 / HOP / 4)), 4)[:n]
    bump = low - lowm
    seg = int(seg_s / HOP)
    if n <= seg:
        seg = n - 1
    step = int(5 / HOP)
    best = None
    for s in range(0, n - seg, step):
        e = s + seg
        spikes = np.sum(jump[s:e] > 9) * HOP  # seconds of loud jumps
        bumps = np.sum(bump[s:e] > 10) * HOP  # seconds of low thumps
        novelty = np.percentile(nov_s[s:e], 95)
        drift = abs(np.mean(level[s:s + k * 10]) - np.mean(level[e - k * 10:e]))
        score = novelty + 0.5 * spikes + 0.5 * bumps + 0.3 * drift
        if best is None or score < best[0]:
            best = (score, s * HOP, spikes, bumps, novelty, drift)
    return {
        "duration": round(len(x) / SR, 1),
        "score": round(float(best[0]), 2), "start": best[1], "len": round(seg * HOP, 1),
        "spikes_s": round(float(best[2]), 2), "bumps_s": round(float(best[3]), 2),
        "novelty95": round(float(best[4]), 2), "drift_db": round(float(best[5]), 2),
        "level_db": round(float(np.median(level)), 1),
    }


def spectrogram_png(path, out_png, start, length):
    subprocess.run([
        "ffmpeg", "-v", "error", "-y", "-ss", str(start), "-t", str(length), "-i", path,
        "-lavfi", "showspectrumpic=s=1200x300:legend=0:scale=log:fscale=log:color=magma", out_png,
    ])


def main():
    cands, adir, odir = sys.argv[1], sys.argv[2], sys.argv[3]
    seg_s = float(sys.argv[4]) if len(sys.argv) > 4 else 150
    os.makedirs(odir, exist_ok=True)
    report = []
    for line in open(cands):
        cat, sid, user = line.split()
        p = os.path.join(adir, sid + ".ogg")
        if not os.path.exists(p):
            continue
        r = analyse(p, seg_s)
        if r is None:
            continue
        r.update(cat=cat, id=sid, user=user)
        spectrogram_png(p, os.path.join(odir, f"{cat}_{sid}.png"), r["start"], r["len"])
        report.append(r)
        print(cat, sid, r, flush=True)
    json.dump(report, open(os.path.join(odir, "report.json"), "w"), indent=1)


if __name__ == "__main__":
    main()
