# app-store

App Store-only notes for Claude; layout, commands, copy rules, seed and brand are in `../README.md`.

- `LISTING.md`: locales, App Store Connect settings, App Review notes. `listing/<locale>.md`: one
  "## <field>" per ASC field (limits: name 30, subtitle 30, promotional 170, description 4000 with
  en-GB near it, keywords 100, what's new 4000).
- The app icon ships in the build (`ios/SleevesUp/Assets.xcassets/AppIcon`, from `icons`). No feature
  graphic: ASC has no such field.
- Panels: `uv run --project release-assets screenshots app-store [en-GB|ar] [iphone|ipad]`.

## Copy notes

- One "Screenshots" list serves iPhone and iPad; file names live in `screenshots.py` `APP_STORE_NAMES`.
- iOS words: "cleared" for a dismissed notification (Arabic مسحته); Face ID, Touch ID, passcode;
  Live Activity; Home Screen widget. Keywords: comma-separated, no spaces, nothing already in name
  or subtitle.
- Promotional text changes without a submission; everything else ships with a version.
- Claims: without sync the app opens no connection (`URLSession` only in `ios/SleevesUp/Sync/`;
  re-check `grep -rln "URLSession\|NWConnection" ios/SleevesUp ios/Common ios/SleevesUpWidgets`).
  No frame reaches the app (`AVCaptureMetadataOutput` face bounds). The record rides the iPhone's
  own backup.
- App Privacy: linked to the user, app functionality (data collected: `../README.md`).
- **Open:** App Review needs a way into Sync. Sign-in is an emailed code, so the server needs a
  review account the notes can name; until then the notes' last-but-one paragraph is a promise.

## Screenshot slots

iPhone 6.9" 1320×2868 (iPhone 17 Pro Max sim) and iPad 13" 2064×2752 (iPad Pro 13-inch (M5) sim),
8 each, same slots. No Sync slot: `StoreScreenshotTests` has no Sync screen (needs a build naming
a server); add one there before adding a slot here.

| Raw | From the test run (`none` or `open` state) |
|---|---|
| `01-calendar` | `none/portrait-03-history-month.png` |
| `02-face-check` | `none/portrait-14-welcome-presence.png` (sim has no camera) |
| `03-summary` | `none/portrait-05-reports-month.png` |
| `04-habits` | `none/portrait-09-habits.png` |
| `05-running` | `open/portrait-01-checkin.png` |
| `06-start-times` | `none/portrait-06-reports-more.png` |
| `07-day` | `none/portrait-04-history-day.png` (a day with 2+ sessions) |
| `08-export` | `none/portrait-15-export.png` |

## Capturing

`StoreScreenshotTests` (`ios/SleevesUpUITests/`) walks a seeded record and writes one PNG per screen.
The simulator keeps the Mac's clock, so seed around today (seed notes: `../README.md`). Per device, language and state (`none`: Habits unlocked; `open`: slot 5):

```bash
DEV=<sim id>; LANG_=en-GB; STATE=none; OUT=/tmp/shots/iphone-$LANG_-$STATE
xcrun simctl boot $DEV
xcrun simctl spawn $DEV defaults write 'Apple Global Domain' AppleLanguages -array en-GB   # or ar
xcrun simctl spawn $DEV defaults write 'Apple Global Domain' AppleLocale en_GB            # or ar_AE@numbers=latn
xcrun simctl shutdown $DEV && xcrun simctl boot $DEV
xcrun simctl install $DEV <DerivedData>/Build/Products/Debug-iphonesimulator/SleevesUp.app
xcrun simctl launch $DEV com.nexusai.sleevesup -welcome_seen YES; sleep 4
xcrun simctl terminate $DEV com.nexusai.sleevesup
G=$(xcrun simctl get_app_container $DEV com.nexusai.sleevesup group.com.nexusai.sleevesup)
DB="$G/Library/Application Support/record.sqlite"
uv run --project release-assets seed-demo "$DB" $LANG_ $(date +%Y-%m-%d) none   # or HH:MM, 53 min ago
for pair in $(sqlite3 -list -noheader "$DB" "select uuid from habits order by id" | paste -d, - <(printf '540\n1080\n1200\n')); do
  xcrun simctl spawn $DEV defaults write com.nexusai.sleevesup reminder_minute_${pair%,*} -int ${pair#*,}
done
xcrun simctl status_bar $DEV override --time 9:41 --batteryState charged --batteryLevel 100 --wifiBars 3 --cellularBars 4
cd ios && TEST_RUNNER_STORE_SCREENSHOTS_DIR=$OUT TEST_RUNNER_STORE_SCREENSHOTS_DAY=<yyyy-MM-dd last month> \
  TEST_RUNNER_STORE_SCREENSHOTS_LANGUAGE=$LANG_ TEST_RUNNER_STORE_SCREENSHOTS_ORIENTATIONS=portrait \
  xcodebuild -project SleevesUp.xcodeproj -scheme SleevesUp -destination "id=$DEV" \
  -only-testing:SleevesUpUITests/StoreScreenshotTests test-without-building
```

- `DAY`: one the seed gives two sessions (`evening_days()`, a Wednesday or Friday) for slot 7.
- Copy captures into `screenshots/<locale>/raw/<device>/` by the table, then
  `uv run --project release-assets screenshots app-store`.
- After: set the sim back to `en-GB`, `xcrun simctl status_bar $DEV clear`.
- iPad layout check: `TEST_RUNNER_STORE_SCREENSHOTS_ORIENTATIONS=portrait,landscape` shoots both
  ways (landscape stored in native orientation; rotate to review). Camera rotation needs a real iPad.
