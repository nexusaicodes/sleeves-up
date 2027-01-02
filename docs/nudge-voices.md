# Nudge voices: which reminder text comes when

How a habit's reminder picks its title and body: once a day, at its first ring, repeated unchanged by every re-ring. Every name below is a `<string name>` in
`android/src/main/res/values/strings.xml`, with a twin of the same name in each language's `values-*/`. The
code is `notify/nudge/NudgeVoice.kt` (voice and pick), `NudgeCatalog.kt` (the pools) and
`NudgeDispatcher.ring` (the wiring). The voice and the pick are shared (`NudgeVoice` in `:shared`), so the iPhone app chooses the same way; how it differs is in §7. **Keep this file in step with `NudgeCatalog`**: nothing checks
that they agree.

## 1. The whole path, one pass

The checkpoint alarm or the hourly worker starts a pass. The voice and wording are decided only
after the ladder has already said a ring goes out, and they never change *whether* or *when* it
rings. Snooze, Skip today and a tap move or end the ladder; nothing chooses wording by them.

```mermaid
flowchart TD
    A([Checkpoint alarm / hourly NudgeWorker]) --> B[NudgeDispatcher.runOnce<br/>NudgeFacts per active habit]
    B --> C{Session today?<br/>open or closed}
    C -- yes --> X1([Done: no ring for this habit])
    C -- no --> S{Skip today<br/>recorded?}
    S -- yes --> X1
    S -- no --> RF{A ring today<br/>refused?}
    RF -- yes --> X1
    RF -- no --> SL{Habit saved today<br/>past its minute?}
    SL -- yes --> X1
    SL -- no --> FR{Rung today?}
    FR -- no --> E{Past the habit's<br/>reminder minute?}
    E -- no --> X2([Alarm armed for the minute])
    E -- yes --> G[[first ring: choose the wording]]
    FR -- yes --> HD{Another habit's session<br/>open and dated today?}
    HD -- yes --> X3([Held: no re-ring until its check-out])
    HD -- no --> DUE{The gap since the last ring, snooze<br/>or check-out? snooze length, doubling<br/>while left alone, up to an hour}
    DUE -- no --> X4([Alarm armed for that instant,<br/>or tomorrow past midnight])
    DUE -- yes --> AG[[re-ring: reuse the day's keys]]
    AG --> Q

    G --> H[lastSessionDayBefore today]
    H --> V{Voice}
    V -- no session ever --> VN[NOT_STARTED pool]
    V -- "last session 1–2 days ago" --> VS[STEADY pool]
    V -- "last session ≥ 3 days ago" --> VR[RETURNING pool]

    VN & VS & VR --> P[shownSince: this habit's shown events, last 60 days<br/>→ key ↦ when last shown]
    P --> T[pick title: least recently shown]
    P --> Y[pick body: least recently shown]
    T --> N{Habit has a name?}
    N -- yes --> TN["…_title_N  (with %1$s = name)"]
    N -- no --> TU["…_title_unnamed_N"]
    TN & TU & Y --> Q[Notifier.show]
    Q --> R{Reached the tray?}
    R -- yes --> R1[(nudge_events: shown,<br/>title_key, body_key)]
    R -- no --> R2[(nudge_events: refused,<br/>no keys)]
```

## 2. Choosing the voice

One fact decides it: the habit's **last session day before today** (derived from its sessions, `RecordDays`). An
open session counts, because a check-in is a day the user showed up. Hours, session counts and other
habits are never read.

```mermaid
flowchart LR
    S([last session day before today]) --> Q1{none?}
    Q1 -- yes --> NS[NOT_STARTED]
    Q1 -- no --> Q2{"today − last < 3 days?"}
    Q2 -- yes --> ST[STEADY]
    Q2 -- no --> RE[RETURNING]
```

