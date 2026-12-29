"""Makes the piano sounds of the app from the Steinway B of the Versilian Community Sample Library.

    pip install numpy scipy soundfile && python pack.py WAV_FOLDER OUT_FOLDER

WAV_FOLDER holds the files of "Chordophones/Zithers/Grand Piano, Steinway B/Sus" of
https://github.com/sgossner/VCSL (CC0). They were recorded with the pedal down, so all strings sing along.
Every note has three recordings, from soft (2) to loud (4), at the same loudness. ffmpeg must be installed.
"""
import glob, os, re, subprocess, sys
from concurrent.futures import ThreadPoolExecutor
import numpy as np
import soundfile as sf
from scipy.signal import butter, resample_poly, sosfiltfilt

SRC, OUT = sys.argv[1:3]
os.makedirs(OUT, exist_ok=True)
STEPS = dict(zip(("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"), range(12)))
# Soft recordings have nothing up high that a higher rate would keep.
RATES = {2: 24000, 3: 24000, 4: 32000}


def seconds(pitch):
    """How long a note is worth keeping: low strings ring much longer."""
    return float(np.interp(pitch, (22, 40, 60, 76, 90, 104), (12, 11, 8.5, 6, 3.2, 1.8)))


notes = {}
for f in glob.glob(os.path.join(SRC, "*_Sus_Close_*.wav")):
    m = re.search(r"Close_([A-G]#?)(\d)_vl(\d)", f)
    notes[(int(m[2]) + 1) * 12 + STEPS[m[1]], int(m[3])] = f


def load(key):
    pitch, layer = key
    x, rate = sf.read(notes[key])
    # Microphones this close can hear a string upside down on one side, which a phone with one speaker would cancel.
    head = x[: 2 * rate]
    if np.corrcoef(head[:, 0], head[:, 1])[0, 1] < 0:
        x[:, 1] *= -1
    middle, side = x.mean(1), (x[:, 0] - x[:, 1]) / 2
    x = np.stack([middle + side * 0.85, middle - side * 0.85], 1)
    # Below its lowest tone a string only rumbles.
    low = 440 * 2 ** ((pitch - 69) / 12) * 0.45
    if low > 30:
        x = sosfiltfilt(butter(2, low, "high", fs=rate, output="sos"), x, axis=0)
    loud = np.abs(x).max(1)
    x = x[max(0, np.argmax(loud > loud.max() * 0.03) - rate // 700):]
    return x[: int((seconds(pitch) + 0.5) * rate)], rate


def loudness(x, rate):
    """Roughly how loud the first half second is to an ear."""
    s = np.abs(np.fft.rfft(x[: rate // 2], axis=0)) ** 2
    f = np.fft.rfftfreq(rate // 2, 1 / rate)
    weigh = (12194**2 * f**4 / ((f**2 + 20.6**2) * np.sqrt((f**2 + 107.7**2) * (f**2 + 737.9**2)) * (f**2 + 12194**2))) ** 2
    return 10 * np.log10((s * weigh[:, None]).sum() / (rate // 2) ** 2)


keys = sorted(notes)
with ThreadPoolExecutor(6) as pool:
    waves = dict(zip(keys, pool.map(load, keys)))
pitches = sorted({p for p, _ in keys})
heard = np.array([np.mean([loudness(*waves[p, l]) for l in RATES]) for p in pitches])
# Neighbours should be equally loud. The slow change from low to high belongs to the piano.
even = np.polyval(np.polyfit(pitches, heard, 4), pitches)
gain = dict(zip(pitches, np.clip(even - heard, -4, 4)))
for p, h, e in zip(pitches, heard, even):
    print(p, round(h, 1), round(gain[p], 1))
top = max(np.abs(waves[k][0]).max() * 10 ** (gain[k[0]] / 20) for k in keys)


def save(key):
    pitch, layer = key
    x, rate = waves[key]
    x = x * 10 ** (gain[pitch] / 20) / top * 0.94
    out = RATES[layer] if pitch < 88 else 44100
    x = resample_poly(x, out // 100, rate // 100, axis=0)[: int(seconds(pitch) * out)]
    fade = int(min(1.5, seconds(pitch) / 2.5) * out)
    x[-fade:] *= (np.cos(np.linspace(0, np.pi, fade)) / 2 + 0.5)[:, None]
    subprocess.run(
        ["ffmpeg", "-v", "error", "-y", "-f", "f32le", "-ar", str(out), "-ac", "2", "-i", "-", "-c:a", "libvorbis", "-q:a", "5", os.path.join(OUT, f"{pitch}-{layer}.ogg")],
        input=x.astype("<f4").tobytes(), check=True,
    )
    return len(x) * 4


with ThreadPoolExecutor(6) as pool:
    print("unpacked MB", sum(pool.map(save, keys)) / 1e6)
