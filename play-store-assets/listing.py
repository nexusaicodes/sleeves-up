"""Both stores' listing copy, read from <store>-assets/listing/<locale>.md.

Each locale file is "## <field>" sections: a fenced block for a text field, a numbered list for the
screenshot captions. The generators read their words from here, so the listing is the one copy.

Run from the repo root to check every store's limits and that its locales agree:
    python3 play-store-assets/listing.py
"""

import re
import sys

LOCALES = ("en-GB", "ar")
ITEM = re.compile(r"^(\d+)\. (.+)$")
# Per store: its listing folder, each fenced field's character limit, and its caption lists.
STORES = {
    "play": ("play-store-assets/listing",
             {"App title": 30, "Short description": 80, "Full description": 4000, "What's new": 500},
             ("Phone screenshots", "Tablet screenshots")),
    "app-store": ("app-store-assets/listing",
                  {"Name": 30, "Subtitle": 30, "Promotional text": 170, "Description": 4000,
                   "Keywords": 100, "What's new": 4000},
                  ("Screenshots",)),
}


def sections(locale, store="play"):
    text = open(f"{STORES[store][0]}/{locale}.md", encoding="utf-8").read()
    parts = re.split(r"^## (.+)$", text, flags=re.M)
    return {parts[i].strip(): parts[i + 1] for i in range(1, len(parts), 2)}


def text(locale, field, store="play"):
    """A fenced field's text, exactly as it is pasted into the store's console."""
    m = re.search(r"^```\n(.*?)\n```$", sections(locale, store)[field], flags=re.M | re.S)
    if not m:
        raise SystemExit(f"{STORES[store][0]}/{locale}.md: '## {field}' has no fenced block")
    return m.group(1)


def items(locale, field, store="play"):
    """A numbered list's entries, which must run 1..n."""
    found = [m.groups() for m in map(ITEM.match, sections(locale, store)[field].splitlines()) if m]
    if [int(n) for n, _ in found] != list(range(1, len(found) + 1)):
        raise SystemExit(f"{STORES[store][0]}/{locale}.md: '## {field}' is not numbered 1..n")
    return [caption for _, caption in found]


def check():
    ok = True
    for store, (_, limits, lists) in STORES.items():
        for locale in LOCALES:
            for field, limit in limits.items():
                n = len(text(locale, field, store))
                ok &= n <= limit
                print(f"{store:9} {locale:6} {field:18} {n:5} / {limit}{'' if n <= limit else '  OVER'}")
        for field in lists:
            counts = {locale: len(items(locale, field, store)) for locale in LOCALES}
            ok &= len(set(counts.values())) == 1
            print(f"{store:9} {field}: {counts}")
    return ok


if __name__ == "__main__":
    sys.exit(0 if check() else 1)