| Today − last session | Voice | Note |
|---|---|---|
| never had one | `NOT_STARTED` | a new habit, or one never checked into |
| 1 day (yesterday) | `STEADY` | |
| 2 days | `STEADY` | one empty day is ordinary life |
| 3 days or more | `RETURNING` | `RETURNING_AFTER_DAYS = 3` |
| last session "after" today | `STEADY` | only possible when the clock is moved back |
| the session read fails | `STEADY` | wording is never worth losing the reminder |

```mermaid
timeline
    title Days since the last session → voice (no session today)
    never : NOT_STARTED
    1 day : STEADY
    2 days : STEADY
    3 days : RETURNING
    4+ days : RETURNING
```

A session today means no reminder at all, so no voice is ever chosen on a day already shown up for.

## 3. The pools

Each voice has 4 titles, each with an unnamed twin, and 12 bodies. The title and body are picked
**independently**, so a voice has 48 combinations. A key is what the record stores, and is frozen
once shipped.

### NOT_STARTED

| Key | Title (named) | Title (unnamed) |
|---|---|---|
| `not_started.t1` | `nudge_not_started_title_1` | `nudge_not_started_title_unnamed_1` |
| `not_started.t2` | `nudge_not_started_title_2` | `nudge_not_started_title_unnamed_2` |
| `not_started.t3` | `nudge_not_started_title_3` | `nudge_not_started_title_unnamed_3` |
| `not_started.t4` | `nudge_not_started_title_4` | `nudge_not_started_title_unnamed_4` |

| Key | Body | Key | Body |
|---|---|---|---|
| `not_started.b1` | `nudge_not_started_body_1` | `not_started.b7` | `nudge_not_started_body_7` |
| `not_started.b2` | `nudge_not_started_body_2` | `not_started.b8` | `nudge_not_started_body_8` |
| `not_started.b3` | `nudge_not_started_body_3` | `not_started.b9` | `nudge_not_started_body_9` |
| `not_started.b4` | `nudge_not_started_body_4` | `not_started.b10` | `nudge_not_started_body_10` |
| `not_started.b5` | `nudge_not_started_body_5` | `not_started.b11` | `nudge_not_started_body_11` |
| `not_started.b6` | `nudge_not_started_body_6` | `not_started.b12` | `nudge_not_started_body_12` |

### STEADY

Variant 1's strings are named `nudge_not_checked_in_*`, outside the numbered pattern.

| Key | Title (named) | Title (unnamed) |
|---|---|---|
| `steady.t1` | `nudge_not_checked_in_title` | `nudge_not_checked_in_unnamed_title` |
| `steady.t2` | `nudge_steady_title_2` | `nudge_steady_title_unnamed_2` |
| `steady.t3` | `nudge_steady_title_3` | `nudge_steady_title_unnamed_3` |
| `steady.t4` | `nudge_steady_title_4` | `nudge_steady_title_unnamed_4` |

| Key | Body | Key | Body |
|---|---|---|---|
| `steady.b1` | `nudge_not_checked_in_body` | `steady.b7` | `nudge_steady_body_7` |
| `steady.b2` | `nudge_steady_body_2` | `steady.b8` | `nudge_steady_body_8` |
| `steady.b3` | `nudge_steady_body_3` | `steady.b9` | `nudge_steady_body_9` |
| `steady.b4` | `nudge_steady_body_4` | `steady.b10` | `nudge_steady_body_10` |
| `steady.b5` | `nudge_steady_body_5` | `steady.b11` | `nudge_steady_body_11` |
| `steady.b6` | `nudge_steady_body_6` | `steady.b12` | `nudge_steady_body_12` |

### RETURNING

| Key | Title (named) | Title (unnamed) |
|---|---|---|
| `returning.t1` | `nudge_returning_title_1` | `nudge_returning_title_unnamed_1` |
| `returning.t2` | `nudge_returning_title_2` | `nudge_returning_title_unnamed_2` |
| `returning.t3` | `nudge_returning_title_3` | `nudge_returning_title_unnamed_3` |
| `returning.t4` | `nudge_returning_title_4` | `nudge_returning_title_unnamed_4` |

