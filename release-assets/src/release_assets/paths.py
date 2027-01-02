"""Every path the release-assets commands read or write, from the repo root.

The package is installed editable from release-assets/src, so the root is three levels above this
file. Commands therefore run from any working directory.
"""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
if not (ROOT / "settings.gradle.kts").is_file():
    raise SystemExit(f"release-assets expects the repo root at {ROOT}; run it from an editable install")

ASSETS = ROOT / "release-assets"
BRAND = ASSETS / "brand"
PLAY = ASSETS / "play-store"
APP_STORE = ASSETS / "app-store"

ANDROID_MAIN = ROOT / "android/src/main"
ANDROID_RES = ANDROID_MAIN / "res"
FONT_DIR = ANDROID_RES / "font"
IOS_APP_ASSETS = ROOT / "ios/SleevesUp/Assets.xcassets"
IOS_COMMON_ASSETS = ROOT / "ios/Common/Brand.xcassets"


def rel(path):
    """A path as the repo names it, for messages."""
    return Path(path).resolve().relative_to(ROOT).as_posix()
