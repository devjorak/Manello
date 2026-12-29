"""Puts the rendered notes on their background and writes every size of the app icon.

    python make_icon.py OUT_DIR [manello|himanade]
"""
import os, sys
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

OUT = os.path.abspath(sys.argv[1])
HERE = os.path.dirname(os.path.abspath(__file__))
NAME = sys.argv[2] if len(sys.argv) > 2 else "manello"
RES = os.path.join(HERE, "../../app/src", NAME, "res/drawable-nodpi")
N = 1296  # 12 pixels for each of the 108 dp of an adaptive icon
# The letter is 50 dp: inside the 66 dp circle that no launcher ever cuts.
LETTER = 50 * 12

bars = Image.open(os.path.join(OUT, "bars.png")).convert("RGBA")
bars = bars.crop(bars.getchannel("A").point(lambda a: 255 if a > 40 else 0).getbbox())
scale = LETTER / max(bars.size)
bars = bars.resize((round(bars.width * scale), round(bars.height * scale)), Image.LANCZOS)
letter = Image.new("RGBA", (N, N))
letter.paste(bars, ((N - bars.width) // 2, (N - bars.height) // 2))

# The black lacquer of a grand piano: a soft light from above, and a warm one that comes back from the keys.
y, x = np.mgrid[0:N, 0:N] / N - 0.5


def spot(cx, cy, wide, high):
    return np.exp(-((x - cx) ** 2 / (2 * wide * wide) + (y - cy) ** 2 / (2 * high * high)))[..., None]


ground = np.array([9, 9, 11.0]) + spot(0, -0.24, 0.30, 0.17) * np.array([50, 50, 55.0]) + spot(0, 0.02, 0.2, 0.2) * np.array([26, 19, 10.0])

# The letter is mirrored in it, just under the feet of the M.
feet = np.nonzero(np.asarray(letter.getchannel("A")).max(1) > 40)[0].max()
mirror = letter.transpose(Image.FLIP_TOP_BOTTOM).transform((N, N), Image.AFFINE, (1, 0, 0, 0, 1, (N - 1 - feet) - feet - 8)).filter(ImageFilter.GaussianBlur(5))
seen = np.asarray(mirror).astype(float)
fade = np.clip(1 - (np.arange(N) - feet) / 190, 0, 1)[:, None, None] * (np.arange(N) > feet)[:, None, None]
ground += seen[..., :3] * (seen[..., 3:] / 255) * fade * 0.32

# A soft light around the keys lifts them off the black.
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
