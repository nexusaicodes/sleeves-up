# Design system

Every colour, opacity, type style, spacing, size, corner, stroke and timing the two apps draw with, and the reasoning behind each. Android's tokens are in `android/src/main/java/com/checkin/app/ui/theme/` (`Color.kt`, `Type.kt`, `Theme.kt`) and `ui/components/`; iOS's are in `ios/Common/Palette.swift` and `ios/SleevesUp/Theme/`. This file and those sources change together.

## The rule: nothing visual is invented

- **A value comes from this file.** A colour, an alpha, a type style or weight, a spacing, a size, a corner, a stroke, a duration or an easing that a feature needs is one of the tokens below, read through its platform name.
- **A value that is not here is asked before it is built.** Raise it with the owner (what it is for, the nearest existing token, why that one does not fit). Once agreed, it is added here and to both platforms' token files in the same change as the code that uses it.
- **A neighbouring screen is not a source.** Copying a literal from code beside the feature, or eyeballing a shade that "looks close", is exactly how the drift in *Open deviations* arose.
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
- **Brass**: a recorded day, the check-in action (as brass-fill), selection in Spark's controls, and a passed presence check (the viewfinder's lock and the settled mark). Four meanings, all marks.
- **Vermilion**: errors, focus and what needs attention. Never an action's colour and never decoration.
- **Teal**: the third chart hue only.
- **There is no red in the app** beyond vermilion's errors, no success or danger colour, and no ramp: nothing has a strength that grades.

**How the roles map.** Spark's intents follow the mapping mudda already uses for daisyUI (its `engine.css`): primary → ink, secondary → brass-fill, accent and error → vermilion, neutral and info → ink-muted, success → ink, warning → brass-fill. Some Spark slots have no mudda colour: containers, variants, the outline and the dark elevation tint. Those are derived from mudda's own colours, and the **From** column says how. Mudda is the source; nothing gates the copy. Mudda-design plans an Android output (`values` and `values-night` resources, in its `docs/how-changes-flow.md`); once it exists, the mudda columns come from there and only the derived values stay in the app.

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
| `scrim`, `dimContent1`–`5` | Spark's | Spark's | Unchanged. Spark's `scrim` is black; **the app draws no overlay in it** (see *Camera overlay*) |

### App tokens

| Token (Android / iOS) | Light | Dark | Use |
|---|---|---|---|
| `dayColor()` / `Palette.dayColor` | `#8c6a2e` | `#c9a56a` | brass. On the calendar at `RECORDED_DAY_ALPHA` (0.40); at full strength for Reports' showed-up arc and the presence check's pass. |
| `startActionColors()` / `startAction` | `#7f5f28` / `#f1e6ce` | `#c9a56a` / `#0e1830` | brass-fill under paper: Check In. In dark the two brasses are one value. |
| `stopActionColors()` / `stopAction` | `#1b2a4a` / `#f1e6ce` | `#efe4cb` / `#0e1830` | ink under paper: Check Out, and the Live Activity's Check Out pill. |
| `descriptiveHues` | `#1b2a4a`, `#8c6a2e`, `#2c6a70` | `#efe4cb`, `#c9a56a`, `#79b2b0` | ink, brass and teal: the splits' three hues. Teal is the one colour not in mudda. |
| `nightScheme` / `Palette.night*` | the dark column, whatever the theme | | What sits over the camera preview. iOS reads its `night*` colours from the dark half of each `UI.*` role, never a second hex. |
| — / `editAction`, `archiveAction` | `#2c6a70`, `#7f5f28` | same | iOS's swipe actions, whose labels iOS draws white in both themes: fixed deep tones (light teal and light brass-fill) that hold white text. Archiving is not an error, so neither is vermilion. |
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
| Launcher icon | paper mark on an ink tile | same | `generate_icons.py` (`PAPER`, `INK`) |
| Splash (Android) / launch screen (iOS) | paper background, ink mark | night paper, cream mark | `brand_window_background`, `splash_mark` (`values*/colors.xml`); `LaunchBackground` colour set and `LaunchMark` |
| Home-screen widget | paper background, ink label and running mark; the mark at rest is ink at `widgetRest` (0.40) | night paper, cream | `values*/colors.xml` (`widget_*`); `CheckInWidget.swift` |
| Live Activity / Dynamic Island | paper tint, ink text; Check Out pill in `stopAction` | `nightInk` on the island | `SessionLiveActivity.swift` |
| Notifications | white small-icon silhouette (the platform requires it), chip and actions in `notification_accent` | same | `ic_stat_*.xml`, `NotificationFactory` |

