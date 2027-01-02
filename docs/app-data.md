# App data

What the two apps' data layer holds and what a device does with it, column by column and case by case. The code cites its sections by number. What other pages hold is not repeated here: Android's database drawn and who reads and writes it, [`room-architecture.md`](room-architecture.md); iOS's, [`grdb-architecture.md`](grdb-architecture.md); the server as the apps see it, with links, leases, pings and compaction, [`sync-api.md`](sync-api.md). The server's contract, `docs/api.md` and `docs/platform.md`, is in the separate `sleeves-up-platform` repository.

## 1. Principles

1. **Three core entities: habits, sessions, nudges.** Everything a screen, widget, notification or CSV shows is derived from them.
2. **Nothing derived is stored.** A session's duration, a session's day, a day's total, the days counted, a nudge's state and the selection shown are computed when read ([§6](#6-derived-values)).
3. **Identity is a UUIDv7, the same on every device** ([RFC 9562](https://www.rfc-editor.org/rfc/rfc9562)). There is no local row number. Anything that names a row, from another table, another store or another device, names its `id`. A nudge is the one row with a natural identity, a habit's ring on a day, so it is keyed by that, `(habit_id, day, step)`, and has no `id`. An `id` never changes once the record holds it (the migration mints every habit's afresh, which is safe because no other device or server holds the old ids), with one exception: on joining an account, a device's unused habits can take the ids of the account's habits ([§9](#joining)).
4. **Meta is first-class but kept apart.** How and where something happened (source, device, reason) lives in `*_meta` tables, so the core tables hold no field that exists for sync's sake, and replacing the sync algorithm never changes their shape. Meta is written in the same transaction as its core row, and a failed meta write fails the whole write, so the two never disagree. One exception: `nudge_events` keeps the device on each event, since that table is itself a log of what happened where.
5. **The record is one database file.** Every synced table, the outbox that carries their changes, and sync's position in the server's log commit together. Cross-file transactions do not exist in Room or GRDB, so the outbox pattern needs one file.
6. **Local-only state is key-value**, split into stores by who may receive them in a backup ([§8](#8-local-key-value-stores)). The one exception is sync's position in the server's log, a one-row table in the record database, because it must commit with the rows it describes ([§9](#sync-position)).
7. **Both apps have the same schema**, table for table and column for column. Android is the reference; a parity test holds iOS to Android's exported schema (`RecordSchemaParityTests`). The triggers, which Room's exported schema does not hold, come from one text in `:shared` that both apps run ([§5](#types-and-formats)).
8. **The record is immutable where the product says so.** Sessions and habits are never deleted; a session's start never changes; its end is written once, and rewritten only by a sync merge ([§9](#9-sync-on-the-device)).

## 2. Naming

| Rule | Example |
|---|---|
| Tables: plural `snake_case` nouns | `habits`, `sessions`, `nudges` |
| Except the logs, named for the container | `outbox` here, `oplog` on the server |
| And a one-row table, named in the singular for what its row holds | `sync_position` |
| Meta: `<entity>_meta`, one row per row | `session_meta` |
| Append-only: `<entity>_events` | `nudge_events` |
| Primary key `id`, a lowercase UUIDv7 as text, minted by whoever creates the row | every table but `session_meta`, keyed by its session's `session_id`; `nudges`, whose key is the ring itself, `(habit_id, day, step)`; and `sync_position`, keyed by the `device_id` that wrote it |
| Local dates: ISO 8601 `YYYY-MM-DD` text, named `day` | `nudges.day` |
| References `<entity>_id`; a set of them `<entity>_ids` | `habit_id`, `device_id`; `reminders_off_habit_ids` |
| Instants `<verb>_at`, epoch ms UTC | `started_at`, `occurred_at`, never a bare `at` |
| Times of day and durations are ISO 8601 text, named for what they measure | `reminder_time` (`18:30`), `snooze_duration` (`PT15M`) |
| Enums: lowercase `snake_case` text, frozen once shipped | `checked_out`, `day_boundary` |
| No booleans where a state can grow | `status` rather than `archived` |
| Key-value keys follow the same rules; the store's name does the grouping | `selected_habit_id`, `pending_sign_in_email` |
| One word per concept, one concept per word | `account`, never `user`; `start_source`, never a channel; a `nudge` is one ring of a habit reminder, and a `session_reminder` is "Still checked in?"; a `change_set`, never a payload; the `anchor`, never a known position; account deletion, never removal, which is a device's |

## 3. Stores

| Store | Android | iOS | Holds | Synced | Travels in backup |
|---|---|---|---|---|---|
| **Record database** | Room, `record.sqlite` | GRDB, `record.sqlite` in the app group container (the widget reads it read-only) | `habits`, `sessions`, `session_meta`, `nudges`, `nudge_events`, `outbox`, `sync_position` | yes, all but `outbox` and `sync_position` | yes |
| **`settings`** | A prefs file | A UserDefaults suite in the app group | the stored selection; on iOS, the habits whose reminders are off | no | yes |
| **`onboarding`** | A prefs file | A file in Application Support marked `isExcludedFromBackup` (UserDefaults is always backed up) | one-time prompts already raised | no | never ([§8](#onboarding-the-prompts-this-device-has-raised)) |
| **`device`** | A prefs file, the token sealed under a Keystore key | A file marked `isExcludedFromBackup`, the token in the Keychain (`ThisDeviceOnly`) | this install's identity, the account, sync's bookkeeping | no | never |
| **Reminder plan** (iOS only) | — | GRDB, `reminder-plan.sqlite`, excluded from backup | the notification requests planned ahead, each with its nudge key and wording; the plan's cut | no | never |

**iOS's reminder plan is not the record.** iOS hands a habit's coming rings to the system ahead of time. Which requests are pending is this device's scheduling state and never syncs. Each planned ring stores its nudge key, `habit_id`, `day` and `step`, so settling writes the key Android would: once its time has passed, the next time the app runs it records the ring as a `nudges` row and a `shown` event, and those sync like Android's ([§10](#10-platform-differences)).

## 4. The record schema

The tables and their links are drawn in [`room-architecture.md`](room-architecture.md#the-record). `outbox` and `sync_position` link to no table on purpose: the outbox holds copies, not references, and the position names the server's log ([§9](#9-sync-on-the-device)).

### `habits`

| Column | Type | Null | Rules |
|---|---|---|---|
| `id` | TEXT | no | Primary key. UUIDv7, minted when the habit is created. |
| `name` | TEXT | yes | Null means the habit is owed a name (the seed habit before the naming step). Stored trimmed; at most 16 code points when typed; unique, ignoring case, among active habits. The same comparison is the key that matches a joining device's unused habits to the account's ([§9](#joining)). |
| `status` | TEXT | no | `active` or `archived`. Default `active`. |
| `reminder_time` | TEXT | no | The local time of day the reminder rings, as ISO 8601 `HH:MM`: 24-hour, zero-padded, no seconds, no offset (`18:30`). Written only through `LocalTime`'s ISO format, never a locale formatter, so the digits are always Latin. Zero-padding makes text order time order. Unique among active habits (the scheduling rule; a merge can break it, and the existing clash rule then moves one habit a minute, with `LocalTime` arithmetic). |
| `snooze_duration` | TEXT | no | The snooze length as an ISO 8601 duration (`PT15M`), one of the snooze choices (`NudgeConfig`). Written only through `Duration.toIsoString()`, which picks one spelling (`PT1H`, never `PT60M`); read with `Duration.parseIsoString()`, and compared as parsed values, never as text. |
| `created_at` | INTEGER | no | Instant. With `id`, the order every device shares for the clash rule. |
| `updated_at` | INTEGER | no | Instant of the last edit; equals `created_at` until one. A save that changes nothing leaves it alone, since it also decides whether today's reminder was in force at its minute (`docs/invariants.md`, Reminders). |

- **Never deleted.** Archiving is the only removal. A trigger refuses a `DELETE`.
- **An edit writes the whole row.** The Edit dialog holds every field, so there is no partial update to merge.
- **No `account_id`.** The whole file belongs to the account in `device.account_id` once setup completes, or to nobody before; the column would hold one value forever.
- **No reminders on/off.** iOS's per-habit switch is this device's choice, kept in `settings.reminders_off_habit_ids` ([§8](#settings-backed-up-with-the-record)); Android's is the habit's channel, in system settings. Neither belongs to the habit, so the row holds neither, and no field exists for one platform's sake.
- **No channel id.** Android derives it from `id` for every habit, the channel prefix plus `id` (`nudge_h_<id>`), so when a habit's `id` changes (joining, [§9](#joining)), its reminders move to the new id's channel. **The channel reconcile deletes every habit reminder channel that is not a current active habit's**, read from the channels the system holds, so a channel left under an old id goes without anyone keeping the old id. It never syncs; iOS has no channels.
- **Time values are standard text.** SQLite has no time or duration type, so both are TEXT in their ISO 8601 forms; `:shared` parses them for both apps (Foundation has no ISO 8601 duration parser).

### `sessions`

| Column | Type | Null | Rules |
|---|---|---|---|
| `id` | TEXT | no | Primary key. UUIDv7 minted at check-in. |
| `habit_id` | TEXT | no | References `habits.id`. |
| `started_at` | INTEGER | no | Instant of check-in. Never changes after insert. |
| `ended_at` | INTEGER | yes | Instant of the end; null while open. `ended_at >= started_at`: a write clamps an end that a changed clock puts before the start to `started_at`, a zero duration. |
| `time_zone` | TEXT | no | IANA zone id the OS reported at check-in (`Asia/Dubai`, never an offset). Fixes the session's day and its midnight. |

- **At most one open session across all habits.** A trigger refuses a second row with a null `ended_at` (a backstop under the repository's lock, [§5](#invariants)).
- **Never deleted; the start never changes.** Triggers refuse a `DELETE` and an update of `started_at`, `habit_id` or `time_zone`.
- **The end is written once**, open to closed, guarded in the statement (`WHERE ended_at IS NULL`). The one rewrite of a closed end is a sync merge settling two closes made apart ([§9](#9-sync-on-the-device)).

### `session_meta`

One row per session, inserted with it and updated with its end, in the same transaction.

| Column | Type | Null | Values and rules |
|---|---|---|---|
| `session_id` | TEXT | no | Primary key; references `sessions.id`. |
| `start_source` | TEXT | yes | `in_app`, `widget`, `nudge`. Null only on a session recorded before this table existed. |
| `start_device_id` | TEXT | yes | `device.device_id` of the device that checked in. `device_id` is minted at first launch, so this is null only on a session recorded before this table existed. |
| `end_reason` | TEXT | yes | `checked_out`, `day_boundary`, `handover`. Null exactly while the session is open. |
| `end_source` | TEXT | yes | `in_app`, `widget`, `timer_notification`, `session_reminder`. Set only when `end_reason` is `checked_out`, and null on a legacy row whose close predates the column. |
| `end_device_id` | TEXT | yes | The device that wrote the end; null for a close the merge derived (`handover`, or a `day_boundary` written while applying a merge). |

- **`widget`** covers every door outside the app: the home-screen widget, the Quick Settings tile, iOS's Control Center control. Product rules record them as one.
- **`nudge`** is a check-in that began from a habit reminder's tap: the presence gate carries where the check-in began.
- **`end_reason`** says *why* a session ended and **`end_source`** *which control* ended it. Together they are the CSV's `ClosedBy`.
  - `checked_out`: the user passed the gate and checked out.
  - `day_boundary`: the session reached its own midnight, in `time_zone`, still open.
  - `handover`: two devices each checked in while unable to reach the server; when they synced, the merge closed the earlier session at the later one's start ([§9](#9-sync-on-the-device)). It is not a check-out made on another device: that is `checked_out`, with an `end_device_id` that differs from `start_device_id`.

### `nudges`

One row per reminder ring, as the reminder schedule (the ladder) defines it. Written once, by the dispatcher on Android and by settling the reminder plan on iOS ([§10](#10-platform-differences)), and never updated (a trigger refuses it); deleted only by the retention prune and by joining ([§9](#joining)). **The key is the ring itself**, `(habit_id, day, step)`: two devices ringing the same reminder write the same key, so a merge holds one row, not two contradicting ones. No hash and no id stands in for it, so no two rings can collide. The key is all two devices must agree on: `due_at` is worked out from the habit's settings, the day and the ring's answers as the writing device knew them, so a device behind on sync (not yet holding a reminder-time edit or another device's snooze) can work out a different one. The first copy wins and the other is dropped; only retention reads `due_at` (the prune, and the drop on apply), and the ladder reads events, so that loses nothing.

| Column | Type | Null | Rules |
|---|---|---|---|
| `habit_id` | TEXT | no | Primary key with `day` and `step`. References `habits.id`. |
| `day` | TEXT | no | The local date the ring belongs to, ISO 8601 `YYYY-MM-DD`, in the ringing device's zone. |
| `step` | INTEGER | no | 0 for the day's first ring, then 1, 2… for each re-ring. |
| `due_at` | INTEGER | no | Instant the ladder made this ring due. |

- **`day` is stored, not derived.** It is the date in the ringing device's zone, and that zone is kept nowhere, so it cannot be worked out from `due_at` again; it is part of what the ring is. Two devices in different zones on one account can name the day differently around midnight and so write two rows; that edge is accepted as rare.
- **A day's rings are read by key**: `WHERE habit_id = ? AND day = ?`, through the primary key.
- **No kind column.** `Nudge` has one value (`NOT_CHECKED_IN`); a second kind adds the column.
- **No wording here.** What a ring said is a fact about the device that showed it, so it is on that device's `shown` event. Wording is chosen deterministically ([`nudge-voices.md`](nudge-voices.md)), so devices that are up to date pick the same words. A device behind on sync can pick different ones, and its `shown` event records what it really displayed. The tie-break seed is the habit id's `String.hashCode()` folded with the day (`NudgeVoice.seedFor`). Kotlin does not formally promise the same hash on the JVM and on Kotlin/Native, so `NudgeVoiceTest` pins its value for a known id and day, and runs on the JVM and on an iOS simulator in CI: a platform that hashed differently fails that test.

### `nudge_events`

Append-only: what happened to a nudge. **Each event has one author**: the device it happened on, which writes it once; every other device only copies it. So a ring shown on two devices holds two `shown` events, one per device, both true, and the minted `id` is all that keeps a copy from being inserted twice. Contrast `nudges`, where two devices write the same fact and need the natural key to land on one row.

| Column | Type | Null | Values and rules |
|---|---|---|---|
| `id` | TEXT | no | Primary key, UUIDv7. |
| `habit_id`, `day`, `step` | TEXT, TEXT, INTEGER | no | Together, the nudge it happened to: they reference `nudges`' key. |
| `kind` | TEXT | no | `shown` (reached the tray), `refused` (the system refused the post; ends the habit's ladder for the day on that device alone), `snoozed` (Snooze), `skipped` (Skip today; ends the habit's ladder for the day), `tapped` (the ring or its Check In opened the presence gate; the ladder reads it as a snooze). |
| `device_id` | TEXT | no | The device it happened on; every event is written after `device_id` exists. Kept on the event rather than in a meta table: this table is itself a log of what happened where. |
| `title_key` | TEXT | yes | `NudgeCatalog` key of the title this device displayed. Set on `shown` only, null on every other kind. |
| `body_key` | TEXT | yes | `NudgeCatalog` key of the body this device displayed. Set on `shown` only, null on every other kind. |
| `occurred_at` | INTEGER | no | Instant. |

- **Nothing updates an event** (a trigger refuses it), and only two writes delete one: the retention prune ([§4](#retention)) and joining, for a habit about to take an account habit's id ([§9](#joining)).
- **A refusal counts only on the device it happened on.** The ring reached nobody, so every other device's ladder reads the day without it: it ends nothing there, starts no back-off and takes no step (`NudgeRecord.heardOn`).
- **The wording rotation reads `shown` events**: every device's, over the last 60 days.
- **`tapped` counts as a snooze until a check-in.** A tap opens the gate; it checks nothing in. If the gate passes, the session records it (`start_source` `nudge`) and the day is Done, which outranks every event. If the gate is abandoned, no session is written, and the ladder rings again one snooze length after the tap, rather than over the gate or wherever its backoff falls. The tap is recorded because it is the one moment the app reliably sees: an abandoned gate can end with the process killed, writing nothing. It stays its own kind, not `snoozed`, so the record never says Snooze when the user did not press it.
- **No `dismissed`.** A swipe or Clear all runs no code on either platform (Android sets no delete intent on a reminder; iOS leaves out `.customDismissAction`), so the ladder reads it as a ring left alone and keeps backing off. Recording one would need a rule for what a swipe does to the ladder, a product decision.
- **A nudge's state** is the latest of its events, from every device, read with the record ([§6](#6-derived-values)). Neither the dispatcher nor the worker writes a state.
- **A ring answered on another device leaves this device's tray.** Every device rings on its own, so one ring can be posted on several. Applying a pulled page clears, from this device's tray, each posted ring whose habit's reminder day is no longer ringing: the ring was snoozed, skipped or tapped anywhere, or the habit was checked into today. Android cancels the notification; iOS removes the delivered notification by the ring's key and redoes the plan. Clearing writes no event, since the answer is already recorded on the device that gave it. A ring answered on this device is cleared by the answer itself.
- **Writers:** the dispatcher (`shown`, `refused`) on Android, settling the reminder plan (`shown`) on iOS, the response receiver (`snoozed`, `skipped`), a tap or its Check In (`tapped`). The hourly worker runs the dispatcher's pass and the prune; it records nothing of its own.
- **An answer names its nudge by the key.** Every posted ring carries `habit_id`, `day` and `step`: Android in its tap and response intents, iOS in the request's `userInfo`. On iOS an answer can come before the ring is settled, so answering settles that ring in the same transaction, and the event's nudge exists at commit.

### Retention

Nudges older than the wording history (60 days, `NudgeVoice.HISTORY_MS`) and their events are pruned on each device (Android's hourly worker, iOS's replan). A prune writes no outbox entry: every device prunes the same window itself, and the server drops them at compaction. Pulled rows already past the window are dropped on apply ([§9](#merge-rules-per-table)).

## 5. Integrity

### Invariants

| Invariant | Held by |
|---|---|
| One open session across all habits | The repository's lock on this device; the `sessions_one_open` trigger; the server lease across devices; the merge's handover for two offline check-ins |
| Sessions never deleted; a session's start never changes | No delete in any DAO; the `sessions_no_delete` and `sessions_start_fixed` triggers |
| A session's end written once | The `WHERE ended_at IS NULL` guard; only the merge's restamp rewrites a closed end |
| Habits never deleted | No delete in any DAO; the `habits_no_delete` trigger |
| Nudges and events never updated | No update in any DAO; the `nudges_no_update` and `nudge_events_no_update` triggers |
| One sync position, written by this install | The `sync_position_one_row` trigger; the open check deletes a row another install wrote ([§9](#sync-position)) |
| Every session has its meta, and they agree | The same transaction, and so the same outbox entry, which the receiving device applies in one transaction |
| Active habits have unique names and reminder times | `HabitRules` and the clash rule, in code. A save reads the active habits from the record, checks the name and time, and writes, in one transaction, so two saves landing together cannot both pass the check. A merge may break either. The clash rule repairs the time. A joining device's unused habits are folded into the account's by name ([§9](#joining)); a habit with sessions cannot be, so two active habits with one name can remain, and the user renames or archives one. Not an index, since a unique index would refuse the merge that has to happen first. |
| Two devices ringing one reminder write one nudge | The nudge's key, `(habit_id, day, step)` |
| A row is never orphaned | Deferred foreign keys |
| Every value has its column's type and format | Typed code, strict decoding both ways, and the validation triggers ([§5](#types-and-formats)) |

### Types and formats

**SQLite enforces no column type.** A declared type is only an affinity: an `INTEGER` column stores `'abc'` as text, and a `TEXT` column takes any text, so nothing in a table's declaration stops a `day` of `2025-2-1` or a `due_at` that is not a number. Every type and format is held by three guards on the devices, each catching what the one before misses; the server, by design, is not one.

1. **Typed code.** No raw string reaches a DAO or a GRDB record for a column with a format. `day` is a `LocalDate`, `reminder_time` a `LocalTime`, `snooze_duration` a `Duration`, every id a UUID type, every instant an integer, every enum its frozen key. One converter per type turns it into text, in `:shared`, so both apps write the same spelling (`LocalDate.toString()` is always ISO with Latin digits). A DAO parameter for a formatted column is never a `String`.
2. **Strict decoding, both ways.** `RecordCodec` parses every field of a change set into its type: `LocalDate.parse`, a UUID with its version checked, an enum by its key, an integer only where one is expected. A pulled entry that fails is not applied: the device keeps `applied_seq` short of it, writes `last_sync_problem` and stops, as it does for a newer schema version, and never skips it. The writing device runs the same check on each change set before writing it to the outbox, so a bad one fails the local transaction instead of reaching the log.
3. **Triggers in the database.** A `BEFORE INSERT` and a `BEFORE UPDATE` trigger on each table (on `nudges`, `nudge_events` and `outbox`, which are never updated, the insert one alone: the first two are refused every update by their invariant triggers, and an outbox entry is only inserted and deleted) abort a row that breaks a rule below, inside the transaction that tried to write it. This is the only guard that covers what never passes through sync: the free app's whole record, Android's migration, and iOS's own Swift converters.

| Columns | Rule, in SQL |
|---|---|
| Every `INTEGER` column | `typeof(x) = 'integer'` |
| Every id: `habits.id`, `sessions.id` and `habit_id`, `session_meta.session_id` and both device ids, `nudges.habit_id`, `nudge_events.id`, `habit_id` and `device_id`, `outbox.id`, `sync_position.device_id` and `anchor_id` | A lowercase UUIDv7: `x GLOB` eight, four, `7` and three, `[89ab]` and three, then twelve of `[0-9a-f]`, joined by `-` |
| `nudges.day`, `nudge_events.day` | `date(x) IS x`, which refuses `2025-02-30` (SQLite rolls it to `2025-03-02`), `2025-13-01`, `2025-2-1` and `20251221` |
| `habits.reminder_time` | `time(x) IS x \|\| ':00' AND x < '24'`: `HH:MM`, zero-padded, a real time |
| `habits.snooze_duration` | `IN ('PT10M', 'PT15M', 'PT20M', 'PT30M', 'PT45M')`, the snooze choices (`NudgeConfig`) as `toIsoString()` spells them |
| `habits.status`, `session_meta.start_source`, `end_reason`, `end_source`, `nudge_events.kind` | `IN` the column's values, as its table lists them |
| `habits.name` | Null, or not empty |
| `sessions.time_zone` | Not empty. Whether it names a real IANA zone is checked by decoding, since SQL holds no zone list |
| `sessions.ended_at` | Null, or not before `started_at` |
| `nudge_events.title_key`, `body_key` | Null unless `kind` is `shown` |

A nullable column passes when null. The triggers' SQL is `RecordSchema`, in `:shared`.

- **Why triggers, not `CHECK` or `STRICT`.** Room cannot declare a `CHECK` constraint or a `STRICT` table on an entity, so a fresh install, whose tables Room creates from its entities, would get neither; and changing a `CHECK` means rebuilding the table. `STRICT` needs SQLite 3.37, and Android 12, the minimum, ships 3.32; even `STRICT` converts `'5'` to 5 and checks no format, so the formats would still need triggers.
- **A new enum value** drops and recreates its table's triggers in the migration that adds it. That migration bumps the record schema version, so a device that has not updated stops at the first entry carrying the value rather than failing on it.
- **Tested on both platforms.** For each rule, a test writes one row that breaks it and expects the abort. Shared fixtures of valid and invalid change sets run through `RecordCodec` on the JVM and on iOS.

**Not the server.** It never reads the record, so it checks no entry and no snapshot: validating would mean parsing every change set and would close the door to end-to-end encryption. Guard 2 on the writing device is the last check before the log, and it runs the same decoder every receiving device runs, so an entry it accepts, every device on that schema version accepts. What slips past it stops the other devices at that entry until a release that reads it ships, or an operator removes it.

## 6. Derived values

Computed in `:shared` where both apps need them; none is stored.

| Value | Derived from |
|---|---|
| A session's **duration** | `ended_at − started_at`, closed sessions only. Nothing is ever subtracted. |
| A session's **day** | The local date of `started_at` in the session's `time_zone`. |
| A session's **midnight** (the day boundary) | The start of the day after its day, in its `time_zone`. |
| A day's **net time** for a habit | The sum of the durations of that habit's closed sessions whose day is that day. Open sessions are excluded. |
| A **counted day** | A day on which the habit has a session. No target, no tier. The days without one stop at the habit's archive (`ConsistencyStats.countedThroughArchived`), read as `updated_at` while `status` is `archived`. |
| A habit's **tracking start** | The earliest day of its sessions, open ones included. |
| A day's **closes by source** (Reports, CSV) | `session_meta.end_reason` and `end_source` of that day's closed sessions. |
| A habit **owed a name** | `name IS NULL`. |
| The **selection shown** | The open session's habit if one is open; else `settings.selected_habit_id` if that habit is active; else the first active habit in shared order (`created_at`, `id`). With none active, the archived habit the stored selection names, else the one last written, for its record alone. |
| A nudge's **state** | Its latest event from any device, by `occurred_at`, then `id`. |
| A habit's **wording history** (the rotation's input) | The keys on its nudges' `shown` events over the last 60 days, from every device. |
| A habit's **reminder day** (Done, Skipped, Refused, Held, Ringing…) | The habit's nudges whose `day` is today, their events and the habit's sessions, by `NudgeDay`'s rules. |
| An iOS habit's **reminders on** | Its `id` is not in `settings.reminders_off_habit_ids`. |

**Reading by day without a stored day.** A habit's sessions for the local days D1 to D2 are read through the `(habit_id, started_at)` index over a window widened by the largest zone offsets, from D1's start at UTC+14 to the end of D2 at UTC−12, and then kept or dropped by their derived day. Day totals are summed from those rows. A habit's record is small (one row per session), so the read stays cheap.

## 7. Writes

Every write is one transaction. While sync is on, it also writes **one outbox entry** holding every row it wrote; the last column lists the tables in that entry.

| Operation | Precondition | Rows written | Outbox |
|---|---|---|---|
| **Check in** | The gate passed. No session open (repository lock, then the trigger). With sync on, the lease asked first ([§9](#9-sync-on-the-device)). | `sessions` insert (open); `session_meta` insert (`start_source`, `start_device_id`) | `sessions`, `session_meta` |
| **Check out** | The gate passed. The session is open. With sync on and the session checked in on another device, the close is pushed first and committed only once confirmed, with no outbox entry ([§9](#the-lease)). | `sessions.ended_at` = now, or `started_at` if a changed clock reads earlier, where still null; `session_meta` end fields (`checked_out`, source, device) | `sessions`, `session_meta` |
| **Day boundary** | The open session's midnight has passed. | `ended_at` = its midnight; `end_reason` `day_boundary`, `end_device_id` this device | `sessions`, `session_meta` |
| **Create, edit, archive, restore a habit** | Name and reminder rules (`HabitRules`, the clash rule) | `habits` whole row, `updated_at` = now | `habits` |
| **Ring a nudge** | Android: the ladder says ring. iOS: a planned ring's time has passed, found when code next runs. | `nudges` insert, ignored if the key exists; `nudge_events` `shown`, or on Android `refused` | `nudges` (when inserted), `nudge_events` |
| **Answer a nudge** | The ring's key, carried by the notification | `nudge_events` `snoozed`, `skipped` or `tapped`; on iOS, first the ring's `nudges` row and `shown` event if it is not yet settled | `nudge_events` (and `nudges` when settled here) |
| **Select a habit** | Not locked by an open session of another habit | `settings.selected_habit_id` only | none |
| **Turn a habit's reminders off or on** (iOS) | — | `settings.reminders_off_habit_ids` only; the plan is redone | none |
| **Prune old reminders** | Past the 60-day window ([§4](#retention)) | `nudges` and their `nudge_events` deleted | none |
| **Join an account** | Setup's transaction ([§9](#setup)) | Matched habits' nudges and events deleted, then the habit takes the account habit's `id` and fields; the downloaded rows applied; `sync_position` inserted | this record's rows, as setup splits them |
| **Set up an account with no record** | The snapshot upload accepted ([§9](#setup)) | `sync_position` inserted | the rows written since the uploaded record was read, if any |
| **Apply a pulled page** | — | Rows as the merge rules decide ([§9](#9-sync-on-the-device)); `sync_position` moved. Then posted rings answered elsewhere leave the tray ([`nudge_events`](#nudge_events)) | none |
| **Confirm a push** | The server returned each entry's `seq` | The confirmed `outbox` entries deleted; `sync_position`'s anchor moved | none |
| **Rejoin after a server restore** | `log_diverged` ([§9](#rejoining-after-a-server-restore)) | The downloaded rows applied; `sync_position` replaced whole, even with a lower position | this record's sessions and nudges, and its habits the server lacks or holds older |
| **Forget the account** | `signed_out`, or Cancel ([§9](#leaving)) | `sync_position` deleted; `outbox` emptied | none |
| **Open check** | Every open of the record | A `sync_position` row another install wrote deleted; the `outbox` emptied when no row is left ([§9](#sync-position)) | none |

Side effects (alarms, the service, notification channels, the widget, the reminder pass) follow the committed write (`SessionActions` and `HabitFollower` on Android).

## 8. Local key-value stores

Backup rules apply per file, so each store is one file with one policy.

### `settings`: backed up with the record

| Key | Type | Holds |
|---|---|---|
| `selected_habit_id` | string, UUIDv7 | The habit last chosen in the switcher or by a tap. A hint: what is shown is derived ([§6](#6-derived-values)). Absent until something is chosen, and then read as the first active habit (`HabitWrites`). |
| `reminders_off_habit_ids` | set of strings, UUIDv7 | iOS only: the habits whose reminders the user turned off in the habit's editor on this iPhone (iOS rule 1). Absent means on. A choice of this device, not of the habit, as Android's per-habit channel is: it never syncs, so another iPhone or iPad on the account keeps its own, and an Android device keeps ringing until its channel is muted. Backed up with the record, so a restore keeps it. A habit with its reminders off still holds its reminder minute, so turning them back on never lands on another habit's. An id naming no habit is ignored. |

Both keys name habits, so both are rewritten wherever a habit's `id` changes, on joining ([§9](#joining)).

### `onboarding`: the prompts this device has raised

The tour seen, the camera disclosure seen, notifications asked, the widget page shown, the update last offered (`SeenPrompts`). **Never backed up or transferred, on either platform.** Each key says what this device has been shown, and a restore carries no permission grants: a restored "notifications asked" would suppress the ask and leave every notification silent, and a restored "camera disclosure seen" would skip the disclosure before the camera is asked for again. Without the store, a restored or transferred install shows the tour and the widget page once more; the naming step is still skipped, since it reads `name IS NULL` from the restored habits.

### `device`: never leaves this install

| Key | Type | Holds |
|---|---|---|
| `device_id` | string, UUIDv7 | This install's identity to the server and in `*_meta`. Minted at first launch; survives sign-out, never a reinstall. Not a secret, so kept in this store's file on both platforms, never in the Keychain: the file is removed with the app. |
| `account_id` | string, UUIDv7 | The signed-in account, stored at sign-in: a purchase made signed in carries it, one made before has no account to carry (Play's `obfuscatedAccountId`, Apple's `appAccountToken`). The record database is that account's record once setup completes ([§9](#setup)). |
| `auth_token` | string | The server's bearer token. Android: sealed under a Keystore key. iOS: a Keychain item. |
| `pending_sign_in_email` | string | The address a sign-in code was last sent to, so the code step survives the app being closed while the user reads their mail. Removed at sign-in and when setup is cancelled. Every other step of an unfinished setup is worked out, not stored ([§9](#setup)). |
| `signed_in_email` | string | The address this device signed in with, stored at sign-in for the Sync screen's "Signed in as": the server never says it. |
| `lease_session_id` | string, UUIDv7 | The session this device was last granted the lease for. A note, not the lease: compared with the open session to know whether to ask again ([§9](#the-lease)). |
| `sync_links` | string, JSON | The root's and the account's links as last read, kept as [`sync-api.md`](sync-api.md#following-links) says. Never the source of `sync:latest-snapshot`, which names one snapshot and goes stale with every new one: a device reads the account just before following it. |
| `deletion_due_at` | integer, instant | The account's pending deletion's `due_at`, as last read from the account; removed when the account shows none. Kept so a device that then meets `signed_out` can tell the user the account was deleted ([Leaving](#leaving)). |
| `last_synced_at` | integer, instant | When a round last succeeded, for the Sync screen. |
| `last_sync_problem` | string | Why the last round failed, as a stable code (`no_network`, `server_failure`, `rate_limited`, `client_error`, `snapshot_too_large`, `undecodable_entry`, `update_needed`, `not_entitled`, `signed_out`, `account_deleted`…), never words: the Sync screen words it. `signed_out` and `account_deleted` alone outlive the account they came from ([Leaving](#leaving)). Removed by the next success. |
| `guest_purchase_status` | string | How a purchase made here while signed out stands: `pending` while it is still being paid for, `paid` until it is first sent to an account, `duplicate` once the account signed in to had already paid, until the note saying so is dismissed. Absent is no proof that there is none, since a reinstall removes it: the store is asked for that. It belongs to the store account, so it outlives the sync account ([§9](#setup)). |

Android's timer notification and session reminders keep their own cache, `checkin_timer_prefs`, which never travels either.

**Failures the app carried on from** are in a file of their own, never backed up: Android's `failures.log` in `noBackupFilesDir` (`Diagnostics`), iOS's `failures.plist` (`FailureStore`), and beside the record `widget-failures.log`, which only iOS's widget extension writes (`WidgetFailures`), so no file has two writing processes. Each is the shared `FailureLog`'s text: the last 200 different failures (the widget's 50 lines), each when it last happened, how many times, the place in the code, the error's type and its code. It never holds an error's message, so nothing of the user's. The feedback email shows the newest 20 and is the only reader.

`device_id` and `auth_token` must never be copied: two installs holding one device id would look like one device to every other device's merge.

**A reinstall is a new device, on iOS too.** `device_id` goes with the app's files, so a reinstall mints a new one on both platforms. The token needs one step more on iOS: Keychain items outlive the app's deletion, so a reinstalled iPhone could find its previous install's `auth_token` and come back signed in on an empty record. So at launch, a `device` store without `device_id` is a fresh install: the app removes any Keychain token before anything reads it, then mints the id. An erase-and-restore onto the same iPhone takes the same path, since this store is excluded from backup. Android needs no such step: the token's Keystore key is deleted with the app, so leftover sealed bytes could never be opened.

**Unverified: whether a direct iPhone-to-iPhone transfer leaves the `device` file behind.** `isExcludedFromBackup` is documented for iCloud and computer backups; whether Quick Start's direct transfer honours it is unchecked. If the file travels, the new iPhone carries the old one's `device_id`, two installs look like one device to every merge, and the open check cannot tell, since the ids match. Should a device show that, `device_id` is minted alongside a Keychain item marked `ThisDeviceOnly`, which Apple documents as never moving to another device, and a `device` file without that item is treated as a fresh install: the id is minted again and the token removed. The `onboarding` file's claim to stay behind rests on the same check.

## 9. Sync on the device

What the server offers, and how a device finds it, is in [`sync-api.md`](sync-api.md).

### The outbox

The local changes not yet acknowledged by the server, written in the same transaction as the change they carry (the outbox pattern). **One entry is one local transaction**: its `change_set` holds every row that transaction wrote, from any table.

| Column | Type | Null | Rules |
|---|---|---|---|
| `id` | TEXT | no | Primary key: the entry's UUIDv7. Makes a replayed push harmless. |
| `change_set` | TEXT | no | The change set as JSON, keyed by table, each holding the full rows the transaction wrote (`RecordCodec`). Self-describing: nothing outside it says what it holds. |
| `record_schema_version` | INTEGER | no | The record schema version of the writer. |

- **Example.** A check-out writes one entry: `{"sessions": [ {…S1, ended…} ], "session_meta": [ {…S1's end…} ]}`. A nudge ring: `{"nudges": [ … ], "nudge_events": [ {…shown…} ]}`. A habit edit: `{"habits": [ … ]}`.
- **Rows are whole, never diffs.** Two entries for one row each carry its full state at their moment.
- **A receiving device applies an entry in one transaction**, so it replays exactly what the sending device committed: a session never arrives without its meta, a nudge never without its `shown` event.
- Read oldest first (UUIDv7 sorts by time, so the id's own time is the entry's creation and no `created_at` repeats it); deleted when the server confirms the entry.
- **Written only while sync is on.** Before setup the record has no outbox entries. **At open, unless `sync_position` holds this install's row, the outbox is emptied** ([Sync position](#sync-position)): the record file, outbox and all, travels in a backup and a device transfer, so a restored install can hold another install's unsent entries, and pushing them at its setup could put old habit copies after other devices' edits. Setup sends the record as a snapshot when the account has none, or as outbox entries when it does ([§9](#setup)).
- **An entry's change set is at most 160 KiB**. An ordinary transaction is far smaller; only setup's push of a whole record is split across entries, never between rows that apply together ([§9](#setup)).
- Applying a change pulled from the server writes no outbox entry.

### Sync position

Where this device stands in the server's log: one row, in the record database, so it commits in the same transaction as the rows a page or setup writes and the outbox entries a push confirms. A crash can never leave the position ahead of or behind the rows.

| Column | Type | Null | Rules |
|---|---|---|---|
| `device_id` | TEXT | no | Primary key: the `device_id` of the install that wrote the row. |
| `applied_seq` | INTEGER | no | The log position this device has applied through. |
| `anchor_seq` | INTEGER | no | **The anchor**: the newest log position this device knows the server holds, the position the server must still hold for the restore check on every push, pull and snapshot upload to pass. Moved by every confirmed push and every applied page. **It only moves forward** within one history of the log: a write that would set an older position keeps the row as it is, since a check-out's push and a round's push confirm separately and can commit in either order. The one exception is the rejoin, which replaces the whole row, since it starts the device on a restored server's history, where the right position is usually lower ([Rejoining](#rejoining-after-a-server-restore)). |
| `anchor_id` | TEXT | no | The id of what holds `anchor_seq`: the entry's `entry_id`, or, at a position only a snapshot covers, the snapshot's `snapshot_id`. Sent with `anchor_seq` on every push, pull and snapshot upload, so the server can say whether it still holds that position ([Rejoining](#rejoining-after-a-server-restore)). |

- **Sync is on when the row is this install's.** Setup's transaction inserts it, or setup's snapshot upload is followed by its insert; until then no round runs and the outbox stays empty. Forgetting the account deletes it and empties the outbox in one transaction.
- **The open check.** The record file travels in a backup and a device transfer; the `device` store, which holds `device_id`, does not. So at open, before anything reads the record, one transaction deletes a row whose `device_id` is not this install's and empties the outbox when no row is left. A restored install then reads as not set up, and resumes setup by the facts it holds ([Setup](#setup)).
- **Never synced, never in an outbox entry.**

### A round

A round runs when the app comes to the foreground, after a local write that wrote an outbox entry, and when the platform's own prompt comes ([Pings](sync-api.md#pings)). **One at a time**: a trigger that comes while a round runs marks one more round to follow it, so triggers never stack.

1. **Push.** Send the outbox oldest first, in pages, each with `anchor_seq` and `anchor_id`; in one transaction, delete the entries the server confirms and move the anchor to the newest one. A push whose answer was lost is sent again; the entry id makes the second one a no-op.
2. **Pull.** Fetch the log after `sync_position.applied_seq`, apply each page in one transaction (each entry's rows by their table, with the rules below), and move `applied_seq`, and the anchor to the page's last entry, in the same transaction, as `sync_position`'s row. Each pull also sends the anchor. **Entries this device wrote are applied like any other, except their habits**: this device already holds those copies or newer ones, and habits are the one order-sensitive rule. Their sessions, nudges and events go through order-free rules, so applying them is a no-op unless this device never committed them, as when a check-out's push lost its answer ([The lease](#the-lease)).
3. **Side effects**, after each committed page: re-arm alarms for a session opened or closed, apply habit changes to channels and reminders, clear reminders answered on another device, redraw the widget.
4. **Snapshot.** When a push reply asked for one and the outbox is now empty, upload the record as of `applied_seq`, with the anchor, which the server checks as on a push. A `snapshot_stale` refusal means another device uploaded first; the upload is dropped.

A refusal or a stop ends the round where it happens, and `last_sync_problem` records it; nothing already committed is undone.

| Cause | Where | What the device does |
|---|---|---|
| Unreachable, or a server failure | Any request | Stops; the next trigger retries. An unsent entry stays in the outbox |
| `signed_out` | Any request | Forgets the account ([Leaving](#leaving)) |
| `not_entitled` | Any request | Pauses rounds and records `not_entitled`. On a device that was set up, the Sync screen says the purchase is no longer valid (refunded or revoked by the store) and then offers the purchase step; on one never entitled, it shows the purchase step alone. The outbox keeps filling. Rounds resume once an account read shows `entitlement` other than `none`: the read at each launch, or the account a purchase's reply carries |
| `update_needed` | Any request | Pauses rounds and asks for an update. Rounds resume on the next account read, at each launch, and stop again while the build is still too old |
| `rate_limited` | Any request | Stops as if unreachable, and holds the next round for the time the refusal's `Retry-After` gives. The outbox is kept. Catching up and rejoining make many calls, so a busy device can meet it |
| `too_large` | Push | Splits the page and sends again; a single entry never exceeds the limit, since the outbox caps each at 160 KiB |
| `too_large` | Snapshot upload | The record is past the snapshot cap: drops the upload, records `snapshot_too_large`, and uploads no snapshot again until the app restarts. Sync carries on; compaction waits for a release that raises the cap |
| `upload_incomplete` | Snapshot upload | Sends its parts and stores again, once in the round; a second one stops the round as if unreachable |
| `bad_request` | Any request | A client bug: stops, records `client_error` and keeps the outbox. The next trigger tries again, but the round never loops on it within itself |
| `log_trimmed` | Pull | Catches up from the snapshot ([Catching up](#catching-up)) |
| An entry newer than this build, or one it cannot decode | Pull | Stops short of it ([Catching up](#catching-up)) |
| `log_diverged` | Any request | The server no longer holds this device's anchor: it was restored from a backup. Rejoins ([Rejoining](#rejoining-after-a-server-restore)), then runs one more round; a push refused this way stored nothing, so the outbox is kept |

### Merge rules, per table

`RecordMerge` runs them, and `RecordMergeTest` holds one test per cell. Every rule but the habits' is order-free, so devices reach the same rows whatever order they meet the entries in.

**Habits: the later entry in server order wins**, whole row. After applying, the clash rule separates reminder times, in shared order (`created_at`, `id`). **That repair writes no outbox entry and leaves `updated_at` alone**: it is a pure function of the merged habits, so every device makes the same one.

**Habits**, for one `id`:

| This device holds | Result |
|---|---|
| No copy | The incoming row is inserted |
| A copy, no edit of its own waiting | Replaced, whole row: anything pulled is later in server order than what this device applied |
| A copy with an edit still in its outbox | The incoming row is skipped; the local edit is pushed later and wins everywhere |
| Its own entry, coming back | Skipped: this device already holds that copy or a newer one. The position still moves |
| A copy whose habit has the open session here, and the incoming row archives it | **Decided: the archive applies.** The open session stays open and checks out normally, the switcher stays locked to it until then, and the habit leaves the list once the session closes. `HabitWrites` refuses to archive the running habit on the device running it; another device, offline, cannot see that session |

Two active habits can end up with one name (two devices renamed different habits alike offline); they stay, and the user renames or archives one.

**Sessions**, for one `id`:

| This device holds | Incoming open | Incoming closed |
|---|---|---|
| No copy | Inserted open, then the open-sessions rule below | Inserted closed |
| Open | No change | Closed by the incoming close: the timer and the session's alarms stop here too |
| Closed | No change: a closed copy beats an open one | The two closes ranked, below; if the incoming one wins, this device restamps its end and end meta |

**Two closes of one session**, ranked by the first step that tells them apart:

| Step | The winning close |
|---|---|
| 1 | By reason: `checked_out`, then `day_boundary`, then `handover` |
| 2 | The one made on the device that checked in |
| 3 | The earlier end |
| 4 | The lower `end_device_id`, a null one first |

**Open sessions of different ids**, after a page applies:

| Open | Result |
|---|---|
| One, or none | No change |
| Two or more (devices that checked in offline) | Sorted by start, each but the latest closes at the next one's start as `handover`, or at its own midnight as `day_boundary` if that comes first, with a null `end_device_id`. The latest stays open |

**Decided: overlapping closed sessions are kept.** Device A, offline, checks out S1 at 10:30; device B, offline, checked S2 in at 10:00. S1 already holds a real close, so no handover applies, and the two intervals overlap; if both belong to one habit, 10:00–10:30 counts twice in that day's total. It needs two devices offline at once, and nothing is ever subtracted from an interval, so the merge never clips one.

**Nudges and events:**

| Incoming | This device | Result |
|---|---|---|
| A nudge | Key absent, inside the 60-day window | Inserted |
| A nudge | Key present | Ignored: the first copy wins |
| A nudge | Past the window | Dropped |
| An event | Id absent; its nudge here or in the same entry; inside the window | Inserted |
| An event | Id present | Ignored |
| An event | Past the window, or its nudge neither here nor in the entry (this device pruned it) | Dropped |

**Closes before inserts.** The merge works out a page's result first, then writes it closing before inserting: when another device's open session arrives while this device has its own, the handover close is written before the second open row is inserted, since `sessions_one_open` checks each insert at once. Setup's transaction writes the same way.

**Why old reminder rows are dropped on apply.** Each device prunes nudges and events past the 60-day window, and the foreign keys hold. A device that was offline longer than that can push an event for a nudge every other device has pruned; inserting it would fail the foreign key and roll back the whole page, so no later entry could ever apply. Dropping rows past the window, which the prune would delete anyway, keeps every page applicable.

The session rule reads `session_meta` (`end_reason`, the devices). Meta commits in its core row's transaction and so travels in the same entry: a merge never sees a session without its meta.

### The lease

What the lease is for, when it expires and why no answer is not a refusal: [`sync-api.md`](sync-api.md#leases). A session restored from a backup onto a new install keeps the old install's `start_device_id`, so once sync is set up, the new install checks it out through the server, never offline.

| Action | Device | Online | Offline |
|---|---|---|---|
| Check in | Any | Asks for the lease. Granted: checks in. Refused (`lease_held`): the check-in is refused, saying a session is open on another device, unless this device's record shows the held session closed, a release that was lost: it then takes the lease over and checks in. A takeover answered `lease_changed` decides again: refused the same way if another now holds the lease; asked for again plainly if none does | Checks in. The first round that reaches the server asks for the lease. Refused then, the session stays open, and the handover settles it once the other device's session arrives |
| Check out | The one that checked in | Checks out, pushes the close, releases the lease | Checks out; the next round pushes the close and releases |
| Check out | Any other, including a new install holding a restored session | Builds its close as an entry and pushes it before writing anything. With no answer, it sends the same entry once more: if the first landed, the server returns its stored `seq`. Confirmed: commits the close here in one transaction with no outbox entry, moving the anchor, then releases. A round may pull that entry back and close the row first; the close is still this check-out's. Still no answer: refused, as offline; should the push have landed after all, the next pull brings the close back and commits it here | **Decided: refused**, saying to connect to check out here, or to check out on the device that checked in |

**A refusal during a gated write.** The lease request at check-in and the push before another device's check-out can meet the refusals a round meets. **A failure of sync never traps a session**: a refusal that ends sync lets the write go ahead locally, and any other is read as no answer.

| Refusal | Check in | Check out on a device that did not check in |
|---|---|---|
| `signed_out` | Forgets the account, then checks in with sync off | Forgets the account, then checks out here with sync off |
| `not_entitled`, `update_needed` | Goes ahead as if offline; the lease is asked for once sync resumes | Refused, as if offline: check out on the device that checked in |
| `log_diverged` | Not returned: the lease request carries no anchor. The next round's push or pull meets the restore and rejoins | Refused, as if offline; the round rejoins, and the user can try again |

### Setup

"Anything of its own to merge" is no when this record holds no sessions, as on first run's join, or when the account's snapshot is this device's own with nothing after it in the log. Cancel is open at every step before `sync_position` is written, and leads where a declined preview does.

- **Setup on a device with a record**: sign in, store `account_id` and `auth_token`, then one of two paths, by whether the account holds a record:
  - **The account holds none**: upload this record as a snapshot and insert `sync_position`: `applied_seq` and `anchor_seq` the snapshot's `through_seq`, `anchor_id` the `snapshot_id` this device minted for the upload. A crash between the accepted upload and the insert leaves the device not set up; it resumes, finds the account holding a record (its own snapshot), and joins it. If the upload is refused as `account_has_record`, another device set the account up meanwhile: the device checks the account again and takes the other path. **If it is refused as `too_large`** (a record past the snapshot cap), the device pushes the record instead, as entries split at 160 KiB the way the other path splits them, sent directly rather than through the outbox, which stays empty until setup completes. The first page goes without an anchor and is accepted only while the account holds no record, so another device that set the account up meanwhile turns it into `account_has_record`, and the device takes the other path; each later page carries its last confirmed entry as the anchor; once every push is confirmed, it inserts `sync_position` with `applied_seq` 0 and the anchor at its last confirmed entry, and its first round pulls its own entries back, which apply as no-ops. Interrupted, it resumes to find the account holding a record, its own partial push, and joins it by the other path, which pushes the rest.
  - **The account holds one**: first download the account's snapshot and the log after it, without applying anything. The download is bounded, since a snapshot is asked for every 1,000 entries or 1 MiB. Match this device's unused habits against the downloaded habits ([Joining](#joining)). Then **one local transaction** rewrites the matched habits, applies the downloaded rows by the merge rules, writes this record's rows into outbox entries split to stay within the 160 KiB entry limit, and inserts `sync_position`: `applied_seq` the last downloaded position, and the anchor the last downloaded entry, or the snapshot when the log after it was empty. **The split never separates rows that apply together**: each session stays with its meta and each nudge with its events, and habits come in the first entries, since a receiving device drops an event whose nudge is in neither its record nor the same entry. A crash before the commit leaves nothing done, and setup resumes at the download.

  Sessions and nudges go into the outbox whole: their merge rules make copies the account already has harmless. **Habits go only if the account does not hold their `id`, or holds an older `updated_at`** (the merge in the same transaction then leaves this device's newer copy in place, as if it already waited in the outbox), so an adopted habit is never pushed back: habits are whole-row last-writer-wins, and a copy pushed after another device's edit would undo that edit. **Setup completes when `sync_position` is inserted**, by that transaction or after the uploaded snapshot; until then no round runs and the outbox stays empty, and nothing this device holds is lost by an interrupted setup. **What was written while the first upload or direct push was on its way goes into the outbox in the transaction that inserts the position**: the record is read again and every row that differs from what was sent is queued (`ChangeSet.since`).
- **An unfinished setup resumes at a step worked out from facts**, never a stored step that could disagree with them. Cancel signs the device out and forgets the account ([Leaving](#leaving)).

  | What the device holds | Step |
  |---|---|
  | No token, no `pending_sign_in_email` | Email, behind the introduction, which sells the purchase; with a purchase the store already holds, the email page itself, as the paid page, unless the server dropped this device's sign-in: that account exists, so the page asks for its email alone |
  | No token, `pending_sign_in_email` | Code, showing that address |
  | A token; the server says not entitled (the account's `entitlement` is `none`; it answers `has_record` too) | Purchase. One the store already holds is registered at once and never sold again: only Restore is offered until the server takes it |
  | A token, entitled; the account holds a record | The download, then the merge preview until confirmed, then setup's transaction. The preview is skipped when this device's record holds no sessions, as on first run's join: there is nothing of its own to merge. It is skipped too when the account's snapshot is this device's own and the log after it is empty: an upload accepted just before a crash, which the record already holds |
  | A token, entitled; the account holds none | Finishes by itself: uploads the snapshot |
  | This install's `sync_position` row | Done: sync is on |

  **Paying comes first, the account after.** The introduction's Pay buys with no account to tie the purchase to, and the server gives an untied purchase to the account that registers it. Until then it waits in the store: the app asks the store, not its own notes, whether one is held, so closing the app or reinstalling loses nothing. Play refunds one no account took within three days, and the introduction sells it again. **An account that had already paid** (on the other store, most likely) takes no second purchase: `guest_purchase_status` turns `duplicate`, the purchase is neither acknowledged nor finished, and the finished page says so until dismissed, once the store shows it paid. Play then refunds it by itself; Apple does not, so iOS opens Apple's refund form. That is worked out only from the sign-in's own reply, and never for a purchase once sent to an account, since a reply lost on the way would make a user's only purchase look like a second one.

  **The purchase step offers this app's own store only**, never the other store, its price or the other platform's name.

  A purchase settled in the background needs no step to catch up: the next resume reads an `entitlement` other than `none`. Settling happens in two places. The server registers a purchase that completes later (a slow Play payment, Apple's Ask to Buy) when the store notifies it, if it was bought signed in; one bought before has no account to go to until the app sends it. And the app, at each resume while `entitlement` is `none`, sends any `sync_lifetime` purchase its store holds (`PurchaseSettler`), then acknowledges it (Play) or finishes it (Apple) once the server holds it. That also lifts the pause a refund left and asks for a round.
- **First run's join is worked out the same way**. On a fresh install the naming page offers "Sign in to sync" ([`first-run.md`](first-run.md)). First run shows the join screen in place of naming **while a habit is owed a name and a setup is unfinished** (`pending_sign_in_email` or a token, and no `sync_position` row). First run puts naming ahead of every other screen, so no setup can start from Settings while a habit is unnamed, and these two facts can only mean a join begun from the naming page. Back cancels the setup, so naming returns. A completed join inserts `sync_position`, and the seed habit takes an account habit's name ([joining](#joining)), so naming is not owed either. When the account has no active habit to give, or no record at all (setup then completes by uploading the snapshot), naming is still owed and comes next.
- **Decided: declining the merge preview is Cancel.** The device signs out, forgets the account and keeps its record ([Leaving](#leaving)).
- **A refusal at one of setup's steps** keeps the device on that step:

  | Step | Refusal | What the device does |
  |---|---|---|
  | Email (asking for a code) | `rate_limited` | Says how long to wait before asking again, from `Retry-After` (a minute when it gives none), and holds that email until then; another email can be asked for (`CodeWait`) |
  | Code | `bad_code` | Asks for the code again: the digits stay to be edited, and are not sent again until they are |
  | Code | `code_expired` | Clears the digits and offers to send a new code to the same address; `pending_sign_in_email` is kept |
  | Purchase | `purchase_invalid` | Says the purchase was not confirmed, and stays on the purchase step |
  | Purchase | `purchase_claimed` | Says the purchase belongs to another sync account and offers to sign in with that email instead: Cancel, then setup from the email step |
  | Purchase | Unreachable, or a server failure (the store did not answer) | Keeps the purchase unacknowledged and sends it again on the next try or resume; Play refunds only after three days, and the server acknowledges as soon as it holds it |
  | Any step | `update_needed` | Asks for an update; setup resumes from its facts on the newer build |
  | Any step | Unreachable | Says so and stays; the step is retried when the user tries again |
- **No rows change at sign-in.** The record belongs to the account because the `device` store says so (`account_id`, once setup completes); nothing is stamped on the rows.

### Joining

**A joining device's unused habits take the account's habits** instead of joining as duplicates (`AccountJoin`). "Unused" means an active habit with no sessions. Each is matched against the latest copies of the habits in the downloaded snapshot and log, before any of it is applied, and takes only a habit this device does not hold, since two rows cannot share an `id`. In this order:

1. **Named, and such an active account habit has the same name** (trimmed, ignoring case, as the name rule compares): it takes that habit's `id` and every field (the oldest in shared order, should the account hold two of that name). The account's row wins because it is the record other devices already hold.
2. **Unnamed** (the seed habit, owed a name because first run's join comes before the naming step): it takes the account's oldest active habit, in shared order (`created_at`, `id`), that this device does not hold and no other local habit has taken.
3. **Otherwise** it joins the account as its own habit.

A habit with sessions is never matched: its sessions name its `id`, and a session's `habit_id` never changes. This is the one place an `id` changes (principle 3). The matches commit in setup's one transaction, ahead of the downloaded rows: for each matched habit, its nudges and their events are deleted first, since they are this device's reminder history for a habit about to become another one, and then the row takes the account habit's `id` and fields, so the downloaded copy of that habit applies over it as the same row. With no sessions and no nudges pointing at an old id, the foreign keys hold. After the commit, the `settings` keys naming an old id are rewritten to the new one: `selected_habit_id`, and on iOS `reminders_off_habit_ids` (an adopted habit keeps the choice this iPhone made for it). If the app stops first, the selection falls back as [§6](#6-derived-values) derives it and the reminders read as on, and Android's channel reconcile drops the old ids' channels ([`habits`](#habits)).

**After the commit, reminders naming an old id are cleared.** Android cancels the posted reminders of every matched habit; iOS removes the pending and delivered requests that name one and rebuilds its plan. Each carries the old id in its key, so answering one would write an event for a nudge that no longer exists, which the foreign key refuses.

| This device's habit | The account has an active habit of the same name | The account has an active habit this device lacks, not yet taken | Neither |
|---|---|---|---|
| Already the account's (same `id`, from an earlier setup) | Merged by the habit rule; never matched | Merged by the habit rule | Merged by the habit rule |
| Has sessions | Joins as its own habit; two active habits can share the name until the user renames one | Joins as its own habit | Joins as its own habit |
| Unused, named | Takes that habit's `id` and fields (the oldest of that name this device lacks); with none, joins as its own habit | Joins as its own habit | Joins as its own habit |
| Unused, unnamed (the seed) | Has no name to match | Takes the oldest such habit, in shared order | Joins as its own habit; naming is still owed |

### Leaving

- **Forgetting the account**, on `signed_out` (the device was removed, its token revoked, or the account deleted) or on Cancel, deletes `sync_position` and empties the outbox in one transaction, then removes `auth_token`, `account_id`, `lease_session_id`, `last_synced_at`, `last_sync_problem`, `pending_sign_in_email`, `signed_in_email`, `sync_links` and `deletion_due_at`. Deleting `sync_position` is what makes the device read as not set up. It keeps `device_id` and the whole record. Signing in again later is a new setup on a device with a record.
- **Decided: a device that was set up says why sync stopped.** On `signed_out` once set up, forgetting the account sets `last_sync_problem` to `signed_out` in place of removing it (`account_deleted` when the device last saw a deletion pending, below). The Sync screen, otherwise the not-set-up intro, then says sync stopped on this device (it was removed from the account, signed out, or the account was deleted: the server does not say which) and offers to sign in again, which is a new setup. The key goes when a setup starts or the user dismisses the note. No notification: the record on the device is untouched, so nothing is urgent. Cancel during setup leaves no note.
- **Deleting the account** starts in the app: **Delete sync account** on the Sync screen, whenever the device holds a token. The app says what goes (the server's copy of the record and the account) and what stays (this device's record, and the purchase, which Restore purchase on a new account claims), asks for device unlock where the device has a screen lock (`DeviceUnlock`, the presence gate's fallback), then asks the server. **Decided: a screen lock is never required.** A device without one asks the server at the tap, since the seven days and **Keep my account** undo it; a lock that is there but fails or is cancelled deletes nothing.
  - **While pending**, every device of the account shows "Your sync account will be deleted on <date>" with **Keep my account**, from the deletion embedded in the account, and syncs as before. Each keeps the date as `deletion_due_at`.
  - **Once the server carries it out**, seven days on, each device meets `signed_out`. One holding a `deletion_due_at` that has passed forgets the account as above, but records `account_deleted` in place of `signed_out`, and the Sync screen says the sync account was deleted. Before that date, a `signed_out` (the device removed, say, after a cancel it never saw) reads as the generic one. It keeps its record and can set up again under any address.
- **Unsent entries are dropped with the outbox.** At the next setup, sessions and nudges are sent again whole, so none is lost. A habit edit that never reached the server is lost when the account holds that habit, since setup pushes only habits the account lacks; so is an edit made while signed out.
- **Removing another device** from the Sync screen's device list: `not_found` means it was already removed, so the list refreshes. The app never offers removing the device it runs on, so it never sends the `bad_request` that would refuse it.
- **Sync cannot be turned off** once set up. If switching accounts on one install is ever allowed, the record is wiped or kept in one file per account; owner columns are never added to rows.

**The device removed while it holds the lease**: the lease lasts until its expiry. Another device can still check the session out (it pushes the close, then releases) and then check in.

### Catching up

| Situation | Seen as | What the device does |
|---|---|---|
| A new device, no record of its own | Setup on an account that holds a record, no sessions here | Applies the latest snapshot, then the log after it; when the account has no `sync:latest-snapshot` link, no snapshot exists yet, and it pulls the log from 0. It never needs another device to be alive |
| Behind the retained log, after a long time offline | `log_trimmed` | Pushes its outbox, reads the account for its current `sync:latest-snapshot` link, applies that snapshot by the merge rules, as it would a long page, never replacing its record, and pulls the log after the snapshot's `through_seq`. The applying transaction moves `sync_position`: `applied_seq` to the snapshot's `through_seq`, and the anchor to the snapshot's `through_seq` and `snapshot_id` when that is newer |
| An entry or a snapshot newer than this build | Its `record_schema_version` above this build's | Stops before it, keeps `applied_seq` short of it, and tells the user to update. Older ones are read through the migrations' mapping |
| An entry it cannot decode | Strict decoding fails ([§5](#types-and-formats)) | Stops before it, keeps `applied_seq` short of it, and records `undecodable_entry`; never skips it |
| The server restored from a backup | `log_diverged` on a push or a pull | Rejoins, below |

### Rejoining after a server restore

The platform database can be restored to an earlier point in time. Everything the server wrote after that point is gone: log entries, snapshots, leases, enrolments, purchases. Devices still hold the rows from the lost entries, and the server will hand the lost `seq` numbers to new entries.

**How a device notices.** Every push, pull and snapshot upload carries the anchor, as the `anchor_seq` and `anchor_id` of its URI. The server checks that its entry at that position has that `entry_id`, or its snapshot there that `snapshot_id`; when neither does, or the position is past `latest_seq`, it answers `log_diverged` and stores nothing. Ids are minted by devices and never reused, so the check holds however many new entries took the lost numbers, and the server keeps every entry's position and id after its change set is cleared. A device whose anchor predates the restore point holds nothing the server lost; its check passes and it carries on.

| Before the restore, the device | Its anchor after the restore | Answer |
|---|---|---|
| Applied or pushed nothing after the restore point | Still on the server | Passes |
| Applied entries the restore lost | Past `latest_seq`, or a different entry there | `log_diverged` |
| Pushed an entry the restore lost, and had not pulled since | Its own entry, gone | `log_diverged` |
| Uploaded the account's first snapshot, which the restore lost | That snapshot, gone | `log_diverged` |

**The rejoin** is setup's path for an account that holds a record ([Setup](#setup)), without signing in and without the merge preview: download the snapshot and the log after it, sending no anchor; then **one transaction** applies the downloaded rows by the merge rules, writes outbox entries holding every session with its meta and every nudge with its events, and each habit the server lacks or holds with an earlier `updated_at` than this device's copy, replaces `sync_position` whole from the download, even where that moves the anchor back, and removes `lease_session_id`, so the next round asks again for the lease of a session open here. Entries already waiting in the outbox stay ahead of the new ones. When the account holds no record at all, the device uploads its record as a snapshot instead, as setup does; `account_has_record` then means another device rejoined first, and it takes the other path.

- **Nothing marks a rejoin in progress.** Until its transaction commits, every push and pull meets `log_diverged` again, so an interrupted rejoin starts over.
- **Copies the server already holds are harmless**: the merge rules ignore duplicate sessions and nudges.
- **A habit edit after the restore point survives**, because the rejoin pushes a habit whose copy here is newer than the server's, which setup does not. Two devices that each edited the same habit in the lost window without seeing the other's edit both push their copy, and the one pushed last wins, whichever edit is newer. Accepted as rare: it needs a restore, and two unsynced edits of one habit inside the lost window.
- **What no device holds is lost**, such as rows only a device that never returns had pulled.
- **The rest of the server's loss shows up on its own**: a device enrolled after the restore point gets `signed_out` and signs in again, which is a setup; a purchase recorded after it gets `not_entitled` and is restored from the store: Restore purchase sends the store's proof to the server again.

### What never syncs

The `settings`, `onboarding` and `device` stores, so the selection and iOS's per-habit reminders on/off stay with each device; the outbox and `sync_position`; Android's channel ids; iOS's reminder plan; the timer notification's state.

## 10. Platform differences

Where each store lives is [§3](#3-stores); the iOS rules behind these are in [`ios-rules.md`](ios-rules.md).

| Concern | Android | iOS |
|---|---|---|
| Notification channels | Derived per habit; never stored in the record | None |
| A habit's reminders off | Its channel, turned off in system settings; no in-app switch | The switch in the habit's editor, kept in `settings.reminders_off_habit_ids`; the planner plans no ring for a habit in it. Both are per device and never sync |
| Session reminders ("Still checked in?") | Each armed two hours after the last one fired; the next instant and a count kept in `checkin_timer_prefs` | Fixed slots from check-in (+2 h, +4 h… before midnight, `SessionSchedule.remindersAhead`), derived from `started_at`; the first is told apart by its instant. Each platform keeps its own rule |
| A ring's `shown` event | Observed: the dispatcher writes it as it posts the ring, or writes `refused` when the system refuses the post | Inferred: when code next runs, every planned ring whose time has passed is recorded as `shown` with its planned wording. It can reach other devices hours after the ring, and it is recorded even when iOS did not deliver it (notifications turned off after planning). The app never sees a refused post, so iOS writes no `refused` |

## 11. The migration

Android's alone: no released iOS build holds an earlier record, so iOS creates this one directly ([`grdb-architecture.md`](grdb-architecture.md)). Users hold Android's `_app` at version 2; version 3 was never released, but is taken too. `RecordMigration`, in `:shared`, runs over it: the new tables built beside the old, copied, the old dropped, in one migration.

### The record

| Before | After |
|---|---|
| `habits.uuid` (v4) | `habits.id` = a new UUIDv7 per habit, its time taken from `created_at`, so every id in the record is a v7. Rewritten in place, in this migration, everywhere a habit is named: `sessions.habit_id`, `settings.selected_habit_id`, and the `reminder_prefs` lookup below (by the old uuid). Safe because no released build with this older record syncs, so no other device or server holds the old ids. The integer id goes. |
| `habits.archived` | `status`: `archived` when 1, else `active` |
| `habits.name` | Trimmed; blank becomes null, owed a name |
| The minute of day and snooze minutes, kept outside the record by the old uuid (`reminder_prefs`) | `reminder_time` as `HH:MM`; `snooze_duration` as an ISO 8601 duration written by `toIsoString()` (30 minutes is `PT30M`). Unset, or not one of the choices: the default, `PT10M` |
| `habits.created_at` | `created_at`; `updated_at` = `created_at` |
| `habits.channel_id` | dropped; every habit's channel is derived from its id. |
| `sessions` (a v2 row has no uuid) | `sessions.id` = a new UUIDv7 per row, its time taken from `started_at` so ids sort by start; `habit_id` = the habit's new id |
| `stopped_at` | `ended_at`; one before `started_at` (a changed clock) becomes `started_at`, a zero duration |
| `duration`, `date_key` | dropped (derived) |
| The open session's zone, kept outside the record | `time_zone` of the open session |
| Closed sessions' zone (never recorded) | `time_zone` = the device's zone at migration. **Lossy, accepted**: a session recorded in another zone may derive a different day than the `date_key` it had. A zone worked out from `date_key` would only be a guess. |
| `closed_by` `in_app`, `widget`, `timer_notification`, `session_reminder` | `end_reason` `checked_out`, `end_source` the same value |
| `closed_by` `day_boundary` | `end_reason` `day_boundary`, `end_source` null |
| `closed_by` null on a closed row (before the column) | `end_reason` `checked_out`, `end_source` null |
| (nothing) | `start_source`, `start_device_id`, `end_device_id` null |
| `app_state.selected_habit_id` | `settings.selected_habit_id`, the habit's new id; the table is dropped. `settings` is outside the migration's transaction, so the migration writes it from inside, while it still knows the new ids: if the migration has to run again, it mints new ids, and the stale selection falls back as [§6](#6-derived-values) derives it |

**The migration never refuses the data it finds.** The record has no destructive fallback, so an abort leaves the app unable to open. A value the validation triggers would refuse is mapped, never carried: an end before its start, a snooze length that is not a choice, a blank name, as the rows above say.

`outbox` and `sync_position` are created empty: no released build with the older record syncs, so nothing carries over, and sync is off until a setup completes.

### The other stores

- **The reminder ledger is not migrated**: `nudges.db` is deleted. It is scheduler state; the cost is that the day's ladder restarts once and the wording rotation starts fresh. So is sync's old database, which no user holds.
- **Every habit reminder channel is retired** (Android). New ids mean new channels, so every habit's reminders move to `nudge_h_<id>`, and the channel reconcile ([`habits`](#habits)) deletes the old ones. The old ids are never reused, since a deleted channel is tombstoned and a reused id would inherit its settings. **Lossy, accepted**: whatever a user set on an old channel does not carry over, so a user who had silenced a habit's reminders hears them again until they mute its new channel.
- **`_app` becomes `record.sqlite`** (Android) before Room first opens it, with any `-wal`, `-shm` or `-journal` file, and only when `_app` exists and `record.sqlite` does not, so a second run does nothing. The database is renamed last, so a move cut short is finished by the next run, and a rename that fails stops the open rather than leaving an empty record in its place. The backup rules name both, so a backup taken before the update still restores.
- **The prompts already raised** move from `prompt_prefs` to `onboarding`.

### Proving it

No gate catches a broken migration. Install the last released build, seed it (habits, archived habits, closed sessions of every `closed_by`, one open session, reminder times), install the new build over it, and check every row and pref against the tables above. The validation triggers ([§5](#types-and-formats)) abort the migration if it writes a value in the wrong format, so a format bug fails this check instead of reaching a user. `RecordMigrationTest` runs the SQL over a seeded database, not the install.
