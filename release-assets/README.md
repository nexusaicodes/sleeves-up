# release-assets

Working notes for Claude. A uv project: every command runs from any directory as
`uv run --project release-assets <command>` (paths resolve from `src/release_assets/paths.py`).

## Layout

```
pyproject.toml uv.lock .python-version   Python 3.13, pillow==11.3.0 (pinned: output is compared by pixel)
src/release_assets/
  paths.py            repo root + every folder the commands touch
  brand.py            palette (ui/theme/Color.kt) and font() over android/src/main/res/font
  listing.py          reads <store>/listing/<locale>.md; listing-check
  icons.py            the brand mark → Android drawables, splash, Play icon, iOS asset catalogs
  feature_graphic.py  → brand/feature-graphic/<locale>.png        (untracked)
  screenshots.py      <store>/screenshots/<locale>/raw/<device>/ → .../<device>/   (untracked)
  seed_demo.py        demo record for both stores' captures (either app's record.sqlite)
brand/listing/        copy every store shares: the feature graphic's tagline
play-store/           Play: LISTING.md index, listing/, screenshots/ (phone, tablet); its README
app-store/            App Store: LISTING.md index + review notes, listing/, screenshots/ (iphone, ipad); its README
```

Every PNG here is gitignored; `.gitkeep` holds the screenshot folders. Regenerate, never commit.

## Commands

```bash
uv run --project release-assets listing-check                        # every store's limits + locale parity
uv run --project release-assets icons                                # then paste printed pathData (below)
uv run --project release-assets feature-graphic [en-GB|ar]
uv run --project release-assets screenshots <play|app-store> [en-GB|ar] [device]
uv run --project release-assets seed-demo <db> [en-GB|ar] [YYYY-MM-DD [HH:MM|none]]
```

Arabic needs Pillow with raqm. uv's Python 3.13 with the pinned wheel loads it from Homebrew's
FriBiDi (`brew install fribidi`); without it the Arabic commands stop with a message. Check:
`uv run --project release-assets python -c "from PIL import features; print(features.check('raqm'))"`.

## Copy rules (both stores)

- Each field is a fenced block pasted verbatim; caption lists are numbered 1..n and their count must
  match the panel names in `screenshots.py` `STORES` (the generator refuses otherwise). Stores reject
  over-limit text rather than truncate: run `listing-check` after any edit.
- Banned words, both languages, denials included: `docs/product-rules.md` "Words that must stay out".
  Nothing grades a day, ranks habits or implies a target.
- Claims to re-verify each release: the free app makes no network call (`verifyMergedManifest`,
  `docs/sync-api.md`); sync is end-to-end encrypted with the key only on devices; no image is
  captured. Never claim "no internet permission": sync declares `INTERNET`.
- What's new is per build: replace it wholesale, written against what the store has live (the
  console, or the app's last `android/` or `ios/` tag).
- Arabic: MSA in the app's words. الحضور for showing up (Check In = تسجيل الحضور), عادة never هدف,
  Latin digits, `Sleeves Up` stays Latin. Arabic copy is owner-reviewed; don't flag it.
- Data collected (Play Data safety, App Privacy): email address and purchase history, for the sync
  account and its purchase, matching `ios/SleevesUp/PrivacyInfo.xcprivacy`; no tracking. The record
  leaves only as ciphertext. The privacy policy must cover sync. Re-read the form text on resubmit.
- Never in a shot: a ring or bar filling, a shaded calendar, a superlative, the word streak.

## Seed

`seed-demo` writes a month and a bit of sessions into a copied record: searched so the summary month
misses 7 days and today opens on a session (`none` leaves it closed). Both stores' caption 3 states
that month's figures (23 of 30; 24 of 31 for a 31-day month): edit both listings if it differs.
Shoot both stores on the same day from the same seed.

## Brand mark

`icons.py` is the mark's only geometry (3×3 rounded cells, seven filled). It writes
`res/drawable/ic_splash_icon.xml` and its two interpolators, `android/src/main/ic_launcher-playstore.png`
and the iOS asset catalogs, and prints `pathData` for `ic_launcher_foreground.xml` and
`ic_stat_check_in.xml`: paste those, never hand-edit a path. Mirror geometry changes in `BrandGrid`
and `BrandGridMotion`. Corners are cubic Béziers (Android's `PathParser` diverges on arcs);
`verify()` asserts the safe circle. A re-run that changes only PNG bytes, not pixels, is noise:
restore the committed files.

## Feature graphic

A brand asset, not a store one. Google Play requires it to publish (1024×500, no alpha); the App
Store has no such field (Apple asks for featuring artwork only when it considers an app). It
shares `CORNER_FRAC` with the mark, asserts the tagline clears the grid and the last column
straddles the right edge, and mirrors under Arabic.
