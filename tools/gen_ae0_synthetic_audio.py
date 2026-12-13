#!/usr/bin/env python3
"""Regenerate AE.0 synthetic rhythm fixtures (deterministic)."""

from __future__ import annotations

import math
import struct
import wave
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "src" / "test" / "resources" / "audio" / "ae0"

SPECS = (
    ("s01.wav", 32.0, 120.0),
    ("s02.wav", 64.0, 110.0),
    ("s03.wav", 48.0, 128.0),
)


def write_click_track(path: Path, duration_s: float, bpm: float, sample_rate: int = 22050) -> None:
    n = int(duration_s * sample_rate)
    beat = 60.0 / bpm
    # Exclude the exact duration boundary: no samples remain after that frame.
    max_beat_index = int(duration_s / beat + 1e-9)
    beat_times: list[float] = []
    for beat_index in range(max_beat_index + 1):
        t = beat_index * beat
        if t >= duration_s - 1e-9:
            break
        if int(t * sample_rate) >= n:
            break
        beat_times.append(round(t, 6))

    samples = [0.0] * n
    click_len = int(0.02 * sample_rate)
    for beat_index, bt in enumerate(beat_times):
        start = int(bt * sample_rate)
        # Integer beat index: every 4th beat is a downbeat (bar).
        bar = beat_index % 4 == 0
        amp = 0.9 if bar else 0.45
        for i in range(click_len):
            idx = start + i
            if idx >= n:
                break
            env = 1.0 - (i / click_len)
            freq = 180.0 if bar else 220.0
            samples[idx] += amp * env * math.sin(2 * math.pi * freq * (i / sample_rate))
    for i in range(n):
        t = i / sample_rate
        samples[i] += 0.03 * math.sin(2 * math.pi * 55 * t)
        samples[i] = max(-1.0, min(1.0, samples[i]))
    with wave.open(str(path), "w") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(sample_rate)
        w.writeframes(b"".join(struct.pack("<h", int(s * 32767)) for s in samples))
    path.with_suffix(".beats.txt").write_text(
        f"SYNTHETIC\nBPM={bpm}\nDURATION={duration_s}\nSAMPLE_RATE={sample_rate}\n"
        + "\n".join(f"{t:.6f}" for t in beat_times),
        encoding="utf-8",
    )
    print(f"{path.name}: {len(beat_times)} beats, {path.stat().st_size} bytes")


def main() -> None:
    OUT.mkdir(parents=True, exist_ok=True)
    for name, duration, bpm in SPECS:
        write_click_track(OUT / name, duration, bpm)


if __name__ == "__main__":
    main()
