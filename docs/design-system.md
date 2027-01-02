# Design system

Every colour, opacity, type style, spacing, size, corner, stroke and timing the two apps draw with, and the reasoning behind each. Android's tokens are in `android/src/main/java/com/checkin/app/ui/theme/` (`Color.kt`, `Type.kt`, `Theme.kt`) and `ui/components/`; iOS's are in `ios/Common/` (`Palette.swift`, `Spacing.swift`) and `ios/SleevesUp/Theme/`. This file and those sources change together.

## The rule: nothing visual is invented

- **A value comes from this file.** A colour, an alpha, a type style or weight, a spacing, a size, a corner, a stroke, a duration or an easing that a feature needs is one of the tokens below, read through its platform name.
- **A value that is not here is asked before it is built.** Raise it with the owner (what it is for, the nearest existing token, why that one does not fit). Once agreed, it is added here and to both platforms' token files in the same change as the code that uses it.
- **A neighbouring screen is not a source.** Copying a literal from code beside the feature, or eyeballing a shade that "looks close", is how the two apps drift apart.
- **Both apps take the same token.** Android is the reference for how a thing looks; iOS matches it in its own controls (iOS rule 7's platform behaviour aside). A difference between the apps is either listed under *Platform differences* with its reason, or it is a bug.
- **Contrast is part of the token.** A new pair that carries text or must be seen gets a row in the contrast table, measured from the hex values, before it ships.

## Colour

The app takes mudda's two schemes: navy ink on cream paper in light, cream ink on night-navy paper in dark, brass for marks, and vermilion as the one accent. On Android they go into Spark's slots through `lightSparkColors(…)` and `darkSparkColors(…)` (`SparkLight`/`SparkDark` in `Color.kt`); nothing else about Spark changes, and Spark's defaults would ship Leboncoin's orange. iOS carries mudda's roles and the app tokens (not Spark's derived slots, which it has no use for) in `Palette.swift`, a hand copy of the same values. No dynamic colour, on either app.

### Roles

Mudda's roles at 0.2.0:

| Role | Light | Dark | Mudda's use |
|---|---|---|---|
| `paper` | `#f1e6ce` | `#0e1830` | The page |
| `paper-200` | `#e9dcc0` | `#15233f` | A raised surface |
| `paper-300` | `#dfd0b0` | `#1c2c4d` | A higher or pressed surface |
| `ink` | `#1b2a4a` | `#efe4cb` | Text, primary fills |
| `ink-muted` | `#46536e` | `#a7b0c2` | Quieter text, the primary button's hover |
| `brass` | `#8c6a2e` | `#c9a56a` | Large labels and marks: under 4.5:1 on light paper, so never small text |
| `brass-fill` | `#7f5f28` | `#c9a56a` | Brass surfaces under paper-coloured text |
| `vermilion` | `#b3341c` | `#e5583b` | The one accent: focus, errors, what needs attention. Nothing decorative |

**What each colour means, and nothing else.**
- **Ink**: text, primary fills, the stop action, the selected calendar day's ring.
- **Ink-muted**: quieter text. **Quiet text is ink-muted at full strength, never ink or ink-muted at an alpha** (an alpha on text fails contrast; see the placeholder and outside-record rows below).
- **Brass**: a recorded day, the check-in action (as brass-fill), selection in Spark's controls, a passed presence check (the viewfinder's lock and the settled mark), and a paid feature (the crown and the outline of its row, and of the card that greets its payment). Five meanings, all marks.
- **Vermilion**: errors, focus and what needs attention. Never an action's colour and never decoration.
- **Teal**: the third chart hue only.
- **There is no red in the app** beyond vermilion's errors, no success or danger colour, and no ramp: nothing has a strength that grades.

**How the roles map.** Spark's intents follow the mapping mudda already uses for daisyUI (its `engine.css`): primary → ink, secondary → brass-fill, accent and error → vermilion, neutral and info → ink-muted, success → ink, warning → brass-fill. Some Spark slots have no mudda colour: containers, variants, the outline and the dark elevation tint. Those are derived from mudda's own colours, and the **From** column says how. Mudda is the source; nothing gates the copy.

### Spark slots (Android)

Brand intents:

