"""Composites the captioned App Store screenshots from raw simulator captures.

Reads  app-store-assets/screenshots/<locale>/raw/<device>/<NN-name>.png
Writes app-store-assets/screenshots/<locale>/<device>/<NN-name>.png
for each listing locale (en-GB, ar) and device class (iphone at 1320x2868, ipad at 2064x2752), the
two sizes App Store Connect requires; it scales them to the smaller devices itself.

The captions are parsed out of LISTING.md's screenshot table and its Arabic list, as the Play set's
are, and the band, type and field are the Play set's (`play-store-assets/generate_screenshots.py`,
whose wrapping and framing this reuses), so a listing on either store reads as the same brand. Each
capture is the device's own aspect, so it goes in whole; the canvas, not a crop, makes the size.

Run from the repo root, under the Pillow with raqm the Play set uses (play-store-assets/README.md):
    python app-store-assets/generate_screenshots.py [en-GB|ar]
"""

import os
import re
import sys

from PIL import Image, ImageDraw, ImageFilter, ImageFont, features

sys.path.insert(0, "play-store-assets")
from generate_feature_graphic import BOT, PAPER, TOP, font  # noqa: E402 -- one field for the brand
from generate_screenshots import STYLES, balance, rounded, wrap  # noqa: E402

SHOTS = "app-store-assets/screenshots"
LISTING = "app-store-assets/LISTING.md"
if not os.path.exists(LISTING):
    raise SystemExit(f"{LISTING} is regenerated for paid sync before v5.0 ships; captions come from it.")
EXPECTED = 8

ROW = re.compile(r"^\|\s*(\d)\s*\|\s*`([^`]+)`\s*\|[^|]*\|\s*([^|]+?)\s*\|\s*$")
AR_HEADING = "### Screenshot captions"
AR_ITEM = re.compile(r"^(\d)\. (.+)$")

# Per device: canvas, side margin, caption top, size and leading, the capture's box, its corner.
DEVICES = {
    "iphone": dict(size=(1320, 2868), margin=110, top=170, type=68, leading=86, box=(470, 2790), radius=64),
    "ipad": dict(size=(2064, 2752), margin=220, top=150, type=80, leading=100, box=(450, 2650), radius=44),
}


def captions(locale):
    """(filename, caption) for each slot in order: the English table's names, and the locale's captions."""
    rows = [m.groups()[1:] for m in map(ROW.match, open(LISTING, encoding="utf-8").read().splitlines()) if m]
    if len(rows) != EXPECTED:
        raise SystemExit(f"parsed {len(rows)} caption rows from {LISTING}, expected {EXPECTED}.")
    if locale == "en-GB":
        return rows
    lines = open(LISTING, encoding="utf-8").read().split(AR_HEADING, 1)[1].splitlines()
    items = [m.group(2) for m in map(AR_ITEM.match, lines) if m][:EXPECTED]
    if len(items) != EXPECTED:
        raise SystemExit(f"parsed {len(items)} Arabic captions under '{AR_HEADING}', expected {EXPECTED}.")
    return [(name, caption) for (name, _), caption in zip(rows, items)]


def gradient(w, h):
    small = Image.new("RGB", (64, 64))
    px = small.load()
    for y in range(64):
        for x in range(64):
            t = (x / 64) * 0.35 + (y / 64) * 0.65
            px[x, y] = tuple(int(a + (b - a) * t) for a, b in zip(TOP, BOT))
    return small.resize((w, h), Image.BILINEAR)


def compose(raw_path, caption, locale, d):
    w, h = d["size"]
    canvas = gradient(w, h)
    draw = ImageDraw.Draw(canvas, "RGBA")

    face, _, layout, direction, _ = STYLES[locale]
    width = w - d["margin"] * 2
    fnt = font(face, d["type"], layout)
    lines = wrap(draw, caption, fnt, width, direction)
    if len(lines) > 2:
        fnt = font(face, int(d["type"] * 0.85), layout)
        lines = wrap(draw, caption, fnt, width, direction)
    # Balanced in both languages, so no word is left alone on a second line.
    lines = balance(draw, lines, fnt, direction, width)
    for i, line in enumerate(lines):
        tw = draw.textlength(line, font=fnt, direction=direction)
        draw.text(((w - tw) / 2, d["top"] + i * d["leading"]), line, font=fnt, fill=(*PAPER, 255), direction=direction)

    top, bottom = d["box"]
    shot = Image.open(raw_path).convert("RGB")
    box_h = bottom - top
    box_w = int(box_h * shot.width / shot.height)
    shot = shot.resize((box_w, box_h), Image.LANCZOS)
    x = (w - box_w) // 2

    shadow = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    ImageDraw.Draw(shadow).rounded_rectangle(
        [x + 8, top + 20, x + box_w + 8, bottom + 20], radius=d["radius"], fill=(0, 0, 0, 120))
    shadow = shadow.filter(ImageFilter.GaussianBlur(28))
    canvas.paste(shadow, (0, 0), shadow)
    framed = rounded(shot, d["radius"])
    canvas.paste(framed, (x, top), framed)
    return canvas


def generate(locale):
    if STYLES[locale][2] == ImageFont.Layout.RAQM and not features.check("raqm"):
        raise SystemExit(f"{locale} captions need Pillow with raqm; see play-store-assets/README.md.")
    rows = captions(locale)
    for device, d in DEVICES.items():
        raw, out_dir = f"{SHOTS}/{locale}/raw/{device}", f"{SHOTS}/{locale}/{device}"
        missing = [n for n, _ in rows if not os.path.exists(f"{raw}/{n}")]
        if missing:
            raise SystemExit(f"no raw capture in {raw}/ for: {', '.join(missing)} (see README.md)")
        os.makedirs(out_dir, exist_ok=True)
        for name, caption in rows:
            out = f"{out_dir}/{name}"
            compose(f"{raw}/{name}", caption, locale, d).convert("RGB").save(out)
            print(f"wrote {out}  “{caption}”")


if __name__ == "__main__":
    for loc in sys.argv[1:] or STYLES:
        generate(loc)
