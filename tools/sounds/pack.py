"""Makes the piano sounds of the app from the grand piano that MuseScore plays: a Steinway Model D.

    apt install fluidsynth ffmpeg && pip install numpy scipy && python pack.py MuseScore_General_Full.sf3 OUT_FOLDER

The sound set (MIT licence, its piano recordings are in the public domain) is in the Ubuntu and Debian package
musescore-general-soundfont, version 0.2.1. Every recorded key is played by FluidSynth at five strengths, dry, so that
the filters and the fading of the sound set are in the result. The app takes the strength from the name: "60-3.ogg".
"""
import os, struct, subprocess, sys, tempfile
from concurrent.futures import ThreadPoolExecutor
import numpy as np
from scipy.signal import resample_poly

SET, OUT = sys.argv[1:3]
os.makedirs(OUT, exist_ok=True)
RATE = 44100
KEYS = [23, 27, 29, 31, 33, 35, 38, 40, 43, 45, 47, 48, 50, 52, 55, 57, 59, 60, 62, 64, 67, 69, 71, 72, 76, 79, 80, 83, 85, 87, 89, 91, 93, 95, 97, 99, 101, 103, 105, 107]
# The middle of each fifth of the strengths, which is how Player.kt shares them out.
VELOCITIES = {1: 16, 2: 38, 3: 64, 4: 89, 5: 114}
# The shortest rate that keeps everything worth hearing.
RATES = (12000, 16000, 24000, 32000, 44100)
HOLD, GAP = 13, 1


def seconds(pitch):
    """How long a note is worth keeping: low strings ring much longer."""
    return float(np.interp(pitch, (22, 40, 60, 76, 90, 104), (12, 11, 8.5, 6, 3.2, 1.8)))


def wheel(velocity):
    """What Player.kt does to a recording at this strength."""
    return (velocity / 127) ** 2 * 0.75 + 0.08


def number(n):
    out = [n & 127]
    while n := n >> 7:
        out.append(n & 127 | 128)
    return bytes(out[::-1])


def play(layer, folder):
    velocity = VELOCITIES[layer]
    # 1000 ticks a second, without the reverb and the chorus.
    track, wait = b"\0\xff\x51\x03\x0f\x42\x40\0\xb0\x5b\0\0\xb0\x5d\0", 0
    for key in KEYS:
        track += number(wait) + bytes([0x90, key, velocity]) + number(HOLD * 1000) + bytes([0x80, key, 0])
        wait = GAP * 1000
    track += number(1000) + b"\xff\x2f\0"
    name = os.path.join(folder, str(layer))
    with open(name + ".mid", "wb") as out:
        out.write(b"MThd" + struct.pack(">IHHH", 6, 0, 1, 1000) + b"MTrk" + struct.pack(">I", len(track)) + track)
    subprocess.run(["fluidsynth", "-ni", "-q", "-R", "0", "-C", "0", "-g", "0.5", "-r", str(RATE), "-O", "float", "-T", "raw", "-F", name + ".raw", SET, name + ".mid"], check=True, capture_output=True)
    x = np.fromfile(name + ".raw", "<f4").reshape(-1, 2)
    return {(key, layer): x[int(i * (HOLD + GAP) * RATE):][: int(seconds(key) * RATE)] / wheel(velocity) for i, key in enumerate(KEYS)}


with tempfile.TemporaryDirectory() as folder, ThreadPoolExecutor(5) as pool:
    waves = {k: x for part in pool.map(lambda layer: play(layer, folder), VELOCITIES) for k, x in part.items()}
top = max(np.abs(x).max() for x in waves.values())


def save(item):
    (pitch, layer), x = item
    begins = np.argmax(np.abs(x).max(1) > np.abs(x).max() * 0.01)
    x = x[max(0, begins - RATE // 1000):] / top * 0.94
    # Microphones this close can hear a string upside down on one side, which a phone with one speaker would cancel.
    head = x[: 2 * RATE]
    if np.corrcoef(head[:, 0], head[:, 1])[0, 1] < -0.2:
        x = x * (1, -1)
    power = np.abs(np.fft.rfft(x[:RATE].sum(1))) ** 2
    above = lambda f: 10 * np.log10(power[int(f):].sum() / power.sum() + 1e-12)
    rate = next((r for r in RATES if above(r * 0.44) < -62), RATES[-1])
    if layer < 3 and pitch < 90:
        rate = min(rate, 24000)
    x = resample_poly(x, rate // 100, RATE // 100, axis=0) if rate != RATE else x.copy()
    fade = int(min(1.5, seconds(pitch) / 2.5) * rate)
    x[-fade:] *= (np.cos(np.linspace(0, np.pi, fade)) / 2 + 0.5)[:, None]
    subprocess.run(
        ["ffmpeg", "-v", "error", "-y", "-f", "f32le", "-ar", str(rate), "-ac", "2", "-i", "-", "-c:a", "libvorbis", "-q:a", "6", os.path.join(OUT, f"{pitch}-{layer}.ogg")],
        input=x.astype("<f4").tobytes(), check=True,
    )
    return layer, rate, len(x) * 4, np.corrcoef(head[:, 0], head[:, 1])[0, 1]


with ThreadPoolExecutor(6) as pool:
    done = list(pool.map(save, waves.items()))
for layer in VELOCITIES:
    mine = [d for d in done if d[0] == layer]
    print(layer, "rates", {r: sum(d[1] == r for d in mine) for r in RATES}, "MB", round(sum(d[2] for d in mine) / 1e6, 1))
print("unpacked MB", round(sum(d[2] for d in done) / 1e6), "left and right alike:", round(min(d[3] for d in done), 2), "to", round(max(d[3] for d in done), 2))