| Slot (`on…` after the slash) | Light | Dark | From |
|---|---|---|---|
| `main` / `onMain` | `#1b2a4a` / `#f1e6ce` | `#efe4cb` / `#0e1830` | ink / paper |
| `mainContainer` / `onMainContainer` | `#dfd0b0` / `#1b2a4a` | `#1c2c4d` / `#efe4cb` | paper-300 / ink |
| `mainVariant` / `onMainVariant` | `#46536e` / `#f1e6ce` | `#a7b0c2` / `#0e1830` | ink-muted (mudda's primary hover) / paper |
| `support` / `onSupport` | `#7f5f28` / `#f1e6ce` | `#c9a56a` / `#0e1830` | brass-fill / paper |
| `supportContainer` / `onSupportContainer` | `#dfd0b3` / `#1b2a4a` | `#2c2f39` / `#efe4cb` | Derived: brass-fill at 16% over paper / ink |
| `supportVariant` / `onSupportVariant` | `#665230` / `#f1e6ce` | `#d6bc8f` / `#0e1830` | Derived: brass-fill moved 25% toward ink (light) or white (dark) / paper |
| `accent` / `onAccent` | `#b3341c` / `#f1e6ce` | `#e5583b` / `#0e1830` | vermilion / paper |
| `accentContainer` / `onAccentContainer` | `#e8cdb5` / `#1b2a4a` | `#2c2132` / `#efe4cb` | Derived: vermilion at 14% over paper / ink |
| `accentVariant` / `onAccentVariant` | `#8d3228` / `#f1e6ce` | `#ea7962` / `#0e1830` | Derived: vermilion moved 25% toward ink (light) or 20% toward white (dark) / paper |

Status and utility intents (each with its `on…` colour paper, its container as named, and the container's `on…` colour ink):

| Slot | Takes | From |
|---|---|---|
| `success` | `main`'s values; container `mainContainer` | Mudda's adapter maps success to ink. The app uses no success intent. |
| `alert` | `support`'s values; container `supportContainer` | Mudda's warning |
| `error` | `accent`'s values; container `accentContainer` | Mudda's error |
| `info`, `neutral` | ink-muted (`#46536e` / `#a7b0c2`); container paper-300 | Mudda's info and neutral |
| `focus` | vermilion; container paper-300 | Mudda's focus ring |
| `ai`, `business`, `service`, `new` | the first three take `neutral`'s values, `new` takes `main`'s | Unused by the app. Set anyway, so that no Leboncoin default ships |

Surfaces and lines:

| Slot | Light | Dark | From |
|---|---|---|---|
| `background` / `onBackground` | `#f1e6ce` / `#1b2a4a` | `#0e1830` / `#efe4cb` | paper / ink |
| `surface` / `onSurface` | as `background` | as `background` | Spark's own default keeps surface equal to background and raises a surface by elevation. Kept. |
| `backgroundVariant` / `onBackgroundVariant` | `#e9dcc0` / `#46536e` | `#15233f` / `#a7b0c2` | paper-200 / ink-muted. The bridge makes these M3's `surfaceVariant`/`onSurfaceVariant`, which here are `SectionCard`'s container and the app's secondary text. Spark's default `onBackgroundVariant` is the full text colour. |
| `surfaceInverse` / `onSurfaceInverse` | `#1b2a4a` / `#f1e6ce` | `#efe4cb` / `#0e1830` | ink / paper: the snackbar |
| `surfaceDark` / `onSurfaceDark` | `#1b2a4a` / `#f1e6ce` | `#15233f` / `#efe4cb` | ink / paper (light); paper-200 / ink (dark) |
| `surfaceTint` | as `surface` | `#4f7ebc` | Light: unused. Dark: derived so Spark's elevation steps land on mudda's night papers (see Spark's source, point 4) |
| `outline` | `#717886` | `#6a7388` | Derived: ink-muted mixed into paper until it clears 3:1 on paper and paper-200, the WCAG minimum for a control's boundary |
| `outlineHigh` | `#1b2a4a` | `#efe4cb` | ink. Spark's default is its near-black text colour. |
| `scrim`, `dimContent1`–`5` | Spark's | Spark's | Unchanged. Spark's `scrim` is black; **the app draws no overlay in it** (see *Camera overlay*). The one place it shows is behind Spark's own modal bottom sheets (the habit sheets), which draws it as its backdrop and takes no other |

### App tokens

| Token (Android / iOS) | Light | Dark | Use |
|---|---|---|---|
| `dayColor()` / `Palette.dayColor` | `#8c6a2e` | `#c9a56a` | brass. On the calendar at `RECORDED_DAY_ALPHA` (0.40); at full strength for Reports' showed-up arc, the presence check's pass and a paid row's or card's crown and outline. |
| `startActionColors()` / `startAction` | `#7f5f28` / `#f1e6ce` | `#c9a56a` / `#0e1830` | brass-fill under paper: Check In. In dark the two brasses are one value. |
| `stopActionColors()` / `stopAction` | `#1b2a4a` / `#f1e6ce` | `#efe4cb` / `#0e1830` | ink under paper: Check Out, and the Live Activity's Check Out pill. |
| `descriptiveHues` | `#1b2a4a`, `#8c6a2e`, `#2c6a70` | `#efe4cb`, `#c9a56a`, `#79b2b0` | ink, brass and teal: the splits' three hues. Teal is the one colour not in mudda. |
| `nightScheme` / `Palette.night*` | the dark column, whatever the theme | | What sits over the camera preview. iOS reads its `night*` colours from the dark half of each `UI.*` role, never a second hex. |
| `notification_accent` | `#7f5f28` | `#7f5f28` | brass-fill, set on every notification so the icon chip and action text never take the device's dynamic accent. The system adjusts it for its own shade. |

**Why brass and ink for the action.**
- **No red in the app.** In mudda, red (vermilion) means errors and attention, so a red Check Out would say what `ButtonIntent.Danger` says, the reading the action-colour rule forbids.
- **The start half stays the recorded-day hue.** Brass marks the day and brass-fill carries the label, which is how mudda splits the two.
- **The stop half equals Spark's `main` and mudda's primary button.** Keep it as an app token anyway: start and stop stay one pair in one file, and the animated change between them keeps working. Don't reach for `ButtonIntent.Main`.
- **The two halves stand apart.** brass-fill against ink is 2.42:1 in light, and brass against cream ink is 1.83:1 in dark, where the hue gap (gold against cream) does more of the work; the label and the icon change with the colour.

**Why teal is the third chart hue.** The splits need three hues of equal weight. Mudda has two, ink and brass; its third colour, vermilion, is reserved for attention. Ink with ink-muted would be one hue at two strengths, a ramp. Under Spark's bridge `tertiary` is `support`, so hues read from the scheme's primary, tertiary and secondary would collapse to two colours. The three must be app tokens. The teal:
- **Its weight is close to brass's** on the chart card (paper-200): 4.54:1 against brass's 3.67:1 in light, and 6.55:1 against 6.75:1 in dark.
- **It survives colour blindness.** It sits across the blue–yellow axis from brass, which survives red–green colour blindness. In simulation it stays at ΔE ≥ 38 from brass under protanopia, deuteranopia and tritanopia, in both themes.
- **Ink is the heaviest of the three** (10.47:1 on paper-200 in light). The categories have no order, but if the ink segment reads as the important one on a device, ink-muted (`#46536e` / `#a7b0c2`, 5.68:1 / 7.17:1) is the fallback.

### Platform surfaces

| Surface | Light | Dark | Source |
|---|---|---|---|
| Launcher icon | paper mark on an ink tile | same on Android; on iOS a cream mark on night paper, and a white mark on black for the tinted Home Screen | `release-assets` `icons.py` (`PAPER`, `INK`, `CREAM`, `NIGHT_PAPER`) |
| Splash (Android) / launch screen (iOS) | paper background, ink mark | night paper, cream mark | `brand_window_background`, `splash_mark` (`values*/colors.xml`); `LaunchBackground` colour set and `LaunchMark` |
| Home-screen widget | paper background, ink label and running mark; the mark at rest is ink at `widgetRest` (0.40) | night paper, cream | `values*/colors.xml` (`widget_*`); `CheckInWidget.swift` |
| Live Activity / Dynamic Island | paper tint, ink text; Check Out pill in `stopAction` | `nightInk` on the island | `SessionLiveActivity.swift` |
| Notifications | white small-icon silhouette (the platform requires it), chip and actions in `notification_accent` | same | `ic_stat_*.xml`, `NotificationFactory` |

The generator owns the mark's geometry and the launcher and splash-mark colours; `brand_window_background`, `splash_mark` and the widget colours are hand-kept beside it and must equal the roles above.

## Opacity

One scale, named once. A new alpha is a question for the owner, not a literal.

| Token | Value | Android | iOS | Use |
|---|---|---|---|---|
| `muted` | 0.72 | Spark `dim1` | `Opacity.muted` | The habit switcher while a session locks it, its name and its lock, which must still read (5.2:1 / 7.7:1) |
| `disabled` | 0.40 | Spark `dim3` | `Opacity.disabled` | A disabled control, applied to `onSurface`. Never to text that must be read |
| `recordedDay` | 0.40 | `RECORDED_DAY_ALPHA` (`Color.kt`) | `Palette.recordedDayAlpha` | A recorded day's cell. Its own token though it equals `disabled`, so neither drags the other |
| `track` | 0.15 | `TRACK_ALPHA` (`Color.kt`) | `Palette.trackAlpha` | The gauge's mark at rest |
| `pulseFloor` | 0.25 | `PULSE_MIN_ALPHA` | `Opacity.pulseFloor` | The ongoing row's pulse at its faintest |
| `paidEdge` | 0.25 | `PAID_EDGE_ALPHA` | `Opacity.paidEdge` | A paid row's or card's brass outline where the glint is not |
| `chartFill` | 0.16 | `CHART_FILL_ALPHA` | `Opacity.chartFill` | The line chart's area: one flat fill, never a gradient (a fill denser where hours are higher is a ramp) |
| `divider` | 0.50 | `DIVIDER_ALPHA` | `Opacity.divider` | `outline` at half strength: every rule and hairline, `SectionDivider` and both charts' baselines |
| `pressed` | 0.80 | Spark's ripple | `Opacity.pressed` | iOS's pressed button; Android takes Spark's own feedback |
| `widgetRest` | 0.40 | `widget_mark_rest` | `Palette.widgetRestAlpha` | The widget's mark at rest: 2.25:1 / 3.24:1, acceptable only because the label carries the meaning |
| `lookingBrackets` | 0.75 | `LOOKING_ALPHA` | `Opacity.lookingBrackets` | The viewfinder's cream brackets while the gate looks |

### Camera overlay

Everything drawn over the camera preview darkens it with **night paper (`#0e1830`)**, on both apps, at one of three strengths. On Android these alphas live beside the code that draws them, in `ui/presence/` (`OVERLAY_PANEL_ALPHA` in `PresenceCheckContent`, `OVERLAY_DIM_ALPHA` and `OVERLAY_HALO_ALPHA` in `PresenceViewfinder`), not in `Color.kt`. The preview runs under the status bar in both themes, so while the check is on screen the status bar's icons are light in both (`HoldLightStatusBarIcons`, which `CheckInAppTheme` reads before it writes the window's appearance):

| Token | Value | Use |
|---|---|---|
| `overlayPanel` | 0.97 | Behind text and controls over the preview: the dismiss control and the bottom card. Sized so vermilion error text clears 4.5:1 over a white wall (4.52:1); at 0.88 it would be 3.44:1, since navy is lighter than black |
| `overlayDim` | 0.60 | The whole preview once a pass shows, so a face still moving in it recedes; and the **status scrim**, a band the status bar's height at the top of the preview throughout the check, so the light icons read over a white wall; the welcome clip's scrim under the status bar, the bar and Skip |
| `overlayHalo` | 0.35 | The thin halo under each bracket stroke, which keeps the brackets visible over a white wall |

## Typography

Two bundled typefaces split by reading size: **Outfit** for display, headline and title, **Manrope** for body and label. Their x-heights (0.460 vs 0.540 em) make each wrong at the other's size. Under Arabic and Hindi, **IBM Plex Sans Arabic** and **IBM Plex Sans Devanagari** replace both (no per-glyph fallback on either platform). Hindi takes no letter spacing (Material's would cut the headline Devanagari letters hang from; iOS sets none in any language). Sizes are Material 3's, all in `sp` (Android) or scaled with Dynamic Type from the named text style (iOS). The full mechanics (Spark's one-family theme, `AppTypography`, the M3 bridge) are in the typeface convention of `docs/conventions.md`.

**Each role has one weight, baked into the token.** A call site never passes `fontWeight`; a different weight is a different token, and a new one is asked for.

