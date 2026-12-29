"""Makes first.pcm: a few short recordings that need no unpacking, so that the piano sounds at once.

They play until the app has unpacked the whole piano, which happens once. Run it after pack.py:
python3 first.py app/src/main/assets/piano
"""
import os
import struct
import subprocess
import sys

import numpy as np

FOLDER = sys.argv[1]
SECONDS = 4
LAYER = 3
keys = sorted(int(n.split("-")[0]) for n in os.listdir(FOLDER) if n.endswith(f"-{LAYER}.ogg"))[2::5]
index, sounds = b"", b""
start = 4 + len(keys) * 20
for key in keys:
    rate = 24000 if key < 88 else 44100
    raw = subprocess.run(
        ["ffmpeg", "-v", "error", "-i", os.path.join(FOLDER, f"{key}-{LAYER}.ogg"), "-t", str(SECONDS), "-ar", str(rate), "-ac", "2", "-f", "s16le", "-"],
        check=True, capture_output=True,
    ).stdout
    x = np.frombuffer(raw, "<i2").reshape(-1, 2).astype(float)
    fade = min(len(x), int(1.5 * rate))
    x[-fade:] *= (np.cos(np.linspace(0, np.pi, fade)) / 2 + 0.5)[:, None]
    data = np.round(x).astype("<i2").tobytes()
    index += struct.pack("<5i", key, LAYER, rate, start + len(sounds), len(data))
    sounds += data
with open(os.path.join(FOLDER, "first.pcm"), "wb") as out:
    out.write(struct.pack("<i", len(keys)) + index + sounds)
print(keys, len(sounds) // 1000, "kB")
