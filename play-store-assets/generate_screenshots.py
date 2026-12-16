"""Composites the captioned Play screenshots from raw device captures.

Reads  play-store-assets/screenshots/<locale>/raw/<device>/<NN-name>.png  (whatever the device gave)
Writes play-store-assets/screenshots/<locale>/<device>/<NN-name>.png
for each listing locale (en-GB, ar) and device: phone 1080x1920 (9:16), tablet 2560x1600 (16:10).

The file names and their order are here; the captions are the locale's "Phone screenshots" and
"Tablet screenshots" lists in play-store-assets/listing/ (listing.py), so the listing is the one copy.
Every panel uses the same band, type and field, and is composited into a fixed canvas so Play neither
letterboxes nor crops a capture of another aspect.

Arabic is set in IBM Plex Sans Arabic with raqm's right-to-left shaping, so it needs a Pillow with
raqm (README.md); English uses basic layout.

Run from the repo root:  python3 play-store-assets/generate_screenshots.py [en-GB|ar] [phone|tablet]
"""

import os
import sys

from PIL import Image, ImageDraw, ImageFilter, ImageFont, features

sys.path.insert(0, "play-store-assets")
import listing  # noqa: E402
from generate_feature_graphic import BOT, PAPER, TOP, font  # noqa: E402 -- one field for the brand

SHOTS = "play-store-assets/screenshots"

DEVICES = {
    "phone": dict(
        size=(1080, 1920), margin=88, caption_top=104, caption_size=52, shrunk=44, leading=66,
        device_top=320, device_bottom=1856, radius=38, captions="Phone screenshots",
        names=("01-calendar", "02-face-check", "03-summary", "04-sync", "05-habits", "06-running",
               "07-start-times", "08-export"),
    ),
    "tablet": dict(
        size=(2560, 1600), margin=160, caption_top=84, caption_size=72, shrunk=60, leading=90,
        device_top=300, device_bottom=1530, radius=30, captions="Tablet screenshots",
        names=("01-history", "02-check-in", "03-reports", "04-habits"),
    ),
}

# Per locale: the caption face, its shrink size, the layout and direction it is set with, and whether
# two lines are balanced. English keeps a greedy wrap. The shrink size here is the App Store set's.
STYLES = {
    "en-GB": ("outfit_bold", 44, ImageFont.Layout.BASIC, None, False),
    "ar": ("plex_arabic_bold", 44, ImageFont.Layout.RAQM, "rtl", True),
}


def captions(locale, device):
    """(file name, caption) for each panel of one device, in order."""
    spec = DEVICES[device]
    texts = listing.items(locale, spec["captions"])
    if len(texts) != len(spec["names"]):
        raise SystemExit(f"listing/{locale}.md has {len(texts)} '{spec['captions']}', "
                         f"the generator names {len(spec['names'])}")
    return [(f"{name}.png", caption) for name, caption in zip(spec["names"], texts)]


def wrap(draw, text, fnt, width, direction):
    lines, words = [], text.split()
    while words:
        line = words.pop(0)
        while words and draw.textlength(f"{line} {words[0]}", font=fnt, direction=direction) <= width:
            line += f" {words.pop(0)}"
        lines.append(line)
    return lines


def balance(draw, lines, fnt, direction, width):
    """Two lines broken between sentences when each fits, else where the wider is narrowest, so no
    word is left alone on the second line."""
    if len(lines) != 2:
        return lines
    words = " ".join(lines).split()
    splits = [(" ".join(words[:i]), " ".join(words[i:])) for i in range(1, len(words))]

    def widest(pair):
        return max(draw.textlength(t, font=fnt, direction=direction) for t in pair)
    sentences = [p for p in splits if p[0].endswith((".", "،")) and widest(p) <= width]
    return list(sentences[0] if sentences else min(splits, key=widest))


def gradient(w, h):
    small = Image.new("RGB", (64, 64))
    px = small.load()
    for y in range(64):
        for x in range(64):
            t = (x / 64) * 0.35 + (y / 64) * 0.65
            px[x, y] = tuple(int(a + (b - a) * t) for a, b in zip(TOP, BOT))
    return small.resize((w, h), Image.BILINEAR)


def rounded(img, radius):
    mask = Image.new("L", img.size, 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, img.width - 1, img.height - 1],
                                           radius=radius, fill=255)
    out = img.convert("RGBA")
    out.putalpha(mask)
    return out


def compose(raw_path, caption, locale, spec):
    w, h = spec["size"]
    canvas = gradient(w, h)
    draw = ImageDraw.Draw(canvas, "RGBA")

    face, _, layout, direction, balanced = STYLES[locale]
    width = w - spec["margin"] * 2
    fnt = font(face, spec["caption_size"], layout)
    lines = wrap(draw, caption, fnt, width, direction)
    if len(lines) > 2:
        # Three lines would run into the device: shrink once and re-wrap rather than clip.
        fnt = font(face, spec["shrunk"], layout)
        lines = wrap(draw, caption, fnt, width, direction)
    if balanced:
        lines = balance(draw, lines, fnt, direction, width)
    for i, line in enumerate(lines):
        tw = draw.textlength(line, font=fnt, direction=direction)
        draw.text(((w - tw) / 2, spec["caption_top"] + i * spec["leading"]), line,
                  font=fnt, fill=(*PAPER, 255), direction=direction)

    shot = Image.open(raw_path).convert("RGB")
    top, radius = spec["device_top"], spec["radius"]
    box_h = spec["device_bottom"] - top
    box_w = int(box_h * shot.width / shot.height)
    if box_w > width:
        box_w, box_h = width, int(width * shot.height / shot.width)
    shot = shot.resize((box_w, box_h), Image.LANCZOS)
    x = (w - box_w) // 2

    shadow = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    ImageDraw.Draw(shadow).rounded_rectangle(
        [x + 6, top + 16, x + box_w + 6, top + box_h + 16], radius=radius, fill=(0, 0, 0, 120))
    # Blurred once and used as its own mask: the blur is a full-canvas convolution.
    shadow = shadow.filter(ImageFilter.GaussianBlur(22))
    canvas.paste(shadow, (0, 0), shadow)

    framed = rounded(shot, radius)
    canvas.paste(framed, (x, top), framed)
    return canvas


def generate(locale, device):
    if STYLES[locale][2] == ImageFont.Layout.RAQM and not features.check("raqm"):
        raise SystemExit(f"{locale} captions need Pillow with raqm, which this one lacks; see README.md.")
    raw, out_dir = f"{SHOTS}/{locale}/raw/{device}", f"{SHOTS}/{locale}/{device}"
    rows = captions(locale, device)
    missing = [n for n, _ in rows if not os.path.exists(f"{raw}/{n}")]
    if missing:
        raise SystemExit(f"no raw capture in {raw}/ for: {', '.join(missing)} (see README.md)")
    os.makedirs(out_dir, exist_ok=True)
    for name, caption in rows:
        out = f"{out_dir}/{name}"
        compose(f"{raw}/{name}", caption, locale, DEVICES[device]).convert("RGB").save(out)
        print(f"wrote {out}  “{caption}”")


if __name__ == "__main__":
    args = sys.argv[1:]
    locales = [a for a in args if a in STYLES] or list(STYLES)
    devices = [a for a in args if a in DEVICES] or list(DEVICES)
    for loc in locales:
        for dev in devices:
            generate(loc, dev)
