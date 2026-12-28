---
name: parity
description: Compares one screen, feature or behaviour on Android and iOS with each other and with docs/design-system.md, and lists every difference that is not a documented one. Use when asked whether the two apps match, to check parity, or to bring a screen back onto the design system. Reports and changes nothing until told which to fix.
argument-hint: "<screen or feature, e.g. History, the habit editor, reminders>"
---

# Compare the two apps

What to compare: $ARGUMENTS

If that is empty, ask which screen or feature. If it covers the whole app, take one area at a time and say which comes first.

**Report only.** Edit nothing until the user says which differences to fix.

Called from `/review-change`, compare the surfaces that change touched and hand the table back to its report, asking nothing here.

## 1. What counts as a difference

- **The design system is the standard.** `docs/design-system.md` decides a visual value, then Android, whose look is the reference. Android can be the one that is wrong.
- **A deliberate difference is written down**, in Platform differences in `docs/design-system.md`, `docs/ios-rules.md`, or section 10 of `docs/app-data.md`. Read all three first, and report nothing they already list.
- **Each platform keeps its own controls.** A system bar, sheet, picker or press effect is not a difference; what the app chooses inside one is.
- Anything else that differs is a bug on one side, or a decision nobody has written down.

## 2. Find both sides

Android is in `android/src/main/java/com/checkin/app/`, iOS in `ios/SleevesUp/` with `ios/Common/` and `ios/SleevesUpWidgets/`, and the rules both use in `shared/src/commonMain/kotlin/com/checkin/app/`. CLAUDE.md's Key Source Paths says what each package holds. Where the folders do not share a name:

| Android | iOS |
|---|---|
| `ui/presence/` | `Gate/` |
| `ui/checkin/` and `session/` | `CheckIn/` and `Record/` |
| `ui/about/` | `Settings/` |
| `ui/components/`, `ui/navigation/` and `ui/theme/` | `Theme/`, `Habits/` and `ios/Common/` |
| `service/`'s timer notification | `Live/` and the Live Activity in `ios/SleevesUpWidgets/` |
| `widget/` | `ios/SleevesUpWidgets/` |
| `notify/` and `notify/nudge/` | `Notify/` |

Strings: `android/src/main/res/values/strings.xml` and each language's `values-*/`; `ios/Common/Localizable.xcstrings`.

Start with the feature's row under Components in `docs/design-system.md`: nearly every surface has one, naming its type on Android, its parts and what iOS does instead.

Read both sides in full, down to the shared component each draws with: a size is often set there and not on the screen.

## 3. Compare

Go through every element and every state. Write down both values with their `path:line` before calling them equal or different.

- **Content**: the same parts in the same order; the same words in every language; the same plurals.
- **States**: empty, loading, failed, locked while a session runs, archived, no permission, offline.
- **Values**: colour, opacity, type style, spacing, size, corner, stroke, duration and easing, each against its token. A literal that equals a token's value but does not read the token is a finding too.
- **Behaviour**: what each tap, swipe and Back does, what is disabled and when, what is written to the record, what is said after it fails.
- **Rules**: a rule worked out separately on each side that belongs in `:shared`.
- **Access**: screen-reader labels and hints, touch targets, large text, Reduce Motion or animations off, right to left, dark mode.

## 4. See it, where possible

If this machine can run an Android emulator or an iPhone simulator, screenshot both in the same state, language and theme, and measure from the pixels. If it cannot, say the comparison was made from the code alone, and which findings need a screen to confirm.

## 5. Report

One table, worst first: what a user would notice, then behaviour, then values.

| # | What differs | Android | iOS | Should be | Fix in |
|---|---|---|---|---|---|

Give `path:line` for both sides, and for **Should be** the line of `docs/design-system.md` or the rule that decides it. Where nothing decides it, write **your call**, and list those after the table with your recommendation: a value the design system does not hold is asked of the owner before it is built.

Then say in a line or two what was compared and found the same, and what was not checked. End by asking which to fix.

When told to fix: a new or changed value goes into `docs/design-system.md` and both platforms' token files in the same change, and a difference that is kept goes into the page that lists it. Run `make check`, and say so if this machine could not run the iOS part.