| Role | Face | Size | Weight | Android | iOS | Use |
|---|---|---|---|---|---|---|
| Welcome line | Outfit | 36 | Regular | `displaySmall` | `AppFont.displaySmall` | The welcome tour's typed lines, start-aligned in ink, typing and still alike, their breaks balanced so a line splits near even and keeps its phrases whole (`LineBreak.Heading`; iOS `BalancedLines`, as SwiftUI's `Text` has no such setting) |
| Readout | Outfit | 45 | Bold | `readout` | `AppFont.readout` | The gauge's clock, tabular |
| Readout, compact | Outfit | 28 | Bold | `readoutCompact` | `AppFont.readoutCompact` | The gauge on a short viewport or a large font scale |
| Celebration figure | Outfit | 36 | Bold | `celebrationFigure` | `AppFont.celebrationFigure` | The check-out celebration's figure, tabular |
| Screen title | Outfit | 24 | Regular | `headlineSmall` | `AppFont.headlineSmall` | A full-screen page's heading: welcome tour, naming step, celebration, full-screen messages; a dialog's and a sheet's title; a digit in the sign-in code's boxes, tabular; the naming step's name field (`TitleNameField`, its placeholder "Name your habit" in `onBackgroundVariant` and its width the name limit's 16 lowercase letters at this size plus 16 each side, its problem line centred beneath it as the page is; the editor sheet's name is Spark's `TextField`, in Body large; at most one other way in on the naming step, sign-in on a fresh install with sync: a centred button pinned 24 above the full-screen action, as the gate's Not now, floating over the message's foot so the anchor measures the same area with or without it, and gone while the keyboard is up, at once as it starts to rise and fading back in over `crossfade` (its room kept, so the fields hold still); a `Button.Ghost` with its label underlined, so it reads as a link: a `hairline` in the label's colour 8 (`Spacing.S`) below each line's baseline, clear of descenders, where a text decoration's underline would touch them; iOS the same, the `link` style, under the last line) |
| Top-bar title | Outfit | 22 | Regular | `titleLarge` | `AppFont.titleLarge` | The top bar's title and the habit switcher; the title under Check-In's mark before a habit's first check-in; on iOS every inline navigation title |
| Month title | Outfit | 22 | Bold | `monthTitle` | `AppFont.monthTitle` | The month steppers' heading (History, Reports) |
| Card title | Outfit | 16 | SemiBold | `titleMedium` | `AppFont.titleMedium` | Any 16pt title: a card's or section's (in ink, over the card's muted body), a Privacy claim's (ink), an empty state's, the gate card's |
| Action label | Outfit | 16 | Bold | `actionLabel` | `AppFont.actionLabel` | The Check-In button's label |
| Body large | Manrope | 16 | Regular | Spark `body1` | `AppFont.bodyLarge` | Running text that leads a screen |
| Body | Manrope | 14 | Regular | Spark `body2` (unstyled default) | `AppFont.bodyMedium` | Rows, a dialog's choices, a snackbar's message, help, most text |
| Today's number | Manrope | 14 | Bold | `todayNumber` | `AppFont.bodyMediumBold` | The calendar's today |
| Caption | Manrope | 12 | Regular | Spark `caption` | `AppFont.bodySmall` | Secondary lines; every subtitle (a card's, History's day summary), in `onBackgroundVariant` and never emphasised; the session ledger, chart axes |
| Small | Manrope | 11 | Medium | Spark `small` | `AppFont.labelSmall` | The smallest labels |
| Label | Manrope | 14 | Medium | Spark `callout` | `AppFont.labelLarge` | Every button's label but the Check-In action's, full-screen actions included; on iOS the navigation bar's buttons too |
| Tab label (iOS) | Manrope | 10 | Medium | — | `AppChrome` | The system tab bar's labels, at the bar's own size; under Hindi 2 (`Spacing.xxs`) lower, so its vowel signs clear the icon. Android's are Spark's, on one line: at a large font scale a name wider than its quarter of the bar shrinks to fit, never below its default size |
| Segment label (iOS) | Manrope | 13 | Medium | — | `AppChrome` | The system segmented control's labels, at the control's own size. Android's are Spark's |

- **Emphasis in body and caption text is the Medium weight** (Spark's `.highlight`; iOS's `…Emphasis`), never SemiBold or Bold. The one Bold body text is the calendar's today number, since today and other days share ink and weight is half of what marks it.
- **Ticking and stacked figures are tabular**: `tabularFigures()` (Android), `.monospacedDigit()` (iOS). Outfit's `1` is half the width of its `0`.
- **Monospace is the one code face**, and code is the only thing it sets: the Licences screen's Maven coordinates (`FontFamily.Monospace`). A licence's full text is prose, reflowed into `caption` Manrope. Licence text is Latin in every language: the full text is set left to right, and the coordinates and copyright lines are isolated left to right inside the page's direction, so an Arabic page keeps their order (`androidx.*`, a closing full stop).
- **The widget and the Live Activity draw the system face** (Android `sans-serif-medium`, iOS's text styles), deliberately: neither extension bundles the app's fonts.

## Spacing

A 4-point scale. Three values sit off it, each with one job.

| Step | Android | iOS | Use |
|---|---|---|---|
| 2 | `Spacing.Xxs` | `Spacing.xxs` | The calendar (a cell's inset, the gap above today's marker) and the gap between a `RowGroup`'s tiles |
| 4 | `Spacing.Xs` | `Spacing.xs` | Tight gaps: a label under a figure, between dots |
| 8 | `Spacing.S` | `Spacing.s` | A screen's bottom inset; a caption's gap; an icon or dot beside its label; the line under sync's email field and code boxes, and the gap between those boxes |
| 12 | `Spacing.M` | `Spacing.m` | A card's content gap; the gauge-to-readout gap; an icon beside a title; a row's leading icon beside its label; a one-line tappable row's vertical padding when it leads with a 24 icon; a dialog choice's radio beside its label; a snackbar's vertical padding, and its gap above the bottom bar or a pinned action |
| 14 | `ROW_VERTICAL_PADDING` | — (rows come from `List`; tiles drawn outside one, the session ledger's and sync's introduction's, keep 12) | **A row's vertical padding only**, tappable or an `InfoRow`: one line of body text makes the row exactly 48. A one-line row leading with a 24 icon takes 12 instead (24 + 2 × 12 = 48), so one-line rows with and without an icon are the same height; a row with a value beneath its label is taller than the icon and keeps 14 |
| 16 | `Spacing.L` | `Spacing.l` | A card's padding; the gap between a screen's sections; a screen's top inset (the Check-In screen's date row included); a snackbar's horizontal padding; the gate card's distance above the navigation bar's inset, and the dismiss control's below the status bar's |
| 20 | `SCREEN_GUTTER` | `Spacing.gutter` | **The screen gutter only** (start and end of every scrolling screen, an iOS list's tiles included (`listGutter()`; a wide iPad keeps the system's own margins), the top bar's title, back arrow and switcher, a snackbar's sides, and the gate's card and dismiss control from the screen's sides) |
| 24 | `Spacing.Xl` | `Spacing.xl` | Full-screen messages and empty states; a donut beside its legend; the habit editor sheet's action row below its reminder rows; the Sync screen's **Devices**, and the account's deletion, below the part above each, set apart from the page's own actions |
| 32 | `Spacing.Xxl` | `Spacing.xxl` | A full-screen message's own padding; the celebration's padding; `PaidMoment`'s, round its card and inside it |
| 48 | `DISMISS_HINT_BOTTOM_GAP` | `Spacing.dismissHintBottom` | The check-out celebration's dismiss hint, above the navigation bar's inset |

- **Every gap, padding and inset is a step or a role token, read by name.** On iOS `Spacing` (with the shared sizes, `Size`) lives in `ios/Common/Spacing.swift`, for the app and its widgets, and `SpacingLiteralsTests` fails on a number inside `padding` or given to `spacing`, `lineWidth` or `cornerRadius` in either; a constant declared with a number is review's to hold. On Android `Spacing` lives in `ui/components/DesignTokens.kt`, and `SpacingLiteralsTest` fails on a spacing `dp` literal anywhere else under `ui/` (inside `padding`, `PaddingValues`, `spacedBy`, a `Spacer`'s size, or a `val` declared as one). A constant naming a role in a screen's own arithmetic is defined as a step (`= Spacing.L`). Strokes and corners are not spacing, and nor are sizes.
- **A card ending in a 48 text target trims the overhang** (`SectionCard`'s `endsWithTarget`): its bottom padding is 16 less the target's 14 inner padding, so the text ends 16 from the card's edge, as it starts.

- **A screen's content padding is one helper** (`screenContentPadding(innerPadding)` in `ui/components`; iOS `.screenPadding()`): 20 at the sides, the inset plus 16 at the top, the inset plus 8 at the bottom, sections 16 apart.
- **Off-scale values fold to the nearest step**: 3 → 4, 6 → 8 beside a dot or icon and 4 as a row's vertical padding, 10 → 12.

## Sizes

| Token | Value | Use |
|---|---|---|
| `minTouchTarget` | 48 | Every tappable thing's minimum, reached with `heightIn(min = …)` / `.frame(minHeight:)`, applied **outside** any visual inset |
| Check-In action | 64 | `ACTION_HEIGHT`, the one button labelled in Action label |
| Button, full-screen | 56 | Spark's `ButtonSize.Large` (`FullScreenAction`), the action pinned below a full-screen surface: the tour, the naming step, the gate's messages (`GateMessageScreen`), and sync's introduction and its email and code pages (the code page's only while it is needed) |
| Button, default | Spark's default size; iOS 48 (`minTouchTarget`), every `AppButtonStyle` but `fullScreen` | Every action in content, such as the gate's fallback |
| Icon | 24 | Spark's default (`IconSize.Medium`); every inline icon, icon buttons included (`AppIconButton`: the 24 glyph in the 48 target). iOS: a 24 slot growing with the text, the symbol in it `bodyMedium` at the large image scale (`InlineIcon`, `SettingsLabel`, the switcher's and the sessions pill's chevrons), so a symbol draws at its own width inside the slot; the device-unlock icon is fitted to the slot. Six draw outside it: the month stepper's arrows, buttons of their own, at a 24 point size; the outward arrow at a row's end, at the text's own scale beside the system's chevrons; a button's leading symbol, at its label's size; the Snooze length row's up-down chevron, at the small image scale; **Archived habits**' `archivebox` and the paid row's crown (`PaidMark`), at the large image scale with no slot |
| Row icon button | 32, its glyph 16 | Spark's small icon button (iOS `Size.iconCircle`), inside the 48 target |
| Action icon | 28 (`ACTION_ICON_SIZE`) | The Check-In button's open door: hinged left to check in, mirrored to check out, the same in both reading directions |
| Hero icon | 56 | `MessageIcon`, `EmptyState` and the welcome tour's icons, drawn bare (no disc); the face inside the typed page's brackets |
| Code box | at least 56 tall, an equal share of the width up to 48 | One of the six boxes of sync's sign-in code (`CODE_BOX_HEIGHT`, `CODE_BOX_MAX_WIDTH`; iOS `Size.codeBoxHeight`, `codeBoxMaxWidth`), growing with the text |
| Glimpse icon | 16 | The brand mark in the typed page's reminder card, a notification's small-icon size (`GLIMPSE_ICON_SIZE`; iOS `ReminderGlimpse.iconSize`) |
| Glimpse panel | 128 | The typed page's presence panel (`PANEL_HEIGHT`; iOS `PresenceGlimpse.panelHeight`), the reminder card's weight; its face glides 48 in (`FACE_GLIDE`; iOS `faceGlide`) |
| Dot | 8 | The pager and the chart legend |
| Dot, small | 5 | The ongoing pulse and the calendar's today marker |
| Glimpse dot | 20 | The welcome tour's week squashed into its middle cell, solid brass, before it grows into the reminder card (`GLIMPSE_DOT`; iOS `Size.glimpseDot`) |
| Gauge mark | 150–200, compact 110 | `SessionTimer` (`MARK_MIN`/`MARK_MAX`/`COMPACT_MARK`; iOS `CheckInColumn`): 26% of the screen's height, less where the rest of the Check-In screen leaves less, and compact on a screen under 560 or where less than 150 is left (shared `CheckInFit`) |
| Celebration mark | 72 | `CELEBRATION_MARK_SIZE` / `Size.celebrationMark`: the brand mark in `CheckOutCelebration`, the crown in `PaidMoment` |
| Gate mark | 88 | The presence check's settled mark |
| Session list, max | 200 | The Check-In screen's expanded list, its 8 gap below the pill included: four 40 tiles whole and about half of a fifth, so the cut reads as more to scroll. Where a short screen leaves it under 96 it is whole, and the part above the action scrolls |
| Calendar cell | 48 to 80 tall | An even share of the height the month heading and the day slot leave; its shape is drawn 2 in, so the whole cell takes the tap |
| Line chart, bar chart | 140, 120 tall | Reports' Daily Hours and Hours by Month |
| Donut | 112, growing with the font to 136 | Reports' splits |
| Live Activity mark | 18 on the Lock Screen, 24 expanded, 16 compact and minimal | iOS `SessionLiveActivity`, whose Check Out is 48 tall in both |
| Live Activity clock, max width | 110 expanded, 64 compact | iOS `SessionLiveActivity`: the system's timer text otherwise takes all the width the island offers |
| Duration column | 60, up to 120 | `SessionIntervalRow`, scaled with font scale |
| Width cap | 600 (`CONTENT_MAX_WIDTH`; iOS `readableWidth()`) | `ConstrainedContent`: large screens |
| Full-screen anchor | 0.22 of the viewport's height | `FullScreenMessage(anchorTop = true)` (iOS `Size.fullScreenAnchor`): the icon's top, for a run of pages that must not shift: the tour's pages, the naming step, and sync's introduction and its email and code pages. The paid email page and the code page have no icon, so their title stands there |
| Shrink floor | 0.6 of the type size | iOS `Size.shrinkFloor`: the least a one-line figure shrinks to where a large text size outgrows its place, the gauge's clock and a calendar day's number |

