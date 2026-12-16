# play-store-assets

Working notes for Claude. Run everything from the repo root.

## Layout

```
LISTING.md                 index: locales, store settings
listing/<locale>.md        the copy, one "## <field>" per Console field (en-GB, ar)
listing.py                 reads both stores' listing/; run it to check their limits
generate_icons.py          the brand mark: drawables, splash, iOS icons, Play icon
generate_feature_graphic.py  → feature-graphic/<locale>.png      (untracked)
generate_screenshots.py    raw captures → captioned panels         (untracked)
seed_demo_data.py          demo record for both stores' screenshots
screenshots/<locale>/raw/{phone,tablet}/   captures in   (.gitkeep only)
screenshots/<locale>/{phone,tablet}/       panels out    (.gitkeep only)
```

PNGs here are gitignored: regenerate, never commit. `app-store-assets/generate_screenshots.py`
imports `STYLES`, `wrap`, `balance`, `rounded` from `generate_screenshots.py` and `font`, `TOP`,
`BOT`, `PAPER` from `generate_feature_graphic.py`; keep those signatures.

## Commands

```bash
python3 play-store-assets/listing.py                         # both stores: limits + locale parity
python3 play-store-assets/generate_icons.py                  # then paste printed pathData (below)
$PY play-store-assets/generate_feature_graphic.py [en-GB|ar]
$PY play-store-assets/generate_screenshots.py [en-GB|ar] [phone|tablet]
python3 play-store-assets/seed_demo_data.py <db> [en-GB|ar] [YYYY-MM-DD [HH:MM|none]]
```

`$PY` needs Pillow; Arabic also needs raqm (FriBiDi), else it stops with a message:

```bash
brew install fribidi
/opt/homebrew/bin/python3 -m venv /tmp/assets-venv     # same arch as Homebrew, or raqm won't load
/tmp/assets-venv/bin/pip install "pillow==11.3.0"
```

## Writing the copy

- Every field is a fenced block pasted verbatim; screenshots and the feature graphic read their
  words from here. Panel file names and order live in `generate_screenshots.py` `DEVICES`; caption
  count must match (the generator refuses otherwise).
- Limits: title 30, short 80, full 4000 (en-GB is near it), what's new 500. Play rejects over-limit
  text, never truncates. Run `listing.py` after any edit.
- Banned words, both languages: `docs/product-rules.md` "Words that must stay out". Binds denials
  too. Rules: `docs/product-rules.md`; nothing grades a day, ranks habits, or implies a target.
- Claims to re-verify before each release: the free app makes no network call
  (`verifyMergedManifest`, `docs/sync-api.md` network line); sync is end-to-end encrypted with the
  key only on devices; no image is captured. "No internet permission" is false since sync.
- What's new is per version code: replace it wholesale each release, written against the version
  live on Play (ask Play, not the tags).
- Arabic: MSA in the app's words. الحضور for showing up (Check In = تسجيل الحضور), عادة never
  هدف, Latin digits, `Sleeves Up` stays Latin. Arabic copy is owner-reviewed; don't flag it.
- Data safety form: collected = email address and purchase history (sync account and its
  purchase), matching `ios/SleevesUp/PrivacyInfo.xcprivacy`. The record leaves only as ciphertext
  the server cannot read. Re-read Play's current form text when resubmitting.

## Screenshot slots

Phone (1080×1920 out, 8). Slots 1–3 must sell alone: Play shows the first two or three.

| File | Shows |
|---|---|
| `01-calendar` | History month, binary, gaps mostly weekends; never a perfect month |
| `02-face-check` | The gate's camera disclosure |
| `03-summary` | Reports month: days shown up of tracked (caption states 23 of 30) |
| `04-sync` | Sync screen, set up (build with `SYNC_BASE_URL`, signed in) |
| `05-habits` | Habits screen: three names and reminder times, nothing else |
| `06-running` | Timer notification in the shade, chronometer running |
| `07-start-times` | Reports start-time split |
| `08-export` | Share sheet mid-export |

Tablet (2560×1600 out, 4; `CheckIn_Tablet_API33`, expanded width): `01-history` (two-pane, a day
selected), `02-check-in` (Check-In at rest, no session open), `03-reports`, `04-habits`.

Never in a shot: a ring or bar filling, shaded calendar, any superlative, the word streak.