The generator owns the mark's geometry and the launcher and splash-mark colours; `brand_window_background`, `splash_mark` and the widget colours are hand-kept beside it and must equal the roles above.

## Opacity

One scale, named once. A new alpha is a question for the owner, not a literal.

| Token | Value | Android | iOS | Use |
|---|---|---|---|---|
| `muted` | 0.72 | Spark `dim1` | `Opacity.muted` | Secondary text that must still read: the switcher's subtitle (5.2:1 / 7.7:1) |
| `disabled` | 0.40 | Spark `dim3` | `Opacity.disabled` | A disabled control, applied to `onSurface`. Never to text that must be read |
| `recordedDay` | 0.40 | `RECORDED_DAY_ALPHA` (`Color.kt`) | `Palette.recordedDayAlpha` | A recorded day's cell. Its own token though it equals `disabled`, so neither drags the other |
| `track` | 0.15 | `TRACK_ALPHA` (`Color.kt`) | `Palette.trackAlpha` | The gauge's mark at rest |
| `pulseFloor` | 0.25 | `PULSE_MIN_ALPHA` | `Opacity.pulseFloor` | The ongoing row's pulse at its faintest |
| `chartFill` | 0.16 | `CHART_FILL_ALPHA` | `Opacity.chartFill` | The line chart's area: one flat fill, never a gradient (a fill denser where hours are higher is a ramp) |
| `divider` | 0.50 | `SectionDivider` | `Opacity.divider` | `outline` at half strength: every rule and hairline, the bars' included |
| `pressed` | 0.80 | Spark's ripple | `Opacity.pressed` | iOS's pressed button; Android takes Spark's own feedback |
| `widgetRest` | 0.40 | `widget_mark_rest` | `Palette.widgetRestAlpha` | The widget's mark at rest: 2.25:1 / 3.24:1, acceptable only because the label carries the meaning |
| `lookingBrackets` | 0.75 | `LOOKING_ALPHA` | `Opacity.lookingBrackets` | The viewfinder's cream brackets while the gate looks |

### Camera overlay

Everything drawn over the camera preview darkens it with **night paper (`#0e1830`)**, on both apps, at one of three strengths:

| Token | Value | Use |
|---|---|---|
| `overlayPanel` | 0.97 | Behind text and controls over the preview: the dismiss control and the bottom card. Sized so vermilion error text clears 4.5:1 over a white wall (4.52:1); at 0.88 it would be 3.44:1, since navy is lighter than black |
| `overlayDim` | 0.60 | The whole preview once a pass shows, so a face still moving in it recedes |
| `overlayHalo` | 0.35 | The thin halo under each bracket stroke, which keeps the brackets visible over a white wall |

## Typography

