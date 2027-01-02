"""Composites both stores' captioned screenshots from raw captures.

Reads  release-assets/<store>/screenshots/<locale>/raw/<device>/<NN-name>.png
Writes release-assets/<store>/screenshots/<locale>/<device>/<NN-name>.png

    uv run --project release-assets screenshots <play|app-store> [en-GB|ar] [device]

File names and their order are here; captions are the store listing's lists (listing.py), so the
listing is the one copy. Every panel uses one band, type and field (brand.py), composited into a
fixed canvas so a store neither letterboxes nor crops a capture of another aspect. Arabic is set in
IBM Plex Sans Arabic with raqm's right-to-left shaping, so it needs a Pillow with raqm.
"""

import sys

from PIL import Image, ImageDraw, ImageFilter, ImageFont, features

from . import listing
from .brand import BOT, PAPER, TOP, font
from .paths import APP_STORE, PLAY, rel

# Per locale: the caption face, the layout and direction it is set with, and whether two lines are
# balanced when the device does not balance every language.
STYLES = {
    "en-GB": ("outfit_bold", ImageFont.Layout.BASIC, None, False),
    "ar": ("plex_arabic_bold", ImageFont.Layout.RAQM, "rtl", True),
}

APP_STORE_NAMES = ("01-calendar", "02-face-check", "03-summary", "04-habits", "05-running",
                   "06-start-times", "07-day", "08-export")

# Per store: its folder, its listing key, and per device the canvas, the caption band (side margin,
# top, size, the size it shrinks to past two lines, leading), the capture's box (top, bottom), its
# corner radius, the shadow (x and y offset, blur), whether the box narrows to the margins when the
# capture is wider than they allow, whether every language's two lines are balanced, the caption
# list it reads, and the panels in order.
STORES = {
    "play": (PLAY, {
        "phone": dict(size=(1080, 1920), margin=88, top=104, type=52, shrunk=44, leading=66,
                      box=(320, 1856), radius=38, shadow=(6, 16, 22), fit=True, balance_all=False,
                      captions="Phone screenshots",
                      names=("01-calendar", "02-face-check", "03-summary", "04-sync", "05-habits",
                             "06-running", "07-start-times", "08-export")),
        "tablet": dict(size=(2560, 1600), margin=160, top=84, type=72, shrunk=60, leading=90,
                       box=(300, 1530), radius=30, shadow=(6, 16, 22), fit=True, balance_all=False,
                       captions="Tablet screenshots",
                       names=("01-history", "02-check-in", "03-reports", "04-habits")),
    }),
    "app-store": (APP_STORE, {
        "iphone": dict(size=(1320, 2868), margin=110, top=170, type=68, shrunk=57, leading=86,
                       box=(470, 2790), radius=64, shadow=(8, 20, 28), fit=False, balance_all=True,
                       captions="Screenshots", names=APP_STORE_NAMES),
        "ipad": dict(size=(2064, 2752), margin=220, top=150, type=80, shrunk=68, leading=100,
                     box=(450, 2650), radius=44, shadow=(8, 20, 28), fit=False, balance_all=True,
                     captions="Screenshots", names=APP_STORE_NAMES),
    }),
}


def captions(store, locale, device):
    """(file name, caption) for each panel of one device, in order."""
    spec = STORES[store][1][device]
    texts = listing.items(locale, spec["captions"], store)
    if len(texts) != len(spec["names"]):
        raise SystemExit(f"{store} {locale} has {len(texts)} '{spec['captions']}', "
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
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, img.width - 1, img.height - 1], radius=radius, fill=255)
    out = img.convert("RGBA")
    out.putalpha(mask)
    return out


def compose(raw_path, caption, locale, spec):
    w, h = spec["size"]
    canvas = gradient(w, h)
    draw = ImageDraw.Draw(canvas, "RGBA")

    face, layout, direction, balanced = STYLES[locale]
    width = w - spec["margin"] * 2
    fnt = font(face, spec["type"], layout)
    lines = wrap(draw, caption, fnt, width, direction)
    if len(lines) > 2:
        # Three lines would run into the device: shrink once and re-wrap rather than clip.
        fnt = font(face, spec["shrunk"], layout)
        lines = wrap(draw, caption, fnt, width, direction)
    if balanced or spec["balance_all"]:
        lines = balance(draw, lines, fnt, direction, width)
    for i, line in enumerate(lines):
        tw = draw.textlength(line, font=fnt, direction=direction)
        draw.text(((w - tw) / 2, spec["top"] + i * spec["leading"]), line,
                  font=fnt, fill=(*PAPER, 255), direction=direction)

    shot = Image.open(raw_path).convert("RGB")
    top, bottom = spec["box"]
    box_h = bottom - top
    box_w = int(box_h * shot.width / shot.height)
    if spec["fit"] and box_w > width:
        box_w, box_h = width, int(width * shot.height / shot.width)
    shot = shot.resize((box_w, box_h), Image.LANCZOS)
    x = (w - box_w) // 2

    dx, dy, blur = spec["shadow"]
    shadow = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    ImageDraw.Draw(shadow).rounded_rectangle(
        [x + dx, top + dy, x + box_w + dx, top + box_h + dy], radius=spec["radius"], fill=(0, 0, 0, 120))
    # Blurred once and used as its own mask: the blur is a full-canvas convolution.
    shadow = shadow.filter(ImageFilter.GaussianBlur(blur))
    canvas.paste(shadow, (0, 0), shadow)

    framed = rounded(shot, spec["radius"])
    canvas.paste(framed, (x, top), framed)
    return canvas


def generate(store, locale, device):
    if STYLES[locale][1] == ImageFont.Layout.RAQM and not features.check("raqm"):
        raise SystemExit(f"{locale} captions need Pillow with raqm; see release-assets/README.md.")
    folder, devices = STORES[store]
    raw = folder / "screenshots" / locale / "raw" / device
    out_dir = folder / "screenshots" / locale / device
    rows = captions(store, locale, device)
    missing = [n for n, _ in rows if not (raw / n).exists()]
    if missing:
        raise SystemExit(f"no raw capture in {rel(raw)}/ for: {', '.join(missing)} (see the store's README)")
    out_dir.mkdir(parents=True, exist_ok=True)
    for name, caption in rows:
        out = out_dir / name
        compose(raw / name, caption, locale, devices[device]).convert("RGB").save(out)
        print(f"wrote {rel(out)}  “{caption}”")


def run():
    args = sys.argv[1:]
    if not args or args[0] not in STORES:
        raise SystemExit(f"usage: screenshots <{'|'.join(STORES)}> [{'|'.join(STYLES)}] [device]")
    store, rest = args[0], args[1:]
    devices = STORES[store][1]
    unknown = [a for a in rest if a not in STYLES and a not in devices]
    if unknown:
        raise SystemExit(f"unknown for {store}: {', '.join(unknown)} (devices: {', '.join(devices)})")
    for locale in [a for a in rest if a in STYLES] or list(STYLES):
        for device in [a for a in rest if a in devices] or list(devices):
            generate(store, locale, device)
