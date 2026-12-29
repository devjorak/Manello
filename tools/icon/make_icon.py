"""Puts the rendered keys on their background and writes every size of the app icon.

    python make_icon.py OUT_DIR
"""
import os, sys
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

OUT = os.path.abspath(sys.argv[1])
HERE = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(HERE, "../../app/src/main/res/drawable-nodpi")
N = 1296  # 12 pixels for each of the 108 dp of an adaptive icon
letter = Image.open(os.path.join(OUT, "bars.png")).convert("RGBA").resize((N, N), Image.LANCZOS)

# The black lacquer of a grand piano: a soft light from above, and a warm one that comes back from the keys.
y, x = np.mgrid[0:N, 0:N] / N - 0.5


def spot(cx, cy, wide, high):
    return np.exp(-((x - cx) ** 2 / (2 * wide * wide) + (y - cy) ** 2 / (2 * high * high)))[..., None]


ground = np.array([9, 9, 11.0]) + spot(0, -0.24, 0.30, 0.17) * np.array([50, 50, 55.0]) + spot(0, -0.08, 0.17, 0.15) * np.array([74, 46, 14.0])

# A soft light around the sun and the keys lifts them off the black.
flat = np.asarray(letter).astype(float)
halo = Image.fromarray((flat[..., :3] * flat[..., 3:] / 255).astype("uint8")).filter(ImageFilter.GaussianBlur(46))
ground += np.asarray(halo).astype(float) * 0.16
back = Image.fromarray(ground.clip(0, 255).astype("uint8"))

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
