# play-store

Play-only notes for Claude; layout, commands, copy rules, seed and brand are in `../README.md`.

- `LISTING.md`: locales and store settings. `listing/<locale>.md`: one "## <field>" per Console field
  (limits: title 30, short 80, full 4000 with en-GB near it, what's new 500).
- Feature graphic: upload `../brand/feature-graphic/<locale>.png` (`feature-graphic`).
- Panels: `uv run --project release-assets screenshots play [en-GB|ar] [phone|tablet]`.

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
uv run --project release-assets seed-demo /tmp/_app en-GB 2026-12-01
U=$(adb shell stat -c %u /data/data/$P); adb push /tmp/_app $D/_app
adb shell "rm -f $D/_app-wal $D/_app-shm; chown $U:$U $D/_app; chmod 660 $D/_app; restorecon $D/_app"
```

- Reminder prefs don't travel with `_app`. Add to `shared_prefs/reminder_prefs.xml` (pull, edit,
  push, chown/chmod/restorecon as above):
  `reminder_minute_5c0d1e2f-0000-4000-8000-00000000a002` = 1080,
  `reminder_minute_5c0d1e2f-0000-4000-8000-00000000a003` = 1200.
- The seed opens a session, which locks Habits; shoot Habits and tablet Check-In after checking out
  (wait for Use device unlock, PIN).
- Summary month = month before the seed date (see the seed notes in `../README.md`).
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
- Capture: `adb exec-out screencap -p > release-assets/play-store/screenshots/<locale>/raw/<device>/<file>.png`,
  then `uv run --project release-assets screenshots play`.
