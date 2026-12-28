---
name: review-change
description: Thorough review of a branch or pull request in this repository - correctness, names, file and folder structure, design patterns, new parameters, idiomatic Kotlin and Swift, design tokens, Android and iOS parity, user-facing copy in every language, comments, the record's safety and the docs. Use when asked to review a change, a branch or a PR here. Reports findings and changes nothing until told which to fix.
argument-hint: "[PR number or branch; empty for the current branch]"
---

# Review a change

Target: $ARGUMENTS

**Report only.** Edit, commit, push and comment on nothing until the user says which findings to fix.

**Thorough, not quick.** Every changed file goes through every pass below that applies to it. If the change is too large for one go, say so and work through it area by area; never thin the passes out.

## 1. Read the change fresh

Review what the files say now, never what you remember. That holds above all when you wrote the change, or discussed it earlier in this conversation: read it again as a stranger's.

1. **Find the range.** A PR: take its base and head from `gh`, fetch both, and compare `origin/<base>...<head commit>`; a stacked PR's base is another branch. A branch, or nothing: fetch, then `origin/develop...<branch>`, or `origin/main` for a `hotfix/`. For the current branch, take in uncommitted changes and new files too. Say in one line what is being compared with what.
2. **List every changed file**, renames and deletions included. This is the checklist: each file is ticked off only once read.
3. **Read each one whole**, first line to last, at the head commit, then its diff. Not the hunks alone, not a search's excerpt. A long file is read in parts until its end. If the head is not checked out, read with `git show <commit>:<path>`; do not switch the user's branch. For a deleted file, read what it was. Generated files (exported schemas, lock files, the Xcode string catalog) are read by what changed in them.
4. **Then read around it**: the callers of what changed, what it calls, its tests, its neighbours in the same folder, and its counterpart on the other app.
5. **The description comes last.** Read the PR's text after the code, and check its claims against it.

A sentence that starts "this probably" or "presumably" means a file has not been opened yet. Open it.

## 2. Read the rules for what it touches

CLAUDE.md always, then:

| The change touches | Read |
|---|---|
| Any screen, copy, chart, notification or export | `docs/product-rules.md`, its table of words that must stay out included |
| Anything drawn | `docs/design-system.md` |
| Sessions, habits, reminders, channels or a persisted name | `docs/invariants.md` |
| A check-in, a check-out, a reminder or a sync round | `docs/flows.md` |
| The record, a migration, a local store or sync on the device | `docs/app-data.md`, `docs/room-architecture.md`, `docs/grdb-architecture.md` |
| What goes over the network | `docs/sync-api.md` |
| `ios/` | `docs/ios-rules.md` |
| The tour, naming or the update offer | `docs/first-run.md` |
| Layers, or a new type or package | `docs/architecture.md` |
| Gradle, the `Makefile`, `scripts/`, hooks, CI or a dependency | `docs/build-and-ci.md` |
| Kotlin, strings, dates, digits or Spark | `docs/conventions.md` |

`make check` already holds formatting, warnings, licences, the manifest, version form and the names in the docs. Do not repeat what it reports.

## 3. The passes

### Correctness

- For each line, the input, state or timing that makes it wrong: empty, missing, zero, repeated, very long, a time zone or clock change, a cancelled coroutine or task, the process killed half way.
- For each removed line, where what it guaranteed is still guaranteed.
- For each changed function, whether every caller still holds.
- For an update, or a rule built on an API's nullability, range or guarantee, that version's own source. Never recalled.
- **The record**: sessions are immutable, and a schema change needs its migration, the exported schema, the same schema on iOS and a test. No automated check installs an update over an old build, so say when someone must.
- An invariant held in several places is kept in all of them. A frozen name is not renamed.
- A new rule has a test, and a new guard was seen failing on a planted defect.

### Names

Every new or renamed type, function, parameter, property, file, folder, resource key, token and test, and every existing name whose meaning the change has moved.

- **It says what the thing is or does**, to someone who has not read the body. A name that has gone wrong because the code under it changed is a finding, even when the change did not touch the name.
- **One word per idea, one idea per word.** Search the repo for the word before accepting it: is it already used for something else, and does the idea already have a name? A *session reminder* and a *habit reminder* are different things; so are paid sync and anything merely kept in step.
- **No needless abbreviation**, and no filler that says nothing where it stands: Manager, Helper, Util, Data, Info, handle, process.
- A boolean reads as a statement. A function that acts is a verb; one that returns is what it returns. A unit is in the name or the type.
- The same thing has the same name on Android, on iOS and in `:shared`, unless the platform's idiom forbids it.
- Suggest the better name. "Unclear" alone is not a finding.

### Files, folders and structure

- **Within the app**: is each file in the package or folder that owns that concern, by CLAUDE.md's Key Source Paths? Is the file named for what it holds? Has one gathered a second concern, or has one concern been scattered over several?
- **Within the repo**: does it sit in the right top-level home (`android/`, `ios/`, `shared/`, `build-logic/`, `scripts/`, `config/`, `docs/`, `release-assets/`)? A pure rule both apps need belongs in `shared/`, once. A new folder needs a reason that an existing one cannot meet.
- **Layers**: UI to ViewModel to Repository to DAO, and the store in between on iOS. Nothing reaches past its neighbour, and a pure rule holds no platform type.
- Is there already something that does this? Search before accepting a new helper, component or type. And the reverse: an abstraction with one user and no second in sight is weight.

### Design patterns, and new parameters

