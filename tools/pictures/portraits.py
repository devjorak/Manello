"""Makes the pictures of the composers for the app: python portraits.py FOLDER

FOLDER holds the files that portraits.tsv names, downloaded from commons.wikimedia.org/wiki/File:NAME and
saved under their id without an extension. All of them are in the public domain.
The last column of the list is the middle of the face and its height from hair to chin, as parts of the finished picture.
Needs Pillow.
"""
import pathlib
import sys

from PIL import Image, ImageStat

HERE = pathlib.Path(__file__).parent
ASSETS = HERE.parent.parent / "app/src/main/assets/pictures"
WIDTH, HEIGHT = 900, 1200

rows = [line.split("\t") for line in (HERE / "portraits.tsv").read_text(encoding="utf-8").splitlines()[1:]]
index = [line for line in (ASSETS / "index.tsv").read_text(encoding="utf-8").splitlines() if not line.split("\t")[2]]
for id, name, match, artist, year, _, face in rows:
    source = pathlib.Path(sys.argv[1]) / id
    if not source.exists():
        print("missing", id)
        continue
    with Image.open(source) as picture:
        picture = picture.convert("RGB")
    picture.thumbnail((WIDTH, 10_000), Image.LANCZOS)
    # Faces are near the top, so tall pictures lose some of the bottom.
    picture = picture.crop((0, 0, picture.width, min(picture.height, picture.width * HEIGHT // WIDTH)))
    # Drawings on white paper would outshine the notes, so they get the tone of old paper in lamplight.
    light = ImageStat.Stat(picture.convert("L")).mean[0]
    if light > 140:
        tone = [90 / light * warmth for warmth in (1.18, 1.0, 0.78)]
        picture = picture.point([min(255, round(v * t)) for t in tone for v in range(256)])
    picture.save(ASSETS / f"{id}.jpg", quality=80, optimize=True, progressive=True)
    index.append("\t".join([id, name, match, f"{artist}, {year}, public domain, Wikimedia Commons", face]))
(ASSETS / "index.tsv").write_text("\n".join(index) + "\n", encoding="utf-8")
