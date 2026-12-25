"""Makes the bundled alarm sound, app/src/main/res/raw/sunrise.wav.

The sound is calculated, so there is no licence to track. Run it only to change the sound:
    python scripts/make_sound.py
"""
import array
import math
import pathlib
import wave

RATE = 22_050
SECONDS = 8
# Start time, frequency: a rising pentatonic pattern in C major.
NOTES = [(0.0, 523.25), (0.5, 587.33), (1.0, 659.25), (1.5, 783.99), (2.0, 880.00), (2.75, 1046.50),
         (4.0, 659.25), (4.5, 783.99), (5.0, 880.00), (5.5, 1046.50), (6.0, 1174.66), (6.5, 1318.51)]

samples = [0.0] * (RATE * SECONDS)
for start, frequency in NOTES:
    first = int(start * RATE)
    for i in range(int(1.4 * RATE)):
        t = i / RATE
        level = min(1.0, t / 0.008) * math.exp(-3.2 * t)
        tone = sum(
            gain * math.sin(2 * math.pi * frequency * part * t)
            for part, gain in ((1, 1.0), (2, 0.45), (3, 0.2), (4.2, 0.08))
        )
        # Wraps round the end, so the loop has no gap or click.
        samples[(first + i) % len(samples)] += level * tone

peak = max(abs(s) for s in samples)
data = array.array("h", (int(s / peak * 30_000) for s in samples))
target = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/res/raw/sunrise.wav"
target.parent.mkdir(parents=True, exist_ok=True)
with wave.open(str(target), "wb") as out:
    out.setnchannels(1)
    out.setsampwidth(2)
    out.setframerate(RATE)
    out.writeframes(data.tobytes())
print(target, target.stat().st_size)
