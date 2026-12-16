# App Store assets

The screenshots and copy for **Sleeves Up** on the App Store. The brand, the captions' rules and the
seeded record are the Play set's (`../play-store-assets/`); this folder adds what Apple asks for.

| File | Spec | Use |
|---|---|---|
| `LISTING.md` | — | App Store Connect's text in English (U.K.) and Arabic, the screenshot captions, and the settings to enter. Regenerated for paid sync before v5.0 ships |
| `screenshots/<locale>/raw/<device>/` | — | Simulator captures, uncaptioned; input to `generate_screenshots.py` |
| `generate_screenshots.py` | — | Composites each `raw/<device>/` into `<device>/`, captions parsed from `LISTING.md` |
| `screenshots/<locale>/iphone/` | 1320×2868 PNG ×8 | iPhone 6.9" screenshots (generated) |
| `screenshots/<locale>/ipad/` | 2064×2752 PNG ×8 | iPad 13" screenshots (generated) |

The app icon is the asset catalog's (`ios/SleevesUp/Assets.xcassets/AppIcon`); App Store Connect takes
it from the build.

## Capturing

`StoreScreenshotTests` (in `ios/SleevesUpUITests/`) walks the app over a seeded record and writes one
PNG per screen. Shoot on the **iPhone 17 Pro Max** and **iPad Pro 13-inch (M5)** simulators, whose
screens are the two sizes above, so nothing is resized before compositing.

The simulator keeps the Mac's clock and cannot be set, so the record is seeded around **today**:
`seed_demo_data.py` takes today's date and the open session's start, and searches a seed for which the
summary month (last month) opens on a session and misses seven days. Every run of a set must fall on
the same day, and the caption under slot 3 must state that month's figures (`23 days out of 30` for a
30-day month, `24 days out of 31` for a 31-day one). The Play set is shot on the same date (its
emulator's clock can be set), so both stores show one record.

Per device, language (`en-GB`, `ar`) and state (`open`: a session running, for slot 5; `none`: no
session, so the Habits screen is unlocked):

```bash
DEV=<simulator id>; LANG_=en-GB; STATE=none; OUT=/tmp/shots/iphone-$LANG_-$STATE
# The whole simulator in the set's language, so the share sheet and status bar match; Latin digits.
xcrun simctl boot $DEV
xcrun simctl spawn $DEV defaults write 'Apple Global Domain' AppleLanguages -array en-GB   # or ar
xcrun simctl spawn $DEV defaults write 'Apple Global Domain' AppleLocale en_GB            # or ar_AE@numbers=latn
xcrun simctl shutdown $DEV && xcrun simctl boot $DEV
# Install a build-for-testing build, open it once so the record exists, then seed it.
xcrun simctl install $DEV <DerivedData>/Build/Products/Debug-iphonesimulator/SleevesUp.app
xcrun simctl launch $DEV com.nexusai.sleevesup -welcome_seen YES; sleep 4
xcrun simctl terminate $DEV com.nexusai.sleevesup
G=$(xcrun simctl get_app_container $DEV com.nexusai.sleevesup group.com.nexusai.sleevesup)
DB="$G/Library/Application Support/record.sqlite"
python3 play-store-assets/seed_demo_data.py "$DB" $LANG_ $(date +%Y-%m-%d) none   # or HH:MM: 53 minutes ago
# The Play set's reminder times (Writing 09:00, Gym 18:00, Guitar 20:00), by habit uuid, in id order.
for pair in $(sqlite3 -list -noheader "$DB" "select uuid from habits order by id" | paste -d, - <(printf '540\n1080\n1200\n')); do
  xcrun simctl spawn $DEV defaults write com.nexusai.sleevesup reminder_minute_${pair%,*} -int ${pair#*,}
done
xcrun simctl status_bar $DEV override --time 9:41 --batteryState charged --batteryLevel 100 --wifiBars 3 --cellularBars 4
cd ios && TEST_RUNNER_STORE_SCREENSHOTS_DIR=$OUT TEST_RUNNER_STORE_SCREENSHOTS_DAY=<a yyyy-MM-dd in last month> \
  TEST_RUNNER_STORE_SCREENSHOTS_LANGUAGE=$LANG_ TEST_RUNNER_STORE_SCREENSHOTS_ORIENTATIONS=portrait \
  xcodebuild -project SleevesUp.xcodeproj -scheme SleevesUp -destination "id=$DEV" \
  -only-testing:SleevesUpUITests/StoreScreenshotTests test-without-building
```

Pick a `DAY` the seed forces two sessions on (one of `evening_days()`, a Wednesday or Friday), so
slot 7 shows a day with more than one session. A run after midnight seeds the open session no
earlier than 00:01, and today's closed sessions are left out when they would follow it.

Then copy each run's captures into the raws by slot:

| Slot | Raw | From |
|---|---|---|
| 1 | `01-calendar.png` | `none/portrait-03-history-month.png` |
| 2 | `02-face-check.png` | `none/portrait-14-welcome-presence.png` |
| 3 | `03-summary.png` | `none/portrait-05-reports-month.png` |
| 4 | `04-habits.png` | `none/portrait-09-habits.png` |
| 5 | `05-running.png` | `open/portrait-01-checkin.png` |
| 6 | `06-start-times.png` | `none/portrait-06-reports-more.png` |
| 7 | `07-day.png` | `none/portrait-04-history-day.png` |
| 8 | `08-export.png` | `none/portrait-15-export.png` |

and composite, under the Pillow with raqm (`../play-store-assets/README.md`):

```bash
/tmp/assets-venv/bin/python app-store-assets/generate_screenshots.py   # both languages, or name one
```

Set each simulator back to `en-GB` afterwards, and clear the status bar with
`xcrun simctl status_bar $DEV clear`.

## Checking a layout on iPad

The same test, with `TEST_RUNNER_STORE_SCREENSHOTS_ORIENTATIONS=portrait,landscape` on the iPad
simulator, shoots every screen both ways up, including the gate and the welcome tour. Landscape
captures are stored in the device's native orientation, so rotate them to review. The camera preview's
own rotation still needs a real iPad: the simulator has no camera.