| Key | Body | Key | Body |
|---|---|---|---|
| `returning.b1` | `nudge_returning_body_1` | `returning.b7` | `nudge_returning_body_7` |
| `returning.b2` | `nudge_returning_body_2` | `returning.b8` | `nudge_returning_body_8` |
| `returning.b3` | `nudge_returning_body_3` | `returning.b9` | `nudge_returning_body_9` |
| `returning.b4` | `nudge_returning_body_4` | `returning.b10` | `nudge_returning_body_10` |
| `returning.b5` | `nudge_returning_body_5` | `returning.b11` | `nudge_returning_body_11` |
| `returning.b6` | `nudge_returning_body_6` | `returning.b12` | `nudge_returning_body_12` |

## 4. Picking within a pool

`NudgeVoice.pick` is run once for the titles and once for the bodies, over the habit's **shown**
events from the last 60 days (`NudgeVoice.HISTORY_MS`).

```mermaid
flowchart TD
    A[Pool of the chosen voice] --> B{Any variant never shown?}
    B -- yes --> C[Candidates = the never-shown ones]
    B -- no --> D[Candidates = the ones shown longest ago]
    C & D --> E["Pick candidates[ seed mod count ]<br/>title seed = hash(habit id) × 31 + epoch day<br/>body seed = title seed ÷ title count"]
```

What follows from that:

- **No repeat until the pool has turned.** Twelve reminders in one voice carry twelve different
  bodies, and four carry four different titles.
- **A refused post doesn't use its wording.** A refused event carries no keys, so the line
  stays never-shown and is still a candidate next time.
- **Each voice rotates on its own.** Keys are per voice (`steady.*` vs `returning.*`), so moving
  between voices neither resets nor spends the other pool.
- **The seed only breaks ties.** It's stable within a day and differs across days and habits, so two
  habits, or a fresh install, don't all open on variant 1. The title takes the seed's remainder and
  the body its quotient, so tied histories open on every title/body pairing.
- **An unreadable history** counts as empty: the seed alone picks, and the reminder still posts.
- **A day's re-rings are one showing.** They repeat the first ring's keys (`NudgeVoice.word`'s
  `todays`), so a day rung six times turns the pool by one line, exactly as a day rung once.

## 5. Worked example

One habit, "Reading", reminder at 10:00, sample id `3f6c2a9e-8d41-4b7a-9c1e-5a2b7d0e4f18`. The picks
are computed with the shipped algorithm for this id; a different id gives a different order, but
the same rules.

| Date | What happened | Last session (gap) | Voice | Title | Body |
|---|---|---|---|---|---|
| Mon 2 Nov | habit created, nothing yet | never | `NOT_STARTED` | `nudge_not_started_title_1` | `nudge_not_started_body_5` |
| Tue 3 Nov | still nothing | never | `NOT_STARTED` | `nudge_not_started_title_4` | `nudge_not_started_body_8` |
| Wed 4 Nov | checked in at 08:00, before the reminder | — | — | *no reminder* | *no reminder* |
| Thu 5 Nov | no session | 4 Nov (1 d) | `STEADY` | `nudge_steady_title_4` | `nudge_steady_body_8` |
| Fri 6 Nov | no session | 4 Nov (2 d) | `STEADY` | `nudge_steady_title_3` | `nudge_steady_body_11` |
| Sat 7 Nov | no session | 4 Nov (3 d) | `RETURNING` | `nudge_returning_title_2` | `nudge_returning_body_10` |
| Sun 8 Nov | no session | 4 Nov (4 d) | `RETURNING` | `nudge_returning_title_3` | `nudge_returning_body_1` |
| Mon 9 Nov | reminder at 10:00, re-rung as its ladder backed off, then checked in at 18:00 | 4 Nov (5 d) | `RETURNING` | `nudge_returning_title_4` | `nudge_returning_body_3` |
| Tue 10 Nov | channel turned off: post **refused**, no re-rings that day | 9 Nov (1 d) | `STEADY` | ~~`nudge_not_checked_in_title`~~ | ~~`nudge_steady_body_3`~~ |
| Wed 11 Nov | channel back on | 9 Nov (2 d) | `STEADY` | `nudge_steady_title_2` | `nudge_steady_body_4` |

