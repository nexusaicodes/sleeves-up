---
name: review-change
description: Reviews a branch or pull request against this repository's own rules - product rules, invariants, Android and iOS changed together, the record's safety, docs moved with the code - as well as for bugs. Use when asked to review a change, a branch or a PR in this repository. Reports findings and changes nothing until told which to fix.
argument-hint: "[PR number or branch; empty for the current branch]"
---

# Review a change

Target: $ARGUMENTS

**Report only.** Edit, commit, push and comment on nothing until the user says which findings to fix.

## 1. Get the whole change

- **A PR number**: read its description, base and head with `gh`, fetch both, and diff `origin/<base>...<head commit>`. A stacked PR's base is another branch, not `develop`.
- **A branch, or nothing**: `git fetch origin develop`, then `git diff origin/develop...<branch>`. A `hotfix/` branch is compared with `main`. For the current branch, include uncommitted changes and new files (`git status`).

Say in one line what is being reviewed and against what. Read every hunk, and the whole function around each. If the change is too large to read at once, go file by file; never review from the file list or the PR's description.

## 2. Read the rules for what it touches

CLAUDE.md always. Then the page for each area the change reaches, before judging it:

| The change touches | Read |
|---|---|
| Any screen, copy, chart, notification or export | `docs/product-rules.md`, its table of words that must stay out included |
| Anything drawn: a colour, size, spacing, type style or motion | `docs/design-system.md` |
| Sessions, habits, reminders, channels or a persisted name | `docs/invariants.md` |
| A check-in, a check-out, a reminder or a sync round | `docs/flows.md` |
| The record, a migration, a local store or sync on the device | `docs/app-data.md`, `docs/room-architecture.md`, `docs/grdb-architecture.md` |
| What goes over the network | `docs/sync-api.md` |
| `ios/` | `docs/ios-rules.md` |
| The tour, naming or the update offer | `docs/first-run.md` |
| Gradle, the `Makefile`, `scripts/`, hooks, CI or a dependency | `docs/build-and-ci.md` |
| Strings, dates, digits or Spark | `docs/conventions.md` |

## 3. Look for what the build cannot see

`make check` already holds formatting, compiler and lint warnings, licences, the manifest, version form and names in the docs. Do not repeat it. Ask of each hunk:

1. **Is it wrong?** Name the input, state or timing. For every removed line, find where what it guaranteed is still guaranteed. For every changed function, open its callers.
2. **Does it break a product rule?** Hours given a direction, two habits set side by side, a target, a streak, a second colour for a worse day, a gate with no way out, a figure on the widget.
3. **Did the other app need it too?** A behaviour, string or visual changed on one platform changes on both, unless `docs/ios-rules.md`, Platform differences in `docs/design-system.md` or section 10 of `docs/app-data.md` says otherwise. A pure rule belongs in `:shared`, once.
4. **Is the record safe?** Sessions are immutable. A schema change needs a migration, its exported schema, the same schema on iOS and a test. No automated check installs an update over an old build, so say when someone must.
5. **Is a frozen name renamed?** `docs/invariants.md` lists them.
6. **Is an invariant kept everywhere it is held?** Several live in more than one place; one missed place is the bug.
7. **Both languages, every size?** English and Arabic strings, plurals for counts, right to left, large text, dark mode, a label for the screen reader.
8. **Does it lean on a platform or library's behaviour?** For an update, or a rule built on an API's nullability, range or guarantee, open that version's source rather than recalling it.
9. **Is a new rule tested, and a new guard seen failing** on a planted defect?
10. **Did the docs move with it?** The page's rule, the flow's hop, the token table, a number or version stated in prose, and a comment that no longer describes its code.

## 4. Check each finding

Open the code that would prove it wrong. Drop it if that code handles the case. Keep it only with a concrete failure: who does what, and what they then see. A rule broken needs the rule quoted and the line that breaks it. If it depends on something you could not check, say which.

Never invent a finding to fill the list. No findings is a result.

## 5. Report

Worst first, in two groups: **Fix before merging** (this change adds the fault or makes it worse) and **Smaller** (nits, and faults that were already there, marked so). Leave out an empty group. For each:

- `path:line`, what goes wrong in plain words, and what sets it off
- the fix, in a sentence

Then, briefly: which of `make check`'s parts were run and their result, or that none were; and what only a person can check, on a phone or a Mac. End by asking which findings to fix.

When told to fix: change only those, run the checks that cover them, and report each as fixed or not.
