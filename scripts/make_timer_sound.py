"""Makes the sound of the timer, app/src/main/res/raw/timer.wav: three short, bright notes and a pause.

It is calculated like the sound of the alarm, so there is no licence to track. Run it only to change the sound:
    python scripts/make_timer_sound.py
"""
import array
import math
import pathlib
import wave

RATE = 22_050
SECONDS = 2
NOTES = [(0.0, 1318.51), (0.18, 1318.51), (0.36, 1760.00)]

samples = [0.0] * (RATE * SECONDS)
for start, frequency in NOTES:
    first = int(start * RATE)
    for i in range(int(0.9 * RATE)):
        t = i / RATE
        level = min(1.0, t / 0.004) * math.exp(-7 * t)
        tone = sum(gain * math.sin(2 * math.pi * frequency * part * t) for part, gain in ((1, 1.0), (2, 0.35), (3, 0.12)))
        samples[(first + i) % len(samples)] += level * tone

peak = max(abs(s) for s in samples)
data = array.array("h", (int(s / peak * 30_000) for s in samples))
target = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/res/raw/timer.wav"
with wave.open(str(target), "wb") as out:
    out.setnchannels(1)
    out.setsampwidth(2)
    out.setframerate(RATE)
    out.writeframes(data.tobytes())
print(target, target.stat().st_size)