- The change solves its problem the way this codebase already solves that kind: one `UiState` a screen, seams with fakes, dependencies through the container, one write in one transaction. A second way of doing a solved thing needs a reason.
- **Think twice about every parameter added to an existing function, initialiser, composable or view.** Work out and state:
  1. **What** it is, and its type.
  2. **Why** it is needed: which caller passes something different, and what breaks without it.
  3. **What it costs**: the callers that had to change, a default that hides a decision, more states to test.
  4. **What else would do**: the value is already reachable or derivable; the caller should decide and pass the result; it is really two functions; it belongs in the state or type already passed.

  A Boolean that switches behaviour, a nullable that means "the other mode", a parameter only a test sets, one passed down through layers that do not use it, and one that every caller passes the same are each a finding unless there is a good answer.

### Kotlin and Swift

Idiomatic for the language and its current version, and like the code around it. A pattern carried from the other language is a finding.

- **Kotlin**: sealed types and exhaustive `when` over flags and an `else` that hides a case; immutable by default; null handled in the type, no `!!`; scope functions only where they read better; structured concurrency, cancellation never swallowed; flows collected with the lifecycle; in Compose, state hoisted, effects keyed on what they use, `modifier` offered and passed on as its convention has it.
- **Swift**: value types first; `guard` for early exits; no `!` or `try!` without its reason; enums with associated values over parallel optionals; actor isolation right rather than silenced; no retain cycle in a stored closure; in SwiftUI, state owned in one place and the narrowest property wrapper.
- A suppression carries its reason, and a fix was not possible instead.

### Design system and parity

If any UI element was added, moved, removed, restyled or edited in any way:

- **Against `docs/design-system.md`**: the element's row under Components, and every colour, opacity, type style, spacing, size, corner, stroke, duration and easing against its token.
- **Every literal value on a changed line, or beside one**: is there a token for it? A literal that equals a token must read the token. One with no token is the owner's call before it is built, and is then added to the document and both platforms' token files.
- **Run the `parity` skill** on each surface touched, and on any behaviour or copy changed on one app only. It covers all three ways to be out of step: this app has left the document, the other app has, or both agree and the document is behind. Fold its table into this report.
- States as well as looks: empty, failed, locked, dark mode, right to left, large text, the screen reader's words.

### Copy

If any user-facing text was added or changed (screens, notifications, widget, screen-reader labels, permission prompts, store listing), **the owner reads all of it, once, in a table of its own**, whether or not anything is wrong with it:

| Where it shows | Key | Before | English | Arabic | Length beside its neighbours | Note |
|---|---|---|---|---|---|---|

- **Every language the app supports has a column.** Take the list from the `values*` folders under `android/src/main/res/` and from `ios/Common/Localizable.xcstrings`, not from this table: a new language adds a column. A missing or untranslated entry is a finding, and so are two apps wording the same thing differently.
- **Tone**: read the strings around it and those of the same kind elsewhere first. Plain, calm, short; it grades nothing, cheers nothing and scolds nobody. Casing follows the header of `strings.xml`.
- **Length**: compare with what sits in the same place on other screens, in every language. Noticeably longer than its neighbours is a finding, with a shorter version offered.
- No word from the table in `docs/product-rules.md`, in any language. Counts go through plurals.
- Where Arabic needs a native reader, say so rather than vouch for it.

### Comments

Every comment the change adds or edits, and every one the change has made untrue.

- **It earns its place** by telling a reader something the code cannot: a reason, a constraint from outside, a trap. One that restates the code, the name or the signature goes.
- **No history**: not what the code used to be, what was fixed, or which PR did it. Git holds that.
- **To the point.** One sentence beats a paragraph.
- **Not stateful**: it does not depend on code elsewhere staying as it is. Counts, lists of callers, another file's internals, versions and "the only place that" go stale with nobody noticing. Where one has to, because the reason truly lives elsewhere, it names the type or the page rather than repeating what it says.

This takes judgement. A public contract, a rule about one type in its KDoc, and a workaround with its cause are worth keeping. Do not ask for comments to be added where clearer code or a better name would do.

### Docs

The page's rule, the flow's hop, the token's row, Key Source Paths, and any number or version stated in prose moved with the code.

## 4. Check each finding

Open the code that would prove it wrong, and drop it if that code handles the case.

- **A bug** needs a concrete failure: who does what, and what they then see.
- **A broken rule** needs the rule quoted and the line that breaks it.
- **A name, structure, pattern or parameter** needs what it costs a reader or the next change, and the better alternative, written out. A preference without a cost is not a finding.

Then go back to the file list: is every file read whole, and every pass that applies done? Never invent a finding to fill the report. None is a result.

## 5. Report

1. **Fix before merging**: faults this change adds or makes worse, and UI or copy out of step. Worst first.
2. **Better to change**: names, structure, parameters, idiom and comments.
3. **Already there**: faults the change did not cause, kept short.
4. **Copy for you to read**: the table, if any text changed.
5. **Parity**: the table, if anything drawn or any behaviour changed.
6. **New parameters**: one line each with what, why and your verdict, the justified ones included.

Each finding is `path:line`, what is wrong in plain words, and the fix. The same fault in several places is one finding that names them all. Leave out an empty section.

End with the number of files read whole out of the number changed, which passes found nothing, which checks were run and their result, and what only a person can check on a phone or a Mac. Then ask which findings to fix and whether the copy is approved.

When told to fix: change only those, run the checks that cover them, and report each as fixed or not. Copy is changed only to wording the owner has approved.