Two bundled typefaces split by reading size: **Outfit** for display, headline and title, **Manrope** for body and label. Their x-heights (0.460 vs 0.540 em) make each wrong at the other's size. Under Arabic, **IBM Plex Sans Arabic** replaces both (no per-glyph fallback on either platform). Sizes are Material 3's, all in `sp` (Android) or scaled with Dynamic Type from the named text style (iOS). The full mechanics (Spark's one-family theme, `AppTypography`, the M3 bridge) are in CLAUDE.md's typography convention.

**Each role has one weight, baked into the token.** A call site never passes `fontWeight`; a different weight is a different token, and a new one is asked for.

| Role | Face | Size | Weight | Android | iOS | Use |
|---|---|---|---|---|---|---|
| Readout | Outfit | 45 | Bold | `displayMedium` + readout weight | `AppFont.readout` | The gauge's clock, tabular |
| Readout, compact | Outfit | 28 | Bold | `headlineMedium` + readout weight | `AppFont.readoutCompact` | The gauge on a short viewport or a large font scale |
| Celebration figure | Outfit | 36 | Bold | `displaySmall` bold | `AppFont.celebrationFigure` | The check-out celebration's figure, tabular |
| Screen title | Outfit | 24 | Regular | `headlineSmall` | `AppFont.headlineSmall` | A full-screen page's heading: welcome tour, naming step, celebration, full-screen messages, empty states |
| Top-bar title | Outfit | 22 | Regular | `titleLarge` | `AppFont.titleLarge` | The top bar's title and the habit switcher |
| Month title | Outfit | 22 | Bold | `monthTitle` | `AppFont.monthTitle` | The month steppers' heading (History, Reports) |
| Card title | Outfit | 16 | SemiBold | `titleMedium` | `AppFont.titleMedium` | Any 16pt title: a card's or section's, an empty state's, the gate card's, a full-screen message's |
| Action label | Outfit | 16 | Bold | `actionLabel` | `AppFont.actionLabel` | The Check-In button's label |
| Body large | Manrope | 16 | Regular | Spark `body1` | `AppFont.bodyLarge` | Running text that leads a screen |
| Body | Manrope | 14 | Regular | Spark `body2` (unstyled default) | `AppFont.bodyMedium` | Rows, help, most text |
| Caption | Manrope | 12 | Regular | Spark `caption` | `AppFont.bodySmall` | Secondary lines, the session ledger, chart axes |
| Small | Manrope | 11 | Medium | Spark `small` | `AppFont.labelSmall` | The smallest labels |
| Label | Manrope | 14 | Medium | Spark `callout` | `AppFont.labelLarge` | Buttons' labels |

- **Emphasis in body and caption text is the Medium weight** (Spark's `.highlight`; iOS's `…Emphasis`), never SemiBold or Bold. The one Bold body text is the calendar's today number, since today and other days share ink and weight is half of what marks it.
- **Ticking and stacked figures are tabular**: `tabularFigures()` (Android), `.monospacedDigit()` (iOS). Outfit's `1` is half the width of its `0`.
- **The widget and the Live Activity draw the system face** (Android `sans-serif-medium`, iOS's text styles), deliberately: neither extension bundles the app's fonts.

## Spacing

A 4-point scale. Two values sit off it, each with one job.

| Step | Use |
|---|---|
| 2 | The calendar cell's inset only |
| 4 | Tight gaps: a label under a figure, between dots |
| 8 | A screen's bottom inset; a caption's gap; an icon or dot beside its label |
| 12 | A card's content gap; the gauge-to-readout gap; an icon beside a title |
| 16 | A card's padding; the gap between a screen's sections; a screen's top inset |
| 20 | **The screen gutter only** (start and end of every scrolling screen) |
| 24 | Full-screen messages and empty states |
| 32 | A full-screen message's own padding; the celebration's padding |
| 48 | The gate card's distance from the bottom edge |

- **A screen's content padding is one helper** (`screenContentPadding(innerPadding)` in `ui/components`; iOS `.screenPadding()`): 20 at the sides, the inset plus 16 at the top, the inset plus 8 at the bottom, sections 16 apart.
- **Off-scale values fold to the nearest step**: 3 → 4, 6 → 8 beside a dot or icon and 4 as a row's vertical padding, 10 → 12.

## Sizes

| Token | Value | Use |
|---|---|---|
| `minTouchTarget` | 48 | Every tappable thing's minimum, reached with `heightIn(min = …)` / `.frame(minHeight:)`, applied **outside** any visual inset |
| Button | 56 | Spark's `ButtonSize.Large`, full-screen actions |
| Check-In action | 64 | `ACTION_HEIGHT` |
| Icon | 24 | Spark's default; every inline icon |
| Action icon | 28 | The Check-In button's icon |
| Hero icon | 56 | `MessageIcon`, `EmptyState` and the welcome tour's icons, drawn bare (no disc) |
| Dot | 8 | The pager and the chart legend |
| Dot, small | 5 | The ongoing pulse and the calendar's today marker |
| Gauge mark | 150–200, compact 110 | `SessionTimer` (`MARK_MIN`/`MARK_MAX`/`COMPACT_MARK`) |
| Celebration mark | 72 | `CheckOutCelebration` |
| Gate mark | 88 | The presence check's settled mark |
| Session list, max | 180 | The Check-In screen's expanded list |
| Duration column | 60, up to 120 | `SessionIntervalRow`, scaled with font scale |
| Width cap | `ConstrainedContent` | Large screens |

## Shapes

Spark's scale, on both apps:

| Spark | Radius | iOS | Use |
|---|---|---|---|
| `extraSmall` | 4 | `Corner.chartBar` | A chart bar's top corners |
| `small` | 8 | `Corner.cell` | Calendar cells |
| `medium` | 12 | `Corner.tile` | Tiles |
| `large` | 16 | `Corner.surface` | Cards, the gate card, dialogs |
| `extraLarge` | 28 | — | The Check-In screen's sessions pill |
| `full` | round | `Capsule`/`Circle` | Dots, swatches, pills, the dismiss control |

The brand mark's corners are geometry (`BrandGridMotion.CORNER_FRAC`), not a shape token.

## Strokes

| Token | Width | Use |
|---|---|---|
| `hairline` | 1 | A text field's border at rest, chart grid lines and baselines |
| `emphasis` | 2 | A focused field, the calendar's selected-day ring, the line chart's line |
| `bracket` | 4 | The viewfinder's brackets, over a 1.5 halo each side |
| `donut` | 12 | The donut chart's ring |
| `dash` | 4 on, 4 off | Dashed chart lines, in dp/pt on both apps |

## Motion

| Token | Value | Easing | Use |
|---|---|---|---|
| `quick` | 200ms | Linear | The navigation fade |
| `follow` | 200ms | FastOutSlowIn | The viewfinder following a face |
| `crossfade` | 400ms | FastOutSlowIn | Placeholder and example crossfades |
| Gate | `BRASS_MS` 100, `LOCK_MS` 250, `HOLD_MS` 300, `MIN_LOOKING_MS` 600 | FastOutSlowIn | Shared `PresenceCheckRules`; both apps read them |
| Mark settle | `CELL_MS` 260 a cell, about 680 in all | Linear, `EaseOutBack` on the last cell | `BrandGridMotion`; also the splash's settle (`FADE_MS` 220) |
| Breath | 1,400ms, reversing | FastOutSlowIn | The idle viewfinder |
| Wave | 3,000ms a pass | Linear | The running gauge (`WAVE_MS`) |
| Pulse | 600ms cycle, 200ms stagger | FastOutSlowIn | The ongoing row |
| Colour swap | the platform's default spring | spring | The Check-In button between start and stop |

- **FastOutSlowIn is `cubic-bezier(0.4, 0, 0.2, 1)`**: Compose's `FastOutSlowInEasing`, SwiftUI's `.timingCurve(0.4, 0, 0.2, 1, duration:)`. Linear is for loops and settles; FastOutSlowIn for a change of state.
- **Every animation honours the setting**: `animationsEnabled()` on Android (including finite ones: the navigation fade, the Check-In colour swap, `AnimatedVisibility`), Reduce Motion on iOS (including `withAnimation` and `phaseAnimator`, which stops rather than cycling unseen). With it off, each stage is drawn at rest.

## Components

Spark's components on Android, the system's on iOS, both drawn in these tokens. The rules that guard them (banned Spark packages, one `SparkTheme`, `SparkColorScope`, mirroring, the M3 time picker exception) are in `docs/gotchas-ui-brand-distribution.md` and CLAUDE.md's Spark convention. In short: buttons are Spark's rebranded `Button.*` (`Primary` once per screen, `Secondary`, `Tertiary`, `Ghost`); cards are `Card.Flat`; dividers are `SectionDivider`; icon buttons go through `AppIconButton`; icons are `LeboncoinIcons` (directional ones from `AppIcons`), and where Spark has no glyph the Material vector in its **Filled** style.

## Platform differences

Deliberate, and the only ones:

| What | Android | iOS | Why |
|---|---|---|---|
| Selection | brass (Spark's `support`) | ink | iOS's segmented control and tab bar tint one colour; ink keeps brass for marks (`ios/README.md`) |
| Bars, tabs, sheets | Spark | the system's, in this palette and these faces | iOS behaviour, Android look |
| Gate dismiss | a cross, top-start | "Not now", top-trailing | Each platform's idiom; same overlay, colours and sizes |
| Pressed feedback | Spark's ripple | `Opacity.pressed` | Each platform's own |
| Widget metrics | 24dp mark, 15sp label, 3×1 strip | 32pt mark, `.headline`, small and medium families | Different widget families and system type scales |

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
| Divider (`outline` at 0.5) on paper-200, inside a card | 1.71 | 1.79 | none: decorative, like mudda's hairline |
| Gate text over a white wall, `overlayPanel` (night scheme): vermilion / ink / ink-muted / brass | 4.52 / 12.98 / 7.52 / 7.08 | same | 4.5 |
| Widget mark at rest (`widgetRest`) on paper | 2.25 | 3.24 | none: the label carries it |
| `notification_accent` on a white shade | 5.88 | system-adjusted | 3 |

**One known miss: vermilion as small text on paper-200 in dark (4.31:1).** Every red text sits on paper (the page or a dialog) or on the gate's overlay, never on a card. Keep error text off `backgroundVariant` surfaces. If one ever needs it, lift the dark error to `#e66649` (vermilion moved 10% toward cream: 4.73:1 there) rather than move mudda's vermilion.

**The recorded-day alpha is 0.40.** A brass cell then stands off the page at 1.63:1 in light and 2.23:1 in dark (0.35 gave only 1.52:1 and 1.99:1), and the day number on the cell stays at 7.04:1 and 6.24:1. It is one fixed constant, so the binary rule is untouched.

## What Spark's source does with colour

Read at the 4.2.1 tag. These hold whatever the palette; the tables above already account for them.

1. **The M3 bridge folds slots together.** `asMaterial3Colors` sets `tertiary` to `support`, all five `surfaceContainer…` roles and `surfaceBright`/`surfaceDim` to `surface`, `outlineVariant` to `outlineHigh`, and `inversePrimary` to `mainVariant`. Consequences for anything that reads M3 roles:
   - **Scheme-derived chart hues lose one**, which is why `descriptiveHues` are app tokens.
   - **The M3 `TimePicker` loses its dial.** Its dialog (`surfaceContainerHigh`) and its clock dial (`surfaceContainerHighest`) become the same colour. `ReminderTimePicker` therefore passes `TimePickerDefaults.colors(clockDialColor = …, timeSelectorUnselectedContainerColor = …)` explicitly.
   - **A bare `HorizontalDivider` draws in ink**, since it uses `outlineVariant`, the strongest line in the app. `SectionDivider` exists for that reason.
   - **M3 menus and dialogs draw on `surface`**, which is paper.
2. **Selection is `support` throughout Spark**: `RadioButton`, the chips, `SegmentedControl` (a `supportContainer` fill with a `support` border), the tabs' support intent, and the rail and drawer indicators. So the Reports scope selector, the language radio and the lit tab all draw in brass, which is why the calendar's selected day is a 2dp ink ring rather than a fill.
3. **Buttons and fields match mudda's actions without configuration.** `ButtonFilled` defaults to `ButtonIntent.Main`, an ink fill, which is mudda's primary button. Outlined borders are `outline`. A `TextField`'s border is `outlineHigh` (ink) when focused and `outlineHigh` at `dim2` (56%) when not. Keyboard focus uses the `focus` intent, so the ring is vermilion, as in mudda.
4. **Elevation behaves differently by theme.** `surfaceColorAtElevation` returns `surface` unchanged when its luminance is 0.5 or more, and light paper's is 0.79, so in light only shadows raise a surface. In dark it overlays `surfaceTint` at (4.5 · ln(elevation + 1) + 2)%. `#4f7ebc` lands 6dp exactly on mudda's paper-200 (`#15233f`), 1dp on `#111d37`, 3dp on `#13203c` and 12dp on `#172643`, so raised surfaces walk up mudda's own night steps.
5. **`accent` is read by `ButtonBoost`, the highlighted `Card`, `Popover`, `SegmentedGauge` and accent `Tag`s.** The app uses none of them, and vermilion stays for attention only.
6. **Spark's dims are** `dim1` 0.72, `dim2` 0.56, `dim3` 0.40, `dim4` 0.16, `dim5` 0.08 (read from its 4.2.1 bytecode).
7. **Spark also ships `lightHighContrastSparkColors` and `darkHighContrastSparkColors`.** The app offers no high-contrast scheme, so these are out of scope.

## Open deviations

Found by the design review of 2026-12-04 and agreed with the owner; each is fixed in `v5.0` and removed from this list by the change that fixes it. Until then, none is a precedent.

**Android**
- [ ] `PrivacyScreen` heading passes `fontWeight = SemiBold` on `body1` (emphasis is `.highlight`).
- [ ] Calendar cells apply the 2dp inset before `selectable`, so the tap area is 44dp (`minTouchTarget`).
- [ ] The name placeholder is ink-muted at 0.35 (1.69:1 / 2.09:1): quiet text is ink-muted at full strength.
- [ ] Days outside the record are ink-muted at `dim3` (1.85:1 / 2.35:1): ink-muted at full strength.
- [ ] The gate's text panels and halo draw Spark's black `scrim`: `overlayPanel` and `overlayHalo` in night paper.
- [ ] The line chart's area is a gradient from 0.25: one flat `chartFill`.
- [ ] Notifications set no colour: `notification_accent`.
- [ ] Title weights are passed at call sites: `titleMedium` carries SemiBold (the gate card's title and `FullScreenMessage`'s line move up from Medium), and `monthTitle` and `actionLabel` are their own tokens.
- [ ] Screen padding is copied across six screens: `screenContentPadding`.
- [ ] 48dp targets reached three ways under three constant names: one `minTouchTarget`.
- [ ] Off-scale spacing (6dp ×6, 3dp) and dot sizes (10, 8, 5, ~4); hero icons at 48 and 56.
- [ ] Unnamed motion: `delay(1000)` in `CheckInScreen`, `tween(200, LinearEasing)` in `NavigationGraph`, two 400ms crossfade constants; the navigation fade, the Check-In colour swap and `AnimatedVisibility` ignore `animationsEnabled()`.
- [ ] `RECORDED_DAY_ALPHA` and `TRACK_ALPHA` live in their screens, not in `Color.kt`; the bar chart's 4dp corner and the chart dash (8px) are literals.
- [ ] `ReportsCards` rebuilds the donut-and-legend row `SplitRow` already draws; Material icons mix Filled and Rounded.
- [ ] Widget metrics (15sp, 16dp, 24dp, 12dp) are literals, not `dimen`s.

**iOS**
- [ ] `Palette.night*` are second hex copies of the dark values.
- [ ] The gate's panels are navy at 0.88 (vermilion 3.44:1 over a white wall); the halo is raw black.
- [ ] The gate's fallback is a filled button with no icon (Android: outlined, with the fingerprint icon); its panel's padding and message style differ from Android's.
- [ ] `SessionIntervalRow` draws each session as a card at 14pt; Android's is a plain caption-size ledger row with tabular digits.
- [ ] Month headings use `titleMedium`: `monthTitle` (22 Bold). `cardTitle` folds into `titleMedium`.
- [ ] `AppFont.heading` (28 SemiBold) has no Android counterpart: screen titles are `headlineSmall`.
- [ ] The celebration's mark is 96 and its figure 45: 72 and 36 Bold.
- [ ] The welcome icon sits in a 96pt disc: hero icons are 56, bare.
- [ ] The naming field is leading-aligned with a 2pt rule at rest: centred, `hairline` at rest, `emphasis` when focused or in error, padding 16.
- [ ] The gauge's mark is 200/120 with a 20pt gap: 150–200, compact 110, gap 12.
- [ ] Days outside the record are ink at 0.38: ink-muted at full strength.
- [ ] Disabled is 0.38: `disabled` 0.40.
- [ ] The bars' hairline is ink at 0.2: `divider`.
- [ ] Reports' card gap 10 and chart gap 20: 12 and 16. The chart dash is 4pt (matches); the bar radius bypasses `Corner`.
- [ ] The Check-In button's icon is 22 (28) and its colour swap `easeInOut(0.3)` (the default spring); the session list's max is 160 (180).
- [ ] Viewfinder easing is `.easeOut`/`.smooth` (FastOutSlowIn); `WelcomeView`'s `withAnimation` and the viewfinder's `phaseAnimator` ignore Reduce Motion.
- [ ] Opacity literals (0.8, 0.38, 0.25, 0.5, 0.4) bypass named tokens; the widget's rest alpha is a literal.
