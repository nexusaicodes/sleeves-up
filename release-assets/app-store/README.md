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
- App Review needs a way into Sync. Sign-in is an emailed code, so before submitting, the server needs
  a review account, with its details in App Review Information as the notes' last-but-one paragraph says.

## Screenshot slots

iPhone 6.9" 1320×2868 (iPhone 17 Pro Max sim) and iPad 13" 2064×2752 (iPad Pro 13-inch (M5) sim),
8 each, same slots, no Sync slot.

| Raw | Screen (`none` or `open`: the seed's last argument) |
|---|---|
| `01-calendar` | `none`: History, last month |
| `02-face-check` | `none`: the tour's presence page (the sim has no camera) |
| `03-summary` | `none`: Reports, last month |
| `04-habits` | `none`: the switcher's sheet |
| `05-running` | `open`: Check In |
| `06-start-times` | `none`: Reports, scrolled to the start times |
| `07-day` | `none`: History, a day with 2+ sessions (a Wednesday or Friday, `evening_days()`) |
| `08-export` | `none`: Reports' export share sheet |

## Capturing

Walk the app by hand over a seeded record. The simulator keeps the Mac's clock, so seed around today
(seed notes: `../README.md`). Per device, language and state:

```bash
DEV=<sim id>; LANG_=en-GB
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
xcrun simctl status_bar $DEV override --time 9:41 --batteryState charged --batteryLevel 100 --wifiBars 3 --cellularBars 4
xcrun simctl launch $DEV com.nexusai.sleevesup    # -welcome_seen NO for the tour
xcrun simctl io $DEV screenshot release-assets/app-store/screenshots/$LANG_/raw/iphone/01-calendar.png   # each slot
```

- Then `uv run --project release-assets screenshots app-store`.
- After: set the sim back to `en-GB`, `xcrun simctl status_bar $DEV clear`.
- iPad layout check: rotate the simulator (⌘→). Camera rotation needs a real iPad.
