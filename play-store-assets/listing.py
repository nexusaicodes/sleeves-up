"""The Play listing's copy, read from play-store-assets/listing/<locale>.md.

Each locale file is "## <field>" sections: a fenced block for a text field, a numbered list for the
screenshot captions. The generators read their words from here, so the listing is the one copy.

Run from the repo root to check Play's limits and that the locales agree:
    python3 play-store-assets/listing.py
"""

import re
import sys

DIR = "play-store-assets/listing"
LOCALES = ("en-GB", "ar")
LIMITS = {"App title": 30, "Short description": 80, "Full description": 4000, "What's new": 500}
LISTS = ("Phone screenshots", "Tablet screenshots")
ITEM = re.compile(r"^(\d+)\. (.+)$")


def sections(locale):
    text = open(f"{DIR}/{locale}.md", encoding="utf-8").read()
    parts = re.split(r"^## (.+)$", text, flags=re.M)
    return {parts[i].strip(): parts[i + 1] for i in range(1, len(parts), 2)}


def text(locale, field):
    """A fenced field's text, exactly as it is pasted into the Console."""
    m = re.search(r"^```\n(.*?)\n```$", sections(locale)[field], flags=re.M | re.S)
    if not m:
        raise SystemExit(f"{DIR}/{locale}.md: '## {field}' has no fenced block")
    return m.group(1)


def items(locale, field):
    """A numbered list's entries, which must run 1..n."""
    found = [m.groups() for m in map(ITEM.match, sections(locale)[field].splitlines()) if m]
    if [int(n) for n, _ in found] != list(range(1, len(found) + 1)):
        raise SystemExit(f"{DIR}/{locale}.md: '## {field}' is not numbered 1..n")
    return [caption for _, caption in found]


def check():
    ok = True
    for locale in LOCALES:
        for field, limit in LIMITS.items():
            n = len(text(locale, field))
            ok &= n <= limit
            print(f"{locale:6} {field:18} {n:5} / {limit}{'' if n <= limit else '  OVER'}")
    for field in LISTS:
        counts = {locale: len(items(locale, field)) for locale in LOCALES}
        ok &= len(set(counts.values())) == 1
        print(f"{field}: {counts}")
    return ok


if __name__ == "__main__":
    sys.exit(0 if check() else 1)