## Capturing (Android emulator, release build, seeded record)

Never a real device: its history is thin and it would publish the owner's record.
AVDs on `android-33/google_apis` (root works, clock settable): `CheckIn_API33` (pixel_6; its shade
renders the FGS notification) and `CheckIn_Tablet_API33`
(`avdmanager create avd -n CheckIn_Tablet_API33 -k "system-images;android-33;google_apis;arm64-v8a" -d pixel_tablet`).

```bash
$ANDROID_HOME/emulator/emulator -avd CheckIn_API33 -timezone Asia/Dubai -camera-front emulated &
adb root; adb shell settings put global auto_time 0
adb shell date 120116052026.00            # shoot date 16:05; the seed's date must match
adb shell locksettings set-pin 1234        # gate fallback: no emulated camera finds a face
adb install -r android/build/outputs/apk/release/app-release.apk
# open the app, walk first run (tour, naming step: Writing 09:00, notification ask)
P=com.nexusai.checkin.app; D=/data/data/$P/databases; adb shell am force-stop $P
for f in _app _app-wal _app-shm; do adb exec-out "cat $D/$f" > /tmp/$f; done   # WAL holds the schema
python3 play-store-assets/seed_demo_data.py /tmp/_app en-GB 2026-12-01
U=$(adb shell stat -c %u /data/data/$P); adb push /tmp/_app $D/_app
adb shell "rm -f $D/_app-wal $D/_app-shm; chown $U:$U $D/_app; chmod 660 $D/_app; restorecon $D/_app"
```

- Reminder prefs don't travel with `_app`. Add to `shared_prefs/reminder_prefs.xml` (pull, edit,
  push, chown/chmod/restorecon as above):
  `reminder_minute_5c0d1e2f-0000-4000-8000-00000000a002` = 1080,
  `reminder_minute_5c0d1e2f-0000-4000-8000-00000000a003` = 1200.
- The seed opens a session, which locks Habits; shoot Habits and tablet Check-In after checking out
  (wait for Use device unlock, PIN).
- Summary month = month before the seed date; the seed is searched so it opens on a session and
  misses 7 days. Another month length changes caption 3's numbers. The App Store set uses the same
  seed on the same day (`app-store-assets/README.md`); shoot both on one day.
- `date_key` follows the script's `TZ` (+4): launch with `-timezone` to match.
- `-camera-front emulated`, never `virtualscene` (black) or `webcam0` (host camera).
- Locale: en-GB device (`setprop persist.sys.locale en-GB; setprop ctl.restart zygote`, Monday
  weeks). Arabic: seed with `ar`, `cmd locale set-app-locales $P --locales ar` before first run,
  device `ar-AE-u-nu-latn` (Saturday weeks); reset to `en-US` after. A reinstall may restore the
  app locale: clear with `--locales ""`.
- Status bar: `settings put global sysui_demo_allowed 1`, then `am broadcast -a
  com.android.systemui.demo -e command enter`, `clock -e hhmm 1605`, `battery -e level 100`,
  `network -e wifi show -e fully true -e level 4`, `notifications -e visible false` (re-send before
  each capture). Re-set the clock and restart the app before the shade shot.
- Tablet taskbar: `pm disable-user --user 0 com.google.android.apps.nexuslauncher` and
  `cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.threebutton`;
  re-enable after.
- Capture: `adb exec-out screencap -p > play-store-assets/screenshots/<locale>/raw/<device>/<file>.png`,
  then run `generate_screenshots.py`.

## Brand mark

`generate_icons.py` is the mark's only geometry (3×3 rounded cells, seven filled). It writes
`res/drawable/ic_splash_icon.xml` + its two interpolators, the iOS asset catalogs and
`android/src/main/ic_launcher-playstore.png`, and prints `pathData` for `ic_launcher_foreground.xml`
and `ic_stat_check_in.xml`: paste those, never hand-edit a path. Mirror geometry changes in
`BrandGrid` / `BrandGridMotion`. Sized to the launcher's 72dp window; corners are cubic Béziers
(Android's `PathParser` diverges on arcs). `verify()` asserts the safe circle.

The feature graphic shares only `CORNER_FRAC` with it; it asserts the text clears the grid and the
last column straddles the right edge. Arabic mirrors the composition.
