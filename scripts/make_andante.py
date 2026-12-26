"""Sun Alarm default sound: loop cut from Kevin MacLeod's "Ranz des Vaches" (Rossini).

python3 make_andante.py SOURCE.mp3 OUTPUT_DIR    Needs numpy and ffmpeg.
"""
import subprocess, sys, wave
from pathlib import Path
import numpy as np

SR = 48000
src, out = sys.argv[1], Path(sys.argv[2]); out.mkdir(parents=True, exist_ok=True)
raw = subprocess.run(["ffmpeg", "-v", "error", "-i", src, "-ar", str(SR), "-ac", "2", "-f", "f32le", "-"], check=True, capture_output=True).stdout
x = np.frombuffer(raw, "<f4").reshape(-1, 2).astype(float)

# Phrases begin where the music comes back after a rest.
hop = SR // 200
level = np.sqrt(np.add.reduceat((x ** 2).mean(1), np.arange(0, len(x), hop)) / hop)
starts, quiet = [], 0
for i, v in enumerate(level):
    if v < .003: quiet += 1
    elif v > .01:
        if quiet > 60: starts.append(i * hop / SR)
        quiet = 0
main = [t for t in starts if t > 20]
print("phrase starts", [round(t, 2) for t in starts])
period = float(np.median(np.diff(main)))
first = main[1] - .03                                  # leaves out the introduction and the first phrase
a, b = round(first * SR), round((main[-1] - .03 + period - 1.2) * SR)   # the last phrase is shorter; keep the usual rest
y = np.zeros((b - a, 2)); part = x[a:b]; y[:len(part)] = part
n = SR // 100
y[:n] *= np.linspace(0, 1, n)[:, None]; y[-n:] *= np.linspace(1, 0, n)[:, None]
y = np.tanh(y * 1.25) / np.tanh(1.25)                  # gently lifts the soft notes
y *= .84 / np.abs(y).max()
print(f"cut {first:.2f} to {b / SR:.2f} s, loop {len(y) / SR:.2f} s, phrase length {period:.2f} s")
pcm = (y * 32767).round().astype("<i2").tobytes()
with wave.open(str(out / "ranz_des_vaches_rossini.wav"), "wb") as w:
    w.setnchannels(2); w.setsampwidth(2); w.setframerate(SR); w.writeframes(pcm)