Every button but the Check-In action is labelled in Label (14 Medium), so the three heights are the only difference between them.

## Shapes

Spark's scale, on both apps:

| Spark | Radius | iOS | Use |
|---|---|---|---|
| `extraSmall` | 4 | `Corner.chartBar`, `Corner.tileInner` | A chart bar's top corners; a group's inner tile corners |
| `small` | 8 | `Corner.cell` | Calendar cells; the sign-in code's boxes |
| `medium` | 12 | — | Unused: a `RowGroup`'s tiles are `large` outside and `extraSmall` inside |
| `large` | 16 | `Corner.surface` | Cards, the switcher sheet's card, the gate card, dialogs, the snackbar; a group's outer tile corners (iOS `Corner.tile`, `surface` outside and `tileInner` inside, where a group is drawn outside a `List`) |
| `extraLarge` | 28 | — | The Check-In screen's sessions pill |
| `full` | round | `Capsule`/`Circle` | Dots, swatches, pills, the dismiss control |

The brand mark's corners are geometry (`BrandGridMotion.CORNER_FRAC`), not a shape token.

## Strokes

| Token | Width | Use |
|---|---|---|
| `hairline` | 1 | A text field's border at rest, chart grid lines and baselines (the bar and line charts' foot, at `divider`), the naming step's link underline, sync's email field and code boxes at rest, the switcher sheet's card, a paid row's outline; iOS `Size.hairline` |
| `emphasis` | 2 (`EMPHASIS`; iOS `Size.emphasis`) | A focused field (sync's email field too, and the code's next box to fill, in `onSurface`; the email field in `error` while a problem shows, and all six boxes while the code is wrong or expired), the calendar's selected-day ring, the line chart's line; the welcome tour's progress bar (`TOUR_BAR_HEIGHT`; iOS `TourProgressBar.height`), square-ended, a segment a page with `Spacing.Xs` (4) between, `main` filling over `outline` at `divider` (over the clip, the dark scheme's `main` over its `outline`, crossing as the page slides), the full content width below the status bar, filling from the reading side |
| `bracket` | 4 | The viewfinder's brackets, over a 1.5 halo each side, their centre line 3.5 inside the frame so the halo never clips. Around a face they stand 0.18 of its size outside it; idle, they frame 0.72 of the width, 1.3 times as tall up to 0.6 of the height, centred 0.42 down. Each corner's radius is 0.12 of the frame's shorter side and its run 0.24 |
| `donut` | 12 | The donut chart's ring |
| `dash` | 4 on, 4 off | Dashed chart lines, in dp/pt on both apps (iOS `ChartStroke.dash`) |

## Motion

