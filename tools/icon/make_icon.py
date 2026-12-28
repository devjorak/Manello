"""Puts the rendered notes on their background and writes every size of the app icon.

    python make_icon.py OUT_DIR
"""
import os, sys
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

OUT = os.path.abspath(sys.argv[1])
HERE = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(HERE, "../../app/src/main/res/drawable-nodpi")
N = 1296  # 12 pixels for each of the 108 dp of an adaptive icon
# The letter is 50 dp: inside the 66 dp circle that no launcher ever cuts.
LETTER = 50 * 12

bars = Image.open(os.path.join(OUT, "bars.png")).convert("RGBA")
bars = bars.crop(bars.getchannel("A").point(lambda a: 255 if a > 40 else 0).getbbox())
scale = LETTER / max(bars.size)
bars = bars.resize((round(bars.width * scale), round(bars.height * scale)), Image.LANCZOS)
letter = Image.new("RGBA", (N, N))
letter.paste(bars, ((N - bars.width) // 2, (N - bars.height) // 2))

# Night blue, lighter behind the letter, with the light of both hands under it.
y, x = np.mgrid[0:N, 0:N] / N - 0.5


def spot(cx, cy, r):
    return np.exp(-((x - cx) ** 2 + (y - cy) ** 2) / (2 * r * r))[..., None]


ground = np.array([13, 14, 30.0]) + spot(0, -0.12, 0.26) * np.array([44, 36, 104.0])
ground += spot(-0.17, 0.24, 0.12) * np.array([120, 44, 8.0]) + spot(0.17, 0.24, 0.12) * np.array([0, 84, 74.0])
back = Image.fromarray(ground.clip(0, 255).astype("uint8")).convert("RGBA")

# The notes glow, and throw a soft shadow.
alpha = letter.getchannel("A")
glow = Image.new("RGBA", (N, N))
glow.paste(letter, (0, 0), letter)
flat = np.asarray(glow).astype(float)
halo = np.zeros((N, N, 3))
for radius, strength in ((14, 0.35), (60, 0.35)):
    lit = Image.fromarray((flat[..., :3] * flat[..., 3:] / 255).astype("uint8")).filter(ImageFilter.GaussianBlur(radius))
    halo += np.asarray(lit) * strength
base = np.asarray(back.convert("RGB")).astype(float)
base = 255 - (255 - base) * (255 - halo.clip(0, 255)) / 255
back = Image.fromarray(base.clip(0, 255).astype("uint8"))

os.makedirs(RES, exist_ok=True)
back.resize((432, 432), Image.LANCZOS).save(os.path.join(RES, "ic_back.webp"), quality=92, method=6)
letter.resize((432, 432), Image.LANCZOS).save(os.path.join(RES, "ic_front.webp"), quality=95, method=6)

whole = back.convert("RGBA")
whole.alpha_composite(letter)
# What a launcher shows is the middle 72 dp. Google Play rounds the corners by itself.
shown = whole.crop((216, 216, N - 216, N - 216))
shown.convert("RGB").resize((512, 512), Image.LANCZOS).save(os.path.join(OUT, "play-store-icon.png"))

look = Image.new("RGB", (1240, 560), (236, 236, 240))
at = 20
for size, corner in ((512, 0.5), (300, 0.28), (192, 0.5), (96, 0.28), (48, 0.5)):
    mask = Image.new("L", (size * 4, size * 4))
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, size * 4 - 1, size * 4 - 1), size * 4 * corner, fill=255)
    look.paste(shown.convert("RGB").resize((size, size), Image.LANCZOS), (at, 24), mask.resize((size, size), Image.LANCZOS))
    at += size + 16
look.save(os.path.join(OUT, "look.png"))
