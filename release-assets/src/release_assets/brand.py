"""The palette and type every rendered asset shares, so the stores and the brand graphic read as one.

Colours are the app's (ui/theme/Color.kt). Type is loaded from the app's own res/font, so renders do
not depend on the machine.
"""

from PIL import ImageFont

from .paths import FONT_DIR

TOP = (27, 42, 74)       # ink #1B2A4A: the field's top, the launcher tile's colour
BOT = (14, 24, 48)       # dark paper #0E1830: the field's bottom
PAPER = (241, 230, 206)  # paper #F1E6CE: cells, wordmark, captions
MUTED = (167, 176, 194)  # dark inkMuted #A7B0C2: the feature graphic's tagline


def font(name, size, layout=ImageFont.Layout.BASIC):
    """A face from res/font. Basic layout unless asked: Latin needs no shaping; Arabic needs RAQM."""
    return ImageFont.truetype(str(FONT_DIR / f"{name}.ttf"), size, layout_engine=layout)