| Token | Value | Easing | Use |
|---|---|---|---|
| `quick` | 200ms | Linear | The navigation fade; a habit name's problem fading in and out with the colours it brings (the rule, the count); the code page's **Try again** |
| `follow` | 200ms | FastOutSlowIn | The viewfinder following a face |
| Tour slide | the platform's default spring | spring | The typed page sliding in from the reading end as the clip ends; a tap cuts to it |
| `expand` | 200ms | FastOutSlowIn | A list or section opening and closing: the Check-In screen's sessions; the snackbar sliding up and back down |
| `crossfade` | 400ms | FastOutSlowIn | The cycling habit example's and the paid email page's symbols' crossfades, each example shown for 1,800 (`EXAMPLE_DWELL_MS`; iOS `HabitExample.dwell`); the widget's cycling names, as two halves: the old name out over the first 200 (`widget_name_out`), the new one in over the second (`widget_name_in`), so two names never overlap; each name stays 3,500 |
| Gate | `BRASS_MS` 100, `LOCK_MS` 250, `HOLD_MS` 300, `MIN_LOOKING_MS` 600 | FastOutSlowIn | Shared `PresenceCheckRules`; both apps read them |
| Mark settle | `CELL_MS` 260 a cell, about 680 in all | Linear, `EaseOutBack` on the last cell | `BrandGridMotion`, each cell fading and growing in `EaseOutCubic`; Check-In's mark before a habit's first check-in; also the splash's settle (`FADE_MS` 220, the mark fading out as it shrinks to 0.92) |
| Paid moment | about 3,000 in all, a tap ending it | FastOutSlowIn for the rises, `EaseOutBack` for the crown | Shared `PaidMomentMotion`, both apps read it: once, as a payment made on the Sync introduction comes through, the card rises 32 into place while fading in over `crossfade`, the crown settles as the mark's last cell does (`CELL_MS`, growing from 0.6), the words rise in, all holds for `typeHold`, then rises 32 while fading out. With animations off it stands still for that long. The paid email page then arrives a part at a time, title, symbols, field and action, each rising 32 over `crossfade`, `STAGGER_MS` (70) after the one above |
| `shake` | 400ms, three swings | Linear, dying away | Shared `CodeShakeMotion`, both apps read it: the sign-in code's boxes moving up to 8 to each side, once each time the code is wrong. Still with animations off |
| Breath | 1,400ms, reversing | FastOutSlowIn | The idle viewfinder |
| Wave | 3,000ms a pass | Linear | The running gauge (`WAVE_MS`) |
| Glint | 6,000ms a lap | Linear | A paid row's or card's outline (shared `PaidEdgeMotion`, both apps read it): a stretch 0.3 of the way round, fading to nothing at both ends |
| Pulse | 600ms cycle, 200ms stagger | FastOutSlowIn | The ongoing row |
| Colour swap | the platform's default spring | spring | The Check-In button between start and stop |
| Typing | `typeLetter` 30ms a letter, `typeHold` 1,500ms, `typeTap` 600ms, `typeRise` 400ms, `typeGap` 400ms | Linear for the letters and the bar; FastOutSlowIn for the rise | The welcome tour's typed page (shared `TypingTimeline`, both apps read it): each line types a grapheme at a time, holds full for `typeHold` (line 1 for `CROSSFADE_MS` alone, its week folding into the dot after, line 2 for `typeGap` alone, its Check In tap following), then rises `Spacing.Xxl` (32) while fading out, the page stays empty for `typeGap`, and the next types in its place; the last rises too, the bar and Skip fading out with it, then the tour ends and the naming step enters, rising 32 into place while it fades in over `CROSSFADE_MS` (FastOutSlowIn), the lines' motion carried on across the two screens with nothing animated between them. The bar's second segment fills linearly over the whole page; its first fills over the clip's own length (the tour's first page, played once, edge to edge, cropped to fill, under the **clip scrim**: night paper at `overlayDim` from the top edge to the bottom of the Skip row, then fading to nothing over `Spacing.Xxl`, with the status bar hidden, as a full-screen video hides it; Skip in the dark scheme's `main` there). Above the lines one stage (shared `GlimpseStage`, both apps read it) tells one story, each part playing before its line types (the line's lead) and moving gently while it does (the week's cells lifting `Spacing.Xxs` in a wave a stagger apart, the card floating as much, the mark breathing to `BREATH_SCALE`, all on the `BREATH_MS` cycle, eased in and out over `QUICK_MS`). The stage holds all three at once, absent ones clear, so it is as tall as the tallest and the lines never move; each stands on the stage's floor, so every line sits the same gap below its glimpse. The week's seven tiles lay out from the start edge, each fading up over `QUICK_MS` 70 apart; then each day fills in `recordedDay` brass from the bottom, 150 after the one before, at its own pace (700 to 1,200), easing out to as much as 0.20 past the top and settling back, every one ending full. `CROSSFADE_MS` after line 1's last letter, the line still standing, the cells slide into the middle cell over `typeRise` (the 4th, whatever its day), the labels fading over its first half, and over `typeGap` the merged cell rounds into the **glimpse dot** (20, solid brass); only then does line 1 rise. As it rises the dot grows, from where it rests, into one reminder card in the notification's shape (`backgroundVariant`, `large` corners, 12 padding; the mark at 16 and the app name in Caption, the title in Body large Medium, the body in Body, the actions in Callout `supportVariant` (iOS `Palette.supportVariant`), since brass-fill on paper-200 is 4.33:1) over `CROSSFADE_MS`, its brass giving way to the card's paper and its corners to the card's, its four rows fading up over `QUICK_MS` each, 70 apart (the mark's settle stagger). `typeGap` after line 2's last letter, Check In is tapped over `typeTap` 600ms: a solid capsule of the label's `supportVariant` presses in behind it over `QUICK_MS`, the label turning paper and scaling to 0.96, holds as long and lets go as long; the card then slides up 32 and fades with the rising line. The presence check starts the moment it has gone, as the gate plays it, in a 128-tall panel of the reminder card's surface fading in over `QUICK_MS`: the brackets breathe in the middle, a face glides 48 in from the start edge over `CROSSFADE_MS` and the brackets close onto it over `LOCK_MS` and keep breathing round it for `MIN_LOOKING_MS` (600, the gate's shortest look), scanning, then they turn brass over `BRASS_MS`, widen to 1.12 and fade over `LOCK_MS` as the face goes, and the brand mark (Hero icon, 56) settles in brass where it was, before line 3 types; on the last line the stage rises with it. The playing tour is tapped, never swiped (shared `TourTaps`): a press lifted inside `TourTaps.HOLD_MS` 400 steps back from the reading-start third of the screen below the bar and Skip (`BACK_ZONE`, mirrored under RTL) and forward from the rest, each step a cut (a step back starts the clip and its bar over; only the clip's own end slides); any press holds the page from the moment it lands, the clip paused and the typed page's clock stopped, and one held past 400 only resumes when it lifts. The bar and Skip keep their own taps; the still tour has neither tap nor hold. Still, each element shows its final frame. iOS draws every step from the same clock (`MotionCurve`, the FastOutSlowIn curve read part way) |
| `snackbarHold` | 4,000ms; 10,000ms with an action (the update's Restart) | none | How long a snackbar stays: `SNACKBAR_SHORT_MS` / `SNACKBAR_LONG_MS` (`DesignTokens.kt`), lengthened on Android by the system's accessibility timeout; iOS `Toast.hold` |

- **FastOutSlowIn is `cubic-bezier(0.4, 0, 0.2, 1)`**: Compose's `FastOutSlowInEasing`, SwiftUI's `.timingCurve(0.4, 0, 0.2, 1, duration:)`. Linear is for loops and settles; FastOutSlowIn for a change of state.
- **Every animation honours the setting**: `animationsEnabled()` on Android (including finite ones: the navigation fade, the Check-In colour swap, `AnimatedVisibility`), Reduce Motion on iOS (including `withAnimation` and `phaseAnimator`, which stops rather than cycling unseen). With it off, each stage is drawn at rest. A slide becomes a fade under Reduce Motion (a fade is not motion); with Android's animations off the same fade has no duration, so it is drawn at rest.

## Components

Spark's components on Android, the system's on iOS, both drawn in these tokens. The rules that guard them (banned Spark packages, one `SparkTheme`, `SparkColorScope`, mirroring, the M3 time picker exception) are in the Spark section of `docs/conventions.md`. In short: buttons are Spark's rebranded `Button.*` (`Primary` once per screen, `Secondary`, `Tertiary`, `Ghost`, and a `Ghost` with its label underlined for the naming step's other way in); cards are `Card.Flat`; dividers are `SectionDivider`; icon buttons go through `AppIconButton`, or `RowIconButton` for a second target on a habit sheet's row; icons are `LeboncoinIcons` (directional ones from `AppIcons`), and where Spark has no glyph the Material vector in its **Outlined** style, the line weight nearest Spark's own.

Shared surfaces (Android; iOS's form follows each row where it differs):

| Component | Built from | Tokens |
|---|---|---|
| Card (`SectionCard`, `ChartCard`) | Spark's `Card.Flat` on `backgroundVariant` | `large` corners (16), 16 padding (the bottom trimmed by `endsWithTarget`, under Spacing); the title in `titleMedium` and **ink** (`onSurface`), an optional subtitle in `caption` and `onBackgroundVariant`, 12 below the heading (16 in a chart card); the body inherits the card's muted `onBackgroundVariant`. A figure is ink and its label muted: a stat's value and a legend's count are ink, and a legend's counts end at one edge in tabular figures, one column |
| Dialog (`ChoiceDialog`, `ReminderTimePicker`) | Spark's `AlertDialog` | On `surface`, `large` corners (16), the title in `headlineSmall` **start-aligned** (Material's dialog idiom; a sheet's title is centred), text in ink with a caption muted; each choice a 48 row, Spark's radio 12 before its label in `body2` |
| Snackbar (`AppSnackbar`) | Spark's `Surface` in the scaffold's `BottomSnackbarHost` | An overlay over the content, never moving it, 12 above its floor: the bottom bar's top, or the top of the action a screen pins at its foot, which it never covers (`Modifier.snackbarFloor()`, iOS `.toastFloor()`: Check-In's action, and **Restore habit** with no active habit). At the foot because the top of a screen names what is shown (the date, the month, the first rows), while a foot loses a line for a few seconds at most. The page's inverse, solid: `surfaceInverse` with `onSurfaceInverse` text, `large` corners, no border, icon or elevation; only as wide as its message, centred, up to 20 from the screen's sides, where the message wraps (iOS then narrows the card to its longest line; Compose keeps the full width); the message in `body2`, centred, 16 in from the sides and 12 from top and bottom, 48 at least; an action is a `Button.Ghost` in the inverse colours at the end. Slides up from its floor, clipped there, and back down over `expand` (a fade with animations off or under Reduce Motion), holds for `snackbarHold` (waiting while a finger drags it, then holding afresh), and a swipe down past half its height dismisses it; announced (a TalkBack live region with a dismiss action; a VoiceOver announcement). iOS: `Toast` through `.toast(_:)`, on every screen. It says only what the screen does not: a refusal and its reason, a failure, something changed out of sight. An export that opens the share sheet posts none. A read that failed is no notice but a line on the page, `caption` in `error` (iOS `ReadFailed`, on Check-In, History and Reports) |
| Month stepper (`MonthStepper`) | Two `AppIconButton` arrows around a `monthTitle` label, 48 tall | The label centred, up to two lines; a disabled arrow keeps its slot. Under Reports' all time the arrows are hidden (drawn at 0, inert and hidden from a screen reader) in the same 48 row, and the label is the span, "Since" the record's first day in `dateWithYear` ("All time" while the record holds none) |
| History's day slot | Below the calendar | Nothing selected: an `EmptyState`. A selected day, with or without sessions: its date in `titleMedium`, start-aligned, over its summary in `caption` and `onBackgroundVariant` and the session ledger, or over one `body2` line in `onBackgroundVariant` saying it holds none |
| Charts (`LineChart`, `BarChart`) | Hand-drawn `Canvas` | Both stand on a `hairline` baseline in `outline` at `divider`. Bars round their top corners only (`extraSmall`), feet square on the baseline. Up to six months, each bar states its month in `caption`, muted, and 4 below it its total in `caption` highlight, ink and tabular. The daily chart labels its axis with the first and last day, or one centred day when it plots one, drawn as one dot 6 across; its subtitle names the dashed average line only when there is one (an average of zero draws none) |
| Icon button (`AppIconButton`) | A clickable 48 box with an unbounded ripple | The 24 icon in `onSurface` (at `disabled` when off) centred in the 48 target; every icon button: the back arrow, the month steppers' arrows, the gate's dismiss. |
| Row icon button (`RowIconButton`) | Spark's `IconButtonTinted`, neutral intent, small size | A second target on a habit sheet's row, the three dots and restore: the 16 glyph in ink on a 32 circle of `neutralContainer`, in the 48 target, so it reads apart from the row's own tap. iOS: `CircleIconButton`, the symbol in `bodyMedium` on `paper300` |
| Top bar | Spark's `CenterAlignedTopAppBar` on a tab, `TopAppBar` on a detail screen | A tab's bar holds one centred subject and nothing else, since the bottom bar names the tab: on Check-In, History and Reports the habit switcher (the habit's name in `titleLarge`, then the `ChevronHorizontalDown` 8 after it, a lock in its place while a session runs; the name ellipsizes before the chevron, within the 20 gutter), on Settings its title. No rule is drawn under it, nor over the bottom bar, on either platform. A detail screen's bar is start-aligned, the back arrow's glyph 20 from the edge, the gutter of the content below, and its title after it (`DetailTopBar`, which first run's sign-in draws too) |
| Action row (`ActionRow`) | A clickable row, usually a `RowGroup` tile | The label in `body2`, an optional value beneath in `caption` and `onBackgroundVariant`; vertical padding 14, or 12 for a one-line row leading with a 24 icon. Disabled, the label and icons draw at `disabled` and the value stays at full muted strength, since it is read. A locked row (Settings' Manage habits while a session runs) shows a trailing `LockOutline` and no reason on screen; TalkBack reads the reason as its state (iOS: VoiceOver's value). A paid row (Settings' Sync across devices until sync is set up on this device, and again if it is signed out) ends in a crown, 24 in `dayColor()`, in the chevron's place, and is outlined just inside its tile (`paidEdge`; iOS `PaidEdge`): a `hairline` in `dayColor()` at `paidEdge`, with the glint running round it; a screen reader hears "Paid feature". iOS: the outline's corners are the ones the system clips a list row to, 26 from iOS 26 and 10 before (`PaidEdge.corner`), fixed numbers because no SwiftUI shape follows a row's corners; `PaidEdgeTests` holds the 26 to the system's own, and nothing checks the 10; `PaidMark`, 4 under the label at the accessibility text sizes, where the label needs the row's width |
| Sessions pill and ledger (Check-In) | A `Surface` pill on `backgroundVariant`, `extraLarge`, 48 minimum; opened, an untitled `RowGroup` | The pill's label in `body2`, its chevron 8 after it. 8 below the pill, a tile per session: the `SessionIntervalRow` 16 in from the tile's sides (`LocalRowInset`) with 8 above and below it, beyond the row's own 4, so one caption line makes a 40 tile; the group scrolls inside the 200 cap |
| Check-In before a habit's first check-in | The gauge's shape, in its place | The mark at the gauge's size (Gauge mark) in full `main`, playing Mark settle as it appears and then still; 12 below it **Ready when you are** in `titleLarge`, alone. No timer. iOS: the same, in `ink` |
| Check-In with no active habit | An `EmptyState` over two actions, in the Check-In screen's own insets | The brand mark in `main`, **No active habit** and its line, centred in the space above; **Restore habit** a `Button.Ghost`, 24 above **New habit**, a `Button.Primary` in the Check In button's place, 64 tall with its label in `actionLabel`, in `main` since brass is the check-in's own. The top bar's title is **Check In**, with no switcher. iOS: the same, in `ink` |
| Check-out celebration (`CheckOutCelebration`) | The full-screen message's rhythm on `background` | The 72 mark; 24 to the heading, the habit's name (`body2` highlight, muted) 8 above the title (`headlineSmall`); 16 to the figure (`celebrationFigure`, `main`), its day line (`body2`, muted) 4 below as its label; 32 padding; the dismiss hint (`caption` highlight, muted) 48 above the navigation bar's inset |
| Gate message (`GateMessageScreen`) | `FullScreenMessage` over a pinned action, inside the safe-drawing insets | The message scrolls above; **Not now** a `Button.Ghost`, centred, 24 above a `FullScreenAction` (Primary, 56, full width), as the naming step stands its other way in over its action. iOS: none, since a camera the gate cannot use falls straight back to device unlock in the gate card |
| Record that won't open (iOS `RecordFailedView`) | The full-screen message's rhythm, shown in the app's place | The sentence in `headlineSmall`, **Send feedback** (`Secondary`) 24 below it, both centred; **Try again** pinned as a full-screen action. No icon. Android has none |
| Widget page action | The widget page's Add widget | Two small buttons 24 below the body (`MESSAGE_BODY_TO_ACTION_GAP`), nothing pinned below: **Add widget**, the page's one `Button.Primary` at Spark's default size, asking the launcher to pin the widget, and **Not now**, a `Button.Ghost`, 8 (`Spacing.S`) under it; where the launcher cannot pin, the manual line stands in Add widget's place, over **Done**. iOS: a primary 48 button 24 below the body, **Not now** a ghost 8 under it, opening a content-height sheet titled **Add Widget**, Done trailing, the steps in `bodyMedium`; VoiceOver's focus returns to the button when it closes |
| Gate card and dismiss (`PresenceCheckContent`) | `overlayPanel` panels in the dark scheme | The card `large`, 20 from the screen's sides, at most the width cap (600) and centred, and 16 above the navigation bar's inset, 16 padding, its lines centred and 12 apart; the dismiss disc `full`, 20 from the start and 16 below the status bar; the status scrim (under *Camera overlay*) behind the status bar |
| Hero icon | `MessageIcon`, `EmptyState` | 56, bare. Ink (`main`) for the brand mark and above every `FullScreenMessage`; `onBackgroundVariant` in an inline `EmptyState`, which spaces icon, title and message 12 and 4 (a `FullScreenMessage`, which owns the screen, spaces them 24 and 16) |

Habit switching and management (Android; iOS's form follows each row):

| Component | Built from | Tokens |
|---|---|---|
| Grouped rows (`RowGroup`) | Every list of rows but the habit sheets': the widget's habit picker, the editor's settings and Settings | Each row its own tile on `backgroundVariant`, tiles 2 apart, the group's outer corners `large` (16) and inner ones `extraSmall` (4); a row's content 16 in from the tile's edges (`LocalRowInset`, inside its click area); an optional label above the group in `body2` and `onBackgroundVariant`, 16 in and 8 above the tiles (iOS `SectionHeader`, `bodyMedium` in `inkMuted`). A row may lead with a 24 icon in `onSurface`, 12 before its label (Settings' rows, the editor's settings); a habit's row never does. iOS: the inset-grouped list with `listRowSpacing(Spacing.xxs)` (`screenBackground()`), each row its own rounded cell |
| Switcher sheet (`HabitSwitcherSheet`) | Spark's modal `BottomSheet` with its defaults: its shape, `surface` container, drag handle and backdrop | Inside the 20 gutter, one outlined card: no fill, a `hairline` border in `outline`, `large` corners (16), its rows undivided. Each active habit is a `HabitNameRow` (name in `body2`), its name 16 in; at its end a 24 slot every row reserves for the tick, then, 4 after it, a `RowIconButton`, `ThreeDotsVertical`, ending 8 from the edge, which opens that habit's editor; each row is 56. The selected habit's whole row is filled with `backgroundVariant`, the raised-surface step, as well as ticked (`CircleCheckFill` in `main`); not Spark's selection fill `supportContainer`, which in light is the circle's own colour and would hide it; last, **New habit**, the `Plus` 12 before its label, opening the editor empty over the tab (the habit it adds is then shown). 8 below the card, only while any habit is archived, **Archived habits (n)**: a `Button.Ghost` as wide as its content, centred, `BoxOutline` 8 before the label in `body2`, both in `onBackgroundVariant`, opening the archived habits sheet. No title is drawn; a screen reader hears the sheet as Habits. 8 at the bottom. iOS: the system sheet, opening at its content's height (`fitsSheetToContent`; `.medium` before iOS 18) and draggable to `.large`, with its drag indicator, on paper; the same card, a hairline at `divider` between its rows, an ink `checkmark.circle.fill` and `plus` at the large image scale in the 24 slots, 24 below the sheet's top edge; the row's button `ellipsis` (`CircleIconButton`) and the link's icon `archivebox` |
| Archived habits sheet (`ArchivedHabitsSheet`; opened from the switcher sheet, or, when no habit is active, from Check-In) | The switcher sheet's drawer and card (`HabitDrawer`, `HabitDrawerCard`) | Each archived habit's name in `body2`, spaced and 56 tall as the switcher's rows, with a restore button at its end: a `RowIconButton`, `UndoArrow` mirrored under right-to-left; the name takes no tap. 8 below the card the note in `caption` and `onBackgroundVariant`, 16 in. A restore closes the sheet, then a snackbar says what came of it. A screen reader hears the sheet as Archived habits. iOS: the same, the button `arrow.uturn.backward` (`CircleIconButton`) |
| Editor sheet (`HabitEditorSheet`) | Spark's modal `BottomSheet` with its defaults, as the switcher sheet; opened over a tab by the switcher sheet: a habit's three dots (that habit) or New habit (empty) | Inside the 20 gutter: a `SheetHeader` titled **Edit Habit** or **New Habit**; 8 below it the name in Spark's `TextField`, labelled **Name**, with its character count (of 16) and the cycling habit example as its placeholder, a refused name as its error message; 16 below it an untitled `RowGroup` of two one-line setting rows — **Reminder** (Material's Outlined `Alarm`, Spark having no alarm clock; the naming step's time button carries it too) and **Snooze length** (`ClockArrow`), each a `SettingRow`; a taken time in `caption` and `error` below the group on paper (where it keeps 4.5:1), 16 in and 8 below the tiles, announced as the Reminder row's error; where no time is taken but saving would leave the habit silent until tomorrow, "Rings tomorrow onwards" in the same place, in `caption` and `onBackgroundVariant` (the naming step draws either line centred, 4 under its time button), read out by the screen reader as it appears, on both apps. 24 below the card, one row at Spark's default button size: **Archive** a `Button.Tertiary` with `BoxOutline` (outlined in ink, never the error colour: archiving destroys nothing) at the start and **Save** a `Button.Primary` with `Check` at the end, `SpaceBetween`; a new habit has Save alone, at the end. Archive is never disabled: when it cannot happen, a tap archives nothing and shows the reason in `caption` and `onBackgroundVariant`, 8 above the row. 8 at the bottom. iOS: the editor stays a sheet with Cancel in the toolbar, and the same bottom row is pinned under the form on paper, 20 at the sides and 8 above and below: Archive in the tertiary style with `archivebox`, Save in the primary style with `checkmark`, both at the in-place 48 (Label); the sheet opens at full height (*Platform differences*); the name sits under a **Name** section header with the cycling habit example as its placeholder and, in the footer on paper in `bodySmall`, its problem at the start and its count (of 16) at the end, then a write that failed; Reminders, Around and Snooze length lead with `bell`, `alarm` and `clock.arrow.circlepath`; a taken time is their footer's only line, or, with the reminders on, "Rings tomorrow onwards" in `bodySmall`/`inkMuted`, and Save stays live under it, saving nothing. A refused Archive tap shows the reason 8 above the row in `bodySmall`/`inkMuted` and announces it |
| Habit picker (`HabitPickerScreen`) | The widget's "Check in to…" page: the title in `headlineSmall` on the 20 gutter, 16 below it an untitled `RowGroup` of `HabitNameRow`s (the title names them), `screenContentPadding` | Names only, each row 48; **Not now** a `Button.Ghost`, centred, 16 above the bottom inset. iOS: the habit picker sheet |

Settings and About (Android; iOS's form follows each row):

| Component | Built from | Tokens |
|---|---|---|
| Settings screen (`SettingsScreen`) | Three `RowGroup`s, 16 apart, the same on both platforms: untitled, what applies to the whole app (**Sync across devices**, then **App language** where the platform offers one); **Habits** (**Manage habits**, which opens the switcher sheet over Settings and so has no chevron; iOS adds **Manage notifications**); **About** (`AboutSection`: **Privacy policy**, **Send feedback**, **Rate on Google Play** or **Rate on the App Store**, **Licences**) | A header names a group's kind, never its size, so Habits keeps its header with one row; a lone link joins a group rather than heading its own. Below About, 16 under the tiles, the identity footer centred in `onBackgroundVariant`: the app's name in `body2` highlight, then the developer and the version in `caption`. iOS: inset-grouped `Section`s with `SectionHeader`s, the footer in About's section footer, `bodyMediumEmphasis` then `bodySmall` |
| Sync screen (`SyncScreen`) | On the email step, the introduction (`SyncIntro`): one `FullScreenMessage` with `anchorTop` and no paragraph, in its place, 24 under the title and as wide as the button, a `RowGroup` of three `InfoRow`s, each a 24 icon, what sync gives in `body2` and its detail in `caption`; **Pay** and the store's price (`FullScreenAction`) below, and 24 above it **Already paid? Sign in**, an underlined `Ghost` floating over the message's foot on the page's paper as the naming step's does, with the store's problem in `error` or a pending payment in `body2` and ink-muted 12 above it (while one is pending there is no Pay); then the email page, a `FullScreenMessage` with `anchorTop` over a centred underlined field and the problem in `error`, its line held while there is none so what is under it stays put, `FullScreenAction` below; for a purchase with no account yet, the email page is its title, its field and one line: no mark above the title and no paragraph, but 24 under the title `PaidSymbols` at the hero icon's 56 (the devices and the sync arrows, in ink, cycling as the habit example does and never turning), the field 16 below, its placeholder **Your email**, and 8 under it what the email is for in `body2` and ink-muted, until a problem takes that line; then the code page, the same for everyone: no mark, the title, the line naming the address, **Use another email** (`Ghost`) under it, 8 below that six boxes 8 apart, left to right in every language, the next one to fill in ink, and 8 under them the same held line, then **Send a new code** (`Ghost`). The sixth digit signs in by itself, the digits muted and "Signing in…" on the line; a wrong code keeps its digits, outlined in `error`, and shakes; an expired one is cleared; an edit clears the problem. **Try again** is at the foot only while six digits stand unsent for a reason sending them again can mend (no connection, never a wrong or expired code or an app too old), and its place is held so the title never moves; right after paying, `PaidMoment` comes first: centred on the paper, a card on `backgroundVariant` with `large` corners and the paid outline, the 72 crown in `dayColor()` and, 24 below, two lines in `headlineSmall` (on Android, where the page is wider than tall, the crown stands 24 beside them and the card 16 from its top and foot); the purchase and merge steps a column on the paper, the title in `headlineSmall`, the text in `body1` and ink, the purchase step's ending in the email signed in with, **Restore purchase** `Secondary` (alone, with no Buy, for a purchase the store already holds), with **Cancel** (`Tertiary`) under them and the account's deletion last, 24 (`Spacing.Xl`) below them, as on the finished page; once on, `RowGroup`s for the status and the devices, everything else on the paper between them | A busy action keeps its place, disabled, its label saying what it does ("Signing in…", "Buying…", "Deleting…"): no progress mark. Cancel alone stays live, since it stops a call under way. The finished page: for an account paid for twice, what becomes of the second payment over **Dismiss** (`Tertiary`; iOS adds **Request a refund**, `Secondary`, above it); last synced and owed changes in a `RowGroup`, the problem under it in `body2` `error` with its own button (**Update the app**, **Send feedback**), **Sync now** (`Secondary`), then, 24 below, **Devices**: a `RowGroup` of `InfoRow`s, the device's model over "This device" or when it was last active, led by its platform's phone icon, outlined, and on every other device **Remove** (`Ghost`) centred at the row's end, ending 8 from the edge, the name wrapping before it and only the row being removed saying "Removing…"; last, 24 below, what deleting the account does over **Delete sync account** (`Tertiary`), an unlock that failed said under it in `body2` and `error`, or the deletion's day over **Keep my account** (`Secondary`). iOS: the finished page is a list, its paper parts in section headers and footers, which the rows' corners never clip; the problem is `SyncProblemView`, on first run's download page too |
| Value row (`SettingRow`) | A clickable one-line row, a `RowGroup` tile | A setting with a value: its 24 icon in `onSurface`, 12 before its label in `body2` at the start, the current value in `body2` and `onBackgroundVariant` at the end, 12 above and below, 48 minimum, growing with the font scale; the label keeps its line and the value wraps, end-aligned. A tap opens its picker in place, so no trailing icon. The editor sheet's Reminder and Snooze length, Settings' App language. iOS: a `Picker` or `DatePicker` row, value trailing |
| Licence link | A clickable row in a licence card, the card's links in a `FlowRow` 16 apart | The licence's name in `body2` emphasis and `main`, no underline, then `AppIcons.OpenElsewhere` 24 in `onBackgroundVariant` 8 after it, the mark every row leaving the app carries; 48 minimum, so the card takes `endsWithTarget`. iOS: a `NavigationLink` to the text |

## Platform differences

Deliberate, and the only ones:

| What | Android | iOS | Why |
|---|---|---|---|
| Selection | brass (Spark's `support`); the lit tab an ink icon and label over a `supportContainer` pill | ink | iOS's segmented control and tab bar tint one colour; ink keeps brass for marks (`ios/README.md`) |
| Bars, tabs, sheets | Spark | the system's, in this palette and these faces | iOS behaviour, Android look |
| Row chevron | `AppIcons.ChevronEnd`, 24, `onBackgroundVariant` | the system's disclosure indicator | A `NavigationLink` draws its own |
| Gate dismiss | a cross, top-start | "Not now", top-trailing | Each platform's idiom; same overlay, colours and sizes |
| Pressed feedback | Spark's ripple | `Opacity.pressed` (`AppButtonStyle`, `PressedStyle`), a list row the system's | Each platform's own |
| A paid row's and card's crown | Spark's `PremiumFill` | SF `crown.fill` | Each platform's own glyph |
| `PaidMoment` where the page is wider than tall | the crown beside the words | never wider: the iPhone app is portrait only, and an iPad has the height | A phone turned sideways has no height for the crown above the words |
| Device-unlock icon | Material's fingerprint | `faceid`, `touchid` or `lock`, by the device's biometry | Each names the unlock the device actually offers |
| Widget metrics | 24dp mark, 15sp label, 3×1 strip | 32pt mark, `.headline`, small and medium families | Different widget families and system type scales |
| Reminders switch | none (the habit's channel) | brass `Toggle` in the editor | iOS rule 1 gives iOS the switch; ink is cream in dark mode and would swallow the white knob |
| Leaving the app | `AppIcons.OpenElsewhere` after the label | SF `arrow.up.forward` in ink-muted at the row's end (`ExternalRow`'s `marked`), none on a row to the app's own page in iOS Settings; an "Opens outside the app" hint to VoiceOver on both | Each platform's own glyph; a chevron would promise a screen inside the app |
| Tab titles | no tab title: the switcher is the bar's centred title on Check-In, History and Reports, a down chevron after the name; Settings, which has no switcher, shows its title, centred | the same, with `chevron.down` | The system navigation bar holds one centred title |
| Switcher sheet | no title, rows undivided, the three dots vertical | no title, a hairline between rows, the three dots horizontal | Each platform's own sheet and overflow idiom |
| Add widget | pins the widget (`HomeWidgets.requestPin`) | shows the steps in a sheet | iOS gives an app no way to add a widget |
| Widget page | a full-screen surface | a sheet, its content centred the same | An iOS page shown once over the app is a sheet, swiped away as Not now |
| Reminder time picker | Material's clock dial in a dialog | the system wheel in a sheet titled **Reminder Time**, Cancel and Set in its bar | Each platform's own time picker |
| Reports scope selector | Spark's `SegmentedControl`, taller, with a brass border | the system segmented control at its own height (about 32), no outline | Native and deliberate; left as the system draws it |
| Check-In action icon | Material Symbols `door_open` (Outlined) and its mirror (`DoorIcons`) | SF `door.left.hand.open` / `door.right.hand.open` | Spark has no door; each platform's own glyph |
| Locked row | `LockOutline`, 24, `onBackgroundVariant` at `disabled` | SF `lock` at the disclosure indicator's size, ink-muted at `disabled` | Each stands where that platform's trailing mark does |
| Back from the tour's typed page | system Back plays the clip again | none | iOS has no system Back, and the tour is never swiped |
| The face in the typed page's presence glimpse | Material's Outlined Face | SF `face.smiling` | Each platform's own glyph |
| Habit editor sheet's height | wraps its content (Spark's `BottomSheet`) | opens at full height (`.large`) | A system sheet fitted to its content re-snaps once measured and resizes again as the keyboard rises under it; iOS's own editors open full height |
| A notice for a reminder's or widget's tap | the system toast (`MainActivity`) | the toast | Android's tap can land on the tour or the naming step, which have no snackbar host; iOS says it on Check-In |
| Session clock outside the app | the chronometer in the timer notification | the system timer text ("0:35") in the Live Activity | The only text either system keeps ticking without the app |

## Contrast, every pair that carries text or must be seen

| Pair | Light | Dark | Needs |
|---|---|---|---|
| ink on paper / paper-200 / paper-300 | 11.48 / 10.47 / 9.34 | 13.95 / 12.37 / 10.96 | 4.5 |
| ink-muted on paper / paper-200 / paper-300 | 6.23 / 5.68 / 5.06 | 8.08 / 7.17 / 6.35 | 4.5 |
| paper on ink (`main`, Check Out) | 11.48 | 13.95 | 4.5 |
| paper on brass-fill (`support`, Check In) | 4.75 | 7.61 | 4.5 |
| paper on vermilion (`accent`, `error`) | 4.95 | 4.86 | 4.5 |
| paper on ink-muted (`mainVariant`, `neutral`) | 6.23 | 8.08 | 4.5 |
| paper on `supportVariant` / `accentVariant` | 6.02 / 6.47 | 9.60 / 6.22 | 4.5 |
| ink on `supportContainer` / `accentContainer` | 9.35 / 9.37 | 10.57 / 12.13 | 4.5 |
| vermilion text on paper / paper-200 | 4.95 / 4.52 | 4.86 / **4.31** | 4.5 |
| `outline` on paper / paper-200 | 3.58 / 3.27 | 3.71 / 3.29 | 3 |
| Unfocused text-field border (`outlineHigh` at 56%) on paper | 3.34 | 5.12 | 3 |
| Day number on a recorded cell, alpha 0.40 | 7.04 | 6.24 | 4.5 |
| Chart hues on paper-200: ink / brass / teal | 10.47 / 3.67 / 4.54 | 12.37 / 6.75 / 6.55 | 3 |
| A paid row's or card's crown (brass) on paper-200 | 3.67 | 6.75 | 3 |
| A paid row's or card's outline (brass at `paidEdge`) on paper-200 | 1.32 | 1.60 | none: decorative, the crown carries the meaning |
| Divider (`outline` at 0.5) on paper-200, inside a card | 1.71 | 1.79 | none: decorative, like mudda's hairline |
| Gate text over a white wall, `overlayPanel` (night scheme): vermilion / ink / ink-muted / brass | 4.52 / 12.98 / 7.52 / 7.08 | same | 4.5 |
| The gate's outlined fallback border (`outline`, night) on `overlayPanel` | 3.45 | same | 3 |
| Widget mark at rest (`widgetRest`) on paper | 2.25 | 3.24 | none: the label carries it |
| `notification_accent` on a white shade | 5.88 | system-adjusted | 3 |
| Snackbar text on its card (`onSurfaceInverse` on `surfaceInverse`) | 11.48 | 13.95 | 4.5 |

**One known miss: vermilion as small text on paper-200 in dark (4.31:1).** Every red text sits on paper (the page or a dialog) or on the gate's overlay, never on a card. Keep error text off `backgroundVariant` surfaces. If one ever needs it, lift the dark error to `#e66649` (vermilion moved 10% toward cream: 4.73:1 there) rather than move mudda's vermilion.

**The recorded-day alpha is 0.40.** A brass cell stands off the page at 1.63:1 in light and 2.23:1 in dark (at 0.35 it would be only 1.52:1 and 1.99:1), and the day number on the cell reads at 7.04:1 and 6.24:1. It is one fixed constant, as the binary calendar requires.

## What Spark's source does with colour

Read at the 4.2.1 tag. These hold whatever the palette; the tables above already account for them.

1. **The M3 bridge folds slots together.** `asMaterial3Colors` sets `tertiary` to `support`, all five `surfaceContainer…` roles and `surfaceBright`/`surfaceDim` to `surface`, `outlineVariant` to `outlineHigh`, and `inversePrimary` to `mainVariant`. Consequences for anything that reads M3 roles:
   - **Scheme-derived chart hues lose one**, which is why `descriptiveHues` are app tokens.
   - **The M3 `TimePicker` loses its dial.** Its dialog (`surfaceContainerHigh`) and its clock dial (`surfaceContainerHighest`) become the same colour. `ReminderTimePicker` therefore passes `TimePickerDefaults.colors(clockDialColor = …, timeSelectorUnselectedContainerColor = …)` explicitly.
   - **A bare `HorizontalDivider` draws in ink**, since it uses `outlineVariant`, the strongest line in the app. `SectionDivider` exists for that reason.
   - **M3 menus and dialogs draw on `surface`**, which is paper.
2. **Selection is `support` throughout Spark**: `RadioButton`, the chips, `SegmentedControl` (a `supportContainer` fill with a `support` border), the tabs' support intent, and the rail and drawer indicators. So the Reports scope selector, the language radio and the lit tab's pill all draw in brass (the tab's label is set to ink, as its icon is, in `BottomNavigationBar`), which is why the calendar's selected day is a 2dp ink ring rather than a fill.
3. **Buttons and fields match mudda's actions without configuration.** `ButtonFilled` defaults to `ButtonIntent.Main`, an ink fill, which is mudda's primary button. Outlined borders are `outline`. A `TextField`'s border is `outlineHigh` (ink) when focused and `outlineHigh` at `dim2` (56%) when not. Keyboard focus uses the `focus` intent, so the ring is vermilion, as in mudda.
4. **Elevation behaves differently by theme.** `surfaceColorAtElevation` returns `surface` unchanged when its luminance is 0.5 or more, and light paper's is 0.79, so in light only shadows raise a surface. In dark it overlays `surfaceTint` at (4.5 · ln(elevation + 1) + 2)%. `#4f7ebc` lands 6dp exactly on mudda's paper-200 (`#15233f`), 1dp on `#111d37`, 3dp on `#13203c` and 12dp on `#172643`, so raised surfaces walk up mudda's own night steps.
5. **`accent` is read by `ButtonBoost`, the highlighted `Card`, `Popover`, `SegmentedGauge` and accent `Tag`s.** The app uses none of them, and vermilion stays for attention only.
6. **Spark's dims are** `dim1` 0.72, `dim2` 0.56, `dim3` 0.40, `dim4` 0.16, `dim5` 0.08 (read from its 4.2.1 bytecode).
7. **Spark also ships `lightHighContrastSparkColors` and `darkHighContrastSparkColors`.** The app offers no high-contrast scheme, so these are out of scope.

## Open deviations

Known drift from this file, agreed with the owner. The change that fixes one removes it from this list, and none is a precedent.

None.