Reading the example:

- **2–3 Nov**: the not-started pool, two different lines.
- **4 Nov**: a check-in before the reminder minute ends that day's reminder.
- **7 Nov**: the third empty day switches to returning. The text says nothing about the gap.
- **9 Nov**: the 10:00 ring rang again, less often each time, until the 18:00 check-in, each time
  with the same title and body, and it counts as one showing for the rotation. A check-in *after* the
  reminder doesn't change that day's text. It makes 10 Nov steady again.
- **10–11 Nov**: a refused ring ends that day's ladder, so 10 Nov rang once and never again. The
  refused `steady.t1` / `steady.b3` were never shown, so they're still candidates.
  On 11 Nov the seed picked `steady.t2` from the never-shown titles (t1, t2), and t1 is guaranteed to
  come before any steady title repeats. Steady titles t3 and t4, shown on 5–6 Nov, wait at the back.

## 6. Other cases

| Situation | What comes |
|---|---|
| Habit still owed a name | Same voice and pick, but the `…_title_unnamed_N` twin |
| Session open since an earlier day (lost day-boundary close) | Counts as that day's session for the voice; it doesn't suppress today's reminder |
| Session today, open or closed | No reminder, no voice |
| Archived habit | Never read, so nothing is sent |
| Two habits due together | Each has its own voice and rotation, and both ring in the same pass |
| Ring snoozed or tapped | The next ring comes one snooze length later, with the same title and body |
| Ring left alone (or swiped) | The gap doubles from the snooze length each time, up to an hour (`NudgeConfig.gapMs`); same title and body |
| Skip today | No more rings that day; tomorrow's first ring picks afresh |
| Another app language | Same names, from its `values-*/strings.xml` |
| The update to the record of schema 3 | Earlier reminders are not carried over: history is empty, so the pools start again from the seed; nothing else is affected |

## 7. On iOS

The rules above hold on the iPhone unchanged: the same `NudgeVoice` (voice, `HISTORY_MS`, the seed), the same frozen keys and the same 4 + 12 pools per voice. Three things differ, all from iOS planning reminders ahead instead of ringing them as they come (`docs/ios-rules.md`, rules 3 and 7):

- **Wording is picked when the ladder is planned, not at the first ring.** `HabitReminders` replans whenever app code runs (open, foreground, midnight, every check-in, check-out, Snooze and Skip today, a settings change, a background refresh) and hands `NudgePlan.planLadders` the last session day and the record's shown keys, from every device. Every ring of a habit's day carries one wording: today's rung wording if the ladder is already ringing, otherwise a fresh `NudgeVoice.word` pick.
- **Future days are planned as if no session comes first**, the only case in which their rings stay true; a session replans. So a later day's voice turns `RETURNING` as its empty days add up, and a planned wording counts as shown when its first ring fires (a replan settles fired rings into the record).
- **No ring is recorded as refused.** `HabitReminders` passes `refusedToday: false`, and a replan settles every ring whose instant has passed into the record as shown, so a ring iOS did not display (notifications turned off) still spends its wording. Section 4's refused rule is Android's alone.

The copy lives in `ios/SleevesUp/Notify/NudgeCatalog.swift` (keys to English lines) and `ios/Common/Localizable.xcstrings` (each English line as its key, with Android's translations). Unlike this page, the copy is checked: `NudgeCatalogTests` reads `NudgeCatalog.kt` and every `strings.xml` and fails on any key or line that drifts.

