"""Cut a seamless loop out of a recording.

usage: make_loop.py <in> <out.wav> <start s> <length s> [crossfade s] [highpass Hz]
The loop is <length> long; the <crossfade> seconds after it are blended into its start,
so playing it end-to-start has no seam. Output: 48 kHz stereo float WAV, not yet levelled.
"""
import subprocess, sys
import numpy as np

SR = 48000


def decode(path, start, dur, hp):
    af = f"highpass=f={hp}:poles=2," if hp > 0 else ""
    out = subprocess.run(
        ["ffmpeg", "-v", "error", "-ss", str(start), "-t", str(dur), "-i", path,
         "-af", af + "aresample=48000", "-ac", "2", "-ar", str(SR), "-f", "f32le", "-"],
        capture_output=True,
    ).stdout
    return np.frombuffer(out, dtype=np.float32).reshape(-1, 2).copy()


def main():
    src, dst = sys.argv[1], sys.argv[2]
    start, length = float(sys.argv[3]), float(sys.argv[4])
    xf = float(sys.argv[5]) if len(sys.argv) > 5 else 6.0
    hp = float(sys.argv[6]) if len(sys.argv) > 6 else 40.0
    a = decode(src, start, length + xf, hp)
    n, x = int(length * SR), int(xf * SR)
    if len(a) < n + x:
        raise SystemExit(f"too short: {len(a) / SR:.1f}s")
    loop = a[:n].copy()
    t = np.linspace(0, np.pi / 2, x, dtype=np.float32)[:, None]
    # equal-power: the tail (continuing past the end) fades out while the start fades in
    loop[:x] = a[:x] * np.sin(t) + a[n:n + x] * np.cos(t)
    subprocess.run(
        ["ffmpeg", "-v", "error", "-y", "-f", "f32le", "-ar", str(SR), "-ac", "2", "-i", "-",
         "-c:a", "pcm_f32le", dst], input=loop.tobytes(), check=True)


if __name__ == "__main__":
    main()
